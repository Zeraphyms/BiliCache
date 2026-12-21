package com.bilicache.app.data.model

import kotlinx.serialization.Serializable

@Serializable
data class CommentEmote(
    val text: String,
    val url: String,
    val gifUrl: String = "",
    val size: Int = 1 // 1 = inline small emote, 2 = big sticker
) {
    val bestUrl: String get() = gifUrl.ifBlank { url }
}

@Serializable
data class CommentPicture(
    val url: String,
    val width: Int = 0,
    val height: Int = 0
)

data class BiliUserInfo(
    val isLogin: Boolean = false,
    val mid: Long = 0L,
    val uname: String = "",
    val faceUrl: String = "",
    val level: Int = 0,
    val vipType: Int = 0,
    val vipLabel: String = ""
)

data class QrCodeSession(
    val url: String,
    val qrcodeKey: String
)

enum class QrPollState {
    WAITING_SCAN,
    SCANNED_UNCONFIRMED,
    EXPIRED,
    SUCCESS,
    ERROR
}

data class QrPollResult(
    val state: QrPollState,
    val message: String,
    val cookies: Map<String, String> = emptyMap()
)

data class RemoteVideoPage(
    val cid: Long,
    val page: Int,
    val partTitle: String,
    val durationSec: Int
)

data class RemoteVideoInfo(
    val bvid: String,
    val aid: Long,
    val cid: Long,
    val title: String,
    val desc: String,
    val coverUrl: String,
    val durationSec: Int,
    val pubdate: Long,
    val ownerMid: Long,
    val ownerName: String,
    val ownerFaceUrl: String,
    val viewCount: Long,
    val danmakuCount: Long,
    val replyCount: Long,
    val likeCount: Long,
    val coinCount: Long,
    val favCount: Long,
    val shareCount: Long,
    val pages: List<RemoteVideoPage>
)

data class VideoQualityOption(
    val quality: Int,
    val description: String,
    val displayDesc: String
)

data class PlayStreamInfo(
    val quality: Int,
    val qualityDesc: String,
    val videoUrl: String,
    val videoBackupUrls: List<String> = emptyList(),
    val audioUrl: String? = null,
    val audioBackupUrls: List<String> = emptyList(),
    val isDash: Boolean,
    val supportFormats: List<VideoQualityOption> = emptyList()
)

data class SearchVideoItem(
    val bvid: String,
    val aid: Long,
    val title: String,
    val author: String,
    val coverUrl: String,
    val playCount: Long,
    val danmakuCount: Long,
    val durationText: String,
    val pubdate: Long
)

data class RemoteComment(
    val rpid: Long,
    val oid: Long,
    val rootRpid: Long,
    val parentRpid: Long,
    val mid: Long,
    val uname: String,
    val sex: String,
    val avatarUrl: String,
    val pendantUrl: String,
    val level: Int,
    val isSeniorMember: Boolean,
    val vipType: Int,
    val vipLabelText: String,
    val fanMedalName: String,
    val fanMedalLevel: Int,
    val fanMedalColor: Int,
    val isUpOwner: Boolean,
    val isTop: Boolean,
    val isUpLiked: Boolean,
    val isUpReplied: Boolean,
    val likeCount: Int,
    val ctime: Long,
    val location: String,
    val message: String,
    val emotes: List<CommentEmote>,
    val pictures: List<CommentPicture>,
    val rcount: Int,
    val previewSubReplies: List<RemoteComment> = emptyList()
)

data class CommentMainPage(
    val allCount: Int,
    val isEnd: Boolean,
    val nextOffset: String,
    val topReplies: List<RemoteComment>,
    val replies: List<RemoteComment>
)

data class SubReplyPage(
    val totalCount: Int,
    val pageNum: Int,
    val pageSize: Int,
    val replies: List<RemoteComment>,
    /** True when Bilibili returns sentinel page={num:0,size:0,count:0} with empty replies (guest/cookie pagination block). */
    val isEmptySentinel: Boolean = false
)

data class DanmakuItem(
    val timeMs: Long,
    val mode: Int, // 1..3 scrolling, 4 bottom, 5 top
    val fontSize: Int,
    val colorRgb: Int,
    val text: String
)

enum class AudioOutputFormat(
    val label: String,
    val shortLabel: String,
    val extension: String,
    val mimeType: String
) {
    ORIGINAL("保持原格式（默认）", "原格式", "m4s", "audio/mp4"),
    M4A("M4A（无损封装/通用）", "M4A", "m4a", "audio/mp4"),
    MP3("MP3（192 kbps）", "MP3", "mp3", "audio/mpeg"),
    FLAC("FLAC（无损压缩）", "FLAC", "flac", "audio/flac"),
    WAV("WAV（无损 PCM）", "WAV", "wav", "audio/wav")
}

data class CacheRequestOptions(
    val bvid: String,
    val quality: Int = 80,
    val selectedCids: List<Long> = emptyList(), // empty = default first P
    val audioOnly: Boolean = false,
    val audioOutputFormat: AudioOutputFormat = AudioOutputFormat.ORIGINAL,
    val cacheComments: Boolean = true,
    val commentMode: Int = 3, // 3 = hot, 2 = latest
    val maxMainComments: Int = 100, // 0 = unlimited (all)
    val cacheSubReplies: Boolean = true,
    val cacheCommentImages: Boolean = true,
    val cacheAvatarsAndEmotes: Boolean = true,
    /** 500 = cache top-500 hot + UP/pinned/high-like/picture avatars; 0 = all avatars; -1 = emotes/pictures only */
    val hotAvatarLimit: Int = 500,
    val cacheDanmaku: Boolean = true,
    val safeThrottle: Boolean = true,
    val incrementalCommentsOnly: Boolean = false
)

enum class CacheStatus {
    QUEUED,
    DOWNLOADING_VIDEO,
    DOWNLOADING_COMMENTS,
    DOWNLOADING_MEDIA,
    PAUSED,
    COMPLETED,
    FAILED
}
