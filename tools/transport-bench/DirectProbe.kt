package com.halo.moontone.direct

import android.os.SystemClock
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import javax.crypto.spec.SecretKeySpec

private data class Packet(val arrival: Int, val sequence: Long, val data: ByteArray)

fun main(args: Array<String>) {
    require(args.size == 3) { "Usage: DirectProbe TRACE OUTPUT.f32 adaptive|stable" }
    val packets = DataInputStream(File(args[0]).inputStream().buffered()).use { input ->
        List(input.readInt()) {
            val arrival = input.readInt()
            val sequence = input.readInt().toLong()
            val data = ByteArray(input.readInt())
            input.readFully(data)
            Packet(arrival, sequence, data)
        }
    }
    val samples = ShortArray(480)
    var cursor = 0
    var emptyBlocks = 0
    var maximumTarget = 0
    val stable = args[2] == "stable"
    Stream("fixture", SecretKeySpec(ByteArray(32), "AES"), -1, -1, stable).use { source ->
        DataOutputStream(File(args[1]).outputStream().buffered()).use { output ->
            for (now in 0 until 16_000 step 5) {
                SystemClock.now = now.toLong()
                while (cursor < packets.size && packets[cursor].arrival <= now) {
                    val packet = packets[cursor++]
                    source.offer(packet.sequence, packet.data, packet.arrival.toLong())
                }
                maximumTarget = maxOf(maximumTarget, source.targetMs)
                samples.fill(0)
                if (!source.render(samples) && now >= 1000) emptyBlocks++
                for (sample in samples) {
                    val bits = (sample / 32768f).toRawBits()
                    output.writeInt(Integer.reverseBytes(bits))
                }
            }
        }
    }
    println("Input packets ${packets.size}, empty render blocks $emptyBlocks, max target ${maximumTarget} ms")
}
