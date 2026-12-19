package com.bilicache.app.ui.player

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Immutable video surface transform state for Bilibili-style two-finger pinch-to-zoom,
 * pan, and free manual rotation.
 *
 * Keeps [rawRotationDeg] continuous so magnetic cardinal snapping never traps the user
 * when twisting smoothly past 0° / ±90° / 180°.
 */
@Immutable
data class VideoTransformState(
    val scale: Float = 1f,
    val rawRotationDeg: Float = 0f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f
) {
    val effectiveRotationDeg: Float
        get() = VideoTransformHelper.snapCardinalAngleDeg(rawRotationDeg).first

    val isModified: Boolean
        get() = abs(scale - 1f) > 0.03f ||
            abs(effectiveRotationDeg) > 1.5f ||
            abs(offsetX) > 6f ||
            abs(offsetY) > 6f
}

internal object VideoTransformHelper {
    const val MIN_SCALE = 0.5f
    const val MAX_SCALE = 4.0f
    const val SNAP_THRESHOLD_DEG = 6f
    private val CARDINAL_ANGLES = floatArrayOf(0f, 90f, -90f, 180f, -180f)

    /** Normalizes any angle into (-180f, 180f]. */
    fun normalizeAngleDeg(deg: Float): Float {
        var r = deg % 360f
        if (r > 180f) r -= 360f
        if (r <= -180f) r += 360f
        // Avoid displaying -0f
        return if (abs(r) < 0.001f) 0f else r
    }

    /**
     * Returns (displayAngleDeg, isSnapped) with magnetic detent near 0°, ±90°, and 180°.
     */
    fun snapCardinalAngleDeg(rawDeg: Float): Pair<Float, Boolean> {
        val norm = normalizeAngleDeg(rawDeg)
        for (cardinal in CARDINAL_ANGLES) {
            if (abs(norm - cardinal) <= SNAP_THRESHOLD_DEG) {
                val canonical = if (cardinal == -180f) 180f else cardinal
                return canonical to true
            }
        }
        return norm to false
    }

    fun applyDelta(
        current: VideoTransformState,
        zoomChange: Float,
        panChangeX: Float,
        panChangeY: Float,
        rotationChangeDeg: Float,
        containerWidthPx: Float,
        containerHeightPx: Float
    ): VideoTransformState {
        val nextScale = (current.scale * zoomChange).coerceIn(MIN_SCALE, MAX_SCALE)
        val nextRawRot = normalizeAngleDeg(current.rawRotationDeg + rotationChangeDeg)
        val effectiveRot = snapCardinalAngleDeg(nextRawRot).first

        val safeW = containerWidthPx.coerceAtLeast(1f)
        val safeH = containerHeightPx.coerceAtLeast(1f)

        // Allow generous panning while zoomed or rotated, while gently pulling back inside bounds when zoomed out
        val rotationAllowance = if (abs(effectiveRot) > 12f) 0.35f else 0f
        val maxPanX = maxOf((nextScale - 1f) * safeW * 0.65f, safeW * rotationAllowance).coerceAtLeast(0f)
        val maxPanY = maxOf((nextScale - 1f) * safeH * 0.65f, safeH * rotationAllowance).coerceAtLeast(0f)

        val nextOffsetX = if (maxPanX == 0f) 0f else (current.offsetX + panChangeX).coerceIn(-maxPanX, maxPanX)
        val nextOffsetY = if (maxPanY == 0f) 0f else (current.offsetY + panChangeY).coerceIn(-maxPanY, maxPanY)

        return VideoTransformState(
            scale = nextScale,
            rawRotationDeg = nextRawRot,
            offsetX = nextOffsetX,
            offsetY = nextOffsetY
        )
    }

    fun formatHud(state: VideoTransformState): String {
        val pct = (state.scale * 100f).roundToInt()
        val rot = state.effectiveRotationDeg.roundToInt()
        val hasScale = abs(state.scale - 1f) > 0.02f
        val hasRot = abs(rot) >= 1
        return when {
            hasScale && hasRot -> "$pct% · ${rot}°"
            hasRot -> "旋转 ${rot}°"
            else -> "$pct%"
        }
    }
}

