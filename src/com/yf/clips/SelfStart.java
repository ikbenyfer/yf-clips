package com.yf.clips;

import android.Manifest;
import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import java.io.File;
import java.util.concurrent.atomic.AtomicBoolean;

/** Starts KeyReader without a PC, through the headset's own wireless debugging, which is switched on only briefly. */
final class SelfStart {
    private static final String WIFI = "adb_wifi_enabled";
    private static final AtomicBoolean busy = new AtomicBoolean();
    static volatile String status;
    private static volatile long lastTry = -60_000;

    /** The permission is given once by zonder-pc-instellen.bat. */
    static boolean ready(Context c) {
        return c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED
                && Prefs.p(c).getBoolean("paired", false);
    }

    static boolean working() { return busy.get(); }

    /**
     * Android forgets an ADB key that is not used for a week, so connect again every few days even when the
     * reader is still running.
     */
    static void ifNeeded(Context c) {
        if (!Prefs.buttons(c) || !ready(c) || SystemClock.elapsedRealtime() - lastTry < 30_000) return;
        boolean stale = System.currentTimeMillis() - Prefs.p(c).getLong("adbUsed", 0) > 2 * 86_400_000L;
        if (ComboReceiver.state(c) == null || stale) start(c);
    }

    static void start(Context context) {
        Context c = context.getApplicationContext();
        if (!busy.compareAndSet(false, true)) return;
        lastTry = SystemClock.elapsedRealtime();
        status = "Knoppenlezer starten...";
        new Thread(() -> {
            try { status = run(c); }
            catch (Exception e) { Log.e(ComboReceiver.TAG, "self start", e); status = "Knoppenlezer starten mislukt: " + e.getMessage(); }
            finally { lastTry = SystemClock.elapsedRealtime(); busy.set(false); }
        }, "self-start").start();
    }

    /** Null when it worked, otherwise what to tell the user. */
    private static String run(Context c) throws Exception {
        ContentResolver cr = c.getContentResolver();
        AdbKey key = AdbKey.load(new File(c.getFilesDir(), "adbkey"));
        boolean wasOn = Settings.Global.getInt(cr, WIFI, 0) == 1;
        try {
            if (!wasOn) Settings.Global.putInt(cr, WIFI, 1);
            // The first time on a wifi network the headset asks whether this is allowed; leave time to answer.
            for (long end = SystemClock.elapsedRealtime() + 30_000; SystemClock.elapsedRealtime() < end; Thread.sleep(700)) {
                for (int port : Adb.openPorts()) {
                    try (Adb adb = new Adb(port, key, 0)) {
                        String out = adb.shell(command(c));
                        Log.i(ComboReceiver.TAG, "self start: " + out.trim());
                        if (!out.contains("READY")) return "De knoppenlezer startte niet";
                        Prefs.p(c).edit().putLong("adbUsed", System.currentTimeMillis()).apply();
                        return null;
                    } catch (Exception e) { Log.i(ComboReceiver.TAG, "port " + port + ": " + e); }
                }
            }
            return Settings.Global.getInt(cr, WIFI, 0) == 1 ? "De knoppenlezer kon niet verbinden. Tik om het opnieuw te proberen."
                    : "Zet wifi aan en sta draadloze foutopsporing toe. Tik om het opnieuw te proberen.";
        } finally {
            if (!wasOn) Settings.Global.putInt(cr, WIFI, 0);
        }
    }

    private static String command(Context c) {
        return "pkill -f '^yfclips-keys'; CLASSPATH='" + c.getApplicationInfo().sourceDir + "' nohup setsid app_process / --nice-name=yfclips-keys "
                + "com.yf.clips.KeyReader >/data/local/tmp/yfclips.log 2>&1 </dev/null & sleep 2; pgrep -f '^yfclips-keys' >/dev/null && echo READY";
    }

    /** Setup, once: offer the key on the port the PC opened, so the headset asks to allow it. */
    static void pair(Context context) {
        Context c = context.getApplicationContext();
        if (!busy.compareAndSet(false, true)) return;
        status = "Kies in de vraag van de Quest: altijd toestaan";
        new Thread(() -> {
            try (Adb adb = new Adb(5555, AdbKey.load(new File(c.getFilesDir(), "adbkey")), 90_000)) {
                String who = adb.shell("id");
                Log.i(ComboReceiver.TAG, "paired: " + who.trim());
                Prefs.p(c).edit().putBoolean("paired", true).apply();
                status = null;
            } catch (Exception e) {
                Log.e(ComboReceiver.TAG, "pair failed", e);
                status = "Koppelen mislukt: " + e.getMessage();
            } finally { busy.set(false); }
        }, "pair").start();
    }
}
