package com.example.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "history_records",
    indices = [Index(value = ["link"], unique = true)]
)
data class HistoryRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val link: String,
    val title: String,
    val subtitle: String,
    val platform: String,
    val coverUrl: String,
    val trackCount: Int,
    val folderUri: String = "",
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "queue_tracks",
    indices = [Index(value = ["trackId"], unique = true)]
)
data class QueueTrackEntity(
    @PrimaryKey val trackId: String,
    val title: String,
    val artistsCsv: String,
    val album: String,
    val trackNumber: Int,
    val year: String,
    val genre: String,
    val durationSec: Int,
    val platform: String,
    val sourceUrl: String,
    val coverUrl: String,
    val streamUrl: String,
    val streamFormat: String,
    val streamBitrateKbps: Int,
    val streamProvider: String,
    val matchScore: Int,
    val candidatesJson: String,
    val status: String, // QUEUED, RESOLVING, DOWNLOADING, TAGGING, PAUSED, COMPLETED, FAILED, SKIPPED
    val progress: Float,
    val speedBytesPerSec: Long,
    val errorCategory: String,
    val errorMessage: String,
    val retryCount: Int,
    val outputUri: String,
    val lyricsLrc: String,
    val playlistName: String,
    val isPodcastEpisode: Boolean,
    val chaptersJson: String,
    val sortOrder: Int,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "synced_playlists",
    indices = [Index(value = ["url"], unique = true)]
)
data class SyncedPlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val url: String,
    val name: String,
    val platform: String,
    val coverUrl: String,
    val autoSyncEnabled: Boolean = true,
    val syncIntervalHours: Int = 24,
    val lastSyncedAt: Long = System.currentTimeMillis(),
    val knownTrackCount: Int = 0
)

@Entity(
    tableName = "local_audio_items",
    indices = [Index(value = ["contentUri"], unique = true)]
)
data class LocalAudioItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val contentUri: String,
    val artworkUri: String,
    val format: String,
    val bitrateKbps: Int,
    val lyricsLrc: String,
    val chaptersJson: String,
    val lyricsUri: String = "",
    val folderUri: String = "",
    val playlistName: String = "",
    val isAlbumTrack: Boolean = false,
    val addedAt: Long = System.currentTimeMillis()
)

object QueueStatus {
    const val QUEUED = "QUEUED"
    const val RESOLVING = "RESOLVING"
    const val DOWNLOADING = "DOWNLOADING"
    const val TAGGING = "TAGGING"
    const val PAUSED = "PAUSED"
    const val COMPLETED = "COMPLETED"
    const val FAILED = "FAILED"
    const val SKIPPED = "SKIPPED"
}
