#include <jni.h>
#include <pthread.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#include <phonon.h>

#define SPATIAL_SAMPLE_RATE 48000
#define SPATIAL_FRAME_SIZE 240
#define SPATIAL_INTERLEAVED_SIZE (SPATIAL_FRAME_SIZE * 2)

#define JNI_SPATIAL(name) Java_com_halo_moontone_direct_NativeSpatializer_##name

typedef struct {
    IPLBinauralEffect effect;
    IPLfloat32 inL[SPATIAL_FRAME_SIZE];
    IPLfloat32 inR[SPATIAL_FRAME_SIZE];
    IPLfloat32 outL[SPATIAL_FRAME_SIZE];
    IPLfloat32 outR[SPATIAL_FRAME_SIZE];
} SpatializerState;

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static IPLContext g_context = NULL;
static IPLHRTF g_hrtf = NULL;
static int g_ref_count = 0;

static int acquire_shared_engine(void) {
    pthread_mutex_lock(&g_lock);
    if (g_ref_count > 0) {
        g_ref_count++;
        pthread_mutex_unlock(&g_lock);
        return 1;
    }

    IPLContextSettings ctxSettings;
    memset(&ctxSettings, 0, sizeof(ctxSettings));
    ctxSettings.version = STEAMAUDIO_VERSION;
#if defined(__aarch64__) || defined(__arm__)
    ctxSettings.simdLevel = IPL_SIMDLEVEL_NEON;
#else
    ctxSettings.simdLevel = IPL_SIMDLEVEL_AVX2;
#endif

    if (iplContextCreate(&ctxSettings, &g_context) != IPL_STATUS_SUCCESS) {
        g_context = NULL;
        pthread_mutex_unlock(&g_lock);
        return 0;
    }

    IPLAudioSettings audioSettings;
    audioSettings.samplingRate = SPATIAL_SAMPLE_RATE;
    audioSettings.frameSize = SPATIAL_FRAME_SIZE;

    IPLHRTFSettings hrtfSettings;
    memset(&hrtfSettings, 0, sizeof(hrtfSettings));
    hrtfSettings.type = IPL_HRTFTYPE_DEFAULT;
    hrtfSettings.volume = 1.0f;
    hrtfSettings.normType = IPL_HRTFNORMTYPE_RMS;

    if (iplHRTFCreate(g_context, &audioSettings, &hrtfSettings, &g_hrtf) != IPL_STATUS_SUCCESS) {
        iplContextRelease(&g_context);
        g_context = NULL;
        g_hrtf = NULL;
        pthread_mutex_unlock(&g_lock);
        return 0;
    }

    g_ref_count = 1;
    pthread_mutex_unlock(&g_lock);
    return 1;
}

static void release_shared_engine(void) {
    pthread_mutex_lock(&g_lock);
    if (g_ref_count > 0) {
        g_ref_count--;
        if (g_ref_count == 0) {
            if (g_hrtf) {
                iplHRTFRelease(&g_hrtf);
                g_hrtf = NULL;
            }
            if (g_context) {
                iplContextRelease(&g_context);
                g_context = NULL;
            }
        }
    }
    pthread_mutex_unlock(&g_lock);
}

JNIEXPORT jlong JNICALL JNI_SPATIAL(create)(JNIEnv *env, jobject self) {
    (void)env;
    (void)self;
    if (!acquire_shared_engine()) {
        return 0;
    }

    SpatializerState *state = (SpatializerState *)calloc(1, sizeof(SpatializerState));
    if (!state) {
        release_shared_engine();
        return 0;
    }

    IPLAudioSettings audioSettings;
    audioSettings.samplingRate = SPATIAL_SAMPLE_RATE;
    audioSettings.frameSize = SPATIAL_FRAME_SIZE;

    IPLBinauralEffectSettings effectSettings;
    effectSettings.hrtf = g_hrtf;

    if (iplBinauralEffectCreate(g_context, &audioSettings, &effectSettings, &state->effect) != IPL_STATUS_SUCCESS) {
        free(state);
        release_shared_engine();
        return 0;
    }

    return (jlong)(intptr_t)state;
}

JNIEXPORT jboolean JNICALL JNI_SPATIAL(process)(
    JNIEnv *env,
    jobject self,
    jlong handle,
    jshortArray input,
    jfloatArray output,
    jfloat dirX,
    jfloat dirY,
    jfloat dirZ,
    jfloat spatialBlend,
    jfloat gain
) {
    (void)self;
    SpatializerState *state = (SpatializerState *)(intptr_t)handle;
    if (!state || !g_hrtf) {
        return JNI_FALSE;
    }
    if ((*env)->GetArrayLength(env, input) != SPATIAL_INTERLEAVED_SIZE ||
        (*env)->GetArrayLength(env, output) != SPATIAL_INTERLEAVED_SIZE) {
        return JNI_FALSE;
    }

    jshort pcm[SPATIAL_INTERLEAVED_SIZE];
    (*env)->GetShortArrayRegion(env, input, 0, SPATIAL_INTERLEAVED_SIZE, pcm);

    const float invScale = 1.0f / 32768.0f;
    for (int i = 0; i < SPATIAL_FRAME_SIZE; i++) {
        state->inL[i] = (float)pcm[i * 2] * invScale;
        state->inR[i] = (float)pcm[i * 2 + 1] * invScale;
    }

    IPLfloat32 *inChannels[2] = { state->inL, state->inR };
    IPLAudioBuffer inBuf;
    inBuf.numChannels = 2;
    inBuf.numSamples = SPATIAL_FRAME_SIZE;
    inBuf.data = inChannels;

    IPLfloat32 *outChannels[2] = { state->outL, state->outR };
    IPLAudioBuffer outBuf;
    outBuf.numChannels = 2;
    outBuf.numSamples = SPATIAL_FRAME_SIZE;
    outBuf.data = outChannels;

    IPLBinauralEffectParams params;
    params.direction.x = dirX;
    params.direction.y = dirY;
    params.direction.z = dirZ;
    params.interpolation = IPL_HRTFINTERPOLATION_BILINEAR;
    params.spatialBlend = spatialBlend;
    params.hrtf = g_hrtf;
    params.peakDelays = NULL;

    iplBinauralEffectApply(state->effect, &params, &inBuf, &outBuf);

    jfloat interleaved[SPATIAL_INTERLEAVED_SIZE];
    const float outScale = gain * 32768.0f;
    for (int i = 0; i < SPATIAL_FRAME_SIZE; i++) {
        interleaved[i * 2] = state->outL[i] * outScale;
        interleaved[i * 2 + 1] = state->outR[i] * outScale;
    }

    (*env)->SetFloatArrayRegion(env, output, 0, SPATIAL_INTERLEAVED_SIZE, interleaved);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL JNI_SPATIAL(reset)(JNIEnv *env, jobject self, jlong handle) {
    (void)env;
    (void)self;
    SpatializerState *state = (SpatializerState *)(intptr_t)handle;
    if (state && state->effect) {
        iplBinauralEffectReset(state->effect);
    }
}

JNIEXPORT void JNICALL JNI_SPATIAL(destroy)(JNIEnv *env, jobject self, jlong handle) {
    (void)env;
    (void)self;
    SpatializerState *state = (SpatializerState *)(intptr_t)handle;
    if (!state) {
        return;
    }
    if (state->effect) {
        iplBinauralEffectRelease(&state->effect);
    }
    free(state);
    release_shared_engine();
}
