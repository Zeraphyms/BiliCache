package com.bilicache.app.ui.player

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PauseCircleOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.exoplayer.ExoPlayer
import coil.compose.AsyncImage
import com.bilicache.app.data.cache.PlaybackEndBehavior
import com.bilicache.app.data.cache.PortraitActionBarStyle
import com.bilicache.app.data.db.CachedVideoEntity
import com.bilicache.app.ui.components.buildThumbRequest
import com.bilicache.app.ui.theme.BiliPink
import com.bilicache.app.util.FormatUtils
import kotlin.math.abs
import kotlin.math.roundToInt

private val portraitActionIconSize = 30.dp
private val portraitAvatarSize = 38.dp
private val portraitDanmakuIconSize = 34.dp

enum class PlayerViewMode {
    STANDARD,
    PORTRAIT_FULL,
    LANDSCAPE_FULL
}

enum class OnEndedAction {
    LOOP_CURRENT,
    PLAY_NEXT,
    PAUSE_AT_END
}

internal enum class PortraitDoubleTapZone {
    LEFT,
    CENTER,
    RIGHT
}

internal object PortraitModeHelper {

    fun resolveOnEndedAction(
        behavior: PlaybackEndBehavior,
        hasNextVideo: Boolean
    ): OnEndedAction {
        return when (behavior) {
            PlaybackEndBehavior.LOOP -> OnEndedAction.LOOP_CURRENT
            PlaybackEndBehavior.AUTO_NEXT -> if (hasNextVideo) OnEndedAction.PLAY_NEXT else OnEndedAction.PAUSE_AT_END
            PlaybackEndBehavior.PAUSE -> OnEndedAction.PAUSE_AT_END
        }
    }

    fun isPortraitAspect(width: Int, height: Int): Boolean {
        return width > 0 && height > 0 && height > width
    }

    fun initialModeForVideo(
        width: Int,
        height: Int,
        autoVerticalEnabled: Boolean
    ): PlayerViewMode {
        return if (autoVerticalEnabled && isPortraitAspect(width, height)) {
            PlayerViewMode.PORTRAIT_FULL
        } else {
            PlayerViewMode.STANDARD
        }
    }

    /**
     * Avoid restoring a playback position saved right at the end of the video,
     * which otherwise jumps straight to STATE_ENDED / instant loop on reopen.
     */
    fun shouldRestoreSavedPosition(savedPosMs: Long, durationSec: Int): Boolean {
        if (savedPosMs <= 3000L) return false
        val knownDurMs = durationSec.toLong() * 1000L
        return knownDurMs <= 0L || savedPosMs < knownDurMs - 3000L
    }

    fun resolveNeighborBvid(
        orderedBvids: List<String>,
        currentBvid: String,
        step: Int
    ): String? {
        if (orderedBvids.size <= 1 || step == 0) return null
        val curIdx = orderedBvids.indexOf(currentBvid)
        if (curIdx < 0) return null
        val targetIdx = curIdx + step
        return orderedBvids.getOrNull(targetIdx)
    }

    fun mergeSessionPlaylistOrder(
        currentOrder: List<String>,
        liveLibraryBvids: List<String>
    ): List<String> {
        if (liveLibraryBvids.isEmpty()) return emptyList()
        if (currentOrder.isEmpty()) return liveLibraryBvids.distinct()
        val liveSet = liveLibraryBvids.toHashSet()
        val kept = currentOrder.filter { it in liveSet }
        val keptSet = kept.toHashSet()
        val appended = liveLibraryBvids.filter { it !in keptSet }.distinct()
        return kept + appended
    }

    /**
     * Classifies a portrait-mode single-finger drag using CUMULATIVE displacement
     * (never per-frame delta, which freezes gestures on 90/120/144Hz screens!)
     * and the initial touch-down X coordinate:
     * - 0 = undecided yet
     * - 1 = horizontal precision seek
     * - 2 = left-edge brightness (outer 15% when swipe enabled, left 50% otherwise)
     * - 3 = right-edge volume (outer 15% when swipe enabled, right 50% otherwise)
     * - 4 = vertical swipe prev/next cached video (middle 70%!)
     */
    fun classifyPortraitDrag(
        totalDx: Float,
        totalDy: Float,
        touchSlopPx: Float,
        startXFrac: Float,
        canSwipeLibrary: Boolean
    ): Int {
        val absX = abs(totalDx)
        val absY = abs(totalDy)
        val centerZone = canSwipeLibrary && startXFrac in 0.15f..0.85f
        val threshold = if (centerZone) {
            (touchSlopPx * 0.7f).coerceAtLeast(3f)
        } else {
            touchSlopPx.coerceAtLeast(4f)
        }
        if (absX < threshold && absY < threshold) return 0
        if (absX > absY * 1.15f) return 1
        return when {
            centerZone -> 4
            startXFrac < 0.5f -> 2
            else -> 3
        }
    }

