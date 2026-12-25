package os.makeli.console;

import android.content.Context;
import android.graphics.Color;

/** The colours of the system, shared by the home screen and the terminal. */
final class Look {
    static final int RED = Color.parseColor("#ff3b4e"), GREEN = Color.parseColor("#00e676"),
            BLUE = Color.parseColor("#40a0ff"), TEXT = Color.parseColor("#e8ecf4"), DIM = Color.parseColor("#8a93a6"),
            PANEL = Color.parseColor("#d90b0e14"), LINE = Color.parseColor("#262c38");
    static final String[] NAMES = {"red", "green", "blue"};

    static String name(Context c) {
        return c.getSharedPreferences("console", Context.MODE_PRIVATE).getString("theme", "red");
    }
    static void set(Context c, String n) {
        c.getSharedPreferences("console", Context.MODE_PRIVATE).edit().putString("theme", n).apply();
    }
    /** Switch the whole phone: the system apps follow the palette overlays (os/theme). */
    static void applyToSystem(String n) {
        if (!java.util.Arrays.asList(NAMES).contains(n)) return;
        new Thread(() -> {
            try {
                new ProcessBuilder("su", "-c", "cmd overlay enable-exclusive --category os.makeli.theme." + n)
                        .redirectErrorStream(true).redirectOutput(new java.io.File("/dev/null")).start().waitFor();
            } catch (Exception e) {
                android.util.Log.w("Makeli", "system theme: " + e.getMessage()); // no root, or no overlays installed
            }
        }).start();
    }
    static int accent(String name) { return "green".equals(name) ? GREEN : "blue".equals(name) ? BLUE : RED; }
    static int alpha(int color, int a) { return color & 0xffffff | a << 24; }
    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    private Look() { }
}
