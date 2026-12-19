package com.bilicache.app.ui.components

import android.util.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.bilicache.app.data.cache.AppSettings
import com.bilicache.app.data.cache.MediaCacheManager
import com.bilicache.app.data.model.CacheRequestOptions
import com.bilicache.app.data.model.RemoteVideoInfo
import com.bilicache.app.data.model.VideoQualityOption
import com.bilicache.app.ui.theme.BiliPink
import com.bilicache.app.ui.theme.levelBadgeColor
import com.bilicache.app.util.FormatUtils
import android.content.Context
import coil.request.ImageRequest
import coil.size.Precision
import java.io.File

private val thumbRequestCache = LruCache<String, ImageRequest>(512)

internal fun thumbRequestCacheKey(model: Any, widthPx: Int, heightPx: Int): String {
    return "${widthPx}x${heightPx}|${model.javaClass.simpleName}|$model"
}

/**
 * Builds a cached, downsampled Coil ImageRequest sized to the exact UI slot so fast
 * LazyColumn scrolling reuses immutable ImageRequest objects for repeated avatars/emotes
 * instead of allocating builders and full-resolution bitmaps on every fling frame.
 */
fun buildThumbRequest(
    context: Context,
    model: Any?,
    widthPx: Int,
    heightPx: Int = widthPx
): Any? {
    if (model == null) return null
    val key = thumbRequestCacheKey(model, widthPx, heightPx)
    synchronized(thumbRequestCache) {
        thumbRequestCache.get(key)?.let { return it }
    }
    val appCtx = context.applicationContext ?: context
    val req = ImageRequest.Builder(appCtx)
        .data(model)
        .size(widthPx, heightPx)
        .precision(Precision.INEXACT)
        .allowRgb565(true)
        .build()
    synchronized(thumbRequestCache) {
        thumbRequestCache.put(key, req)
    }
    return req
}

/**
 * Always resolves to local File first when cached on disk so offline browsing is instantaneous
 * and never triggers network traffic.
 */
fun resolveImageModel(
    localPath: String?,
    remoteUrl: String?,
    mediaCache: MediaCacheManager? = null
): Any? {
    if (mediaCache != null && !remoteUrl.isNullOrBlank()) {
        mediaCache.getCachedPath(remoteUrl)?.let { path ->
            return File(path)
        }
    }
    if (!localPath.isNullOrBlank()) {
        return File(localPath)
    }
    return remoteUrl?.takeIf { it.isNotBlank() }
}

@Composable
fun BiliLevelBadge(level: Int, isSenior: Boolean = false) {
    val color = levelBadgeColor(level)
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(3.dp))
            .background(color.copy(alpha = 0.16f))
            .border(0.7.dp, color.copy(alpha = 0.7f), RoundedCornerShape(3.dp))
            .padding(horizontal = 4.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "LV$level",
            color = color,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = 11.sp
        )
        if (isSenior && level >= 6) {
            Icon(
                imageVector = Icons.Default.Bolt,
                contentDescription = "硬核会员",
                tint = color,
                modifier = Modifier.size(10.dp)
            )
        }
    }
}

@Composable
fun BiliUpBadge() {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(3.dp))
            .background(BiliPink)
            .padding(horizontal = 4.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "UP",
            color = Color.White,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = 11.sp
        )
    }
}

@Composable
fun BiliFanMedalBadge(name: String, level: Int, colorInt: Int) {
    if (name.isBlank()) return
    val rgb = colorInt.toLong() and 0xFFFFFFL
    val baseColor = if (rgb > 0L) Color(0xFF000000L or rgb) else BiliPink
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(3.dp))
            .border(0.7.dp, baseColor.copy(alpha = 0.85f), RoundedCornerShape(3.dp)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = name,
            color = Color.White,
            fontSize = 9.sp,
            lineHeight = 11.sp,
            modifier = Modifier
                .background(baseColor)
                .padding(horizontal = 4.dp, vertical = 1.dp)
        )
        Text(
            text = level.toString(),
            color = baseColor,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = 11.sp,
            modifier = Modifier
                .background(baseColor.copy(alpha = 0.1f))
                .padding(horizontal = 3.dp, vertical = 1.dp)
        )
    }
}

