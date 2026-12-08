package com.halo.moontone.direct

internal const val MAX_VOLUME_PERCENT = 200

internal data class VolumeState(val percent: Int, val acknowledged: Long)
internal data class VolumeRequest(val id: Long, val percent: Int)

internal class SourceVolume {
    @Volatile private var localGain = 1f
    @Volatile private var boostGain = 1f
    @Volatile var synchronized = false
        private set
    private var remotePercent = 100
    private var boostPercent = 100
    private var lastState = -1L
    private var nextRequest = 1L
    private var pending: VolumeRequest? = null

    val mixGain: Float get() = if (synchronized) boostGain else localGain

    @Synchronized fun percent(): Int {
        if (!synchronized) return remotePercent
        val base = pending?.percent ?: remotePercent
        return if (base >= 100) boostPercent else base
    }

    @Synchronized fun setPercent(percent: Int) {
        val value = percent.coerceIn(0, MAX_VOLUME_PERCENT)
        if (synchronized) {
            val remoteTarget = value.coerceAtMost(100)
            boostPercent = value.coerceAtLeast(100)
            boostGain = boostPercent / 100f
            pending = VolumeRequest(nextRequest++, remoteTarget)
        } else {
            remotePercent = value
            localGain = value / 100f
        }
    }

    @Synchronized fun accept(sequence: Long, state: VolumeState): VolumeRequest? {
        if (sequence <= lastState) return null
        lastState = sequence
        remotePercent = state.percent
        synchronized = true
        if (pending?.let { it.id <= state.acknowledged } == true) pending = null
        if (pending == null && state.percent < 100 && boostPercent > 100) {
            boostPercent = 100
            boostGain = 1f
        }
        return pending
    }
}
