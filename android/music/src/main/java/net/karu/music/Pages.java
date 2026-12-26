package net.karu.music;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** The pages: the four tabs and what opens from them. */
final class Pages {
    private final MainActivity m;
    private JSONObject homeData; private long homeAt;
    String artistSort = "name", artistStyle = "", albumType = "newest";
    int libSeg = 0;

    Pages(MainActivity m) { this.m = m; }

    void forget() { homeData = null; }
    void reload(int tab) { if (tab == 0) homeData = null; }

    void tab(int t) {
        if (t == 0) home(); else if (t == 1) library(); else if (t == 2) playlists(); else you();
    }

    // =================================================================================== building blocks
    private TextView h1(LinearLayout c, String s) {
        TextView t = Ui.text(m, s, 32, Ui.TEXT, Ui.BLACK); t.setPadding(Ui.dp(20), Ui.dp(16), Ui.dp(20), Ui.dp(4)); c.addView(t); return t;
    }
    private void section(LinearLayout c, String title, String sub) {
        LinearLayout s = Ui.col(m); s.setPadding(Ui.dp(20), Ui.dp(26), Ui.dp(20), Ui.dp(10));
        s.addView(Ui.text(m, title, 21, Ui.TEXT, Ui.BOLD));
        if (sub != null) s.addView(Ui.text(m, sub, 13, Ui.DIM, Ui.REG), Ui.lp(-1, -2, 0, 0, 2, 0, 0));
        c.addView(s);
    }
    private LinearLayout shelf(LinearLayout c) {
        LinearLayout r = Ui.row(m); r.setGravity(Gravity.TOP); r.setPadding(Ui.dp(20), 0, Ui.dp(12), 0);
        c.addView(Ui.hscroll(m, r)); return r;
    }

    /** Up to four covers in a square, 2×2 (or one when there's only one). */
    View collage(JSONArray covers, int size, float radius) {
        FrameLayout f = new FrameLayout(m);
        f.setBackground(Ui.grad(Ui.alpha(Ui.accent, 0x66), Ui.alpha(Ui.deep, 0xDD), radius, GradientDrawable.Orientation.TL_BR));
        Ui.clip(f, radius);
        int n = covers == null ? 0 : covers.length();
        if (n >= 4) {
            int h = size / 2;
            for (int i = 0; i < 4; i++) {
                ImageView v = new ImageView(m); v.setScaleType(ImageView.ScaleType.CENTER_CROP); Covers.into(v, covers.optString(i));
                FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(h, h); p.leftMargin = (i % 2) * h; p.topMargin = (i / 2) * h; f.addView(v, p);
            }
        } else if (n > 0) {
            ImageView v = new ImageView(m); v.setScaleType(ImageView.ScaleType.CENTER_CROP); Covers.into(v, covers.optString(0)); f.addView(v, new FrameLayout.LayoutParams(-1, -1));
        } else {
            ImageView g = new ImageView(m); g.setImageDrawable(new Glyph(Glyph.K.MIX, 0x88FFFFFF)); g.setPadding(size / 3, size / 3, size / 3, size / 3); f.addView(g, new FrameLayout.LayoutParams(-1, -1));
        }
        f.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        return f;
    }

    /** A playable card: picture, a round play button on it, title and a line under. */
    private View card(View pic, int w, String title, String sub, View.OnClickListener open, View.OnClickListener play) {
        LinearLayout c = Ui.col(m);
        FrameLayout f = new FrameLayout(m);
        f.addView(pic, new FrameLayout.LayoutParams(w, w));
        if (play != null) {
            ImageView p = new ImageView(m); p.setImageDrawable(new Glyph(Glyph.K.PLAY, Ui.on(Ui.accent))); p.setPadding(Ui.dp(10), Ui.dp(10), Ui.dp(10), Ui.dp(10));
            p.setBackground(Ui.round(Ui.accent, 22)); p.setElevation(Ui.dp(6)); p.setOnClickListener(v -> { Ui.pop(v); play.onClick(v); });
            FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(Ui.dp(44), Ui.dp(44), Gravity.BOTTOM | Gravity.END); pl.setMargins(0, 0, Ui.dp(8), Ui.dp(8));
            f.addView(p, pl);
        }
        c.addView(f, Ui.lp(w, w));
        TextView t = Ui.line(m, title, 15, Ui.TEXT, Ui.MED); c.addView(t, Ui.lp(w, -2, 0, 0, 10, 0, 0));
        if (sub != null && !sub.isEmpty()) { TextView s = Ui.line(m, sub, 13, Ui.DIM, Ui.REG); c.addView(s, Ui.lp(w, -2)); }
        c.setOnClickListener(open); Ui.press(c);
        c.setLayoutParams(Ui.lp(w, -2, 0, 0, 0, 14, 0));
        return c;
    }

    private View mixCard(JSONObject x, int w) {
        String id = x.optString("id");
        return card(collage(x.optJSONArray("covers"), w, 18), w, x.optString("title"), x.optString("subtitle"),
                v -> m.go(() -> mix(id)), v -> m.play(MainActivity.cmd("play_mix", "id", id, "ordered", id.equals("recent") || id.equals("top")), "Playing " + x.optString("title")));
    }

    private View albumCard(JSONObject a, int w) {
        ImageView iv = Ui.image(m, 16); Covers.into(iv, a.optString("coverUrl"));
        String id = a.optString("id");
        return card(iv, w, a.optString("name", a.optString("title")), a.optString("artist", a.optString("subtitle")),
                v -> m.go(() -> album(id)), v -> m.play(MainActivity.cmd("play_album", "id", id), "Playing " + a.optString("name", a.optString("title"))));
    }

    private View artistBubble(JSONObject a, int w) {
        LinearLayout c = Ui.col(m); c.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView iv = Ui.circle(m); Covers.into(iv, a.optString("coverUrl"));
        FrameLayout f = new FrameLayout(m);
        TextView ini = Ui.text(m, initial(a.optString("name")), 30, Ui.DIM, Ui.BOLD); ini.setGravity(Gravity.CENTER);
        f.addView(ini, new FrameLayout.LayoutParams(-1, -1)); f.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        c.addView(f, Ui.lp(w, w));
        TextView t = Ui.line(m, a.optString("name"), 14, Ui.TEXT, Ui.MED); t.setGravity(Gravity.CENTER); c.addView(t, Ui.lp(w, -2, 0, 0, 8, 0, 0));
        String id = a.optString("id"), name = a.optString("name");
        c.setOnClickListener(v -> m.go(() -> artist(id, name))); Ui.press(c);
        c.setLayoutParams(Ui.lp(w, -2, 0, 0, 0, 14, 0));
        return c;
    }

    private static String initial(String s) { return s == null || s.isEmpty() ? "?" : s.substring(0, 1).toUpperCase(); }

    /** A song in a list: its cover (or its number), title, a line, and ⋯. */
    View songRow(String title, String sub, String cover, boolean now, View.OnClickListener tap, View.OnLongClickListener hold) {
        LinearLayout r = Ui.row(m); r.setPadding(Ui.dp(8), Ui.dp(7), Ui.dp(4), Ui.dp(7));
        r.setBackground(Ui.ripple(Ui.round(now ? Ui.alpha(Ui.accent, 0x22) : 0, 14), 14));
        if (cover != null) {
            if (cover.startsWith("#")) {
                TextView n = Ui.text(m, cover.substring(1), 14, Ui.FAINT, Ui.MED); n.setGravity(Gravity.CENTER); r.addView(n, Ui.lp(Ui.dp(32), -2));
            } else { ImageView iv = Ui.image(m, 10); Covers.into(iv, cover); r.addView(iv, Ui.lp(Ui.dp(48), Ui.dp(48))); }
        }
        LinearLayout t = Ui.col(m);
        t.addView(Ui.line(m, title, 16, now ? Ui.accent : Ui.TEXT, Ui.MED));
        if (sub != null && !sub.isEmpty()) t.addView(Ui.line(m, sub, 13, Ui.DIM, Ui.REG));
        r.addView(t, Ui.lp(0, -2, 1, 12, 0, 4, 0));
        if (hold != null) {
            ImageView more = m.icon(Glyph.K.MORE, 20, v -> hold.onLongClick(r)); more.setImageDrawable(new Glyph(Glyph.K.MORE, Ui.FAINT));
            r.addView(more, Ui.lp(Ui.dp(40), Ui.dp(40)));
            r.setOnLongClickListener(hold);
        }
        r.setOnClickListener(tap);
        return r;
    }

    private View songRow(JSONObject s, String coverOrNumber, View.OnClickListener tap, Runnable remove) {
        String dur = s.optInt("duration") > 0 ? Ui.mmss(s.optInt("duration") * 1000) : "";
        String sub = s.optString("artist") + (coverOrNumber != null && coverOrNumber.startsWith("#") ? "" : s.optString("album").isEmpty() ? "" : "  ·  " + s.optString("album"));
        if (!dur.isEmpty()) sub = sub.isEmpty() ? dur : sub + "  ·  " + dur;
        if (!s.optString("by").isEmpty()) sub = "Added by " + s.optString("by") + "  ·  " + sub;
        return songRow(s.optString("name", s.optString("title")), sub, coverOrNumber, false, tap,
                v -> { m.songSheet(s, remove, "Take it out of this playlist"); return true; });
    }

    private void loading(LinearLayout c, int n) {
        for (int i = 0; i < n; i++) {
            View s = Ui.shimmer(m, i == 0 ? 160 : 70, 18);
            LinearLayout.LayoutParams p = Ui.lp(-1, Ui.dp(i == 0 ? 160 : 70), 0, 20, 12, 20, 0); c.addView(s, p);
        }
    }

    private void problem(LinearLayout c, String e, Runnable retry) {
        c.removeAllViews();
        h1(c, "Hmm.");
        TextView t = Ui.text(m, e, 15, Ui.DIM, Ui.REG); t.setPadding(Ui.dp(20), 0, Ui.dp(20), Ui.dp(16)); c.addView(t);
        LinearLayout r = Ui.row(m); r.setPadding(Ui.dp(20), 0, 0, 0); r.addView(m.pill("Try again", true, v -> retry.run())); c.addView(r);
    }

    /** A ListView page with a header on top (for long lists: artists, songs). */
    private ListView listPage(View header, List<Object> items, Function<Object, View> make) {
        ListView lv = new ListView(m);
        lv.setDivider(null); lv.setSelector(new android.graphics.drawable.ColorDrawable(0)); lv.setVerticalScrollBarEnabled(false);
        lv.setClipToPadding(false); lv.setPadding(Ui.dp(12), 0, Ui.dp(12), Ui.dp(190) + m.bottomInset); lv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        if (header != null) { header.setLayoutParams(new AbsListView.LayoutParams(-1, -2)); header.setPadding(header.getPaddingLeft(), m.topInset + header.getPaddingTop(), header.getPaddingRight(), header.getPaddingBottom()); lv.addHeaderView(header, null, false); }
        lv.setAdapter(new Rows(items, make));
        return lv;
    }

    static void changed(ListView lv) {
        android.widget.ListAdapter a = lv.getAdapter();
        if (a instanceof android.widget.HeaderViewListAdapter) a = ((android.widget.HeaderViewListAdapter) a).getWrappedAdapter();
        ((Rows) a).notifyDataSetChanged();
    }

    static final class Rows extends BaseAdapter {
        final List<Object> items; final Function<Object, View> make;
        Rows(List<Object> items, Function<Object, View> make) { this.items = items; this.make = make; }
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public boolean isEnabled(int i) { return false; }   // the rows handle their own taps
        @Override public View getView(int i, View old, ViewGroup parent) { View v = make.apply(items.get(i)); v.setLayoutParams(new AbsListView.LayoutParams(-1, -2)); return v; }
    }

    private static List<Object> list(JSONArray a) { List<Object> l = new ArrayList<>(); for (int i = 0; a != null && i < a.length(); i++) l.add(a.optJSONObject(i)); return l; }

    private LinearLayout backBar(LinearLayout c, String title) {
        LinearLayout r = Ui.row(m); r.setPadding(Ui.dp(8), 0, Ui.dp(8), 0);
        r.addView(m.icon(Glyph.K.BACK, 24, v -> m.onBackPressed()), Ui.lp(Ui.dp(46), Ui.dp(46)));
        TextView t = Ui.line(m, title == null ? "" : title, 16, Ui.TEXT, Ui.MED); r.addView(t, Ui.lp(0, -2, 1, 6, 0, 0, 0));
        c.addView(r); return r;
    }

