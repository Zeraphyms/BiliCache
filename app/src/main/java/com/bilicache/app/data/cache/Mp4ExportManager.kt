package com.bilicache.app.data.cache

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import com.bilicache.app.data.db.CachedPageEntity
import com.bilicache.app.data.db.CachedVideoEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext

data class Mp4ExportSource(
    val bvid: String,
    val title: String,
    val page: Int? = null,
    val partTitle: String? = null,
    val partLabel: String? = null,
    val videoFilePath: String,
    val audioFilePath: String = "",
    val durationSec: Int = 0
)

data class Mp4ExportProgress(
    val message: String,
    val fraction: Float
)

data class Mp4ExportResult(
    val fileName: String,
    val sizeBytes: Long,
    val hasAudio: Boolean,
    val directCopied: Boolean
)

/**
 * Pure JVM-testable helpers for MP4 export planning, filename generation, and timestamp normalization.
 */
object Mp4ExportPlanner {

    fun buildExportFileName(
        title: String,
        bvid: String,
        page: Int? = null,
        partTitle: String? = null
    ): String {
        val safeTitle = BackupArchiveManager.sanitizeFilename(title)
        val suffix = if (page != null && page > 0) {
            val safePart = partTitle?.takeIf { it.isNotBlank() && it != title }?.let {
                "_" + BackupArchiveManager.sanitizeFilename(it).take(18)
            }.orEmpty()
            "_P${page}$safePart"
        } else ""
        val base = if (safeTitle == "video") "${bvid}$suffix" else "${safeTitle}$suffix"
        return "$base.mp4"
    }

    /**
     * Builds the list of locally playable video sources for export.
     * Prefers cached pages when present; otherwise falls back to primary paths on [video].
     */
    fun resolveAvailableSources(
        video: CachedVideoEntity,
        pages: List<CachedPageEntity>
    ): List<Mp4ExportSource> {
        val readyPages = pages.filter { p ->
            p.videoFilePath.isNotBlank() && File(p.videoFilePath).let { it.exists() && it.length() > 0L }
        }
        if (readyPages.isNotEmpty()) {
            val multi = readyPages.size > 1
            return readyPages.map { p ->
                val audioValid = p.audioFilePath.takeIf { path ->
                    path.isNotBlank() && File(path).let { it.exists() && it.length() > 0L }
                }.orEmpty()
                Mp4ExportSource(
                    bvid = video.bvid,
                    title = video.title,
                    page = if (multi) p.page else null,
                    partTitle = if (multi) p.partTitle else null,
                    partLabel = if (multi) "P${p.page} ${p.partTitle}" else null,
                    videoFilePath = p.videoFilePath,
                    audioFilePath = audioValid,
                    durationSec = if (p.durationSec > 0) p.durationSec else video.durationSec
                )
            }
        }
        if (video.videoFilePath.isNotBlank() && File(video.videoFilePath).let { it.exists() && it.length() > 0L }) {
            val audioValid = video.audioFilePath.takeIf { path ->
                path.isNotBlank() && File(path).let { it.exists() && it.length() > 0L }
            }.orEmpty()
            return listOf(
                Mp4ExportSource(
                    bvid = video.bvid,
                    title = video.title,
                    partLabel = null,
                    videoFilePath = video.videoFilePath,
                    audioFilePath = audioValid,
                    durationSec = video.durationSec
                )
            )
        }
        return emptyList()
    }

    /**
     * Computes a non-negative shift offset so both video & audio tracks start >= 0us
     * while preserving exact A/V sync (handles AAC negative priming timestamps cleanly).
     */
    fun computePtsShiftUs(firstVideoPtsUs: Long?, firstAudioPtsUs: Long?): Long {
        val minPts = listOfNotNull(firstVideoPtsUs, firstAudioPtsUs).minOrNull() ?: 0L
        return if (minPts < 0L) -minPts else 0L
    }

    /**
     * Ensures audio timestamps are strictly non-decreasing to prevent OEM MediaMuxer crashes.
     * (Do NOT apply this to video tracks because B-frames legitimately reorder PTS in decode order.)
     */
    fun normalizeAudioPtsUs(rawPtsUs: Long, shiftUs: Long, lastAudioPtsUs: Long): Long {
        val shifted = (rawPtsUs + shiftUs).coerceAtLeast(0L)
        return if (lastAudioPtsUs >= 0L && shifted <= lastAudioPtsUs) lastAudioPtsUs + 1L else shifted
    }

    fun normalizeVideoPtsUs(rawPtsUs: Long, shiftUs: Long): Long {
        return (rawPtsUs + shiftUs).coerceAtLeast(0L)
    }

