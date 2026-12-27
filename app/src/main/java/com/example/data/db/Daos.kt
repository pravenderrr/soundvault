package com.example.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface HistoryDao {
    @Query("SELECT * FROM history_records ORDER BY timestamp DESC")
    fun observeAll(): Flow<List<HistoryRecordEntity>>

    @Query("SELECT * FROM history_records ORDER BY timestamp DESC")
    suspend fun getAllSnapshot(): List<HistoryRecordEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: HistoryRecordEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(records: List<HistoryRecordEntity>)

    @Query("UPDATE history_records SET folderUri = :folderUri WHERE link = :link")
    suspend fun updateFolderUri(link: String, folderUri: String)

    @Query("UPDATE history_records SET folderUri = :folderUri WHERE link = :link OR (title = :title AND platform = :platform)")
    suspend fun updateFolderUriForItemOrPlaylist(link: String, title: String, platform: String, folderUri: String)

    @Query("DELETE FROM history_records WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM history_records")
    suspend fun clearAll()
}

@Dao
interface QueueDao {
    @Query("SELECT * FROM queue_tracks ORDER BY sortOrder ASC, createdAt ASC")
    fun observeAll(): Flow<List<QueueTrackEntity>>

    @Query("SELECT * FROM queue_tracks WHERE trackId = :trackId LIMIT 1")
    suspend fun getById(trackId: String): QueueTrackEntity?

    @Query("SELECT * FROM queue_tracks WHERE status = :status ORDER BY sortOrder ASC, createdAt ASC")
    suspend fun getByStatus(status: String): List<QueueTrackEntity>

    @Query("SELECT COALESCE(MAX(sortOrder), 0) FROM queue_tracks")
    suspend fun maxSortOrder(): Int

    @Query("SELECT trackId FROM queue_tracks")
    suspend fun getAllTrackIds(): List<String>

    @Query("SELECT EXISTS(SELECT 1 FROM queue_tracks WHERE trackId = :trackId AND status = 'COMPLETED')")
    suspend fun isTrackCompleted(trackId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(track: QueueTrackEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(tracks: List<QueueTrackEntity>)

    @Update
    suspend fun update(track: QueueTrackEntity)

    @Query(
        "UPDATE queue_tracks SET status = :status, progress = :progress, speedBytesPerSec = :speed, " +
            "errorCategory = :errorCategory, errorMessage = :errorMessage, updatedAt = :updatedAt " +
            "WHERE trackId = :trackId"
    )
    suspend fun updateProgress(
        trackId: String,
        status: String,
        progress: Float,
        speed: Long,
        errorCategory: String = "",
        errorMessage: String = "",
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("UPDATE queue_tracks SET status = :newStatus, errorCategory = '', errorMessage = '', progress = 0, updatedAt = :updatedAt WHERE status = :fromStatus")
    suspend fun transitionAllStatus(
        fromStatus: String,
        newStatus: String,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("UPDATE queue_tracks SET sortOrder = :sortOrder WHERE trackId = :trackId")
    suspend fun updateSortOrder(trackId: String, sortOrder: Int)

    @Query("DELETE FROM queue_tracks WHERE trackId = :trackId")
    suspend fun deleteById(trackId: String)

    @Query("DELETE FROM queue_tracks WHERE status IN ('COMPLETED', 'SKIPPED')")
    suspend fun clearCompleted()

    @Query("DELETE FROM queue_tracks")
    suspend fun clearAll()
}

@Dao
interface SyncedPlaylistDao {
    @Query("SELECT * FROM synced_playlists ORDER BY lastSyncedAt DESC")
    fun observeAll(): Flow<List<SyncedPlaylistEntity>>

    @Query("SELECT * FROM synced_playlists WHERE autoSyncEnabled = 1")
    suspend fun getAutoSyncEnabled(): List<SyncedPlaylistEntity>

    @Query("SELECT * FROM synced_playlists ORDER BY lastSyncedAt DESC")
    suspend fun getAllSnapshot(): List<SyncedPlaylistEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(playlist: SyncedPlaylistEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(playlists: List<SyncedPlaylistEntity>)

    @Query("UPDATE synced_playlists SET autoSyncEnabled = :enabled WHERE id = :id")
    suspend fun setAutoSync(id: Long, enabled: Boolean)

    @Query("UPDATE synced_playlists SET lastSyncedAt = :timestamp, knownTrackCount = :count WHERE id = :id")
    suspend fun updateSyncStats(id: Long, timestamp: Long, count: Int)

    @Query("DELETE FROM synced_playlists WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface LocalAudioDao {
    @Query("SELECT * FROM local_audio_items ORDER BY addedAt DESC")
    fun observeAll(): Flow<List<LocalAudioItemEntity>>

    @Query("SELECT * FROM local_audio_items ORDER BY addedAt DESC")
    suspend fun getAllSnapshot(): List<LocalAudioItemEntity>

    @Query("SELECT * FROM local_audio_items WHERE trackId = :trackId LIMIT 1")
    suspend fun getByTrackId(trackId: String): LocalAudioItemEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM local_audio_items WHERE LOWER(title) = LOWER(:title) AND LOWER(artist) = LOWER(:artist))")
    suspend fun existsByTitleArtist(title: String, artist: String): Boolean

    @Query("UPDATE local_audio_items SET contentUri = :contentUri, lyricsUri = :lyricsUri, folderUri = :folderUri WHERE id = :id")
    suspend fun updateLocation(id: Long, contentUri: String, lyricsUri: String, folderUri: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: LocalAudioItemEntity)

    @Query("DELETE FROM local_audio_items WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM local_audio_items WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)
}
