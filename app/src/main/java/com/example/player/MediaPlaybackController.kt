package com.example.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.example.core.ArtworkUrlUpgrader
import com.example.data.db.LocalAudioItemEntity
import com.example.network.ChapterItem
import com.google.common.util.concurrent.ListenableFuture
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class LyricLine(val timeMs: Long, val text: String)

enum class SleepTimerOption(val label: String, val minutes: Int) {
    OFF("Off", 0),
    MIN_15("15 min", 15),
    MIN_30("30 min", 30),
    MIN_45("45 min", 45),
    MIN_60("60 min", 60),
    END_OF_TRACK("End of track", -1)
}

data class PlaybackState(
    val currentTrack: LocalAudioItemEntity? = null,
    val queue: List<LocalAudioItemEntity> = emptyList(),
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val lyrics: List<LyricLine> = emptyList(),
    val chapters: List<ChapterItem> = emptyList(),
    val playbackSpeed: Float = 1.0f,
    val skipSilenceEnabled: Boolean = false,
    val sleepTimerOption: SleepTimerOption = SleepTimerOption.OFF,
    val sleepRemainingSec: Int = 0
)

/**
 * Lifecycle-safe Media3 MediaController wrapper exposing playback state, queue controls,
 * synced LRC lyrics parsing, and sleep timer countdown.
 */
