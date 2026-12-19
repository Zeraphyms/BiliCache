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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import com.bilicache.app.data.cache.DanmakuConfig
import com.bilicache.app.data.cache.DanmakuTextStyle
import com.bilicache.app.data.model.DanmakuItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pre-scheduled danmaku with collision-free lane index assigned off-thread
 * for the exact active viewport height, display area, speed, and density settings.
 */
data class ScheduledDanmaku(
    val item: DanmakuItem,
    val lane: Int,
    val estimatedChars: Int
)

internal data class DanmakuMetrics(
    val textSizePx: Float,
    val lineHeightPx: Float,
    val areaTopPx: Float,
    val maxScrollLanes: Int,
    val maxFixedLanes: Int,
    val scrollDurationMs: Long,
    val fixedDurationMs: Long,
    val maxVisibleCount: Int,
    val alphaByte: Int
)

internal object DanmakuLayoutEngine {
    const val BASE_SCROLL_DURATION_MS = 7500L
    const val BASE_FIXED_DURATION_MS = 4000L

    /**
     * Computes balanced, aspect-aware danmaku metrics across:
     * - 16:9 standard mini-player
     * - landscape fullscreen
     * - 9:16 portrait fullscreen (uses independent portrait area & top margin so faces/subtitles/HUD stay clean!)
     */
    fun computeMetrics(
        widthPx: Float,
        heightPx: Float,
        isPortraitFull: Boolean,
        config: DanmakuConfig
    ): DanmakuMetrics {
        val safeW = widthPx.coerceAtLeast(1f)
        val safeH = heightPx.coerceAtLeast(1f)

        // Use minOf(w, h) as scale anchor so text size stays proportionally crisp in BOTH 16:9 and 9:16!
        val minDim = minOf(safeW, safeH)
        val baseSize = if (isPortraitFull) {
            minDim * 0.044f
        } else {
            minDim * 0.068f
        }.coerceIn(22f, 52f)
        val textSizePx = (baseSize * config.fontScale.coerceIn(0.65f, 1.55f)).coerceIn(16f, 84f)
        val lineHeightPx = textSizePx * config.density.lineSpacing

        val areaPct = if (isPortraitFull) config.portraitAreaPercent else config.areaPercent
        val topPct = if (isPortraitFull) config.portraitTopMarginPercent else config.topMarginPercent

        val areaTopPx = (safeH * (topPct.coerceIn(0, 35) / 100f))
        val usableBottomPx = (areaTopPx + safeH * (areaPct.coerceIn(15, 100) / 100f)).coerceAtMost(safeH)
        val usableHeightPx = (usableBottomPx - areaTopPx).coerceAtLeast(lineHeightPx)

        val maxScrollLanes = (usableHeightPx / lineHeightPx).toInt().coerceIn(1, 24)
        val maxFixedLanes = maxScrollLanes.coerceIn(1, 8)

        val speed = config.speedMultiplier.coerceIn(0.5f, 1.8f)
        val scrollDurationMs = (BASE_SCROLL_DURATION_MS / speed).toLong().coerceIn(3200L, 16000L)
        val fixedDurationMs = (BASE_FIXED_DURATION_MS / speed.coerceIn(0.75f, 1.4f)).toLong().coerceIn(2500L, 6000L)
        val alphaByte = (config.alpha.coerceIn(0.2f, 1.0f) * 255f).roundToInt().coerceIn(51, 255)

        return DanmakuMetrics(
            textSizePx = textSizePx,
            lineHeightPx = lineHeightPx,
            areaTopPx = areaTopPx,
            maxScrollLanes = maxScrollLanes,
            maxFixedLanes = maxFixedLanes,
            scrollDurationMs = scrollDurationMs,
            fixedDurationMs = fixedDurationMs,
            maxVisibleCount = config.density.maxVisible,
            alphaByte = alphaByte
        )
    }
}

object DanmakuLaneScheduler {

    /**
     * Backwards-compatible default schedule helper (10 scroll lanes, 5 fixed lanes).
     */
    fun schedule(items: List<DanmakuItem>): List<ScheduledDanmaku> {
        return schedule(
            items = items,
            maxScrollLanes = 10,
            maxFixedLanes = 5,
            config = DanmakuConfig()
        )
    }

