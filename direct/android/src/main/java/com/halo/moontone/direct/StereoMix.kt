package com.halo.moontone.direct

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.tanh

internal object StereoMix {
    private const val KNEE = 0.85f
    private const val HEADROOM = 1f - KNEE

    /**
     * Mixes interleaved 16-bit stereo PCM into [sum] with gain and stereo-folding pan (-1 = full left, 1 = full right).
     * At center (0), left and right pass through untouched. Hard left/right folds both channels into that ear so
     * opposite-channel instruments are never lost.
     */
    fun add(sum: FloatArray, pcm: ShortArray, gain: Float, pan: Float) {
        val clampedPan = pan.coerceIn(-1f, 1f)
        if (clampedPan == 0f) {
            for (i in sum.indices) sum[i] += pcm[i] * gain
            return
        }
        val ll: Float
        val lr: Float
        val rl: Float
        val rr: Float
        if (clampedPan < 0f) {
            val p = -clampedPan
            ll = (1f - 0.5f * p) * gain
            lr = (0.5f * p) * gain
            rl = 0f
            rr = (1f - p) * gain
        } else {
            val p = clampedPan
            ll = (1f - p) * gain
            lr = 0f
            rl = (0.5f * p) * gain
            rr = (1f - 0.5f * p) * gain
        }
        var i = 0
        while (i + 1 < sum.size) {
            val left = pcm[i].toFloat()
            val right = pcm[i + 1].toFloat()
            sum[i] += left * ll + right * lr
            sum[i + 1] += left * rl + right * rr
            i += 2
        }
    }

    /**
     * Converts mixed float samples to 16-bit PCM while preserving full single-source loudness.
     * Samples up to 85% full scale pass through transparently; peaks above that are smoothly soft-limited.
     */
    fun finish(sum: FloatArray, out: ShortArray) {
        for (i in out.indices) {
            val normalized = sum[i] / 32768f
            val magnitude = abs(normalized)
            val limited = if (magnitude <= KNEE) {
                normalized
            } else {
                val compressed = KNEE + HEADROOM * tanh(((magnitude - KNEE) / HEADROOM).toDouble()).toFloat()
                if (normalized >= 0f) compressed else -compressed
            }
            out[i] = (limited * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
        }
    }
}
