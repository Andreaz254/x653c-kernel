package os.makeli.users;

import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ResolveInfo;
import android.os.Binder;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Process;
import android.os.UserHandle;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Each user's own colours: red, green, blue or normal. The MAKELI app asks for them with a broadcast. */
final class Theme {
    static final String SET = "os.makeli.action.THEME", RESTART = "os.makeli.action.RESTART_UI";
    private static final String PERMISSION = "os.makeli.permission.THEME", APP = "os.makeli.console", OVERLAY = "os.makeli.theme.";
    private static final List<String> COLOURS = Arrays.asList("red", "green", "blue");
    /** Their processes hold calls and the SIM card; they follow at the next restart. */
    private static final Set<String> LEAVE = new HashSet<>(Arrays.asList("com.android.phone", "com.android.server.telecom", "com.android.bluetooth"));

    private Theme() { }

    static void system(ClassLoader cl) {
        XposedBridge.hookAllMethods(XposedHelpers.findClass("com.android.server.am.ActivityManagerService", cl), "systemReady", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                final Context c = (Context) XposedHelpers.getObjectField(p.thisObject, "mContext");
                HandlerThread t = new HandlerThread("makeli-theme");
                t.start();
                BroadcastReceiver rx = new BroadcastReceiver() {
                    @Override public void onReceive(Context x, Intent i) {
                        int user = (Integer) XposedHelpers.callMethod(this, "getSendingUserId");
                        try {
                            setResultCode(set(c, i.getStringExtra("name"), user) ? 1 : 0);
                        } catch (Throwable e) {
                            XposedBridge.log(e);
                        }
                    }
                };
                // The overlay service refuses calls from inside its own process; let this thread's through.
                // The broadcast's permission has already checked who asks.
                XposedHelpers.findAndHookMethod("com.android.server.om.OverlayManagerService$1", cl, "enforceChangeOverlayPackagesPermission",
                        String.class, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam q) {
                        if (Thread.currentThread() == t) q.setResult(null);
                    }
                });
                Object all = XposedHelpers.getStaticObjectField(UserHandle.class, "ALL");
                XposedHelpers.callMethod(c, "registerReceiverAsUser", rx, all, new IntentFilter(SET), PERMISSION, new Handler(t.getLooper()));
                Main.log("themes ready");
            }
        });

        // Settings lists only entries of system apps. Let the MAKELI app's entry through.
        XposedHelpers.findAndHookMethod("com.android.server.pm.PackageManagerService", cl, "queryIntentActivities",
                Intent.class, String.class, int.class, int.class, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                Intent i = (Intent) p.args[0];
                if (p.getResult() == null || i == null || i.getAction() == null || !i.getAction().startsWith("com.android.settings.")) return;
                for (Object r : (List<?>) XposedHelpers.callMethod(p.getResult(), "getList")) {
                    ResolveInfo ri = (ResolveInfo) r;
                    if (ri.activityInfo != null && APP.equals(ri.activityInfo.packageName)) XposedHelpers.setBooleanField(ri, "system", true);
                }
            }
        });
    }

    private static boolean set(Context c, String name, int user) throws Exception {
        boolean normal = "normal".equals(name);
        if (!normal && !COLOURS.contains(name)) return false;
        Object overlays = XposedHelpers.callStaticMethod(XposedHelpers.findClass("android.content.om.IOverlayManager$Stub", null), "asInterface",
                XposedHelpers.callStaticMethod(XposedHelpers.findClass("android.os.ServiceManager", null), "getService", "overlay"));
        boolean was = true;
        for (String n : COLOURS) {
            Object info = XposedHelpers.callMethod(overlays, "getOverlayInfo", OVERLAY + n, user);
            if (info == null) return false;
            if ((Boolean) XposedHelpers.callMethod(info, "isEnabled")) was = false;
        }
        if (normal) for (String n : COLOURS) XposedHelpers.callMethod(overlays, "setEnabled", OVERLAY + n, false, user);
        else XposedHelpers.callMethod(overlays, "setEnabledExclusiveInCategory", OVERLAY + name, user);
        Main.log("theme " + name + " for user " + user);
        if (was != normal) new Handler(android.os.Looper.myLooper()).postDelayed(() -> restart(c, user), 700);
        return true;
    }

    /** Between normal and a colour, apps have to open their other copy: let them start again. */
    private static void restart(Context c, int user) {
        Set<String> scope = new HashSet<>(Arrays.asList(Scope.APPS));
        ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        for (ActivityManager.RunningAppProcessInfo r : am.getRunningAppProcesses()) {
            if (r.uid / 100000 != user || r.pid == Process.myPid() || r.pkgList == null) continue;
            boolean hit = false, leave = false;
            for (String p : r.pkgList) { hit |= scope.contains(p); leave |= LEAVE.contains(p) || p.equals("com.android.systemui"); }
            if (hit && !leave) Process.killProcess(r.pid);
        }
        if (user == 0) {
            long id = Binder.clearCallingIdentity();
            try {
                c.sendBroadcastAsUser(new Intent(RESTART).setPackage("com.android.systemui"),
                        (UserHandle) XposedHelpers.getStaticObjectField(UserHandle.class, "SYSTEM"));
            } finally {
                Binder.restoreCallingIdentity(id);
            }
        }
    }

    /** The status bar and lock screen belong to user 0. They end themselves, so it does not count as a failed start. */
    static void systemUi(Context c, java.io.File counter) {
        c.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context x, Intent i) {
                counter.delete();
                Process.killProcess(Process.myPid());
            }
        }, new IntentFilter(RESTART), "android.permission.STATUS_BAR_SERVICE", null);
    }
}
