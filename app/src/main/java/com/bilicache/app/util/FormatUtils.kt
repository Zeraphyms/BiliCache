package com.bilicache.app.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object FormatUtils {
    private val COMMENT_DATE_FMT = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
    }
    private val PUB_DATE_FMT = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
    }

    fun formatCount(count: Long): String = when {
        count >= 100_000_000L -> String.format(Locale.US, "%.1f亿", count / 100_000_000.0)
        count >= 10_000L -> String.format(Locale.US, "%.1f万", count / 10_000.0)
        else -> count.toString()
    }

    fun formatCount(count: Int): String = formatCount(count.toLong())

    fun formatDuration(seconds: Int): String {
        val safe = seconds.coerceAtLeast(0)
        val h = safe / 3600
        val m = (safe % 3600) / 60
        val s = safe % 60
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%02d:%02d", m, s)
        }
    }

    fun formatDurationMs(ms: Long): String = formatDuration((ms / 1000L).toInt())

    fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    fun formatCommentTime(epochSec: Long, nowSec: Long = System.currentTimeMillis() / 1000L): String {
        if (epochSec <= 0L) return ""
        val diff = nowSec - epochSec
        return when {
            diff in 0..59 -> "刚刚"
            diff in 60..3599 -> "${diff / 60}分钟前"
            diff in 3600..86399 -> "${diff / 3600}小时前"
            else -> COMMENT_DATE_FMT.get()?.format(Date(epochSec * 1000L)).orEmpty()
        }
    }

    fun formatPubDate(epochSec: Long): String {
        if (epochSec <= 0L) return ""
        return PUB_DATE_FMT.get()?.format(Date(epochSec * 1000L)).orEmpty()
    }

    fun normalizeHttps(url: String?): String {
        val raw = url?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        return when {
            raw.startsWith("//") -> "https:$raw"
            raw.startsWith("http://") -> "https://" + raw.removePrefix("http://")
            else -> raw
        }
    }

    fun stripHtmlTags(s: String): String {
        return s.replace(Regex("<[^>]+>"), "")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
    }
}
