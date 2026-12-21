package com.bilicache.app.ui.library

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MovieCreation
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.bilicache.app.AppContainer
import com.bilicache.app.data.cache.ActiveTaskState
import com.bilicache.app.data.db.CachedVideoEntity
import com.bilicache.app.data.model.CacheStatus
import com.bilicache.app.ui.components.BiliTagPill
import com.bilicache.app.ui.components.buildThumbRequest
import com.bilicache.app.ui.components.rememberAudioExportController
import com.bilicache.app.ui.components.rememberBackupTransferController
import com.bilicache.app.ui.components.rememberMp4ExportController
import com.bilicache.app.ui.components.resolveImageModel
import com.bilicache.app.ui.theme.BiliBlue
import com.bilicache.app.ui.theme.BiliPink
import com.bilicache.app.util.FormatUtils

private enum class LibraryFilter { ALL, COMPLETED, DOWNLOADING }

@Composable
fun LibraryScreen(
    container: AppContainer,
    onOpenPlayer: (String) -> Unit,
    onGoDiscover: () -> Unit,
    onGoProfile: () -> Unit
) {
    val context = LocalContext.current
    val videos by container.database.videoDao().observeAllVideos().collectAsState(initial = emptyList())
    val activeTasks by container.cacheEngine.activeTasks.collectAsState()
    val settings by container.settingsStore.settings.collectAsState()

    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(LibraryFilter.ALL) }
    var deleteTarget by remember { mutableStateOf<CachedVideoEntity?>(null) }
    val backupController = rememberBackupTransferController(container)
    val mp4ExportController = rememberMp4ExportController(container)
    val audioExportController = rememberAudioExportController(container)

    val filteredVideos = remember(videos, query, filter, activeTasks) {
        val q = query.trim().lowercase()
        videos.filter { v ->
            val isRunning = activeTasks.containsKey(v.bvid)
            val passTab = when (filter) {
                LibraryFilter.ALL -> true
                LibraryFilter.COMPLETED -> v.status == CacheStatus.COMPLETED.name && !isRunning
                LibraryFilter.DOWNLOADING -> isRunning || v.status != CacheStatus.COMPLETED.name
            }
            if (!passTab) return@filter false
            if (q.isEmpty()) true
            else v.title.lowercase().contains(q) ||
                v.ownerName.lowercase().contains(q) ||
                v.bvid.lowercase().contains(q)
        }
    }

    val downloadingCount = remember(videos, activeTasks) {
        videos.count { activeTasks.containsKey(it.bvid) || it.status != CacheStatus.COMPLETED.name }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        // Bilibili-style top bar with pink brand + pill search box + "+" button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "哔哩缓存",
                color = BiliPink,
                fontSize = 18.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Spacer(Modifier.width(10.dp))
            TextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("搜本地已缓存视频 / UP主", fontSize = 13.sp, maxLines = 1) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "清空", modifier = Modifier.size(16.dp))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(22.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
            )
            Spacer(Modifier.width(6.dp))
            IconButton(
                onClick = { backupController.importArchive() },
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(19.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Icon(Icons.Default.FileOpen, contentDescription = "导入离线包", tint = BiliPink, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(6.dp))
            IconButton(
                onClick = onGoDiscover,
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(19.dp))
                    .background(BiliPink)
            ) {
                Icon(Icons.Default.Add, contentDescription = "缓存新视频", tint = Color.White)
            }
        }

        // Filter row (全部 / 已缓存 / 正在缓存)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf(
                LibraryFilter.ALL to "全部 (${videos.size})",
                LibraryFilter.COMPLETED to "已缓存",
                LibraryFilter.DOWNLOADING to if (downloadingCount > 0) "缓存中 ($downloadingCount)" else "缓存中"
            ).forEach { (f, label) ->
                FilterChip(
                    selected = filter == f,
                    onClick = { filter = f },
                    label = { Text(label, fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = BiliPink
                    )
                )
            }
        }

        HorizontalDivider(thickness = 0.6.dp)

        // Video list or empty state
        if (filteredVideos.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Download,
                    contentDescription = null,
                    tint = BiliPink.copy(alpha = 0.7f),
                    modifier = Modifier.size(56.dp)
                )
                Spacer(Modifier.height(14.dp))
                Text(
                    text = if (videos.isEmpty()) "还没有离线缓存的视频" else "没有找到匹配的缓存视频",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "搜索 B 站视频、粘贴链接，或在官方 B 站点击「分享 → 哔哩缓存」，即可把视频与完整评论区一起缓存到本地。",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 19.sp
                )
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onGoDiscover,
                        colors = ButtonDefaults.buttonColors(containerColor = BiliPink),
                        shape = RoundedCornerShape(22.dp)
                    ) {
                        Text("去缓存视频", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = { backupController.importArchive() },
                        shape = RoundedCornerShape(22.dp)
                    ) {
                        Text("导入离线包", color = BiliPink)
                    }
                }
                Spacer(Modifier.height(10.dp))
                TextButton(onClick = onGoProfile) {
                    Text("去登录 B 站账号", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                items(filteredVideos, key = { it.bvid }, contentType = { "video_card" }) { video ->
                    val liveTask = activeTasks[video.bvid]
                    OfflineVideoCard(
                        video = video,
                        liveTask = liveTask,
                        container = container,
                        onClick = { onOpenPlayer(video.bvid) },
                        onPause = { container.cacheEngine.pause(video.bvid) },
                        onResume = { container.cacheEngine.resume(video.bvid) },
                        onUpdateComments = {
                            container.cacheEngine.incrementalUpdateComments(video.bvid, settings)
                            Toast.makeText(context, "开始增量更新评论区...", Toast.LENGTH_SHORT).show()
                        },
                        onExportMp4 = { mp4ExportController.exportVideo(video) },
                        onExportAudio = { audioExportController.exportAudio(video) },
                        onExport = { backupController.exportVideo(video.bvid, video.title) },
                        onDelete = { deleteTarget = video }
                    )
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                        modifier = Modifier.padding(horizontal = 14.dp)
                    )
                }
            }
        }
    }

    // Delete confirmation dialog
    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除离线缓存") },
            text = {
                val isAudioOnly = target.videoFilePath.isBlank() && target.audioFilePath.isNotBlank()
                val msg = when {
                    isAudioOnly && target.cachedCommentCount == 0 ->
                        "确定要删除《${target.title}》的本地音频缓存吗？"
                    isAudioOnly ->
                        "确定要删除《${target.title}》的本地音频与 ${target.cachedCommentCount} 条离线评论吗？"
                    else ->
                        "确定要删除《${target.title}》的本地视频与 ${target.cachedCommentCount} 条离线评论吗？"
                }
                Text(msg)
            },
            confirmButton = {
                TextButton(onClick = {
                    container.cacheEngine.deleteCache(target.bvid)
                    deleteTarget = null
                    Toast.makeText(context, "已删除缓存", Toast.LENGTH_SHORT).show()
                }) {
                    Text("删除", color = Color.Red, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun OfflineVideoCard(
    video: CachedVideoEntity,
    liveTask: ActiveTaskState?,
    container: AppContainer,
    onClick: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onUpdateComments: () -> Unit,
    onExportMp4: () -> Unit,
    onExportAudio: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    var menuExpanded by remember { mutableStateOf(false) }
    val isActive = liveTask != null
    val displayProgress = liveTask?.progress ?: video.progress
    val displayMsg = liveTask?.statusMessage ?: video.statusMessage
    val isCompleted = !isActive && video.status == CacheStatus.COMPLETED.name
    val coverReq = remember(video.coverLocalPath, video.coverUrl) {
        buildThumbRequest(context, resolveImageModel(video.coverLocalPath, video.coverUrl, container.mediaCacheManager), 440, 260)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left 16:9 Cover with duration + quality badge + watch progress bar
            Box(
                modifier = Modifier
                    .size(width = 144.dp, height = 86.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                AsyncImage(
                    model = coverReq,
                    contentDescription = video.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )

                // Top-left quality badge
                if (video.qualityDesc.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(4.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color.Black.copy(alpha = 0.65f))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    ) {
                        Text(video.qualityDesc, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Medium)
                    }
                }

                // Bottom-right duration pill
                if (video.durationSec > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(4.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color.Black.copy(alpha = 0.7f))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    ) {
                        Text(FormatUtils.formatDuration(video.durationSec), color = Color.White, fontSize = 10.sp)
                    }
                }

                // Bottom thin watch-progress bar (just like Bilibili offline cache!)
                if (video.lastPlayedPosMs > 2000L && video.durationSec > 0) {
                    val watchPct = (video.lastPlayedPosMs.toFloat() / (video.durationSec * 1000f)).coerceIn(0f, 1f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(watchPct)
                            .height(3.dp)
                            .align(Alignment.BottomStart)
                            .background(BiliPink)
                    )
                }
            }

            Spacer(Modifier.width(10.dp))

            // Right details
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = video.title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 19.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Outlined.Person,
                        contentDescription = null,
                        modifier = Modifier.size(13.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(
                        text = video.ownerName.ifBlank { video.bvid },
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Outlined.ChatBubbleOutline,
                                contentDescription = null,
                                tint = BiliPink,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = "${FormatUtils.formatCount(video.cachedCommentCount)}评",
                                color = BiliPink,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        if (video.totalSizeBytes > 0L) {
                            Text(
                                text = FormatUtils.formatBytes(video.totalSizeBytes),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (!isCompleted && !isActive) {
                            BiliTagPill(
                                text = when (video.status) {
                                    CacheStatus.PAUSED.name -> "已暂停"
                                    CacheStatus.FAILED.name -> "失败"
                                    else -> "待继续"
                                },
                                bgColor = if (video.status == CacheStatus.FAILED.name) Color.Red.copy(alpha = 0.12f)
                                else BiliBlue.copy(alpha = 0.12f),
                                textColor = if (video.status == CacheStatus.FAILED.name) Color.Red else BiliBlue
                            )
                        }
                    }

                    // Action / Overflow Menu
                    Box {
                        IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(26.dp)) {
                            Icon(
                                Icons.Default.MoreVert,
                                contentDescription = "更多操作",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                            if (isActive) {
                                DropdownMenuItem(
                                    text = { Text("暂停缓存") },
                                    leadingIcon = { Icon(Icons.Default.Pause, null) },
                                    onClick = { menuExpanded = false; onPause() }
                                )
                            } else if (!isCompleted) {
                                DropdownMenuItem(
                                    text = { Text("继续缓存") },
                                    leadingIcon = { Icon(Icons.Default.PlayArrow, null) },
                                    onClick = { menuExpanded = false; onResume() }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("增量更新评论区") },
                                leadingIcon = { Icon(Icons.Default.Refresh, null) },
                                onClick = { menuExpanded = false; onUpdateComments() }
                            )
                            val isAudioOnly = video.videoFilePath.isBlank() && video.audioFilePath.isNotBlank()
                            if (!isAudioOnly) {
                                DropdownMenuItem(
                                    text = { Text("导出合成 MP4 视频") },
                                    leadingIcon = { Icon(Icons.Default.MovieCreation, null, tint = BiliPink) },
                                    onClick = { menuExpanded = false; onExportMp4() }
                                )
                            }
                            if (video.audioFilePath.isNotBlank()) {
                                DropdownMenuItem(
                                    text = { Text("导出音频文件") },
                                    leadingIcon = { Icon(Icons.Default.AudioFile, null, tint = BiliPink) },
                                    onClick = { menuExpanded = false; onExportAudio() }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("导出离线包 (.bilicache)") },
                                leadingIcon = { Icon(Icons.Default.IosShare, null) },
                                onClick = { menuExpanded = false; onExport() }
                            )
                            DropdownMenuItem(
                                text = { Text("删除缓存", color = Color.Red) },
                                leadingIcon = { Icon(Icons.Default.Delete, null, tint = Color.Red) },
                                onClick = { menuExpanded = false; onDelete() }
                            )
                        }
                    }
                }
            }
        }

        // Live download progress bar (when actively caching or paused/failed)
        if (isActive || !isCompleted) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayMsg,
                        fontSize = 11.sp,
                        color = if (video.status == CacheStatus.FAILED.name && !isActive) Color.Red else BiliPink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { displayProgress.coerceIn(0f, 1f) },
                        color = BiliPink,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                    )
                }
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.clickable {
                        if (isActive) onPause() else onResume()
                    }
                ) {
                    Text(
                        text = if (isActive) "暂停" else "继续",
                        color = BiliPink,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}
