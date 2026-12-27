package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.ClearAll
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.ErrorCategory
import com.example.core.UrlUtils
import com.example.data.db.QueueStatus
import com.example.data.db.QueueTrackEntity
import com.example.download.TrackProgressSnapshot
import com.example.ui.components.AlbumArtThumb
import com.example.ui.components.EmptyStudioState
import com.example.ui.theme.LocalExtraColors

@Composable
fun QueueScreen(
    queue: List<QueueTrackEntity>,
    progressMap: Map<String, TrackProgressSnapshot>,
    waitingForWifi: Boolean,
    onPauseTrack: (String) -> Unit,
    onResumeTrack: (String) -> Unit,
    onCancelTrack: (String) -> Unit,
    onMoveUp: (QueueTrackEntity) -> Unit,
    onMoveDown: (QueueTrackEntity) -> Unit,
    onPauseAll: () -> Unit,
    onRetryFailed: () -> Unit,
    onClearCompleted: () -> Unit,
    onPlayCompleted: (QueueTrackEntity) -> Unit,
    onOpenFolder: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenMatchPickerForQueue: (QueueTrackEntity) -> Unit,
    onCheckNow: () -> Unit,
    onNavigateSearch: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedErrorFilter by remember { mutableStateOf<ErrorCategory?>(null) }

    val activeCount = remember(queue, progressMap) {
        queue.count {
            val st = progressMap[it.trackId]?.status ?: it.status
            st == QueueStatus.DOWNLOADING || st == QueueStatus.RESOLVING || st == QueueStatus.TAGGING
        }
    }
    val queuedCount = remember(queue, progressMap) {
        queue.count { (progressMap[it.trackId]?.status ?: it.status) == QueueStatus.QUEUED }
    }
    val failedTracks = remember(queue, progressMap) {
        queue.filter { (progressMap[it.trackId]?.status ?: it.status) == QueueStatus.FAILED }
    }
    val failedCount = failedTracks.size
    val groupedErrors = remember(failedTracks) {
        failedTracks.groupingBy { tr ->
            ErrorCategory.entries.firstOrNull { it.name == tr.errorCategory } ?: ErrorCategory.UNKNOWN
        }.eachCount()
    }
    val effectiveErrorFilter = selectedErrorFilter?.takeIf { it in groupedErrors }
    val hasCredentialError = groupedErrors.containsKey(ErrorCategory.MISSING_CREDENTIALS)
    val completedCount = remember(queue, progressMap) {
        queue.count {
            val st = progressMap[it.trackId]?.status ?: it.status
            st == QueueStatus.COMPLETED || st == QueueStatus.SKIPPED
        }
    }
    val visibleQueue = remember(queue, progressMap, effectiveErrorFilter) {
        if (effectiveErrorFilter == null) queue
        else queue.filter { tr ->
            val st = progressMap[tr.trackId]?.status ?: tr.status
            val cat = ErrorCategory.entries.firstOrNull { it.name == tr.errorCategory } ?: ErrorCategory.UNKNOWN
            st == QueueStatus.FAILED && cat == effectiveErrorFilter
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .fillMaxSize()
            .testTag("queue_screen_list")
    ) {
        item(key = "queue_header") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        Text("Download Queue", style = MaterialTheme.typography.headlineMedium)
                        Text(
                            text = "$activeCount active • $queuedCount queued • $completedCount done",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                AnimatedVisibility(visible = waitingForWifi && (queuedCount > 0 || activeCount > 0)) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("queue_waiting_wifi_banner")
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.WifiOff,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Waiting for Wi-Fi",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                    Text(
                                        text = "Downloads pause on metered networks and resume automatically on Wi-Fi.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = onCheckNow,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.testTag("queue_wifi_check_now")
                                ) {
                                    Text("Check Now")
                                }
                                TextButton(
                                    onClick = onOpenSettings,
                                    modifier = Modifier.testTag("queue_wifi_open_settings")
                                ) {
                                    Text("Settings")
                                }
                            }
                        }
                    }
                }
                if (queue.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (activeCount > 0 || queuedCount > 0) {
                            OutlinedButton(
                                onClick = onPauseAll,
                                modifier = Modifier.testTag("queue_pause_all")
                            ) {
                                Icon(Icons.Outlined.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Pause All")
                            }
                        }
                        if (failedCount > 0) {
                            Button(
                                onClick = onRetryFailed,
                                modifier = Modifier.testTag("queue_retry_failed")
                            ) {
                                Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Retry ($failedCount)")
                            }
                        }
                        if (completedCount > 0) {
                            TextButton(
                                onClick = onClearCompleted,
                                modifier = Modifier.testTag("queue_clear_completed")
                            ) {
                                Icon(Icons.Outlined.ClearAll, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Clear Done")
                            }
                        }
                    }
                }
                if (groupedErrors.isNotEmpty()) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(groupedErrors.entries.toList(), key = { it.key.name }) { (category, count) ->
                            val isSelected = effectiveErrorFilter == category
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    selectedErrorFilter = if (isSelected) null else category
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Rounded.ErrorOutline,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                label = { Text("${category.label} ($count)") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.errorContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onErrorContainer,
                                    selectedLeadingIconColor = MaterialTheme.colorScheme.onErrorContainer
                                ),
                                modifier = Modifier.testTag("queue_error_pill_${category.name}")
                            )
                        }
                        if (hasCredentialError) {
                            item(key = "open_settings_pill") {
                                OutlinedButton(
                                    onClick = onOpenSettings,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.testTag("queue_error_open_settings")
                                ) {
                                    Icon(Icons.Outlined.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Open Settings")
                                }
                            }
                        }
                    }
                }
            }
        }

        if (queue.isEmpty()) {
            item(key = "queue_empty") {
                EmptyStudioState(
                    icon = Icons.AutoMirrored.Outlined.QueueMusic,
                    title = "Queue is empty",
                    subtitle = "Search tracks or paste a playlist link to start concurrent downloads.",
                    actionLabel = "Search Music",
                    onAction = onNavigateSearch
                )
            }
        } else {
            itemsIndexed(visibleQueue, key = { _, item -> item.trackId }) { index, track ->
                val snap = progressMap[track.trackId]
                val effectiveStatus = snap?.status ?: track.status
                val effectiveProgress = (snap?.progress ?: track.progress).coerceIn(0f, 1f)
                val speed = snap?.speedBytesPerSec ?: track.speedBytesPerSec

                QueueTrackCard(
                    track = track,
                    status = effectiveStatus,
                    progress = effectiveProgress,
                    speedBytesPerSec = speed,
                    canMoveUp = effectiveErrorFilter == null && index > 0,
                    canMoveDown = effectiveErrorFilter == null && index < visibleQueue.lastIndex,
                    onPause = { onPauseTrack(track.trackId) },
                    onResume = { onResumeTrack(track.trackId) },
                    onCancel = { onCancelTrack(track.trackId) },
                    onMoveUp = { onMoveUp(track) },
                    onMoveDown = { onMoveDown(track) },
                    onPlay = { onPlayCompleted(track) },
                    onOpenFolder = { onOpenFolder(track.outputUri) },
                    onSwapSource = { onOpenMatchPickerForQueue(track) }
                )
            }
        }
    }
}

