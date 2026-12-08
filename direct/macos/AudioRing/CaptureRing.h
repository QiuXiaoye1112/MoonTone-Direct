#ifndef MOONTONE_CAPTURE_RING_H
#define MOONTONE_CAPTURE_RING_H

#include <CoreAudio/AudioHardware.h>
#include <stdbool.h>
#include <stdint.h>

typedef struct CaptureRing CaptureRing;

CaptureRing * _Nullable capture_ring_create(void);
void capture_ring_destroy(CaptureRing * _Nonnull ring);
uint32_t capture_ring_read(CaptureRing * _Nonnull ring, float * _Nonnull destination, uint32_t maxFrames);

OSStatus capture_ring_io_proc(AudioObjectID device, const AudioTimeStamp * _Nonnull now,
                             const AudioBufferList * _Nonnull input, const AudioTimeStamp * _Nonnull inputTime,
                             AudioBufferList * _Nonnull output, const AudioTimeStamp * _Nonnull outputTime,
                             void * _Nullable context);

#endif
