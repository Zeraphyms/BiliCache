package com.bilicache.app.data.cache

import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/**
 * Shared adaptive rate controller across concurrent comment crawler workers.
 * Runs fast under normal responses, automatically slows down & cools off on 412 / -352 / -509,
 * and gradually recovers speed after consecutive clean responses.
 */
class AdaptiveRateController(
    val safeMode: Boolean
) {
    val subReplyConcurrency: Int = if (safeMode) 3 else 6

    private val backoffMultiplierPct = AtomicInteger(100) // 100 = 1.0x, up to 400 = 4.0x
    private val consecutiveSuccesses = AtomicInteger(0)
    private val cooldownUntilMs = AtomicLong(0L)
    private val riskHitCount = AtomicInteger(0)

    fun currentMultiplier(): Double = backoffMultiplierPct.get() / 100.0
    fun totalRiskHits(): Int = riskHitCount.get()

    fun computeDelayMs(isSubReply: Boolean): Long {
        val baseMin: Long
        val baseMax: Long
        if (safeMode) {
            if (isSubReply) {
                baseMin = 120L; baseMax = 240L
            } else {
                baseMin = 220L; baseMax = 420L
            }
        } else {
            if (isSubReply) {
                baseMin = 30L; baseMax = 80L
            } else {
                baseMin = 60L; baseMax = 150L
            }
        }
        val raw = Random.nextLong(baseMin, baseMax + 1L)
        return (raw * currentMultiplier()).toLong()
    }

    suspend fun awaitPacing(isSubReply: Boolean) {
        val now = System.currentTimeMillis()
        val waitCooldown = cooldownUntilMs.get() - now
        if (waitCooldown > 0L) {
            delay(waitCooldown)
        }
        val pace = computeDelayMs(isSubReply)
        if (pace > 0L) delay(pace)
    }

    fun onSuccess() {
        val streak = consecutiveSuccesses.incrementAndGet()
        if (streak >= 15) {
            consecutiveSuccesses.set(0)
            backoffMultiplierPct.updateAndGet { cur -> (cur - 25).coerceAtLeast(100) }
        }
    }

    fun onRiskHit(nowMs: Long = System.currentTimeMillis()): Long {
        consecutiveSuccesses.set(0)
        val hits = riskHitCount.incrementAndGet()
        backoffMultiplierPct.updateAndGet { cur -> (cur * 2).coerceAtMost(400) }
        val cooldownMs = (2500L * hits.coerceAtMost(3))
        cooldownUntilMs.updateAndGet { prev -> maxOf(prev, nowMs + cooldownMs) }
        return cooldownMs
    }
}
