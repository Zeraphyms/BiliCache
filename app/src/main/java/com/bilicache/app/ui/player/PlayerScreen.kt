package com.bilicache.app.ui.player

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.view.LayoutInflater
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.MovieCreation
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PauseCircleOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.StayCurrentPortrait
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.MonetizationOn
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabPosition
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.bilicache.app.AppContainer
import com.bilicache.app.R
import com.bilicache.app.data.db.CachedPageEntity
import com.bilicache.app.data.db.CachedVideoEntity
import com.bilicache.app.data.model.CacheStatus
import com.bilicache.app.data.model.CommentPicture
import com.bilicache.app.data.model.DanmakuItem
import com.bilicache.app.ui.comments.CommentListSnapshot
import com.bilicache.app.ui.comments.CommentSectionTab
import com.bilicache.app.ui.comments.CommentSortMode
import com.bilicache.app.ui.comments.CommentUiItem
import com.bilicache.app.ui.comments.CommentUiMapper
import com.bilicache.app.ui.comments.FullScreenImageViewerDialog
import com.bilicache.app.ui.comments.SubReplyDetailPanel
import com.bilicache.app.data.cache.Mp4ExportSource
import com.bilicache.app.data.cache.PlaybackEndBehavior
import com.bilicache.app.ui.components.BiliTagPill
import com.bilicache.app.ui.components.buildThumbRequest
import com.bilicache.app.ui.components.rememberBackupTransferController
import com.bilicache.app.ui.components.rememberMp4ExportController
import com.bilicache.app.ui.components.resolveImageModel
import com.bilicache.app.ui.theme.BiliPink
import com.bilicache.app.util.DanmakuParser
import com.bilicache.app.util.FormatUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Isolated playback clock holder so high-frequency timer updates NEVER recompose PlayerScreen
 * or the comment LazyColumn below it.
 */
@Stable
class PlaybackClockState {
    var posMs by mutableLongStateOf(0L)
    var durationMs by mutableLongStateOf(1L)
}

/**
 * Extracts the first useful content frame off the main thread. Cached videos
 * can use timestamp zero for a cover-like keyframe, so sample one frame later
 * while keeping the preview aligned with the beginning of playback.
 */
@Composable
private fun rememberVideoPreviewFrame(videoPath: String): Bitmap? {
    var previewFrame by remember(videoPath) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(videoPath) {
        previewFrame = if (videoPath.isBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                extractVideoPreviewFrame(videoPath)
            }
        }
    }
    return previewFrame
}

private fun extractVideoPreviewFrame(videoPath: String): Bitmap? {
    val file = File(videoPath)
    if (!file.isFile || file.length() <= 0L) return null

    return MediaMetadataRetriever().run {
        try {
            setDataSource(file.absolutePath)
            val frameRate = extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
                ?.toFloatOrNull()
                ?.takeIf { it.isFinite() && it > 0f }
            val frameDurationUs = if (frameRate != null) {
                (1_000_000f / frameRate).roundToLong()
            } else {
                33_333L
            }
            val firstContentFrameUs = frameDurationUs.coerceIn(16_000L, 100_000L)
            getFrameAtTime(firstContentFrameUs, MediaMetadataRetriever.OPTION_CLOSEST)
        } catch (_: RuntimeException) {
            null
        } finally {
            release()
        }
    }
}

private data class VideoDimensions(
    val width: Int,
    val height: Int
) {
    val aspectRatio: Float
        get() = width.toFloat() / height.toFloat()
}

/**
 * Reads a local video's display dimensions before ExoPlayer prepares it.
 * Rotation metadata is folded into the dimensions so portrait recordings do not
 * briefly use the encoded landscape aspect ratio during a swipe handoff.
 */
private fun extractVideoDimensions(videoPath: String): VideoDimensions? {
    val file = File(videoPath)
    if (!file.isFile || file.length() <= 0L) return null

    return MediaMetadataRetriever().run {
        try {
            setDataSource(file.absolutePath)
            val rawWidth = extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
                ?: return@run null
            val rawHeight = extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
                ?: return@run null
            val rotation = extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull()
                ?.let { ((it % 360) + 360) % 360 }
                ?: 0
            val rotated = rotation == 90 || rotation == 270
            val width = if (rotated) rawHeight else rawWidth
            val height = if (rotated) rawWidth else rawHeight
            if (width <= 0 || height <= 0) null else VideoDimensions(width, height)
        } catch (_: RuntimeException) {
            null
        } finally {
            release()
        }
    }
}

private fun preconfigureVideoAspect(playerView: PlayerView?, dimensions: VideoDimensions?) {
    if (playerView == null || dimensions == null) return
    playerView
        .findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame)
        ?.setAspectRatio(dimensions.aspectRatio)
}

private enum class SwipeTransitionPhase {
    IDLE,
    ENTERING,
    WAITING_FOR_FRAME,
    REVEALING
}

