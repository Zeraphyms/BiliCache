package com.bilicache.app.data.cache

import com.bilicache.app.data.api.BiliApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.URI
import java.nio.ByteBuffer
import java.util.BitSet
import java.util.concurrent.atomic.AtomicLong

/**
 * Ranks Bilibili video/audio stream URLs so fast official UPOS / bilivideo.com CDN mirrors
 * are always preferred over throttled PCDN / MCDN residential nodes (e.g. *.mcdn.bilivideo.cn,
 * *.mountaintoys.cn:4483, *.szbdyd.com).
 */
object CdnUrlRanker {

    fun scoreUrl(url: String): Int {
        if (url.isBlank()) return -1
        val uri = runCatching { URI(url) }.getOrNull() ?: return 0
        val host = uri.host?.lowercase().orEmpty()
        val port = uri.port // -1 = default port (80/443)

        // Explicit PCDN / MCDN / non-standard-port home-broadband edge nodes -> lowest priority
        val isNonStandardPort = port != -1 && port != 80 && port != 443
        val isKnownPcdn = host.contains("mcdn.") ||
            host.contains("szbdyd.com") ||
            host.contains("mountaintoys.cn") ||
            host.contains("bcache") ||
            host.endsWith(".bilivideo.cn") ||
            host.matches(Regex("^\\d+\\.\\d+\\.\\d+\\.\\d+$"))

        if (isNonStandardPort || isKnownPcdn) {
            return 10
        }

        return when {
            host.startsWith("upos-") && host.endsWith(".bilivideo.com") -> 100
            host.endsWith(".bilivideo.com") -> 95
            host.endsWith(".akamaized.net") || host.endsWith(".hdslb.com") -> 85
            else -> 30
        }
    }

    fun rankUrls(primaryUrl: String, backupUrls: List<String>): List<String> {
        val unique = LinkedHashSet<String>()
        if (primaryUrl.isNotBlank()) unique.add(primaryUrl)
        for (u in backupUrls) {
            if (u.isNotBlank()) unique.add(u)
        }
        return unique.sortedByDescending { scoreUrl(it) }
    }
}

/**
 * High-speed multi-connection HTTP Range downloader (6 parallel shards) with per-chunk
 * resumable state, automatic CDN failover, and seamless single-stream fallback.
 */
