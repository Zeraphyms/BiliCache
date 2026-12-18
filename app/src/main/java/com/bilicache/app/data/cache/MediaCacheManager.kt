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
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class MediaCacheManager(
    context: Context,
    private val httpClient: OkHttpClient,
    private val mediaAssetDao: MediaAssetDao
) {
    val rootCacheDir: File = File(context.filesDir, "bili_cache").apply { mkdirs() }
    val mediaDir: File = File(rootCacheDir, "media").apply { mkdirs() }
    val videosDir: File = File(rootCacheDir, "videos").apply { mkdirs() }

    private val memoryIndex = ConcurrentHashMap<String, String>()
    private val _mediaVersion = MutableStateFlow(0)
    val mediaVersion: StateFlow<Int> = _mediaVersion.asStateFlow()

    companion object {
        private const val MISS_SENTINEL = ""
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
     * Fast O(1) lookup with both hit and miss memoization so LazyColumn scrolling
     * never repeats File.exists() / SHA-256 disk checks on the Main Thread.
     */
    fun getCachedPath(url: String?): String? {
        val normalized = FormatUtils.normalizeHttps(url)
        if (normalized.isEmpty()) return null
        val indexed = memoryIndex[normalized]
        if (indexed != null) {
            return indexed.ifEmpty { null }
        }
        // Deterministic one-time disk fallback (covers cold-start race before preloadIndex finishes)
        val candidate = File(mediaDir, "${sha256(normalized)}.${guessExtension(normalized)}")
        return if (candidate.exists() && candidate.length() > 0L) {
            memoryIndex[normalized] = candidate.absolutePath
            candidate.absolutePath
        } else {
            memoryIndex[normalized] = MISS_SENTINEL
            null
        }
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
        useCompactAvatar: Boolean = false
    ): String? = withContext(Dispatchers.IO) {
        val url = FormatUtils.normalizeHttps(rawUrl)
        if (url.isBlank()) return@withContext null

        // 1. Check in-memory / DB deduplication cache
        getCachedPath(url)?.let { return@withContext it }
        mediaAssetDao.getByUrl(url)?.let { entity ->
            if (File(entity.localPath).exists()) {
                memoryIndex[url] = entity.localPath
                return@withContext entity.localPath
            }
        }

        // 2. Determine filename by SHA-256 of canonical URL
        val hash = sha256(url)
        val ext = guessExtension(url)
        val targetFile = File(mediaDir, "$hash.$ext")
        if (targetFile.exists() && targetFile.length() > 0L) {
            memoryIndex[url] = targetFile.absolutePath
            mediaAssetDao.upsert(
                MediaAssetEntity(url = url, localPath = targetFile.absolutePath, assetType = assetType, sizeBytes = targetFile.length())
            )
            return@withContext targetFile.absolutePath
        }

        // 3. Download (use compact webp suffix for avatars if possible, fallback to full URL)
        val downloadUrls = if (useCompactAvatar && !url.contains('@') && !url.endsWith(".gif", ignoreCase = true)) {
            listOf("$url@128w_128h.webp", url)
        } else {
            listOf(url)
        }

        for (candidate in downloadUrls) {
            val ok = downloadSmallFile(candidate, targetFile)
            if (ok && targetFile.exists() && targetFile.length() > 0L) {
                memoryIndex[url] = targetFile.absolutePath
                mediaAssetDao.upsert(
                    MediaAssetEntity(
                        url = url,
                        localPath = targetFile.absolutePath,
                        assetType = assetType,
                        sizeBytes = targetFile.length()
                    )
                )
                return@withContext targetFile.absolutePath
            }
        }
        null
    }

    suspend fun cacheAssetBatch(
        items: List<Pair<String, String>>, // url to assetType
        maxConcurrency: Int = 6,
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
                    cacheAsset(url, type, useCompactAvatar = (type == "AVATAR"))
                    val c = done.incrementAndGet()
                    if (c % 20 == 0 || c == total) {
                        _mediaVersion.value += 1
                        onProgress(c, total)
                    }
                }
            }
        }.awaitAll()
    }

    private fun downloadSmallFile(url: String, target: File): Boolean {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", BiliApiClient.USER_AGENT)
                .header("Referer", BiliApiClient.REFERER)
                .build()
            httpClient.newCall(req).execute().use { resp ->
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

    suspend fun clearAllMediaAssets() = withContext(Dispatchers.IO) {
        mediaDir.listFiles()?.forEach { it.delete() }
        memoryIndex.clear()
        mediaAssetDao.deleteAll()
    }

    private fun sha256(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }.take(32)
    }

    private fun guessExtension(url: String): String {
        val clean = url.substringBefore('?').substringBefore('@')
        val ext = clean.substringAfterLast('.', "").lowercase()
        return if (ext in setOf("jpg", "jpeg", "png", "webp", "gif", "avif")) ext else "img"
    }
}
