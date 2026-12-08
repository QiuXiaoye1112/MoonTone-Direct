package com.halo.moontone.direct

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpatialPositionTest {
    @Test
    fun centerBypassesBinauralProcessing() {
        assertTrue(SpatialPosition.CENTER.isCentered)
        assertNull(SpatialPosition.CENTER.toBinauralParams())
        assertEquals("居中", SpatialPosition.CENTER.directionLabel())

        val nearCenter = SpatialPosition.clamped(0.03f, -0.04f, snapToCenter = true)
        assertEquals(SpatialPosition.CENTER, nearCenter)
        assertNull(nearCenter.toBinauralParams())
    }

    @Test
    fun steamAudioCoordinatesMapFrontBackLeftRightCorrectly() {
        // Front (+Y) maps to Steam Audio -Z
        val front = SpatialPosition(0f, 0.8f).toBinauralParams()
        assertNotNull(front)
        assertEquals(0f, front!!.dirX, 1e-4f)
        assertEquals(0f, front.dirY, 1e-4f)
        assertEquals(-1f, front.dirZ, 1e-4f)
        assertEquals("正前", SpatialPosition(0f, 0.8f).directionLabel())

        // Back (-Y) maps to Steam Audio +Z
        val back = SpatialPosition(0f, -0.8f).toBinauralParams()
        assertNotNull(back)
        assertEquals(0f, back!!.dirX, 1e-4f)
        assertEquals(1f, back.dirZ, 1e-4f)
        assertEquals("正后", SpatialPosition(0f, -0.8f).directionLabel())

        // Front-Left (-X, +Y) maps to (-0.707, 0, -0.707)
        val frontLeft = SpatialPosition(-0.5f, 0.5f).toBinauralParams()
        assertNotNull(frontLeft)
        assertTrue(frontLeft!!.dirX < -0.7f && frontLeft.dirZ < -0.7f)
        assertEquals("左前", SpatialPosition(-0.5f, 0.5f).directionLabel())

        // Back-Right (+X, -Y)
        assertEquals("右后", SpatialPosition(0.5f, -0.5f).directionLabel())
        assertEquals("正左", SpatialPosition(-0.9f, 0f).directionLabel())
        assertEquals("正右", SpatialPosition(0.9f, 0f).directionLabel())
    }

    @Test
    fun clampsToUnitCircleAndAppliesGentleDistanceAttenuation() {
        val clamped = SpatialPosition.clamped(2f, 0f)
        assertEquals(1f, clamped.radius, 1e-4f)

        val close = SpatialPosition(0f, 0.35f).toBinauralParams()!!
        val far = SpatialPosition(0f, 1.0f).toBinauralParams()!!
        assertEquals(1f, close.spatialBlend, 1e-4f)
        assertEquals(1f, close.distanceGain, 1e-4f)
        assertTrue(far.distanceGain < close.distanceGain)
        assertTrue(far.distanceGain >= 0.55f)
    }
}
