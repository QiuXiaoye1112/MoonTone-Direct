package com.halo.moontone.direct

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * 2D listener-relative sound position inside the unit circle.
 * x: -1 (left) .. +1 (right)
 * y: +1 (front) .. -1 (back)
 */
internal data class SpatialPosition(val x: Float = 0f, val y: Float = 0f) {
    val radius: Float = hypot(x.toDouble(), y.toDouble()).toFloat()
    val isCentered: Boolean = radius < BYPASS_RADIUS

    data class BinauralParams(
        val dirX: Float,
        val dirY: Float,
        val dirZ: Float,
        val spatialBlend: Float,
        val distanceGain: Float
    )

    /**
     * Converts this pad position into Steam Audio right-handed coordinates (+X right, +Y up, -Z front).
     * Returns null when centered so audio bypasses HRTF completely for pure stereo fidelity.
     */
    fun toBinauralParams(): BinauralParams? {
        if (isCentered) return null
        val r = radius.coerceAtMost(1f)
        val invR = 1f / r
        val dirX = x * invR
        val dirZ = -y * invR
        val blendT = ((r - BYPASS_RADIUS) / (FULL_BLEND_RADIUS - BYPASS_RADIUS)).coerceIn(0f, 1f)
        val spatialBlend = MIN_SPATIAL_BLEND + (1f - MIN_SPATIAL_BLEND) * blendT
        val distT = ((r - ATTENUATION_START_RADIUS) / (1f - ATTENUATION_START_RADIUS)).coerceIn(0f, 1f)
        val distanceGain = 1f - (1f - FAR_DISTANCE_GAIN) * distT
        return BinauralParams(
            dirX = dirX,
            dirY = 0f,
            dirZ = dirZ,
            spatialBlend = spatialBlend,
            distanceGain = distanceGain
        )
    }

    fun directionLabel(): String {
        if (isCentered) return "居中"
        val deg = atan2(y.toDouble(), x.toDouble()) * 180.0 / PI
        return when {
            deg >= 67.5 && deg < 112.5 -> "正前"
            deg >= 22.5 && deg < 67.5 -> "右前"
            deg >= -22.5 && deg < 22.5 -> "正右"
            deg >= -67.5 && deg < -22.5 -> "右后"
            deg >= -112.5 && deg < -67.5 -> "正后"
            deg >= -157.5 && deg < -112.5 -> "左后"
            deg >= 112.5 && deg < 157.5 -> "左前"
            else -> "正左"
        }
    }

    companion object {
        val CENTER = SpatialPosition(0f, 0f)
        const val BYPASS_RADIUS = 0.08f
        private const val FULL_BLEND_RADIUS = 0.25f
        private const val MIN_SPATIAL_BLEND = 0.45f
        private const val ATTENUATION_START_RADIUS = 0.40f
        private const val FAR_DISTANCE_GAIN = 0.58f

        fun clamped(x: Float, y: Float, snapToCenter: Boolean = false): SpatialPosition {
            if (!x.isFinite() || !y.isFinite()) return CENTER
            val r = hypot(x.toDouble(), y.toDouble()).toFloat()
            if (snapToCenter && r < BYPASS_RADIUS) return CENTER
            return if (r <= 1f) SpatialPosition(x, y) else SpatialPosition(x / r, y / r)
        }
    }
}
