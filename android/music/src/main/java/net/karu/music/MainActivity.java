package net.karu.music;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Karu Music: Home (a welcome with mixes made for you, moods, Radio Karu), Library (artists sorted your way, albums,
 * genres, likes, search), Playlists (your own and made-for-you ones) and You; the player slides up over them, with
 * lyrics, the queue, the sound, a sleep timer and a fractal that moves with the music.
 */
public class MainActivity extends Activity {
    static final ExecutorService IO = Executors.newFixedThreadPool(3);
    final Handler main = new Handler(Looper.getMainLooper());
    static final PathInterpolator EASE = new PathInterpolator(0.2f, 0f, 0f, 1f);
    SharedPreferences prefs;

    FrameLayout root, pages, sheetHost;
    Backdrop backdrop;
    LinearLayout nav; View navPill; final TextView[] navLabels = new TextView[4]; final ImageView[] navIcons = new ImageView[4];
    LinearLayout mini; ImageView miniCover, miniPlay; TextView miniTitle, miniArtist; View miniProgress;
    TextView snack;
    PlayerView player;
    Pages screens;
    int tab;
    private final Deque<Runnable> back = new ArrayDeque<>();
    private Runnable current;
    private String colorsFor = "";
    int topInset, bottomInset;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Api.init(this); Sound.init(this); Crash.install(this);
        Ui.density = getResources().getDisplayMetrics().density;
        prefs = getSharedPreferences("karu_ui", MODE_PRIVATE);
        getWindow().setStatusBarColor(0); getWindow().setNavigationBarColor(0);
        getWindow().setDecorFitsSystemWindows(false);
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        root = new FrameLayout(this);
        backdrop = new Backdrop(this);
        root.addView(backdrop, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        root.setOnApplyWindowInsetsListener((v, i) -> {
            boolean moved = topInset != i.getSystemWindowInsetTop() || bottomInset != i.getSystemWindowInsetBottom();
            topInset = i.getSystemWindowInsetTop(); bottomInset = i.getSystemWindowInsetBottom();
            if (moved && current != null && pages != null) main.post(() -> { current.run(); fade(); });   // the page again, clear of the status bar
            if (nav != null) { nav.setPadding(0, Ui.dp(6), 0, bottomInset + Ui.dp(6)); }
            if (player != null) player.insets(topInset, bottomInset);
            if (sheetHost != null) sheetHost.setPadding(0, topInset, 0, 0);
            return i;
        });
        screens = new Pages(this);
        if (Api.signedIn()) { showApp(); Crash.sendLeftover(this); Notices.schedule(this); openNotice(getIntent()); } else showSetup();
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); if (Api.signedIn() && nav != null) openNotice(i); }

    /** A tapped notice: the playlist it's about. */
    private void openNotice(Intent i) {
        String ref = i == null ? null : i.getStringExtra("noticeRef");
        if (ref == null) return;
        i.removeExtra("noticeRef");
        if (player != null && player.isOpen()) player.back();
        if (!ref.isEmpty() && "playlist".equals(i.getStringExtra("noticeKind"))) { tab(2); go(() -> screens.playlist(ref)); }
        else noticesSheet();
    }

    void checkNotices() { IO.execute(() -> { int n = Notices.check(this); if (n >= 0) main.post(() -> screens.showUnread(n)); }); }

    @Override protected void onResume() {
        super.onResume(); backdrop.moving = true; backdrop.invalidate();
        Player.listener = this::refresh;
        if (Api.signedIn()) { loadState(); checkNotices(); }
        main.post(tick);
        if (player != null) player.resume();   // (a closed player is put away there, if its closing was cut short)
    }
    @Override protected void onPause() { Player.listener = null; main.removeCallbacks(tick); backdrop.moving = false; if (player != null) player.pause(); super.onPause(); }

    @Override public void onBackPressed() {
        if (sheetHost != null && sheetHost.getChildCount() > 0) { closeSheet(); return; }
        if (player != null && player.isOpen()) { player.back(); return; }
        if (!back.isEmpty()) { current = back.pop(); current.run(); slide(false); return; }
        if (tab != 0 && nav != null) { tab(0); return; }
        super.onBackPressed();
    }

    private final Runnable tick = new Runnable() { @Override public void run() { progress(); main.postDelayed(this, 500); } };

    // ---------------- sign in ----------------
    private void showSetup() {
        clearShell();
        LinearLayout c = Ui.col(this); c.setPadding(Ui.dp(28), Ui.dp(96), Ui.dp(28), Ui.dp(24));
        TextView logo = Ui.text(this, "Karu\nMusic", 52, Ui.TEXT, Ui.BLACK); logo.setLineSpacing(0, 0.9f); c.addView(logo);
        TextView sub = Ui.text(this, "Your music, your own profile. It learns what you love as you listen.", 17, Ui.DIM, Ui.REG);
        c.addView(sub, Ui.lp(-1, -2, 0, 0, 16, 0, 36));
        c.addView(Ui.text(this, "Paste the invite you were sent (https://…#…). It's your personal key: keep it to yourself.", 14, Ui.FAINT, Ui.REG), Ui.lp(-1, -2, 0, 0, 0, 0, 10));
        EditText e = field("https://… #…"); e.setSingleLine(false); e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        c.addView(e);
        TextView msg = Ui.text(this, "", 14, Ui.RED, Ui.REG); c.addView(msg, Ui.lp(-1, -2, 0, 0, 10, 0, 0));
        c.addView(pill("Connect", true, v -> {
            String[] inv = Api.parseInvite(e.getText().toString());
            if (inv == null) { msg.setText("That doesn't look like an invite."); return; }
            msg.setTextColor(Ui.DIM); msg.setText("Connecting…");
            Api.save(inv[0], inv[1]);
            IO.execute(() -> {
                try { Api.get("/lite/v1/me"); main.post(this::showApp); }
                catch (Exception ex) { Api.signOut(); main.post(() -> { msg.setTextColor(Ui.RED); msg.setText("Couldn't connect: " + ex.getMessage()); }); }
            });
        }), Ui.lp(-1, Ui.dp(54), 0, 0, 16, 0, 0));
        root.addView(c, new FrameLayout.LayoutParams(-1, -1));
        for (int i = 0; i < c.getChildCount(); i++) Ui.rise(c.getChildAt(i), 80 * i);
    }

    private void clearShell() { while (root.getChildCount() > 1) root.removeViewAt(1); nav = null; mini = null; player = null; sheetHost = null; }

    // ---------------- the shell ----------------
    void showApp() {
        clearShell();
        pages = new FrameLayout(this);
        root.addView(pages, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout bottom = Ui.col(this);
        mini = buildMini();
        bottom.addView(mini, Ui.lp(-1, Ui.dp(64), 0, 10, 0, 10, 6));
        nav = buildNav();
        bottom.addView(nav, Ui.lp(-1, -2));
        bottom.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xF208090E, 0xE608090E, 0x0008090E}));
        bottom.setPadding(0, Ui.dp(18), 0, 0);
        root.addView(bottom, Ui.flp(-1, -2, Gravity.BOTTOM));

        player = new PlayerView(this);
        root.addView(player, new FrameLayout.LayoutParams(-1, -1));
        snack = Ui.text(this, "", 14, 0xFF0B0C12, Ui.MED); snack.setPadding(Ui.dp(18), Ui.dp(11), Ui.dp(18), Ui.dp(11));
        snack.setBackground(Ui.round(0xFFF5F6FA, 22)); snack.setAlpha(0f); snack.setElevation(Ui.dp(8));
        FrameLayout.LayoutParams sp = Ui.flp(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL); sp.bottomMargin = Ui.dp(160);
        root.addView(snack, sp);
        sheetHost = new FrameLayout(this);
        root.addView(sheetHost, new FrameLayout.LayoutParams(-1, -1));
        root.requestApplyInsets();
        tab(tab);
        refresh();
        Updater.check(this, false, v -> screens.showUpdate());
    }

    private LinearLayout buildMini() {
        LinearLayout m = Ui.row(this); m.setPadding(Ui.dp(8), 0, Ui.dp(6), 0);
        m.setBackground(Ui.round(0xE61A1C26, 18)); m.setElevation(Ui.dp(6)); Ui.clip(m, 18);
        FrameLayout wrap = new FrameLayout(this);
        miniCover = Ui.image(this, 10);
        wrap.addView(miniCover, new FrameLayout.LayoutParams(Ui.dp(46), Ui.dp(46)));
        m.addView(wrap, Ui.lp(Ui.dp(46), Ui.dp(46)));
        LinearLayout t = Ui.col(this);
        miniTitle = Ui.line(this, "", 15, Ui.TEXT, Ui.MED); miniArtist = Ui.line(this, "", 13, Ui.DIM, Ui.REG);
        t.addView(miniTitle); t.addView(miniArtist);
        m.addView(t, Ui.lp(0, -2, 1, 12, 0, 8, 0));
        miniPlay = icon(Glyph.K.PLAY, 26, v -> { Player.send(this, Player.TOGGLE); Ui.pop(v); });
        m.addView(miniPlay, Ui.lp(Ui.dp(46), Ui.dp(46)));
        m.addView(icon(Glyph.K.NEXT, 24, v -> { Player.send(this, Player.NEXT); Ui.pop(v); }), Ui.lp(Ui.dp(46), Ui.dp(46)));
        m.setOnClickListener(v -> player.open());
        // the progress, a thin line along the bottom
        FrameLayout holder = new FrameLayout(this);
        miniProgress = new View(this); miniProgress.setBackgroundColor(Ui.accent); miniProgress.setPivotX(0); miniProgress.setScaleX(0);
        holder.addView(miniProgress, new FrameLayout.LayoutParams(-1, Ui.dp(2), Gravity.BOTTOM));
        m.setOnTouchListener(new View.OnTouchListener() {
            float y0;
            @Override public boolean onTouch(View v, android.view.MotionEvent e) {
                if (e.getAction() == android.view.MotionEvent.ACTION_DOWN) y0 = e.getRawY();
                if (e.getAction() == android.view.MotionEvent.ACTION_UP && y0 - e.getRawY() > Ui.dp(40)) { player.open(); return true; }
                return false;
            }
        });
        return wrapMini(m, holder);
    }

    private LinearLayout wrapMini(LinearLayout card, FrameLayout bar) {
        // the card with its progress line laid over its lower edge
        FrameLayout f = new FrameLayout(this);
        f.addView(card, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(-1, Ui.dp(2), Gravity.BOTTOM); bl.leftMargin = Ui.dp(16); bl.rightMargin = Ui.dp(16);
        f.addView(bar, bl);
        LinearLayout l = Ui.col(this); l.addView(f, Ui.lp(-1, -1)); l.setVisibility(View.GONE);
        return l;
    }

    private LinearLayout buildNav() {
        LinearLayout n = Ui.row(this);
        FrameLayout frame = new FrameLayout(this);
        String[] names = {"Home", "Library", "Playlists", "You"};
        Glyph.K[] icons = {Glyph.K.HOME, Glyph.K.LIBRARY, Glyph.K.LIST, Glyph.K.USER};
        LinearLayout items = Ui.row(this);
        for (int i = 0; i < 4; i++) {
            final int k = i;
            LinearLayout it = Ui.col(this); it.setGravity(Gravity.CENTER);
            ImageView ic = new ImageView(this); ic.setImageDrawable(new Glyph(icons[i], Ui.DIM)); navIcons[i] = ic;
            it.addView(ic, Ui.lp(Ui.dp(24), Ui.dp(24)));
            TextView t = Ui.text(this, names[i], 11, Ui.DIM, Ui.MED); t.setGravity(Gravity.CENTER); navLabels[i] = t;
            it.addView(t, Ui.lp(-2, -2, 0, 0, 3, 0, 0));
            it.setOnClickListener(v -> { if (tab == k) screens.reload(k); tab(k); });
            items.addView(it, Ui.lp(0, Ui.dp(52), 1, 0, 0, 0, 0));
        }
        navPill = new View(this); navPill.setBackground(Ui.round(Ui.alpha(Ui.accent, 0x2A), 16));
        frame.addView(navPill, new FrameLayout.LayoutParams(Ui.dp(64), Ui.dp(52), Gravity.START | Gravity.CENTER_VERTICAL));
        frame.addView(items, new FrameLayout.LayoutParams(-1, -2));
        n.addView(frame, Ui.lp(-1, -2));
        n.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> movePill(false));
        return n;
    }

    private void movePill(boolean animate) {
        if (nav == null || navPill == null || nav.getWidth() == 0) return;
        float w = nav.getWidth() / 4f, x = w * tab + (w - Ui.dp(64)) / 2f;
        if (animate) navPill.animate().translationX(x).setDuration(380).setInterpolator(EASE).start(); else navPill.setTranslationX(x);
        for (int i = 0; i < 4; i++) {
            int c = i == tab ? Ui.TEXT : Ui.FAINT;
            navLabels[i].setTextColor(c);
            navIcons[i].setImageDrawable(new Glyph(new Glyph.K[]{Glyph.K.HOME, Glyph.K.LIBRARY, Glyph.K.LIST, Glyph.K.USER}[i], i == tab ? Ui.accent : Ui.FAINT));
        }
    }

    void tab(int k) {
        boolean changed = k != tab; tab = k; back.clear();
        current = () -> screens.tab(tab);
        current.run();
        fade();
        movePill(true);
        if (changed) Ui.pop(navIcons[k]);
    }

    /** Opens a new page on top (back returns). */
    void go(Runnable build) {
        if (current != null) back.push(current);
        current = build; build.run(); slide(true);
    }

    private View leaving;
    /** Puts a page in place: the old one goes on leaving when the new one comes in. */
    void setPage(View v) {
        // pages from before the last one go now: one whose leaving animation was cut short (the app left at that
        // moment, two taps at once) would otherwise stay behind the new page for good
        while (pages.getChildCount() > 1) pages.removeViewAt(0);
        leaving = pages.getChildCount() > 0 ? pages.getChildAt(pages.getChildCount() - 1) : null;
        pages.addView(v, new FrameLayout.LayoutParams(-1, -1));
    }
    /** Takes a leaving page away once its animation has had its time, whether the animation ended or not. */
    private void dropLater(View out) { main.postDelayed(() -> { if (out.getParent() == pages && pages.getChildCount() > 1 && pages.indexOfChild(out) < pages.getChildCount() - 1) pages.removeView(out); }, 450); }
    private void slide(boolean forward) {
        View in = pages.getChildAt(pages.getChildCount() - 1), out = leaving; leaving = null;
        float d = Ui.dp(48) * (forward ? 1 : -1);
        in.setAlpha(0f); in.setTranslationX(d);
        in.animate().alpha(1f).translationX(0).setDuration(340).setInterpolator(EASE).start();
        if (out != null && out != in) { out.animate().alpha(0f).translationX(-d * 0.6f).setDuration(240).setInterpolator(EASE).withEndAction(() -> pages.removeView(out)).start(); dropLater(out); }
    }
    private void fade() {
        View in = pages.getChildAt(pages.getChildCount() - 1), out = leaving; leaving = null;
        in.setAlpha(0f); in.setScaleX(0.985f); in.setScaleY(0.985f);
        in.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(300).setInterpolator(EASE).start();
        if (out != null && out != in) { out.animate().alpha(0f).setDuration(180).withEndAction(() -> pages.removeView(out)).start(); dropLater(out); }
    }

    /** A scrolling page; returns its column. */
    LinearLayout scrollPage() {
        ScrollView sv = new ScrollView(this); sv.setVerticalScrollBarEnabled(false); sv.setClipToPadding(false); sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout c = Ui.col(this); c.setPadding(0, topInset + Ui.dp(8), 0, Ui.dp(190) + bottomInset);
        sv.addView(c); setPage(sv);
        return c;
    }

    // ---------------- the state ----------------
    void loadState() {
        if (Player.state != null) { refresh(); return; }
        IO.execute(() -> { try { JSONObject s = Api.get("/lite/v1/state"); Player.state = s; main.post(this::refresh); } catch (Exception e) { Player.problem = String.valueOf(e.getMessage()); main.post(this::refresh); } });
    }

    void refresh() {
        if (mini == null) return;
        JSONObject t = Player.track();
        boolean has = t != null;
        if (has && mini.getVisibility() != View.VISIBLE) { mini.setVisibility(View.VISIBLE); Ui.rise(mini, 0); }
        if (has) {
            miniTitle.setText(t.optString("title")); miniArtist.setText(t.optString("artist"));
            Covers.into(miniCover, t.optString("coverUrl"));
            miniPlay.setImageDrawable(new Glyph(Player.playing ? Glyph.K.PAUSE : Glyph.K.PLAY, Ui.TEXT));
            String key = Covers.key(t.optString("coverUrl"));
            if (!key.equals(colorsFor)) {
                colorsFor = key;
                Covers.get(t.optString("coverUrl"), b -> { int[] c = Covers.colors(b); if (c != null && key.equals(colorsFor)) theme(c[0], c[1]); });
            }
        }
        if (player != null) player.refresh();
        progress();
    }

    private void theme(int accent, int deep) {
        Ui.accent = accent; Ui.deep = deep;
        backdrop.colors(accent, deep);
        if (miniProgress != null) miniProgress.setBackgroundColor(accent);
        if (navPill != null) navPill.setBackground(Ui.round(Ui.alpha(accent, 0x2A), 16));
        movePill(false);
        if (player != null) player.theme(accent, deep);
    }

    private void progress() {
        int len = Player.length(), pos = Player.position();
        if (miniProgress != null) miniProgress.setScaleX(len > 0 ? Math.min(1f, pos / (float) len) : 0f);
        if (player != null) player.progress(pos, len);
    }

    // ---------------- doing things ----------------
    static JSONObject cmd(String name, Object... kv) {
        JSONObject o = new JSONObject();
        try { o.put("cmd", name); for (int i = 0; i + 1 < kv.length; i += 2) o.put((String) kv[i], kv[i + 1]); } catch (Exception ignored) {}
        return o;
    }
    void play(JSONObject c) { play(c, null); }
    void play(JSONObject c, String say) {
        Player.cmd(this, c, true);
        if (say != null) snack(say);
    }
    void send(JSONObject c, String say) { Player.cmd(this, c, false); if (say != null) snack(say); }

    void get(String path, Consumer<JSONObject> ok, Consumer<String> err) {
        IO.execute(() -> {
            try { JSONObject r = Api.get(path); main.post(() -> ok.accept(r)); }
            catch (Exception e) { main.post(() -> { if (err != null) err.accept(String.valueOf(e.getMessage())); else snack(String.valueOf(e.getMessage())); }); }
        });
    }
    void post(String method, String path, JSONObject body, Consumer<JSONObject> ok) {
        IO.execute(() -> {
            try { JSONObject r = Api.req(method, path, body); main.post(() -> { if (ok != null) ok.accept(r); }); }
            catch (Exception e) { main.post(() -> snack(String.valueOf(e.getMessage()))); }
        });
    }

    void snack(String s) {
        if (snack == null) return;
        snack.setText(s); snack.animate().cancel();
        snack.setTranslationY(Ui.dp(20)); snack.setAlpha(0f);
        snack.animate().setStartDelay(0).alpha(1f).translationY(0).setDuration(260).setInterpolator(EASE)
                .withEndAction(() -> snack.animate().alpha(0f).translationY(Ui.dp(10)).setStartDelay(1800).setDuration(300).start()).start();
    }

    void ask(String title, String hint, String start, Consumer<String> then) {
        EditText e = field(hint); if (start != null) { e.setText(start); e.setSelection(start.length()); }
        FrameLayout f = new FrameLayout(this); f.setPadding(Ui.dp(20), Ui.dp(8), Ui.dp(20), 0); f.addView(e);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(title).setView(f)
                .setPositiveButton("OK", (d, w) -> { String s = e.getText().toString().trim(); if (!s.isEmpty()) then.accept(s); })
                .setNegativeButton("Cancel", null).show();
    }

    // ---------------- building blocks ----------------
    EditText field(String hint) {
        EditText e = new EditText(this); e.setHint(hint); e.setHintTextColor(Ui.FAINT); e.setTextColor(Ui.TEXT); e.setTextSize(16);
        e.setSingleLine(true); e.setBackground(Ui.round(Ui.SURF2, 16)); e.setPadding(Ui.dp(16), Ui.dp(13), Ui.dp(16), Ui.dp(13));
        return e;
    }

    TextView pill(String s, boolean primary, View.OnClickListener l) {
        TextView b = Ui.text(this, s, 15, primary ? Ui.on(Ui.accent) : Ui.TEXT, Ui.BOLD); b.setGravity(Gravity.CENTER);
        b.setPadding(Ui.dp(20), Ui.dp(12), Ui.dp(20), Ui.dp(12));
        b.setBackground(Ui.ripple(Ui.round(primary ? Ui.accent : Ui.SURF2, 26), 26));
        b.setOnClickListener(l); return Ui.press(b);
    }
    TextView pill(Glyph.K icon, String s, boolean primary, View.OnClickListener l) {
        TextView b = pill(s, primary, l);
        Glyph g = new Glyph(icon, primary ? Ui.on(Ui.accent) : Ui.TEXT); g.setBounds(0, 0, Ui.dp(18), Ui.dp(18));
        b.setCompoundDrawables(g, null, null, null); b.setCompoundDrawablePadding(Ui.dp(8)); return b;
    }
    TextView chip(String s, boolean on, View.OnClickListener l) {
        TextView c = Ui.text(this, s, 14, on ? Ui.on(Ui.accent) : Ui.TEXT, on ? Ui.BOLD : Ui.MED);
        c.setPadding(Ui.dp(14), Ui.dp(8), Ui.dp(14), Ui.dp(8));
        c.setBackground(Ui.ripple(on ? Ui.round(Ui.accent, 18) : Ui.stroke(Ui.SURF, Ui.LINE, 18), 18));
        c.setOnClickListener(l); return Ui.press(c);
    }
    ImageView icon(Glyph.K k, int size, View.OnClickListener l) {
        ImageView v = new ImageView(this); v.setImageDrawable(new Glyph(k, Ui.TEXT));
        int pad = Ui.dp(Math.max(6, (46 - size) / 2f)); v.setPadding(pad, pad, pad, pad);
        GradientDrawable mask = new GradientDrawable(); mask.setShape(GradientDrawable.OVAL); mask.setColor(0xFFFFFFFF);
        v.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), null, mask));
        v.setOnClickListener(l); return v;
    }

    // ---------------- sheets ----------------
    private LinearLayout sheetBody; private TextView sheetTitle;
    LinearLayout sheet(String title) {
        if (sheetHost.getChildCount() == 2 && sheetBody != null && sheetHost.getChildAt(1).getTranslationY() == 0) {   // one is open: change it in place
            sheetBody.removeAllViews();
            sheetTitle.setText(title == null ? "" : title); sheetTitle.setVisibility(title == null ? View.GONE : View.VISIBLE);
            return sheetBody;
        }
        closeSheetNow();
        View dim = new View(this); dim.setBackgroundColor(0x99000000); dim.setAlpha(0f); dim.setOnClickListener(v -> closeSheet());
        sheetHost.addView(dim, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout panel = Ui.col(this); panel.setBackground(Ui.round(0xFF15171F, 28)); panel.setPadding(Ui.dp(20), Ui.dp(10), Ui.dp(20), Ui.dp(20) + bottomInset);
        panel.setClickable(true); panel.setElevation(Ui.dp(16));
        View grip = new View(this); grip.setBackground(Ui.round(0x44FFFFFF, 3));
        LinearLayout.LayoutParams gl = Ui.lp(Ui.dp(40), Ui.dp(5)); gl.gravity = Gravity.CENTER_HORIZONTAL; gl.bottomMargin = Ui.dp(14);
        panel.addView(grip, gl);
        sheetTitle = Ui.text(this, title == null ? "" : title, 22, Ui.TEXT, Ui.BOLD); sheetTitle.setVisibility(title == null ? View.GONE : View.VISIBLE);
        panel.addView(sheetTitle, Ui.lp(-1, -2, 0, 0, 0, 0, 12));
        ScrollView sv = new ScrollView(this); sv.setVerticalScrollBarEnabled(false);
        LinearLayout body = Ui.col(this); sv.addView(body); sheetBody = body;
        panel.addView(sv, Ui.lp(-1, -2));
        FrameLayout.LayoutParams pl = Ui.flp(-1, -2, Gravity.BOTTOM);
        sheetHost.addView(panel, pl);
        int maxH = (int) (getResources().getDisplayMetrics().heightPixels * 0.78);
        sv.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> { if (b - t > maxH) { sv.getLayoutParams().height = maxH; sv.requestLayout(); } });
        dim.animate().alpha(1f).setDuration(250).start();
        panel.setTranslationY(getResources().getDisplayMetrics().heightPixels);
        panel.animate().translationY(0).setDuration(420).setInterpolator(EASE).start();
        return body;
    }
    void closeSheet() {
        if (sheetHost == null || sheetHost.getChildCount() < 2) return;
        View dim = sheetHost.getChildAt(0), panel = sheetHost.getChildAt(1);
        dim.animate().alpha(0f).setDuration(220).start();
        panel.animate().translationY(panel.getHeight() + Ui.dp(40)).setDuration(260).setInterpolator(new DecelerateInterpolator()).withEndAction(this::closeSheetNow).start();
    }
    private void closeSheetNow() { if (sheetHost != null) sheetHost.removeAllViews(); sheetBody = null; }

    /** A row in a sheet: an icon, a label and a line under it. */
    View option(Glyph.K k, String label, String sub, boolean on, View.OnClickListener l) {
        LinearLayout r = Ui.row(this); r.setPadding(Ui.dp(12), Ui.dp(12), Ui.dp(12), Ui.dp(12));
        r.setBackground(Ui.ripple(Ui.round(on ? Ui.alpha(Ui.accent, 0x26) : 0x00000000, 16), 16));
        if (k != null) { ImageView i = new ImageView(this); i.setImageDrawable(new Glyph(k, on ? Ui.accent : Ui.TEXT)); r.addView(i, Ui.lp(Ui.dp(22), Ui.dp(22), 0, 0, 0, 14, 0)); }
        LinearLayout t = Ui.col(this);
        t.addView(Ui.line(this, label, 16, on ? Ui.accent : Ui.TEXT, Ui.MED));
        if (sub != null && !sub.isEmpty()) t.addView(Ui.line(this, sub, 13, Ui.DIM, Ui.REG));
        r.addView(t, Ui.lp(0, -2, 1, 0, 0, 0, 0));
        if (on) { ImageView c = new ImageView(this); c.setImageDrawable(new Glyph(Glyph.K.CHECK, Ui.accent)); r.addView(c, Ui.lp(Ui.dp(20), Ui.dp(20))); }
        r.setOnClickListener(l); return r;
    }

    void queueSheet() {
        LinearLayout b = sheet("Up next");
        b.addView(Ui.shimmer(this, 56, 14));
        get("/lite/v1/queue", q -> {
            b.removeAllViews();
            LinearLayout acts = Ui.row(this);
            acts.addView(pill(Glyph.K.PLUS, "Save as playlist", false, v -> ask("New playlist", "Name", null, n -> {
                post("POST", "/lite/v1/playlists", obj("name", n, "fromQueue", true), r -> { snack("Saved “" + n + "”"); closeSheet(); });
            })));
            b.addView(acts, Ui.lp(-1, -2, 0, 0, 0, 0, 12));
            JSONArray it = Api.arr(q, "items"); int cur = q.optInt("index");
            for (int i = 0; i < it.length(); i++) {
                JSONObject s = it.optJSONObject(i); int idx = s.optInt("i");
                if (idx < cur - 3) continue;
                View row = screens.songRow(s.optString("title"), s.optString("artist") + (s.optBoolean("auto") ? "  ·  picked for you" : ""), s.optString("coverUrl"),
                        idx == cur, v -> { send(cmd("jump", "index", idx), null); closeSheet(); }, v -> {
                            if (idx != cur) { send(cmd("remove", "index", idx), "Taken out"); v.animate().alpha(0f).translationX(Ui.dp(60)).setDuration(200).start(); main.postDelayed(this::queueSheet, 450); } return true; });
                if (idx < cur) row.setAlpha(0.45f);
                b.addView(row);
                if (i < 14) Ui.rise(row, 25 * i);
            }
            b.addView(Ui.text(this, "Tap a song to jump to it · hold to take it out", 12, Ui.FAINT, Ui.REG), Ui.lp(-1, -2, 0, 4, 10, 0, 0));
        }, e -> { b.removeAllViews(); b.addView(Ui.text(this, e, 14, Ui.RED, Ui.REG)); });
    }

    void soundSheet() {
        LinearLayout b = sheet("Sound");
        b.addView(Ui.text(this, "Choose the kind of sound you want. It applies to everything you play here.", 14, Ui.DIM, Ui.REG), Ui.lp(-1, -2, 0, 0, 0, 0, 10));
        for (int i = 0; i < Sound.PRESETS.length; i++) {
            final int k = i;
            b.addView(option(Glyph.K.SOUND, Sound.PRESETS[i], Sound.PRESET_INFO[i], Sound.preset() == i, v -> { Sound.setPreset(k); soundSheet(); }));
        }
        b.addView(Ui.text(this, "Extra bass", 15, Ui.TEXT, Ui.MED), Ui.lp(-1, -2, 0, 12, 16, 0, 0));
        SeekBar bass = new SeekBar(this); bass.setMax(1000); bass.setProgress(Sound.bassStrength());
        bass.getProgressDrawable().setTint(Ui.accent); bass.getThumb().setTint(Ui.accent);
        bass.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean u) {}
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) { Sound.setBass(s.getProgress()); }
        });
        b.addView(bass, Ui.lp(-1, -2, 0, 0, 6, 0, 6));
        b.addView(toggle("Wider sound", "Spreads the music around you (best with headphones)", Sound.wide(), Sound::setWide));
    }

    View toggle(String label, String sub, boolean on, Consumer<Boolean> changed) {
        LinearLayout r = Ui.row(this); r.setPadding(Ui.dp(12), Ui.dp(10), Ui.dp(4), Ui.dp(10));
        LinearLayout t = Ui.col(this);
        t.addView(Ui.text(this, label, 16, Ui.TEXT, Ui.MED));
        if (sub != null) t.addView(Ui.text(this, sub, 13, Ui.DIM, Ui.REG));
        r.addView(t, Ui.lp(0, -2, 1, 0, 0, 8, 0));
        Switch s = new Switch(this); s.setChecked(on);
        s.getThumbDrawable().setTint(on ? Ui.accent : 0xFFCCCCCC);
        s.setOnCheckedChangeListener((v, c) -> { s.getThumbDrawable().setTint(c ? Ui.accent : 0xFFCCCCCC); changed.accept(c); });
        r.addView(s); r.setOnClickListener(v -> s.toggle());
        return r;
    }

    int visualKind() { return prefs.getInt("vkind", 0); }        // -1 none
    boolean visualFull() { return prefs.getBoolean("vfull", false); }
    float visualIntensity() { return prefs.getFloat("vint", 1f); }

    void visualSheet() {
        LinearLayout b = sheet("Moving picture");
        b.addView(Ui.text(this, "A fractal behind the player that moves with the music.", 14, Ui.DIM, Ui.REG), Ui.lp(-1, -2, 0, 0, 0, 0, 10));
        b.addView(option(Glyph.K.CLOSE, "None", "Just the cover", visualKind() < 0, v -> { prefs.edit().putInt("vkind", -1).apply(); player.visualChanged(); visualSheet(); }));
        for (int i = 0; i < Fractal.KINDS.length; i++) {
            final int k = i;
            b.addView(option(Glyph.K.VISUAL, Fractal.KINDS[i], Fractal.KIND_INFO[i], visualKind() == i, v -> { prefs.edit().putInt("vkind", k).apply(); player.visualChanged(); visualSheet(); }));
        }
        b.addView(toggle("Picture only", "Hide the cover, let the fractal fill the screen (tap the picture to bring it back)", visualFull(), on -> {
            prefs.edit().putBoolean("vfull", on).apply(); player.visualChanged();
        }));
        b.addView(Ui.text(this, "How much it reacts", 15, Ui.TEXT, Ui.MED), Ui.lp(-1, -2, 0, 12, 12, 0, 0));
        SeekBar s = new SeekBar(this); s.setMax(200); s.setProgress((int) (visualIntensity() * 100));
        s.getProgressDrawable().setTint(Ui.accent); s.getThumb().setTint(Ui.accent);
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar x, int p, boolean u) { if (u) { prefs.edit().putFloat("vint", Math.max(0.1f, p / 100f)).apply(); player.visualChanged(); } }
            @Override public void onStartTrackingTouch(SeekBar x) {}
            @Override public void onStopTrackingTouch(SeekBar x) {}
        });
        b.addView(s, Ui.lp(-1, -2, 0, 0, 6, 0, 0));
    }

    void timerSheet() {
        LinearLayout b = sheet("Sleep timer");
        long left = Player.sleepAt == 0 ? 0 : Player.sleepAt - android.os.SystemClock.elapsedRealtime();
        b.addView(Ui.text(this, Player.sleepEnd ? "Stops at the end of this song." : left > 0 ? "Stops in " + Math.max(1, left / 60000) + " min, fading out." : "The music fades out and stops by itself.", 14, Ui.DIM, Ui.REG), Ui.lp(-1, -2, 0, 0, 0, 0, 8));
        int[] mins = {10, 20, 30, 45, 60, 90};
        for (int mm : mins) b.addView(option(Glyph.K.MOON, mm + " minutes", null, false, v -> { Player.sleep(mm); snack("Stops in " + mm + " min"); closeSheet(); player.refresh(); }));
        b.addView(option(Glyph.K.DISC, "At the end of this song", null, Player.sleepEnd, v -> { Player.sleep(-1); snack("Stops after this song"); closeSheet(); player.refresh(); }));
        if (left > 0 || Player.sleepEnd) b.addView(option(Glyph.K.CLOSE, "Turn the timer off", null, false, v -> { Player.sleep(0); snack("Timer off"); closeSheet(); player.refresh(); }));
    }

    /** What can be done with a song: play next, add to the queue or a playlist, radio, its artist and album. */
    void songSheet(JSONObject s, Runnable extra, String extraLabel) {
        String id = s.optString("id");
        LinearLayout b = sheet(null);
        LinearLayout head = Ui.row(this);
        ImageView cov = Ui.image(this, 12); Covers.into(cov, s.optString("coverUrl")); head.addView(cov, Ui.lp(Ui.dp(56), Ui.dp(56)));
        LinearLayout t = Ui.col(this);
        t.addView(Ui.line(this, s.optString("name", s.optString("title")), 18, Ui.TEXT, Ui.BOLD));
        t.addView(Ui.line(this, s.optString("artist"), 14, Ui.DIM, Ui.REG));
        head.addView(t, Ui.lp(0, -2, 1, 14, 0, 0, 0));
        b.addView(head, Ui.lp(-1, -2, 0, 0, 0, 0, 12));
        b.addView(option(Glyph.K.PLAY, "Play now", null, false, v -> { play(cmd("play_song", "id", id)); closeSheet(); }));
        b.addView(option(Glyph.K.QUEUE, "Play next", null, false, v -> { send(cmd("queue_next", "id", id), "Plays next"); closeSheet(); }));
        b.addView(option(Glyph.K.PLUS, "Add to the queue", null, false, v -> { send(cmd("queue_add", "id", id), "Added to the queue"); closeSheet(); }));
        b.addView(option(Glyph.K.LIST, "Add to a playlist", null, false, v -> addToPlaylist(id)));
        b.addView(option(Glyph.K.RADIO, "Radio from this song", "Songs like it, starting with it", false, v -> { play(cmd("radio", "id", id), "Radio started"); closeSheet(); }));
        if (!s.optString("artistId").isEmpty()) b.addView(option(Glyph.K.USER, "Go to " + s.optString("artist"), null, false, v -> { closeSheet(); player.close(); go(() -> screens.artist(s.optString("artistId"), s.optString("artist"))); }));
        if (!s.optString("albumId").isEmpty()) b.addView(option(Glyph.K.DISC, "Go to the album", s.optString("album"), false, v -> { closeSheet(); player.close(); go(() -> screens.album(s.optString("albumId"))); }));
        if (extra != null) b.addView(option(Glyph.K.CLOSE, extraLabel, null, false, v -> { extra.run(); closeSheet(); }));
    }

    /** Adds a song (or, with id null, the one playing) to one of your playlists, or a new one. */
    void addToPlaylist(String id) {
        LinearLayout b = sheet("Add to a playlist");
        b.addView(option(Glyph.K.PLUS, "New playlist…", null, false, v -> ask("New playlist", "Name", null, n -> {
            post("POST", "/lite/v1/playlists", obj("name", n), r -> post("POST", "/lite/v1/playlists/" + r.optString("id"), id == null ? obj("addCurrent", true) : obj("add", id),
                    x -> { snack("Added to “" + n + "”"); closeSheet(); }));
        })));
        get("/lite/v1/playlists", r -> {
            JSONArray mine = Api.arr(r, "mine"), shared = Api.arr(r, "shared");
            for (int k = 0; k < mine.length() + shared.length(); k++) {
                boolean own = k < mine.length();
                JSONObject p = own ? mine.optJSONObject(k) : shared.optJSONObject(k - mine.length());
                String name = p.optString("name"), owner = p.optString("owner");
                String sub = own ? songs(p.optInt("count")) + (Api.arr(p, "sharedWith").length() > 0 ? "  ·  shared" : "")
                        : owner + "'s  ·  " + (p.optBoolean("canAdd") ? songs(p.optInt("count")) : owner + " accepts it first");
                b.addView(option(own ? Glyph.K.LIST : Glyph.K.SHARE, name, sub, false, v -> post("POST", "/lite/v1/playlists/" + Api.enc(p.optString("id")),
                        id == null ? obj("addCurrent", true) : obj("add", id), x -> {
                            snack(x.optBoolean("already") ? "Already in “" + name + "”" : x.optBoolean("asked") ? "Sent to " + owner + " to accept" : "Added to “" + name + "”"); closeSheet(); })));
            }
        }, null);
    }

    static String songs(int n) { return n + (n == 1 ? " song" : " songs"); }

    void qualitySheet() {
        LinearLayout b = sheet("Sound quality");
        b.addView(Ui.text(this, "Smaller files start faster and use less data; full quality sounds a little better on good headphones.", 14, Ui.DIM, Ui.REG), Ui.lp(-1, -2, 0, 0, 0, 0, 10));
        String q = Api.quality();
        String[][] all = {{"small", "Smaller files", "128 kbps · quicker to load, less data"}, {"wifi", "Full quality on Wi-Fi", "Smaller files on mobile data"}, {"full", "Full quality", "As in the library, always · bigger files"}};
        for (String[] o : all) b.addView(option(o[0].equals("small") ? Glyph.K.DISC : Glyph.K.SOUND, o[1], o[2], q.equals(o[0]), v -> {
            Api.setQuality(o[0]); closeSheet(); snack(o[1] + ", from the next song"); if (screens != null && tab == 3) tab(3); }));
    }

    void share(JSONObject t) {
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "Listening to " + t.optString("title") + " by " + t.optString("artist") + " on Karu Music 🎶");
        startActivity(Intent.createChooser(i, "Share"));
    }

    static JSONObject obj(Object... kv) {
        JSONObject o = new JSONObject();
        try { for (int i = 0; i + 1 < kv.length; i += 2) o.put((String) kv[i], kv[i + 1]); } catch (Exception ignored) {}
        return o;
    }

    /** The update sheet: what's new, and a link that downloads the new version in the browser. */
    void updateSheet(JSONObject v) {
        LinearLayout b = sheet(v == null ? "Updates" : "Karu Music " + v.optString("versionName"));
        if (v == null) {
            b.addView(Ui.text(this, "You have the latest version (" + Updater.mineName(this) + ").", 15, Ui.DIM, Ui.REG), Ui.lp(-1, -2, 0, 0, 0, 0, 8));
            return;
        }
        b.addView(Ui.text(this, "You have " + Updater.mineName(this) + ". What's new:", 14, Ui.DIM, Ui.REG), Ui.lp(-1, -2, 0, 0, 0, 0, 8));
        String notes = v.optString("notes");
        if (!notes.isEmpty()) for (String l : notes.split("\n")) if (!l.trim().isEmpty()) {
            TextView t = Ui.text(this, "•  " + l.trim(), 15, Ui.TEXT, Ui.REG); b.addView(t, Ui.lp(-1, -2, 0, 4, 3, 0, 3));
        }
        b.addView(Ui.text(this, "Your browser downloads it. Then open the file and tap Update: your sign-in, likes and settings stay.", 13, Ui.DIM, Ui.REG), Ui.lp(-1, -2, 0, 0, 16, 0, 0));
        TextView go = pill(Glyph.K.DOWN, "Download", true, null);
        go.setOnClickListener(x -> { if (!Updater.download(this, v)) snack("No browser to open the link"); });
        b.addView(go, Ui.lp(-1, Ui.dp(52), 0, 0, 14, 0, 0));
        TextView link = Ui.text(this, Updater.link(v), 12, Ui.FAINT, Ui.REG); link.setTextIsSelectable(true);
        b.addView(link, Ui.lp(-1, -2, 0, 0, 10, 0, 0));
    }

    // ---------------- notices ----------------
    void noticesSheet() {
        LinearLayout b = sheet("Notices");
        b.addView(Ui.shimmer(this, 56, 14));
        get("/lite/v1/notices", r -> {
            b.removeAllViews();
            JSONArray ns = Api.arr(r, "notices");
            if (ns.length() == 0) b.addView(Ui.text(this, "Nothing yet. You'll hear here when someone shares a playlist with you, adds to one, or listens along.", 14, Ui.DIM, Ui.REG));
            for (int i = 0; i < ns.length(); i++) {
                JSONObject n = ns.optJSONObject(i); String ref = n.optString("ref"), kind = n.optString("kind");
                int sec = n.optInt("ago");
                String when = sec < 120 ? "just now" : sec < 3600 ? (sec / 60) + " min ago" : sec < 86400 ? (sec / 3600) + " h ago" : (sec / 86400) + " d ago";
                b.addView(option(kind.equals("upload") ? Glyph.K.UPLOAD : kind.equals("together") ? Glyph.K.PEOPLE : Glyph.K.LIST, n.optString("text"), when, !n.optBoolean("seen"), v -> {
                    closeSheet(); if (kind.equals("playlist") && !ref.isEmpty()) { tab(2); go(() -> screens.playlist(ref)); } }));
            }
            if (r.optInt("unread") > 0) post("POST", "/lite/v1/notices/seen", new JSONObject(), x -> screens.showUnread(0));
        }, e -> { b.removeAllViews(); b.addView(Ui.text(this, e, 14, Ui.RED, Ui.REG)); });
    }

    // ---------------- playback: even volume, crossfade ----------------
    void playbackSheet() {
        LinearLayout b = sheet("Playback");
        b.addView(toggle("Even volume", "Every song about as loud as the next", Api.even(), on -> { Api.setEven(on); Player.volumeChanged(); }));
        b.addView(Ui.text(this, "Crossfade", 16, Ui.TEXT, Ui.MED), Ui.lp(-1, -2, 0, 12, 16, 12, 2));
        b.addView(Ui.text(this, "The end of a song fades into the next (never inside an album, and only once the next one is on the phone).", 13, Ui.DIM, Ui.REG), Ui.lp(-1, -2, 0, 12, 0, 12, 6));
        int[] secs = {0, 3, 6, 10}; String[] names = {"Off", "3 seconds", "6 seconds", "10 seconds"};
        for (int i = 0; i < secs.length; i++) { int v = secs[i]; b.addView(option(Glyph.K.FADE, names[i], null, Api.xfade() == v, x -> { Api.setXfade(v); playbackSheet(); })); }
    }

    // ---------------- ideas and problems ----------------
    void feedbackSheet(String kind) {
        LinearLayout b = sheet("Ideas and problems");
        b.addView(Ui.text(this, "It goes straight to whoever runs this server, with your name.", 14, Ui.DIM, Ui.REG), Ui.lp(-1, -2, 0, 0, 0, 0, 10));
        LinearLayout kinds = Ui.row(this);
        kinds.addView(chip("An idea", kind.equals("idea"), v -> feedbackSheet("idea")), Ui.lp(-2, -2, 0, 0, 0, 8, 0));
        kinds.addView(chip("A problem", kind.equals("problem"), v -> feedbackSheet("problem")));
        b.addView(kinds, Ui.lp(-1, -2, 0, 0, 0, 0, 10));
        EditText e = field(kind.equals("idea") ? "What would make Karu Music better for you?" : "What happened? What did you tap just before?");
        e.setSingleLine(false); e.setMinLines(5); e.setGravity(Gravity.TOP | Gravity.START);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        b.addView(e, Ui.lp(-1, -2, 0, 0, 0, 0, 12));
        b.addView(pill("Send", true, v -> {
            String t = e.getText().toString().trim(); if (t.isEmpty()) { e.requestFocus(); return; }
            post("POST", "/lite/v1/feedback", obj("kind", kind, "text", t, "app", "android " + Updater.mineName(this),
                    "device", android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL), r -> { closeSheet(); snack("Sent: thank you!"); });
        }), Ui.lp(-1, -2));
    }

    // ---------------- sending songs to the library ----------------
    private static final int PICK_FILES = 41, PICK_FOLDER = 42;
    private TextView upStatus; private View upFill;
    void uploadSheet() {
        LinearLayout b = sheet("Send songs to the library");
        b.addView(Ui.shimmer(this, 56, 14));
        get("/lite/v1/uploads", info -> {
            b.removeAllViews();
            if (!info.optBoolean("allowed")) { b.addView(Ui.text(this, "Sending songs is turned off for you. Ask whoever runs this server.", 14, Ui.DIM, Ui.REG)); return; }
            int waiting = info.optInt("waiting");
            b.addView(Ui.text(this, "Music files (mp3, m4a, flac…) up to " + (info.optLong("maxFile") >> 20) + " MB each. They wait on the server until its owner adds them to the library. Songs already there aren't added twice."
                    + (waiting > 0 ? " " + songs(waiting) + " of yours waiting to go in." : ""), 14, Ui.DIM, Ui.REG), Ui.lp(-1, -2, 0, 0, 0, 0, 10));
            b.addView(option(Glyph.K.UPLOAD, "Choose songs", "One or several files", false, v -> {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try { startActivityForResult(i, PICK_FILES); } catch (Exception e) { snack("No file picker on this phone"); }
            }));
            b.addView(option(Glyph.K.DISC, "A whole folder", "An album, or a folder of albums", false, v -> {
                try { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK_FOLDER); } catch (Exception e) { snack("No folder picker on this phone"); }
            }));
            FrameLayout track = new FrameLayout(this); track.setBackground(Ui.round(Ui.SURF2, 4)); track.setVisibility(View.GONE);
            upFill = new View(this); upFill.setBackground(Ui.round(Ui.accent, 4)); upFill.setPivotX(0); upFill.setScaleX(0);
            track.addView(upFill, new FrameLayout.LayoutParams(-1, -1));
            b.addView(track, Ui.lp(-1, Ui.dp(8), 0, 0, 14, 0, 0));
            upStatus = Ui.text(this, "", 13, Ui.DIM, Ui.REG); b.addView(upStatus, Ui.lp(-1, -2, 0, 0, 8, 0, 0));
        }, e -> { b.removeAllViews(); b.addView(Ui.text(this, e, 14, Ui.RED, Ui.REG)); });
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || (req != PICK_FILES && req != PICK_FOLDER)) return;
        IO.execute(() -> {
            java.util.List<String[]> files = new java.util.ArrayList<>();   // {uri, name, folder}
            try {
                if (req == PICK_FILES) {
                    if (data.getClipData() != null) for (int i = 0; i < data.getClipData().getItemCount(); i++) files.add(new String[]{data.getClipData().getItemAt(i).getUri().toString(), null, ""});
                    else if (data.getData() != null) files.add(new String[]{data.getData().toString(), null, ""});
                } else {
                    android.net.Uri tree = data.getData();
                    walk(tree, android.provider.DocumentsContract.getTreeDocumentId(tree), "", files, 0);
                }
            } catch (Exception e) { main.post(() -> snack("Couldn't read that: " + e.getMessage())); return; }
            sendFiles(files);
        });
    }

    private static final java.util.regex.Pattern AUDIO = java.util.regex.Pattern.compile("(?i).*\\.(mp3|m4a|flac|ogg|opus|wav|aac|wma|aiff?|ape|wv)$");
    private void walk(android.net.Uri tree, String doc, String folder, java.util.List<String[]> out, int depth) {
        if (depth > 4 || out.size() > 2000) return;
        android.net.Uri kids = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, doc);
        try (android.database.Cursor c = getContentResolver().query(kids, new String[]{android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME, android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
            while (c != null && c.moveToNext()) {
                String id = c.getString(0), name = c.getString(1), mime = c.getString(2);
                if (name == null || name.startsWith(".")) continue;
                if (android.provider.DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) walk(tree, id, name, out, depth + 1);
                else if (AUDIO.matcher(name).matches()) out.add(new String[]{android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, id).toString(), name, folder});
            }
        }
    }

    private void sendFiles(java.util.List<String[]> files) {
        int ok = 0; java.util.List<String> bad = new java.util.ArrayList<>();
        main.post(() -> { if (upFill != null) ((View) upFill.getParent()).setVisibility(View.VISIBLE); });
        for (int i = 0; i < files.size(); i++) {
            String[] f = files.get(i); android.net.Uri u = android.net.Uri.parse(f[0]);
            String name = f[1]; long size = -1;
            try (android.database.Cursor c = getContentResolver().query(u, new String[]{android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE}, null, null, null)) {
                if (c != null && c.moveToFirst()) { if (name == null) name = c.getString(0); if (!c.isNull(1)) size = c.getLong(1); }
            } catch (Exception ignored) {}
            if (name == null || !AUDIO.matcher(name).matches()) { bad.add((name == null ? "a file" : name) + ": not a music file"); continue; }
            final String nm = name; final int n = i, all = files.size();
            main.post(() -> { if (upStatus != null) upStatus.setText("Sending " + (n + 1) + " of " + all + ": " + nm); });
            try {
                put(u, name, f[2], size, frac -> main.post(() -> { if (upFill != null) upFill.setScaleX((n + frac) / all); }));
                ok++;
            } catch (Exception e) {
                bad.add(name + ": " + e.getMessage());
                String m = String.valueOf(e.getMessage()); if (m.contains("turned off") || m.contains("this week") || m.contains("short of space")) break;
            }
        }
        int sent = ok;
        main.post(() -> {
            if (upFill != null) upFill.setScaleX(1f);
            StringBuilder t = new StringBuilder(sent > 0 ? songs(sent) + " sent. They'll be in the library once the server's owner has added them." : "Nothing was sent.");
            for (int i = 0; i < Math.min(6, bad.size()); i++) t.append("\n").append(bad.get(i));
            if (upStatus != null) upStatus.setText(t.toString());
            snack(sent > 0 ? songs(sent) + " sent" : bad.isEmpty() ? "Nothing to send" : bad.get(0));
        });
    }

    private void put(android.net.Uri u, String name, String folder, long size, Consumer<Float> progress) throws Exception {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(Api.base() + "/lite/v1/upload?name=" + Api.enc(name) + "&folder=" + Api.enc(folder)).openConnection();
        try {
            c.setRequestMethod("PUT"); c.setDoOutput(true); c.setConnectTimeout(10000); c.setReadTimeout(120000);
            c.setRequestProperty("X-Token", Api.token()); c.setRequestProperty("Content-Type", "application/octet-stream");
            if (size > 0) c.setFixedLengthStreamingMode(size); else c.setChunkedStreamingMode(64 << 10);
            long sent = 0; long last = 0;
            try (java.io.InputStream in = getContentResolver().openInputStream(u); java.io.OutputStream o = c.getOutputStream()) {
                if (in == null) throw new Exception("couldn't open it");
                byte[] b = new byte[64 << 10];
                for (int n; (n = in.read(b)) > 0; ) {
                    o.write(b, 0, n); sent += n;
                    if (size > 0 && sent - last > (256 << 10)) { last = sent; progress.accept(sent / (float) size); }
                }
            }
            int code = c.getResponseCode();
            if (code >= 300) {
                String d = "the server said " + code;
                try (java.io.InputStream es = c.getErrorStream()) { if (es != null) d = new JSONObject(new String(es.readAllBytes(), "UTF-8")).optString("detail", d); } catch (Exception ignored) {}
                throw new Exception(d);
            }
        } finally { c.disconnect(); }
    }

    void signOut() {
        Player.send(this, Player.STOP); Api.signOut(); Player.state = null; tab = 0; screens.forget(); showSetup();
    }
}
