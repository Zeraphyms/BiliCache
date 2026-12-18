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
    fun `concurrent risk hits within debounce window escalate only once`() {
        val now = 10_000L
        val ctrl = AdaptiveRateController(safeMode = true, clockMs = { now })
        assertEquals(1.0, ctrl.currentMultiplier(), 0.001)

        val cd1 = ctrl.onRiskHit(nowMs = now)
        assertEquals(1500L, cd1)
        assertEquals(1.5, ctrl.currentMultiplier(), 0.001)
        assertEquals(1, ctrl.totalRiskHits())

        // 5 sibling workers fail 10ms..150ms later on the same rate-limit burst: must NOT compound backoff!
        for (offset in listOf(10L, 25L, 50L, 100L, 150L)) {
            val cd = ctrl.onRiskHit(nowMs = now + offset)
            assertTrue(cd in 500L..1500L)
        }
        assertEquals(1.5, ctrl.currentMultiplier(), 0.001)
        assertEquals(1, ctrl.totalRiskHits())
    }

    @Test
    fun `distinct risk windows escalate up to 3_0x with bounded cooldown and recover every 6 clean responses`() {
        var now = 10_000L
        val ctrl = AdaptiveRateController(safeMode = true, clockMs = { now })

        // Hit 1 -> 1.5x, 1.5s cooldown
        assertEquals(1500L, ctrl.onRiskHit(nowMs = now))
        assertEquals(1.5, ctrl.currentMultiplier(), 0.001)

        // Advance past debounce -> Hit 2 -> 2.25x, 2.5s cooldown
        now += 2_500L
        assertEquals(2500L, ctrl.onRiskHit(nowMs = now))
        assertEquals(2.25, ctrl.currentMultiplier(), 0.001)

        // Advance past cooldown -> Hit 3 -> capped at 3.0x, 3.5s cooldown
        now += 3_000L
        assertEquals(3500L, ctrl.onRiskHit(nowMs = now))
        assertEquals(3.0, ctrl.currentMultiplier(), 0.001)

        // Hit 4 -> stays capped at 3.0x, 4.5s max cooldown
        now += 4_000L
        assertEquals(4500L, ctrl.onRiskHit(nowMs = now))
        assertEquals(3.0, ctrl.currentMultiplier(), 0.001)

        // 6 clean responses reduce multiplier by 0.25x
        repeat(6) { ctrl.onSuccess() }
        assertEquals(2.75, ctrl.currentMultiplier(), 0.001)

        // 48 more clean responses fully recover back to 1.0x
        repeat(48) { ctrl.onSuccess() }
        assertEquals(1.0, ctrl.currentMultiplier(), 0.001)
    }

    @Test
    fun `global staggered dispatch spaces concurrent workers and caps max wait`() {
        val now = 50_000L
        val ctrl = AdaptiveRateController(safeMode = true, clockMs = { now })

        val wait1 = ctrl.reserveDispatchWaitMs(isSubReply = true, nowMs = now)
        val wait2 = ctrl.reserveDispatchWaitMs(isSubReply = true, nowMs = now)
        val wait3 = ctrl.reserveDispatchWaitMs(isSubReply = true, nowMs = now)

        assertEquals(0L, wait1)
        assertTrue("Second worker should be staggered by >= 95ms, got $wait2", wait2 >= 95L)
        assertTrue("Third worker should be staggered after second ($wait2), got $wait3", wait3 >= wait2 + 95L)

        // Even after 100 concurrent slot reservations, wait is strictly bounded by MAX_DISPATCH_WAIT_MS
        var maxObserved = 0L
        repeat(100) {
            maxObserved = maxOf(maxObserved, ctrl.reserveDispatchWaitMs(isSubReply = true, nowMs = now))
        }
        assertTrue("Wait must never exceed MAX_DISPATCH_WAIT_MS, got $maxObserved", maxObserved <= AdaptiveRateController.MAX_DISPATCH_WAIT_MS)
    }
}
