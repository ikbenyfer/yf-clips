package com.yf.clips;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.SharedMemory;
import android.util.Log;
import android.view.Surface;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.util.List;

/** Continuously encodes the headset view into a ring buffer; clip() writes the last N seconds to a file. */
public class RecorderService extends Service {
    private static final String TAG = ComboReceiver.TAG;
    static final String START = "start", STOP = "stop", CLIP = "clip";
    private static final int RATE = 48000, RAM_LIMIT = 192 << 20;

    static volatile boolean running;
    static volatile String error;
    static volatile int saved; // goes up with every clip, so the UI knows when to reload
    private static volatile RecorderService instance;

    private final Handler main = new Handler(Looper.getMainLooper());
    private Handler worker;
    private MediaProjection projection;
    private VirtualDisplay display;
    private MediaCodec video, audio;
    private Surface surface;
    private AudioRecord playback, mic;
    private Thread videoThread, audioThread;
    private Voice voice;
    private SampleRing ring;
    private SharedMemory shared;
    private ByteBuffer sharedMap;
    private volatile MediaFormat videoFormat, audioFormat;
    private volatile boolean alive;
    private int bufferSeconds;

    static void clip() {
        RecorderService s = instance;
        if (s != null && running) s.requestClip();
    }

    static int bufferedSeconds() {
        RecorderService s = instance;
        SampleRing r = s == null ? null : s.ring;
        return r == null ? 0 : (int) Math.min(s.bufferSeconds, r.bufferedUs() / 1_000_000);
    }

    /** Still cleaning up after a stop; starting again has to wait for it. */
    static boolean busy() { return instance != null && !running; }

