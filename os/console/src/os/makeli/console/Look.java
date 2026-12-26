package os.makeli.console;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;

/** The colours of the system, shared by the home screen and the terminal. */
final class Look {
    static final int RED = Color.parseColor("#ff3b4e"), GREEN = Color.parseColor("#00e676"),
            BLUE = Color.parseColor("#40a0ff"), PLAIN = Color.parseColor("#c8d0dc"), TEXT = Color.parseColor("#e8ecf4"), DIM = Color.parseColor("#8a93a6"),
            PANEL = Color.parseColor("#d90b0e14"), LINE = Color.parseColor("#262c38");
    static final String NORMAL = "normal";
    static final String[] NAMES = {"red", "green", "blue", NORMAL};
    private static final int PER_USER = 100000;

    static String name(Context c) {
        return c.getSharedPreferences("console", Context.MODE_PRIVATE).getString("theme", "red");
    }
    static boolean normal(Context c) { return NORMAL.equals(name(c)); }

    /** This user's colours, in the MAKELI app and in the system apps (os/theme). */
    static void set(Context c, String n) {
        if (!java.util.Arrays.asList(NAMES).contains(n)) return;
        c.getSharedPreferences("console", Context.MODE_PRIVATE).edit().putString("theme", n).commit();
        // os/users does the switching; it answers 1
        c.sendOrderedBroadcast(new Intent("os.makeli.action.THEME").putExtra("name", n).addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
                null, new BroadcastReceiver() {
            @Override public void onReceive(Context x, Intent i) {
                if (getResultCode() != 1 && !NORMAL.equals(n)) withRoot(n);
            }
        }, null, Activity.RESULT_CANCELED, null, null);
    }
    private static void withRoot(String n) {
        int user = android.os.Process.myUid() / PER_USER;
        new Thread(() -> {
            try {
                new ProcessBuilder("su", "-c", "cmd overlay enable-exclusive --user " + user + " --category os.makeli.theme." + n)
                        .redirectErrorStream(true).redirectOutput(new java.io.File("/dev/null")).start().waitFor();
            } catch (Exception e) {
                android.util.Log.w("Makeli", "system theme: " + e.getMessage()); // no root, or no overlays installed
            }
        }).start();
    }
    static int accent(String name) { return "green".equals(name) ? GREEN : "blue".equals(name) ? BLUE : NORMAL.equals(name) ? PLAIN : RED; }
    static int alpha(int color, int a) { return color & 0xffffff | a << 24; }
    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    private Look() { }
}
