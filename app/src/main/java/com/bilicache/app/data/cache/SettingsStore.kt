package com.bilicache.app.data.cache

import android.content.Context
import com.bilicache.app.data.model.AudioOutputFormat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class PlaybackEndBehavior(val label: String, val shortLabel: String) {
    LOOP("自动重播", "重播"),
    AUTO_NEXT("自动刷下一个", "连播"),
    PAUSE("播完自动暂停", "暂停")
}

enum class PortraitActionBarStyle(val label: String) {
    BOTTOM("底栏"),
    SIDE("侧栏")
}

enum class DanmakuDensity(val label: String, val lineSpacing: Float, val maxVisible: Int) {
    SPARSE("稀疏", 1.48f, 24),
    NORMAL("适中", 1.24f, 50),
    DENSE("密集", 1.08f, 90)
}

enum class DanmakuTextStyle(val label: String) {
    SHADOW("柔和阴影"),
    BOLD_SHADOW("高对比描边感"),
    CLEAN("极简无影")
}

data class DanmakuConfig(
    /** Display height fraction (15..100%) in standard 16:9 and landscape fullscreen modes. */
    val areaPercent: Int = 55,
    /** Independent display height fraction (15..100%) in vertical portrait fullscreen mode. */
    val portraitAreaPercent: Int = 35,
    /** Top vertical offset (0..30%) to dodge camera notches, top bars, or centered faces. */
    val topMarginPercent: Int = 0,
    /** Portrait-mode top vertical offset (0..35%) to keep clear of top controls & notch. */
    val portraitTopMarginPercent: Int = 8,
    /** Relative font scale (0.65f..1.55f). */
    val fontScale: Float = 1.0f,
    /** Scroll speed multiplier (0.5f..1.8f; higher = faster). */
    val speedMultiplier: Float = 1.0f,
    /** Text opacity (0.2f..1.0f). */
    val alpha: Float = 0.88f,
    val density: DanmakuDensity = DanmakuDensity.NORMAL,
    val textStyle: DanmakuTextStyle = DanmakuTextStyle.SHADOW,
    val antiOverlap: Boolean = true,
    val allowScroll: Boolean = true,
    val allowTop: Boolean = true,
    val allowBottom: Boolean = true,
    val allowColor: Boolean = true,
    /** Comma/Chinese-comma/space separated offline keyword filter. */
    val blockedKeywords: String = ""
) {
    fun parsedBlockedKeywords(): List<String> {
        if (blockedKeywords.isBlank()) return emptyList()
        return blockedKeywords
            .split(',', '，', ';', '；', '\n', ' ')
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    companion object {
        val MINIMAL = DanmakuConfig(
            areaPercent = 30,
            portraitAreaPercent = 25,
            topMarginPercent = 0,
            portraitTopMarginPercent = 9,
            fontScale = 0.88f,
            speedMultiplier = 0.9f,
            alpha = 0.65f,
            density = DanmakuDensity.SPARSE,
            textStyle = DanmakuTextStyle.SHADOW,
            antiOverlap = true,
            allowScroll = true,
            allowTop = false,
            allowBottom = false,
            allowColor = false
        )

        val BALANCED = DanmakuConfig()

        val CARNIVAL = DanmakuConfig(
            areaPercent = 100,
            portraitAreaPercent = 75,
            topMarginPercent = 0,
            portraitTopMarginPercent = 6,
            fontScale = 1.05f,
            speedMultiplier = 1.2f,
            alpha = 0.95f,
            density = DanmakuDensity.DENSE,
            textStyle = DanmakuTextStyle.BOLD_SHADOW,
            antiOverlap = false,
            allowScroll = true,
            allowTop = true,
            allowBottom = true,
            allowColor = true
        )
    }
}

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val defaultQuality: Int = 80,
    val defaultAudioOnly: Boolean = false,
    val defaultAudioOutputFormat: AudioOutputFormat = AudioOutputFormat.ORIGINAL,
    val cacheComments: Boolean = true,
    val defaultMaxComments: Int = 100,
    val defaultCommentMode: Int = 3, // 3 = hot, 2 = latest
    val cacheSubReplies: Boolean = true,
    val cacheCommentImages: Boolean = true,
    val cacheAvatarsAndEmotes: Boolean = true,
    val defaultHotAvatarLimit: Int = 500,
    val cacheDanmaku: Boolean = true,
    val safeThrottle: Boolean = true,
    val showDanmakuByDefault: Boolean = true,
    val autoVerticalModeForPortrait: Boolean = true,
    val portraitActionBarStyle: PortraitActionBarStyle = PortraitActionBarStyle.BOTTOM,
    val playbackEndBehavior: PlaybackEndBehavior = PlaybackEndBehavior.LOOP,
    val danmakuConfig: DanmakuConfig = DanmakuConfig()
)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("bili_cache_settings", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private fun load(): AppSettings {
        val themeStr = prefs.getString("themeMode", ThemeMode.SYSTEM.name) ?: ThemeMode.SYSTEM.name
        val densityStr = prefs.getString("dm_density", DanmakuDensity.NORMAL.name) ?: DanmakuDensity.NORMAL.name
        val styleStr = prefs.getString("dm_style", DanmakuTextStyle.SHADOW.name) ?: DanmakuTextStyle.SHADOW.name
        val dmConfig = DanmakuConfig(
            areaPercent = prefs.getInt("dm_areaPercent", 55).coerceIn(15, 100),
            portraitAreaPercent = prefs.getInt("dm_portraitAreaPercent", 35).coerceIn(15, 100),
            topMarginPercent = prefs.getInt("dm_topMarginPercent", 0).coerceIn(0, 30),
            portraitTopMarginPercent = prefs.getInt("dm_portraitTopMarginPercent", 8).coerceIn(0, 35),
            fontScale = prefs.getFloat("dm_fontScale", 1.0f).coerceIn(0.65f, 1.55f),
            speedMultiplier = prefs.getFloat("dm_speedMultiplier", 1.0f).coerceIn(0.5f, 1.8f),
            alpha = prefs.getFloat("dm_alpha", 0.88f).coerceIn(0.2f, 1.0f),
            density = runCatching { DanmakuDensity.valueOf(densityStr) }.getOrDefault(DanmakuDensity.NORMAL),
            textStyle = runCatching { DanmakuTextStyle.valueOf(styleStr) }.getOrDefault(DanmakuTextStyle.SHADOW),
            antiOverlap = prefs.getBoolean("dm_antiOverlap", true),
            allowScroll = prefs.getBoolean("dm_allowScroll", true),
            allowTop = prefs.getBoolean("dm_allowTop", true),
            allowBottom = prefs.getBoolean("dm_allowBottom", true),
            allowColor = prefs.getBoolean("dm_allowColor", true),
            blockedKeywords = prefs.getString("dm_blockedKeywords", "").orEmpty()
        )
        val endBehaviorStr = prefs.getString("playbackEndBehavior", null)
        val actionBarStyleStr = prefs.getString(
            "portraitActionBarStyle",
            PortraitActionBarStyle.BOTTOM.name
        ) ?: PortraitActionBarStyle.BOTTOM.name
        val endBehavior = if (endBehaviorStr != null) {
            runCatching { PlaybackEndBehavior.valueOf(endBehaviorStr) }.getOrDefault(PlaybackEndBehavior.LOOP)
        } else if (prefs.getBoolean("autoReplay", true)) {
            PlaybackEndBehavior.LOOP
        } else {
            PlaybackEndBehavior.PAUSE
        }
        val audioFormatStr = prefs.getString("defaultAudioOutputFormat", AudioOutputFormat.ORIGINAL.name)
            ?: AudioOutputFormat.ORIGINAL.name
        return AppSettings(
            themeMode = runCatching { ThemeMode.valueOf(themeStr) }.getOrDefault(ThemeMode.SYSTEM),
            defaultQuality = prefs.getInt("defaultQuality", 80),
            defaultAudioOnly = prefs.getBoolean("defaultAudioOnly", false),
            defaultAudioOutputFormat = runCatching { AudioOutputFormat.valueOf(audioFormatStr) }
                .getOrDefault(AudioOutputFormat.ORIGINAL),
            cacheComments = prefs.getBoolean("cacheComments", true),
            defaultMaxComments = prefs.getInt("defaultMaxComments", 100).coerceAtLeast(0),
            defaultCommentMode = prefs.getInt("defaultCommentMode", 3),
            cacheSubReplies = prefs.getBoolean("cacheSubReplies", true),
            cacheCommentImages = prefs.getBoolean("cacheCommentImages", true),
            cacheAvatarsAndEmotes = prefs.getBoolean("cacheAvatarsAndEmotes", true),
            defaultHotAvatarLimit = prefs.getInt("defaultHotAvatarLimit", 500),
            cacheDanmaku = prefs.getBoolean("cacheDanmaku", true),
            safeThrottle = prefs.getBoolean("safeThrottle", true),
            showDanmakuByDefault = prefs.getBoolean("showDanmakuByDefault", true),
            autoVerticalModeForPortrait = prefs.getBoolean("autoVerticalModeForPortrait", true),
            portraitActionBarStyle = runCatching {
                PortraitActionBarStyle.valueOf(actionBarStyleStr)
            }.getOrDefault(PortraitActionBarStyle.BOTTOM),
            playbackEndBehavior = endBehavior,
            danmakuConfig = dmConfig
        )
    }

    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value)
        val dm = next.danmakuConfig
        _settings.value = next
        prefs.edit()
            .putString("themeMode", next.themeMode.name)
            .putInt("defaultQuality", next.defaultQuality)
            .putBoolean("defaultAudioOnly", next.defaultAudioOnly)
            .putString("defaultAudioOutputFormat", next.defaultAudioOutputFormat.name)
            .putBoolean("cacheComments", next.cacheComments)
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
            .putString("portraitActionBarStyle", next.portraitActionBarStyle.name)
            .putString("playbackEndBehavior", next.playbackEndBehavior.name)
            .putBoolean("autoReplay", next.playbackEndBehavior == PlaybackEndBehavior.LOOP)
            .putInt("dm_areaPercent", dm.areaPercent)
            .putInt("dm_portraitAreaPercent", dm.portraitAreaPercent)
            .putInt("dm_topMarginPercent", dm.topMarginPercent)
            .putInt("dm_portraitTopMarginPercent", dm.portraitTopMarginPercent)
            .putFloat("dm_fontScale", dm.fontScale)
            .putFloat("dm_speedMultiplier", dm.speedMultiplier)
            .putFloat("dm_alpha", dm.alpha)
            .putString("dm_density", dm.density.name)
            .putString("dm_style", dm.textStyle.name)
            .putBoolean("dm_antiOverlap", dm.antiOverlap)
            .putBoolean("dm_allowScroll", dm.allowScroll)
            .putBoolean("dm_allowTop", dm.allowTop)
            .putBoolean("dm_allowBottom", dm.allowBottom)
            .putBoolean("dm_allowColor", dm.allowColor)
            .putString("dm_blockedKeywords", dm.blockedKeywords)
            .apply()
    }
}
