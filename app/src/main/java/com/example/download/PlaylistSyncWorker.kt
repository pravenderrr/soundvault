package com.example.download

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.SoundVaultApp
import com.example.data.db.QueueStatus
import com.example.data.db.QueueTrackEntity
import java.util.concurrent.TimeUnit

/**
 * Periodic WorkManager worker that re-checks saved auto-sync playlists and enqueues only new tracks.
 */
class PlaylistSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? SoundVaultApp ?: return Result.failure()
        val container = app.container
        val playlists = container.repository.getAutoSyncPlaylists()
        if (playlists.isEmpty()) return Result.success()

        val existingIds = container.repository.getAllQueueIds().toMutableSet()
        var newlyEnqueued = 0

        for (pl in playlists) {
            runCatching {
                val resolved = container.providerCoordinator.resolveUrl(pl.url)
                val freshTracks = resolved.collection.tracks.filter { it.trackId !in existingIds }
                if (freshTracks.isNotEmpty()) {
                    val entities = freshTracks.mapIndexed { idx, t ->
                        existingIds.add(t.trackId)
                        QueueTrackEntity(
                            trackId = t.trackId,
                            title = t.title,
                            artistsCsv = t.artists.joinToString(", "),
                            album = t.album,
                            trackNumber = t.trackNumber,
                            year = t.year,
                            genre = t.genre,
                            durationSec = t.durationSec,
                            platform = t.platform.displayName,
                            sourceUrl = t.sourceUrl,
                            coverUrl = t.coverUrl,
                            streamUrl = t.streamUrl,
                            streamFormat = t.streamFormat,
                            streamBitrateKbps = t.streamBitrateKbps,
                            streamProvider = t.streamProvider,
                            matchScore = t.matchScore,
                            candidatesJson = container.providerCoordinator.encodeCandidates(t.candidates),
                            status = QueueStatus.QUEUED,
                            progress = 0f,
                            speedBytesPerSec = 0L,
                            errorCategory = "",
                            errorMessage = "",
                            retryCount = 0,
                            outputUri = "",
                            lyricsLrc = "",
                            playlistName = pl.name,
                            isPodcastEpisode = t.isPodcastEpisode,
                            chaptersJson = "[]",
                            sortOrder = idx
                        )
                    }
                    container.repository.enqueueTracks(entities)
                    newlyEnqueued += entities.size
                }
                container.repository.updatePlaylistSyncStats(
                    id = pl.id,
                    timestamp = System.currentTimeMillis(),
                    count = resolved.collection.tracks.size
                )
            }
        }

        if (newlyEnqueued > 0) {
            container.downloadEngine.kickQueue()
        }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "soundvault_playlist_auto_sync"

        fun buildConstraints(wifiOnly: Boolean, requireCharging: Boolean): Constraints {
            return Constraints.Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .setRequiresCharging(requireCharging)
                .build()
        }

        fun schedule(
            context: Context,
            wifiOnly: Boolean = true,
            requireCharging: Boolean = true,
            replaceExisting: Boolean = false
        ) {
            val request = PeriodicWorkRequestBuilder<PlaylistSyncWorker>(12, TimeUnit.HOURS)
                .setConstraints(buildConstraints(wifiOnly, requireCharging))
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                if (replaceExisting) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
