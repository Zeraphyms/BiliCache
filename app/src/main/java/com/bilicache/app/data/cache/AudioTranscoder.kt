package com.bilicache.app.data.cache

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import com.bilicache.app.data.model.AudioOutputFormat
import de.sciss.jump3r.mp3.BitStream
import de.sciss.jump3r.mp3.GainAnalysis
import de.sciss.jump3r.mp3.ID3Tag
import de.sciss.jump3r.mp3.Lame
import de.sciss.jump3r.mp3.LameGlobalFlags
import de.sciss.jump3r.mp3.MPEGMode
import de.sciss.jump3r.mp3.Parse
import de.sciss.jump3r.mp3.Presets
import de.sciss.jump3r.mp3.Quantize
import de.sciss.jump3r.mp3.QuantizePVT
import de.sciss.jump3r.mp3.Reservoir
import de.sciss.jump3r.mp3.Takehiro
import de.sciss.jump3r.mp3.VBRTag
import de.sciss.jump3r.mp3.VbrMode
import de.sciss.jump3r.mp3.Version
import de.sciss.jump3r.mpg.Common
import de.sciss.jump3r.mpg.Interface
import de.sciss.jump3r.mpg.MPGLib
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext

/**
 * Pure JVM-testable helpers for audio-only caching, container metadata headers,
 * filename construction, and pure-Java MP3 encoding via jump3r (LAME).
 */
object AudioFormatPlanner {

    fun resolveCacheFileName(format: AudioOutputFormat): String {
        return when (format) {
            AudioOutputFormat.ORIGINAL -> "audio.m4s"
            AudioOutputFormat.M4A -> "audio.m4a"
            AudioOutputFormat.MP3 -> "audio.mp3"
            AudioOutputFormat.FLAC -> "audio.flac"
            AudioOutputFormat.WAV -> "audio.wav"
        }
    }

    fun resolveQualityDesc(format: AudioOutputFormat): String {
        return "仅音频 · ${format.shortLabel}"
    }

    fun buildExportFileName(
        title: String,
        bvid: String,
        page: Int? = null,
        partTitle: String? = null,
        audioFilePath: String,
        fallbackExt: String = "m4a"
    ): String {
        val safeTitle = BackupArchiveManager.sanitizeFilename(title)
        val suffix = if (page != null && page > 0) {
            val safePart = partTitle?.takeIf { it.isNotBlank() && it != title }?.let {
                "_" + BackupArchiveManager.sanitizeFilename(it).take(18)
            }.orEmpty()
            "_P${page}$safePart"
        } else ""
        val base = if (safeTitle == "video") "${bvid}$suffix" else "${safeTitle}$suffix"
        val rawExt = audioFilePath.substringAfterLast('.', "").lowercase()
        val ext = when (rawExt) {
            "mp3", "flac", "wav", "m4a", "aac", "ogg", "opus" -> rawExt
            "m4s" -> fallbackExt.ifBlank { "m4a" }
            else -> fallbackExt.ifBlank { "m4a" }
        }
        return "$base.$ext"
    }

    fun resolveMimeTypeByFileName(fileName: String): String {
        return when (fileName.substringAfterLast('.', "").lowercase()) {
            "mp3" -> "audio/mpeg"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            "ogg", "opus" -> "audio/ogg"
            "aac" -> "audio/aac"
            else -> "audio/mp4"
        }
    }

    /**
     * Builds a standard 44-byte little-endian RIFF/WAVE PCM header.
     */
    fun buildWavHeader(
        dataSize: Long,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int = 16
    ): ByteArray {
        val clampedData = dataSize.coerceIn(0L, 0xFFFFFFFFL - 36L)
        val riffSize = clampedData + 36L
        val byteRate = sampleRate.toLong() * channels * (bitsPerSample / 8)
        val blockAlign = channels * (bitsPerSample / 8)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put('R'.code.toByte())
        header.put('I'.code.toByte())
        header.put('F'.code.toByte())
        header.put('F'.code.toByte())
        header.putInt(riffSize.toInt())
        header.put('W'.code.toByte())
        header.put('A'.code.toByte())
        header.put('V'.code.toByte())
        header.put('E'.code.toByte())
        header.put('f'.code.toByte())
        header.put('m'.code.toByte())
        header.put('t'.code.toByte())
        header.put(' '.code.toByte())
        header.putInt(16) // PCM fmt chunk size
        header.putShort(1) // PCM format tag
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(byteRate.toInt())
        header.putShort(blockAlign.toShort())
        header.putShort(bitsPerSample.toShort())
        header.put('d'.code.toByte())
        header.put('a'.code.toByte())
        header.put('t'.code.toByte())
        header.put('a'.code.toByte())
        header.putInt(clampedData.toInt())
        return header.array()
    }

