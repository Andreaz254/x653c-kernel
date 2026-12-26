package os.makeli.console;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import com.termux.terminal.TerminalColors;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TerminalSessionClient;
import com.termux.view.TerminalView;
import com.termux.view.TerminalViewClient;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.UUID;

/** The terminal app: status line, shell, extra keys. */
public class MainActivity extends Activity implements TerminalViewClient, TerminalSessionClient {
    private static final String TAG = "Makeli";
    private static final int STATUS_MS = 10000;

    private static final class App {
        final String label, pkg, cls;
        App(String l, String p, String c) { label = l; pkg = p; cls = c; }
        @Override public String toString() { return label; }
    }

    private SharedPreferences prefs;
    private TerminalView term;
    /** Static: changing the system theme recreates the screen, the shell must go on. */
    private static TerminalSession session;
    private TextView status, ctrlKey, altKey;
    private LinearLayout keys;
    private boolean ctrl, alt, receiving;
    private int textSize, accent, battery = -1;
    private static String token;
    private volatile List<App> apps = new ArrayList<>();
    private final Handler handler = new Handler();

    private final Runnable tick = new Runnable() {
        @Override public void run() { showStatus(); handler.postDelayed(this, STATUS_MS); }
    };
    private final BroadcastReceiver batteryRx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            battery = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100
                    / Math.max(1, i.getIntExtra(BatteryManager.EXTRA_SCALE, 100));
            showStatus();
        }
    };
    private final BroadcastReceiver packageRx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { loadApps(); }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("console", MODE_PRIVATE);
        textSize = prefs.getInt("textSize", 26);

        status = new TextView(this);
        status.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        status.setTextSize(12);
        status.setPadding(12, 8, 12, 8);
        status.setSingleLine();

        term = new TerminalView(this, null);
        term.setTerminalViewClient(this);
        term.setTextSize(textSize);
        term.setTypeface(Typeface.MONOSPACE);
        term.setFocusable(true);
        term.setFocusableInTouchMode(true);
        term.setKeepScreenOn(false);

        keys = new LinearLayout(this);
        addKey("APPS", () -> showApps(""));
        addKey("ESC", () -> sendKey(KeyEvent.KEYCODE_ESCAPE));
        addKey("TAB", () -> sendKey(KeyEvent.KEYCODE_TAB));
        ctrlKey = addKey("CTRL", () -> { ctrl = !ctrl; paintKeys(); });
        altKey = addKey("ALT", () -> { alt = !alt; paintKeys(); });
        addKey("|", () -> sendText("|"));
        addKey("/", () -> sendText("/"));
        addArrow(180, KeyEvent.KEYCODE_DPAD_LEFT);
        addArrow(270, KeyEvent.KEYCODE_DPAD_UP);
        addArrow(90, KeyEvent.KEYCODE_DPAD_DOWN);
        addArrow(0, KeyEvent.KEYCODE_DPAD_RIGHT);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        root.addView(status, new LinearLayout.LayoutParams(-1, -2));
        root.addView(term, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(keys, new LinearLayout.LayoutParams(-1, -2));
        setContentView(root);

        applyTheme(prefs.getString("theme", "red"));
        if (session != null && session.isRunning()) {
            session.updateTerminalSessionClient(this);
            term.attachSession(session);
        } else startShell();
        loadApps();

        IntentFilter f = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addDataScheme("package");
        registerReceiver(packageRx, f);
        term.requestFocus();
    }

    @Override protected void onResume() {
        super.onResume();
        registerReceiver(batteryRx, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        receiving = true;
        handler.post(tick);
        term.onScreenUpdated();
    }

    @Override protected void onPause() {
        super.onPause();
        if (receiving) unregisterReceiver(batteryRx);
        receiving = false;
        handler.removeCallbacks(tick);
    }

    @Override protected void onDestroy() {
        unregisterReceiver(packageRx);
        if (isFinishing() && session != null) { TerminalSession s = session; session = null; s.finishIfRunning(); }
        super.onDestroy();
    }

    @Override public void onBackPressed() { moveTaskToBack(true); /* keep the shell running */ }

    // ---- shell

    private void startShell() {
        File home = new File(getFilesDir(), "home"), bin = new File(getFilesDir(), "bin");
        home.mkdirs();
        bin.mkdirs();
        try {
            copyAsset("rc.sh", bin);
            copyAsset("kali.sh", bin);
            copyAsset("tools.sh", bin);
            copyAsset("kalirun", bin);
        } catch (IOException e) {
            Log.e(TAG, "assets", e);
        }
        token = UUID.randomUUID().toString();
        String[] env = {
            "HOME=" + home, "PWD=" + home, "TMPDIR=" + getCacheDir(), "TERM=xterm-256color",
            "PATH=/system/bin:/system/xbin:/vendor/bin", "ENV=" + new File(bin, "rc.sh"),
            "X_BIN=" + bin, "X_TOKEN=" + token,
            "ANDROID_ROOT=/system", "ANDROID_DATA=/data",
            "EXTERNAL_STORAGE=/sdcard", "LANG=en_US.UTF-8",
        };
        session = new TerminalSession("/system/bin/sh", home.getPath(), new String[] {"sh"}, env, 3000, this);
        term.attachSession(session);
    }

    private void copyAsset(String name, File dir) throws IOException {
        File tmp = new File(dir, name + ".tmp");
        try (InputStream in = getAssets().open(name); FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
        }
        tmp.setExecutable(true, true);
        if (!tmp.renameTo(new File(dir, name))) throw new IOException("rename " + name);
    }

    private void sendText(String s) { if (session != null) session.write(s); }

    private void sendKey(int code) {
        term.onKeyDown(code, new KeyEvent(KeyEvent.ACTION_DOWN, code));
        clearModifiers();
    }

    // ---- requests from our shell functions (assets/rc.sh)

    @Override public void onTitleChanged(TerminalSession s) {
        String t = s.getTitle();
        // Only our own shell knows the token, so other programs' output cannot
        // open apps by printing title sequences.
        String prefix = "makeli:" + token + ":";
        if (s != session || t == null || !t.startsWith(prefix)) return;
        String[] p = t.substring(prefix.length()).split(":", 2);
        if (p.length < 2) return;
        String[] c = p[1].trim().split(" ", 2);
        String arg = c.length > 1 ? c[1].trim() : "";
        switch (c[0]) {
            case "apps": showApps(arg); break;
            case "open": open(arg, false); break;
            case "float": open(arg, true); break;
            case "theme": applyTheme(arg); Look.set(this, arg); break;
            case "dial": start(new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", arg, null))); break;
            case "settings": start(new Intent(Settings.ACTION_SETTINGS)); break;
            default: break;
        }
    }

    // ---- apps

    private void loadApps() {
        new Thread(() -> {
            PackageManager pm = getPackageManager();
            Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            List<App> l = new ArrayList<>();
            for (ResolveInfo r : pm.queryIntentActivities(q, 0)) {
                if (r.activityInfo.packageName.equals(getPackageName())) continue;
                l.add(new App(r.loadLabel(pm).toString().replaceAll("\\s+", " ").trim(),
                        r.activityInfo.packageName, r.activityInfo.name));
            }
            Collections.sort(l, (a, b) -> a.label.compareToIgnoreCase(b.label));
            apps = l;
            StringBuilder sb = new StringBuilder();
            for (App a : l) sb.append(a.label).append('\n');
            File home = new File(getFilesDir(), "home");
            home.mkdirs();
            try (FileOutputStream o = new FileOutputStream(new File(home, ".apps"))) {
                o.write(sb.toString().getBytes("UTF-8"));
            } catch (IOException e) {
                Log.e(TAG, "app list", e);
            }
        }).start();
    }

    private void open(String name, boolean floating) {
        String n = name.toLowerCase(Locale.ROOT);
        App best = null;
        int score = 0;
        for (App a : apps) {
            String l = a.label.toLowerCase(Locale.ROOT);
            int s = l.equals(n) ? 4 : l.startsWith(n) ? 3 : l.contains(n) ? 2 : a.pkg.contains(n) ? 1 : 0;
            if (s > score) { score = s; best = a; }
        }
        if (best == null) toast("No app called " + name); else launch(best, floating);
    }

    private void launch(App a, boolean floating) {
        start(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(a.pkg, a.cls)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED), floating);
    }

    private void start(Intent i) { start(i, false); }

    private void start(Intent i, boolean floating) {
        try {
            if (floating) Floating.start(this, i);
            else startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            toast("Could not open it: " + e.getMessage());
        }
    }

    private void showApps(String filter) {
        ArrayAdapter<App> ad = new ArrayAdapter<App>(this, android.R.layout.simple_list_item_1, new ArrayList<>(apps)) {
            @Override public View getView(int pos, View v, android.view.ViewGroup parent) {
                TextView t = (TextView) super.getView(pos, v, parent);
                t.setTypeface(Typeface.MONOSPACE);
                t.setTextColor(accent);
                t.setText("> " + getItem(pos).label);
                return t;
            }
        };
        EditText find = new EditText(this);
        find.setHint("find");
        find.setSingleLine();
        find.setTypeface(Typeface.MONOSPACE);
        find.setTextColor(accent);
        find.setHintTextColor(Color.GRAY);
        ListView list = new ListView(this);
        list.setAdapter(ad);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.BLACK);
        box.addView(find, new LinearLayout.LayoutParams(-1, -2));
        box.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_NoActionBar).setView(box).create();
        list.setOnItemClickListener((p, v, pos, id) -> { App a = ad.getItem(pos); d.dismiss(); launch(a, false); });
        find.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { ad.getFilter().filter(s); }
            @Override public void afterTextChanged(Editable e) { }
        });
        find.setText(filter);
        d.show();
        d.getWindow().setLayout(-1, -1);
        d.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.BLACK));
    }

    // ---- look

    private void applyTheme(String name) {
        Properties p = new Properties();
        String fg;
        switch (name) {
            case "green": fg = "#00e676"; break;
            case "blue": fg = "#40a0ff"; break;
            case "normal": fg = "#c8d0dc"; break;
            default: name = "red"; fg = "#ff3b4e"; break;
        }
        accent = Color.parseColor(fg);
        p.setProperty("foreground", fg);
        p.setProperty("cursor", fg);
        p.setProperty("background", "#000000");
        p.setProperty("color0", "#000000");
        p.setProperty("color1", "#ff1744");
        p.setProperty("color2", "#00e676");
        p.setProperty("color4", "#2979ff");
        p.setProperty("color9", "#ff5252");
        p.setProperty("color10", "#69f0ae");
        p.setProperty("color12", "#64a5ff");
        TerminalColors.COLOR_SCHEME.updateWith(p);
        if (session != null && session.getEmulator() != null) session.getEmulator().mColors.reset();
        prefs.edit().putString("theme", name).apply();
        paintKeys();
        showStatus();
        term.invalidate();
    }

    private TextView addKey(String label, Runnable r) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        t.setTextSize(label.length() > 1 ? 11 : 16);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight((int) (44 * getResources().getDisplayMetrics().density));
        t.setOnClickListener(v -> { v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); r.run(); });
        keys.addView(t, new LinearLayout.LayoutParams(0, -2, label.length() > 1 ? 1.4f : 1));
        return t;
    }

    /** Drawn, not text: some fonts have no arrow characters. */
    private void addArrow(int degrees, int code) {
        TextView t = addKey("", () -> sendKey(code));
        t.setContentDescription(KeyEvent.keyCodeToString(code).replace("KEYCODE_DPAD_", ""));
        t.setForeground(new android.graphics.drawable.Drawable() {
            private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            @Override public void draw(android.graphics.Canvas c) {
                float s = 6 * getResources().getDisplayMetrics().density;
                p.setColor(accent);
                p.setStyle(android.graphics.Paint.Style.STROKE);
                p.setStrokeWidth(s / 3);
                c.save();
                c.translate(getBounds().exactCenterX(), getBounds().exactCenterY());
                c.rotate(degrees);
                c.drawLine(-s, 0, s, 0, p);
                c.drawLine(s, 0, s / 3, -s * .7f, p);
                c.drawLine(s, 0, s / 3, s * .7f, p);
                c.restore();
            }
            @Override public void setAlpha(int a) { }
            @Override public void setColorFilter(android.graphics.ColorFilter f) { }
            @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        });
    }

    private void paintKeys() {
        for (int i = 0; i < keys.getChildCount(); i++) {
            TextView t = (TextView) keys.getChildAt(i);
            boolean on = t == ctrlKey && ctrl || t == altKey && alt;
            t.setTextColor(on ? Color.BLACK : accent);
            t.setBackgroundColor(on ? accent : Color.BLACK);
        }
    }

    private void clearModifiers() { if (ctrl || alt) { ctrl = alt = false; paintKeys(); } }

    private void showStatus() {
        status.setTextColor(accent);
        String ip = address();
        status.setText(new SimpleDateFormat("HH:mm", Locale.US).format(new Date())
                + "  BAT " + (battery < 0 ? "?" : battery + "%") + "  " + (ip == null ? "OFFLINE" : ip));
    }

    private static String address() {
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback()) continue;
                for (InetAddress a : Collections.list(n.getInetAddresses()))
                    if (a instanceof Inet4Address) return n.getName() + " " + a.getHostAddress();
            }
        } catch (Exception e) {
            Log.w(TAG, "address", e);
        }
        return null;
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    // ---- TerminalViewClient

    @Override public float onScale(float scale) {
        if (scale < 0.9f || scale > 1.1f) {
            textSize = Math.max(14, Math.min(64, textSize + (scale > 1 ? 2 : -2)));
            prefs.edit().putInt("textSize", textSize).apply();
            term.setTextSize(textSize);
            return 1.0f;
        }
        return scale;
    }
    @Override public void onSingleTapUp(MotionEvent e) {
        term.requestFocus();
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(term, 0);
    }
    @Override public boolean shouldBackButtonBeMappedToEscape() { return false; }
    @Override public boolean shouldEnforceCharBasedInput() { return true; }
    @Override public boolean shouldUseCtrlSpaceWorkaround() { return false; }
    @Override public boolean isTerminalViewSelected() { return true; }
    @Override public void copyModeChanged(boolean copyMode) { }
    @Override public boolean onKeyDown(int code, KeyEvent e, TerminalSession s) { return false; }
    @Override public boolean onKeyUp(int code, KeyEvent e) { return false; }
    @Override public boolean onLongPress(MotionEvent e) { return false; }
    @Override public boolean readControlKey() { return ctrl; }
    @Override public boolean readAltKey() { return alt; }
    @Override public boolean readShiftKey() { return false; }
    @Override public boolean readFnKey() { return false; }
    @Override public boolean onCodePoint(int cp, boolean ctrlDown, TerminalSession s) {
        // The view reads the modifiers before this call; a tap applies to one key.
        handler.post(this::clearModifiers);
        return false;
    }
    @Override public void onEmulatorSet() { }

    // ---- TerminalSessionClient

    @Override public void onTextChanged(TerminalSession s) { term.onScreenUpdated(); }
    @Override public void onSessionFinished(TerminalSession s) { if (s == session) startShell(); }
    @Override public void onCopyTextToClipboard(TerminalSession s, String text) {
        ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("console", text));
    }
    @Override public void onPasteTextFromClipboard(TerminalSession s) {
        ClipData c = ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).getPrimaryClip();
        if (c == null || c.getItemCount() == 0) return;
        CharSequence t = c.getItemAt(0).coerceToText(this);
        if (t != null && s.getEmulator() != null) s.getEmulator().paste(t.toString());
    }
    @Override public void onBell(TerminalSession s) { term.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); }
    @Override public void onColorsChanged(TerminalSession s) { term.invalidate(); }
    @Override public void onTerminalCursorStateChange(boolean state) { }
    @Override public Integer getTerminalCursorStyle() { return null; }

    // ---- both

    @Override public void logError(String t, String m) { Log.e(t, m); }
    @Override public void logWarn(String t, String m) { Log.w(t, m); }
    @Override public void logInfo(String t, String m) { }
    @Override public void logDebug(String t, String m) { }
    @Override public void logVerbose(String t, String m) { }
    @Override public void logStackTraceWithMessage(String t, String m, Exception e) { Log.e(t, m, e); }
    @Override public void logStackTrace(String t, Exception e) { Log.e(t, "", e); }
}
