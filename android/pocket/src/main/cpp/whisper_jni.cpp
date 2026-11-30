// The bridge between 5IY Pocket and whisper.cpp: load a model, and hear a take's words with their times.
#include <jni.h>
#include <string>
#include <cstdio>
#include "whisper.h"

#ifdef __ANDROID__
#include <android/log.h>
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "PocketWhisper", __VA_ARGS__)
#else
#define LOGE(...) fprintf(stderr, __VA_ARGS__)
#endif

extern "C" JNIEXPORT jlong JNICALL
Java_app_foxbox_pocket_art_LocalWhisper_nativeInit(JNIEnv *env, jclass, jstring path) {
    const char *p = env->GetStringUTFChars(path, nullptr);
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    whisper_context *ctx = whisper_init_from_file_with_params(p, cp);
    env->ReleaseStringUTFChars(path, p);
    if (!ctx) LOGE("could not load the speech model");
    return reinterpret_cast<jlong>(ctx);
}

/** Whether the model only knows English (an .en model). */
extern "C" JNIEXPORT jboolean JNICALL
Java_app_foxbox_pocket_art_LocalWhisper_nativeEnglishOnly(JNIEnv *, jclass, jlong handle) {
    auto *ctx = reinterpret_cast<whisper_context *>(handle);
    return ctx && !whisper_is_multilingual(ctx) ? JNI_TRUE : JNI_FALSE;
}

/**
 * The words heard in 16 kHz mono audio, one a line: "start<TAB>end<TAB>word", times in hundredths of a
 * second. `language` is a code ("en") or "auto".
 */
extern "C" JNIEXPORT jstring JNICALL
Java_app_foxbox_pocket_art_LocalWhisper_nativeWords(JNIEnv *env, jclass, jlong handle, jfloatArray audio, jstring language, jint threads) {
    auto *ctx = reinterpret_cast<whisper_context *>(handle);
    if (!ctx) return env->NewStringUTF("");
    jsize n = env->GetArrayLength(audio);
    jfloat *samples = env->GetFloatArrayElements(audio, nullptr);
    const char *lang = env->GetStringUTFChars(language, nullptr);

    whisper_full_params wp = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    wp.n_threads = threads;
    wp.language = lang;
    wp.translate = false;
    wp.no_context = true;
    wp.print_progress = false;
    wp.print_realtime = false;
    wp.print_special = false;
    wp.print_timestamps = false;
    wp.suppress_blank = true;
    // a segment for every word, with its time
    wp.token_timestamps = true;
    wp.max_len = 1;
    wp.split_on_word = true;

    std::string out;
    if (whisper_full(ctx, wp, samples, n) == 0) {
        int segs = whisper_full_n_segments(ctx);
        char line[64];
        for (int i = 0; i < segs; i++) {
            const char *t = whisper_full_get_segment_text(ctx, i);
            if (!t || !*t) continue;
            snprintf(line, sizeof line, "%lld\t%lld\t", (long long) whisper_full_get_segment_t0(ctx, i), (long long) whisper_full_get_segment_t1(ctx, i));
            out += line; out += t; out += '\n';
        }
    } else {
        LOGE("transcription failed");
    }
    env->ReleaseStringUTFChars(language, lang);
    env->ReleaseFloatArrayElements(audio, samples, JNI_ABORT);
    return env->NewStringUTF(out.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_app_foxbox_pocket_art_LocalWhisper_nativeFree(JNIEnv *, jclass, jlong handle) {
    if (handle) whisper_free(reinterpret_cast<whisper_context *>(handle));
}
