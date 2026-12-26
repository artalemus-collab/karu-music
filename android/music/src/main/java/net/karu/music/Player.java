package net.karu.music;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The player. The server (musiclite.py) holds this profile's queue and learns from what is done: this service plays
 * the current song from a signed stream link and tells the server what happened (skip, downgrade, like, ended).
 * Plays on with the screen off; the notification and lock screen have the five buttons: less of this, back, play/pause,
 * skip, like.
 */
public class Player extends Service implements AudioManager.OnAudioFocusChangeListener {
    static final String START = "start", TOGGLE = "toggle", NEXT = "next", PREV = "prev", DOWN = "down", LOVE = "love", STOP = "stop", CH = "music";
    static final ExecutorService NET = Executors.newSingleThreadExecutor();

    static volatile JSONObject state;      // the server's last answer: {track, upnext, source, seq...}
    static volatile boolean playing, preparing;
    static volatile String problem = "";
    static volatile Bitmap art;
    static Runnable listener;              // the open screen
    static volatile long sleepAt;          // SystemClock.elapsedRealtime() when it stops; 0: no sleep timer
    static volatile boolean sleepEnd;      // stop at the end of this song
    static volatile JSONObject local;      // playing a list kept on the phone (Offline): {name, songs}; null: the server's queue
    static volatile int localI;
    static volatile String along;          // listening along with this person (their name), or null
    private static int localSeq;
    private static Player self;

