package com.k2fsa.sherpa.onnx;

/** Mirrors the sherpa-onnx build in lib/ (newer than v1.13.0); the native library reads these fields by name. */
public class KeywordSpotterConfig {
    public FeatureConfig featConfig = new FeatureConfig();
    public OnlineModelConfig modelConfig = new OnlineModelConfig();
    public int maxActivePaths = 4, numTrailingBlanks = 1;
    public String keywordsFile = "";
    public float keywordsScore = 1.5f, keywordsThreshold = 0.25f;
}
