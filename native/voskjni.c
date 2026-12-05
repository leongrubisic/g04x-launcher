/* JNI bridge between cz.mathex.hodiny.Vosk and libvosk.so. No libc calls, so it links with -nostdlib. */
#include <jni.h>
#include "vosk_api.h"

#define F(name) Java_cz_mathex_hodiny_Vosk_##name

JNIEXPORT void JNICALL F(setLogLevel)(JNIEnv *env, jclass c, jint level) {
    vosk_set_log_level(level);
}

JNIEXPORT jlong JNICALL F(modelNew)(JNIEnv *env, jclass c, jstring path) {
    const char *p = (*env)->GetStringUTFChars(env, path, 0);
    VoskModel *m = vosk_model_new(p);
    (*env)->ReleaseStringUTFChars(env, path, p);
    return (jlong)(long) m;
}

JNIEXPORT void JNICALL F(modelFree)(JNIEnv *env, jclass c, jlong m) {
    if (m) vosk_model_free((VoskModel *)(long) m);
}

JNIEXPORT jlong JNICALL F(recognizerNew)(JNIEnv *env, jclass c, jlong m, jfloat rate, jstring grammar) {
    VoskRecognizer *r;
    if (grammar) {
        const char *g = (*env)->GetStringUTFChars(env, grammar, 0);
        r = vosk_recognizer_new_grm((VoskModel *)(long) m, rate, g);
        (*env)->ReleaseStringUTFChars(env, grammar, g);
    } else {
        r = vosk_recognizer_new((VoskModel *)(long) m, rate);
    }
    return (jlong)(long) r;
}

JNIEXPORT void JNICALL F(recognizerFree)(JNIEnv *env, jclass c, jlong r) {
    if (r) vosk_recognizer_free((VoskRecognizer *)(long) r);
}

JNIEXPORT void JNICALL F(setGrammar)(JNIEnv *env, jclass c, jlong r, jstring grammar) {
    const char *g = (*env)->GetStringUTFChars(env, grammar, 0);
    vosk_recognizer_set_grm((VoskRecognizer *)(long) r, g);
    (*env)->ReleaseStringUTFChars(env, grammar, g);
}

JNIEXPORT jboolean JNICALL F(acceptWaveform)(JNIEnv *env, jclass c, jlong r, jshortArray data, jint len) {
    jshort *d = (*env)->GetShortArrayElements(env, data, 0);
    int done = vosk_recognizer_accept_waveform_s((VoskRecognizer *)(long) r, d, len);
    (*env)->ReleaseShortArrayElements(env, data, d, JNI_ABORT);
    return done ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL F(result)(JNIEnv *env, jclass c, jlong r) {
    return (*env)->NewStringUTF(env, vosk_recognizer_result((VoskRecognizer *)(long) r));
}

JNIEXPORT jstring JNICALL F(partialResult)(JNIEnv *env, jclass c, jlong r) {
    return (*env)->NewStringUTF(env, vosk_recognizer_partial_result((VoskRecognizer *)(long) r));
}

JNIEXPORT jstring JNICALL F(finalResult)(JNIEnv *env, jclass c, jlong r) {
    return (*env)->NewStringUTF(env, vosk_recognizer_final_result((VoskRecognizer *)(long) r));
}

JNIEXPORT void JNICALL F(reset)(JNIEnv *env, jclass c, jlong r) {
    vosk_recognizer_reset((VoskRecognizer *)(long) r);
}
