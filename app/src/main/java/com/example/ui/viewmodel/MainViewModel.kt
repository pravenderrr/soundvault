package com.example.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.SoundVaultApp
import com.example.core.AppBackupPayload
import com.example.core.AppSettings
import com.example.core.BackupHistoryItem
import com.example.core.BackupPlaylistItem
import com.example.core.EncryptedCredentialsBundle
import com.example.core.ErrorCategory
import com.example.core.ProviderType
import com.example.core.StorageBreakdown
import com.example.core.StorageUtils
import com.example.core.UrlUtils
import com.example.data.db.HistoryRecordEntity
import com.example.data.db.LocalAudioItemEntity
import com.example.data.db.QueueStatus
import com.example.data.db.QueueTrackEntity
import com.example.data.db.SyncedPlaylistEntity
import com.example.core.AppDefaults
import com.example.download.OrganizeProgress
import com.example.download.PlaylistSyncWorker
import com.example.download.TrackProgressSnapshot
import java.io.File
import com.example.network.ChapterItem
import com.example.network.ProviderException
import com.example.network.ResolvedCollection
import com.example.network.ResolvedTrack
import com.example.network.SearchResponse
import com.example.network.TrackCandidate
import com.example.player.PlaybackState
import com.example.player.SleepTimerOption
import com.squareup.moshi.Types
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface SearchUiState {
    data object Idle : SearchUiState
    data class Loading(val query: String) : SearchUiState
    data class Success(
        val collection: ResolvedCollection? = null,
        val tracks: List<ResolvedTrack>,
        val query: String
    ) : SearchUiState
    data class Error(val category: ErrorCategory, val message: String) : SearchUiState
}

