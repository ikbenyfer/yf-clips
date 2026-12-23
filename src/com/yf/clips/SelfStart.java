package com.yf.clips;

import android.Manifest;
import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.concurrent.atomic.AtomicBoolean;

/** Starts KeyReader without a PC, through the headset's own wireless debugging, which is switched on only briefly. */
final class SelfStart {
    private static final String WIFI = "adb_wifi_enabled";
    private static final AtomicBoolean busy = new AtomicBoolean();
    static volatile String status;
    private static volatile long lastTry = -60_000;

    /** Both are arranged once, by pairWithCode or by zonder-pc-instellen.bat. */
    static boolean ready(Context c) { return ready(c, Prefs.p(c).getBoolean("paired", false)); }

    private static boolean ready(Context c, boolean paired) {
        return paired && c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED;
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
            try { status = run(c, false); }
            catch (Exception e) { Log.e(ComboReceiver.TAG, "self start", e); status = "Knoppenlezer starten mislukt: " + e.getMessage(); }
            finally { lastTry = SystemClock.elapsedRealtime(); busy.set(false); }
        }, "self-start").start();
    }

    /** Null when it worked, otherwise what to tell the user. */
    private static String run(Context c, boolean first) throws Exception {
        ContentResolver cr = c.getContentResolver();
        AdbKey key = AdbKey.load(new File(c.getFilesDir(), "adbkey"));
        boolean wasOn = Settings.Global.getInt(cr, WIFI, 0) == 1;
        try {
            if (!wasOn && !first) Settings.Global.putInt(cr, WIFI, 1);
            // The first time on a wifi network the headset asks whether this is allowed; leave time to answer.
            for (long end = SystemClock.elapsedRealtime() + 30_000; SystemClock.elapsedRealtime() < end; Thread.sleep(700)) {
                for (int port : Adb.openPorts()) {
                    try (Adb adb = new Adb(port, key, 0)) {
                        if (first) adb.shell("pm grant " + c.getPackageName() + " " + Manifest.permission.WRITE_SECURE_SETTINGS);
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
            // After pairing it is on because the user was asked to switch it on; it need not stay open.
            if ((!wasOn || first) && c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED)
                Settings.Global.putInt(cr, WIFI, 0);
        }
    }

    static boolean wirelessOn(Context c) { return Settings.Global.getInt(c.getContentResolver(), WIFI, 0) == 1; }

    /** Setup on the headset itself: pair with the six digits from wireless debugging, then arrange everything else. */
    static void pairWithCode(Context context, String code) {
        Context c = context.getApplicationContext();
        if (!busy.compareAndSet(false, true)) return;
        status = "Koppelen... laat het venster met de code open";
        new Thread(() -> {
            try {
                File key = new File(c.getFilesDir(), "adbkey");
                AdbKey.load(key);
                String r = pairProcess(c, key, code);
                if (r.equals("PAIRED")) {
                    status = "Gekoppeld. Knoppenlezer starten...";
                    status = run(c, true);
                    if (ready(c, true)) Prefs.p(c).edit().putBoolean("paired", true).apply();
                } else status = r.equals("WRONGCODE") ? "De code klopt niet. Tik om het opnieuw te proberen."
                        : r.equals("NOTFOUND") ? "Geen koppelvenster gevonden. Laat het venster met de code open en tik om het opnieuw te proberen."
                        : "Koppelen mislukt. Tik om het opnieuw te proberen.";
            } catch (Exception e) {
                Log.e(ComboReceiver.TAG, "pair with code", e);
                status = "Koppelen mislukt: " + e.getMessage();
            } finally { lastTry = SystemClock.elapsedRealtime(); busy.set(false); }
        }, "pair-code").start();
    }

    private static String pairProcess(Context c, File key, String code) throws Exception {
        ProcessBuilder b = new ProcessBuilder("/system/bin/app_process", "/", "com.yf.clips.Pairing", key.getPath()).redirectErrorStream(true);
        b.environment().put("CLASSPATH", c.getApplicationInfo().sourceDir);
        Process p = b.start();
        try {
            p.getOutputStream().write((code + "\n").getBytes());
            p.getOutputStream().close();
            String line, last = "";
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            while ((line = r.readLine()) != null) { Log.i(ComboReceiver.TAG, "pairing: " + line); last = line; }
            return last;
        } finally { p.destroy(); }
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
