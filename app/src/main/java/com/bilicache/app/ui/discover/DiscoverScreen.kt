package com.bilicache.app.ui.discover

import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.bilicache.app.AppContainer
import com.bilicache.app.data.model.SearchVideoItem
import com.bilicache.app.ui.components.buildThumbRequest
import com.bilicache.app.ui.theme.BiliPink
import com.bilicache.app.util.BiliUrlParser
import com.bilicache.app.util.FormatUtils
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

@Composable
fun DiscoverScreen(
    container: AppContainer,
    onResolveAndCacheInput: (String) -> Unit
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()

    var inputText by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<SearchVideoItem>>(emptyList()) }
    var currentPage by remember { mutableIntStateOf(1) }
    var lastKeyword by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    fun submitInput(raw: String) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return
        focusManager.clearFocus()
        errorMsg = null

        // Check if input is a BV / av / Bilibili URL / b23.tv share text
        if (BiliUrlParser.parse(trimmed) != null) {
            onResolveAndCacheInput(trimmed)
            return
        }

        // Otherwise perform live Bilibili video search
        scope.launch {
            isLoading = true
            lastKeyword = trimmed
            currentPage = 1
            runCatching {
                container.apiClient.searchVideos(trimmed, page = 1)
            }.onSuccess { list ->
                searchResults = list
                if (list.isEmpty()) errorMsg = "未搜索到相关视频"
            }.onFailure { e ->
                errorMsg = e.message ?: "搜索失败，请检查网络或先登录 B 站账号"
            }
            isLoading = false
        }
    }

    fun loadMore() {
        if (isLoading || lastKeyword.isBlank()) return
        scope.launch {
            isLoading = true
            val nextPage = currentPage + 1
            runCatching {
                container.apiClient.searchVideos(lastKeyword, page = nextPage)
            }.onSuccess { more ->
                if (more.isNotEmpty()) {
                    currentPage = nextPage
                    searchResults = (searchResults + more).distinctBy { it.bvid }
                }
            }.onFailure { e ->
                Toast.makeText(context, e.message ?: "加载更多失败", Toast.LENGTH_SHORT).show()
            }
            isLoading = false
        }
    }

    fun pasteFromClipboard() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
        if (clip.isBlank()) {
            Toast.makeText(context, "剪贴板为空", Toast.LENGTH_SHORT).show()
        } else {
            inputText = clip
            submitInput(clip)
        }
    }

    val pasteButtonPrefs = remember(context.applicationContext) {
        context.applicationContext.getSharedPreferences("discover_ui_prefs", Context.MODE_PRIVATE)
    }
    var pasteButtonPosition by remember {
        if (pasteButtonPrefs.contains("paste_button_x") && pasteButtonPrefs.contains("paste_button_y")) {
            mutableStateOf<Offset?>(
                Offset(
                    pasteButtonPrefs.getFloat("paste_button_x", 1f).coerceIn(0f, 1f),
                    pasteButtonPrefs.getFloat("paste_button_y", 1f).coerceIn(0f, 1f)
                )
            )
        } else {
            mutableStateOf<Offset?>(null)
        }
    }
    var pasteButtonDragging by remember { mutableStateOf(false) }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
        // Bilibili-style top search bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextField(
                value = inputText,
                onValueChange = { inputText = it },
                placeholder = { Text("搜 B 站视频，或粘贴 BV 号 / 分享链接", fontSize = 13.sp, maxLines = 1) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = BiliPink, modifier = Modifier.size(19.dp)) },
                trailingIcon = {
                    if (inputText.isNotEmpty()) {
                        IconButton(onClick = { inputText = "" }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "清空", modifier = Modifier.size(16.dp))
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submitInput(inputText) }),
                shape = RoundedCornerShape(22.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (BiliUrlParser.parse(inputText) != null) "解析" else "搜索",
                color = BiliPink,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { submitInput(inputText) }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            )
        }

        HorizontalDivider(thickness = 0.6.dp)

        // Loading / Error / Results / Guide
        when {
            isLoading && searchResults.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = BiliPink)
                        Spacer(Modifier.height(10.dp))
                        Text("正在搜索 B 站视频...", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            errorMsg != null && searchResults.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(errorMsg.orEmpty(), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(onClick = { submitInput(inputText) }) {
                            Text("重试", color = BiliPink)
                        }
                    }
                }
            }
            searchResults.isEmpty() -> {
                // Clean guide card explaining all 3 ways to cache
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Link, contentDescription = null, tint = BiliPink, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("三种方式一键缓存视频 + 评论区", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            }
                            Text("1. 直接在上方输入关键词，像原版 B 站一样搜视频并点「缓存」", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("2. 粘贴任意 BV 号、av 号、b23.tv 短链或网页链接直接解析", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("3. 在官方 B 站 App 看视频时点「分享 → 更多 → 哔哩缓存」，自动弹出缓存窗", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 88.dp)
                ) {
                    items(searchResults, key = { it.bvid }, contentType = { "search_card" }) { item ->
                        SearchResultRow(
                            item = item,
                            onCacheClick = { onResolveAndCacheInput(item.bvid) }
                        )
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                            modifier = Modifier.padding(horizontal = 14.dp)
                        )
                    }
                    item(key = "load_more") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isLoading) {
                                CircularProgressIndicator(color = BiliPink, modifier = Modifier.size(26.dp))
                            } else {
                                OutlinedButton(
                                    onClick = { loadMore() },
                                    shape = RoundedCornerShape(20.dp)
                                ) {
                                    Text("加载更多结果", color = BiliPink, fontSize = 13.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
        }

        // Keep the paste action in the visible area as the IME animates in and out.
        BoxWithConstraints(modifier = Modifier.fillMaxSize().imePadding()) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val buttonSizePx = with(density) { 56.dp.roundToPx() }
        val edgeGapPx = with(density) { 18.dp.roundToPx() }
        val maxButtonX = (constraints.maxWidth - buttonSizePx).coerceAtLeast(0)
        val maxButtonY = (constraints.maxHeight - buttonSizePx).coerceAtLeast(0)
        val defaultButtonX = (maxButtonX - edgeGapPx).coerceAtLeast(0)
        val defaultButtonY = (maxButtonY - edgeGapPx).coerceAtLeast(0)

        FloatingActionButton(
            onClick = { pasteFromClipboard() },
            shape = CircleShape,
            containerColor = if (pasteButtonDragging) BiliPink else MaterialTheme.colorScheme.primaryContainer,
            contentColor = if (pasteButtonDragging) Color.White else BiliPink,
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset {
                    IntOffset(
                        x = (pasteButtonPosition?.x?.times(maxButtonX) ?: defaultButtonX.toFloat()).roundToInt(),
                        y = (pasteButtonPosition?.y?.times(maxButtonY) ?: defaultButtonY.toFloat()).roundToInt()
                    )
                }
                .size(56.dp)
                .pointerInput(maxButtonX, maxButtonY) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val releasedBeforeDrag = withTimeoutOrNull(2_000L) {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id }
                                    ?: return@withTimeoutOrNull false
                                if (!change.pressed) return@withTimeoutOrNull false
                                if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                                    return@withTimeoutOrNull false
                                }
                            }
                            @Suppress("UNREACHABLE_CODE")
                            false
                        }

                        // A normal tap remains handled by FloatingActionButton. Movement before
                        // the 2-second hold cancels this gesture without entering drag mode.
                        if (releasedBeforeDrag != null) return@awaitEachGesture

                        pasteButtonDragging = true
                        var x = ((pasteButtonPosition?.x?.times(maxButtonX)) ?: defaultButtonX.toFloat())
                            .coerceIn(0f, maxButtonX.toFloat())
                        var y = ((pasteButtonPosition?.y?.times(maxButtonY)) ?: defaultButtonY.toFloat())
                            .coerceIn(0f, maxButtonY.toFloat())
                        pasteButtonPosition = Offset(
                            x = if (maxButtonX == 0) 0f else x / maxButtonX,
                            y = if (maxButtonY == 0) 0f else y / maxButtonY
                        )
                        var released = false
                        try {
                            while (!released) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    change.consume()
                                    released = true
                                } else {
                                    val delta = change.positionChange()
                                    x = (x + delta.x).coerceIn(0f, maxButtonX.toFloat())
                                    y = (y + delta.y).coerceIn(0f, maxButtonY.toFloat())
                                    pasteButtonPosition = Offset(
                                        x = if (maxButtonX == 0) 0f else x / maxButtonX,
                                        y = if (maxButtonY == 0) 0f else y / maxButtonY
                                    )
                                    change.consume()
                                }
                            }
                        } finally {
                            pasteButtonDragging = false
                        }
                        if (released) {
                            pasteButtonPrefs.edit()
                                .putFloat("paste_button_x", pasteButtonPosition?.x ?: 1f)
                                .putFloat("paste_button_y", pasteButtonPosition?.y ?: 1f)
                                .apply()
                        }
                    }
                }
        ) {
            Icon(
                imageVector = Icons.Default.ContentPaste,
                contentDescription = "一键粘贴剪贴板并解析缓存",
                modifier = Modifier.size(24.dp)
            )
        }
        }
    }
}

@Composable
private fun SearchResultRow(
    item: SearchVideoItem,
    onCacheClick: () -> Unit
) {
    val context = LocalContext.current
    val coverReq = remember(item.coverUrl) { buildThumbRequest(context, item.coverUrl, 440, 260) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCacheClick() }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(width = 144.dp, height = 86.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            AsyncImage(
                model = coverReq,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (item.durationText.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Text(item.durationText, color = Color.White, fontSize = 10.sp)
                }
            }
        }

        Spacer(Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                lineHeight = 19.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Person, contentDescription = null, modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(3.dp))
                Text(
                    text = item.author,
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.PlayCircleOutline, contentDescription = null, modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(2.dp))
                        Text(FormatUtils.formatCount(item.playCount), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Subtitles, contentDescription = null, modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(2.dp))
                        Text(FormatUtils.formatCount(item.danmakuCount), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Button(
                    onClick = onCacheClick,
                    colors = ButtonDefaults.buttonColors(containerColor = BiliPink),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.height(28.dp)
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, tint = Color.White, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("缓存", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
