package com.bilicache.app.ui.comments

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size
import com.bilicache.app.data.cache.MediaCacheManager
import com.bilicache.app.data.model.CommentPicture
import com.bilicache.app.ui.components.BiliFanMedalBadge
import com.bilicache.app.ui.components.BiliLevelBadge
import com.bilicache.app.ui.components.BiliTagPill
import com.bilicache.app.ui.components.BiliUpBadge
import com.bilicache.app.ui.components.buildThumbRequest
import com.bilicache.app.ui.components.resolveImageModel
import com.bilicache.app.ui.theme.BiliBlue
import com.bilicache.app.ui.theme.BiliPink
import com.bilicache.app.util.FormatUtils
import com.bilicache.app.util.RichToken
import java.io.File

enum class CommentSortMode { HOT, TIME }
enum class CommentFilterMode { ALL, UP_ONLY, WITH_IMAGES, UP_LIKED }

@Composable
fun CommentSectionTab(
    snapshot: CommentListSnapshot,
    totalReplyCountRemote: Int,
    sortMode: CommentSortMode,
    onToggleSort: () -> Unit,
    onTimestampClick: (Long) -> Unit,
    onOpenSubReplies: (CommentUiItem) -> Unit,
    onOpenImageGallery: (List<CommentPicture>, Int) -> Unit,
    onIncrementalRefresh: () -> Unit
) {
    var searchVisible by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var filterMode by remember { mutableStateOf(CommentFilterMode.ALL) }

    val mainItems = snapshot.mainItems
    val filteredComments = remember(mainItems, searchQuery, filterMode) {
        val q = searchQuery.trim().lowercase()
        if (filterMode == CommentFilterMode.ALL && q.isEmpty()) {
            mainItems
        } else {
            mainItems.filter { item ->
                val c = item.entity
                val passFilter = when (filterMode) {
                    CommentFilterMode.ALL -> true
                    CommentFilterMode.UP_ONLY -> c.isUpOwner
                    CommentFilterMode.WITH_IMAGES -> item.pictures.isNotEmpty()
                    CommentFilterMode.UP_LIKED -> c.isUpLiked
                }
                if (!passFilter) false
                else if (q.isEmpty()) true
                else item.searchKeyLower.contains(q)
            }
        }
    }

    val dividerColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .graphicsLayer(),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item(key = "comment_header", contentType = "header") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (sortMode == CommentSortMode.HOT) "热门评论" else "最新评论",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                searchVisible = !searchVisible
                                if (!searchVisible) searchQuery = ""
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                Icons.Default.Search,
                                contentDescription = "搜索离线评论",
                                tint = if (searchVisible) BiliPink else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onToggleSort() }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.Sort,
                                contentDescription = "切换排序",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = if (sortMode == CommentSortMode.HOT) "按热度" else "按时间",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (searchVisible) {
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("离线搜索评论内容、用户名或IP属地...", fontSize = 13.sp) },
                        singleLine = true,
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(Icons.Default.Close, contentDescription = "清空", modifier = Modifier.size(18.dp))
                                }
                            }
                        },
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            CommentFilterMode.ALL to "全部",
                            CommentFilterMode.UP_ONLY to "只看UP",
                            CommentFilterMode.WITH_IMAGES to "带图",
                            CommentFilterMode.UP_LIKED to "UP赞过"
                        ).forEach { (mode, label) ->
                            FilterChip(
                                selected = filterMode == mode,
                                onClick = { filterMode = mode },
                                label = { Text(label, fontSize = 11.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = BiliPink
                                )
                            )
                        }
                    }
                }
            }
        }

        if (filteredComments.isEmpty()) {
            item(key = "empty_comments", contentType = "empty") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp, horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = if (mainItems.isEmpty()) "暂无已缓存评论" else "没有匹配的离线评论",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 14.sp
                    )
                    if (mainItems.isEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "点击这里联网增量拉取评论区",
                            color = BiliPink,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.clickable { onIncrementalRefresh() }
                        )
                    }
                }
            }
        } else {
            items(
                items = filteredComments,
                key = { it.entity.rpid },
                contentType = { "comment_card" }
            ) { item ->
                val openSub = remember(item, onOpenSubReplies) { { onOpenSubReplies(item) } }
                CommentCard(
                    item = item,
                    onTimestampClick = onTimestampClick,
                    onOpenSubReplies = openSub,
                    onOpenImageGallery = onOpenImageGallery,
                    bottomDividerColor = dividerColor
                )
            }

            item(key = "comment_footer", contentType = "footer") {
                val totalLocal = snapshot.totalCachedCount
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "已离线缓存 $totalLocal 条评论" +
                            if (totalReplyCountRemote > totalLocal) "（原视频共约 ${FormatUtils.formatCount(totalReplyCountRemote)} 条）" else " · 已到底部",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "增量更新最新评论",
                        fontSize = 12.sp,
                        color = BiliPink,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clickable { onIncrementalRefresh() }
                    )
                }
            }
        }
    }
}

