/*
 * Copyright (C) 2026 The Function Keyboard Contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Own JNI bridge to TinyASR (GPL-3.0-or-later, vendored under
 * ../tinyasr at pinned commit 39021c5372df3d311c9968583c60331e03ab097b).
 * Written for Function Keyboard against the public tinyasr.h / tinylid.h
 * C API. Every failure returns 0/empty/null and records a plain reason
 * that Kotlin reads through lastError(); nothing fails silently, and
 * optional helper failures (paragraph model, LID VAD) fail the load
 * visibly instead of degrading quality invisibly.
 *
 * Threading: Kotlin serializes sessions, and the error buffer is
 * thread-local so concurrent calls can never tear each other's error.
 * Strings: TinyASR JSON is standard UTF-8, so it is decoded to UTF-16
 * (surrogate pairs for non-BMP characters) and returned with NewString;
 * NewStringUTF (modified UTF-8) is never fed raw JSON.
 */

#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../tinyasr/include/tinyasr.h"
#include "../tinyasr/include/tinylid.h"

static _Thread_local char g_last_error[512] = "";

static void set_error(const char *message) {
    if (message == NULL || message[0] == '\0') {
        snprintf(g_last_error, sizeof(g_last_error), "unknown native error");
    } else {
        snprintf(g_last_error, sizeof(g_last_error), "%s", message);
    }
}

/* Standard UTF-8 -> jstring via UTF-16. Invalid sequences become U+FFFD. */
static jstring new_string_utf8(JNIEnv *env, const char *utf8) {
    if (utf8 == NULL) utf8 = "";
    size_t len = strlen(utf8);
    jchar *out = (jchar *) malloc((len + 1) * sizeof(jchar));
    if (out == NULL) {
        set_error("out of memory converting text");
        return NULL;
    }
    size_t o = 0;
    size_t i = 0;
    while (i < len) {
        unsigned char c = (unsigned char) utf8[i];
        uint32_t cp;
        size_t extra;
        if (c < 0x80) { cp = c; extra = 0; }
        else if ((c & 0xE0) == 0xC0) { cp = c & 0x1F; extra = 1; }
        else if ((c & 0xF0) == 0xE0) { cp = c & 0x0F; extra = 2; }
        else if ((c & 0xF8) == 0xF0) { cp = c & 0x07; extra = 3; }
        else { cp = 0xFFFD; extra = 0; }
        int valid = 1;
        if (extra > 0) {
            if (i + extra >= len) {
                valid = 0;
            } else {
                for (size_t k = 1; k <= extra; k++) {
                    unsigned char cc = (unsigned char) utf8[i + k];
                    if ((cc & 0xC0) != 0x80) { valid = 0; break; }
                    cp = (cp << 6) | (cc & 0x3F);
                }
            }
            /* Overlong forms and UTF-16 surrogates are not valid UTF-8. */
            if (valid && ((extra == 1 && cp < 0x80) ||
                          (extra == 2 && cp < 0x800) ||
                          (extra == 3 && cp < 0x10000) ||
                          cp > 0x10FFFF ||
                          (cp >= 0xD800 && cp <= 0xDFFF))) {
                valid = 0;
            }
        }
        if (!valid) {
            cp = 0xFFFD;
            extra = 0;
        }
        i += extra + 1;
        if (cp < 0x10000) {
            out[o++] = (jchar) cp;
        } else {
            cp -= 0x10000;
            out[o++] = (jchar) (0xD800 + (cp >> 10));
            out[o++] = (jchar) (0xDC00 + (cp & 0x3FF));
        }
    }
    jstring result = (*env)->NewString(env, out, (jsize) o);
    free(out);
    return result;
}

static uint8_t *read_whole_file(const char *path, size_t *out_len) {
    FILE *f = fopen(path, "rb");
    if (f == NULL) return NULL;
    if (fseek(f, 0, SEEK_END) != 0) { fclose(f); return NULL; }
    long size = ftell(f);
    if (size <= 0 || size > 512L * 1024L * 1024L) { fclose(f); return NULL; }
    if (fseek(f, 0, SEEK_SET) != 0) { fclose(f); return NULL; }
    uint8_t *buf = (uint8_t *) malloc((size_t) size);
    if (buf == NULL) { fclose(f); return NULL; }
    if (fread(buf, 1, (size_t) size, f) != (size_t) size) {
        free(buf);
        fclose(f);
        return NULL;
    }
    fclose(f);
    *out_len = (size_t) size;
    return buf;
}

#define JNI_FN(name) Java_io_github_sudiptokumar_functionkeyboard_ime_voice_TinyAsrNative_##name

