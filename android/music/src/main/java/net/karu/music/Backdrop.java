package net.karu.music;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

/** The background behind every screen: a few soft blobs of the cover's colours, drifting slowly, a little brighter on the beat. */
final class Backdrop extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int a = Ui.ACCENT0, d = 0xFF2A1F55;
    private final long t0 = SystemClock.uptimeMillis();
    boolean moving = true;

    Backdrop(Context c) { super(c); }

    void colors(int accent, int deep) {
        int fa = a, fd = d;
        ValueAnimator v = ValueAnimator.ofFloat(0f, 1f); v.setDuration(900);
        ArgbEvaluator e = new ArgbEvaluator();
        v.addUpdateListener(x -> { float f = (float) x.getAnimatedValue(); a = (int) e.evaluate(f, fa, accent); d = (int) e.evaluate(f, fd, deep); invalidate(); });
        v.start();
    }

    private void blob(Canvas c, float x, float y, float r, int color, int alpha) {
        int col = (color & 0x00FFFFFF) | (Math.max(0, Math.min(255, alpha)) << 24);
        p.setShader(new RadialGradient(x, y, Math.max(1, r), col, color & 0x00FFFFFF, Shader.TileMode.CLAMP));
        c.drawCircle(x, y, r, p);
    }

    @Override protected void onDraw(Canvas c) {
        c.drawColor(Ui.BG);
        float t = (SystemClock.uptimeMillis() - t0) / 1000f, w = getWidth(), h = getHeight();
        float pulse = Player.playing ? Sound.bass * 40 : 0;
        blob(c, w * (0.2f + 0.12f * (float) Math.sin(t * 0.11)), h * (0.12f + 0.05f * (float) Math.cos(t * 0.09)), w * 0.9f, a, (int) (70 + pulse));
        blob(c, w * (0.9f + 0.1f * (float) Math.cos(t * 0.07)), h * (0.42f + 0.08f * (float) Math.sin(t * 0.08)), w * 0.8f, d, 150);
        blob(c, w * (0.35f + 0.2f * (float) Math.sin(t * 0.05 + 2)), h * (0.95f + 0.04f * (float) Math.sin(t * 0.1)), w * 0.9f, a, 38);
        if (moving) postInvalidateDelayed(50);
    }
}
