package com.k2fsa.sherpa.onnx;

/** Mirrors sherpa-onnx; the native library reads these fields by name. */
public class QnnConfig {
    public String backendLib = "", contextBinary = "", systemLib = "";
    public boolean htpPerfMode = false;
}
