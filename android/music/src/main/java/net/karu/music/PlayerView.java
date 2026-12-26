package net.karu.music;

import android.annotation.SuppressLint;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/** The player, sliding up over the app: the cover (or the lyrics), the song, the controls; a fractal behind it all. */
@SuppressLint("ViewConstructor")
final class PlayerView extends FrameLayout {
    private final MainActivity m;
    private boolean open;
    private Fractal fractal;
    private final View shade;
    private final LinearLayout content, top;
    private final FrameLayout stage;
    private final ImageView cover, like, playBtn, glow;
    private final TextView source, title, artist, tNow, tLen, timerNote;
    private final Seek seek;
    private final ScrollView lyricsScroll;
    private final LinearLayout lyricsBox;
    private final TextView[] actLabels = new TextView[5];
    private boolean showLyrics, hiddenCover;
    private String lyricsFor = "", shownKey = "";
    private JSONArray lines;
    private int lineNow = -1;

    PlayerView(MainActivity a) {
        super(a);
        m = a;
        setBackgroundColor(Ui.BG);
        setClickable(true);
        setVisibility(INVISIBLE);
        shade = new View(a);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x66000000, 0x11000000, 0x22000000, 0xCC000000}));
        addView(shade, new LayoutParams(-1, -1));

        content = Ui.col(a); content.setPadding(Ui.dp(24), 0, Ui.dp(24), 0);
        addView(content, new LayoutParams(-1, -1));

        top = Ui.row(a);
        top.addView(m.icon(Glyph.K.DOWN, 26, v -> close()), Ui.lp(Ui.dp(46), Ui.dp(46)));
        LinearLayout mid = Ui.col(a); mid.setGravity(Gravity.CENTER);
        TextView from = Ui.text(a, "PLAYING FROM", 10, Ui.DIM, Ui.BOLD); from.setLetterSpacing(0.18f); mid.addView(from);
        source = Ui.line(a, "", 13, Ui.TEXT, Ui.MED); source.setGravity(Gravity.CENTER); mid.addView(source, Ui.lp(-1, -2));
        top.addView(mid, Ui.lp(0, -2, 1, 6, 0, 6, 0));
        top.addView(m.icon(Glyph.K.MORE, 24, v -> more()), Ui.lp(Ui.dp(46), Ui.dp(46)));
        content.addView(top, Ui.lp(-1, -2));

        // the stage: the cover, or the lyrics
        stage = new FrameLayout(a);
        glow = new ImageView(a); glow.setBackground(radial(Ui.accent)); glow.setAlpha(0.55f);
        stage.addView(glow, new LayoutParams(-1, -1));
        cover = Ui.image(a, 22); cover.setElevation(Ui.dp(24));
        stage.addView(cover, new LayoutParams(-1, -1, Gravity.CENTER));
        lyricsScroll = new ScrollView(a); lyricsScroll.setVerticalScrollBarEnabled(false); lyricsScroll.setVisibility(GONE);
        lyricsScroll.setFadingEdgeLength(Ui.dp(60)); lyricsScroll.setVerticalFadingEdgeEnabled(true);
        lyricsBox = Ui.col(a); lyricsBox.setPadding(0, Ui.dp(120), 0, Ui.dp(200));
        lyricsScroll.addView(lyricsBox);
        stage.addView(lyricsScroll, new LayoutParams(-1, -1));
        content.addView(stage, Ui.lp(-1, 0, 1, 0, 18, 0, 18));
        stage.addOnLayoutChangeListener((v, l, t, r, b2, ol, ot, or, ob) -> {   // the cover: the biggest square that fits
            int side = Math.min(r - l, b2 - t);
            LayoutParams cp = (LayoutParams) cover.getLayoutParams();
            if (side > 0 && cp.width != side) { cp.width = side; cp.height = side; cp.gravity = Gravity.CENTER; cover.post(() -> cover.setLayoutParams(cp)); }
        });
        gestures();

        LinearLayout row = Ui.row(a);
        LinearLayout names = Ui.col(a);
        title = Ui.line(a, "", 24, Ui.TEXT, Ui.BOLD); title.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE); title.setMarqueeRepeatLimit(-1); title.setSelected(true);
        artist = Ui.line(a, "", 16, Ui.DIM, Ui.REG);
        artist.setOnClickListener(v -> { JSONObject t = Player.track(); if (t != null && !t.optString("artistId").isEmpty()) { close(); m.go(() -> m.screens.artist(t.optString("artistId"), t.optString("artist"))); } });
        names.addView(title); names.addView(artist);
        row.addView(names, Ui.lp(0, -2, 1, 0, 0, 10, 0));
        row.addView(m.icon(Glyph.K.PLUS, 28, v -> { if (Player.track() != null) m.addToPlaylist(null); }), Ui.lp(Ui.dp(50), Ui.dp(50)));   // quick add to a playlist
        like = m.icon(Glyph.K.HEART, 28, v -> love());
        row.addView(like, Ui.lp(Ui.dp(50), Ui.dp(50)));
        content.addView(row, Ui.lp(-1, -2));

        seek = new Seek(a);
        content.addView(seek, Ui.lp(-1, Ui.dp(28), 0, 0, 10, 0, 0));
        LinearLayout times = Ui.row(a);
        tNow = Ui.text(a, "0:00", 12, Ui.DIM, Ui.MED); tLen = Ui.text(a, "", 12, Ui.DIM, Ui.MED); tLen.setGravity(Gravity.END);
        times.addView(tNow, Ui.lp(0, -2, 1, 0, 0, 0, 0)); times.addView(tLen, Ui.lp(0, -2, 1, 0, 0, 0, 0));
        content.addView(times);

        LinearLayout ctl = Ui.row(a); ctl.setGravity(Gravity.CENTER);
        ctl.addView(m.icon(Glyph.K.LESS, 26, v -> { Player.send(m, Player.DOWN); m.snack("Less of that"); nudge(-1); }), Ui.lp(0, Ui.dp(56), 1, 0, 0, 0, 0));
        ctl.addView(m.icon(Glyph.K.PREV, 30, v -> { Player.send(m, Player.PREV); nudge(1); }), Ui.lp(0, Ui.dp(56), 1, 0, 0, 0, 0));
        playBtn = new ImageView(a); playBtn.setPadding(Ui.dp(22), Ui.dp(22), Ui.dp(22), Ui.dp(22));
        playBtn.setOnClickListener(v -> { Player.send(m, Player.TOGGLE); Ui.pop(v); });
        Ui.press(playBtn); playBtn.setElevation(Ui.dp(10));
        ctl.addView(playBtn, Ui.lp(Ui.dp(76), Ui.dp(76), 0, 8, 0, 8, 0));
        ctl.addView(m.icon(Glyph.K.NEXT, 30, v -> { Player.send(m, Player.NEXT); nudge(-1); }), Ui.lp(0, Ui.dp(56), 1, 0, 0, 0, 0));
        ctl.addView(m.icon(Glyph.K.RADIO, 26, v -> { m.play(MainActivity.cmd("radio"), "Radio: more like this"); }), Ui.lp(0, Ui.dp(56), 1, 0, 0, 0, 0));
        content.addView(ctl, Ui.lp(-1, -2, 0, 0, 10, 0, 0));

        LinearLayout acts = Ui.row(a);
        Glyph.K[] ic = {Glyph.K.LYRICS, Glyph.K.QUEUE, Glyph.K.VISUAL, Glyph.K.SOUND, Glyph.K.MOON};
        String[] nm = {"Lyrics", "Up next", "Picture", "Sound", "Sleep"};
        Runnable[] go = {this::toggleLyrics, m::queueSheet, m::visualSheet, m::soundSheet, m::timerSheet};
        for (int i = 0; i < 5; i++) {
            final int k = i;
            LinearLayout it = Ui.col(a); it.setGravity(Gravity.CENTER);
            ImageView iv = new ImageView(a); iv.setImageDrawable(new Glyph(ic[i], Ui.DIM)); it.addView(iv, Ui.lp(Ui.dp(22), Ui.dp(22)));
            TextView t = Ui.text(a, nm[i], 11, Ui.DIM, Ui.MED); actLabels[i] = t; it.addView(t, Ui.lp(-2, -2, 0, 0, 4, 0, 0));
            it.setOnClickListener(v -> { Ui.pop(iv); go[k].run(); });
            it.setBackground(Ui.ripple(Ui.round(0, 14), 14));
            acts.addView(it, Ui.lp(0, Ui.dp(56), 1, 0, 0, 0, 0));
        }
        content.addView(acts, Ui.lp(-1, -2, 0, 0, 14, 0, 0));
        timerNote = Ui.text(a, "", 12, Ui.accent, Ui.MED); timerNote.setGravity(Gravity.CENTER);
        content.addView(timerNote, Ui.lp(-1, -2, 0, 0, 2, 0, 0));
        insets(m.topInset, m.bottomInset);
        theme(Ui.accent, Ui.deep);
    }

    void insets(int t, int b) { content.setPadding(Ui.dp(24), t + Ui.dp(6), Ui.dp(24), b + Ui.dp(14)); }

    private static GradientDrawable radial(int c) {
        GradientDrawable g = new GradientDrawable(); g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        g.setColors(new int[]{Ui.alpha(c, 0x99), Ui.alpha(c, 0x00)}); g.setGradientRadius(Ui.dp(220)); return g;
    }

    void theme(int accent, int deep) {
        playBtn.setBackground(Ui.round(accent, 38));
        playBtn.setImageDrawable(new Glyph(Player.playing ? Glyph.K.PAUSE : Glyph.K.PLAY, Ui.on(accent)));
        glow.setBackground(radial(accent));
        seek.invalidate();
        timerNote.setTextColor(accent);
        setBackgroundColor(Ui.mix(Ui.BG, deep, 0.35f));
        if (fractal != null) fractal.colors(accent, deep);
    }

    // ---------------- open / close ----------------
    boolean isOpen() { return open; }

    void open() {
        if (open) return;
        open = true; setVisibility(VISIBLE); m.backdrop.moving = false;
        setTranslationY(getHeight() == 0 ? m.getResources().getDisplayMetrics().heightPixels : getHeight());
        animate().translationY(0).setDuration(460).setInterpolator(MainActivity.EASE).withEndAction(this::visualChanged).start();
        refresh(); startFrames();
    }

    void close() {
        if (!open) return;
        open = false; stopVisual(); m.backdrop.moving = true; m.backdrop.invalidate();
        animate().translationY(getHeight()).setDuration(380).setInterpolator(MainActivity.EASE).withEndAction(() -> setVisibility(INVISIBLE)).start();
        postDelayed(this::putAway, 600);   // the animation may be cut short (the app left meanwhile): it goes anyway
    }

    /** A closed player out of sight for sure. */
    private void putAway() { if (!open) { animate().cancel(); setTranslationY(getHeight() == 0 ? m.getResources().getDisplayMetrics().heightPixels : getHeight()); setVisibility(INVISIBLE); } }

    void back() { if (showLyrics) toggleLyrics(); else close(); }
    void pause() { stopVisual(); }
    void resume() { if (open) visualChanged(); else putAway(); }

    // ---------------- the moving picture ----------------
    void visualChanged() {
        if (!open) return;
        int k = m.visualKind();
        if (k < 0) { stopVisual(); setCoverHidden(false); return; }
        if (fractal == null) {
            fractal = new Fractal(m);
            fractal.colors(Ui.accent, Ui.deep);
            fractal.setAlpha(0f);
            addView(fractal, 0, new LayoutParams(-1, -1));
            fractal.animate().alpha(1f).setDuration(900).start();
            fractal.setOnClickListener(v -> { if (hiddenCover) setCoverHidden(false); });
        }
        fractal.kind = k; fractal.intensity = m.visualIntensity();
        setBackgroundColor(0xFF000000);
        setCoverHidden(m.visualFull());
    }

    private void stopVisual() {
        if (fractal != null) { Fractal f = fractal; fractal = null; f.onPause(); removeView(f); }
        theme(Ui.accent, Ui.deep);
    }

    private void setCoverHidden(boolean h) {
        hiddenCover = h;
        float a = h ? 0f : 1f;
        cover.animate().alpha(showLyrics ? 0 : a).scaleX(h ? 0.85f : 1f).scaleY(h ? 0.85f : 1f).setDuration(500).start();
        glow.animate().alpha(h ? 0f : 0.55f).setDuration(500).start();
        shade.animate().alpha(h ? 0.4f : 1f).setDuration(500).start();
    }

    // the cover breathes with the bass, the glow follows
    private final Runnable frame = new Runnable() { @Override public void run() {
        if (!open) return;
        if (fractal == null) Sound.breathe(SystemClock.uptimeMillis(), Player.playing);
        float b = Player.playing ? Math.min(1f, Sound.bass) : 0;
        if (!hiddenCover && !showLyrics && cover.getAnimation() == null) { float s = 1f + 0.025f * b; cover.setScaleX(s); cover.setScaleY(s); }
        glow.setScaleX(1f + 0.12f * b); glow.setScaleY(1f + 0.12f * b);
        if (showLyrics) syncLyrics();
        postDelayed(this, 33);
    } };
    private void startFrames() { removeCallbacks(frame); post(frame); }

    // ---------------- the song ----------------
    void refresh() {
        JSONObject s = Player.state, t = Player.track();
        source.setText(s == null ? "" : s.optString("source"));
        title.setText(t == null ? "Nothing yet" : t.optString("title"));
        artist.setText(t == null ? "Press play for a mix made for you" : t.optString("artist") + (t.optString("album").isEmpty() ? "" : "  ·  " + t.optString("album")));
        boolean liked = t != null && t.optBoolean("liked");
        like.setImageDrawable(new Glyph(liked ? Glyph.K.HEART_ON : Glyph.K.HEART, liked ? Ui.RED : Ui.TEXT));
        playBtn.setImageDrawable(new Glyph(Player.playing ? Glyph.K.PAUSE : Player.preparing ? Glyph.K.DISC : Glyph.K.PLAY, Ui.on(Ui.accent)));
        String key = t == null ? "" : (s.optInt("seq") + ":" + t.optString("id"));
        if (!key.equals(shownKey)) {
            boolean first = shownKey.isEmpty(); shownKey = key;
            if (t != null) Covers.into(cover, t.optString("coverUrl"));
            if (!first && open && !showLyrics) { cover.setScaleX(0.92f); cover.setScaleY(0.92f); cover.animate().scaleX(1f).scaleY(1f).setDuration(500).setInterpolator(new OvershootInterpolator(1.6f)).start(); }
            if (showLyrics) loadLyrics();
        } else if (t != null) Covers.into(cover, t.optString("coverUrl"));
        long left = Player.sleepAt == 0 ? 0 : Player.sleepAt - SystemClock.elapsedRealtime();
        timerNote.setText(Player.sleepEnd ? "☾ stops after this song" : left > 0 ? "☾ stops in " + Math.max(1, (left + 59999) / 60000) + " min" : Player.problem);
        timerNote.setTextColor(Player.sleepEnd || left > 0 ? Ui.accent : Ui.RED);
    }

    void progress(int pos, int len) {
        if (!open) return;
        if (!seek.dragging) seek.set(pos, len);
        tNow.setText(Ui.mmss(seek.dragging ? seek.value() : pos)); tLen.setText(len > 0 ? Ui.mmss(len) : "");
    }

    private void love() {
        JSONObject t = Player.track(); if (t == null) return;
        if (t.optBoolean("liked")) { m.send(MainActivity.cmd("unlike"), "Taken out of your likes"); }
        else { Player.send(m, Player.LOVE); burst(); }
        Ui.pop(like);
    }

    /** A heart that floats up from the cover. */
    private void burst() {
        ImageView h = new ImageView(m); h.setImageDrawable(new Glyph(Glyph.K.HEART_ON, Ui.RED));
        int sz = Ui.dp(96);
        LayoutParams lp = new LayoutParams(sz, sz, Gravity.CENTER); stage.addView(h, lp);
        h.setScaleX(0.2f); h.setScaleY(0.2f); h.setAlpha(0f);
        h.animate().scaleX(1.1f).scaleY(1.1f).alpha(1f).setDuration(260).setInterpolator(new OvershootInterpolator(3f))
                .withEndAction(() -> h.animate().translationY(-Ui.dp(80)).alpha(0f).setDuration(520).withEndAction(() -> stage.removeView(h)).start()).start();
        JSONObject t = Player.track();
        try { if (t != null) t.put("liked", true); } catch (Exception ignored) {}
        refresh();
    }

    private void nudge(int dir) {
        if (showLyrics || hiddenCover) return;
        cover.animate().translationX(Ui.dp(40) * dir).alpha(0.4f).setDuration(140).withEndAction(() -> {
            cover.setTranslationX(-Ui.dp(40) * dir);
            cover.animate().translationX(0).alpha(1f).setDuration(320).setInterpolator(MainActivity.EASE).start();
        }).start();
    }

    @SuppressLint("ClickableViewAccessibility")
    private void gestures() {
        GestureDetector g = new GestureDetector(m, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onDoubleTap(MotionEvent e) { if (!showLyrics) { JSONObject t = Player.track(); if (t != null && !t.optBoolean("liked")) { Player.send(m, Player.LOVE); } burst(); } return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) { if (hiddenCover) setCoverHidden(false); else if (fractal != null && m.visualFull()) setCoverHidden(true); return true; }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (a == null || showLyrics) return false;
                float dx = b.getX() - a.getX(), dy = b.getY() - a.getY();
                if (Math.abs(dx) > Math.abs(dy) && Math.abs(dx) > Ui.dp(60)) {
                    if (dx < 0) { Player.send(m, Player.NEXT); nudge(-1); } else { Player.send(m, Player.PREV); nudge(1); }
                    return true;
                }
                if (dy > Ui.dp(120) && Math.abs(dy) > Math.abs(dx)) { close(); return true; }
                return false;
            }
        });
        cover.setOnTouchListener((v, e) -> g.onTouchEvent(e));
    }

    private void more() {
        JSONObject t = Player.track();
        if (t == null) return;
        LinearLayout b = m.sheet(null);
        LinearLayout head = Ui.row(m);
        ImageView c = Ui.image(m, 12); Covers.into(c, t.optString("coverUrl")); head.addView(c, Ui.lp(Ui.dp(56), Ui.dp(56)));
        LinearLayout tx = Ui.col(m);
        tx.addView(Ui.line(m, t.optString("title"), 18, Ui.TEXT, Ui.BOLD)); tx.addView(Ui.line(m, t.optString("artist"), 14, Ui.DIM, Ui.REG));
        head.addView(tx, Ui.lp(0, -2, 1, 14, 0, 0, 0));
        b.addView(head, Ui.lp(-1, -2, 0, 0, 0, 0, 12));
        b.addView(m.option(Glyph.K.LIST, "Add to a playlist", null, false, v -> m.addToPlaylist(null)));
        b.addView(m.option(Glyph.K.RADIO, "Radio from this song", "Replaces what comes next with songs like it", false, v -> { m.play(MainActivity.cmd("radio"), "Radio started"); m.closeSheet(); }));
        b.addView(m.option(Glyph.K.MIX, "Mix of this artist", null, false, v -> { m.play(MainActivity.cmd("play_mix", "id", "artist:" + t.optString("artistId")), "Playing " + t.optString("artist")); m.closeSheet(); }));
        if (!t.optString("artistId").isEmpty()) b.addView(m.option(Glyph.K.USER, "Go to " + t.optString("artist"), null, false, v -> { m.closeSheet(); close(); m.go(() -> m.screens.artist(t.optString("artistId"), t.optString("artist"))); }));
        if (!t.optString("albumId").isEmpty()) b.addView(m.option(Glyph.K.DISC, "Go to the album", t.optString("album"), false, v -> { m.closeSheet(); close(); m.go(() -> m.screens.album(t.optString("albumId"))); }));
        b.addView(m.option(Glyph.K.CLOSE, "Never play this again", "It won't come up on its own any more", false, v -> { m.send(MainActivity.cmd("dislike"), "Never again"); m.closeSheet(); }));
        b.addView(m.option(Glyph.K.SHARE, "Share", null, false, v -> { m.closeSheet(); m.share(t); }));
    }

    // ---------------- lyrics ----------------
    private void toggleLyrics() {
        showLyrics = !showLyrics;
        actLabels[0].setTextColor(showLyrics ? Ui.accent : Ui.DIM);
        if (showLyrics) {
            lyricsScroll.setVisibility(VISIBLE); lyricsScroll.setAlpha(0f); lyricsScroll.setTranslationY(Ui.dp(30));
            lyricsScroll.animate().alpha(1f).translationY(0).setDuration(380).setInterpolator(MainActivity.EASE).start();
            cover.animate().alpha(0f).scaleX(0.8f).scaleY(0.8f).setDuration(300).start();
            glow.animate().alpha(0.2f).setDuration(300).start();
            loadLyrics();
        } else {
            lyricsScroll.animate().alpha(0f).translationY(Ui.dp(30)).setDuration(260).withEndAction(() -> lyricsScroll.setVisibility(GONE)).start();
            cover.animate().alpha(hiddenCover ? 0f : 1f).scaleX(1f).scaleY(1f).setDuration(380).setInterpolator(new OvershootInterpolator(1.2f)).start();
            glow.animate().alpha(hiddenCover ? 0f : 0.55f).setDuration(300).start();
        }
    }

    private void loadLyrics() {
        JSONObject t = Player.track();
        if (t == null) return;
        String id = t.optString("id");
        if (id.equals(lyricsFor)) return;
        lyricsFor = id; lines = null; lineNow = -1;
        lyricsBox.removeAllViews();
        lyricsBox.addView(Ui.text(m, "Looking for the words…", 20, Ui.DIM, Ui.BOLD));
        m.get("/lite/v1/lyrics?id=" + Api.enc(id), r -> {
            if (!id.equals(lyricsFor)) return;
            lyricsBox.removeAllViews();
            JSONArray l = Api.arr(r, "lines");
            if (l.length() == 0) { lyricsBox.addView(Ui.text(m, "No lyrics for this song.\nJust listen ♪", 24, Ui.DIM, Ui.BOLD)); return; }
            lines = r.optBoolean("synced") ? l : null;
            for (int i = 0; i < l.length(); i++) {
                JSONObject ln = l.optJSONObject(i);
                String s = ln.optString("text");
                TextView tv = Ui.text(m, s.isEmpty() ? "♪" : s, 24, lines == null ? Ui.TEXT : Ui.alpha(Ui.TEXT, 0x66), Ui.BOLD);
                tv.setPadding(0, Ui.dp(7), 0, Ui.dp(7)); tv.setPivotX(0);
                if (lines != null) { double at = ln.optDouble("t", -1); tv.setOnClickListener(v -> { if (at >= 0) { Player.seek((int) (at * 1000)); lineNow = -1; } }); }
                lyricsBox.addView(tv);
                if (i < 12) Ui.rise(tv, 30 * i);
            }
            String src = r.optString("source");
            lyricsBox.addView(Ui.text(m, src.equals("lrclib") ? "Lyrics: lrclib.net" : "", 12, Ui.FAINT, Ui.REG), Ui.lp(-1, -2, 0, 0, 30, 0, 0));
        }, e -> { lyricsBox.removeAllViews(); lyricsBox.addView(Ui.text(m, "Couldn't get the lyrics: " + e, 16, Ui.DIM, Ui.REG)); });
    }

    private void syncLyrics() {
        if (lines == null) return;
        double pos = Player.position() / 1000.0 + 0.25;
        int k = -1;
        for (int i = 0; i < lines.length(); i++) { double at = lines.optJSONObject(i).optDouble("t", 0); if (at <= pos) k = i; else break; }
        if (k == lineNow || k >= lyricsBox.getChildCount()) return;
        if (lineNow >= 0 && lineNow < lyricsBox.getChildCount()) { TextView o = (TextView) lyricsBox.getChildAt(lineNow); o.setTextColor(Ui.alpha(Ui.TEXT, 0x66)); o.animate().scaleX(1f).scaleY(1f).setDuration(300).start(); }
        lineNow = k;
        if (k < 0) return;
        TextView n = (TextView) lyricsBox.getChildAt(k);
        n.setTextColor(Ui.TEXT); n.animate().scaleX(1.06f).scaleY(1.06f).setDuration(300).start();
        int y = n.getTop() - lyricsScroll.getHeight() / 3;
        lyricsScroll.smoothScrollTo(0, Math.max(0, y));
    }

    // ---------------- the seek bar ----------------
    private final class Seek extends View {
        boolean dragging; private int pos, len; private float frac, grow;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Seek(android.content.Context c) { super(c); }
        void set(int pos, int len) { this.pos = pos; this.len = len; frac = len > 0 ? Math.min(1f, pos / (float) len) : 0; invalidate(); }
        int value() { return (int) (frac * len); }
        @Override protected void onDraw(Canvas c) {
            float h = getHeight() / 2f, th = Ui.dp(4 + 2 * grow), w = getWidth(), r = th / 2;
            p.setColor(0x33FFFFFF); c.drawRoundRect(new RectF(0, h - r, w, h + r), r, r, p);
            p.setColor(Ui.accent); c.drawRoundRect(new RectF(0, h - r, Math.max(th, w * frac), h + r), r, r, p);
            p.setColor(0xFFFFFFFF); c.drawCircle(Math.max(r, w * frac), h, Ui.dp(6 + 3 * grow), p);
            if (dragging && grow < 1) { grow = Math.min(1, grow + 0.2f); invalidate(); }
            else if (!dragging && grow > 0) { grow = Math.max(0, grow - 0.15f); invalidate(); }
        }
        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (len <= 0) return false;
            frac = Math.max(0, Math.min(1, e.getX() / getWidth()));
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN: dragging = true; getParent().requestDisallowInterceptTouchEvent(true); break;
                case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL: dragging = false; Player.seek(value()); break;
            }
            tNow.setText(Ui.mmss(value()));
            invalidate(); return true;
        }
    }
}
