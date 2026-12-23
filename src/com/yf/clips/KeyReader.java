package com.yf.clips;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Runs outside the app, as the adb shell user (see knoppen-starten.bat), because only that user may read
 * /dev/input. It only reads along, so unlike an accessibility service it cannot block the controllers.
 */
public final class KeyReader {
    static final int EV_KEY = 1;
    /** The app reads this file to show that the reader is alive and which buttons are down. */
    static final String STATE = "/sdcard/Android/data/com.yf.clips/files/keys";
    /** Written by the app: which buttons make a clip. */
    static final String CONFIG = "/sdcard/Android/data/com.yf.clips/files/combo";

    private static final Combo combo = new Combo();
    private static final Set<String> open = ConcurrentHashMap.newKeySet();
    private static boolean debug;
    private static final Set<Integer> seen = new TreeSet<>();
    private static final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    private static long configTime;
    private static int fired;

    public static void main(String[] a) throws Exception {
        debug = a.length > 0 && a[0].equals("debug");
        System.out.println("reader started");
        while (true) {
            // Controllers get a new device when they reconnect, so keep looking.
            String dev = null;
            for (String line : run("getevent", "-i").split("\n")) {
                if (line.startsWith("add device")) dev = line.substring(line.indexOf('/')).trim();
                else if (dev != null && line.contains("\"Device 0x") && open.add(dev)) {
                    String d = dev;
                    new Thread(() -> read(d)).start();
                }
            }
            for (int i = 0; i < 10; i++) { config(); state(); Thread.sleep(500); }
        }
    }

    private static synchronized void config() {
        File f = new File(CONFIG);
        long t = f.lastModified();
        if (t == 0 || t == configTime) return;
        try {
            if (combo.configure(new String(Files.readAllBytes(f.toPath())))) configTime = t;
        } catch (IOException e) { System.out.println("config: " + e.getMessage()); }
    }

    private static void read(String dev) {
        Set<Integer> mine = new HashSet<>();
        try (DataInputStream in = new DataInputStream(new FileInputStream(dev))) {
            System.out.println("reading " + dev);
            byte[] b = new byte[24]; // struct input_event, 64-bit: time (16), type (2), code (2), value (4)
            ByteBuffer e = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
            while (true) {
                in.readFully(b);
                if (e.getShort(16) != EV_KEY) continue;
                int code = e.getShort(18) & 0xffff;
                boolean down = e.getInt(20) != 0;
                if (down) mine.add(code); else mine.remove(code);
                key(dev, code, down);
            }
        } catch (IOException x) {
            System.out.println("lost " + dev + ": " + x.getMessage());
        }
        // A controller that drops out never sends its releases.
        for (int code : mine) key(dev, code, false);
        open.remove(dev);
    }

    private static synchronized void key(String dev, int code, boolean down) {
        if (debug) System.out.println(System.currentTimeMillis() + " " + dev + " key 0x" + Integer.toHexString(code) + " " + down);
        if (code == Combo.META) return; // belongs to the system
        seen.add(code);
        combo.key(code, down);
        check();
        if (down && combo.holdMs > 0) timer.schedule(KeyReader::check, combo.holdMs + 5, TimeUnit.MILLISECONDS);
        state();
    }

    private static synchronized void check() {
        if (!combo.check(System.nanoTime() / 1_000_000)) return;
        fired++;
        new Thread(KeyReader::fire).start();
        state();
    }

    private static void fire() {
        // am takes a moment to start; the app adds nothing after the press, so that only shifts the clip slightly.
        Matcher m = Pattern.compile("topResumedActivity=ActivityRecord\\{\\S+ \\S+ ([\\w.]+)/").matcher(run("dumpsys", "activity", "activities"));
        String pkg = m.find() ? m.group(1) : "";
        String out = run("am", "broadcast", "--receiver-foreground", "-n", "com.yf.clips/.ComboReceiver", "-a", "com.yf.clips.COMBO", "--es", "pkg", pkg);
        if (debug) System.out.println("fired " + pkg + " " + out.trim());
    }

    private static synchronized void state() {
        File f = new File(STATE);
        if (!f.getParentFile().isDirectory()) return;
        try (FileWriter w = new FileWriter(f)) {
            w.write(fired + ";" + Combo.text(combo.held) + ";" + Combo.text(seen) + ";");
        } catch (IOException ignored) { }
    }

    private static String run(String... cmd) {
        StringBuilder s = new StringBuilder();
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                for (String l; (l = r.readLine()) != null; ) s.append(l).append('\n');
            }
        } catch (IOException e) { s.append(e.getMessage()); }
        return s.toString();
    }
}