    /**
     * Dynamic collision-free scheduler honoring exact viewport lane count, type filters,
     * offline blocked keywords, speed-scaled lane reservation, and true zero-overlap dropping.
     */
    fun schedule(
        items: List<DanmakuItem>,
        maxScrollLanes: Int,
        maxFixedLanes: Int,
        config: DanmakuConfig
    ): List<ScheduledDanmaku> {
        if (items.isEmpty()) return emptyList()
        val safeScrollLanes = maxScrollLanes.coerceAtLeast(1)
        val safeFixedLanes = maxFixedLanes.coerceAtLeast(1)
        val speed = config.speedMultiplier.coerceIn(0.5f, 1.8f)
        val scrollDurationMs = (DanmakuLayoutEngine.BASE_SCROLL_DURATION_MS / speed).toLong().coerceIn(3200L, 16000L)
        val fixedDurationMs = (DanmakuLayoutEngine.BASE_FIXED_DURATION_MS / speed.coerceIn(0.75f, 1.4f)).toLong().coerceIn(2500L, 6000L)
        val blocked = config.parsedBlockedKeywords()

        val scrollFreeAt = LongArray(safeScrollLanes)
        val topFreeAt = LongArray(safeFixedLanes)
        val bottomFreeAt = LongArray(safeFixedLanes)
        val result = ArrayList<ScheduledDanmaku>(items.size)

        for (dm in items) {
            if (blocked.isNotEmpty()) {
                val lower = dm.text.lowercase()
                if (blocked.any { kw -> lower.contains(kw) }) continue
            }

            val t = dm.timeMs
            val chars = dm.text.length.coerceIn(1, 40)
            when (dm.mode) {
                5 -> { // Top fixed
                    if (!config.allowTop) continue
                    val lane = pickLane(topFreeAt, t, allowOverlap = !config.antiOverlap)
                    if (lane < 0) continue
                    topFreeAt[lane] = t + fixedDurationMs
                    result.add(ScheduledDanmaku(dm, lane, chars))
                }
                4 -> { // Bottom fixed
                    if (!config.allowBottom) continue
                    val lane = pickLane(bottomFreeAt, t, allowOverlap = !config.antiOverlap)
                    if (lane < 0) continue
                    bottomFreeAt[lane] = t + fixedDurationMs
                    result.add(ScheduledDanmaku(dm, lane, chars))
                }
                else -> { // Scrolling right -> left
                    if (!config.allowScroll) continue
                    val lane = pickLane(scrollFreeAt, t, allowOverlap = !config.antiOverlap)
                    if (lane < 0) continue
                    // Reserve lane until tail clears right edge, scaled cleanly with scroll speed
                    val headGapMs = (((1100L + chars * 75L).coerceAtMost(3400L)) / speed).toLong()
                    scrollFreeAt[lane] = maxOf(t + headGapMs, t + scrollDurationMs / 5)
                    result.add(ScheduledDanmaku(dm, lane, chars))
                }
            }
        }
        return result
    }

    /** Returns -1 when all lanes are busy and [allowOverlap] is false (true zero-overlap!). */
    private fun pickLane(freeAt: LongArray, nowMs: Long, allowOverlap: Boolean): Int {
        var bestIdx = 0
        var earliest = Long.MAX_VALUE
        for (i in freeAt.indices) {
            if (freeAt[i] <= nowMs) return i
            if (freeAt[i] < earliest) {
                earliest = freeAt[i]
                bestIdx = i
            }
        }
        return if (allowOverlap) bestIdx else -1
    }
}

/**
 * Silky 60/90/120Hz hardware-VSync danmaku overlay with real-time layout customization:
 * - Synced directly to Choreographer via withFrameNanos (zero beat-frequency judder)
 * - Smoothly interpolates between discrete ExoPlayer audio-clock steps with drift correction
 * - Dynamically re-lays out off-thread when display area / font size / speed / filters / viewport change
 * - Single-pass GPU text draw with configurable shadow/style (zero Skia path stalls)
 * - Isolated graphicsLayer RenderNode with ZERO recompositions during playback
 */
