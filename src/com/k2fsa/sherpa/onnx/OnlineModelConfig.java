package com.k2fsa.sherpa.onnx;

/** Mirrors the sherpa-onnx build in lib/ (newer than v1.13.0); the native library reads these fields by name. */
public class OnlineModelConfig {
    public OnlineTransducerModelConfig transducer = new OnlineTransducerModelConfig();
    public OnlineParaformerModelConfig paraformer = new OnlineParaformerModelConfig();
    public OnlineZipformer2CtcModelConfig zipformer2Ctc = new OnlineZipformer2CtcModelConfig();
    public OnlineNeMoCtcModelConfig neMoCtc = new OnlineNeMoCtcModelConfig();
    public OnlineToneCtcModelConfig toneCtc = new OnlineToneCtcModelConfig();
    public KaldiModelConfig kaldi = new KaldiModelConfig();
    public String tokens = "", provider = "cpu", modelType = "", modelingUnit = "", bpeVocab = "";
    public int numThreads = 1;
    public boolean debug = false;
}
