package os.makeli.console;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;

/** Three labelled bars: battery, memory, storage. */
final class Gauges extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String[] names = {"BATTERY", "MEMORY", "STORAGE"}, texts = {"", "", ""};
    private final int[] percent = new int[3], colors = {Look.GREEN, Look.BLUE, Look.RED};

    Gauges(Context c) { super(c); p.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)); }

    void set(int i, int pc, String text) { percent[i] = Math.max(0, Math.min(100, pc)); texts[i] = text; invalidate(); }

    @Override protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), Look.dp(getContext(), 96));
    }

    @Override protected void onDraw(Canvas c) {
        float d = getResources().getDisplayMetrics().density, row = 32 * d, w = getWidth();
        p.setTextSize(11 * d);
        for (int i = 0; i < 3; i++) {
            float y = i * row + 12 * d;
            p.setTextAlign(Paint.Align.LEFT);
            p.setColor(Look.DIM);
            c.drawText(names[i], 0, y, p);
            p.setTextAlign(Paint.Align.RIGHT);
            p.setColor(Look.TEXT);
            c.drawText(texts[i], w, y, p);
            int n = 40;
            float cell = w / n;
            for (int k = 0; k < n; k++) {
                p.setColor(k * 100 < percent[i] * n ? colors[i] : Look.LINE);
                c.drawRect(k * cell, y + 6 * d, (k + 1) * cell - 2 * d, y + 11 * d, p);
            }
        }
    }
}
