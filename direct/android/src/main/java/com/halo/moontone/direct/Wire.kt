package com.halo.moontone.direct

import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal const val PORT = 42820

internal class Wire(private val roomKey: ByteArray) {
    data class Header(val session: String, val sequence: Long, val control: Boolean)

    private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    private val mac = Mac.getInstance("HmacSHA256")

    fun parse(bytes: ByteArray, size: Int): Header? {
        if (size !in 41..1200 || bytes[0] != 77.toByte() || bytes[1] != 84.toByte() ||
            bytes[3] != 49.toByte()) return null
        val control = when (bytes[2].toInt()) {
            67 -> true  // MTC1
            68 -> false // MTD1
            else -> return null
        }
        if (control && size > 137) return null
        return header(bytes, control)
    }

    fun parseVolumeState(bytes: ByteArray, size: Int): Header? =
        if (size == 45 && bytes[0] == 'M'.code.toByte() && bytes[1] == 'T'.code.toByte() &&
            bytes[2] == 'V'.code.toByte() && bytes[3] == '1'.code.toByte()) header(bytes, true) else null

    private fun header(bytes: ByteArray, control: Boolean) =
        Header(bytes.copyOfRange(4, 20).toHex(), counter(bytes, 20), control)

    fun sessionKey(bytes: ByteArray): SecretKeySpec {
        mac.init(SecretKeySpec(bytes.copyOfRange(4, 20), "HmacSHA256"))
        val extracted = mac.doFinal(roomKey)
        mac.init(SecretKeySpec(extracted, "HmacSHA256"))
        return SecretKeySpec(mac.doFinal("MoonTone Direct v1\u0001".toByteArray()), "AES")
    }

    fun open(bytes: ByteArray, size: Int, key: SecretKeySpec): ByteArray? = try {
        val nonce = ByteArray(12)
        nonce[0] = when (bytes[2]) {
            'C'.code.toByte() -> 1
            'V'.code.toByte() -> 3
            else -> 0
        }
        bytes.copyInto(nonce, 8, 20, 24)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce))
        cipher.updateAAD(bytes, 0, 24)
        cipher.doFinal(bytes, 24, size - 24)
    } catch (_: GeneralSecurityException) {
        null
    }

    fun volumeState(bytes: ByteArray, size: Int, key: SecretKeySpec): VolumeState? {
        val payload = open(bytes, size, key) ?: return null
        val percent = payload.firstOrNull()?.toInt() ?: return null
        return if (payload.size == 5 && percent in 0..100) VolumeState(percent, counter(payload, 1)) else null
    }

    fun confirm(announcement: ByteArray, key: SecretKeySpec): ByteArray =
        answer(announcement, key, 'A', 2, byteArrayOf(3))

    fun requestVolume(state: ByteArray, key: SecretKeySpec, request: VolumeRequest): ByteArray {
        val payload = ByteArray(5) { index ->
            if (index == 0) request.percent.toByte() else (request.id shr ((4 - index) * 8)).toByte()
        }
        return answer(state, key, 'W', 4, payload)
    }

    private fun answer(packet: ByteArray, key: SecretKeySpec, type: Char, direction: Byte, payload: ByteArray): ByteArray {
        val header = packet.copyOf(24).apply { this[2] = type.code.toByte() }
        val nonce = ByteArray(12).apply { this[0] = direction }
        header.copyInto(nonce, 8, 20, 24)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
        cipher.updateAAD(header)
        return header + cipher.doFinal(payload)
    }

    private fun counter(bytes: ByteArray, offset: Int): Long =
        (offset until offset + 4).fold(0L) { value, index -> (value shl 8) or (bytes[index].toLong() and 255) }
}

private val hex = "0123456789abcdef"
internal fun ByteArray.toHex() = buildString(size * 2) {
    for (byte in this@toHex) {
        append(hex[(byte.toInt() and 255) shr 4])
        append(hex[byte.toInt() and 15])
    }
}
