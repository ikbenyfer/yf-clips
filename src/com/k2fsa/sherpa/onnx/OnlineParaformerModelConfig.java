package com.k2fsa.sherpa.onnx;

/** Mirrors the sherpa-onnx build in lib/ (newer than v1.13.0); the native library reads these fields by name. */
public class OnlineParaformerModelConfig {
    public String encoder = "", decoder = "";
}
