package com.bilicache.app.util

import com.bilicache.app.data.model.DanmakuItem
import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

object DanmakuParser {
    private val D_TAG_REGEX = Regex("<d\\s+p=\"([^\"]+)\"[^>]*>(.*?)</d>", RegexOption.DOT_MATCHES_ALL)

    fun decodeBytes(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        // Check if already plain XML
        val head = bytes.take(64).toByteArray().toString(Charsets.UTF_8).trimStart()
        if (head.startsWith("<?xml") || head.startsWith("<i")) {
            return bytes.toString(Charsets.UTF_8)
        }
        // Try raw deflate first (Bilibili's standard format for comment.bilibili.com/{cid}.xml)
        return runCatching { inflate(bytes, nowrap = true) }
            .recoverCatching { inflate(bytes, nowrap = false) }
            .getOrElse { bytes.toString(Charsets.UTF_8) }
    }

    private fun inflate(bytes: ByteArray, nowrap: Boolean): String {
        val inflater = Inflater(nowrap)
        return try {
            inflater.setInput(bytes)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    out.write(buf, 0, n)
                }
            }
            out.toString("UTF-8")
        } finally {
            inflater.end()
        }
    }

    fun parseXml(xml: String): List<DanmakuItem> {
        if (xml.isBlank()) return emptyList()
        val list = ArrayList<DanmakuItem>()
        for (match in D_TAG_REGEX.findAll(xml)) {
            val attrs = match.groupValues[1].split(',')
            if (attrs.size < 4) continue
            val timeSec = attrs[0].toDoubleOrNull() ?: continue
            val mode = attrs[1].toIntOrNull() ?: 1
            val fontSize = attrs[2].toIntOrNull() ?: 25
            val colorRgb = attrs[3].toIntOrNull() ?: 0xFFFFFF
            val text = unescapeXml(match.groupValues[2]).trim()
            if (text.isEmpty()) continue
            list.add(
                DanmakuItem(
                    timeMs = (timeSec * 1000.0).toLong().coerceAtLeast(0L),
                    mode = mode,
                    fontSize = fontSize,
                    colorRgb = colorRgb and 0xFFFFFF,
                    text = text
                )
            )
        }
        list.sortBy { it.timeMs }
        return list
    }

    private fun unescapeXml(s: String): String {
        if (!s.contains('&')) return s
        return s
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
    }
}
