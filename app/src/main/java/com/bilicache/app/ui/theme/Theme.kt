package com.bilicache.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.bilicache.app.data.cache.ThemeMode

val BiliPink = Color(0xFFFB7299)
val BiliPinkDark = Color(0xFFE85A82)
val BiliPinkSoftLight = Color(0xFFFFF0F4)
val BiliPinkSoftDark = Color(0xFF362028)
val BiliBlue = Color(0xFF00AEEC)
val BiliGold = Color(0xFFFFB027)

val BiliLightBg = Color(0xFFFFFFFF)
val BiliLightSurfaceVariant = Color(0xFFF1F2F3)
val BiliLightTextPrimary = Color(0xFF18191C)
val BiliLightTextSecondary = Color(0xFF61666D)
val BiliLightTextMuted = Color(0xFF9499A0)
val BiliLightDivider = Color(0xFFECEEF0)

val BiliDarkBg = Color(0xFF17181A)
val BiliDarkSurface = Color(0xFF1E1F22)
val BiliDarkSurfaceVariant = Color(0xFF26282C)
val BiliDarkTextPrimary = Color(0xFFE3E5E7)
val BiliDarkTextSecondary = Color(0xFFA2A7AE)
val BiliDarkTextMuted = Color(0xFF6D727A)
val BiliDarkDivider = Color(0xFF2C2E33)

fun levelBadgeColor(level: Int): Color = when (level) {
    0, 1 -> Color(0xFFBFBFBF)
    2 -> Color(0xFF95DDB2)
    3 -> Color(0xFF92D1E5)
    4 -> Color(0xFFFFB37C)
    5 -> Color(0xFFFF6C00)
    6 -> Color(0xFFFF0000)
    else -> Color(0xFFBFBFBF)
}

private val LightColors = lightColorScheme(
    primary = BiliPink,
    onPrimary = Color.White,
    primaryContainer = BiliPinkSoftLight,
    onPrimaryContainer = BiliPinkDark,
    secondary = BiliBlue,
    onSecondary = Color.White,
    background = BiliLightBg,
    onBackground = BiliLightTextPrimary,
    surface = BiliLightBg,
    onSurface = BiliLightTextPrimary,
    surfaceVariant = BiliLightSurfaceVariant,
    onSurfaceVariant = BiliLightTextSecondary,
    outline = BiliLightDivider,
    outlineVariant = BiliLightDivider
)

private val DarkColors = darkColorScheme(
    primary = BiliPink,
    onPrimary = Color.White,
    primaryContainer = BiliPinkSoftDark,
    onPrimaryContainer = BiliPink,
    secondary = BiliBlue,
    onSecondary = Color.White,
    background = BiliDarkBg,
    onBackground = BiliDarkTextPrimary,
    surface = BiliDarkSurface,
    onSurface = BiliDarkTextPrimary,
    surfaceVariant = BiliDarkSurfaceVariant,
    onSurfaceVariant = BiliDarkTextSecondary,
    outline = BiliDarkDivider,
    outlineVariant = BiliDarkDivider
)

@Composable
fun BiliCacheTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    MaterialTheme(
        colorScheme = if (isDark) DarkColors else LightColors,
        content = content
    )
}