@Composable
private fun QueueTrackCard(
    track: QueueTrackEntity,
    status: String,
    progress: Float,
    speedBytesPerSec: Long,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onPlay: () -> Unit,
    onOpenFolder: () -> Unit,
    onSwapSource: () -> Unit
) {
    val extras = LocalExtraColors.current
    val statusColor = when (status) {
        QueueStatus.COMPLETED -> MaterialTheme.colorScheme.primary
        QueueStatus.SKIPPED -> extras.warning
        QueueStatus.FAILED -> MaterialTheme.colorScheme.error
        QueueStatus.DOWNLOADING, QueueStatus.RESOLVING, QueueStatus.TAGGING -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val errorCatLabel = ErrorCategory.entries.firstOrNull { it.name == track.errorCategory }?.label.orEmpty()

    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (status == QueueStatus.FAILED) MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
            else MaterialTheme.colorScheme.outline
        ),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("queue_item_${track.trackId}")
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AlbumArtThumb(imageUrl = track.coverUrl, size = 48.dp, cornerRadius = 8.dp)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = track.artistsCsv.ifBlank { "Unknown Artist" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val statusText = when (status) {
                            QueueStatus.RESOLVING -> "Matching stream…"
                            QueueStatus.TAGGING -> "Tagging & lyrics…"
                            QueueStatus.DOWNLOADING -> "${(progress * 100f).toInt()}%"
                            QueueStatus.COMPLETED -> "Done • ${track.streamFormat.uppercase()}"
                            QueueStatus.SKIPPED -> "Skipped (exists)"
                            QueueStatus.FAILED -> errorCatLabel.ifBlank { "Failed" }
                            QueueStatus.PAUSED -> "Paused"
                            else -> "Queued"
                        }
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelMedium,
                            color = statusColor
                        )
                        if (speedBytesPerSec > 0L && status == QueueStatus.DOWNLOADING) {
                            Text(
                                text = UrlUtils.formatSpeed(speedBytesPerSec),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                when (status) {
                    QueueStatus.COMPLETED, QueueStatus.SKIPPED -> {
                        if (track.outputUri.isNotBlank()) {
                            IconButton(
                                onClick = onOpenFolder,
                                modifier = Modifier.testTag("queue_open_folder_${track.trackId}")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.FolderOpen,
                                    contentDescription = "Open download folder",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(onClick = onPlay, modifier = Modifier.testTag("queue_play_${track.trackId}")) {
                            Icon(
                                imageVector = Icons.Outlined.PlayArrow,
                                contentDescription = "Play track",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Completed",
                            tint = statusColor,
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .size(20.dp)
                        )
                    }
                    QueueStatus.DOWNLOADING, QueueStatus.RESOLVING, QueueStatus.TAGGING -> {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary,
                            strokeWidth = 2.dp,
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .size(18.dp)
                        )
                        IconButton(onClick = onPause, modifier = Modifier.testTag("queue_pause_${track.trackId}")) {
                            Icon(Icons.Outlined.Pause, contentDescription = "Pause transfer")
                        }
                    }
                    QueueStatus.FAILED -> {
                        IconButton(onClick = onSwapSource, modifier = Modifier.testTag("queue_swap_${track.trackId}")) {
                            Icon(
                                Icons.Outlined.SwapHoriz,
                                contentDescription = "Swap stream source",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(onClick = onResume, modifier = Modifier.testTag("queue_retry_${track.trackId}")) {
                            Icon(
                                Icons.Outlined.Refresh,
                                contentDescription = "Retry transfer",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                        IconButton(onClick = onCancel, modifier = Modifier.testTag("queue_cancel_${track.trackId}")) {
                            Icon(Icons.Outlined.Cancel, contentDescription = "Remove from queue")
                        }
                    }
                    else -> {
                        IconButton(onClick = onResume, modifier = Modifier.testTag("queue_resume_${track.trackId}")) {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = "Resume transfer")
                        }
                        IconButton(onClick = onCancel, modifier = Modifier.testTag("queue_cancel_${track.trackId}")) {
                            Icon(Icons.Outlined.Cancel, contentDescription = "Cancel transfer")
                        }
                    }
                }
            }

            if (status == QueueStatus.DOWNLOADING) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { progress },
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                )
            } else if (status == QueueStatus.RESOLVING || status == QueueStatus.TAGGING) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                )
            }

            if (status == QueueStatus.FAILED && track.errorMessage.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = track.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (status == QueueStatus.QUEUED || status == QueueStatus.PAUSED) {
                Row(
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    IconButton(onClick = onMoveUp, enabled = canMoveUp) {
                        Icon(Icons.Outlined.ArrowUpward, contentDescription = "Move up", modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onMoveDown, enabled = canMoveDown) {
                        Icon(Icons.Outlined.ArrowDownward, contentDescription = "Move down", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}
