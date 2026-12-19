package com.bilicache.app.data.cache

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.bilicache.app.data.db.BiliDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * Exports the cached primary page as a share-friendly MP4.
 *
 * DASH caches contain separate fragmented MP4 video/audio files. Media3 Transformer combines them
 * and requests AVC/H.264 video plus AAC audio for maximum compatibility with common players and
 * messaging apps. When the cached streams already use those codecs, Transformer can remux instead
 * of needlessly re-encoding them.
 */
@OptIn(UnstableApi::class)
class MediaExportManager(
    private val context: Context,
    private val db: BiliDatabase
) {
    private data class ExportSource(
        val videoFile: File,
        val audioFile: File?
    )

    /** Exports the primary cached page for [bvid] into the user-selected SAF [outputUri]. */
    suspend fun exportVideoToUri(
        bvid: String,
        outputUri: Uri,
        onProgress: (BackupProgress) -> Unit = {}
    ): Long = withContext(Dispatchers.Main.immediate) {
        onProgress(BackupProgress("正在准备兼容 MP4 导出...", 0.02f))
        val source = withContext(Dispatchers.IO) { resolveSource(bvid) }
        val tempDir = File(context.cacheDir, "mp4_exports").apply { mkdirs() }
        val tempFile = File.createTempFile("bilicache_${bvid}_", ".mp4", tempDir)

        try {
            val composition = buildComposition(source)
            val transformer = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .build()
            val exportFailure = CompletableDeferred<ExportException?>()
            val listener = object : Transformer.Listener {
                override fun onCompleted(
                    composition: Composition,
                    exportResult: androidx.media3.transformer.ExportResult
                ) {
                    exportFailure.complete(null)
                }

                override fun onError(
                    composition: Composition,
                    exportResult: androidx.media3.transformer.ExportResult,
                    exportException: ExportException
                ) {
                    exportFailure.complete(exportException)
                }
            }
            transformer.addListener(listener)

            try {
                transformer.start(composition, tempFile.absolutePath)
                val progressHolder = ProgressHolder()
                while (coroutineContext.isActive && !exportFailure.isCompleted) {
                    when (transformer.getProgress(progressHolder)) {
                        Transformer.PROGRESS_STATE_AVAILABLE -> {
                            val fraction = 0.05f + progressHolder.progress / 100f * 0.85f
                            onProgress(BackupProgress("正在编码 H.264 / AAC (${progressHolder.progress}%)...", fraction))
                        }
                        Transformer.PROGRESS_STATE_WAITING_FOR_AVAILABILITY -> {
                            onProgress(BackupProgress("正在分析本地视频流...", 0.05f))
                        }
                    }
                    delay(350L)
                }
                if (!coroutineContext.isActive) {
                    transformer.cancel()
                    throw CancellationException("MP4 导出已取消")
                }
                exportFailure.await()?.let { error ->
                    throw IllegalStateException(
                        "MP4 导出失败：${error.message ?: "设备不支持 H.264/AAC 编码"}",
                        error
                    )
                }
            } catch (ce: CancellationException) {
                transformer.cancel()
                throw ce
            } finally {
                transformer.removeListener(listener)
            }

            if (!tempFile.exists() || tempFile.length() <= 0L) {
                throw IllegalStateException("MP4 导出失败：没有生成有效文件")
            }
            onProgress(BackupProgress("正在写入分享文件...", 0.96f))
            val outputBytes = withContext(Dispatchers.IO) {
                val output = context.contentResolver.openOutputStream(outputUri, "w")
                    ?: throw IllegalStateException("无法打开目标文件写入流")
                output.use { stream ->
                    tempFile.inputStream().use { input -> input.copyTo(stream) }
                }
                tempFile.length()
            }
            onProgress(BackupProgress("MP4 导出完成", 1f))
            outputBytes
        } finally {
            tempFile.delete()
        }
    }

    private suspend fun resolveSource(bvid: String): ExportSource {
        val video = db.videoDao().getVideo(bvid)
            ?: throw IllegalStateException("找不到该视频的离线缓存记录")
        val pages = db.videoDao().getPages(bvid)
        val primaryPage = pages.firstOrNull { it.videoFilePath == video.videoFilePath }
            ?: pages.firstOrNull { it.videoFilePath.isNotBlank() }

        val videoPath = listOf(
            video.videoFilePath,
            primaryPage?.videoFilePath.orEmpty()
        ).firstOrNull { it.isNotBlank() && File(it).exists() && File(it).length() > 0L }
            ?: throw IllegalStateException("找不到可导出的本地视频文件")
        val audioPath = listOf(
            video.audioFilePath,
            primaryPage?.audioFilePath.orEmpty()
        ).firstOrNull { it.isNotBlank() && File(it).exists() && File(it).length() > 0L }

        return ExportSource(
            videoFile = File(videoPath),
            audioFile = audioPath?.let(::File)
        )
    }

    private fun buildComposition(source: ExportSource): Composition {
        val videoMediaItem = MediaItem.Builder()
            .setUri(Uri.fromFile(source.videoFile))
            .setMimeType(MimeTypes.VIDEO_MP4)
            .build()

        if (source.audioFile == null) {
            val item = EditedMediaItem.Builder(videoMediaItem).build()
            return Composition.Builder(
                EditedMediaItemSequence.Builder(item).build()
            ).build()
        }

        val videoOnlyItem = EditedMediaItem.Builder(videoMediaItem)
            .setRemoveAudio(true)
            .build()
        val audioMediaItem = MediaItem.Builder()
            .setUri(Uri.fromFile(source.audioFile))
            .setMimeType(MimeTypes.AUDIO_MP4)
            .build()
        val audioOnlyItem = EditedMediaItem.Builder(audioMediaItem)
            .setRemoveVideo(true)
            .build()

        return Composition.Builder(
            EditedMediaItemSequence.Builder(videoOnlyItem).build(),
            EditedMediaItemSequence.Builder(audioOnlyItem).build()
        ).build()
    }
}