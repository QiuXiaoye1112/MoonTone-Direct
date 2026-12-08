package com.halo.moontone.direct

import org.junit.Assert.assertEquals
import org.junit.Test

class ArrivalBufferTargetTest {
    @Test fun regularPacketsStayAtLowLatency() {
        val timing = ArrivalBufferTarget()
        repeat(200) { timing.observe(1, if (it % 2 == 0) 11 else 9, it * 10L) }
        assertEquals(40, timing.milliseconds)
    }

    @Test fun aGapFollowedByABurstGetsEnoughProtection() {
        val timing = ArrivalBufferTarget()
        timing.observe(1, 423, 423)
        timing.observe(1, 1, 424)
        assertEquals(460, timing.milliseconds)
        timing.observe(1, 10, 11_000)
        assertEquals(460, timing.milliseconds)
        timing.observe(1, 10, 12_424)
        assertEquals(450, timing.milliseconds)
    }

    @Test fun aSenderPausingWithoutABurstKeepsTheNormalTarget() {
        val timing = ArrivalBufferTarget()
        timing.observe(1, 400, 400)
        repeat(20) { timing.observe(1, 10, 410 + it * 10L) }
        assertEquals(40, timing.milliseconds)
    }
}
