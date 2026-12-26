package net.karu.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.media.audiofx.Virtualizer;

/**
 * The sound: an equalizer curve chosen by name, bass and width, on the player's audio session; and the levels
 * (bass, middle, treble) the moving pictures follow: a beat of their own while the music plays. (Reading the real
 * sound needs Android's Visualizer, which needs the microphone permission; since 2.5 the app doesn't ask for it.)
 */
final class Sound {
    private Sound() {}
    static final String[] PRESETS = {"Natural", "Bass boost", "Warm", "Vocal", "Bright", "Late night", "Loud & clear"};
    static final String[] PRESET_INFO = {"As it was mixed", "More low end", "Soft highs, round lows", "Voices up front",
            "Crisp and airy", "Quieter lows and highs for the night", "Everything a little fuller"};

    static volatile float bass, mid, high, level;     // 0..~1.5, smoothed
    private static Equalizer eq; private static BassBoost bb; private static Virtualizer vz;
    private static int session;
    private static SharedPreferences sp;

    static void init(Context c) { if (sp == null) sp = c.getApplicationContext().getSharedPreferences("karu_sound", Context.MODE_PRIVATE); }
    static int preset() { return sp == null ? 0 : sp.getInt("preset", 0); }
    static int bassStrength() { return sp == null ? 0 : sp.getInt("bass", 0); }          // 0..1000
    static boolean wide() { return sp != null && sp.getBoolean("wide", false); }
    static void setPreset(int p) { sp.edit().putInt("preset", p).apply(); apply(); }
    static void setBass(int s) { sp.edit().putInt("bass", s).apply(); apply(); }
    static void setWide(boolean w) { sp.edit().putBoolean("wide", w).apply(); apply(); }

    /** The gain in dB this curve gives at a frequency. */
    static float gain(int preset, float hz) {
        double o = Math.log(hz / 1000.0) / Math.log(2);   // octaves from 1 kHz
        switch (preset) {
            case 1: return (float) (hz < 250 ? 6 - Math.max(0, o + 2) * 2 : 0);
            case 2: return (float) (hz < 300 ? 3 : hz > 4000 ? -3 : 0.5);
            case 3: return (float) (hz < 150 ? -2 : hz < 600 ? 0 : hz < 5000 ? 3.5 : 0.5);
            case 4: return (float) (hz > 3000 ? 4 : hz < 120 ? -1 : 0);
            case 5: return (float) (hz < 120 ? -4 : hz > 6000 ? -3 : 0.5);
            case 6: return (float) (hz < 200 ? 4 : hz > 5000 ? 4 : 1);
            default: return 0;
        }
    }

    static synchronized void attach(int s) {
        if (s == 0) return;
        if (s != session) { release(); session = s; }
        apply();
    }

    static synchronized void apply() {
        if (session == 0) return;
        try {
            if (eq == null) eq = new Equalizer(0, session);
            int p = preset();
            short[] range = eq.getBandLevelRange();
            for (short b = 0; b < eq.getNumberOfBands(); b++) {
                float hz = eq.getCenterFreq(b) / 1000f;
                int mb = Math.round(gain(p, hz) * 100);
                eq.setBandLevel(b, (short) Math.max(range[0], Math.min(range[1], mb)));
            }
            eq.setEnabled(p != 0);
        } catch (Exception ignored) { eq = null; }
        try {
            if (bb == null) bb = new BassBoost(0, session);
            if (bb.getStrengthSupported()) bb.setStrength((short) bassStrength());
            bb.setEnabled(bassStrength() > 0);
        } catch (Exception ignored) { bb = null; }
        try {
            if (vz == null) vz = new Virtualizer(0, session);
            if (vz.getStrengthSupported()) vz.setStrength((short) 800);
            vz.setEnabled(wide());
        } catch (Exception ignored) { vz = null; }
    }

    /** The levels: a gentle pulse while it plays, nothing when paused. */
    static void breathe(long ms, boolean playing) {
        float t = ms / 1000f, target = playing ? 1f : 0f;
        float beat = (float) Math.pow(Math.max(0, Math.sin(t * Math.PI * 2 * 1.05)), 8);
        bass = bass * 0.85f + target * (0.25f + 0.6f * beat) * 0.15f;
        mid = mid * 0.9f + target * (0.4f + 0.2f * (float) Math.sin(t * 0.7)) * 0.1f;
        high = high * 0.9f + target * (0.3f + 0.2f * (float) Math.sin(t * 1.3 + 1)) * 0.1f;
        level = level * 0.9f + target * 0.5f * 0.1f;
    }

    static synchronized void release() {
        try { if (eq != null) eq.release(); } catch (Exception ignored) {}
        try { if (bb != null) bb.release(); } catch (Exception ignored) {}
        try { if (vz != null) vz.release(); } catch (Exception ignored) {}
        eq = null; bb = null; vz = null; session = 0;
    }
}
