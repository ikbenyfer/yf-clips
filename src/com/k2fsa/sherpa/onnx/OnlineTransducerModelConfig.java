package com.k2fsa.sherpa.onnx;

/** Mirrors sherpa-onnx; the native library reads these fields by name. */
public class OnlineTransducerModelConfig {
    public String encoder = "", decoder = "", joiner = "";
    public QnnConfig qnnConfig = new QnnConfig();
}