    fun computeMuxFraction(currentPtsUs: Long, totalDurationUs: Long): Float {
        if (totalDurationUs <= 0L) return 0.5f
        return (currentPtsUs.toDouble() / totalDurationUs.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    fun isDirectMp4CopyPossible(videoPath: String, audioPath: String): Boolean {
        return videoPath.endsWith(".mp4", ignoreCase = true) && audioPath.isBlank()
    }

    fun friendlyCodecError(mime: String?): String {
        val m = mime.orEmpty()
        return when {
            m.contains("av01", ignoreCase = true) ->
                "当前系统版本不支持无损封装 AV1 编码，请在缓存时选择 1080P/720P（AVC/H.264）后再导出 MP4"
            m.isNotBlank() ->
                "当前设备不支持封装该编码格式（$m）"
            else ->
                "封装 MP4 失败，本地音视频文件可能已损坏或不完整"
        }
    }
}

/**
 * Losslessly remuxes Bilibili DASH (`video.m4s` + `audio.m4s`) into a universal standard `.mp4`
 * using Android's built-in MediaExtractor + MediaMuxer (zero re-encoding, original quality, zero APK bloat).
 */
class Mp4ExportManager(private val context: Context) {

    /**
     * Remuxes [source] into a seekable temporary `.mp4` inside `cacheDir/mp4_exports/`.
     * Caller owns deleting the returned file after streaming it to MediaStore / SAF.
     */
    suspend fun remuxToTempMp4(
        source: Mp4ExportSource,
        onProgress: (Mp4ExportProgress) -> Unit = {}
    ): Pair<File, Mp4ExportResult> = withContext(Dispatchers.IO) {
        val videoFile = File(source.videoFilePath)
        if (!videoFile.exists() || videoFile.length() == 0L) {
            throw IOException("本地视频文件不存在或为空")
        }
        val audioFile = source.audioFilePath.takeIf { it.isNotBlank() }?.let(::File)
            ?.takeIf { it.exists() && it.length() > 0L }

        val exportDir = File(context.cacheDir, "mp4_exports").apply { mkdirs() }
        // Clean stale temp files older than 10 minutes
        val staleCutoff = System.currentTimeMillis() - 10 * 60 * 1000L
        exportDir.listFiles()?.forEach { old ->
            if (old.isFile && old.lastModified() < staleCutoff) old.delete()
        }

        val fileName = Mp4ExportPlanner.buildExportFileName(
            title = source.title,
            bvid = source.bvid,
            page = source.page,
            partTitle = source.partTitle
        )

        if (Mp4ExportPlanner.isDirectMp4CopyPossible(videoFile.absolutePath, audioFile?.absolutePath.orEmpty())) {
            onProgress(Mp4ExportProgress("检测到完整 MP4 文件，正在快速准备...", 0.85f))
            val tmpCopy = File(exportDir, "export_${System.currentTimeMillis()}.mp4")
            try {
                copyFileWithProgress(videoFile, tmpCopy) { frac ->
                    onProgress(Mp4ExportProgress("正在复制 MP4 (${(frac * 100).toInt()}%)...", frac * 0.85f))
                }
                return@withContext tmpCopy to Mp4ExportResult(
                    fileName = fileName,
                    sizeBytes = tmpCopy.length(),
                    hasAudio = true,
                    directCopied = true
                )
            } catch (t: Throwable) {
                tmpCopy.delete()
                throw t
            }
        }

        val tempMp4 = File(exportDir, "mux_${System.currentTimeMillis()}.mp4")
        val videoExtractor = MediaExtractor()
        var audioExtractor: MediaExtractor? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var selectedVideoMime: String? = null
        var selectedAudioMime: String? = null

        try {
            onProgress(Mp4ExportProgress("正在解析音视频轨道...", 0.03f))
            videoExtractor.setDataSource(videoFile.absolutePath)
            val vTrackIdx = findTrackByPrefix(videoExtractor, "video/")
                ?: throw IOException("未在本地视频文件中找到视频轨道")
            videoExtractor.selectTrack(vTrackIdx)
            val videoFormat = videoExtractor.getTrackFormat(vTrackIdx)
            selectedVideoMime = videoFormat.getString(MediaFormat.KEY_MIME)

            var audioFormat: MediaFormat? = null
            if (audioFile != null) {
                val ae = MediaExtractor()
                audioExtractor = ae
                ae.setDataSource(audioFile.absolutePath)
                val aTrackIdx = findTrackByPrefix(ae, "audio/")
                if (aTrackIdx != null) {
                    ae.selectTrack(aTrackIdx)
                    audioFormat = ae.getTrackFormat(aTrackIdx)
                    selectedAudioMime = audioFormat.getString(MediaFormat.KEY_MIME)
                } else {
                    ae.release()
                    audioExtractor = null
                }
            }

            muxer = MediaMuxer(tempMp4.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxVideoTrack = try {
                muxer.addTrack(videoFormat)
            } catch (e: Exception) {
                throw IOException(Mp4ExportPlanner.friendlyCodecError(selectedVideoMime), e)
            }

            val muxAudioTrack = if (audioFormat != null) {
                try {
                    muxer.addTrack(audioFormat)
                } catch (e: Exception) {
                    throw IOException(Mp4ExportPlanner.friendlyCodecError(selectedAudioMime), e)
                }
            } else -1

            muxer.start()
            muxerStarted = true

            val totalDurationUs = maxOf(
                videoFormat.longOrDefault(MediaFormat.KEY_DURATION, 0L),
                audioFormat?.longOrDefault(MediaFormat.KEY_DURATION, 0L) ?: 0L,
                source.durationSec.toLong() * 1_000_000L
            )

            var vTimeRaw = videoExtractor.sampleTime
            var aTimeRaw = audioExtractor?.sampleTime ?: -1L
            // Also check for non-zero sample size when sampleTime is negative (rare priming edge case)
            val hasInitialVideo = vTimeRaw >= 0L || videoExtractor.sampleSize >= 0
            val hasInitialAudio = audioExtractor != null && (aTimeRaw >= 0L || audioExtractor!!.sampleSize >= 0)
            val ptsShiftUs = Mp4ExportPlanner.computePtsShiftUs(
                firstVideoPtsUs = if (hasInitialVideo) vTimeRaw else null,
                firstAudioPtsUs = if (hasInitialAudio) aTimeRaw else null
            )

            val initialVideoBufSize = maxOf(
                videoFormat.intOrDefault(MediaFormat.KEY_MAX_INPUT_SIZE, 0),
                2 * 1024 * 1024
            ).coerceAtMost(16 * 1024 * 1024)
            var videoBuf = ByteBuffer.allocate(initialVideoBufSize)

            val initialAudioBufSize = maxOf(
                audioFormat?.intOrDefault(MediaFormat.KEY_MAX_INPUT_SIZE, 0) ?: 0,
                256 * 1024
            ).coerceAtMost(2 * 1024 * 1024)
            var audioBuf = ByteBuffer.allocate(initialAudioBufSize)

            val bufferInfo = MediaCodec.BufferInfo()
            var lastAudioPtsUs = -1L
            var lastProgressEmitMs = 0L
            var sampleCounter = 0

            var hasVideoSample = hasInitialVideo
            var hasAudioSample = hasInitialAudio
            while (hasVideoSample || hasAudioSample) {
                if ((sampleCounter++ and 0x3F) == 0) {
                    coroutineContext.ensureActive()
                }

                val writeVideo = when {
                    !hasVideoSample -> false
                    !hasAudioSample -> true
                    else -> vTimeRaw <= aTimeRaw
                }

                if (writeVideo) {
                    val sampleSize = readSampleGrowing(videoExtractor, videoBuf, 16 * 1024 * 1024).let { (buf, sz) ->
                        videoBuf = buf
                        sz
                    }
                    if (sampleSize >= 0) {
                        bufferInfo.offset = 0
                        bufferInfo.size = sampleSize
                        bufferInfo.presentationTimeUs = Mp4ExportPlanner.normalizeVideoPtsUs(vTimeRaw, ptsShiftUs)
                        bufferInfo.flags = if ((videoExtractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                            MediaCodec.BUFFER_FLAG_KEY_FRAME
                        } else 0
                        muxer.writeSampleData(muxVideoTrack, videoBuf, bufferInfo)
                    }
                    hasVideoSample = videoExtractor.advance()
                    vTimeRaw = if (hasVideoSample) videoExtractor.sampleTime else -1L
                } else {
                    val ae = audioExtractor!!
                    val sampleSize = readSampleGrowing(ae, audioBuf, 2 * 1024 * 1024).let { (buf, sz) ->
                        audioBuf = buf
                        sz
                    }
                    if (sampleSize >= 0) {
                        val adjPts = Mp4ExportPlanner.normalizeAudioPtsUs(aTimeRaw, ptsShiftUs, lastAudioPtsUs)
                        lastAudioPtsUs = adjPts
                        bufferInfo.offset = 0
                        bufferInfo.size = sampleSize
                        bufferInfo.presentationTimeUs = adjPts
                        bufferInfo.flags = if ((ae.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                            MediaCodec.BUFFER_FLAG_KEY_FRAME
                        } else 0
                        muxer.writeSampleData(muxAudioTrack, audioBuf, bufferInfo)
                    }
                    hasAudioSample = ae.advance()
                    aTimeRaw = if (hasAudioSample) ae.sampleTime else -1L
                }

                val now = System.currentTimeMillis()
                if (now - lastProgressEmitMs >= 150L) {
                    lastProgressEmitMs = now
                    val curPts = maxOf(vTimeRaw, aTimeRaw, 0L)
                    val muxFrac = Mp4ExportPlanner.computeMuxFraction(curPts, totalDurationUs)
                    onProgress(
                        Mp4ExportProgress(
                            message = "正在无损合成 MP4 (${(muxFrac * 100).toInt()}%)...",
                            fraction = 0.05f + muxFrac * 0.78f
                        )
                    )
                }
            }

            muxer.stop()
            muxerStarted = false
            muxer.release()
            muxer = null

            if (!tempMp4.exists() || tempMp4.length() == 0L) {
                throw IOException("合成 MP4 输出为空")
            }

            tempMp4 to Mp4ExportResult(
                fileName = fileName,
                sizeBytes = tempMp4.length(),
                hasAudio = muxAudioTrack >= 0,
                directCopied = false
            )
        } catch (ce: CancellationException) {
            tempMp4.delete()
            throw ce
        } catch (t: Throwable) {
            tempMp4.delete()
            throw t
        } finally {
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor?.release() }
            if (muxer != null) {
                if (muxerStarted) runCatching { muxer.stop() }
                runCatching { muxer.release() }
            }
        }
    }

    suspend fun streamFileToOutput(
        srcFile: File,
        outputStream: OutputStream,
        baseFraction: Float = 0.83f,
        endFraction: Float = 0.99f,
        onProgress: (Mp4ExportProgress) -> Unit = {}
    ) = withContext(Dispatchers.IO) {
        val total = srcFile.length().coerceAtLeast(1L)
        var copied = 0L
        var lastEmitMs = 0L
        val buf = ByteArray(256 * 1024)
        BufferedInputStream(srcFile.inputStream(), 256 * 1024).use { input ->
            BufferedOutputStream(outputStream, 256 * 1024).use { out ->
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buf)
                    if (n == -1) break
                    out.write(buf, 0, n)
                    copied += n
                    val now = System.currentTimeMillis()
                    if (now - lastEmitMs >= 150L) {
                        lastEmitMs = now
                        val ratio = (copied.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
                        onProgress(
                            Mp4ExportProgress(
                                message = "正在写入目标文件 (${(ratio * 100).toInt()}%)...",
                                fraction = baseFraction + (endFraction - baseFraction) * ratio
                            )
                        )
                    }
                }
                out.flush()
            }
        }
    }

    private suspend fun copyFileWithProgress(
        src: File,
        dst: File,
        onRatio: (Float) -> Unit
    ) {
        val total = src.length().coerceAtLeast(1L)
        var copied = 0L
        var lastEmit = 0L
        val buf = ByteArray(256 * 1024)
        BufferedInputStream(src.inputStream(), 256 * 1024).use { input ->
            BufferedOutputStream(dst.outputStream(), 256 * 1024).use { out ->
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buf)
                    if (n == -1) break
                    out.write(buf, 0, n)
                    copied += n
                    val now = System.currentTimeMillis()
                    if (now - lastEmit >= 150L) {
                        lastEmit = now
                        onRatio((copied.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f))
                    }
                }
                out.flush()
            }
        }
    }

    private fun readSampleGrowing(
        extractor: MediaExtractor,
        currentBuf: ByteBuffer,
        maxCap: Int
    ): Pair<ByteBuffer, Int> {
        var buf = currentBuf
        while (true) {
            try {
                buf.clear()
                val sz = extractor.readSampleData(buf, 0)
                return buf to sz
            } catch (e: IllegalArgumentException) {
                val nextCap = (buf.capacity() * 2).coerceAtMost(maxCap)
                if (nextCap <= buf.capacity()) throw e
                buf = ByteBuffer.allocate(nextCap)
            }
        }
    }

    private fun findTrackByPrefix(extractor: MediaExtractor, prefix: String): Int? {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(prefix)) return i
        }
        return null
    }

    private fun MediaFormat.intOrDefault(key: String, default: Int): Int {
        return if (containsKey(key)) runCatching { getInteger(key) }.getOrDefault(default) else default
    }

    private fun MediaFormat.longOrDefault(key: String, default: Long): Long {
        return if (containsKey(key)) runCatching { getLong(key) }.getOrDefault(default) else default
    }
}
