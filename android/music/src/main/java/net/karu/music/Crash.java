package net.karu.music;

import android.content.Context;
import android.os.Build;

import org.json.JSONObject;

import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * When the app crashes: what happened is written to the app's files (crash.txt) and Android closes the app as usual;
 * the next time it opens, it goes to the owner (/lite/v1/feedback, kind "crash": he gets it on Telegram) and the file goes.
 */
final class Crash {
    private Crash() {}
    private static boolean on;

    static void install(Context c) {
        if (on) return; on = true;
        File f = new File(c.getApplicationContext().getFilesDir(), "crash.txt");
        Thread.UncaughtExceptionHandler before = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                StringWriter w = new StringWriter(); e.printStackTrace(new PrintWriter(w));
                String s = w.toString(); if (s.length() > 5000) s = s.substring(0, 5000);
                Files.write(f.toPath(), ("[" + t.getName() + "] " + s).getBytes(StandardCharsets.UTF_8));
            } catch (Throwable ignored) {}
            if (before != null) before.uncaughtException(t, e);
        });
    }

    /** A crash left from last time: send it (in the background). */
    static void sendLeftover(Context c) {
        File f = new File(c.getApplicationContext().getFilesDir(), "crash.txt");
        if (!f.isFile() || !Api.signedIn()) return;
        MainActivity.IO.execute(() -> {
            try {
                String text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                Api.post("/lite/v1/feedback", new JSONObject().put("kind", "crash").put("text", text)
                        .put("app", "android " + Updater.mineName(c)).put("device", Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE));
                if (!f.delete()) { /* sent; it may go again next time */ }
            } catch (Exception ignored) { /* next time */ }
        });
    }
}