    static int maxSeconds() { RecorderService s = instance; return s == null ? 0 : s.bufferSeconds; }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("rec", "Buffer actief", NotificationManager.IMPORTANCE_LOW));
        NotificationChannel ch = new NotificationChannel("clip", "Clip opgeslagen", NotificationManager.IMPORTANCE_HIGH);
        ch.setSound(null, null);
        nm.createNotificationChannel(ch);
        HandlerThread t = new HandlerThread("clip-save");
        t.start();
        worker = new Handler(t.getLooper());
        instance = this;
    }

    @Override public int onStartCommand(Intent in, int flags, int id) {
        String a = in == null ? null : in.getAction();
        if (START.equals(a) && !alive) {
            try { begin(in); }
            catch (Exception e) {
                Log.e(TAG, "start failed", e);
                error = "Starten mislukt: " + e.getMessage();
                end();
            }
        } else if (CLIP.equals(a)) clip();
        else if (STOP.equals(a)) end();
        else if (!alive) stopSelf();
        return START_NOT_STICKY;
    }

    private PendingIntent action(String a) {
        return PendingIntent.getService(this, a.hashCode(), new Intent(this, RecorderService.class).setAction(a), PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification.Builder note(String channel, String title, String text) {
        return new Notification.Builder(this, channel).setSmallIcon(R.drawable.stat).setContentTitle(title).setContentText(text)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
    }

    private void begin(Intent in) throws Exception {
        boolean canHear = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        boolean wantMic = canHear && Prefs.mic(this), wantAudio = canHear && Prefs.audio(this), wantVoice = canHear && Prefs.voice(this);
        int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION | (wantMic || wantVoice ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE : 0);
        startForeground(1, note("rec", "YF Clips luistert mee", Prefs.how(this)).setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Clip nu", action(CLIP)).build())
                .addAction(new Notification.Action.Builder(null, "Stop", action(STOP)).build()).build(), type);
        alive = true;
        error = null;

        Intent data = in.getParcelableExtra("data");
        projection = getSystemService(MediaProjectionManager.class).getMediaProjection(in.getIntExtra("code", Activity.RESULT_CANCELED), data);
        if (projection == null) throw new IOException("geen toestemming voor schermopname");
        projection.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() {
                if (!alive) return;
                error = "De Quest heeft de opname gestopt. Zet de buffer opnieuw aan.";
                getSystemService(NotificationManager.class).notify(2, note("clip", "Buffer gestopt", error).setAutoCancel(true).build());
                end();
            }
        }, main);

        int[] size = Prefs.SIZES[Prefs.size(this)];
        int fps = Prefs.FPS[Prefs.fps(this)], bitrate = Prefs.MBPS[Prefs.quality(this)] * 1_000_000;
        bufferSeconds = Prefs.seconds(this);
        // Extra room for bitrate peaks, for the keyframe before the start, and for what comes in while saving.
        long bytes = (long) ((bufferSeconds + 8L) * (bitrate + 200_000L) / 8 * 1.4);
        ring = new SampleRing(allocate((int) Math.min(bytes, Integer.MAX_VALUE - 4096)));

        MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, size[0], size[1]);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        f.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, fps);
        f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000);
        video = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        video.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        surface = video.createInputSurface();
        video.start();
        if (wantAudio || wantMic) {
            try { openAudio(wantAudio, wantMic); }
            catch (Exception e) { Log.e(TAG, "audio failed", e); closeAudio(); error = "Geen geluid: " + e.getMessage(); }
        }
        display = projection.createVirtualDisplay("YF Clips", size[0], size[1], 320,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null);

        videoThread = new Thread(this::videoLoop, "clip-video");
        videoThread.start();
        if (audio != null) { audioThread = new Thread(this::audioLoop, "clip-audio"); audioThread.start(); }
        if (wantVoice) { voice = new Voice(this, this::requestClip); voice.start(); }
        running = true;
        main.postDelayed(watch, 20_000);
        Log.i(TAG, "buffer started " + size[0] + "x" + size[1] + "@" + fps + " " + bufferSeconds + "s, audio=" + (audio != null));
    }

    /** RAM outside the Java heap; long buffers go to a temporary file so the game keeps its memory. */
    private ByteBuffer allocate(int bytes) throws Exception {
        if (bytes <= RAM_LIMIT) {
            shared = SharedMemory.create("yfclips", bytes);
            return sharedMap = shared.mapReadWrite();
        }
        if (getCacheDir().getUsableSpace() < bytes + (500L << 20)) throw new IOException("te weinig opslagruimte voor zo'n lange buffer");
        File f = File.createTempFile("ring", null, getCacheDir());
        try (RandomAccessFile r = new RandomAccessFile(f, "rw")) {
            r.setLength(bytes);
            return r.getChannel().map(FileChannel.MapMode.READ_WRITE, 0, bytes);
        } finally {
            f.delete(); // the mapping keeps the data alive, nothing is left behind after a crash
        }
    }

    @SuppressWarnings("MissingPermission")
    private void openAudio(boolean game, boolean voice) throws IOException {
        if (game) {
            AudioPlaybackCaptureConfiguration cfg = new AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME).addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build();
            playback = new AudioRecord.Builder().setAudioPlaybackCaptureConfig(cfg).setBufferSizeInBytes(RATE)
                    .setAudioFormat(pcm(AudioFormat.CHANNEL_IN_STEREO)).build();
            playback.startRecording();
        }
        if (voice) {
            mic = new AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.MIC).setBufferSizeInBytes(RATE)
                    .setAudioFormat(pcm(AudioFormat.CHANNEL_IN_MONO)).build();
            mic.startRecording();
        }
        MediaFormat f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 2);
        f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        f.setInteger(MediaFormat.KEY_BIT_RATE, 160_000);
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
        audio = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        audio.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        audio.start();
    }

    private static AudioFormat pcm(int mask) {
        return new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(mask).build();
    }

    private void videoLoop() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long shift = 0, last = Long.MIN_VALUE;
        try {
            while (alive) {
                int i = video.dequeueOutputBuffer(info, 20_000);
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) videoFormat = video.getOutputFormat();
                if (i < 0) continue;
                if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    // The Horizon compositor may stamp frames with another clock; audio uses nanoTime, so line them up.
                    long now = System.nanoTime() / 1000;
                    if (Math.abs(now - (info.presentationTimeUs + shift)) > 1_000_000) shift = now - info.presentationTimeUs;
                    long pts = Math.max(info.presentationTimeUs + shift, last + 1);
                    last = pts;
                    ByteBuffer b = video.getOutputBuffer(i);
                    b.position(info.offset).limit(info.offset + info.size);
                    ring.add(SampleRing.VIDEO, b, pts, (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0);
                }
                video.releaseOutputBuffer(i, false);
            }
        } catch (IllegalStateException e) {
            if (!alive) return;
            Log.e(TAG, "video encoder", e);
            error = "De video-encoder is gestopt. Zet de buffer opnieuw aan.";
            main.post(this::end);
        }
    }

    private void audioLoop() {
        final int frames = 1024;
        short[] mix = new short[frames * 2], voice = new short[frames];
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long next = 0, last = Long.MIN_VALUE;
        try {
            while (alive) {
                int n = frames;
                if (playback != null) {
                    int r = playback.read(mix, 0, mix.length);
                    if (r <= 0) throw new IllegalStateException("playback read " + r);
                    n = r / 2;
                }
                if (mic != null) {
                    // Game audio sets the pace; without it the microphone does.
                    int m = mic.read(voice, 0, n, playback == null ? AudioRecord.READ_BLOCKING : AudioRecord.READ_NON_BLOCKING);
                    if (playback == null) {
                        if (m <= 0) throw new IllegalStateException("mic read " + m);
                        n = m;
                    }
                    for (int k = 0; k < n; k++) for (int ch = 0; ch < 2; ch++) {
                        int v = (playback == null ? 0 : mix[k * 2 + ch]) + (k < m ? voice[k] : 0);
                        mix[k * 2 + ch] = (short) Math.max(-32768, Math.min(32767, v));
                    }
                }
                long dur = n * 1_000_000L / RATE, now = System.nanoTime() / 1000 - dur;
                if (Math.abs(now - next) > 150_000) next = now;
                int i = audio.dequeueInputBuffer(50_000);
                if (i >= 0) {
                    ByteBuffer b = audio.getInputBuffer(i);
                    b.clear();
                    b.order(ByteOrder.nativeOrder()).asShortBuffer().put(mix, 0, n * 2);
                    audio.queueInputBuffer(i, 0, n * 4, next, 0);
                }
                next += dur;
                int o;
                while ((o = audio.dequeueOutputBuffer(info, 0)) != MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) audioFormat = audio.getOutputFormat();
                    if (o < 0) continue;
                    if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        last = Math.max(info.presentationTimeUs, last + 1);
                        ByteBuffer b = audio.getOutputBuffer(o);
                        b.position(info.offset).limit(info.offset + info.size);
                        ring.add(SampleRing.AUDIO, b, last, true);
                    }
                    audio.releaseOutputBuffer(o, false);
                }
            }
        } catch (IllegalStateException e) {
            if (!alive) return;
            Log.e(TAG, "audio loop", e);
            error = "Geluid opnemen is gestopt; beeld loopt door.";
        }
    }

    /** The system ends the reader when USB debugging restarts; bring it back during a game too. */
    private final Runnable watch = new Runnable() {
        @Override public void run() {
            if (!running) return;
            SelfStart.ifNeeded(RecorderService.this);
            main.postDelayed(this, 20_000);
        }
    };

    private void requestClip() {
        String game = ComboReceiver.game;
        int secs = Math.min(Prefs.seconds(this), bufferSeconds);
        // The encoder runs a few frames behind: wait briefly so the moment of pressing is in the clip.
        worker.postDelayed(() -> {
            try {
                List<SampleRing.Sample> list = ring.last(secs * 1_000_000L);
                if (list.isEmpty() || videoFormat == null) throw new IOException("er is nog geen beeld binnengekomen");
                Uri u = ClipStore.save(this, ring, list, videoFormat, audioFormat, game);
                saved++;
                error = null;
                Log.i(TAG, "saved " + u);
                tell("Clip opgeslagen", "Laatste " + secs + " seconden", true);
            } catch (Exception e) {
                Log.e(TAG, "save failed", e);
                error = "Clip mislukt: " + e.getMessage();
                tell("Clip mislukt", String.valueOf(e.getMessage()), false);
            }
        }, 350);
    }

    private void tell(String title, String text, boolean ok) {
        if (Prefs.sound(this)) beep(ok);
        getSystemService(NotificationManager.class).notify(3, note("clip", title, text).setAutoCancel(true).setTimeoutAfter(5000).build());
        main.post(() -> Toast.makeText(getApplicationContext(), title, Toast.LENGTH_SHORT).show());
    }

    /** Two rising tones for success, one low for failure. This usage is not captured, so it never ends up in a clip. */
    private void beep(boolean ok) {
        int n = RATE / 4;
        short[] s = new short[n];
        for (int i = 0; i < n; i++) {
            double hz = !ok ? 220 : i < n / 2 ? 880 : 1320;
            int part = ok ? i % (n / 2) : i, len = ok ? n / 2 : n;
            double env = Math.min(1, part / 200.0) * (1 - (double) part / len);
            s[i] = (short) (Math.sin(2 * Math.PI * hz * i / RATE) * env * 9000);
        }
        try {
            AudioTrack t = new AudioTrack.Builder().setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(n * 2)
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build())
                    .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()).build();
            t.write(s, 0, n);
            t.play();
            main.postDelayed(t::release, 600);
        } catch (Exception e) { Log.w(TAG, "beep", e); }
    }

    /** Main thread. Pending saves finish first, because the cleanup queues behind them on the same worker. */
    private void end() {
        running = false;
        main.removeCallbacks(watch);
        worker.postDelayed(() -> { release(); main.post(this::stopSelf); }, 400);
    }

    private void release() {
        alive = false;
        if (voice != null) { voice.stop(); voice = null; }
        join(videoThread);
        join(audioThread);
        if (display != null) { display.release(); display = null; }
        closeAudio();
        if (video != null) { try { video.stop(); } catch (IllegalStateException ignored) { } video.release(); video = null; }
        if (surface != null) { surface.release(); surface = null; }
        if (projection != null) { projection.stop(); projection = null; }
        ring = null;
        if (sharedMap != null) { SharedMemory.unmap(sharedMap); sharedMap = null; }
        if (shared != null) { shared.close(); shared = null; }
    }

    private void closeAudio() {
        if (playback != null) { playback.release(); playback = null; }
        if (mic != null) { mic.release(); mic = null; }
        if (audio != null) { try { audio.stop(); } catch (IllegalStateException ignored) { } audio.release(); audio = null; }
    }

    private static void join(Thread t) {
        if (t == null) return;
        try { t.join(2000); } catch (InterruptedException ignored) { }
    }

    @Override public void onDestroy() {
        running = false;
        instance = null;
        // Also covers the system ending the service without end().
        worker.post(this::release);
        worker.getLooper().quitSafely();
        super.onDestroy();
    }
}
