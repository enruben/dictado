// JNI bridge between Kotlin and the tinyasr C API.
#define _GNU_SOURCE
#include <jni.h>
#include <sched.h>
#include <stdio.h>
#include <stdlib.h>
#include "tinyasr.h"

static void throw_err(JNIEnv *env, const char *msg) {
    jclass c = (*env)->FindClass(env, "java/lang/IllegalStateException");
    (*env)->ThrowNew(env, c, msg);
}

// Pins the calling thread to the big cores and returns how many there are (0: unknown).
static int pin_to_big_cores(void) {
    int cap[CPU_SETSIZE], n = 0, max = 0, big = 0;
    for (; n < CPU_SETSIZE; n++) {
        char path[64];
        snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE *f = fopen(path, "r");
        if (f == NULL) break;
        if (fscanf(f, "%d", &cap[n]) != 1) cap[n] = 0;
        fclose(f);
        if (cap[n] > max) max = cap[n];
    }
    cpu_set_t set;
    CPU_ZERO(&set);
    for (int i = 0; i < n; i++)
        if (max > 0 && cap[i] * 10 >= max * 9) { CPU_SET(i, &set); big++; }
    if (big > 0) sched_setaffinity(0, sizeof set, &set);
    return big;
}

JNIEXPORT jlong JNICALL Java_app_dictado_Asr_nativeLoad(JNIEnv *env, jclass cls, jstring asr, jstring vad) {
    const char *a = (*env)->GetStringUTFChars(env, asr, NULL);
    const char *v = (*env)->GetStringUTFChars(env, vad, NULL);
    char err[512] = {0};
    tinyasr_models *m = tinyasr_load_file(a, v, err, sizeof err);
    (*env)->ReleaseStringUTFChars(env, asr, a);
    (*env)->ReleaseStringUTFChars(env, vad, v);
    if (m == NULL) { throw_err(env, err); return 0; }
    int big = pin_to_big_cores();
    tinyasr_set_threads(m, big > 0 ? (big > 4 ? 4 : big) : 2);
    return (jlong)(intptr_t)m;
}

JNIEXPORT jint JNICALL Java_app_dictado_Asr_nativeChunkMs(JNIEnv *env, jclass cls, jlong m) {
    return (jint)tinyasr_chunk_ms((const tinyasr_models *)(intptr_t)m);
}

JNIEXPORT jlong JNICALL Java_app_dictado_Asr_nativeSessionNew(JNIEnv *env, jclass cls, jlong m, jstring lang) {
    const char *l = (*env)->GetStringUTFChars(env, lang, NULL);
    char err[512] = {0};
    tinyasr_session *s = tinyasr_session_new((const tinyasr_models *)(intptr_t)m, l, NULL, 0, 0, err, sizeof err);
    (*env)->ReleaseStringUTFChars(env, lang, l);
    if (s == NULL) { throw_err(env, err); return 0; }
    return (jlong)(intptr_t)s;
}

JNIEXPORT jstring JNICALL Java_app_dictado_Asr_nativePush(JNIEnv *env, jclass cls, jlong s, jfloatArray pcm, jint n) {
    jfloat *p = (*env)->GetFloatArrayElements(env, pcm, NULL);
    const char *r = tinyasr_session_push((tinyasr_session *)(intptr_t)s, p, (size_t)n);
    (*env)->ReleaseFloatArrayElements(env, pcm, p, JNI_ABORT);
    return r ? (*env)->NewStringUTF(env, r) : NULL;
}

JNIEXPORT jstring JNICALL Java_app_dictado_Asr_nativeFinish(JNIEnv *env, jclass cls, jlong s) {
    const char *r = tinyasr_session_finish((tinyasr_session *)(intptr_t)s);
    return r ? (*env)->NewStringUTF(env, r) : NULL;
}

JNIEXPORT void JNICALL Java_app_dictado_Asr_nativeSessionFree(JNIEnv *env, jclass cls, jlong s) {
    tinyasr_session_free((tinyasr_session *)(intptr_t)s);
}
