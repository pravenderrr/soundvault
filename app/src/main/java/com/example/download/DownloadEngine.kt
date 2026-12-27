package com.example.download

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.example.core.AnalyticsManager
import com.example.core.ErrorCategory
import com.example.core.NetworkObserver
import com.example.core.SettingsRepository
import com.example.data.db.MusicRepository
import com.example.data.db.QueueStatus
import com.example.data.db.QueueTrackEntity
import com.example.network.ProviderException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.min
import kotlin.math.pow

data class TrackProgressSnapshot(
    val status: String,
    val progress: Float,
    val speedBytesPerSec: Long
)

/**
 * Bounded concurrent download engine reading `maxConcurrentDownloads` dynamically from Settings,
 * using immutable StateFlow map updates (zero shared HashMap races) and exponential retry backoff.
 */
class DownloadEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settingsRepository: SettingsRepository,
    private val repository: MusicRepository,
    private val streamingDownloader: StreamingDownloader,
    private val analyticsManager: AnalyticsManager,
    private val networkObserver: NetworkObserver
) {
    private val stateMutex = Mutex()
    private val activeJobs = mutableMapOf<String, Job>()
    private var pausedForWifi = false

    private val _progressMap = MutableStateFlow<Map<String, TrackProgressSnapshot>>(emptyMap())
    val progressMap: StateFlow<Map<String, TrackProgressSnapshot>> = _progressMap.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _waitingForWifi = MutableStateFlow(false)
    val waitingForWifi: StateFlow<Boolean> = _waitingForWifi.asStateFlow()

    private val _activeTrackIds = MutableStateFlow<Set<String>>(emptySet())
    val activeTrackIds: StateFlow<Set<String>> = _activeTrackIds.asStateFlow()

    init {
        scope.launch {
            networkObserver.isUnmetered.collect { unmetered ->
                if (!settingsRepository.current.wifiOnlyDownloads) {
                    _waitingForWifi.value = false
                    return@collect
                }
                if (unmetered) {
                    _waitingForWifi.value = false
                    if (pausedForWifi || repository.getTracksByStatus(QueueStatus.QUEUED).isNotEmpty()) {
                        pausedForWifi = false
                        startForegroundServiceIfNeeded()
                        dispatchAvailable()
                    }
                } else {
                    requeueActiveForWifi()
                }
            }
        }
        scope.launch {
            settingsRepository.settings.collect { cfg ->
                if (!cfg.wifiOnlyDownloads) {
                    _waitingForWifi.value = false
                    if (pausedForWifi) {
                        pausedForWifi = false
                        if (repository.getTracksByStatus(QueueStatus.QUEUED).isNotEmpty()) {
                            startForegroundServiceIfNeeded()
                            dispatchAvailable()
                        }
                    }
                } else if (!networkObserver.isUnmetered.value) {
                    requeueActiveForWifi()
                }
            }
        }
    }

    private suspend fun requeueActiveForWifi() {
        val activeIds = stateMutex.withLock { activeJobs.keys.toList() }
        val hasQueued = repository.getTracksByStatus(QueueStatus.QUEUED).isNotEmpty()
        if (activeIds.isNotEmpty() || hasQueued) {
            pausedForWifi = true
            _waitingForWifi.value = true
        }
        for (id in activeIds) {
            val cur = repository.getQueueTrack(id)
            val progress = _progressMap.value[id]?.progress ?: cur?.progress ?: 0f
            // Mark QUEUED before cancelling so CancellationException handler keeps it queued for auto-resume
            repository.updateProgress(id, QueueStatus.QUEUED, progress, 0L)
            _progressMap.update { prev ->
                prev + (id to TrackProgressSnapshot(QueueStatus.QUEUED, progress, 0L))
            }
            stateMutex.withLock {
                activeJobs[id]?.cancel()
            }
        }
    }

    fun kickQueue() {
        scope.launch {
            val queued = repository.getTracksByStatus(QueueStatus.QUEUED)
            if (queued.isNotEmpty()) {
                if (isBlockedByWifiPolicy()) {
                    pausedForWifi = true
                    _waitingForWifi.value = true
                    return@launch
                }
                _waitingForWifi.value = false
                startForegroundServiceIfNeeded()
                dispatchAvailable()
            } else {
                _waitingForWifi.value = false
            }
        }
    }

    private fun isBlockedByWifiPolicy(): Boolean {
        return settingsRepository.current.wifiOnlyDownloads && !networkObserver.isUnmetered.value
    }

    private suspend fun dispatchAvailable() {
        val maxParallel = settingsRepository.current.maxConcurrentDownloads.coerceIn(1, 5)
        val queued = repository.getTracksByStatus(QueueStatus.QUEUED)

        if (queued.isNotEmpty() && isBlockedByWifiPolicy()) {
            pausedForWifi = true
            _waitingForWifi.value = true
            return
        }
        _waitingForWifi.value = false

        stateMutex.withLock {
            val availableSlots = (maxParallel - activeJobs.size).coerceAtLeast(0)
            if (availableSlots == 0 || queued.isEmpty()) {
                _isRunning.value = activeJobs.isNotEmpty()
                _activeTrackIds.value = activeJobs.keys.toSet()
                return
            }

            val toStart = queued.filter { it.trackId !in activeJobs.keys }.take(availableSlots)
            for (track in toStart) {
                // Atomically transition to RESOLVING before launching so concurrent dispatches never double-start
                repository.updateProgress(track.trackId, QueueStatus.RESOLVING, 0.02f, 0L)
                _progressMap.update { prev ->
                    prev + (track.trackId to TrackProgressSnapshot(QueueStatus.RESOLVING, 0.02f, 0L))
                }
                val job = scope.launch { runTrackWithRetry(track) }
                activeJobs[track.trackId] = job
            }
            _isRunning.value = activeJobs.isNotEmpty()
            _activeTrackIds.value = activeJobs.keys.toSet()
        }
    }

    private suspend fun runTrackWithRetry(initialTrack: QueueTrackEntity) {
        val maxRetries = settingsRepository.current.autoRetryCount.coerceIn(0, 5)
        var attempt = initialTrack.retryCount
        var currentTrack = initialTrack

        try {
            while (true) {
                try {
                    val finished = streamingDownloader.downloadAndStore(
                        track = currentTrack,
                        onProgress = { status, progress, speed ->
                            _progressMap.update { prev ->
                                prev + (currentTrack.trackId to TrackProgressSnapshot(status, progress, speed))
                            }
                            if (status != QueueStatus.DOWNLOADING || progress == 0.05f || progress >= 0.90f) {
                                repository.updateProgress(currentTrack.trackId, status, progress, speed)
                            }
                        }
                    )
                    repository.updateQueueTrack(finished)
                    analyticsManager.trackEvent(
                        "track_download_completed",
                        mapOf("provider" to finished.streamProvider, "format" to finished.streamFormat)
                    )
                    break
                } catch (ce: CancellationException) {
                    val latest = repository.getQueueTrack(currentTrack.trackId)
                    if (latest != null && latest.status != QueueStatus.PAUSED && latest.status != QueueStatus.QUEUED) {
                        repository.updateProgress(currentTrack.trackId, QueueStatus.PAUSED, latest.progress, 0L)
                        _progressMap.update { prev ->
                            prev + (currentTrack.trackId to TrackProgressSnapshot(QueueStatus.PAUSED, latest.progress, 0L))
                        }
                    }
                    throw ce
                } catch (pe: ProviderException) {
                    if (pe.category.retryable && attempt < maxRetries) {
                        attempt++
                        currentTrack = currentTrack.copy(retryCount = attempt)
                        repository.updateQueueTrack(currentTrack)
                        val backoffMs = pe.retryAfterSeconds?.let { (it * 1000L).coerceAtMost(20_000L) }
                            ?: min(15_000L, (1500.0 * 2.0.pow(attempt - 1)).toLong())
                        delay(backoffMs)
                    } else {
                        markFailed(currentTrack.trackId, pe.category, pe.message)
                        break
                    }
                } catch (e: Exception) {
                    markFailed(currentTrack.trackId, ErrorCategory.UNKNOWN, e.message ?: "Unexpected transfer error.")
                    break
                }
            }
        } finally {
            stateMutex.withLock {
                activeJobs.remove(currentTrack.trackId)
                _isRunning.value = activeJobs.isNotEmpty()
                _activeTrackIds.value = activeJobs.keys.toSet()
            }
            dispatchAvailable()
        }
    }

    private suspend fun markFailed(trackId: String, category: ErrorCategory, message: String) {
        _progressMap.update { prev ->
            prev + (trackId to TrackProgressSnapshot(QueueStatus.FAILED, 0f, 0L))
        }
        repository.updateProgress(
            trackId = trackId,
            status = QueueStatus.FAILED,
            progress = 0f,
            speedBytesPerSec = 0L,
            errorCategory = category.name,
            errorMessage = message
        )
    }

    fun pauseTrack(trackId: String) {
        scope.launch {
            repository.updateProgress(trackId, QueueStatus.PAUSED, _progressMap.value[trackId]?.progress ?: 0f, 0L)
            stateMutex.withLock {
                activeJobs[trackId]?.cancel()
            }
            _progressMap.update { prev ->
                val cur = prev[trackId]
                prev + (trackId to TrackProgressSnapshot(QueueStatus.PAUSED, cur?.progress ?: 0f, 0L))
            }
        }
    }

    fun resumeTrack(trackId: String) {
        scope.launch {
            val cur = repository.getQueueTrack(trackId) ?: return@launch
            repository.updateQueueTrack(
                cur.copy(status = QueueStatus.QUEUED, errorCategory = "", errorMessage = "", updatedAt = System.currentTimeMillis())
            )
            _progressMap.update { prev ->
                prev + (trackId to TrackProgressSnapshot(QueueStatus.QUEUED, cur.progress, 0L))
            }
            startForegroundServiceIfNeeded()
            dispatchAvailable()
        }
    }

    fun cancelTrack(trackId: String) {
        scope.launch {
            stateMutex.withLock {
                activeJobs[trackId]?.cancel()
                activeJobs.remove(trackId)
            }
            repository.removeQueueTrack(trackId)
            _progressMap.update { it - trackId }
        }
    }

    fun pauseAll() {
        scope.launch {
            val toPause = repository.getTracksByStatus(QueueStatus.QUEUED) +
                repository.getTracksByStatus(QueueStatus.DOWNLOADING) +
                repository.getTracksByStatus(QueueStatus.RESOLVING)
            toPause.forEach {
                repository.updateProgress(it.trackId, QueueStatus.PAUSED, it.progress, 0L)
            }
            stateMutex.withLock {
                activeJobs.values.forEach { it.cancel() }
                activeJobs.clear()
                _isRunning.value = false
                _activeTrackIds.value = emptySet()
            }
        }
    }

    fun retryFailed() {
        scope.launch {
            repository.retryAllFailed()
            startForegroundServiceIfNeeded()
            dispatchAvailable()
        }
    }

    private fun startForegroundServiceIfNeeded() {
        runCatching {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = DownloadForegroundService.ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
