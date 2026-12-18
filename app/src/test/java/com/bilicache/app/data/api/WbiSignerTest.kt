package com.bilicache.app.data.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WbiSignerTest {

    @Test
    fun `extractKey strips directory and extension`() {
        val imgUrl = "https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png"
        val subUrl = "https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"
        assertEquals("7cd084941338484aae1ad9425b84077c", WbiSigner.extractKey(imgUrl))
        assertEquals("4932caff0ff746eab6f01bf08b70ac45", WbiSigner.extractKey(subUrl))
    }

    @Test
    fun `generateMixinKey produces deterministic 32-char key`() {
        val imgKey = "7cd084941338484aae1ad9425b84077c"
        val subKey = "4932caff0ff746eab6f01bf08b70ac45"
        val mixin = WbiSigner.generateMixinKey(imgKey, subKey)
        assertEquals(32, mixin.length)
        assertEquals("ea1db124af3c7062474693fa704f4ff8", mixin)
    }

    @Test
    fun `signParams sorts filters special chars and computes w_rid`() {
        val imgKey = "7cd084941338484aae1ad9425b84077c"
        val subKey = "4932caff0ff746eab6f01bf08b70ac45"
        val signed = WbiSigner.signParams(
            params = mapOf("foo" to "114", "bar" to "514", "baz" to "1919810!'()*"),
            imgKey = imgKey,
            subKey = subKey,
            wts = 1702204169L
        )
        assertEquals("114", signed["foo"])
        assertEquals("514", signed["bar"])
        assertEquals("1919810", signed["baz"])
        assertEquals("1702204169", signed["wts"])
        assertEquals(32, signed["w_rid"]?.length)
        assertTrue(signed["w_rid"]!!.all { it in '0'..'9' || it in 'a'..'f' })
    }
}
