package os.makeli.users;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.util.Map;

/** "OTG" among the tools of the side panel. The MAKELI app, which has root, does the switching. */
final class Otg {
    private static final String NAME = "otg", KEY = "makeli_otg", PICKED = "makeli_otg_picked", TOOLS = "com.transsion.smartpanel.model.i",
            COMMAND = "com.transsion.smartpanel.commands.BackgroundCallCommand";
    private static Object command;

    private Otg() { }

    static void panel(final ClassLoader cl) {
        final Class<?> commandClass = XposedHelpers.findClass(COMMAND, cl), tools = XposedHelpers.findClass(TOOLS, cl);
        // A command is made of a() on, b() off and c() is it on. Ours borrows the class of another one.
        XposedHelpers.findAndHookMethod(commandClass, "a", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) { if (p.thisObject == command) { p.setResult(null); set(context(p.thisObject), true); } }
        });
        XposedHelpers.findAndHookMethod(commandClass, "b", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) { if (p.thisObject == command) { p.setResult(null); set(context(p.thisObject), false); } }
        });
        XposedHelpers.findAndHookMethod(commandClass, "c", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) { if (p.thisObject == command) p.setResult(on(context(p.thisObject))); }
        });
        XposedBridge.hookAllConstructors(tools, new XC_MethodHook() {
            @SuppressWarnings("unchecked") @Override protected void afterHookedMethod(MethodHookParam p) {
                Context c = (Context) XposedHelpers.getObjectField(p.thisObject, "a");
                command = XposedHelpers.newInstance(commandClass, c);
                String[] names = (String[]) XposedHelpers.getObjectField(p.thisObject, "b");
                String[] more = new String[names.length + 1];
                more[0] = NAME;     // the panel shows a limited number, from the front
                System.arraycopy(names, 0, more, 1, names.length);
                ((Map<String, Object>) XposedHelpers.getObjectField(p.thisObject, "e")).put(NAME, command);
                XposedHelpers.setObjectField(p.thisObject, "b", more);
                pick(c, XposedHelpers.getObjectField(p.thisObject, "c"), cl);
            }
        });
        // name and the two pictures
        XposedHelpers.findAndHookMethod(tools, "c", String.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                if (!NAME.equals(p.args[0])) return;
                float dp = context(p.thisObject).getResources().getDisplayMetrics().density;
                for (java.lang.reflect.Constructor<?> k : XposedHelpers.findClass(TOOLS + "$a", cl).getDeclaredConstructors()) {
                    if (k.getParameterTypes().length != 4) continue;
                    k.setAccessible(true);
                    p.setResult(k.newInstance(p.thisObject, "OTG", new Icon(dp, 0xff7f8cab), new Icon(dp, 0xff00a85a)));
                }
            }
        });
        XposedHelpers.findAndHookMethod(tools, "a", String.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) { if (NAME.equals(p.args[0])) p.setResult("OTG"); }
        });
        Main.log("side panel ready");
    }

    /** Once the panel has been edited it shows only picked tools: pick ours, one time, so that it can still be removed. */
    private static void pick(Context c, Object picked, ClassLoader cl) {
        try {
            if (Settings.Global.getInt(c.getContentResolver(), PICKED, 0) == 1 || !(Boolean) XposedHelpers.callMethod(picked, "a")) return;
            Class<?> item = XposedHelpers.findClass("com.transsion.smartpanel.a.b", cl);
            Object otg = item.getConstructor(String.class, String.class, String.class, Drawable.class, int.class, boolean.class)
                    .newInstance(NAME, null, "OTG", null, 0, true);
            picked.getClass().getMethod("a", item).invoke(picked, otg);
            Settings.Global.putInt(c.getContentResolver(), PICKED, 1);
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }

    private static Context context(Object o) { return (Context) XposedHelpers.getObjectField(o, "a"); }

    /** The kernel starts with OTG off, so an older start's "on" does not count. */
    private static int boot(Context c) { return Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, 0); }
    private static boolean on(Context c) { return Settings.Global.getInt(c.getContentResolver(), KEY, -1) == boot(c); }
    private static void remember(Context c, boolean on) { Settings.Global.putInt(c.getContentResolver(), KEY, on ? boot(c) : -1); }

    private static void set(final Context c, final boolean on) {
        remember(c, on);
        new Thread(() -> {
            boolean ok = false;
            try {
                Bundle r = c.getContentResolver().call(Uri.parse("content://os.makeli.otg"), on ? "on" : "off", null, null);
                ok = r != null && r.getBoolean("on") == on && r.getBoolean("ok");
            } catch (Throwable t) {
                XposedBridge.log(t);
            }
            if (!ok) remember(c, !on);
            final String s = !ok ? "OTG could not be switched" : on ? "OTG on: USB devices work, the PC connection is off" : "OTG off";
            new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(c, s, Toast.LENGTH_LONG).show());
        }).start();
    }

    /** The USB sign on a round button. */
    private static final class Icon extends Drawable {
        private final Paint back = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int size;

        Icon(float dp, int colour) {
            size = (int) (34 * dp);
            back.setColor(colour);
            line.setColor(0xffffffff);
            line.setStyle(Paint.Style.STROKE);
            fill.setColor(0xffffffff);
        }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float u = b.width() / 34f;
            c.save();
            c.translate(b.left, b.top);
            c.scale(u, u);
            c.drawCircle(17, 17, 17, back);
            line.setStrokeWidth(1.8f);
            Path p = new Path();
            p.moveTo(17, 26); p.lineTo(17, 9);
            p.moveTo(17, 22.5f); p.lineTo(11.5f, 18.5f); p.lineTo(11.5f, 15);
            p.moveTo(17, 19.5f); p.lineTo(22.5f, 15.5f); p.lineTo(22.5f, 13);
            c.drawPath(p, line);
            Path tip = new Path();
            tip.moveTo(17, 5.5f); tip.lineTo(14.2f, 10); tip.lineTo(19.8f, 10); tip.close();
            c.drawPath(tip, fill);
            c.drawCircle(17, 26.5f, 2.6f, fill);
            c.drawCircle(11.5f, 14.2f, 2.1f, fill);
            c.drawRect(20.6f, 10.2f, 24.4f, 14, fill);
            c.restore();
        }

        @Override public int getIntrinsicWidth() { return size; }
        @Override public int getIntrinsicHeight() { return size; }
        @Override public void setAlpha(int a) { back.setAlpha(a); line.setAlpha(a); fill.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter f) { back.setColorFilter(f); line.setColorFilter(f); fill.setColorFilter(f); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
