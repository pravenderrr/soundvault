package com.example.download

import com.example.core.SettingsRepository
import com.example.core.UrlUtils
import com.example.data.db.MusicRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

data class OrganizeProgress(
    val isRunning: Boolean = false,
    val processed: Int = 0,
    val total: Int = 0,
    val currentTitle: String = ""
)

data class OrganizeResult(
    val moved: Int = 0,
    val copiedOnly: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0
) {
    fun summaryMessage(): String {
        val parts = buildList {
            if (moved > 0) add("$moved moved")
            if (copiedOnly > 0) add("$copiedOnly copied")
            if (skipped > 0) add("$skipped skipped")
            if (failed > 0) add("$failed failed")
        }
        return if (parts.isEmpty()) "No local files to organize."
        else "Organized: ${parts.joinToString(", ")}."
    }
}

/**
 * Re-organizes existing downloaded audio files (and companion `.lrc` sidecars) into the
 * currently selected download folder and [com.example.core.FileOrganizationMode].
 *
 * Uses verify-then-delete moves with copy-only fallback when source deletion is restricted.
 * Explicitly skips active downloads and the track currently playing in Media3.
 */
class LibraryFileOrganizer(
    private val settingsRepository: SettingsRepository,
    private val repository: MusicRepository,
    private val safStorageHelper: SafStorageHelper,
    private val activeDownloadIdsProvider: () -> Set<String>,
    private val currentPlayingUriProvider: () -> String?
) {
    private val _progress = MutableStateFlow(OrganizeProgress())
    val progress: StateFlow<OrganizeProgress> = _progress.asStateFlow()

    suspend fun organizeAll(): OrganizeResult = withContext(Dispatchers.IO) {
        if (_progress.value.isRunning) {
            return@withContext OrganizeResult()
        }
        val cfg = settingsRepository.current
        val items = repository.getLocalAudioSnapshot()
        if (items.isEmpty()) {
            return@withContext OrganizeResult()
        }

        val activeIds = activeDownloadIdsProvider()
        val playingUri = currentPlayingUriProvider()
        var moved = 0
        var copiedOnly = 0
        var skipped = 0
        var failed = 0

        _progress.value = OrganizeProgress(
            isRunning = true,
            processed = 0,
            total = items.size,
            currentTitle = items.first().title
        )

        try {
            items.forEachIndexed { idx, item ->
                _progress.value = OrganizeProgress(
                    isRunning = true,
                    processed = idx,
                    total = items.size,
                    currentTitle = item.title
                )

                // Guard: never move a track that is actively downloading or currently playing
                if (item.trackId in activeIds || (playingUri != null && item.contentUri == playingUri)) {
                    skipped++
                    return@forEachIndexed
                }

                if (!safStorageHelper.fileExistsAtUri(item.contentUri)) {
                    failed++
                    return@forEachIndexed
                }

                val primaryArtist = item.artist.split(',').firstOrNull()?.trim().orEmpty().ifBlank { "Unknown Artist" }
                val (dirSegments, baseName) = UrlUtils.resolveOrganizedPath(
                    mode = cfg.fileOrganizationMode,
                    customTemplate = cfg.fileNamingTemplate,
                    playlistName = item.playlistName,
                    isAlbumTrack = item.isAlbumTrack,
                    artist = primaryArtist,
                    album = item.album,
                    title = item.title,
                    trackNumber = 0,
                    year = ""
                )
                val ext = item.format.lowercase().trimStart('.').ifBlank { "m4a" }
                val result = safStorageHelper.moveOrCopyAudio(
                    sourceUriString = item.contentUri,
                    sourceLyricsUriString = item.lyricsUri,
                    destTreeUriString = cfg.downloadTreeUri,
                    dirSegments = dirSegments,
                    baseFileName = baseName,
                    extension = ext,
                    duplicatePolicy = cfg.duplicatePolicy
                )

                when {
                    result.failedReason.isNotBlank() -> failed++
                    result.skipped -> {
                        if (result.folderUri.isNotBlank() && result.folderUri != item.folderUri) {
                            repository.updateLocalAudioLocation(item.id, item.contentUri, item.lyricsUri, result.folderUri)
                        }
                        skipped++
                    }
                    result.moved -> {
                        repository.updateLocalAudioLocation(item.id, result.contentUri, result.lyricsUri, result.folderUri)
                        moved++
                    }
                    result.copiedOnly -> {
                        repository.updateLocalAudioLocation(item.id, result.contentUri, result.lyricsUri, result.folderUri)
                        copiedOnly++
                    }
                    else -> skipped++
                }
            }
        } finally {
            _progress.value = OrganizeProgress(isRunning = false, processed = items.size, total = items.size)
        }

        OrganizeResult(
            moved = moved,
            copiedOnly = copiedOnly,
            skipped = skipped,
            failed = failed
        )
    }
}
