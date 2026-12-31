#define _GNU_SOURCE
#include <jni.h>
#include <sched.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <android/log.h>

#include "tinyasr.h"

#define TAG "TinyAsrJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

static char g_last_err[512] = {0};

static void set_last_err(const char *msg) {
    if (!msg) {
        g_last_err[0] = '\0';
        return;
    }
    strncpy(g_last_err, msg, sizeof(g_last_err) - 1);
    g_last_err[sizeof(g_last_err) - 1] = '\0';
}

static double monotonic_seconds(void) {
    struct timespec ts;
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) {
        return 0.0;
    }
    return (double)ts.tv_sec + (double)ts.tv_nsec * 1e-9;
}

static int pin_to_big_cores(void) {
    int cap[CPU_SETSIZE];
    int n = 0;
    int max = 0;
    int big = 0;

    for (; n < CPU_SETSIZE; n++) {
        char path[64];
        snprintf(path, sizeof(path), "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE *f = fopen(path, "r");
        if (f == NULL) break;
        if (fscanf(f, "%d", &cap[n]) != 1) cap[n] = 0;
        fclose(f);
        if (cap[n] > max) max = cap[n];
    }

    if (n == 0 || max <= 0) {
        return 0;
    }

    cpu_set_t set;
    CPU_ZERO(&set);
    for (int i = 0; i < n; i++) {
        if (cap[i] * 10 >= max * 9) {
            CPU_SET(i, &set);
            big++;
        }
    }

    if (big > 0) {
        if (sched_setaffinity(0, sizeof(set), &set) != 0) {
            LOGI("sched_setaffinity failed; continuing unpinned with %d big cores detected", big);
            return 0;
        }
    }
    return big;
}

JNIEXPORT jint JNICALL
Java_com_tamilvoice_offline_asr_TinyAsrNative_nativeVersion(JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    return (jint)tinyasr_version();
}

JNIEXPORT jstring JNICALL
Java_com_tamilvoice_offline_asr_TinyAsrNative_nativeGetLastError(JNIEnv *env, jclass clazz) {
    (void)clazz;
    return (*env)->NewStringUTF(env, g_last_err);
}

JNIEXPORT jint JNICALL
Java_com_tamilvoice_offline_asr_TinyAsrNative_nativePinToBigCores(JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    int big = pin_to_big_cores();
    LOGI("Pinned ASR thread to %d big core(s)", big);
    return (jint)big;
}

JNIEXPORT jlong JNICALL
Java_com_tamilvoice_offline_asr_TinyAsrNative_nativeLoad(
    JNIEnv *env,
    jclass clazz,
    jstring j_asr_path,
    jstring j_vad_path,
    jstring j_para_path
) {
    (void)clazz;
    set_last_err("");

    if (!j_asr_path || !j_vad_path) {
        set_last_err("Missing model paths");
        return 0;
    }

    const char *asr_path = (*env)->GetStringUTFChars(env, j_asr_path, NULL);
    const char *vad_path = (*env)->GetStringUTFChars(env, j_vad_path, NULL);
    const char *para_path = j_para_path ? (*env)->GetStringUTFChars(env, j_para_path, NULL) : NULL;

    char err[512] = {0};
    tinyasr_models *m = tinyasr_load_file(asr_path, vad_path, err, sizeof(err));
    if (!m) {
        set_last_err(err[0] ? err : "tinyasr_load_file failed");
        LOGE("Failed to load TinyASR models: %s", g_last_err);
    } else {
        LOGI("Loaded TinyASR v%u (chunk=%ums, langs=%u)",
             tinyasr_version(), tinyasr_chunk_ms(m), tinyasr_lang_count(m));

        if (para_path && para_path[0] != '\0') {
            char para_err[256] = {0};
            if (tinyasr_set_para_file(m, para_path, para_err, sizeof(para_err)) != 1) {
                LOGI("Optional tinypar not loaded: %s", para_err);
            } else {
                LOGI("Loaded tinypar paragraph model");
            }
        }
    }

    (*env)->ReleaseStringUTFChars(env, j_asr_path, asr_path);
    (*env)->ReleaseStringUTFChars(env, j_vad_path, vad_path);
    if (j_para_path && para_path) {
        (*env)->ReleaseStringUTFChars(env, j_para_path, para_path);
    }

    return (jlong)(intptr_t)m;
}

JNIEXPORT void JNICALL
Java_com_tamilvoice_offline_asr_TinyAsrNative_nativeSetThreads(
    JNIEnv *env,
    jclass clazz,
    jlong handle,
    jint threads
) {
    (void)env;
    (void)clazz;
    tinyasr_models *m = (tinyasr_models *)(intptr_t)handle;
    if (m) {
        uint32_t t = threads > 0 ? (uint32_t)threads : 1u;
        tinyasr_set_threads(m, t);
        LOGI("Set TinyASR threads to %u", t);
    }
}

JNIEXPORT void JNICALL
Java_com_tamilvoice_offline_asr_TinyAsrNative_nativeFree(
    JNIEnv *env,
    jclass clazz,
    jlong handle
) {
    (void)env;
    (void)clazz;
    tinyasr_models *m = (tinyasr_models *)(intptr_t)handle;
    if (m) {
        tinyasr_free(m);
    }
}

JNIEXPORT jobjectArray JNICALL
Java_com_tamilvoice_offline_asr_TinyAsrNative_nativeGetLanguages(
    JNIEnv *env,
    jclass clazz,
    jlong handle
) {
    (void)clazz;
    tinyasr_models *m = (tinyasr_models *)(intptr_t)handle;
    uint32_t count = m ? tinyasr_lang_count(m) : 0;
    jclass string_cls = (*env)->FindClass(env, "java/lang/String");
    jobjectArray arr = (*env)->NewObjectArray(env, (jsize)count, string_cls, NULL);
    for (uint32_t i = 0; i < count; i++) {
        const char *lang = tinyasr_lang(m, i);
        jstring s = (*env)->NewStringUTF(env, lang ? lang : "");
        (*env)->SetObjectArrayElement(env, arr, (jsize)i, s);
        (*env)->DeleteLocalRef(env, s);
    }
    return arr;
}

JNIEXPORT jint JNICALL
Java_com_tamilvoice_offline_asr_TinyAsrNative_nativeChunkMs(
    JNIEnv *env,
    jclass clazz,
    jlong handle
) {
    (void)env;
    (void)clazz;
    tinyasr_models *m = (tinyasr_models *)(intptr_t)handle;
    return (jint)tinyasr_chunk_ms(m);
}

JNIEXPORT jlong JNICALL
Java_com_tamilvoice_offline_asr_TinyAsrNative_nativeSessionNew(
    JNIEnv *env,
    jclass clazz,
    jlong handle,
    jstring j_lang,
    jint beam,
    jint low_cpu
) {
    (void)clazz;
    set_last_err("");
    tinyasr_models *m = (tinyasr_models *)(intptr_t)handle;
    if (!m || !j_lang) {
        set_last_err("Models not loaded or missing language code");
        return 0;
    }

    const char *lang = (*env)->GetStringUTFChars(env, j_lang, NULL);
    char err[512] = {0};
    tinyasr_session *s = tinyasr_session_new(
        m,
        lang,
        monotonic_seconds,
        beam > 0 ? (uint32_t)beam : 0u,
        low_cpu,
        err,
        sizeof(err)
    );
    (*env)->ReleaseStringUTFChars(env, j_lang, lang);

    if (!s) {
        set_last_err(err[0] ? err : "tinyasr_session_new failed");
        LOGE("Failed to start session: %s", g_last_err);
    }
    return (jlong)(intptr_t)s;
}

JNIEXPORT jstring JNICALL
Java_com_tamilvoice_offline_asr_TinyAsrNative_nativeSessionPush(
    JNIEnv *env,
    jclass clazz,
    jlong session_handle,
    jfloatArray pcm_array,
    jint length
) {
    (void)clazz;
    tinyasr_session *s = (tinyasr_session *)(intptr_t)session_handle;
    if (!s || !pcm_array || length <= 0) {
        return NULL;
    }

    jfloat *pcm = (*env)->GetFloatArrayElements(env, pcm_array, NULL);
    if (!pcm) {
        return NULL;
    }
    const char *json = tinyasr_session_push(s, pcm, (size_t)length);
    (*env)->ReleaseFloatArrayElements(env, pcm_array, pcm, JNI_ABORT);

    return json ? (*env)->NewStringUTF(env, json) : NULL;
}

JNIEXPORT jstring JNICALL
Java_com_tamilvoice_offline_asr_TinyAsrNative_nativeSessionFinish(
    JNIEnv *env,
    jclass clazz,
    jlong session_handle
) {
    (void)clazz;
    tinyasr_session *s = (tinyasr_session *)(intptr_t)session_handle;
    if (!s) {
        return NULL;
    }
    const char *json = tinyasr_session_finish(s);
    return json ? (*env)->NewStringUTF(env, json) : NULL;
}

JNIEXPORT void JNICALL
Java_com_tamilvoice_offline_asr_TinyAsrNative_nativeSessionFree(
    JNIEnv *env,
    jclass clazz,
    jlong session_handle
) {
    (void)env;
    (void)clazz;
    tinyasr_session *s = (tinyasr_session *)(intptr_t)session_handle;
    if (s) {
        tinyasr_session_free(s);
    }
}

JNIEXPORT jlong JNICALL
Java_com_tamilvoice_offline_asr_TinyAsrNative_nativeFileNew(
    JNIEnv *env,
    jclass clazz,
    jlong handle,
    jstring j_lang,
    jint beam
) {
    (void)clazz;
    set_last_err("");
    tinyasr_models *m = (tinyasr_models *)(intptr_t)handle;
    if (!m || !j_lang) {
        set_last_err("Models not loaded or missing language code");
        return 0;
    }
    const char *lang = (*env)->GetStringUTFChars(env, j_lang, NULL);
    char err[512] = {0};
    tinyasr_file *f = tinyasr_file_new(
        m,
        lang,
        beam > 0 ? (uint32_t)beam : 0u,
        err,
        sizeof(err)
    );
    (*env)->ReleaseStringUTFChars(env, j_lang, lang);
    if (!f) {
        set_last_err(err[0] ? err : "tinyasr_file_new failed");
        LOGE("Failed to start file transcription: %s", g_last_err);
    }
    return (jlong)(intptr_t)f;
}

JNIEXPORT void JNICALL
Java_com_tamilvoice_offline_asr_TinyAsrNative_nativeFilePush(
    JNIEnv *env,
    jclass clazz,
    jlong file_handle,
    jfloatArray pcm_array,
    jint length
) {
    (void)clazz;
    tinyasr_file *f = (tinyasr_file *)(intptr_t)file_handle;
    if (!f || !pcm_array || length <= 0) {
        return;
    }
    jfloat *pcm = (*env)->GetFloatArrayElements(env, pcm_array, NULL);
    if (!pcm) {
        return;
    }
    tinyasr_file_push(f, pcm, (size_t)length);
    (*env)->ReleaseFloatArrayElements(env, pcm_array, pcm, JNI_ABORT);
}

JNIEXPORT void JNICALL
Java_com_tamilvoice_offline_asr_TinyAsrNative_nativeFileFinish(
    JNIEnv *env,
    jclass clazz,
    jlong file_handle
) {
    (void)env;
    (void)clazz;
    tinyasr_file *f = (tinyasr_file *)(intptr_t)file_handle;
    if (f) {
        tinyasr_file_finish(f);
    }
}

JNIEXPORT jstring JNICALL
Java_com_tamilvoice_offline_asr_TinyAsrNative_nativeFileNext(
    JNIEnv *env,
    jclass clazz,
    jlong file_handle
) {
    (void)clazz;
    tinyasr_file *f = (tinyasr_file *)(intptr_t)file_handle;
    if (!f) {
        return NULL;
    }
    const char *json = tinyasr_file_next(f);
    return json ? (*env)->NewStringUTF(env, json) : NULL;
}

JNIEXPORT jfloat JNICALL
Java_com_tamilvoice_offline_asr_TinyAsrNative_nativeFileProgress(
    JNIEnv *env,
    jclass clazz,
    jlong file_handle
) {
    (void)env;
    (void)clazz;
    tinyasr_file *f = (tinyasr_file *)(intptr_t)file_handle;
    return f ? (jfloat)tinyasr_file_progress(f) : -1.0f;
}

JNIEXPORT void JNICALL
Java_com_tamilvoice_offline_asr_TinyAsrNative_nativeFileFree(
    JNIEnv *env,
    jclass clazz,
    jlong file_handle
) {
    (void)env;
    (void)clazz;
    tinyasr_file *f = (tinyasr_file *)(intptr_t)file_handle;
    if (f) {
        tinyasr_file_free(f);
    }
}
