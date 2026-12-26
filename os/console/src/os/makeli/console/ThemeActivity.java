package os.makeli.console;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** "Phone theme" in Android's settings: colours for this user only. */
public final class ThemeActivity extends Activity {
    private static final String[][] ROWS = {
        {"red", "Red", "MAKELI colors"}, {"green", "Green", "MAKELI colors"}, {"blue", "Blue", "MAKELI colors"},
        {Look.NORMAL, "Normal", "Original look of the phone, no added colors"}};
    private LinearLayout list;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setFitsSystemWindows(true);
        ScrollView s = new ScrollView(this);
        s.addView(list);
        setContentView(s);
        show();
    }

    private void show() {
        list.removeAllViews();
        int s = Look.dp(this, 20);
        TextView title = text("Phone theme", 24, Look.TEXT);
        title.setPadding(s, s, s, 0);
        list.addView(title);
        TextView note = text("Only for this user. Open apps close when you change to or from Normal.", 14, Look.DIM);
        note.setPadding(s, s / 4, s, s / 2);
        list.addView(note);
        String now = Look.name(this);
        for (String[] r : ROWS) {
            LinearLayout row = row(r[1], r[2]);
            View dot = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(r[0].equals(now) ? Look.accent(r[0]) : 0);
            g.setStroke(Look.dp(this, 2), Look.accent(r[0]));
            dot.setBackground(g);
            row.addView(dot, 0, new LinearLayout.LayoutParams(Look.dp(this, 22), Look.dp(this, 22)));
            row.setContentDescription(r[1] + (r[0].equals(now) ? ", selected" : ""));
            row.setOnClickListener(v -> { if (!r[0].equals(Look.name(this))) { Look.set(this, r[0]); show(); } });
        }
        row("Home screen", "Choose MAKELI or the phone's original home screen")
                .setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_HOME_SETTINGS)));
    }

    private LinearLayout row(String name, String about) {
        int s = Look.dp(this, 20);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(s, s / 2, s, s / 2);
        row.setMinimumHeight(Look.dp(this, 64));
        android.util.TypedValue t = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, t, true);
        row.setBackgroundResource(t.resourceId);
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(text(name, 17, Look.TEXT));
        words.addView(text(about, 13, Look.DIM));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
        p.leftMargin = s;
        row.addView(words, p);
        list.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    private TextView text(String s, float size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }
}
