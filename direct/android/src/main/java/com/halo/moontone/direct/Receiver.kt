package com.halo.moontone.direct

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.ConnectivityManager
import android.os.Process
import android.os.SystemClock
import com.halo.moontone.audio.PlaybackBufferTuner
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

internal class Receiver(val roomName: String, key: ByteArray, connectivity: ConnectivityManager,
                        private val failed: (Exception) -> Unit) : AutoCloseable {
    private val wire = Wire(key)
    private val discovery = RoomDiscovery(roomName, key, connectivity)
    private val socket = DatagramSocket(null).also { socket ->
        try {
            discovery.network?.bindSocket(socket)
            socket.bind(InetSocketAddress(PORT))
            socket.soTimeout = 1000
        } catch (e: Exception) {
            socket.close()
            throw e
        }
    }
    private val active = ConcurrentHashMap<String, Stream>()
    private data class Retirement(val audio: Long, val control: Long, val departed: Boolean)
    private val retired = LinkedHashMap<String, Retirement>()
    private val lifetimes = Any()
    @Volatile private var running = true
    @Volatile private var soloSource: Stream? = null
    @Volatile var bufferFloorMs = 0
        private set
    @Volatile var loudnessEqualizer = true
    private val network = thread(start = false, name = "direct-udp") { runWorker(::receive) }
    private val render = thread(start = false, name = "direct-audio") { runWorker(::play) }

    fun start() {
        network.start()
        render.start()
    }

    fun streams() = active.filterValues { !it.departed }

    fun currentSoloSource(): Stream? = soloSource?.takeUnless { it.departed }

    fun setBufferFloorMs(milliseconds: Int) {
        val clamped = (milliseconds.coerceIn(0, MAX_BUFFER_FLOOR_MS) / OPUS_FRAME_MS) * OPUS_FRAME_MS
        synchronized(lifetimes) {
            if (bufferFloorMs == clamped) return
            bufferFloorMs = clamped
            active.values.forEach { it.setBufferFloorMs(clamped) }
        }
    }

    fun toggleSolo(stream: Stream) {
        synchronized(lifetimes) {
            if (!stream.departed && active.containsValue(stream)) {
                soloSource = if (soloSource === stream) null else stream
            }
        }
    }

    private fun runWorker(work: () -> Unit) {
        try {
            work()
        } catch (e: Exception) {
            if (running) failed(e)
        }
    }

    private fun receive() {
        val bytes = ByteArray(1201)
        val packet = DatagramPacket(bytes, bytes.size)
        while (running) {
            packet.length = bytes.size
            try {
                socket.receive(packet)
            } catch (_: SocketTimeoutException) {
                continue
            }
            if (packet.length == 20) {
                discovery.reply(bytes, packet.length, packet.address)?.let { reply(packet, it) }
                continue
            }
            val volumeHeader = wire.parseVolumeState(bytes, packet.length)
            if (volumeHeader != null) {
                receiveVolumeState(volumeHeader, packet)
                continue
            }
            val header = wire.parse(bytes, packet.length) ?: continue
            val confirmation = synchronized(lifetimes) {
                val existing = active[header.session]
                val previous = retired[header.session]
                val audioFloor = previous?.audio ?: -1L
                val controlFloor = existing?.controlFloor ?: previous?.control ?: -1L
                if (existing?.departed == true || previous?.departed == true) return@synchronized null
                if (header.control && header.sequence <= controlFloor) return@synchronized null
                if (!header.control && existing == null &&
                    (header.sequence <= audioFloor || controlFloor >= 0)) return@synchronized null
                val key = existing?.key ?: wire.sessionKey(bytes)
                val payload = wire.open(bytes, packet.length, key) ?: return@synchronized null
                if (header.control && payload.contentEquals(byteArrayOf(2))) {
                    if (existing != null) existing.leave(header.sequence)
                    else if (previous != null || retired.size < 1024) {
                        retired[header.session] = Retirement(audioFloor, header.sequence, true)
                    }
                    return@synchronized null
                }
                val name = if (header.control) {
                    if (payload.size < 2 || payload[0] != 1.toByte()) return@synchronized null
                    payload.decodeToString(1, payload.size).trim().takeIf { it.isNotEmpty() &&
                        it.none { char -> char.isISOControl() } } ?: return@synchronized null
                } else null
                if (existing == null && (active.size >= 8 || (retired.size >= 1024 && previous == null)))
                    return@synchronized null

                val now = SystemClock.elapsedRealtime()
                val stream = existing ?: Stream(packet.address.hostAddress ?: "LAN", key, audioFloor,
                    controlFloor, bufferFloorMs, InetSocketAddress(packet.address, packet.port))
                if (name == null) stream.offer(header.sequence, payload, now)
                else stream.announce(name, header.sequence, now)
                if (existing == null) active[header.session] = stream
                if (name != null) wire.confirm(bytes, key) else null
            }
            if (confirmation != null) reply(packet, confirmation)
        }
    }

    private fun receiveVolumeState(header: Wire.Header, packet: DatagramPacket) {
        val stream = active[header.session] ?: return
        if (stream.departed || stream.deviceName == null || stream.endpoint != packet.socketAddress) return
        val state = wire.volumeState(packet.data, packet.length, stream.key) ?: return
        val request = stream.volume.accept(header.sequence, state) ?: return
        reply(packet, wire.requestVolume(packet.data, stream.key, request))
    }

    private fun reply(request: DatagramPacket, bytes: ByteArray) {
        try {
            socket.send(DatagramPacket(bytes, bytes.size, request.socketAddress))
        } catch (_: IOException) {
            // Discovery and membership requests are retried by the sender.
        }
    }

    private fun play() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val audio = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(48000)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .setBufferSizeInBytes(maxOf(23040, AudioTrack.getMinBufferSize(48000,
                AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)))
            .build()
        try {
            // Keep output headroom during live audio. Searching for a smaller
            // buffer while playing caused recurring Bluetooth underruns.
            val tuner = PlaybackBufferTuner(audio, 48000, prioritizeContinuity = true)
            val sum = FloatArray(480)
            val input = ShortArray(480)
            val spatialScratch = FloatArray(480)
            val mixed = ShortArray(480)
            var playing = false
            var lastAudio = 0L
            while (running) {
                val now = SystemClock.elapsedRealtime()
                val solo = currentSoloSource()
                var hadAudio = false
                sum.fill(0f)
                for ((id, stream) in active) {
                    val retiredNow = stream.expired(now) && synchronized(lifetimes) {
                        if (!stream.expired(now) || !active.remove(id, stream)) false
                        else {
                            retired[id] = Retirement(stream.replayFloor(), stream.controlFloor, stream.departed)
                            if (soloSource === stream) soloSource = null
                            stream.close()
                            true
                        }
                    }
                    if (retiredNow) continue
                    input.fill(0)
                    if (!stream.render(input)) continue
                    if (solo != null && solo !== stream) continue
                    hadAudio = true
                    val gain = stream.volume.mixGain
                    if (stream.muted || gain <= 0f) continue
                    stream.mixInto(sum, input, spatialScratch, gain, loudnessEqualizer)
                }
                if (hadAudio) lastAudio = now
                if (!hadAudio && now - lastAudio > 250) {
                    if (playing) {
                        audio.pause()
                        audio.flush()
                        playing = false
                    }
                    Thread.sleep(5)
                    continue
                }
                if (!playing) {
                    audio.play()
                    playing = true
                }
                StereoMix.finish(sum, mixed)
                var offset = 0
                while (running && offset < mixed.size) {
                    val written = audio.write(mixed, offset, mixed.size - offset, AudioTrack.WRITE_NON_BLOCKING)
                    check(written >= 0) { "AudioTrack write failed ($written)" }
                    if (written == 0) Thread.sleep(2)
                    offset += written
                }
                tuner.onWrite()
            }
        } finally {
            audio.release()
        }
    }

    override fun close() {
        running = false
        socket.close()
        network.join()
        render.join()
        active.values.forEach(Stream::close)
        active.clear()
    }
}
