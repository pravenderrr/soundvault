package com.example.ui.screens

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.AppDefaults
import com.example.core.AppSettings
import com.example.core.AudioFormatOption
import com.example.core.DuplicatePolicy
import com.example.core.StorageBreakdown
import com.example.core.StorageUtils
import com.example.core.ThemeMode
import com.example.core.UrlUtils
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    settings: AppSettings,
    storageBreakdown: StorageBreakdown,
    downloadsRunning: Boolean,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onResetCredentials: () -> Unit,
    onPickDownloadFolder: () -> Unit,
    onRefreshStorage: () -> Unit,
    onClearImageCache: () -> Unit,
    onClearTempCache: () -> Unit,
    onExportBackup: (includeCredentials: Boolean) -> Unit,
    onImportBackup: (restoreCredentials: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var expandCreds by remember { mutableStateOf(true) }
    var expandNetwork by remember { mutableStateOf(true) }
    var expandEngine by remember { mutableStateOf(true) }
    var expandStorage by remember { mutableStateOf(true) }
    var expandAppearance by remember { mutableStateOf(true) }
    var includeCredsInBackup by remember { mutableStateOf(false) }

    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .fillMaxSize()
            .testTag("settings_screen_list")
    ) {
        item(key = "settings_header") {
            Column {
                Text("Settings", style = MaterialTheme.typography.headlineMedium)
                Text(
                    text = "All changes take effect immediately — no restart required",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // 1. Provider Credentials & API Keys (Keystore AES-256-GCM encrypted)
        item(key = "section_creds") {
            CollapsibleSection(
                title = "Provider Credentials & API Keys",
                subtitle = "Encrypted with Android Keystore AES-256-GCM",
                icon = Icons.Outlined.Key,
                expanded = expandCreds,
                onToggle = { expandCreds = !expandCreds }
            ) {
                MaskedCredentialField(
                    label = "Spotify Client ID",
                    value = settings.spotifyClientId,
                    defaultValue = AppDefaults.spotifyClientId,
                    onValueChange = { v -> onUpdateSettings { it.copy(spotifyClientId = v) } },
                    testTag = "setting_spotify_client_id"
                )
                MaskedCredentialField(
                    label = "Spotify Client Secret",
                    value = settings.spotifyClientSecret,
                    defaultValue = AppDefaults.spotifyClientSecret,
                    onValueChange = { v -> onUpdateSettings { it.copy(spotifyClientSecret = v) } },
                    testTag = "setting_spotify_client_secret"
                )
                MaskedCredentialField(
                    label = "YouTube Music API Key",
                    value = settings.youtubeApiKey,
                    defaultValue = AppDefaults.youtubeApiKey,
                    onValueChange = { v -> onUpdateSettings { it.copy(youtubeApiKey = v) } },
                    testTag = "setting_youtube_api_key"
                )
                MaskedCredentialField(
                    label = "SoundCloud Client ID",
                    value = settings.soundCloudClientId,
                    defaultValue = AppDefaults.soundCloudClientId,
                    onValueChange = { v -> onUpdateSettings { it.copy(soundCloudClientId = v) } },
                    testTag = "setting_soundcloud_client_id"
                )
                MaskedCredentialField(
                    label = "SoundCloud Alternate Client ID",
                    value = settings.soundCloudAltClientId,
                    defaultValue = AppDefaults.soundCloudAltClientId,
                    onValueChange = { v -> onUpdateSettings { it.copy(soundCloudAltClientId = v) } },
                    testTag = "setting_soundcloud_alt_client_id"
                )
                MaskedCredentialField(
                    label = "Gaana Auth Token",
                    value = settings.gaanaToken,
                    defaultValue = AppDefaults.gaanaToken,
                    onValueChange = { v -> onUpdateSettings { it.copy(gaanaToken = v) } },
                    testTag = "setting_gaana_token"
                )
                Row(
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TextButton(
                        onClick = onResetCredentials,
                        modifier = Modifier.testTag("reset_all_credentials")
                    ) {
                        Text("Reset All Credentials")
                    }
                }
            }
        }

        // 2. Network, Proxy & Analytics
        item(key = "section_network") {
            CollapsibleSection(
                title = "Network, Proxy & Analytics",
                subtitle = "Strict TLS enforced • Live OkHttp timeouts",
                icon = Icons.Outlined.NetworkCheck,
                expanded = expandNetwork,
                onToggle = { expandNetwork = !expandNetwork }
            ) {
                OutlinedTextField(
                    value = settings.corsProxyUrl,
                    onValueChange = { v -> onUpdateSettings { it.copy(corsProxyUrl = v) } },
                    label = { Text("CORS Proxy URL (optional HTTPS)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("setting_cors_proxy_url")
                )
                SettingSwitchRow(
                    title = "Enable CORS Proxy on Native",
                    subtitle = "Default off — strict direct HTTPS connections",
                    checked = settings.enableCorsProxyOnNative,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(enableCorsProxyOnNative = c) } }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = settings.connectTimeoutSeconds.toString(),
                        onValueChange = { raw ->
                            val parsed = raw.toIntOrNull() ?: AppDefaults.HTTP_CONNECT_TIMEOUT_SECONDS
                            onUpdateSettings { it.copy(connectTimeoutSeconds = parsed) }
                        },
                        label = { Text("Connect (s)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = settings.socketTimeoutSeconds.toString(),
                        onValueChange = { raw ->
                            val parsed = raw.toIntOrNull() ?: AppDefaults.HTTP_SOCKET_TIMEOUT_SECONDS
                            onUpdateSettings { it.copy(socketTimeoutSeconds = parsed) }
                        },
                        label = { Text("Socket (s)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                SettingSwitchRow(
                    title = "Wi-Fi Only Downloads",
                    subtitle = "Pause transfers on metered data and auto-resume on Wi-Fi",
                    checked = settings.wifiOnlyDownloads,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(wifiOnlyDownloads = c) } }
                )
                SettingSwitchRow(
                    title = "Sync Playlists on Wi-Fi Only",
                    subtitle = "Background auto-sync waits for an unmetered network",
                    checked = settings.syncWifiOnly,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(syncWifiOnly = c) } }
                )
                SettingSwitchRow(
                    title = "Sync While Charging Only",
                    subtitle = "Reduces battery impact during periodic playlist checks",
                    checked = settings.syncRequireCharging,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(syncRequireCharging = c) } }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                SettingSwitchRow(
                    title = "Opt-in Analytics",
                    subtitle = "Disabled by default",
                    checked = settings.analyticsEnabled,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(analyticsEnabled = c) } }
                )
                OutlinedTextField(
                    value = settings.analyticsServerUrl,
                    onValueChange = { v -> onUpdateSettings { it.copy(analyticsServerUrl = v) } },
                    label = { Text("Analytics Server URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                MaskedCredentialField(
                    label = "Analytics App Key",
                    value = settings.analyticsAppKey,
                    defaultValue = AppDefaults.analyticsAppKey,
                    onValueChange = { v -> onUpdateSettings { it.copy(analyticsAppKey = v) } },
                    testTag = "setting_analytics_key"
                )
            }
        }

        // 3. Download & Audio Engine
        item(key = "section_engine") {
            CollapsibleSection(
                title = "Download & Audio Engine",
                subtitle = "Native stream pass-through + JAudioTagger",
                icon = Icons.Outlined.Tune,
                expanded = expandEngine,
                onToggle = { expandEngine = !expandEngine }
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Download Directory", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = settings.downloadDirectoryLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        OutlinedButton(
                            onClick = onPickDownloadFolder,
                            modifier = Modifier.testTag("pick_download_folder_button")
                        ) {
                            Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Choose")
                        }
                    }
                }

                Column {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Max Concurrent Downloads", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "${settings.maxConcurrentDownloads}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = settings.maxConcurrentDownloads.toFloat(),
                        onValueChange = { v ->
                            onUpdateSettings { it.copy(maxConcurrentDownloads = v.roundToInt().coerceIn(1, 5)) }
                        },
                        valueRange = 1f..5f,
                        steps = 3,
                        modifier = Modifier.testTag("setting_concurrency_slider")
                    )
                }

                Text("Preferred Stream Format", style = MaterialTheme.typography.titleSmall)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(AudioFormatOption.entries) { opt ->
                        FilterChip(
                            selected = settings.preferredFormat == opt,
                            onClick = { onUpdateSettings { it.copy(preferredFormat = opt) } },
                            label = {
                                Text(
                                    when (opt) {
                                        AudioFormatOption.NATIVE_PASSTHROUGH -> "Native Pass-Through"
                                        AudioFormatOption.MP3_PREFER -> "Prefer MP3"
                                        AudioFormatOption.M4A_PREFER -> "Prefer M4A"
                                        AudioFormatOption.OPUS_PREFER -> "Prefer Opus"
                                    }
                                )
                            }
                        )
                    }
                }

                Text("Preferred Audio Quality", style = MaterialTheme.typography.titleSmall)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf(128, 192, 256, 320)) { kbps ->
                        FilterChip(
                            selected = settings.preferredBitrateKbps == kbps,
                            onClick = { onUpdateSettings { it.copy(preferredBitrateKbps = kbps) } },
                            label = { Text("$kbps kbps") }
                        )
                    }
                }

                OutlinedTextField(
                    value = settings.fileNamingTemplate,
                    onValueChange = { v -> onUpdateSettings { it.copy(fileNamingTemplate = v) } },
                    label = { Text("File Naming Template") },
                    singleLine = true,
                    supportingText = {
                        Text(
                            text = "Preview: ${UrlUtils.previewTemplate(settings.fileNamingTemplate)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("setting_naming_template")
                )

                Text("Duplicate Track Handling", style = MaterialTheme.typography.titleSmall)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(DuplicatePolicy.entries) { pol ->
                        FilterChip(
                            selected = settings.duplicatePolicy == pol,
                            onClick = { onUpdateSettings { it.copy(duplicatePolicy = pol) } },
                            label = { Text(pol.label) }
                        )
                    }
                }

                SettingSwitchRow(
                    title = "Auto-Export .m3u8 Playlist",
                    subtitle = "Generates playlist index inside download folder",
                    checked = settings.autoExportM3u8,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(autoExportM3u8 = c) } }
                )
                SettingSwitchRow(
                    title = "Auto-Fetch & Embed Lyrics (.lrc / USLT)",
                    subtitle = "Saves synced sidecar .lrc and embeds lyrics tag",
                    checked = settings.autoFetchLyrics,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(autoFetchLyrics = c) } }
                )

                Column {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Auto-Retry Failed Tracks", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "${settings.autoRetryCount}x",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = settings.autoRetryCount.toFloat(),
                        onValueChange = { v ->
                            onUpdateSettings { it.copy(autoRetryCount = v.roundToInt().coerceIn(0, 5)) }
                        },
                        valueRange = 0f..5f,
                        steps = 4
                    )
                }
            }
        }

        // 4. Storage & Cache
        item(key = "section_storage") {
            CollapsibleSection(
                title = "Storage & Cache",
                subtitle = "Total app footprint: ${StorageUtils.formatBytes(storageBreakdown.totalBytes)}",
                icon = Icons.Outlined.Storage,
                expanded = expandStorage,
                onToggle = { expandStorage = !expandStorage }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (storageBreakdown.isScanning) "Measuring storage…"
                        else "App Storage Breakdown",
                        style = MaterialTheme.typography.titleSmall
                    )
                    if (storageBreakdown.isScanning || storageBreakdown.isClearing) {
                        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    } else {
                        TextButton(
                            onClick = onRefreshStorage,
                            modifier = Modifier.testTag("storage_refresh_button")
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Refresh")
                        }
                    }
                }

                StorageSegmentedBar(breakdown = storageBreakdown)

                StorageRow("Image Cache (Coil)", storageBreakdown.imageCacheBytes, MaterialTheme.colorScheme.primary)
                StorageRow("Temp Download Cache", storageBreakdown.tempCacheBytes, MaterialTheme.colorScheme.tertiary)
                StorageRow("App-Private Audio", storageBreakdown.appAudioBytes, MaterialTheme.colorScheme.secondary)
                StorageRow("Library Database", storageBreakdown.databaseBytes, MaterialTheme.colorScheme.outline)

                if (downloadsRunning) {
                    Text(
                        text = "Temp cache clearing is paused while downloads are active so .part files stay intact.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = onClearImageCache,
                        enabled = !storageBreakdown.isClearing,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("clear_image_cache_button")
                    ) {
                        Icon(Icons.Outlined.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Image Cache")
                    }
                    OutlinedButton(
                        onClick = onClearTempCache,
                        enabled = !storageBreakdown.isClearing && !downloadsRunning,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("clear_temp_cache_button")
                    ) {
                        Icon(Icons.Outlined.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Temp Cache")
                    }
                }
            }
        }

        // 5. Appearance & Backup
        item(key = "section_appearance") {
            CollapsibleSection(
                title = "Appearance & JSON Backup",
                subtitle = "High-contrast themes & local SAF export/import",
                icon = Icons.Outlined.Backup,
                expanded = expandAppearance,
                onToggle = { expandAppearance = !expandAppearance }
            ) {
                Text("Theme Mode", style = MaterialTheme.typography.titleSmall)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(ThemeMode.entries) { mode ->
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { onUpdateSettings { it.copy(themeMode = mode) } },
                            label = { Text(mode.label) },
                            modifier = Modifier.testTag("theme_${mode.name.lowercase()}")
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                SettingSwitchRow(
                    title = "Include Credentials in Export/Import",
                    subtitle = "Keep off when sharing backups publicly",
                    checked = includeCredsInBackup,
                    onCheckedChange = { includeCredsInBackup = it }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { onExportBackup(includeCredsInBackup) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("export_backup_button")
                    ) {
                        Icon(Icons.Outlined.Backup, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export JSON")
                    }
                    OutlinedButton(
                        onClick = { onImportBackup(includeCredsInBackup) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("import_backup_button")
                    ) {
                        Icon(Icons.Outlined.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import JSON")
                    }
                }
            }
        }
    }
}

@Composable
private fun CollapsibleSection(
    title: String,
    subtitle: String,
    icon: ImageVector,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(14.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                    content()
                }
            }
        }
    }
}