    /**
     * Patches the 36-bit `total_samples` field inside a raw FLAC STREAMINFO metadata block
     * (`fLaC` [0..3], block header [4..7], STREAMINFO payload [8..41]).
     * Leaves the top 4 bits of byte 18 (lower bits of bits-per-sample) untouched.
     */
    fun patchFlacStreamInfoTotalSamples(file: File, totalSamples: Long): Boolean {
        if (totalSamples <= 0L || !file.exists() || file.length() < 42L) return false
        RandomAccessFile(file, "rw").use { raf ->
            val head = ByteArray(23)
            raf.seek(0L)
            if (raf.read(head) < 23) return false
            val isFlac = head[0] == 'f'.code.toByte() &&
                head[1] == 'L'.code.toByte() &&
                head[2] == 'a'.code.toByte() &&
                head[3] == 'C'.code.toByte()
            val blockType = head[4].toInt() and 0x7F
            val blockLen = ((head[5].toInt() and 0xFF) shl 16) or
                ((head[6].toInt() and 0xFF) shl 8) or
                (head[7].toInt() and 0xFF)
            if (!isFlac || blockType != 0 || blockLen < 34) return false

            val clamped = totalSamples.coerceAtMost(0xFFFFFFFFFL)
            val b18 = ((head[18].toInt() and 0xF0) or ((clamped ushr 32).toInt() and 0x0F)).toByte()
            val b19 = ((clamped ushr 24) and 0xFFL).toByte()
            val b20 = ((clamped ushr 16) and 0xFFL).toByte()
            val b21 = ((clamped ushr 8) and 0xFFL).toByte()
            val b22 = (clamped and 0xFFL).toByte()
            raf.seek(18L)
            raf.write(byteArrayOf(b18, b19, b20, b21, b22))
            return true
        }
    }