    private final Handler main = new Handler(Looper.getMainLooper());
    private MediaPlayer mp;
    private MediaSession session;
    private AudioManager am;
    private AudioFocusRequest focus;
    private String failing = "";           // id of the song whose link is being retried
    private String loaded = "";            // seq:id of the song in the player
    private int retries, gen;
    private boolean wantPlay;
    private JSONObject inEl;               // the song in the player (its loudness sets the volume)
    private MediaPlayer fading;            // a crossfade: the song before, fading out
    private android.media.audiofx.LoudnessEnhancer boost;   // even volume: lifts quiet songs
    private float fadeK = 1f;
    private int pendingFade;               // seconds to fade the next song in over
    private long seekPos = -1, seekAsked;  // listening along: where to start the next song
    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { pause(); }
    };

    // ---------------- for the screen ----------------
    static JSONObject track() { JSONObject s = state; return s == null ? null : s.optJSONObject("track"); }
    static int position() { try { return self != null && self.mp != null && !preparing ? self.mp.getCurrentPosition() : 0; } catch (IllegalStateException e) { return 0; } }
    static int length() { try { return self != null && self.mp != null && !preparing ? self.mp.getDuration() : 0; } catch (IllegalStateException e) { return 0; } }
    static int session() { try { return self != null && self.mp != null ? self.mp.getAudioSessionId() : 0; } catch (IllegalStateException e) { return 0; } }

    /** Stop in this many minutes (0: off; -1: at the end of this song). */
    static void sleep(int minutes) {
        sleepEnd = minutes < 0;
        sleepAt = minutes > 0 ? android.os.SystemClock.elapsedRealtime() + minutes * 60_000L : 0;
        if (self != null) { self.main.removeCallbacks(self.sleepTick); if (sleepAt > 0) self.main.post(self.sleepTick); }
    }

    private final Runnable sleepTick = new Runnable() { @Override public void run() {
        if (sleepAt == 0) return;
        long left = sleepAt - android.os.SystemClock.elapsedRealtime();
        if (left <= 0) { sleepAt = 0; fadeOut(); return; }
        if (left < 10_000 && mp != null && playing) vol();
        main.postDelayed(this, left < 10_000 ? 250 : 5000);
    } };

    private void fadeOut() { pause(); vol(); }

    // ---------------- even volume, crossfade ----------------
    /** The song's ReplayGain as a factor, 6 dB above the reference (most songs come down a little); 1 when off/unknown. */
    static float gainOf(JSONObject t) {
        if (!Api.even() || t == null || !t.has("gain") || t.isNull("gain")) return 1f;
        double g = Math.pow(10, (t.optDouble("gain") + 6) / 20);
        double pk = t.optDouble("peak", 0); if (pk > 0) g = Math.min(g, 1 / pk);
        return (float) Math.max(0.05, Math.min(2, g));
    }
    private float sleepK() {
        if (sleepAt == 0) return 1f;
        long left = sleepAt - android.os.SystemClock.elapsedRealtime();
        return left < 10_000 ? Math.max(0f, left / 10_000f) : 1f;
    }
    /** Sets the player's volume: the song's gain (above 1 through the loudness enhancer), the fade-in, the sleep timer. */
    void vol() {
        if (mp == null) return;
        float g = gainOf(inEl), v = Math.min(1f, g) * fadeK * sleepK();
        try { mp.setVolume(v, v); } catch (IllegalStateException ignored) {}
        try {
            if (g > 1.01f) {
                if (boost == null) boost = new android.media.audiofx.LoudnessEnhancer(mp.getAudioSessionId());
                boost.setTargetGain((int) (2000 * Math.log10(g))); boost.setEnabled(true);
            } else if (boost != null) boost.setEnabled(false);
        } catch (Exception | Error e) { boost = null; }
    }
    static void volumeChanged() { if (self != null) self.main.post(self::vol); }

    private final Runnable fadeIn = new Runnable() { @Override public void run() {
        fadeK = Math.min(1f, fadeK + 0.05f / Math.max(1, pendingFadeSecs)); vol();
        if (fadeK < 1f) main.postDelayed(this, 50);
    } };
    private int pendingFadeSecs = 1;

    /** Near the end of a song, with crossfade on and the next one on the phone: the next starts now, this one fades out. */
    private final Runnable xTick = new Runnable() { @Override public void run() {
        main.postDelayed(this, 500);
        int n = Api.xfade();
        if (n <= 0 || mp == null || preparing || !playing || !wantPlay || fading != null || along != null || sleepAt > 0 || sleepEnd || inEl == null) return;
        int len, pos;
        try { len = mp.getDuration(); pos = mp.getCurrentPosition(); } catch (IllegalStateException e) { return; }
        if (len < n * 4000 || len - pos > n * 1000) return;
        JSONObject nx = nextSong();
        if (nx == null || (local == null && SongCache.ready(Player.this, nx.optString("id")) == null && Offline.ready(Player.this, nx.optString("id")) == null)) return;
        if (!inEl.optString("album").isEmpty() && inEl.optString("album").equals(nx.optString("album"))) return;   // an album: as it was made
        crossfade(n);
    } };

    private JSONObject nextSong() {
        JSONObject l = local;
        if (l != null) return Api.arr(l, "songs").optJSONObject(localI + 1);
        return Api.arr(state, "upnext").optJSONObject(0);
    }

    private void crossfade(int secs) {
        MediaPlayer old = mp; mp = null; fading = old;
        if (boost != null) { try { boost.release(); } catch (Exception ignored) {} boost = null; }
        float v0; float g = Math.min(1f, gainOf(inEl)); v0 = g * fadeK;
        pendingFade = secs;
        if (local != null) localStep("ended"); else { playing = false; playEarly(); reportEnded(); }
        long t0 = android.os.SystemClock.elapsedRealtime();
        main.post(new Runnable() { @Override public void run() {
            if (fading != old) return;
            float x = Math.min(1f, (android.os.SystemClock.elapsedRealtime() - t0) / (secs * 1000f));
            try { old.setVolume(v0 * (1 - x), v0 * (1 - x)); } catch (IllegalStateException ignored) {}
            if (x < 1f) main.postDelayed(this, 50); else releaseFading();
        } });
    }
    private void releaseFading() { if (fading != null) { try { fading.release(); } catch (Exception ignored) {} fading = null; } }

    static void seek(int ms) {
        if (self != null && self.mp != null && !preparing) try { self.mp.seekTo(ms); self.main.postDelayed(() -> { if (self != null) self.presence(false, true); }, 300); } catch (IllegalStateException ignored) {}
    }

    // ---------------- playing what's kept on the phone ----------------
    /** Plays a kept list (Offline) from song i, with no server. */
    static void playLocal(Context c, JSONObject list, int i, boolean shuffle) {
        JSONArray songs = Api.arr(list, "songs");
        if (shuffle) {
            java.util.List<JSONObject> l = new java.util.ArrayList<>(); for (int k = 0; k < songs.length(); k++) l.add(songs.optJSONObject(k));
            java.util.Collections.shuffle(l); songs = new JSONArray(l);
        }
        try { local = new JSONObject().put("name", list.optString("name")).put("songs", songs); } catch (Exception e) { return; }
        localI = Math.max(0, i); along = null;
        if (self != null) self.main.post(() -> { self.wantPlay = true; self.localPlay(); });
        else c.startForegroundService(new Intent(c, Player.class).setAction("local"));
    }

    private void localPlay() {
        JSONObject l = local; if (l == null) return;
        JSONObject s = Api.arr(l, "songs").optJSONObject(localI); if (s == null) return;
        JSONObject st = new JSONObject();
        try {
            JSONObject t = new JSONObject(s.toString()); t.put("title", s.optString("title", s.optString("name"))); t.put("liked", false);
            JSONObject nx = Api.arr(l, "songs").optJSONObject(localI + 1);
            st.put("seq", --localSeq).put("source", "On this device · " + l.optString("name")).put("local", true).put("track", t)
              .put("upnext", nx == null ? new JSONArray() : new JSONArray().put(nx));
        } catch (Exception e) { return; }
        state = st; problem = "";
        String key = key(st); shown = key; loaded = key; art = null;
        Covers.get(s.optString("coverUrl"), b -> { if (b != null && key.equals(shown)) { art = b; changed(); } });
        inEl = s; retries = 0; wantPlay = true;
        if (Offline.ready(this, s.optString("id")) == null) { problem = "“" + s.optString("title") + "” isn't on this phone any more"; localStep("next"); return; }
        startSong(s.optString("id"), null);
    }

    private void localStep(String how) {
        JSONObject l = local; if (l == null) return;
        int n = Api.arr(l, "songs").length();
        if (how.equals("prev")) localI = Math.max(0, localI - 1);
        else if (how.equals("ended") && localI + 1 >= n) { wantPlay = false; playing = false; localI = 0; problem = "That was the last one"; changed(); return; }
        else localI = (localI + 1) % Math.max(1, n);
        if (how.equals("ended") && sleepEnd) { sleepEnd = false; wantPlay = false; changed(); return; }
        localPlay();
    }

    // ---------------- listening along ----------------
    /** Joined someone ({with, pos, state}): their song, from where they are. */
    static void joined(Context c, JSONObject r, long asked) {
        local = null; along = r.optString("with");
        JSONObject st = r.optJSONObject("state");
        if (self == null) c.startForegroundService(new Intent(c, Player.class).setAction("boot"));   // starts it; the song comes below
        Handler h = new Handler(Looper.getMainLooper());
        h.post(new Runnable() { int tries; @Override public void run() {
            if (self == null) { if (tries++ < 20) h.postDelayed(this, 250); return; }   // the service is still starting
            self.seekPos = r.optLong("pos"); self.seekAsked = asked; self.wantPlay = true; self.apply(st, true);
            self.main.removeCallbacks(self.alongTick); self.main.postDelayed(self.alongTick, 8000);
        } });
    }
    static void stopAlong() {
        if (along == null) return; along = null;
        NET.execute(() -> { try { Api.post("/lite/v1/together", new JSONObject().put("stop", true)); } catch (Exception ignored) {} });
        if (self != null) self.main.post(self::changed);
    }
    private boolean alongPaused;
    private final Runnable alongTick = new Runnable() { @Override public void run() {
        if (along == null) return;
        long asked = android.os.SystemClock.elapsedRealtime();
        NET.execute(() -> {
            JSONObject r;
            try { r = Api.get("/lite/v1/together"); } catch (Exception e) { main.postDelayed(this, 8000); return; }
            main.post(() -> {
                if (along == null) return;
                if (r.isNull("with") || r.optString("with").isEmpty()) { along = null; problem = r.optString("ended", "On your own again"); changed(); return; }
                main.postDelayed(this, 8000);
                JSONObject st = r.optJSONObject("state");
                if (st != null) { seekPos = r.optLong("pos"); seekAsked = asked; wantPlay = true; apply(st, true); return; }
                if (!r.optBoolean("playing")) { if (playing) { pause(); alongPaused = true; } return; }
                if (alongPaused && !playing) { alongPaused = false; resume(); }
                long lag = (android.os.SystemClock.elapsedRealtime() - asked) / 2, want = r.optLong("pos") + lag;
                if (playing && mp != null && inEl != null && inEl.optString("id").equals(r.optString("id")) && Math.abs(position() - want) > 4000) seek((int) want);
            });
        });
    } };

    /** Run a server command ({cmd, query, id...}); the answer becomes the new state and the song changes if it has to. */
    static void cmd(Context c, JSONObject body, boolean startPlaying) {
        String name = body.optString("cmd");
        if (along != null && !name.equals("love") && !name.equals("unlike") && !name.equals("ended")) along = null;
        if (!name.equals("ended")) local = null;
        if (startPlaying) { try { c.startForegroundService(new Intent(c, Player.class).setAction("boot")); } catch (Exception ignored) {} }
        NET.execute(() -> {
            try {
                JSONObject r = Api.post("/lite/v1/cmd", body);
                problem = "";
                if (self != null) { JSONObject st = r.optJSONObject("state"); self.main.post(() -> self.apply(st, startPlaying)); }
                else {   // the service is still starting: hand it the state once it's there
                    state = r.optJSONObject("state");
                    Handler h = new Handler(Looper.getMainLooper());
                    if (startPlaying) h.postDelayed(() -> { if (self != null) self.apply(state, true); }, 300);
                    if (listener != null) h.post(listener);
                }
            } catch (Exception e) {
                problem = e.getMessage() == null ? "No connection" : e.getMessage();
                if (listener != null) new Handler(Looper.getMainLooper()).post(listener);
            }
        });
    }

    static void cmd(Context c, String name) { try { cmd(c, new JSONObject().put("cmd", name), false); } catch (Exception ignored) {} }

    static void send(Context c, String action) {
        if (self != null) self.handle(action);
        else if (action.equals(TOGGLE) || action.equals(START)) c.startForegroundService(new Intent(c, Player.class).setAction(START));
    }

    // ---------------- service ----------------
    @Override public void onCreate() {
        super.onCreate();
        self = this;
        Api.init(this); Sound.init(this); Crash.install(this);
        am = getSystemService(AudioManager.class);
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CH, "Music", NotificationManager.IMPORTANCE_LOW));
        session = new MediaSession(this, "KaruMusic");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { resume(); }
            @Override public void onPause() { pause(); }
            @Override public void onSkipToNext() { handle(NEXT); }
            @Override public void onSkipToPrevious() { handle(PREV); }
            @Override public void onStop() { stopAll(); }
            @Override public void onSeekTo(long pos) { seek((int) pos); changed(); }
        });
        session.setActive(true);
        registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), Context.RECEIVER_NOT_EXPORTED);
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        startForeground(2, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        handle(i == null ? null : i.getAction());
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        self = null; gen++;
        presence(true);
        main.removeCallbacksAndMessages(null);
        releaseFading();
        release();
        session.release();
        try { unregisterReceiver(noisy); } catch (IllegalArgumentException ignored) {}
        playing = preparing = false;
        tell();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }

    private void handle(String a) {
        if (a == null) return;
        boolean loc = local != null;
        switch (a) {
            case "local": wantPlay = true; localPlay(); break;
            case START: wantPlay = true; if (loc) localPlay(); else if (state == null || track() == null) fetch(); else apply(state, true); break;
            case TOGGLE:
                if (playing) pause();
                else if (mp != null && !preparing && track() != null && key(state).equals(loaded)) resume();
                else { wantPlay = true; if (loc) localPlay(); else if (track() != null) apply(state, true); else fetch(); }
                break;
            case NEXT: if (loc) localStep("next"); else { playEarly(); serverCmd("next"); } break;
            case PREV: if (position() > 5000) { seek(0); } else if (loc) localStep("prev"); else serverCmd("prev"); break;
            case DOWN: if (loc) localStep("next"); else serverCmd("down"); break;
            case LOVE: if (loc) { problem = "Likes work when the music comes from the server"; changed(); } else serverCmd("love"); break;
            case STOP: stopAll(); break;
        }
    }

    private void serverCmd(String name) { wantPlay = true; cmd(this, name); }

    private void fetch() {
        NET.execute(() -> {
            try {
                JSONObject st = Api.get("/lite/v1/state");
                problem = "";
                main.post(() -> apply(st, true));
            } catch (Exception e) { problem = String.valueOf(e.getMessage()); main.post(this::changed); }
        });
    }

    private static String key(JSONObject st) {
        JSONObject t = st == null ? null : st.optJSONObject("track");
        return t == null ? "" : st.optInt("seq") + ":" + t.optString("id");
    }
    private String shown = "";

    /** The server's state is in: show it, and start the song if it's a new one (and it should play). */
    private void apply(JSONObject st, boolean play) {
        if (st == null) return;
        state = st;
        JSONObject t = track();
        if (t == null) { changed(); return; }
        String key = key(st);
        if (!key.equals(shown)) {
            shown = key;
            final String cover = t.optString("coverUrl"); art = null;
            Covers.get(cover, b -> { if (b != null && key.equals(shown)) { art = b; changed(); } });
        }
        if (!key.equals(loaded) && loaded.equals("early:" + t.optString("id"))) loaded = key;   // already playing it
        if (!key.equals(loaded) && (wantPlay || play)) { loaded = key; if (!t.optString("id").equals(failing)) retries = 0; inEl = t; startSong(t.optString("id"), t.optString("stream")); }
        if (seekPos >= 0 && !preparing && mp != null) { long at = seekPos + (android.os.SystemClock.elapsedRealtime() - seekAsked); seekPos = -1; seek((int) at); }   // already on that song
        if (!preparing) saveAhead(st);   // (else once it plays: the song starting comes first)
        changed();
    }

    /** The next songs, downloaded while this one plays (SongCache). */
    private void saveAhead(JSONObject st) {
        java.util.List<String[]> songs = new java.util.ArrayList<>();
        org.json.JSONArray up = Api.arr(st, "upnext");
        for (int i = 0; i < up.length() && i < SongCache.AHEAD; i++) {
            JSONObject u = up.optJSONObject(i);
            if (u != null) songs.add(new String[]{u.optString("id"), u.optString("stream")});
        }
        SongCache.ahead(this, songs);
    }

    /** Skip or the song ended: if the next one is saved on the phone, start it now; the server's answer then agrees. */
    private boolean playEarly() {
        JSONObject u = Api.arr(state, "upnext").optJSONObject(0);
        if (u == null || (SongCache.ready(this, u.optString("id")) == null && Offline.ready(this, u.optString("id")) == null)) return false;
        loaded = "early:" + u.optString("id"); retries = 0; inEl = u;
        startSong(u.optString("id"), u.optString("stream"));
        return true;
    }

    private void startSong(String id, String path) {
        int g = ++gen;
        release();
        if (!getFocus()) { problem = "Another app has the sound"; changed(); return; }
        preparing = true; playing = false; wantPlay = true;
        try {
            mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            mp.setWakeMode(this, android.os.PowerManager.PARTIAL_WAKE_LOCK);
            java.io.File kept = Offline.ready(this, id);       // kept on the phone (a downloaded list)
            java.io.File saved = kept != null ? null : SongCache.ready(this, id);   // saved ahead: starts at once, no network
            if (kept != null) mp.setDataSource(kept.getPath());
            else if (saved != null) mp.setDataSource(saved.getPath());
            else if (path == null) { failed(); return; }
            else mp.setDataSource(Api.base() + Api.media(path) + SongCache.quality(this));
            int fadeSecs = pendingFade; pendingFade = 0;
            mp.setOnPreparedListener(m -> {
                if (g != gen) return; preparing = false; playing = true; failing = ""; Sound.attach(m.getAudioSessionId());
                if (seekPos >= 0) { long at = seekPos + (android.os.SystemClock.elapsedRealtime() - seekAsked); seekPos = -1; if (at < m.getDuration() - 2000) m.seekTo((int) at); }
                main.removeCallbacks(fadeIn);
                if (fadeSecs > 0) { fadeK = 0f; pendingFadeSecs = fadeSecs; vol(); main.post(fadeIn); } else { fadeK = 1f; vol(); }
                m.start(); if (local == null) saveAhead(state); changed();
                main.removeCallbacks(xTick); main.postDelayed(xTick, 500);
            });
            mp.setOnCompletionListener(m -> {
                if (g != gen) return;
                playing = false;
                if (local != null) { localStep("ended"); return; }
                if (sleepEnd) { sleepEnd = false; wantPlay = false; }   // the sleep timer: stop after this one
                else if (wantPlay) playEarly();
                reportEnded();
            });
            mp.setOnErrorListener((m, w, x) -> { if (saved != null) SongCache.forget(this, id); if (g == gen) failed(); return true; });
            mp.prepareAsync();
        } catch (Exception e) { failed(); }
        changed();
    }

    private void reportEnded() {
        JSONObject s = state;
        try { cmd(this, new JSONObject().put("cmd", "ended").put("seq", s == null ? 0 : s.optInt("seq")), false); } catch (Exception ignored) {}
    }

    /** A song that won't play (an expired link, the server restarted): ask for a fresh link twice, then move on. */
    private void failed() {
        preparing = false; playing = false;
        if (local != null) { problem = "This song won't play, skipping it"; main.postDelayed(() -> localStep("next"), 800); changed(); return; }
        JSONObject t = track(); failing = t == null ? "" : t.optString("id");   // a retry of the same song keeps the count
        if (retries++ < 2) { loaded = ""; shown = ""; main.postDelayed(this::fetch, 1000); }
        else { retries = 0; failing = ""; problem = "This song won't play, skipping it"; reportEnded(); }
        changed();
    }

    private void pause() { if (mp != null && playing) { try { mp.pause(); } catch (IllegalStateException ignored) {} playing = false; wantPlay = false; changed(); } }
    private void resume() { if (mp != null && !preparing && !playing && getFocus()) { try { mp.start(); } catch (IllegalStateException ignored) {} playing = true; wantPlay = true; changed(); } }

    private void stopAll() { wantPlay = false; gen++; releaseFading(); release(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); }

    private void release() {
        main.removeCallbacks(xTick);
        if (boost != null) { try { boost.release(); } catch (Exception ignored) {} boost = null; }
        if (mp != null) { Sound.release(); try { mp.release(); } catch (Exception ignored) {} mp = null; }
        if (focus != null) { am.abandonAudioFocusRequest(focus); focus = null; }
    }

    private boolean getFocus() {
        if (focus != null) return true;
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setOnAudioFocusChangeListener(this).build();
        if (am.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { focus = null; return false; }
        return true;
    }

    @Override public void onAudioFocusChange(int c) {
        if (c == AudioManager.AUDIOFOCUS_LOSS || c == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) main.post(this::pause);
    }

    // ---------------- notification and lock screen ----------------
    private void tell() { if (listener != null) main.post(listener); }

    // ---------------- "Listening now" on the others' apps: say when this plays or pauses, and every 2 min while playing
    private String saidKey;
    private long saidAt;
    private final Runnable beat = () -> presence(false, false);
    private void presence(boolean stopping) { presence(stopping, false); }
    /** The song and where in it go along (for listening along); force: say it again now (a seek). */
    private void presence(boolean stopping, boolean force) {
        boolean now = !stopping && playing;
        String id = now && inEl != null ? inEl.optString("id") : "", key = now + ":" + id;
        main.removeCallbacks(beat);
        if (now) main.postDelayed(beat, 120_000);
        if (!force && key.equals(saidKey) && (!now || System.currentTimeMillis() - saidAt < 110_000)) return;
        saidKey = key; saidAt = System.currentTimeMillis();
        int pos = position();
        NET.execute(() -> { try { Api.post("/lite/v1/presence", new JSONObject().put("playing", now).put("id", id).put("pos", pos)); } catch (Exception e) { saidKey = null; } });
    }

    private void changed() {
        JSONObject t = track();
        MediaMetadata.Builder md = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, t == null ? "Karu Music" : t.optString("title"))
                .putString(MediaMetadata.METADATA_KEY_ARTIST, t == null ? "" : t.optString("artist"))
                .putLong(MediaMetadata.METADATA_KEY_DURATION, t == null ? 0 : t.optLong("duration") * 1000);
        if (art != null) md.putBitmap(MediaMetadata.METADATA_KEY_ART, art);
        session.setMetadata(md.build());
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO)
                .setState(playing ? PlaybackState.STATE_PLAYING : preparing ? PlaybackState.STATE_BUFFERING : PlaybackState.STATE_PAUSED, position(), 1f).build());
        getSystemService(NotificationManager.class).notify(2, notification());
        presence(false);
        tell();
    }

    private PendingIntent act(String a) {
        return PendingIntent.getService(this, a.hashCode(), new Intent(this, Player.class).setAction(a), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification.Action button(int icon, String label, String a) {
        return new Notification.Action.Builder(Icon.createWithResource(this, icon), label, act(a)).build();
    }

    private Notification notification() {
        JSONObject t = track();
        boolean liked = t != null && t.optBoolean("liked");
        Notification.Builder b = new Notification.Builder(this, CH)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(t == null ? "Karu Music" : t.optString("title"))
                .setContentText(t == null ? "" : t.optString("artist"))
                .setLargeIcon(art)
                .setOngoing(playing)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
                .addAction(button(R.drawable.ic_down, "Less of this", DOWN))
                .addAction(button(android.R.drawable.ic_media_previous, "Previous", PREV))
                .addAction(button(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play, playing ? "Pause" : "Play", TOGGLE))
                .addAction(button(android.R.drawable.ic_media_next, "Skip", NEXT))
                .addAction(button(liked ? R.drawable.ic_heart : R.drawable.ic_heart_off, "Like", LOVE))
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(1, 2, 3));
        return b.build();
    }
}
