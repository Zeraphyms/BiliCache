package com.bilicache.app.data.cache

import com.bilicache.app.data.db.CachedCommentEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MegaCommentOptimizationTest {

    @Test
    fun `two-level sharded path uses first two hash hex chars as bucket folder`() {
        val root = File("/tmp/media")
        val hash = MediaCacheManager.sha256Prefix("https://i0.hdslb.com/bfs/face/test.jpg")
        val sharded = MediaCacheManager.resolveShardedFile(root, hash, "jpg")
        assertEquals(hash.take(2), sharded.parentFile?.name)
        assertEquals("$hash.jpg", sharded.name)
    }

    @Test
    fun `smart avatar limit 500 keeps hot UP pinned liked and picture avatars while skipping passerby`() {
        val base = CachedCommentEntity(
            rpid = 1L, oid = 1L, rootRpid = 0L, parentRpid = 0L, mid = 1L,
            uname = "u", sex = "", avatarUrl = "https://example.com/a.jpg", hotOrder = 2000
        )

        // Low-like passerby at #2000 skipped under 500-limit
        assertFalse(CacheEngine.shouldCacheAvatar(base, 500))
        // Top-500 hot main comment kept
        assertTrue(CacheEngine.shouldCacheAvatar(base.copy(hotOrder = 120), 500))
        // UP owner / pinned / UP-liked / high-like / has-picture always kept even beyond #500
        assertTrue(CacheEngine.shouldCacheAvatar(base.copy(isUpOwner = true), 500))
        assertTrue(CacheEngine.shouldCacheAvatar(base.copy(isTop = true), 500))
        assertTrue(CacheEngine.shouldCacheAvatar(base.copy(isUpLiked = true), 500))
        assertTrue(CacheEngine.shouldCacheAvatar(base.copy(likeCount = 25), 500))
        assertTrue(CacheEngine.shouldCacheAvatar(base.copy(picturesJson = """[{"url":"https://x/1.jpg"}]"""), 500))
    }

    @Test
    fun `avatar limit 0 caches all and -1 skips all commenter avatars`() {
        val c = CachedCommentEntity(
            rpid = 2L, oid = 1L, rootRpid = 0L, parentRpid = 0L, mid = 1L,
            uname = "u", sex = "", avatarUrl = "https://example.com/a.jpg", hotOrder = 99999
        )
        assertTrue(CacheEngine.shouldCacheAvatar(c, 0))
        assertFalse(CacheEngine.shouldCacheAvatar(c.copy(isTop = true, isUpOwner = true), -1))
    }
}
