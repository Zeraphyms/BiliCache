package com.bilicache.app.data.cache

import com.bilicache.app.data.api.BiliApiClient
import com.bilicache.app.data.api.BiliApiException
import com.bilicache.app.data.db.BiliDatabase
import com.bilicache.app.data.db.CachedCommentEntity
import com.bilicache.app.data.db.CachedPageEntity
import com.bilicache.app.data.db.CachedVideoEntity
import com.bilicache.app.data.model.CacheRequestOptions
import com.bilicache.app.data.model.CacheStatus
import com.bilicache.app.data.model.CommentMainPage
import com.bilicache.app.data.model.RemoteComment
import com.bilicache.app.data.model.SubReplyPage
import com.bilicache.app.util.FormatUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.util.ArrayDeque
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

data class ActiveTaskState(
    val bvid: String,
    val title: String,
    val status: CacheStatus,
    val progress: Float,
    val statusMessage: String,
    val speedBytesPerSec: Long = 0L
)

internal data class SubReplyTarget(
    val rpid: Long,
    val isTop: Boolean,
    val isUpOwner: Boolean,
    val isUpReplied: Boolean,
    val likeCount: Int,
    val rcount: Int,
    val hotOrder: Int
) {
    val isHotTier: Boolean
        get() = isTop || isUpOwner || isUpReplied || likeCount >= 50 || hotOrder in 0 until 100
}

internal data class SubReplyPlan(
    val actualPageSize: Int,
    val totalPages: Int,
    val startPageAfterFirst: Int
)

private sealed interface SubPageOutcome {
    data class Success(val page: SubReplyPage) : SubPageOutcome
    data object AuthLimited : SubPageOutcome
    data object Failed : SubPageOutcome
}

/**
 * Sliding-window comments/sec speed estimator (6s window) for smooth, jitter-free progress display.
 */
internal class CommentSpeedTracker(
    private val windowMs: Long = 6000L,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val samples = ArrayDeque<Pair<Long, Int>>()
    private var windowSum = 0
    private val lock = Any()

    fun record(count: Int, nowMs: Long = clockMs()) {
        if (count <= 0) return
        synchronized(lock) {
            samples.addLast(nowMs to count)
            windowSum += count
            pruneLocked(nowMs)
        }
    }

    fun itemsPerSecond(nowMs: Long = clockMs()): Int = synchronized(lock) {
        pruneLocked(nowMs)
        if (samples.isEmpty() || windowSum <= 0) return 0
        val oldest = samples.first().first
        val spanMs = (nowMs - oldest).coerceAtLeast(1000L)
        ((windowSum * 1000.0) / spanMs).roundToInt()
    }

    private fun pruneLocked(nowMs: Long) {
        val cutoff = nowMs - windowMs
        while (samples.isNotEmpty() && samples.first().first < cutoff) {
            windowSum -= samples.removeFirst().second
        }
    }
}

