package net.karu.music;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Playlists, albums and the likes kept on the phone, to play with no connection (Player's "local" mode): the songs in
 * the app's own files (files/offline/<id>.a, at the chosen sound quality), a cover per album (c_<album>.jpg) and the
 * lists in lists.json ({"kind:id": {kind, id, name, at, songs: [...]}}). The server gives fresh download links
 * (/lite/v1/offline/{kind}/{id}). A song kept here also plays from here when online (no download).
 */
final class Offline {
    private Offline() {}
    private static final ExecutorService ONE = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    static final Set<String> busy = ConcurrentHashMap.newKeySet();   // "kind:id" downloading now
    private static JSONObject lists;

    static File dir(Context c) { File d = new File(c.getFilesDir(), "offline"); if (!d.isDirectory() && !d.mkdirs()) d = c.getFilesDir(); return d; }
    private static String safe(String id) { return id.replaceAll("[^A-Za-z0-9_.-]", "_"); }
    static File songFile(Context c, String id) { return new File(dir(c), safe(id) + ".a"); }
    static File coverFile(Context c, JSONObject s) { String a = s.optString("albumId"); return new File(dir(c), "c_" + safe(a.isEmpty() || "null".equals(a) ? s.optString("id") : a) + ".jpg"); }

    /** The kept song, or null. */
    static File ready(Context c, String id) {
        if (id == null || id.isEmpty()) return null;
        File f = songFile(c, id); return f.isFile() && f.length() > 0 ? f : null;
    }

    static synchronized JSONObject lists(Context c) {
        if (lists == null) {
            try { lists = new JSONObject(new String(Files.readAllBytes(new File(dir(c), "lists.json").toPath()), StandardCharsets.UTF_8)); }
            catch (Exception e) { lists = new JSONObject(); }
        }
        return lists;
    }
    private static synchronized void save(Context c) {
        try {
            File f = new File(dir(c), "lists.json"), t = new File(dir(c), "lists.json.tmp");
            Files.write(t.toPath(), lists(c).toString().getBytes(StandardCharsets.UTF_8));
            if (!t.renameTo(f)) throw new Exception("not saved");
        } catch (Exception ignored) {}
    }
    static boolean has(Context c, String kind, String id) { return lists(c).has(kind + ":" + id); }
    static JSONObject get(Context c, String kind, String id) { return lists(c).optJSONObject(kind + ":" + id); }
    static int count(Context c) { return lists(c).length(); }

    /** Downloads a playlist / album / the likes; progress(done, total) and done(error or null) on the main thread. */
    static void download(Context c, String kind, String id, BiConsumer<Integer, Integer> progress, Consumer<String> done) {
        Context a = c.getApplicationContext(); String key = kind + ":" + id;
        if (!busy.add(key)) return;
        ONE.execute(() -> {
            try {
                JSONObject r = Api.get("/lite/v1/offline/" + kind + "/" + Api.enc(id));
                JSONArray songs = Api.arr(r, "songs"), kept = new JSONArray();
                for (int i = 0; i < songs.length(); i++) {
                    JSONObject s = songs.optJSONObject(i);
                    if (ready(a, s.optString("id")) == null) fetch(Api.base() + Api.media(s.optString("stream")) + SongCache.quality(a), songFile(a, s.optString("id")));
                    File cf = coverFile(a, s);
                    if (!s.optString("coverUrl").isEmpty() && !cf.isFile()) { try { fetch(Api.base() + Api.media(s.optString("coverUrl")), cf); } catch (Exception ignored) {} }
                    JSONObject k = new JSONObject();
                    for (String f : new String[]{"id", "title", "name", "artist", "artistId", "album", "albumId", "duration", "gain", "peak"}) if (s.has(f) && !s.isNull(f)) k.put(f, s.get(f));
                    if (cf.isFile()) k.put("coverUrl", "file:" + cf.getPath());
                    kept.put(k);
                    final int n = i + 1, all = songs.length(); MAIN.post(() -> progress.accept(n, all));
                }
                synchronized (Offline.class) { lists(a).put(key, new JSONObject().put("kind", kind).put("id", id).put("name", r.optString("name")).put("at", System.currentTimeMillis()).put("songs", kept)); save(a); }
                busy.remove(key); MAIN.post(() -> done.accept(null));
            } catch (Exception e) {
                busy.remove(key);
                String m = e.getMessage() == null ? "The download broke off" : e.getMessage();
                MAIN.post(() -> done.accept(m.contains("ENOSPC") || m.contains("No space") ? "Not enough space on the phone" : m));
            }
        });
    }

    private static void fetch(String url, File out) throws Exception {
        File part = new File(out.getPath() + ".part");
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        try {
            h.setConnectTimeout(8000); h.setReadTimeout(30000);
            if (h.getResponseCode() != 200) throw new Exception("A song didn't come (" + h.getResponseCode() + ")");
            try (InputStream in = h.getInputStream(); OutputStream o = new FileOutputStream(part)) {
                byte[] b = new byte[64 << 10];
                for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            }
            if (part.length() == 0 || !part.renameTo(out)) throw new Exception("not saved");
        } finally { h.disconnect(); if (part.exists() && !part.delete()) { /* next time */ } }
    }

    /** Takes a list off the phone: its songs and covers go unless another kept list has them. */
    static synchronized void remove(Context c, String key) {
        JSONObject gone = lists(c).optJSONObject(key);
        if (gone == null) return;
        lists(c).remove(key); save(c);
        Set<String> songs = new HashSet<>(), covers = new HashSet<>();
        for (Iterator<String> it = lists(c).keys(); it.hasNext(); ) {
            JSONArray s = Api.arr(lists(c).optJSONObject(it.next()), "songs");
            for (int i = 0; i < s.length(); i++) { songs.add(s.optJSONObject(i).optString("id")); covers.add(coverFile(c, s.optJSONObject(i)).getName()); }
        }
        JSONArray s = Api.arr(gone, "songs");
        for (int i = 0; i < s.length(); i++) {
            JSONObject x = s.optJSONObject(i);
            if (!songs.contains(x.optString("id")) && !songFile(c, x.optString("id")).delete()) { /* wasn't there */ }
            if (!covers.contains(coverFile(c, x).getName()) && !coverFile(c, x).delete()) { /* wasn't there */ }
        }
    }
}