/**
 * Priority multi-touch transform detector running on [PointerEventPass.Initial]:
 * - Single-finger events pass through completely untouched (tap, double-tap, long-press 2x,
 *   brightness/volume, horizontal seek, and vertical swipe all keep working!).
 * - The moment 2+ fingers touch down, this layer claims and consumes all events until ALL
 *   fingers lift, preventing phantom single-finger drags or taps after releasing a pinch.
 */
fun Modifier.videoTransformPointerInput(
    enabled: Boolean,
    getState: () -> VideoTransformState,
    onStateChange: (VideoTransformState) -> Unit,
    onTransformingChanged: (Boolean) -> Unit,
    onHudUpdate: (String?) -> Unit
): Modifier = composed {
    val haptic = LocalHapticFeedback.current
    val latestEnabled by rememberUpdatedState(enabled)
    val latestGetState by rememberUpdatedState(getState)
    val latestOnStateChange by rememberUpdatedState(onStateChange)
    val latestOnTransformingChanged by rememberUpdatedState(onTransformingChanged)
    val latestOnHudUpdate by rememberUpdatedState(onHudUpdate)

    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var multiTouchActive = false
            var hadPreviousMultiSample = false
            var lastSnappedAngle: Float? = null

            try {
                while (true) {
                    val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                    val pressedCount = event.changes.count { it.pressed }
                    if (pressedCount == 0) break

                    if (!latestEnabled) {
                        if (multiTouchActive) {
                            multiTouchActive = false
                            latestOnTransformingChanged(false)
                            latestOnHudUpdate(null)
                        }
                        continue
                    }

                    if (pressedCount >= 2 || multiTouchActive) {
                        if (!multiTouchActive) {
                            multiTouchActive = true
                            hadPreviousMultiSample = false
                            lastSnappedAngle = VideoTransformHelper.snapCardinalAngleDeg(
                                latestGetState().rawRotationDeg
                            ).let { (angle, snapped) -> if (snapped) angle else null }
                            latestOnTransformingChanged(true)
                        }

                        if (pressedCount >= 2) {
                            if (hadPreviousMultiSample) {
                                val zoom = event.calculateZoom()
                                val pan = event.calculatePan()
                                val rot = event.calculateRotation()
                                val hasMeaningfulDelta =
                                    abs(zoom - 1f) > 0.002f ||
                                        abs(rot) > 0.1f ||
                                        abs(pan.x) > 0.4f ||
                                        abs(pan.y) > 0.4f
                                if (hasMeaningfulDelta) {
                                    val updated = VideoTransformHelper.applyDelta(
                                        current = latestGetState(),
                                        zoomChange = zoom,
                                        panChangeX = pan.x,
                                        panChangeY = pan.y,
                                        rotationChangeDeg = rot,
                                        containerWidthPx = size.width.toFloat(),
                                        containerHeightPx = size.height.toFloat()
                                    )
                                    val (snappedDeg, snapped) = VideoTransformHelper.snapCardinalAngleDeg(updated.rawRotationDeg)
                                    if (snapped && snappedDeg != lastSnappedAngle) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        lastSnappedAngle = snappedDeg
                                    } else if (!snapped) {
                                        lastSnappedAngle = null
                                    }
                                    latestOnStateChange(updated)
                                    latestOnHudUpdate(VideoTransformHelper.formatHud(updated))
                                }
                            } else {
                                hadPreviousMultiSample = true
                            }
                        } else {
                            // Wait cleanly until all fingers lift so releasing 1 finger doesn't jump or trigger a swipe
                            hadPreviousMultiSample = false
                        }

                        event.changes.forEach { it.consume() }
                    }
                }
            } finally {
                if (multiTouchActive) {
                    latestOnTransformingChanged(false)
                    latestOnHudUpdate(null)
                }
            }
        }
    }
}
