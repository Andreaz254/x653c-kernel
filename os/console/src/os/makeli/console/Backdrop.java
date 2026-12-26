package os.makeli.console;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/** Background: black, a faint hexagon grid, and red and blue light from the corners. Plain dusk blue in the normal theme. */
final class Backdrop extends View {
    private final Paint glow = new Paint(), line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path grid = new Path();
    private int accent = Look.RED;
    private boolean plain;

    Backdrop(Context c) { super(c); }

    void setAccent(int a, boolean plain) { accent = a; this.plain = plain; build(getWidth(), getHeight()); invalidate(); }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { build(w, h); }

    private void build(int w, int h) {
        grid.reset();
        if (w == 0 || h == 0) return;
        float r = Look.dp(getContext(), 30), dx = r * 1.5f, dy = r * 1.732f;
        int col = 0;
        for (float x = 0; x < w + r; x += dx, col++)
            for (float y = col % 2 == 0 ? 0 : dy / 2; y < h + r; y += dy)
                for (int i = 0; i < 3; i++) {
                    double a = Math.PI / 3 * i, b = Math.PI / 3 * (i + 1);
                    grid.moveTo(x + (float) Math.cos(a) * r, y + (float) Math.sin(a) * r);
                    grid.lineTo(x + (float) Math.cos(b) * r, y + (float) Math.sin(b) * r);
                }
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(1.5f);
        line.setShader(new LinearGradient(0, 0, w, h, new int[] {
            Look.alpha(accent, 0x50), Look.alpha(Look.DIM, 0x12), Look.alpha(Look.BLUE, 0x48)}, null, Shader.TileMode.CLAMP));
    }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (plain) {
            glow.setShader(new LinearGradient(0, 0, 0, h, 0xff2b3a55, 0xff11151f, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, glow);
            return;
        }
        c.drawColor(Color.BLACK);
        glow.setShader(new RadialGradient(0, h * .1f, w * 1.1f, Look.alpha(accent, 0x55), 0, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, glow);
        glow.setShader(new RadialGradient(w, h * .9f, w * 1.1f, Look.alpha(Look.BLUE, 0x44), 0, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, glow);
        c.drawPath(grid, line);
    }
}
