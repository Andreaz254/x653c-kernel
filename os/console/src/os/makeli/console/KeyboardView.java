package os.makeli.console;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.SparseArray;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import java.util.ArrayList;
import java.util.List;

/**
 * Draws the keys and handles touches. Hold a key for its small corner symbol.
 * SHIFT, CTRL, ALT and FN: tap for the next key, tap twice to lock, or hold.
 */
final class KeyboardView extends View {
    interface Listener {
        void onText(String s, int meta);
        void onKey(int code, int meta);
        void onSwitchKeyboard();
    }
    private static final int SHIFT = 0, CTRL = 1, ALT = 2, FN = 3, SYM = -10, GLOBE = -11;
    private static final int LONG = 320, REPEAT = 45, DOUBLE = 350;

    private static final class Key {
        String label, text, alt; int code, mod = -1, fnCode; String fnLabel;
        float w = 1, x0, y0, x1, y1; boolean repeat, tool;
    }
    private static final class Touch { Key key; boolean done, chord; Runnable timer; }

    private final Listener out;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Handler h = new Handler(Looper.getMainLooper());
    private final SparseArray<Touch> touches = new SparseArray<>();
    private final int[] mods = new int[4];      // 0 off, 1 next key, 2 locked
    private final long[] tapped = new long[4];
    private List<List<Key>> rows;
    private boolean symbols, auto;
    private int accent = Look.RED;

    KeyboardView(Context c, Listener l) { super(c); out = l; build(); setBackgroundColor(0xff05070a); }

    void setAccent(int c) { accent = c; invalidate(); }
    void setAutoShift(boolean on) {
        if (mods[SHIFT] == 2 || held(SHIFT)) return;
        if (on) { mods[SHIFT] = 1; auto = true; } else if (auto) { mods[SHIFT] = 0; auto = false; }
        invalidate();
    }
    void reset() {
        for (int i = 0; i < touches.size(); i++) stop(touches.valueAt(i));
        touches.clear(); java.util.Arrays.fill(mods, 0); auto = false;
        if (symbols) { symbols = false; build(); }
        invalidate();
    }

    // ---- layout ----
    private static Key mod(String label, int m, float w) { Key k = new Key(); k.label = label; k.mod = m; k.w = w; k.tool = true; return k; }
    private static Key code(String label, int code, float w, boolean repeat) {
        Key k = new Key(); k.label = label; k.code = code; k.w = w; k.repeat = repeat; k.tool = true; return k;
    }
    private static Key fn(Key k, String label, int code) { k.fnLabel = label; k.fnCode = code; return k; }
    private static List<Key> chars(String main, String alt) {
        List<Key> r = new ArrayList<>();
        for (int i = 0; i < main.length(); i++) {
            Key k = new Key(); k.text = k.label = main.substring(i, i + 1);
            if (i < alt.length() && alt.charAt(i) != ' ') k.alt = alt.substring(i, i + 1);
            r.add(k);
        }
        return r;
    }
    private void build() {
        rows = new ArrayList<>();
        List<Key> r = new ArrayList<>();
        r.add(code("ESC", KeyEvent.KEYCODE_ESCAPE, 1.2f, false)); r.add(code("TAB", KeyEvent.KEYCODE_TAB, 1.2f, true));
        r.add(mod("CTRL", CTRL, 1.3f)); r.add(mod("ALT", ALT, 1.15f)); r.add(mod("FN", FN, 1.15f));
        r.add(fn(code("←", KeyEvent.KEYCODE_DPAD_LEFT, 1, true), "HOME", KeyEvent.KEYCODE_MOVE_HOME));
        r.add(fn(code("↑", KeyEvent.KEYCODE_DPAD_UP, 1, true), "PGUP", KeyEvent.KEYCODE_PAGE_UP));
        r.add(fn(code("↓", KeyEvent.KEYCODE_DPAD_DOWN, 1, true), "PGDN", KeyEvent.KEYCODE_PAGE_DOWN));
        r.add(fn(code("→", KeyEvent.KEYCODE_DPAD_RIGHT, 1, true), "END", KeyEvent.KEYCODE_MOVE_END));
        rows.add(r);
        r = chars("1234567890", "!@#$%^&*()");
        for (int i = 0; i < 10; i++) fn(r.get(i), "F" + (i + 1), KeyEvent.KEYCODE_F1 + i);
        rows.add(r);
        r = symbols ? chars("`~[]{}<>\\|", "") : chars("qwertyuiop", "`~[]{}<>\\|");
        fn(r.get(8), "F11", KeyEvent.KEYCODE_F11); fn(r.get(9), "F12", KeyEvent.KEYCODE_F12);
        rows.add(r);
        rows.add(symbols ? chars("@#$%&*()\"", "") : chars("asdfghjkl", "-_=+():;\""));
        r = symbols ? chars("-_=+:;'", "") : chars("zxcvbnm", "'/?!$&*");
        r.add(0, mod("⇧", SHIFT, 1.5f));
        r.add(fn(code("⌫", KeyEvent.KEYCODE_DEL, 1.5f, true), "DEL", KeyEvent.KEYCODE_FORWARD_DEL));
        rows.add(r);
        r = new ArrayList<>();
        r.add(code(symbols ? "ABC" : "#+=", SYM, 1.4f, false)); r.add(code("KBD", GLOBE, 1.1f, false));
        r.addAll(chars("/", "\\"));
        Key s = new Key(); s.label = "MAKELI"; s.text = " "; s.w = 3f; s.repeat = true; r.add(s);
        r.addAll(chars(symbols ? "?!" : ",.", symbols ? "" : "!?"));
        r.add(code("⏎", KeyEvent.KEYCODE_ENTER, 1.5f, true));
        rows.add(r);
        if (getWidth() > 0) place(getWidth(), getHeight());
    }
    private int rowHeight() {
        boolean land = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        return Look.dp(getContext(), land ? 33 : 46);
    }
    @Override protected void onMeasure(int w, int hs) {
        setMeasuredDimension(MeasureSpec.getSize(w), rowHeight() * 6 + Look.dp(getContext(), 4));
    }
    @Override protected void onSizeChanged(int w, int ht, int ow, int oh) { place(w, ht); }
    private void place(int w, int ht) {
        float y = Look.dp(getContext(), 2), rh = (ht - 2 * y) / rows.size(), unit = w / 10f;
        for (List<Key> r : rows) {
            float sum = 0; for (Key k : r) sum += k.w;
            float x = (w - sum * unit) / 2;     // the 9-key row is centred, the rest fill the width
            for (Key k : r) { k.x0 = x; k.x1 = x += k.w * unit; k.y0 = y; k.y1 = y + rh; }
            y += rh;
        }
    }