JNIEXPORT jstring JNICALL JNI_FN(lastError)(JNIEnv *env, jobject thiz) {
    (void) thiz;
    return new_string_utf8(env, g_last_error);
}

JNIEXPORT jlong JNICALL JNI_FN(loadModels)(
        JNIEnv *env, jobject thiz, jstring asr_path, jstring vad_path, jstring para_path) {
    (void) thiz;
    g_last_error[0] = '\0';
    if (asr_path == NULL || vad_path == NULL) {
        set_error("model path missing");
        return 0;
    }
    const char *asr = (*env)->GetStringUTFChars(env, asr_path, NULL);
    if (asr == NULL) return 0; /* pending exception: no further JNI calls */
    const char *vad = (*env)->GetStringUTFChars(env, vad_path, NULL);
    if (vad == NULL) {
        (*env)->ReleaseStringUTFChars(env, asr_path, asr);
        return 0;
    }
    char err[512] = "";
    tinyasr_models *models = tinyasr_load_file(asr, vad, err, sizeof(err));
    if (models == NULL && err[0] != '\0') set_error(err);
    if (models != NULL) {
        /* v1.5.3 ANR fix: one native thread. The 2-thread pool
         * spun a worker core and, with the calling thread,
         * saturated the phone while listening. */
        tinyasr_set_threads(models, 1);
        if (para_path != NULL) {
            const char *para = (*env)->GetStringUTFChars(env, para_path, NULL);
            if (para == NULL) {
                (*env)->ReleaseStringUTFChars(env, asr_path, asr);
                (*env)->ReleaseStringUTFChars(env, vad_path, vad);
                tinyasr_free(models);
                return 0;
            }
            char para_err[512] = "";
            if (!tinyasr_set_para_file(models, para, para_err, sizeof(para_err))) {
                /* Helper is marker-checked as installed, so a failure
                 * means a corrupt install: fail visibly, never degrade
                 * formatting silently. */
                set_error(para_err[0] ? para_err
                                      : "paragraph helper model is not valid");
                (*env)->ReleaseStringUTFChars(env, para_path, para);
                (*env)->ReleaseStringUTFChars(env, asr_path, asr);
                (*env)->ReleaseStringUTFChars(env, vad_path, vad);
                tinyasr_free(models);
                return 0;
            }
            (*env)->ReleaseStringUTFChars(env, para_path, para);
        }
    }
    (*env)->ReleaseStringUTFChars(env, asr_path, asr);
    (*env)->ReleaseStringUTFChars(env, vad_path, vad);
    return (jlong) (intptr_t) models;
}

JNIEXPORT void JNICALL JNI_FN(freeModels)(JNIEnv *env, jobject thiz, jlong handle) {
    (void) env; (void) thiz;
    tinyasr_free((tinyasr_models *) (intptr_t) handle);
}

JNIEXPORT jint JNICALL JNI_FN(langCount)(JNIEnv *env, jobject thiz, jlong handle) {
    (void) env; (void) thiz;
    return (jint) tinyasr_lang_count((const tinyasr_models *) (intptr_t) handle);
}

JNIEXPORT jstring JNICALL JNI_FN(lang)(JNIEnv *env, jobject thiz, jlong handle, jint index) {
    (void) thiz;
    const char *code = tinyasr_lang(
            (const tinyasr_models *) (intptr_t) handle, (uint32_t) index);
    if (code == NULL) return NULL;
    return new_string_utf8(env, code);
}

JNIEXPORT jlong JNICALL JNI_FN(sessionNew)(
        JNIEnv *env, jobject thiz, jlong models, jstring language) {
    (void) thiz;
    g_last_error[0] = '\0';
    if (language == NULL) {
        set_error("language missing");
        return 0;
    }
    const char *lang = (*env)->GetStringUTFChars(env, language, NULL);
    if (lang == NULL) return 0;
    char err[512] = "";
    tinyasr_session *session = tinyasr_session_new(
            (const tinyasr_models *) (intptr_t) models, lang, NULL, 0, 0,
            err, sizeof(err));
    if (session == NULL && err[0] != '\0') set_error(err);
    (*env)->ReleaseStringUTFChars(env, language, lang);
    return (jlong) (intptr_t) session;
}

