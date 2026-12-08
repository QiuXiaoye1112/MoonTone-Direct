package com.halo.moontone.direct

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StereoMixTest {
    @Test fun centerPanPreservesPureStereo() {
        val sum = FloatArray(4)
        val input = shortArrayOf(10000, -6000, 4000, 8000)
        StereoMix.add(sum, input, 1f, 0f)
        val out = ShortArray(4)
        StereoMix.finish(sum, out)
        assertEquals(10000, out[0].toInt())
        assertEquals(-6000, out[1].toInt())
        assertEquals(4000, out[2].toInt())
        assertEquals(8000, out[3].toInt())
    }

    @Test fun hardLeftFoldsBothChannelsIntoLeftAndSilencesRight() {
        val sum = FloatArray(2)
        val input = shortArrayOf(0, 12000)
        StereoMix.add(sum, input, 1f, -1f)
        assertEquals(6000f, sum[0], 0.01f)
        assertEquals(0f, sum[1], 0.01f)
    }

    @Test fun hardRightFoldsBothChannelsIntoRightAndSilencesLeft() {
        val sum = FloatArray(2)
        val input = shortArrayOf(12000, 0)
        StereoMix.add(sum, input, 1f, 1f)
        assertEquals(0f, sum[0], 0.01f)
        assertEquals(6000f, sum[1], 0.01f)
    }

    @Test fun softLimiterPreventsClippingOnHotMixes() {
        val sum = floatArrayOf(50000f, -50000f)
        val out = ShortArray(2)
        StereoMix.finish(sum, out)
        assertTrue(out[0] in 28000..32767)
        assertTrue(out[1] in -32768..-28000)
    }
}
