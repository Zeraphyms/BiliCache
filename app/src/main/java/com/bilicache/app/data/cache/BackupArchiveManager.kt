package com.bilicache.app.data.cache

import com.bilicache.app.data.db.BiliDatabase
import com.bilicache.app.data.db.CachedCommentEntity
import com.bilicache.app.data.db.CachedPageEntity
import com.bilicache.app.data.db.CachedVideoEntity
import com.bilicache.app.data.db.MediaAssetEntity
import com.bilicache.app.data.model.CommentEmote
import com.bilicache.app.data.model.CommentPicture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@Serializable
data class BackupVideoRecord(
    val bvid: String,
    val aid: Long,
    val cid: Long,
    val title: String,
    val desc: String,
    val coverUrl: String,
    val coverRelPath: String = "",
    val durationSec: Int = 0,
    val pubdate: Long = 0L,
    val ownerMid: Long = 0L,
    val ownerName: String = "",
    val ownerFaceUrl: String = "",
    val ownerFaceRelPath: String = "",
    val viewCount: Long = 0L,
    val danmakuCount: Long = 0L,
    val likeCount: Long = 0L,
    val coinCount: Long = 0L,
    val favCount: Long = 0L,
    val shareCount: Long = 0L,
    val replyCountTotal: Int = 0,
    val cachedCommentCount: Int = 0,
    val quality: Int = 80,
    val qualityDesc: String = "",
    val videoRelPath: String = "",
    val audioRelPath: String = "",
    val danmakuRelPath: String = "",
    val totalSizeBytes: Long = 0L,
    val status: String = "COMPLETED",
    val progress: Float = 1f,
    val statusMessage: String = "",
    val commentNextOffset: String = "",
    val commentSyncComplete: Boolean = false,
    val lastPlayedPosMs: Long = 0L,
    val lastPlayedCid: Long = 0L,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

@Serializable
data class BackupPageRecord(
    val bvid: String,
    val cid: Long,
    val page: Int,
    val partTitle: String,
    val durationSec: Int,
    val videoRelPath: String = "",
    val audioRelPath: String = "",
    val danmakuRelPath: String = "",
    val qualityDesc: String = "",
    val sizeBytes: Long = 0L,
    val status: String = "COMPLETED",
    val progress: Float = 1f
)

@Serializable
data class BackupCommentRecord(
    val rpid: Long,
    val oid: Long,
    val rootRpid: Long,
    val parentRpid: Long,
    val mid: Long,
    val uname: String,
    val sex: String,
    val avatarUrl: String,
    val avatarRelPath: String = "",
    val pendantUrl: String = "",
    val pendantRelPath: String = "",
    val level: Int = 0,
    val isSeniorMember: Boolean = false,
    val vipType: Int = 0,
    val vipLabelText: String = "",
    val fanMedalName: String = "",
    val fanMedalLevel: Int = 0,
    val fanMedalColor: Int = 0,
    val isUpOwner: Boolean = false,
    val isTop: Boolean = false,
    val isUpLiked: Boolean = false,
    val isUpReplied: Boolean = false,
    val likeCount: Int = 0,
    val ctime: Long = 0L,
    val location: String = "",
    val message: String = "",
    val emotesJson: String = "[]",
    val picturesJson: String = "[]",
    val rcount: Int = 0,
    val hotOrder: Int = Int.MAX_VALUE
)

@Serializable
data class BackupMediaRecord(
    val url: String,
    val relPath: String,
    val assetType: String,
    val sizeBytes: Long = 0L
)

@Serializable
data class BackupManifest(
    val formatVersion: Int = 1,
    val appName: String = "BiliCache",
    val exportedAt: Long = System.currentTimeMillis(),
    val videos: List<BackupVideoRecord> = emptyList(),
    val pages: List<BackupPageRecord> = emptyList(),
    val comments: List<BackupCommentRecord> = emptyList(),
    val mediaAssets: List<BackupMediaRecord> = emptyList()
)

data class BackupSummary(
    val videoCount: Int,
    val commentCount: Int,
    val mediaFileCount: Int,
    val totalBytes: Long
)

data class BackupProgress(
    val message: String,
    val fraction: Float
)

/**
 * Pure streaming ZIP codec for .bilicache archives — easy to unit test on JVM and zero-OOM on Android.
 */
object BackupArchiveCodec {
    const val MANIFEST_ENTRY = "manifest.json"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; isLenient = true }
    private val emoteListSer = ListSerializer(CommentEmote.serializer())
    private val pictureListSer = ListSerializer(CommentPicture.serializer())

    fun toRelativePath(rootCacheDir: File, absPath: String): String {
        if (absPath.isBlank()) return ""
        val rootPath = rootCacheDir.canonicalPath.replace('\\', '/').trimEnd('/') + "/"
        val targetPath = File(absPath).canonicalPath.replace('\\', '/')
        return if (targetPath.startsWith(rootPath)) {
            targetPath.removePrefix(rootPath)
        } else ""
    }

    fun resolveSafeRelativePath(rootCacheDir: File, relPath: String): File? {
        val clean = relPath.replace('\\', '/').trimStart('/')
        if (clean.isBlank() || clean.contains("..")) return null
        val rootCanonical = rootCacheDir.canonicalFile
        val target = File(rootCanonical, clean).canonicalFile
        val rootPrefix = rootCanonical.path.trimEnd(File.separatorChar) + File.separatorChar
        return if (target.path.startsWith(rootPrefix)) target else null
    }

    fun collectReferencedMediaUrls(
        videos: List<CachedVideoEntity>,
        comments: List<CachedCommentEntity>
    ): Set<String> {
        val urls = LinkedHashSet<String>()
        for (v in videos) {
            if (v.coverUrl.isNotBlank()) urls.add(v.coverUrl)
            if (v.ownerFaceUrl.isNotBlank()) urls.add(v.ownerFaceUrl)
        }
        for (c in comments) {
            if (c.avatarUrl.isNotBlank()) urls.add(c.avatarUrl)
            if (c.pendantUrl.isNotBlank()) urls.add(c.pendantUrl)
            if (c.emotesJson.length > 2) {
                runCatching {
                    json.decodeFromString(emoteListSer, c.emotesJson).forEach { e ->
                        if (e.bestUrl.isNotBlank()) urls.add(e.bestUrl)
                    }
                }
            }
            if (c.picturesJson.length > 2) {
                runCatching {
                    json.decodeFromString(pictureListSer, c.picturesJson).forEach { p ->
                        if (p.url.isNotBlank()) urls.add(p.url)
                    }
                }
            }
        }
        return urls
    }

    fun writeArchive(
        rootCacheDir: File,
        manifest: BackupManifest,
        filesToPack: List<Pair<String, File>>, // relPath to source File
        outputStream: OutputStream,
        onProgress: (BackupProgress) -> Unit = {}
    ): BackupSummary {
        var totalWrittenBytes = 0L
        val uniqueFiles = LinkedHashMap<String, File>()
        for ((rel, file) in filesToPack) {
            val cleanRel = rel.replace('\\', '/').trimStart('/')
            if (cleanRel.isNotBlank() && file.exists() && file.isFile && file.length() > 0L) {
                uniqueFiles.putIfAbsent(cleanRel, file)
            }
        }

        val totalBytesEstimate = uniqueFiles.values.sumOf { it.length() }.coerceAtLeast(1L)
        val buf = ByteArray(128 * 1024)

        ZipOutputStream(BufferedOutputStream(outputStream, 128 * 1024)).use { zos ->
            // 1. Write manifest.json compressed (shrinks JSON comments ~80%)
            onProgress(BackupProgress("正在写入元数据与 ${manifest.comments.size} 条评论...", 0.05f))
            zos.setLevel(Deflater.DEFAULT_COMPRESSION)
            zos.putNextEntry(ZipEntry(MANIFEST_ENTRY))
            val manifestBytes = json.encodeToString(BackupManifest.serializer(), manifest).toByteArray(Charsets.UTF_8)
            zos.write(manifestBytes)
            zos.closeEntry()
            totalWrittenBytes += manifestBytes.size

            // 2. Write each video/audio/danmaku/media file
            var packedBytes = 0L
            var idx = 0
            val totalFiles = uniqueFiles.size
            for ((relPath, srcFile) in uniqueFiles) {
                idx++
                // Deflate XML text; store binary video/audio/images uncompressed (level 0) for full disk speed!
                val isText = relPath.endsWith(".xml", ignoreCase = true) || relPath.endsWith(".json", ignoreCase = true)
                zos.setLevel(if (isText) Deflater.DEFAULT_COMPRESSION else Deflater.NO_COMPRESSION)
                zos.putNextEntry(ZipEntry(relPath))
                BufferedInputStream(srcFile.inputStream(), 128 * 1024).use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n == -1) break
                        zos.write(buf, 0, n)
                        packedBytes += n
                    }
                }
                zos.closeEntry()
                totalWrittenBytes += srcFile.length()

                if (idx % 10 == 0 || idx == totalFiles || srcFile.length() > 2 * 1024 * 1024L) {
                    val frac = 0.08f + 0.90f * (packedBytes.toFloat() / totalBytesEstimate.toFloat()).coerceIn(0f, 1f)
                    onProgress(BackupProgress("正在打包文件 ($idx/$totalFiles)...", frac))
                }
            }
            zos.finish()
        }

        onProgress(BackupProgress("导出完成", 1f))
        return BackupSummary(
            videoCount = manifest.videos.size,
            commentCount = manifest.comments.size,
            mediaFileCount = uniqueFiles.keys.count { it.startsWith("media/") },
            totalBytes = totalWrittenBytes
        )
    }

    fun readArchive(
        rootCacheDir: File,
        inputStream: InputStream,
        onProgress: (BackupProgress) -> Unit = {}
    ): Pair<BackupManifest, Long> {
        rootCacheDir.mkdirs()
        var manifest: BackupManifest? = null
        var extractedBytes = 0L
        var fileCount = 0
        val buf = ByteArray(128 * 1024)

        ZipInputStream(BufferedInputStream(inputStream, 128 * 1024)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val name = entry.name.replace('\\', '/').trimStart('/')
                if (entry.isDirectory) {
                    zis.closeEntry()
                    continue
                }

                if (name == MANIFEST_ENTRY) {
                    onProgress(BackupProgress("正在解析离线归档清单...", 0.10f))
                    val manifestText = zis.readBytes().toString(Charsets.UTF_8)
                    manifest = json.decodeFromString(BackupManifest.serializer(), manifestText)
                    zis.closeEntry()
                    continue
                }

                // Zip-Slip protection: only allow paths under videos/ or media/ inside rootCacheDir
                if (!name.startsWith("videos/") && !name.startsWith("media/")) {
                    zis.closeEntry()
                    continue
                }
                val targetFile = resolveSafeRelativePath(rootCacheDir, name)
                if (targetFile == null) {
                    zis.closeEntry()
                    continue
                }

                // Skip re-writing deduplicated media file if already present & non-empty
                if (name.startsWith("media/") && targetFile.exists() && targetFile.length() > 0L) {
                    extractedBytes += targetFile.length()
                    fileCount++
                    zis.closeEntry()
                    continue
                }

                targetFile.parentFile?.mkdirs()
                val tmpFile = File(targetFile.parentFile, "${targetFile.name}.imp")
                BufferedOutputStream(tmpFile.outputStream(), 128 * 1024).use { out ->
                    while (true) {
                        val n = zis.read(buf)
                        if (n == -1) break
                        out.write(buf, 0, n)
                        extractedBytes += n
                    }
                }
                if (targetFile.exists()) targetFile.delete()
                if (!tmpFile.renameTo(targetFile)) {
                    tmpFile.copyTo(targetFile, overwrite = true)
                    tmpFile.delete()
                }
                fileCount++
                if (fileCount % 15 == 0 || targetFile.length() > 2 * 1024 * 1024L) {
                    onProgress(BackupProgress("正在解包离线文件 ($fileCount 个)...", 0.55f))
                }
                zis.closeEntry()
            }
        }

        val parsed = manifest ?: throw IllegalArgumentException("无效的备份文件：未找到 manifest.json")
        return parsed to extractedBytes
    }
}

