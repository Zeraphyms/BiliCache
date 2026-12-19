package com.bilicache.app.ui.components

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bilicache.app.AppContainer
import com.bilicache.app.data.cache.Mp4ExportMode
import com.bilicache.app.data.cache.Mp4ExportPlanner
import com.bilicache.app.data.cache.Mp4ExportProgress
import com.bilicache.app.data.cache.Mp4ExportResult
import com.bilicache.app.data.cache.Mp4ExportSource
import com.bilicache.app.data.db.CachedPageEntity
import com.bilicache.app.data.db.CachedVideoEntity
import com.bilicache.app.ui.theme.BiliPink
import com.bilicache.app.util.FormatUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

@Stable
class Mp4ExportController(
    private val launchForVideo: (video: CachedVideoEntity) -> Unit,
    private val launchForSource: (source: Mp4ExportSource) -> Unit
) {
    /** Queries cached P pages for [video]; opens page picker if >1 P, then destination chooser. */
    fun exportVideo(video: CachedVideoEntity) = launchForVideo(video)

    /** Directly exports a specific cached source (e.g. currently playing page inside PlayerScreen). */
    fun exportSource(source: Mp4ExportSource) = launchForSource(source)
}

private data class CompletedMp4Info(
    val uri: Uri,
    val result: Mp4ExportResult,
    val locationLabel: String
)

