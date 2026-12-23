package com.k2fsa.sherpa.onnx;

/** Mirrors the sherpa-onnx build in lib/ (newer than v1.13.0). */
public class OnlineStream {
    long ptr;
    OnlineStream(long ptr) { this.ptr = ptr; }
    public void accept(float[] samples, int rate) { acceptWaveform(ptr, samples, rate); }
    public void release() { if (ptr != 0) delete(ptr); ptr = 0; }
    private native void acceptWaveform(long ptr, float[] samples, int sampleRate);
    private native void delete(long ptr);
}
