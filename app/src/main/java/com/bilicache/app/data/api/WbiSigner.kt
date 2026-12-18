package com.bilicache.app.data.api

import java.net.URLEncoder
import java.security.MessageDigest
import java.util.TreeMap

object WbiSigner {
    private val MIXIN_KEY_ENC_TAB = intArrayOf(
        46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35, 27, 43, 5, 49,
        33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13, 37, 48, 7, 16, 24, 55, 40,
        61, 26, 17, 0, 1, 60, 51, 30, 4, 22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11,
        36, 20, 34, 44, 52
    )

    private val FILTER_REGEX = Regex("[!'()*]")

    fun extractKey(url: String): String {
        val filename = url.substringAfterLast('/')
        return filename.substringBefore('.')
    }

    fun generateMixinKey(imgKey: String, subKey: String): String {
        val raw = imgKey + subKey
        if (raw.length < 64) return raw.take(32)
        val sb = StringBuilder(32)
        for (i in 0 until 32) {
            sb.append(raw[MIXIN_KEY_ENC_TAB[i]])
        }
        return sb.toString()
    }

    fun signParams(
        params: Map<String, String>,
        imgKey: String,
        subKey: String,
        wts: Long = System.currentTimeMillis() / 1000L
    ): Map<String, String> {
        val mixinKey = generateMixinKey(imgKey, subKey)
        val sorted = TreeMap<String, String>()
        for ((k, v) in params) {
            sorted[k] = v.replace(FILTER_REGEX, "")
        }
        sorted["wts"] = wts.toString()

        val query = sorted.entries.joinToString("&") { (k, v) ->
            "${encodeUriComponent(k)}=${encodeUriComponent(v)}"
        }
        val wRid = md5Hex(query + mixinKey)
        val result = LinkedHashMap<String, String>(sorted.size + 1)
        result.putAll(sorted)
        result["w_rid"] = wRid
        return result
    }

    fun encodeUriComponent(s: String): String {
        return URLEncoder.encode(s, "UTF-8")
            .replace("+", "%20")
            .replace("%7E", "~")
    }

    fun md5Hex(input: String): String {
        val bytes = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        val hex = StringBuilder(32)
        for (b in bytes) {
            hex.append(String.format("%02x", b))
        }
        return hex.toString()
    }
}
