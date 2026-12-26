package net.karu.music;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The next songs, saved on the phone while one plays (as android/app's SongCache does for the Karu app), so a skip or
 * the end of a song starts the next one at once instead of waiting on the internet. They come at 128 kbps (the server's
 * br=) unless You → Sound quality says full quality (always, or on Wi-Fi only); a song is saved apart for each. Kept in the app's cache up to LIMIT, the least recently
 * played going first; Android may also clear it when the phone is short of space.
 */
final class SongCache {
    static final int AHEAD = 2;                        // songs after the one playing
    private static final long LIMIT = 300L << 20;

    private static final ExecutorService ONE = Executors.newSingleThreadExecutor();
    private static final List<String[]> wanted = new ArrayList<>();   // {id, signed stream path}, in order
    private static boolean running;

    private SongCache() {}

    private static File dir(Context c) {
        File d = new File(c.getCacheDir(), "music");
        if (!d.isDirectory() && !d.mkdirs()) d = c.getCacheDir();
        return d;
    }

    private static File file(Context c, String id) { return new File(dir(c), id.replaceAll("[^A-Za-z0-9_.-]", "_") + (quality(c).isEmpty() ? "" : ".s") + ".mp3"); }

    /** The saved song, or null; marks it played just now (it's the last to go). */
    static File ready(Context c, String id) {
        if (id == null || id.isEmpty()) return null;
        File f = file(c, id);
        if (!f.isFile() || f.length() == 0) return null;
        if (!f.setLastModified(System.currentTimeMillis())) { /* only affects which song goes first */ }
        return f;
    }

    /** A saved song that wouldn't play: gone, so the next try streams it. */
    static void forget(Context c, String id) { if (!file(c, id).delete()) { /* wasn't there */ } }

    /** Mobile data (or no network): smaller files. */
    static boolean metered(Context c) {
        try {
            ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
            NetworkCapabilities n = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
            return n == null || !n.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        } catch (RuntimeException e) { return false; }   // can't tell (no permission): full quality, as before 2.2
    }

    /** What to add to a signed stream link: the bitrate cap, unless full quality is chosen (on Wi-Fi only, or always). */
    static String quality(Context c) {
        switch (Api.quality()) {
            case "full": return "";
            case "wifi": return metered(c) ? "&br=128" : "";
            default: return "&br=128";
        }
    }

    /** Downloads these songs ({id, stream path}) in this order, replacing what was asked before. */
    static void ahead(Context c, List<String[]> songs) {
        Context a = c.getApplicationContext();
        synchronized (wanted) {
            wanted.clear();
            for (String[] s : songs) if (!s[0].isEmpty() && s[1].startsWith("/music/media/stream/") && ready(a, s[0]) == null) wanted.add(s);
            if (running || wanted.isEmpty()) return;
            running = true;
        }
        ONE.execute(() -> work(a));
    }

    private static void work(Context c) {
        while (true) {
            String[] s;
            synchronized (wanted) {
                if (wanted.isEmpty()) { running = false; return; }
                s = wanted.remove(0);
            }
            try { download(c, s); trim(c); }
            catch (Exception e) {   // no signal, or the link expired: the next ones wouldn't come either
                synchronized (wanted) { wanted.clear(); running = false; }
                return;
            }
        }
    }

    private static void download(Context c, String[] s) throws Exception {
        File out = file(c, s[0]), part = new File(out.getPath() + ".part");
        HttpURLConnection h = (HttpURLConnection) new URL(Api.base() + Api.media(s[1]) + quality(c)).openConnection();
        try {
            h.setConnectTimeout(8000);
            h.setReadTimeout(30000);
            if (h.getResponseCode() != 200) throw new Exception("HTTP " + h.getResponseCode());
            try (InputStream in = h.getInputStream(); OutputStream o = new FileOutputStream(part)) {
                byte[] b = new byte[64 << 10];
                for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            }
            if (part.length() == 0 || !part.renameTo(out)) throw new Exception("not saved");
        } finally { h.disconnect(); if (part.exists() && !part.delete()) { /* trim() takes it later */ } }
    }

    /** Over LIMIT: the least recently played go first. Leftover .part files over an hour old go too. */
    private static void trim(Context c) {
        File[] all = dir(c).listFiles();
        if (all == null) return;
        Arrays.sort(all, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        long total = 0;
        for (File f : all) total += f.length();
        long old = System.currentTimeMillis() - 3600_000L;
        for (File f : all) {
            boolean part = f.getName().endsWith(".part");
            if (part ? f.lastModified() > old : total <= LIMIT) continue;
            long len = f.length();
            if (f.delete()) total -= len;
        }
    }
}
