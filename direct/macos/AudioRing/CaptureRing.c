#include "CaptureRing.h"

#include <stdatomic.h>
#include <stdlib.h>
#include <string.h>

enum { capacity = 8192, channels = 2 };
_Static_assert(ATOMIC_LLONG_LOCK_FREE == 2, "Audio I/O requires lock-free counters");

struct CaptureRing {
    _Atomic unsigned long long readAt;
    _Atomic unsigned long long writeAt;
    float data[capacity * channels];
};

CaptureRing *capture_ring_create(void)
{
    CaptureRing *ring = malloc(sizeof(*ring));
    if (ring) {
        atomic_init(&ring->readAt, 0);
        atomic_init(&ring->writeAt, 0);
    }
    return ring;
}

void capture_ring_destroy(CaptureRing *ring)
{
    free(ring);
}

static uint32_t minimum(uint32_t first, uint32_t second)
{
    return first < second ? first : second;
}

// Core Audio is the only writer. The encoder is the only reader.
OSStatus capture_ring_io_proc(AudioObjectID device, const AudioTimeStamp *now,
                             const AudioBufferList *input, const AudioTimeStamp *inputTime,
                             AudioBufferList *output, const AudioTimeStamp *outputTime, void *context)
{
    CaptureRing *ring = context;
    if (!ring || input->mNumberBuffers == 0) return noErr;

    const AudioBuffer *first = &input->mBuffers[0];
    const bool interleaved = input->mNumberBuffers == 1 && first->mNumberChannels == channels;
    const AudioBuffer *second = input->mNumberBuffers == 2 ? &input->mBuffers[1] : NULL;
    if (!first->mData || (!interleaved && (!second || !second->mData ||
        first->mNumberChannels != 1 || second->mNumberChannels != 1))) return noErr;

    uint32_t frames = first->mDataByteSize / (sizeof(float) * (interleaved ? channels : 1));
    if (!interleaved) frames = minimum(frames, second->mDataByteSize / sizeof(float));
    const unsigned long long writeAt = atomic_load_explicit(&ring->writeAt, memory_order_relaxed);
    const unsigned long long readAt = atomic_load_explicit(&ring->readAt, memory_order_acquire);
    frames = minimum(frames, capacity - (uint32_t)(writeAt - readAt));
    if (!frames) return noErr;

    const uint32_t start = writeAt % capacity;
    if (interleaved) {
        const uint32_t firstRun = minimum(frames, capacity - start);
        const float *samples = first->mData;
        memcpy(&ring->data[start * channels], samples, firstRun * channels * sizeof(float));
        memcpy(ring->data, &samples[firstRun * channels], (frames - firstRun) * channels * sizeof(float));
    } else {
        const float *left = first->mData;
        const float *right = second->mData;
        for (uint32_t i = 0; i < frames; ++i) {
            const uint32_t offset = ((start + i) % capacity) * channels;
            ring->data[offset] = left[i];
            ring->data[offset + 1] = right[i];
        }
    }
    atomic_store_explicit(&ring->writeAt, writeAt + frames, memory_order_release);
    return noErr;
}

uint32_t capture_ring_read(CaptureRing *ring, float *destination, uint32_t maxFrames)
{
    const unsigned long long readAt = atomic_load_explicit(&ring->readAt, memory_order_relaxed);
    const unsigned long long writeAt = atomic_load_explicit(&ring->writeAt, memory_order_acquire);
    const uint32_t ready = (uint32_t)(writeAt - readAt);
    const uint32_t frames = minimum(maxFrames, ready);
    if (!frames) return 0;

    const uint32_t start = readAt % capacity;
    const uint32_t firstRun = minimum(frames, capacity - start);
    memcpy(destination, &ring->data[start * channels], firstRun * channels * sizeof(float));
    memcpy(&destination[firstRun * channels], ring->data, (frames - firstRun) * channels * sizeof(float));
    atomic_store_explicit(&ring->readAt, readAt + frames, memory_order_release);
    return frames;
}
