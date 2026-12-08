"""Measure digital PCM around the receive engine. This excludes speakers and Android AudioTrack."""
import argparse
from pathlib import Path

import numpy as np
from scipy.signal import correlate

RATE = 48_000
BLOCK = RATE // 200


def measure(input_pcm, path):
    pcm = np.fromfile(path, dtype="<f4").reshape(-1, 2)
    if len(pcm) != len(input_pcm):
        raise ValueError(f"Unexpected length for {path}: {len(pcm)}")
    blocks = pcm[RATE:-RATE].reshape(-1, BLOCK, 2)
    rms = np.sqrt(np.mean(blocks[:, :, 0] ** 2, axis=1))
    silent_blocks = rms < 0.002
    ranges = np.flatnonzero(np.diff(np.r_[False, silent_blocks, False]))
    runs = ranges[1::2] - ranges[::2]

    delays = []
    for second in np.arange(1.0, 14.51, 0.5):
        at = round(second * RATE)
        marker = input_pcm[at:at + RATE // 100, 1]
        search = pcm[at:at + round(0.75 * RATE), 1]
        peaks = correlate(search, marker, mode="valid")
        offset = int(np.argmax(peaks))
        candidate = search[offset:offset + len(marker)]
        power = np.linalg.norm(marker) * np.linalg.norm(candidate)
        if power > 0 and peaks[offset] / power >= 0.45 and np.linalg.norm(candidate) > 0.15:
            delays.append(offset * 1000 / RATE)
    return {
        "silent_ms": int(silent_blocks.sum() * 5),
        "longest_silence_ms": int(max(runs, default=0) * 5),
        "silence_events": len(runs),
        "detected_markers": f"{len(delays)}/28",
        "median_delay_ms": round(float(np.median(delays)), 1) if delays else None,
        "p95_delay_ms": round(float(np.percentile(delays, 95)), 1) if delays else None,
    }


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("input_pcm", type=Path)
    parser.add_argument("output_pcm", nargs="+", type=Path)
    args = parser.parse_args()
    original = np.fromfile(args.input_pcm, dtype="<f4").reshape(-1, 2)
    for path in args.output_pcm:
        print(path.stem, measure(original, path))