@Composable
fun rememberMp4ExportController(container: AppContainer): Mp4ExportController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var partPickerSources by remember { mutableStateOf<List<Mp4ExportSource>?>(null) }
    var destChooserSource by remember { mutableStateOf<Mp4ExportSource?>(null) }
    var forceCompatibleH264 by remember { mutableStateOf(false) }
    var pendingSafSource by remember { mutableStateOf<Mp4ExportSource?>(null) }
    var pendingSafForceH264 by remember { mutableStateOf(false) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var completedInfo by remember { mutableStateOf<CompletedMp4Info?>(null) }

    val progressFlow = remember { MutableStateFlow(Mp4ExportProgress("", 0f)) }
    val progressState by progressFlow.collectAsState()

    fun runExportToUri(
        source: Mp4ExportSource,
        targetUri: Uri,
        locationLabel: String,
        forceH264: Boolean,
        onFinally: suspend () -> Unit = {}
    ) {
        activeJob?.cancel()
        progressFlow.value = Mp4ExportProgress(
            if (forceH264) "准备兼容转码 H.264 / AAC..." else "准备合成 MP4...",
            0.02f
        )
        lateinit var launched: Job
        launched = scope.launch {
            var tempFile: java.io.File? = null
            try {
                val (file, result) = container.mp4ExportManager.exportToTempMp4(
                    source = source,
                    forceCompatibleH264 = forceH264,
                    onProgress = { p -> progressFlow.value = p }
                )
                tempFile = file

                val outStream = context.contentResolver.openOutputStream(targetUri)
                    ?: throw IOException("无法打开目标视频写入流")
                outStream.use { stream ->
                    container.mp4ExportManager.streamFileToOutput(
                        srcFile = file,
                        outputStream = stream,
                        onProgress = { p -> progressFlow.value = p }
                    )
                }
                onFinally()
                progressFlow.value = Mp4ExportProgress("导出完成", 1f)
                completedInfo = CompletedMp4Info(
                    uri = targetUri,
                    result = result,
                    locationLabel = locationLabel
                )
            } catch (_: CancellationException) {
                runCatching { context.contentResolver.delete(targetUri, null, null) }
                Toast.makeText(context, "已取消导出 MP4", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                runCatching { context.contentResolver.delete(targetUri, null, null) }
                Toast.makeText(context, "导出 MP4 失败：${e.message ?: "未知错误"}", Toast.LENGTH_LONG).show()
            } finally {
                tempFile?.delete()
                if (activeJob == launched) activeJob = null
            }
        }
        activeJob = launched
    }

    fun exportToGallery(source: Mp4ExportSource, forceH264: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            Toast.makeText(context, "Android 9 及以下请选择保存位置", Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch {
            val fileName = Mp4ExportPlanner.buildExportFileName(
                title = source.title,
                bvid = source.bvid,
                page = source.page,
                partTitle = source.partTitle
            )
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/BiliCache")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = runCatching {
                context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            }.getOrNull()
            if (uri == null) {
                Toast.makeText(context, "无法创建相册视频文件，请改用「另存为」", Toast.LENGTH_LONG).show()
                return@launch
            }
            runExportToUri(
                source = source,
                targetUri = uri,
                locationLabel = "系统相册 / Movies / BiliCache",
                forceH264 = forceH264,
                onFinally = {
                    val doneValues = ContentValues().apply {
                        put(MediaStore.Video.Media.IS_PENDING, 0)
                    }
                    context.contentResolver.update(uri, doneValues, null, null)
                }
            )
        }
    }

    val createMp4Launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("video/mp4")
    ) { uri: Uri? ->
        val src = pendingSafSource
        val forceH264 = pendingSafForceH264
        pendingSafSource = null
        if (uri != null && src != null) {
            runExportToUri(source = src, targetUri = uri, locationLabel = "所选文件夹", forceH264 = forceH264)
        }
    }

    // 1. Multi-P picker dialog
    partPickerSources?.let { sources ->
        AlertDialog(
            onDismissRequest = { partPickerSources = null },
            title = { Text("选择要导出的分P", fontWeight = FontWeight.Bold, fontSize = 15.sp) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    sources.forEachIndexed { idx, src ->
                        Text(
                            text = src.partLabel ?: src.title,
                            fontSize = 13.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    partPickerSources = null
                                    destChooserSource = src
                                }
                                .padding(vertical = 10.dp, horizontal = 4.dp)
                        )
                        if (idx < sources.lastIndex) {
                            HorizontalDivider(thickness = 0.5.dp)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { partPickerSources = null }) {
                    Text("取消")
                }
            }
        )
    }

    // 2. Destination chooser dialog (Gallery vs SAF Save As)
    destChooserSource?.let { src ->
        val displayTitle = src.partLabel?.let { "${src.title} ($it)" } ?: src.title
        AlertDialog(
            onDismissRequest = { destChooserSource = null },
            title = { Text("导出合成 MP4 视频", fontWeight = FontWeight.Bold, fontSize = 15.sp) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "默认自动无损极速合成原画质 .mp4；若原视频为 HEVC / AV1 等非通用编码，将自动通过 Media3 转码为全平台兼容的 H.264 / AAC。",
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = displayTitle,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.Medium
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { forceCompatibleH264 = !forceCompatibleH264 }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = forceCompatibleH264,
                            onCheckedChange = { forceCompatibleH264 = it },
                            colors = CheckboxDefaults.colors(checkedColor = BiliPink),
                            modifier = Modifier.size(32.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("强制兼容转码（H.264 / AAC）", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            Text("若极少数播放器或微信无法播放再勾选，耗时略长", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val force = forceCompatibleH264
                                    destChooserSource = null
                                    exportToGallery(src, force)
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.VideoLibrary, contentDescription = null, tint = BiliPink, modifier = Modifier.size(22.dp))
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text("保存到相册（推荐）", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = BiliPink)
                                    Text("存入 Movies/BiliCache，微信/QQ 发视频直接选", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val force = forceCompatibleH264
                                destChooserSource = null
                                pendingSafSource = src
                                pendingSafForceH264 = force
                                val fileName = Mp4ExportPlanner.buildExportFileName(
                                    title = src.title,
                                    bvid = src.bvid,
                                    page = src.page,
                                    partTitle = src.partTitle
                                )
                                createMp4Launcher.launch(fileName)
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text("另存为到指定位置", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Text("自定义目录（下载 / 网盘 / SD 卡）", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { destChooserSource = null }) {
                    Text("取消")
                }
            }
        )
    }

    // 3. Active muxing progress dialog
    if (activeJob != null) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("正在合成导出 MP4", fontWeight = FontWeight.Bold, fontSize = 15.sp) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = progressState.message.ifBlank { "处理中..." },
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(
                        progress = { progressState.fraction.coerceIn(0f, 1f) },
                        color = BiliPink,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { activeJob?.cancel() }) {
                    Text("取消", color = Color.Gray)
                }
            }
        )
    }

    // 4. Completion dialog with instant 1-tap Share
    completedInfo?.let { info ->
        AlertDialog(
            onDismissRequest = { completedInfo = null },
            title = { Text("MP4 导出成功", fontWeight = FontWeight.Bold, fontSize = 15.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val modeText = when (info.result.mode) {
                        Mp4ExportMode.DIRECT_COPY -> "直拷原 MP4（原画质）"
                        Mp4ExportMode.LOSSLESS_REMUX -> "无损合成（原画质，未重编码）"
                        Mp4ExportMode.TRANSCODED_H264_AAC -> "兼容转码（H.264 / AAC）"
                    }
                    Text("文件名：${info.result.fileName}", fontSize = 13.sp)
                    Text("方式：$modeText", fontSize = 12.sp, color = BiliPink)
                    Text("大小：${FormatUtils.formatBytes(info.result.sizeBytes)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("位置：${info.locationLabel}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!info.result.hasAudio) {
                        Text("提示：该视频本地无独立音轨，仅导出了视频画面。", fontSize = 11.sp, color = BiliPink)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        shareExportedMp4(context, info.uri, info.result.fileName)
                        completedInfo = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BiliPink)
                ) {
                    Text("立即分享", color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { completedInfo = null }) {
                    Text("完成")
                }
            }
        )
    }

    return remember(container, createMp4Launcher) {
        Mp4ExportController(
            launchForVideo = { video ->
                scope.launch {
                    val pages: List<CachedPageEntity> = withContext(Dispatchers.IO) {
                        container.database.videoDao().getPages(video.bvid)
                    }
                    val sources = withContext(Dispatchers.IO) {
                        Mp4ExportPlanner.resolveAvailableSources(video, pages)
                    }
                    when {
                        sources.isEmpty() -> Toast.makeText(context, "该视频尚未缓存完本地文件，无法导出 MP4", Toast.LENGTH_SHORT).show()
                        sources.size == 1 -> destChooserSource = sources.first()
                        else -> partPickerSources = sources
                    }
                }
            },
            launchForSource = { source ->
                destChooserSource = source
            }
        )
    }
}

private fun shareExportedMp4(context: Context, uri: Uri, title: String) {
    runCatching {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(shareIntent, "分享 MP4 视频"))
    }.onFailure {
        Toast.makeText(context, "无法唤起系统分享，请在相册中查找该视频", Toast.LENGTH_SHORT).show()
    }
}
