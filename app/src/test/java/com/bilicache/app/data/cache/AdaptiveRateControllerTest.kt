package com.bilicache.app.data.cache

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveRateControllerTest {

    @Test
    fun `fast mode allows higher concurrency and shorter delays than safe mode`() {
        val safe = AdaptiveRateController(safeMode = true)
        val fast = AdaptiveRateController(safeMode = false)
        assertTrue(fast.subReplyConcurrency > safe.subReplyConcurrency)
        assertTrue(fast.computeDelayMs(isSubReply = true) < safe.computeDelayMs(isSubReply = true))
    }

    @Test
    fun `risk hits escalate backoff up to 4x and clean streaks recover gradually`() {
        val ctrl = AdaptiveRateController(safeMode = true)
        assertEquals(1.0, ctrl.currentMultiplier(), 0.001)

        ctrl.onRiskHit(nowMs = 1000L)
        assertEquals(2.0, ctrl.currentMultiplier(), 0.001)

        ctrl.onRiskHit(nowMs = 2000L)
        assertEquals(4.0, ctrl.currentMultiplier(), 0.001)

        // Capped at 4.0x
        ctrl.onRiskHit(nowMs = 3000L)
        assertEquals(4.0, ctrl.currentMultiplier(), 0.001)

        // 15 clean responses reduce multiplier by 0.25
        repeat(15) { ctrl.onSuccess() }
        assertEquals(3.75, ctrl.currentMultiplier(), 0.001)
    }
}
