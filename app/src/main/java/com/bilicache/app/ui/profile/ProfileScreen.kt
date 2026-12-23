package com.bilicache.app.ui.profile

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.bilicache.app.AppContainer
import com.bilicache.app.data.api.BiliCookieStore
import com.bilicache.app.data.cache.PortraitActionBarStyle
import com.bilicache.app.data.cache.PlaybackEndBehavior
import com.bilicache.app.data.cache.ThemeMode
import com.bilicache.app.data.model.BiliUserInfo
import com.bilicache.app.ui.components.MAIN_COMMENT_LIMIT_PRESET_VALUES
import com.bilicache.app.ui.components.MainCommentLimitSelector
import com.bilicache.app.ui.components.parseCustomCommentLimit
import com.bilicache.app.data.model.QrCodeSession
import com.bilicache.app.data.model.QrPollState
import com.bilicache.app.ui.components.BiliLevelBadge
import com.bilicache.app.ui.components.BiliTagPill
import com.bilicache.app.ui.components.rememberBackupTransferController
import com.bilicache.app.ui.player.DanmakuSettingsBody
import com.bilicache.app.ui.theme.BiliPink
import com.bilicache.app.util.CrashLogger
import com.bilicache.app.util.FormatUtils
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ProfileScreen(container: AppContainer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by container.settingsStore.settings.collectAsState()
    val isLoggedIn by container.cookieStore.isLoggedIn.collectAsState()

    var userInfo by remember { mutableStateOf(BiliUserInfo()) }
    var loadingUser by remember { mutableStateOf(false) }

    var showWebLogin by remember { mutableStateOf(false) }
    var showQrLogin by remember { mutableStateOf(false) }
    var showCookieDialog by remember { mutableStateOf(false) }
    var mediaClearTarget by remember { mutableStateOf<MediaCacheClearTarget?>(null) }
    var showDanmakuSettingsDialog by remember { mutableStateOf(false) }

    var videoStorageBytes by remember { mutableLongStateOf(0L) }
    var avatarEmoteStorageBytes by remember { mutableLongStateOf(0L) }
    var pictureStorageBytes by remember { mutableLongStateOf(0L) }
    var lastCrashLog by remember { mutableStateOf(CrashLogger.readLastCrash(context)) }
    var showCrashDialog by remember { mutableStateOf(false) }

    fun refreshUserAndStorage() {
        scope.launch {
            loadingUser = true
            withContext(Dispatchers.IO) {
                val videoFilesBytes = container.mediaCacheManager.calculateDirectorySize(container.mediaCacheManager.videosDir)
                val mediaBreakdown = container.mediaCacheManager.calculateMediaStorageBreakdown()
                videoStorageBytes = videoFilesBytes + mediaBreakdown.videoCoversBytes
                avatarEmoteStorageBytes = mediaBreakdown.avatarsAndEmotesBytes
                pictureStorageBytes = mediaBreakdown.picturesBytes
            }
            if (container.cookieStore.isLoggedIn.value) {
                runCatching { container.apiClient.getNavUserInfo() }
                    .onSuccess { userInfo = it }
            } else {
                userInfo = BiliUserInfo(isLogin = false)
            }
            loadingUser = false
        }
    }

    LaunchedEffect(isLoggedIn) {
        refreshUserAndStorage()
    }

    val backupController = rememberBackupTransferController(container) { _, _ ->
        refreshUserAndStorage()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("我的", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)

        // Account Card
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(CircleShape)
                            .background(BiliPink.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (userInfo.isLogin && userInfo.faceUrl.isNotBlank()) {
                            AsyncImage(
                                model = userInfo.faceUrl,
                                contentDescription = userInfo.uname,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Text("B", color = BiliPink, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = if (userInfo.isLogin) userInfo.uname else if (isLoggedIn) "已登录（离线/加载中）" else "未登录 B 站账号",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (userInfo.vipType >= 2) BiliPink else MaterialTheme.colorScheme.onBackground
                            )
                            if (userInfo.isLogin) {
                                BiliLevelBadge(level = userInfo.level)
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        if (userInfo.isLogin && userInfo.vipLabel.isNotBlank()) {
                            BiliTagPill(text = userInfo.vipLabel, bgColor = BiliPink, textColor = Color.White)
                        } else {
                            Text(
                                text = if (isLoggedIn) "已解锁 1080P 视频与完整评论区翻页" else "登录后解锁 1080P 视频及全量评论区/楼中楼抓取",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (loadingUser) {
                        CircularProgressIndicator(color = BiliPink, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                }

                Spacer(Modifier.height(14.dp))

                if (!isLoggedIn) {
                    Button(
                        onClick = { showWebLogin = true },
                        colors = ButtonDefaults.buttonColors(containerColor = BiliPink),
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier.fillMaxWidth().height(44.dp)
                    ) {
                        Icon(Icons.Default.Language, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("应用内一键登录 B 站（推荐）", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { showQrLogin = true },
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.QrCode2, contentDescription = null, tint = BiliPink, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("扫码登录", color = BiliPink, fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = { showCookieDialog = true },
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Key, contentDescription = null, tint = BiliPink, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("粘贴 Cookie", color = BiliPink, fontSize = 12.sp)
                        }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { refreshUserAndStorage() },
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("刷新账号状态", color = BiliPink, fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                container.cookieStore.clearLoginCookies()
                                container.cookieStore.clearDeviceFingerprintCookies()
                                container.apiClient.invalidateSessionWarmup()
                                CookieManager.getInstance().removeAllCookies(null)
                                userInfo = BiliUserInfo(isLogin = false)
                                Toast.makeText(context, "已退出登录并清空旧设备指纹", Toast.LENGTH_SHORT).show()
                            },
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, tint = Color.Red, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("退出登录", color = Color.Red, fontSize = 12.sp)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                TextButton(
                    onClick = {
                        scope.launch {
                            val ok = runCatching { container.apiClient.resetDeviceFingerprint() }.getOrDefault(false)
                            Toast.makeText(
                                context,
                                if (ok) "已重置设备指纹（保留登录态与离线数据）" else "指纹重置完成，但未获取到新指纹，请切换网络后再试",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    },
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text("遇到 412 风控？点击重置设备指纹（不影响登录与离线内容）", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        // Theme & Appearance Card
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("外观主题", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        ThemeMode.SYSTEM to "跟随系统",
                        ThemeMode.LIGHT to "浅色模式",
                        ThemeMode.DARK to "深色模式"
                    ).forEach { (mode, label) ->
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { container.settingsStore.update { it.copy(themeMode = mode) } },
                            label = { Text(label, fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = BiliPink
                            )
                        )
                    }
                }
            }
        }

        // Default Caching & Playback Preferences
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("默认缓存与播放偏好", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                SettingSwitch("播放时默认开启离线弹幕", settings.showDanmakuByDefault) { v ->
                    container.settingsStore.update { it.copy(showDanmakuByDefault = v) }
                }
                SettingSwitch("竖屏视频自动进入竖屏播放模式", settings.autoVerticalModeForPortrait) { v ->
                    container.settingsStore.update { it.copy(autoVerticalModeForPortrait = v) }
                }
                Text("竖屏播放操作栏", fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PortraitActionBarStyle.entries.forEach { style ->
                        FilterChip(
                            selected = settings.portraitActionBarStyle == style,
                            onClick = {
                                container.settingsStore.update { it.copy(portraitActionBarStyle = style) }
                            },
                            label = { Text(style.label, fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = BiliPink
                            )
                        )
                    }
                }
                Text("视频播完后行为", fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        PlaybackEndBehavior.LOOP to "自动重播",
                        PlaybackEndBehavior.AUTO_NEXT to "自动刷下一个",
                        PlaybackEndBehavior.PAUSE to "播完暂停"
                    ).forEach { (behavior, label) ->
                        FilterChip(
                            selected = settings.playbackEndBehavior == behavior,
                            onClick = { container.settingsStore.update { it.copy(playbackEndBehavior = behavior) } },
                            label = { Text(label, fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = BiliPink
                            )
                        )
                    }
                }
                OutlinedButton(
                    onClick = { showDanmakuSettingsDialog = true },
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                ) {
                    Icon(Icons.Default.Tune, contentDescription = null, tint = BiliPink, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("弹幕布局与屏蔽设置（横/竖屏独立）", color = BiliPink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
                SettingSwitch("默认缓存评论区评论", settings.cacheComments) { v ->
                    container.settingsStore.update { it.copy(cacheComments = v) }
                }
                if (settings.cacheComments) {
                    Text("默认主评论缓存上限（不含楼中楼）", fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
                    val initialIsCustomLimit = remember {
                        settings.defaultMaxComments !in MAIN_COMMENT_LIMIT_PRESET_VALUES
                    }
                    var isCustomCommentLimit by remember { mutableStateOf(initialIsCustomLimit) }
                    var customCommentLimitText by remember {
                        mutableStateOf(
                            if (initialIsCustomLimit && settings.defaultMaxComments > 0) {
                                settings.defaultMaxComments.toString()
                            } else {
                                ""
                            }
                        )
                    }
                    val keptLimitDesc = if (settings.defaultMaxComments == 0) {
                        "全部抓取"
                    } else {
                        "前${settings.defaultMaxComments}条"
                    }
                    MainCommentLimitSelector(
                        selectedLimit = settings.defaultMaxComments,
                        isCustomMode = isCustomCommentLimit,
                        customText = customCommentLimitText,
                        onSelectPreset = { limit ->
                            isCustomCommentLimit = false
                            container.settingsStore.update { it.copy(defaultMaxComments = limit) }
                        },
                        onSelectCustom = {
                            isCustomCommentLimit = true
                            parseCustomCommentLimit(customCommentLimitText)?.let { parsed ->
                                container.settingsStore.update { it.copy(defaultMaxComments = parsed) }
                            }
                        },
                        onCustomTextChange = { text ->
                            customCommentLimitText = text
                            parseCustomCommentLimit(text)?.let { parsed ->
                                container.settingsStore.update { it.copy(defaultMaxComments = parsed) }
                            }
                        },
                        helperTextWhenEmpty = "请输入大于 0 的整数，未填写前保持原设置（$keptLimitDesc）",
                        errorTextWhenInvalid = "请输入大于 0 的整数（0 请选「全部抓取」），当前仍为 $keptLimitDesc",
                        chipFontSizeSp = 11f
                    )
                    SettingSwitch("默认缓存全量楼中楼回复", settings.cacheSubReplies) { v ->
                        container.settingsStore.update { it.copy(cacheSubReplies = v) }
                    }
                    SettingSwitch("默认缓存评论配图", settings.cacheCommentImages) { v ->
                        container.settingsStore.update { it.copy(cacheCommentImages = v) }
                    }
                    SettingSwitch("默认缓存头像与表情包（全局去重）", settings.cacheAvatarsAndEmotes) { v ->
                        container.settingsStore.update { it.copy(cacheAvatarsAndEmotes = v) }
                    }
                    if (settings.cacheAvatarsAndEmotes) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                500 to "热评前500头像",
                                0 to "全部头像",
                                -1 to "仅表情"
                            ).forEach { (limit, label) ->
                                FilterChip(
                                    selected = settings.defaultHotAvatarLimit == limit,
                                    onClick = { container.settingsStore.update { it.copy(defaultHotAvatarLimit = limit) } },
                                    label = { Text(label, fontSize = 11.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                        selectedLabelColor = BiliPink
                                    )
                                )
                            }
                        }
                    }
                    SettingSwitch("默认启用防风控安全限速", settings.safeThrottle) { v ->
                        container.settingsStore.update { it.copy(safeThrottle = v) }
                    }
                }
            }
        }

        // Storage Card
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("离线存储空间", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("离线视频与弹幕", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(FormatUtils.formatBytes(videoStorageBytes), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(4.dp))
                StorageUsageRow("头像 / 挂件 / 表情包", avatarEmoteStorageBytes)
                Spacer(Modifier.height(4.dp))
                StorageUsageRow("评论配图", pictureStorageBytes)
                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { backupController.exportAll() },
                        colors = ButtonDefaults.buttonColors(containerColor = BiliPink),
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.IosShare, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("导出全部离线数据", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = { backupController.importArchive() },
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.FileOpen, contentDescription = null, tint = BiliPink, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("导入离线备份包", color = BiliPink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
                MediaCleanupRow("头像 / 挂件 / 表情包", avatarEmoteStorageBytes) {
                    mediaClearTarget = MediaCacheClearTarget.AVATARS_AND_EMOTES
                }
                MediaCleanupRow("评论配图", pictureStorageBytes) {
                    mediaClearTarget = MediaCacheClearTarget.PICTURES
                }
            }
        }

        // Crash diagnostic card (only visible if an uncaught exception was previously recorded)
        if (!lastCrashLog.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("检测到上次异常退出记录", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = BiliPink)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { showCrashDialog = true }) {
                            Text("查看/复制日志", color = BiliPink, fontSize = 12.sp)
                        }
                        TextButton(onClick = {
                            CrashLogger.clear(context)
                            lastCrashLog = null
                        }) {
                            Text("清除", fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }

    if (showCrashDialog && !lastCrashLog.isNullOrBlank()) {
        AlertDialog(
            onDismissRequest = { showCrashDialog = false },
            title = { Text("崩溃诊断日志") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(lastCrashLog.orEmpty(), fontSize = 11.sp, lineHeight = 15.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("BiliCacheCrash", lastCrashLog))
                    Toast.makeText(context, "已复制崩溃日志", Toast.LENGTH_SHORT).show()
                }) {
                    Text("一键复制", color = BiliPink, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCrashDialog = false }) { Text("关闭") }
            }
        )
    }

    mediaClearTarget?.let { target ->
        val bytes = when (target) {
            MediaCacheClearTarget.AVATARS_AND_EMOTES -> avatarEmoteStorageBytes
            MediaCacheClearTarget.PICTURES -> pictureStorageBytes
        }
        ConfirmMediaCacheClearDialog(
            target = target,
            currentBytes = bytes,
            onDismiss = { mediaClearTarget = null },
            onConfirm = {
                mediaClearTarget = null
                scope.launch {
                    when (target) {
                        MediaCacheClearTarget.AVATARS_AND_EMOTES -> container.mediaCacheManager.clearAvatarAndEmoteAssets()
                        MediaCacheClearTarget.PICTURES -> container.mediaCacheManager.clearPictureAssets()
                    }
                    refreshUserAndStorage()
                    Toast.makeText(context, "已清理${target.label}", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    if (showDanmakuSettingsDialog) {
        Dialog(
            onDismissRequest = { showDanmakuSettingsDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.94f)
                    .height(620.dp)
                    .clip(RoundedCornerShape(18.dp)),
                color = MaterialTheme.colorScheme.surface
            ) {
                DanmakuSettingsBody(
                    config = settings.danmakuConfig,
                    isPortraitFull = false,
                    allowModeSwitch = true,
                    onConfigChange = { next ->
                        container.settingsStore.update { it.copy(danmakuConfig = next) }
                    },
                    onDismiss = { showDanmakuSettingsDialog = false }
                )
            }
        }
    }

    if (showWebLogin) {
        WebLoginDialog(
            onLoginCaptured = { cookies ->
                container.cookieStore.putAll(cookies)
                container.apiClient.invalidateSessionWarmup()
                showWebLogin = false
                Toast.makeText(context, "登录成功！", Toast.LENGTH_SHORT).show()
                refreshUserAndStorage()
            },
            onDismiss = { showWebLogin = false }
        )
    }

    if (showQrLogin) {
        QrLoginDialog(
            container = container,
            onSuccess = {
                container.apiClient.invalidateSessionWarmup()
                showQrLogin = false
                Toast.makeText(context, "扫码登录成功！", Toast.LENGTH_SHORT).show()
                refreshUserAndStorage()
            },
            onDismiss = { showQrLogin = false }
        )
    }

    if (showCookieDialog) {
        CookieImportDialog(
            onImport = { raw ->
                val ok = container.cookieStore.importRawCookieString(raw)
                showCookieDialog = false
                if (ok) {
                    container.apiClient.invalidateSessionWarmup()
                    Toast.makeText(context, "Cookie 导入成功！", Toast.LENGTH_SHORT).show()
                    refreshUserAndStorage()
                } else {
                    Toast.makeText(context, "未检测到 SESSDATA，请检查 Cookie 内容", Toast.LENGTH_LONG).show()
                }
            },
            onDismiss = { showCookieDialog = false }
        )
    }
}

private enum class MediaCacheClearTarget(
    val label: String,
    val title: String,
    val clearDescription: String,
    val offlineWarning: String
) {
    AVATARS_AND_EMOTES(
        label = "头像 / 挂件 / 表情包缓存",
        title = "确认清理头像与表情包缓存？",
        clearDescription = "仅删除已本地化的头像、挂件和表情包。评论配图、视频封面、视频、弹幕及文字评论不会受影响。",
        offlineWarning = "清理后，若处于离线环境或原图已无法访问，头像、挂件和表情包将无法重新加载。"
    ),
    PICTURES(
        label = "评论配图缓存",
        title = "确认清理配图缓存？",
        clearDescription = "仅删除评论配图。已缓存的视频、弹幕、视频封面、文字评论及头像和表情包不会受影响。",
        offlineWarning = "清理后，若处于离线环境或原图已无法访问，评论配图将无法重新加载。"
    )
}

@Composable
private fun StorageUsageRow(label: String, bytes: Long) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(FormatUtils.formatBytes(bytes), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun MediaCleanupRow(label: String, bytes: Long, onClear: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("清理$label", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                "不影响其他缓存，需二次确认",
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
            )
        }
        TextButton(onClick = onClear, enabled = bytes > 0L) {
            val activeColor = if (bytes > 0L) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
            Icon(Icons.Default.DeleteSweep, contentDescription = null, tint = activeColor, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(4.dp))
            Text(
                text = if (bytes > 0L) "清理" else "已空",
                color = activeColor,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun ConfirmMediaCacheClearDialog(
    target: MediaCacheClearTarget,
    currentBytes: Long,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    var riskAcknowledged by remember(target) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(target.title, fontWeight = FontWeight.Bold, fontSize = 16.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "当前占用 ${FormatUtils.formatBytes(currentBytes)}。${target.clearDescription}",
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
                Text(
                    target.offlineWarning,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.error,
                    lineHeight = 17.sp
                )
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Checkbox(
                        checked = riskAcknowledged,
                        onCheckedChange = { riskAcknowledged = it },
                        colors = CheckboxDefaults.colors(checkedColor = BiliPink)
                    )
                    Text("我已知晓上述影响，确认清理", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = riskAcknowledged, onClick = onConfirm) {
                Text(
                    "确认清理",
                    color = if (riskAcknowledged) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", fontWeight = FontWeight.SemiBold) }
        }
    )
}

@Composable
private fun SettingSwitch(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = BiliPink)
        )
    }
}

/**
 * In-app WebView Bilibili login — automatically captures SESSDATA / bili_jct / DedeUserID cookies!
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebLoginDialog(
    onLoginCaptured: (Map<String, String>) -> Unit,
    onDismiss: () -> Unit
) {
    var captured by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("登录哔哩哔哩账号", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "关闭")
                    }
                }
                HorizontalDivider()
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            val cm = CookieManager.getInstance()
                            cm.setAcceptCookie(true)
                            cm.setAcceptThirdPartyCookies(this, true)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true

                            fun tryExtractCookies() {
                                if (captured) return
                                val c1 = cm.getCookie("https://www.bilibili.com").orEmpty()
                                val c2 = cm.getCookie("https://m.bilibili.com").orEmpty()
                                val c3 = cm.getCookie("https://api.bilibili.com").orEmpty()
                                val merged = BiliCookieStore.parseCookieString("$c1; $c2; $c3")
                                if (!merged["SESSDATA"].isNullOrBlank()) {
                                    captured = true
                                    onLoginCaptured(merged)
                                }
                            }

                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    tryExtractCookies()
                                }

                                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                    val u = request?.url?.toString().orEmpty()
                                    if (u.startsWith("bilibili://")) return true // prevent jumping out of WebView
                                    tryExtractCookies()
                                    return false
                                }
                            }
                            loadUrl("https://passport.bilibili.com/h5-app/passport/login")
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

@Composable
private fun QrLoginDialog(
    container: AppContainer,
    onSuccess: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var session by remember { mutableStateOf<QrCodeSession?>(null) }
    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var statusText by remember { mutableStateOf("正在获取登录二维码...") }

    LaunchedEffect(Unit) {
        runCatching { container.apiClient.generateQrCode() }
            .onSuccess { qr ->
                session = qr
                qrBitmap = withContext(Dispatchers.Default) { generateQrBitmap(qr.url, 560) }
                statusText = "请使用 B 站 App 扫码（可先保存二维码到相册再用相册扫码）"
                while (true) {
                    delay(2000L)
                    val res = runCatching { container.apiClient.pollQrCode(qr.qrcodeKey) }.getOrNull() ?: continue
                    when (res.state) {
                        QrPollState.WAITING_SCAN -> statusText = "等待扫码中..."
                        QrPollState.SCANNED_UNCONFIRMED -> statusText = "已扫码，请在 B 站 App 点击确认登录"
                        QrPollState.SUCCESS -> {
                            onSuccess()
                            break
                        }
                        QrPollState.EXPIRED -> {
                            statusText = "二维码已过期，请关闭重新打开"
                            break
                        }
                        QrPollState.ERROR -> {
                            statusText = "轮询失败：${res.message}"
                        }
                    }
                }
            }
            .onFailure { e ->
                statusText = "获取二维码失败：${e.message}"
            }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("B 站二维码扫码登录", fontWeight = FontWeight.Bold) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                val bmp = qrBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "登录二维码",
                        modifier = Modifier
                            .size(220.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White)
                            .padding(8.dp)
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = {
                            val ok = saveBitmapToGallery(context, bmp)
                            Toast.makeText(
                                context,
                                if (ok) "二维码已保存到相册，打开官方B站扫一扫→相册选择即可" else "保存失败",
                                Toast.LENGTH_LONG
                            ).show()
                        },
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Text("保存二维码到相册（单手机扫码）", color = BiliPink, fontSize = 12.sp)
                    }
                } else {
                    CircularProgressIndicator(color = BiliPink, modifier = Modifier.padding(32.dp))
                }
                Spacer(Modifier.height(10.dp))
                Text(statusText, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

@Composable
private fun CookieImportDialog(
    onImport: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var raw by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("手动导入 B 站 Cookie") },
        text = {
            Column {
                Text("粘贴包含 SESSDATA 的完整 Cookie 字符串（例如 SESSDATA=...; bili_jct=...）", fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = raw,
                    onValueChange = { raw = it },
                    placeholder = { Text("SESSDATA=xxx; bili_jct=xxx; DedeUserID=xxx") },
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onImport(raw) }) {
                Text("导入", color = BiliPink, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

private fun generateQrBitmap(content: String, sizePx: Int): Bitmap {
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    for (x in 0 until sizePx) {
        for (y in 0 until sizePx) {
            bmp.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        }
    }
    return bmp
}

private fun saveBitmapToGallery(context: Context, bmp: Bitmap): Boolean {
    return runCatching {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "BiliCache_QR_${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/BiliCache")
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        context.contentResolver.openOutputStream(uri)?.use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        true
    }.getOrDefault(false)
}