    /**
     * Keeps the double-tap zones aligned with the portrait drag zones shown to the user:
     * the outer 15% on either side seeks, while the middle 70% toggles the HUD.
     */
    fun classifyDoubleTapZone(xFraction: Float): PortraitDoubleTapZone {
        val x = xFraction.coerceIn(0f, 1f)
        return when {
            x < 0.15f -> PortraitDoubleTapZone.LEFT
            x > 0.85f -> PortraitDoubleTapZone.RIGHT
            else -> PortraitDoubleTapZone.CENTER
        }
    }

    fun isLongPressSpeedZone(xFraction: Float, sideBoundaryFraction: Float = 0.15f): Boolean {
        val x = xFraction.coerceIn(0f, 1f)
        val boundary = sideBoundaryFraction.coerceIn(0.01f, 0.49f)
        return x < boundary || x > 1f - boundary
    }

    /**
     * Resolves a completed vertical swipe into:
     * - +1 (swiped UP -> next video)
     * - -1 (swiped DOWN -> previous video)
     * -  0 (cancel)
     * Triggers on either comfortable drag distance OR quick short flick velocity.
     */
    fun resolveVerticalSwipeStep(
        totalDragY: Float,
        durationMs: Long,
        swipeThresholdPx: Float,
        minFlickDistancePx: Float,
        minFlickVelocityPxPerSec: Float
    ): Int {
        val absY = abs(totalDragY)
        val passedDistance = absY >= swipeThresholdPx
        val safeDurMs = durationMs.coerceAtLeast(16L)
        val velocityPxPerSec = (absY / safeDurMs.toFloat()) * 1000f
        val passedFlick = absY >= minFlickDistancePx && velocityPxPerSec >= minFlickVelocityPxPerSec
        if (!passedDistance && !passedFlick) return 0
        return if (totalDragY < 0f) +1 else -1
    }

    fun formatSeekDeltaHud(targetMs: Long, startMs: Long, durationMs: Long): String {
        val safeDur = durationMs.coerceAtLeast(1L)
        val clamped = targetMs.coerceIn(0L, safeDur)
        val deltaSec = ((clamped - startMs) / 1000L).toInt()
        val deltaLabel = when {
            deltaSec > 0 -> "  (+${deltaSec}s)"
            deltaSec < 0 -> "  (${deltaSec}s)"
            else -> ""
        }
        return "${FormatUtils.formatDurationMs(clamped)} / ${FormatUtils.formatDurationMs(safeDur)}$deltaLabel"
    }
}

private val crispOverlayShadow = Shadow(
    color = Color.Black.copy(alpha = 0.78f),
    offset = Offset(0f, 1.5f),
    blurRadius = 6f
)

/**
 * Enhanced touch gesture layer for portrait fullscreen mode:
 * - Single tap: toggle Story HUD / clean cinema mode
 * - Double tap: outer 15% left/right -10s/+10s, middle 70% toggles the HUD
 * - Long press on either outer side: temporary 2.0x speed fast-forward
 *   (release restores previous speed!)
 * - Horizontal drag: precision seek with delta readout
 * - Vertical drag: outer 15% left = brightness, outer 15% right = volume,
 *   middle 70% swipe up/down (or quick flick!) = next/previous cached video in offline library!
 */
