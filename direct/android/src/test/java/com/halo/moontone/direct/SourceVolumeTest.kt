package com.halo.moontone.direct

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceVolumeTest {
    @Test fun switchesFromLocalGainToTheRemoteValueWithoutApplyingItTwice() {
        val volume = SourceVolume()
        volume.setPercent(25)
        assertFalse(volume.synchronized)
        assertEquals(0.25f, volume.mixGain)
        assertEquals(25, volume.percent())
        assertNull(volume.accept(1, VolumeState(60, 0)))
        assertTrue(volume.synchronized)
        assertEquals(60, volume.percent())
        assertEquals(1f, volume.mixGain)
    }

    @Test fun retriesTheLatestRequestAndUsesTheHostValueOnceAcknowledged() {
        val volume = SourceVolume()
        volume.accept(1, VolumeState(60, 0))
        volume.setPercent(20)
        assertEquals(VolumeRequest(1, 20), volume.accept(2, VolumeState(60, 0)))
        volume.setPercent(90)
        assertEquals(VolumeRequest(2, 90), volume.accept(4, VolumeState(20, 1)))
        assertEquals(90, volume.percent())
        assertNull(volume.accept(3, VolumeState(20, 1)))
        assertEquals(VolumeRequest(2, 90), volume.accept(5, VolumeState(20, 1)))
        assertNull(volume.accept(6, VolumeState(89, 2)))
        assertEquals(89, volume.percent())
        assertNull(volume.accept(7, VolumeState(73, 2)))
        assertEquals(73, volume.percent())
    }

    @Test fun supportsBoostAbove100WhileKeepingRemoteMaxedAt100() {
        val volume = SourceVolume()
        volume.accept(1, VolumeState(80, 0))
        volume.setPercent(160)
        assertEquals(160, volume.percent())
        assertEquals(1.6f, volume.mixGain, 1e-4f)
        assertEquals(VolumeRequest(1, 100), volume.accept(2, VolumeState(80, 0)))
        assertNull(volume.accept(3, VolumeState(100, 1)))
        assertEquals(160, volume.percent())
        assertEquals(1.6f, volume.mixGain, 1e-4f)
        // Lowering volume on host resets boost cleanly
        assertNull(volume.accept(4, VolumeState(70, 1)))
        assertEquals(70, volume.percent())
        assertEquals(1f, volume.mixGain, 1e-4f)
    }

    @Test fun loudnessLevelerBoostsQuietAndTamesLoudWithoutBoostingSilence() {
        val quietLeveler = LoudnessLeveler()
        val quiet = ShortArray(480) { 1600 } // ~-26 dBFS
        var quietGain = 1f
        repeat(600) { quietGain = quietLeveler.gainFor(quiet) }
        assertTrue("Quiet stream should be boosted ($quietGain)", quietGain > 1.5f)

        val loudLeveler = LoudnessLeveler()
        val loud = ShortArray(480) { 16000 } // ~-6 dBFS
        var loudGain = 1f
        repeat(600) { loudGain = loudLeveler.gainFor(loud) }
        assertTrue("Loud stream should be attenuated ($loudGain)", loudGain < 0.7f)

        val silenceLeveler = LoudnessLeveler()
        val silence = ShortArray(480) { 10 }
        var silenceGain = 1f
        repeat(200) { silenceGain = silenceLeveler.gainFor(silence) }
        assertEquals(1f, silenceGain, 1e-4f)
    }
}
