package com.bilicache.app.ui.player

import android.graphics.Paint
import android.graphics.Typeface
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import com.bilicache.app.data.model.DanmakuItem

/**
 * High-FPS Canvas renderer for cached Bilibili XML danmaku.
 * Reads playback clock strictly inside Draw scope (zero Compose recompositions!)
 * and caches text width measurements in an LruCache to avoid repeated measureText() per frame.
 */
@Composable
fun DanmakuOverlay(
    danmakus: List<DanmakuItem>,
    posProvider: () -> Long,
    visible: Boolean,
    modifier: Modifier = Modifier
) {
    if (!visible || danmakus.isEmpty()) return

    val fillPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
        }
    }
    val strokePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
            style = Paint.Style.STROKE
            color = android.graphics.Color.argb(200, 0, 0, 0)
            strokeWidth = 3.0f
        }
    }
    val widthCache = remember { LruCache<String, Float>(400) }
    val lastTextSizeHolder = remember { FloatArray(1) }

    Canvas(modifier = modifier.fillMaxSize()) {
        val currentPosMs = posProvider()
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val scrollDurationMs = 7500L
        val fixedDurationMs = 4000L
        val minTime = currentPosMs - scrollDurationMs
        val maxTime = currentPosMs

        var lo = 0
        var hi = danmakus.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (danmakus[mid].timeMs < minTime) lo = mid + 1 else hi = mid
        }

        val textSizePx = (h * 0.068f).coerceIn(24f, 44f)
        if (lastTextSizeHolder[0] != textSizePx) {
            lastTextSizeHolder[0] = textSizePx
            fillPaint.textSize = textSizePx
            strokePaint.textSize = textSizePx
            widthCache.evictAll()
        }
        val lineHeight = textSizePx * 1.28f
        val maxLanes = ((h * 0.72f) / lineHeight).toInt().coerceAtLeast(3)

        var rendered = 0
        var topLane = 0
        var bottomLane = 0
        val canvas = drawContext.canvas.nativeCanvas

        var idx = lo
        while (idx < danmakus.size && rendered < 40) {
            val dm = danmakus[idx]
            idx++
            if (dm.timeMs > maxTime) break

            val elapsed = currentPosMs - dm.timeMs
            if (elapsed < 0L) continue

            val color = (0xE6 shl 24) or (dm.colorRgb and 0xFFFFFF)
            fillPaint.color = color
            val textWidth = widthCache.get(dm.text) ?: fillPaint.measureText(dm.text).also {
                widthCache.put(dm.text, it)
            }

            when (dm.mode) {
                5 -> {
                    if (elapsed > fixedDurationMs) continue
                    val x = ((w - textWidth) / 2f).coerceAtLeast(8f)
                    val y = lineHeight * (topLane % maxLanes + 1)
                    topLane++
                    canvas.drawText(dm.text, x, y, strokePaint)
                    canvas.drawText(dm.text, x, y, fillPaint)
                    rendered++
                }
                4 -> {
                    if (elapsed > fixedDurationMs) continue
                    val x = ((w - textWidth) / 2f).coerceAtLeast(8f)
                    val y = h - lineHeight * (bottomLane % 3 + 1)
                    bottomLane++
                    canvas.drawText(dm.text, x, y, strokePaint)
                    canvas.drawText(dm.text, x, y, fillPaint)
                    rendered++
                }
                else -> {
                    val progress = elapsed.toFloat() / scrollDurationMs.toFloat()
                    if (progress !in 0f..1f) continue
                    val x = w - progress * (w + textWidth)
                    val lane = (idx * 7) % maxLanes
                    val y = lineHeight * (lane + 1)
                    canvas.drawText(dm.text, x, y, strokePaint)
                    canvas.drawText(dm.text, x, y, fillPaint)
                    rendered++
                }
            }
        }
    }
}
