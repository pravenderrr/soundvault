package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.UrlUtils
import com.example.data.db.HistoryRecordEntity
import com.example.data.db.LocalAudioItemEntity
import com.example.data.db.SyncedPlaylistEntity
import com.example.ui.components.AlbumArtThumb
import com.example.ui.components.EmptyStudioState

enum class LocalSortOption(val label: String) {
    RECENT("Recent"),
    TITLE("Title A–Z"),
    ARTIST("Artist"),
    DURATION("Duration")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    history: List<HistoryRecordEntity>,
    localAudio: List<LocalAudioItemEntity>,
    syncedPlaylists: List<SyncedPlaylistEntity>,
    onOpenHistoryLink: (String) -> Unit,
    onOpenFolder: (String) -> Unit,
    onDeleteHistory: (HistoryRecordEntity) -> Unit,
    onClearHistory: () -> Unit,
    onImportLocalAudio: () -> Unit,
    onPlayLocalAudio: (LocalAudioItemEntity) -> Unit,
    onDeleteLocalAudio: (Long) -> Unit,
    onBatchDeleteLocalAudio: (items: List<LocalAudioItemEntity>, deleteFilesFromDevice: Boolean) -> Unit,
    onTogglePlaylistSync: (Long, Boolean) -> Unit,
    onSyncPlaylistNow: (SyncedPlaylistEntity) -> Unit,
    onDeletePlaylist: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    var activeTab by remember { mutableIntStateOf(0) }
    var historyFilter by remember { mutableStateOf("") }
    var showClearConfirm by remember { mutableStateOf(false) }

    var localFilter by remember { mutableStateOf("") }
    var localSort by remember { mutableStateOf(LocalSortOption.RECENT) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var alsoDeleteDeviceFiles by remember { mutableStateOf(false) }

    BackHandler(enabled = selectionMode) {
        selectionMode = false
        selectedIds = emptySet()
    }

    val filteredLocal = remember(localAudio, localFilter, localSort) {
        val q = localFilter.trim().lowercase()
        val matched = if (q.isEmpty()) localAudio
        else localAudio.filter {
            it.title.lowercase().contains(q) ||
                it.artist.lowercase().contains(q) ||
                it.album.lowercase().contains(q) ||
                it.format.lowercase().contains(q)
        }
        when (localSort) {
            LocalSortOption.RECENT -> matched.sortedByDescending { it.addedAt }
            LocalSortOption.TITLE -> matched.sortedBy { it.title.lowercase() }
            LocalSortOption.ARTIST -> matched.sortedBy { it.artist.lowercase() }
            LocalSortOption.DURATION -> matched.sortedByDescending { it.durationMs }
        }
    }

    val filteredHistory = remember(history, historyFilter) {
        val q = historyFilter.trim().lowercase()
        if (q.isEmpty()) history
        else history.filter {
            it.title.lowercase().contains(q) ||
                it.subtitle.lowercase().contains(q) ||
                it.platform.lowercase().contains(q)
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Clear history?") },
            text = { Text("This removes all saved lookup records from your device.") },
            confirmButton = {
                Button(onClick = {
                    showClearConfirm = false
                    onClearHistory()
                }) { Text("Clear") }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("Cancel") }
            }
        )
    }

