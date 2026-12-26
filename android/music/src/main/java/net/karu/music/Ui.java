package net.karu.music;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Colours, type, shapes and the small animations every screen uses. */
final class Ui {
    private Ui() {}
    static final int BG = 0xFF08090E, SURF = 0x14FFFFFF, SURF2 = 0x24FFFFFF, LINE = 0x1AFFFFFF, TEXT = 0xFFF5F6FA, DIM = 0xFFA3A8BC,
            FAINT = 0xFF686E85, RED = 0xFFFF5C7A, ACCENT0 = 0xFFFFD54A;
    static int accent = ACCENT0, deep = 0xFF2A1F55;
    static final Typeface BOLD = Typeface.create("sans-serif", Typeface.BOLD), MED = Typeface.create("sans-serif-medium", Typeface.NORMAL),
            REG = Typeface.create("sans-serif", Typeface.NORMAL), BLACK = Typeface.create("sans-serif-black", Typeface.NORMAL),
            CONDENSED = Typeface.create("sans-serif-condensed", Typeface.BOLD);
    static float density = 3;

    static int dp(float v) { return Math.round(v * density); }

    static TextView text(Context c, String s, float sp, int color, Typeface tf) {
        TextView t = new TextView(c); t.setText(s); t.setTextSize(sp); t.setTextColor(color); t.setTypeface(tf); t.setIncludeFontPadding(true);
        return t;
    }
    static TextView line(Context c, String s, float sp, int color, Typeface tf) {
        TextView t = text(c, s, sp, color, tf); t.setSingleLine(true); t.setEllipsize(TextUtils.TruncateAt.END); return t;
    }

    static GradientDrawable round(int color, float r) { GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(r)); return d; }
    static GradientDrawable stroke(int fill, int line, float r) { GradientDrawable d = round(fill, r); d.setStroke(dp(1), line); return d; }
    static GradientDrawable grad(int a, int b, float r, GradientDrawable.Orientation o) {
        GradientDrawable d = new GradientDrawable(o, new int[]{a, b}); d.setCornerRadius(dp(r)); return d;
    }
    static Drawable ripple(Drawable content, float r) { return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, round(Color.WHITE, r)); }

    static int alpha(int c, int a) { return (c & 0x00FFFFFF) | (a << 24); }
    static int mix(int a, int b, float t) {
        return Color.argb(Math.round(Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * t), Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t), Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }
    /** Dark text on a light accent, light on a dark one. */
    static int on(int c) { return (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000 > 150 ? 0xFF0B0C12 : 0xFFFFFFFF; }

    static LinearLayout.LayoutParams lp(int w, int h) { return new LinearLayout.LayoutParams(w, h); }
    static LinearLayout.LayoutParams lp(int w, int h, float weight, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h, weight); p.setMargins(dp(l), dp(t), dp(r), dp(b)); return p;
    }
    static FrameLayout.LayoutParams flp(int w, int h, int gravity) { return new FrameLayout.LayoutParams(w, h, gravity); }

    static LinearLayout col(Context c) { LinearLayout l = new LinearLayout(c); l.setOrientation(LinearLayout.VERTICAL); return l; }
    static LinearLayout row(Context c) { LinearLayout l = new LinearLayout(c); l.setOrientation(LinearLayout.HORIZONTAL); l.setGravity(Gravity.CENTER_VERTICAL); return l; }

    static HorizontalScrollView hscroll(Context c, View inner) {
        HorizontalScrollView h = new HorizontalScrollView(c); h.setHorizontalScrollBarEnabled(false); h.setClipToPadding(false);
        h.setOverScrollMode(View.OVER_SCROLL_NEVER); h.addView(inner); return h;
    }

    static ImageView image(Context c, float radius) {
        ImageView v = new ImageView(c); v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        v.setBackground(grad(alpha(accent, 0x55), alpha(deep, 0xAA), radius, GradientDrawable.Orientation.TL_BR));
        clip(v, radius); return v;
    }
    static ImageView circle(Context c) {
        ImageView v = new ImageView(c); v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable d = new GradientDrawable(); d.setShape(GradientDrawable.OVAL); d.setColor(SURF2); v.setBackground(d);
        v.setOutlineProvider(new ViewOutlineProvider() { @Override public void getOutline(View view, Outline o) { o.setOval(0, 0, view.getWidth(), view.getHeight()); } });
        v.setClipToOutline(true); return v;
    }
    static void clip(View v, float radius) {
        final float r = dp(radius);
        v.setOutlineProvider(new ViewOutlineProvider() { @Override public void getOutline(View view, Outline o) { o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), r); } });
        v.setClipToOutline(true);
    }

    // ---------------- motion ----------------
    /** Shrinks a little under the finger, springs back. */
    static <T extends View> T press(T v) {
        v.setOnTouchListener((x, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) x.animate().setStartDelay(0).scaleX(0.95f).scaleY(0.95f).setDuration(90).start();
            else if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL)
                x.animate().setStartDelay(0).scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(new OvershootInterpolator(3f)).start();
            return false;
        });
        return v;
    }

    /** Fades in and slides up, after a delay (staggered lists). */
    static void rise(View v, int delay) {
        v.setAlpha(0f); v.setTranslationY(dp(18));
        v.animate().alpha(1f).translationY(0).setStartDelay(delay).setDuration(420).setInterpolator(new DecelerateInterpolator(2.2f)).start();
    }

    static void pop(View v) {
        v.animate().cancel(); v.setScaleX(0.6f); v.setScaleY(0.6f);
        v.animate().setStartDelay(0).scaleX(1f).scaleY(1f).setDuration(420).setInterpolator(new OvershootInterpolator(4f)).start();
    }

    /** A pulsing placeholder while something loads. */
    static View shimmer(Context c, int h, float r) {
        View v = new View(c); v.setBackground(round(SURF, r));
        ValueAnimator a = ValueAnimator.ofFloat(0.35f, 1f); a.setDuration(800); a.setRepeatMode(ValueAnimator.REVERSE); a.setRepeatCount(ValueAnimator.INFINITE);
        a.addUpdateListener(x -> v.setAlpha((float) x.getAnimatedValue()));
        v.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View x) { a.start(); }
            @Override public void onViewDetachedFromWindow(View x) { a.cancel(); }
        });
        v.setLayoutParams(new ViewGroup.LayoutParams(-1, dp(h)));
        return v;
    }

    static String mmss(int ms) { int s = Math.max(0, ms / 1000); return (s / 60) + ":" + String.format("%02d", s % 60); }
}
