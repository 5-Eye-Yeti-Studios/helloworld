// Lyrics for the Songbook: whisper.cpp (MIT, ggml-org) heard from a sung take, word by word with times.
// Java side: app.foxbox.lyrics.Whisper.
#include <jni.h>
#include <atomic>
#include <string>
#include <thread>
#include "whisper.h"

static std::atomic<bool> g_cancel{false};

struct Progress { JNIEnv* env; jobject cb; jmethodID m; };

extern "C" {

JNIEXPORT jlong JNICALL Java_app_foxbox_lyrics_Whisper_nativeInit(JNIEnv* env, jclass, jstring path) {
    const char* p = env->GetStringUTFChars(path, nullptr);
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    whisper_context* ctx = whisper_init_from_file_with_params(p, cp);
    env->ReleaseStringUTFChars(path, p);
    return reinterpret_cast<jlong>(ctx);
}

JNIEXPORT void JNICALL Java_app_foxbox_lyrics_Whisper_nativeFree(JNIEnv*, jclass, jlong ctx) {
    if (ctx) whisper_free(reinterpret_cast<whisper_context*>(ctx));
}

JNIEXPORT void JNICALL Java_app_foxbox_lyrics_Whisper_nativeCancel(JNIEnv*, jclass) { g_cancel = true; }

static jbyteArray bytes(JNIEnv* env, const std::string& s) {
    jbyteArray a = env->NewByteArray((jsize) s.size());
    env->SetByteArrayRegion(a, 0, (jsize) s.size(), reinterpret_cast<const jbyte*>(s.data()));
    return a;
}

// One word per line, UTF-8: "start_ms<TAB>end_ms<TAB>word". Empty on failure or cancel.
JNIEXPORT jbyteArray JNICALL Java_app_foxbox_lyrics_Whisper_nativeTranscribe(JNIEnv* env, jclass, jlong handle, jfloatArray pcm,
                                                                          jstring lang, jint threads, jobject progress) {
    auto* ctx = reinterpret_cast<whisper_context*>(handle);
    if (!ctx) return bytes(env, "");
    g_cancel = false;
    const char* l = env->GetStringUTFChars(lang, nullptr);
    std::string language(l);
    env->ReleaseStringUTFChars(lang, l);

    whisper_full_params wp = whisper_full_default_params(WHISPER_SAMPLING_BEAM_SEARCH);
    wp.beam_search.beam_size = 3;
    wp.print_progress = false; wp.print_realtime = false; wp.print_timestamps = false; wp.print_special = false;
    wp.translate = false;
    wp.language = language.c_str();
    wp.detect_language = false;
    wp.n_threads = threads > 0 ? threads : 4;
    wp.no_context = true;
    wp.suppress_blank = true;
    // a word per segment, with its own times
    wp.token_timestamps = true;
    wp.max_len = 1;
    wp.split_on_word = true;

    Progress pr{env, progress, nullptr};
    if (progress) {
        jclass c = env->GetObjectClass(progress);
        pr.m = env->GetMethodID(c, "invoke", "(Ljava/lang/Object;)Ljava/lang/Object;");
        wp.progress_callback = [](whisper_context*, whisper_state*, int p, void* u) {
            auto* q = static_cast<Progress*>(u);
            if (!q->m) return;
            jclass ic = q->env->FindClass("java/lang/Integer");
            jmethodID of = q->env->GetStaticMethodID(ic, "valueOf", "(I)Ljava/lang/Integer;");
            jobject boxed = q->env->CallStaticObjectMethod(ic, of, p);
            jobject r = q->env->CallObjectMethod(q->cb, q->m, boxed);
            if (r) q->env->DeleteLocalRef(r);
            q->env->DeleteLocalRef(boxed); q->env->DeleteLocalRef(ic);
        };
        wp.progress_callback_user_data = &pr;
    }
    wp.abort_callback = [](void*) -> bool { return g_cancel.load(); };

    jsize n = env->GetArrayLength(pcm);
    float* data = env->GetFloatArrayElements(pcm, nullptr);
    int rc = whisper_full(ctx, wp, data, n);
    env->ReleaseFloatArrayElements(pcm, data, JNI_ABORT);
    if (rc != 0 || g_cancel) return bytes(env, "");

    std::string out;
    const int segs = whisper_full_n_segments(ctx);
    for (int i = 0; i < segs; i++) {
        const char* t = whisper_full_get_segment_text(ctx, i);
        if (!t) continue;
        std::string w(t);
        // trim
        size_t a = w.find_first_not_of(" \t\n"); size_t b = w.find_last_not_of(" \t\n");
        if (a == std::string::npos) continue;
        w = w.substr(a, b - a + 1);
        if (w.empty() || w[0] == '[' || w[0] == '(') continue;   // [Music], (singing) and the like
        long t0 = (long) whisper_full_get_segment_t0(ctx, i) * 10;
        long t1 = (long) whisper_full_get_segment_t1(ctx, i) * 10;
        out += std::to_string(t0) + "\t" + std::to_string(t1) + "\t" + w + "\n";
    }
    return bytes(env, out);
}

JNIEXPORT jstring JNICALL Java_app_foxbox_lyrics_Whisper_nativeDetect(JNIEnv* env, jclass, jlong handle, jfloatArray pcm, jint threads) {
    auto* ctx = reinterpret_cast<whisper_context*>(handle);
    if (!ctx) return env->NewStringUTF("en");
    jsize n = env->GetArrayLength(pcm);
    float* data = env->GetFloatArrayElements(pcm, nullptr);
    std::string lang = "en";
    if (whisper_pcm_to_mel(ctx, data, n < 16000 * 30 ? n : 16000 * 30, threads > 0 ? threads : 4) == 0) {
        int id = whisper_lang_auto_detect(ctx, 0, threads > 0 ? threads : 4, nullptr);
        if (id >= 0) lang = whisper_lang_str(id);
    }
    env->ReleaseFloatArrayElements(pcm, data, JNI_ABORT);
    return env->NewStringUTF(lang.c_str());
}

}
