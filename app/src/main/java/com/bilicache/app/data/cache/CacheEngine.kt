package com.bilicache.app.data.cache

import com.bilicache.app.data.api.BiliApiClient
import com.bilicache.app.data.api.BiliApiException
import com.bilicache.app.data.db.BiliDatabase
import com.bilicache.app.data.db.CachedCommentEntity
import com.bilicache.app.data.db.CachedPageEntity
import com.bilicache.app.data.db.CachedVideoEntity
import com.bilicache.app.data.model.CacheRequestOptions
import com.bilicache.app.data.model.CacheStatus
import com.bilicache.app.data.model.RemoteComment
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
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class ActiveTaskState(
    val bvid: String,
    val title: String,
    val status: CacheStatus,
    val progress: Float,
    val statusMessage: String,
    val speedBytesPerSec: Long = 0L
)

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
            runningJobs.remove(options.bvid)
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
                _activeTasks.update { it - bvid }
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

                    // Download video stream with HTTP Range resume
                    downloadFileResumable(
                        primaryUrl = playInfo.videoUrl,
                        backupUrls = playInfo.videoBackupUrls,
                        targetFile = videoFile,
                        referer = "https://www.bilibili.com/video/$bvid"
                    ) { pct, speed ->
                        val totalPct = baseProgress + sliceSpan * (if (audioFile != null) pct * 0.78f else pct * 0.92f)
                        val msg = "${pageLabel}缓存视频 ${playInfo.qualityDesc} (${(pct * 100).toInt()}%) · ${FormatUtils.formatBytes(speed)}/s"
                        updateLiveState(bvid, videoTitle, CacheStatus.DOWNLOADING_VIDEO, totalPct, msg, speed)
                        db.videoDao().updateProgress(bvid, CacheStatus.DOWNLOADING_VIDEO.name, totalPct, msg)
                    }

                    // Download audio stream if DASH
                    if (audioFile != null && !playInfo.audioUrl.isNullOrBlank()) {
                        downloadFileResumable(
                            primaryUrl = playInfo.audioUrl,
                            backupUrls = playInfo.audioBackupUrls,
                            targetFile = audioFile,
                            referer = "https://www.bilibili.com/video/$bvid"
                        ) { pct, speed ->
                            val totalPct = baseProgress + sliceSpan * (0.78f + pct * 0.16f)
                            val msg = "${pageLabel}缓存音频流 (${(pct * 100).toInt()}%) · ${FormatUtils.formatBytes(speed)}/s"
                            updateLiveState(bvid, videoTitle, CacheStatus.DOWNLOADING_VIDEO, totalPct, msg, speed)
                        }
                    }

                    // Download danmaku XML
                    var dmPath = ""
                    if (options.cacheDanmaku) {
                        val dmFile = File(cidDir, "danmaku.xml")
                        runCatching {
                            val xml = api.fetchDanmakuXml(cid)
                            if (xml.isNotBlank()) {
                                dmFile.writeText(xml, Charsets.UTF_8)
                                dmPath = dmFile.absolutePath
                            }
                        }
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

            // Stage 2 + 3 (Pipelined!): Crawl comments concurrently while 12 background CDN workers cache avatars/emotes/pictures in parallel!
            val commentStartProgress = if (options.incrementalCommentsOnly) 0.05f else 0.50f
            val commentEndProgress = if (options.incrementalCommentsOnly) 0.85f else 0.90f
            val mediaEndProgress = 0.99f

            val commentWarn = crawlCommentsWithPipelinedMedia(
                bvid = bvid,
                oid = remoteInfo.aid,
                upMid = remoteInfo.ownerMid,
                videoTitle = videoTitle,
                options = options,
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
            _activeTasks.update { it - bvid }
        } catch (ce: CancellationException) {
            _activeTasks.update { it - bvid }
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
            _activeTasks.update { it - bvid }
        }
    }

    /**
     * Pipelined comment crawler + 12-worker background CDN media downloader:
     * - Crawls main comments sequentially (cursor) with adaptive pacing
     * - Crawls sub-replies (楼中楼) concurrently via bounded Semaphore (3 safe / 6 fast)
     * - Batches SQLite writes once per main page instead of per-thread
     * - Streams newly discovered avatars/emotes/pictures into 12 parallel CDN workers immediately
     *   so media caching finishes nearly simultaneously with comment crawling!
     */
    private suspend fun crawlCommentsWithPipelinedMedia(
        bvid: String,
        oid: Long,
        upMid: Long,
        videoTitle: String,
        options: CacheRequestOptions,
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
                includePictures = options.cacheCommentImages
            )
            for ((rawUrl, type) in assets) {
                val u = FormatUtils.normalizeHttps(rawUrl)
                if (u.isNotBlank() && mediaCache.getCachedPath(u) == null && seenUrls.add(u)) {
                    mediaTotal.incrementAndGet()
                    mediaChannel.trySend(u to type)
                }
            }
        }

        // Launch 12 background image-CDN workers running in parallel with comment API crawling
        val mediaWorkers = if (wantMedia) {
            List(12) {
                launch(Dispatchers.IO) {
                    for ((url, type) in mediaChannel) {
                        if (runningJobs[bvid]?.isActive == false) break
                        mediaCache.cacheAsset(url, type, useCompactAvatar = (type == "AVATAR"))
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
                startProgress = commentStartProgress,
                endProgress = commentEndProgress,
                preserveCompletedDbStatus = preserveCompletedDbStatus,
                onCommentsPersisted = { persisted -> enqueueMediaForComments(persisted) }
            )

            // Also backfill any media from previously cached comments (e.g. if resumed or incremental)
            if (wantMedia) {
                val allExisting = db.commentDao().getAllForOid(oid)
                enqueueMediaForComments(allExisting)
            }
        } finally {
            mediaChannel.close()
        }

        // Drain remaining short tail of image-CDN downloads with live progress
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
                    delay(250L)
                }
            }
            mediaWorkers.forEach { it.join() }
            monitorJob.cancel()
        }

        warningNote
    }

    private suspend fun crawlComments(
        bvid: String,
        oid: Long,
        upMid: Long,
        videoTitle: String,
        options: CacheRequestOptions,
        startProgress: Float,
        endProgress: Float,
        preserveCompletedDbStatus: Boolean = false,
        onCommentsPersisted: (List<CachedCommentEntity>) -> Unit = {}
    ): String? {
        var warningNote: String? = null
        val rate = AdaptiveRateController(safeMode = options.safeThrottle)
        val subSem = Semaphore(rate.subReplyConcurrency)

        val existingVideo = db.videoDao().getVideo(bvid)
        var nextOffset = if (options.incrementalCommentsOnly) "" else existingVideo?.commentNextOffset.orEmpty()
        var mainFetchedCount = if (options.incrementalCommentsOnly) 0 else db.commentDao().countMainForOid(oid)
        var hotOrderCounter = mainFetchedCount
        var totalEstimate = existingVideo?.replyCountTotal?.coerceAtLeast(1) ?: 100
        var pageIndex = 0
        val maxMain = options.maxMainComments // 0 = unlimited

        updateLiveState(bvid, videoTitle, CacheStatus.DOWNLOADING_COMMENTS, startProgress, "正在高速抓取评论区...")
        if (!preserveCompletedDbStatus) {
            db.videoDao().updateProgress(bvid, CacheStatus.DOWNLOADING_COMMENTS.name, startProgress, "正在高速抓取评论区...")
        }

        while (true) {
            val page = try {
                val resp = api.fetchMainComments(oid = oid, mode = options.commentMode, nextOffset = nextOffset)
                rate.onSuccess()
                resp
            } catch (e: BiliApiException) {
                if (e.code == 412 || e.code == -352 || e.code == -509) {
                    val cooldown = rate.onRiskHit()
                    delay(cooldown)
                    val retried = runCatching {
                        api.fetchMainComments(oid = oid, mode = options.commentMode, nextOffset = nextOffset)
                    }.getOrNull()
                    if (retried == null) {
                        warningNote = "触发风控已保留已抓评论"
                        break
                    }
                    rate.onSuccess()
                    retried
                } else if (e.code in setOf(-404, 12002, 12061, 62002, 62004)) {
                    warningNote = if (e.code == 12002) "原视频评论区已关闭" else "原视频已被删除或下架，已完整保留本地历史评论"
                    break
                } else {
                    if (mainFetchedCount > 0 || preserveCompletedDbStatus) {
                        warningNote = "更新中断(${e.code})，已保留本地缓存"
                        break
                    } else {
                        throw e
                    }
                }
            }

            if (page.allCount > 0) totalEstimate = page.allCount
            val batch = ArrayList<CachedCommentEntity>()
            val rootsNeedingSubReplies = ArrayList<RemoteComment>()

            // Top pinned comments (first page)
            if (pageIndex == 0) {
                page.topReplies.forEachIndexed { idx, top ->
                    batch.add(top.toEntity(hotOrder = -100 + idx))
                    top.previewSubReplies.forEach { sub ->
                        batch.add(sub.toEntity(hotOrder = Int.MAX_VALUE))
                    }
                    if (options.cacheSubReplies && top.rcount > top.previewSubReplies.size) {
                        rootsNeedingSubReplies.add(top)
                    }
                }
            }

            // Main replies
            for (reply in page.replies) {
                batch.add(reply.toEntity(hotOrder = hotOrderCounter++))
                mainFetchedCount++
                reply.previewSubReplies.forEach { sub ->
                    batch.add(sub.toEntity(hotOrder = Int.MAX_VALUE))
                }
                if (options.cacheSubReplies && reply.rcount > reply.previewSubReplies.size) {
                    rootsNeedingSubReplies.add(reply)
                }
            }

            if (batch.isNotEmpty()) {
                db.commentDao().upsertAll(batch)
                onCommentsPersisted(batch)
            }

            // Fetch full sub-replies (楼中楼) concurrently with bounded Semaphore + single batched SQLite write!
            if (rootsNeedingSubReplies.isNotEmpty()) {
                val subEntities = fetchSubRepliesConcurrently(
                    bvid = bvid,
                    oid = oid,
                    upMid = upMid,
                    roots = rootsNeedingSubReplies,
                    incremental = options.incrementalCommentsOnly,
                    rate = rate,
                    semaphore = subSem
                )
                if (subEntities.isNotEmpty()) {
                    db.commentDao().upsertAll(subEntities)
                    onCommentsPersisted(subEntities)
                }
            }

            val totalStoredNow = db.commentDao().countForOid(oid)
            nextOffset = page.nextOffset
            val targetDenominator = if (maxMain > 0) minOf(maxMain, totalEstimate) else totalEstimate
            val ratio = (mainFetchedCount.toFloat() / targetDenominator.coerceAtLeast(1)).coerceIn(0f, 1f)
            val liveProgress = startProgress + (endProgress - startProgress) * ratio
            val msg = "正在抓取评论区 · 已缓存 $totalStoredNow 条"

            db.videoDao().updateCommentSync(
                bvid = bvid,
                count = totalStoredNow,
                nextOffset = nextOffset,
                complete = page.isEnd
            )
            if (!preserveCompletedDbStatus) {
                db.videoDao().updateProgress(bvid, CacheStatus.DOWNLOADING_COMMENTS.name, liveProgress, msg)
            }
            updateLiveState(bvid, videoTitle, CacheStatus.DOWNLOADING_COMMENTS, liveProgress, msg)

            pageIndex++
            if (page.isEnd || page.replies.isEmpty()) break
            if (maxMain > 0 && mainFetchedCount >= maxMain) {
                if (!page.isEnd) warningNote = "已达设定主评上限 $maxMain 条"
                break
            }

            rate.awaitPacing(isSubReply = false)
        }

        // Detect guest mode limit (only <=3 comments returned despite large comment section)
        val finalStored = db.commentDao().countForOid(oid)
        if (warningNote == null && finalStored <= 5 && totalEstimate > 20) {
            warningNote = "未登录B站账号，仅缓存部分热评，登录后可点「增量更新」抓全量"
        }
        return warningNote
    }

    private suspend fun fetchSubRepliesConcurrently(
        bvid: String,
        oid: Long,
        upMid: Long,
        roots: List<RemoteComment>,
        incremental: Boolean,
        rate: AdaptiveRateController,
        semaphore: Semaphore
    ): List<CachedCommentEntity> = coroutineScope {
        // Single batch query to skip already-complete threads
        val existingCounts = if (!incremental) {
            db.commentDao().countSubRepliesBatch(oid, roots.map { it.rpid })
                .associate { it.rootRpid to it.cnt }
        } else emptyMap()

        val targets = roots.filter { r ->
            incremental || (existingCounts[r.rpid] ?: 0) < r.rcount
        }
        if (targets.isEmpty()) return@coroutineScope emptyList()

        val collected = Collections.synchronizedList(ArrayList<CachedCommentEntity>())
        val maxSubPages = 25 // up to 500 sub-replies per single thread

        suspend fun fetchOneSubPage(rootRpid: Long, pageNum: Int): com.bilicache.app.data.model.SubReplyPage? {
            if (runningJobs[bvid]?.isActive == false) return null
            return semaphore.withPermit {
                if (runningJobs[bvid]?.isActive == false) return@withPermit null
                rate.awaitPacing(isSubReply = true)
                try {
                    val sr = api.fetchSubReplies(
                        oid = oid,
                        rootRpid = rootRpid,
                        page = pageNum,
                        pageSize = 20,
                        upMid = upMid
                    )
                    rate.onSuccess()
                    sr
                } catch (e: BiliApiException) {
                    if (e.code == 412 || e.code == -352 || e.code == -509) {
                        val cooldown = rate.onRiskHit()
                        delay(cooldown)
                        runCatching {
                            api.fetchSubReplies(oid = oid, rootRpid = rootRpid, page = pageNum, pageSize = 20, upMid = upMid)
                        }.onSuccess { rate.onSuccess() }.getOrNull()
                    } else null
                } catch (_: Exception) {
                    null
                }
            }
        }

        targets.map { rootComment ->
            async(Dispatchers.IO) {
                val p1 = fetchOneSubPage(rootComment.rpid, 1) ?: return@async
                if (p1.replies.isEmpty()) return@async
                p1.replies.forEach { collected.add(it.toEntity(hotOrder = Int.MAX_VALUE)) }

                val pageSize = p1.pageSize.coerceAtLeast(20)
                val totalPages = ((p1.totalCount + pageSize - 1) / pageSize).coerceAtMost(maxSubPages)
                if (totalPages > 1 && p1.replies.size >= 15) {
                    // Fan out remaining pages of this thread concurrently through the SAME bounded semaphore!
                    (2..totalPages).map { pn ->
                        async(Dispatchers.IO) {
                            val sr = fetchOneSubPage(rootComment.rpid, pn) ?: return@async
                            sr.replies.forEach { collected.add(it.toEntity(hotOrder = Int.MAX_VALUE)) }
                        }
                    }.awaitAll()
                }
            }
        }.awaitAll()

        collected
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
        includePictures: Boolean
    ): List<Pair<String, String>> {
        val list = ArrayList<Pair<String, String>>()
        for (c in comments) {
            if (includeAvatarsAndEmotes) {
                if (c.avatarUrl.isNotBlank()) list.add(c.avatarUrl to "AVATAR")
                if (c.pendantUrl.isNotBlank()) list.add(c.pendantUrl to "PENDANT")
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

    private suspend fun downloadFileResumable(
        primaryUrl: String,
        backupUrls: List<String>,
        targetFile: File,
        referer: String,
        onProgress: suspend (progress: Float, speedBytesPerSec: Long) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (targetFile.exists() && targetFile.length() > 1024L) {
            onProgress(1f, 0L)
            return@withContext
        }
        val partFile = File(targetFile.parentFile, "${targetFile.name}.part")
        val urls = listOf(primaryUrl) + backupUrls
        var lastError: Exception? = null

        for (url in urls) {
            if (url.isBlank()) continue
            try {
                val existingBytes = if (partFile.exists()) partFile.length() else 0L
                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("User-Agent", BiliApiClient.USER_AGENT)
                    .header("Referer", referer)
                if (existingBytes > 0L) {
                    reqBuilder.header("Range", "bytes=$existingBytes-")
                }

                httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.code == 416) {
                        // Range not satisfiable -> file likely already complete or mismatched, restart cleanly
                        partFile.delete()
                        throw IllegalStateException("HTTP 416 Range mismatch")
                    }
                    if (!resp.isSuccessful && resp.code != 206) {
                        throw IllegalStateException("下载流失败 HTTP ${resp.code}")
                    }
                    val append = resp.code == 206 && existingBytes > 0L
                    val contentLength = resp.body?.contentLength() ?: -1L
                    val totalBytes = if (contentLength > 0L) {
                        if (append) existingBytes + contentLength else contentLength
                    } else -1L

                    val body = resp.body ?: throw IllegalStateException("空响应体")
                    var downloaded = if (append) existingBytes else 0L
                    var lastReportTime = System.currentTimeMillis()
                    var lastReportBytes = downloaded

                    body.byteStream().use { input ->
                        FileOutputStream(partFile, append).use { output ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val read = input.read(buf)
                                if (read == -1) break
                                output.write(buf, 0, read)
                                downloaded += read

                                val now = System.currentTimeMillis()
                                val dt = now - lastReportTime
                                if (dt >= 350L) {
                                    val speed = ((downloaded - lastReportBytes) * 1000L) / dt.coerceAtLeast(1L)
                                    val pct = if (totalBytes > 0L) {
                                        (downloaded.toFloat() / totalBytes).coerceIn(0f, 1f)
                                    } else 0.5f
                                    onProgress(pct, speed)
                                    lastReportTime = now
                                    lastReportBytes = downloaded
                                }
                            }
                        }
                    }

                    if (targetFile.exists()) targetFile.delete()
                    if (!partFile.renameTo(targetFile)) {
                        partFile.copyTo(targetFile, overwrite = true)
                        partFile.delete()
                    }
                    onProgress(1f, 0L)
                    return@withContext
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("视频流下载失败")
    }
}
