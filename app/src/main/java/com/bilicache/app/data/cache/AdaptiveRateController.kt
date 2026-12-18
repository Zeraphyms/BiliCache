package com.bilicache.app.data.cache

import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/**
 * Shared adaptive rate controller across concurrent comment crawler workers.
 *
 * Key improvements over naive per-worker sleeping:
 * 1. Global staggered dispatch slot reservation: eliminates micro-bursts where N workers wake up
 *    at the same millisecond and trigger Bilibili -352 / 412 QPS rate limits.
 * 2. Risk-hit debounce window (2s): when several in-flight workers fail on the same rate-limit
 *    burst, backoff escalates ONCE instead of multiplying 6x in 10ms.
 * 3. Faster clean-streak recovery: recovers -25% every 6 clean responses (instead of 15) and
 *    decays consecutive risk streak so speed never stays stuck throttled for minutes.
 */
class AdaptiveRateController(
    val safeMode: Boolean,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    val subReplyConcurrency: Int = if (safeMode) 3 else 5

    private val backoffMultiplierPct = AtomicInteger(100) // 100 = 1.0x, up to 300 = 3.0x
    private val consecutiveSuccesses = AtomicInteger(0)
    private val consecutiveRiskStreak = AtomicInteger(0)
    private val cooldownUntilMs = AtomicLong(0L)
    private val nextDispatchSlotMs = AtomicLong(0L)
    private val lastRiskEscalationMs = AtomicLong(0L)
    private val riskHitCount = AtomicInteger(0)

    fun currentMultiplier(): Double = backoffMultiplierPct.get() / 100.0
    fun totalRiskHits(): Int = riskHitCount.get()

    fun remainingCooldownMs(nowMs: Long = clockMs()): Long {
        return (cooldownUntilMs.get() - nowMs).coerceAtLeast(0L)
    }

    fun computeDelayMs(isSubReply: Boolean): Long {
        val baseMin: Long
        val baseMax: Long
        if (safeMode) {
            if (isSubReply) {
                baseMin = 95L; baseMax = 145L
            } else {
                baseMin = 170L; baseMax = 260L
            }
        } else {
            if (isSubReply) {
                baseMin = 35L; baseMax = 65L
            } else {
                baseMin = 60L; baseMax = 115L
            }
        }
        val raw = Random.nextLong(baseMin, baseMax + 1L)
        return (raw * currentMultiplier()).toLong()
    }

    /**
     * Atomically reserves the next staggered dispatch time across all workers.
     * Callers MUST invoke this BEFORE acquiring the HTTP semaphore so permits are never held while sleeping.
     */
    internal fun reserveDispatchWaitMs(isSubReply: Boolean, nowMs: Long = clockMs()): Long {
        val spacing = computeDelayMs(isSubReply).coerceAtLeast(15L)
        while (true) {
            val prevSlot = nextDispatchSlotMs.get()
            val cooldown = cooldownUntilMs.get()
            val boundedPrev = minOf(prevSlot, nowMs + MAX_DISPATCH_WAIT_MS)
            val earliest = maxOf(nowMs, cooldown, boundedPrev)
            val nextSlot = earliest + spacing
            if (nextDispatchSlotMs.compareAndSet(prevSlot, nextSlot)) {
                return (earliest - nowMs).coerceIn(0L, MAX_DISPATCH_WAIT_MS)
            }
        }
    }

    suspend fun awaitPacing(isSubReply: Boolean) {
        val waitMs = reserveDispatchWaitMs(isSubReply)
        if (waitMs > 0L) {
            delay(waitMs)
        }
        // If a risk cooldown was triggered while we were waiting, honor the updated cooldown (bounded)
        val extraCooldown = remainingCooldownMs().coerceAtMost(MAX_DISPATCH_WAIT_MS)
        if (extraCooldown > 0L) {
            delay(extraCooldown)
        }
    }

    fun onSuccess() {
        val streak = consecutiveSuccesses.incrementAndGet()
        if (streak >= 6) {
            consecutiveSuccesses.set(0)
            backoffMultiplierPct.updateAndGet { cur -> (cur - 25).coerceAtLeast(100) }
            consecutiveRiskStreak.updateAndGet { cur -> (cur - 1).coerceAtLeast(0) }
        }
    }

    /**
     * Records a risk-control hit (412 / -352 / -509 / 429).
     * Concurrent hits within the active debounce window share the existing cooldown instead of
     * compounding backoff repeatedly.
     */
    fun onRiskHit(nowMs: Long = clockMs()): Long {
        consecutiveSuccesses.set(0)
        val lastEsc = lastRiskEscalationMs.get()
        val existingCooldownEnd = cooldownUntilMs.get()

        // Debounce concurrent workers failing from the same rate-limit burst
        if (lastEsc > 0L && (nowMs - lastEsc < RISK_DEBOUNCE_MS || nowMs < existingCooldownEnd)) {
            return (existingCooldownEnd - nowMs).coerceAtLeast(500L)
        }

        if (!lastRiskEscalationMs.compareAndSet(lastEsc, nowMs)) {
            val updatedEnd = cooldownUntilMs.get()
            return (updatedEnd - nowMs).coerceAtLeast(500L)
        }

        riskHitCount.incrementAndGet()
        val streak = consecutiveRiskStreak.incrementAndGet().coerceAtMost(4)
        backoffMultiplierPct.updateAndGet { cur ->
            val next = (cur * 3) / 2
            next.coerceIn(150, 300)
        }
        val cooldownMs = 1500L + 1000L * (streak - 1) // 1.5s -> 2.5s -> 3.5s -> 4.5s max
        val targetUntil = nowMs + cooldownMs
        cooldownUntilMs.updateAndGet { prev -> maxOf(prev, targetUntil) }
        nextDispatchSlotMs.updateAndGet { prev -> maxOf(prev, targetUntil) }
        return cooldownMs
    }

    companion object {
        internal const val RISK_DEBOUNCE_MS = 2000L
        internal const val MAX_DISPATCH_WAIT_MS = 5000L
    }
}
