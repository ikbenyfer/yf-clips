package com.yf.clips;

import android.content.Context;
import android.content.SharedPreferences;

final class Prefs {
    static final int MIN_SECONDS = 5, MAX_SECONDS = 300;
    /** width, height */
    static final int[][] SIZES = {{1280, 720}, {1920, 1080}, {1440, 1440}};
    static final String[] SIZE_NAMES = {"720p", "1080p", "Vierkant 1440"};
    static final int[] FPS = {30, 60};
    static final int[] MBPS = {8, 15, 25};
    static final String[] MBPS_NAMES = {"Klein bestand", "Normaal", "Hoog"};

    static SharedPreferences p(Context c) { return c.getSharedPreferences("clips", Context.MODE_PRIVATE); }
    static int seconds(Context c) { return p(c).getInt("seconds", 30); }
    static int size(Context c) { return p(c).getInt("size", 1); }
    static int fps(Context c) { return p(c).getInt("fps", 0); }
    static int quality(Context c) { return p(c).getInt("quality", 1); }
    static boolean audio(Context c) { return p(c).getBoolean("audio", true); }
    static boolean mic(Context c) { return p(c).getBoolean("mic", false); }
    static boolean sound(Context c) { return p(c).getBoolean("sound", true); }
    static boolean buttons(Context c) { return p(c).getBoolean("buttons", true); }
    /** Score and threshold for "clip that", measured on the PC with spoken test sentences: strict, normal, sensitive. */
    static final float[][] VOICE = {{1.5f, .25f}, {2f, .15f}, {3f, .05f}};
    static int voiceLevel(Context c) { return p(c).getInt("voiceLevel", 1); }
    static boolean voice(Context c) { return p(c).getBoolean("voice", false); }
    /** For the notification and the status card. */
    static String how(Context c) {
        String b = buttons(c) ? ComboReceiver.describe(ComboReceiver.config(c)) : "", v = voice(c) ? "\"clip that\"" : "";
        return b.isEmpty() && v.isEmpty() ? "Alleen de knop Clip nu" : b + (b.isEmpty() || v.isEmpty() ? "" : " of ") + v + " = clip";
    }
    static boolean auto(Context c) { return p(c).getBoolean("auto", false); }
    static void set(Context c, String k, int v) { p(c).edit().putInt(k, v).apply(); }
    static void set(Context c, String k, boolean v) { p(c).edit().putBoolean(k, v).apply(); }
}
