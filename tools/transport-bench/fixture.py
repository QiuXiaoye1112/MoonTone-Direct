"""Create raw stereo PCM and matching encrypted-transport-independent Opus fixtures."""
import argparse
import ctypes as c
from pathlib import Path
import struct

import numpy as np

RATE = 48_000
DURATION_MS = 16_000
FRAME = 480


def due(now, profile):
    jitter = 17 if profile == "stress" and now % 30 == 0 else 5
    for start in (5000, 10500):
        if profile in ("hold", "stress") and start <= now < start + 240:
            return start + 240 + jitter
    return now + jitter


def create(directory, library):
    directory.mkdir(parents=True, exist_ok=True)
    timeline = np.arange(RATE * DURATION_MS // 1000) / RATE
    pcm = np.zeros((len(timeline), 2), dtype=np.float32)
    pcm[:, 0] = 0.16 * np.sin(2 * np.pi * 733 * timeline)
    click_size = RATE // 100
    window = np.hanning(click_size)
    click_time = timeline[:click_size]
    for index, sample in enumerate(range(RATE // 2, len(pcm) - RATE // 2, RATE // 2)):
        frequency = 1200 + 180 * index
        phase = 2 * np.pi * (frequency * click_time + 45000 * click_time ** 2)
        pcm[sample:sample + click_size, 1] = 0.5 * window * np.sin(phase)
    pcm.tofile(directory / "input.f32")

    opus = c.CDLL(library)
    opus.opus_encoder_create.argtypes = (c.c_int, c.c_int, c.c_int, c.c_void_p)
    opus.opus_encoder_create.restype = c.c_void_p
    opus.opus_encoder_ctl.argtypes = (c.c_void_p, c.c_int)
    opus.opus_encoder_ctl.restype = c.c_int
    opus.opus_encode_float.argtypes = (c.c_void_p, c.POINTER(c.c_float), c.c_int,
                                       c.POINTER(c.c_ubyte), c.c_int)
    opus.opus_encoder_destroy.argtypes = (c.c_void_p,)
    encoder = opus.opus_encoder_create(RATE, 2, 2049, None)
    if not encoder or opus.opus_encoder_ctl(encoder, 4002, c.c_int(96_000)) != 0:
        raise RuntimeError("Could not initialize the Opus encoder")
    storage = (c.c_ubyte * 1160)()
    try:
        payloads = []
        for start in range(0, len(pcm), FRAME):
            block = pcm[start:start + FRAME].ctypes.data_as(c.POINTER(c.c_float))
            length = opus.opus_encode_float(encoder, block, FRAME, storage, len(storage))
            if length <= 0:
                raise RuntimeError(f"Opus encoding failed ({length})")
            payloads.append(bytes(storage[:length]))
    finally:
        opus.opus_encoder_destroy(encoder)

    for name in ("clean", "loss", "hold", "stress"):
        events = sorted((due(seq * 10, name), seq, data)
                        for seq, data in enumerate(payloads)
                        if not (name in ("loss", "stress") and seq % 53 == 15))
        with (directory / f"{name}.trace").open("wb") as stream:
            stream.write(struct.pack(">I", len(events)))
            for arrival, seq, data in events:
                stream.write(struct.pack(">III", arrival, seq, len(data)))
                stream.write(data)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("directory", type=Path)
    parser.add_argument("opus_library")
    args = parser.parse_args()
    create(args.directory, args.opus_library)
