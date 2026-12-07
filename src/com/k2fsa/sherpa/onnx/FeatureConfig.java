package com.k2fsa.sherpa.onnx;

/** Field names must match sherpa-onnx's JNI (it reads them by name). Apache 2.0, from k2-fsa/sherpa-onnx v2.0.3. */
public class FeatureConfig {
    public int sampleRate = 16000;
    public int featureDim = 80;
    public float dither = 0f;
}
