package com.bilicache.app.ui.player

import android.graphics.Paint
import android.graphics.Typeface
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import com.bilicache.app.data.model.DanmakuItem
import kotlin.math.abs

/**
 * Pre-scheduled danmaku with collision-free lane index assigned once off-thread.
 */
data class ScheduledDanmaku(
    val item: DanmakuItem,
    val lane: Int,
    val estimatedChars: Int
)

object DanmakuLaneScheduler {
    private const val SCROLL_LANES = 10
    private const val FIXED_LANES = 5
    private const val SCROLL_DURATION_MS = 7500L
    private const val FIXED_DURATION_MS = 4000L

    fun schedule(items: List<DanmakuItem>): List<ScheduledDanmaku> {
        if (items.isEmpty()) return emptyList()
        val scrollFreeAt = LongArray(SCROLL_LANES)
        val topFreeAt = LongArray(FIXED_LANES)
        val bottomFreeAt = LongArray(FIXED_LANES)
        val result = ArrayList<ScheduledDanmaku>(items.size)

        for (dm in items) {
            val t = dm.timeMs
            val chars = dm.text.length.coerceIn(1, 40)
            when (dm.mode) {
                5 -> { // Top fixed
                    val lane = pickBestLane(topFreeAt, t)
                    topFreeAt[lane] = t + FIXED_DURATION_MS
                    result.add(ScheduledDanmaku(dm, lane, chars))
                }
                4 -> { // Bottom fixed
                    val lane = pickBestLane(bottomFreeAt, t)
                    bottomFreeAt[lane] = t + FIXED_DURATION_MS
                    result.add(ScheduledDanmaku(dm, lane, chars))
                }
                else -> { // Scrolling right -> left
                    val lane = pickBestLane(scrollFreeAt, t)
                    // Reserve lane until tail of this danmaku clears the right edge (~1.4s..3.2s depending on length)
                    val headGapMs = (1100L + chars * 75L).coerceAtMost(3400L)
                    scrollFreeAt[lane] = maxOf(t + headGapMs, t + SCROLL_DURATION_MS / 5)
                    result.add(ScheduledDanmaku(dm, lane, chars))
                }
            }
        }
        return result
    }

    private fun pickBestLane(freeAt: LongArray, nowMs: Long): Int {
        var bestIdx = 0
        var earliest = Long.MAX_VALUE
        for (i in freeAt.indices) {
            if (freeAt[i] <= nowMs) return i
            if (freeAt[i] < earliest) {
                earliest = freeAt[i]
                bestIdx = i
            }
        }
        return bestIdx
    }
}

/**
 * Silky 60/90/120Hz hardware-VSync danmaku overlay:
 * - Synced directly to Choreographer via withFrameNanos (zero beat-frequency judder)
 * - Smoothly interpolates between discrete ExoPlayer audio-clock steps with drift correction
 * - Single-pass GPU text draw with crisp shadow (eliminates Skia CJK stroke-path stalls)
 * - Runs on an isolated graphicsLayer RenderNode with ZERO recompositions during playback
 */