class ParallelRangeDownloader(
    private val httpClient: OkHttpClient,
    private val concurrency: Int = 6,
    private val chunkSizeBytes: Long = 2L * 1024L * 1024L // 2 MB chunks
) {
    private data class ProbeResult(
        val url: String,
        val totalBytes: Long,
        val supportsRange: Boolean
    )

    suspend fun download(
        primaryUrl: String,
        backupUrls: List<String>,
        targetFile: File,
        referer: String,
        onProgress: suspend (progress: Float, speedBytesPerSec: Long) -> Unit = { _, _ -> }
    ) = withContext(Dispatchers.IO) {
        if (targetFile.exists() && targetFile.length() > 1024L) {
            onProgress(1f, 0L)
            return@withContext
        }

        val rankedUrls = CdnUrlRanker.rankUrls(primaryUrl, backupUrls)
        if (rankedUrls.isEmpty()) {
            throw IllegalStateException("未找到可用的视频流地址")
        }

        // 1. Probe first working ranked CDN via lightweight Range: bytes=0-0 (works even when HEAD is blocked)
        val probe = probeBestUrl(rankedUrls, referer)

        // 2. Use multi-connection parallel Range download for files >= 1MB when server supports 206
        if (probe != null && probe.supportsRange && probe.totalBytes >= 1024L * 1024L) {
            val orderedForWorkers = listOf(probe.url) + rankedUrls.filter { it != probe.url }
            val ok = runCatching {
                downloadParallelShards(
                    urls = orderedForWorkers,
                    totalBytes = probe.totalBytes,
                    targetFile = targetFile,
                    referer = referer,
                    onProgress = onProgress
                )
            }.onFailure { if (it is CancellationException) throw it }.isSuccess
            if (ok) return@withContext
        }

        // 3. Fallback: single-connection resumable download on ranked CDN list
        downloadSingleStream(rankedUrls, targetFile, referer, onProgress)
    }

    private fun probeBestUrl(urls: List<String>, referer: String): ProbeResult? {
        for (url in urls) {
            val res = runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", BiliApiClient.USER_AGENT)
                    .header("Referer", referer)
                    .header("Origin", "https://www.bilibili.com")
                    .header("Accept-Encoding", "identity")
                    .header("Range", "bytes=0-0")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.code == 206) {
                        val contentRange = resp.header("Content-Range").orEmpty()
                        val total = contentRange.substringAfter('/', "").toLongOrNull() ?: -1L
                        if (total > 0L) ProbeResult(url, total, supportsRange = true) else null
                    } else if (resp.isSuccessful) {
                        val len = resp.body?.contentLength() ?: -1L
                        ProbeResult(url, len, supportsRange = false)
                    } else null
                }
            }.getOrNull()
            if (res != null) return res
        }
        return null
    }

    private suspend fun downloadParallelShards(
        urls: List<String>,
        totalBytes: Long,
        targetFile: File,
        referer: String,
        onProgress: suspend (progress: Float, speedBytesPerSec: Long) -> Unit
    ) = coroutineScope {
        targetFile.parentFile?.mkdirs()
        val partFile = File(targetFile.parentFile, "${targetFile.name}.part")
        val stateFile = File(targetFile.parentFile, "${targetFile.name}.chunks")

        val chunkCount = ((totalBytes + chunkSizeBytes - 1L) / chunkSizeBytes).toInt()
        val completed = loadCompletedMask(stateFile, chunkCount, totalBytes, partFile)

        // Pre-allocate sparse/fixed target file size once
        RandomAccessFile(partFile, "rw").use { raf ->
            if (raf.length() != totalBytes) {
                raf.setLength(totalBytes)
                completed.clear()
            }
        }

        val pendingChunks = ArrayList<Int>(chunkCount)
        var alreadyDoneBytes = 0L
        for (i in 0 until chunkCount) {
            val cStart = i * chunkSizeBytes
            val cEnd = minOf(totalBytes - 1L, cStart + chunkSizeBytes - 1L)
            val cLen = cEnd - cStart + 1L
            if (completed.get(i)) {
                alreadyDoneBytes += cLen
            } else {
                pendingChunks.add(i)
            }
        }

        if (pendingChunks.isNotEmpty()) {
            val totalDownloaded = AtomicLong(alreadyDoneBytes)
            val lastReportTime = AtomicLong(System.currentTimeMillis())
            val lastReportBytes = AtomicLong(alreadyDoneBytes)
            val maskLock = Any()

            val queue = Channel<Int>(Channel.UNLIMITED)
            pendingChunks.forEach { queue.trySend(it) }
            queue.close()

            val workerCount = minOf(concurrency, pendingChunks.size).coerceAtLeast(1)
            RandomAccessFile(partFile, "rw").use { raf ->
                val fileChannel = raf.channel
                val workers = List(workerCount) { workerIdx ->
                    async(Dispatchers.IO) {
                        val copyBuf = ByteArray(64 * 1024)
                        for (chunkIndex in queue) {
                            val start = chunkIndex * chunkSizeBytes
                            val end = minOf(totalBytes - 1L, start + chunkSizeBytes - 1L)
                            val expectedLen = end - start + 1L

                            // Try primary ranked CDN first, failover to backups on transient errors
                            var succeeded = false
                            var lastErr: Exception? = null
                            for (attempt in 0 until urls.size.coerceAtMost(3) * 2) {
                                val candidateUrl = urls[(workerIdx + attempt) % urls.size]
                                try {
                                    fetchAndWriteChunk(
                                        url = candidateUrl,
                                        referer = referer,
                                        start = start,
                                        end = end,
                                        expectedLen = expectedLen,
                                        fileChannel = fileChannel,
                                        buf = copyBuf,
                                        onBytesDelta = { delta ->
                                            val curBytes = totalDownloaded.addAndGet(delta)
                                            val now = System.currentTimeMillis()
                                            val prevT = lastReportTime.get()
                                            if (now - prevT >= 320L && lastReportTime.compareAndSet(prevT, now)) {
                                                val prevB = lastReportBytes.getAndSet(curBytes)
                                                val speed = ((curBytes - prevB).coerceAtLeast(0L) * 1000L) /
                                                    (now - prevT).coerceAtLeast(1L)
                                                val pct = (curBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                                onProgress(pct, speed)
                                            }
                                        }
                                    )
                                    succeeded = true
                                    break
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (e: Exception) {
                                    lastErr = e
                                }
                            }
                            if (!succeeded) {
                                throw lastErr ?: IllegalStateException("分片 #$chunkIndex 下载失败")
                            }

                            synchronized(maskLock) {
                                completed.set(chunkIndex)
                                saveCompletedMask(stateFile, totalBytes, completed)
                            }
                        }
                    }
                }
                workers.awaitAll()
                fileChannel.force(false)
            }
        }

        // All chunks complete -> clean sidecar and atomically move into place
        stateFile.delete()
        if (targetFile.exists()) targetFile.delete()
        if (!partFile.renameTo(targetFile)) {
            partFile.copyTo(targetFile, overwrite = true)
            partFile.delete()
        }
        onProgress(1f, 0L)
    }

    private suspend fun fetchAndWriteChunk(
        url: String,
        referer: String,
        start: Long,
        end: Long,
        expectedLen: Long,
        fileChannel: java.nio.channels.FileChannel,
        buf: ByteArray,
        onBytesDelta: suspend (Long) -> Unit
    ) {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", BiliApiClient.USER_AGENT)
            .header("Referer", referer)
            .header("Origin", "https://www.bilibili.com")
            .header("Accept-Encoding", "identity")
            .header("Range", "bytes=$start-$end")
            .build()

        httpClient.newCall(req).execute().use { resp ->
            if (resp.code != 206) {
                throw IllegalStateException("分片请求未返回 206: HTTP ${resp.code}")
            }
            val body = resp.body ?: throw IllegalStateException("空分片响应")
            var written = 0L
            body.byteStream().use { input ->
                while (true) {
                    val n = input.read(buf)
                    if (n == -1) break
                    val bb = ByteBuffer.wrap(buf, 0, n)
                    var pos = start + written
                    while (bb.hasRemaining()) {
                        val w = fileChannel.write(bb, pos)
                        pos += w
                    }
                    written += n
                    onBytesDelta(n.toLong())
                }
            }
            if (written != expectedLen) {
                throw IllegalStateException("分片长度不一致: expected=$expectedLen actual=$written")
            }
        }
    }

    private suspend fun downloadSingleStream(
        urls: List<String>,
        targetFile: File,
        referer: String,
        onProgress: suspend (progress: Float, speedBytesPerSec: Long) -> Unit
    ) {
        targetFile.parentFile?.mkdirs()
        val partFile = File(targetFile.parentFile, "${targetFile.name}.part")
        var lastError: Exception? = null

        for (url in urls) {
            if (url.isBlank()) continue
            try {
                val existingBytes = if (partFile.exists()) partFile.length() else 0L
                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("User-Agent", BiliApiClient.USER_AGENT)
                    .header("Referer", referer)
                    .header("Origin", "https://www.bilibili.com")
                    .header("Accept-Encoding", "identity")
                if (existingBytes > 0L) {
                    reqBuilder.header("Range", "bytes=$existingBytes-")
                }

                httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.code == 416) {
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
                    return
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("视频流下载失败")
    }

    private fun loadCompletedMask(stateFile: File, chunkCount: Int, totalBytes: Long, partFile: File): BitSet {
        val bits = BitSet(chunkCount)
        if (!stateFile.exists() || !partFile.exists() || partFile.length() != totalBytes) return bits
        runCatching {
            val lines = stateFile.readLines(Charsets.UTF_8)
            if (lines.size >= 2 && lines[0].toLongOrNull() == totalBytes) {
                lines[1].split(',').forEach { tok ->
                    val idx = tok.toIntOrNull()
                    if (idx != null && idx in 0 until chunkCount) bits.set(idx)
                }
            }
        }
        return bits
    }

    private fun saveCompletedMask(stateFile: File, totalBytes: Long, completed: BitSet) {
        runCatching {
            val sb = StringBuilder()
            sb.append(totalBytes).append('\n')
            var first = true
            var i = completed.nextSetBit(0)
            while (i >= 0) {
                if (!first) sb.append(',')
                sb.append(i)
                first = false
                i = completed.nextSetBit(i + 1)
            }
            stateFile.writeText(sb.toString(), Charsets.UTF_8)
        }
    }
}