private const val SWIPE_TRANSITION_FRAME_MS = 40L

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    bvid: String,
    container: AppContainer,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()

    // Mutable activeBvid allows seamless vertical-swipe switching without ExoPlayer tear-down.
    // Freeze session playlist order so Room emissions never jump or ping-pong the swipe queue!
    var activeBvid by remember(bvid) { mutableStateOf(bvid) }
    val allLibraryVideos by container.database.videoDao().observeAllVideos().collectAsState(initial = emptyList())
    val livePlayableBvids = remember(allLibraryVideos) {
        allLibraryVideos
            .filter {
                it.status == CacheStatus.COMPLETED.name ||
                    it.videoFilePath.isNotBlank() ||
                    it.audioFilePath.isNotBlank()
            }
            .map { it.bvid }
    }
    var playableBvids by remember(bvid) { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(livePlayableBvids) {
        playableBvids = PortraitModeHelper.mergeSessionPlaylistOrder(playableBvids, livePlayableBvids)
    }

    val video by container.database.videoDao().observeVideo(activeBvid).collectAsState(initial = null)
    val pagesEmission by remember(activeBvid) {
        container.database.videoDao().observePages(activeBvid).map { list -> activeBvid to list }
    }.collectAsState(initial = null)
    val settings by container.settingsStore.settings.collectAsState()
    val activeTasks by container.cacheEngine.activeTasks.collectAsState()
    val mp4ExportController = rememberMp4ExportController(container)

    val videoObjRaw = video
    val videoMatchesActive = videoObjRaw?.bvid == activeBvid
    val pagesLoadedForActive = pagesEmission?.first == activeBvid
    val pages = if (pagesLoadedForActive) pagesEmission?.second.orEmpty() else emptyList()
    val oid = if (videoMatchesActive) videoObjRaw?.aid ?: 0L else 0L
    var sortMode by remember { mutableStateOf(CommentSortMode.HOT) }

    // Precompute all @Immutable CommentUiItems on Dispatchers.Default (ZERO main-thread JSON/regex/date work!)
    val commentSnapshot by remember(oid, sortMode) {
        if (oid == 0L) {
            flowOf(CommentListSnapshot())
        } else {
            val mainFlow = if (sortMode == CommentSortMode.HOT) {
                container.database.commentDao().observeMainCommentsByHot(oid)
            } else {
                container.database.commentDao().observeMainCommentsByTime(oid)
            }
            val subFlow = container.database.commentDao().observeAllSubReplies(oid)
            combine(mainFlow, subFlow, container.mediaCacheManager.mediaVersion) { mains, subs, _ ->
                Triple(mains, subs, System.currentTimeMillis() / 1000L)
            }.conflate().map { (mains, subs, nowSec) ->
                val subsByRoot = subs.groupBy { it.rootRpid }
                val uiItems = mains.map { entity ->
                    val children = subsByRoot[entity.rpid].orEmpty()
                    CommentUiMapper.mapSingle(entity, children, container.mediaCacheManager, nowSec)
                }
                CommentListSnapshot(
                    mainItems = uiItems,
                    totalCachedCount = mains.size + subs.size
                )
            }.flowOn(Dispatchers.Default)
        }
    }.collectAsState(initial = CommentListSnapshot())

    // Current selected page (multi-P support; guarded strictly by activeBvid so stale pages never leak!)
    var currentCid by remember(activeBvid) { mutableLongStateOf(0L) }
    LaunchedEffect(activeBvid, videoObjRaw?.bvid, videoObjRaw?.cid, videoObjRaw?.lastPlayedCid, pages) {
        if (!videoMatchesActive) return@LaunchedEffect
        val validCurrent = currentCid > 0L && (pages.isEmpty() || pages.any { it.cid == currentCid })
        if (!validCurrent) {
            val savedCid = videoObjRaw?.lastPlayedCid ?: 0L
            currentCid = when {
                savedCid > 0L && pages.any { it.cid == savedCid && (it.videoFilePath.isNotBlank() || it.audioFilePath.isNotBlank()) } -> savedCid
                pages.any { it.videoFilePath.isNotBlank() || it.audioFilePath.isNotBlank() } ->
                    pages.first { it.videoFilePath.isNotBlank() || it.audioFilePath.isNotBlank() }.cid
                else -> videoObjRaw?.cid ?: 0L
            }
        }
    }

    val activePage = remember(pages, currentCid) { pages.firstOrNull { it.cid == currentCid } }
    val awaitingMultiPages = videoMatchesActive && !pagesLoadedForActive
    val activeVideoPath = if (!videoMatchesActive || awaitingMultiPages) "" else {
        activePage?.videoFilePath?.ifBlank { videoObjRaw?.videoFilePath.orEmpty() } ?: videoObjRaw?.videoFilePath.orEmpty()
    }
    val activeAudioPath = if (!videoMatchesActive || awaitingMultiPages) "" else {
        activePage?.audioFilePath?.ifBlank { videoObjRaw?.audioFilePath.orEmpty() } ?: videoObjRaw?.audioFilePath.orEmpty()
    }
    val activeDanmakuPath = if (!videoMatchesActive || awaitingMultiPages) "" else {
        activePage?.danmakuFilePath?.ifBlank { videoObjRaw?.danmakuFilePath.orEmpty() } ?: videoObjRaw?.danmakuFilePath.orEmpty()
    }

    // Read local video dimensions ahead of a swipe. Media3 learns the same
    // information asynchronously, but waiting for that callback makes the
    // first target frame use the outgoing video's aspect ratio for a moment.
    var videoDimensionsByPath by remember { mutableStateOf<Map<String, VideoDimensions>>(emptyMap()) }
    val dimensionPaths = remember(allLibraryVideos) {
        allLibraryVideos
            .map { it.videoFilePath }
            .filter { it.isNotBlank() }
            .distinct()
    }
    LaunchedEffect(dimensionPaths) {
        val resolved = withContext(Dispatchers.IO) {
            dimensionPaths.mapNotNull { path ->
                extractVideoDimensions(path)?.let { path to it }
            }.toMap()
        }
        if (resolved.isNotEmpty()) {
            videoDimensionsByPath = videoDimensionsByPath + resolved
        }
    }

    // Danmaku parsed once off-thread; DanmakuOverlay dynamically schedules lanes for active viewport & settings
    var rawDanmakus by remember { mutableStateOf<List<DanmakuItem>>(emptyList()) }
    var showDanmaku by remember { mutableStateOf(settings.showDanmakuByDefault) }
    var showDanmakuSettings by remember { mutableStateOf(false) }
    LaunchedEffect(activeDanmakuPath) {
        rawDanmakus = if (activeDanmakuPath.isNotBlank() && File(activeDanmakuPath).exists()) {
            withContext(Dispatchers.Default) {
                runCatching {
                    DanmakuParser.parseXml(File(activeDanmakuPath).readText())
                }.getOrDefault(emptyList())
            }
        } else emptyList()
    }

    // Media3 ExoPlayer instance
    val exoPlayer = remember(context) {
        ExoPlayer.Builder(context).build().apply {
            playWhenReady = true
        }
    }
    // Stable holder used by the swipe callbacks to prime Media3's content
    // frame before the new media source is attached.
    val playerViewHolder = remember { arrayOfNulls<PlayerView>(1) }

    LaunchedEffect(activeVideoPath, videoDimensionsByPath[activeVideoPath]) {
        preconfigureVideoAspect(playerViewHolder[0], videoDimensionsByPath[activeVideoPath])
    }

    // Prepare local DASH (MergingMediaSource), single MP4, or standalone audio-only media source
    var restoredInitialPos by remember(activeBvid) { mutableStateOf(false) }
    LaunchedEffect(activeVideoPath, activeAudioPath, activeBvid, videoMatchesActive) {
        if (!videoMatchesActive) return@LaunchedEffect
        val hasVideo = activeVideoPath.isNotBlank() && File(activeVideoPath).exists()
        val hasAudio = activeAudioPath.isNotBlank() && File(activeAudioPath).exists()
        if (!hasVideo && !hasAudio) return@LaunchedEffect
        preconfigureVideoAspect(playerViewHolder[0], videoDimensionsByPath[activeVideoPath])
        val dataSourceFactory = DefaultDataSource.Factory(context)

        val finalSource = when {
            hasVideo && hasAudio -> {
                val videoSource = ProgressiveMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(Uri.fromFile(File(activeVideoPath))))
                val audioSource = ProgressiveMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(Uri.fromFile(File(activeAudioPath))))
                MergingMediaSource(videoSource, audioSource)
            }
            hasVideo -> ProgressiveMediaSource.Factory(dataSourceFactory)
                .createMediaSource(MediaItem.fromUri(Uri.fromFile(File(activeVideoPath))))
            else -> ProgressiveMediaSource.Factory(dataSourceFactory)
                .createMediaSource(MediaItem.fromUri(Uri.fromFile(File(activeAudioPath))))
        }

        exoPlayer.setMediaSource(finalSource)
        exoPlayer.prepare()
        if (!restoredInitialPos) {
            val savedPos = videoObjRaw?.lastPlayedPosMs ?: 0L
            val durSec = activePage?.durationSec?.takeIf { it > 0 } ?: videoObjRaw?.durationSec ?: 0
            if (PortraitModeHelper.shouldRestoreSavedPosition(savedPos, durSec)) {
                exoPlayer.seekTo(savedPos)
            }
            restoredInitialPos = true
        }
    }

    // Keep native ExoPlayer single-video auto-replay (REPEAT_MODE_ONE) in sync with user preference
    LaunchedEffect(exoPlayer, settings.playbackEndBehavior) {
        exoPlayer.repeatMode = if (settings.playbackEndBehavior == PlaybackEndBehavior.LOOP) {
            Player.REPEAT_MODE_ONE
        } else {
            Player.REPEAT_MODE_OFF
        }
    }

    // Isolated clock & player UI states (NEVER read clock.posMs directly in PlayerScreen body!)
    val clock = remember { PlaybackClockState() }
    var isPlaying by remember { mutableStateOf(true) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var isLongPress2x by remember { mutableStateOf(false) }
    var speedBeforeLongPress by remember { mutableFloatStateOf(1.0f) }
    var seekRevision by remember { mutableIntStateOf(0) }
    var viewMode by remember { mutableStateOf(PlayerViewMode.STANDARD) }
    var transformState by remember { mutableStateOf(VideoTransformState()) }
    var isTransformingVideo by remember { mutableStateOf(false) }
    var showVerticalComments by remember { mutableStateOf(false) }
    var portraitMenuExpanded by remember { mutableStateOf(false) }
    var autoModeAppliedBvid by remember { mutableStateOf<String?>(null) }
    var controlsVisible by remember { mutableStateOf(true) }
    var hudText by remember { mutableStateOf<String?>(null) }
    var hudGeneration by remember { mutableIntStateOf(0) }
    var swipeTransitionPhase by remember { mutableStateOf(SwipeTransitionPhase.IDLE) }
    var swipeTargetBvid by remember { mutableStateOf<String?>(null) }
    var swipeDirection by remember { mutableIntStateOf(0) }
    var swipeProgress by remember { mutableFloatStateOf(0f) }
    var swipeCoverAlpha by remember { mutableFloatStateOf(1f) }
    var interactiveSwipeOffsetPx by remember { mutableFloatStateOf(0f) }
    var interactiveSwipeSettling by remember { mutableStateOf(false) }
    var swipePreparing by remember { mutableStateOf(false) }
    var swipeStartSeekIssued by remember { mutableStateOf(false) }
    var swipeTargetVideoSizeReady by remember { mutableStateOf(false) }
    var swipeRevealFallbackScheduled by remember { mutableStateOf(false) }
    var playerHeightPx by remember { mutableIntStateOf(1) }

    val isPortraitFull = viewMode == PlayerViewMode.PORTRAIT_FULL
    val isLandscapeFull = viewMode == PlayerViewMode.LANDSCAPE_FULL
    val gestureTopExclusion = 72.dp
    val latestEndBehavior by rememberUpdatedState(settings.playbackEndBehavior)
    val curQueueIdx = remember(playableBvids, activeBvid) { playableBvids.indexOf(activeBvid) }
    val hasPrevVideo = curQueueIdx > 0
    val hasNextVideo = curQueueIdx in 0 until (playableBvids.size - 1)
    val latestHasNextVideo by rememberUpdatedState(hasNextVideo)
    val latestSwipeTransitionPhase by rememberUpdatedState(swipeTransitionPhase)
    val latestSwipeTargetBvid by rememberUpdatedState(swipeTargetBvid)
    val latestSwipeTargetVideoSizeReady by rememberUpdatedState(swipeTargetVideoSizeReady)
    // The middle 70% is reserved for video switching. Keep its commit distance
    // short enough for a deliberate small swipe to register comfortably.
    val swipeCommitThresholdPx = (playerHeightPx.toFloat() * 0.14f).coerceIn(72f, 180f)
    val currentSwipeVisualOffsetPx = when (swipeTransitionPhase) {
        SwipeTransitionPhase.IDLE -> interactiveSwipeOffsetPx
        SwipeTransitionPhase.ENTERING -> -swipeDirection * playerHeightPx * swipeProgress
        else -> 0f
    }

    fun updateHud(text: String?) {
        hudGeneration++
        hudText = text
    }

    fun showTransientHud(text: String) {
        val generation = ++hudGeneration
        hudText = text
        scope.launch {
            delay(800L)
            if (hudGeneration == generation && hudText == text) {
                hudText = null
            }
        }
    }

    // Reset manual zoom/rotation & menu cleanly when switching videos, parts, orientation modes, or opening comments
    LaunchedEffect(activeBvid, currentCid, viewMode) {
        transformState = VideoTransformState()
        isTransformingVideo = false
        portraitMenuExpanded = false
    }
    LaunchedEffect(showVerticalComments) {
        if (showVerticalComments) {
            transformState = VideoTransformState()
            isTransformingVideo = false
            portraitMenuExpanded = false
        }
    }

    // ExoPlayer stays in STATE_ENDED after reaching the end. Calling play() alone does
    // not rewind it, so every play button (center overlay and seek row) must restart
    // from the beginning when the current item has finished.
    fun togglePlayback() {
        if (exoPlayer.isPlaying) {
            exoPlayer.pause()
            return
        }

        if (exoPlayer.playbackState == Player.STATE_ENDED) {
            exoPlayer.seekTo(0L)
            clock.posMs = 0L
            seekRevision++
        }
        exoPlayer.play()
    }

    var activeToast by remember { mutableStateOf<Toast?>(null) }

    fun targetVideoPath(targetBvid: String): String? {
        return allLibraryVideos
            .firstOrNull { it.bvid == targetBvid }
            ?.videoFilePath
            ?.takeIf { it.isNotBlank() }
    }

    fun beginSwipeTransition(targetBvid: String, step: Int, initialProgress: Float) {
        if (
            swipeTransitionPhase != SwipeTransitionPhase.IDLE ||
            interactiveSwipeSettling ||
            swipePreparing
        ) return

        swipeTargetBvid = targetBvid
        swipeDirection = if (step > 0) 1 else -1
        swipeProgress = initialProgress.coerceIn(0f, 0.96f)
        swipeCoverAlpha = 1f
        interactiveSwipeOffsetPx = 0f
        interactiveSwipeSettling = false
        swipeStartSeekIssued = false
        swipeRevealFallbackScheduled = false
        val targetPath = targetVideoPath(targetBvid)
        swipeTargetVideoSizeReady = targetPath == null || !File(targetPath).isFile
        swipePreparing = true
        showVerticalComments = false
        portraitMenuExpanded = false
        controlsVisible = true

        scope.launch {
            val dimensions = targetPath?.let { path ->
                videoDimensionsByPath[path] ?: withContext(Dispatchers.IO) {
                    extractVideoDimensions(path)
                }?.also { resolved ->
                    videoDimensionsByPath = videoDimensionsByPath + (path to resolved)
                }
            }
            preconfigureVideoAspect(playerViewHolder[0], dimensions)
            if (swipeTargetBvid == targetBvid && swipePreparing) {
                swipePreparing = false
                swipeTransitionPhase = SwipeTransitionPhase.ENTERING
            }
        }
    }

    fun switchToNeighborVideo(step: Int) {
        val nextBvid = PortraitModeHelper.resolveNeighborBvid(playableBvids, activeBvid, step) ?: return
        if (swipeTransitionPhase != SwipeTransitionPhase.IDLE || swipePreparing) return
        val outgoingBvid = activeBvid
        val outgoingPos = exoPlayer.currentPosition
        val outgoingCid = currentCid
        if (outgoingPos > 0L && outgoingCid > 0L) {
            scope.launch(Dispatchers.IO) {
                container.database.videoDao().updatePlaybackPosition(outgoingBvid, outgoingPos, outgoingCid)
            }
        }
        // Keep the outgoing frame visible while the next video enters from the swipe direction.
        // The active item is changed only after the visual handoff, so the player never flashes black.
        beginSwipeTransition(nextBvid, step, initialProgress = 0f)
    }

    fun settleInteractiveSwipeBack() {
        val startOffset = interactiveSwipeOffsetPx
        if (abs(startOffset) < 0.5f) {
            interactiveSwipeOffsetPx = 0f
            interactiveSwipeSettling = false
            swipePreparing = false
            swipeTargetBvid = null
            swipeDirection = 0
            return
        }
        interactiveSwipeSettling = true
        scope.launch {
            val animation = Animatable(startOffset)
            animation.animateTo(
                targetValue = 0f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            ) {
                interactiveSwipeOffsetPx = value
            }
            interactiveSwipeOffsetPx = 0f
            interactiveSwipeSettling = false
            swipePreparing = false
            swipeTargetBvid = null
            swipeDirection = 0
        }
    }

    fun updateInteractiveSwipeDrag(totalDragY: Float) {
        if (swipeTransitionPhase != SwipeTransitionPhase.IDLE || interactiveSwipeSettling || swipePreparing) return
        val height = playerHeightPx.toFloat().coerceAtLeast(1f)
        val step = if (totalDragY < 0f) +1 else -1
        val target = PortraitModeHelper.resolveNeighborBvid(playableBvids, activeBvid, step)
        swipeDirection = step
        swipeTargetBvid = target
        // At the ends of the queue, keep the same gesture but add the familiar
        // edge resistance instead of letting the current page leave the screen.
        val resistance = if (target == null) 0.28f else 1f
        interactiveSwipeOffsetPx = (totalDragY * resistance).coerceIn(-height, height)
    }

    fun finishInteractiveSwipe(totalDragY: Float, durationMs: Long) {
        if (swipeTransitionPhase != SwipeTransitionPhase.IDLE || interactiveSwipeSettling || swipePreparing) return
        val step = PortraitModeHelper.resolveVerticalSwipeStep(
            totalDragY = totalDragY,
            durationMs = durationMs,
            swipeThresholdPx = swipeCommitThresholdPx,
            minFlickDistancePx = 56f,
            minFlickVelocityPxPerSec = 800f
        )
        val target = step.takeIf { it != 0 }?.let {
            PortraitModeHelper.resolveNeighborBvid(playableBvids, activeBvid, it)
        }
        if (step != 0 && target != null) {
            beginSwipeTransition(
                targetBvid = target,
                step = step,
                initialProgress = (abs(interactiveSwipeOffsetPx) / playerHeightPx.toFloat().coerceAtLeast(1f))
                    .coerceIn(0f, 0.96f)
            )
        } else {
            settleInteractiveSwipeBack()
        }
    }

    val latestSwitchNeighbor by rememberUpdatedState<(Int) -> Unit> { step -> switchToNeighborVideo(step) }

    LaunchedEffect(swipeTargetBvid, swipeTransitionPhase) {
        val target = swipeTargetBvid ?: return@LaunchedEffect
        if (swipeTransitionPhase != SwipeTransitionPhase.ENTERING) return@LaunchedEffect

        val animation = Animatable(swipeProgress.coerceIn(0f, 1f))
        animation.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 280)
        ) {
            swipeProgress = value
        }
        activeBvid = target
        clock.posMs = 0L
        clock.durationMs = 1L
        seekRevision++
        exoPlayer.playWhenReady = true
        swipeTransitionPhase = SwipeTransitionPhase.WAITING_FOR_FRAME
    }

    fun revealSwipeTransition() {
        if (swipeTransitionPhase != SwipeTransitionPhase.WAITING_FOR_FRAME) return
        swipeTransitionPhase = SwipeTransitionPhase.REVEALING
        scope.launch {
            val animation = Animatable(1f)
            animation.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 180)
            ) {
                swipeCoverAlpha = value
            }
            swipeTransitionPhase = SwipeTransitionPhase.IDLE
            swipeTargetBvid = null
            swipeDirection = 0
            swipeProgress = 0f
            swipeCoverAlpha = 1f
            swipeStartSeekIssued = false
            swipePreparing = false
            swipeTargetVideoSizeReady = false
            swipeRevealFallbackScheduled = false
        }
    }

    fun revealSwipeTransitionAfterSecondFrame(sizeReadyOverride: Boolean? = null) {
        val sizeReady = sizeReadyOverride ?: latestSwipeTargetVideoSizeReady
        if (
            latestSwipeTransitionPhase != SwipeTransitionPhase.WAITING_FOR_FRAME ||
            activeBvid != latestSwipeTargetBvid
        ) return

        if (!sizeReady) {
            if (!swipeRevealFallbackScheduled) {
                swipeRevealFallbackScheduled = true
                scope.launch {
                    delay(500L)
                    if (
                        swipeTransitionPhase == SwipeTransitionPhase.WAITING_FOR_FRAME &&
                        activeBvid == swipeTargetBvid
                    ) {
                        swipeTargetVideoSizeReady = true
                        revealSwipeTransitionAfterSecondFrame(sizeReadyOverride = true)
                    }
                }
            }
            return
        }

        if (!swipeStartSeekIssued) {
            swipeStartSeekIssued = true
            exoPlayer.seekTo(SWIPE_TRANSITION_FRAME_MS)
            exoPlayer.playWhenReady = true
            exoPlayer.play()
        }

        scope.launch {
            // Let the seek render at least a few display frames before the
            // transition layer reveals the underlying PlayerView.
            delay(48L)
            repeat(30) {
                if (
                    swipeTransitionPhase != SwipeTransitionPhase.WAITING_FOR_FRAME ||
                    activeBvid != swipeTargetBvid
                ) return@launch
                if (exoPlayer.currentPosition >= SWIPE_TRANSITION_FRAME_MS) {
                    revealSwipeTransition()
                    return@launch
                }
                delay(16L)
            }
            if (
                swipeTransitionPhase == SwipeTransitionPhase.WAITING_FOR_FRAME &&
                activeBvid == swipeTargetBvid
            ) {
                revealSwipeTransition()
            }
        }
    }

    DisposableEffect(exoPlayer, activeBvid, settings.autoVerticalModeForPortrait) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                clock.posMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                clock.durationMs = exoPlayer.duration.coerceAtLeast(1L)
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                // Native REPEAT_MODE_ONE auto-loop fires DISCONTINUITY_REASON_AUTO_TRANSITION
                // Reset seekbar clock & danmaku anchor immediately on frame 0 of the new loop!
                if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                    clock.posMs = newPosition.positionMs.coerceAtLeast(0L)
                    clock.durationMs = exoPlayer.duration.coerceAtLeast(1L)
                    seekRevision++
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                clock.durationMs = exoPlayer.duration.coerceAtLeast(1L)
                clock.posMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                if (
                    playbackState == Player.STATE_READY &&
                    latestSwipeTransitionPhase == SwipeTransitionPhase.WAITING_FOR_FRAME &&
                    activeBvid == latestSwipeTargetBvid
                ) {
                    revealSwipeTransitionAfterSecondFrame()
                }
                if (playbackState == Player.STATE_ENDED) {
                    when (PortraitModeHelper.resolveOnEndedAction(latestEndBehavior, latestHasNextVideo)) {
                        OnEndedAction.LOOP_CURRENT -> {
                            // Failsafe for scrubbing right to EOF or edge DASH clips
                            exoPlayer.seekTo(0L)
                            exoPlayer.playWhenReady = true
                            exoPlayer.play()
                            clock.posMs = 0L
                            seekRevision++
                        }
                        OnEndedAction.PLAY_NEXT -> {
                            latestSwitchNeighbor(+1)
                        }
                        OnEndedAction.PAUSE_AT_END -> {
                            controlsVisible = true
                            if (latestEndBehavior == PlaybackEndBehavior.AUTO_NEXT && !latestHasNextVideo) {
                                Toast.makeText(context, "已是最后一条缓存视频", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }

            override fun onRenderedFirstFrame() {
                if (
                    latestSwipeTransitionPhase == SwipeTransitionPhase.WAITING_FOR_FRAME &&
                    activeBvid == latestSwipeTargetBvid
                ) {
                    revealSwipeTransitionAfterSecondFrame()
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (
                    latestSwipeTransitionPhase != SwipeTransitionPhase.IDLE &&
                    activeBvid == latestSwipeTargetBvid &&
                    videoSize.width > 0 &&
                    videoSize.height > 0
                ) {
                    swipeTargetVideoSizeReady = true
                }
                if (autoModeAppliedBvid != activeBvid && videoSize.width > 0 && videoSize.height > 0) {
                    autoModeAppliedBvid = activeBvid
                    if (
                        PortraitModeHelper.isPortraitAspect(videoSize.width, videoSize.height) &&
                        viewMode == PlayerViewMode.STANDARD &&
                        settings.autoVerticalModeForPortrait
                    ) {
                        viewMode = PlayerViewMode.PORTRAIT_FULL
                        controlsVisible = true
                    }
                }
                if (
                    latestSwipeTransitionPhase == SwipeTransitionPhase.WAITING_FOR_FRAME &&
                    activeBvid == latestSwipeTargetBvid
                ) {
                    revealSwipeTransitionAfterSecondFrame(sizeReadyOverride = true)
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose { exoPlayer.removeListener(listener) }
    }

    // Decoupled seek-bar clock polling: runs while controls overlay OR portrait thin seekbar is visible!
    // (DanmakuOverlay runs its own hardware-VSync interpolated clock with ZERO recompositions!)
    LaunchedEffect(exoPlayer, controlsVisible, isPlaying, isPortraitFull, showVerticalComments) {
        clock.posMs = exoPlayer.currentPosition.coerceAtLeast(0L)
        val d0 = exoPlayer.duration
        if (d0 > 0L) clock.durationMs = d0
        if (!controlsVisible && (!isPortraitFull || showVerticalComments)) return@LaunchedEffect
        while (isPlaying || controlsVisible) {
            delay(if (isPortraitFull) 250L else 300L)
            clock.posMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            val d = exoPlayer.duration
            if (d > 0L) clock.durationMs = d
        }
    }

    // Auto-hide controls after 3.5s when playing in STANDARD / LANDSCAPE_FULL
    // (In PORTRAIT_FULL Story mode, HUD stays accessible until user taps screen to toggle clean cinema mode.)
    LaunchedEffect(controlsVisible, isPlaying, isPortraitFull) {
        if (controlsVisible && isPlaying && !isPortraitFull) {
            delay(3500L)
            controlsVisible = false
        }
    }

    // Orientation & immersive system bars for all 3 playback modes
    LaunchedEffect(viewMode) {
        if (activity != null) {
            val window = activity.window
            val insetsController = WindowCompat.getInsetsController(window, window.decorView)
            when (viewMode) {
                PlayerViewMode.LANDSCAPE_FULL -> {
                    activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    insetsController.systemBarsBehavior =
                        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    insetsController.hide(WindowInsetsCompat.Type.systemBars())
                }
                PlayerViewMode.PORTRAIT_FULL -> {
                    activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    insetsController.systemBarsBehavior =
                        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    insetsController.hide(WindowInsetsCompat.Type.systemBars())
                }
                PlayerViewMode.STANDARD -> {
                    activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    insetsController.show(WindowInsetsCompat.Type.systemBars())
                }
            }
        }
    }

    // Save playback progress when leaving PlayerScreen & release ExoPlayer cleanly
    DisposableEffect(Unit) {
        onDispose {
            activeToast?.cancel()
            val pos = exoPlayer.currentPosition
            val cidSave = currentCid
            val bvidSave = activeBvid
            scope.launch(Dispatchers.IO) {
                if (pos > 0L && cidSave > 0L) {
                    container.database.videoDao().updatePlaybackPosition(bvidSave, pos, cidSave)
                }
            }
            exoPlayer.release()
            if (activity != null) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                val insetsController = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                insetsController.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // Tabs & overlays state (HorizontalPager enables Bilibili-style left/right swipe between 简介 & 评论)
    val tabPagerState = rememberPagerState(initialPage = 0, pageCount = { 2 })
    val selectedTab = tabPagerState.currentPage
    var selectedRootItem by remember { mutableStateOf<CommentUiItem?>(null) }
    var subReplySortByHot by remember { mutableStateOf(false) }
    var galleryState by remember { mutableStateOf<Pair<List<CommentPicture>, Int>?>(null) }
    LaunchedEffect(activeBvid) {
        selectedRootItem = null
        galleryState = null
    }

    // Load sub-replies for the opened thread on Dispatchers.Default ONLY when sheet is open
    val activeSubReplyItems by produceState(
        initialValue = emptyList<CommentUiItem>(),
        key1 = selectedRootItem?.entity?.rpid,
        key2 = subReplySortByHot,
        key3 = oid
    ) {
        val root = selectedRootItem?.entity
        if (root == null || oid == 0L) {
            value = emptyList()
            return@produceState
        }
        val flow = if (subReplySortByHot) {
            container.database.commentDao().observeSubRepliesByHot(oid, root.rpid)
        } else {
            container.database.commentDao().observeSubRepliesByTime(oid, root.rpid)
        }
        flow.conflate().map { rawSubs ->
            CommentUiMapper.mapSubRepliesList(root, rawSubs, subReplySortByHot, container.mediaCacheManager)
        }.flowOn(Dispatchers.Default).collect { mapped ->
            value = mapped
        }
    }

    BackHandler {
        when {
            galleryState != null -> galleryState = null
            showDanmakuSettings -> showDanmakuSettings = false
            portraitMenuExpanded -> portraitMenuExpanded = false
            selectedRootItem != null -> selectedRootItem = null
            showVerticalComments -> showVerticalComments = false
            viewMode != PlayerViewMode.STANDARD -> viewMode = PlayerViewMode.STANDARD
            else -> onBack()
        }
    }

    val seekToTimestamp = remember(exoPlayer, context) {
        { targetMs: Long ->
            exoPlayer.seekTo(targetMs)
            clock.posMs = targetMs
            seekRevision++
            if (!exoPlayer.isPlaying) exoPlayer.play()
            Toast.makeText(context, "已空降到 ${FormatUtils.formatDurationMs(targetMs)}", Toast.LENGTH_SHORT).show()
        }
    }

    val videoObj = if (videoMatchesActive) videoObjRaw else null
    val totalCachedComments = commentSnapshot.totalCachedCount
    val isRefreshingComments = activeTasks.containsKey(activeBvid)
    val queueLabel = if (playableBvids.size > 1 && curQueueIdx >= 0) "${curQueueIdx + 1}/${playableBvids.size}" else null
    // Snap weight directly instead of animating per frame so opening/closing comments never
    // resizes TextureView, re-schedules DanmakuOverlay lanes, or re-measures LazyColumn 30 times!
    val portraitVideoWeight = if (isPortraitFull && showVerticalComments) 0.38f else 1f
    val onToggleCommentSort = remember {
        { sortMode = if (sortMode == CommentSortMode.HOT) CommentSortMode.TIME else CommentSortMode.HOT }
    }
    val onOpenSubReplies: (CommentUiItem) -> Unit = remember {
        { rootItem ->
            selectedRootItem = rootItem
            subReplySortByHot = false
        }
    }
    val onOpenImageGallery: (List<CommentPicture>, Int) -> Unit = remember {
        { pics, idx -> galleryState = pics to idx }
    }
    val onIncrementalRefreshComments = remember(activeBvid, settings, context) {
        {
            container.cacheEngine.incrementalUpdateComments(activeBvid, settings)
            Toast.makeText(context, "开始联网增量更新评论区...", Toast.LENGTH_SHORT).show()
        }
    }

    val startLongPress2x: () -> Unit = {
        if (!isLongPress2x) {
            speedBeforeLongPress = playbackSpeed
            isLongPress2x = true
            playbackSpeed = 2.0f
            exoPlayer.playbackParameters = PlaybackParameters(2.0f)
        }
    }

    val endLongPress2x: () -> Unit = {
        if (isLongPress2x) {
            isLongPress2x = false
            playbackSpeed = speedBeforeLongPress
            exoPlayer.playbackParameters = PlaybackParameters(speedBeforeLongPress)
        }
    }

    val selectEndBehavior: (PlaybackEndBehavior) -> Unit = { next ->
        container.settingsStore.update { it.copy(playbackEndBehavior = next) }
        Toast.makeText(context, "播完后：${next.label}", Toast.LENGTH_SHORT).show()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(if (viewMode != PlayerViewMode.STANDARD) Color.Black else MaterialTheme.colorScheme.background)
    ) {
        // 1. Video Player Container (seamlessly adapts between STANDARD 16:9, PORTRAIT_FULL 100%/38%, and LANDSCAPE_FULL!)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    when (viewMode) {
                        PlayerViewMode.LANDSCAPE_FULL -> Modifier.fillMaxSize()
                        PlayerViewMode.PORTRAIT_FULL -> Modifier
                            .weight(portraitVideoWeight)
                            .fillMaxWidth()
                        PlayerViewMode.STANDARD -> Modifier
                            .background(Color.Black)
                            .statusBarsPadding()
                            .aspectRatio(16f / 9f)
                    }
                )
                .onSizeChanged { playerHeightPx = it.height.coerceAtLeast(1) }
                .clipToBounds()
                .background(Color.Black)
        ) {
            if (activeVideoPath.isNotBlank() && File(activeVideoPath).exists()) {
                AndroidView(
                    factory = { ctx ->
                        (LayoutInflater.from(ctx).inflate(R.layout.bili_player_view, null, false) as PlayerView).apply {
                            player = exoPlayer
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            setKeepContentOnPlayerReset(true)
                            keepScreenOn = true
                            playerViewHolder[0] = this
                            preconfigureVideoAspect(this, videoDimensionsByPath[activeVideoPath])
                        }
                    },
                    update = { view ->
                        playerViewHolder[0] = view
                        if (view.player != exoPlayer) view.player = exoPlayer
                        if (view.resizeMode != AspectRatioFrameLayout.RESIZE_MODE_FIT) {
                            view.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        }
                        view.setKeepContentOnPlayerReset(true)
                        preconfigureVideoAspect(view, videoDimensionsByPath[activeVideoPath])
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = transformState.scale
                            scaleY = transformState.scale
                            rotationZ = transformState.effectiveRotationDeg
                            translationX = transformState.offsetX
                            translationY = transformState.offsetY + currentSwipeVisualOffsetPx
                        }
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { translationY = currentSwipeVisualOffsetPx },
                    contentAlignment = Alignment.Center
                ) {
                    if (videoObj != null) {
                        val previewFrame = rememberVideoPreviewFrame(videoObj.videoFilePath)
                        if (previewFrame != null) {
                            Image(
                                bitmap = previewFrame.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                    val isAudioOnlyPlaying = activeVideoPath.isBlank() &&
                        activeAudioPath.isNotBlank() &&
                        File(activeAudioPath).exists()
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = if (isAudioOnlyPlaying) 0.42f else 0.55f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (isAudioOnlyPlaying) {
                                videoObj?.qualityDesc?.takeIf { it.isNotBlank() } ?: "仅音频播放"
                            } else {
                                videoObj?.statusMessage ?: "正在加载离线视频..."
                            },
                            color = Color.White,
                            fontSize = 13.sp
                        )
                    }
                }
            }

            val transitionVideo = swipeTargetBvid?.let { target ->
                allLibraryVideos.firstOrNull { it.bvid == target }
            }
            if (
                swipeTransitionPhase != SwipeTransitionPhase.IDLE ||
                (swipeTargetBvid != null && abs(interactiveSwipeOffsetPx) > 0.5f)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            translationY = when (swipeTransitionPhase) {
                                SwipeTransitionPhase.ENTERING ->
                                    swipeDirection * playerHeightPx * (1f - swipeProgress)
                                SwipeTransitionPhase.IDLE ->
                                    swipeDirection * playerHeightPx + interactiveSwipeOffsetPx
                                else -> 0f
                            }
                            alpha = if (swipeTransitionPhase == SwipeTransitionPhase.REVEALING) {
                                swipeCoverAlpha
                            } else {
                                1f
                            }
                        }
                        .background(Color.Black)
                ) {
                    if (transitionVideo != null) {
                        val transitionPreviewFrame = rememberVideoPreviewFrame(transitionVideo.videoFilePath)
                        if (transitionPreviewFrame != null) {
                            Image(
                                bitmap = transitionPreviewFrame.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.16f))
                    )
                }
            }

            // Hardware-VSync 60/90/120Hz Danmaku Canvas Layer with live layout customization (ZERO recompositions!)
            DanmakuOverlay(
                rawDanmakus = rawDanmakus,
                config = settings.danmakuConfig,
                isPortraitFull = isPortraitFull,
                isPlaying = isPlaying,
                playbackSpeed = playbackSpeed,
                seekRevision = seekRevision,
                playerPosProvider = { exoPlayer.currentPosition.coerceAtLeast(0L) },
                visible = showDanmaku,
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .graphicsLayer { translationY = currentSwipeVisualOffsetPx }
            )

            // Gesture & HUD layers switched cleanly by active PlayerViewMode
            when {
                isPortraitFull && showVerticalComments -> {
                    // Tapping the top 38% playing video closes the comment drawer back to 100% portrait fullscreen!
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable { showVerticalComments = false }
                    ) {
                        IconButton(
                            onClick = { togglePlayback() },
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(10.dp)
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.48f))
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (isPlaying) "暂停" else "播放",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
                isPortraitFull -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = gestureTopExclusion)
                            .videoTransformPointerInput(
                                enabled = true,
                                getState = { transformState },
                                onStateChange = { transformState = it },
                                onTransformingChanged = { isTransformingVideo = it },
                                onHudUpdate = { updateHud(it) }
                            )
                    ) {
                        PortraitGestureLayer(
                            context = context,
                            activity = activity,
                            exoPlayer = exoPlayer,
                            clock = clock,
                            hasPrevVideo = hasPrevVideo,
                            hasNextVideo = hasNextVideo,
                            isTransforming = isTransformingVideo ||
                                swipeTransitionPhase != SwipeTransitionPhase.IDLE ||
                                interactiveSwipeSettling,
                            onSingleTap = {
                                togglePlayback()
                                controlsVisible = true
                            },
                            onCenterDoubleTap = {
                                controlsVisible = !controlsVisible
                                if (!controlsVisible) portraitMenuExpanded = false
                            },
                            onTogglePlay = { togglePlayback() },
                            onSeekTo = { pos ->
                                exoPlayer.seekTo(pos)
                                clock.posMs = pos
                                seekRevision++
                            },
                            onLongPressSpeedStart = startLongPress2x,
                            onLongPressSpeedEnd = endLongPress2x,
                            onVerticalSwipeDrag = { totalDragY -> updateInteractiveSwipeDrag(totalDragY) },
                            onVerticalSwipeRelease = { totalDragY, durationMs ->
                                finishInteractiveSwipe(totalDragY, durationMs)
                            },
                            onVerticalSwipeCancel = { settleInteractiveSwipeBack() },
                            onHudUpdate = { updateHud(it) },
                            onTransientHudUpdate = { showTransientHud(it) }
                        )
                    }

                    val ownerAvatarModel = remember(videoObj?.ownerFaceLocalPath, videoObj?.ownerFaceUrl) {
                        resolveImageModel(videoObj?.ownerFaceLocalPath, videoObj?.ownerFaceUrl, container.mediaCacheManager)
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { translationY = currentSwipeVisualOffsetPx }
                    ) {
                        PortraitPlayerOverlay(
                            video = videoObj,
                            ownerAvatarModel = ownerAvatarModel,
                            qualityBadge = activePage?.qualityDesc?.ifBlank { videoObj?.qualityDesc.orEmpty() }
                                ?: videoObj?.qualityDesc.orEmpty(),
                            totalCachedComments = totalCachedComments,
                            queueLabel = queueLabel,
                            isPlaying = isPlaying,
                            isLongPress2x = isLongPress2x,
                            controlsVisible = controlsVisible,
                            menuExpanded = portraitMenuExpanded,
                            onMenuExpandedChange = { portraitMenuExpanded = it },
                            clock = clock,
                            playbackSpeed = playbackSpeed,
                            playbackEndBehavior = settings.playbackEndBehavior,
                            actionBarStyle = settings.portraitActionBarStyle,
                            showDanmaku = showDanmaku,
                            hasDanmaku = rawDanmakus.isNotEmpty(),
                            onExitToStandard = {
                                portraitMenuExpanded = false
                                showVerticalComments = false
                                viewMode = PlayerViewMode.STANDARD
                                controlsVisible = true
                            },
                            onSwitchToLandscape = {
                                portraitMenuExpanded = false
                                showVerticalComments = false
                                viewMode = PlayerViewMode.LANDSCAPE_FULL
                                controlsVisible = true
                            },
                            onSelectEndBehavior = selectEndBehavior,
                            onActionBarStyleChange = { style ->
                                container.settingsStore.update { it.copy(portraitActionBarStyle = style) }
                            },
                            onTogglePlay = { togglePlayback() },
                            onSeek = { pos ->
                                exoPlayer.seekTo(pos)
                                clock.posMs = pos
                                seekRevision++
                            },
                            onToggleDanmaku = { showDanmaku = !showDanmaku },
                            onOpenDanmakuSettings = { showDanmakuSettings = true },
                            onSelectSpeed = { spd ->
                                playbackSpeed = spd
                                speedBeforeLongPress = spd
                                exoPlayer.playbackParameters = PlaybackParameters(spd)
                            },
                            onOpenComments = {
                                selectedRootItem = null
                                showVerticalComments = true
                            }
                        )
                    }
                }
                else -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = gestureTopExclusion)
                            .videoTransformPointerInput(
                                enabled = true,
                                getState = { transformState },
                                onStateChange = { transformState = it },
                                onTransformingChanged = { isTransformingVideo = it },
                                 onHudUpdate = { updateHud(it) }
                            )
                    ) {
                        PlayerGestureLayer(
                            context = context,
                            activity = activity,
                            exoPlayer = exoPlayer,
                            clock = clock,
                            isLandscapeFullscreen = isLandscapeFull,
                            isTransforming = isTransformingVideo,
                             onSingleTap = {
                                 if (isLandscapeFull) {
                                     controlsVisible = !controlsVisible
                                 } else {
                                     togglePlayback()
                                     controlsVisible = true
                                 }
                             },
                            onTogglePlay = { togglePlayback() },
                            onSeekTo = { pos ->
                                exoPlayer.seekTo(pos)
                                clock.posMs = pos
                                seekRevision++
                            },
                            onLongPressSpeedStart = startLongPress2x,
                            onLongPressSpeedEnd = endLongPress2x,
                             onHudUpdate = { updateHud(it) },
                             onTransientHudUpdate = { showTransientHud(it) }
                        )
                    }

                    if (isLongPress2x) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 14.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.Black.copy(alpha = 0.72f))
                                .border(1.dp, BiliPink.copy(alpha = 0.85f), RoundedCornerShape(14.dp))
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.FastForward, contentDescription = null, tint = BiliPink, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("2.0x 快进中", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = controlsVisible,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        BiliPlayerControlsOverlay(
                            title = videoObj?.title.orEmpty(),
                            qualityBadge = activePage?.qualityDesc?.ifBlank { videoObj?.qualityDesc.orEmpty() }
                                ?: videoObj?.qualityDesc.orEmpty(),
                            isPlaying = isPlaying,
                            clock = clock,
                            playbackSpeed = playbackSpeed,
                            playbackEndBehavior = settings.playbackEndBehavior,
                            showDanmaku = showDanmaku,
                            hasDanmaku = rawDanmakus.isNotEmpty(),
                            isLandscapeFullscreen = isLandscapeFull,
                            onBack = { if (isLandscapeFull) viewMode = PlayerViewMode.STANDARD else onBack() },
                            onTogglePlay = { togglePlayback() },
                            onSeek = { pos ->
                                exoPlayer.seekTo(pos)
                                clock.posMs = pos
                                seekRevision++
                            },
                            onToggleDanmaku = { showDanmaku = !showDanmaku },
                            onOpenDanmakuSettings = { showDanmakuSettings = true },
                            onSelectSpeed = { spd ->
                                playbackSpeed = spd
                                speedBeforeLongPress = spd
                                exoPlayer.playbackParameters = PlaybackParameters(spd)
                            },
                            onSelectEndBehavior = selectEndBehavior,
                            onEnterPortraitFull = {
                                showVerticalComments = false
                                viewMode = PlayerViewMode.PORTRAIT_FULL
                                controlsVisible = true
                            },
                            onToggleLandscapeFullscreen = {
                                viewMode = if (isLandscapeFull) {
                                    PlayerViewMode.PORTRAIT_FULL
                                } else {
                                    PlayerViewMode.LANDSCAPE_FULL
                                }
                            }
                        )
                    }
                }
            }

            // One-tap reset pill whenever user zoomed/panned/rotated the video with two fingers
            if (transformState.isModified && !isTransformingVideo && !isLongPress2x && !portraitMenuExpanded && !(isPortraitFull && showVerticalComments)) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .then(if (isPortraitFull) Modifier.statusBarsPadding().padding(top = 12.dp) else Modifier.padding(top = 46.dp))
                            .graphicsLayer { translationY = currentSwipeVisualOffsetPx }
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.Black.copy(alpha = 0.68f))
                        .border(0.8.dp, Color.White.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                        .clickable { transformState = VideoTransformState() }
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.RestartAlt,
                        contentDescription = null,
                        tint = BiliPink,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "${VideoTransformHelper.formatHud(transformState)}  重置画面",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (hudText != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .graphicsLayer { translationY = currentSwipeVisualOffsetPx }
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = hudText.orEmpty(),
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // 2a. Non-Occluding Vertical Mode Comment Drawer (bottom 62%, zero rounded-rect clip over LazyColumn!)
        // Rounding ONLY the static ~48dp header keeps the rounded drawer look while eliminating
        // expensive GPU offscreen mask passes on every VSync frame during fast comment scrolling.
        if (isPortraitFull && showVerticalComments) {
            Box(
                modifier = Modifier
                    .weight(0.62f)
                    .fillMaxWidth()
                    .background(Color.Black)
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                            .background(MaterialTheme.colorScheme.background)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(38.dp)
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "评论 ${if (totalCachedComments > 0) FormatUtils.formatCount(totalCachedComments) else ""}".trim(),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            IconButton(
                                onClick = {
                                    selectedRootItem = null
                                    showVerticalComments = false
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "关闭评论区", modifier = Modifier.size(20.dp))
                            }
                        }
                        HorizontalDivider(thickness = 0.6.dp)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.background)
                            .graphicsLayer()
                    ) {
                        CommentSectionTab(
                            snapshot = commentSnapshot,
                            totalReplyCountRemote = videoObj?.replyCountTotal ?: 0,
                            sortMode = sortMode,
                            onToggleSort = onToggleCommentSort,
                            onTimestampClick = seekToTimestamp,
                            onOpenSubReplies = onOpenSubReplies,
                            onOpenImageGallery = onOpenImageGallery,
                            onIncrementalRefresh = onIncrementalRefreshComments
                        )
                    }
                }

                // Sub-reply detail panel right inside the vertical comment drawer
                androidx.compose.animation.AnimatedVisibility(
                    visible = selectedRootItem != null,
                    enter = slideInVertically(initialOffsetY = { it }),
                    exit = slideOutVertically(targetOffsetY = { it }),
                    modifier = Modifier.fillMaxSize()
                ) {
                    val root = selectedRootItem
                    if (root != null) {
                        SubReplyDetailPanel(
                            rootItem = root,
                            subReplyItems = activeSubReplyItems,
                            sortByHot = subReplySortByHot,
                            onToggleSort = { subReplySortByHot = !subReplySortByHot },
                            onTimestampClick = seekToTimestamp,
                            onOpenImageGallery = onOpenImageGallery,
                            onClose = { selectedRootItem = null }
                        )
                    }
                }
            }
        }

        // 2b. Standard Portrait Bottom Section: `简介` | `评论` Swipeable Tabs + SubReply Detail Overlay
        if (viewMode == PlayerViewMode.STANDARD) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TabRow(
                            selectedTabIndex = selectedTab,
                            containerColor = Color.Transparent,
                            contentColor = BiliPink,
                            indicator = { tabPositions ->
                                PagerSyncedTabIndicator(
                                    pagerState = tabPagerState,
                                    tabPositions = tabPositions
                                )
                            },
                            divider = {},
                            modifier = Modifier.width(210.dp)
                        ) {
                            Tab(
                                selected = selectedTab == 0,
                                onClick = { scope.launch { tabPagerState.animateScrollToPage(0) } },
                                text = {
                                    Text(
                                        "简介",
                                        fontWeight = if (selectedTab == 0) FontWeight.Bold else FontWeight.Normal,
                                        color = if (selectedTab == 0) BiliPink else MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 14.sp
                                    )
                                }
                            )
                            Tab(
                                selected = selectedTab == 1,
                                onClick = { scope.launch { tabPagerState.animateScrollToPage(1) } },
                                text = {
                                    val cNum = if (totalCachedComments > 0) FormatUtils.formatCount(totalCachedComments) else ""
                                    Text(
                                        text = if (cNum.isNotEmpty()) "评论 $cNum" else "评论",
                                        fontWeight = if (selectedTab == 1) FontWeight.Bold else FontWeight.Normal,
                                        color = if (selectedTab == 1) BiliPink else MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 14.sp,
                                        maxLines = 1
                                    )
                                }
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        BiliTagPill(
                            text = if (isRefreshingComments) "同步中..." else "离线可用",
                            bgColor = MaterialTheme.colorScheme.primaryContainer,
                            textColor = BiliPink
                        )
                        Spacer(Modifier.width(12.dp))
                    }
                    HorizontalDivider(thickness = 0.6.dp)

                    HorizontalPager(
                        state = tabPagerState,
                        beyondViewportPageCount = 1,
                        userScrollEnabled = selectedRootItem == null,
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    ) { pageIdx ->
                        when (pageIdx) {
                            0 -> {
                                if (videoObj != null) {
                                    VideoIntroTab(
                                        video = videoObj,
                                        pages = pages,
                                        currentCid = currentCid,
                                        activePage = activePage,
                                        totalCachedComments = totalCachedComments,
                                        isRefreshing = isRefreshingComments,
                                        container = container,
                                        onSelectPage = { page ->
                                            if (page.videoFilePath.isNotBlank() && File(page.videoFilePath).exists()) {
                                                currentCid = page.cid
                                                clock.posMs = 0L
                                                seekRevision++
                                                exoPlayer.playWhenReady = true
                                            } else {
                                                Toast.makeText(context, "该分P尚未缓存", Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                        onIncrementalUpdateComments = {
                                            container.cacheEngine.incrementalUpdateComments(activeBvid, settings)
                                            Toast.makeText(context, "开始联网增量更新评论区...", Toast.LENGTH_SHORT).show()
                                        },
                                        onEnterPortraitFull = {
                                            showVerticalComments = false
                                            viewMode = PlayerViewMode.PORTRAIT_FULL
                                            controlsVisible = true
                                        },
                                        onSwitchToComments = { scope.launch { tabPagerState.animateScrollToPage(1) } }
                                    )
                                }
                            }
                            1 -> {
                                CommentSectionTab(
                                    snapshot = commentSnapshot,
                                    totalReplyCountRemote = videoObj?.replyCountTotal ?: 0,
                                    sortMode = sortMode,
                                    onToggleSort = onToggleCommentSort,
                                    onTimestampClick = seekToTimestamp,
                                    onOpenSubReplies = onOpenSubReplies,
                                    onOpenImageGallery = onOpenImageGallery,
                                    onIncrementalRefresh = onIncrementalRefreshComments
                                )
                            }
                        }
                    }
                }

                // 3. Half-Screen "评论详情" Sub-Reply Sheet below playing video
                androidx.compose.animation.AnimatedVisibility(
                    visible = selectedRootItem != null,
                    enter = slideInVertically(initialOffsetY = { it }),
                    exit = slideOutVertically(targetOffsetY = { it }),
                    modifier = Modifier.fillMaxSize()
                ) {
                    val root = selectedRootItem
                    if (root != null) {
                        SubReplyDetailPanel(
                            rootItem = root,
                            subReplyItems = activeSubReplyItems,
                            sortByHot = subReplySortByHot,
                            onToggleSort = { subReplySortByHot = !subReplySortByHot },
                            onTimestampClick = seekToTimestamp,
                            onOpenImageGallery = { pics, idx -> galleryState = pics to idx },
                            onClose = { selectedRootItem = null }
                        )
                    }
                }
            }
        }
    }

    if (showDanmakuSettings) {
        DanmakuSettingsOverlay(
            config = settings.danmakuConfig,
            isPortraitFull = isPortraitFull,
            isLandscapeDrawer = isLandscapeFull,
            onConfigChange = { next ->
                container.settingsStore.update { it.copy(danmakuConfig = next) }
            },
            onDismiss = { showDanmakuSettings = false }
        )
    }

    galleryState?.let { (pics, idx) ->
        FullScreenImageViewerDialog(
            pictures = pics,
            initialIndex = idx,
            mediaCache = container.mediaCacheManager,
            onDismiss = { galleryState = null }
        )
    }
}

