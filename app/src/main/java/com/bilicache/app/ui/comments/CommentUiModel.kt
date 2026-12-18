package com.bilicache.app.ui.comments

import androidx.compose.runtime.Immutable
import com.bilicache.app.data.cache.MediaCacheManager
import com.bilicache.app.data.db.CachedCommentEntity
import com.bilicache.app.data.model.CommentEmote
import com.bilicache.app.data.model.CommentPicture
import com.bilicache.app.ui.components.resolveImageModel
import com.bilicache.app.util.FormatUtils
import com.bilicache.app.util.RichTextParser
import com.bilicache.app.util.RichToken
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

private val fastCommentJson = Json { ignoreUnknownKeys = true; isLenient = true }
private val emoteListSer = ListSerializer(CommentEmote.serializer())
private val pictureListSer = ListSerializer(CommentPicture.serializer())

@Immutable
data class SubReplyPreviewUi(
    val rpid: Long,
    val uname: String,
    val isUpOwner: Boolean,
    val tokens: List<RichToken>,
    val emoteModels: List<Any?>
)

@Immutable
data class CommentUiItem(
    val entity: CachedCommentEntity,
    val metaText: String,
    val formattedLikes: String,
    val avatarModel: Any?,
    val pendantModel: Any?,
    val tokens: List<RichToken>,
    val emoteModels: List<Any?>,
    val hasBigEmote: Boolean,
    val pictures: List<CommentPicture>,
    val pictureModels: List<Any?>,
    val previewSubReplies: List<SubReplyPreviewUi>,
    val cachedSubReplyCount: Int,
    val searchKeyLower: String,
    val replyTargetName: String? = null
)

@Immutable
data class CommentListSnapshot(
    val mainItems: List<CommentUiItem> = emptyList(),
    val totalCachedCount: Int = 0
)

object CommentUiMapper {

    fun parseEmotes(jsonStr: String): Map<String, CommentEmote> {
        if (jsonStr.length <= 2) return emptyMap()
        return runCatching {
            fastCommentJson.decodeFromString(emoteListSer, jsonStr)
                .filter { it.text.isNotBlank() && it.bestUrl.isNotBlank() }
                .associateBy { it.text }
        }.getOrDefault(emptyMap())
    }

    fun parsePictures(jsonStr: String): List<CommentPicture> {
        if (jsonStr.length <= 2) return emptyList()
        return runCatching {
            fastCommentJson.decodeFromString(pictureListSer, jsonStr)
                .filter { it.url.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    fun mapSingle(
        entity: CachedCommentEntity,
        subReplies: List<CachedCommentEntity>,
        mediaCache: MediaCacheManager,
        nowSec: Long,
        replyTargetName: String? = null
    ): CommentUiItem {
        val emotes = parseEmotes(entity.emotesJson)
        val pictures = parsePictures(entity.picturesJson)

        val rawMessage = if (!replyTargetName.isNullOrBlank() && !entity.message.startsWith("回复 @")) {
            "回复 @$replyTargetName :${entity.message}"
        } else {
            entity.message
        }
        val safeMsg = if (rawMessage.length > 6000) rawMessage.take(6000) + "\n…(评论过长已截断)" else rawMessage
        val tokens = runCatching { RichTextParser.parse(safeMsg, emotes) }
            .getOrDefault(listOf(RichToken.Plain(safeMsg)))

        var hasBig = false
        val emoteModels = ArrayList<Any?>()
        for (t in tokens) {
            if (t is RichToken.Emote) {
                if (t.emote.size >= 2) hasBig = true
                emoteModels.add(resolveImageModel(null, t.emote.bestUrl, mediaCache))
            }
        }

        val picModels = if (pictures.isEmpty()) emptyList() else {
            pictures.map { p -> resolveImageModel(null, p.url, mediaCache) }
        }

        val previews = if (subReplies.isEmpty()) emptyList() else {
            subReplies.take(3).map { sub ->
                val subEmotes = parseEmotes(sub.emotesJson)
                val subSafe = if (sub.message.length > 260) sub.message.take(260) + "…" else sub.message
                val subTokens = runCatching { RichTextParser.parse(subSafe, subEmotes) }
                    .getOrDefault(listOf(RichToken.Plain(subSafe)))
                val subEmoteModels = ArrayList<Any?>()
                for (st in subTokens) {
                    if (st is RichToken.Emote) {
                        subEmoteModels.add(resolveImageModel(null, st.emote.bestUrl, mediaCache))
                    }
                }
                SubReplyPreviewUi(
                    rpid = sub.rpid,
                    uname = sub.uname.ifBlank { "用户" },
                    isUpOwner = sub.isUpOwner,
                    tokens = subTokens,
                    emoteModels = subEmoteModels
                )
            }
        }

        val timeText = FormatUtils.formatCommentTime(entity.ctime, nowSec)
        val metaText = if (entity.location.isNotBlank()) "$timeText  ${entity.location}" else timeText

        return CommentUiItem(
            entity = entity,
            metaText = metaText,
            formattedLikes = if (entity.likeCount > 0) FormatUtils.formatCount(entity.likeCount) else "赞",
            avatarModel = resolveImageModel(entity.avatarLocalPath, entity.avatarUrl, mediaCache),
            pendantModel = resolveImageModel(entity.pendantLocalPath, entity.pendantUrl, mediaCache),
            tokens = tokens,
            emoteModels = emoteModels,
            hasBigEmote = hasBig,
            pictures = pictures,
            pictureModels = picModels,
            previewSubReplies = previews,
            cachedSubReplyCount = subReplies.size,
            searchKeyLower = "${entity.uname}\u0000${entity.location}\u0000${entity.message}".lowercase(),
            replyTargetName = replyTargetName
        )
    }

    fun mapSubRepliesList(
        rootComment: CachedCommentEntity,
        rawSubReplies: List<CachedCommentEntity>,
        sortByHot: Boolean,
        mediaCache: MediaCacheManager
    ): List<CommentUiItem> {
        val nowSec = System.currentTimeMillis() / 1000L
        val sorted = if (sortByHot) rawSubReplies.sortedByDescending { it.likeCount }
        else rawSubReplies.sortedBy { it.ctime }

        val unameByRpid = HashMap<Long, String>(sorted.size + 1)
        unameByRpid[rootComment.rpid] = rootComment.uname
        sorted.forEach { unameByRpid[it.rpid] = it.uname }

        return sorted.map { sub ->
            val targetName = if (sub.parentRpid != 0L && sub.parentRpid != rootComment.rpid) {
                unameByRpid[sub.parentRpid]
            } else null
            mapSingle(sub, emptyList(), mediaCache, nowSec, replyTargetName = targetName)
        }
    }
}
