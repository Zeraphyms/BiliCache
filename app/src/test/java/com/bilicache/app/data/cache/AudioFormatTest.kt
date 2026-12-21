package com.bilicache.app.data.cache

import com.bilicache.app.data.model.AudioOutputFormat
import com.bilicache.app.data.model.CacheRequestOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

class AudioFormatTest {

    @Test
    fun `audioOnly disables comments even if cacheComments is true`() {
        assertFalse(
            CacheEngine.shouldCrawlComments(
                CacheRequestOptions(
                    bvid = "BV1xx411c7mD",
                    audioOnly = true,
                    cacheComments = true,
                    incrementalCommentsOnly = true
                )
            )
        )
        assertEquals(
            "音频缓存完成 · 原格式",
            CacheEngine.formatCacheDoneMessage(
                crawlCommentsEnabled = false,
                totalCachedComments = 0,
                commentWarn = null,
                audioOnly = true,
                audioOutputFormat = AudioOutputFormat.ORIGINAL
            )
        )
        assertEquals(
            "音频缓存完成 · MP3（已保留 12 条历史评论）",
            CacheEngine.formatCacheDoneMessage(
                crawlCommentsEnabled = false,
                totalCachedComments = 12,
                commentWarn = null,
                audioOnly = true,
                audioOutputFormat = AudioOutputFormat.MP3
            )
        )
    }

    @Test
    fun `export filenames preserve converted extension and resolve m4s fallback`() {
        assertEquals("audio.m4s", AudioFormatPlanner.resolveCacheFileName(AudioOutputFormat.ORIGINAL))
        assertEquals("audio.mp3", AudioFormatPlanner.resolveCacheFileName(AudioOutputFormat.MP3))
        assertEquals("audio.flac", AudioFormatPlanner.resolveCacheFileName(AudioOutputFormat.FLAC))
        assertEquals("audio.wav", AudioFormatPlanner.resolveCacheFileName(AudioOutputFormat.WAV))
        assertEquals(
            "测试视频.mp3",
            AudioFormatPlanner.buildExportFileName("测试视频", "BV1", audioFilePath = "/cache/audio.mp3")
        )
        assertEquals(
            "测试视频_P2_第二集.m4a",
            AudioFormatPlanner.buildExportFileName("测试视频", "BV1", page = 2, partTitle = "第二集", audioFilePath = "/cache/audio.m4s")
        )
        assertEquals(
            "测试视频.flac",
            AudioFormatPlanner.buildExportFileName("测试视频", "BV1", audioFilePath = "/cache/audio.m4s", fallbackExt = "flac")
        )
        assertEquals("audio/mpeg", AudioFormatPlanner.resolveMimeTypeByFileName("song.mp3"))
        assertEquals("audio/flac", AudioFormatPlanner.resolveMimeTypeByFileName("song.flac"))
        assertEquals("audio/wav", AudioFormatPlanner.resolveMimeTypeByFileName("song.wav"))
    }

    @Test
    fun `buildWavHeader writes valid RIFF WAVE PCM header`() {
        val dataSize = 44100L * 2 * 2
        val header = AudioFormatPlanner.buildWavHeader(dataSize, sampleRate = 44100, channels = 2, bitsPerSample = 16)
        assertEquals(44, header.size)
        assertEquals("RIFF", String(header, 0, 4))
        assertEquals("WAVE", String(header, 8, 4))
        assertEquals("fmt ", String(header, 12, 4))
        assertEquals("data", String(header, 36, 4))
        val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals((dataSize + 36L).toInt(), bb.getInt(4))
        assertEquals(1.toShort(), bb.getShort(20)) // PCM
        assertEquals(2.toShort(), bb.getShort(22)) // stereo
        assertEquals(44100, bb.getInt(24))
        assertEquals(44100 * 4, bb.getInt(28))
        assertEquals(4.toShort(), bb.getShort(32))
        assertEquals(16.toShort(), bb.getShort(34))
        assertEquals(dataSize.toInt(), bb.getInt(40))
    }

