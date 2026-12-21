package com.bilicache.app.data.cache

import android.content.Context
import com.bilicache.app.data.api.BiliApiClient
import com.bilicache.app.data.db.MediaAssetDao
import com.bilicache.app.data.db.MediaAssetEntity
import com.bilicache.app.util.FormatUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class MediaStorageBreakdown(
    val avatarsAndEmotesBytes: Long,
    val picturesBytes: Long,
    val videoCoversBytes: Long
)

class MediaCacheManager(
    context: Context,
    private val httpClient: OkHttpClient,
    private val mediaAssetDao: MediaAssetDao,
    private val videoDao: com.bilicache.app.data.db.VideoDao,
    private val commentDao: com.bilicache.app.data.db.CommentDao
) {
    /** Shares underlying connection pool & dispatcher, with tighter timeouts so dead CDN images never stall workers for 60s+. */
    private val mediaHttpClient: OkHttpClient = httpClient.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .build()
    val rootCacheDir: File = File(context.filesDir, "bili_cache").apply { mkdirs() }
    val mediaDir: File = File(rootCacheDir, "media").apply { mkdirs() }
    val videosDir: File = File(rootCacheDir, "videos").apply { mkdirs() }

    private val memoryIndex = ConcurrentHashMap<String, String>()
    private val pendingDbWrites = ConcurrentLinkedQueue<MediaAssetEntity>()
    private val pendingCount = AtomicInteger(0)
    private val flushMutex = Mutex()

    private val _mediaVersion = MutableStateFlow(0)
    val mediaVersion: StateFlow<Int> = _mediaVersion.asStateFlow()

    companion object {
        private const val MISS_SENTINEL = ""
        private const val DB_BATCH_FLUSH_SIZE = 80
        private val AVATAR_EMOTE_TYPES = setOf("AVATAR", "PENDANT", "EMOTE")
        private val PICTURE_TYPES = setOf("PICTURE")

        fun sha256Prefix(input: String): String {
            val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return bytes.joinToString("") { "%02x".format(it) }.take(32)
        }

        fun guessExtension(url: String): String {
            val clean = url.substringBefore('?').substringBefore('@')
            val ext = clean.substringAfterLast('.', "").lowercase()
            return if (ext in setOf("jpg", "jpeg", "png", "webp", "gif", "avif")) ext else "img"
        }

        /**
         * Two-level 256-bucket path (`media/ab/abcdef...ext`) prevents Android ext4/f2fs
         * directory slowdown when caching 10,000+ comment avatars/images.
         */
        fun resolveShardedFile(mediaDir: File, hash: String, ext: String): File {
            val bucket = hash.take(2)
            return File(File(mediaDir, bucket), "$hash.$ext")
        }

        fun resolveLegacyFlatFile(mediaDir: File, hash: String, ext: String): File {
            return File(mediaDir, "$hash.$ext")
        }
    }

    suspend fun preloadIndex() = withContext(Dispatchers.IO) {
        val all = mediaAssetDao.getAll()
        for (item in all) {
            val f = File(item.localPath)
            if (f.exists() && f.length() > 0L) {
                memoryIndex[item.url] = item.localPath
            }
        }
        _mediaVersion.value += 1
    }

    /**
     * Fast O(1) lookup with hit & miss memoization and backwards-compatible lookup across
     * both 256-bucket sharded files and legacy flat files.
     */
    fun getCachedPath(url: String?): String? {
        val normalized = FormatUtils.normalizeHttps(url)
        if (normalized.isEmpty()) return null
        val indexed = memoryIndex[normalized]
        if (indexed != null) {
            return indexed.ifEmpty { null }
        }
        val hash = sha256Prefix(normalized)
        val ext = guessExtension(normalized)
        val sharded = resolveShardedFile(mediaDir, hash, ext)
        if (sharded.exists() && sharded.length() > 0L) {
            memoryIndex[normalized] = sharded.absolutePath
            return sharded.absolutePath
        }
        val legacy = resolveLegacyFlatFile(mediaDir, hash, ext)
        if (legacy.exists() && legacy.length() > 0L) {
            memoryIndex[normalized] = legacy.absolutePath
            return legacy.absolutePath
        }
        memoryIndex[normalized] = MISS_SENTINEL
        return null
    }

    fun getVideoDir(bvid: String, cid: Long): File {
        return File(videosDir, "$bvid/$cid").apply { mkdirs() }
    }

    fun deleteVideoFiles(bvid: String) {
        File(videosDir, bvid).deleteRecursively()
    }

    suspend fun cacheAsset(
        rawUrl: String,
        assetType: String,
        useCompactAvatar: Boolean = false,
        deferDbWrite: Boolean = false
    ): String? = withContext(Dispatchers.IO) {
        val url = FormatUtils.normalizeHttps(rawUrl)
        if (url.isBlank()) return@withContext null

        // 1. Check in-memory / disk deduplication cache (both sharded and legacy flat)
        getCachedPath(url)?.let { return@withContext it }

        val hash = sha256Prefix(url)
        val ext = guessExtension(url)
        val targetFile = resolveShardedFile(mediaDir, hash, ext)
        targetFile.parentFile?.mkdirs()

        // 2. Download (compact webp suffix for avatars, fallback to raw URL)
        val downloadUrls = if (useCompactAvatar && !url.contains('@') && !url.endsWith(".gif", ignoreCase = true)) {
            listOf("$url@128w_128h.webp", url)
        } else {
            listOf(url)
        }

        for (candidate in downloadUrls) {
            val ok = downloadSmallFile(candidate, targetFile)
            if (ok && targetFile.exists() && targetFile.length() > 0L) {
                memoryIndex[url] = targetFile.absolutePath
                val entity = MediaAssetEntity(
                    url = url,
                    localPath = targetFile.absolutePath,
                    assetType = assetType,
                    sizeBytes = targetFile.length()
                )
                if (deferDbWrite) {
                    pendingDbWrites.add(entity)
                    if (pendingCount.incrementAndGet() >= DB_BATCH_FLUSH_SIZE) {
                        flushPendingAssets()
                    }
                } else {
                    mediaAssetDao.upsert(entity)
                }
                return@withContext targetFile.absolutePath
            }
        }
        null
    }

    /**
     * Flushes buffered MediaAssetEntity records into SQLite in a single batched transaction,
     * eliminating write-lock contention when 12 concurrent CDN workers download thousands of assets.
     */
    suspend fun flushPendingAssets() = withContext(Dispatchers.IO) {
        if (pendingDbWrites.isEmpty()) return@withContext
        flushMutex.withLock {
            val batch = ArrayList<MediaAssetEntity>(DB_BATCH_FLUSH_SIZE)
            while (true) {
                val item = pendingDbWrites.poll() ?: break
                batch.add(item)
            }
            pendingCount.set(0)
            if (batch.isNotEmpty()) {
                mediaAssetDao.upsertAll(batch)
                _mediaVersion.value += 1
            }
        }
    }

    suspend fun cacheAssetBatch(
        items: List<Pair<String, String>>,
        maxConcurrency: Int = 12,
        isCancelled: () -> Boolean = { false },
        onProgress: suspend (completed: Int, total: Int) -> Unit = { _, _ -> }
    ) = coroutineScope {
        val unique = LinkedHashMap<String, String>()
        for ((rawUrl, type) in items) {
            val u = FormatUtils.normalizeHttps(rawUrl)
            if (u.isNotBlank() && getCachedPath(u) == null) {
                unique.putIfAbsent(u, type)
            }
        }
        val total = unique.size
        if (total == 0) {
            onProgress(0, 0)
            return@coroutineScope
        }
        val sem = Semaphore(maxConcurrency)
        val done = AtomicInteger(0)
        unique.entries.map { (url, type) ->
            async(Dispatchers.IO) {
                if (isCancelled()) return@async
                sem.withPermit {
                    if (isCancelled()) return@withPermit
                    cacheAsset(url, type, useCompactAvatar = (type == "AVATAR"), deferDbWrite = true)
                    val c = done.incrementAndGet()
                    if (c % 25 == 0 || c == total) {
                        onProgress(c, total)
                    }
                }
            }
        }.awaitAll()
        flushPendingAssets()
    }

    private fun downloadSmallFile(url: String, target: File): Boolean {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", BiliApiClient.USER_AGENT)
                .header("Referer", BiliApiClient.REFERER)
                .build()
            mediaHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching false
                val body = resp.body ?: return@runCatching false
                val tmp = File(target.parentFile, "${target.name}.tmp")
                body.byteStream().use { input ->
                    tmp.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                if (tmp.length() > 0L) {
                    if (target.exists()) target.delete()
                    tmp.renameTo(target)
                } else {
                    tmp.delete()
                    false
                }
            }
        }.getOrDefault(false)
    }

    fun calculateDirectorySize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    suspend fun calculateMediaStorageBreakdown(): MediaStorageBreakdown = withContext(Dispatchers.IO) {
        var avatarsAndEmotesBytes = 0L
        var picturesBytes = 0L
        var videoCoversBytes = 0L
        mediaAssetDao.getAll().forEach { asset ->
            val file = File(asset.localPath)
            val size = if (file.isFile) file.length() else 0L
            when (asset.assetType) {
                in AVATAR_EMOTE_TYPES -> avatarsAndEmotesBytes += size
                "COVER" -> videoCoversBytes += size
                else -> picturesBytes += size
            }
        }
        MediaStorageBreakdown(
            avatarsAndEmotesBytes = avatarsAndEmotesBytes,
            picturesBytes = picturesBytes,
            videoCoversBytes = videoCoversBytes
        )
    }

    suspend fun clearAvatarAndEmoteAssets() = clearAssetsOfTypes(AVATAR_EMOTE_TYPES)

    suspend fun clearPictureAssets() = clearAssetsOfTypes(PICTURE_TYPES)

    private suspend fun clearAssetsOfTypes(assetTypes: Set<String>) = withContext(Dispatchers.IO) {
        flushPendingAssets()
        val allAssets = mediaAssetDao.getAll()
        val selectedAssets = allAssets.filter { it.assetType in assetTypes }
        val selectedUrls = selectedAssets.map { it.url }.distinct()
        if (selectedUrls.isEmpty()) return@withContext

        if ("AVATAR" in assetTypes) {
            commentDao.clearAvatarLocalPaths(selectedUrls)
            videoDao.clearOwnerFaceLocalPaths(selectedUrls)
        }
        if ("PENDANT" in assetTypes) {
            commentDao.clearPendantLocalPaths(selectedUrls)
        }
        val selectedPaths = selectedAssets.map { it.localPath }.toSet()
        val pathsStillInUse = allAssets
            .filterNot { it.assetType in assetTypes }
            .map { it.localPath }
            .toSet()
        (selectedPaths - pathsStillInUse).forEach { path ->
            File(path).delete()
        }
        selectedUrls.forEach(memoryIndex::remove)
        mediaAssetDao.deleteByAssetTypes(assetTypes.toList())
        _mediaVersion.value += 1
    }

    suspend fun clearAllMediaAssets() = withContext(Dispatchers.IO) {
        pendingDbWrites.clear()
        pendingCount.set(0)
        mediaDir.listFiles()?.forEach { it.deleteRecursively() }
        memoryIndex.clear()
        mediaAssetDao.deleteAll()
        _mediaVersion.value += 1
    }
}