@Composable
private fun PlayerGestureLayer(
    context: Context,
    activity: Activity?,
    exoPlayer: ExoPlayer,
    clock: PlaybackClockState,
    isLandscapeFullscreen: Boolean,
    isTransforming: Boolean,
    onSingleTap: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onLongPressSpeedStart: () -> Unit,
    onLongPressSpeedEnd: () -> Unit,
    onHudUpdate: (String?) -> Unit,
    onTransientHudUpdate: (String) -> Unit
) {
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val haptic = LocalHapticFeedback.current
    val latestOnSingleTap by rememberUpdatedState(onSingleTap)
    val latestOnTogglePlay by rememberUpdatedState(onTogglePlay)
    val latestOnSeekTo by rememberUpdatedState(onSeekTo)
    val latestOnSpeedStart by rememberUpdatedState(onLongPressSpeedStart)
    val latestOnSpeedEnd by rememberUpdatedState(onLongPressSpeedEnd)
    val latestOnHudUpdate by rememberUpdatedState(onHudUpdate)
    val latestOnTransientHudUpdate by rememberUpdatedState(onTransientHudUpdate)
    val latestIsLandscapeFullscreen by rememberUpdatedState(isLandscapeFullscreen)
    val latestIsTransforming by rememberUpdatedState(isTransforming)

    var dragMode by remember { mutableIntStateOf(0) } // 0=none, 1=seek, 2=brightness, 3=volume
    var seekStartMs by remember { mutableLongStateOf(0L) }
    var seekTargetMs by remember { mutableLongStateOf(0L) }
    var startBrightness by remember { mutableFloatStateOf(0.5f) }
    var startVolume by remember { mutableFloatStateOf(0.5f) }
    var longPressBoosted by remember { mutableStateOf(false) }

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
                        if (!PortraitModeHelper.isLongPressSpeedZone(offset.x / w, sideBoundaryFraction = 0.28f)) {
                            return@detectTapGestures
                        }
                        longPressBoosted = true
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        latestOnSpeedStart()
                    },
                    onDoubleTap = { offset ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val cur = exoPlayer.currentPosition.coerceAtLeast(0L)
                        val dur = exoPlayer.duration.coerceAtLeast(1L)
                        when {
                            offset.x < w * 0.28f -> {
                                val next = (cur - 10_000L).coerceAtLeast(0L)
                                latestOnSeekTo(next)
                                latestOnTransientHudUpdate("快退 10s · ${FormatUtils.formatDurationMs(next)}")
                            }
                            offset.x > w * 0.72f -> {
                                val next = (cur + 10_000L).coerceAtMost(dur)
                                latestOnSeekTo(next)
                                latestOnTransientHudUpdate("快进 10s · ${FormatUtils.formatDurationMs(next)}")
                            }
                            latestIsLandscapeFullscreen -> latestOnTogglePlay()
                            else -> Unit
                        }
                    }
                )
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = {
                        dragMode = 0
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
                            return@detectDragGestures
                        }
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        if (dragMode == 0) {
                            if (abs(dragAmount.x) > abs(dragAmount.y) && abs(dragAmount.x) > 4f) {
                                dragMode = 1
                            } else if (abs(dragAmount.y) > 4f) {
                                dragMode = if (change.position.x < w / 2f) 2 else 3
                            }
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
                        }
                    },
                    onDragEnd = {
                        if (!latestIsTransforming && dragMode == 1) latestOnSeekTo(seekTargetMs)
                        dragMode = 0
                        if (!latestIsTransforming) latestOnHudUpdate(null)
                    },
                    onDragCancel = {
                        dragMode = 0
                        if (!latestIsTransforming) latestOnHudUpdate(null)
                    }
                )
            }
    )
}

