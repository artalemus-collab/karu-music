package net.karu.music;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Covers from signed /music/media/cover links: fetched off the main thread, kept in memory, faded in. */
final class Covers {
    private Covers() {}
    private static final ExecutorService POOL = Executors.newFixedThreadPool(4);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(24 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };

    /** The link without its signature: the same cover keeps its place in the cache when the link is re-signed. */
    static String key(String url) { int q = url == null ? -1 : url.indexOf('?'); return q < 0 ? String.valueOf(url) : url.substring(0, q); }

    static void into(ImageView v, String url) {
        if (url == null || url.isEmpty()) { v.setTag(null); v.setImageDrawable(null); return; }
        String k = key(url);
        if (k.equals(v.getTag()) && v.getDrawable() != null) return;
        v.setTag(k);
        Bitmap b = CACHE.get(k);
        if (b != null) { v.setImageBitmap(b); v.setAlpha(1f); return; }
        v.setImageDrawable(null);
        get(url, bm -> {
            if (bm == null || !k.equals(v.getTag())) return;
            v.setAlpha(0f); v.setImageBitmap(bm); v.animate().alpha(1f).setDuration(260).start();
        });
    }

    static void get(String url, Consumer<Bitmap> then) {
        String k = key(url);
        Bitmap b = CACHE.get(k);
        if (b != null) { then.accept(b); return; }
        POOL.execute(() -> {
            Bitmap bm = Api.cover(url);
            if (bm != null) {
                if (bm.getWidth() > 600) bm = Bitmap.createScaledBitmap(bm, 600, Math.max(1, 600 * bm.getHeight() / bm.getWidth()), true);
                CACHE.put(k, bm);
            }
            final Bitmap f = bm;
            MAIN.post(() -> then.accept(f));
        });
    }

    /** Two colours of a cover for the theme: the liveliest one and a deep one. */
    static int[] colors(Bitmap b) {
        if (b == null) return null;
        Bitmap s = Bitmap.createScaledBitmap(b, 24, 24, true);
        float best = -1; int lively = 0; long r = 0, g = 0, bl = 0; int n = 0;
        float[] hsv = new float[3];
        for (int y = 0; y < 24; y++) for (int x = 0; x < 24; x++) {
            int c = s.getPixel(x, y);
            Color.colorToHSV(c, hsv);
            float score = hsv[1] * (1f - Math.abs(hsv[2] - 0.75f));
            if (score > best) { best = score; lively = c; }
            r += Color.red(c); g += Color.green(c); bl += Color.blue(c); n++;
        }
        Color.colorToHSV(lively, hsv);
        if (hsv[1] < 0.25f) { hsv[1] = 0.18f; }                    // a grey cover: a quiet accent
        hsv[1] = Math.min(1f, Math.max(hsv[1], 0.45f)); hsv[2] = Math.max(hsv[2], 0.85f);
        int accent = Color.HSVToColor(hsv);
        int avg = Color.rgb((int) (r / n), (int) (g / n), (int) (bl / n));
        Color.colorToHSV(avg, hsv); hsv[2] = Math.min(hsv[2], 0.35f); hsv[1] = Math.min(1f, hsv[1] * 1.2f);
        return new int[]{accent, Color.HSVToColor(hsv)};
    }
}
