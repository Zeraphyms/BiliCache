package com.bilicache.app.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.bilicache.app.data.model.CacheStatus

@Entity(tableName = "cached_videos")
data class CachedVideoEntity(
    @PrimaryKey val bvid: String,
    val aid: Long,
    val cid: Long,
    val title: String,
    val desc: String,
    val coverUrl: String,
    val coverLocalPath: String = "",
    val durationSec: Int = 0,
    val pubdate: Long = 0L,
    val ownerMid: Long = 0L,
    val ownerName: String = "",
    val ownerFaceUrl: String = "",
    val ownerFaceLocalPath: String = "",
    val viewCount: Long = 0L,
    val danmakuCount: Long = 0L,
    val likeCount: Long = 0L,
    val coinCount: Long = 0L,
    val favCount: Long = 0L,
    val shareCount: Long = 0L,
    val replyCountTotal: Int = 0,
    val cachedCommentCount: Int = 0,
    val quality: Int = 80,
    val qualityDesc: String = "",
    val videoFilePath: String = "",
    val audioFilePath: String = "",
    val danmakuFilePath: String = "",
    val totalSizeBytes: Long = 0L,
    val status: String = CacheStatus.QUEUED.name,
    val progress: Float = 0f,
    val statusMessage: String = "等待缓存...",
    val commentNextOffset: String = "",
    val commentSyncComplete: Boolean = false,
    val lastPlayedPosMs: Long = 0L,
    val lastPlayedCid: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "cached_pages",
    primaryKeys = ["bvid", "cid"],
    indices = [Index(value = ["bvid", "page"])]
)
data class CachedPageEntity(
    val bvid: String,
    val cid: Long,
    val page: Int,
    val partTitle: String,
    val durationSec: Int,
    val videoFilePath: String = "",
    val audioFilePath: String = "",
    val danmakuFilePath: String = "",
    val qualityDesc: String = "",
    val sizeBytes: Long = 0L,
    val status: String = CacheStatus.QUEUED.name,
    val progress: Float = 0f
)

@Entity(
    tableName = "cached_comments",
    indices = [
        Index(value = ["oid", "rootRpid", "isTop", "hotOrder"]),
        Index(value = ["oid", "rootRpid", "likeCount"]),
        Index(value = ["oid", "rootRpid", "ctime"])
    ]
)
data class CachedCommentEntity(
    @PrimaryKey val rpid: Long,
    val oid: Long,
    val rootRpid: Long,
    val parentRpid: Long,
    val mid: Long,
    val uname: String,
    val sex: String,
    val avatarUrl: String,
    val avatarLocalPath: String = "",
    val pendantUrl: String = "",
    val pendantLocalPath: String = "",
    val level: Int = 0,
    val isSeniorMember: Boolean = false,
    val vipType: Int = 0,
    val vipLabelText: String = "",
    val fanMedalName: String = "",
    val fanMedalLevel: Int = 0,
    val fanMedalColor: Int = 0,
    val isUpOwner: Boolean = false,
    val isTop: Boolean = false,
    val isUpLiked: Boolean = false,
    val isUpReplied: Boolean = false,
    val likeCount: Int = 0,
    val ctime: Long = 0L,
    val location: String = "",
    val message: String = "",
    val emotesJson: String = "[]",
    val picturesJson: String = "[]",
    val rcount: Int = 0,
    val hotOrder: Int = Int.MAX_VALUE
)

@Entity(tableName = "media_assets")
data class MediaAssetEntity(
    @PrimaryKey val url: String,
    val localPath: String,
    val assetType: String, // COVER, AVATAR, PENDANT, EMOTE, PICTURE
    val sizeBytes: Long = 0L,
    val downloadedAt: Long = System.currentTimeMillis()
)
