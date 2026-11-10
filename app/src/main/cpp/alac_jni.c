/*
 * ProjectAIR - JNI entry points for com.projectair.tv.media.AlacNative.
 *
 * A handle is one ALAC decoder (alac_wrapper.h). Each handle is used by one
 * thread at a time, the audio player's.
 */

#include <stdint.h>

#include <jni.h>

#include "alac_wrapper.h"

static alac_wrapper_t *
from_handle(jlong handle)
{
    return (alac_wrapper_t *) (intptr_t) handle;
}

JNIEXPORT jlong JNICALL
Java_com_projectair_tv_media_AlacNative_nativeCreate(JNIEnv *env, jobject thiz, jbyteArray cookie)
{
    (void) thiz;
    if (!cookie) return 0;
    jsize len = (*env)->GetArrayLength(env, cookie);
    jbyte *bytes = (*env)->GetByteArrayElements(env, cookie, NULL);
    if (!bytes) return 0;
    alac_wrapper_t *decoder = alac_wrapper_create((const uint8_t *) bytes, (uint32_t) len);
    (*env)->ReleaseByteArrayElements(env, cookie, bytes, JNI_ABORT);
    return (jlong) (intptr_t) decoder;
}

JNIEXPORT jint JNICALL
Java_com_projectair_tv_media_AlacNative_nativeFrameBytes(JNIEnv *env, jobject thiz, jlong handle)
{
    (void) env; (void) thiz;
    alac_wrapper_t *decoder = from_handle(handle);
    return (jint) (alac_wrapper_frame_length(decoder) * alac_wrapper_channels(decoder) * 2);
}

JNIEXPORT jint JNICALL
Java_com_projectair_tv_media_AlacNative_nativeDecode(JNIEnv *env, jobject thiz, jlong handle,
                                                     jbyteArray input, jint input_len, jbyteArray output)
{
    (void) thiz;
    alac_wrapper_t *decoder = from_handle(handle);
    if (!decoder || !input || !output || input_len <= 0) return -1;
    if (input_len > (*env)->GetArrayLength(env, input)) return -1;
    jsize output_len = (*env)->GetArrayLength(env, output);
    /* decoding a frame takes well under a millisecond, short enough to hold the arrays */
    jbyte *in = (*env)->GetPrimitiveArrayCritical(env, input, NULL);
    if (!in) return -1;
    jbyte *out = (*env)->GetPrimitiveArrayCritical(env, output, NULL);
    if (!out) {
        (*env)->ReleasePrimitiveArrayCritical(env, input, in, JNI_ABORT);
        return -1;
    }
    int written = alac_wrapper_decode(decoder, (const uint8_t *) in, (uint32_t) input_len,
                                      (uint8_t *) out, (uint32_t) output_len);
    (*env)->ReleasePrimitiveArrayCritical(env, output, out, 0);
    (*env)->ReleasePrimitiveArrayCritical(env, input, in, JNI_ABORT);
    return (jint) written;
}

JNIEXPORT void JNICALL
Java_com_projectair_tv_media_AlacNative_nativeDestroy(JNIEnv *env, jobject thiz, jlong handle)
{
    (void) env; (void) thiz;
    alac_wrapper_destroy(from_handle(handle));
}
