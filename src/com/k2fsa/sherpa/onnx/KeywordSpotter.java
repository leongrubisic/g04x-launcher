package com.k2fsa.sherpa.onnx;

import android.content.res.AssetManager;

/** Java version of sherpa-onnx's Kotlin KeywordSpotter (same native methods). */
public class KeywordSpotter {
    private long ptr;

    static {
        System.loadLibrary("onnxruntime");
        System.loadLibrary("sherpa-onnx-jni");
    }

    public KeywordSpotter(AssetManager am, KeywordSpotterConfig config) {
        ptr = am != null ? newFromAsset(am, config) : newFromFile(config);
        if (ptr == 0) throw new IllegalStateException("could not create the keyword spotter");
    }

    public OnlineStream createStream(String keywords) {
        return new OnlineStream(createStream(ptr, keywords));
    }

    public boolean isReady(OnlineStream s) {
        return isReady(ptr, s.ptr);
    }

    public void decode(OnlineStream s) {
        decode(ptr, s.ptr);
    }

    public void reset(OnlineStream s) {
        reset(ptr, s.ptr);
    }

    public KeywordSpotterResult getResult(OnlineStream s) {
        return getResult(ptr, s.ptr);
    }

    public void release() {
        if (ptr != 0) {
            delete(ptr);
            ptr = 0;
        }
    }

    private native void delete(long ptr);

    private native long newFromAsset(AssetManager am, KeywordSpotterConfig config);

    private native long newFromFile(KeywordSpotterConfig config);

    private native long createStream(long ptr, String keywords);

    private native boolean isReady(long ptr, long streamPtr);

    private native void decode(long ptr, long streamPtr);

    private native void reset(long ptr, long streamPtr);

    private native KeywordSpotterResult getResult(long ptr, long streamPtr);
}