    @Test
    fun `patchFlacStreamInfoTotalSamples updates 36-bit count while preserving bits per sample`() {
        val tmp = File.createTempFile("flac_test_", ".flac")
        try {
            val bytes = ByteArray(42)
            bytes[0] = 'f'.code.toByte()
            bytes[1] = 'L'.code.toByte()
            bytes[2] = 'a'.code.toByte()
            bytes[3] = 'C'.code.toByte()
            bytes[4] = 0x80.toByte() // last metadata block, type 0 = STREAMINFO
            bytes[5] = 0
            bytes[6] = 0
            bytes[7] = 34 // length 34
            bytes[18] = 0xF0.toByte() // top 4 bits set (bps marker)
            tmp.writeBytes(bytes)

            val sampleCount = 0x1_2345_6789L
            assertTrue(AudioFormatPlanner.patchFlacStreamInfoTotalSamples(tmp, sampleCount))
            val patched = tmp.readBytes()
            assertEquals(0xF1.toByte(), patched[18])
            assertEquals(0x23.toByte(), patched[19])
            assertEquals(0x45.toByte(), patched[20])
            assertEquals(0x67.toByte(), patched[21])
            assertEquals(0x89.toByte(), patched[22])
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun `floatLeToPcm16Le clamps and converts accurately`() {
        val floats = floatArrayOf(0f, 1.0f, -1.0f, 1.5f)
        val raw = ByteArray(floats.size * 4)
        val inBb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        floats.forEach { inBb.putFloat(it) }
        val out = ByteArray(floats.size * 2)
        assertEquals(8, AudioFormatPlanner.floatLeToPcm16Le(raw, raw.size, out))
        val outBb = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0.toShort(), outBb.getShort(0))
        assertEquals(32767.toShort(), outBb.getShort(2))
        assertEquals((-32767).toShort(), outBb.getShort(4))
        assertEquals(32767.toShort(), outBb.getShort(6))
    }

    @Test
    fun `Jump3rMp3Session encodes stereo PCM16 sine wave into valid MP3 frames`() {
        val sampleRate = 44100
        val frames = sampleRate / 2 // 0.5 seconds
        val pcm = ByteArray(frames * 4)
        val bb = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            val s = (sin(2.0 * PI * 440.0 * i / sampleRate) * 16000.0).toInt().toShort()
            bb.putShort(s)
            bb.putShort(s)
        }
        val out = ByteArrayOutputStream()
        AudioFormatPlanner.Jump3rMp3Session(
            sampleRate = sampleRate,
            inputChannels = 2,
            bitrateKbps = 192,
            quality = 5
        ).use { session ->
            session.encodePcm16Le(pcm, pcm.size, out)
            session.flush(out)
        }
        val mp3 = out.toByteArray()
        assertTrue("Expected non-trivial MP3 output, got ${mp3.size} bytes", mp3.size > 8000)
        // MPEG-1 Layer III frame syncword: 0xFF followed by 0xE0+ mask (typically 0xFB)
        assertEquals(0xFF, mp3[0].toInt() and 0xFF)
        assertTrue((mp3[1].toInt() and 0xE0) == 0xE0)
    }

    @Test
    fun `Jump3rMp3Session encodes 48kHz stereo and 44_1kHz mono across multiple chunks`() {
        fun encodeTone(sampleRate: Int, channels: Int): ByteArray {
            val totalFrames = sampleRate / 2
            val chunkFrames = 2048
            val out = ByteArrayOutputStream()
            AudioFormatPlanner.Jump3rMp3Session(
                sampleRate = sampleRate,
                inputChannels = channels,
                bitrateKbps = 192,
                quality = 5
            ).use { session ->
                var done = 0
                while (done < totalFrames) {
                    val count = minOf(chunkFrames, totalFrames - done)
                    val pcm = ByteArray(count * channels * 2)
                    val bb = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
                    for (i in 0 until count) {
                        val s = (sin(2.0 * PI * 440.0 * (done + i) / sampleRate) * 14000.0).toInt().toShort()
                        repeat(channels) { bb.putShort(s) }
                    }
                    session.encodePcm16Le(pcm, pcm.size, out)
                    done += count
                }
                session.flush(out)
            }
            return out.toByteArray()
        }

        val mp348Stereo = encodeTone(48000, 2)
        assertTrue("48kHz stereo MP3 too small: ${mp348Stereo.size}", mp348Stereo.size > 8000)
        assertEquals(0xFF, mp348Stereo[0].toInt() and 0xFF)
        assertTrue((mp348Stereo[1].toInt() and 0xE0) == 0xE0)

        val mp344Mono = encodeTone(44100, 1)
        assertTrue("44.1kHz mono MP3 too small: ${mp344Mono.size}", mp344Mono.size > 8000)
        assertEquals(0xFF, mp344Mono[0].toInt() and 0xFF)
        assertTrue((mp344Mono[1].toInt() and 0xE0) == 0xE0)
    }
}
