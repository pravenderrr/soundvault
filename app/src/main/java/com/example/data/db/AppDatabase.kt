package com.example.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Database(
    entities = [
        HistoryRecordEntity::class,
        QueueTrackEntity::class,
        SyncedPlaylistEntity::class,
        LocalAudioItemEntity::class
    ],
    version = 2,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun historyDao(): HistoryDao
    abstract fun queueDao(): QueueDao
    abstract fun syncedPlaylistDao(): SyncedPlaylistDao
    abstract fun localAudioDao(): LocalAudioDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE local_audio_items ADD COLUMN lyricsUri TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE local_audio_items ADD COLUMN folderUri TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE local_audio_items ADD COLUMN playlistName TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE local_audio_items ADD COLUMN isAlbumTrack INTEGER NOT NULL DEFAULT 0")
            }
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "soundvault.db"
                ).addMigrations(MIGRATION_1_2).build().also { INSTANCE = it }
            }
        }
    }
}

class MusicRepository(private val db: AppDatabase) {
    val history: Flow<List<HistoryRecordEntity>> = db.historyDao().observeAll()
    val queue: Flow<List<QueueTrackEntity>> = db.queueDao().observeAll()
    val syncedPlaylists: Flow<List<SyncedPlaylistEntity>> = db.syncedPlaylistDao().observeAll()
    val localAudio: Flow<List<LocalAudioItemEntity>> = db.localAudioDao().observeAll()

    suspend fun recordHistory(record: HistoryRecordEntity) = db.historyDao().upsert(record)
    suspend fun updateHistoryFolderUri(link: String, folderUri: String) =
        db.historyDao().updateFolderUri(link, folderUri)
    suspend fun updateHistoryFolderUriForItemOrPlaylist(
        link: String,
        title: String,
        platform: String,
        folderUri: String
    ) = db.historyDao().updateFolderUriForItemOrPlaylist(link, title, platform, folderUri)
    suspend fun getHistorySnapshot(): List<HistoryRecordEntity> = db.historyDao().getAllSnapshot()
    suspend fun restoreHistory(records: List<HistoryRecordEntity>) = db.historyDao().upsertAll(records)
    suspend fun deleteHistory(id: Long) = db.historyDao().deleteById(id)
    suspend fun clearHistory() = db.historyDao().clearAll()

    suspend fun enqueueTracks(tracks: List<QueueTrackEntity>) {
        if (tracks.isEmpty()) return
        val startOrder = db.queueDao().maxSortOrder() + 1
        val ordered = tracks.mapIndexed { index, item -> item.copy(sortOrder = startOrder + index) }
        db.queueDao().upsertAll(ordered)
    }

    suspend fun getQueueTrack(trackId: String): QueueTrackEntity? = db.queueDao().getById(trackId)
    suspend fun getTracksByStatus(status: String): List<QueueTrackEntity> = db.queueDao().getByStatus(status)
    suspend fun getAllQueueIds(): Set<String> = db.queueDao().getAllTrackIds().toSet()
    suspend fun isDuplicateInDb(trackId: String, title: String, artist: String): Boolean {
        return db.queueDao().isTrackCompleted(trackId) || db.localAudioDao().existsByTitleArtist(title, artist)
    }

    suspend fun updateQueueTrack(track: QueueTrackEntity) = db.queueDao().update(track)
    suspend fun updateProgress(
        trackId: String,
        status: String,
        progress: Float,
        speedBytesPerSec: Long,
        errorCategory: String = "",
        errorMessage: String = ""
    ) = db.queueDao().updateProgress(
        trackId = trackId,
        status = status,
        progress = progress.coerceIn(0f, 1f),
        speed = speedBytesPerSec,
        errorCategory = errorCategory,
        errorMessage = errorMessage
    )

    suspend fun retryAllFailed() = db.queueDao().transitionAllStatus(QueueStatus.FAILED, QueueStatus.QUEUED)
    suspend fun removeQueueTrack(trackId: String) = db.queueDao().deleteById(trackId)
    suspend fun clearCompletedQueue() = db.queueDao().clearCompleted()
    suspend fun clearAllQueue() = db.queueDao().clearAll()

    suspend fun swapQueueOrder(first: QueueTrackEntity, second: QueueTrackEntity) {
        db.queueDao().updateSortOrder(first.trackId, second.sortOrder)
        db.queueDao().updateSortOrder(second.trackId, first.sortOrder)
    }

    suspend fun savePlaylistForSync(playlist: SyncedPlaylistEntity) = db.syncedPlaylistDao().upsert(playlist)
    suspend fun getAutoSyncPlaylists(): List<SyncedPlaylistEntity> = db.syncedPlaylistDao().getAutoSyncEnabled()
    suspend fun getSyncedPlaylistsSnapshot(): List<SyncedPlaylistEntity> = db.syncedPlaylistDao().getAllSnapshot()
    suspend fun restoreSyncedPlaylists(list: List<SyncedPlaylistEntity>) = db.syncedPlaylistDao().upsertAll(list)
    suspend fun togglePlaylistAutoSync(id: Long, enabled: Boolean) = db.syncedPlaylistDao().setAutoSync(id, enabled)
    suspend fun updatePlaylistSyncStats(id: Long, timestamp: Long, count: Int) =
        db.syncedPlaylistDao().updateSyncStats(id, timestamp, count)
    suspend fun deleteSyncedPlaylist(id: Long) = db.syncedPlaylistDao().deleteById(id)

    suspend fun addLocalAudio(item: LocalAudioItemEntity) = db.localAudioDao().upsert(item)
    suspend fun getLocalAudioSnapshot(): List<LocalAudioItemEntity> = db.localAudioDao().getAllSnapshot()
    suspend fun updateLocalAudioLocation(id: Long, contentUri: String, lyricsUri: String, folderUri: String) =
        db.localAudioDao().updateLocation(id, contentUri, lyricsUri, folderUri)
    suspend fun deleteLocalAudio(id: Long) = db.localAudioDao().deleteById(id)
    suspend fun deleteLocalAudioBatch(ids: List<Long>) {
        if (ids.isEmpty()) return
        db.localAudioDao().deleteByIds(ids)
    }
}
