package com.yf.clips;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioRecordingConfiguration;
import android.media.MediaRecorder;
import android.os.SystemClock;
import android.util.Log;

import com.k2fsa.sherpa.onnx.KeywordSpotter;
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig;
import com.k2fsa.sherpa.onnx.OnlineStream;

/** Listens for "clip that" on the headset itself. Sound is only looked at in memory: not stored, not sent. */
final class Voice {
    private static final int RATE = 16000, COOLDOWN_MS = 3000;
    /** What the UI shows; null when not listening. */
    static volatile String status;
    static volatile long lastHeard;

    private final Context c;
    private final Runnable heard;
    private volatile boolean alive = true;
    private final Thread thread = new Thread(this::run, "clip-that");

    Voice(Context c, Runnable heard) { this.c = c; this.heard = heard; }

    void start() { status = "Spraak starten..."; thread.start(); }

    void stop() {
        alive = false;
        try { thread.join(2000); } catch (InterruptedException ignored) { }
    }

    private static KeywordSpotter load(Context c) throws java.io.IOException {
        KeywordSpotterConfig k = new KeywordSpotterConfig();
        k.keywordsScore = Prefs.VOICE[Prefs.voiceLevel(c)][0];
        k.keywordsThreshold = Prefs.VOICE[Prefs.voiceLevel(c)][1];
        k.keywordsFile = "kws/keywords.txt";
        k.modelConfig.tokens = "kws/tokens.txt";
        k.modelConfig.transducer.encoder = "kws/encoder.onnx";
        k.modelConfig.transducer.decoder = "kws/decoder.onnx";
        k.modelConfig.transducer.joiner = "kws/joiner.onnx";
        // The library ends the whole process when a file is missing, so look first.
        for (String f : new String[]{k.keywordsFile, k.modelConfig.tokens, k.modelConfig.transducer.encoder,
                k.modelConfig.transducer.decoder, k.modelConfig.transducer.joiner}) c.getAssets().open(f).close();
        return new KeywordSpotter(c.getAssets(), k);
    }

    /** For testing from the PC: how often "clip that" is heard in raw 16 kHz mono 16-bit sound, and how fast that goes. */
    static String test(Context c, java.io.File raw) throws java.io.IOException {
        KeywordSpotter kws = load(c);
        OnlineStream s = kws.stream();
        java.nio.ShortBuffer b = java.nio.ByteBuffer.wrap(java.nio.file.Files.readAllBytes(raw.toPath())).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        float[] f = new float[RATE / 10];
        int hits = 0, total = b.remaining();
        long t = SystemClock.elapsedRealtime();
        while (b.remaining() >= f.length) {
            for (int i = 0; i < f.length; i++) f[i] = b.get() / 32768f;
            s.accept(f, RATE);
            while (kws.ready(s)) { kws.decode(s); if (!kws.keyword(s).isEmpty()) { hits++; kws.reset(s); } }
        }
        t = SystemClock.elapsedRealtime() - t;
        s.release();
        kws.release();
        return hits + " x clip that in " + total / RATE + " s sound, took " + t + " ms";
    }

    @SuppressWarnings("MissingPermission")
    private void run() {
        KeywordSpotter kws = null;
        OnlineStream s = null;
        AudioRecord mic = null;
        String end = null;
        try {
            kws = load(c);
            s = kws.stream();
            mic = new AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION).setBufferSizeInBytes(RATE * 2)
                    .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()).build();
            mic.startRecording();
            short[] pcm = new short[RATE / 10];
            float[] f = new float[pcm.length];
            long last = -COOLDOWN_MS;
            for (int n = 0; alive; n++) {
                int got = mic.read(pcm, 0, pcm.length);
                if (got <= 0) throw new IllegalStateException("microfoon gestopt (" + got + ")");
                for (int i = 0; i < pcm.length; i++) f[i] = i < got ? pcm[i] / 32768f : 0;
                s.accept(f, RATE);
                while (kws.ready(s)) {
                    kws.decode(s);
                    if (kws.keyword(s).isEmpty()) continue;
                    kws.reset(s);
                    long now = SystemClock.elapsedRealtime();
                    if (now - last < COOLDOWN_MS) continue;
                    last = lastHeard = now;
                    Log.i(ComboReceiver.TAG, "heard clip that");
                    heard.run();
                }
                if (n % 10 == 0) {
                    // Android gives the microphone to the game in front when both want it; we then get silence.
                    AudioRecordingConfiguration a = mic.getActiveRecordingConfiguration();
                    status = a != null && a.isClientSilenced() ? "Deze game houdt de microfoon bezet; \"clip that\" werkt nu niet"
                            : "Luistert naar \"clip that\"";
                }
            }
        } catch (Exception | UnsatisfiedLinkError e) {
            Log.e(ComboReceiver.TAG, "voice", e);
            end = "Spraak werkt niet: " + e.getMessage();
        } finally {
            if (mic != null) mic.release();
            if (s != null) s.release();
            if (kws != null) kws.release();
            status = end;
        }
    }
}
