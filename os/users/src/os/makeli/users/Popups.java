package os.makeli.users;

import android.app.ActivityOptions;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.util.DisplayMetrics;
import android.view.View;
import android.widget.ImageView;
import android.widget.RelativeLayout;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Popup windows that stay above other apps until they are closed.
 *
 * The phone's own window manager keeps them on top once ro.os_freeform_support
 * is 1 (see magisk/x653c_popup). This adds the button in recent apps, makes the
 * enlarge button of a popup go to half screen, and keeps popups open when
 * recent apps is opened.
 */
final class Popups {
    private static final int FULLSCREEN = 1, SPLIT_SECONDARY = 4, FREEFORM = 5;
    private static final String AM = "com.android.server.am.";

    private Popups() { }

    // ---- system server ----

    static void system(ClassLoader cl) {
        final Class<?> record = XposedHelpers.findClass(AM + "ActivityRecord", cl);

        // The enlarge button. A second tap, when the window is no longer a popup, used to crash the app.
        XposedHelpers.findAndHookMethod(AM + "ActivityManagerService", cl, "exitFreeformMode", IBinder.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                Object am = p.thisObject;
                p.setResult(null);
                long id = Binder.clearCallingIdentity();
                try {
                    int task;
                    boolean split;
                    synchronized (am) {
                        Object r = XposedHelpers.callStaticMethod(record, "forTokenLocked", p.args[0]);
                        Object stack = r == null ? null : XposedHelpers.callMethod(r, "getStack");
                        if (stack == null || mode(stack) != FREEFORM) return;
                        task = XposedHelpers.getIntField(XposedHelpers.callMethod(r, "getTask"), "taskId");
                        split = (Boolean) XposedHelpers.callMethod(XposedHelpers.callMethod(stack, "getDisplay"), "hasSplitScreenPrimaryStack");
                    }
                    if (split) XposedHelpers.callMethod(am, "setTaskWindowingMode", task, SPLIT_SECONDARY, true);
                    else XposedHelpers.callMethod(am, "setTaskWindowingModeSplitScreenPrimary",
                            new Class<?>[] { int.class, int.class, boolean.class, boolean.class, Rect.class, boolean.class },
                            task, 0, true, false, null, true);
                } catch (Throwable t) {
                    XposedBridge.log(t);
                } finally {
                    Binder.restoreCallingIdentity(id);
                }
            }
        });

        // The recent apps button closes all popups with this call.
        XposedHelpers.findAndHookMethod(AM + "ActivityManagerService", cl, "removeStacksInWindowingModes", int[].class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                int[] modes = (int[]) p.args[0];
                if (modes != null && modes.length == 1 && modes[0] == FREEFORM) p.setResult(null);
            }
        });

        // One user's popups must not stay above the other user's apps.
        XposedHelpers.findAndHookMethod(AM + "ActivityStackSupervisor", cl, "switchUserLocked", int.class, AM + "UserState", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                Object display = XposedHelpers.callMethod(p.thisObject, "getDefaultDisplay");
                for (int i = (Integer) XposedHelpers.callMethod(display, "getChildCount") - 1; i >= 0; i--) {
                    Object stack = XposedHelpers.callMethod(display, "getChildAt", i);
                    if (mode(stack) == FREEFORM) XposedHelpers.callMethod(stack, "setWindowingMode", FULLSCREEN);
                }
            }
        });
        Main.log("popups ready");
    }

    private static int mode(Object stack) { return (Integer) XposedHelpers.callMethod(stack, "getWindowingMode"); }

    // ---- recent apps ----

    static void recents(ClassLoader cl) {
        final String card = "com.android.quickstep.views.TaskView";
        XposedHelpers.findAndHookMethod(card, cl, "onFinishInflate", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                final View task = (View) p.thisObject;
                View half = (View) XposedHelpers.getObjectField(task, "mSpilitView");
                if (half == null || !(half.getParent() instanceof RelativeLayout)) return;
                float dp = task.getResources().getDisplayMetrics().density;
                ImageView b = new ImageView(task.getContext());
                b.setTag(TAG);
                b.setScaleType(ImageView.ScaleType.CENTER);
                b.setImageDrawable(new Icon(dp));
                b.setTranslationY(-4 * dp);	// the other icons are drawn this much higher
                b.setContentDescription("Popup window");
                b.setOnClickListener(v -> open(task));
                RelativeLayout.LayoutParams l = new RelativeLayout.LayoutParams((int) (48 * dp), (int) (48 * dp));
                l.addRule(RelativeLayout.LEFT_OF, half.getId());
                ((RelativeLayout) half.getParent()).addView(b, l);
            }
        });
        // fades together with the other buttons of the card
        XposedHelpers.findAndHookMethod(card, cl, "onPageScroll", "com.android.quickstep.views.RecentsView$ScrollState", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                View b = ((View) p.thisObject).findViewWithTag(TAG);
                if (b == null) return;
                float f = ((View) XposedHelpers.getObjectField(p.thisObject, "mLockView")).getAlpha();
                b.setAlpha(f);
                b.setVisibility(f > 0 ? View.VISIBLE : View.INVISIBLE);
            }
        });
        Main.log("popup button ready");
    }

    private static final String TAG = "makeli-popup";
    /** The first popup opens low, clear of the buttons in recent apps. */
    private static boolean lower = true;

    private static void open(View card) {
        try {
            Object task = XposedHelpers.callMethod(card, "getTask");
            if (task == null) return;
            int id = XposedHelpers.getIntField(XposedHelpers.getObjectField(task, "key"), "id");
            Context c = card.getContext();
            DisplayMetrics m = c.getResources().getDisplayMetrics();
            int w = m.widthPixels, h = m.heightPixels;
            int left = lower ? w * 14 / 100 : w * 2 / 100, top = lower ? h * 46 / 100 : h * 6 / 100;
            lower = !lower;
            Rect at = new Rect(left, top, left + w * 84 / 100, top + h * 48 / 100);
            Bundle o = ActivityOptions.makeBasic().setLaunchBounds(at).toBundle();
            o.putInt("android.activity.windowingMode", FREEFORM);
            Object am = XposedHelpers.callStaticMethod(android.app.ActivityManager.class, "getService");
            XposedHelpers.callMethod(am, "startActivityFromRecents", id, o);
            XposedHelpers.callMethod(am, "resizeTask", id, at, 0);
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }

    /** A small window in front of a larger one. */
    private static final class Icon extends Drawable {
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float dp;

        Icon(float dp) {
            this.dp = dp;
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(1.6f * dp);
            line.setColor(0xffffffff);
            fill.setColor(0xffffffff);
        }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            c.drawRoundRect(b.left + 2 * dp, b.top + 2 * dp, b.left + 18 * dp, b.top + 18 * dp, 2 * dp, 2 * dp, line);
            c.drawRoundRect(b.left + 9 * dp, b.top + 9 * dp, b.left + 16 * dp, b.top + 16 * dp, dp, dp, fill);
        }

        @Override public int getIntrinsicWidth() { return (int) (20 * dp); }
        @Override public int getIntrinsicHeight() { return (int) (20 * dp); }
        @Override public void setAlpha(int a) { line.setAlpha(a); fill.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter f) { line.setColorFilter(f); fill.setColorFilter(f); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