    if (showBatchDeleteConfirm) {
        val targets = localAudio.filter { it.id in selectedIds }
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            title = { Text("Remove ${targets.size} track(s)?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (alsoDeleteDeviceFiles) {
                            "Tracks will be removed from your SoundVault Library and their underlying audio files will be deleted from device storage when permitted."
                        } else {
                            "Tracks will be removed from your SoundVault Library only. Your audio files stay safely on your device."
                        }
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { alsoDeleteDeviceFiles = !alsoDeleteDeviceFiles }
                            .padding(vertical = 4.dp)
                            .testTag("batch_delete_files_toggle")
                    ) {
                        Checkbox(
                            checked = alsoDeleteDeviceFiles,
                            onCheckedChange = { alsoDeleteDeviceFiles = it }
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Also delete files from device",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showBatchDeleteConfirm = false
                        onBatchDeleteLocalAudio(targets, alsoDeleteDeviceFiles)
                        selectedIds = emptySet()
                        selectionMode = false
                        alsoDeleteDeviceFiles = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("batch_delete_confirm_button")
                ) {
                    Text(if (alsoDeleteDeviceFiles) "Delete Files" else "Remove")
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Text("Library", style = MaterialTheme.typography.headlineMedium)
            OutlinedButton(
                onClick = onImportLocalAudio,
                modifier = Modifier.testTag("library_import_audio")
            ) {
                Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Import")
            }
        }

        PrimaryTabRow(
            selectedTabIndex = activeTab,
            containerColor = MaterialTheme.colorScheme.background,
            modifier = Modifier.fillMaxWidth()
        ) {
            Tab(
                selected = activeTab == 0,
                onClick = { activeTab = 0 },
                text = { Text("Tracks (${localAudio.size})") },
                modifier = Modifier.testTag("tab_local_tracks")
            )
            Tab(
                selected = activeTab == 1,
                onClick = { activeTab = 1 },
                text = { Text("History (${history.size})") },
                modifier = Modifier.testTag("tab_history")
            )
            Tab(
                selected = activeTab == 2,
                onClick = { activeTab = 2 },
                text = { Text("Auto-Sync (${syncedPlaylists.size})") },
                modifier = Modifier.testTag("tab_auto_sync")
            )
        }

        when (activeTab) {
            0 -> {
                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (localAudio.isNotEmpty()) {
                        item(key = "local_controls") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    OutlinedTextField(
                                        value = localFilter,
                                        onValueChange = { localFilter = it },
                                        placeholder = { Text("Search tracks, artists, albums…") },
                                        singleLine = true,
                                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                                        trailingIcon = {
                                            if (localFilter.isNotEmpty()) {
                                                IconButton(onClick = { localFilter = "" }) {
                                                    Icon(Icons.Outlined.Close, contentDescription = "Clear search")
                                                }
                                            }
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("local_filter_input")
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    IconButton(
                                        onClick = {
                                            selectionMode = !selectionMode
                                            if (!selectionMode) selectedIds = emptySet()
                                        },
                                        modifier = Modifier.testTag("local_batch_toggle")
                                    ) {
                                        Icon(
                                            imageVector = if (selectionMode) Icons.Outlined.Close else Icons.Outlined.Checklist,
                                            contentDescription = if (selectionMode) "Exit selection" else "Select tracks",
                                            tint = if (selectionMode) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(LocalSortOption.entries) { opt ->
                                        FilterChip(
                                            selected = localSort == opt,
                                            onClick = { localSort = opt },
                                            label = { Text(opt.label) },
                                            modifier = Modifier.testTag("local_sort_${opt.name.lowercase()}")
                                        )
                                    }
                                }
                                AnimatedVisibility(visible = selectionMode) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                        ) {
                                            Text(
                                                text = "${selectedIds.size} selected",
                                                style = MaterialTheme.typography.labelLarge
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                TextButton(
                                                    onClick = {
                                                        val visibleIds = filteredLocal.map { it.id }.toSet()
                                                        selectedIds = if (visibleIds.all { it in selectedIds }) emptySet() else visibleIds
                                                    },
                                                    modifier = Modifier.testTag("local_select_all")
                                                ) {
                                                    val allVisible = filteredLocal.isNotEmpty() && filteredLocal.all { it.id in selectedIds }
                                                    Text(if (allVisible) "None" else "All")
                                                }
                                                Button(
                                                    onClick = { showBatchDeleteConfirm = true },
                                                    enabled = selectedIds.isNotEmpty(),
                                                    colors = ButtonDefaults.buttonColors(
                                                        containerColor = MaterialTheme.colorScheme.error,
                                                        contentColor = MaterialTheme.colorScheme.onError
                                                    ),
                                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                                    modifier = Modifier.testTag("local_batch_delete_button")
                                                ) {
                                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    Spacer(Modifier.width(4.dp))
                                                    Text("Delete (${selectedIds.size})")
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (localAudio.isEmpty()) {
                        item(key = "local_empty") {
                            EmptyStudioState(
                                icon = Icons.Outlined.AudioFile,
                                title = "No local audio yet",
                                subtitle = "Completed downloads appear here automatically, or import MP3/M4A/FLAC/Opus files from your device.",
                                actionLabel = "Import Audio Files",
                                onAction = onImportLocalAudio
                            )
                        }
                    } else if (filteredLocal.isEmpty()) {
                        item(key = "local_filter_empty") {
                            EmptyStudioState(
                                icon = Icons.Outlined.Search,
                                title = "No matching tracks",
                                subtitle = "Try another keyword or clear your search filter.",
                                actionLabel = "Clear Filter",
                                onAction = { localFilter = "" }
                            )
                        }
                    } else {
                        items(filteredLocal, key = { it.contentUri }) { item ->
                            val isSelected = item.id in selectedIds
                            Surface(
                                color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                                else MaterialTheme.colorScheme.surface,
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (selectionMode) {
                                            selectedIds = if (isSelected) selectedIds - item.id else selectedIds + item.id
                                        } else {
                                            onPlayLocalAudio(item)
                                        }
                                    }
                                    .testTag("local_track_${item.id}")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(10.dp)
                                ) {
                                    if (selectionMode) {
                                        Checkbox(
                                            checked = isSelected,
                                            onCheckedChange = { checked ->
                                                selectedIds = if (checked) selectedIds + item.id else selectedIds - item.id
                                            }
                                        )
                                    }
                                    AlbumArtThumb(imageUrl = item.artworkUri, size = 48.dp, cornerRadius = 8.dp)
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.title,
                                            style = MaterialTheme.typography.titleMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${item.artist} • ${item.album}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = buildString {
                                                append(item.format.ifBlank { "AUDIO" })
                                                if (item.bitrateKbps > 0) append(" • ${item.bitrateKbps}k")
                                                if (item.durationMs > 0L) append(" • ${UrlUtils.formatDuration((item.durationMs / 1000L).toInt())}")
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    if (!selectionMode) {
                                        IconButton(onClick = { onPlayLocalAudio(item) }) {
                                            Icon(
                                                Icons.Outlined.PlayArrow,
                                                contentDescription = "Play track",
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        IconButton(onClick = { onDeleteLocalAudio(item.id) }) {
                                            Icon(
                                                Icons.Outlined.DeleteOutline,
                                                contentDescription = "Remove from library",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            1 -> {
                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (history.isNotEmpty()) {
                        item(key = "history_controls") {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                OutlinedTextField(
                                    value = historyFilter,
                                    onValueChange = { historyFilter = it },
                                    placeholder = { Text("Filter history…") },
                                    singleLine = true,
                                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("history_filter_input")
                                )
                                Spacer(Modifier.width(8.dp))
                                TextButton(
                                    onClick = { showClearConfirm = true },
                                    modifier = Modifier.testTag("history_clear_button")
                                ) {
                                    Text("Clear")
                                }
                            }
                        }
                    }

                    if (filteredHistory.isEmpty()) {
                        item(key = "history_empty") {
                            EmptyStudioState(
                                icon = Icons.Outlined.History,
                                title = "No history records",
                                subtitle = "Resolved links, albums, and playlists are saved here automatically for offline access."
                            )
                        }
                    } else {
                        items(filteredHistory, key = { it.id }) { rec ->
                            val dismissState = rememberSwipeToDismissBoxState()
                            LaunchedEffect(dismissState.currentValue, rec.id) {
                                if (dismissState.currentValue == SwipeToDismissBoxValue.EndToStart) {
                                    onDeleteHistory(rec)
                                    // Reset state immediately so restoring via Undo never re-triggers delete
                                    dismissState.snapTo(SwipeToDismissBoxValue.Settled)
                                }
                            }
                            SwipeToDismissBox(
                                state = dismissState,
                                enableDismissFromStartToEnd = false,
                                backgroundContent = {
                                    Box(
                                        contentAlignment = Alignment.CenterEnd,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(MaterialTheme.colorScheme.errorContainer)
                                            .padding(horizontal = 20.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.DeleteOutline,
                                            contentDescription = "Delete history entry",
                                            tint = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("history_swipe_${rec.id}")
                            ) {
                                Surface(
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenHistoryLink(rec.link) }
                                        .testTag("history_row_${rec.id}")
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(10.dp)
                                    ) {
                                        AlbumArtThumb(imageUrl = rec.coverUrl, size = 48.dp, cornerRadius = 8.dp)
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = rec.title,
                                                style = MaterialTheme.typography.titleMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${rec.platform} • ${rec.trackCount} track(s)",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (rec.folderUri.isNotBlank()) {
                                            IconButton(
                                                onClick = { onOpenFolder(rec.folderUri) },
                                                modifier = Modifier.testTag("history_open_folder_${rec.id}")
                                            ) {
                                                Icon(
                                                    Icons.Outlined.FolderOpen,
                                                    contentDescription = "Open download folder",
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        }
                                        IconButton(
                                            onClick = { onDeleteHistory(rec) },
                                            modifier = Modifier.testTag("history_delete_${rec.id}")
                                        ) {
                                            Icon(
                                                Icons.Outlined.DeleteOutline,
                                                contentDescription = "Delete history entry",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            2 -> {
                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (syncedPlaylists.isEmpty()) {
                        item(key = "sync_empty") {
                            EmptyStudioState(
                                icon = Icons.Outlined.Sync,
                                title = "No auto-sync playlists",
                                subtitle = "Resolve any playlist link and tap the bookmark icon to check for new tracks automatically every 12 hours."
                            )
                        }
                    } else {
                        items(syncedPlaylists, key = { it.id }) { pl ->
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        AlbumArtThumb(imageUrl = pl.coverUrl, size = 48.dp, cornerRadius = 8.dp)
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = pl.name,
                                                style = MaterialTheme.typography.titleMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${pl.platform} • ${pl.knownTrackCount} tracks",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Switch(
                                            checked = pl.autoSyncEnabled,
                                            onCheckedChange = { onTogglePlaylistSync(pl.id, it) }
                                        )
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(onClick = { onSyncPlaylistNow(pl) }) {
                                            Icon(Icons.Outlined.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Check Now")
                                        }
                                        TextButton(onClick = { onDeletePlaylist(pl.id) }) {
                                            Text("Remove", color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