    /**
     * Converts interleaved PCM16 (little-endian) or PCM-float (little-endian) bytes
     * into 16-bit signed LE PCM bytes suitable for WAV/FLAC/MP3 pipelines.
     */
    fun floatLeToPcm16Le(input: ByteArray, length: Int, outBuf: ByteArray): Int {
        val sampleCount = length / 4
        val inBuf = ByteBuffer.wrap(input, 0, sampleCount * 4).order(ByteOrder.LITTLE_ENDIAN)
        var outIdx = 0
        for (i in 0 until sampleCount) {
            val f = inBuf.float.coerceIn(-1f, 1f)
            val s = (f * 32767f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            outBuf[outIdx++] = (s and 0xFF).toByte()
            outBuf[outIdx++] = ((s ushr 8) and 0xFF).toByte()
        }
        return outIdx
    }

    /**
     * Pure-Java LAME MP3 stream encoder wrapping jump3r's low-level `mp3.Lame` API directly
     * (zero dependency on desktop `javax.sound.sampled.*`).
     */
    class Jump3rMp3Session(
        sampleRate: Int,
        inputChannels: Int,
        bitrateKbps: Int = 192,
        quality: Int = 5
    ) : AutoCloseable {
        private val outChannels = if (inputChannels <= 1) 1 else 2
        private val inChannels = inputChannels.coerceAtLeast(1)
        private val lame = Lame()
        private val gfp: LameGlobalFlags
        private var leftBuf = IntArray(4096)
        private var rightBuf = IntArray(4096)
        private var mp3Buf = ByteArray(16384)

        init {
            val ga = GainAnalysis()
            val bs = BitStream()
            val p = Presets()
            val qupvt = QuantizePVT()
            val qu = Quantize()
            val vbr = VBRTag()
            val ver = Version()
            val id3 = ID3Tag()
            val rv = Reservoir()
            val tak = Takehiro()
            val parse = Parse()
            val mpg = MPGLib()
            val intf = Interface()
            val common = Common()

            lame.setModules(ga, bs, p, qupvt, qu, vbr, ver, id3, mpg)
            bs.setModules(ga, mpg, ver, vbr)
            id3.setModules(bs, ver)
            p.setModules(lame)
            qu.setModules(bs, rv, qupvt, tak)
            qupvt.setModules(tak, rv, lame.enc.psy)
            rv.setModules(bs)
            tak.setModules(qupvt)
            vbr.setModules(lame, bs, ver)
            parse.setModules(ver, id3, p)
            mpg.setModules(intf, common)
            intf.setModules(vbr, common)

            gfp = lame.lame_init()
            gfp.num_channels = outChannels
            gfp.in_samplerate = sampleRate
            gfp.out_samplerate = sampleRate
            gfp.mode = if (outChannels == 1) MPEGMode.MONO else MPEGMode.JOINT_STEREO
            gfp.VBR = VbrMode.vbr_off
            gfp.brate = bitrateKbps
            gfp.quality = quality
            gfp.bWriteVbrTag = false
            gfp.write_id3tag_automatic = false
            id3.id3tag_init(gfp)
            val initCode = lame.lame_init_params(gfp)
            if (initCode < 0) {
                lame.lame_close(gfp)
                throw IOException("初始化 MP3 编码器失败 (code=$initCode, sr=$sampleRate, ch=$inChannels)")
            }
        }

        fun encodePcm16Le(pcm: ByteArray, length: Int, out: OutputStream) {
            val bytesPerFrame = inChannels * 2
            val frameCount = length / bytesPerFrame
            if (frameCount <= 0) return

            if (leftBuf.size < frameCount) leftBuf = IntArray(frameCount)
            if (rightBuf.size < frameCount) rightBuf = IntArray(frameCount)
            val neededMp3 = (frameCount * 1.25).toInt() + 7200
            if (mp3Buf.size < neededMp3) mp3Buf = ByteArray(neededMp3)

            var idx = 0
            for (i in 0 until frameCount) {
                val lLow = pcm[idx].toInt() and 0xFF
                val lHigh = pcm[idx + 1].toInt()
                val lSample = (lHigh shl 8) or lLow
                leftBuf[i] = lSample shl 16
                if (outChannels == 1) {
                    rightBuf[i] = leftBuf[i]
                } else {
                    val rLow = pcm[idx + 2].toInt() and 0xFF
                    val rHigh = pcm[idx + 3].toInt()
                    val rSample = (rHigh shl 8) or rLow
                    rightBuf[i] = rSample shl 16
                }
                idx += bytesPerFrame
            }

            val encoded = lame.lame_encode_buffer_int(
                gfp,
                leftBuf,
                if (outChannels == 1) leftBuf else rightBuf,
                frameCount,
                mp3Buf,
                0,
                mp3Buf.size
            )
            if (encoded < 0) {
                throw IOException("MP3 编码失败 (code=$encoded)")
            }
            if (encoded > 0) {
                out.write(mp3Buf, 0, encoded)
            }
        }

        fun flush(out: OutputStream) {
            val flushed = lame.lame_encode_flush(gfp, mp3Buf, 0, mp3Buf.size)
            if (flushed > 0) {
                out.write(mp3Buf, 0, flushed)
            }
        }

        override fun close() {
            lame.lame_close(gfp)
        }
    }
}

/**
 * Extracts and converts audio tracks on Android using MediaExtractor + MediaCodec + pure-Java LAME.
 * - ORIGINAL: kept untouched (zero re-encoding)
 * - M4A: lossless fast remux when source is AAC; AAC-LC re-encode fallback otherwise
 * - MP3: pure-Java LAME (192 kbps CBR, no NDK / 16KB page-size safe)
 * - FLAC: Android system MediaCodec FLAC encoder (API 26+) with STREAMINFO total_samples patch
 * - WAV: lossless 16-bit LE RIFF/WAVE
 */
class AudioTranscoder {

