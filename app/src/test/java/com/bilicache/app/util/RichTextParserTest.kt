package com.bilicache.app.util

import com.bilicache.app.data.model.CommentEmote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RichTextParserTest {

    @Test
    fun `parses emotes timestamps and mentions in order`() {
        val emotes = mapOf(
            "[doge]" to CommentEmote(text = "[doge]", url = "https://example.com/doge.png", size = 1),
            "[大笑]" to CommentEmote(text = "[大笑]", url = "https://example.com/laugh.png", size = 2)
        )
        val input = "回复 @小明 : 01:23 这里太好笑了[doge]，空降 1:02:05 谢谢[大笑]"
        val tokens = RichTextParser.parse(input, emotes)

        assertTrue(tokens.any { it is RichToken.Mention && it.text == "@小明" })
        assertTrue(tokens.any { it is RichToken.Timestamp && it.label == "01:23" && it.timeMs == 83_000L })
        assertTrue(tokens.any { it is RichToken.Timestamp && it.label == "1:02:05" && it.timeMs == 3_725_000L })
        assertTrue(tokens.any { it is RichToken.Emote && it.emote.text == "[doge]" && it.emote.size == 1 })
        assertTrue(tokens.any { it is RichToken.Emote && it.emote.text == "[大笑]" && it.emote.size == 2 })
    }

    @Test
    fun `supports fullwidth Chinese colon timestamps`() {
        val tokens = RichTextParser.parse("高能预警 02：30 别眨眼", emptyMap())
        val ts = tokens.filterIsInstance<RichToken.Timestamp>().single()
        assertEquals(150_000L, ts.timeMs)
    }

    @Test
    fun `ignores invalid seconds like 12-99`() {
        val tokens = RichTextParser.parse("比例 12:99 不是时间", emptyMap())
        assertTrue(tokens.filterIsInstance<RichToken.Timestamp>().isEmpty())
    }

    @Test
    fun `handles nested brackets unknown emotes and unicode emoji safely`() {
        val emotes = mapOf(
            "[doge]" to CommentEmote(text = "[doge]", url = "https://example.com/doge.png", size = 1)
        )
        val input = "😂👍 [未注册表情] [[doge]] 2026:12 @测试_123-a"
        val tokens = RichTextParser.parse(input, emotes)
        assertEquals(1, tokens.filterIsInstance<RichToken.Emote>().size)
        assertEquals(0, tokens.filterIsInstance<RichToken.Timestamp>().size)
        assertEquals("@测试_123-a", tokens.filterIsInstance<RichToken.Mention>().single().text)
    }
}
