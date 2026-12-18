package com.bilicache.app.util

sealed class ParsedBiliInput {
    data class Bvid(val bvid: String) : ParsedBiliInput()
    data class Avid(val aid: Long) : ParsedBiliInput()
    data class ShortUrl(val url: String) : ParsedBiliInput()
}

object BiliUrlParser {
    private val BVID_REGEX = Regex("(?i)(BV[0-9A-Za-z]{10})")
    private val AVID_REGEX = Regex("(?i)(?:^|[^0-9A-Za-z])av([0-9]+)(?:$|[^0-9A-Za-z])")
    private val SHORT_URL_REGEX = Regex("https?://(?:b23\\.tv|bili2233\\.cn)/[0-9A-Za-z]+")

    fun parse(input: String): ParsedBiliInput? {
        val text = input.trim()
        if (text.isEmpty()) return null

        BVID_REGEX.find(text)?.let { match ->
            val raw = match.groupValues[1]
            // Normalize prefix to uppercase BV while preserving base58 body
            return ParsedBiliInput.Bvid("BV" + raw.substring(2))
        }

        SHORT_URL_REGEX.find(text)?.let { match ->
            return ParsedBiliInput.ShortUrl(match.value)
        }

        AVID_REGEX.find(text)?.let { match ->
            val aid = match.groupValues[1].toLongOrNull()
            if (aid != null && aid > 0L) {
                return ParsedBiliInput.Avid(aid)
            }
        }

        return null
    }
}
