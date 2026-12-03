/* The JNI side of the amp runner: the runner itself is in nam_core.h. */
#include <jni.h>
#include "nam_core.h"

/* ------------------------------------------------------------------ JNI: app.foxbox.audio.NativeNam */

JNIEXPORT jlong JNICALL Java_app_foxbox_audio_NativeNam_nLoad(JNIEnv *env, jclass cls, jintArray cfg, jfloatArray w) {
    const int nc = (*env)->GetArrayLength(env, cfg), nw = (*env)->GetArrayLength(env, w);
    jint *c = (*env)->GetIntArrayElements(env, cfg, NULL);
    jfloat *f = (*env)->GetFloatArrayElements(env, w, NULL);
    Nam *m = nam_load((const int *)c, nc, f, nw);
    (*env)->ReleaseFloatArrayElements(env, w, f, JNI_ABORT);
    (*env)->ReleaseIntArrayElements(env, cfg, c, JNI_ABORT);
    return (jlong)(intptr_t)m;
}

JNIEXPORT void JNICALL Java_app_foxbox_audio_NativeNam_nProcess(JNIEnv *env, jclass cls, jlong h, jfloatArray buf, jint n) {
    Nam *m = (Nam *)(intptr_t)h; if (!m) return;
    jfloat *b = (*env)->GetPrimitiveArrayCritical(env, buf, NULL);
    nam_process(m, b, n);
    (*env)->ReleasePrimitiveArrayCritical(env, buf, b, 0);
}

JNIEXPORT void JNICALL Java_app_foxbox_audio_NativeNam_nReset(JNIEnv *env, jclass cls, jlong h) { if (h) nam_reset((Nam *)(intptr_t)h); }
JNIEXPORT void JNICALL Java_app_foxbox_audio_NativeNam_nFree(JNIEnv *env, jclass cls, jlong h) { nam_free((Nam *)(intptr_t)h); }

JNIEXPORT jlong JNICALL Java_app_foxbox_audio_NativeNam_nIrLoad(JNIEnv *env, jclass cls, jfloatArray ir) {
    const int n = (*env)->GetArrayLength(env, ir);
    jfloat *f = (*env)->GetFloatArrayElements(env, ir, NULL);
    Ir *r = ir_load(f, n);
    (*env)->ReleaseFloatArrayElements(env, ir, f, JNI_ABORT);
    return (jlong)(intptr_t)r;
}

JNIEXPORT void JNICALL Java_app_foxbox_audio_NativeNam_nIrProcess(JNIEnv *env, jclass cls, jlong h, jfloatArray buf, jint n) {
    Ir *r = (Ir *)(intptr_t)h; if (!r) return;
    jfloat *b = (*env)->GetPrimitiveArrayCritical(env, buf, NULL);
    ir_process(r, b, n);
    (*env)->ReleasePrimitiveArrayCritical(env, buf, b, 0);
}

JNIEXPORT void JNICALL Java_app_foxbox_audio_NativeNam_nIrFree(JNIEnv *env, jclass cls, jlong h) { ir_free((Ir *)(intptr_t)h); }

#ifdef NAM_TEST
/* Offline check against the reference: nam_test cfg.bin weights.bin in.f32 out.f32 */
#include <stdio.h>
static void *slurp(const char *p, long *len) { FILE *f = fopen(p, "rb"); fseek(f, 0, SEEK_END); *len = ftell(f); fseek(f, 0, SEEK_SET); void *b = malloc(*len); fread(b, 1, *len, f); fclose(f); return b; }
int main(int argc, char **argv) {
    long lc, lw, li; int *cfg = slurp(argv[1], &lc); float *w = slurp(argv[2], &lw); float *in = slurp(argv[3], &li);
    Nam *m = nam_load(cfg, (int)(lc / 4), w, (int)(lw / 4));
    if (!m) { fprintf(stderr, "load failed\n"); return 1; }

    for (long i = 0; i < li / 4; i += 64) nam_process(m, in + i, (int)((li / 4 - i) < 64 ? (li / 4 - i) : 64));
    FILE *o = fopen(argv[4], "wb"); fwrite(in, 1, li, o); fclose(o);
    return 0;
}
#endif