class CacheEngine(
    private val api: BiliApiClient,
    private val db: BiliDatabase,
    private val mediaCache: MediaCacheManager,
    private val httpClient: OkHttpClient,
    private val onStartForeground: () -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val emoteListSer = ListSerializer(com.bilicache.app.data.model.CommentEmote.serializer())
    private val pictureListSer = ListSerializer(com.bilicache.app.data.model.CommentPicture.serializer())
    private val rangeDownloader = ParallelRangeDownloader(httpClient = httpClient, concurrency = 6)

    private val runningJobs = ConcurrentHashMap<String, Job>()
    private val savedOptions = ConcurrentHashMap<String, CacheRequestOptions>()

    private val _activeTasks = MutableStateFlow<Map<String, ActiveTaskState>>(emptyMap())
    val activeTasks: StateFlow<Map<String, ActiveTaskState>> = _activeTasks.asStateFlow()

    fun enqueue(options: CacheRequestOptions) {
        savedOptions[options.bvid] = options
        runningJobs[options.bvid]?.cancel()
        onStartForeground()

        val job = scope.launch {
            runCachePipeline(options)
        }
        runningJobs[options.bvid] = job
        job.invokeOnCompletion {
            // Compare-and-remove prevents an old cancelled job from removing a newly enqueued job
            runningJobs.remove(options.bvid, job)
        }
    }

    fun pause(bvid: String) {
        runningJobs[bvid]?.cancel()
        runningJobs.remove(bvid)
        scope.launch {
            val existing = db.videoDao().getVideo(bvid) ?: return@launch
            val hasPlayableLocalVideo = existing.videoFilePath.isNotBlank() && File(existing.videoFilePath).exists()
            if (existing.status != CacheStatus.COMPLETED.name && !hasPlayableLocalVideo) {
                db.videoDao().updateProgress(bvid, CacheStatus.PAUSED.name, existing.progress, "已暂停缓存")
            }
            _activeTasks.update { it - bvid }
        }
    }

    fun resume(bvid: String) {
        val cachedOpts = savedOptions[bvid]
        if (cachedOpts != null) {
            enqueue(cachedOpts)
        } else {
            scope.launch {
                val existing = db.videoDao().getVideo(bvid)
                enqueue(CacheRequestOptions(bvid = bvid, quality = existing?.quality ?: 80))
            }
        }
    }

    fun incrementalUpdateComments(bvid: String, settings: AppSettings) {
        val opts = CacheRequestOptions(
            bvid = bvid,
            commentMode = settings.defaultCommentMode,
            maxMainComments = settings.defaultMaxComments,
            cacheSubReplies = settings.cacheSubReplies,
            cacheCommentImages = settings.cacheCommentImages,
            cacheAvatarsAndEmotes = settings.cacheAvatarsAndEmotes,
            hotAvatarLimit = settings.defaultHotAvatarLimit,
            safeThrottle = settings.safeThrottle,
            incrementalCommentsOnly = true
        )
        enqueue(opts)
    }

    fun deleteCache(bvid: String) {
        runningJobs[bvid]?.cancel()
        runningJobs.remove(bvid)
        _activeTasks.update { it - bvid }
        scope.launch {
            val video = db.videoDao().getVideo(bvid)
            if (video != null) {
                db.commentDao().deleteForOid(video.aid)
            }
            db.videoDao().deletePagesForVideo(bvid)
            db.videoDao().deleteVideo(bvid)
            mediaCache.deleteVideoFiles(bvid)
        }
    }

    private fun isJobStillOwner(bvid: String, ownerJob: Job?): Boolean {
        if (ownerJob != null && !ownerJob.isActive) return false
        val current = runningJobs[bvid]
        return current == null || ownerJob == null || current == ownerJob
    }

    private fun clearLiveTaskIfOwner(bvid: String, ownerJob: Job?) {
        val current = runningJobs[bvid]
        if (current == null || ownerJob == null || current == ownerJob) {
            _activeTasks.update { it - bvid }
        }
    }

    private fun updateLiveState(
        bvid: String,
        title: String,
        status: CacheStatus,
        progress: Float,
        message: String,
        speed: Long = 0L
    ) {
        _activeTasks.update { map ->
            map + (bvid to ActiveTaskState(bvid, title, status, progress.coerceIn(0f, 1f), message, speed))
        }
    }

    private suspend fun runCachePipeline(options: CacheRequestOptions) {
        val bvid = options.bvid
        val ownerJob = coroutineContext[Job]
        val existingBeforeStart = db.videoDao().getVideo(bvid)
        val preserveCompletedState = options.incrementalCommentsOnly && existingBeforeStart != null &&
            (existingBeforeStart.status == CacheStatus.COMPLETED.name ||
                (existingBeforeStart.videoFilePath.isNotBlank() && File(existingBeforeStart.videoFilePath).exists()))
        var videoTitle = existingBeforeStart?.title?.ifBlank { bvid } ?: bvid

        try {
            // Pure incremental comment update on an already-cached video:
            // NEVER overwrite local title/desc/cover/status even if Bilibili deleted or replaced the original video!
            if (preserveCompletedState) {
                val baseVideo = existingBeforeStart!!
                updateLiveState(bvid, videoTitle, CacheStatus.DOWNLOADING_COMMENTS, 0.05f, "正在联网增量更新评论区...")
                val commentWarn = crawlCommentsWithPipelinedMedia(
                    bvid = bvid,
                    oid = baseVideo.aid,
                    upMid = baseVideo.ownerMid,
                    videoTitle = videoTitle,
                    options = options,
                    ownerJob = ownerJob,
                    commentStartProgress = 0.05f,
                    commentEndProgress = 0.85f,
                    mediaEndProgress = 0.99f,
                    preserveCompletedDbStatus = true
                )

                val totalCachedComments = db.commentDao().countForOid(baseVideo.aid)
                val latest = db.videoDao().getVideo(bvid) ?: baseVideo
                val doneMessage = if (commentWarn != null) {
                    "已保留本地缓存 · 共 $totalCachedComments 条评论 ($commentWarn)"
                } else {
                    "增量更新完成 · 共 $totalCachedComments 条评论"
                }
                db.videoDao().upsertVideo(
                    latest.copy(
                        cachedCommentCount = totalCachedComments,
                        status = CacheStatus.COMPLETED.name,
                        progress = 1f,
                        statusMessage = doneMessage,
                        updatedAt = System.currentTimeMillis()
                    )
                )
                clearLiveTaskIfOwner(bvid, ownerJob)
                return
            }

            updateLiveState(bvid, videoTitle, CacheStatus.QUEUED, 0.02f, "正在解析视频信息...")
            val remoteInfo = api.getVideoInfo(bvid = bvid)
            videoTitle = remoteInfo.title

            val existing = db.videoDao().getVideo(bvid)

            // Cache video cover & UP owner avatar right away
            val coverLocal = mediaCache.cacheAsset(remoteInfo.coverUrl, "COVER") ?: existing?.coverLocalPath.orEmpty()
            val ownerFaceLocal = mediaCache.cacheAsset(remoteInfo.ownerFaceUrl, "AVATAR", useCompactAvatar = true)
                ?: existing?.ownerFaceLocalPath.orEmpty()

            val initialEntity = (existing ?: CachedVideoEntity(
                bvid = remoteInfo.bvid,
                aid = remoteInfo.aid,
                cid = remoteInfo.cid,
                title = remoteInfo.title,
                desc = remoteInfo.desc,
                coverUrl = remoteInfo.coverUrl
            )).copy(
                aid = remoteInfo.aid,
                cid = remoteInfo.cid,
                title = remoteInfo.title,
                desc = remoteInfo.desc,
                coverUrl = remoteInfo.coverUrl,
                coverLocalPath = coverLocal,
                durationSec = remoteInfo.durationSec,
                pubdate = remoteInfo.pubdate,
                ownerMid = remoteInfo.ownerMid,
                ownerName = remoteInfo.ownerName,
                ownerFaceUrl = remoteInfo.ownerFaceUrl,
                ownerFaceLocalPath = ownerFaceLocal,
                viewCount = remoteInfo.viewCount,
                danmakuCount = remoteInfo.danmakuCount,
                likeCount = remoteInfo.likeCount,
                coinCount = remoteInfo.coinCount,
                favCount = remoteInfo.favCount,
                shareCount = remoteInfo.shareCount,
                replyCountTotal = remoteInfo.replyCount.toInt(),
                status = if (options.incrementalCommentsOnly) CacheStatus.DOWNLOADING_COMMENTS.name else CacheStatus.DOWNLOADING_VIDEO.name,
                statusMessage = if (options.incrementalCommentsOnly) "正在增量更新评论区..." else "准备下载视频流...",
                updatedAt = System.currentTimeMillis()
            )
            db.videoDao().upsertVideo(initialEntity)

            // Ensure all pages are registered in DB
            val existingPages = db.videoDao().getPages(bvid).associateBy { it.cid }
            val pageEntities = remoteInfo.pages.map { p ->
                val prev = existingPages[p.cid]
                prev?.copy(partTitle = p.partTitle, durationSec = p.durationSec) ?: CachedPageEntity(
                    bvid = bvid,
                    cid = p.cid,
                    page = p.page,
                    partTitle = p.partTitle,
                    durationSec = p.durationSec,
                    status = CacheStatus.QUEUED.name
                )
            }
            if (pageEntities.isNotEmpty()) {
                db.videoDao().upsertPages(pageEntities)
            }

            // Stage 1: Video + Audio + Danmaku download (skip when incrementalCommentsOnly)
            if (!options.incrementalCommentsOnly) {
                val targetCids = options.selectedCids.ifEmpty {
                    listOf(remoteInfo.pages.firstOrNull()?.cid ?: remoteInfo.cid)
                }
                val totalPages = targetCids.size.coerceAtLeast(1)
                var primaryVideoPath = initialEntity.videoFilePath
                var primaryAudioPath = initialEntity.audioFilePath
                var primaryDanmakuPath = initialEntity.danmakuFilePath
                var primaryQualityDesc = initialEntity.qualityDesc

                for ((index, cid) in targetCids.withIndex()) {
                    val pageObj = remoteInfo.pages.firstOrNull { it.cid == cid }
                    val pageLabel = if (totalPages > 1) "P${pageObj?.page ?: (index + 1)} " else ""
                    val baseProgress = 0.05f + (index.toFloat() / totalPages) * 0.45f
                    val sliceSpan = 0.45f / totalPages

                    updateLiveState(bvid, videoTitle, CacheStatus.DOWNLOADING_VIDEO, baseProgress, "${pageLabel}获取播放地址...")
                    val playInfo = api.getPlayUrl(bvid, cid, options.quality)
                    val cidDir = mediaCache.getVideoDir(bvid, cid)

                    val videoFile = File(cidDir, if (playInfo.isDash) "video.m4s" else "video.mp4")
                    val audioFile = if (playInfo.isDash && !playInfo.audioUrl.isNullOrBlank()) {
                        File(cidDir, "audio.m4s")
                    } else null

                    // Download video (6-shard parallel Range + smart non-PCDN ranking), audio, and danmaku concurrently!
                    var dmPath = ""
                    coroutineScope {
                        val audioDeferred = if (audioFile != null && !playInfo.audioUrl.isNullOrBlank()) {
                            async(Dispatchers.IO) {
                                rangeDownloader.download(
                                    primaryUrl = playInfo.audioUrl,
                                    backupUrls = playInfo.audioBackupUrls,
                                    targetFile = audioFile,
                                    referer = "https://www.bilibili.com/video/$bvid"
                                )
                            }
                        } else null

                        val danmakuDeferred = if (options.cacheDanmaku) {
                            async(Dispatchers.IO) {
                                val dmFile = File(cidDir, "danmaku.xml")
                                runCatching {
                                    val xml = api.fetchDanmakuXml(cid)
                                    if (xml.isNotBlank()) {
                                        dmFile.writeText(xml, Charsets.UTF_8)
                                        dmFile.absolutePath
                                    } else ""
                                }.getOrDefault("")
                            }
                        } else null

                        rangeDownloader.download(
                            primaryUrl = playInfo.videoUrl,
                            backupUrls = playInfo.videoBackupUrls,
                            targetFile = videoFile,
                            referer = "https://www.bilibili.com/video/$bvid"
                        ) { pct, speed ->
                            val totalPct = baseProgress + sliceSpan * (pct * 0.94f)
                            val msg = "${pageLabel}高速缓存 ${playInfo.qualityDesc} (${(pct * 100).toInt()}%) · ${FormatUtils.formatBytes(speed)}/s"
                            updateLiveState(bvid, videoTitle, CacheStatus.DOWNLOADING_VIDEO, totalPct, msg, speed)
                            db.videoDao().updateProgress(bvid, CacheStatus.DOWNLOADING_VIDEO.name, totalPct, msg)
                        }

                        audioDeferred?.await()
                        dmPath = danmakuDeferred?.await().orEmpty()
                    }

                    val pageBytes = videoFile.length() + (audioFile?.length() ?: 0L) +
                        (if (dmPath.isNotBlank()) File(dmPath).length() else 0L)

                    db.videoDao().upsertPage(
                        CachedPageEntity(
                            bvid = bvid,
                            cid = cid,
                            page = pageObj?.page ?: (index + 1),
                            partTitle = pageObj?.partTitle ?: remoteInfo.title,
                            durationSec = pageObj?.durationSec ?: remoteInfo.durationSec,
                            videoFilePath = videoFile.absolutePath,
                            audioFilePath = audioFile?.absolutePath.orEmpty(),
                            danmakuFilePath = dmPath,
                            qualityDesc = playInfo.qualityDesc,
                            sizeBytes = pageBytes,
                            status = CacheStatus.COMPLETED.name,
                            progress = 1f
                        )
                    )

                    if (index == 0) {
                        primaryVideoPath = videoFile.absolutePath
                        primaryAudioPath = audioFile?.absolutePath.orEmpty()
                        primaryDanmakuPath = dmPath
                        primaryQualityDesc = playInfo.qualityDesc
                    }
                }

                val currentVideo = db.videoDao().getVideo(bvid) ?: initialEntity
                val videoDirSize = mediaCache.calculateDirectorySize(File(mediaCache.videosDir, bvid))
                db.videoDao().upsertVideo(
                    currentVideo.copy(
                        videoFilePath = primaryVideoPath,
                        audioFilePath = primaryAudioPath,
                        danmakuFilePath = primaryDanmakuPath,
                        quality = options.quality,
                        qualityDesc = primaryQualityDesc,
                        totalSizeBytes = videoDirSize,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }

            // Stage 2 + 3 (Pipelined!): Crawl comments with hot-first sub-replies while 8 background CDN workers cache media
            val commentStartProgress = if (options.incrementalCommentsOnly) 0.05f else 0.50f
            val commentEndProgress = if (options.incrementalCommentsOnly) 0.85f else 0.90f
            val mediaEndProgress = 0.99f

            val commentWarn = crawlCommentsWithPipelinedMedia(
                bvid = bvid,
                oid = remoteInfo.aid,
                upMid = remoteInfo.ownerMid,
                videoTitle = videoTitle,
                options = options,
                ownerJob = ownerJob,
                commentStartProgress = commentStartProgress,
                commentEndProgress = commentEndProgress,
                mediaEndProgress = mediaEndProgress,
                preserveCompletedDbStatus = false
            )

            val totalCachedComments = db.commentDao().countForOid(remoteInfo.aid)
            val finalSize = mediaCache.calculateDirectorySize(File(mediaCache.videosDir, bvid))
            val latestVideo = db.videoDao().getVideo(bvid) ?: initialEntity
            val doneMessage = if (commentWarn != null) {
                "缓存完成 · 共 $totalCachedComments 条评论 ($commentWarn)"
            } else {
                "缓存完成 · 共 $totalCachedComments 条评论"
            }

            db.videoDao().upsertVideo(
                latestVideo.copy(
                    cachedCommentCount = totalCachedComments,
                    totalSizeBytes = finalSize,
                    status = CacheStatus.COMPLETED.name,
                    progress = 1f,
                    statusMessage = doneMessage,
                    updatedAt = System.currentTimeMillis()
                )
            )
            clearLiveTaskIfOwner(bvid, ownerJob)
        } catch (ce: CancellationException) {
            clearLiveTaskIfOwner(bvid, ownerJob)
            throw ce
        } catch (e: Exception) {
            val msg = e.message ?: "缓存失败，请重试"
            if (preserveCompletedState) {
                val baseVideo = existingBeforeStart!!
                // Keep completed video 100% intact and playable even if remote video was deleted or offline
                val totalComments = db.commentDao().countForOid(baseVideo.aid)
                db.videoDao().updateProgress(
                    bvid = bvid,
                    status = CacheStatus.COMPLETED.name,
                    progress = 1f,
                    message = "无法更新评论（原视频可能已失效或无网络），已完整保留本地视频与 $totalComments 条评论"
                )
            } else {
                db.videoDao().updateProgress(bvid, CacheStatus.FAILED.name, 0f, "失败: $msg")
            }
            clearLiveTaskIfOwner(bvid, ownerJob)
        }
    }

    /**
     * Pipelined comment crawler + 8 balanced background CDN media workers:
     * - Keeps mobile network/NAT responsive for API calls while caching avatars/emotes/pictures in parallel
     * - Uses deferred batched SQLite writes for MediaAssetDao to eliminate DB write-lock contention
     */
    private suspend fun crawlCommentsWithPipelinedMedia(
        bvid: String,
        oid: Long,
        upMid: Long,
        videoTitle: String,
        options: CacheRequestOptions,
        ownerJob: Job?,
        commentStartProgress: Float,
        commentEndProgress: Float,
        mediaEndProgress: Float,
        preserveCompletedDbStatus: Boolean
    ): String? = coroutineScope {
        val wantMedia = options.cacheAvatarsAndEmotes || options.cacheCommentImages
        val mediaChannel = Channel<Pair<String, String>>(Channel.UNLIMITED)
        val seenUrls = ConcurrentHashMap.newKeySet<String>()
        val mediaTotal = AtomicInteger(0)
        val mediaDone = AtomicInteger(0)

        fun enqueueMediaForComments(comments: List<CachedCommentEntity>) {
            if (!wantMedia || comments.isEmpty()) return
            val assets = collectMediaAssets(
                comments = comments,
                includeAvatarsAndEmotes = options.cacheAvatarsAndEmotes,
                includePictures = options.cacheCommentImages,
                hotAvatarLimit = options.hotAvatarLimit
            )
            for ((rawUrl, type) in assets) {
                val u = FormatUtils.normalizeHttps(rawUrl)
                if (u.isNotBlank() && mediaCache.getCachedPath(u) == null && seenUrls.add(u)) {
                    mediaTotal.incrementAndGet()
                    mediaChannel.trySend(u to type)
                }
            }
        }

        // 8 balanced CDN workers (avoids saturating mobile NAT/uplink while API crawling runs)
        val mediaWorkers = if (wantMedia) {
            List(8) {
                launch(Dispatchers.IO) {
                    for ((url, type) in mediaChannel) {
                        if (!isJobStillOwner(bvid, ownerJob)) break
                        mediaCache.cacheAsset(
                            rawUrl = url,
                            assetType = type,
                            useCompactAvatar = (type == "AVATAR"),
                            deferDbWrite = true
                        )
                        mediaDone.incrementAndGet()
                    }
                }
            }
        } else emptyList()

        val warningNote: String?
        try {
            warningNote = crawlComments(
                bvid = bvid,
                oid = oid,
                upMid = upMid,
                videoTitle = videoTitle,
                options = options,
                ownerJob = ownerJob,
                startProgress = commentStartProgress,
                endProgress = commentEndProgress,
                preserveCompletedDbStatus = preserveCompletedDbStatus,
                onCommentsPersisted = { persisted -> enqueueMediaForComments(persisted) }
            )
        } finally {
            mediaChannel.close()
        }

        // Drain remaining short tail of image-CDN downloads and flush batched DB writes once
        try {
            if (wantMedia && mediaWorkers.isNotEmpty()) {
                val monitorJob = launch(Dispatchers.IO) {
                    while (mediaWorkers.any { it.isActive }) {
                        val tot = mediaTotal.get()
                        val done = mediaDone.get()
                        if (tot > 0 && done < tot) {
                            val frac = commentEndProgress + (mediaEndProgress - commentEndProgress) * (done.toFloat() / tot).coerceIn(0f, 1f)
                            val msg = "正在收尾本地化头像/表情/配图 ($done/$tot)..."
                            updateLiveState(bvid, videoTitle, CacheStatus.DOWNLOADING_MEDIA, frac, msg)
                            if (!preserveCompletedDbStatus) {
                                db.videoDao().updateProgress(bvid, CacheStatus.DOWNLOADING_MEDIA.name, frac, msg)
                            }
                        }
                        delay(350L)
                    }
                }
                mediaWorkers.forEach { it.join() }
                monitorJob.cancel()
            }
        } finally {
            mediaCache.flushPendingAssets()
        }

        warningNote
    }

    private suspend fun crawlComments(
        bvid: String,
        oid: Long,
        upMid: Long,
        videoTitle: String,
        options: CacheRequestOptions,
        ownerJob: Job?,
        startProgress: Float,
        endProgress: Float,
        preserveCompletedDbStatus: Boolean = false,
        onCommentsPersisted: (List<CachedCommentEntity>) -> Unit = {}
    ): String? {
        var warningNote: String? = null
        var fatalStopped = false
        val rate = AdaptiveRateController(safeMode = options.safeThrottle)
        val subSem = Semaphore(rate.subReplyConcurrency)

        val existingVideo = db.videoDao().getVideo(bvid)
        var nextOffset = if (options.incrementalCommentsOnly) "" else existingVideo?.commentNextOffset.orEmpty()
        val isResumingFromOffset = !options.incrementalCommentsOnly && nextOffset.isNotBlank()
        var mainFetchedCount = if (isResumingFromOffset) db.commentDao().countMainForOid(oid) else 0
        var hotOrderCounter = if (isResumingFromOffset) mainFetchedCount else 0
        var totalEstimate = existingVideo?.replyCountTotal?.coerceAtLeast(1) ?: 100
        var pageIndex = 0
        val maxMain = options.maxMainComments // 0 = unlimited
        val unlimitedMainMode = (maxMain == 0)

        // Exact unique rpid set (50,000 Longs ≈ 400KB): eliminates preview/incremental double-counting & backward count jumps!
        val knownRpids = ConcurrentHashMap.newKeySet<Long>().apply {
            addAll(db.commentDao().getAllRpidsForOid(oid))
        }
        val uniqueStoredCount = AtomicInteger(knownRpids.size)
        val attemptedSubRoots = ConcurrentHashMap.newKeySet<Long>()
        val failedHotPages = Collections.synchronizedList(ArrayList<Pair<SubReplyTarget, Int>>())
        val subReplyAuthLimited = AtomicBoolean(false)
        val speedTracker = CommentSpeedTracker()
        val lastUiEmitMs = AtomicLong(0L)
        var lastDbSyncTimeMs = System.currentTimeMillis()

        fun currentProgressRatio(): Float {
            return if (maxMain > 0) {
                val denom = minOf(maxMain, totalEstimate).coerceAtLeast(1)
                (mainFetchedCount.toFloat() / denom).coerceIn(0f, 1f)
            } else {
                (uniqueStoredCount.get().toFloat() / totalEstimate.coerceAtLeast(1)).coerceIn(0f, 0.98f)
            }
        }

        fun formatLiveMessage(phaseLabel: String): String {
            val stored = uniqueStoredCount.get()
            val spd = speedTracker.itemsPerSecond()
            val cooldown = rate.remainingCooldownMs()
            return when {
                cooldown >= 800L -> "触发限流，冷却 ${String.format("%.1f", cooldown / 1000.0)}s · 已缓存 $stored 条"
                spd > 0 -> "$phaseLabel · 已缓存 $stored 条 ($spd 条/秒)"
                else -> "$phaseLabel · 已缓存 $stored 条"
            }
        }

        fun emitUiProgress(phaseLabel: String, force: Boolean = false) {
            val now = System.currentTimeMillis()
            val prev = lastUiEmitMs.get()
            if (!force && now - prev < 350L) return
            if (force || lastUiEmitMs.compareAndSet(prev, now)) {
                val liveProgress = startProgress + (endProgress - startProgress) * currentProgressRatio()
                updateLiveState(bvid, videoTitle, CacheStatus.DOWNLOADING_COMMENTS, liveProgress, formatLiveMessage(phaseLabel))
            }
        }

        suspend fun persistBatch(entities: List<CachedCommentEntity>, phaseLabel: String, forceUi: Boolean = false) {
            if (entities.isEmpty()) return
            db.commentDao().upsertAll(entities)
            onCommentsPersisted(entities)
            for (e in entities) {
                if (knownRpids.add(e.rpid)) {
                    uniqueStoredCount.incrementAndGet()
                }
            }
            speedTracker.record(entities.size)
            emitUiProgress(phaseLabel, force = forceUi)
        }

        updateLiveState(bvid, videoTitle, CacheStatus.DOWNLOADING_COMMENTS, startProgress, "正在高速抓取评论区...")
        if (!preserveCompletedDbStatus) {
            db.videoDao().updateProgress(bvid, CacheStatus.DOWNLOADING_COMMENTS.name, startProgress, "正在高速抓取评论区...")
        }

        // Phase 0: If resuming from a deep offset or crawling in latest-time mode,
        // prioritize repairing any incomplete hot comments already stored in SQLite FIRST!
        if (options.cacheSubReplies && knownRpids.isNotEmpty() && (isResumingFromOffset || options.commentMode == 2)) {
            repairIncompleteHotRoots(
                bvid = bvid,
                oid = oid,
                upMid = upMid,
                limit = 60,
                unlimitedMainMode = unlimitedMainMode,
                ownerJob = ownerJob,
                rate = rate,
                semaphore = subSem,
                attemptedSubRoots = attemptedSubRoots,
                failedHotPages = failedHotPages,
                subReplyAuthLimited = subReplyAuthLimited,
                persistWave = { entities -> persistBatch(entities, "优先补全热评回复") }
            )
        }

        // Phase 1: Main comments pagination + strict hot-first wave sub-reply crawling
        while (isJobStillOwner(bvid, ownerJob)) {
            val mainOutcome = fetchMainPageWithRetry(
                bvid = bvid,
                oid = oid,
                mode = options.commentMode,
                nextOffset = nextOffset,
                ownerJob = ownerJob,
                rate = rate,
                onCooldownNotice = { emitUiProgress("正在抓取评论区", force = true) }
            )

            val page: CommentMainPage = when (mainOutcome) {
                is MainPageResult.Success -> mainOutcome.page
                is MainPageResult.Fatal -> {
                    fatalStopped = true
                    warningNote = mainOutcome.warning
                    break
                }
                is MainPageResult.RetryExhausted -> {
                    if (mainFetchedCount > 0 || preserveCompletedDbStatus || uniqueStoredCount.get() > 0) {
                        warningNote = mainOutcome.warning
                        break
                    } else {
                        throw mainOutcome.cause
                    }
                }
            }

            if (page.allCount > 0) totalEstimate = page.allCount
            val batch = ArrayList<CachedCommentEntity>()
            val targetCandidates = ArrayList<SubReplyTarget>()
            val topRpids = HashSet<Long>()

            // Top pinned comments (first page) — ALWAYS highest priority
            if (pageIndex == 0 && !isResumingFromOffset) {
                page.topReplies.forEachIndexed { idx, top ->
                    topRpids.add(top.rpid)
                    val hotOrder = -100 + idx
                    batch.add(top.toEntity(hotOrder = hotOrder))
                    top.previewSubReplies.forEach { sub ->
                        batch.add(sub.toEntity(hotOrder = Int.MAX_VALUE))
                    }
                    if (options.cacheSubReplies && top.rcount > top.previewSubReplies.size) {
                        targetCandidates.add(
                            SubReplyTarget(
                                rpid = top.rpid,
                                isTop = true,
                                isUpOwner = top.isUpOwner,
                                isUpReplied = top.isUpReplied,
                                likeCount = top.likeCount,
                                rcount = top.rcount,
                                hotOrder = hotOrder
                            )
                        )
                    }
                }
            }

            // Main replies (avoid overwriting pinned comments with isTop=false; keep hotOrder only in HOT mode=3)
            for (reply in page.replies) {
                if (reply.rpid in topRpids) continue
                val assignedHotOrder = if (options.commentMode == 3) hotOrderCounter++ else Int.MAX_VALUE
                batch.add(reply.toEntity(hotOrder = assignedHotOrder))
                mainFetchedCount++
                reply.previewSubReplies.forEach { sub ->
                    batch.add(sub.toEntity(hotOrder = Int.MAX_VALUE))
                }
                if (options.cacheSubReplies && reply.rcount > reply.previewSubReplies.size) {
                    targetCandidates.add(
                        SubReplyTarget(
                            rpid = reply.rpid,
                            isTop = reply.isTop,
                            isUpOwner = reply.isUpOwner,
                            isUpReplied = reply.isUpReplied,
                            likeCount = reply.likeCount,
                            rcount = reply.rcount,
                            hotOrder = assignedHotOrder
                        )
                    )
                }
            }

            if (batch.isNotEmpty()) {
                persistBatch(batch, "正在抓取评论区")
            }

            // Fetch sub-replies strictly prioritizing top/hot comments first, saving progressively per wave!
            if (targetCandidates.isNotEmpty() && !subReplyAuthLimited.get()) {
                fetchSubRepliesPrioritized(
                    bvid = bvid,
                    oid = oid,
                    upMid = upMid,
                    candidates = targetCandidates,
                    incremental = options.incrementalCommentsOnly,
                    unlimitedMainMode = unlimitedMainMode,
                    ownerJob = ownerJob,
                    rate = rate,
                    semaphore = subSem,
                    attemptedSubRoots = attemptedSubRoots,
                    failedHotPages = failedHotPages,
                    subReplyAuthLimited = subReplyAuthLimited,
                    persistWave = { entities, isHot ->
                        val label = if (isHot) "优先缓存热评回复" else "正在抓取楼中楼回复"
                        persistBatch(entities, label)
                    }
                )
            }

            nextOffset = page.nextOffset
            val isStopping = page.isEnd || page.replies.isEmpty() || (maxMain > 0 && mainFetchedCount >= maxMain)
            val nowMs = System.currentTimeMillis()
            val shouldSyncDb = isStopping || pageIndex % 3 == 0 || (nowMs - lastDbSyncTimeMs) >= 1500L

            val storedNow = uniqueStoredCount.get()
            val liveProgress = startProgress + (endProgress - startProgress) * currentProgressRatio()
            val msg = formatLiveMessage("正在抓取评论区")

            if (shouldSyncDb) {
                lastDbSyncTimeMs = nowMs
                db.videoDao().updateCommentSync(
                    bvid = bvid,
                    count = storedNow,
                    nextOffset = nextOffset,
                    complete = page.isEnd
                )
                if (!preserveCompletedDbStatus) {
                    db.videoDao().updateProgress(bvid, CacheStatus.DOWNLOADING_COMMENTS.name, liveProgress, msg)
                }
            }
            emitUiProgress("正在抓取评论区", force = isStopping)

            pageIndex++
            if (page.isEnd || page.replies.isEmpty()) break
            if (maxMain > 0 && mainFetchedCount >= maxMain) {
                if (!page.isEnd) warningNote = "已达设定主评上限 $maxMain 条"
                break
            }
        }

        // Phase 2: Post-crawl Hot Comment Integrity Retry & Unfinished Hot Thread Backfill
        if (!fatalStopped && !subReplyAuthLimited.get() && isJobStillOwner(bvid, ownerJob) && options.cacheSubReplies) {
            // 2a. Retry any individual pages of hot threads that failed during a momentary 412/network glitch
            val retrySnapshot = synchronized(failedHotPages) {
                val copy = failedHotPages.distinctBy { it.first.rpid to it.second }
                    .sortedWith(
                        compareByDescending<Pair<SubReplyTarget, Int>> { it.first.isTop }
                            .thenByDescending { it.first.likeCount }
                            .thenBy { it.second }
                    )
                    .take(40)
                failedHotPages.clear()
                copy
            }
            if (retrySnapshot.isNotEmpty()) {
                emitUiProgress("复检补全热评漏页", force = true)
                delay(2000L)
                for ((target, pn) in retrySnapshot) {
                    if (!isJobStillOwner(bvid, ownerJob) || subReplyAuthLimited.get()) break
                    val outcome = fetchOneSubPageWithRetry(
                        bvid = bvid,
                        oid = oid,
                        upMid = upMid,
                        rootRpid = target.rpid,
                        pageNum = pn,
                        maxAttempts = 3,
                        ownerJob = ownerJob,
                        rate = rate,
                        semaphore = subSem,
                        authLimited = subReplyAuthLimited
                    )
                    when (outcome) {
                        is SubPageOutcome.Success -> {
                            val ents = outcome.page.replies.map { it.toEntity(hotOrder = Int.MAX_VALUE) }
                            persistBatch(ents, "复检补全热评漏页")
                        }
                        SubPageOutcome.AuthLimited -> subReplyAuthLimited.set(true)
                        SubPageOutcome.Failed -> Unit
                    }
                }
            }

            // 2b. Backfill any older hot comments in SQLite that were still incomplete & not visited in this run
            if (!subReplyAuthLimited.get() && isJobStillOwner(bvid, ownerJob)) {
                repairIncompleteHotRoots(
                    bvid = bvid,
                    oid = oid,
                    upMid = upMid,
                    limit = 30,
                    unlimitedMainMode = unlimitedMainMode,
                    ownerJob = ownerJob,
                    rate = rate,
                    semaphore = subSem,
                    attemptedSubRoots = attemptedSubRoots,
                    failedHotPages = failedHotPages,
                    subReplyAuthLimited = subReplyAuthLimited,
                    persistWave = { entities -> persistBatch(entities, "补全历史热评回复") }
                )
            }
        }

        // Final exact DB sync & user-friendly diagnostic warning if auth-limited
        val finalStored = db.commentDao().countForOid(oid)
        db.videoDao().updateCommentSync(
            bvid = bvid,
            count = finalStored,
            nextOffset = nextOffset,
            complete = (warningNote == null && !fatalStopped && !subReplyAuthLimited.get())
        )
        if (warningNote == null) {
            if (finalStored <= 5 && totalEstimate > 20) {
                warningNote = "未登录B站账号，仅缓存部分热评，登录后可点「增量更新」抓全量"
            } else if (subReplyAuthLimited.get()) {
                warningNote = "部分楼中楼需登录(或重新登录)B站账号才能抓完整回复"
            }
        }
        return warningNote
    }

    private sealed interface MainPageResult {
        data class Success(val page: CommentMainPage) : MainPageResult
        data class Fatal(val warning: String) : MainPageResult
        data class RetryExhausted(val warning: String, val cause: Exception) : MainPageResult
    }

    private suspend fun fetchMainPageWithRetry(
        bvid: String,
        oid: Long,
        mode: Int,
        nextOffset: String,
        ownerJob: Job?,
        rate: AdaptiveRateController,
        onCooldownNotice: () -> Unit
    ): MainPageResult {
        var lastError: Exception = IOException("未知网络错误")
        val maxAttempts = 4
        for (attempt in 1..maxAttempts) {
            if (!isJobStillOwner(bvid, ownerJob)) throw CancellationException("Task paused or replaced")
            rate.awaitPacing(isSubReply = false)
            try {
                val resp = api.fetchMainComments(oid = oid, mode = mode, nextOffset = nextOffset, bvid = bvid)
                rate.onSuccess()
                return MainPageResult.Success(resp)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: BiliApiException) {
                lastError = e
                when {
                    e.code in setOf(-404, 12002, 12061, 62002, 62004) -> {
                        val warn = if (e.code == 12002) "原视频评论区已关闭" else "原视频已被删除或下架，已完整保留本地历史评论"
                        return MainPageResult.Fatal(warn)
                    }
                    isRiskControlCode(e.code) -> {
                        rate.onRiskHit()
                        onCooldownNotice()
                        if (attempt == maxAttempts) {
                            return MainPageResult.RetryExhausted("触发风控(${e.code})，已保留已抓评论", e)
                        }
                    }
                    isRetryableErrorCode(e.code) -> {
                        if (attempt == maxAttempts) {
                            return MainPageResult.RetryExhausted("接口暂时异常(${e.code})，已保留已抓评论", e)
                        }
                        delay(600L * attempt)
                    }
                    else -> {
                        return MainPageResult.RetryExhausted("更新中断(${e.code})，已保留本地缓存", e)
                    }
                }
            } catch (e: Exception) {
                lastError = e
                if (attempt == maxAttempts) {
                    return MainPageResult.RetryExhausted("网络波动中断，已保留已抓评论", e)
                }
                delay(700L * attempt)
            }
        }
        return MainPageResult.RetryExhausted("抓取中断，已保留已抓评论", lastError)
    }

    private suspend fun repairIncompleteHotRoots(
        bvid: String,
        oid: Long,
        upMid: Long,
        limit: Int,
        unlimitedMainMode: Boolean,
        ownerJob: Job?,
        rate: AdaptiveRateController,
        semaphore: Semaphore,
        attemptedSubRoots: MutableSet<Long>,
        failedHotPages: MutableList<Pair<SubReplyTarget, Int>>,
        subReplyAuthLimited: AtomicBoolean,
        persistWave: suspend (List<CachedCommentEntity>) -> Unit
    ) {
        val incompleteEntities = db.commentDao().getIncompleteHotRoots(oid, limit = limit)
            .filter { it.rpid !in attemptedSubRoots }
        if (incompleteEntities.isEmpty()) return

        val existingMap = db.commentDao().countSubRepliesBatch(oid, incompleteEntities.map { it.rpid })
            .associate { it.rootRpid to it.cnt }

        val repairTargets = incompleteEntities.mapNotNull { entity ->
            val cachedCnt = existingMap[entity.rpid] ?: 0
            val target = SubReplyTarget(
                rpid = entity.rpid,
                isTop = entity.isTop,
                isUpOwner = entity.isUpOwner,
                isUpReplied = entity.isUpReplied,
                likeCount = entity.likeCount,
                rcount = entity.rcount,
                hotOrder = entity.hotOrder
            )
            if (target.isHotTier && needsHotRepair(cachedCnt, entity.rcount)) target else null
        }
        if (repairTargets.isEmpty()) return

        fetchSubRepliesPrioritized(
            bvid = bvid,
            oid = oid,
            upMid = upMid,
            candidates = repairTargets,
            incremental = false,
            unlimitedMainMode = unlimitedMainMode,
            ownerJob = ownerJob,
            rate = rate,
            semaphore = semaphore,
            attemptedSubRoots = attemptedSubRoots,
            failedHotPages = failedHotPages,
            subReplyAuthLimited = subReplyAuthLimited,
            persistWave = { ents, _ -> persistWave(ents) }
        )
    }

    /**
     * Fetches sub-replies with strict hot-comment priority and progressive wave persistence:
     * 1. Queries existing sub-reply counts in one batch query.
     * 2. Sorts targets by (isTop DESC, isHotTier DESC, likeCount DESC, rcount DESC, hotOrder ASC).
     * 3. Processes hot / multi-page threads strictly in priority order using bounded concurrent waves
     *    so top hot comments finish 100% completely FIRST, with real-time DB & UI updates every wave.
     * 4. Processes remaining tiny single-page cold threads concurrently so worker utilization stays high.
     */
    private suspend fun fetchSubRepliesPrioritized(
        bvid: String,
        oid: Long,
        upMid: Long,
        candidates: List<SubReplyTarget>,
        incremental: Boolean,
        unlimitedMainMode: Boolean,
        ownerJob: Job?,
        rate: AdaptiveRateController,
        semaphore: Semaphore,
        attemptedSubRoots: MutableSet<Long>,
        failedHotPages: MutableList<Pair<SubReplyTarget, Int>>,
        subReplyAuthLimited: AtomicBoolean,
        persistWave: suspend (List<CachedCommentEntity>, isHot: Boolean) -> Unit
    ) = coroutineScope {
        val unattempted = candidates.distinctBy { it.rpid }.filter { it.rpid !in attemptedSubRoots }
        if (unattempted.isEmpty()) return@coroutineScope

        val existingCounts = db.commentDao().countSubRepliesBatch(oid, unattempted.map { it.rpid })
            .associate { it.rootRpid to it.cnt }

        val filtered = unattempted.filter { t ->
            val existing = existingCounts[t.rpid] ?: 0
            if (incremental) {
                // On incremental refresh, always inspect hot threads or threads whose rcount grew
                t.isHotTier || existing < t.rcount
            } else {
                existing < t.rcount
            }
        }
        if (filtered.isEmpty()) return@coroutineScope

        val prioritized = prioritizeSubReplyTargets(filtered)
        val (priorityThreads, smallColdThreads) = prioritized.partition { it.isHotTier || it.rcount > 20 }

        // 1. Hot & multi-page threads strictly in priority order (pinned -> top hot -> high like)
        for (target in priorityThreads) {
            if (!isJobStillOwner(bvid, ownerJob) || subReplyAuthLimited.get()) break
            attemptedSubRoots.add(target.rpid)
            val existingCount = existingCounts[target.rpid] ?: 0
            fetchSingleThreadByWaves(
                bvid = bvid,
                oid = oid,
                upMid = upMid,
                target = target,
                existingCachedCount = existingCount,
                incremental = incremental,
                unlimitedMainMode = unlimitedMainMode,
                ownerJob = ownerJob,
                rate = rate,
                semaphore = semaphore,
                failedHotPages = failedHotPages,
                subReplyAuthLimited = subReplyAuthLimited,
                persistWave = { ents -> persistWave(ents, target.isHotTier) }
            )
        }

        // 2. Remaining tiny single-page non-hot threads concurrently in priority order
        if (smallColdThreads.isNotEmpty() && !subReplyAuthLimited.get() && isJobStillOwner(bvid, ownerJob)) {
            val smallBatch = Collections.synchronizedList(ArrayList<CachedCommentEntity>())
            smallColdThreads.map { target ->
                attemptedSubRoots.add(target.rpid)
                async(Dispatchers.IO) {
                    if (!isJobStillOwner(bvid, ownerJob) || subReplyAuthLimited.get()) return@async
                    val outcome = fetchOneSubPageWithRetry(
                        bvid = bvid,
                        oid = oid,
                        upMid = upMid,
                        rootRpid = target.rpid,
                        pageNum = 1,
                        maxAttempts = 3,
                        ownerJob = ownerJob,
                        rate = rate,
                        semaphore = semaphore,
                        authLimited = subReplyAuthLimited
                    )
                    if (outcome is SubPageOutcome.Success) {
                        outcome.page.replies.forEach { smallBatch.add(it.toEntity(hotOrder = Int.MAX_VALUE)) }
                    }
                }
            }.awaitAll()
            if (smallBatch.isNotEmpty()) {
                persistWave(ArrayList(smallBatch), false)
            }
        }
    }

    private suspend fun fetchSingleThreadByWaves(
        bvid: String,
        oid: Long,
        upMid: Long,
        target: SubReplyTarget,
        existingCachedCount: Int,
        incremental: Boolean,
        unlimitedMainMode: Boolean,
        ownerJob: Job?,
        rate: AdaptiveRateController,
        semaphore: Semaphore,
        failedHotPages: MutableList<Pair<SubReplyTarget, Int>>,
        subReplyAuthLimited: AtomicBoolean,
        persistWave: suspend (List<CachedCommentEntity>) -> Unit
    ) = coroutineScope {
        val maxAttempts = if (target.isHotTier) 4 else 3
        val p1Outcome = fetchOneSubPageWithRetry(
            bvid = bvid,
            oid = oid,
            upMid = upMid,
            rootRpid = target.rpid,
            pageNum = 1,
            maxAttempts = maxAttempts,
            ownerJob = ownerJob,
            rate = rate,
            semaphore = semaphore,
            authLimited = subReplyAuthLimited
        )

        val p1 = when (p1Outcome) {
            is SubPageOutcome.Success -> p1Outcome.page
            SubPageOutcome.AuthLimited -> {
                subReplyAuthLimited.set(true)
                return@coroutineScope
            }
            SubPageOutcome.Failed -> {
                if (target.isHotTier) failedHotPages.add(target to 1)
                return@coroutineScope
            }
        }

        if (p1.replies.isNotEmpty()) {
            persistWave(p1.replies.map { it.toEntity(hotOrder = Int.MAX_VALUE) })
        } else if (p1.totalCount <= 0) {
            return@coroutineScope
        }

        val maxSubPages = computeMaxSubPages(target, unlimitedMainMode)
        val plan = computeSubReplyPlan(
            totalCountFromApi = p1.totalCount,
            rootRcount = target.rcount,
            reportedPageSize = p1.pageSize,
            maxSubPages = maxSubPages,
            existingCachedCount = existingCachedCount,
            incremental = incremental
        )
        if (plan.totalPages <= 1) return@coroutineScope

        // Fetch pages in bounded concurrent waves (waveSize = 2x concurrency, min 6):
        // Full concurrency without 500-coroutine bursts, immediate per-wave persistence,
        // and clean early-stop ONLY after 2 consecutive genuinely empty pages (NEVER p1.size < 15!).
        val waveSize = maxOf(rate.subReplyConcurrency * 2, 6)
        var consecutiveEmptyPages = 0
        var pnCursor = plan.startPageAfterFirst

        while (pnCursor <= plan.totalPages && isJobStillOwner(bvid, ownerJob) && !subReplyAuthLimited.get()) {
            val waveEnd = minOf(pnCursor + waveSize - 1, plan.totalPages)
            val wavePages = (pnCursor..waveEnd).toList()

            val waveResults = wavePages.map { pn ->
                async(Dispatchers.IO) {
                    pn to fetchOneSubPageWithRetry(
                        bvid = bvid,
                        oid = oid,
                        upMid = upMid,
                        rootRpid = target.rpid,
                        pageNum = pn,
                        maxAttempts = maxAttempts,
                        ownerJob = ownerJob,
                        rate = rate,
                        semaphore = semaphore,
                        authLimited = subReplyAuthLimited
                    )
                }
            }.awaitAll().sortedBy { it.first }

            val waveEntities = ArrayList<CachedCommentEntity>(wavePages.size * plan.actualPageSize)
            var shouldStopThread = false

            for ((pn, outcome) in waveResults) {
                when (outcome) {
                    is SubPageOutcome.Success -> {
                        if (outcome.page.replies.isEmpty()) {
                            consecutiveEmptyPages++
                            if (consecutiveEmptyPages >= 2) {
                                shouldStopThread = true
                            }
                        } else {
                            consecutiveEmptyPages = 0
                            outcome.page.replies.forEach { waveEntities.add(it.toEntity(hotOrder = Int.MAX_VALUE)) }
                        }
                    }
                    SubPageOutcome.AuthLimited -> {
                        subReplyAuthLimited.set(true)
                        shouldStopThread = true
                    }
                    SubPageOutcome.Failed -> {
                        // A failed request is NOT an empty tail; record for Phase 2 repair if hot
                        consecutiveEmptyPages = 0
                        if (target.isHotTier) failedHotPages.add(target to pn)
                    }
                }
            }

            if (waveEntities.isNotEmpty()) {
                persistWave(waveEntities)
            }
            if (shouldStopThread) break
            pnCursor = waveEnd + 1
        }
    }

    /**
     * Fetches a single sub-reply page with:
     * - Global staggered pacing OUTSIDE Semaphore (never holds permits while sleeping!)
     * - Up to [maxAttempts] retries on 412/-352/-509/429, transient 5xx, and IO/timeout errors
     * - Explicit detection of Bilibili's {num:0,size:0,count:0} auth/pagination-block sentinel
     */
    private suspend fun fetchOneSubPageWithRetry(
        bvid: String,
        oid: Long,
        upMid: Long,
        rootRpid: Long,
        pageNum: Int,
        maxAttempts: Int,
        ownerJob: Job?,
        rate: AdaptiveRateController,
        semaphore: Semaphore,
        authLimited: AtomicBoolean
    ): SubPageOutcome {
        var sentinelHits = 0
        for (attempt in 1..maxAttempts) {
            if (!isJobStillOwner(bvid, ownerJob)) return SubPageOutcome.Failed
            if (authLimited.get()) return SubPageOutcome.AuthLimited

            // Always sleep for global pacing/cooldown BEFORE acquiring the HTTP semaphore permit!
            rate.awaitPacing(isSubReply = true)
            if (!isJobStillOwner(bvid, ownerJob)) return SubPageOutcome.Failed
            if (authLimited.get()) return SubPageOutcome.AuthLimited

            val result = try {
                semaphore.withPermit {
                    if (!isJobStillOwner(bvid, ownerJob)) return@withPermit null
                    api.fetchSubReplies(
                        oid = oid,
                        rootRpid = rootRpid,
                        page = pageNum,
                        pageSize = 20,
                        upMid = upMid,
                        bvid = bvid
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: BiliApiException) {
                when {
                    isRiskControlCode(e.code) -> {
                        rate.onRiskHit()
                        continue
                    }
                    isRetryableErrorCode(e.code) -> {
                        delay(500L * attempt)
                        continue
                    }
                    else -> return SubPageOutcome.Failed
                }
            } catch (_: Exception) {
                delay(550L * attempt)
                continue
            }

            if (result == null) return SubPageOutcome.Failed

            // Detect Bilibili's silent guest/cookie-expired pagination block ({num:0, size:0, count:0} on pn>=2)
            if (pageNum >= 2 && result.isEmptySentinel) {
                sentinelHits++
                if (sentinelHits >= 2) {
                    return SubPageOutcome.AuthLimited
                }
                delay(700L)
                continue
            }

            rate.onSuccess()
            return SubPageOutcome.Success(result)
        }
        return SubPageOutcome.Failed
    }

    private fun RemoteComment.toEntity(hotOrder: Int): CachedCommentEntity {
        return CachedCommentEntity(
            rpid = rpid,
            oid = oid,
            rootRpid = rootRpid,
            parentRpid = parentRpid,
            mid = mid,
            uname = uname,
            sex = sex,
            avatarUrl = avatarUrl,
            avatarLocalPath = mediaCache.getCachedPath(avatarUrl).orEmpty(),
            pendantUrl = pendantUrl,
            pendantLocalPath = mediaCache.getCachedPath(pendantUrl).orEmpty(),
            level = level,
            isSeniorMember = isSeniorMember,
            vipType = vipType,
            vipLabelText = vipLabelText,
            fanMedalName = fanMedalName,
            fanMedalLevel = fanMedalLevel,
            fanMedalColor = fanMedalColor,
            isUpOwner = isUpOwner,
            isTop = isTop,
            isUpLiked = isUpLiked,
            isUpReplied = isUpReplied,
            likeCount = likeCount,
            ctime = ctime,
            location = location,
            message = message,
            emotesJson = if (emotes.isEmpty()) "[]" else json.encodeToString(emoteListSer, emotes),
            picturesJson = if (pictures.isEmpty()) "[]" else json.encodeToString(pictureListSer, pictures),
            rcount = rcount,
            hotOrder = hotOrder
        )
    }

    private fun collectMediaAssets(
        comments: List<CachedCommentEntity>,
        includeAvatarsAndEmotes: Boolean,
        includePictures: Boolean,
        hotAvatarLimit: Int = 500
    ): List<Pair<String, String>> {
        val list = ArrayList<Pair<String, String>>()
        for (c in comments) {
            if (includeAvatarsAndEmotes) {
                if (shouldCacheAvatar(c, hotAvatarLimit)) {
                    if (c.avatarUrl.isNotBlank()) list.add(c.avatarUrl to "AVATAR")
                    if (c.pendantUrl.isNotBlank()) list.add(c.pendantUrl to "PENDANT")
                }
                if (c.emotesJson.length > 2) {
                    runCatching {
                        val emotes = json.decodeFromString(emoteListSer, c.emotesJson)
                        emotes.forEach { e ->
                            if (e.bestUrl.isNotBlank()) list.add(e.bestUrl to "EMOTE")
                        }
                    }
                }
            }
            if (includePictures && c.picturesJson.length > 2) {
                runCatching {
                    val pics = json.decodeFromString(pictureListSer, c.picturesJson)
                    pics.forEach { p ->
                        if (p.url.isNotBlank()) list.add(p.url to "PICTURE")
                    }
                }
            }
        }
        return list
    }

    companion object {
        /**
         * Determines whether a comment's user avatar/pendant should be downloaded locally.
         * - hotAvatarLimit == 0: download ALL avatars
         * - hotAvatarLimit < 0: skip commenter avatars (emotes & comment pictures still downloaded)
         * - hotAvatarLimit > 0: cache top N hot main comments + all UP/pinned/high-like/picture comments
         */
        internal fun shouldCacheAvatar(c: CachedCommentEntity, hotAvatarLimit: Int): Boolean {
            if (hotAvatarLimit == 0) return true
            if (hotAvatarLimit < 0) return false
            return c.isTop ||
                c.isUpOwner ||
                c.isUpLiked ||
                c.picturesJson.length > 2 ||
                c.likeCount >= 20 ||
                (c.rootRpid == 0L && c.hotOrder in 0 until hotAvatarLimit)
        }

        /**
         * Strictly prioritizes sub-reply crawling: pinned comments first, then hot tier
         * (UP owner/replied, >=50 likes, top-100 hot order), ordered by likes DESC, rcount DESC, hotOrder ASC.
         */
        internal fun prioritizeSubReplyTargets(targets: List<SubReplyTarget>): List<SubReplyTarget> {
            return targets.sortedWith(
                compareByDescending<SubReplyTarget> { it.isTop }
                    .thenByDescending { it.isHotTier }
                    .thenByDescending { it.likeCount }
                    .thenByDescending { it.rcount }
                    .thenBy { it.hotOrder }
            )
        }

        /**
         * Allocates generous sub-reply depth to pinned & hot comments (up to 2,400–4,000 replies)
         * instead of the old 25-page (500-reply) hard cap that truncated popular discussions.
         */
        internal fun computeMaxSubPages(target: SubReplyTarget, unlimitedMainMode: Boolean): Int {
            return when {
                target.isTop || (target.isHotTier && (target.likeCount >= 200 || target.hotOrder in 0 until 50)) -> {
                    if (unlimitedMainMode) 200 else 120
                }
                target.isHotTier -> 100
                target.likeCount >= 10 || target.hotOrder in 100 until 500 -> 50
                else -> 30
            }
        }

        /**
         * Computes accurate sub-reply pagination plan using the API's true page size (1..20).
         * Never aborts early just because page 1 had < 15 visible items due to deleted replies!
         */
        internal fun computeSubReplyPlan(
            totalCountFromApi: Int,
            rootRcount: Int,
            reportedPageSize: Int,
            maxSubPages: Int,
            existingCachedCount: Int,
            incremental: Boolean
        ): SubReplyPlan {
            val actualPageSize = reportedPageSize.coerceIn(1, 20)
            val effectiveCount = maxOf(totalCountFromApi, rootRcount)
            val rawTotalPages = if (effectiveCount <= 0) 1 else ((effectiveCount + actualPageSize - 1) / actualPageSize)
            val totalPages = rawTotalPages.coerceIn(1, maxSubPages.coerceAtLeast(1))

            // Only jump directly to tail pages on incremental updates when >= 90% of a substantial thread is already cached;
            // otherwise crawl from page 2 so any previously missing middle pages are repaired completely.
            val startPageAfterFirst = if (
                incremental &&
                existingCachedCount >= 40 &&
                existingCachedCount >= (effectiveCount * 9) / 10 &&
                totalPages > 2
            ) {
                (existingCachedCount / actualPageSize).coerceIn(2, totalPages)
            } else {
                2
            }

            return SubReplyPlan(
                actualPageSize = actualPageSize,
                totalPages = totalPages,
                startPageAfterFirst = startPageAfterFirst
            )
        }

        /**
         * Determines whether a cached hot root comment has enough missing sub-replies to warrant repair
         * (tolerating tiny gaps from Bilibili deleted/folded replies to avoid redundant loops).
         */
        internal fun needsHotRepair(cachedSubCount: Int, rootRcount: Int): Boolean {
            if (rootRcount <= 0 || cachedSubCount >= rootRcount) return false
            if (cachedSubCount <= 3) return true
            return (rootRcount - cachedSubCount) >= 5 && cachedSubCount < (rootRcount * 85) / 100
        }

        internal fun isRiskControlCode(code: Int): Boolean {
            return code in setOf(412, 429, -352, -509)
        }

        internal fun isRetryableErrorCode(code: Int): Boolean {
            return code in setOf(500, 502, 503, 504, -500, -502, -504)
        }
    }
}