    fun probeAudioMime(file: File): String? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            val track = findAudioTrack(extractor) ?: return null
            extractor.getTrackFormat(track).getString(MediaFormat.KEY_MIME)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { extractor.release() }
        }
    }

    suspend fun convertAudio(
        sourceFile: File,
        format: AudioOutputFormat,
        targetFile: File,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): File = withContext(Dispatchers.IO) {
        if (!sourceFile.exists() || sourceFile.length() == 0L) {
            throw IOException("本地音频文件不存在或为空")
        }
        if (format == AudioOutputFormat.ORIGINAL) {
            if (sourceFile.absolutePath == targetFile.absolutePath) return@withContext targetFile
            copyAtomically(sourceFile, targetFile)
            return@withContext targetFile
        }

        val tempOut = File(targetFile.parentFile ?: sourceFile.parentFile, "converting_${targetFile.name}")
        tempOut.delete()
        try {
            when (format) {
                AudioOutputFormat.M4A -> {
                    val mime = probeAudioMime(sourceFile)?.lowercase().orEmpty()
                    if (mime == MediaFormat.MIMETYPE_AUDIO_AAC) {
                        remuxAudioToM4a(sourceFile, tempOut, onProgress)
                    } else {
                        transcodeViaPcmToAacM4a(sourceFile, tempOut, onProgress)
                    }
                }
                AudioOutputFormat.MP3 -> transcodeViaPcmToMp3(sourceFile, tempOut, onProgress)
                AudioOutputFormat.FLAC -> transcodeViaPcmToFlac(sourceFile, tempOut, onProgress)
                AudioOutputFormat.WAV -> transcodeViaPcmToWav(sourceFile, tempOut, onProgress)
                AudioOutputFormat.ORIGINAL -> Unit
            }

            if (!tempOut.exists() || tempOut.length() == 0L) {
                throw IOException("音频转换输出为空")
            }
            if (targetFile.exists() && targetFile.absolutePath != tempOut.absolutePath) {
                targetFile.delete()
            }
            if (!tempOut.renameTo(targetFile)) {
                tempOut.copyTo(targetFile, overwrite = true)
                tempOut.delete()
            }
            targetFile
        } catch (ce: CancellationException) {
            tempOut.delete()
            throw ce
        } catch (t: Throwable) {
            tempOut.delete()
            throw t
        }
    }

    /**
     * Extracts audio track losslessly from a single muxed MP4 fallback stream (durl).
     */
    suspend fun extractAudioLosslesslyToM4a(
        sourceVideoFile: File,
        targetFile: File,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): File = withContext(Dispatchers.IO) {
        val tempOut = File(targetFile.parentFile ?: sourceVideoFile.parentFile, "extract_${targetFile.name}")
        tempOut.delete()
        try {
            val mime = probeAudioMime(sourceVideoFile)?.lowercase().orEmpty()
            if (mime == MediaFormat.MIMETYPE_AUDIO_AAC) {
                remuxAudioToM4a(sourceVideoFile, tempOut, onProgress)
            } else {
                transcodeViaPcmToAacM4a(sourceVideoFile, tempOut, onProgress)
            }
            if (targetFile.exists()) targetFile.delete()
            if (!tempOut.renameTo(targetFile)) {
                tempOut.copyTo(targetFile, overwrite = true)
                tempOut.delete()
            }
            targetFile
        } catch (t: Throwable) {
            tempOut.delete()
            throw t
        }
    }

    private suspend fun remuxAudioToM4a(
        sourceFile: File,
        tempOut: File,
        onProgress: (Float, String) -> Unit
    ) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var started = false
        try {
            onProgress(0.05f, "正在无损封装 M4A...")
            extractor.setDataSource(sourceFile.absolutePath)
            val trackIdx = findAudioTrack(extractor)
                ?: throw IOException("未在文件中找到音频轨道")
            extractor.selectTrack(trackIdx)
            val format = extractor.getTrackFormat(trackIdx)
            val totalDurUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                runCatching { format.getLong(MediaFormat.KEY_DURATION) }.getOrDefault(0L)
            } else 0L

            muxer = MediaMuxer(tempOut.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxTrack = muxer.addTrack(format)
            muxer.start()
            started = true

            val initialBuf = maxOf(
                if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    runCatching { format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }.getOrDefault(0)
                } else 0,
                256 * 1024
            ).coerceAtMost(2 * 1024 * 1024)
            var buf = ByteBuffer.allocate(initialBuf)
            val info = MediaCodec.BufferInfo()
            val firstPts = extractor.sampleTime
            val hasInitialSample = extractor.sampleSize >= 0 || firstPts >= 0L
            val shiftUs = Mp4ExportPlanner.computePtsShiftUs(null, if (hasInitialSample) firstPts else null)
            var lastPts = -1L
            var lastEmit = 0L
            var count = 0

            while (true) {
                if ((count++ and 0x3F) == 0) coroutineContext.ensureActive()
                val rawPts = extractor.sampleTime
                var sz: Int
                while (true) {
                    try {
                        buf.clear()
                        sz = extractor.readSampleData(buf, 0)
                        break
                    } catch (e: IllegalArgumentException) {
                        val nextCap = (buf.capacity() * 2).coerceAtMost(2 * 1024 * 1024)
                        if (nextCap <= buf.capacity()) throw e
                        buf = ByteBuffer.allocate(nextCap)
                    }
                }
                if (sz < 0) break
                val adjPts = Mp4ExportPlanner.normalizeAudioPtsUs(rawPts, shiftUs, lastPts)
                lastPts = adjPts
                info.offset = 0
                info.size = sz
                info.presentationTimeUs = adjPts
                info.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else 0
                muxer.writeSampleData(muxTrack, buf, info)

                val now = System.currentTimeMillis()
                if (now - lastEmit >= 150L) {
                    lastEmit = now
                    val frac = Mp4ExportPlanner.computeMuxFraction(rawPts.coerceAtLeast(0L), totalDurUs)
                    onProgress(frac, "正在无损封装 M4A (${(frac * 100).toInt()}%)...")
                }
                if (!extractor.advance()) break
            }
            muxer.stop()
            started = false
            muxer.release()
            muxer = null
            onProgress(1f, "M4A 封装完成")
        } finally {
            runCatching { extractor.release() }
            if (muxer != null) {
                if (started) runCatching { muxer.stop() }
                runCatching { muxer.release() }
            }
        }
    }

    private suspend fun transcodeViaPcmToWav(
        sourceFile: File,
        tempOut: File,
        onProgress: (Float, String) -> Unit
    ) {
        var totalDataBytes = 0L
        var sampleRate = 44100
        var channels = 2
        BufferedOutputStream(FileOutputStream(tempOut), 128 * 1024).use { out ->
            out.write(AudioFormatPlanner.buildWavHeader(0L, sampleRate, channels, 16))
            decodeAudioToPcm16(
                sourceFile = sourceFile,
                label = "正在转换为 WAV",
                onFormatReady = { sr, ch ->
                    sampleRate = sr
                    channels = ch
                },
                onPcmChunk = { pcm, len ->
                    out.write(pcm, 0, len)
                    totalDataBytes += len
                },
                onProgress = onProgress
            )
            out.flush()
        }
        if (totalDataBytes <= 0L) {
            throw IOException("未解码出有效音频数据，无法生成 WAV")
        }
        RandomAccessFile(tempOut, "rw").use { raf ->
            raf.seek(0L)
            raf.write(AudioFormatPlanner.buildWavHeader(totalDataBytes, sampleRate, channels, 16))
        }
        onProgress(1f, "WAV 转换完成")
    }

    private suspend fun transcodeViaPcmToMp3(
        sourceFile: File,
        tempOut: File,
        onProgress: (Float, String) -> Unit
    ) {
        var mp3Session: AudioFormatPlanner.Jump3rMp3Session? = null
        try {
            BufferedOutputStream(FileOutputStream(tempOut), 128 * 1024).use { out ->
                decodeAudioToPcm16(
                    sourceFile = sourceFile,
                    label = "正在转换为 MP3",
                    onFormatReady = { sr, ch ->
                        mp3Session = AudioFormatPlanner.Jump3rMp3Session(
                            sampleRate = sr,
                            inputChannels = ch,
                            bitrateKbps = 192,
                            quality = 5
                        )
                    },
                    onPcmChunk = { pcm, len ->
                        mp3Session?.encodePcm16Le(pcm, len, out)
                    },
                    onProgress = onProgress
                )
                mp3Session?.flush(out)
                out.flush()
            }
            onProgress(1f, "MP3 转换完成")
        } finally {
            runCatching { mp3Session?.close() }
        }
    }

    private suspend fun transcodeViaPcmToFlac(
        sourceFile: File,
        tempOut: File,
        onProgress: (Float, String) -> Unit
    ) {
        var encoder: MediaCodec? = null
        var wroteHeader = false
        var totalFrames = 0L
        var channels = 2
        var sampleRate = 44100
        val outInfo = MediaCodec.BufferInfo()

        fun drainEncoder(enc: MediaCodec, out: OutputStream, eos: Boolean) {
            var emptyTries = 0
            while (true) {
                val outIdx = enc.dequeueOutputBuffer(outInfo, if (eos) 10_000L else 0L)
                when {
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!eos || ++emptyTries > 500) break
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        emptyTries = 0
                        if (!wroteHeader) {
                            val csd = enc.outputFormat.getByteBuffer("csd-0")
                            if (csd != null && csd.remaining() > 0) {
                                val bytes = ByteArray(csd.remaining())
                                csd.get(bytes)
                                out.write(bytes)
                                wroteHeader = true
                            }
                        }
                    }
                    outIdx >= 0 -> {
                        emptyTries = 0
                        val buf = enc.getOutputBuffer(outIdx)
                        if (buf != null && outInfo.size > 0) {
                            buf.position(outInfo.offset)
                            buf.limit(outInfo.offset + outInfo.size)
                            val chunk = ByteArray(outInfo.size)
                            buf.get(chunk)
                            val isConfig = (outInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                            if (isConfig) {
                                if (!wroteHeader) {
                                    out.write(chunk)
                                    wroteHeader = true
                                }
                            } else {
                                out.write(chunk)
                            }
                        }
                        val reachedEos = (outInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        enc.releaseOutputBuffer(outIdx, false)
                        if (reachedEos) break
                    }
                }
            }
        }

        try {
            BufferedOutputStream(FileOutputStream(tempOut), 128 * 1024).use { out ->
                decodeAudioToPcm16(
                    sourceFile = sourceFile,
                    label = "正在转换为 FLAC",
                    onFormatReady = { sr, ch ->
                        sampleRate = sr
                        channels = ch
                        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_FLAC, sr, ch).apply {
                            setInteger(MediaFormat.KEY_FLAC_COMPRESSION_LEVEL, 5)
                        }
                        val enc = try {
                            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_FLAC)
                        } catch (e: Exception) {
                            throw IOException("当前设备不支持系统 FLAC 编码，建议改选 MP3 / M4A / WAV", e)
                        }
                        try {
                            enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                            enc.start()
                        } catch (e: Exception) {
                            runCatching { enc.release() }
                            throw IOException("初始化系统 FLAC 编码器失败，建议改选 MP3 / M4A / WAV", e)
                        }
                        encoder = enc
                    },
                    onPcmChunk = { pcm, len ->
                        val enc = encoder ?: return@decodeAudioToPcm16
                        var offset = 0
                        while (offset < len) {
                            val inIdx = enc.dequeueInputBuffer(10_000L)
                            if (inIdx >= 0) {
                                val inBuf = enc.getInputBuffer(inIdx) ?: continue
                                inBuf.clear()
                                val toCopy = minOf(inBuf.remaining(), len - offset)
                                inBuf.put(pcm, offset, toCopy)
                                val framesHere = toCopy / (channels * 2)
                                val ptsUs = (totalFrames * 1_000_000L) / sampleRate.coerceAtLeast(1)
                                enc.queueInputBuffer(inIdx, 0, toCopy, ptsUs, 0)
                                totalFrames += framesHere
                                offset += toCopy
                            }
                            drainEncoder(enc, out, eos = false)
                        }
                    },
                    onProgress = onProgress
                )

                val enc = encoder ?: throw IOException("未检测到可编码的音频数据")
                var queuedEos = false
                while (!queuedEos) {
                    val inIdx = enc.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val ptsUs = (totalFrames * 1_000_000L) / sampleRate.coerceAtLeast(1)
                        enc.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        queuedEos = true
                    } else {
                        drainEncoder(enc, out, eos = false)
                    }
                }
                drainEncoder(enc, out, eos = true)
                out.flush()
            }
            if (!wroteHeader) {
                throw IOException("FLAC 编码器未输出有效文件头，建议改选 MP3 / M4A / WAV")
            }
            AudioFormatPlanner.patchFlacStreamInfoTotalSamples(tempOut, totalFrames)
            onProgress(1f, "FLAC 转换完成")
        } finally {
            encoder?.let {
                runCatching { it.stop() }
                runCatching { it.release() }
            }
        }
    }

    private suspend fun transcodeViaPcmToAacM4a(
        sourceFile: File,
        tempOut: File,
        onProgress: (Float, String) -> Unit
    ) {
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxTrack = -1
        var muxStarted = false
        var totalFrames = 0L
        var channels = 2
        var sampleRate = 44100
        var lastPtsUs = -1L
        val outInfo = MediaCodec.BufferInfo()

        fun drainEncoder(enc: MediaCodec, eos: Boolean) {
            var emptyTries = 0
            while (true) {
                val outIdx = enc.dequeueOutputBuffer(outInfo, if (eos) 10_000L else 0L)
                when {
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!eos || ++emptyTries > 500) break
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        emptyTries = 0
                        if (!muxStarted) {
                            val mx = MediaMuxer(tempOut.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                            muxTrack = mx.addTrack(enc.outputFormat)
                            mx.start()
                            muxer = mx
                            muxStarted = true
                        }
                    }
                    outIdx >= 0 -> {
                        emptyTries = 0
                        val buf = enc.getOutputBuffer(outIdx)
                        val isConfig = (outInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                        if (!isConfig && muxStarted && buf != null && outInfo.size > 0) {
                            buf.position(outInfo.offset)
                            buf.limit(outInfo.offset + outInfo.size)
                            val adjPts = Mp4ExportPlanner.normalizeAudioPtsUs(outInfo.presentationTimeUs, 0L, lastPtsUs)
                            lastPtsUs = adjPts
                            outInfo.presentationTimeUs = adjPts
                            muxer?.writeSampleData(muxTrack, buf, outInfo)
                        }
                        val reachedEos = (outInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        enc.releaseOutputBuffer(outIdx, false)
                        if (reachedEos) break
                    }
                }
            }
        }

        try {
            decodeAudioToPcm16(
                sourceFile = sourceFile,
                label = "正在转换为 M4A (AAC)",
                onFormatReady = { sr, ch ->
                    sampleRate = sr
                    channels = ch
                    val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sr, ch).apply {
                        setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                        setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
                        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
                    }
                    val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                    enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    enc.start()
                    encoder = enc
                },
                onPcmChunk = { pcm, len ->
                    val enc = encoder ?: return@decodeAudioToPcm16
                    var offset = 0
                    while (offset < len) {
                        val inIdx = enc.dequeueInputBuffer(10_000L)
                        if (inIdx >= 0) {
                            val inBuf = enc.getInputBuffer(inIdx) ?: continue
                            inBuf.clear()
                            val toCopy = minOf(inBuf.remaining(), len - offset)
                            inBuf.put(pcm, offset, toCopy)
                            val ptsUs = (totalFrames * 1_000_000L) / sampleRate.coerceAtLeast(1)
                            enc.queueInputBuffer(inIdx, 0, toCopy, ptsUs, 0)
                            totalFrames += toCopy / (channels * 2)
                            offset += toCopy
                        }
                        drainEncoder(enc, eos = false)
                    }
                },
                onProgress = onProgress
            )
            val enc = encoder ?: throw IOException("未检测到可编码的音频数据")
            var queuedEos = false
            while (!queuedEos) {
                val inIdx = enc.dequeueInputBuffer(10_000L)
                if (inIdx >= 0) {
                    val ptsUs = (totalFrames * 1_000_000L) / sampleRate.coerceAtLeast(1)
                    enc.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    queuedEos = true
                } else {
                    drainEncoder(enc, eos = false)
                }
            }
            drainEncoder(enc, eos = true)
            if (muxStarted) {
                muxer?.stop()
                muxStarted = false
            }
            onProgress(1f, "M4A 转换完成")
        } finally {
            encoder?.let {
                runCatching { it.stop() }
                runCatching { it.release() }
            }
            muxer?.let {
                if (muxStarted) runCatching { it.stop() }
                runCatching { it.release() }
            }
        }
    }

    private suspend fun decodeAudioToPcm16(
        sourceFile: File,
        label: String,
        onFormatReady: (sampleRate: Int, channels: Int) -> Unit,
        onPcmChunk: (pcm: ByteArray, length: Int) -> Unit,
        onProgress: (Float, String) -> Unit
    ) {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(sourceFile.absolutePath)
            val trackIdx = findAudioTrack(extractor)
                ?: throw IOException("未在本地文件中找到音频轨道")
            extractor.selectTrack(trackIdx)
            val inputFormat = extractor.getTrackFormat(trackIdx)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: throw IOException("无法识别源音频编码格式")
            val totalDurUs = if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
                runCatching { inputFormat.getLong(MediaFormat.KEY_DURATION) }.getOrDefault(0L)
            } else 0L
            inputFormat.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)

            val dec = MediaCodec.createDecoderByType(mime)
            dec.configure(inputFormat, null, null, 0)
            dec.start()
            decoder = dec

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var formatReady = false
            var isFloatPcm = false
            var rawBuf = ByteArray(16384)
            var pcm16Buf = ByteArray(16384)
            var lastEmit = 0L
            var iter = 0

            while (!outputDone) {
                if ((iter++ and 0x1F) == 0) coroutineContext.ensureActive()

                if (!inputDone) {
                    val inIdx = dec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = dec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            inBuf.clear()
                            val sz = extractor.readSampleData(inBuf, 0)
                            if (sz < 0) {
                                dec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                val pts = extractor.sampleTime.coerceAtLeast(0L)
                                dec.queueInputBuffer(inIdx, 0, sz, pts, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = dec.dequeueOutputBuffer(info, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = dec.outputFormat
                        val sr = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        val ch = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        isFloatPcm = outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            runCatching { outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING) }.getOrDefault(AudioFormat.ENCODING_PCM_16BIT) ==
                            AudioFormat.ENCODING_PCM_FLOAT
                        if (!formatReady) {
                            formatReady = true
                            onFormatReady(sr, ch)
                        }
                    }
                    outIdx >= 0 -> {
                        if (!formatReady) {
                            val outFmt = dec.outputFormat
                            val sr = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            val ch = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            isFloatPcm = outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                                runCatching { outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING) }.getOrDefault(AudioFormat.ENCODING_PCM_16BIT) ==
                                AudioFormat.ENCODING_PCM_FLOAT
                            formatReady = true
                            onFormatReady(sr, ch)
                        }
                        val outBuf = dec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            if (rawBuf.size < info.size) rawBuf = ByteArray(info.size)
                            outBuf.get(rawBuf, 0, info.size)
                            if (isFloatPcm) {
                                val needed = (info.size / 4) * 2
                                if (pcm16Buf.size < needed) pcm16Buf = ByteArray(needed)
                                val convertedLen = AudioFormatPlanner.floatLeToPcm16Le(rawBuf, info.size, pcm16Buf)
                                onPcmChunk(pcm16Buf, convertedLen)
                            } else {
                                onPcmChunk(rawBuf, info.size)
                            }
                        }
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 180L) {
                            lastEmit = now
                            val frac = Mp4ExportPlanner.computeMuxFraction(info.presentationTimeUs.coerceAtLeast(0L), totalDurUs)
                            onProgress(frac, "$label (${(frac * 100).toInt()}%)...")
                        }
                        dec.releaseOutputBuffer(outIdx, false)
                    }
                }
            }
        } finally {
            decoder?.let {
                runCatching { it.stop() }
                runCatching { it.release() }
            }
            runCatching { extractor.release() }
        }
    }

    private fun copyAtomically(src: File, dst: File) {
        if (dst.exists()) dst.delete()
        src.copyTo(dst, overwrite = true)
    }

    private fun findAudioTrack(extractor: MediaExtractor): Int? {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return i
        }
        return null
    }
}
