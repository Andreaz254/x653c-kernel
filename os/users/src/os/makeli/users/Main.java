package os.makeli.users;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.os.UserManager;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import java.io.File;
import java.io.FileOutputStream;
import java.util.List;

/**
 * Two users on a phone that Android limits to one, and a lock screen that
 * opens the space of whichever user the drawn pattern belongs to.
 *
 * Android keeps and checks both patterns. Nothing here stores or logs one.
 *
 * To switch it off without the phone's screen, create the empty file "off"
 * next to the start counter (see Guard).
 */
public class Main implements IXposedHookLoadPackage {
    private static final String KEYGUARD = "com.android.keyguard.";
    private static final String MEDIATOR = "com.android.systemui.keyguard.KeyguardViewMediator";
    private static final long SWITCH_LIMIT_MS = 60000;

    static void log(String s) { XposedBridge.log("MAKELI users: " + s); }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam p) {
        if (!p.packageName.equals("android") && p.isFirstApplication) {
            try { Stock.load(p.appInfo); } catch (Throwable t) { XposedBridge.log(t); }
        }
        if (Process.myUid() >= 100000) return;	// the rest is not for the second user's processes
        try {
            if (p.packageName.equals("android") && p.processName.equals("android")) {
                if (Guard.start(new File("/data/system/makeli-users"))) system(p.classLoader);
            } else if (p.packageName.equals("com.android.systemui") && p.processName.equals(p.packageName)) {
                if (Guard.start(new File("/data/user_de/0/com.android.systemui/makeli-users"))) lockScreen(p.classLoader);
            } else if (p.packageName.equals("com.transsion.smartpanel")) {
                Otg.panel(p.classLoader);
            }
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }

    /** Counts starts that did not last; after two in a row the hooks stay out. */
    static final class Guard {
        static boolean start(File dir) {
            dir.mkdirs();
            if (new File(dir, "off").exists()) { log("switched off"); return false; }
            final File counter = new File(dir, "starts");
            long failed = counter.length();
            if (failed >= 2) { log("off after " + failed + " failed starts"); return false; }
            try (FileOutputStream o = new FileOutputStream(counter, true)) {
                o.write('.');
            } catch (Exception e) {
                log("no start counter, staying off");
                return false;
            }
            Thread t = new Thread(() -> {
                SystemClock.sleep(120000);
                counter.delete();
            }, "makeli-users-guard");
            t.setDaemon(true);
            t.start();
            return true;
        }
    }

    // ---- system server: allow the second user ----

    private static void system(ClassLoader cl) {
        XposedHelpers.findAndHookMethod("android.os.UserManager", cl, "getMaxSupportedUsers", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                if ((Integer) p.getResult() < 2) p.setResult(2);
            }
        });
        // 2 GB of memory: stop the second user when the owner comes back
        XposedHelpers.findAndHookMethod("com.android.server.am.ActivityManagerService", cl, "retrieveSettings", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                XposedHelpers.setIntField(XposedHelpers.getObjectField(p.thisObject, "mUserController"), "mMaxRunningUsers", 1);
            }
        });
        splitScreen(cl);
        log("system ready");
        try { Popups.system(cl); } catch (Throwable t) { XposedBridge.log(t); }
        try { Theme.system(cl); } catch (Throwable t) { XposedBridge.log(t); }
    }

    /** Android turns split screen and floating windows off on phones with little memory. */
    private static void splitScreen(ClassLoader cl) {
        XC_MethodHook yes = new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) { p.setResult(true); }
        };
        XposedHelpers.findAndHookMethod("android.app.ActivityManager", cl, "supportsMultiWindow", Context.class, yes);
        XposedHelpers.findAndHookMethod("android.app.ActivityManager", cl, "supportsSplitScreenMultiWindow", Context.class, yes);
    }

    // ---- lock screen ----

    private static Object mediator;
    /** User whose pattern was just confirmed by Android, or -1. */
    private static volatile int confirmed = -1;
    private static volatile long confirmedAt;
    /** That confirmation has not started its switch yet. */
    private static volatile boolean toSwitch;

    private static void forget() { confirmed = -1; toSwitch = false; }

    private static Context context() { return (Context) XposedHelpers.getObjectField(mediator, "mContext"); }

    private static void lockScreen(ClassLoader cl) {
        XposedHelpers.findAndHookMethod(MEDIATOR, cl, "start", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                mediator = p.thisObject;
                Theme.systemUi(context(), new File("/data/user_de/0/com.android.systemui/makeli-users/starts"));
            }
        });

        // Runs off the main thread. Only a wrong pattern gets further than the first lines.
        XposedHelpers.findAndHookMethod("com.android.internal.widget.LockPatternUtils", cl, "checkPattern", List.class, int.class,
                "com.android.internal.widget.LockPatternUtils$CheckCredentialProgressCallback", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) { forget(); }

            @Override protected void afterHookedMethod(MethodHookParam p) throws Throwable {
                if (p.hasThrowable() || !Boolean.FALSE.equals(p.getResult()) || mediator == null) return;
                int current = (Integer) p.args[1];
                UserManager um = context().getSystemService(UserManager.class);
                for (Object u : (List<?>) XposedHelpers.callMethod(um, "getUsers")) {
                    int id = XposedHelpers.getIntField(u, "id");
                    if (id == current || !(Boolean) XposedHelpers.callMethod(p.thisObject, "isLockPatternEnabled", id)) continue;
                    Object ok;
                    try {
                        ok = XposedBridge.invokeOriginalMethod(p.method, p.thisObject, new Object[] { p.args[0], id, null });
                    } catch (Throwable t) {
                        continue;	// too many wrong tries for that user
                    }
                    if (Boolean.TRUE.equals(ok)) {
                        confirmedAt = SystemClock.elapsedRealtime();
                        confirmed = id;
                        toSwitch = true;
                        return;
                    }
                }
            }
        });

        // "Wrong pattern" for the current user, but right for the other: switch instead.
        XposedHelpers.findAndHookMethod(KEYGUARD + "KeyguardPatternView$UnlockPatternListener", cl, "onPatternChecked",
                int.class, boolean.class, int.class, boolean.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                int target = confirmed;
                if ((Boolean) p.args[1] || target < 0 || !toSwitch) return;
                toSwitch = false;
                p.setResult(null);
                Object view = XposedHelpers.getObjectField(XposedHelpers.getSurroundingThis(p.thisObject), "mLockPatternView");
                XposedHelpers.callMethod(view, "clearPattern");
                Object am = context().getSystemService(Context.ACTIVITY_SERVICE);
                boolean started = (Boolean) XposedHelpers.callMethod(am, "switchUser", target);
                log("switching: " + started);
                if (!started) forget();
            }
        });

        XposedHelpers.findAndHookMethod(MEDIATOR + "$1", cl, "onUserSwitchComplete", int.class, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                final int user = (Integer) p.args[0];
                if (user != confirmed) { forget(); return; }
                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    boolean ok = user == confirmed && SystemClock.elapsedRealtime() - confirmedAt < SWITCH_LIMIT_MS;
                    forget();
                    if (!ok) { log("stays locked"); return; }
                    // keyguardDone() itself checks that this is still the current user
                    XposedHelpers.callMethod(XposedHelpers.getObjectField(mediator, "mViewMediatorCallback"), "keyguardDone", true, user);
                    log("opened");
                }, 300);
            }
        });
        // screen off during the switch: it must be locked when it comes back on
        XposedHelpers.findAndHookMethod(MEDIATOR, cl, "onStartedGoingToSleep", int.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) { forget(); }
        });
        splitScreen(cl);
        log("lock screen ready");
        try { Popups.recents(cl); } catch (Throwable t) { XposedBridge.log(t); }
    }
}