@Composable
private fun BiliPlayerControlsOverlay(
    title: String,
    qualityBadge: String,
    isPlaying: Boolean,
    clock: PlaybackClockState,
    playbackSpeed: Float,
    playbackEndBehavior: PlaybackEndBehavior,
    showDanmaku: Boolean,
    hasDanmaku: Boolean,
    isLandscapeFullscreen: Boolean,
    onBack: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleDanmaku: () -> Unit,
    onOpenDanmakuSettings: () -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onSelectEndBehavior: (PlaybackEndBehavior) -> Unit,
    onEnterPortraitFull: () -> Unit,
    onToggleLandscapeFullscreen: () -> Unit
) {
    var speedMenuExpanded by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent)))
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
            }
            if (isLandscapeFullscreen) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
            } else {
                Spacer(Modifier.weight(1f))
            }

            if (hasDanmaku) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.White.copy(alpha = if (showDanmaku) 0.24f else 0.12f))
                        .then(
                            if (showDanmaku) {
                                Modifier.border(0.6.dp, Color.White.copy(alpha = 0.30f), RoundedCornerShape(4.dp))
                            } else {
                                Modifier
                            }
                        )
                        .clickable { onToggleDanmaku() }
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = if (showDanmaku) "弹 开" else "弹 关",
                        color = Color.White.copy(alpha = if (showDanmaku) 0.95f else 0.55f),
                        fontSize = 11.sp,
                        fontWeight = if (showDanmaku) FontWeight.Medium else FontWeight.Normal
                    )
                }
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.White.copy(alpha = 0.18f))
                        .clickable { onOpenDanmakuSettings() }
                        .padding(horizontal = 6.dp, vertical = 3.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = "弹幕设置",
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                }
                Spacer(Modifier.width(8.dp))
            }

            Box {
                Text(
                    text = if (playbackSpeed == 1.0f) "倍速" else "${playbackSpeed}x",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.White.copy(alpha = 0.18f))
                        .clickable { speedMenuExpanded = true }
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                )
                DropdownMenu(
                    expanded = speedMenuExpanded,
                    onDismissRequest = { speedMenuExpanded = false }
                ) {
                    listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { spd ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "${spd}x",
                                    color = if (spd == playbackSpeed) BiliPink else MaterialTheme.colorScheme.onSurface,
                                    fontWeight = if (spd == playbackSpeed) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            onClick = {
                                onSelectSpeed(spd)
                                speedMenuExpanded = false
                            }
                        )
                    }
                    HorizontalDivider(thickness = 0.5.dp)
                    listOf(
                        Triple(PlaybackEndBehavior.LOOP, Icons.Default.RepeatOne, "播完：自动重播"),
                        Triple(PlaybackEndBehavior.AUTO_NEXT, Icons.Default.SkipNext, "播完：自动刷下一个"),
                        Triple(PlaybackEndBehavior.PAUSE, Icons.Default.PauseCircleOutline, "播完：自动暂停")
                    ).forEach { (behavior, icon, label) ->
                        val selected = playbackEndBehavior == behavior
                        DropdownMenuItem(
                            leadingIcon = {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = if (selected) BiliPink else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            text = {
                                Text(
                                    text = label,
                                    color = if (selected) BiliPink else MaterialTheme.colorScheme.onSurface,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            onClick = {
                                onSelectEndBehavior(behavior)
                                speedMenuExpanded = false
                            }
                        )
                    }
                }
            }

            if (qualityBadge.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = qualityBadge,
                    color = Color.White,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.White.copy(alpha = 0.18f))
                        .padding(horizontal = 6.dp, vertical = 3.dp)
                )
            }
            Spacer(Modifier.width(6.dp))
        }

        IconButton(
            onClick = onTogglePlay,
            modifier = Modifier
                .align(Alignment.Center)
                .size(54.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.48f))
        ) {
            Icon(
                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = if (isPlaying) "暂停" else "播放",
                tint = Color.White,
                modifier = Modifier.size(34.dp)
            )
        }

        // Isolated seek row: ONLY this small row reads clock.posMs / clock.durationMs
        PlaybackSeekRow(
            isPlaying = isPlaying,
            clock = clock,
            isLandscapeFullscreen = isLandscapeFullscreen,
            onTogglePlay = onTogglePlay,
            onSeek = onSeek,
            onEnterPortraitFull = onEnterPortraitFull,
            onToggleLandscapeFullscreen = onToggleLandscapeFullscreen,
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
        )
    }
}

