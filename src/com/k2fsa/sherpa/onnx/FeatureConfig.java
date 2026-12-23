package com.k2fsa.sherpa.onnx;

/** Mirrors the sherpa-onnx build in lib/ (newer than v1.13.0); the native library reads these fields by name. */
public class FeatureConfig {
    public int sampleRate = 16000, featureDim = 80;
    public float dither = 0;
}
