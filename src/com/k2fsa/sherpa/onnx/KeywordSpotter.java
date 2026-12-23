package com.k2fsa.sherpa.onnx;

import android.content.res.AssetManager;

/** Mirrors the sherpa-onnx build in lib/ (newer than v1.13.0). */
public class KeywordSpotter {
    static { System.loadLibrary("sherpa-onnx-jni"); }
    private long ptr;

    public KeywordSpotter(AssetManager am, KeywordSpotterConfig c) {
        ptr = newFromAsset(am, c);
        if (ptr == 0) throw new IllegalStateException("spraakmodel laden mislukt");
    }
    public OnlineStream stream() { return new OnlineStream(createStream(ptr, "")); }
    public boolean ready(OnlineStream s) { return isReady(ptr, s.ptr); }
    public void decode(OnlineStream s) { decode(ptr, s.ptr); }
    public void reset(OnlineStream s) { reset(ptr, s.ptr); }
    public String keyword(OnlineStream s) { return getResult(ptr, s.ptr).keyword; }
    public void release() { if (ptr != 0) delete(ptr); ptr = 0; }

    private native void delete(long ptr);
    private native long newFromAsset(AssetManager am, KeywordSpotterConfig c);
    private native long createStream(long ptr, String keywords);
    private native boolean isReady(long ptr, long stream);
    private native void decode(long ptr, long stream);
    private native void reset(long ptr, long stream);
    private native KeywordSpotterResult getResult(long ptr, long stream);
}