    // =================================================================================== Home
    void home() {
        LinearLayout c = m.scrollPage();
        LinearLayout head = Ui.row(m); head.setPadding(Ui.dp(20), Ui.dp(18), Ui.dp(10), 0);
        LinearLayout hi = Ui.col(m);
        TextView greet = Ui.text(m, "Hello", 30, Ui.TEXT, Ui.BLACK); TextView ask = Ui.text(m, "", 15, Ui.DIM, Ui.REG);
        hi.addView(greet); hi.addView(ask, Ui.lp(-1, -2, 0, 0, 2, 0, 0));
        head.addView(hi, Ui.lp(0, -2, 1, 0, 0, 0, 0));
        FrameLayout bell = new FrameLayout(m);
        bell.addView(m.icon(Glyph.K.BELL, 24, v -> m.noticesSheet()), new FrameLayout.LayoutParams(Ui.dp(46), Ui.dp(46)));
        badge = Ui.text(m, "", 11, Color.WHITE, Ui.BOLD); badge.setGravity(Gravity.CENTER); badge.setPadding(Ui.dp(5), 0, Ui.dp(5), 0);
        badge.setBackground(Ui.round(0xFFFF5C7A, 9)); badge.setMinWidth(Ui.dp(18));
        FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(-2, Ui.dp(18), Gravity.TOP | Gravity.END); bl.setMargins(0, Ui.dp(5), Ui.dp(5), 0);
        bell.addView(badge, bl); showUnread(unread);
        head.addView(bell, Ui.lp(Ui.dp(46), Ui.dp(46)));
        head.addView(m.icon(Glyph.K.SEARCH, 24, v -> { m.tab(1); }), Ui.lp(Ui.dp(46), Ui.dp(46)));
        c.addView(head);
        Ui.rise(head, 0);
        View hero = radioHero();
        c.addView(hero, Ui.lp(-1, Ui.dp(170), 0, 20, 20, 20, 0));
        Ui.rise(hero, 60);
        section(c, "Make a playlist", "Say what you'd like to hear, in any words");
        describeBox(c);
        updateSlot = Ui.col(m); c.addView(updateSlot, 1);
        showUpdate();
        if (homeData != null && SystemClock.elapsedRealtime() - homeAt < 180_000) { fillHome(c, homeData, greet, ask); return; }
        LinearLayout ph = Ui.col(m); c.addView(ph); loading(ph, 3);
        m.get("/lite/v1/home", r -> { homeData = r; homeAt = SystemClock.elapsedRealtime(); c.removeView(ph); fillHome(c, r, greet, ask); },
                e -> {
                    c.removeView(ph);
                    if (Offline.count(m) > 0) { section(c, "No connection", "What's on this phone plays anyway"); keptRows(c); return; }
                    LinearLayout p = Ui.col(m); c.addView(p); problem(p, e, () -> m.tab(0));
                });
    }

    private TextView badge; int unread;
    void showUnread(int n) {
        if (n >= 0) unread = n;
        if (badge == null) return;
        badge.setText(unread > 9 ? "9+" : String.valueOf(unread)); badge.setVisibility(unread > 0 ? View.VISIBLE : View.GONE);
    }

    private static String ago(int s) { return s < 120 ? "just now" : s < 3600 ? (s / 60) + " min ago" : (s / 3600) + " h ago"; }

