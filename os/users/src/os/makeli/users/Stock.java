package os.makeli.users;

import android.content.pm.ApplicationInfo;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.io.File;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.Set;

/**
 * The "normal" theme: the original look of the system apps.
 *
 * os/theme changed the colours inside the system apps. For a user without one
 * of its overlays, this lets an app read its texts, colours and pictures from
 * the untouched copy in /data/local/makeli-stock. Only the resources change:
 * the code in both copies is the same, and so are all resource numbers.
 */
final class Stock {
    private static final String DIR = "/data/local/makeli-stock/", SHARED = "/system/framework/transsion-res/transsion-res.apk";
    private static final String OVERLAY = "/overlay/Makeli";
    private static final String ASSETS = "android.content.res.ApkAssets", MANAGER = "android.content.res.AssetManager";

    private Stock() { }

    /** True if this user has no MAKELI colours. */
    static boolean normal(ApplicationInfo i) {
        String[] dirs = i == null ? null : (String[]) XposedHelpers.getObjectField(i, "resourceDirs");
        if (dirs != null) for (String d : dirs) if (d.contains(OVERLAY)) return false;
        return true;
    }

    static void load(ApplicationInfo info) throws Throwable {
        if (!normal(info)) return;
        final String own = info.sourceDir, copy = DIR + info.packageName + ".apk";
        final boolean hasCopy = new File(copy).canRead();
        if (!new File(DIR + "com.transsion.apk").canRead()) return;

        // every apk opened from now on
        XposedHelpers.findAndHookMethod("android.app.ResourcesManager", null, "loadApkAssets", String.class, boolean.class, boolean.class,
                new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                String s = replacement((String) p.args[0], own, hasCopy ? copy : null);
                if (s != null) p.args[0] = s;
            }
        });

        // and what this process already holds: the shared set, then the app's own
        Class<?> manager = XposedHelpers.findClass(MANAGER, null);
        Object[] shared = (Object[]) XposedHelpers.getStaticObjectField(manager, "sSystemApkAssets");
        Object[] before = shared.clone();
        if (swap(shared, own, null)) {
            @SuppressWarnings("unchecked") Set<Object> set = (Set<Object>) XposedHelpers.getStaticObjectField(manager, "sSystemApkAssetsSet");
            for (int i = 0; i < shared.length; i++) if (shared[i] != before[i]) { set.remove(before[i]); set.add(shared[i]); }
        }
        reload(manager, XposedHelpers.callStaticMethod(manager, "getSystem"), own, null);
        Object rm = XposedHelpers.callStaticMethod(XposedHelpers.findClass("android.app.ResourcesManager", null), "getInstance");
        synchronized (rm) {
            for (Object ref : ((Map<?, ?>) XposedHelpers.getObjectField(rm, "mResourceImpls")).values()) {
                Object impl = ref == null ? null : ((WeakReference<?>) ref).get();
                if (impl != null) reload(manager, XposedHelpers.callMethod(impl, "getAssets"), own, hasCopy ? copy : null);
            }
        }
    }

    private static String replacement(String path, String own, String copy) {
        return SHARED.equals(path) ? DIR + "com.transsion.apk" : copy != null && path != null && path.equals(own) ? copy : null;
    }

    private static boolean swap(Object[] a, String own, String copy) {
        boolean any = false;
        for (int i = 0; i < a.length; i++) {
            String path = (String) XposedHelpers.callMethod(a[i], "getAssetPath"), to = replacement(path, own, copy);
            if (to == null) continue;
            a[i] = XposedHelpers.callStaticMethod(XposedHelpers.findClass(ASSETS, null), "loadFromPath", to, SHARED.equals(path));
            any = true;
        }
        return any;
    }

    private static void reload(Class<?> manager, Object assets, String own, String copy) {
        synchronized (assets) {
            Object[] a = (Object[]) XposedHelpers.getObjectField(assets, "mApkAssets");
            Object[] n = a.clone();
            if (!swap(n, own, copy)) return;
            XposedHelpers.setObjectField(assets, "mApkAssets", n);
            XposedHelpers.callStaticMethod(manager, "nativeSetApkAssets", XposedHelpers.getObjectField(assets, "mObject"), n, true);
            XposedHelpers.callMethod(assets, "invalidateCachesLocked", -1);
        }
    }
}
