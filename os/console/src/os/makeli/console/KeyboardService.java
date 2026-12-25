package os.makeli.console;

import android.content.SharedPreferences;
import android.inputmethodservice.InputMethodService;
import android.os.SystemClock;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;

/** The hacker's keyboard: a full PC layout for any app. Nothing typed is stored. */
public final class KeyboardService extends InputMethodService implements KeyboardView.Listener,
        SharedPreferences.OnSharedPreferenceChangeListener {
    private KeyboardView view;

    @Override public void onCreate() {
        super.onCreate();
        getSharedPreferences("console", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(this);
    }
    @Override public void onDestroy() {
        getSharedPreferences("console", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(this);
        super.onDestroy();
    }
    @Override public void onSharedPreferenceChanged(SharedPreferences p, String key) {
        if (view != null) view.setAccent(Look.accent(Look.name(this)));
    }
    @Override public View onCreateInputView() {
        view = new KeyboardView(this, this);
        view.setAccent(Look.accent(Look.name(this)));
        return view;
    }
    @Override public boolean onEvaluateFullscreenMode() { return false; }

    @Override public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        if (getWindow().getWindow() != null) getWindow().getWindow().setNavigationBarColor(0xff05070a);
        if (!restarting) view.reset();
        caps();
    }
    @Override public void onFinishInputView(boolean finishing) {
        super.onFinishInputView(finishing);
        if (view != null) view.reset();
    }
    @Override public void onUpdateSelection(int os, int oe, int ns, int ne, int cs, int ce) {
        super.onUpdateSelection(os, oe, ns, ne, cs, ce);
        caps();
    }
    /** Capital at the start of a sentence, where the app asks for it. */
    private void caps() {
        InputConnection ic = getCurrentInputConnection(); EditorInfo e = getCurrentInputEditorInfo();
        if (view == null || ic == null || e == null) return;
        view.setAutoShift(e.inputType != 0 && ic.getCursorCapsMode(e.inputType) != 0);
    }

    @Override public void onText(String s, int meta) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        if (meta == 0) { ic.commitText(s, 1); return; }
        KeyEvent[] ev = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(s.toCharArray());
        if (ev == null) return;
        KeyEvent main = null;
        for (KeyEvent e : ev) if (e.getAction() == KeyEvent.ACTION_DOWN && !KeyEvent.isModifierKey(e.getKeyCode())) main = e;
        if (main != null) onKey(main.getKeyCode(), meta | main.getMetaState());
    }
    @Override public void onKey(int code, int meta) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        if (code == KeyEvent.KEYCODE_ENTER && meta == 0) {
            if (!sendDefaultEditorAction(true)) sendKeyChar('\n');
            return;
        }
        long t = SystemClock.uptimeMillis();
        int flags = KeyEvent.FLAG_SOFT_KEYBOARD | KeyEvent.FLAG_KEEP_TOUCH_MODE;
        for (int a : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP})
            ic.sendKeyEvent(new KeyEvent(t, t, a, code, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags));
    }
    @Override public void onSwitchKeyboard() {
        InputMethodManager m = getSystemService(InputMethodManager.class);
        if (m != null) m.showInputMethodPicker();
    }
}