    // ---- drawing ----
    private boolean on(int m) { return mods[m] != 0; }
    private String shown(Key k) {
        if (on(FN) && k.fnLabel != null) return k.fnLabel;
        if (k.text != null && on(SHIFT)) return shifted(k);
        return k.label;
    }
    private static String shifted(Key k) {
        char c = k.text.charAt(0);
        return Character.isLetter(c) ? k.text.toUpperCase(java.util.Locale.ROOT) : Character.isDigit(c) && k.alt != null ? k.alt : k.label;
    }
    @Override protected void onDraw(Canvas c) {
        float g = Look.dp(getContext(), 2), rad = Look.dp(getContext(), 5), sp = getResources().getDisplayMetrics().density;
        p.setTextAlign(Paint.Align.CENTER);
        for (List<Key> r : rows) for (Key k : r) {
            boolean down = false;
            for (int i = 0; i < touches.size(); i++) down |= touches.valueAt(i).key == k;
            int st = k.mod >= 0 ? mods[k.mod] : 0;
            p.setStyle(Paint.Style.FILL);
            p.setColor(down || st == 2 ? accent : st == 1 ? Look.alpha(accent, 0x66) : k.tool ? 0xff0b0e14 : 0xff141922);
            c.drawRoundRect(k.x0 + g, k.y0 + g, k.x1 - g, k.y1 - g, rad, rad, p);
            if (k.tool && !down && st == 0) {
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(sp); p.setColor(Look.alpha(accent, 0x55));
                c.drawRoundRect(k.x0 + g, k.y0 + g, k.x1 - g, k.y1 - g, rad, rad, p); p.setStyle(Paint.Style.FILL);
            }
            String s = shown(k); boolean space = " ".equals(k.text);
            p.setTypeface(Typeface.MONOSPACE); p.setFakeBoldText(k.tool);
            p.setTextSize(sp * (s.length() > 2 ? 11.5f : s.length() == 2 ? 13 : 19));
            p.setColor(down || st == 2 ? 0xff000000 : space ? Look.DIM : k.tool ? accent : Look.TEXT);
            float cx = (k.x0 + k.x1) / 2, cy = (k.y0 + k.y1) / 2 - (p.ascent() + p.descent()) / 2;
            int arrow = "←↑→↓".indexOf(s);          // some phone fonts lack these
            if (arrow >= 0 && s.length() == 1) arrow(c, cx, (k.y0 + k.y1) / 2, arrow * 90, sp);
            else c.drawText(s, cx, cy + (k.alt != null ? sp * 3 : 0), p);
            if (k.alt != null && !on(FN) && !s.equals(k.alt)) {
                p.setTextSize(sp * 10); p.setColor(down ? 0xff000000 : Look.DIM);
                c.drawText(k.alt, k.x1 - g - sp * 6, k.y0 + g + sp * 10, p);
            }
        }
    }

