package com.bilicache.app.ui.components

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bilicache.app.AppContainer
import com.bilicache.app.data.cache.BackupArchiveManager
import com.bilicache.app.data.cache.BackupProgress
import com.bilicache.app.data.cache.BackupSummary
import com.bilicache.app.ui.theme.BiliPink
import com.bilicache.app.util.FormatUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Stable
class BackupTransferController(
    private val launchExportAll: () -> Unit,
    private val launchExportSingle: (bvid: String, title: String) -> Unit,
    private val launchExportMp4: (bvid: String, title: String) -> Unit,
    private val launchImport: () -> Unit
) {
    fun exportAll() = launchExportAll()
    fun exportVideo(bvid: String, title: String) = launchExportSingle(bvid, title)
    fun exportMp4(bvid: String, title: String) = launchExportMp4(bvid, title)
    fun importArchive() = launchImport()
}

@Composable
fun rememberBackupTransferController(
    container: AppContainer,
    onCompleted: (isImport: Boolean, summary: BackupSummary) -> Unit = { _, _ -> }
): BackupTransferController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pendingExportBvid by remember { mutableStateOf<String?>(null) }
    var pendingExportMp4 by remember { mutableStateOf<Pair<String, String>?>(null) }
    var activeTitle by remember { mutableStateOf<String?>(null) }
    val progressFlow = remember { MutableStateFlow(BackupProgress("", 0f)) }
    val progressState by progressFlow.collectAsState()

    val createDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val targetBvid = pendingExportBvid
        scope.launch {
            activeTitle = if (targetBvid == null) "正在导出全部离线数据" else "正在导出视频离线包"
            progressFlow.value = BackupProgress("准备写入归档文件...", 0.02f)
            runCatching {
                val os = context.contentResolver.openOutputStream(uri)
                    ?: throw IllegalStateException("无法打开目标文件写入流")
                os.use { stream ->
                    container.backupManager.exportToStream(
                        bvid = targetBvid,
                        outputStream = stream,
                        onProgress = { p -> progressFlow.value = p }
                    )
                }
            }.onSuccess { summary ->
                activeTitle = null
                Toast.makeText(
                    context,
                    "导出成功：${summary.videoCount} 个视频、${summary.commentCount} 条评论 (${FormatUtils.formatBytes(summary.totalBytes)})",
                    Toast.LENGTH_LONG
                ).show()
                onCompleted(false, summary)
            }.onFailure { e ->
                activeTitle = null
                Toast.makeText(context, "导出失败：${e.message ?: "未知错误"}", Toast.LENGTH_LONG).show()
            }
        }
    }

    val createMp4DocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("video/mp4")
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val pending = pendingExportMp4 ?: return@rememberLauncherForActivityResult
        pendingExportMp4 = null
        scope.launch {
            activeTitle = "正在导出兼容 MP4（H.264）"
            progressFlow.value = BackupProgress("准备合成视频与音频...", 0.02f)
            runCatching {
                container.mediaExportManager.exportVideoToUri(
                    bvid = pending.first,
                    outputUri = uri,
                    onProgress = { p -> progressFlow.value = p }
                )
            }.onSuccess { bytes ->
                activeTitle = null
                Toast.makeText(
                    context,
                    "MP4 导出成功：${FormatUtils.formatBytes(bytes)}（H.264 / AAC）",
                    Toast.LENGTH_LONG
                ).show()
            }.onFailure { e ->
                activeTitle = null
                Toast.makeText(context, "MP4 导出失败：${e.message ?: "设备不支持兼容编码"}", Toast.LENGTH_LONG).show()
            }
        }
    }

    val openDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            activeTitle = "正在导入离线备份包"
            progressFlow.value = BackupProgress("正在读取归档文件...", 0.05f)
            runCatching {
                val input = context.contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("无法读取所选备份文件")
                input.use { stream ->
                    container.backupManager.importFromStream(
                        inputStream = stream,
                        onProgress = { p -> progressFlow.value = p }
                    )
                }
            }.onSuccess { summary ->
                activeTitle = null
                Toast.makeText(
                    context,
                    "导入成功：${summary.videoCount} 个视频、${summary.commentCount} 条评论、${summary.mediaFileCount} 个表情/图片",
                    Toast.LENGTH_LONG
                ).show()
                onCompleted(true, summary)
            }.onFailure { e ->
                activeTitle = null
                Toast.makeText(context, "导入失败：${e.message ?: "文件格式不受支持"}", Toast.LENGTH_LONG).show()
            }
        }
    }

    if (activeTitle != null) {
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            title = { Text(activeTitle.orEmpty(), fontWeight = FontWeight.Bold, fontSize = 15.sp) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = progressState.message.ifBlank { "处理中，请勿关闭应用..." },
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
            }
        )
    }

    return remember(createDocLauncher, createMp4DocLauncher, openDocLauncher) {
        BackupTransferController(
            launchExportAll = {
                pendingExportBvid = null
                val dateStr = SimpleDateFormat("yyyyMMdd_HHmm", Locale.CHINA).format(Date())
                createDocLauncher.launch("BiliCache_全量备份_$dateStr.bilicache")
            },
            launchExportSingle = { bvid, title ->
                pendingExportBvid = bvid
                val safeTitle = BackupArchiveManager.sanitizeFilename(title)
                createDocLauncher.launch("BiliCache_${bvid}_$safeTitle.bilicache")
            },
            launchExportMp4 = { bvid, title ->
                pendingExportMp4 = bvid to title
                val safeTitle = BackupArchiveManager.sanitizeFilename(title)
                createMp4DocLauncher.launch("BiliCache_${bvid}_${safeTitle}_H264.mp4")
            },
            launchImport = {
                openDocLauncher.launch(arrayOf("*/*"))
            }
        )
    }
}