@Composable
private fun PlaybackSeekRow(
    isPlaying: Boolean,
    clock: PlaybackClockState,
    isLandscapeFullscreen: Boolean,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
    onEnterPortraitFull: () -> Unit,
    onToggleLandscapeFullscreen: () -> Unit,
    modifier: Modifier = Modifier
) {
    val posMs = clock.posMs
    val durMs = clock.durationMs.coerceAtLeast(1L)
    Row(
        modifier = modifier
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onTogglePlay, modifier = Modifier.size(32.dp)) {
            Icon(
                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(22.dp)
            )
        }
        Text(
            text = FormatUtils.formatDurationMs(posMs),
            color = Color.White,
            fontSize = 11.sp
        )
        Slider(
            value = (posMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f),
            onValueChange = { fraction -> onSeek((fraction * durMs).toLong()) },
            colors = SliderDefaults.colors(
                thumbColor = BiliPink,
                activeTrackColor = BiliPink,
                inactiveTrackColor = Color.White.copy(alpha = 0.35f)
            ),
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 6.dp)
        )
        Text(
            text = FormatUtils.formatDurationMs(durMs),
            color = Color.White,
            fontSize = 11.sp
        )
        if (!isLandscapeFullscreen) {
            IconButton(onClick = onEnterPortraitFull, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = Icons.Default.StayCurrentPortrait,
                    contentDescription = "竖屏播放模式",
                    tint = Color.White,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
        IconButton(onClick = onToggleLandscapeFullscreen, modifier = Modifier.size(34.dp)) {
            Icon(
                imageVector = if (isLandscapeFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                contentDescription = "横屏全屏切换",
                tint = Color.White,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
private fun PagerSyncedTabIndicator(
    pagerState: PagerState,
    tabPositions: List<TabPosition>
) {
    if (tabPositions.isEmpty()) return
    val currentIdx = pagerState.currentPage.coerceIn(0, tabPositions.lastIndex)
    val offsetFraction = pagerState.currentPageOffsetFraction
    val nextIdx = (currentIdx + if (offsetFraction >= 0f) 1 else -1).coerceIn(0, tabPositions.lastIndex)
    val frac = abs(offsetFraction).coerceIn(0f, 1f)
    val curPos = tabPositions[currentIdx]
    val nxtPos = tabPositions[nextIdx]
    val indicatorLeft = lerp(curPos.left, nxtPos.left, frac)
    val indicatorWidth = lerp(curPos.width, nxtPos.width, frac)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .wrapContentSize(Alignment.BottomStart)
            .offset(x = indicatorLeft)
            .width(indicatorWidth)
            .height(2.5.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(38.dp)
                .height(2.5.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(BiliPink)
        )
    }
}

@Composable
private fun VideoIntroTab(
    video: CachedVideoEntity,
    pages: List<CachedPageEntity>,
    currentCid: Long,
    activePage: CachedPageEntity?,
    totalCachedComments: Int,
    isRefreshing: Boolean,
    container: AppContainer,
    onSelectPage: (CachedPageEntity) -> Unit,
    onIncrementalUpdateComments: () -> Unit,
    onEnterPortraitFull: () -> Unit,
    onSwitchToComments: () -> Unit
) {
    val context = LocalContext.current
    var descExpanded by remember { mutableStateOf(false) }
    val backupController = rememberBackupTransferController(container)
    val mp4ExportController = rememberMp4ExportController(container)
    val ownerFaceReq = remember(video.ownerFaceLocalPath, video.ownerFaceUrl) {
        buildThumbRequest(context, resolveImageModel(video.ownerFaceLocalPath, video.ownerFaceUrl, container.mediaCacheManager), 112)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AsyncImage(
                model = ownerFaceReq,
                contentDescription = video.ownerName,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = video.ownerName.ifBlank { "UP主" },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = BiliPink
                )
                Text(
                    text = "BV号：${video.bvid}",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            BiliTagPill(
                text = video.qualityDesc.ifBlank { "离线视频" },
                bgColor = MaterialTheme.colorScheme.surfaceVariant,
                textColor = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { descExpanded = !descExpanded },
            verticalAlignment = Alignment.Top
        ) {
            Text(
                text = video.title,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 22.sp,
                maxLines = if (descExpanded) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = if (descExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                contentDescription = "展开简介",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(Modifier.height(6.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.PlayCircleOutline, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(3.dp))
                Text(FormatUtils.formatCount(video.viewCount), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Subtitles, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(3.dp))
                Text(FormatUtils.formatCount(video.danmakuCount), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                text = FormatUtils.formatPubDate(video.pubdate),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (descExpanded && video.desc.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = video.desc,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceAround
        ) {
            StatIconColumn(Icons.Outlined.ThumbUp, FormatUtils.formatCount(video.likeCount))
            StatIconColumn(Icons.Outlined.MonetizationOn, FormatUtils.formatCount(video.coinCount))
            StatIconColumn(Icons.Outlined.StarBorder, FormatUtils.formatCount(video.favCount))
            StatIconColumn(Icons.Outlined.Share, FormatUtils.formatCount(video.shareCount))
        }

        if (pages.size > 1) {
            Spacer(Modifier.height(16.dp))
            HorizontalDivider(thickness = 0.6.dp)
            Spacer(Modifier.height(12.dp))
            Text("选集分P (${pages.size})", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                pages.forEach { p ->
                    val isCurrent = p.cid == currentCid
                    val isReady = p.videoFilePath.isNotBlank() && File(p.videoFilePath).exists()
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (isCurrent) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant
                            )
                            .border(
                                width = if (isCurrent) 1.dp else 0.dp,
                                color = if (isCurrent) BiliPink else Color.Transparent,
                                shape = RoundedCornerShape(8.dp)
                            )
                            .clickable { onSelectPage(p) }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Column {
                            Text(
                                text = "P${p.page} ${p.partTitle}",
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (isCurrent) BiliPink else MaterialTheme.colorScheme.onBackground,
                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal
                            )
                            Text(
                                text = if (isReady) "已离线缓存" else "未缓存",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        HorizontalDivider(thickness = 0.6.dp)
        Spacer(Modifier.height(14.dp))

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("离线缓存档案", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "视频占用：${FormatUtils.formatBytes(video.totalSizeBytes)} · 画质：${video.qualityDesc.ifBlank { "默认" }}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "已缓存评论：$totalCachedComments 条（点击顶部「评论」Tab 即可断网浏览）",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (video.statusMessage.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "状态：${video.statusMessage}",
                        fontSize = 11.sp,
                        color = BiliPink
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onSwitchToComments,
                        colors = ButtonDefaults.buttonColors(containerColor = BiliPink),
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("去看离线评论区", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Button(
                        onClick = onIncrementalUpdateComments,
                        enabled = !isRefreshing,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        ),
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (isRefreshing) "更新中" else "更新评论", fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onEnterPortraitFull,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.StayCurrentPortrait, contentDescription = null, tint = BiliPink, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("进入沉浸竖屏播放模式（支持上滑切视频/长按2x）", color = BiliPink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = {
                        val vPath = activePage?.videoFilePath?.ifBlank { video.videoFilePath } ?: video.videoFilePath
                        val aPath = activePage?.audioFilePath?.ifBlank { video.audioFilePath } ?: video.audioFilePath
                        if (vPath.isBlank() || !File(vPath).exists()) {
                            Toast.makeText(context, "当前分P尚未缓存完本地视频文件", Toast.LENGTH_SHORT).show()
                        } else {
                            val isMulti = pages.size > 1
                            mp4ExportController.exportSource(
                                Mp4ExportSource(
                                    bvid = video.bvid,
                                    title = video.title,
                                    page = if (isMulti) activePage?.page else null,
                                    partTitle = if (isMulti) activePage?.partTitle else null,
                                    partLabel = if (isMulti && activePage != null) "P${activePage.page} ${activePage.partTitle}" else null,
                                    videoFilePath = vPath,
                                    audioFilePath = aPath.takeIf { it.isNotBlank() && File(it).exists() }.orEmpty(),
                                    durationSec = activePage?.durationSec?.takeIf { it > 0 } ?: video.durationSec
                                )
                            )
                        }
                    },
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.MovieCreation, contentDescription = null, tint = BiliPink, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (pages.size > 1 && activePage != null) {
                            "导出当前分P合成 MP4（P${activePage.page}）"
                        } else {
                            "导出合成 MP4 视频（可发微信/相册）"
                        },
                        color = BiliPink,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = { backupController.exportVideo(video.bvid, video.title) },
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.IosShare, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("导出视频及评论区离线包 (.bilicache)", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun StatIconColumn(icon: ImageVector, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