@Composable
fun PortraitGestureLayer(
    context: Context,
    activity: Activity?,
    exoPlayer: ExoPlayer,
    clock: PlaybackClockState,
    hasPrevVideo: Boolean,
    hasNextVideo: Boolean,
    isTransforming: Boolean,
    onSingleTap: () -> Unit,
    onCenterDoubleTap: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onLongPressSpeedStart: () -> Unit,
    onLongPressSpeedEnd: () -> Unit,
    onVerticalSwipeDrag: (totalDragY: Float) -> Unit,
    onVerticalSwipeRelease: (totalDragY: Float, durationMs: Long) -> Unit,
    onVerticalSwipeCancel: () -> Unit,
    onHudUpdate: (String?) -> Unit,
    onTransientHudUpdate: (String) -> Unit
) {
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val dragClassifySlopPx = with(density) { 6.dp.toPx() }
    val boundaryHintPx = with(density) { 18.dp.toPx() }

    val latestOnSingleTap by rememberUpdatedState(onSingleTap)
    val latestOnCenterDoubleTap by rememberUpdatedState(onCenterDoubleTap)
    val latestOnTogglePlay by rememberUpdatedState(onTogglePlay)
    val latestOnSeekTo by rememberUpdatedState(onSeekTo)
    val latestOnSpeedStart by rememberUpdatedState(onLongPressSpeedStart)
    val latestOnSpeedEnd by rememberUpdatedState(onLongPressSpeedEnd)
    val latestOnVerticalSwipeDrag by rememberUpdatedState(onVerticalSwipeDrag)
    val latestOnVerticalSwipeRelease by rememberUpdatedState(onVerticalSwipeRelease)
    val latestOnVerticalSwipeCancel by rememberUpdatedState(onVerticalSwipeCancel)
    val latestOnHudUpdate by rememberUpdatedState(onHudUpdate)
    val latestOnTransientHudUpdate by rememberUpdatedState(onTransientHudUpdate)
    val latestHasPrev by rememberUpdatedState(hasPrevVideo)
    val latestHasNext by rememberUpdatedState(hasNextVideo)
    val latestIsTransforming by rememberUpdatedState(isTransforming)

    // 0=none, 1=seek, 2=brightness, 3=volume, 4=swipe video
    var dragMode by remember { mutableIntStateOf(0) }
    var dragStartX by remember { mutableFloatStateOf(0f) }
    var totalDragX by remember { mutableFloatStateOf(0f) }
    var totalDragY by remember { mutableFloatStateOf(0f) }
    var seekStartMs by remember { mutableLongStateOf(0L) }
    var seekTargetMs by remember { mutableLongStateOf(0L) }
    var startBrightness by remember { mutableFloatStateOf(0.5f) }
    var startVolume by remember { mutableFloatStateOf(0.5f) }
    var longPressBoosted by remember { mutableStateOf(false) }
    var dragStartUptimeMs by remember { mutableLongStateOf(0L) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        try {
                            tryAwaitRelease()
                        } finally {
                            if (longPressBoosted) {
                                longPressBoosted = false
                                latestOnSpeedEnd()
                            }
                        }
                    },
                    onTap = { latestOnSingleTap() },
                    onLongPress = { offset ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        if (!PortraitModeHelper.isLongPressSpeedZone(offset.x / w)) return@detectTapGestures
                        longPressBoosted = true
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        latestOnSpeedStart()
                    },
                    onDoubleTap = { offset ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val cur = exoPlayer.currentPosition.coerceAtLeast(0L)
                        val dur = exoPlayer.duration.coerceAtLeast(1L)
                        when (PortraitModeHelper.classifyDoubleTapZone(offset.x / w)) {
                            PortraitDoubleTapZone.LEFT -> {
                                val next = (cur - 10_000L).coerceAtLeast(0L)
                                latestOnSeekTo(next)
                                latestOnTransientHudUpdate("快退 10s · ${FormatUtils.formatDurationMs(next)}")
                            }
                            PortraitDoubleTapZone.RIGHT -> {
                                val next = (cur + 10_000L).coerceAtMost(dur)
                                latestOnSeekTo(next)
                                latestOnTransientHudUpdate("快进 10s · ${FormatUtils.formatDurationMs(next)}")
                            }
                            PortraitDoubleTapZone.CENTER -> latestOnCenterDoubleTap()
                        }
                    }
                )
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { startOffset ->
                        dragMode = 0
                        dragStartX = startOffset.x
                        totalDragX = 0f
                        totalDragY = 0f
                        dragStartUptimeMs = SystemClock.uptimeMillis()
                        seekStartMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                        seekTargetMs = seekStartMs
                        val attrs = activity?.window?.attributes
                        startBrightness = (attrs?.screenBrightness ?: 0.5f).let { if (it < 0f) 0.5f else it }
                        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                        val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                        startVolume = curVol.toFloat() / maxVol.toFloat()
                    },
                    onDrag = { change, dragAmount ->
                        if (longPressBoosted || latestIsTransforming) {
                            dragMode = 0
                            totalDragX = 0f
                            totalDragY = 0f
                            return@detectDragGestures
                        }
                        change.consume()
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        totalDragX += dragAmount.x
                        totalDragY += dragAmount.y
                        if (dragMode == 0) {
                            val canSwipeLibrary = latestHasPrev || latestHasNext
                            dragMode = PortraitModeHelper.classifyPortraitDrag(
                                totalDx = totalDragX,
                                totalDy = totalDragY,
                                touchSlopPx = dragClassifySlopPx,
                                startXFrac = (dragStartX / w).coerceIn(0f, 1f),
                                canSwipeLibrary = canSwipeLibrary
                            )
                        }
                        when (dragMode) {
                            1 -> {
                                val dur = exoPlayer.duration.coerceAtLeast(clock.durationMs).coerceAtLeast(1L)
                                val deltaMs = ((dragAmount.x / w) * 90_000L).toLong()
                                seekTargetMs = (seekTargetMs + deltaMs).coerceIn(0L, dur)
                                latestOnHudUpdate(PortraitModeHelper.formatSeekDeltaHud(seekTargetMs, seekStartMs, dur))
                            }
                            2 -> {
                                startBrightness = (startBrightness - dragAmount.y / h).coerceIn(0.05f, 1f)
                                activity?.window?.let { win ->
                                    val lp = win.attributes
                                    lp.screenBrightness = startBrightness
                                    win.attributes = lp
                                }
                                latestOnHudUpdate("亮度 ${(startBrightness * 100).toInt()}%")
                            }
                            3 -> {
                                startVolume = (startVolume - dragAmount.y / h).coerceIn(0f, 1f)
                                val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (startVolume * maxVol).toInt(), 0)
                                latestOnHudUpdate("音量 ${(startVolume * 100).toInt()}%")
                            }
                            4 -> {
                                latestOnVerticalSwipeDrag(totalDragY)
                                if (abs(totalDragY) <= boundaryHintPx) latestOnHudUpdate(null)
                            }
                        }
                    },
                    onDragEnd = {
                        if (!latestIsTransforming) {
                            when (dragMode) {
                                1 -> latestOnSeekTo(seekTargetMs)
                                4 -> {
                                    latestOnVerticalSwipeRelease(
                                        totalDragY,
                                        (SystemClock.uptimeMillis() - dragStartUptimeMs).coerceAtLeast(1L)
                                    )
                                }
                            }
                        }
                        dragMode = 0
                        totalDragX = 0f
                        totalDragY = 0f
                        if (!latestIsTransforming) latestOnHudUpdate(null)
                    },
                    onDragCancel = {
                        if (dragMode == 4) latestOnVerticalSwipeCancel()
                        dragMode = 0
                        totalDragX = 0f
                        totalDragY = 0f
                        if (!latestIsTransforming) latestOnHudUpdate(null)
                    }
                )
            }
    )
}