class BackupArchiveManager(
    private val db: BiliDatabase,
    private val mediaCache: MediaCacheManager
) {
    /**
     * Exports either a single video (when [bvid] != null) or the ENTIRE offline library (when [bvid] == null)
     * into the given SAF [outputStream].
     */
    suspend fun exportToStream(
        bvid: String?,
        outputStream: OutputStream,
        onProgress: (BackupProgress) -> Unit = {}
    ): BackupSummary = withContext(Dispatchers.IO) {
        onProgress(BackupProgress("正在收集离线视频与评论数据...", 0.02f))
        val rootDir = mediaCache.rootCacheDir

        val videos = if (bvid != null) {
            listOfNotNull(db.videoDao().getVideo(bvid))
        } else {
            db.videoDao().getAllVideosOnce()
        }
        if (videos.isEmpty()) {
            throw IllegalStateException("当前没有可导出的离线视频")
        }

        val allPages = ArrayList<CachedPageEntity>()
        val allComments = ArrayList<CachedCommentEntity>()
        for (v in videos) {
            allPages.addAll(db.videoDao().getPages(v.bvid))
            allComments.addAll(db.commentDao().getAllForOid(v.aid))
        }

        val filesToPack = ArrayList<Pair<String, File>>()
        fun registerFile(absPath: String): String {
            if (absPath.isBlank()) return ""
            val f = File(absPath)
            if (!f.exists() || !f.isFile || f.length() == 0L) return ""
            val rel = BackupArchiveCodec.toRelativePath(rootDir, absPath)
            if (rel.isNotBlank()) {
                filesToPack.add(rel to f)
            }
            return rel
        }

        // Collect referenced media assets (scoped to exported videos/comments)
        val referencedUrls = BackupArchiveCodec.collectReferencedMediaUrls(videos, allComments)
        val mediaRecords = ArrayList<BackupMediaRecord>()
        val allAssetsByUrl = db.mediaAssetDao().getAll().associateBy { it.url }

        for (url in referencedUrls) {
            val asset = allAssetsByUrl[url]
            val localPath = asset?.localPath?.takeIf { File(it).exists() } ?: mediaCache.getCachedPath(url)
            if (!localPath.isNullOrBlank()) {
                val rel = registerFile(localPath)
                if (rel.isNotBlank()) {
                    mediaRecords.add(
                        BackupMediaRecord(
                            url = url,
                            relPath = rel,
                            assetType = asset?.assetType ?: "MEDIA",
                            sizeBytes = File(localPath).length()
                        )
                    )
                }
            }
        }

        val videoRecords = videos.map { v ->
            val coverPath = v.coverLocalPath.ifBlank { mediaCache.getCachedPath(v.coverUrl).orEmpty() }
            val ownerFacePath = v.ownerFaceLocalPath.ifBlank { mediaCache.getCachedPath(v.ownerFaceUrl).orEmpty() }
            BackupVideoRecord(
                bvid = v.bvid,
                aid = v.aid,
                cid = v.cid,
                title = v.title,
                desc = v.desc,
                coverUrl = v.coverUrl,
                coverRelPath = registerFile(coverPath),
                durationSec = v.durationSec,
                pubdate = v.pubdate,
                ownerMid = v.ownerMid,
                ownerName = v.ownerName,
                ownerFaceUrl = v.ownerFaceUrl,
                ownerFaceRelPath = registerFile(ownerFacePath),
                viewCount = v.viewCount,
                danmakuCount = v.danmakuCount,
                likeCount = v.likeCount,
                coinCount = v.coinCount,
                favCount = v.favCount,
                shareCount = v.shareCount,
                replyCountTotal = v.replyCountTotal,
                cachedCommentCount = v.cachedCommentCount,
                quality = v.quality,
                qualityDesc = v.qualityDesc,
                videoRelPath = registerFile(v.videoFilePath),
                audioRelPath = registerFile(v.audioFilePath),
                danmakuRelPath = registerFile(v.danmakuFilePath),
                totalSizeBytes = v.totalSizeBytes,
                status = v.status,
                progress = v.progress,
                statusMessage = v.statusMessage,
                commentNextOffset = v.commentNextOffset,
                commentSyncComplete = v.commentSyncComplete,
                lastPlayedPosMs = v.lastPlayedPosMs,
                lastPlayedCid = v.lastPlayedCid,
                createdAt = v.createdAt,
                updatedAt = v.updatedAt
            )
        }

        val pageRecords = allPages.map { p ->
            BackupPageRecord(
                bvid = p.bvid,
                cid = p.cid,
                page = p.page,
                partTitle = p.partTitle,
                durationSec = p.durationSec,
                videoRelPath = registerFile(p.videoFilePath),
                audioRelPath = registerFile(p.audioFilePath),
                danmakuRelPath = registerFile(p.danmakuFilePath),
                qualityDesc = p.qualityDesc,
                sizeBytes = p.sizeBytes,
                status = p.status,
                progress = p.progress
            )
        }

        val commentRecords = allComments.map { c ->
            val avPath = c.avatarLocalPath.ifBlank { mediaCache.getCachedPath(c.avatarUrl).orEmpty() }
            val pdPath = c.pendantLocalPath.ifBlank { mediaCache.getCachedPath(c.pendantUrl).orEmpty() }
            BackupCommentRecord(
                rpid = c.rpid,
                oid = c.oid,
                rootRpid = c.rootRpid,
                parentRpid = c.parentRpid,
                mid = c.mid,
                uname = c.uname,
                sex = c.sex,
                avatarUrl = c.avatarUrl,
                avatarRelPath = registerFile(avPath),
                pendantUrl = c.pendantUrl,
                pendantRelPath = registerFile(pdPath),
                level = c.level,
                isSeniorMember = c.isSeniorMember,
                vipType = c.vipType,
                vipLabelText = c.vipLabelText,
                fanMedalName = c.fanMedalName,
                fanMedalLevel = c.fanMedalLevel,
                fanMedalColor = c.fanMedalColor,
                isUpOwner = c.isUpOwner,
                isTop = c.isTop,
                isUpLiked = c.isUpLiked,
                isUpReplied = c.isUpReplied,
                likeCount = c.likeCount,
                ctime = c.ctime,
                location = c.location,
                message = c.message,
                emotesJson = c.emotesJson,
                picturesJson = c.picturesJson,
                rcount = c.rcount,
                hotOrder = c.hotOrder
            )
        }

        val manifest = BackupManifest(
            videos = videoRecords,
            pages = pageRecords,
            comments = commentRecords,
            mediaAssets = mediaRecords
        )

        BackupArchiveCodec.writeArchive(
            rootCacheDir = rootDir,
            manifest = manifest,
            filesToPack = filesToPack,
            outputStream = outputStream,
            onProgress = onProgress
        )
    }

    /**
     * Imports a .bilicache archive (single-video or full-library) into local storage and merges
     * non-destructively into Room DB with remapped local paths.
     */
    suspend fun importFromStream(
        inputStream: InputStream,
        onProgress: (BackupProgress) -> Unit = {}
    ): BackupSummary = withContext(Dispatchers.IO) {
        val rootDir = mediaCache.rootCacheDir
        val (manifest, extractedBytes) = BackupArchiveCodec.readArchive(
            rootCacheDir = rootDir,
            inputStream = inputStream,
            onProgress = onProgress
        )

        fun remapPath(relPath: String): String {
            if (relPath.isBlank()) return ""
            val f = BackupArchiveCodec.resolveSafeRelativePath(rootDir, relPath) ?: return ""
            return if (f.exists() && f.length() > 0L) f.absolutePath else ""
        }

        onProgress(BackupProgress("正在写入媒体索引 (${manifest.mediaAssets.size} 个)...", 0.72f))
        var importedMediaCount = 0
        for (asset in manifest.mediaAssets) {
            val local = remapPath(asset.relPath)
            if (local.isNotBlank()) {
                db.mediaAssetDao().upsert(
                    MediaAssetEntity(
                        url = asset.url,
                        localPath = local,
                        assetType = asset.assetType,
                        sizeBytes = File(local).length()
                    )
                )
                importedMediaCount++
            }
        }

        onProgress(BackupProgress("正在导入 ${manifest.videos.size} 个视频记录...", 0.80f))
        for (v in manifest.videos) {
            val dirSize = mediaCache.calculateDirectorySize(File(mediaCache.videosDir, v.bvid))
            db.videoDao().upsertVideo(
                CachedVideoEntity(
                    bvid = v.bvid,
                    aid = v.aid,
                    cid = v.cid,
                    title = v.title,
                    desc = v.desc,
                    coverUrl = v.coverUrl,
                    coverLocalPath = remapPath(v.coverRelPath),
                    durationSec = v.durationSec,
                    pubdate = v.pubdate,
                    ownerMid = v.ownerMid,
                    ownerName = v.ownerName,
                    ownerFaceUrl = v.ownerFaceUrl,
                    ownerFaceLocalPath = remapPath(v.ownerFaceRelPath),
                    viewCount = v.viewCount,
                    danmakuCount = v.danmakuCount,
                    likeCount = v.likeCount,
                    coinCount = v.coinCount,
                    favCount = v.favCount,
                    shareCount = v.shareCount,
                    replyCountTotal = v.replyCountTotal,
                    cachedCommentCount = v.cachedCommentCount,
                    quality = v.quality,
                    qualityDesc = v.qualityDesc,
                    videoFilePath = remapPath(v.videoRelPath),
                    audioFilePath = remapPath(v.audioRelPath),
                    danmakuFilePath = remapPath(v.danmakuRelPath),
                    totalSizeBytes = if (dirSize > 0L) dirSize else v.totalSizeBytes,
                    status = v.status,
                    progress = v.progress,
                    statusMessage = v.statusMessage.ifBlank { "已从离线包导入" },
                    commentNextOffset = v.commentNextOffset,
                    commentSyncComplete = v.commentSyncComplete,
                    lastPlayedPosMs = v.lastPlayedPosMs,
                    lastPlayedCid = v.lastPlayedCid,
                    createdAt = if (v.createdAt > 0L) v.createdAt else System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis()
                )
            )
        }

        if (manifest.pages.isNotEmpty()) {
            val mappedPages = manifest.pages.map { p ->
                CachedPageEntity(
                    bvid = p.bvid,
                    cid = p.cid,
                    page = p.page,
                    partTitle = p.partTitle,
                    durationSec = p.durationSec,
                    videoFilePath = remapPath(p.videoRelPath),
                    audioFilePath = remapPath(p.audioRelPath),
                    danmakuFilePath = remapPath(p.danmakuRelPath),
                    qualityDesc = p.qualityDesc,
                    sizeBytes = p.sizeBytes,
                    status = p.status,
                    progress = p.progress
                )
            }
            db.videoDao().upsertPages(mappedPages)
        }

        // Batch-insert comments in chunks of 500 for fast SQLite transactions
        onProgress(BackupProgress("正在写入 ${manifest.comments.size} 条离线评论...", 0.88f))
        manifest.comments.chunked(500).forEach { chunk ->
            val entities = chunk.map { c ->
                CachedCommentEntity(
                    rpid = c.rpid,
                    oid = c.oid,
                    rootRpid = c.rootRpid,
                    parentRpid = c.parentRpid,
                    mid = c.mid,
                    uname = c.uname,
                    sex = c.sex,
                    avatarUrl = c.avatarUrl,
                    avatarLocalPath = remapPath(c.avatarRelPath),
                    pendantUrl = c.pendantUrl,
                    pendantLocalPath = remapPath(c.pendantRelPath),
                    level = c.level,
                    isSeniorMember = c.isSeniorMember,
                    vipType = c.vipType,
                    vipLabelText = c.vipLabelText,
                    fanMedalName = c.fanMedalName,
                    fanMedalLevel = c.fanMedalLevel,
                    fanMedalColor = c.fanMedalColor,
                    isUpOwner = c.isUpOwner,
                    isTop = c.isTop,
                    isUpLiked = c.isUpLiked,
                    isUpReplied = c.isUpReplied,
                    likeCount = c.likeCount,
                    ctime = c.ctime,
                    location = c.location,
                    message = c.message,
                    emotesJson = c.emotesJson,
                    picturesJson = c.picturesJson,
                    rcount = c.rcount,
                    hotOrder = c.hotOrder
                )
            }
            db.commentDao().upsertAll(entities)
        }

        // Reconcile cachedCommentCount accurately after merging comments
        for (v in manifest.videos) {
            val actualCount = db.commentDao().countForOid(v.aid)
            db.videoDao().updateCommentSync(v.bvid, actualCount, v.commentNextOffset, v.commentSyncComplete)
        }

        // Reload MediaCacheManager memory index so newly imported avatars/emotes/images appear immediately
        mediaCache.preloadIndex()
        onProgress(BackupProgress("导入完成", 1f))

        BackupSummary(
            videoCount = manifest.videos.size,
            commentCount = manifest.comments.size,
            mediaFileCount = importedMediaCount,
            totalBytes = extractedBytes
        )
    }

    companion object {
        fun sanitizeFilename(raw: String): String {
            return raw.replace(Regex("[\\\\/:*?\"<>|\\r\\n]"), "_")
                .trim()
                .take(40)
                .ifBlank { "video" }
        }
    }
}