@Composable
fun DanmakuOverlay(
    rawDanmakus: List<DanmakuItem>,
    config: DanmakuConfig,
    isPortraitFull: Boolean,
    isPlaying: Boolean,
    playbackSpeed: Float,
    seekRevision: Int,
    playerPosProvider: () -> Long,
    visible: Boolean,
    modifier: Modifier = Modifier
) {
    if (!visible || rawDanmakus.isEmpty()) return

    var canvasWidthPx by remember { mutableIntStateOf(0) }
    var canvasHeightPx by remember { mutableIntStateOf(0) }
    var scheduledList by remember { mutableStateOf<List<ScheduledDanmaku>>(emptyList()) }

    val metrics = remember(canvasWidthPx, canvasHeightPx, isPortraitFull, config) {
        if (canvasWidthPx > 0 && canvasHeightPx > 0) {
            DanmakuLayoutEngine.computeMetrics(
                widthPx = canvasWidthPx.toFloat(),
                heightPx = canvasHeightPx.toFloat(),
                isPortraitFull = isPortraitFull,
                config = config
            )
        } else null
    }

    // Re-schedule lanes off-thread ONLY when viewport/config/items actually change (never per frame!)
    LaunchedEffect(
        rawDanmakus,
        metrics?.maxScrollLanes,
        metrics?.maxFixedLanes,
        config.speedMultiplier,
        config.antiOverlap,
        config.allowScroll,
        config.allowTop,
        config.allowBottom,
        config.blockedKeywords
    ) {
        val m = metrics ?: return@LaunchedEffect
        scheduledList = withContext(Dispatchers.Default) {
            DanmakuLaneScheduler.schedule(
                items = rawDanmakus,
                maxScrollLanes = m.maxScrollLanes,
                maxFixedLanes = m.maxFixedLanes,
                config = config
            )
        }
    }

    val latestSpeed by rememberUpdatedState(playbackSpeed)
    val latestPlayerPos by rememberUpdatedState(playerPosProvider)

    // Smooth sub-millisecond interpolated clock read strictly in Draw phase (0 recompositions!)
    var smoothPosMs by remember { mutableDoubleStateOf(latestPlayerPos().toDouble()) }

    LaunchedEffect(visible, isPlaying, playbackSpeed, seekRevision, rawDanmakus) {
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

                if (frameNanos - lastDriftCheckNanos >= 150_000_000L) {
                    lastDriftCheckNanos = frameNanos
                    val actual = latestPlayerPos().toDouble()
                    val drift = actual - predicted
                    if (abs(drift) >= 90.0) {
                        anchorVideoMs = actual
                        anchorFrameNanos = frameNanos
                        smoothPosMs = actual
                    } else if (abs(drift) >= 18.0) {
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
        }
    }
    val widthCache = remember { LruCache<String, Float>(512) }
    val lastTextSizeHolder = remember { FloatArray(1) }
    val lastStyleHolder = remember { arrayOf<DanmakuTextStyle?>(null) }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { size ->
                canvasWidthPx = size.width
                canvasHeightPx = size.height
            }
            .graphicsLayer()
    ) {
        val m = metrics ?: return@Canvas
        val list = scheduledList
        if (list.isEmpty()) return@Canvas

        val currentPosMs = smoothPosMs
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val scrollDurationMs = m.scrollDurationMs.toDouble()
        val fixedDurationMs = m.fixedDurationMs.toDouble()
        val minTime = (currentPosMs - scrollDurationMs).toLong()
        val maxTime = currentPosMs.toLong()

        // Binary search first potentially visible danmaku
        var lo = 0
        var hi = list.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (list[mid].item.timeMs < minTime) lo = mid + 1 else hi = mid
        }

        if (lastTextSizeHolder[0] != m.textSizePx) {
            lastTextSizeHolder[0] = m.textSizePx
            textPaint.textSize = m.textSizePx
            widthCache.evictAll()
        }
        if (lastStyleHolder[0] != config.textStyle) {
            lastStyleHolder[0] = config.textStyle
            when (config.textStyle) {
                DanmakuTextStyle.SHADOW -> {
                    textPaint.setShadowLayer(2.8f, 1.2f, 1.2f, android.graphics.Color.argb(220, 0, 0, 0))
                }
                DanmakuTextStyle.BOLD_SHADOW -> {
                    textPaint.setShadowLayer(5.2f, 0f, 0f, android.graphics.Color.argb(255, 0, 0, 0))
                }
                DanmakuTextStyle.CLEAN -> {
                    textPaint.clearShadowLayer()
                }
            }
        }

        val canvas = drawContext.canvas.nativeCanvas
        val alphaShift = m.alphaByte shl 24
        val allowColor = config.allowColor
        val maxVisible = m.maxVisibleCount
        val lineHeight = m.lineHeightPx
        val areaTop = m.areaTopPx
        val bottomMaxLanes = minOf(m.maxFixedLanes, 4)

        var rendered = 0
        var idx = lo
        while (idx < list.size && rendered < maxVisible) {
            val scheduled = list[idx]
            idx++
            val dm = scheduled.item
            if (dm.timeMs > maxTime) break

            val elapsed = currentPosMs - dm.timeMs
            if (elapsed < 0.0) continue

            val textWidth = widthCache.get(dm.text) ?: textPaint.measureText(dm.text).also {
                widthCache.put(dm.text, it)
            }
            val rgb = if (allowColor) (dm.colorRgb and 0xFFFFFF) else 0xFFFFFF
            textPaint.color = alphaShift or rgb

            when (dm.mode) {
                5 -> { // Top fixed inside active area
                    if (elapsed > fixedDurationMs) continue
                    val x = ((w - textWidth) * 0.5f).coerceAtLeast(8f)
                    val y = areaTop + lineHeight * (scheduled.lane + 1)
                    canvas.drawText(dm.text, x, y, textPaint)
                    rendered++
                }
                4 -> { // Bottom fixed anchored gently above bottom edge / subtitles
                    if (elapsed > fixedDurationMs) continue
                    val x = ((w - textWidth) * 0.5f).coerceAtLeast(8f)
                    val bottomPad = if (isPortraitFull) h * 0.16f else lineHeight * 0.25f
                    val y = h - bottomPad - lineHeight * (scheduled.lane % bottomMaxLanes)
                    canvas.drawText(dm.text, x, y, textPaint)
                    rendered++
                }
                else -> { // Smooth sub-pixel right -> left scroll inside exact configured area
                    val progress = (elapsed / scrollDurationMs).toFloat()
                    if (progress !in 0f..1f) continue
                    val x = w - progress * (w + textWidth)
                    val y = areaTop + lineHeight * (scheduled.lane + 1)
                    canvas.drawText(dm.text, x, y, textPaint)
                    rendered++
                }
            }
        }
    }
}
