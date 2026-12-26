package net.karu.music;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/** The app's icons, drawn on a 24-unit grid with round strokes. */
final class Glyph extends Drawable {
    enum K { PLAY, PAUSE, NEXT, PREV, HEART, HEART_ON, LESS, SHUFFLE, LYRICS, QUEUE, VISUAL, SOUND, MORE, DOWN, BACK, SEARCH, HOME,
        LIBRARY, LIST, USER, RADIO, PLUS, MOON, SHARE, CLOSE, CHECK, MIX, DISC, BELL, SAVE, SAVED, IDEA, UPLOAD, PEOPLE, FADE }
    private final K k;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    Glyph(K k, int color) {
        this.k = k;
        p.setColor(color); p.setStrokeWidth(2f); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
    }
    Glyph color(int c) { p.setColor(c); invalidateSelf(); return this; }

    @Override public void draw(Canvas c) {
        float s = Math.min(getBounds().width(), getBounds().height()) / 24f;
        c.save();
        c.translate(getBounds().left + (getBounds().width() - 24 * s) / 2, getBounds().top + (getBounds().height() - 24 * s) / 2);
        c.scale(s, s);
        p.setStyle(Paint.Style.STROKE);
        path.reset();
        switch (k) {
            case PLAY: fill(); tri(8, 5, 19, 12, 8, 19); c.drawPath(path, p); break;
            case PAUSE: fill(); c.drawRoundRect(new RectF(6, 5, 10, 19), 1.2f, 1.2f, p); c.drawRoundRect(new RectF(14, 5, 18, 19), 1.2f, 1.2f, p); break;
            case NEXT: fill(); tri(5, 6, 15, 12, 5, 18); c.drawPath(path, p); c.drawRoundRect(new RectF(16, 6, 18.5f, 18), 1, 1, p); break;
            case PREV: fill(); tri(19, 6, 9, 12, 19, 18); c.drawPath(path, p); c.drawRoundRect(new RectF(5.5f, 6, 8, 18), 1, 1, p); break;
            case HEART_ON: fill(); heart(); c.drawPath(path, p); break;
            case HEART: heart(); c.drawPath(path, p); break;
            case LESS: c.drawCircle(12, 12, 8.5f, p); c.drawLine(8, 12, 16, 12, p); break;
            case SHUFFLE:
                path.moveTo(3, 7); path.lineTo(7, 7); path.cubicTo(11, 7, 13, 17, 17, 17); path.lineTo(21, 17);
                path.moveTo(3, 17); path.lineTo(7, 17); path.cubicTo(11, 17, 13, 7, 17, 7); path.lineTo(21, 7);
                path.moveTo(18.5f, 4.5f); path.lineTo(21, 7); path.lineTo(18.5f, 9.5f);
                path.moveTo(18.5f, 14.5f); path.lineTo(21, 17); path.lineTo(18.5f, 19.5f);
                c.drawPath(path, p); break;
            case LYRICS:
                path.moveTo(5, 5); path.lineTo(19, 5); path.quadTo(20, 5, 20, 6); path.lineTo(20, 15); path.quadTo(20, 16, 19, 16);
                path.lineTo(11, 16); path.lineTo(7, 19.5f); path.lineTo(7, 16); path.lineTo(5, 16); path.quadTo(4, 16, 4, 15); path.lineTo(4, 6); path.quadTo(4, 5, 5, 5);
                c.drawPath(path, p); c.drawLine(8, 9, 16, 9, p); c.drawLine(8, 12.5f, 13, 12.5f, p); break;
            case QUEUE: c.drawLine(4, 6, 20, 6, p); c.drawLine(4, 11, 20, 11, p); c.drawLine(4, 16, 12, 16, p); fill(); tri(15, 14, 20, 17, 15, 20); c.drawPath(path, p); break;
            case VISUAL:
                path.moveTo(12, 3); path.quadTo(13, 11, 21, 12); path.quadTo(13, 13, 12, 21); path.quadTo(11, 13, 3, 12); path.quadTo(11, 11, 12, 3);
                c.drawPath(path, p); c.drawCircle(19, 5, 1.2f, p); break;
            case SOUND:
                c.drawLine(6, 4, 6, 20, p); c.drawLine(12, 4, 12, 20, p); c.drawLine(18, 4, 18, 20, p);
                fill(); c.drawCircle(6, 14, 2.4f, p); c.drawCircle(12, 8, 2.4f, p); c.drawCircle(18, 15, 2.4f, p); break;
            case MORE: fill(); c.drawCircle(5, 12, 1.8f, p); c.drawCircle(12, 12, 1.8f, p); c.drawCircle(19, 12, 1.8f, p); break;
            case DOWN: path.moveTo(6, 9); path.lineTo(12, 15); path.lineTo(18, 9); c.drawPath(path, p); break;
            case BACK: path.moveTo(15, 5); path.lineTo(8, 12); path.lineTo(15, 19); c.drawPath(path, p); break;
            case SEARCH: c.drawCircle(10.5f, 10.5f, 6.5f, p); c.drawLine(15.5f, 15.5f, 20, 20, p); break;
            case HOME:
                path.moveTo(4, 11); path.lineTo(12, 4); path.lineTo(20, 11); path.moveTo(6, 9.5f); path.lineTo(6, 20); path.lineTo(18, 20); path.lineTo(18, 9.5f);
                path.moveTo(10, 20); path.lineTo(10, 14); path.lineTo(14, 14); path.lineTo(14, 20); c.drawPath(path, p); break;
            case LIBRARY: c.drawLine(5, 4, 5, 20, p); c.drawLine(9.5f, 4, 9.5f, 20, p); c.drawLine(14, 5, 19, 19.5f, p); break;
            case LIST:
                c.drawLine(4, 6, 16, 6, p); c.drawLine(4, 11, 16, 11, p); c.drawLine(4, 16, 10, 16, p);
                c.drawLine(19, 17, 19, 9, p); c.drawLine(19, 9, 21.5f, 10, p); fill(); c.drawCircle(16.8f, 17.5f, 2.3f, p); break;
            case USER: c.drawCircle(12, 8, 4, p); path.moveTo(4, 20.5f); path.cubicTo(5, 15, 19, 15, 20, 20.5f); c.drawPath(path, p); break;
            case RADIO:
                fill(); c.drawCircle(12, 12, 2.2f, p); p.setStyle(Paint.Style.STROKE);
                c.drawArc(new RectF(6.5f, 6.5f, 17.5f, 17.5f), 135, 90, false, p); c.drawArc(new RectF(6.5f, 6.5f, 17.5f, 17.5f), -45, 90, false, p);
                c.drawArc(new RectF(2.5f, 2.5f, 21.5f, 21.5f), 140, 80, false, p); c.drawArc(new RectF(2.5f, 2.5f, 21.5f, 21.5f), -40, 80, false, p); break;
            case PLUS: c.drawLine(12, 5, 12, 19, p); c.drawLine(5, 12, 19, 12, p); break;
            case MOON:
                path.addCircle(12, 12, 8, Path.Direction.CW); Path cut = new Path(); cut.addCircle(16.5f, 8.5f, 7, Path.Direction.CW);
                path.op(cut, Path.Op.DIFFERENCE); c.drawPath(path, p); break;
            case SHARE:
                c.drawCircle(18, 5.5f, 2.5f, p); c.drawCircle(6, 12, 2.5f, p); c.drawCircle(18, 18.5f, 2.5f, p);
                c.drawLine(8.2f, 10.8f, 15.8f, 6.7f, p); c.drawLine(8.2f, 13.2f, 15.8f, 17.3f, p); break;
            case CLOSE: c.drawLine(6, 6, 18, 18, p); c.drawLine(18, 6, 6, 18, p); break;
            case CHECK: path.moveTo(5, 12.5f); path.lineTo(10, 17.5f); path.lineTo(19, 7); c.drawPath(path, p); break;
            case MIX: c.drawCircle(9, 12, 6, p); c.drawCircle(15, 12, 6, p); break;
            case DISC: c.drawCircle(12, 12, 8.5f, p); c.drawCircle(12, 12, 2.5f, p); break;
            case BELL:
                path.moveTo(6, 16); path.lineTo(6, 11); path.cubicTo(6, 3, 18, 3, 18, 11); path.lineTo(18, 16); path.lineTo(19.5f, 18); path.lineTo(4.5f, 18); path.close();
                path.moveTo(10, 20.5f); path.quadTo(12, 22.5f, 14, 20.5f); c.drawPath(path, p); break;
            case SAVE: c.drawLine(12, 4, 12, 15, p); path.moveTo(7.5f, 10.5f); path.lineTo(12, 15); path.lineTo(16.5f, 10.5f); c.drawPath(path, p); c.drawLine(5, 19.5f, 19, 19.5f, p); break;
            case SAVED: path.moveTo(5, 12.5f); path.lineTo(9.5f, 17); path.lineTo(19, 7.5f); c.drawPath(path, p); c.drawLine(5, 20, 19, 20, p); break;
            case IDEA:
                c.drawLine(9, 17, 15, 17, p); c.drawLine(10, 20.5f, 14, 20.5f, p);
                path.moveTo(8.5f, 13.9f); path.cubicTo(4, 10, 7, 3, 12, 3); path.cubicTo(17, 3, 20, 10, 15.5f, 13.9f); path.lineTo(15.5f, 17); path.lineTo(8.5f, 17); path.close(); c.drawPath(path, p); break;
            case UPLOAD: c.drawLine(12, 16, 12, 5, p); path.moveTo(7.5f, 9.5f); path.lineTo(12, 5); path.lineTo(16.5f, 9.5f); c.drawPath(path, p); c.drawLine(5, 19.5f, 19, 19.5f, p); break;
            case PEOPLE:
                c.drawCircle(9, 8.5f, 3.2f, p); c.drawCircle(16.5f, 9.5f, 2.6f, p);
                path.moveTo(3, 19.5f); path.cubicTo(3.8f, 15.2f, 14.2f, 15.2f, 15, 19.5f); path.moveTo(14.5f, 15.2f); path.cubicTo(17.5f, 14.6f, 20.5f, 15.9f, 21, 19.5f); c.drawPath(path, p); break;
            case FADE: path.moveTo(3, 17); path.cubicTo(8, 17, 9, 7, 14, 7); path.moveTo(10, 17); path.cubicTo(15, 17, 16, 7, 21, 7); c.drawPath(path, p); break;
        }
        c.restore();
    }

    private void fill() { p.setStyle(Paint.Style.FILL); }
    private void tri(float a, float b, float c2, float d, float e, float f) { path.moveTo(a, b); path.lineTo(c2, d); path.lineTo(e, f); path.close(); }
    private void heart() {
        path.moveTo(12, 20); path.cubicTo(5, 15, 2.5f, 11.5f, 4.3f, 7.8f); path.cubicTo(6.2f, 4.6f, 10.2f, 5, 12, 8.2f);
        path.cubicTo(13.8f, 5, 17.8f, 4.6f, 19.7f, 7.8f); path.cubicTo(21.5f, 11.5f, 19, 15, 12, 20); path.close();
    }

    @Override public void setAlpha(int a) { p.setAlpha(a); }
    @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
