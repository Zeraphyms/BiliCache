package com.bilicache.app.data.cache

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class ParallelRangeDownloaderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `cdn ranker promotes official upos and bilivideo mirrors over PCDN hosts`() {
        val ranked = CdnUrlRanker.rankUrls(
            primaryUrl = "https://b-baaa9i31dolg49uwpj3u2qiz4d.edge.mountaintoys.cn:4483/v.m4s",
            backupUrls = listOf(
                "https://xy123x45.mcdn.bilivideo.cn:4480/v.m4s",
                "https://cn-gdjm-cm-01-03.bilivideo.com/v.m4s",
                "https://upos-sz-mirrorcoso1.bilivideo.com/v.m4s"
            )
        )
        assertEquals("https://upos-sz-mirrorcoso1.bilivideo.com/v.m4s", ranked[0])
        assertEquals("https://cn-gdjm-cm-01-03.bilivideo.com/v.m4s", ranked[1])
        assertTrue(ranked[2].contains("mountaintoys.cn") || ranked[2].contains("mcdn"))
    }

    @Test
    fun `parallel range downloader reconstructs multi-megabyte binary identically`() = runTest {
        val totalSize = 2_600_000 // ~2.5 MB
        val payload = ByteArray(totalSize) { ((it * 31 + 17) and 0xFF).toByte() }
        val rangeRequests = AtomicInteger(0)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val rangeHeader = request.getHeader("Range")
                if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                    val parts = rangeHeader.removePrefix("bytes=").split("-")
                    val start = parts[0].toLong().toInt()
                    val end = (parts.getOrNull(1)?.toLongOrNull()?.toInt() ?: (totalSize - 1)).coerceAtMost(totalSize - 1)
                    if (end > start) rangeRequests.incrementAndGet()
                    val slice = payload.copyOfRange(start, end + 1)
                    return MockResponse()
                        .setResponseCode(206)
                        .setHeader("Content-Range", "bytes $start-$end/$totalSize")
                        .setHeader("Accept-Ranges", "bytes")
                        .setBody(Buffer().write(slice))
                }
                return MockResponse().setResponseCode(200).setBody(Buffer().write(payload))
            }
        }

        val downloader = ParallelRangeDownloader(
            httpClient = OkHttpClient(),
            concurrency = 4,
            chunkSizeBytes = 512L * 1024L
        )
        val outFile = File(tempFolder.newFolder("dl"), "video.m4s")
        downloader.download(
            primaryUrl = server.url("/video.m4s").toString(),
            backupUrls = emptyList(),
            targetFile = outFile,
            referer = "https://www.bilibili.com/"
        )

        assertTrue(outFile.exists())
        assertEquals(totalSize.toLong(), outFile.length())
        assertArrayEquals(payload, outFile.readBytes())
        assertTrue("Expected multi-shard 206 requests, got ${rangeRequests.get()}", rangeRequests.get() >= 5)
    }

    @Test
    fun `falls back cleanly to single stream when server does not support Range`() = runTest {
        val payload = ByteArray(150_000) { (it % 97).toByte() }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return MockResponse().setResponseCode(200).setBody(Buffer().write(payload))
            }
        }

        val downloader = ParallelRangeDownloader(httpClient = OkHttpClient(), concurrency = 4)
        val outFile = File(tempFolder.newFolder("fallback"), "audio.m4s")
        downloader.download(
            primaryUrl = server.url("/audio.m4s").toString(),
            backupUrls = emptyList(),
            targetFile = outFile,
            referer = "https://www.bilibili.com/"
        )

        assertTrue(outFile.exists())
        assertArrayEquals(payload, outFile.readBytes())
    }
}
