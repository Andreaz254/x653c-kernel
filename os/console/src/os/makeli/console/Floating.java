package os.makeli.console;

import android.app.ActivityOptions;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.util.DisplayMetrics;

/** Opens apps in floating windows (Android's freeform mode, enabled by os/users). */
final class Floating {
    private static final int WINDOWING_MODE_FREEFORM = 5;
    private static boolean lower;

    private Floating() { }

    /** Windows alternate between an upper and a lower place, so two overlap but both show. */
    static void start(Context c, Intent i) {
        DisplayMetrics m = c.getResources().getDisplayMetrics();
        int w = m.widthPixels, h = m.heightPixels;
        int left = lower ? w * 14 / 100 : w * 2 / 100, top = lower ? h * 46 / 100 : h * 6 / 100;
        lower = !lower;
        Bundle o = ActivityOptions.makeBasic()
                .setLaunchBounds(new Rect(left, top, left + w * 84 / 100, top + h * 48 / 100)).toBundle();
        o.putInt("android.activity.windowingMode", WINDOWING_MODE_FREEFORM);
        c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), o);
    }
}
