package com.halo.moontone.direct

import android.os.SystemClock
import com.halo.moontone.multi.StereoDriftBuffer
import java.net.InetSocketAddress
import java.util.TreeMap
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt

internal class OpusDecoder : AutoCloseable {
    private val handle = create().also { check(it != 0L) { "Could not create Opus decoder" } }
    private external fun create(): Long
    private external fun decode(handle: Long, packet: ByteArray?, output: ShortArray): Boolean
    private external fun destroy(handle: Long)
    fun decode(packet: ByteArray?, output: ShortArray) = decode(handle, packet, output)
    override fun close() = destroy(handle)

    companion object {
        init { System.loadLibrary("direct-decoder") }
    }
}

internal class Stream(
    val address: String,
    val key: SecretKeySpec,
    initialFloor: Long,
    var controlFloor: Long,
    initialBufferFloorMs: Int,
    val endpoint: InetSocketAddress? = null
) : AutoCloseable {
    private val decoder = OpusDecoder()
    private val spatializer = NativeSpatializer()
    private val leveler = LoudnessLeveler()
    private val decoded = ShortArray(960)
    private val pending = TreeMap<Long, ByteArray>()
    private val drifter = StereoDriftBuffer(::poll)
    private var next: Long? = null
    private var floor = initialFloor
    private var highest = initialFloor
    private var lastHighestArrival = 0L
    private val timing = ArrivalBufferTarget()
    private var stabilityFloor = normalizeBufferFloor(initialBufferFloorMs)
    private var misses = 0
    private var primingSince = 0L

    @Volatile private var lastArrival = 0L
    @Volatile var deviceName: String? = null
        private set
    @Volatile var departed = false
        private set
    @Volatile private var heartbeatAt = 0L
    @Volatile var targetMs = maxOf(timing.milliseconds, stabilityFloor)
        private set
    val volume = SourceVolume()
    @Volatile var muted = false
    @Volatile var spatialPosition: SpatialPosition = SpatialPosition.CENTER
    @Volatile var inputLevel = 0
        private set

    fun announce(name: String, sequence: Long, now: Long) {
        heartbeatAt = now
        controlFloor = sequence
        deviceName = name
    }

    fun leave(sequence: Long) {
        controlFloor = sequence
        departed = true
    }

    fun expired(now: Long): Boolean {
        return departed || if (deviceName == null) now - lastArrival > 30_000
            else now - heartbeatAt > 6_000
    }

    @Synchronized fun offer(sequence: Long, opus: ByteArray, now: Long) {
        if (sequence <= floor || pending.containsKey(sequence)) return
        if (sequence > highest) {
            if (lastHighestArrival != 0L) {
                timing.observe(sequence - highest, now - lastHighestArrival, now)
                updateTarget(now)
            }
            highest = sequence
            lastHighestArrival = now
        }
        lastArrival = now
        if (pending.isEmpty() && next == null) primingSince = now
        pending[sequence] = opus
        val targetFrames = targetMs / OPUS_FRAME_MS
        val capacity = maxOf(24, targetFrames + 20)
        if (pending.size > capacity || sequence - (next ?: pending.firstKey()) > capacity + 16) {
            // Abandon stale audio after extended stalls rather than replay a backlog.
            trimBefore(highest - targetFrames)
            rebuffer(now)
        }
    }

    @Synchronized fun setBufferFloorMs(milliseconds: Int) {
        stabilityFloor = normalizeBufferFloor(milliseconds)
        val previous = targetMs
        val now = SystemClock.elapsedRealtime()
        updateTarget(now)
        if (previous - targetMs >= 40 && pending.size * OPUS_FRAME_MS > targetMs) {
            trimBefore(highest - targetMs / OPUS_FRAME_MS)
            rebuffer(now)
        }
    }

    private fun normalizeBufferFloor(milliseconds: Int): Int =
        (milliseconds.coerceIn(0, MAX_BUFFER_FLOOR_MS) / OPUS_FRAME_MS) * OPUS_FRAME_MS

    private fun updateTarget(now: Long) {
        val desired = maxOf(timing.milliseconds, stabilityFloor)
        if (desired - targetMs >= 40 && next != null && pending.size * OPUS_FRAME_MS < desired) rebuffer(now)
        targetMs = desired
    }

    private fun trimBefore(sequence: Long) {
        while (pending.isNotEmpty() && pending.firstKey() < sequence) {
            floor = maxOf(floor, pending.pollFirstEntry()!!.key)
        }
    }

    private fun rebuffer(now: Long) {
        next = null
        misses = 0
        primingSince = now
    }

    @Synchronized private fun poll(): ShortArray? {
        val seq = next ?: run {
            if (pending.isEmpty()) return null
            if (pending.size * OPUS_FRAME_MS < targetMs && SystemClock.elapsedRealtime() - primingSince < targetMs) return null
            pending.firstKey()
        }
        val packet = pending.remove(seq)
        if (packet == null && misses >= 3) {
            rebuffer(SystemClock.elapsedRealtime())
            return null
        }
        // Conceal a missing packet, but only declare it late when a newer
        // packet proves a gap. WASAPI can stop emitting packets during silence.
        if (packet != null || pending.isNotEmpty()) {
            next = seq + 1
            floor = maxOf(floor, seq)
        }
        val good = packet != null && decoder.decode(packet, decoded)
        misses = if (good) 0 else misses + 1
        if (!good && !decoder.decode(null, decoded)) decoded.fill(0)
        return decoded
    }

    fun render(out: ShortArray): Boolean {
        val queued = synchronized(this) { pending.size * OPUS_FRAME_MS }
        drifter.updateAdjustment(queued, (targetMs - OPUS_FRAME_MS).coerceAtLeast(20))
        val rendered = drifter.read(out)
        val peak = if (rendered) out.maxOf { abs(it.toInt()) } else 0
        val decibels = if (peak > 0) 20 * log10(peak / 32768.0) else -60.0
        val level = ((decibels + 60) / 60 * 100).roundToInt().coerceIn(0, 100)
        inputLevel = maxOf(level, inputLevel - 1)
        return rendered
    }

    fun mixInto(
        sum: FloatArray,
        input: ShortArray,
        scratch: FloatArray,
        gain: Float,
        normalizeLoudness: Boolean = false
    ) {
        val effectiveGain = if (normalizeLoudness) gain * leveler.gainFor(input) else gain
        spatializer.mix(sum, input, scratch, effectiveGain, spatialPosition)
    }

    @Synchronized fun replayFloor() = maxOf(floor, highest)
    override fun close() {
        decoder.close()
        spatializer.close()
    }
}