    /** "Listening now": what the others are playing (or played lately); tap for the song's options, ▶ to play it too. */
    private void listening(LinearLayout box) {
        m.get("/lite/v1/listening", r -> {
            JSONArray ppl = Api.arr(r, "people");
            if (ppl.length() == 0) return;
            JSONArray withMe = Api.arr(r, "withMe");
            section(box, "Listening now", withMe.length() > 0 ? join(withMe) + " listening along with you" : "What the others are playing · tap to listen along");
            LinearLayout s = shelf(box);
            int w = Ui.dp(140);
            for (int i = 0; i < ppl.length(); i++) {
                JSONObject x = ppl.optJSONObject(i), song = x.optJSONObject("song"); if (song == null) continue;
                FrameLayout pic = new FrameLayout(m);
                ImageView iv = Ui.image(m, 16); Covers.into(iv, song.optString("coverUrl")); pic.addView(iv, new FrameLayout.LayoutParams(-1, -1));
                TextView who = Ui.text(m, (x.optBoolean("now") ? "● " : "") + x.optString("name"), 12, Color.WHITE, Ui.BOLD);
                who.setPadding(Ui.dp(9), Ui.dp(3), Ui.dp(9), Ui.dp(3)); who.setBackground(Ui.round(0x99000000, 99));
                if (x.optBoolean("now")) { android.text.SpannableString sp = new android.text.SpannableString(who.getText());
                    sp.setSpan(new android.text.style.ForegroundColorSpan(0xFF4ADE80), 0, 1, 0); who.setText(sp); }
                FrameLayout.LayoutParams wl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START); wl.setMargins(Ui.dp(8), Ui.dp(8), 0, 0);
                pic.addView(who, wl);
                String id = song.optString("id"), name = song.optString("name");
                View v = card(pic, w, name, song.optString("artist") + "  ·  " + (x.optBoolean("now") ? "now" : ago(x.optInt("ago"))),
                        o -> personSheet(x, song), o -> { if (x.optBoolean("canJoin")) listenAlong(x); else m.play(MainActivity.cmd("play_song", "id", id), "Playing " + name); });
                s.addView(v); Ui.rise(v, 50 * i);
            }
        }, e -> { /* the rest of the home page still shows */ });
    }

    /** Someone under Listening now: listen along with them, or just play their song. */
    private void personSheet(JSONObject x, JSONObject song) {
        LinearLayout b = m.sheet(song.optString("name"));
        String who = x.optString("name");
        b.addView(Ui.text(m, song.optString("artist") + "  ·  " + who + (x.optBoolean("now") ? ", now" : ", " + ago(x.optInt("ago"))), 14, Ui.DIM, Ui.REG), Ui.lp(-1, -2, 0, 0, 0, 0, 8));
        if (x.optBoolean("joined")) b.addView(m.option(Glyph.K.PEOPLE, "Stop listening along", "Back to your own music", false, v -> { m.closeSheet(); Player.stopAlong(); m.snack("On your own again"); }));
        else if (x.optBoolean("canJoin")) b.addView(m.option(Glyph.K.PEOPLE, "Listen along with " + who, "The same songs as " + who + ", at the same time", false, v -> { m.closeSheet(); listenAlong(x); }));
        b.addView(m.option(Glyph.K.PLAY, "Play this song", null, false, v -> { m.closeSheet(); m.play(MainActivity.cmd("play_song", "id", song.optString("id"))); }));
        b.addView(m.option(Glyph.K.MORE, "More about the song", null, false, v -> m.songSheet(song, null, null)));
    }
    private void listenAlong(JSONObject x) {
        long asked = SystemClock.elapsedRealtime();
        m.post("POST", "/lite/v1/together", MainActivity.obj("with", x.optString("id")), r -> { Player.joined(m, r, asked); m.snack("Listening along with " + r.optString("with")); });
    }

    // =================================================================================== kept on the phone
    /** Download / On this phone, on a playlist, an album or the likes. */
    View keepPill(String kind, String id) {
        boolean has = Offline.has(m, kind, id);
        TextView b = m.pill(has ? Glyph.K.SAVED : Glyph.K.SAVE, has ? "On this phone" : Offline.busy.contains(kind + ":" + id) ? "Downloading…" : "Download", false, null);
        b.setOnClickListener(v -> {
            if (Offline.has(m, kind, id)) {
                JSONObject l = Offline.get(m, kind, id);
                LinearLayout s = m.sheet(l.optString("name"));
                s.addView(Ui.text(m, "Kept on this phone: it plays with no connection (Library → On this phone).", 14, Ui.DIM, Ui.REG), Ui.lp(-1, -2, 0, 0, 0, 0, 8));
                s.addView(m.option(Glyph.K.PLAY, "Play it from the phone", null, false, x -> { m.closeSheet(); Player.playLocal(m, l, 0, false); }));
                s.addView(m.option(Glyph.K.CLOSE, "Remove the download", "Frees the space; it stays in the library", false, x -> {
                    m.closeSheet(); Offline.remove(m, kind + ":" + id); b.setText("Download"); m.snack("Removed from the phone"); }));
                return;
            }
            if (Offline.busy.contains(kind + ":" + id)) return;
            b.setText("Downloading…");
            Offline.download(m, kind, id, (i, n) -> b.setText("Downloading " + i + "/" + n), err -> {
                if (err == null) { b.setText("On this phone"); m.snack("Kept on this phone"); } else { b.setText("Download"); m.snack(err); }
            });
        });
        return b;
    }

    private void keptRows(LinearLayout c) {
        JSONObject all = Offline.lists(m);
        List<JSONObject> ls = new ArrayList<>();
        for (java.util.Iterator<String> it = all.keys(); it.hasNext(); ) { JSONObject l = all.optJSONObject(it.next()); if (l != null) ls.add(l); }
        ls.sort((a, b) -> Long.compare(b.optLong("at"), a.optLong("at")));
        LinearLayout rows = Ui.col(m); rows.setPadding(Ui.dp(12), 0, Ui.dp(12), 0); c.addView(rows);
        for (int i = 0; i < ls.size(); i++) {
            JSONObject l = ls.get(i); String kind = l.optString("kind"), key = kind + ":" + l.optString("id");
            JSONArray songs = Api.arr(l, "songs");
            String cover = songs.length() > 0 ? songs.optJSONObject(0).optString("coverUrl") : "";
            View r = songRow(l.optString("name"), MainActivity.songs(songs.length()) + "  ·  " + (kind.equals("album") ? "album" : kind.equals("likes") ? "your likes" : "playlist"), cover, false,
                    v -> Player.playLocal(m, l, 0, false), v -> {
                        LinearLayout s = m.sheet(l.optString("name"));
                        s.addView(m.option(Glyph.K.PLAY, "Play", MainActivity.songs(songs.length()), false, x -> { m.closeSheet(); Player.playLocal(m, l, 0, false); }));
                        s.addView(m.option(Glyph.K.SHUFFLE, "Shuffle", null, false, x -> { m.closeSheet(); Player.playLocal(m, l, 0, true); }));
                        s.addView(m.option(Glyph.K.CLOSE, "Remove from this phone", "It stays in the library", false, x -> { m.closeSheet(); Offline.remove(m, key); m.snack("Removed"); m.tab(m.tab); }));
                        return true; });
            rows.addView(r); Ui.rise(r, 40 * i);
        }
    }

    private void kept(FrameLayout body) {
        android.widget.ScrollView sv = new android.widget.ScrollView(m); LinearLayout c = Ui.col(m); c.setPadding(0, 0, 0, Ui.dp(190) + m.bottomInset); sv.addView(c);
        body.addView(sv, new FrameLayout.LayoutParams(-1, -1));
        if (Offline.count(m) == 0) { TextView t = Ui.text(m, "Nothing kept on this phone yet. On a playlist, an album or your likes, tap Download: they play with no connection.", 15, Ui.DIM, Ui.REG); t.setPadding(Ui.dp(20), Ui.dp(20), Ui.dp(20), 0); c.addView(t); return; }
        TextView t = Ui.text(m, "Plays with no connection · hold one to remove it", 12, Ui.FAINT, Ui.REG); t.setPadding(Ui.dp(20), Ui.dp(4), Ui.dp(20), Ui.dp(6)); c.addView(t);
        keptRows(c);
    }

    // =================================================================================== a playlist from a sentence
    private static final String[] ASK_IDEAS = {"something calm for cooking", "loud rock from the 80s", "French songs for a lazy Sunday", "like Bob Marley but calmer", "happy songs to wake up"};
    private void describeBox(LinearLayout c) {
        LinearLayout sr = Ui.row(m); sr.setBackground(Ui.round(Ui.SURF2, 18)); sr.setPadding(Ui.dp(14), 0, Ui.dp(4), 0);
        ImageView si = new ImageView(m); si.setImageDrawable(new Glyph(Glyph.K.VISUAL, Ui.DIM)); sr.addView(si, Ui.lp(Ui.dp(20), Ui.dp(20)));
        EditText q = new EditText(m); q.setHint("Describe it: “calm French songs for Sunday”"); q.setHintTextColor(Ui.FAINT); q.setTextColor(Ui.TEXT);
        q.setSingleLine(true); q.setBackground(null); q.setImeOptions(EditorInfo.IME_ACTION_GO); q.setTextSize(15);
        Runnable go = () -> {
            String t = q.getText().toString().trim();
            if (t.length() < 3) { q.requestFocus(); return; }
            ((InputMethodManager) m.getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(q.getWindowToken(), 0);
            m.go(() -> describe(t));
        };
        q.setOnEditorActionListener((v, id, e) -> { go.run(); return true; });
        sr.addView(q, Ui.lp(0, Ui.dp(50), 1, 8, 0, 0, 0));
        sr.addView(m.icon(Glyph.K.NEXT, 18, v -> go.run()), Ui.lp(Ui.dp(42), Ui.dp(42)));
        c.addView(sr, Ui.lp(-1, Ui.dp(50), 0, 20, 0, 20, 8));
        LinearLayout ideas = Ui.row(m); ideas.setPadding(Ui.dp(20), 0, Ui.dp(20), 0);
        for (String x : ASK_IDEAS) ideas.addView(m.chip(x, false, v -> m.go(() -> describe(x))), Ui.lp(-2, -2, 0, 0, 0, 8, 0));
        c.addView(Ui.hscroll(m, ideas));
    }

    void describe(String text) {
        FrameLayout f = new FrameLayout(m); m.setPage(f);
        LinearLayout wait = Ui.col(m); wait.setPadding(0, m.topInset, 0, 0); backBar(wait, "“" + text + "”");
        android.widget.ProgressBar spin = new android.widget.ProgressBar(m); spin.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Ui.accent));
        LinearLayout box = Ui.col(m); box.setGravity(Gravity.CENTER_HORIZONTAL); box.setPadding(Ui.dp(16), Ui.dp(18), Ui.dp(16), Ui.dp(18)); box.setBackground(Ui.stroke(Ui.SURF, Ui.LINE, 16));
        box.addView(spin, Ui.lp(Ui.dp(32), Ui.dp(32))); TextView wt = Ui.text(m, "Karu is picking songs…", 14, Ui.DIM, Ui.REG); box.addView(wt, Ui.lp(-2, -2, 0, 0, 10, 0, 0));
        wait.addView(box, Ui.lp(-1, -2, 0, 20, 10, 20, 0)); f.addView(wait);
        MainActivity.IO.execute(() -> {
            JSONObject got; try { got = Api.post("/lite/v1/describe", MainActivity.obj("text", text)); }
            catch (Exception e) { String msg = String.valueOf(e.getMessage()); m.main.post(() -> { if (!wait.isAttachedToWindow()) return; f.removeAllViews(); LinearLayout p = Ui.col(m); p.setPadding(0, m.topInset, 0, 0); f.addView(p); problem(p, msg, () -> describe(text)); }); return; }
            m.main.post(() -> { if (wait.isAttachedToWindow()) showDescribed(f, text, got); });
        });
        f.postDelayed(() -> { if (f.getChildCount() == 1 && f.getChildAt(0) == wait && wait.isAttachedToWindow()) wt.setText("Still picking… the local model is a little slow the first time"); }, 15000);
    }

    private void showDescribed(FrameLayout f, String text, JSONObject r) {
        {
            f.removeAllViews();
            String key = r.optString("key"), name = r.optString("name");
            LinearLayout b = Ui.row(m);
            b.addView(m.pill(Glyph.K.PLAY, "Play", true, v -> m.play(MainActivity.cmd("play_ask", "id", key), "Playing " + name)), Ui.lp(-2, -2, 0, 0, 0, 8, 0));
            b.addView(m.pill(Glyph.K.PLUS, "Keep", false, v -> m.ask("Keep as a playlist", "Name", name, n ->
                    m.post("POST", "/lite/v1/playlists", MainActivity.obj("name", n, "ask", key), x -> m.snack("Kept as “" + n + "”")))), Ui.lp(-2, -2, 0, 0, 0, 8, 0));
            b.addView(m.icon(Glyph.K.SHUFFLE, 22, v -> describe(text)), Ui.lp(Ui.dp(46), Ui.dp(46)));
            View head = detailHead(r.optJSONArray("covers"), name, r.optString("understood") + "  ·  " + MainActivity.songs(r.optInt("count")), b);
            List<Object> items = list(Api.arr(r, "songs"));
            if (items.isEmpty()) { LinearLayout c = Ui.col(m); head.setPadding(0, m.topInset, 0, 0); c.addView(head); TextView t = Ui.text(m, "Nothing in the library fits that. Try other words.", 15, Ui.DIM, Ui.REG); t.setGravity(Gravity.CENTER); c.addView(t); f.addView(c); return; }
            f.addView(listPage(head, items, o -> { JSONObject x = (JSONObject) o; return songRow(x, x.optString("coverUrl"), v -> m.play(MainActivity.cmd("play_ask", "id", key, "from", x.optString("id"))), null); }),
                    new FrameLayout.LayoutParams(-1, -1));
        }
    }

    // =================================================================================== your listening
    private static String hm(int min) { return min < 60 ? min + " min" : (min / 60) + " h" + (min % 60 > 0 ? " " + (min % 60) + " min" : ""); }
    private void listeningCard(LinearLayout body) {
        LinearLayout card = Ui.row(m); card.setPadding(Ui.dp(16), Ui.dp(14), Ui.dp(10), Ui.dp(14)); card.setBackground(Ui.ripple(Ui.stroke(Ui.SURF, Ui.LINE, 16), 16));
        ImageView ic = new ImageView(m); ic.setImageDrawable(new Glyph(Glyph.K.SOUND, Ui.accent)); card.addView(ic, Ui.lp(Ui.dp(24), Ui.dp(24)));
        LinearLayout t = Ui.col(m); t.addView(Ui.line(m, "Your listening", 16, Ui.TEXT, Ui.BOLD));
        TextView sub = Ui.text(m, "See what you played this week and this month", 13, Ui.DIM, Ui.REG); t.addView(sub);
        card.addView(t, Ui.lp(0, -2, 1, 14, 0, 6, 0));
        ImageView go = new ImageView(m); go.setImageDrawable(new Glyph(Glyph.K.NEXT, Ui.FAINT)); card.addView(go, Ui.lp(Ui.dp(18), Ui.dp(18)));
        card.setOnClickListener(v -> m.go(() -> yourListening(7)));
        body.addView(Ui.press(card), Ui.lp(-1, -2, 0, 20, 18, 20, 0));
        m.get("/lite/v1/history/summary?days=7", w -> {
            if (w.optInt("plays") == 0) return;
            JSONObject a = Api.arr(w, "topArtists").optJSONObject(0);
            sub.setText("This week: " + hm(w.optInt("minutes")) + ", " + MainActivity.songs(w.optInt("songs")) + (a != null ? ", mostly " + a.optString("name") : ""));
        }, e -> {});
    }

    void yourListening(int days) {
        LinearLayout c = m.scrollPage();
        backBar(c, "Your listening");
        LinearLayout seg = Ui.row(m); seg.setPadding(Ui.dp(20), Ui.dp(4), Ui.dp(20), Ui.dp(4));
        seg.addView(m.chip("This week", days == 7, v -> { if (days != 7) yourListening(7); }), Ui.lp(-2, -2, 0, 0, 0, 8, 0));
        seg.addView(m.chip("This month", days == 30, v -> { if (days != 30) yourListening(30); }));
        c.addView(seg);
        LinearLayout body = Ui.col(m); c.addView(body); loading(body, 3);
        m.get("/lite/v1/history/summary?days=" + days, r -> {
            body.removeAllViews();
            if (r.optInt("plays") == 0) { TextView t = Ui.text(m, "Nothing played " + (days == 7 ? "this week" : "this month") + " yet. Songs count once you've listened to them for a bit.", 15, Ui.DIM, Ui.REG); t.setPadding(Ui.dp(20), Ui.dp(16), Ui.dp(20), 0); body.addView(t); return; }
            LinearLayout stats = Ui.row(m); stats.setPadding(Ui.dp(20), Ui.dp(10), Ui.dp(10), 0);
            String[][] st = {{hm(r.optInt("minutes")), "listened"}, {String.valueOf(r.optInt("songs")), r.optInt("songs") == 1 ? "song" : "songs"}, {String.valueOf(r.optInt("artists")), r.optInt("artists") == 1 ? "artist" : "artists"}};
            for (int i = 0; i < 3; i++) {
                LinearLayout s2 = Ui.col(m); s2.setPadding(Ui.dp(14), Ui.dp(12), Ui.dp(14), Ui.dp(12)); s2.setBackground(Ui.stroke(Ui.SURF, Ui.LINE, 18));
                s2.addView(Ui.text(m, st[i][0], 20, Ui.TEXT, Ui.BLACK)); s2.addView(Ui.line(m, st[i][1], 12, Ui.DIM, Ui.REG));
                stats.addView(s2, Ui.lp(0, -2, 1, 0, 0, 10, 0)); Ui.rise(s2, 60 * i);
            }
            body.addView(stats);
            int fresh = r.optInt("newArtists");
            if (fresh > 0) { TextView t = Ui.text(m, "✨ " + fresh + (fresh == 1 ? " artist" : " artists") + " you hadn't played before", 13, Ui.DIM, Ui.REG); t.setPadding(Ui.dp(20), Ui.dp(10), Ui.dp(20), 0); body.addView(t); }
            section(body, "Minutes each day", null);
            JSONArray bars = Api.arr(r, "bars"); int max = 1;
            for (int i = 0; i < bars.length(); i++) max = Math.max(max, bars.optJSONObject(i).optInt("minutes"));
            LinearLayout chart = Ui.row(m); chart.setGravity(Gravity.BOTTOM); chart.setPadding(Ui.dp(20), 0, Ui.dp(20), 0);
            for (int i = 0; i < bars.length(); i++) {
                JSONObject b = bars.optJSONObject(i);
                LinearLayout col = Ui.col(m); col.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
                View bar = new View(m); bar.setBackground(Ui.round(Ui.accent, days == 7 ? 6 : 3)); bar.setPivotY(Ui.dp(130)); bar.setScaleY(0f);
                float frac = b.optInt("minutes") == 0 ? 0f : Math.max(0.04f, b.optInt("minutes") / (float) max);
                col.addView(bar, Ui.lp(-1, Ui.dp(130)));
                bar.animate().scaleY(frac).setStartDelay(100L + i * (days == 7 ? 60L : 15L)).setDuration(700).setInterpolator(MainActivity.EASE).start();
                TextView d = Ui.text(m, days == 7 || i % 5 == 0 ? b.optString("day") : "", 11, Ui.DIM, Ui.REG); d.setGravity(Gravity.CENTER);
                col.addView(d, Ui.lp(-1, Ui.dp(18)));
                chart.addView(col, Ui.lp(0, -2, 1, days == 7 ? 3 : 1, 0, days == 7 ? 3 : 1, 0));
            }
            body.addView(chart);
            JSONArray ta = Api.arr(r, "topArtists");
            if (ta.length() > 0) {
                section(body, "Most played artists", null);
                LinearLayout sh = shelf(body);
                for (int i = 0; i < ta.length(); i++) {
                    JSONObject a = ta.optJSONObject(i);
                    JSONObject x = MainActivity.obj("id", a.optString("id"), "name", a.optString("name"), "coverUrl", a.optString("coverUrl"));
                    View v = artistBubble(x, Ui.dp(104)); sh.addView(v); Ui.rise(v, 50 * i);
                }
            }
            JSONArray ts = Api.arr(r, "topSongs");
            if (ts.length() > 0) {
                section(body, "Most played songs", null);
                LinearLayout l = Ui.col(m); l.setPadding(Ui.dp(12), 0, Ui.dp(12), 0);
                for (int i = 0; i < ts.length(); i++) {
                    JSONObject x = ts.optJSONObject(i); int n = x.optInt("plays"); String sid = x.optString("id");
                    View v = songRow(x.optString("name"), x.optString("artist") + "  ·  " + n + (n == 1 ? " play" : " plays"), x.optString("coverUrl"), false, y -> m.play(MainActivity.cmd("play_song", "id", sid)), null);
                    l.addView(v); Ui.rise(v, 40 * i);
                }
                body.addView(l);
            }
            JSONArray sy = Api.arr(r, "styles");
            if (sy.length() > 0) {
                section(body, "Styles", null);
                double mx = 1; for (int i = 0; i < sy.length(); i++) mx = Math.max(mx, sy.optJSONObject(i).optInt("plays"));
                for (int i = 0; i < sy.length(); i++) body.addView(bar(sy.optJSONObject(i).optString("style"), sy.optJSONObject(i).optInt("plays") / mx, i));
            }
        }, e -> problem(body, e, () -> yourListening(days)));
    }

    // =================================================================================== what it learned
    private static final String[][] TASTE_INFO = {{"likes", "The songs you liked. Take one out and it isn't a like any more."},
            {"songs", "Every song it learned something about, and what: played through, skipped, liked. Forget one and it's as if it had never played."},
            {"artists", "The artists it leans towards, from what you played and liked. Forget one to start that artist from scratch."},
            {"less", "Artists and songs it picks less, or never. Take one back and it can come up again."}};
    void taste(String what, String title) {
        FrameLayout f = new FrameLayout(m); m.setPage(f);
        LinearLayout head = Ui.col(m); backBar(head, title);
        String info = ""; for (String[] x : TASTE_INFO) if (x[0].equals(what)) info = x[1];
        TextView it = Ui.text(m, info, 13, Ui.DIM, Ui.REG); it.setPadding(Ui.dp(10), 0, Ui.dp(10), Ui.dp(8)); head.addView(it);
        LinearLayout ph = Ui.col(m); ph.setPadding(0, m.topInset + Ui.dp(60), 0, 0); loading(ph, 5); f.addView(ph);
        m.get("/lite/v1/taste/list?what=" + Api.enc(what), r -> {
            f.removeAllViews();
            List<Object> items = list(Api.arr(r, "items"));
            if (items.isEmpty()) { LinearLayout c = Ui.col(m); head.setPadding(0, m.topInset, 0, 0); c.addView(head); TextView t = Ui.text(m, "Nothing here yet.", 15, Ui.DIM, Ui.REG); t.setPadding(Ui.dp(20), Ui.dp(10), 0, 0); c.addView(t); f.addView(c); return; }
            final ListView[] lv = new ListView[1];
            lv[0] = listPage(head, items, o -> {
                JSONObject x = (JSONObject) o; boolean artist = x.optString("kind").equals("artist");
                String sub = (x.optString("artist").isEmpty() ? "" : x.optString("artist")) + (x.optString("marks").isEmpty() ? "" : (x.optString("artist").isEmpty() ? "" : "  ·  ") + x.optString("marks"));
                LinearLayout row = (LinearLayout) songRow(x.optString("name"), sub, x.optString("coverUrl").isEmpty() ? null : x.optString("coverUrl"), false,
                        v -> { if (artist) m.go(() -> artist(x.optString("id"), x.optString("name"))); else m.play(MainActivity.cmd("play_song", "id", x.optString("id"))); }, null);
                ImageView forget = m.icon(Glyph.K.CLOSE, 18, v -> m.post("POST", "/lite/v1/taste/forget", MainActivity.obj("kind", x.optString("kind"), "id", x.optString("id")), y -> {
                    items.remove(x); changed(lv[0]); homeData = null;
                    m.snack(x.optString("kind").equals("like") ? "Not a like any more" : "Forgotten: " + x.optString("name")); }));
                forget.setImageDrawable(new Glyph(Glyph.K.CLOSE, Ui.FAINT)); forget.setContentDescription("Forget");
                row.addView(forget, Ui.lp(Ui.dp(40), Ui.dp(40)));
                return row;
            });
            f.addView(lv[0], new FrameLayout.LayoutParams(-1, -1));
        }, e -> { f.removeAllViews(); LinearLayout p = Ui.col(m); p.setPadding(0, m.topInset, 0, 0); f.addView(p); problem(p, e, () -> taste(what, title)); });
    }

    private void fillHome(LinearLayout c, JSONObject r, TextView greet, TextView ask) {
        greet.setText(r.optString("greeting")); ask.setText(r.optString("ask"));
        int d = 0;
        JSONObject t = Player.track(), now = t == null ? null : MainActivity.obj("title", t.optString("title"), "artist", t.optString("artist"),
                "coverUrl", t.optString("coverUrl"), "source", Player.state == null ? "" : Player.state.optString("source"));
        if (now != null) {
            View cont = continueCard(now); c.addView(cont, Ui.lp(-1, -2, 0, 20, 14, 20, 0)); Ui.rise(cont, d += 60);
        }
        if (!r.optBoolean("learned")) {
            TextView tip = Ui.text(m, "Tip: like ♥, skip and tap “less of this” as you listen. These picks learn from it.", 14, Ui.DIM, Ui.REG);
            tip.setPadding(Ui.dp(16), Ui.dp(14), Ui.dp(16), Ui.dp(14)); tip.setBackground(Ui.stroke(Ui.SURF, Ui.LINE, 16));
            c.addView(tip, Ui.lp(-1, -2, 0, 20, 14, 20, 0));
        }
        LinearLayout listen = Ui.col(m); c.addView(listen); listening(listen);
        JSONArray made = Api.arr(r, "made");
        if (made.length() > 0) {
            section(c, "Made for you", "Mixes from what you like, new every time");
            LinearLayout s = shelf(c);
            for (int i = 0; i < made.length(); i++) { View v = mixCard(made.optJSONObject(i), Ui.dp(156)); s.addView(v); Ui.rise(v, d + 50 * i); }
        }
        JSONArray moods = Api.arr(r, "moods");
        section(c, "What do you feel like?", "Pick the kind of sound; it starts right away");
        LinearLayout ms = shelf(c);
        for (int i = 0; i < moods.length(); i++) { View v = moodCard(moods.optJSONObject(i), i); ms.addView(v); Ui.rise(v, 40 * i); }
        JSONArray yours = Api.arr(r, "yours");
        if (yours.length() > 0) {
            section(c, "Yours", null);
            LinearLayout s = shelf(c);
            for (int i = 0; i < yours.length(); i++) s.addView(mixCard(yours.optJSONObject(i), Ui.dp(136)));
        }
        JSONArray rec = Api.arr(r, "recent");
        if (rec.length() > 0) {
            section(c, "Jump back in", null);
            LinearLayout s = shelf(c);
            for (int i = 0; i < rec.length(); i++) {
                JSONObject x = rec.optJSONObject(i);
                if (x.optString("kind").equals("album")) s.addView(albumCard(x, Ui.dp(128)));
                else { String id = x.optString("id"); ImageView iv = Ui.image(m, 16); Covers.into(iv, x.optString("coverUrl"));
                    s.addView(card(iv, Ui.dp(128), x.optString("title"), x.optString("subtitle"), v -> m.play(MainActivity.cmd("play_song", "id", id)), null)); }
            }
        }
        JSONArray arts = Api.arr(r, "artists");
        if (arts.length() > 0) {
            section(c, "Your artists", null);
            LinearLayout s = shelf(c);
            for (int i = 0; i < arts.length(); i++) s.addView(artistBubble(arts.optJSONObject(i), Ui.dp(104)));
        }
        JSONArray fresh = Api.arr(r, "fresh");
        if (fresh.length() > 0) {
            section(c, "Fresh in the library", "The latest albums added");
            LinearLayout s = shelf(c);
            for (int i = 0; i < fresh.length(); i++) s.addView(albumCard(fresh.optJSONObject(i), Ui.dp(140)));
        }
        JSONArray more = Api.arr(r, "more");
        if (more.length() > 0) {
            section(c, "Explore", "By decade, language and style");
            Flow f = new Flow(m); f.setPadding(Ui.dp(20), 0, Ui.dp(20), 0);
            for (int i = 0; i < more.length(); i++) {
                JSONObject x = more.optJSONObject(i); String id = x.optString("id");
                f.addView(m.chip(x.optString("title"), false, v -> m.go(() -> mix(id))));
            }
            c.addView(f);
        }
    }

    private LinearLayout updateSlot;

    /** On Home: a card when a newer Karu Music is on the server (until updated or put off with "Later"). */
    void showUpdate() {
        JSONObject v = Updater.available;
        if (updateSlot == null || !updateSlot.isAttachedToWindow() && updateSlot.getParent() == null) return;
        updateSlot.removeAllViews();
        if (v == null || Updater.skipped(m, v)) return;
        LinearLayout card = Ui.row(m); card.setPadding(Ui.dp(16), Ui.dp(14), Ui.dp(10), Ui.dp(14));
        card.setBackground(Ui.ripple(Ui.stroke(Ui.alpha(Ui.accent, 0x1A), Ui.alpha(Ui.accent, 0x88), 18), 18));
        ImageView ic = new ImageView(m); ic.setImageDrawable(new Glyph(Glyph.K.DOWN, Ui.accent)); ic.setPadding(Ui.dp(8), Ui.dp(8), Ui.dp(8), Ui.dp(8));
        ic.setBackground(Ui.round(Ui.alpha(Ui.accent, 0x33), 20)); card.addView(ic, Ui.lp(Ui.dp(40), Ui.dp(40)));
        LinearLayout t = Ui.col(m);
        t.addView(Ui.line(m, "Karu Music " + v.optString("versionName") + " is ready", 16, Ui.TEXT, Ui.BOLD));
        String first = v.optString("notes").split("\\n")[0];
        t.addView(Ui.line(m, first.isEmpty() ? "Tap to see what's new" : first, 13, Ui.DIM, Ui.REG));
        card.addView(t, Ui.lp(0, -2, 1, 12, 0, 6, 0));
        TextView later = Ui.text(m, "Later", 13, Ui.DIM, Ui.MED); later.setPadding(Ui.dp(10), Ui.dp(8), Ui.dp(10), Ui.dp(8));
        later.setOnClickListener(x -> { Updater.skip(m, v); updateSlot.animate().alpha(0f).setDuration(200).withEndAction(() -> { updateSlot.removeAllViews(); updateSlot.setAlpha(1f); }).start(); });
        card.addView(later);
        card.setOnClickListener(x -> m.updateSheet(v));
        updateSlot.addView(Ui.press(card), Ui.lp(-1, -2, 0, 20, 16, 20, 0));
        Ui.rise(card, 120);
    }

    private View continueCard(JSONObject now) {
        LinearLayout r = Ui.row(m); r.setPadding(Ui.dp(10), Ui.dp(10), Ui.dp(14), Ui.dp(10));
        r.setBackground(Ui.ripple(Ui.stroke(Ui.SURF, Ui.LINE, 18), 18));
        ImageView iv = Ui.image(m, 12); Covers.into(iv, now.optString("coverUrl")); r.addView(iv, Ui.lp(Ui.dp(52), Ui.dp(52)));
        LinearLayout t = Ui.col(m);
        TextView k = Ui.text(m, "CONTINUE", 10, Ui.accent, Ui.BOLD); k.setLetterSpacing(0.15f); t.addView(k);
        t.addView(Ui.line(m, now.optString("title"), 16, Ui.TEXT, Ui.MED));
        t.addView(Ui.line(m, now.optString("artist") + "  ·  " + now.optString("source"), 13, Ui.DIM, Ui.REG));
        r.addView(t, Ui.lp(0, -2, 1, 12, 0, 0, 0));
        ImageView p = new ImageView(m); p.setImageDrawable(new Glyph(Player.playing ? Glyph.K.PAUSE : Glyph.K.PLAY, Ui.TEXT)); r.addView(p, Ui.lp(Ui.dp(26), Ui.dp(26)));
        r.setOnClickListener(v -> { if (!Player.playing) Player.send(m, Player.TOGGLE); m.player.open(); });
        return Ui.press(r);
    }

    private static final int[][] MOOD_COLORS = {{0xFF5B8DEF, 0xFF1D2B64}, {0xFF43C6AC, 0xFF191654}, {0xFFFF6A5B, 0xFF6B1238}, {0xFFB18CFF, 0xFF2B1A5A}, {0xFFFFB45B, 0xFF4A1F3D}};
    private View moodCard(JSONObject x, int i) {
        int[] col = MOOD_COLORS[i % MOOD_COLORS.length];
        FrameLayout f = new FrameLayout(m);
        f.setBackground(Ui.ripple(Ui.grad(col[0], col[1], 20, GradientDrawable.Orientation.TL_BR), 20));
        Ui.clip(f, 20);
        Waves w = new Waves(m, Ui.alpha(Color.WHITE, 0x30), i);
        f.addView(w, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout t = Ui.col(m); t.setPadding(Ui.dp(16), Ui.dp(14), Ui.dp(16), Ui.dp(14)); t.setGravity(Gravity.BOTTOM);
        t.addView(Ui.text(m, x.optString("title"), 20, Color.WHITE, Ui.BLACK));
        TextView s = Ui.text(m, x.optString("subtitle"), 12, 0xDDFFFFFF, Ui.REG); s.setMaxLines(2); t.addView(s);
        f.addView(t, new FrameLayout.LayoutParams(-1, -1));
        String id = x.optString("id");
        f.setOnClickListener(v -> m.play(MainActivity.cmd("play_mix", "id", id), x.optString("title") + ": here it comes"));
        f.setOnLongClickListener(v -> { m.go(() -> mix(id)); return true; });
        Ui.press(f);
        f.setLayoutParams(Ui.lp(Ui.dp(170), Ui.dp(110), 0, 0, 0, 12, 0));
        return f;
    }

    /** Radio Karu: tap and it starts on a random song, then plays what fits. */
    private View radioHero() {
        FrameLayout f = new FrameLayout(m);
        f.setBackground(Ui.ripple(Ui.grad(Ui.mix(Ui.accent, 0xFF000000, 0.15f), Ui.mix(Ui.deep, 0xFF000000, 0.2f), 26, GradientDrawable.Orientation.TL_BR), 26));
        Ui.clip(f, 26);
        Rings rings = new Rings(m);
        FrameLayout.LayoutParams rl = new FrameLayout.LayoutParams(Ui.dp(240), Ui.dp(240), Gravity.END | Gravity.CENTER_VERTICAL); rl.rightMargin = -Ui.dp(60);
        f.addView(rings, rl);
        LinearLayout t = Ui.col(m); t.setPadding(Ui.dp(22), Ui.dp(20), Ui.dp(22), Ui.dp(18));
        TextView k = Ui.text(m, "RADIO KARU", 12, Ui.alpha(Ui.on(Ui.accent), 0xCC), Ui.BOLD); k.setLetterSpacing(0.22f); t.addView(k);
        t.addView(Ui.text(m, "Tune in", 34, Ui.on(Ui.accent), Ui.BLACK), Ui.lp(-2, -2, 0, 0, 4, 0, 0));
        TextView s = Ui.text(m, "Starts on a random song, then plays what fits with it", 14, Ui.alpha(Ui.on(Ui.accent), 0xBB), Ui.REG);
        t.addView(s, Ui.lp(Ui.dp(210), -2, 0, 0, 4, 0, 0));
        f.addView(t, new FrameLayout.LayoutParams(-1, -1));
        ImageView p = new ImageView(m); p.setImageDrawable(new Glyph(Glyph.K.RADIO, Ui.accent)); p.setPadding(Ui.dp(14), Ui.dp(14), Ui.dp(14), Ui.dp(14));
        p.setBackground(Ui.round(0xFF0B0C12, 30)); p.setElevation(Ui.dp(8));
        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(Ui.dp(60), Ui.dp(60), Gravity.END | Gravity.BOTTOM); pl.setMargins(0, 0, Ui.dp(18), Ui.dp(18));
        f.addView(p, pl);
        f.setOnClickListener(v -> { rings.kick(); Ui.pop(p); m.play(MainActivity.cmd("radio_karu"), "Radio Karu: tuning in…"); });
        return Ui.press(f);
    }

    /** Circles spreading out like radio waves; faster when kicked and while playing. */
    static final class Rings extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); private float phase, speed = 1;
        Rings(Context c) { super(c); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(Ui.dp(2)); }
        void kick() { speed = 5; }
        @Override protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, R = getWidth() / 2f;
            phase = (phase + 0.004f * speed * (Player.playing ? 1.6f : 1f)) % 1f; speed = Math.max(1, speed * 0.97f);
            for (int i = 0; i < 4; i++) {
                float f = (phase + i / 4f) % 1f;
                p.setColor(Ui.alpha(Color.WHITE, (int) (90 * (1 - f))));
                c.drawCircle(cx, cy, R * (0.15f + 0.85f * f), p);
            }
            postInvalidateOnAnimation();
        }
    }

    /** Slow soft waves for the mood cards. */
    static final class Waves extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); private final int seed; private final android.graphics.Path path = new android.graphics.Path();
        Waves(Context c, int color, int seed) { super(c); this.seed = seed; p.setColor(color); }
        @Override protected void onDraw(Canvas c) {
            float t = SystemClock.uptimeMillis() / 1000f, w = getWidth(), h = getHeight();
            for (int k = 0; k < 2; k++) {
                path.reset(); path.moveTo(0, h);
                for (int x = 0; x <= w; x += 8) {
                    float y = h * (0.35f + 0.12f * k) + (float) Math.sin(x / w * 6.28 * (1 + k * 0.5) + t * (0.6 + 0.2 * seed) + k) * h * 0.08f;
                    path.lineTo(x, y);
                }
                path.lineTo(w, h); path.close(); c.drawPath(path, p);
            }
            postInvalidateDelayed(40);
        }
    }

    /** Wraps its children onto several lines (chips). */
    static final class Flow extends ViewGroup {
        Flow(Context c) { super(c); }
        @Override protected void onMeasure(int ws, int hs) {
            int max = MeasureSpec.getSize(ws) - getPaddingLeft() - getPaddingRight(), x = 0, y = 0, rowH = 0, gap = Ui.dp(8);
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i); v.measure(MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED);
                if (x > 0 && x + v.getMeasuredWidth() > max) { x = 0; y += rowH + gap; rowH = 0; }
                x += v.getMeasuredWidth() + gap; rowH = Math.max(rowH, v.getMeasuredHeight());
            }
            setMeasuredDimension(MeasureSpec.getSize(ws), y + rowH + getPaddingTop() + getPaddingBottom());
        }
        @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
            int max = r - l - getPaddingLeft() - getPaddingRight(), x = 0, y = getPaddingTop(), rowH = 0, gap = Ui.dp(8);
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                if (x > 0 && x + v.getMeasuredWidth() > max) { x = 0; y += rowH + gap; rowH = 0; }
                v.layout(getPaddingLeft() + x, y, getPaddingLeft() + x + v.getMeasuredWidth(), y + v.getMeasuredHeight());
                x += v.getMeasuredWidth() + gap; rowH = Math.max(rowH, v.getMeasuredHeight());
            }
        }
    }

    // =================================================================================== Library
    void library() {
        LinearLayout page = Ui.col(m); page.setPadding(0, m.topInset, 0, 0);
        TextView title = Ui.text(m, "Library", 32, Ui.TEXT, Ui.BLACK); title.setPadding(Ui.dp(20), Ui.dp(16), Ui.dp(20), Ui.dp(10)); page.addView(title);
        LinearLayout sr = Ui.row(m); sr.setBackground(Ui.round(Ui.SURF2, 18)); sr.setPadding(Ui.dp(14), 0, Ui.dp(6), 0);
        ImageView si = new ImageView(m); si.setImageDrawable(new Glyph(Glyph.K.SEARCH, Ui.DIM)); sr.addView(si, Ui.lp(Ui.dp(20), Ui.dp(20)));
        EditText q = new EditText(m); q.setHint("Artists, albums, songs"); q.setHintTextColor(Ui.FAINT); q.setTextColor(Ui.TEXT); q.setSingleLine(true); q.setBackground(null);
        q.setImeOptions(EditorInfo.IME_ACTION_SEARCH); q.setTextSize(16);
        q.setOnEditorActionListener((v, id, e) -> {
            String s = q.getText().toString().trim();
            if (!s.isEmpty()) { ((InputMethodManager) m.getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(q.getWindowToken(), 0); m.go(() -> search(s)); }
            return true;
        });
        sr.addView(q, Ui.lp(0, Ui.dp(50), 1, 8, 0, 0, 0));
        page.addView(sr, Ui.lp(-1, Ui.dp(50), 0, 20, 0, 20, 12));
        LinearLayout segs = Ui.row(m); segs.setPadding(Ui.dp(20), 0, Ui.dp(20), 0);
        String[] names = {"Artists", "Albums", "Genres", "Liked", "On this phone"};
        for (int i = 0; i < 5; i++) { final int k = i; TextView c = m.chip(names[i], libSeg == i, v -> { libSeg = k; m.tab(1); }); segs.addView(c, Ui.lp(-2, -2, 0, 0, 0, 8, 0)); }
        page.addView(Ui.hscroll(m, segs), Ui.lp(-1, -2, 0, 0, 0, 0, 6));
        FrameLayout body = new FrameLayout(m);
        page.addView(body, Ui.lp(-1, 0, 1, 0, 0, 0, 0));
        m.setPage(page);
        if (libSeg == 0) artists(body); else if (libSeg == 1) albums(body); else if (libSeg == 2) genres(body); else if (libSeg == 3) liked(body); else kept(body);
    }

    private static final String[][] SORTS = {{"name", "A–Z"}, {"loved", "Your favourites"}, {"songs", "Most songs"}, {"albums", "Most albums"}, {"new", "Newest"}, {"random", "Surprise me"}};

    private void artists(FrameLayout body) {
        LinearLayout box = Ui.col(m);
        LinearLayout sorts = Ui.row(m); sorts.setPadding(Ui.dp(20), Ui.dp(4), Ui.dp(20), Ui.dp(4));
        for (String[] s : SORTS) sorts.addView(m.chip(s[1], artistSort.equals(s[0]), v -> { artistSort = s[0]; m.tab(1); }), Ui.lp(-2, -2, 0, 0, 0, 8, 0));
        box.addView(Ui.hscroll(m, sorts));
        LinearLayout styles = Ui.row(m); styles.setPadding(Ui.dp(20), Ui.dp(4), Ui.dp(20), Ui.dp(6));
        box.addView(Ui.hscroll(m, styles));
        FrameLayout listBox = new FrameLayout(m);
        box.addView(listBox, Ui.lp(-1, 0, 1, 0, 0, 0, 0));
        body.addView(box, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout ph = Ui.col(m); loading(ph, 6); listBox.addView(ph);
        m.get("/lite/v1/library/bands?sort=" + artistSort + "&style=" + Api.enc(artistStyle), r -> {
            listBox.removeAllViews();
            JSONArray st = Api.arr(r, "styles");
            styles.addView(m.chip("All styles", artistStyle.isEmpty(), v -> { artistStyle = ""; m.tab(1); }), Ui.lp(-2, -2, 0, 0, 0, 8, 0));
            for (int i = 0; i < st.length(); i++) {
                JSONObject s = st.optJSONObject(i); String id = s.optString("id");
                styles.addView(m.chip(s.optString("name") + "  " + s.optInt("count"), artistStyle.equals(id), v -> { artistStyle = id; m.tab(1); }), Ui.lp(-2, -2, 0, 0, 0, 8, 0));
            }
            JSONArray a = Api.arr(r, "artists");
            List<Object> items = new ArrayList<>(); String letter = "";
            for (int i = 0; i < a.length(); i++) {
                JSONObject x = a.optJSONObject(i);
                if (artistSort.equals("name")) { String l = initial(x.optString("name")); if (!Character.isLetter(l.charAt(0))) l = "#"; if (!l.equals(letter)) { letter = l; items.add(l); } }
                items.add(x);
            }
            TextView count = Ui.text(m, a.length() + " artists", 13, Ui.FAINT, Ui.REG); count.setPadding(Ui.dp(8), Ui.dp(4), 0, Ui.dp(6));
            ListView lv = listPage(count, items, o -> o instanceof String ? letterRow((String) o) : artistRow((JSONObject) o));
            lv.setPadding(Ui.dp(12), 0, Ui.dp(12), Ui.dp(190) + m.bottomInset);
            count.setPadding(Ui.dp(8), Ui.dp(4), 0, Ui.dp(6));
            lv.setFastScrollEnabled(a.length() > 60);
            listBox.addView(lv, new FrameLayout.LayoutParams(-1, -1));
            lv.setAlpha(0f); lv.animate().alpha(1f).setDuration(300).start();
        }, e -> { listBox.removeAllViews(); LinearLayout p = Ui.col(m); listBox.addView(p); problem(p, e, () -> m.tab(1)); });
    }

    private View letterRow(String l) {
        TextView t = Ui.text(m, l, 20, Ui.accent, Ui.BLACK); t.setPadding(Ui.dp(10), Ui.dp(16), 0, Ui.dp(4)); return t;
    }

    private View artistRow(JSONObject a) {
        LinearLayout r = Ui.row(m); r.setPadding(Ui.dp(8), Ui.dp(7), Ui.dp(4), Ui.dp(7));
        r.setBackground(Ui.ripple(Ui.round(0, 14), 14));
        FrameLayout f = new FrameLayout(m);
        TextView ini = Ui.text(m, initial(a.optString("name")), 18, Ui.DIM, Ui.BOLD); ini.setGravity(Gravity.CENTER);
        f.addView(ini, new FrameLayout.LayoutParams(-1, -1));
        ImageView iv = Ui.circle(m); iv.setBackground(null); Covers.into(iv, a.optString("coverUrl")); f.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        GradientDrawable bg = new GradientDrawable(); bg.setShape(GradientDrawable.OVAL); bg.setColor(Ui.SURF2); f.setBackground(bg);
        r.addView(f, Ui.lp(Ui.dp(52), Ui.dp(52)));
        LinearLayout t = Ui.col(m);
        t.addView(Ui.line(m, a.optString("name"), 16, Ui.TEXT, Ui.MED));
        String sub = a.optInt("albumCount") + (a.optInt("albumCount") == 1 ? " album" : " albums") + "  ·  " + a.optInt("songCount") + " songs" + (a.optString("style").isEmpty() ? "" : "  ·  " + a.optString("style"));
        t.addView(Ui.line(m, sub, 13, Ui.DIM, Ui.REG));
        r.addView(t, Ui.lp(0, -2, 1, 14, 0, 4, 0));
        if (a.optDouble("score", 0) > 0) { ImageView h = new ImageView(m); h.setImageDrawable(new Glyph(Glyph.K.HEART_ON, Ui.alpha(Ui.RED, 0xCC))); r.addView(h, Ui.lp(Ui.dp(14), Ui.dp(14), 0, 0, 0, 6, 0)); }
        String id = a.optString("id"), name = a.optString("name");
        ImageView play = m.icon(Glyph.K.SHUFFLE, 20, v -> m.play(MainActivity.cmd("play_artist", "id", id, "shuffle", true), "Shuffling " + name));
        play.setImageDrawable(new Glyph(Glyph.K.SHUFFLE, Ui.DIM));
        r.addView(play, Ui.lp(Ui.dp(42), Ui.dp(42)));
        r.setOnClickListener(v -> m.go(() -> artist(id, name)));
        return r;
    }

    private static final String[][] ALBUM_TYPES = {{"newest", "Newest"}, {"recent", "Played lately"}, {"frequent", "Most played"}, {"random", "Random"}, {"alphabeticalByName", "A–Z"}};

    private void albums(FrameLayout body) {
        LinearLayout box = Ui.col(m);
        LinearLayout types = Ui.row(m); types.setPadding(Ui.dp(20), Ui.dp(4), Ui.dp(20), Ui.dp(8));
        for (String[] s : ALBUM_TYPES) types.addView(m.chip(s[1], albumType.equals(s[0]), v -> { albumType = s[0]; m.tab(1); }), Ui.lp(-2, -2, 0, 0, 0, 8, 0));
        box.addView(Ui.hscroll(m, types));
        FrameLayout g = new FrameLayout(m); box.addView(g, Ui.lp(-1, 0, 1, 0, 0, 0, 0));
        body.addView(box, new FrameLayout.LayoutParams(-1, -1));
        albumGrid(g, "/lite/v1/library/albums?type=" + albumType + "&size=60", null);
    }

    /** Albums two by two, more loaded as you get to the end. */
    private void albumGrid(FrameLayout g, String path, View header) {
        List<Object> pairs = new ArrayList<>();
        int w = (m.getResources().getDisplayMetrics().widthPixels - Ui.dp(24 + 16 + 14)) / 2;
        ListView lv = listPage(header, pairs, o -> {
            JSONObject[] two = (JSONObject[]) o; LinearLayout r = Ui.row(m); r.setGravity(Gravity.TOP); r.setPadding(Ui.dp(8), Ui.dp(6), 0, Ui.dp(10));
            for (JSONObject a : two) if (a != null) r.addView(albumCard(a, w));
            return r;
        });
        g.addView(lv, new FrameLayout.LayoutParams(-1, -1));
        final int[] offset = {0}; final boolean[] busy = {false}, more = {true};
        Runnable load = new Runnable() { @Override public void run() {
            if (busy[0] || !more[0]) return; busy[0] = true;
            m.get(path + "&offset=" + offset[0], r -> {
                JSONArray a = Api.arr(r, "albums"); more[0] = r.optBoolean("more"); offset[0] += a.length(); busy[0] = false;
                for (int i = 0; i < a.length(); i += 2) pairs.add(new JSONObject[]{a.optJSONObject(i), i + 1 < a.length() ? a.optJSONObject(i + 1) : null});
                changed(lv);
            }, e -> { busy[0] = false; m.snack(e); });
        } };
        lv.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView v, int s) {}
            @Override public void onScroll(AbsListView v, int first, int visible, int total) { if (first + visible >= total - 2) load.run(); }
        });
        load.run();
    }

    private void genres(FrameLayout body) {
        LinearLayout ph = Ui.col(m); loading(ph, 6); body.addView(ph);
        m.get("/lite/v1/library/genres", r -> {
            body.removeAllViews();
            JSONArray gs = Api.arr(r, "genres");
            List<Object> items = list(gs);
            ListView lv = listPage(null, items, o -> {
                JSONObject g = (JSONObject) o; String name = g.optString("name");
                int hue = Math.abs(name.hashCode()) % 360;
                LinearLayout row = Ui.row(m); row.setPadding(Ui.dp(8), Ui.dp(7), Ui.dp(8), Ui.dp(7)); row.setBackground(Ui.ripple(Ui.round(0, 14), 14));
                View dot = new View(m); dot.setBackground(Ui.grad(Color.HSVToColor(new float[]{hue, 0.6f, 0.95f}), Color.HSVToColor(new float[]{(hue + 40) % 360, 0.7f, 0.4f}), 12, GradientDrawable.Orientation.TL_BR));
                row.addView(dot, Ui.lp(Ui.dp(48), Ui.dp(48)));
                LinearLayout t = Ui.col(m); t.addView(Ui.line(m, name, 16, Ui.TEXT, Ui.MED)); t.addView(Ui.line(m, g.optInt("albumCount") + " albums  ·  " + g.optInt("songCount") + " songs", 13, Ui.DIM, Ui.REG));
                row.addView(t, Ui.lp(0, -2, 1, 14, 0, 0, 0));
                row.setOnClickListener(v -> m.go(() -> genre(name)));
                return row;
            });
            body.addView(lv, new FrameLayout.LayoutParams(-1, -1));
        }, e -> { body.removeAllViews(); LinearLayout p = Ui.col(m); body.addView(p); problem(p, e, () -> m.tab(1)); });
    }

    private void liked(FrameLayout body) {
        LinearLayout ph = Ui.col(m); loading(ph, 6); body.addView(ph);
        m.get("/lite/v1/likes", r -> {
            body.removeAllViews();
            JSONArray s = Api.arr(r, "songs");
            LinearLayout head = Ui.row(m); head.setPadding(Ui.dp(8), Ui.dp(4), 0, Ui.dp(10));
            if (s.length() == 0) { TextView t = Ui.text(m, "Nothing liked yet. Tap ♥ in the player, or double-tap the cover.", 15, Ui.DIM, Ui.REG); t.setPadding(Ui.dp(20), Ui.dp(20), Ui.dp(20), 0); body.addView(t); return; }
            head.addView(m.pill(Glyph.K.SHUFFLE, "Shuffle " + s.length() + " likes", true, v -> m.play(MainActivity.cmd("likes"), "Playing your likes")), Ui.lp(-2, -2, 0, 0, 0, 8, 0));
            head.addView(keepPill("likes", "all"));
            ListView lv = listPage(head, list(s), o -> { JSONObject x = (JSONObject) o; return songRow(x, x.optString("coverUrl"), v -> m.play(MainActivity.cmd("play_mix", "id", "likes", "from", x.optString("id"))), null); });
            head.setPadding(Ui.dp(8), Ui.dp(4), 0, Ui.dp(10));
            body.addView(lv, new FrameLayout.LayoutParams(-1, -1));
        }, e -> { body.removeAllViews(); LinearLayout p = Ui.col(m); body.addView(p); problem(p, e, () -> m.tab(1)); });
    }

    void search(String q) {
        LinearLayout c = m.scrollPage();
        backBar(c, "“" + q + "”");
        loading(c, 4);
        m.get("/lite/v1/library/search?q=" + Api.enc(q), r -> {
            while (c.getChildCount() > 1) c.removeViewAt(1);
            JSONArray ar = Api.arr(r, "artists"), al = Api.arr(r, "albums"), so = Api.arr(r, "songs");
            if (ar.length() + al.length() + so.length() == 0) { TextView t = Ui.text(m, "Nothing found for “" + q + "”.", 16, Ui.DIM, Ui.REG); t.setPadding(Ui.dp(20), Ui.dp(20), 0, 0); c.addView(t); return; }
            if (ar.length() > 0) { section(c, "Artists", null); LinearLayout s = shelf(c); for (int i = 0; i < ar.length(); i++) s.addView(artistBubble(ar.optJSONObject(i), Ui.dp(96))); }
            if (al.length() > 0) { section(c, "Albums", null); LinearLayout s = shelf(c); for (int i = 0; i < al.length(); i++) s.addView(albumCard(al.optJSONObject(i), Ui.dp(130))); }
            if (so.length() > 0) {
                section(c, "Songs", null);
                LinearLayout l = Ui.col(m); l.setPadding(Ui.dp(12), 0, Ui.dp(12), 0);
                for (int i = 0; i < so.length(); i++) { JSONObject x = so.optJSONObject(i); View v = songRow(x, x.optString("coverUrl"), v2 -> m.play(MainActivity.cmd("play_song", "id", x.optString("id"))), null); l.addView(v); if (i < 10) Ui.rise(v, 30 * i); }
                c.addView(l);
            }
        }, e -> problem(c, e, () -> search(q)));
    }

    // =================================================================================== artist, album, genre
    void artist(String id, String name) {
        LinearLayout c = m.scrollPage();
        backBar(c, null);
        LinearLayout head = Ui.col(m); head.setGravity(Gravity.CENTER_HORIZONTAL); head.setPadding(Ui.dp(20), 0, Ui.dp(20), 0);
        FrameLayout f = new FrameLayout(m);
        TextView ini = Ui.text(m, initial(name), 64, Ui.DIM, Ui.BLACK); ini.setGravity(Gravity.CENTER); f.addView(ini, new FrameLayout.LayoutParams(-1, -1));
        ImageView iv = Ui.circle(m); f.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        GradientDrawable bg = new GradientDrawable(); bg.setShape(GradientDrawable.OVAL); bg.setColors(new int[]{Ui.alpha(Ui.accent, 0x66), Ui.alpha(Ui.deep, 0xCC)}); f.setBackground(bg);
        f.setElevation(Ui.dp(12));
        head.addView(f, Ui.lp(Ui.dp(180), Ui.dp(180)));
        TextView n = Ui.text(m, name, 30, Ui.TEXT, Ui.BLACK); n.setGravity(Gravity.CENTER); head.addView(n, Ui.lp(-1, -2, 0, 0, 16, 0, 2));
        TextView sub = Ui.text(m, "", 14, Ui.DIM, Ui.REG); sub.setGravity(Gravity.CENTER); head.addView(sub);
        LinearLayout btns = Ui.row(m); btns.setGravity(Gravity.CENTER);
        btns.addView(m.pill(Glyph.K.SHUFFLE, "Shuffle", true, v -> m.play(MainActivity.cmd("play_artist", "id", id, "shuffle", true), "Shuffling " + name)), Ui.lp(-2, -2, 0, 0, 0, 8, 0));
        btns.addView(m.pill(Glyph.K.RADIO, "Radio", false, v -> m.play(MainActivity.cmd("radio", "query", name), "Radio like " + name)), Ui.lp(-2, -2, 0, 0, 0, 8, 0));
        head.addView(btns, Ui.lp(-1, -2, 0, 0, 18, 0, 0));
        c.addView(head); Ui.rise(head, 0);
        m.get("/lite/v1/library/artist/" + Api.enc(id), r -> {
            Covers.into(iv, r.optString("coverUrl"));
            JSONArray al = Api.arr(r, "albums");
            int songs = 0; for (int i = 0; i < al.length(); i++) songs += al.optJSONObject(i).optInt("songCount");
            sub.setText(al.length() + (al.length() == 1 ? " album" : " albums") + "  ·  " + songs + " songs");
            section(c, "Albums", null);
            int w = (m.getResources().getDisplayMetrics().widthPixels - Ui.dp(40 + 14)) / 2;
            for (int i = 0; i < al.length(); i += 2) {
                LinearLayout row = Ui.row(m); row.setGravity(Gravity.TOP); row.setPadding(Ui.dp(20), 0, 0, Ui.dp(16));
                for (int k = i; k < Math.min(i + 2, al.length()); k++) {
                    JSONObject a = al.optJSONObject(k);
                    try { a.put("artist", a.optInt("year") > 0 ? String.valueOf(a.optInt("year")) : a.optInt("songCount") + " songs"); } catch (Exception ignored) {}
                    row.addView(albumCard(a, w));
                }
                c.addView(row); Ui.rise(row, 50 * (i / 2));
            }
        }, e -> m.snack(e));
    }

    void album(String id) {
        LinearLayout c = m.scrollPage();
        backBar(c, null);
        LinearLayout head = Ui.col(m); head.setGravity(Gravity.CENTER_HORIZONTAL); head.setPadding(Ui.dp(20), Ui.dp(4), Ui.dp(20), 0);
        ImageView iv = Ui.image(m, 22); iv.setElevation(Ui.dp(18));
        int side = Math.min(m.getResources().getDisplayMetrics().widthPixels - Ui.dp(100), Ui.dp(280));
        head.addView(iv, Ui.lp(side, side));
        TextView n = Ui.text(m, "", 26, Ui.TEXT, Ui.BLACK); n.setGravity(Gravity.CENTER); head.addView(n, Ui.lp(-1, -2, 0, 0, 18, 0, 2));
        TextView ar = Ui.text(m, "", 16, Ui.accent, Ui.MED); ar.setGravity(Gravity.CENTER); head.addView(ar);
        TextView meta = Ui.text(m, "", 13, Ui.DIM, Ui.REG); meta.setGravity(Gravity.CENTER); head.addView(meta, Ui.lp(-1, -2, 0, 0, 4, 0, 0));
        LinearLayout btns = Ui.row(m); btns.setGravity(Gravity.CENTER);
        btns.addView(m.pill(Glyph.K.PLAY, "Play", true, v -> m.play(MainActivity.cmd("play_album", "id", id), "Playing the album")), Ui.lp(-2, -2, 0, 0, 0, 8, 0));
        btns.addView(m.pill(Glyph.K.SHUFFLE, "Shuffle", false, v -> m.play(MainActivity.cmd("play_album", "id", id, "shuffle", true), "Shuffling the album")), Ui.lp(-2, -2, 0, 0, 0, 8, 0));
        btns.addView(keepPill("album", id));
        head.addView(btns, Ui.lp(-1, -2, 0, 0, 18, 0, 10));
        c.addView(head); Ui.rise(head, 0);
        LinearLayout tracks = Ui.col(m); tracks.setPadding(Ui.dp(12), Ui.dp(8), Ui.dp(12), 0); c.addView(tracks);
        m.get("/lite/v1/library/album/" + Api.enc(id), r -> {
            Covers.into(iv, r.optString("coverUrl"));
            n.setText(r.optString("name")); ar.setText(r.optString("artist"));
            String aid = r.optString("artistId"), an = r.optString("artist");
            if (!aid.isEmpty()) ar.setOnClickListener(v -> m.go(() -> artist(aid, an)));
            JSONArray t = Api.arr(r, "tracks");
            int secs = r.optInt("duration");
            meta.setText((r.optInt("year") > 0 ? r.optInt("year") + "  ·  " : "") + t.length() + " songs" + (secs > 0 ? "  ·  " + (secs / 60) + " min" : "") + (r.optString("genre").isEmpty() || r.isNull("genre") ? "" : "  ·  " + r.optString("genre")));
            for (int i = 0; i < t.length(); i++) {
                JSONObject s = t.optJSONObject(i); String sid = s.optString("id");
                View v = songRow(s, "#" + (s.optInt("track") > 0 ? s.optInt("track") : i + 1), x -> m.play(MainActivity.cmd("play_album", "id", id, "from", sid)), null);
                tracks.addView(v); if (i < 14) Ui.rise(v, 30 * i);
            }
        }, e -> m.snack(e));
    }

    void genre(String name) {
        FrameLayout f = new FrameLayout(m); m.setPage(f);
        LinearLayout head = Ui.col(m); head.setPadding(0, 0, 0, Ui.dp(6));
        backBar(head, null);
        TextView t = Ui.text(m, name, 30, Ui.TEXT, Ui.BLACK); t.setPadding(Ui.dp(10), 0, 0, Ui.dp(10)); head.addView(t);
        LinearLayout b = Ui.row(m); b.setPadding(Ui.dp(10), 0, 0, Ui.dp(8));
        b.addView(m.pill(Glyph.K.SHUFFLE, "Shuffle " + name, true, v -> m.play(MainActivity.cmd("shuffle", "query", name), "Playing some " + name)));
        head.addView(b);
        albumGrid(f, "/lite/v1/library/albums?type=byGenre&genre=" + Api.enc(name) + "&size=60", head);
    }

    // =================================================================================== mixes and playlists
    private View detailHead(JSONArray covers, String name, String sub, LinearLayout buttons) {
        LinearLayout head = Ui.col(m); head.setGravity(Gravity.CENTER_HORIZONTAL); head.setPadding(Ui.dp(8), 0, Ui.dp(8), Ui.dp(10));
        LinearLayout bar = Ui.row(m); bar.addView(m.icon(Glyph.K.BACK, 24, v -> m.onBackPressed()), Ui.lp(Ui.dp(46), Ui.dp(46)));
        head.addView(bar, Ui.lp(-1, -2));
        View col = collage(covers, Ui.dp(220), 22); col.setElevation(Ui.dp(18));
        head.addView(col, Ui.lp(Ui.dp(220), Ui.dp(220)));
        TextView n = Ui.text(m, name, 28, Ui.TEXT, Ui.BLACK); n.setGravity(Gravity.CENTER); head.addView(n, Ui.lp(-1, -2, 0, 0, 18, 0, 2));
        TextView s = Ui.text(m, sub, 14, Ui.DIM, Ui.REG); s.setGravity(Gravity.CENTER); head.addView(s);
        buttons.setGravity(Gravity.CENTER); head.addView(buttons, Ui.lp(-1, -2, 0, 0, 18, 0, 6));
        Ui.rise(col, 0);
        return head;
    }

    void mix(String id) {
        FrameLayout f = new FrameLayout(m); m.setPage(f);
        LinearLayout ph = Ui.col(m); ph.setPadding(0, m.topInset + Ui.dp(60), 0, 0); loading(ph, 5); f.addView(ph);
        m.get("/lite/v1/mix/" + Api.enc(id), r -> {
            f.removeAllViews();
            String name = r.optString("name");
            boolean ordered = id.equals("recent") || id.equals("top");
            LinearLayout b = Ui.row(m);
            b.addView(m.pill(Glyph.K.PLAY, "Play", true, v -> m.play(MainActivity.cmd("play_mix", "id", id, "ordered", ordered), "Playing " + name)), Ui.lp(-2, -2, 0, 0, 0, 8, 0));
            b.addView(m.pill(Glyph.K.PLUS, "Save", false, v -> m.ask("Save as a playlist", "Name", name, n ->
                    m.post("POST", "/lite/v1/playlists", MainActivity.obj("name", n, "mix", id), x -> m.snack("Saved “" + n + "”")))), Ui.lp(-2, -2, 0, 0, 0, 0, 0));
            View head = detailHead(r.optJSONArray("covers"), name, r.optString("subtitle") + "  ·  " + r.optInt("count") + " songs", b);
            JSONArray s = Api.arr(r, "songs");
            if (s.length() == 0) { LinearLayout c = Ui.col(m); c.addView(head); TextView t = Ui.text(m, "Nothing here yet. Listen a little and come back.", 15, Ui.DIM, Ui.REG); t.setGravity(Gravity.CENTER); c.addView(t); head.setPadding(0, m.topInset, 0, 0); f.addView(c); return; }
            ListView lv = listPage(head, list(s), o -> { JSONObject x = (JSONObject) o; return songRow(x, x.optString("coverUrl"), v -> m.play(MainActivity.cmd("play_mix", "id", id, "ordered", ordered, "from", x.optString("id"))), null); });
            f.addView(lv, new FrameLayout.LayoutParams(-1, -1));
        }, e -> { f.removeAllViews(); LinearLayout p = Ui.col(m); p.setPadding(0, m.topInset, 0, 0); f.addView(p); problem(p, e, () -> mix(id)); });
    }

    void playlist(String id) {
        FrameLayout f = new FrameLayout(m); m.setPage(f);
        LinearLayout ph = Ui.col(m); ph.setPadding(0, m.topInset + Ui.dp(60), 0, 0); loading(ph, 5); f.addView(ph);
        String path = "/lite/v1/playlists/" + Api.enc(id);
        m.get(path, r -> {
            f.removeAllViews();
            String name = r.optString("name"), owner = r.optString("owner");
            boolean own = r.optString("role").equals("owner");
            JSONArray with = Api.arr(r, "sharedWith");
            String sub = MainActivity.songs(r.optInt("count")) + (own ? (with.length() > 0 ? "  ·  shared with " + join(with) : "") : "  ·  " + owner + "'s playlist");
            LinearLayout b = Ui.row(m);
            b.addView(m.pill(Glyph.K.PLAY, "Play", true, v -> m.play(MainActivity.cmd("play_list", "id", id), "Playing " + name)), Ui.lp(-2, -2, 0, 0, 0, 8, 0));
            b.addView(m.pill(Glyph.K.SHUFFLE, "Shuffle", false, v -> m.play(MainActivity.cmd("play_list", "id", id, "shuffle", true), "Shuffling " + name)), Ui.lp(-2, -2, 0, 0, 0, 8, 0));
            if (own) b.addView(m.icon(Glyph.K.SHARE, 22, v -> shareSheet(id, name)), Ui.lp(Ui.dp(46), Ui.dp(46)));
            b.addView(m.icon(Offline.has(m, "playlist", id) ? Glyph.K.SAVED : Glyph.K.SAVE, 22, v -> keepPill("playlist", id).performClick()), Ui.lp(Ui.dp(46), Ui.dp(46)));
            ImageView more = m.icon(Glyph.K.MORE, 22, v -> {
                LinearLayout s = m.sheet(name);
                if (own) {
                    s.addView(m.option(Glyph.K.SHARE, "Share with…", with.length() > 0 ? join(with) : "Let someone play it and add songs", false, x -> shareSheet(id, name)));
                    s.addView(m.option(Glyph.K.LYRICS, "Rename", null, false, x -> m.ask("Rename", "Name", name, n -> m.post("POST", path, MainActivity.obj("name", n), y -> { m.closeSheet(); playlist(id); }))));
                    s.addView(m.option(Glyph.K.CLOSE, "Delete this playlist", with.length() > 0 ? "It goes for the people you shared it with too" : "The songs stay in the library", false, x -> new android.app.AlertDialog.Builder(m, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                            .setMessage("Delete “" + name + "”?").setPositiveButton("Delete", (d, w) -> m.post("DELETE", path, null, y -> { m.closeSheet(); m.snack("Deleted"); m.onBackPressed(); }))
                            .setNegativeButton("Keep", null).show()));
                } else {
                    s.addView(Ui.text(m, r.optBoolean("canAdd") ? owner + " lets you add songs to it." : "Songs you add go to " + owner + ", who accepts them or not.", 14, Ui.DIM, Ui.REG), Ui.lp(-1, -2, 0, 0, 0, 0, 10));
                    s.addView(m.option(Glyph.K.CLOSE, "Take it off my list", owner + " keeps it", false, x -> m.post("DELETE", path, null, y -> { m.closeSheet(); m.snack("Taken off your list"); m.onBackPressed(); })));
                }
            });
            b.addView(more, Ui.lp(Ui.dp(46), Ui.dp(46)));
            View head = detailHead(r.optJSONArray("covers"), name, sub, b);
            // songs others want to add, waiting for the maker's OK
            JSONArray asks = Api.arr(r, "asks");
            LinearLayout top = Ui.col(m); top.addView(head);
            if (own && asks.length() > 0) {
                section(top, "Waiting for you", asks.length() == 1 ? "A song someone wants to add" : asks.length() + " songs others want to add");
                for (int i = 0; i < asks.length(); i++) {
                    JSONObject x = asks.optJSONObject(i); String sid = x.optString("id");
                    LinearLayout row = (LinearLayout) songRow(x.optString("name"), "Added by " + x.optString("by") + "  ·  " + x.optString("artist"), x.optString("coverUrl"), false,
                            v -> m.play(MainActivity.cmd("play_song", "id", sid)), null);
                    row.addView(small(m.pill("Add", true, v -> m.post("POST", path, MainActivity.obj("accept", sid), y -> { m.snack("Added"); playlist(id); }))), Ui.lp(-2, -2, 0, 0, 0, 6, 0));
                    row.addView(small(m.pill("No", false, v -> m.post("POST", path, MainActivity.obj("decline", sid), y -> { m.snack("Left out"); playlist(id); }))), Ui.lp(-2, -2, 0, 0, 0, 8, 0));
                    LinearLayout pad = Ui.col(m); pad.setPadding(Ui.dp(12), 0, Ui.dp(4), 0); pad.addView(row); top.addView(pad);
                }
                section(top, "In the playlist", null);
            }
            JSONArray s = Api.arr(r, "songs");
            List<Object> items = list(s);
            if (items.isEmpty()) {
                LinearLayout c = Ui.col(m); top.setPadding(0, m.topInset, 0, 0); c.addView(top);
                TextView t = Ui.text(m, "Empty for now. In the player, tap + to add the song playing; or hold any song.", 15, Ui.DIM, Ui.REG); t.setGravity(Gravity.CENTER); t.setPadding(Ui.dp(30), 0, Ui.dp(30), 0); c.addView(t);
                android.widget.ScrollView sv = new android.widget.ScrollView(m); sv.addView(c); f.addView(sv, new FrameLayout.LayoutParams(-1, -1)); return;
            }
            final ListView[] lv = new ListView[1];
            lv[0] = listPage(top, items, o -> {
                JSONObject x = (JSONObject) o; String sid = x.optString("id");
                return songRow(x, x.optString("coverUrl"), v -> m.play(MainActivity.cmd("play_list", "id", id, "from", sid)),
                        x.optBoolean("mine") ? () -> m.post("POST", path, MainActivity.obj("remove", sid), y -> { items.remove(x); changed(lv[0]); m.snack("Taken out"); }) : null);
            });
            f.addView(lv[0], new FrameLayout.LayoutParams(-1, -1));
        }, e -> { f.removeAllViews(); LinearLayout p = Ui.col(m); p.setPadding(0, m.topInset, 0, 0); f.addView(p); problem(p, e, () -> playlist(id)); });
    }

    private static TextView small(TextView t) { t.setPadding(Ui.dp(14), Ui.dp(7), Ui.dp(14), Ui.dp(7)); t.setTextSize(14); return t; }

    private static String join(JSONArray a) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < a.length(); i++) { if (i > 0) b.append(", "); b.append(a.optString(i)); }
        return b.toString();
    }

    /** Who this playlist is shared with: each person can play it, and adds songs freely or for the maker to accept. */
    void shareSheet(String id, String name) {
        LinearLayout b = m.sheet("Share “" + name + "”");
        String path = "/lite/v1/playlists/" + Api.enc(id);
        b.addView(Ui.text(m, "They'll find it under Playlists → Shared with you, and can play it. Choose whether they add songs freely or you accept each one.", 14, Ui.DIM, Ui.REG), Ui.lp(-1, -2, 0, 0, 0, 0, 10));
        m.get("/lite/v1/people", ppl -> m.get(path, cur -> {
            JSONObject has = new JSONObject();
            JSONArray sh = Api.arr(cur, "shares");
            for (int i = 0; i < sh.length(); i++) try { has.put(sh.optJSONObject(i).optString("id"), sh.optJSONObject(i)); } catch (Exception ignored) {}
            JSONArray all = Api.arr(ppl, "people");
            if (all.length() == 0) b.addView(Ui.text(m, "Nobody else has Karu Music yet.", 14, Ui.DIM, Ui.REG));
            for (int i = 0; i < all.length(); i++) {
                JSONObject x = all.optJSONObject(i); String uid = x.optString("id"), who = x.optString("name");
                JSONObject st = has.optJSONObject(uid);
                b.addView(m.option(Glyph.K.USER, who, st == null ? "Not shared" : st.optBoolean("canAdd") ? "Shared · adds songs freely" : "Shared · you accept their songs", st != null, v -> {
                    LinearLayout c = m.sheet(who);
                    java.util.function.BiConsumer<JSONObject, String> go = (body, msg) -> m.post("POST", path, body, y -> { m.closeSheet(); m.snack(msg); playlist(id); });
                    c.addView(m.option(Glyph.K.CHECK, "Share · I accept the songs they add", "Each song they add waits for your OK", st != null && !st.optBoolean("canAdd"),
                            y -> go.accept(MainActivity.obj("share", uid, "canAdd", false), "Shared with " + who)));
                    c.addView(m.option(Glyph.K.PLUS, "Share · they add songs freely", "What they add goes straight in", st != null && st.optBoolean("canAdd"),
                            y -> go.accept(MainActivity.obj("share", uid, "canAdd", true), "Shared with " + who)));
                    if (st != null) c.addView(m.option(Glyph.K.CLOSE, "Stop sharing with " + who, null, false, y -> go.accept(MainActivity.obj("unshare", uid), "No longer shared with " + who)));
                }));
            }
        }, null), null);
    }

    void playlists() {
        LinearLayout c = m.scrollPage();
        LinearLayout head = Ui.row(m); head.setPadding(0, 0, Ui.dp(20), 0);
        TextView t = h1(Ui.col(m), "Playlists"); ((ViewGroup) t.getParent()).removeView(t);
        head.addView(t, Ui.lp(0, -2, 1, 0, 0, 0, 0));
        head.addView(m.pill(Glyph.K.PLUS, "New", true, v -> m.ask("New playlist", "Name", null, n ->
                m.post("POST", "/lite/v1/playlists", MainActivity.obj("name", n), r -> { m.snack("Made “" + n + "”"); m.tab(2); }))));
        c.addView(head);
        LinearLayout body = Ui.col(m); c.addView(body); loading(body, 4);
        m.get("/lite/v1/playlists", r -> {
            body.removeAllViews();
            JSONArray mine = Api.arr(r, "mine"), smart = Api.arr(r, "smart");
            section(body, "Yours", mine.length() == 0 ? "Make your own: tap New, or add the song playing from the player's ⋯" : null);
            LinearLayout l = Ui.col(m); l.setPadding(Ui.dp(12), 0, Ui.dp(12), 0);
            for (int i = 0; i < mine.length(); i++) {
                JSONObject p = mine.optJSONObject(i); String id = p.optString("id");
                LinearLayout row = Ui.row(m); row.setPadding(Ui.dp(8), Ui.dp(7), Ui.dp(8), Ui.dp(7)); row.setBackground(Ui.ripple(Ui.round(0, 14), 14));
                row.addView(collage(p.optJSONArray("covers"), Ui.dp(60), 12), Ui.lp(Ui.dp(60), Ui.dp(60)));
                JSONArray with = Api.arr(p, "sharedWith");
                LinearLayout tx = Ui.col(m); tx.addView(Ui.line(m, p.optString("name"), 17, Ui.TEXT, Ui.MED));
                tx.addView(Ui.line(m, MainActivity.songs(p.optInt("count")) + (with.length() > 0 ? "  ·  shared with " + join(with) : ""), 13, Ui.DIM, Ui.REG));
                int asks = p.optInt("asks");
                if (asks > 0) tx.addView(Ui.line(m, asks == 1 ? "1 song waiting for your OK" : asks + " songs waiting for your OK", 13, Ui.accent, Ui.BOLD));
                row.addView(tx, Ui.lp(0, -2, 1, 14, 0, 0, 0));
                ImageView pl = m.icon(Glyph.K.PLAY, 20, v -> m.play(MainActivity.cmd("play_list", "id", id), "Playing " + p.optString("name"))); row.addView(pl, Ui.lp(Ui.dp(44), Ui.dp(44)));
                row.setOnClickListener(v -> m.go(() -> playlist(id)));
                l.addView(row); Ui.rise(row, 40 * i);
            }
            body.addView(l);
            JSONArray shared = Api.arr(r, "shared");
            if (shared.length() > 0) {
                section(body, "Shared with you", "Playlists others made for you to listen to and add to");
                LinearLayout l2 = Ui.col(m); l2.setPadding(Ui.dp(12), 0, Ui.dp(12), 0);
                for (int i = 0; i < shared.length(); i++) {
                    JSONObject p = shared.optJSONObject(i); String id = p.optString("id");
                    LinearLayout row = Ui.row(m); row.setPadding(Ui.dp(8), Ui.dp(7), Ui.dp(8), Ui.dp(7)); row.setBackground(Ui.ripple(Ui.round(0, 14), 14));
                    row.addView(collage(p.optJSONArray("covers"), Ui.dp(60), 12), Ui.lp(Ui.dp(60), Ui.dp(60)));
                    LinearLayout tx = Ui.col(m); tx.addView(Ui.line(m, p.optString("name"), 17, Ui.TEXT, Ui.MED));
                    tx.addView(Ui.line(m, "From " + p.optString("owner") + "  ·  " + MainActivity.songs(p.optInt("count")), 13, Ui.DIM, Ui.REG));
                    row.addView(tx, Ui.lp(0, -2, 1, 14, 0, 0, 0));
                    row.addView(m.icon(Glyph.K.PLAY, 20, v -> m.play(MainActivity.cmd("play_list", "id", id), "Playing " + p.optString("name"))), Ui.lp(Ui.dp(44), Ui.dp(44)));
                    row.setOnClickListener(v -> m.go(() -> playlist(id)));
                    l2.addView(row); Ui.rise(row, 40 * i);
                }
                body.addView(l2);
            }
            section(body, "From a sentence", "Describe it, and Karu picks the songs");
            describeBox(body);
            section(body, "Made for you", "Kept up to date as you listen");
            int w = (m.getResources().getDisplayMetrics().widthPixels - Ui.dp(40 + 14)) / 2;
            for (int i = 0; i < smart.length(); i += 2) {
                LinearLayout row = Ui.row(m); row.setGravity(Gravity.TOP); row.setPadding(Ui.dp(20), 0, 0, Ui.dp(16));
                for (int k = i; k < Math.min(i + 2, smart.length()); k++) row.addView(mixCard(smart.optJSONObject(k), w));
                body.addView(row); Ui.rise(row, 60 * (i / 2));
            }
        }, e -> problem(body, e, () -> m.tab(2)));
    }

    // =================================================================================== You
    void you() {
        LinearLayout c = m.scrollPage();
        LinearLayout head = Ui.row(m); head.setPadding(Ui.dp(20), Ui.dp(20), Ui.dp(20), Ui.dp(6));
        TextView av = Ui.text(m, "", 30, Ui.on(Ui.accent), Ui.BLACK); av.setGravity(Gravity.CENTER);
        GradientDrawable ring = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{Ui.accent, Ui.mix(Ui.accent, Ui.deep, 0.6f)}); ring.setShape(GradientDrawable.OVAL);
        av.setBackground(ring);
        head.addView(av, Ui.lp(Ui.dp(72), Ui.dp(72)));
        LinearLayout nm = Ui.col(m);
        TextView name = Ui.text(m, "…", 28, Ui.TEXT, Ui.BLACK); nm.addView(name);
        TextView sub = Ui.text(m, "Your music profile", 14, Ui.DIM, Ui.REG); nm.addView(sub);
        head.addView(nm, Ui.lp(0, -2, 1, 16, 0, 0, 0));
        c.addView(head); Ui.rise(head, 0);
        LinearLayout stats = Ui.row(m); stats.setPadding(Ui.dp(20), Ui.dp(14), Ui.dp(10), 0); c.addView(stats);
        LinearLayout body = Ui.col(m); c.addView(body);
        m.get("/lite/v1/me", me -> {
            JSONObject t = me.optJSONObject("taste"); if (t == null) t = new JSONObject();
            name.setText(me.optString("name")); av.setText(initial(me.optString("name")));
            stat(stats, String.valueOf(t.optInt("likes")), "liked", 0).setOnClickListener(v -> m.go(() -> taste("likes", "Liked")));
            stat(stats, String.valueOf(t.optInt("songs")), "songs learned", 1).setOnClickListener(v -> m.go(() -> taste("songs", "Songs learned")));
            stat(stats, String.valueOf(Api.arr(t, "favourite_artists").length()), "favourite artists", 2).setOnClickListener(v -> m.go(() -> taste("artists", "Favourite artists")));
            JSONArray fa = Api.arr(t, "favourite_artists"), st = Api.arr(t, "styles"), less = Api.arr(t, "less_of");
            if (fa.length() > 0) {
                section(body, "Leaning towards", null);
                Flow f = new Flow(m); f.setPadding(Ui.dp(20), 0, Ui.dp(20), 0);
                for (int i = 0; i < fa.length(); i++) f.addView(m.chip(fa.optJSONObject(i).optString("name"), i == 0, null));
                body.addView(f);
            }
            if (st.length() > 0) {
                section(body, "Your styles", null);
                double max = 1; for (int i = 0; i < st.length(); i++) max = Math.max(max, st.optJSONObject(i).optDouble("score"));
                for (int i = 0; i < st.length(); i++) body.addView(bar(st.optJSONObject(i).optString("style").replace('_', ' '), st.optJSONObject(i).optDouble("score") / max, i));
            }
            if (less.length() > 0) {
                section(body, "Less of", "Tap to see them all, and take any back");
                Flow f = new Flow(m); f.setPadding(Ui.dp(20), 0, Ui.dp(20), 0);
                for (int i = 0; i < less.length(); i++) f.addView(m.chip(less.optJSONObject(i).optString("name"), false, v -> m.go(() -> taste("less", "Less of"))));
                body.addView(f);
            }
            if (t.optInt("songs") == 0) { TextView x = Ui.text(m, "Nothing learned yet. Like, skip and tap “less of this” as you listen: the picks follow.", 14, Ui.DIM, Ui.REG); x.setPadding(Ui.dp(20), Ui.dp(16), Ui.dp(20), 0); body.addView(x); }
            listeningCard(body);
            settings(body);
        }, e -> { TextView x = Ui.text(m, e, 14, Ui.RED, Ui.REG); x.setPadding(Ui.dp(20), Ui.dp(16), Ui.dp(20), 0); body.addView(x); settings(body); });
    }

    private View stat(LinearLayout row, String n, String label, int i) {
        LinearLayout s = Ui.col(m); s.setPadding(Ui.dp(14), Ui.dp(12), Ui.dp(14), Ui.dp(12)); s.setBackground(Ui.ripple(Ui.stroke(Ui.SURF, Ui.LINE, 18), 18));
        TextView big = Ui.text(m, n, 26, Ui.TEXT, Ui.BLACK); s.addView(big);
        s.addView(Ui.line(m, label + " ›", 12, Ui.DIM, Ui.REG));
        row.addView(s, Ui.lp(0, -2, 1, 0, 0, 10, 0)); Ui.rise(s, 80 * i);
        try { int to = Integer.parseInt(n); android.animation.ValueAnimator a = android.animation.ValueAnimator.ofInt(0, to); a.setDuration(900); a.setStartDelay(80L * i);
            a.addUpdateListener(x -> big.setText(String.valueOf(x.getAnimatedValue()))); a.start(); } catch (NumberFormatException ignored) {}
        return Ui.press(s);
    }

    private View bar(String label, double frac, int i) {
        LinearLayout r = Ui.col(m); r.setPadding(Ui.dp(20), Ui.dp(6), Ui.dp(20), Ui.dp(6));
        r.addView(Ui.text(m, label.substring(0, 1).toUpperCase() + label.substring(1), 14, Ui.TEXT, Ui.MED));
        FrameLayout track = new FrameLayout(m); track.setBackground(Ui.round(Ui.SURF, 5));
        View fill = new View(m); fill.setBackground(Ui.grad(Ui.accent, Ui.mix(Ui.accent, Ui.deep, 0.5f), 5, GradientDrawable.Orientation.LEFT_RIGHT));
        fill.setPivotX(0); fill.setScaleX(0f);
        track.addView(fill, new FrameLayout.LayoutParams(-1, -1));
        r.addView(track, Ui.lp(-1, Ui.dp(10), 0, 0, 6, 0, 0));
        fill.animate().scaleX((float) Math.max(0.04, frac)).setStartDelay(120L + 70L * i).setDuration(800).setInterpolator(MainActivity.EASE).start();
        return r;
    }

    private void settings(LinearLayout body) {
        section(body, "Settings", null);
        LinearLayout l = Ui.col(m); l.setPadding(Ui.dp(8), 0, Ui.dp(8), 0);
        l.addView(m.option(Glyph.K.SOUND, "Sound", Sound.PRESETS[Sound.preset()] + (Sound.bassStrength() > 0 ? " · extra bass" : "") + (Sound.wide() ? " · wide" : ""), false, v -> m.soundSheet()));
        int k = m.visualKind();
        l.addView(m.option(Glyph.K.VISUAL, "Moving picture", k < 0 ? "Off" : Fractal.KINDS[k], false, v -> m.visualSheet()));
        l.addView(m.option(Glyph.K.MOON, "Sleep timer", Player.sleepAt > 0 || Player.sleepEnd ? "On" : "Off", false, v -> m.timerSheet()));
        String q = Api.quality();
        l.addView(m.option(Glyph.K.DISC, "Sound quality", q.equals("full") ? "Full quality (bigger files)" : q.equals("wifi") ? "Full quality on Wi-Fi, smaller files on mobile data" : "Smaller files (128 kbps, quicker to load)", false, v -> m.qualitySheet()));
        l.addView(m.option(Glyph.K.FADE, "Playback", (Api.even() ? "Even volume" : "Volume as recorded") + (Api.xfade() > 0 ? " · crossfade " + Api.xfade() + " s" : ""), false, v -> m.playbackSheet()));
        l.addView(m.option(Glyph.K.UPLOAD, "Send songs to the library", "Add your own music for everyone", false, v -> m.uploadSheet()));
        l.addView(m.option(Glyph.K.IDEA, "Ideas and problems", "Say what to add or what went wrong", false, v -> m.feedbackSheet("idea")));
        LinearLayout showSlot = Ui.col(m); l.addView(showSlot);
        m.get("/lite/v1/settings", st -> showSlot.addView(m.toggle("Show what I'm listening to", "The others see it under Listening now", st.optBoolean("showListening", true),
                on -> m.post("POST", "/lite/v1/settings", MainActivity.obj("showListening", on), y -> m.snack(on ? "The others can see what you play" : "Hidden from the others")))), e -> {});
        JSONObject up = Updater.available;
        l.addView(m.option(Glyph.K.DOWN, "Updates", up != null ? "Version " + up.optString("versionName") + " is ready: tap to update" : "Version " + Updater.mineName(m) + " · tap to check",
                up != null, v -> { if (Updater.available != null) m.updateSheet(Updater.available);
                    else { m.snack("Checking…"); Updater.check(m, true, x -> m.updateSheet(x)); } }));
        l.addView(m.option(Glyph.K.MIX, "Forget what it learned", "Start the picks from scratch (your likes go too)", false, v -> new android.app.AlertDialog.Builder(m, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setMessage("Start the picks from scratch? Your likes go too.")
                .setPositiveButton("Forget", (d, w) -> m.post("POST", "/lite/v1/taste/reset", new JSONObject(), r -> { Player.state = null; homeData = null; m.snack("Forgotten"); m.tab(3); }))
                .setNegativeButton("Keep", null).show()));
        l.addView(m.option(Glyph.K.CLOSE, "Sign out", null, false, v -> m.signOut()));
        body.addView(l);
        TextView srv = Ui.text(m, "Server: " + Api.base() + "\nKaru Music " + Updater.mineName(m), 12, Ui.FAINT, Ui.REG); srv.setPadding(Ui.dp(20), Ui.dp(16), Ui.dp(20), 0);
        body.addView(srv);
    }
}
