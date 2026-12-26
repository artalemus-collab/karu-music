package net.karu.music;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Notices on the phone (a playlist shared with you, songs added or waiting for your OK, someone listening along,
 * songs you sent now in the library): Android asks the server every 15 minutes or so (a job, also after a restart),
 * and the app when it opens; each notice shows once. Tapping one opens the playlist it's about.
 */
public class Notices extends JobService {
    static final String CH = "notices";
    private static final int JOB = 7;

    static void schedule(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js == null || js.getPendingJob(JOB) != null) return;
        try {
            js.schedule(new JobInfo.Builder(JOB, new ComponentName(c, Notices.class)).setPeriodic(15 * 60_000L)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build());
        } catch (Exception ignored) {}
    }

    @Override public boolean onStartJob(JobParameters p) {
        new Thread(() -> { check(getApplicationContext()); jobFinished(p, false); }).start();
        return true;
    }
    @Override public boolean onStopJob(JobParameters p) { return true; }

    /** Asks the server; shows the notices not shown yet. -> the number unread (or -1: no answer). */
    static int check(Context c) {
        Api.init(c);
        if (!Api.signedIn()) return -1;
        try {
            JSONObject r = Api.get("/lite/v1/notices");
            SharedPreferences sp = c.getSharedPreferences("karu_notices", MODE_PRIVATE);
            String shown = sp.getString("shown", "");
            boolean first = !sp.getBoolean("started", false);   // the first time: what was there before isn't news
            JSONArray ns = Api.arr(r, "notices");
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CH, "Playlists and friends", NotificationManager.IMPORTANCE_DEFAULT));
            StringBuilder now = new StringBuilder(shown);
            for (int i = ns.length() - 1; i >= 0; i--) {
                JSONObject n = ns.optJSONObject(i);
                String key = n.optString("id") + "@" + n.optLong("at");
                if (n.optBoolean("seen") || shown.contains(key)) continue;
                now.append(key).append(' ');
                if (first) continue;
                Intent open = new Intent(c, MainActivity.class).putExtra("noticeKind", n.optString("kind")).putExtra("noticeRef", n.optString("ref"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                PendingIntent pi = PendingIntent.getActivity(c, n.optString("id").hashCode(), open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
                nm.notify(1000 + (n.optString("id").hashCode() & 0xFFFF), new Notification.Builder(c, CH)
                        .setSmallIcon(android.R.drawable.ic_media_play).setContentTitle("Karu Music").setContentText(n.optString("text"))
                        .setStyle(new Notification.BigTextStyle().bigText(n.optString("text"))).setContentIntent(pi).setAutoCancel(true).build());
            }
            String keep = now.toString(); if (keep.length() > 3000) keep = keep.substring(keep.length() - 3000);
            sp.edit().putString("shown", keep).putBoolean("started", true).apply();
            return r.optInt("unread");
        } catch (Exception e) { return -1; }
    }
}
