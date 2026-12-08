package com.halo.moontone.direct

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WireTest {
    private val key = ByteArray(32) { it.toByte() }
    // Generated independently using RFC 5869 HKDF-SHA256 and AES-256-GCM.
    private val vector =
        "4d544431000102030405060708090a0b0c0d0e0f0000000098625567c7de35159c4c75564719f7c9237f09"
            .chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun opensReferenceDatagram() {
        val wire = Wire(key)
        val header = checkNotNull(wire.parse(vector, vector.size))
        assertEquals("000102030405060708090a0b0c0d0e0f", header.session)
        assertEquals(0L, header.sequence)
        assertArrayEquals(byteArrayOf(1, 2, 3), wire.open(vector, vector.size, wire.sessionKey(vector)))
    }

    @Test fun opensGroupAnnouncementsWithIndependentNonceDomain() {
        val join = "4d544331000102030405060708090a0b0c0d0e0f00000000521c9436170337bba2cb78739fb4000f400a0f49"
            .chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val leave = "4d544331000102030405060708090a0b0c0d0e0f0000000109cb98f76472a7df9ad0f9d38be436bef8"
            .chunked(2).map { it.toInt(16).toByte() }.toByteArray()

        val wire = Wire(key)
        val header = checkNotNull(wire.parse(join, join.size))
        assertTrue(header.control)
        assertEquals(0L, header.sequence)
        val session = wire.sessionKey(join)
        assertArrayEquals(byteArrayOf(1, 77, 97, 99), wire.open(join, join.size, session))
        assertArrayEquals(byteArrayOf(2), wire.open(leave, leave.size, session))
        val disguisedAsAudio = join.copyOf().apply { this[2] = 68 }
        assertNull(wire.open(disguisedAsAudio, disguisedAsAudio.size, session))
    }

    @Test fun rejectsWrongRoomKey() {
        val wire = Wire(ByteArray(32))
        assertNull(wire.open(vector, vector.size, wire.sessionKey(vector)))
    }

    @Test fun sealsGroupConfirmationInTheReceiverNonceDomain() {
        val wire = Wire(key)
        val announcement = vector.copyOf().apply { this[2] = 'C'.code.toByte() }
        val confirmation = wire.confirm(announcement, wire.sessionKey(announcement))

        assertEquals("4d544131000102030405060708090a0b0c0d0e0f000000000b42741294a1e4b3e0f6a60da54309ed55",
            confirmation.toHex())
        assertNull(wire.parse(confirmation, confirmation.size))
    }

    @Test fun rejectsTamperedCounterCiphertextAndTag() {
        val wire = Wire(key)
        val session = wire.sessionKey(vector)
        for (index in listOf(23, 24, vector.lastIndex)) {
            val changed = vector.copyOf()
            changed[index] = (changed[index].toInt() xor 1).toByte()
            assertNull(wire.open(changed, changed.size, session))
        }
    }

    @Test fun rejectsOutOfBoundsDatagramsBeforeDecryption() {
        val wire = Wire(key)
        assertNull(wire.parse(vector, 40))
        assertNull(wire.parse(vector.copyOf(1201), 1201))
        assertNull(wire.parse(vector.copyOf().apply { this[0] = 0 }, vector.size))
    }

    @Test fun authenticatedVolumeStateAndRequestUseSeparateNonceDomains() {
        val report = "4d545631000102030405060708090a0b0c0d0e0f000000096697ac94901f45128086723af072cfa32a2d6cc904"
            .chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val wire = Wire(key)
        val header = checkNotNull(wire.parseVolumeState(report, report.size))
        val session = wire.sessionKey(report)
        assertEquals(9L, header.sequence)
        assertNull(wire.parse(report, report.size))
        assertEquals(VolumeState(65, 0), wire.volumeState(report, report.size, session))
        assertEquals("4d545731000102030405060708090a0b0c0d0e0f000000097fbc8440c39c0241697c5f787742074ec380dc8e6b",
            wire.requestVolume(report, session, VolumeRequest(3, 47)).toHex())
        report[report.lastIndex] = (report.last().toInt() xor 1).toByte()
        assertNull(wire.volumeState(report, report.size, session))
    }
}
