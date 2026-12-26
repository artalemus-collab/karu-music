package net.karu.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** The server (server/musiclite.py, /lite/v1/*) and this phone's profile: its address and token, kept on the phone only. */
final class Api {
    private static SharedPreferences sp;
    private Api() {}

    static void init(Context c) { if (sp == null) sp = c.getApplicationContext().getSharedPreferences("karu_music", Context.MODE_PRIVATE); }
    static String base() { return sp.getString("base", ""); }
    static String token() { return sp.getString("token", ""); }
    static boolean signedIn() { return !base().isEmpty() && !token().isEmpty(); }
    static void save(String base, String token) { sp.edit().putString("base", base).putString("token", token).apply(); }
    static void signOut() { sp.edit().clear().apply(); }

    /** Sound quality: "small" (128 kbps, the default), "wifi" (full on Wi-Fi, small on mobile data) or "full". */
    static String quality() { return sp == null ? "small" : sp.getString("quality", "small"); }
    static void setQuality(String q) { sp.edit().putString("quality", q).apply(); }

    /** Even volume (each song's ReplayGain sets its volume; on by default) and crossfade (seconds, 0 = off). */
    static boolean even() { return sp == null || sp.getBoolean("even", true); }
    static void setEven(boolean on) { sp.edit().putBoolean("even", on).apply(); }
    static int xfade() { return sp == null ? 0 : sp.getInt("xfade", 0); }
    static void setXfade(int s) { sp.edit().putInt("xfade", s).apply(); }

    /** "https://host/#TOKEN" or "http://100.x.y.z:8700 TOKEN" -> {base, token}, or null. */
    static String[] parseInvite(String s) {
        s = s == null ? "" : s.trim();
        String base, tok;
        int h = s.indexOf('#');
        if (h > 0) { base = s.substring(0, h); tok = s.substring(h + 1); }
        else { String[] p = s.split("\\s+"); if (p.length != 2) return null; base = p[0]; tok = p[1]; }
        base = base.trim().replaceAll("/+$", "");
        tok = tok.trim();
        if (!base.matches("https?://[^\\s/]+(/\\S*)?") || tok.length() < 8) return null;
        return new String[]{base, tok};
    }

    /** Signed audio/cover links go through /lite/media: on the public address (Funnel) /music is the music server's own. */
    static String media(String path) { return path != null && path.startsWith("/music/media/") ? "/lite/media/" + path.substring(13) : path; }

    static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }

    static JSONObject get(String path) throws Exception { return req("GET", path, null); }
    static JSONObject post(String path, JSONObject body) throws Exception { return req("POST", path, body); }

    static JSONObject req(String method, String path, JSONObject body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(base() + path).openConnection();
        try {
            c.setRequestMethod(method);
            c.setConnectTimeout(8000);
            c.setReadTimeout(40000);
            c.setRequestProperty("X-Token", token());
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                c.getOutputStream().write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            String text = read(code >= 400 ? c.getErrorStream() : c.getInputStream());
            if (code == 401) {
                String d = ""; try { d = new JSONObject(text).optString("detail"); } catch (Exception ignored) {}
                throw new Exception(d.contains("internet") ? d : "This invite isn't accepted any more. Ask for a new one.");
            }
            if (code == 429) throw new Exception("Too many wrong keys from this network. Try again in an hour.");
            if (code >= 400) {
                String d = "";
                try { d = new JSONObject(text).optString("detail"); } catch (Exception ignored) {}
                throw new Exception(d.isEmpty() ? "Server said " + code : d);
            }
            return text.isEmpty() ? new JSONObject() : new JSONObject(text);
        } finally { c.disconnect(); }
    }

    private static String read(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
        in.close();
        return o.toString("UTF-8");
    }

    /** A cover from a signed /music/media/cover link (no token needed, the link is the permission). */
    static Bitmap cover(String path) {
        if (path != null && path.startsWith("file:")) return BitmapFactory.decodeFile(path.substring(5));   // kept on the phone (Offline)
        path = media(path);
        if (path == null || !path.startsWith("/lite/media/cover/")) return null;
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(base() + path).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(15000);
            try (InputStream in = c.getInputStream()) { return BitmapFactory.decodeStream(in); }
        } catch (Exception e) { return null; }
    }

    static String str(JSONObject o, String k) { return o == null ? "" : o.optString(k, ""); }
    static JSONArray arr(JSONObject o, String k) { JSONArray a = o == null ? null : o.optJSONArray(k); return a == null ? new JSONArray() : a; }
}
