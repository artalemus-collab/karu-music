package net.karu.music;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.function.Consumer;

/**
 * New versions: the server says which version it has (/lite/app/version); when it's newer than this one, Home shows
 * a card and the sheet a Download link, which opens in the browser. Since 2.5 the app doesn't install anything itself
 * (no REQUEST_INSTALL_PACKAGES: with it, Play Protect flags the app). The APK is signed with the same key, so it
 * installs over this one and keeps the sign-in and settings.
 */
final class Updater {
    private Updater() {}
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    static volatile JSONObject available;      // the newer version, or null

    static long mine(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).getLongVersionCode(); } catch (Exception e) { return 0; }
    }
    static String mineName(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; } catch (Exception e) { return "?"; }
    }

    /** Asks the server (at most every 6 hours unless forced); then(newer or null) on the main thread. */
    static void check(Context c, boolean force, Consumer<JSONObject> then) {
        SharedPreferences sp = c.getSharedPreferences("karu_update", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        if (!force && now - sp.getLong("checked", 0) < 6 * 3600_000L) { MAIN.post(() -> then.accept(available)); return; }
        MainActivity.IO.execute(() -> {
            JSONObject v = null;
            try {
                HttpURLConnection h = (HttpURLConnection) new URL(Api.base() + "/lite/app/version").openConnection();
                h.setConnectTimeout(8000); h.setReadTimeout(15000);
                try (InputStream in = h.getInputStream()) { v = new JSONObject(new String(in.readAllBytes(), "UTF-8")); }
                finally { h.disconnect(); }
                sp.edit().putLong("checked", now).apply();
            } catch (Exception ignored) {}
            JSONObject newer = v != null && v.optLong("versionCode") > mine(c) ? v : null;
            if (v != null) available = newer;
            JSONObject r = v == null ? available : newer;
            MAIN.post(() -> then.accept(r));
        });
    }

    /** Skipped this version: don't offer it on Home again (it stays in You). */
    static boolean skipped(Context c, JSONObject v) {
        return v != null && c.getSharedPreferences("karu_update", Context.MODE_PRIVATE).getLong("skip", 0) == v.optLong("versionCode");
    }
    static void skip(Context c, JSONObject v) { c.getSharedPreferences("karu_update", Context.MODE_PRIVATE).edit().putLong("skip", v.optLong("versionCode")).apply(); }

    /** Where the new version downloads from: the public address when the server gives one, so it works anywhere. */
    static String link(JSONObject v) {
        String l = v.optString("link");
        return l.isEmpty() ? Api.base() + v.optString("url", "/lite/app/karu-music.apk") : l;
    }

    /** Opens the link in the browser, which downloads the APK; Android's installer takes it from there. */
    static boolean download(Context c, JSONObject v) {
        try { c.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(link(v))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return true; }
        catch (Exception e) { return false; }
    }
}