@Composable
fun DanmakuOverlay(
    danmakus: List<ScheduledDanmaku>,
    isPlaying: Boolean,
    playbackSpeed: Float,
    seekRevision: Int,
    playerPosProvider: () -> Long,
    visible: Boolean,
    modifier: Modifier = Modifier
) {
    if (!visible || danmakus.isEmpty()) return

    val latestSpeed by rememberUpdatedState(playbackSpeed)
    val latestPlayerPos by rememberUpdatedState(playerPosProvider)

    // Smooth sub-millisecond interpolated clock read strictly in Draw phase (0 recompositions!)
    var smoothPosMs by remember { mutableDoubleStateOf(latestPlayerPos().toDouble()) }

    LaunchedEffect(visible, isPlaying, playbackSpeed, seekRevision, danmakus) {
        var anchorVideoMs = latestPlayerPos().toDouble()
        var anchorFrameNanos = 0L
        var lastDriftCheckNanos = 0L
        smoothPosMs = anchorVideoMs

        if (!isPlaying) return@LaunchedEffect

        while (true) {
            withFrameNanos { frameNanos ->
                if (anchorFrameNanos == 0L) {
                    anchorFrameNanos = frameNanos
                    lastDriftCheckNanos = frameNanos
                    anchorVideoMs = latestPlayerPos().toDouble()
                    smoothPosMs = anchorVideoMs
                    return@withFrameNanos
                }

                val dtMs = (frameNanos - anchorFrameNanos) / 1_000_000.0
                val predicted = anchorVideoMs + dtMs * latestSpeed.toDouble()

                // Check real ExoPlayer position every ~150ms to catch seeks/buffering without audio-step jitter
                if (frameNanos - lastDriftCheckNanos >= 150_000_000L) {
                    lastDriftCheckNanos = frameNanos
                    val actual = latestPlayerPos().toDouble()
                    val drift = actual - predicted
                    if (abs(drift) >= 90.0) {
                        // User seeked or playback stalled -> snap cleanly
                        anchorVideoMs = actual
                        anchorFrameNanos = frameNanos
                        smoothPosMs = actual
                    } else if (abs(drift) >= 18.0) {
                        // Gentle 25% nudge to stay locked to audio without visible jump
                        anchorVideoMs = predicted + drift * 0.25
                        anchorFrameNanos = frameNanos
                        smoothPosMs = anchorVideoMs
                    } else {
                        smoothPosMs = predicted
                    }
                } else {
                    smoothPosMs = predicted
                }
            }
        }
    }

    val textPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
            setShadowLayer(2.6f, 1.2f, 1.2f, android.graphics.Color.argb(215, 0, 0, 0))
        }
    }
    val widthCache = remember { LruCache<String, Float>(512) }
    val lastTextSizeHolder = remember { FloatArray(1) }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer()
    ) {
        val currentPosMs = smoothPosMs
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val scrollDurationMs = 7500.0
        val fixedDurationMs = 4000.0
        val minTime = (currentPosMs - scrollDurationMs).toLong()
        val maxTime = currentPosMs.toLong()

        // Binary search first potentially visible danmaku
        var lo = 0
        var hi = danmakus.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (danmakus[mid].item.timeMs < minTime) lo = mid + 1 else hi = mid
        }

        val textSizePx = (h * 0.066f).coerceIn(24f, 44f)
        if (lastTextSizeHolder[0] != textSizePx) {
            lastTextSizeHolder[0] = textSizePx
            textPaint.textSize = textSizePx
            widthCache.evictAll()
        }
        val lineHeight = textSizePx * 1.26f
        val maxLanes = ((h * 0.76f) / lineHeight).toInt().coerceIn(3, 10)
        val canvas = drawContext.canvas.nativeCanvas

        var rendered = 0
        var idx = lo
        while (idx < danmakus.size && rendered < 45) {
            val scheduled = danmakus[idx]
            idx++
            val dm = scheduled.item
            if (dm.timeMs > maxTime) break

            val elapsed = currentPosMs - dm.timeMs
            if (elapsed < 0.0) continue

            val textWidth = widthCache.get(dm.text) ?: textPaint.measureText(dm.text).also {
                widthCache.put(dm.text, it)
            }
            textPaint.color = (0xEB shl 24) or (dm.colorRgb and 0xFFFFFF)

            when (dm.mode) {
                5 -> { // Top fixed
                    if (elapsed > fixedDurationMs) continue
                    val x = ((w - textWidth) * 0.5f).coerceAtLeast(8f)
                    val y = lineHeight * ((scheduled.lane % maxLanes) + 1)
                    canvas.drawText(dm.text, x, y, textPaint)
                    rendered++
                }
                4 -> { // Bottom fixed
                    if (elapsed > fixedDurationMs) continue
                    val x = ((w - textWidth) * 0.5f).coerceAtLeast(8f)
                    val y = h - lineHeight * ((scheduled.lane % 3) + 1)
                    canvas.drawText(dm.text, x, y, textPaint)
                    rendered++
                }
                else -> { // Smooth sub-pixel right -> left scroll
                    val progress = (elapsed / scrollDurationMs).toFloat()
                    if (progress !in 0f..1f) continue
                    val x = w - progress * (w + textWidth)
                    val y = lineHeight * ((scheduled.lane % maxLanes) + 1)
                    canvas.drawText(dm.text, x, y, textPaint)
                    rendered++
                }
            }
        }
    }
}