@Composable
fun BiliTagPill(
    text: String,
    bgColor: Color,
    textColor: Color,
    borderColor: Color? = null
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(3.dp))
            .background(bgColor)
            .then(
                if (borderColor != null) Modifier.border(0.8.dp, borderColor, RoundedCornerShape(3.dp))
                else Modifier
            )
            .padding(horizontal = 5.dp, vertical = 1.dp)
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            lineHeight = 13.sp
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CacheConfigBottomSheet(
    videoInfo: RemoteVideoInfo,
    availableQualities: List<VideoQualityOption>,
    defaultSettings: AppSettings,
    isLoggedIn: Boolean,
    onDismiss: () -> Unit,
    onNavigateToLogin: () -> Unit,
    onConfirmCache: (CacheRequestOptions) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val qualities = remember(availableQualities) {
        if (availableQualities.isNotEmpty()) availableQualities
        else listOf(
            VideoQualityOption(80, "1080P 高清", "1080P"),
            VideoQualityOption(64, "720P 高清", "720P"),
            VideoQualityOption(32, "480P 清晰", "480P"),
            VideoQualityOption(16, "360P 流畅", "360P")
        )
    }

    var selectedQuality by remember {
        mutableIntStateOf(
            qualities.firstOrNull { it.quality == defaultSettings.defaultQuality }?.quality
                ?: qualities.first().quality
        )
    }
    var selectedCids by remember {
        mutableStateOf(setOf(videoInfo.pages.firstOrNull()?.cid ?: videoInfo.cid))
    }
    var commentMode by remember { mutableIntStateOf(defaultSettings.defaultCommentMode) }
    var maxComments by remember { mutableIntStateOf(defaultSettings.defaultMaxComments) }
    var cacheSubReplies by remember { mutableStateOf(defaultSettings.cacheSubReplies) }
    var cacheImages by remember { mutableStateOf(defaultSettings.cacheCommentImages) }
    var cacheAvatarsAndEmotes by remember { mutableStateOf(defaultSettings.cacheAvatarsAndEmotes) }
    var hotAvatarLimit by remember { mutableIntStateOf(defaultSettings.defaultHotAvatarLimit) }
    var cacheDanmaku by remember { mutableStateOf(defaultSettings.cacheDanmaku) }
    var safeThrottle by remember { mutableStateOf(defaultSettings.safeThrottle) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "缓存视频与评论区",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "关闭")
                }
            }

            Spacer(Modifier.height(8.dp))

            // Video preview card
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AsyncImage(
                    model = videoInfo.coverUrl,
                    contentDescription = videoInfo.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 104.dp, height = 64.dp)
                        .clip(RoundedCornerShape(6.dp))
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = videoInfo.title,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        lineHeight = 17.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "UP: ${videoInfo.ownerName} · 评论 ${FormatUtils.formatCount(videoInfo.replyCount)}",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Login prompt if guest
            if (!isLoggedIn) {
                Spacer(Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    border = BorderStroke(0.8.dp, BiliPink.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = null,
                            tint = BiliPink,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "未登录状态仅能抓少量热评和低画质，登录后解锁 1080P 和完整评论区",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f),
                            lineHeight = 15.sp
                        )
                        TextButton(onClick = {
                            onDismiss()
                            onNavigateToLogin()
                        }) {
                            Text("去登录", color = BiliPink, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            }

            // Multi-P selector
            if (videoInfo.pages.size > 1) {
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("选集分P (${selectedCids.size}/${videoInfo.pages.size})", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Text(
                        text = if (selectedCids.size == videoInfo.pages.size) "只选P1" else "全选",
                        color = BiliPink,
                        fontSize = 12.sp,
                        modifier = Modifier.clickable {
                            selectedCids = if (selectedCids.size == videoInfo.pages.size) {
                                setOf(videoInfo.pages.first().cid)
                            } else {
                                videoInfo.pages.map { it.cid }.toSet()
                            }
                        }
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    videoInfo.pages.forEach { p ->
                        val checked = p.cid in selectedCids
                        FilterChip(
                            selected = checked,
                            onClick = {
                                selectedCids = if (checked && selectedCids.size > 1) {
                                    selectedCids - p.cid
                                } else {
                                    selectedCids + p.cid
                                }
                            },
                            label = {
                                Text(
                                    "P${p.page} ${p.partTitle}",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontSize = 12.sp
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = BiliPink
                            )
                        )
                    }
                }
            }

            // Video quality
            Spacer(Modifier.height(14.dp))
            Text("清晰度选择", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                qualities.forEach { q ->
                    FilterChip(
                        selected = selectedQuality == q.quality,
                        onClick = { selectedQuality = q.quality },
                        label = { Text(q.description, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = BiliPink
                        )
                    )
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

            // Comment section options
            Text("评论区缓存配置", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = commentMode == 3,
                    onClick = { commentMode = 3 },
                    label = { Text("按热度抓取（推荐）", fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = BiliPink
                    )
                )
                FilterChip(
                    selected = commentMode == 2,
                    onClick = { commentMode = 2 },
                    label = { Text("按最新时间抓取", fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = BiliPink
                    )
                )
            }

            Spacer(Modifier.height(8.dp))
            Text("主评论缓存上限（不含楼中楼）", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            val limitOptions = listOf(300 to "前300条", 1000 to "前1000条", 3000 to "前3000条", 0 to "全部抓取")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                limitOptions.forEach { (limit, label) ->
                    FilterChip(
                        selected = maxComments == limit,
                        onClick = { maxComments = limit },
                        label = { Text(label, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = BiliPink
                        )
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            OptionSwitchRow("缓存全量楼中楼回复", "还原点击查看完整对话", cacheSubReplies) { cacheSubReplies = it }
            OptionSwitchRow("离线缓存评论配图", "断网可看原图九宫格", cacheImages) { cacheImages = it }
            OptionSwitchRow("离线缓存头像与动静表情包", "表情包全量缓存，大评论区可限制路人头像提速", cacheAvatarsAndEmotes) { cacheAvatarsAndEmotes = it }
            if (cacheAvatarsAndEmotes) {
                val avatarModes = listOf(
                    500 to "热评前500头像(省流提速)",
                    0 to "全部头像",
                    -1 to "仅表情(不存头像)"
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    avatarModes.forEach { (limit, label) ->
                        FilterChip(
                            selected = hotAvatarLimit == limit,
                            onClick = { hotAvatarLimit = limit },
                            label = { Text(label, fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = BiliPink
                            )
                        )
                    }
                }
            }
            OptionSwitchRow("同时缓存视频弹幕", "播放时可自由开关弹幕", cacheDanmaku) { cacheDanmaku = it }
            OptionSwitchRow("安全防风控限速", "抓取大评论区更稳妥", safeThrottle) { safeThrottle = it }

            Spacer(Modifier.height(14.dp))
            Button(
                onClick = {
                    onConfirmCache(
                        CacheRequestOptions(
                            bvid = videoInfo.bvid,
                            quality = selectedQuality,
                            selectedCids = videoInfo.pages.map { it.cid }.filter { it in selectedCids },
                            commentMode = commentMode,
                            maxMainComments = maxComments,
                            cacheSubReplies = cacheSubReplies,
                            cacheCommentImages = cacheImages,
                            cacheAvatarsAndEmotes = cacheAvatarsAndEmotes,
                            hotAvatarLimit = hotAvatarLimit,
                            cacheDanmaku = cacheDanmaku,
                            safeThrottle = safeThrottle
                        )
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
                shape = RoundedCornerShape(23.dp),
                colors = ButtonDefaults.buttonColors(containerColor = BiliPink)
            ) {
                Text("开始缓存视频与评论区", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
        }
    }
}

@Composable
private fun OptionSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = BiliPink
            )
        )
    }
}
