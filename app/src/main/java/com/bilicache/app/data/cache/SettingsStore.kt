package com.bilicache.app.data.cache

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val defaultQuality: Int = 80,
    val defaultMaxComments: Int = 1000,
    val defaultCommentMode: Int = 3, // 3 = hot, 2 = latest
    val cacheSubReplies: Boolean = true,
    val cacheCommentImages: Boolean = true,
    val cacheAvatarsAndEmotes: Boolean = true,
    val defaultHotAvatarLimit: Int = 500,
    val cacheDanmaku: Boolean = true,
    val safeThrottle: Boolean = true,
    val showDanmakuByDefault: Boolean = true,
    val autoVerticalModeForPortrait: Boolean = true
)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("bili_cache_settings", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private fun load(): AppSettings {
        val themeStr = prefs.getString("themeMode", ThemeMode.SYSTEM.name) ?: ThemeMode.SYSTEM.name
        return AppSettings(
            themeMode = runCatching { ThemeMode.valueOf(themeStr) }.getOrDefault(ThemeMode.SYSTEM),
            defaultQuality = prefs.getInt("defaultQuality", 80),
            defaultMaxComments = prefs.getInt("defaultMaxComments", 1000),
            defaultCommentMode = prefs.getInt("defaultCommentMode", 3),
            cacheSubReplies = prefs.getBoolean("cacheSubReplies", true),
            cacheCommentImages = prefs.getBoolean("cacheCommentImages", true),
            cacheAvatarsAndEmotes = prefs.getBoolean("cacheAvatarsAndEmotes", true),
            defaultHotAvatarLimit = prefs.getInt("defaultHotAvatarLimit", 500),
            cacheDanmaku = prefs.getBoolean("cacheDanmaku", true),
            safeThrottle = prefs.getBoolean("safeThrottle", true),
            showDanmakuByDefault = prefs.getBoolean("showDanmakuByDefault", true),
            autoVerticalModeForPortrait = prefs.getBoolean("autoVerticalModeForPortrait", true)
        )
    }

    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        prefs.edit()
            .putString("themeMode", next.themeMode.name)
            .putInt("defaultQuality", next.defaultQuality)
            .putInt("defaultMaxComments", next.defaultMaxComments)
            .putInt("defaultCommentMode", next.defaultCommentMode)
            .putBoolean("cacheSubReplies", next.cacheSubReplies)
            .putBoolean("cacheCommentImages", next.cacheCommentImages)
            .putBoolean("cacheAvatarsAndEmotes", next.cacheAvatarsAndEmotes)
            .putInt("defaultHotAvatarLimit", next.defaultHotAvatarLimit)
            .putBoolean("cacheDanmaku", next.cacheDanmaku)
            .putBoolean("safeThrottle", next.safeThrottle)
            .putBoolean("showDanmakuByDefault", next.showDanmakuByDefault)
            .putBoolean("autoVerticalModeForPortrait", next.autoVerticalModeForPortrait)
            .apply()
    }
}
