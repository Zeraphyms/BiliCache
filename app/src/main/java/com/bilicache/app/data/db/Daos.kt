package com.bilicache.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface VideoDao {
    @Query("SELECT * FROM cached_videos ORDER BY updatedAt DESC")
    fun observeAllVideos(): Flow<List<CachedVideoEntity>>

    @Query("SELECT * FROM cached_videos ORDER BY updatedAt DESC")
    suspend fun getAllVideosOnce(): List<CachedVideoEntity>

    @Query("SELECT * FROM cached_videos WHERE bvid = :bvid LIMIT 1")
    fun observeVideo(bvid: String): Flow<CachedVideoEntity?>

    @Query("SELECT * FROM cached_videos WHERE bvid = :bvid LIMIT 1")
    suspend fun getVideo(bvid: String): CachedVideoEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVideo(video: CachedVideoEntity)

    @Query(
        "UPDATE cached_videos SET status = :status, progress = :progress, statusMessage = :message, updatedAt = :updatedAt WHERE bvid = :bvid"
    )
    suspend fun updateProgress(
        bvid: String,
        status: String,
        progress: Float,
        message: String,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query(
        "UPDATE cached_videos SET cachedCommentCount = :count, commentNextOffset = :nextOffset, commentSyncComplete = :complete, updatedAt = :updatedAt WHERE bvid = :bvid"
    )
    suspend fun updateCommentSync(
        bvid: String,
        count: Int,
        nextOffset: String,
        complete: Boolean,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query(
        "UPDATE cached_videos SET lastPlayedPosMs = :posMs, lastPlayedCid = :cid WHERE bvid = :bvid"
    )
    suspend fun updatePlaybackPosition(
        bvid: String,
        posMs: Long,
        cid: Long
    )

    @Query("DELETE FROM cached_videos WHERE bvid = :bvid")
    suspend fun deleteVideo(bvid: String)

    @Query("UPDATE cached_videos SET ownerFaceLocalPath = '' WHERE ownerFaceUrl IN (:urls)")
    suspend fun clearOwnerFaceLocalPaths(urls: List<String>)

    @Query("SELECT * FROM cached_pages WHERE bvid = :bvid ORDER BY page ASC")
    fun observePages(bvid: String): Flow<List<CachedPageEntity>>

    @Query("SELECT * FROM cached_pages WHERE bvid = :bvid ORDER BY page ASC")
    suspend fun getPages(bvid: String): List<CachedPageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPage(page: CachedPageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPages(pages: List<CachedPageEntity>)

    @Query("DELETE FROM cached_pages WHERE bvid = :bvid")
    suspend fun deletePagesForVideo(bvid: String)
}

data class RootReplyCount(
    val rootRpid: Long,
    val cnt: Int
)

@Dao
interface CommentDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(comments: List<CachedCommentEntity>)

    @Query("SELECT COUNT(*) FROM cached_comments WHERE oid = :oid")
    suspend fun countForOid(oid: Long): Int

    @Query("SELECT COUNT(*) FROM cached_comments WHERE oid = :oid AND rootRpid = 0")
    suspend fun countMainForOid(oid: Long): Int

    @Query("SELECT COUNT(*) FROM cached_comments WHERE oid = :oid AND rootRpid = :rootRpid")
    suspend fun countSubReplies(oid: Long, rootRpid: Long): Int

    @Query(
        "SELECT rootRpid, COUNT(*) AS cnt FROM cached_comments WHERE oid = :oid AND rootRpid IN (:rootRpids) GROUP BY rootRpid"
    )
    suspend fun countSubRepliesBatch(oid: Long, rootRpids: List<Long>): List<RootReplyCount>

    @Query(
        """
        SELECT * FROM cached_comments
        WHERE oid = :oid AND rootRpid = 0
        ORDER BY isTop DESC, hotOrder ASC, likeCount DESC, ctime DESC
        """
    )
    fun observeMainCommentsByHot(oid: Long): Flow<List<CachedCommentEntity>>

    @Query(
        """
        SELECT * FROM cached_comments
        WHERE oid = :oid AND rootRpid = 0
        ORDER BY isTop DESC, ctime DESC
        """
    )
    fun observeMainCommentsByTime(oid: Long): Flow<List<CachedCommentEntity>>

    @Query(
        """
        SELECT * FROM cached_comments
        WHERE oid = :oid AND rootRpid != 0
        ORDER BY ctime ASC
        """
    )
    fun observeAllSubReplies(oid: Long): Flow<List<CachedCommentEntity>>

    @Query(
        """
        SELECT * FROM cached_comments
        WHERE oid = :oid AND rootRpid = :rootRpid
        ORDER BY ctime ASC
        """
    )
    fun observeSubRepliesByTime(oid: Long, rootRpid: Long): Flow<List<CachedCommentEntity>>

    @Query(
        """
        SELECT * FROM cached_comments
        WHERE oid = :oid AND rootRpid = :rootRpid
        ORDER BY likeCount DESC, ctime ASC
        """
    )
    fun observeSubRepliesByHot(oid: Long, rootRpid: Long): Flow<List<CachedCommentEntity>>

    @Query("SELECT rpid FROM cached_comments WHERE oid = :oid")
    suspend fun getAllRpidsForOid(oid: Long): List<Long>

    @Query(
        """
        SELECT m.* FROM cached_comments m
        WHERE m.oid = :oid AND m.rootRpid = 0 AND m.rcount > 0
          AND (SELECT COUNT(*) FROM cached_comments s WHERE s.oid = :oid AND s.rootRpid = m.rpid) < m.rcount
        ORDER BY m.isTop DESC, m.likeCount DESC, m.hotOrder ASC, m.rcount DESC
        LIMIT :limit
        """
    )
    suspend fun getIncompleteHotRoots(oid: Long, limit: Int = 100): List<CachedCommentEntity>

    @Query("SELECT * FROM cached_comments WHERE oid = :oid")
    suspend fun getAllForOid(oid: Long): List<CachedCommentEntity>

    @Query("UPDATE cached_comments SET avatarLocalPath = :localPath WHERE avatarUrl = :url")
    suspend fun updateAvatarLocalPath(url: String, localPath: String)

    @Query("UPDATE cached_comments SET pendantLocalPath = :localPath WHERE pendantUrl = :url")
    suspend fun updatePendantLocalPath(url: String, localPath: String)

    @Query("UPDATE cached_comments SET avatarLocalPath = '' WHERE avatarUrl IN (:urls)")
    suspend fun clearAvatarLocalPaths(urls: List<String>)

    @Query("UPDATE cached_comments SET pendantLocalPath = '' WHERE pendantUrl IN (:urls)")
    suspend fun clearPendantLocalPaths(urls: List<String>)

    @Query("DELETE FROM cached_comments WHERE oid = :oid")
    suspend fun deleteForOid(oid: Long)
}

@Dao
interface MediaAssetDao {
    @Query("SELECT * FROM media_assets WHERE url = :url LIMIT 1")
    suspend fun getByUrl(url: String): MediaAssetEntity?

    @Query("SELECT * FROM media_assets")
    fun observeAll(): Flow<List<MediaAssetEntity>>

    @Query("SELECT * FROM media_assets")
    suspend fun getAll(): List<MediaAssetEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(asset: MediaAssetEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(assets: List<MediaAssetEntity>)

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM media_assets")
    suspend fun totalSizeBytes(): Long

    @Query("DELETE FROM media_assets")
    suspend fun deleteAll()

    @Query("DELETE FROM media_assets WHERE assetType IN (:assetTypes)")
    suspend fun deleteByAssetTypes(assetTypes: List<String>)
}
