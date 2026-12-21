package com.bilicache.app.ui.components

import com.bilicache.app.data.cache.AppSettings
import com.bilicache.app.data.cache.CacheEngine
import com.bilicache.app.data.model.CacheRequestOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MainCommentLimitTest {

    @Test
    fun `presets match expected order and values`() {
        assertEquals(
            listOf(
                50 to "前50条",
                100 to "前100条",
                300 to "前300条",
                0 to "全部抓取"
            ),
            MAIN_COMMENT_LIMIT_PRESETS
        )
        assertEquals(setOf(50, 100, 300, 0), MAIN_COMMENT_LIMIT_PRESET_VALUES)
    }

    @Test
    fun `default settings and request options use 100 main comments`() {
        assertEquals(100, AppSettings().defaultMaxComments)
        assertEquals(100, CacheRequestOptions(bvid = "BV1xx411c7mD").maxMainComments)
        assertTrue(AppSettings().defaultMaxComments in MAIN_COMMENT_LIMIT_PRESET_VALUES)
    }

    @Test
    fun `sanitize strips non-digits and caps length at 7 digits`() {
        assertEquals("", sanitizeCustomCommentLimitInput("abc- "))
        assertEquals("250", sanitizeCustomCommentLimitInput("2a5b0\n"))
        assertEquals("1234567", sanitizeCustomCommentLimitInput("123456789"))
    }

    @Test
    fun `parse accepts positive integers and rejects blank or zero`() {
        assertNull(parseCustomCommentLimit(""))
        assertNull(parseCustomCommentLimit("   "))
        assertNull(parseCustomCommentLimit("0"))
        assertNull(parseCustomCommentLimit("000"))
        assertEquals(50, parseCustomCommentLimit("050"))
        assertEquals(200, parseCustomCommentLimit("200"))
        assertEquals(1000, parseCustomCommentLimit("1,000"))
        assertEquals(9999999, parseCustomCommentLimit("999999900"))
    }

    @Test
    fun `cacheComments toggle defaults on and respects incremental update override`() {
        assertTrue(AppSettings().cacheComments)
        assertTrue(CacheRequestOptions(bvid = "BV1xx411c7mD").cacheComments)
        assertFalse(
            CacheEngine.shouldCrawlComments(
                CacheRequestOptions(bvid = "BV1xx411c7mD", cacheComments = false, incrementalCommentsOnly = false)
            )
        )
        assertTrue(
            CacheEngine.shouldCrawlComments(
                CacheRequestOptions(bvid = "BV1xx411c7mD", cacheComments = false, incrementalCommentsOnly = true)
            )
        )
        assertEquals(
            "缓存完成（未缓存评论）",
            CacheEngine.formatCacheDoneMessage(crawlCommentsEnabled = false, totalCachedComments = 0, commentWarn = null)
        )
        assertEquals(
            "缓存完成（已保留 120 条历史评论）",
            CacheEngine.formatCacheDoneMessage(crawlCommentsEnabled = false, totalCachedComments = 120, commentWarn = null)
        )
        assertEquals(
            "缓存完成 · 共 50 条评论",
            CacheEngine.formatCacheDoneMessage(crawlCommentsEnabled = true, totalCachedComments = 50, commentWarn = null)
        )
    }
}
