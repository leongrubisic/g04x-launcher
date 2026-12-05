package cz.mathex.hodiny;

/** Offline speech recognition (Vosk, alphacephei.com) through a small JNI bridge (native/voskjni.c). */
final class Vosk {
    private static Boolean loaded;

    private Vosk() {
    }

    /** Loads the native libraries once; false if they're missing or can't load on this device. */
    static synchronized boolean load() {
        if (loaded == null) {
            try {
                System.loadLibrary("vosk");
                System.loadLibrary("hodinyvosk");
                setLogLevel(-1);
                loaded = Boolean.TRUE;
            } catch (Throwable t) {
                loaded = Boolean.FALSE;
            }
        }
        return loaded;
    }

    static native void setLogLevel(int level);

    static native long modelNew(String path);

    static native void modelFree(long model);

    /** grammar: JSON list of phrases, e.g. ["hey clock", "[unk]"]; null = full vocabulary. */
    static native long recognizerNew(long model, float sampleRate, String grammar);

    static native void recognizerFree(long rec);

    static native void setGrammar(long rec, String grammar);

    /** true when an utterance ended (then read result()). */
    static native boolean acceptWaveform(long rec, short[] data, int len);

    static native String result(long rec);

    static native String partialResult(long rec);

    static native String finalResult(long rec);

    static native void reset(long rec);
}
