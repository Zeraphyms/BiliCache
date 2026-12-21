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
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import com.bilicache.app.data.cache.AudioFormatPlanner
import com.bilicache.app.data.cache.Mp4ExportProgress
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
import java.io.File
import java.io.IOException

private data class AudioExportSource(
    val bvid: String,
    val title: String,
    val page: Int? = null,
    val partTitle: String? = null,
    val partLabel: String? = null,
    val audioFilePath: String,
    val fileName: String,
    val mimeType: String
)

private data class CompletedAudioInfo(
    val uri: Uri,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val locationLabel: String
)

@Stable
class AudioExportController(
    private val launchForVideo: (video: CachedVideoEntity) -> Unit
) {
    fun exportAudio(video: CachedVideoEntity) = launchForVideo(video)
}

@Composable
fun rememberAudioExportController(container: AppContainer): AudioExportController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var partPickerSources by remember { mutableStateOf<List<AudioExportSource>?>(null) }
    var destChooserSource by remember { mutableStateOf<AudioExportSource?>(null) }
    var pendingSafSource by remember { mutableStateOf<AudioExportSource?>(null) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var completedInfo by remember { mutableStateOf<CompletedAudioInfo?>(null) }
    val progressFlow = remember { MutableStateFlow(Mp4ExportProgress("", 0f)) }
    val progressState by progressFlow.collectAsState()

    fun runExportToUri(
        source: AudioExportSource,
        targetUri: Uri,
        locationLabel: String,
        onFinally: suspend () -> Unit = {}
    ) {
        activeJob?.cancel()
        progressFlow.value = Mp4ExportProgress("正在准备导出音频...", 0.05f)
        lateinit var launched: Job
        launched = scope.launch {
            try {
                val srcFile = File(source.audioFilePath)
                if (!srcFile.exists() || srcFile.length() == 0L) {
                    throw IOException("本地音频文件不存在或为空")
                }
                val outStream = context.contentResolver.openOutputStream(targetUri)
                    ?: throw IOException("无法打开目标文件写入流")
                outStream.use { stream ->
                    container.mp4ExportManager.streamFileToOutput(
                        srcFile = srcFile,
                        outputStream = stream,
                        baseFraction = 0.05f,
                        endFraction = 0.98f,
                        onProgress = { p -> progressFlow.value = p }
                    )
                }
                onFinally()
                progressFlow.value = Mp4ExportProgress("导出完成", 1f)
                completedInfo = CompletedAudioInfo(
                    uri = targetUri,
                    fileName = source.fileName,
                    mimeType = source.mimeType,
                    sizeBytes = srcFile.length(),
                    locationLabel = locationLabel
                )
            } catch (_: CancellationException) {
                runCatching { context.contentResolver.delete(targetUri, null, null) }
                Toast.makeText(context, "已取消导出音频", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                runCatching { context.contentResolver.delete(targetUri, null, null) }
                Toast.makeText(context, "导出音频失败：${e.message ?: "未知错误"}", Toast.LENGTH_LONG).show()
            } finally {
                if (activeJob == launched) activeJob = null
            }
        }
        activeJob = launched
    }

    fun exportToMusicDir(source: AudioExportSource) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            Toast.makeText(context, "Android 9 及以下请选择「另存为到指定位置」", Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, source.fileName)
                put(MediaStore.Audio.Media.MIME_TYPE, source.mimeType)
                put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/BiliCache")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri = runCatching {
                context.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            }.getOrNull()
            if (uri == null) {
                Toast.makeText(context, "无法创建音乐文件，请改用「另存为」", Toast.LENGTH_LONG).show()
                return@launch
            }
            runExportToUri(
                source = source,
                targetUri = uri,
                locationLabel = "系统音乐目录 / Music / BiliCache",
                onFinally = {
                    val doneValues = ContentValues().apply {
                        put(MediaStore.Audio.Media.IS_PENDING, 0)
                    }
                    context.contentResolver.update(uri, doneValues, null, null)
                }
            )
        }
    }

    val createAudioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri: Uri? ->
        val src = pendingSafSource
        pendingSafSource = null
        if (uri != null && src != null) {
            runExportToUri(source = src, targetUri = uri, locationLabel = "所选文件夹")
        }
    }

    partPickerSources?.let { sources ->
        AlertDialog(
            onDismissRequest = { partPickerSources = null },
            title = { Text("选择要导出的分P音频", fontWeight = FontWeight.Bold, fontSize = 15.sp) },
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
                        if (idx < sources.lastIndex) HorizontalDivider(thickness = 0.5.dp)
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { partPickerSources = null }) { Text("取消") }
            }
        )
    }

    destChooserSource?.let { src ->
        AlertDialog(
            onDismissRequest = { destChooserSource = null },
            title = { Text("导出音频文件", fontWeight = FontWeight.Bold, fontSize = 15.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = src.fileName,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    destChooserSource = null
                                    exportToMusicDir(src)
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.AudioFile, contentDescription = null, tint = BiliPink, modifier = Modifier.size(22.dp))
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text("保存到音乐目录（推荐）", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = BiliPink)
                                    Text("存入 Music/BiliCache，方便播放器扫描", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                                destChooserSource = null
                                pendingSafSource = src
                                createAudioLauncher.launch(src.fileName)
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
                TextButton(onClick = { destChooserSource = null }) { Text("取消") }
            }
        )
    }

    if (activeJob != null) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("正在导出音频", fontWeight = FontWeight.Bold, fontSize = 15.sp) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(progressState.message.ifBlank { "处理中..." }, fontSize = 13.sp)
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
                TextButton(onClick = { activeJob?.cancel() }) { Text("取消", color = Color.Gray) }
            }
        )
    }

    completedInfo?.let { info ->
        AlertDialog(
            onDismissRequest = { completedInfo = null },
            title = { Text("音频导出成功", fontWeight = FontWeight.Bold, fontSize = 15.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("文件名：${info.fileName}", fontSize = 13.sp)
                    Text("大小：${FormatUtils.formatBytes(info.sizeBytes)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("位置：${info.locationLabel}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        runCatching {
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = info.mimeType
                                putExtra(Intent.EXTRA_STREAM, info.uri)
                                putExtra(Intent.EXTRA_SUBJECT, info.fileName)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(shareIntent, "分享音频文件"))
                        }.onFailure {
                            Toast.makeText(context, "无法唤起系统分享", Toast.LENGTH_SHORT).show()
                        }
                        completedInfo = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BiliPink)
                ) {
                    Text("立即分享", color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { completedInfo = null }) { Text("完成") }
            }
        )
    }

    return remember(container, createAudioLauncher) {
        AudioExportController { video ->
            scope.launch {
                val sources = withContext(Dispatchers.IO) {
                    val pages: List<CachedPageEntity> = container.database.videoDao().getPages(video.bvid)
                    val readyPages = pages.filter {
                        it.audioFilePath.isNotBlank() && File(it.audioFilePath).let { f -> f.exists() && f.length() > 0L }
                    }
                    fun makeSource(path: String, page: Int?, partTitle: String?, partLabel: String?): AudioExportSource {
                        val fallbackExt = when {
                            container.audioTranscoder.probeAudioMime(File(path))?.contains("flac", ignoreCase = true) == true -> "flac"
                            else -> "m4a"
                        }
                        val name = AudioFormatPlanner.buildExportFileName(
                            title = video.title,
                            bvid = video.bvid,
                            page = page,
                            partTitle = partTitle,
                            audioFilePath = path,
                            fallbackExt = fallbackExt
                        )
                        return AudioExportSource(
                            bvid = video.bvid,
                            title = video.title,
                            page = page,
                            partTitle = partTitle,
                            partLabel = partLabel,
                            audioFilePath = path,
                            fileName = name,
                            mimeType = AudioFormatPlanner.resolveMimeTypeByFileName(name)
                        )
                    }
                    when {
                        readyPages.isNotEmpty() -> {
                            val multi = readyPages.size > 1
                            readyPages.map { p ->
                                makeSource(
                                    path = p.audioFilePath,
                                    page = if (multi) p.page else null,
                                    partTitle = if (multi) p.partTitle else null,
                                    partLabel = if (multi) "P${p.page} ${p.partTitle}" else null
                                )
                            }
                        }
                        video.audioFilePath.isNotBlank() && File(video.audioFilePath).let { it.exists() && it.length() > 0L } -> {
                            listOf(makeSource(video.audioFilePath, null, null, null))
                        }
                        else -> emptyList()
                    }
                }
                when {
                    sources.isEmpty() -> Toast.makeText(context, "该条目暂无独立音频文件可导出", Toast.LENGTH_SHORT).show()
                    sources.size == 1 -> destChooserSource = sources.first()
                    else -> partPickerSources = sources
                }
            }
        }
    }
}
