package com.halo.moontone.direct

import kotlin.math.sqrt

/**
 * Broadcast-style slow RMS loudness leveler for each mixed stream.
 * Brings quieter and louder devices to a consistent perceived loudness without audible pumping,
 * while ignoring near-silence so background noise is never boosted.
 */
internal class LoudnessLeveler {
    private var smoothedRms = TARGET_RMS
    private var currentGain = 1f

    fun gainFor(pcm: ShortArray): Float {
        var sumSq = 0.0
        for (sample in pcm) {
            val v = sample / 32768.0
            sumSq += v * v
        }
        val rms = sqrt(sumSq / pcm.size).toFloat()
        if (rms >= SILENCE_THRESHOLD) {
            // 5 ms blocks: attack ~0.5 s (alpha 0.01), release ~1.8 s (alpha 0.0028)
            val rmsAlpha = if (rms > smoothedRms) 0.012f else 0.0035f
            smoothedRms += (rms - smoothedRms) * rmsAlpha
            val desired = (TARGET_RMS / smoothedRms.coerceAtLeast(SILENCE_THRESHOLD))
                .coerceIn(MIN_GAIN, MAX_GAIN)
            val gainAlpha = if (desired < currentGain) 0.020f else 0.0045f
            currentGain += (desired - currentGain) * gainAlpha
        }
        return currentGain
    }

    fun reset() {
        smoothedRms = TARGET_RMS
        currentGain = 1f
    }

    companion object {
        // -16 dBFS target RMS (comfortable reference loudness across music, video, and games)
        private const val TARGET_RMS = 0.16f
        // -48 dBFS gate so quiet noise floors are untouched
        private const val SILENCE_THRESHOLD = 0.004f
        // -6 dB .. +8 dB gentle makeup range
        private const val MIN_GAIN = 0.50f
        private const val MAX_GAIN = 2.50f
    }
}
