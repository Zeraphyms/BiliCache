package com.bilicache.app.data.cache

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupArchiveTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `round-trip export and import preserves videos danmaku comments and media`() {
        val srcRoot = tempFolder.newFolder("src_cache")
        val vidDir = File(srcRoot, "videos/BV1TEST12345/1001").apply { mkdirs() }
        val mediaDir = File(srcRoot, "media").apply { mkdirs() }

        val videoFile = File(vidDir, "video.m4s").apply { writeBytes(ByteArray(2048) { (it % 127).toByte() }) }
        val audioFile = File(vidDir, "audio.m4s").apply { writeBytes(ByteArray(1024) { ((it * 3) % 127).toByte() }) }
        val dmFile = File(vidDir, "danmaku.xml").apply { writeText("<i><d p=\"1.0,1,25,16777215,0,0,0,1\">弹幕测试</d></i>") }
        val avatarFile = File(mediaDir, "abc123.webp").apply { writeBytes(byteArrayOf(1, 2, 3, 4, 5)) }

        val videoRel = BackupArchiveCodec.toRelativePath(srcRoot, videoFile.absolutePath)
        val audioRel = BackupArchiveCodec.toRelativePath(srcRoot, audioFile.absolutePath)
        val dmRel = BackupArchiveCodec.toRelativePath(srcRoot, dmFile.absolutePath)
        val avatarRel = BackupArchiveCodec.toRelativePath(srcRoot, avatarFile.absolutePath)

        assertEquals("videos/BV1TEST12345/1001/video.m4s", videoRel)
        assertEquals("media/abc123.webp", avatarRel)

        val manifest = BackupManifest(
            videos = listOf(
                BackupVideoRecord(
                    bvid = "BV1TEST12345",
                    aid = 999L,
                    cid = 1001L,
                    title = "测试离线归档视频",
                    desc = "简介内容",
                    coverUrl = "https://example.com/cover.jpg",
                    videoRelPath = videoRel,
                    audioRelPath = audioRel,
                    danmakuRelPath = dmRel,
                    cachedCommentCount = 2
                )
            ),
            comments = listOf(
                BackupCommentRecord(
                    rpid = 1L,
                    oid = 999L,
                    rootRpid = 0L,
                    parentRpid = 0L,
                    mid = 10L,
                    uname = "测试用户",
                    sex = "保密",
                    avatarUrl = "https://example.com/avatar.jpg",
                    avatarRelPath = avatarRel,
                    message = "神评永久保存 [doge]"
                )
            ),
            mediaAssets = listOf(
                BackupMediaRecord(
                    url = "https://example.com/avatar.jpg",
                    relPath = avatarRel,
                    assetType = "AVATAR",
                    sizeBytes = 5L
                )
            )
        )

        val out = ByteArrayOutputStream()
        val summary = BackupArchiveCodec.writeArchive(
            rootCacheDir = srcRoot,
            manifest = manifest,
            filesToPack = listOf(
                videoRel to videoFile,
                audioRel to audioFile,
                dmRel to dmFile,
                avatarRel to avatarFile
            ),
            outputStream = out
        )

        assertEquals(1, summary.videoCount)
        assertEquals(1, summary.commentCount)
        assertEquals(1, summary.mediaFileCount)

        // Import into a completely separate fresh directory (simulating another phone)
        val dstRoot = tempFolder.newFolder("dst_cache")
        val (restoredManifest, extractedBytes) = BackupArchiveCodec.readArchive(
            rootCacheDir = dstRoot,
            inputStream = ByteArrayInputStream(out.toByteArray())
        )

        assertTrue(extractedBytes >= 2048L + 1024L + 5L)
        assertEquals("测试离线归档视频", restoredManifest.videos.single().title)
        assertEquals("神评永久保存 [doge]", restoredManifest.comments.single().message)

        val restoredVideo = File(dstRoot, videoRel)
        val restoredDm = File(dstRoot, dmRel)
        val restoredAvatar = File(dstRoot, avatarRel)
        assertTrue(restoredVideo.exists())
        assertEquals(2048L, restoredVideo.length())
        assertTrue(restoredDm.readText().contains("弹幕测试"))
        assertEquals(5L, restoredAvatar.length())
    }

    @Test
    fun `blocks zip slip path traversal entries safely`() {
        val dstRoot = tempFolder.newFolder("safe_root")
        assertNull(BackupArchiveCodec.resolveSafeRelativePath(dstRoot, "../../evil.txt"))

        val maliciousZip = ByteArrayOutputStream()
        ZipOutputStream(maliciousZip).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write("""{"formatVersion":1,"videos":[],"pages":[],"comments":[],"mediaAssets":[]}""".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("videos/../../escaped.txt"))
            zos.write("malicious".toByteArray())
            zos.closeEntry()
        }

        BackupArchiveCodec.readArchive(dstRoot, ByteArrayInputStream(maliciousZip.toByteArray()))
        assertFalse(File(dstRoot.parentFile, "escaped.txt").exists())
    }
}