@Composable
fun CommentCard(
    item: CommentUiItem,
    onTimestampClick: (Long) -> Unit,
    onOpenSubReplies: () -> Unit,
    onOpenImageGallery: (List<CommentPicture>, Int) -> Unit,
    isDetailRoot: Boolean = false,
    bottomDividerColor: Color = Color.Unspecified
) {
    val context = LocalContext.current
    val comment = item.entity
    val avatarRequest = remember(item.avatarModel) { buildThumbRequest(context, item.avatarModel, 96) }
    val pendantRequest = remember(item.pendantModel) { buildThumbRequest(context, item.pendantModel, 120) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !isDetailRoot && comment.rootRpid == 0L) { onOpenSubReplies() }
            .then(
                if (bottomDividerColor != Color.Unspecified) {
                    Modifier.drawBehind {
                        val stroke = 0.5.dp.toPx()
                        val y = size.height - stroke * 0.5f
                        drawLine(
                            color = bottomDividerColor,
                            start = Offset(60.dp.toPx(), y),
                            end = Offset(size.width, y),
                            strokeWidth = stroke
                        )
                    }
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top
    ) {
        // Avatar + optional Bilibili pendant overlay
        Box(
            modifier = Modifier.size(42.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                if (avatarRequest != null) {
                    AsyncImage(
                        model = avatarRequest,
                        contentDescription = comment.uname,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        text = comment.uname.take(1).ifBlank { "B" },
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (pendantRequest != null) {
                AsyncImage(
                    model = pendantRequest,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(44.dp)
                )
            }
        }

        Spacer(Modifier.width(8.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = comment.uname.ifBlank { "哔哩用户" },
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (comment.vipType >= 2) BiliPink else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                BiliLevelBadge(level = comment.level, isSenior = comment.isSeniorMember)
                if (comment.isUpOwner) {
                    BiliUpBadge()
                }
                if (comment.fanMedalName.isNotBlank()) {
                    BiliFanMedalBadge(
                        name = comment.fanMedalName,
                        level = comment.fanMedalLevel,
                        colorInt = comment.fanMedalColor
                    )
                }
            }

            if (item.metaText.isNotBlank()) {
                Text(
                    text = item.metaText,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                )
            }

            Spacer(Modifier.height(6.dp))

            if (comment.isTop) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(bottom = 4.dp)
                ) {
                    BiliTagPill(
                        text = "置顶",
                        bgColor = MaterialTheme.colorScheme.primaryContainer,
                        textColor = BiliPink,
                        borderColor = BiliPink.copy(alpha = 0.6f)
                    )
                }
            }

            RichCommentText(
                rpid = comment.rpid,
                tokens = item.tokens,
                emoteModels = item.emoteModels,
                hasBigEmote = item.hasBigEmote,
                maxLinesCollapsed = if (isDetailRoot) Int.MAX_VALUE else 6,
                onTimestampClick = onTimestampClick
            )

            if (item.pictures.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                CommentPictureGrid(
                    pictures = item.pictures,
                    pictureModels = item.pictureModels,
                    onClickPicture = { idx -> onOpenImageGallery(item.pictures, idx) }
                )
            }

            Spacer(Modifier.height(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Outlined.ThumbUp,
                        contentDescription = "赞",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = item.formattedLikes,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (comment.rootRpid == 0L) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { onOpenSubReplies() }
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ChatBubbleOutline,
                            contentDescription = "回复",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                        val countDisplay = maxOf(comment.rcount, item.cachedSubReplyCount)
                        if (countDisplay > 0) {
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = FormatUtils.formatCount(countDisplay),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                if (comment.isUpLiked) {
                    BiliTagPill(
                        text = "UP主觉得很赞",
                        bgColor = MaterialTheme.colorScheme.surfaceVariant,
                        textColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (comment.isUpReplied && !isDetailRoot && comment.rootRpid == 0L) {
                    BiliTagPill(
                        text = "UP主回复过",
                        bgColor = MaterialTheme.colorScheme.surfaceVariant,
                        textColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Sub-Reply Preview Box
            if (!isDetailRoot && comment.rootRpid == 0L && (item.previewSubReplies.isNotEmpty() || comment.rcount > 0)) {
                Spacer(Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f))
                        .clickable { onOpenSubReplies() }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    item.previewSubReplies.forEach { sub ->
                        PreviewSubReplyLine(sub = sub)
                    }
                    val totalDisplay = maxOf(comment.rcount, item.cachedSubReplyCount)
                    Text(
                        text = if (item.cachedSubReplyCount > 0 && item.cachedSubReplyCount < comment.rcount) {
                            "共 ${FormatUtils.formatCount(totalDisplay)} 条回复（已缓存 ${item.cachedSubReplyCount} 条） >"
                        } else {
                            "共 ${FormatUtils.formatCount(totalDisplay)} 条回复 >"
                        },
                        fontSize = 12.sp,
                        color = BiliBlue,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewSubReplyLine(sub: SubReplyPreviewUi) {
    val context = LocalContext.current
    val inlineContent = remember(sub.rpid, sub.emoteModels) {
        if (sub.emoteModels.isEmpty()) emptyMap()
        else {
            val map = LinkedHashMap<String, InlineTextContent>(sub.emoteModels.size)
            sub.emoteModels.forEachIndexed { idx, model ->
                val req = buildThumbRequest(context, model, 64)
                map["se_$idx"] = InlineTextContent(
                    Placeholder(
                        width = 16.sp,
                        height = 16.sp,
                        placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter
                    )
                ) {
                    AsyncImage(
                        model = req,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            map
        }
    }
    val annotated = remember(sub.rpid, sub.tokens) {
        buildAnnotatedString {
            withStyle(SpanStyle(color = BiliBlue, fontWeight = FontWeight.Medium)) {
                append(sub.uname)
            }
            if (sub.isUpOwner) {
                withStyle(SpanStyle(color = BiliPink, fontWeight = FontWeight.Bold)) {
                    append("[UP]")
                }
            }
            append("：")
            var eIdx = 0
            for (token in sub.tokens) {
                when (token) {
                    is RichToken.Plain -> append(token.text)
                    is RichToken.Mention -> withStyle(SpanStyle(color = BiliBlue)) { append(token.text) }
                    is RichToken.Timestamp -> withStyle(SpanStyle(color = BiliBlue)) { append(token.label) }
                    is RichToken.Emote -> {
                        appendInlineContent("se_${eIdx++}", token.emote.text.ifBlank { "\uFFFD" })
                    }
                }
            }
        }
    }
    Text(
        text = annotated,
        inlineContent = inlineContent,
        fontSize = 12.sp,
        lineHeight = 18.sp,
        maxLines = 2,
        overflow = if (inlineContent.isEmpty()) TextOverflow.Ellipsis else TextOverflow.Clip,
        color = MaterialTheme.colorScheme.onBackground
    )
}

@Composable
fun RichCommentText(
    rpid: Long,
    tokens: List<RichToken>,
    emoteModels: List<Any?>,
    hasBigEmote: Boolean,
    maxLinesCollapsed: Int = 6,
    onTimestampClick: (Long) -> Unit
) {
    val context = LocalContext.current
    var expanded by remember(rpid) { mutableStateOf(false) }
    var hasOverflow by remember(rpid) { mutableStateOf(false) }

    val inlineContent = remember(rpid, emoteModels) {
        if (emoteModels.isEmpty()) emptyMap()
        else {
            val map = LinkedHashMap<String, InlineTextContent>(emoteModels.size)
            var eIdx = 0
            for (token in tokens) {
                if (token is RichToken.Emote) {
                    val idx = eIdx++
                    val isBig = token.emote.size >= 2
                    val sizeSp = if (isBig) 40.sp else 20.sp
                    val sizeDp = if (isBig) 40.dp else 20.dp
                    val px = if (isBig) 144 else 72
                    val req = buildThumbRequest(context, emoteModels.getOrNull(idx), px)
                    map["em_$idx"] = InlineTextContent(
                        Placeholder(
                            width = sizeSp,
                            height = sizeSp,
                            placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter
                        )
                    ) {
                        AsyncImage(
                            model = req,
                            contentDescription = token.emote.text,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(sizeDp)
                        )
                    }
                }
            }
            map
        }
    }

    val textColor = MaterialTheme.colorScheme.onBackground
    val annotated = remember(rpid, tokens, textColor) {
        buildAnnotatedString {
            var eIdx = 0
            for (token in tokens) {
                when (token) {
                    is RichToken.Plain -> append(token.text)
                    is RichToken.Emote -> {
                        appendInlineContent("em_${eIdx++}", token.emote.text.ifBlank { "\uFFFD" })
                    }
                    is RichToken.Mention -> withStyle(SpanStyle(color = BiliBlue)) {
                        append(token.text)
                    }
                    is RichToken.Timestamp -> {
                        withLink(
                            LinkAnnotation.Clickable(
                                tag = "ts_${token.timeMs}",
                                styles = TextLinkStyles(
                                    style = SpanStyle(color = BiliBlue, fontWeight = FontWeight.Medium)
                                ),
                                linkInteractionListener = { onTimestampClick(token.timeMs) }
                            )
                        ) {
                            append("▶ ${token.label}")
                        }
                    }
                }
            }
        }
    }

    Column {
        Text(
            text = annotated,
            inlineContent = inlineContent,
            fontSize = 14.sp,
            lineHeight = if (hasBigEmote) 44.sp else 21.sp,
            color = textColor,
            maxLines = if (expanded) Int.MAX_VALUE else maxLinesCollapsed,
            overflow = if (inlineContent.isEmpty()) TextOverflow.Ellipsis else TextOverflow.Clip,
            onTextLayout = { layout ->
                if (!expanded && hasOverflow != layout.hasVisualOverflow) {
                    hasOverflow = layout.hasVisualOverflow
                }
            }
        )

        if (hasOverflow || expanded) {
            Text(
                text = if (expanded) "收起" else "展开",
                color = BiliBlue,
                fontSize = 13.sp,
                modifier = Modifier
                    .padding(top = 3.dp)
                    .clickable { expanded = !expanded }
            )
        }
    }
}

internal data class PictureBoxSizeDp(
    val widthDp: Float,
    val heightDp: Float,
    val isLongImage: Boolean
)

internal fun computeSinglePictureBoxDp(widthPx: Int, heightPx: Int): PictureBoxSizeDp {
    if (widthPx <= 0 || heightPx <= 0) {
        return PictureBoxSizeDp(widthDp = 180f, heightDp = 150f, isLongImage = false)
    }
    val rawRatio = (widthPx.toFloat() / heightPx.toFloat()).takeIf { it.isFinite() && it > 0f } ?: 1.2f
    val isLong = heightPx.toFloat() > widthPx.toFloat() * 2.2f
    return if (rawRatio >= 1f) {
        val clamped = rawRatio.coerceAtMost(2.0f)
        val w = 200f
        val h = (w / clamped).coerceIn(100f, 200f)
        PictureBoxSizeDp(widthDp = w, heightDp = h, isLongImage = false)
    } else {
        val clamped = rawRatio.coerceIn(0.55f, 1.0f)
        val h = 210f
        val w = (h * clamped).coerceIn(115f, 200f)
        PictureBoxSizeDp(widthDp = w, heightDp = h, isLongImage = isLong)
    }
}

@Composable
private fun CommentPictureGrid(
    pictures: List<CommentPicture>,
    pictureModels: List<Any?>,
    onClickPicture: (Int) -> Unit
) {
    val context = LocalContext.current
    if (pictures.size == 1) {
        val pic = pictures.first()
        val boxSize = remember(pic.width, pic.height) {
            computeSinglePictureBoxDp(pic.width, pic.height)
        }
        val req = remember(pictureModels.firstOrNull()) {
            buildThumbRequest(context, pictureModels.firstOrNull(), 540, 540)
        }
        Box(
            modifier = Modifier
                .size(width = boxSize.widthDp.dp, height = boxSize.heightDp.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable { onClickPicture(0) }
        ) {
            AsyncImage(
                model = req,
                contentDescription = "评论配图",
                contentScale = ContentScale.Crop,
                alignment = if (boxSize.isLongImage) Alignment.TopCenter else Alignment.Center,
                modifier = Modifier.fillMaxSize()
            )
            if (boxSize.isLongImage) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(5.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Black.copy(alpha = 0.65f))
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Text("长图", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    } else {
        val rows = remember(pictures) { pictures.chunked(3) }
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            rows.forEachIndexed { rIdx, rowPics ->
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    rowPics.forEachIndexed { cIdx, pic ->
                        val flatIdx = rIdx * 3 + cIdx
                        val model = pictureModels.getOrNull(flatIdx)
                        val req = remember(model) { buildThumbRequest(context, model, 280, 280) }
                        val isLong = pic.width > 0 && pic.height.toFloat() > pic.width.toFloat() * 2.2f
                        Box(
                            modifier = Modifier
                                .size(86.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { onClickPicture(flatIdx) }
                        ) {
                            AsyncImage(
                                model = req,
                                contentDescription = "评论配图",
                                contentScale = ContentScale.Crop,
                                alignment = if (isLong) Alignment.TopCenter else Alignment.Center,
                                modifier = Modifier.fillMaxSize()
                            )
                            if (isLong) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(3.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(Color.Black.copy(alpha = 0.65f))
                                        .padding(horizontal = 4.dp, vertical = 0.5.dp)
                                ) {
                                    Text("长图", color = Color.White, fontSize = 9.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SubReplyDetailPanel(
    rootItem: CommentUiItem,
    subReplyItems: List<CommentUiItem>,
    sortByHot: Boolean,
    onToggleSort: () -> Unit,
    onTimestampClick: (Long) -> Unit,
    onOpenImageGallery: (List<CommentPicture>, Int) -> Unit,
    onClose: () -> Unit
) {
    val rootComment = rootItem.entity
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "评论详情",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (sortByHot) "按热度" else "按时间",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onToggleSort() }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                    IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "关闭评论详情", modifier = Modifier.size(20.dp))
                    }
                }
            }
            HorizontalDivider(thickness = 0.6.dp)

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(),
                contentPadding = PaddingValues(bottom = 28.dp)
            ) {
                item(key = "root_${rootComment.rpid}", contentType = "root") {
                    CommentCard(
                        item = rootItem,
                        onTimestampClick = onTimestampClick,
                        onOpenSubReplies = {},
                        onOpenImageGallery = onOpenImageGallery,
                        isDetailRoot = true
                    )
                }

                item(key = "sep", contentType = "sep") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    )
                    Text(
                        text = "相关回复共 ${maxOf(rootComment.rcount, subReplyItems.size)} 条" +
                            if (subReplyItems.size < rootComment.rcount) "（已离线缓存 ${subReplyItems.size} 条）" else "",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }

                items(
                    items = subReplyItems,
                    key = { it.entity.rpid },
                    contentType = { "sub_reply" }
                ) { subItem ->
                    CommentCard(
                        item = subItem,
                        onTimestampClick = onTimestampClick,
                        onOpenSubReplies = {},
                        onOpenImageGallery = onOpenImageGallery,
                        isDetailRoot = true
                    )
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                        modifier = Modifier.padding(start = 60.dp)
                    )
                }

                if (subReplyItems.isEmpty()) {
                    item(key = "no_sub", contentType = "empty") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("暂无已缓存的子回复", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FullScreenImageViewerDialog(
    pictures: List<CommentPicture>,
    initialIndex: Int,
    mediaCache: MediaCacheManager,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val pagerState = rememberPagerState(initialPage = initialIndex.coerceIn(0, (pictures.size - 1).coerceAtLeast(0))) {
        pictures.size
    }
    var pagerScrollEnabled by remember { mutableStateOf(true) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = pagerScrollEnabled,
                modifier = Modifier.fillMaxSize()
            ) { page ->
                val pic = pictures[page]
                val model = remember(pic.url) { resolveImageModel(null, pic.url, mediaCache) }
                FullScreenZoomablePage(
                    model = model,
                    initialWidthPx = pic.width,
                    initialHeightPx = pic.height,
                    onZoomStateChanged = { zoomed ->
                        if (pagerState.currentPage == page) {
                            pagerScrollEnabled = !zoomed
                        }
                    },
                    onSingleTap = onDismiss
                )
            }

            // Top bar with subtle dark scrim so counter/save/close stay legible over bright long images
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.65f), Color.Transparent)))
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${pagerState.currentPage + 1} / ${pictures.size}",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Row {
                    IconButton(onClick = {
                        val pic = pictures.getOrNull(pagerState.currentPage)
                        val cachedPath = pic?.let { mediaCache.getCachedPath(it.url) }
                        if (cachedPath != null) {
                            val ok = saveImageFileToGallery(context, File(cachedPath))
                            Toast.makeText(context, if (ok) "已保存到系统相册" else "保存失败", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(context, "图片尚未本地缓存", Toast.LENGTH_SHORT).show()
                        }
                    }) {
                        Icon(Icons.Default.Download, contentDescription = "保存到相册", tint = Color.White)
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "关闭", tint = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun FullScreenZoomablePage(
    model: Any?,
    initialWidthPx: Int,
    initialHeightPx: Int,
    onZoomStateChanged: (Boolean) -> Unit,
    onSingleTap: () -> Unit
) {
    val context = LocalContext.current
    var decodedW by remember(model) { mutableIntStateOf(initialWidthPx) }
    var decodedH by remember(model) { mutableIntStateOf(initialHeightPx) }
    var scale by remember(model) { mutableFloatStateOf(1f) }
    var offset by remember(model) { mutableStateOf(Offset.Zero) }
    val scrollState = rememberScrollState()

    val fullRequest = remember(model) {
        model?.let {
            ImageRequest.Builder(context)
                .data(it)
                .size(Size.ORIGINAL)
                .allowRgb565(false)
                .build()
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(model) {
                detectTapGestures(
                    onTap = { onSingleTap() },
                    onDoubleTap = {
                        if (scale > 1.05f) {
                            scale = 1f
                            offset = Offset.Zero
                            onZoomStateChanged(false)
                        } else {
                            scale = 2.5f
                            offset = Offset.Zero
                            onZoomStateChanged(true)
                        }
                    }
                )
            }
            .pointerInput(model) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressedCount = event.changes.count { it.pressed }
                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()

                        // Only intercept for 2-finger pinch zoom OR panning while zoomed in!
                        // At 1x single-finger, let verticalScroll (long images) & HorizontalPager handle scrolling smoothly!
                        if (pressedCount >= 2 || scale > 1.02f) {
                            val nextScale = (scale * zoomChange).coerceIn(1f, 5f)
                            scale = nextScale
                            if (nextScale <= 1.02f) {
                                scale = 1f
                                offset = Offset.Zero
                                onZoomStateChanged(false)
                            } else {
                                onZoomStateChanged(true)
                                val maxX = (size.width * (nextScale - 1f)) * 0.5f
                                val maxY = (size.height * (nextScale - 1f)) * 0.5f
                                offset = Offset(
                                    x = (offset.x + panChange.x).coerceIn(-maxX, maxX),
                                    y = (offset.y + panChange.y).coerceIn(-maxY, maxY)
                                )
                            }
                            event.changes.forEach { change ->
                                if (change.positionChanged()) change.consume()
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    ) {
        val viewportW = maxWidth
        val viewportH = maxHeight
        val isTallImage = remember(decodedW, decodedH, viewportW, viewportH) {
            if (decodedW > 0 && decodedH > 0 && viewportW.value > 0f && viewportH.value > 0f) {
                val imgAspect = decodedH.toFloat() / decodedW.toFloat()
                val screenAspect = viewportH.value / viewportW.value
                imgAspect > screenAspect * 1.08f
            } else false
        }

        if (isTallImage) {
            // Long vertical image: fill width & scroll natively from top to bottom with full inertia!
            val targetHeightDp = (viewportW.value * (decodedH.toFloat() / decodedW.toFloat())).dp
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(state = scrollState, enabled = scale <= 1.02f)
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y
                    )
            ) {
                AsyncImage(
                    model = fullRequest,
                    contentDescription = "长图原图预览",
                    contentScale = ContentScale.FillWidth,
                    onSuccess = { state ->
                        val s = state.painter.intrinsicSize
                        if (s.width > 0f && s.height > 0f) {
                            decodedW = s.width.toInt()
                            decodedH = s.height.toInt()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(targetHeightDp)
                )
            }
        } else {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(
                    model = fullRequest,
                    contentDescription = "大图预览",
                    contentScale = ContentScale.Fit,
                    onSuccess = { state ->
                        val s = state.painter.intrinsicSize
                        if (s.width > 0f && s.height > 0f) {
                            decodedW = s.width.toInt()
                            decodedH = s.height.toInt()
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = offset.x,
                            translationY = offset.y
                        )
                )
            }
        }
    }
}

private fun saveImageFileToGallery(context: Context, file: File): Boolean {
    if (!file.exists()) return false
    return runCatching {
        val ext = file.extension.ifBlank { "jpg" }
        val mime = when (ext.lowercase()) {
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            else -> "image/jpeg"
        }
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "BiliCache_${System.currentTimeMillis()}.$ext")
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/BiliCache")
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return false
        context.contentResolver.openOutputStream(uri)?.use { out ->
            file.inputStream().use { input -> input.copyTo(out) }
        }
        true
    }.getOrDefault(false)
}
