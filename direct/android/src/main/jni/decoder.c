#include <jni.h>
#include <stdint.h>

#include <opus.h>

#define JNI_METHOD(name) Java_com_halo_moontone_direct_OpusDecoder_##name

JNIEXPORT jlong JNICALL JNI_METHOD(create)(JNIEnv *env, jobject self) {
    return (jlong)(intptr_t)opus_decoder_create(48000, 2, 0);
}

JNIEXPORT void JNICALL JNI_METHOD(destroy)(JNIEnv *env, jobject self, jlong handle) {
    opus_decoder_destroy((OpusDecoder *)(intptr_t)handle);
}

JNIEXPORT jboolean JNICALL JNI_METHOD(decode)(
    JNIEnv *env, jobject self, jlong handle, jbyteArray packet, jshortArray output
) {
    unsigned char bytes[1160];
    opus_int16 pcm[960];
    jsize length = packet ? (*env)->GetArrayLength(env, packet) : 0;
    if (!handle || length > (jsize)sizeof(bytes) || (*env)->GetArrayLength(env, output) != 960)
        return JNI_FALSE;
    if (packet) {
        (*env)->GetByteArrayRegion(env, packet, 0, length, (jbyte *)bytes);
        if (opus_packet_get_nb_samples(bytes, length, 48000) != 480) return JNI_FALSE;
    }
    if (opus_decode((OpusDecoder *)(intptr_t)handle, packet ? bytes : 0, length, pcm, 480, 0) != 480)
        return JNI_FALSE;
    (*env)->SetShortArrayRegion(env, output, 0, 960, pcm);
    return JNI_TRUE;
}