data class AlternatePickerState(
    val track: ResolvedTrack,
    val loading: Boolean = false,
    val candidates: List<TrackCandidate> = emptyList()
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as SoundVaultApp
    private val container = app.container
    private val repository = container.repository
    private val settingsRepo = container.settingsRepository
    private val coordinator = container.providerCoordinator
    private val downloadEngine = container.downloadEngine
    val safHelper = container.safStorageHelper
    private val fileOrganizer = container.libraryFileOrganizer
    private val playback = container.playbackController
    private val backupAdapter = container.moshi.adapter(AppBackupPayload::class.java)
    private val chapterAdapter = container.moshi.adapter<List<ChapterItem>>(
        Types.newParameterizedType(List::class.java, ChapterItem::class.java)
    )

    val settings: StateFlow<AppSettings> = settingsRepo.settings
    val credentialSaveError: StateFlow<String?> = settingsRepo.credentialSaveError
    val isOnline: StateFlow<Boolean> = container.networkObserver.isOnline
    val isUnmetered: StateFlow<Boolean> = container.networkObserver.isUnmetered
    val waitingForWifi: StateFlow<Boolean> = downloadEngine.waitingForWifi
    val downloadsRunning: StateFlow<Boolean> = downloadEngine.isRunning
    val progressMap: StateFlow<Map<String, TrackProgressSnapshot>> = downloadEngine.progressMap
    val playbackState: StateFlow<PlaybackState> = playback.state
    val playbackPositionMs: StateFlow<Long> = playback.positionMs
    val organizeProgress: StateFlow<OrganizeProgress> = fileOrganizer.progress

    private val _storageBreakdown = MutableStateFlow(StorageBreakdown(isScanning = true))
    val storageBreakdown: StateFlow<StorageBreakdown> = _storageBreakdown.asStateFlow()

    init {
        viewModelScope.launch {
            val loaded = settingsRepo.awaitLoaded()
            playback.setPlaybackSpeed(loaded.playbackSpeed)
            playback.setSkipSilence(loaded.skipSilenceEnabled)
            refreshStorageBreakdown()
        }
    }

    val history: StateFlow<List<HistoryRecordEntity>> = repository.history
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val queue: StateFlow<List<QueueTrackEntity>> = repository.queue
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val syncedPlaylists: StateFlow<List<SyncedPlaylistEntity>> = repository.syncedPlaylists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val localAudio: StateFlow<List<LocalAudioItemEntity>> = repository.localAudio
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _providerFilter = MutableStateFlow<ProviderType?>(null)
    val providerFilter: StateFlow<ProviderType?> = _providerFilter.asStateFlow()

    private val _searchState = MutableStateFlow<SearchUiState>(SearchUiState.Idle)
    val searchState: StateFlow<SearchUiState> = _searchState.asStateFlow()

    private val _selectedTrackIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedTrackIds: StateFlow<Set<String>> = _selectedTrackIds.asStateFlow()

    private val _offlineBannerDismissed = MutableStateFlow(false)
    val offlineBannerDismissed: StateFlow<Boolean> = _offlineBannerDismissed.asStateFlow()

    private val _alternatePicker = MutableStateFlow<AlternatePickerState?>(null)
    val alternatePicker: StateFlow<AlternatePickerState?> = _alternatePicker.asStateFlow()

    private val _snackbarMessage = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarMessage = _snackbarMessage.asSharedFlow()

    private val _deletedHistoryUndo = MutableSharedFlow<HistoryRecordEntity>(extraBufferCapacity = 4)
    val deletedHistoryUndo = _deletedHistoryUndo.asSharedFlow()

    private val _deletedLocalAudioUndo = MutableSharedFlow<LocalAudioItemEntity>(extraBufferCapacity = 4)
    val deletedLocalAudioUndo = _deletedLocalAudioUndo.asSharedFlow()

    private val _navigateToSearchEvent = MutableSharedFlow<Unit>(extraBufferCapacity = 2)
    val navigateToSearchEvent = _navigateToSearchEvent.asSharedFlow()

    private val _requestNotificationPermission = MutableSharedFlow<Unit>(extraBufferCapacity = 2)
    val requestNotificationPermission = _requestNotificationPermission.asSharedFlow()
    private var notificationPrompted = false

    fun updateSearchQuery(q: String) {
        _searchQuery.value = q
    }

    fun setProviderFilter(filter: ProviderType?) {
        _providerFilter.value = filter
    }

    fun dismissOfflineBanner() {
        _offlineBannerDismissed.value = true
    }

    fun handleSharedText(sharedText: String?) {
        val url = UrlUtils.extractFirstHttpUrl(sharedText) ?: return
        _searchQuery.value = url
        _navigateToSearchEvent.tryEmit(Unit)
        performSearch(url)
    }

    fun clearCredentialSaveError() = settingsRepo.clearCredentialSaveError()

    fun hasSafWritePermission(treeUri: String): Boolean = safHelper.hasWritePermission(treeUri)

    fun performSearch(inputOverride: String? = null) {
        val query = (inputOverride ?: _searchQuery.value).trim()
        if (query.isBlank()) {
            _searchState.value = SearchUiState.Error(ErrorCategory.INVALID_LINK, "Paste a URL or enter a search query.")
            return
        }
        _searchQuery.value = query
        _selectedTrackIds.value = emptySet()
        _searchState.value = SearchUiState.Loading(query)

        viewModelScope.launch {
            try {
                when (val resp = coordinator.resolveInput(query, _providerFilter.value)) {
                    is SearchResponse.Collection -> {
                        val col = resp.collection
                        val enriched = col.tracks.map { t ->
                            val dup = repository.isDuplicateInDb(t.trackId, t.title, t.artists.firstOrNull().orEmpty())
                            t.copy(isDuplicate = dup)
                        }
                        val updatedCol = col.copy(tracks = enriched)
                        _searchState.value = SearchUiState.Success(
                            collection = updatedCol,
                            tracks = enriched,
                            query = query
                        )
                        _selectedTrackIds.value = enriched.filter { !it.isDuplicate }.map { it.trackId }.toSet()
                        repository.recordHistory(
                            HistoryRecordEntity(
                                link = col.link,
                                title = col.title,
                                subtitle = col.subtitle,
                                platform = col.platform.displayName,
                                coverUrl = col.coverUrl,
                                trackCount = enriched.size
                            )
                        )
                    }
                    is SearchResponse.Tracks -> {
                        val enriched = resp.items.map { t ->
                            val dup = repository.isDuplicateInDb(t.trackId, t.title, t.artists.firstOrNull().orEmpty())
                            t.copy(isDuplicate = dup)
                        }
                        _searchState.value = SearchUiState.Success(
                            collection = null,
                            tracks = enriched,
                            query = query
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (pe: ProviderException) {
                _searchState.value = SearchUiState.Error(pe.category, pe.message)
            } catch (e: Exception) {
                _searchState.value = SearchUiState.Error(ErrorCategory.UNKNOWN, e.message ?: "Lookup failed.")
            }
        }
    }

    fun toggleTrackSelection(trackId: String) {
        _selectedTrackIds.update { prev ->
            if (trackId in prev) prev - trackId else prev + trackId
        }
    }

    fun selectAllTracks() {
        val tracks = (_searchState.value as? SearchUiState.Success)?.tracks ?: return
        _selectedTrackIds.value = tracks.map { it.trackId }.toSet()
    }

    fun selectUnfetchedOnly() {
        val tracks = (_searchState.value as? SearchUiState.Success)?.tracks ?: return
        _selectedTrackIds.value = tracks.filter { !it.isDuplicate }.map { it.trackId }.toSet()
    }

    fun clearSelection() {
        _selectedTrackIds.value = emptySet()
    }

    fun openAlternateSourcePicker(track: ResolvedTrack) {
        _alternatePicker.value = AlternatePickerState(
            track = track,
            loading = track.candidates.isEmpty(),
            candidates = track.candidates
        )
        if (track.candidates.isEmpty()) {
            viewModelScope.launch {
                val enriched = runCatching { coordinator.enrichWithStreamMatches(track) }.getOrDefault(track)
                applyCandidateUpdateToSearch(enriched)
                _alternatePicker.value = AlternatePickerState(
                    track = enriched,
                    loading = false,
                    candidates = enriched.candidates
                )
            }
        }
    }

    fun refreshAlternateCandidates(track: ResolvedTrack) {
        _alternatePicker.value = AlternatePickerState(track = track, loading = true, candidates = track.candidates)
        viewModelScope.launch {
            val enriched = runCatching { coordinator.enrichWithStreamMatches(track) }.getOrDefault(track)
            applyCandidateUpdateToSearch(enriched)
            _alternatePicker.value = AlternatePickerState(
                track = enriched,
                loading = false,
                candidates = enriched.candidates
            )
        }
    }

    fun selectAlternateCandidate(track: ResolvedTrack, candidate: TrackCandidate) {
        val updated = track.copy(
            streamUrl = candidate.streamUrl,
            streamFormat = candidate.format,
            streamBitrateKbps = candidate.bitrateKbps,
            streamProvider = candidate.provider,
            matchScore = candidate.matchScore
        )
        applyCandidateUpdateToSearch(updated)
        viewModelScope.launch {
            val queued = repository.getQueueTrack(track.trackId)
            if (queued != null) {
                repository.updateQueueTrack(
                    queued.copy(
                        streamUrl = candidate.streamUrl,
                        streamFormat = candidate.format,
                        streamBitrateKbps = candidate.bitrateKbps,
                        streamProvider = candidate.provider,
                        matchScore = candidate.matchScore,
                        status = if (queued.status == QueueStatus.FAILED) QueueStatus.QUEUED else queued.status,
                        errorCategory = if (queued.status == QueueStatus.FAILED) "" else queued.errorCategory,
                        errorMessage = if (queued.status == QueueStatus.FAILED) "" else queued.errorMessage,
                        updatedAt = System.currentTimeMillis()
                    )
                )
                if (queued.status == QueueStatus.FAILED) {
                    downloadEngine.kickQueue()
                }
            }
        }
        _alternatePicker.value = null
        _snackbarMessage.tryEmit("Matched with ${candidate.provider} (${candidate.matchScore}%)")
    }

    fun openAlternateSourcePickerForQueue(track: QueueTrackEntity) {
        val platform = ProviderType.entries.firstOrNull { it.displayName == track.platform } ?: ProviderType.JIOSAAVN
        val resolved = ResolvedTrack(
            trackId = track.trackId,
            title = track.title,
            artists = track.artistsCsv.split(',').map { it.trim() }.filter { it.isNotBlank() },
            album = track.album,
            trackNumber = track.trackNumber,
            year = track.year,
            genre = track.genre,
            durationSec = track.durationSec,
            platform = platform,
            sourceUrl = track.sourceUrl,
            coverUrl = track.coverUrl,
            streamUrl = track.streamUrl,
            streamFormat = track.streamFormat,
            streamBitrateKbps = track.streamBitrateKbps,
            streamProvider = track.streamProvider,
            matchScore = track.matchScore,
            candidates = coordinator.decodeCandidates(track.candidatesJson),
            isPodcastEpisode = track.isPodcastEpisode
        )
        openAlternateSourcePicker(resolved)
    }

    fun dismissAlternatePicker() {
        _alternatePicker.value = null
    }

    private fun applyCandidateUpdateToSearch(updated: ResolvedTrack) {
        _searchState.update { state ->
            if (state is SearchUiState.Success) {
                val list = state.tracks.map { if (it.trackId == updated.trackId) updated else it }
                state.copy(
                    tracks = list,
                    collection = state.collection?.copy(tracks = list)
                )
            } else state
        }
    }

    fun enqueueSelectedTracks() {
        val success = _searchState.value as? SearchUiState.Success ?: return
        val selected = success.tracks.filter { it.trackId in _selectedTrackIds.value }
        if (selected.isEmpty()) {
            _snackbarMessage.tryEmit("Select at least one track to queue.")
            return
        }
        enqueueTracks(selected, playlistName = success.collection?.takeIf { it.isPlaylist }?.title.orEmpty())
        _selectedTrackIds.value = emptySet()
    }

    fun enqueueSingleTrack(track: ResolvedTrack) {
        val col = (_searchState.value as? SearchUiState.Success)?.collection
        enqueueTracks(listOf(track), playlistName = col?.takeIf { it.isPlaylist }?.title.orEmpty())
    }

    private fun enqueueTracks(tracks: List<ResolvedTrack>, playlistName: String) {
        if (!notificationPrompted) {
            notificationPrompted = true
            _requestNotificationPermission.tryEmit(Unit)
        }
        viewModelScope.launch {
            val entities = tracks.mapIndexed { idx, t ->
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
                    candidatesJson = coordinator.encodeCandidates(t.candidates),
                    status = QueueStatus.QUEUED,
                    progress = 0f,
                    speedBytesPerSec = 0L,
                    errorCategory = "",
                    errorMessage = "",
                    retryCount = 0,
                    outputUri = "",
                    lyricsLrc = "",
                    playlistName = playlistName,
                    isPodcastEpisode = t.isPodcastEpisode,
                    chaptersJson = runCatching { chapterAdapter.toJson(t.chapters) }.getOrDefault("[]"),
                    sortOrder = idx
                )
            }
            repository.enqueueTracks(entities)
            downloadEngine.kickQueue()
            _snackbarMessage.tryEmit("Added ${entities.size} track(s) to queue.")
        }
    }

    fun saveCurrentPlaylistForSync() {
        val col = (_searchState.value as? SearchUiState.Success)?.collection ?: return
        viewModelScope.launch {
            repository.savePlaylistForSync(
                SyncedPlaylistEntity(
                    url = col.link,
                    name = col.title,
                    platform = col.platform.displayName,
                    coverUrl = col.coverUrl,
                    autoSyncEnabled = true,
                    syncIntervalHours = 12,
                    lastSyncedAt = System.currentTimeMillis(),
                    knownTrackCount = col.tracks.size
                )
            )
            _snackbarMessage.tryEmit("Saved \"${col.title}\" for auto-sync.")
        }
    }

    fun togglePlaylistAutoSync(id: Long, enabled: Boolean) {
        viewModelScope.launch { repository.togglePlaylistAutoSync(id, enabled) }
    }

    fun syncPlaylistNow(playlist: SyncedPlaylistEntity) {
        performSearch(playlist.url)
        _snackbarMessage.tryEmit("Checking \"${playlist.name}\" for new tracks…")
    }

    fun deleteSyncedPlaylist(id: Long) {
        viewModelScope.launch { repository.deleteSyncedPlaylist(id) }
    }

    fun deleteHistoryItem(record: HistoryRecordEntity) {
        viewModelScope.launch {
            repository.deleteHistory(record.id)
            _deletedHistoryUndo.tryEmit(record)
        }
    }

    fun undoDeleteHistory(record: HistoryRecordEntity) {
        viewModelScope.launch {
            repository.recordHistory(record)
        }
    }

    fun openFolder(uriOrEmpty: String) {
        val target = uriOrEmpty.ifBlank { settingsRepo.current.downloadTreeUri }
        if (target.isBlank()) {
            _snackbarMessage.tryEmit("Downloads are saved in app storage. Choose a folder in Settings to browse.")
            return
        }
        val opened = safHelper.openFolder(target)
        if (!opened) {
            _snackbarMessage.tryEmit("No file manager available to open this folder.")
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            repository.clearHistory()
            _snackbarMessage.tryEmit("History cleared.")
        }
    }

    // Queue actions
    fun pauseTrack(trackId: String) = downloadEngine.pauseTrack(trackId)
    fun resumeTrack(trackId: String) = downloadEngine.resumeTrack(trackId)
    fun cancelTrack(trackId: String) = downloadEngine.cancelTrack(trackId)
    fun pauseAllQueue() = downloadEngine.pauseAll()
    fun retryFailedQueue() = downloadEngine.retryFailed()
    fun kickQueueNow() = downloadEngine.kickQueue()
    fun clearCompletedQueue() {
        viewModelScope.launch { repository.clearCompletedQueue() }
    }

    fun moveQueueTrackUp(track: QueueTrackEntity) {
        val list = queue.value
        val idx = list.indexOfFirst { it.trackId == track.trackId }
        if (idx > 0) {
            viewModelScope.launch { repository.swapQueueOrder(list[idx], list[idx - 1]) }
        }
    }

    fun moveQueueTrackDown(track: QueueTrackEntity) {
        val list = queue.value
        val idx = list.indexOfFirst { it.trackId == track.trackId }
        if (idx in 0 until list.lastIndex) {
            viewModelScope.launch { repository.swapQueueOrder(list[idx], list[idx + 1]) }
        }
    }

    // SAF Directory Picker
    fun setDownloadTreeUri(uri: Uri) {
        runCatching {
            app.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        val label = safHelper.getDisplayFolderName(uri)
        viewModelScope.launch {
            settingsRepo.update { it.copy(downloadTreeUri = uri.toString(), downloadDirectoryLabel = label) }
            _snackbarMessage.tryEmit("Download folder set to $label")
        }
    }

    fun resetDownloadLocationToAppStorage() {
        viewModelScope.launch {
            settingsRepo.update {
                it.copy(
                    downloadTreeUri = "",
                    downloadDirectoryLabel = AppDefaults.DOWNLOAD_DIRECTORY_LABEL
                )
            }
            _snackbarMessage.tryEmit("Download folder reset to App Storage.")
        }
    }

    fun organizeExistingFiles() {
        viewModelScope.launch {
            val result = fileOrganizer.organizeAll()
            refreshStorageBreakdown()
            _snackbarMessage.tryEmit(result.summaryMessage())
        }
    }

    // Local audio import via SAF OpenMultipleDocuments
    fun importLocalAudioUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            var count = 0
            for (uri in uris) {
                runCatching {
                    app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val doc = DocumentFile.fromSingleUri(app, uri)
                val fallbackTitle = doc?.name?.substringBeforeLast('.').orEmpty().ifBlank { "Imported Audio" }
                val retriever = MediaMetadataRetriever()
                val item = try {
                    retriever.setDataSource(app, uri)
                    val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() } ?: fallbackTitle
                    val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() } ?: "Local Artist"
                    val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.takeIf { it.isNotBlank() } ?: "Local Library"
                    val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    val bitrateKbps = (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0) / 1000
                    val ext = doc?.name?.substringAfterLast('.', "audio").orEmpty().uppercase()
                    LocalAudioItemEntity(
                        trackId = "local:${uri.toString().hashCode()}",
                        title = title,
                        artist = artist,
                        album = album,
                        durationMs = durMs,
                        contentUri = uri.toString(),
                        artworkUri = "",
                        format = ext,
                        bitrateKbps = bitrateKbps,
                        lyricsLrc = "",
                        chaptersJson = "[]"
                    )
                } finally {
                    runCatching { retriever.release() }
                }
                repository.addLocalAudio(item)
                count++
            }
            _snackbarMessage.tryEmit("Imported $count local audio file(s).")
        }
    }

    fun deleteLocalAudio(id: Long) {
        viewModelScope.launch {
            val target = localAudio.value.firstOrNull { it.id == id }
            repository.deleteLocalAudio(id)
            if (target != null) {
                playback.handleDeletedTracks(setOf(target.contentUri))
                _deletedLocalAudioUndo.tryEmit(target)
            }
        }
    }

    fun undoDeleteLocalAudio(item: LocalAudioItemEntity) {
        viewModelScope.launch {
            repository.addLocalAudio(item)
        }
    }

    fun deleteLocalAudioBatch(items: List<LocalAudioItemEntity>, deleteFilesFromDevice: Boolean) {
        if (items.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val ids = items.map { it.id }
            val uris = items.map { it.contentUri }.toSet()
            var filesRemoved = 0
            if (deleteFilesFromDevice) {
                for (item in items) {
                    val uriStr = item.contentUri
                    val removed = runCatching {
                        when {
                            uriStr.startsWith("content://") -> {
                                val parsed = Uri.parse(uriStr)
                                DocumentFile.fromSingleUri(app, parsed)?.delete() == true
                            }
                            uriStr.startsWith("file://") -> {
                                val path = Uri.parse(uriStr).path.orEmpty()
                                path.isNotBlank() && File(path).delete()
                            }
                            else -> false
                        }
                    }.getOrDefault(false)
                    if (removed) filesRemoved++
                }
            }
            repository.deleteLocalAudioBatch(ids)
            playback.handleDeletedTracks(uris)
            refreshStorageBreakdown()
            val msg = if (deleteFilesFromDevice) {
                "Removed ${items.size} track(s) ($filesRemoved file(s) deleted from device)."
            } else {
                "Removed ${items.size} track(s) from Library."
            }
            _snackbarMessage.tryEmit(msg)
        }
    }

    // Storage breakdown & safe cache cleaning
    fun refreshStorageBreakdown() {
        viewModelScope.launch {
            _storageBreakdown.update { it.copy(isScanning = true) }
            val result = StorageUtils.computeBreakdown(app)
            _storageBreakdown.value = result
        }
    }

    fun clearImageCache() {
        viewModelScope.launch {
            _storageBreakdown.update { it.copy(isClearing = true) }
            val freed = StorageUtils.clearImageCache(app)
            val updated = StorageUtils.computeBreakdown(app)
            _storageBreakdown.value = updated
            _snackbarMessage.tryEmit("Cleared ${StorageUtils.formatBytes(freed)} of image cache.")
        }
    }

    fun clearTempCache() {
        viewModelScope.launch {
            if (downloadEngine.isRunning.value) {
                _snackbarMessage.tryEmit("Cannot clear active temp files while downloads are running.")
                return@launch
            }
            _storageBreakdown.update { it.copy(isClearing = true) }
            val freed = StorageUtils.clearTempCache(app, protectActiveDownloads = true)
            val updated = StorageUtils.computeBreakdown(app)
            _storageBreakdown.value = updated
            _snackbarMessage.tryEmit("Cleared ${StorageUtils.formatBytes(freed)} of temp cache.")
        }
    }

    fun clearAllCaches() {
        viewModelScope.launch {
            _storageBreakdown.update { it.copy(isClearing = true) }
            val freed = StorageUtils.clearAllCaches(
                context = app,
                protectActiveDownloads = downloadEngine.isRunning.value
            )
            val updated = StorageUtils.computeBreakdown(app)
            _storageBreakdown.value = updated
            _snackbarMessage.tryEmit("Cleared ${StorageUtils.formatBytes(freed)} across app caches.")
        }
    }

    // Playback actions
    fun playLocalTrack(item: LocalAudioItemEntity) {
        val list = localAudio.value.ifEmpty { listOf(item) }
        val idx = list.indexOfFirst { it.contentUri == item.contentUri }.coerceAtLeast(0)
        playback.playQueue(list, idx)
    }

    fun playCompletedQueueTrack(track: QueueTrackEntity) {
        if (track.outputUri.isBlank()) return
        val match = localAudio.value.firstOrNull { it.contentUri == track.outputUri }
        if (match != null) {
            playLocalTrack(match)
        } else {
            val temp = LocalAudioItemEntity(
                trackId = track.trackId,
                title = track.title,
                artist = track.artistsCsv,
                album = track.album,
                durationMs = track.durationSec * 1000L,
                contentUri = track.outputUri,
                artworkUri = track.coverUrl,
                format = track.streamFormat.uppercase(),
                bitrateKbps = track.streamBitrateKbps,
                lyricsLrc = track.lyricsLrc,
                chaptersJson = track.chaptersJson
            )
            playback.playQueue(listOf(temp), 0)
        }
    }

    fun togglePlayPause() = playback.togglePlayPause()
    fun skipNext() = playback.skipNext()
    fun skipPrevious() = playback.skipPrevious()
    fun seekTo(ms: Long) = playback.seekTo(ms)
    fun toggleShuffle() = playback.toggleShuffle()
    fun cycleRepeatMode() = playback.cycleRepeatMode()
    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.5f)
        playback.setPlaybackSpeed(clamped)
        viewModelScope.launch { settingsRepo.update { it.copy(playbackSpeed = clamped) } }
    }
    fun setSkipSilence(enabled: Boolean) {
        playback.setSkipSilence(enabled)
        viewModelScope.launch { settingsRepo.update { it.copy(skipSilenceEnabled = enabled) } }
    }
    fun setSleepTimer(option: SleepTimerOption) = playback.setSleepTimer(option)
    fun dismissPlayer() = playback.dismissPlayer()

    // Settings updates
    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            val prev = settingsRepo.current
            settingsRepo.update(transform)
            val next = settingsRepo.current
            if (prev.syncWifiOnly != next.syncWifiOnly || prev.syncRequireCharging != next.syncRequireCharging) {
                runCatching {
                    PlaylistSyncWorker.schedule(
                        context = app,
                        wifiOnly = next.syncWifiOnly,
                        requireCharging = next.syncRequireCharging,
                        replaceExisting = true
                    )
                }
            }
        }
    }

    fun resetCredentials() {
        viewModelScope.launch {
            settingsRepo.resetCredentialsToDefaults()
            _snackbarMessage.tryEmit("Credentials reset to static defaults.")
        }
    }

    // JSON Backup Export & Import via SAF
    fun exportBackupToUri(uri: Uri, includeCredentials: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val cfg = settingsRepo.current
                val hist = repository.getHistorySnapshot().map {
                    BackupHistoryItem(it.link, it.title, it.subtitle, it.platform, it.coverUrl, it.trackCount, it.folderUri, it.timestamp)
                }
                val pls = repository.getSyncedPlaylistsSnapshot().map {
                    BackupPlaylistItem(it.url, it.name, it.platform, it.coverUrl, it.autoSyncEnabled, it.syncIntervalHours, it.lastSyncedAt, it.knownTrackCount)
                }
                val payload = AppBackupPayload(
                    schemaVersion = 1,
                    exportedAt = System.currentTimeMillis(),
                    includesCredentials = includeCredentials,
                    credentials = if (includeCredentials) EncryptedCredentialsBundle(
                        spotifyClientId = cfg.spotifyClientId,
                        spotifyClientSecret = cfg.spotifyClientSecret,
                        youtubeApiKey = cfg.youtubeApiKey,
                        soundCloudClientId = cfg.soundCloudClientId,
                        soundCloudAltClientId = cfg.soundCloudAltClientId,
                        gaanaToken = cfg.gaanaToken,
                        analyticsAppKey = cfg.analyticsAppKey
                    ) else null,
                    corsProxyUrl = cfg.corsProxyUrl,
                    enableCorsProxyOnNative = cfg.enableCorsProxyOnNative,
                    connectTimeoutSeconds = cfg.connectTimeoutSeconds,
                    socketTimeoutSeconds = cfg.socketTimeoutSeconds,
                    analyticsEnabled = cfg.analyticsEnabled,
                    analyticsServerUrl = cfg.analyticsServerUrl,
                    maxConcurrentDownloads = cfg.maxConcurrentDownloads,
                    preferredFormat = cfg.preferredFormat.name,
                    preferredBitrateKbps = cfg.preferredBitrateKbps,
                    fileOrganizationMode = cfg.fileOrganizationMode.name,
                    fileNamingTemplate = cfg.fileNamingTemplate,
                    duplicatePolicy = cfg.duplicatePolicy.name,
                    autoExportM3u8 = cfg.autoExportM3u8,
                    autoFetchLyrics = cfg.autoFetchLyrics,
                    autoRetryCount = cfg.autoRetryCount,
                    playbackSpeed = cfg.playbackSpeed,
                    skipSilenceEnabled = cfg.skipSilenceEnabled,
                    wifiOnlyDownloads = cfg.wifiOnlyDownloads,
                    syncWifiOnly = cfg.syncWifiOnly,
                    syncRequireCharging = cfg.syncRequireCharging,
                    themeMode = cfg.themeMode.name,
                    history = hist,
                    syncedPlaylists = pls
                )
                val json = backupAdapter.toJson(payload)
                app.contentResolver.openOutputStream(uri, "wt")?.use {
                    it.write(json.toByteArray(Charsets.UTF_8))
                } ?: error("Cannot write backup file.")
                _snackbarMessage.tryEmit("Backup exported (${hist.size} history, ${pls.size} playlists).")
            }.onFailure {
                _snackbarMessage.tryEmit("Export failed: ${it.message}")
            }
        }
    }

    fun importBackupFromUri(uri: Uri, restoreCredentials: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val raw = app.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: error("Cannot read backup file.")
                val payload = backupAdapter.fromJson(raw) ?: error("Invalid JSON backup format.")
                if (payload.schemaVersion !in 1..5) error("Unsupported backup schema version: ${payload.schemaVersion}")

                settingsRepo.applyBackup(payload, restoreCredentials)
                if (payload.history.isNotEmpty()) {
                    repository.restoreHistory(
                        payload.history.map {
                            HistoryRecordEntity(
                                link = it.link,
                                title = it.title,
                                subtitle = it.subtitle,
                                platform = it.platform,
                                coverUrl = it.coverUrl,
                                trackCount = it.trackCount,
                                folderUri = it.folderUri,
                                timestamp = it.timestamp
                            )
                        }
                    )
                }
                if (payload.syncedPlaylists.isNotEmpty()) {
                    repository.restoreSyncedPlaylists(
                        payload.syncedPlaylists.map {
                            SyncedPlaylistEntity(
                                url = it.url,
                                name = it.name,
                                platform = it.platform,
                                coverUrl = it.coverUrl,
                                autoSyncEnabled = it.autoSyncEnabled,
                                syncIntervalHours = it.syncIntervalHours,
                                lastSyncedAt = it.lastSyncedAt,
                                knownTrackCount = it.knownTrackCount
                            )
                        }
                    )
                }
                _snackbarMessage.tryEmit("Backup restored successfully.")
            }.onFailure {
                _snackbarMessage.tryEmit("Import failed: ${it.message}")
            }
        }
    }
}
