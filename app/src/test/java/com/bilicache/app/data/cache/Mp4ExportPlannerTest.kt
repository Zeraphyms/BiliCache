package com.bilicache.app.data.cache

import com.bilicache.app.data.db.CachedPageEntity
import com.bilicache.app.data.db.CachedVideoEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class Mp4ExportPlannerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `buildExportFileName sanitizes invalid chars and appends multi-P suffix`() {
        assertEquals(
            "测试_视频_1080P_.mp4",
            Mp4ExportPlanner.buildExportFileName("测试:视频/1080P?", "BV1xx411c7mD")
        )
        assertEquals(
            "合集标题_P2_第二集.mp4",
            Mp4ExportPlanner.buildExportFileName("合集标题", "BV1xx411c7mD", page = 2, partTitle = "第二集")
        )
        assertEquals(
            "BV1xx411c7mD.mp4",
            Mp4ExportPlanner.buildExportFileName("   ", "BV1xx411c7mD")
        )
    }

    @Test
    fun `resolveAvailableSources picks ready cached pages and falls back to primary video paths`() {
        val dir = tempFolder.newFolder("bvid")
        val p1v = File(dir, "p1_video.m4s").apply { writeBytes(ByteArray(128)) }
        val p1a = File(dir, "p1_audio.m4s").apply { writeBytes(ByteArray(64)) }
        val p2v = File(dir, "p2_video.m4s").apply { writeBytes(ByteArray(128)) }

        val video = CachedVideoEntity(
            bvid = "BV1test",
            aid = 100L,
            cid = 1L,
            title = "多P视频",
            desc = "",
            coverUrl = "",
            durationSec = 120,
            videoFilePath = p1v.absolutePath,
            audioFilePath = p1a.absolutePath
        )
        val pages = listOf(
            CachedPageEntity(bvid = "BV1test", cid = 1L, page = 1, partTitle = "上集", durationSec = 60, videoFilePath = p1v.absolutePath, audioFilePath = p1a.absolutePath),
            CachedPageEntity(bvid = "BV1test", cid = 2L, page = 2, partTitle = "下集", durationSec = 60, videoFilePath = p2v.absolutePath, audioFilePath = ""),
            CachedPageEntity(bvid = "BV1test", cid = 3L, page = 3, partTitle = "未缓存", durationSec = 60, videoFilePath = "")
        )

        val resolved = Mp4ExportPlanner.resolveAvailableSources(video, pages)
        assertEquals(2, resolved.size)
        assertEquals(1, resolved[0].page)
        assertEquals("P1 上集", resolved[0].partLabel)
        assertEquals(p1a.absolutePath, resolved[0].audioFilePath)
        assertEquals(2, resolved[1].page)
        assertEquals("", resolved[1].audioFilePath)

        // Fallback to primary video when pages table is empty
        val fallback = Mp4ExportPlanner.resolveAvailableSources(video, emptyList())
        assertEquals(1, fallback.size)
        assertEquals(p1v.absolutePath, fallback[0].videoFilePath)
    }

    @Test
    fun `pts normalization shifts negative priming offset and keeps audio monotonic without touching video B-frames`() {
        val shift = Mp4ExportPlanner.computePtsShiftUs(firstVideoPtsUs = 80_000L, firstAudioPtsUs = -21_333L)
        assertEquals(21_333L, shift)

        // Video B-frames preserve decode-order non-monotonic PTS shifted cleanly >= 0
        assertEquals(101_333L, Mp4ExportPlanner.normalizeVideoPtsUs(80_000L, shift))
        assertEquals(21_333L, Mp4ExportPlanner.normalizeVideoPtsUs(0L, shift))

        // Audio clamps duplicates/backwards PTS monotonically
        val a0 = Mp4ExportPlanner.normalizeAudioPtsUs(-21_333L, shift, lastAudioPtsUs = -1L)
        val a1 = Mp4ExportPlanner.normalizeAudioPtsUs(-21_333L, shift, lastAudioPtsUs = a0)
        val a2 = Mp4ExportPlanner.normalizeAudioPtsUs(0L, shift, lastAudioPtsUs = a1)
        assertEquals(0L, a0)
        assertEquals(1L, a1)
        assertEquals(21_333L, a2)
    }

    @Test
    fun `direct copy check mux progress and friendly codec errors work cleanly`() {
        assertTrue(Mp4ExportPlanner.isDirectMp4CopyPossible("/x/video.mp4", ""))
        assertFalse(Mp4ExportPlanner.isDirectMp4CopyPossible("/x/video.mp4", "", forceCompatibleH264 = true))
        assertFalse(Mp4ExportPlanner.isDirectMp4CopyPossible("/x/video.m4s", ""))
        assertFalse(Mp4ExportPlanner.isDirectMp4CopyPossible("/x/video.mp4", "/x/audio.m4s"))

        assertEquals(0.5f, Mp4ExportPlanner.computeMuxFraction(50_000L, 100_000L), 0.001f)
        assertEquals(1f, Mp4ExportPlanner.computeMuxFraction(120_000L, 100_000L), 0.001f)
        assertTrue(Mp4ExportPlanner.friendlyCodecError("video/av01").contains("AV1"))
    }

    @Test
    fun `shouldAutoTranscodeToH264 keeps AVC plus AAC lossless and routes HEVC AV1 or forced mode to Transformer`() {
        assertFalse(Mp4ExportPlanner.shouldAutoTranscodeToH264("video/avc", "audio/mp4a-latm", forceCompatibleH264 = false))
        assertFalse(Mp4ExportPlanner.shouldAutoTranscodeToH264("video/avc", null, forceCompatibleH264 = false))
        assertTrue(Mp4ExportPlanner.shouldAutoTranscodeToH264("video/hevc", "audio/mp4a-latm", forceCompatibleH264 = false))
        assertTrue(Mp4ExportPlanner.shouldAutoTranscodeToH264("video/av01", "audio/mp4a-latm", forceCompatibleH264 = false))
        assertTrue(Mp4ExportPlanner.shouldAutoTranscodeToH264("video/avc", "audio/flac", forceCompatibleH264 = false))
        assertTrue(Mp4ExportPlanner.shouldAutoTranscodeToH264("video/avc", "audio/mp4a-latm", forceCompatibleH264 = true))
    }
}
