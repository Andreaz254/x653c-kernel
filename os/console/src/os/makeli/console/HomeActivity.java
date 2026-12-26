package os.makeli.console;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.StatFs;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** The MAKELI home screen: clock, system gauges, pinned apps, dock, app drawer. */
public class HomeActivity extends Activity {
    private static final String TAG = "MakeliHome";
    private static final int COLUMNS = 4, MAX_PINS = 8;

    private static final class App {
        String label, pkg, cls;
        Bitmap icon;
        String id() { return pkg + "/" + cls; }
    }

    private SharedPreferences prefs;
    private FrameLayout root;
    private Backdrop backdrop;
    private LinearLayout home, drawer, dock;
    private TextView brand, clock, date;
    private EditText find;
    private Gauges gauges;
    private Grid pinned, all;
    private GridView allView;
    private GestureDetector gestures;
    private int accent, loads;
    private boolean drawerOpen;
    private List<App> apps = new ArrayList<>();
    private final Handler handler = new Handler();

    private final Runnable refresh = new Runnable() {
        @Override public void run() { showStats(); handler.postDelayed(this, 10000); }
    };
    private final BroadcastReceiver timeRx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (Intent.ACTION_BATTERY_CHANGED.equals(i.getAction())) {
                int pc = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100
                        / Math.max(1, i.getIntExtra(BatteryManager.EXTRA_SCALE, 100));
                gauges.set(0, pc, pc + "%" + (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0 ? " CHARGING" : ""));
            } else showTime();
        }
    };
    private BroadcastReceiver unlockRx;      // set only while waiting for storage
    private final BroadcastReceiver packageRx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { loadApps(); }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        // Android opens the home screen before the app's storage is ready.
        if (!getSystemService(android.os.UserManager.class).isUserUnlocked()) {
            registerReceiver(unlockRx = new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) { recreate(); }
            }, new IntentFilter(Intent.ACTION_USER_UNLOCKED));
            return;
        }
        prefs = getSharedPreferences("home", MODE_PRIVATE);
        accent = Look.accent(Look.name(this));
        root = new FrameLayout(this);
        root.addView(backdrop = new Backdrop(this), new FrameLayout.LayoutParams(-1, -1));
        root.addView(home = buildHome(), new FrameLayout.LayoutParams(-1, -1));
        root.addView(drawer = buildDrawer(), new FrameLayout.LayoutParams(-1, -1));
        drawer.setVisibility(View.GONE);
        root.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        root.setOnApplyWindowInsetsListener((v, in) -> {
            int s = dp(18);
            home.setPadding(s, in.getSystemWindowInsetTop() + dp(10), s, in.getSystemWindowInsetBottom() + dp(8));
            drawer.setPadding(dp(10), in.getSystemWindowInsetTop() + dp(8), dp(10), in.getSystemWindowInsetBottom());
            return in.consumeSystemWindowInsets();
        });
        setContentView(root);
        gestures = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (a == null || b == null || Math.abs(vy) < Math.abs(vx) || Math.abs(b.getY() - a.getY()) < dp(50)) return false;
                if (vy < 0) openDrawer(""); else expandNotifications();
                return true;
            }
        });
        paint();
        loadApps();
        IntentFilter f = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addDataScheme("package");
        registerReceiver(packageRx, f);
    }

    @Override protected void onResume() {
        super.onResume();
        if (unlockRx != null) return;
        IntentFilter f = new IntentFilter(Intent.ACTION_TIME_TICK);
        f.addAction(Intent.ACTION_TIME_CHANGED);
        f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        f.addAction(Intent.ACTION_BATTERY_CHANGED);
        registerReceiver(timeRx, f);
        showTime();
        handler.post(refresh);
        int a = Look.accent(Look.name(this));
        if (a != accent) { accent = a; paint(); loadApps(); }
    }

    @Override protected void onPause() {
        super.onPause();
        if (unlockRx != null) return;
        unregisterReceiver(timeRx);
        handler.removeCallbacks(refresh);
    }

    @Override protected void onDestroy() { unregisterReceiver(unlockRx != null ? unlockRx : packageRx); super.onDestroy(); }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); if (unlockRx == null) closeDrawer(); }
    @Override public void onBackPressed() { if (unlockRx == null) closeDrawer(); }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if (unlockRx == null && !drawerOpen && gestures.onTouchEvent(e) && e.getAction() == MotionEvent.ACTION_UP) {
            e.setAction(MotionEvent.ACTION_CANCEL); // a swipe must not also open the app under it
        }
        return super.dispatchTouchEvent(e);
    }

    // ---- layout

    private int dp(float v) { return Look.dp(this, v); }

    private TextView text(String s, float size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        return t;
    }

    private GradientDrawable box(int fill, int stroke, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setStroke(dp(1), stroke);
        g.setCornerRadius(dp(radius));
        return g;
    }

    private LinearLayout buildHome() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        brand = text("MAKELI", 16, accent);
        brand.setLetterSpacing(.3f);
        top.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        for (String n : Look.NAMES) {
            View dot = new View(this);
            dot.setBackground(box(Look.accent(n), Look.TEXT, 11));
            dot.setContentDescription(n + " theme");
            dot.setOnClickListener(v -> { Look.set(this, n); accent = Look.accent(n); paint(); loadApps(); });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(22), dp(22));
            p.leftMargin = dp(14);
            top.addView(dot, p);
        }
        l.addView(top, new LinearLayout.LayoutParams(-1, dp(40)));

        clock = text("", 76, Look.TEXT);
        clock.setIncludeFontPadding(false);
        clock.setOnClickListener(v -> start(new Intent("android.intent.action.SHOW_ALARMS")));
        l.addView(clock, margins(-1, -2, 18, 0));
        date = text("", 14, accent);
        l.addView(date, margins(-1, -2, 4, 18));

        gauges = new Gauges(this);
        FrameLayout panel = new FrameLayout(this);
        panel.setPadding(dp(14), dp(12), dp(14), dp(4));
        panel.setBackground(box(Look.PANEL, Look.LINE, 6));
        panel.addView(gauges);
        l.addView(panel, margins(-1, -2, 0, 16));

        pinned = new Grid();
        GridView g = grid(pinned);
        l.addView(g, new LinearLayout.LayoutParams(-1, 0, 1));

        TextView search = text("Search apps", 14, Look.DIM);
        search.setGravity(Gravity.CENTER_VERTICAL);
        search.setPadding(dp(16), 0, dp(16), 0);
        search.setBackground(box(Look.PANEL, Look.LINE, 6));
        search.setOnClickListener(v -> { openDrawer(""); keyboard(true); });
        l.addView(search, margins(-1, dp(46), 0, 12));
        dock = new LinearLayout(this);
        dock.setPadding(0, dp(8), 0, dp(8));
        dock.setBackground(box(Look.PANEL, Look.LINE, 6));
        l.addView(dock, new LinearLayout.LayoutParams(-1, -2));
        return l;
    }

    private LinearLayout.LayoutParams margins(int w, int h, int top, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.topMargin = dp(top);
        p.bottomMargin = dp(bottom);
        return p;
    }

    private GridView grid(Grid a) {
        GridView g = new GridView(this);
        g.setNumColumns(COLUMNS);
        g.setVerticalSpacing(dp(10));
        g.setSelector(android.R.color.transparent);
        g.setVerticalScrollBarEnabled(false);
        g.setAdapter(a);
        g.setOnItemClickListener((p, v, pos, id) -> launch(a.items.get(pos)));
        g.setOnItemLongClickListener((p, v, pos, id) -> { menu(a.items.get(pos)); return true; });
        return g;
    }

    private LinearLayout buildDrawer() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackgroundColor(0xf2050609);
        l.setClickable(true);
        LinearLayout bar = new LinearLayout(this);
        find = new EditText(this);
        find.setHint("Search apps");
        find.setHintTextColor(Look.DIM);
        find.setTextColor(Look.TEXT);
        find.setTextSize(16);
        find.setTypeface(Typeface.MONOSPACE);
        find.setSingleLine();
        find.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        find.setPadding(dp(14), 0, dp(14), 0);
        find.setBackground(box(Look.PANEL, Look.LINE, 6));
        find.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { filter(); }
            @Override public void afterTextChanged(Editable e) { }
        });
        find.setOnEditorActionListener((v, id, e) -> {
            if (!all.items.isEmpty()) launch(all.items.get(0));
            return true;
        });
        bar.addView(find, new LinearLayout.LayoutParams(0, dp(48), 1));
        TextView close = text("CLOSE", 12, Look.TEXT);
        close.setGravity(Gravity.CENTER);
        close.setOnClickListener(v -> closeDrawer());
        bar.addView(close, new LinearLayout.LayoutParams(dp(72), dp(48)));
        l.addView(bar, margins(-1, -2, 0, 14));
        all = new Grid();
        allView = grid(all);
        l.addView(allView, new LinearLayout.LayoutParams(-1, 0, 1));
        return l;
    }

    private final class Grid extends BaseAdapter {
        List<App> items = new ArrayList<>();
        void show(List<App> l) { items = l; notifyDataSetChanged(); }
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public View getView(int i, View v, ViewGroup parent) { return tile(items.get(i), v, true); }
    }

    private View tile(App a, View old, boolean label) {
        LinearLayout l = (LinearLayout) old;
        if (l == null) {
            l = new LinearLayout(this);
            l.setOrientation(LinearLayout.VERTICAL);
            l.setGravity(Gravity.CENTER_HORIZONTAL);
            ImageView im = new ImageView(this);
            im.setPadding(dp(9), dp(9), dp(9), dp(9));
            l.addView(im, new LinearLayout.LayoutParams(dp(54), dp(54)));
            TextView t = text("", 11, Look.TEXT);
            t.setTypeface(Typeface.MONOSPACE);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine();
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setPadding(dp(2), dp(5), dp(2), 0);
            l.addView(t, new LinearLayout.LayoutParams(-1, -2));
        }
        ImageView im = (ImageView) l.getChildAt(0);
        im.setImageBitmap(a.icon);
        boolean plain = Look.normal(this);
        int pad = dp(plain ? 5 : 9);
        im.setPadding(pad, pad, pad, pad);
        im.setBackground(plain ? null : box(Look.PANEL, Look.alpha(accent, 0x90), 12));
        TextView t = (TextView) l.getChildAt(1);
        t.setText(a.label);
        t.setVisibility(label ? View.VISIBLE : View.GONE);
        l.setContentDescription(a.label);
        return l;
    }

    private void paint() {
        backdrop.setAccent(accent, Look.normal(this));
        brand.setTextColor(accent);
        date.setTextColor(accent);
    }

    // ---- apps

    private void loadApps() {
        final int run = ++loads, color = accent;
        final boolean plain = Look.normal(this);
        new Thread(() -> {
            PackageManager pm = getPackageManager();
            List<App> l = new ArrayList<>();
            for (ResolveInfo r : pm.queryIntentActivities(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
                App a = new App();
                a.label = r.loadLabel(pm).toString().replaceAll("\\s+", " ").trim();
                a.pkg = r.activityInfo.packageName;
                a.cls = r.activityInfo.name;
                a.icon = recolor(r.loadIcon(pm), color, plain);
                l.add(a);
            }
            Collections.sort(l, (a, b) -> a.label.compareToIgnoreCase(b.label));
            handler.post(() -> { if (run == loads && !isDestroyed()) { apps = l; showApps(); } });
        }).start();
    }

    /** Draw any app's icon in shades of one colour, so all icons match; in the normal theme as it is. */
    private Bitmap recolor(Drawable d, int c, boolean plain) {
        int s = dp(40);
        Bitmap own = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888), out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, s, s);
        d.draw(new Canvas(own));
        if (plain) return own;
        float r = (c >> 16 & 255) / 255f, g = (c >> 8 & 255) / 255f, b = (c & 255) / 255f, lo = 28;
        float[] m = new float[20];
        float[] k = {r, g, b}, lum = {.33f, .5f, .17f};
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) m[row * 5 + col] = lum[col] * (.25f + .75f * k[row]);
            m[row * 5 + 4] = lo * k[row];
        }
        m[18] = 1;
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        p.setColorFilter(new ColorMatrixColorFilter(new ColorMatrix(m)));
        new Canvas(out).drawBitmap(own, 0, 0, p);
        own.recycle();
        return out;
    }

    private void showApps() {
        List<App> d = new ArrayList<>();
        add(d, find(new Intent(Intent.ACTION_DIAL)));
        add(d, find(new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))));
        add(d, find(getPackageName(), MainActivity.class.getName()));
        add(d, find(new Intent(Intent.ACTION_VIEW, Uri.parse("http://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)));
        add(d, find(new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)));
        dock.removeAllViews();
        for (App a : d) {
            View v = tile(a, null, false);
            v.setOnClickListener(x -> launch(a));
            v.setOnLongClickListener(x -> { menu(a); return true; });
            dock.addView(v, new LinearLayout.LayoutParams(0, -2, 1));
        }
        List<App> p = new ArrayList<>();
        if (prefs.contains("pins")) {
            for (String id : prefs.getString("pins", "").split("\n")) for (App a : apps) if (a.id().equals(id)) add(p, a);
        } else {
            for (String n : new String[] {"com.whatsapp", "com.android.settings", "com.google.android.youtube",
                    "com.android.vending", "com.google.android.apps.photos", "com.google.android.gm",
                    "com.android.deskclock", "com.android.calculator2", "me.weishu.kernelsu"}) add(p, find(n, null));
            for (App a : apps) if (p.size() < COLUMNS && !d.contains(a)) add(p, a);
        }
        pinned.show(p.size() > MAX_PINS ? new ArrayList<>(p.subList(0, MAX_PINS)) : p);
        filter();
    }

    private static void add(List<App> l, App a) { if (a != null && !l.contains(a)) l.add(a); }

    private App find(String pkg, String cls) {
        for (App a : apps) if (a.pkg.equals(pkg) && (cls == null || a.cls.equals(cls))) return a;
        return null;
    }

    private App find(Intent i) {
        PackageManager pm = getPackageManager();
        ResolveInfo r = pm.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY);
        App a = r == null ? null : best(r);
        if (a != null) return a;
        for (ResolveInfo q : pm.queryIntentActivities(i, 0)) if ((a = best(q)) != null) return a;
        return null;
    }

    /** One package can have several entries (Phone and Contacts): prefer the matching class. */
    private App best(ResolveInfo r) {
        App a = find(r.activityInfo.packageName, r.activityInfo.name);
        return a != null ? a : find(r.activityInfo.packageName, null);
    }

    private void filter() {
        String q = find.getText().toString().trim().toLowerCase(Locale.ROOT);
        List<App> l = new ArrayList<>();
        for (App a : apps) if (a.label.toLowerCase(Locale.ROOT).startsWith(q)) l.add(a);
        if (!q.isEmpty()) for (App a : apps) if (a.label.toLowerCase(Locale.ROOT).contains(q)) add(l, a);
        all.show(l);
    }

    private void launch(App a) { launch(a, false); }

    private void launch(App a, boolean floating) {
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(new ComponentName(a.pkg, a.cls)).addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        start(i, floating);
    }

    private void start(Intent i) { start(i, false); }

    private void start(Intent i, boolean floating) {
        try {
            if (floating) Floating.start(this, i);
            else startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            Log.w(TAG, "start", e);
            Toast.makeText(this, "Could not open it", Toast.LENGTH_SHORT).show();
        }
    }

    private void menu(App a) {
        root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        boolean on = pinned.items.contains(a);
        String[] items = {on ? "Remove from home" : "Add to home", "Floating window", "App info", "Uninstall"};
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle(a.label).setItems(items, (d, w) -> {
            Uri u = Uri.fromParts("package", a.pkg, null);
            if (w == 0) pin(a, !on);
            else if (w == 1) launch(a, true);
            else if (w == 2) start(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, u));
            else start(new Intent(Intent.ACTION_DELETE, u));
        }).show();
    }

    private void pin(App a, boolean on) {
        Set<String> ids = new LinkedHashSet<>();
        for (App p : pinned.items) ids.add(p.id());
        if (on && ids.size() >= MAX_PINS) {
            Toast.makeText(this, "Home is full", Toast.LENGTH_SHORT).show();
            return;
        }
        if (on) ids.add(a.id()); else ids.remove(a.id());
        prefs.edit().putString("pins", String.join("\n", ids)).apply();
        showApps();
    }

    // ---- drawer

    private void openDrawer(String text) {
        find.setText(text);
        allView.setSelection(0);
        if (drawerOpen) return;
        drawerOpen = true;
        drawer.setVisibility(View.VISIBLE);
        drawer.setTranslationY(root.getHeight() / 3f);
        drawer.setAlpha(0);
        drawer.animate().translationY(0).alpha(1).setDuration(180).withEndAction(null);
    }

    private void closeDrawer() {
        if (!drawerOpen) return;
        drawerOpen = false;
        keyboard(false);
        drawer.animate().translationY(root.getHeight() / 3f).alpha(0).setDuration(140)
                .withEndAction(() -> drawer.setVisibility(View.GONE));
    }

    private void keyboard(boolean on) {
        InputMethodManager im = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (on) { find.requestFocus(); find.post(() -> im.showSoftInput(find, 0)); }
        else { im.hideSoftInputFromWindow(root.getWindowToken(), 0); find.clearFocus(); }
    }

    private void expandNotifications() {
        try {
            Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel")
                    .invoke(getSystemService("statusbar"));
        } catch (Exception e) {
            Log.w(TAG, "notifications", e);
        }
    }

    // ---- live values

    private void showTime() {
        Date now = new Date();
        boolean h24 = android.text.format.DateFormat.is24HourFormat(this);
        clock.setText(new SimpleDateFormat(h24 ? "HH:mm" : "h:mm", Locale.US).format(now));
        date.setText(new SimpleDateFormat("EEEE d MMMM", Locale.US).format(now).toUpperCase(Locale.US));
    }

    private void showStats() {
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
        ((ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(m);
        gauges.set(1, (int) (100 - m.availMem * 100 / m.totalMem), (m.availMem >> 20) + " MB FREE");
        StatFs s = new StatFs(Environment.getDataDirectory().getPath());
        gauges.set(2, (int) (100 - s.getAvailableBytes() * 100 / s.getTotalBytes()),
                String.format(Locale.US, "%.1f GB FREE", s.getAvailableBytes() / 1e9));
    }
}