class MediaPlaybackController(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var positionTickerJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var pauseAfterCurrentTrack = false

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying) }
            if (isPlaying) {
                startTicker()
            } else {
                positionTickerJob?.cancel()
                controller?.let { _positionMs.value = it.currentPosition.coerceAtLeast(0L) }
            }
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            _state.update { it.copy(playbackSpeed = clampSpeed(playbackParameters.speed)) }
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            _state.update { it.copy(shuffleEnabled = shuffleModeEnabled) }
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            _state.update { it.copy(repeatMode = repeatMode) }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (pauseAfterCurrentTrack && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                pauseAfterCurrentTrack = false
                controller?.pause()
                _state.update { it.copy(sleepTimerOption = SleepTimerOption.OFF, sleepRemainingSec = 0) }
            }
            syncCurrentTrack()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            syncCurrentTrack()
        }
    }

    fun connect() {
        if (controller != null || controllerFuture != null) return
        val sessionToken = SessionToken(context, ComponentName(context, MediaPlaybackService::class.java))
        val future = MediaController.Builder(context, sessionToken).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                runCatching {
                    val ctrl = future.get()
                    controller = ctrl
                    ctrl.addListener(listener)
                    applyAudioOptionsToController(ctrl)
                    if (ctrl.isPlaying) startTicker()
                    syncCurrentTrack()
                }.onFailure {
                    controllerFuture = null
                    controller = null
                }
            },
            ContextCompat.getMainExecutor(context)
        )
    }

    fun playQueue(items: List<LocalAudioItemEntity>, startIndex: Int = 0) {
        if (items.isEmpty()) return
        val safeIndex = startIndex.coerceIn(0, items.lastIndex)
        _positionMs.value = 0L
        _state.update {
            it.copy(
                queue = items,
                currentTrack = items[safeIndex],
                positionMs = 0L,
                lyrics = parseLrc(items[safeIndex].lyricsLrc),
                chapters = parseChapters(items[safeIndex].chaptersJson)
            )
        }
        val ctrl = controller
        if (ctrl == null) {
            connect()
            scope.launch(Dispatchers.Main.immediate) {
                repeat(15) {
                    delay(120)
                    val readyCtrl = controller
                    if (readyCtrl != null) {
                        applyQueueToController(readyCtrl, items, safeIndex)
                        return@launch
                    }
                }
            }
        } else {
            applyQueueToController(ctrl, items, safeIndex)
        }
    }

    private fun applyQueueToController(ctrl: MediaController, items: List<LocalAudioItemEntity>, startIndex: Int) {
        val mediaItems = items.map { item ->
            val metadata = MediaMetadata.Builder()
                .setTitle(item.title)
                .setArtist(item.artist)
                .setAlbumTitle(item.album)
                .apply {
                    val art = item.artworkUri.trim()
                    if (ArtworkUrlUpgrader.isRenderableArtworkUri(art)) {
                        setArtworkUri(Uri.parse(art))
                    }
                }
                .build()
            MediaItem.Builder()
                .setMediaId(item.contentUri)
                .setUri(Uri.parse(item.contentUri))
                .setMediaMetadata(metadata)
                .build()
        }
        ctrl.setMediaItems(mediaItems, startIndex, 0L)
        ctrl.prepare()
        ctrl.play()
    }

    fun togglePlayPause() {
        val ctrl = controller ?: return
        if (ctrl.isPlaying) ctrl.pause() else ctrl.play()
    }

    fun skipNext() {
        controller?.seekToNextMediaItem()
    }

    fun skipPrevious() {
        controller?.seekToPreviousMediaItem()
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        controller?.seekTo(clamped)
        _positionMs.value = clamped
        _state.update { it.copy(positionMs = clamped) }
    }

    fun toggleShuffle() {
        val ctrl = controller ?: return
        ctrl.shuffleModeEnabled = !ctrl.shuffleModeEnabled
    }

    fun cycleRepeatMode() {
        val ctrl = controller ?: return
        ctrl.repeatMode = when (ctrl.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    fun setSleepTimer(option: SleepTimerOption) {
        sleepTimerJob?.cancel()
        pauseAfterCurrentTrack = false
        when (option) {
            SleepTimerOption.OFF -> {
                _state.update { it.copy(sleepTimerOption = SleepTimerOption.OFF, sleepRemainingSec = 0) }
            }
            SleepTimerOption.END_OF_TRACK -> {
                pauseAfterCurrentTrack = true
                _state.update { it.copy(sleepTimerOption = option, sleepRemainingSec = 0) }
            }
            else -> {
                val totalSec = option.minutes * 60
                _state.update { it.copy(sleepTimerOption = option, sleepRemainingSec = totalSec) }
                sleepTimerJob = scope.launch(Dispatchers.Main.immediate) {
                    var rem = totalSec
                    while (isActive && rem > 0) {
                        delay(1000L)
                        rem--
                        _state.update { it.copy(sleepRemainingSec = rem) }
                    }
                    if (isActive && rem == 0) {
                        controller?.pause()
                        _state.update { it.copy(sleepTimerOption = SleepTimerOption.OFF, sleepRemainingSec = 0) }
                    }
                }
            }
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = clampSpeed(speed)
        _state.update { it.copy(playbackSpeed = clamped) }
        val ctrl = controller ?: return
        scope.launch(Dispatchers.Main.immediate) {
            ctrl.playbackParameters = PlaybackParameters(clamped)
        }
    }

    fun setSkipSilence(enabled: Boolean) {
        _state.update { it.copy(skipSilenceEnabled = enabled) }
        val ctrl = controller ?: return
        sendSkipSilenceCommand(ctrl, enabled)
    }

    private fun applyAudioOptionsToController(ctrl: MediaController) {
        val snap = _state.value
        ctrl.playbackParameters = PlaybackParameters(clampSpeed(snap.playbackSpeed))
        sendSkipSilenceCommand(ctrl, snap.skipSilenceEnabled)
    }

    private fun sendSkipSilenceCommand(ctrl: MediaController, enabled: Boolean) {
        val args = Bundle().apply {
            putBoolean(MediaPlaybackService.EXTRA_ENABLED, enabled)
        }
        ctrl.sendCustomCommand(
            SessionCommand(MediaPlaybackService.ACTION_SET_SKIP_SILENCE, Bundle.EMPTY),
            args
        )
    }

    fun handleDeletedTracks(deletedContentUris: Set<String>) {
        if (deletedContentUris.isEmpty()) return
        val snap = _state.value
        val remaining = snap.queue.filterNot { it.contentUri in deletedContentUris }
        val currentDeleted = snap.currentTrack?.contentUri in deletedContentUris
        scope.launch(Dispatchers.Main.immediate) {
            if (!currentDeleted) {
                // Remove deleted non-current items from active MediaController timeline too
                controller?.let { ctrl ->
                    for (i in ctrl.mediaItemCount - 1 downTo 0) {
                        if (ctrl.getMediaItemAt(i).mediaId in deletedContentUris) {
                            ctrl.removeMediaItem(i)
                        }
                    }
                }
                _state.update { it.copy(queue = remaining) }
                return@launch
            }
            if (remaining.isEmpty()) {
                controller?.stop()
                controller?.clearMediaItems()
                sleepTimerJob?.cancel()
                pauseAfterCurrentTrack = false
                positionTickerJob?.cancel()
                _positionMs.value = 0L
                _state.update {
                    PlaybackState(
                        playbackSpeed = it.playbackSpeed,
                        skipSilenceEnabled = it.skipSilenceEnabled
                    )
                }
            } else {
                val ctrl = controller
                if (ctrl != null) {
                    applyQueueToController(ctrl, remaining, 0)
                }
                _positionMs.value = 0L
                _state.update {
                    it.copy(
                        queue = remaining,
                        currentTrack = remaining[0],
                        lyrics = parseLrc(remaining[0].lyricsLrc),
                        chapters = parseChapters(remaining[0].chaptersJson),
                        positionMs = 0L
                    )
                }
            }
        }
    }

    fun dismissPlayer() {
        controller?.stop()
        controller?.clearMediaItems()
        sleepTimerJob?.cancel()
        pauseAfterCurrentTrack = false
        positionTickerJob?.cancel()
        _positionMs.value = 0L
        _state.update {
            PlaybackState(
                playbackSpeed = it.playbackSpeed,
                skipSilenceEnabled = it.skipSilenceEnabled
            )
        }
    }

    private fun startTicker() {
        positionTickerJob?.cancel()
        positionTickerJob = scope.launch(Dispatchers.Main.immediate) {
            while (isActive) {
                val ctrl = controller ?: break
                if (!ctrl.isPlaying) {
                    _positionMs.value = ctrl.currentPosition.coerceAtLeast(0L)
                    break
                }
                val dur = ctrl.duration.takeIf { it > 0L } ?: _state.value.currentTrack?.durationMs ?: 0L
                _positionMs.value = ctrl.currentPosition.coerceAtLeast(0L)
                if (dur > 0L && dur != _state.value.durationMs) {
                    _state.update { it.copy(durationMs = dur.coerceAtLeast(0L)) }
                }
                delay(400L)
            }
        }
    }

    private fun syncCurrentTrack() {
        val ctrl = controller ?: return
        val mediaId = ctrl.currentMediaItem?.mediaId ?: return
        val match = _state.value.queue.firstOrNull { it.contentUri == mediaId }
        if (match != null && match.contentUri != _state.value.currentTrack?.contentUri) {
            _state.update {
                it.copy(
                    currentTrack = match,
                    lyrics = parseLrc(match.lyricsLrc),
                    chapters = parseChapters(match.chaptersJson),
                    durationMs = ctrl.duration.takeIf { d -> d > 0L } ?: match.durationMs
                )
            }
        }
    }

    fun release() {
        positionTickerJob?.cancel()
        sleepTimerJob?.cancel()
        controller?.removeListener(listener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
    }

    companion object {
        private val lrcRegex = Regex("""\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?](.*)""")
        private val chapterAdapter by lazy {
            val moshi = Moshi.Builder().build()
            moshi.adapter<List<ChapterItem>>(
                Types.newParameterizedType(List::class.java, ChapterItem::class.java)
            )
        }

        fun clampSpeed(speed: Float): Float = speed.coerceIn(0.5f, 2.5f)

        fun parseChapters(rawJson: String): List<ChapterItem> {
            if (rawJson.isBlank() || rawJson == "[]") return emptyList()
            return runCatching { chapterAdapter.fromJson(rawJson).orEmpty() }
                .getOrDefault(emptyList())
                .sortedBy { it.startMs }
        }

        fun parseLrc(raw: String): List<LyricLine> {
            if (raw.isBlank()) return emptyList()
            val parsed = raw.lines().mapNotNull { line ->
                val match = lrcRegex.matchEntire(line.trim())
                if (match != null) {
                    val min = match.groupValues[1].toLongOrNull() ?: 0L
                    val sec = match.groupValues[2].toLongOrNull() ?: 0L
                    val fracRaw = match.groupValues[3]
                    val ms = when (fracRaw.length) {
                        0 -> 0L
                        1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                        2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                        else -> fracRaw.take(3).toLongOrNull() ?: 0L
                    }
                    val text = match.groupValues[4].trim()
                    if (text.isBlank()) null else LyricLine(min * 60_000L + sec * 1000L + ms, text)
                } else {
                    null
                }
            }.sortedBy { it.timeMs }

            // Plain unsynced lyrics fallback
            if (parsed.isEmpty()) {
                return raw.lines()
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .mapIndexed { idx, line -> LyricLine(idx * 4000L, line) }
            }
            return parsed
        }
    }
}
