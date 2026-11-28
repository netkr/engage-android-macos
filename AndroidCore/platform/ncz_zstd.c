#include <jni.h>
#include <stdint.h>
#include <zstd.h>

#define JNI_ZSTD(method) Java_dev_teton_somniel_extract_NczSource_00024Zstd_##method

static void fail(JNIEnv *env, const char *message) {
    jclass error = (*env)->FindClass(env, "java/io/IOException");
    if (error) (*env)->ThrowNew(env, error, message);
}

JNIEXPORT jlong JNICALL JNI_ZSTD(create)(JNIEnv *env, jclass unused) {
    (void)unused;
    if (ZSTD_versionNumber() != 10507) {
        fail(env, "Unexpected Zstandard decoder version");
        return 0;
    }
    ZSTD_DCtx *ctx = ZSTD_createDCtx();
    if (!ctx) {
        fail(env, "Cannot allocate Zstandard context");
        return 0;
    }
    // Solid NSZ commonly uses the 128 MiB long-distance window.
    size_t result = ZSTD_DCtx_setParameter(ctx, ZSTD_d_windowLogMax, 27);
    if (ZSTD_isError(result)) {
        ZSTD_freeDCtx(ctx);
        fail(env, ZSTD_getErrorName(result));
        return 0;
    }
    return (jlong)(intptr_t)ctx;
}

JNIEXPORT jlong JNICALL JNI_ZSTD(step)(JNIEnv *env, jclass unused, jlong handle,
                                       jobject input, jint offset, jint count, jobject output) {
    (void)unused;
    const char *src = (*env)->GetDirectBufferAddress(env, input);
    void *dst = (*env)->GetDirectBufferAddress(env, output);
    jlong capacity = (*env)->GetDirectBufferCapacity(env, output);
    if (!handle || !src || !dst || offset < 0 || count < 0 || capacity <= 0 || capacity > INT32_MAX ||
        (jlong)offset + count > (*env)->GetDirectBufferCapacity(env, input)) {
        fail(env, "Invalid Zstandard input or output buffer");
        return 0;
    }
    ZSTD_inBuffer in = {src + offset, (size_t)count, 0};
    ZSTD_outBuffer out = {dst, (size_t)capacity, 0};
    size_t result = ZSTD_decompressStream((ZSTD_DCtx *)(intptr_t)handle, &out, &in);
    if (ZSTD_isError(result)) {
        fail(env, ZSTD_getErrorName(result));
        return 0;
    }
    return ((jlong)in.pos << 32) | (result == 0 ? INT64_C(0x80000000) : 0) | (jlong)out.pos;
}

JNIEXPORT void JNICALL JNI_ZSTD(free)(JNIEnv *env, jclass unused, jlong ctx) {
    (void)env;
    (void)unused;
    ZSTD_freeDCtx((ZSTD_DCtx *)(intptr_t)ctx);
}