/**
 * Bilibili Story-style vertical fullscreen HUD with upgrades:
 * - Entire top row collapsed into one clean expandable settings button at the top-right corner
 *   (houses mode switches, queue index, danmaku toggle & settings, speed, and playback-end behavior)
 * - Bottom action row (UP avatar, likes, danmaku, comments, landscape)
 * - Bottom-left expandable title & UP info with crisp drop shadow
 * - Interactive progress bar above the bottom action row with a Bilibili TV-shaped thumb
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PortraitPlayerOverlay(
    video: CachedVideoEntity?,
    ownerAvatarModel: Any?,
    qualityBadge: String,
    totalCachedComments: Int,
    queueLabel: String?,
    isPlaying: Boolean,
    isLongPress2x: Boolean,
    controlsVisible: Boolean,
    menuExpanded: Boolean,
    onMenuExpandedChange: (Boolean) -> Unit,
    clock: PlaybackClockState,
    playbackSpeed: Float,
    playbackEndBehavior: PlaybackEndBehavior,
    actionBarStyle: PortraitActionBarStyle,
    showDanmaku: Boolean,
    hasDanmaku: Boolean,
    onExitToStandard: () -> Unit,
    onSwitchToLandscape: () -> Unit,
    onSelectEndBehavior: (PlaybackEndBehavior) -> Unit,
    onActionBarStyleChange: (PortraitActionBarStyle) -> Unit,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleDanmaku: () -> Unit,
    onOpenDanmakuSettings: () -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onOpenComments: () -> Unit
) {
    val context = LocalContext.current
    var titleExpanded by remember(video?.bvid) { mutableStateOf(false) }
    val avatarReq = remember(ownerAvatarModel) { buildThumbRequest(context, ownerAvatarModel, 128) }

    Box(modifier = Modifier.fillMaxSize()) {
        // Long-press 2.0x speed indicator pill (cleanly centered near top with no top-bar clutter)
        AnimatedVisibility(
            visible = isLongPress2x,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 12.dp)
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .border(1.dp, BiliPink.copy(alpha = 0.85f), RoundedCornerShape(18.dp))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.FastForward, contentDescription = null, tint = BiliPink, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("2.0x 倍速快进中", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }

        // Main Story HUD (toggleable for clean cinema view)
        AnimatedVisibility(
            visible = controlsVisible || menuExpanded,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Soft bottom gradient scrim for legible title & UP info (no heavy top bar scrim!)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(250.dp)
                        .align(Alignment.BottomCenter)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f))))
                )

                // Bare top-right expandable settings icon (no circle or white ring, subtle dark shadow for bright frames)
                IconButton(
                    onClick = { onMenuExpandedChange(!menuExpanded) },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(top = 6.dp, end = 6.dp)
                        .size(40.dp)
                ) {
                    val iconVec = if (menuExpanded) Icons.Default.Close else Icons.Default.MoreVert
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = iconVec,
                            contentDescription = null,
                            tint = Color.Black.copy(alpha = 0.45f),
                            modifier = Modifier
                                .offset(y = 1.dp)
                                .size(24.dp)
                        )
                        Icon(
                            imageVector = iconVec,
                            contentDescription = if (menuExpanded) "收起设置" else "展开播放设置",
                            tint = Color.White.copy(alpha = 0.94f),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                // Bottom-left Video Info Block
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .navigationBarsPadding()
                        .padding(start = 14.dp, end = 14.dp, bottom = 96.dp)
                        .clickable { titleExpanded = !titleExpanded },
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "@${video?.ownerName?.ifBlank { "UP主" } ?: "UP主"}",
                            style = TextStyle(
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                shadow = crispOverlayShadow
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (qualityBadge.isNotBlank()) {
                            Text(
                                text = qualityBadge,
                                color = Color.White,
                                fontSize = 10.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(BiliPink.copy(alpha = 0.85f))
                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                    Text(
                        text = video?.title.orEmpty(),
                        style = TextStyle(
                            color = Color.White,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            shadow = crispOverlayShadow
                        ),
                        maxLines = if (titleExpanded) 5 else 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (titleExpanded && !video?.desc.isNullOrBlank()) {
                        Text(
                            text = video?.desc.orEmpty(),
                            style = TextStyle(
                                color = Color.White.copy(alpha = 0.82f),
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                shadow = crispOverlayShadow
                            ),
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    val hintParts = buildList {
                        add("离线$totalCachedComments 评")
                        add("双指缩放/旋转")
                        if (!queueLabel.isNullOrBlank()) add("上下滑切视频")
                    }
                    Text(
                        text = hintParts.joinToString(" · "),
                        style = TextStyle(
                            color = Color.White.copy(alpha = 0.68f),
                            fontSize = 10.sp,
                            shadow = crispOverlayShadow
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

            }
        }

        // Tap-outside scrim & expandable frosted dark settings panel anchored under top-right button
        if (menuExpanded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onMenuExpandedChange(false) }
                    )
            )
        }

        AnimatedVisibility(
            visible = menuExpanded,
            enter = fadeIn() + expandVertically(expandFrom = Alignment.Top),
            exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Top),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 50.dp, end = 12.dp)
        ) {
            Surface(
                modifier = Modifier
                    .width(256.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    ),
                shape = RoundedCornerShape(16.dp),
                color = Color(0xFF1A1A1F).copy(alpha = 0.91f),
                border = androidx.compose.foundation.BorderStroke(0.8.dp, Color.White.copy(alpha = 0.14f))
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(11.dp)
                ) {
                    // Header: mode switches + optional queue index
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        GlassMenuChip(
                            label = "常规模式",
                            icon = Icons.AutoMirrored.Filled.ArrowBack,
                            active = false,
                            onClick = {
                                onMenuExpandedChange(false)
                                onExitToStandard()
                            }
                        )
                        GlassMenuChip(
                            label = "横屏",
                            icon = Icons.Default.ScreenRotation,
                            active = false,
                            onClick = {
                                onMenuExpandedChange(false)
                                onSwitchToLandscape()
                            }
                        )
                        Spacer(Modifier.weight(1f))
                        if (!queueLabel.isNullOrBlank()) {
                            Text(
                                text = queueLabel,
                                color = Color.White.copy(alpha = 0.65f),
                                fontSize = 11.sp
                            )
                        }
                    }

                    HorizontalDivider(color = Color.White.copy(alpha = 0.10f), thickness = 0.6.dp)
                    Text("竖屏操作栏", color = Color.White.copy(alpha = 0.60f), fontSize = 11.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PortraitActionBarStyle.entries.forEach { style ->
                            GlassMenuChip(
                                label = style.label,
                                active = actionBarStyle == style,
                                onClick = { onActionBarStyleChange(style) }
                            )
                        }
                    }

                    if (hasDanmaku) {
                        HorizontalDivider(color = Color.White.copy(alpha = 0.10f), thickness = 0.6.dp)
                        Text("弹幕", color = Color.White.copy(alpha = 0.60f), fontSize = 11.sp)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            GlassMenuChip(
                                label = if (showDanmaku) "弹幕开" else "弹幕关",
                                active = showDanmaku,
                                onClick = onToggleDanmaku,
                                modifier = Modifier.weight(1f)
                            )
                            GlassMenuChip(
                                label = "布局设置",
                                icon = Icons.Default.Tune,
                                active = false,
                                onClick = {
                                    onMenuExpandedChange(false)
                                    onOpenDanmakuSettings()
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    HorizontalDivider(color = Color.White.copy(alpha = 0.10f), thickness = 0.6.dp)
                    Text("倍速", color = Color.White.copy(alpha = 0.60f), fontSize = 11.sp)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { spd ->
                            val speedLabel = if (spd == 1.0f) "1x" else if (spd == 2.0f) "2x" else "${spd}x"
                            GlassMenuChip(
                                label = speedLabel,
                                active = playbackSpeed == spd,
                                onClick = { onSelectSpeed(spd) }
                            )
                        }
                    }

                    HorizontalDivider(color = Color.White.copy(alpha = 0.10f), thickness = 0.6.dp)
                    Text("播完后", color = Color.White.copy(alpha = 0.60f), fontSize = 11.sp)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(
                            Triple(PlaybackEndBehavior.LOOP, Icons.Default.RepeatOne, "自动重播"),
                            Triple(PlaybackEndBehavior.AUTO_NEXT, Icons.Default.SkipNext, "自动刷下一个"),
                            Triple(PlaybackEndBehavior.PAUSE, Icons.Default.PauseCircleOutline, "播完自动暂停")
                        ).forEach { (behavior, icon, label) ->
                            val selected = playbackEndBehavior == behavior
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) Color.White.copy(alpha = 0.14f) else Color.Transparent)
                                    .clickable {
                                        onSelectEndBehavior(behavior)
                                        onMenuExpandedChange(false)
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = if (selected) Color.White else Color.White.copy(alpha = 0.65f),
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = label,
                                    color = if (selected) Color.White else Color.White.copy(alpha = 0.78f),
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.weight(1f)
                                )
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        tint = Color.White.copy(alpha = 0.92f),
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            // AnimatedVisibility introduces its own layout parent. Keep a Box inside it
            // so the action-bar BoxScope.align modifiers are honored at the correct bounds.
            Box(modifier = Modifier.fillMaxSize()) {
                if (actionBarStyle == PortraitActionBarStyle.BOTTOM) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(start = 8.dp, end = 8.dp, bottom = 1.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        PortraitThinSeekBar(
                            clock = clock,
                            isPlaying = isPlaying,
                            showPlayToggle = false,
                            onTogglePlay = onTogglePlay,
                            onSeek = onSeek,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(1.dp))
                        PortraitBottomActionRow(
                            avatarReq = avatarReq,
                            ownerName = video?.ownerName,
                            likeCount = video?.likeCount ?: 0L,
                            commentCount = totalCachedComments,
                            showDanmaku = showDanmaku,
                            hasDanmaku = hasDanmaku,
                            onAvatarClick = onExitToStandard,
                            onLikeClick = onExitToStandard,
                            onToggleDanmaku = onToggleDanmaku,
                            onOpenComments = onOpenComments,
                            onSwitchToLandscape = onSwitchToLandscape
                        )
                    }
                } else {
                    PortraitThinSeekBar(
                        clock = clock,
                        isPlaying = isPlaying,
                        showPlayToggle = false,
                        onTogglePlay = onTogglePlay,
                        onSeek = onSeek,
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                    )
                    PortraitSideActionRail(
                        avatarReq = avatarReq,
                        ownerName = video?.ownerName,
                        likeCount = video?.likeCount ?: 0L,
                        commentCount = totalCachedComments,
                        showDanmaku = showDanmaku,
                        hasDanmaku = hasDanmaku,
                        onAvatarClick = onExitToStandard,
                        onLikeClick = onExitToStandard,
                        onToggleDanmaku = onToggleDanmaku,
                        onOpenComments = onOpenComments,
                        onSwitchToLandscape = onSwitchToLandscape
                    )
                }
            }
        }
    }
}

@Composable
private fun GlassMenuChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null
) {
    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = if (active) 0.18f else 0.08f))
            .then(
                if (active) {
                    Modifier.border(0.6.dp, Color.White.copy(alpha = 0.36f), RoundedCornerShape(10.dp))
                } else {
                    Modifier
                }
            )
            .clickable { onClick() }
            .padding(horizontal = 9.dp, vertical = 6.dp)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White.copy(alpha = if (active) 0.96f else 0.80f),
                modifier = Modifier.size(13.dp)
            )
            Spacer(Modifier.width(4.dp))
        }
        Text(
            text = label,
            color = Color.White.copy(alpha = if (active) 0.96f else 0.78f),
            fontSize = 11.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun PortraitBottomActionRow(
    avatarReq: Any?,
    ownerName: String?,
    likeCount: Long,
    commentCount: Int,
    showDanmaku: Boolean,
    hasDanmaku: Boolean,
    onAvatarClick: () -> Unit,
    onLikeClick: () -> Unit,
    onToggleDanmaku: () -> Unit,
    onOpenComments: () -> Unit,
    onSwitchToLandscape: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        PortraitBottomActionItem(label = ownerName?.takeIf { it.isNotBlank() } ?: "UP主", onClick = onAvatarClick) {
            Box(
                modifier = Modifier
                    .size(portraitAvatarSize)
                    .clip(CircleShape)
                    .border(1.5.dp, Color.White, CircleShape)
                    .background(Color.DarkGray),
                contentAlignment = Alignment.Center
            ) {
                if (avatarReq != null) {
                    AsyncImage(
                        model = avatarReq,
                        contentDescription = ownerName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        text = ownerName?.take(1)?.ifBlank { "B" } ?: "B",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }
            }
        }

        PortraitBottomActionItem(
            label = FormatUtils.formatCount(likeCount),
            onClick = onLikeClick
        ) {
            Icon(
                imageVector = Icons.Outlined.ThumbUp,
                contentDescription = "点赞数",
                tint = Color.White,
                modifier = Modifier.size(portraitActionIconSize)
            )
        }

        PortraitBottomActionItem(
            label = if (hasDanmaku) {
                if (showDanmaku) "弹幕开" else "弹幕关"
            } else {
                "无弹幕"
            },
            onClick = onToggleDanmaku,
            enabled = hasDanmaku
        ) {
            BiliDanmakuIcon(active = showDanmaku && hasDanmaku)
        }

        PortraitBottomActionItem(
            label = if (commentCount > 0) FormatUtils.formatCount(commentCount) else "评论",
            onClick = onOpenComments
        ) {
            Icon(
                imageVector = Icons.Outlined.ChatBubbleOutline,
                contentDescription = "评论区",
                tint = Color.White,
                modifier = Modifier.size(portraitActionIconSize)
            )
        }

        PortraitBottomActionItem(label = "横屏", onClick = onSwitchToLandscape) {
            PortraitFullscreenCornersIcon()
        }
    }
}

@Composable
private fun BoxScope.PortraitSideActionRail(
    avatarReq: Any?,
    ownerName: String?,
    likeCount: Long,
    commentCount: Int,
    showDanmaku: Boolean,
    hasDanmaku: Boolean,
    onAvatarClick: () -> Unit,
    onLikeClick: () -> Unit,
    onToggleDanmaku: () -> Unit,
    onOpenComments: () -> Unit,
    onSwitchToLandscape: () -> Unit
) {
    Column(
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .navigationBarsPadding()
            .padding(end = 0.dp, bottom = 50.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        PortraitBottomActionItem(
            label = ownerName?.takeIf { it.isNotBlank() } ?: "UP主",
            onClick = onAvatarClick,
            modifier = Modifier.width(60.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(portraitAvatarSize)
                    .clip(CircleShape)
                    .border(1.5.dp, Color.White, CircleShape)
                    .background(Color.DarkGray),
                contentAlignment = Alignment.Center
            ) {
                if (avatarReq != null) {
                    AsyncImage(
                        model = avatarReq,
                        contentDescription = ownerName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        text = ownerName?.take(1)?.ifBlank { "B" } ?: "B",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }
            }
        }
        PortraitBottomActionItem(
            label = FormatUtils.formatCount(likeCount),
            onClick = onLikeClick,
            modifier = Modifier.width(60.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.ThumbUp,
                contentDescription = "点赞数",
                tint = Color.White,
                modifier = Modifier.size(portraitActionIconSize)
            )
        }
        PortraitBottomActionItem(
            label = if (hasDanmaku) {
                if (showDanmaku) "弹幕开" else "弹幕关"
            } else {
                "无弹幕"
            },
            onClick = onToggleDanmaku,
            enabled = hasDanmaku,
            modifier = Modifier.width(60.dp)
        ) {
            BiliDanmakuIcon(active = showDanmaku && hasDanmaku)
        }
        PortraitBottomActionItem(
            label = if (commentCount > 0) FormatUtils.formatCount(commentCount) else "评论",
            onClick = onOpenComments,
            modifier = Modifier.width(60.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.ChatBubbleOutline,
                contentDescription = "评论区",
                tint = Color.White,
                modifier = Modifier.size(portraitActionIconSize)
            )
        }
        PortraitBottomActionItem(
            label = "横屏",
            onClick = onSwitchToLandscape,
            modifier = Modifier.width(60.dp)
        ) {
            PortraitFullscreenCornersIcon()
        }
    }
}

@Composable
private fun PortraitBottomActionItem(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier.width(60.dp),
    content: @Composable () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 1.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        Box(
            modifier = Modifier.height(30.dp),
            contentAlignment = Alignment.Center
        ) {
            content()
        }
        Text(
            text = label,
            color = Color.White.copy(alpha = if (enabled) 0.96f else 0.42f),
            fontSize = 9.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            style = TextStyle(shadow = crispOverlayShadow)
        )
    }
}

@Composable
private fun PortraitFullscreenCornersIcon() {
    Canvas(modifier = Modifier.size(portraitActionIconSize)) {
        val stroke = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
        val inset = 4.dp.toPx()
        val arm = 8.dp.toPx()
        drawLine(Color.White, Offset(inset, inset + arm), Offset(inset, inset), stroke.width, stroke.cap)
        drawLine(Color.White, Offset(inset, inset), Offset(inset + arm, inset), stroke.width, stroke.cap)
        drawLine(Color.White, Offset(size.width - inset - arm, size.height - inset), Offset(size.width - inset, size.height - inset), stroke.width, stroke.cap)
        drawLine(Color.White, Offset(size.width - inset, size.height - inset - arm), Offset(size.width - inset, size.height - inset), stroke.width, stroke.cap)
    }
}

@Composable
private fun PortraitThinSeekBar(
    clock: PlaybackClockState,
    isPlaying: Boolean,
    showPlayToggle: Boolean,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var barWidthPx by remember { mutableIntStateOf(1) }

    val durMs = clock.durationMs.coerceAtLeast(1L)
    val displayFraction = if (isDragging) dragFraction else (clock.posMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
    val displayPosMs = (displayFraction * durMs).toLong()
    val trackHeight by animateDpAsState(if (isDragging) 6.dp else 2.5.dp, label = "thin_bar_h")

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (isDragging) {
            Box(
                modifier = Modifier
                    .padding(bottom = 6.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Text(
                    text = "${FormatUtils.formatDurationMs(displayPosMs)} / ${FormatUtils.formatDurationMs(durMs)}",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showPlayToggle) {
                IconButton(
                    onClick = onTogglePlay,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) "暂停" else "播放 / 重播",
                        tint = if (isPlaying) Color.White.copy(alpha = 0.92f) else BiliPink,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(Modifier.width(4.dp))
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(22.dp)
                    .onSizeChanged { barWidthPx = it.width.coerceAtLeast(1) }
                    .pointerInput(durMs) {
                        detectTapGestures { offset ->
                            val frac = (offset.x / barWidthPx.toFloat()).coerceIn(0f, 1f)
                            onSeek((frac * durMs).toLong())
                        }
                    }
                    .pointerInput(durMs) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                isDragging = true
                                dragFraction = (offset.x / barWidthPx.toFloat()).coerceIn(0f, 1f)
                            },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                dragFraction = (change.position.x / barWidthPx.toFloat()).coerceIn(0f, 1f)
                            },
                            onDragEnd = {
                                onSeek((dragFraction * durMs).toLong())
                                isDragging = false
                            },
                            onDragCancel = {
                                isDragging = false
                            }
                        )
                    },
                contentAlignment = Alignment.CenterStart
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(trackHeight)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color.White.copy(alpha = if (isDragging) 0.35f else 0.24f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(displayFraction)
                            .fillMaxHeight()
                            .background(if (isDragging) Color.White else BiliPink)
                    )
                }
                run {
                    val thumbSizeDp = if (isDragging) 25.dp else 21.dp
                    val thumbSizePx = with(LocalDensity.current) { thumbSizeDp.toPx() }
                    val thumbOffsetX = ((barWidthPx * displayFraction) - thumbSizePx * 0.5f)
                        .roundToInt()
                        .coerceIn(0, (barWidthPx - thumbSizePx.roundToInt()).coerceAtLeast(0))
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .offset { IntOffset(thumbOffsetX, 0) }
                            .size(thumbSizeDp)
                    ) {
                        BiliTvSeekThumb(active = isDragging)
                    }
                }
            }
        }
    }
}

@Composable
private fun BiliDanmakuIcon(active: Boolean) {
    Box(
        modifier = Modifier.size(portraitDanmakuIconSize),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeWidth = 2.3.dp.toPx()
            val left = 4.dp.toPx()
            val top = 4.dp.toPx()
            val width = size.width - 8.dp.toPx()
            val height = size.height - 8.dp.toPx()
            drawRoundRect(
                color = Color.White.copy(alpha = if (active) 1f else 0.78f),
                topLeft = Offset(left, top),
                size = Size(width, height),
                cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx()),
                style = Stroke(width = strokeWidth)
            )
            drawLine(
                color = Color.White.copy(alpha = if (active) 1f else 0.78f),
                start = Offset(size.width * 0.33f, top),
                end = Offset(size.width * 0.27f, 1.dp.toPx()),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round
            )
            drawLine(
                color = Color.White.copy(alpha = if (active) 1f else 0.78f),
                start = Offset(size.width * 0.67f, top),
                end = Offset(size.width * 0.73f, 1.dp.toPx()),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round
            )
            if (active) {
                val checkColor = BiliPink
                drawLine(checkColor, Offset(size.width * 0.62f, size.height * 0.79f), Offset(size.width * 0.72f, size.height * 0.89f), strokeWidth * 1.2f, StrokeCap.Round)
                drawLine(checkColor, Offset(size.width * 0.72f, size.height * 0.89f), Offset(size.width * 0.94f, size.height * 0.63f), strokeWidth * 1.2f, StrokeCap.Round)
            }
        }
        Text(
            text = "弹",
            color = Color.White.copy(alpha = if (active) 1f else 0.78f),
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.offset(y = (-1).dp)
        )
    }
}

@Composable
private fun BiliTvSeekThumb(active: Boolean) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val outer = if (active) Color(0xFF352329) else Color(0xFF241E22)
        val body = if (active) Color(0xFFE4E4E4) else Color(0xFFBDBDBD)
        val detail = Color(0xFF39343A)
        val inset = size.minDimension * 0.06f
        drawRoundRect(
            color = outer,
            topLeft = Offset(inset, inset),
            size = Size(size.width - inset * 2f, size.height - inset * 2f),
            cornerRadius = CornerRadius(size.minDimension * 0.23f, size.minDimension * 0.23f)
        )
        val bodyInset = size.minDimension * 0.22f
        drawRoundRect(
            color = body,
            topLeft = Offset(bodyInset, bodyInset * 1.15f),
            size = Size(size.width - bodyInset * 2f, size.height - bodyInset * 2.15f),
            cornerRadius = CornerRadius(size.minDimension * 0.13f, size.minDimension * 0.13f)
        )
        val eyeY = size.height * 0.53f
        drawRoundRect(detail, Offset(size.width * 0.38f, eyeY), Size(size.minDimension * 0.10f, size.minDimension * 0.16f), CornerRadius(1.dp.toPx(), 1.dp.toPx()))
        drawRoundRect(detail, Offset(size.width * 0.58f, eyeY), Size(size.minDimension * 0.10f, size.minDimension * 0.16f), CornerRadius(1.dp.toPx(), 1.dp.toPx()))
        val antennaY = size.height * 0.13f
        drawLine(detail, Offset(size.width * 0.45f, bodyInset * 1.15f), Offset(size.width * 0.38f, antennaY), 1.2.dp.toPx(), StrokeCap.Round)
        drawLine(detail, Offset(size.width * 0.55f, bodyInset * 1.15f), Offset(size.width * 0.62f, antennaY), 1.2.dp.toPx(), StrokeCap.Round)
    }
}
