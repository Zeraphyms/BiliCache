package com.bilicache.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BiliUrlParserTest {

    @Test
    fun `parses plain bvid`() {
        val res = BiliUrlParser.parse("BV1GJ411x7h7")
        assertEquals(ParsedBiliInput.Bvid("BV1GJ411x7h7"), res)
    }

    @Test
    fun `parses plain avid case-insensitively`() {
        val res = BiliUrlParser.parse("AV170001")
        assertEquals(ParsedBiliInput.Avid(170001L), res)
    }

    @Test
    fun `parses full video url with query params`() {
        val res = BiliUrlParser.parse("https://www.bilibili.com/video/BV1xx411c7mD/?p=2&vd_source=abc")
        assertEquals(ParsedBiliInput.Bvid("BV1xx411c7mD"), res)
    }

    @Test
    fun `parses b23 short link from official app share text`() {
        val shareText = "【【官方 MV】Never Gonna Give You Up】 https://b23.tv/AbCd123"
        val res = BiliUrlParser.parse(shareText)
        assertEquals(ParsedBiliInput.ShortUrl("https://b23.tv/AbCd123"), res)
    }

    @Test
    fun `returns null for plain search keywords`() {
        assertNull(BiliUrlParser.parse("塞尔达传说 王国之泪"))
    }
}
