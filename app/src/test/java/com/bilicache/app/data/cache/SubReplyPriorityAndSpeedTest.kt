package com.bilicache.app.data.cache

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubReplyPriorityAndSpeedTest {

    @Test
    fun `prioritizeSubReplyTargets places pinned first then hot tier ordered by likes and rcount`() {
        val cold = SubReplyTarget(rpid = 1L, isTop = false, isUpOwner = false, isUpReplied = false, likeCount = 5, rcount = 12, hotOrder = 300)
        val hotLow = SubReplyTarget(rpid = 2L, isTop = false, isUpOwner = false, isUpReplied = false, likeCount = 120, rcount = 50, hotOrder = 10)
        val hotHigh = SubReplyTarget(rpid = 3L, isTop = false, isUpOwner = false, isUpReplied = false, likeCount = 8500, rcount = 420, hotOrder = 2)
        val pinned = SubReplyTarget(rpid = 4L, isTop = true, isUpOwner = true, isUpReplied = false, likeCount = 300, rcount = 90, hotOrder = -100)
        val upReplied = SubReplyTarget(rpid = 5L, isTop = false, isUpOwner = false, isUpReplied = true, likeCount = 20, rcount = 35, hotOrder = 200)

        val sorted = CacheEngine.prioritizeSubReplyTargets(listOf(cold, hotLow, upReplied, hotHigh, pinned))
        assertEquals(listOf(4L, 3L, 2L, 5L, 1L), sorted.map { it.rpid })
    }

    @Test
    fun `computeMaxSubPages allocates deep page limits to pinned and hot threads`() {
        val pinned = SubReplyTarget(rpid = 1L, isTop = true, isUpOwner = false, isUpReplied = false, likeCount = 50, rcount = 2000, hotOrder = -100)
        val topHot = SubReplyTarget(rpid = 2L, isTop = false, isUpOwner = false, isUpReplied = false, likeCount = 5000, rcount = 2500, hotOrder = 3)
        val cold = SubReplyTarget(rpid = 3L, isTop = false, isUpOwner = false, isUpReplied = false, likeCount = 1, rcount = 100, hotOrder = 1200)

        assertTrue(CacheEngine.computeMaxSubPages(pinned, unlimitedMainMode = false) >= 120)
        assertTrue(CacheEngine.computeMaxSubPages(topHot, unlimitedMainMode = true) >= 200)
        assertTrue(CacheEngine.computeMaxSubPages(cold, unlimitedMainMode = false) >= 30)
    }

    @Test
    fun `computeSubReplyPlan uses true pageSize and never stops early on small page 1`() {
        // Even if server returns size=10 (or deleted replies left <15 items on page 1), must compute full 19 pages!
        val plan10 = CacheEngine.computeSubReplyPlan(
            totalCountFromApi = 185,
            rootRcount = 185,
            reportedPageSize = 10,
            maxSubPages = 120,
            existingCachedCount = 10,
            incremental = false
        )
        assertEquals(10, plan10.actualPageSize)
        assertEquals(19, plan10.totalPages)
        assertEquals(2, plan10.startPageAfterFirst)

        // Mega hot comment with 2348 replies and pageSize=20 -> 118 pages (no longer truncated at 25!)
        val planMega = CacheEngine.computeSubReplyPlan(
            totalCountFromApi = 2348,
            rootRcount = 2348,
            reportedPageSize = 20,
            maxSubPages = 120,
            existingCachedCount = 2,
            incremental = true
        )
        assertEquals(20, planMega.actualPageSize)
        assertEquals(118, planMega.totalPages)
        assertEquals(2, planMega.startPageAfterFirst)
    }

    @Test
    fun `computeSubReplyPlan jumps to tail only when incremental thread is already 90 percent cached`() {
        // Incomplete thread (120 / 500) during incremental update -> MUST repair from page 2!
        val repairPlan = CacheEngine.computeSubReplyPlan(
            totalCountFromApi = 500,
            rootRcount = 500,
            reportedPageSize = 20,
            maxSubPages = 120,
            existingCachedCount = 120,
            incremental = true
        )
        assertEquals(2, repairPlan.startPageAfterFirst)

        // Nearly complete thread (480 / 500 = 96%) during incremental update -> fast jump to page 24..25!
        val fastTailPlan = CacheEngine.computeSubReplyPlan(
            totalCountFromApi = 500,
            rootRcount = 500,
            reportedPageSize = 20,
            maxSubPages = 120,
            existingCachedCount = 480,
            incremental = true
        )
        assertEquals(24, fastTailPlan.startPageAfterFirst)
        assertEquals(25, fastTailPlan.totalPages)
    }

    @Test
    fun `needsHotRepair flags incomplete caches while ignoring tiny deleted-reply gaps`() {
        assertTrue(CacheEngine.needsHotRepair(cachedSubCount = 2, rootRcount = 10))
        assertTrue(CacheEngine.needsHotRepair(cachedSubCount = 20, rootRcount = 300))
        assertTrue(CacheEngine.needsHotRepair(cachedSubCount = 100, rootRcount = 150))

        // 190 / 200 (95% cached, 10 likely deleted by Bilibili) -> no pointless re-crawl
        assertFalse(CacheEngine.needsHotRepair(cachedSubCount = 190, rootRcount = 200))
        assertFalse(CacheEngine.needsHotRepair(cachedSubCount = 50, rootRcount = 50))
        assertFalse(CacheEngine.needsHotRepair(cachedSubCount = 0, rootRcount = 0))
    }

    @Test
    fun `CommentSpeedTracker computes sliding window rate and prunes old entries`() {
        var now = 1000L
        val tracker = CommentSpeedTracker(windowMs = 5000L, clockMs = { now })

        tracker.record(100, nowMs = now)
        now = 3000L
        tracker.record(100, nowMs = now)
        // 200 items across 2000ms -> 100 items/sec
        assertEquals(100, tracker.itemsPerSecond(nowMs = now))

        // Advance past window cutoff so first 100 expires
        now = 7000L
        // Only the 100 recorded at t=3000 remains over span 4000ms -> 25 items/sec
        assertEquals(25, tracker.itemsPerSecond(nowMs = now))
    }

    @Test
    fun `SubReplyCircuitState trips open after 3 consecutive failures and recovers cleanly`() {
        var now = 100_000L
        val circuit = SubReplyCircuitState(failureThreshold = 3, cooldownMs = 15_000L, clockMs = { now })

        assertFalse(circuit.isOpen(now))
        assertFalse(circuit.recordFailure(-352, now))
        assertFalse(circuit.isOpen(now))
        assertFalse(circuit.recordFailure(-352, now))
        assertFalse(circuit.isOpen(now))

        // 3rd consecutive failure trips circuit open for 15s
        assertTrue(circuit.recordFailure(-352, now))
        assertTrue(circuit.isOpen(now))
        assertEquals(-352, circuit.lastCode())

        // Still open after 10s
        now += 10_000L
        assertTrue(circuit.isOpen(now))

        // Auto-closes after 15s cooldown expires
        now += 5_500L
        assertFalse(circuit.isOpen(now))

        // Success resets streak cleanly
        circuit.recordSuccess()
        assertFalse(circuit.recordFailure(412, now))
        assertFalse(circuit.isOpen(now))
    }
}
