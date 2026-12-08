package com.halo.moontone.direct

import kotlin.math.abs
import kotlin.math.ceil

internal const val OPUS_FRAME_MS = 10
internal const val STABLE_BUFFER_MS = 480
internal const val MAX_BUFFER_FLOOR_MS = 600

/** A gap followed by closely spaced packets is a delivery stall, rather than a silent sender. */
internal class ArrivalBufferTarget {
    var milliseconds = 40
        private set
    private var variation = 0.0
    private var possibleStall = 0L
    private var protection = 0
    private var relaxAt = 0L

    fun observe(sequenceGap: Long, arrivalGap: Long, now: Long) {
        val expected = sequenceGap * OPUS_FRAME_MS
        val difference = arrivalGap - expected
        if (sequenceGap in 1..11 && arrivalGap in 0..650) {
            variation += (abs(difference).coerceAtMost(40L) - variation) / 16
            if (possibleStall > 0 && difference <= -5 && sequenceGap == 1L) {
                val required = (((possibleStall + 49) / OPUS_FRAME_MS) * OPUS_FRAME_MS)
                    .coerceAtMost(550L).toInt()
                protection = maxOf(protection, required)
                relaxAt = now + 12_000
            }
            possibleStall = if (sequenceGap == 1L && difference >= 40) difference else 0
        } else {
            possibleStall = 0
        }

        if (protection != 0 && now >= relaxAt) {
            val steps = ((now - relaxAt) / 3_000 + 1).coerceAtMost(55).toInt()
            protection = (protection - steps * OPUS_FRAME_MS).coerceAtLeast(0)
            relaxAt = now + 3_000
        }
        val normal = (30 + ceil(variation * 4 / OPUS_FRAME_MS).toInt() * OPUS_FRAME_MS).coerceIn(30, 120)
        milliseconds = maxOf(normal, protection)
    }
}