@Composable
private fun MaskedCredentialField(
    label: String,
    value: String,
    defaultValue: String,
    onValueChange: (String) -> Unit,
    testTag: String
) {
    var visible by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label) },
            singleLine = true,
            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = { visible = !visible }) {
                    Icon(
                        imageVector = if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = stringResource(R.string.cd_toggle_visibility),
                        modifier = Modifier.size(20.dp)
                    )
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .testTag(testTag)
        )
        if (value != defaultValue) {
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = { onValueChange(defaultValue) }) {
                    Text(stringResource(R.string.action_reset_default), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun StorageSegmentedBar(breakdown: StorageBreakdown) {
    val total = breakdown.totalBytes.coerceAtLeast(1L).toFloat()
    val imgRatio = (breakdown.imageCacheBytes / total).coerceIn(0f, 1f)
    val tmpRatio = (breakdown.tempCacheBytes / total).coerceIn(0f, 1f)
    val audRatio = (breakdown.appAudioBytes / total).coerceIn(0f, 1f)
    val dbRatio = (breakdown.databaseBytes / total).coerceIn(0f, 1f)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        if (imgRatio > 0f) Box(Modifier.weight(imgRatio).height(10.dp).background(MaterialTheme.colorScheme.primary))
        if (tmpRatio > 0f) Box(Modifier.weight(tmpRatio).height(10.dp).background(MaterialTheme.colorScheme.tertiary))
        if (audRatio > 0f) Box(Modifier.weight(audRatio).height(10.dp).background(MaterialTheme.colorScheme.secondary))
        if (dbRatio > 0f) Box(Modifier.weight(dbRatio).height(10.dp).background(MaterialTheme.colorScheme.outline))
    }
}

@Composable
private fun StorageRow(label: String, bytes: Long, dotColor: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(dotColor)
            )
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(StorageUtils.formatBytes(bytes), style = MaterialTheme.typography.labelMedium)
    }
}