JNIEXPORT jstring JNICALL JNI_FN(sessionPush)(
        JNIEnv *env, jobject thiz, jlong session, jfloatArray pcm) {
    (void) thiz;
    if (pcm == NULL || session == 0) {
        set_error("audio buffer missing");
        return NULL;
    }
    jsize n = (*env)->GetArrayLength(env, pcm);
    jfloat *samples = (*env)->GetFloatArrayElements(env, pcm, NULL);
    if (samples == NULL) return NULL;
    const char *result = tinyasr_session_push(
            (tinyasr_session *) (intptr_t) session, samples, (size_t) n);
    /* Copy before releasing: the JSON is owned by the session and
     * only valid until its next call. */
    jstring out = result != NULL ? new_string_utf8(env, result) : NULL;
    if (result == NULL) set_error("recognition session failed");
    (*env)->ReleaseFloatArrayElements(env, pcm, samples, JNI_ABORT);
    return out;
}

JNIEXPORT jstring JNICALL JNI_FN(sessionFinish)(JNIEnv *env, jobject thiz, jlong session) {
    (void) thiz;
    if (session == 0) {
        set_error("recognition session missing");
        return NULL;
    }
    const char *json = tinyasr_session_finish((tinyasr_session *) (intptr_t) session);
    if (json == NULL) {
        set_error("recognition session failed to finish");
        return NULL;
    }
    return new_string_utf8(env, json);
}

JNIEXPORT void JNICALL JNI_FN(sessionFree)(JNIEnv *env, jobject thiz, jlong session) {
    (void) env; (void) thiz;
    tinyasr_session_free((tinyasr_session *) (intptr_t) session);
}

JNIEXPORT jlong JNICALL JNI_FN(lidLoad)(
        JNIEnv *env, jobject thiz, jstring lid_path, jstring vad_path) {
    (void) thiz;
    g_last_error[0] = '\0';
    if (lid_path == NULL || vad_path == NULL) {
        set_error("language detection model path missing");
        return 0;
    }
    const char *lid = (*env)->GetStringUTFChars(env, lid_path, NULL);
    if (lid == NULL) return 0;
    const char *vad = (*env)->GetStringUTFChars(env, vad_path, NULL);
    if (vad == NULL) {
        (*env)->ReleaseStringUTFChars(env, lid_path, lid);
        return 0;
    }
    size_t lid_len = 0, vad_len = 0;
    uint8_t *lid_bytes = read_whole_file(lid, &lid_len);
    uint8_t *vad_bytes = read_whole_file(vad, &vad_len);
    TinylidModel *model = NULL;
    if (lid_bytes == NULL) {
        set_error("language detection model file missing");
    } else if (vad_bytes == NULL) {
        set_error("language detection VAD file missing");
    } else {
        model = tinylid_load(lid_bytes, lid_len);
        if (model == NULL) {
            set_error("language detection model is not valid");
        } else if (tinylid_set_vad(model, vad_bytes, vad_len) != 0) {
            set_error("language detection VAD is not valid");
            tinylid_free(model);
            model = NULL;
        } else {
            tinylid_set_threads(model, 1);
        }
    }
    free(lid_bytes);
    free(vad_bytes);
    (*env)->ReleaseStringUTFChars(env, lid_path, lid);
    (*env)->ReleaseStringUTFChars(env, vad_path, vad);
    return (jlong) (intptr_t) model;
}

/* Returns "code:probability", or "" for no speech / no candidate. */
JNIEXPORT jstring JNICALL JNI_FN(lidDetect)(
        JNIEnv *env, jobject thiz, jlong lid, jfloatArray pcm, jstring candidates) {
    (void) thiz;
    if (lid == 0 || pcm == NULL || candidates == NULL) {
        set_error("language detection input missing");
        return new_string_utf8(env, "");
    }
    jsize n = (*env)->GetArrayLength(env, pcm);
    jfloat *samples = (*env)->GetFloatArrayElements(env, pcm, NULL);
    if (samples == NULL) return NULL;
    const char *csv = (*env)->GetStringUTFChars(env, candidates, NULL);
    if (csv == NULL) {
        (*env)->ReleaseFloatArrayElements(env, pcm, samples, JNI_ABORT);
        return NULL;
    }
    char lang[32] = "";
    float probability = 0.0f;
    int32_t ok = tinylid_detect(
            (const TinylidModel *) (intptr_t) lid, samples, (size_t) n,
            csv, lang, sizeof(lang), &probability);
    (*env)->ReleaseFloatArrayElements(env, pcm, samples, JNI_ABORT);
    (*env)->ReleaseStringUTFChars(env, candidates, csv);
    if (ok != 1 || lang[0] == '\0') return new_string_utf8(env, "");
    char encoded[64];
    snprintf(encoded, sizeof(encoded), "%s:%.4f", lang, (double) probability);
    return new_string_utf8(env, encoded);
}

JNIEXPORT void JNICALL JNI_FN(lidFree)(JNIEnv *env, jobject thiz, jlong lid) {
    (void) env; (void) thiz;
    tinylid_free((TinylidModel *) (intptr_t) lid);
}
