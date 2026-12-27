package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Podcasts
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalInspectionMode
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.core.ProviderType
import com.example.core.UrlUtils
import com.example.network.ResolvedCollection
import com.example.network.ResolvedTrack
import com.example.ui.components.AlbumArtThumb
import com.example.ui.components.ErrorCategoryCard
import com.example.ui.components.MatchConfidenceBadge
import com.example.ui.theme.LocalExtraColors
import com.example.ui.viewmodel.SearchUiState

private val SearchProviderFilters = listOf(
    null to "All",
    ProviderType.JIOSAAVN to "JioSaavn",
    ProviderType.YOUTUBE_MUSIC to "YT Music",
    ProviderType.SPOTIFY to "Spotify",
    ProviderType.GAANA to "Gaana",
    ProviderType.SOUNDCLOUD to "SoundCloud"
)

@Composable
fun SearchScreen(
    query: String,
    providerFilter: ProviderType?,
    searchState: SearchUiState,
    selectedIds: Set<String>,
    onQueryChange: (String) -> Unit,
    onFilterChange: (ProviderType?) -> Unit,
    onSubmitSearch: () -> Unit,
    onToggleSelect: (String) -> Unit,
    onSelectAll: () -> Unit,
    onSelectUnfetched: () -> Unit,
    onClearSelection: () -> Unit,
    onEnqueueSelected: () -> Unit,
    onEnqueueSingle: (ResolvedTrack) -> Unit,
    onOpenMatchPicker: (ResolvedTrack) -> Unit,
    onSavePlaylistSync: () -> Unit,
    onOpenSettings: () -> Unit,
    onImportLocalAudio: () -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()

    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .fillMaxSize()
            .testTag("search_screen_list")
    ) {
        item(key = "header") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Search, match streams, tag & play offline",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(
                    onClick = onImportLocalAudio,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.testTag("import_audio_header_button")
                ) {
                    Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Import", style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        item(key = "search_bar") {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = { Text(stringResource(R.string.search_placeholder)) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                },
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (query.isNotEmpty()) {
                            IconButton(
                                onClick = { onQueryChange("") },
                                modifier = Modifier.testTag("search_clear_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Clear search",
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                coroutineScope.launch {
                                    val text = clipboard.getClipEntry()
                                        ?.clipData
                                        ?.takeIf { it.itemCount > 0 }
                                        ?.getItemAt(0)
                                        ?.text
                                        ?.toString()
                                        .orEmpty()
                                        .trim()
                                    if (text.isNotEmpty()) {
                                        onQueryChange(text)
                                        onSubmitSearch()
                                    }
                                }
                            },
                            modifier = Modifier.testTag("paste_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentPaste,
                                contentDescription = stringResource(R.string.action_paste),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmitSearch() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("search_input")
            )
        }

        item(key = "filters_and_go") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    items(SearchProviderFilters, key = { it.second }) { (provider, label) ->
                        FilterChip(
                            selected = providerFilter == provider,
                            onClick = { onFilterChange(provider) },
                            label = { Text(label) },
                            modifier = Modifier.testTag("filter_${label.lowercase().replace(" ", "_")}")
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = onSubmitSearch,
                    modifier = Modifier.testTag("search_submit_button")
                ) {
                    Text("Go")
                }
            }
        }

        when (searchState) {
            is SearchUiState.Idle -> {
                item(key = "hero_banner") {
                    HeroStudioCard(
                        onOpenSettings = onOpenSettings,
                        onImportAudio = onImportLocalAudio
                    )
                }
            }

            is SearchUiState.Loading -> {
                item(key = "loading") {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp)
                    ) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(36.dp)
                        )
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = "Resolving \"${searchState.query}\"…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            is SearchUiState.Error -> {
                item(key = "error") {
                    ErrorCategoryCard(
                        category = searchState.category,
                        message = searchState.message,
                        onRetry = onSubmitSearch,
                        onOpenSettings = onOpenSettings
                    )
                }
            }

            is SearchUiState.Success -> {
                val collection = searchState.collection
                if (collection != null) {
                    item(key = "collection_header") {
                        CollectionHeaderCard(
                            collection = collection,
                            onSavePlaylistSync = onSavePlaylistSync
                        )
                    }
                }

                if (searchState.tracks.isNotEmpty()) {
                    item(key = "batch_bar") {
                        BatchSelectionBar(
                            totalCount = searchState.tracks.size,
                            selectedCount = selectedIds.size,
                            onSelectAll = onSelectAll,
                            onSelectUnfetched = onSelectUnfetched,
                            onClear = onClearSelection,
                            onEnqueueSelected = onEnqueueSelected
                        )
                    }

                    items(searchState.tracks, key = { it.trackId }) { track ->
                        TrackResultCard(
                            track = track,
                            selected = track.trackId in selectedIds,
                            onToggleSelect = { onToggleSelect(track.trackId) },
                            onEnqueueSingle = { onEnqueueSingle(track) },
                            onOpenMatchPicker = { onOpenMatchPicker(track) }
                        )
                    }
                } else {
                    item(key = "empty_results") {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "No matching tracks returned. Try another keyword, paste a link, or add API credentials in Settings.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroStudioCard(
    onOpenSettings: () -> Unit,
    onImportAudio: () -> Unit
) {
    val previewPainter = if (LocalInspectionMode.current) {
        painterResource(R.drawable.img_hero_studio_1798356049114)
    } else null

    Surface(
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(18.dp))
        ) {
            AsyncImage(
                model = R.drawable.img_hero_studio_1798356049114,
                contentDescription = "SoundVault audio studio artwork",
                placeholder = previewPainter,
                error = previewPainter,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                Color(0xEE090B0E),
                                Color(0xCC090B0E),
                                Color(0x44090B0E)
                            )
                        )
                    )
            )
            Column(
                verticalArrangement = Arrangement.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(18.dp)
            ) {
                Text(
                    text = "HIGH-PRECISION\nAUDIO ENGINE",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFF2EE59D)
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Paste a link or search",
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color(0xFFF5F7FA)
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Native M4A/Opus pass-through with JAudioTagger metadata, synced .lrc lyrics, and offline Media3 playback.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFD0D9E4),
                    maxLines = 3
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onImportAudio, modifier = Modifier.testTag("hero_import_audio")) {
                        Text("Import Audio")
                    }
                    OutlinedButton(
                        onClick = onOpenSettings,
                        border = BorderStroke(1.dp, Color(0xFF2EE59D).copy(alpha = 0.6f)),
                        modifier = Modifier.testTag("hero_open_settings")
                    ) {
                        Text("API Keys", color = Color(0xFFF5F7FA))
                    }
                }
            }
        }
    }
}