    private void arrow(Canvas c, float x, float y, int turn, float sp) {
        c.save(); c.rotate(turn, x, y);
        p.setStrokeWidth(sp * 1.8f);
        c.drawLine(x - 6 * sp, y, x + 6 * sp, y, p);
        c.drawLine(x - 6 * sp, y, x - 2 * sp, y - 4 * sp, p); c.drawLine(x - 6 * sp, y, x - 2 * sp, y + 4 * sp, p);
        c.restore();
    }

    // ---- touches ----
    private Key at(float x, float y) {
        List<Key> row = null;
        for (List<Key> r : rows) if (row == null || y >= r.get(0).y0) row = r;
        for (Key k : row) if (x < k.x1) return k;
        return row.get(row.size() - 1);
    }
    private boolean held(int m) {
        for (int i = 0; i < touches.size(); i++) if (touches.valueAt(i).key.mod == m) return true;
        return false;
    }
    private void stop(Touch t) { if (t.timer != null) h.removeCallbacks(t.timer); t.timer = null; }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int i = e.getActionIndex(), id = e.getPointerId(i);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: case MotionEvent.ACTION_POINTER_DOWN:
                // fast typing: the previous letter counts as soon as the next finger lands
                for (int j = 0; j < touches.size(); j++) finish(touches.valueAt(j));
                press(id, at(e.getX(i), e.getY(i)));
                break;
            case MotionEvent.ACTION_UP: case MotionEvent.ACTION_POINTER_UP: {
                Touch t = touches.get(id);
                if (t != null) {
                    finish(t); touches.remove(id);
                    if (t.key.mod >= 0 && t.chord) mods[t.key.mod] = 0;
                }
                break;
            }
            case MotionEvent.ACTION_CANCEL:
                for (int j = 0; j < touches.size(); j++) stop(touches.valueAt(j));
                touches.clear();
                break;
            default: return true;
        }
        invalidate();
        return true;
    }
    private void press(int id, Key k) {
        Touch t = new Touch(); t.key = k; touches.put(id, t);
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        if (k.mod >= 0) {
            long now = android.os.SystemClock.uptimeMillis(); boolean twice = now - tapped[k.mod] < DOUBLE;
            tapped[k.mod] = now; t.done = true;
            mods[k.mod] = mods[k.mod] == 0 ? 1 : mods[k.mod] == 1 && twice ? 2 : 0;
            if (k.mod == SHIFT) auto = false;
        } else if (k.repeat) {
            fire(k); t.done = true;
            t.timer = new Runnable() { @Override public void run() { fire(k); h.postDelayed(this, REPEAT); } };
            h.postDelayed(t.timer, LONG + 60);
        } else if (k.alt != null) {
            t.timer = () -> {
                if (t.done) return;
                t.done = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); type(k.alt); invalidate();
            };
            h.postDelayed(t.timer, LONG);
        }
    }
    private void finish(Touch t) {
        stop(t);
        if (!t.done) { t.done = true; fire(t.key); }
    }
    private int meta() {
        return (on(CTRL) ? KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON : 0) | (on(ALT) ? KeyEvent.META_ALT_ON | KeyEvent.META_ALT_LEFT_ON : 0);
    }
    private void type(String s) { out.onText(s, meta()); used(); }
    private void fire(Key k) {
        if (k.code == SYM) { symbols = !symbols; build(); invalidate(); return; }
        if (k.code == GLOBE) { out.onSwitchKeyboard(); return; }
        if (on(FN) && k.fnCode != 0 || k.code != 0) {
            out.onKey(on(FN) && k.fnCode != 0 ? k.fnCode : k.code,
                    meta() | (on(SHIFT) && !auto && k.code != KeyEvent.KEYCODE_DEL && k.code != KeyEvent.KEYCODE_ENTER ? KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON : 0));
            used();
        } else type(on(SHIFT) ? shifted(k) : k.text);
    }
    /** A key was typed: one-shot modifiers end, held ones last until let go. */
    private void used() {
        for (int m = 0; m < 4; m++) {
            if (held(m)) { for (int i = 0; i < touches.size(); i++) if (touches.valueAt(i).key.mod == m) touches.valueAt(i).chord = true; }
            else if (mods[m] == 1) mods[m] = 0;
        }
        auto = false; invalidate();
    }
}
