package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.FormatListNumbered
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import com.example.R
import com.example.core.AppDefaults
import com.example.core.UrlUtils
import com.example.data.db.LocalAudioItemEntity
import com.example.player.PlaybackState
import com.example.player.SleepTimerOption
import java.util.Locale
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FullPlayerSheet(
    state: PlaybackState,
    positionMs: Long,
    onDismiss: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onSetPlaybackSpeed: (Float) -> Unit,
    onToggleSkipSilence: (Boolean) -> Unit,
    onSelectSleepTimer: (SleepTimerOption) -> Unit,
    onPlayQueueItem: (LocalAudioItemEntity) -> Unit
) {
    val track = state.currentTrack ?: return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var activeTab by remember { mutableIntStateOf(0) }
    var isDraggingSlider by remember { mutableStateOf(false) }
    var dragRatio by remember { mutableFloatStateOf(0f) }

    val durationMs = state.durationMs.coerceAtLeast(1L)
    val livePosRatio = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    val displayedRatio = if (isDraggingSlider) dragRatio else livePosRatio
    val displayedPositionMs = if (isDraggingSlider) (dragRatio * durationMs).toLong() else positionMs

    val hasChapters = state.chapters.isNotEmpty()
    LaunchedEffect(hasChapters) {
        if (!hasChapters && activeTab == 3) {
            activeTab = 0
        }
    }
    val safeActiveTab = if (!hasChapters && activeTab == 3) 0 else activeTab

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            PrimaryTabRow(
                selectedTabIndex = safeActiveTab,
                containerColor = MaterialTheme.colorScheme.background,
                modifier = Modifier.fillMaxWidth()
            ) {
                Tab(
                    selected = safeActiveTab == 0,
                    onClick = { activeTab = 0 },
                    text = { Text("Now Playing", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                )
                Tab(
                    selected = safeActiveTab == 1,
                    onClick = { activeTab = 1 },
                    text = { Text("Lyrics", maxLines = 1) },
                    icon = { Icon(Icons.Rounded.Lyrics, contentDescription = null, modifier = Modifier.size(16.dp)) }
                )
                Tab(
                    selected = safeActiveTab == 2,
                    onClick = { activeTab = 2 },
                    text = { Text("Queue", maxLines = 1) },
                    icon = { Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = null, modifier = Modifier.size(16.dp)) }
                )
                if (hasChapters) {
                    Tab(
                        selected = safeActiveTab == 3,
                        onClick = { activeTab = 3 },
                        text = { Text("Chapters", maxLines = 1) },
                        icon = { Icon(Icons.Rounded.FormatListNumbered, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier.testTag("player_chapters_tab")
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            when (safeActiveTab) {
                0 -> {
                    AlbumArtThumb(imageUrl = track.artworkUri, size = 220.dp, cornerRadius = 20.dp)
                    Spacer(Modifier.height(18.dp))
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.headlineSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "${track.artist} • ${track.album}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(6.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Text(
                            text = buildString {
                                append(track.format.ifBlank { "AUDIO" })
                                if (track.bitrateKbps > 0) append(" • ${track.bitrateKbps} kbps")
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }

                    Spacer(Modifier.height(18.dp))
                    Slider(
                        value = displayedRatio,
                        onValueChange = { ratio ->
                            isDraggingSlider = true
                            dragRatio = ratio
                        },
                        onValueChangeFinished = {
                            onSeekTo((dragRatio * durationMs).toLong())
                            isDraggingSlider = false
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("player_seek_slider")
                    )
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = UrlUtils.formatDuration((displayedPositionMs / 1000L).toInt()),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = UrlUtils.formatDuration((state.durationMs / 1000L).toInt()),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Spacer(Modifier.height(12.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        IconButton(onClick = onToggleShuffle, modifier = Modifier.testTag("player_shuffle")) {
                            Icon(
                                imageVector = Icons.Rounded.Shuffle,
                                contentDescription = "Toggle shuffle",
                                tint = if (state.shuffleEnabled) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        IconButton(onClick = onSkipPrevious, modifier = Modifier.testTag("player_previous")) {
                            Icon(
                                imageVector = Icons.Rounded.SkipPrevious,
                                contentDescription = stringResource(R.string.cd_skip_previous),
                                modifier = Modifier.size(34.dp)
                            )
                        }
                        FilledIconButton(
                            onClick = onTogglePlayPause,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("player_play_pause")
                        ) {
                            Icon(
                                imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = stringResource(R.string.cd_play_pause),
                                modifier = Modifier.size(34.dp)
                            )
                        }
                        IconButton(onClick = onSkipNext, modifier = Modifier.testTag("player_next")) {
                            Icon(
                                imageVector = Icons.Rounded.SkipNext,
                                contentDescription = stringResource(R.string.cd_skip_next),
                                modifier = Modifier.size(34.dp)
                            )
                        }
                        IconButton(onClick = onCycleRepeat, modifier = Modifier.testTag("player_repeat")) {
                            Icon(
                                imageVector = if (state.repeatMode == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                                contentDescription = "Cycle repeat mode",
                                tint = if (state.repeatMode != Player.REPEAT_MODE_OFF) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Speed,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Speed (${String.format(Locale.ROOT, "%.2f", state.playbackSpeed).trimEnd('0').trimEnd('.')}×)",
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                        FilterChip(
                            selected = state.skipSilenceEnabled,
                            onClick = { onToggleSkipSilence(!state.skipSilenceEnabled) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.GraphicEq,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text("Skip Silence") },
                            modifier = Modifier.testTag("player_skip_silence_chip")
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(AppDefaults.PLAYBACK_SPEED_OPTIONS, key = { it }) { speed ->
                            val selected = abs(state.playbackSpeed - speed) < 0.01f
                            val label = if (speed == 1.0f) "1×" else "${String.format(Locale.ROOT, "%.2f", speed).trimEnd('0').trimEnd('.')}×"
                            FilterChip(
                                selected = selected,
                                onClick = { onSetPlaybackSpeed(speed) },
                                label = { Text(label) },
                                modifier = Modifier.testTag("player_speed_$label")
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bedtime,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        val timerTitle = if (state.sleepRemainingSec > 0) {
                            "Sleep (${UrlUtils.formatDuration(state.sleepRemainingSec)})"
                        } else if (state.sleepTimerOption == SleepTimerOption.END_OF_TRACK) {
                            "Sleep (End of track)"
                        } else "Sleep timer"
                        Text(timerTitle, style = MaterialTheme.typography.titleSmall)
                    }
                    Spacer(Modifier.height(6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(SleepTimerOption.entries) { opt ->
                            FilterChip(
                                selected = state.sleepTimerOption == opt,
                                onClick = { onSelectSleepTimer(opt) },
                                label = { Text(opt.label) }
                            )
                        }
                    }
                }

                1 -> {
                    val activeIndex = state.lyrics.indexOfLast { it.timeMs <= positionMs }
                    val lyricsListState = rememberLazyListState()
                    LaunchedEffect(activeIndex) {
                        if (activeIndex >= 0 && activeIndex < state.lyrics.size) {
                            lyricsListState.animateScrollToItem((activeIndex - 1).coerceAtLeast(0))
                        }
                    }
                    if (state.lyrics.isEmpty()) {
                        EmptyStudioState(
                            icon = Icons.Rounded.Lyrics,
                            title = "No lyrics available",
                            subtitle = "Enable Auto-Fetch Lyrics in Settings to save synced .lrc files."
                        )
                    } else {
                        LazyColumn(
                            state = lyricsListState,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 240.dp, max = 380.dp)
                        ) {
                            itemsIndexed(state.lyrics) { index, line ->
                                val active = index == activeIndex
                                Text(
                                    text = line.text,
                                    style = if (active) MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                                    else MaterialTheme.typography.bodyLarge,
                                    color = if (active) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onSeekTo(line.timeMs) }
                                        .padding(vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                2 -> {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 240.dp, max = 380.dp)
                    ) {
                        items(state.queue, key = { it.contentUri }) { item ->
                            val isCurrent = item.contentUri == track.contentUri
                            Surface(
                                color = if (isCurrent) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                else MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(
                                    1.dp,
                                    if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                                ),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onPlayQueueItem(item) }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(10.dp)
                                ) {
                                    AlbumArtThumb(imageUrl = item.artworkUri, size = 40.dp, cornerRadius = 6.dp)
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = if (isCurrent) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = item.artist,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = UrlUtils.formatDuration((item.durationMs / 1000L).toInt()),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                3 -> {
                    val activeChapterIdx = state.chapters.indexOfLast { it.startMs <= positionMs }
                    val chaptersListState = rememberLazyListState()
                    LaunchedEffect(activeChapterIdx) {
                        if (activeChapterIdx >= 0 && activeChapterIdx < state.chapters.size) {
                            chaptersListState.animateScrollToItem((activeChapterIdx - 1).coerceAtLeast(0))
                        }
                    }
                    LazyColumn(
                        state = chaptersListState,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 240.dp, max = 380.dp)
                            .testTag("player_chapters_list")
                    ) {
                        itemsIndexed(state.chapters) { index, chapter ->
                            val isCurrent = index == activeChapterIdx
                            Surface(
                                color = if (isCurrent) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                else MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(
                                    1.dp,
                                    if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                                ),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSeekTo(chapter.startMs) }
                                    .testTag("player_chapter_$index")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)
                                ) {
                                    Text(
                                        text = UrlUtils.formatDuration((chapter.startMs / 1000L).toInt()),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (isCurrent) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = chapter.title,
                                        style = if (isCurrent) MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                                        else MaterialTheme.typography.bodyMedium,
                                        color = if (isCurrent) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