@Composable
private fun CollectionHeaderCard(
    collection: ResolvedCollection,
    onSavePlaylistSync: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(14.dp)
        ) {
            AlbumArtThumb(imageUrl = collection.coverUrl, size = 72.dp, cornerRadius = 12.dp)
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = collection.platform.displayName.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = collection.title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = collection.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (collection.isPlaylist) {
                IconButton(
                    onClick = onSavePlaylistSync,
                    modifier = Modifier.testTag("save_playlist_sync_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.BookmarkAdd,
                        contentDescription = "Save playlist for auto-sync",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
private fun BatchSelectionBar(
    totalCount: Int,
    selectedCount: Int,
    onSelectAll: () -> Unit,
    onSelectUnfetched: () -> Unit,
    onClear: () -> Unit,
    onEnqueueSelected: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            TextButton(onClick = if (selectedCount == totalCount) onClear else onSelectAll) {
                Icon(
                    imageVector = if (selectedCount == totalCount) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(if (selectedCount == totalCount) "None" else "All ($totalCount)")
            }
            TextButton(onClick = onSelectUnfetched) {
                Text("New only")
            }
            Spacer(Modifier.weight(1f))
            Button(
                onClick = onEnqueueSelected,
                enabled = selectedCount > 0,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                modifier = Modifier.testTag("enqueue_selected_button")
            ) {
                Text("Queue ($selectedCount)")
            }
        }
    }
}

@Composable
private fun TrackResultCard(
    track: ResolvedTrack,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onEnqueueSingle: () -> Unit,
    onOpenMatchPicker: () -> Unit
) {
    val extras = LocalExtraColors.current
    Surface(
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
        else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        ),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggleSelect)
            .testTag("track_card_${track.trackId}")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 4.dp, end = 6.dp, top = 8.dp, bottom = 8.dp)
        ) {
            Checkbox(
                checked = selected,
                onCheckedChange = { onToggleSelect() },
                modifier = Modifier.testTag("track_checkbox_${track.trackId}")
            )
            AlbumArtThumb(imageUrl = track.coverUrl, size = 50.dp, cornerRadius = 8.dp)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (track.isPodcastEpisode) {
                        Icon(
                            imageVector = Icons.Outlined.Podcasts,
                            contentDescription = "Podcast episode",
                            tint = extras.warning,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
                Text(
                    text = track.artists.joinToString(", ").ifBlank { "Unknown Artist" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = buildString {
                            append(track.platform.displayName)
                            if (track.durationSec > 0) append(" • ${UrlUtils.formatDuration(track.durationSec)}")
                            if (track.chapters.isNotEmpty()) append(" • ${track.chapters.size} ch")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (track.isDuplicate) {
                        Surface(
                            color = extras.warning.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "SAVED",
                                style = MaterialTheme.typography.labelSmall,
                                color = extras.warning,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                MatchConfidenceBadge(
                    score = track.matchScore,
                    providerLabel = track.streamProvider.ifBlank { track.platform.displayName },
                    onClick = onOpenMatchPicker
                )
            }
            IconButton(
                onClick = onEnqueueSingle,
                modifier = Modifier.testTag("enqueue_single_${track.trackId}")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Download,
                    contentDescription = "Queue track",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}
