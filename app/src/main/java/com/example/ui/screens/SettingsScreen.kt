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
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.example.core.FileOrganizationMode
import com.example.core.StorageBreakdown
import com.example.core.StorageUtils
import com.example.core.ThemeMode
import com.example.core.UrlUtils
import com.example.download.OrganizeProgress
import com.example.ui.theme.LocalExtraColors
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val BitrateOptions = listOf(128, 192, 256, 320)
private val NamingTokens = listOf("{playlist}", "{artist}", "{album}", "{title}", "{track_num}", "{year}")

@Composable
fun SettingsScreen(
    settings: AppSettings,
    storageBreakdown: StorageBreakdown,
    downloadsRunning: Boolean,
    safWriteHealthy: Boolean,
    organizeProgress: OrganizeProgress,
    credentialSaveError: String?,
    onDismissCredentialError: () -> Unit,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onResetCredentials: () -> Unit,
    onPickDownloadFolder: () -> Unit,
    onOpenDownloadFolder: () -> Unit,
    onResetDownloadFolder: () -> Unit,
    onOrganizeExistingFiles: () -> Unit,
    onRefreshStorage: () -> Unit,
    onClearImageCache: () -> Unit,
    onClearTempCache: () -> Unit,
    onClearAllCaches: () -> Unit,
    onExportBackup: (includeCredentials: Boolean) -> Unit,
    onImportBackup: (restoreCredentials: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var expandCreds by rememberSaveable { mutableStateOf(true) }
    var expandNetwork by rememberSaveable { mutableStateOf(true) }
    var expandEngine by rememberSaveable { mutableStateOf(true) }
    var expandStorage by rememberSaveable { mutableStateOf(true) }
    var expandAppearance by rememberSaveable { mutableStateOf(true) }
    var includeCredsInBackup by rememberSaveable { mutableStateOf(false) }
    var showClearAllConfirm by remember { mutableStateOf(false) }
    var showOrganizePrompt by remember { mutableStateOf(false) }

    val extras = LocalExtraColors.current

    if (showClearAllConfirm) {
        AlertDialog(
            onDismissRequest = { showClearAllConfirm = false },
            title = { Text("Clear all caches?") },
            text = {
                Text(
                    if (downloadsRunning) {
                        "This clears Coil image cache and stale temp files while protecting active .part downloads. Your saved audio library and database remain untouched."
                    } else {
                        "This clears Coil image cache and temporary download files (${StorageUtils.formatBytes(storageBreakdown.imageCacheBytes + storageBreakdown.tempCacheBytes)}). Your saved audio library and database remain untouched."
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearAllConfirm = false
                        onClearAllCaches()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("clear_all_caches_confirm")
                ) {
                    Text("Clear All")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearAllConfirm = false }) { Text("Cancel") }
            }
        )
    }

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

        if (!credentialSaveError.isNullOrBlank()) {
            item(key = "keystore_error_banner") {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = credentialSaveError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onDismissCredentialError) {
                            Text("OK")
                        }
                    }
                }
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
                DebouncedCredentialField(
                    label = "Spotify Client ID",
                    value = settings.spotifyClientId,
                    defaultValue = AppDefaults.spotifyClientId,
                    onCommit = { v -> onUpdateSettings { it.copy(spotifyClientId = v) } },
                    testTag = "setting_spotify_client_id"
                )
                DebouncedCredentialField(
                    label = "Spotify Client Secret",
                    value = settings.spotifyClientSecret,
                    defaultValue = AppDefaults.spotifyClientSecret,
                    onCommit = { v -> onUpdateSettings { it.copy(spotifyClientSecret = v) } },
                    testTag = "setting_spotify_client_secret"
                )
                DebouncedCredentialField(
                    label = "YouTube Music API Key",
                    value = settings.youtubeApiKey,
                    defaultValue = AppDefaults.youtubeApiKey,
                    onCommit = { v -> onUpdateSettings { it.copy(youtubeApiKey = v) } },
                    testTag = "setting_youtube_api_key"
                )
                DebouncedCredentialField(
                    label = "SoundCloud Client ID",
                    value = settings.soundCloudClientId,
                    defaultValue = AppDefaults.soundCloudClientId,
                    onCommit = { v -> onUpdateSettings { it.copy(soundCloudClientId = v) } },
                    testTag = "setting_soundcloud_client_id"
                )
                DebouncedCredentialField(
                    label = "SoundCloud Alternate Client ID",
                    value = settings.soundCloudAltClientId,
                    defaultValue = AppDefaults.soundCloudAltClientId,
                    onCommit = { v -> onUpdateSettings { it.copy(soundCloudAltClientId = v) } },
                    testTag = "setting_soundcloud_alt_client_id"
                )
                DebouncedCredentialField(
                    label = "Gaana Auth Token",
                    value = settings.gaanaToken,
                    defaultValue = AppDefaults.gaanaToken,
                    onCommit = { v -> onUpdateSettings { it.copy(gaanaToken = v) } },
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
                DebouncedTextField(
                    value = settings.corsProxyUrl,
                    label = "CORS Proxy URL (optional HTTPS)",
                    onCommit = { v -> onUpdateSettings { it.copy(corsProxyUrl = v) } },
                    testTag = "setting_cors_proxy_url"
                )
                SettingSwitchRow(
                    title = "Enable CORS Proxy on Native",
                    subtitle = "Default off — strict direct HTTPS connections",
                    checked = settings.enableCorsProxyOnNative,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(enableCorsProxyOnNative = c) } }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DebouncedIntField(
                        value = settings.connectTimeoutSeconds,
                        label = "Connect (s)",
                        fallback = AppDefaults.HTTP_CONNECT_TIMEOUT_SECONDS,
                        onCommit = { parsed -> onUpdateSettings { it.copy(connectTimeoutSeconds = parsed) } },
                        modifier = Modifier.weight(1f)
                    )
                    DebouncedIntField(
                        value = settings.socketTimeoutSeconds,
                        label = "Socket (s)",
                        fallback = AppDefaults.HTTP_SOCKET_TIMEOUT_SECONDS,
                        onCommit = { parsed -> onUpdateSettings { it.copy(socketTimeoutSeconds = parsed) } },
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
                DebouncedTextField(
                    value = settings.analyticsServerUrl,
                    label = "Analytics Server URL",
                    onCommit = { v -> onUpdateSettings { it.copy(analyticsServerUrl = v) } },
                    testTag = "setting_analytics_url"
                )
                DebouncedCredentialField(
                    label = "Analytics App Key",
                    value = settings.analyticsAppKey,
                    defaultValue = AppDefaults.analyticsAppKey,
                    onCommit = { v -> onUpdateSettings { it.copy(analyticsAppKey = v) } },
                    testTag = "setting_analytics_key"
                )
            }
        }

        // 3. Download & Audio Engine + File Organizer
        item(key = "section_engine") {
            CollapsibleSection(
                title = "Download & File Organizer",
                subtitle = "Download location, Playlist vs. Singles, and JAudioTagger",
                icon = Icons.Outlined.Tune,
                expanded = expandEngine,
                onToggle = { expandEngine = !expandEngine }
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Download Directory", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = settings.downloadDirectoryLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            val isSaf = settings.downloadTreeUri.isNotBlank()
                            Surface(
                                color = when {
                                    !isSaf -> MaterialTheme.colorScheme.secondaryContainer
                                    safWriteHealthy -> MaterialTheme.colorScheme.primaryContainer
                                    else -> extras.warning.copy(alpha = 0.2f)
                                },
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        imageVector = if (!isSaf || safWriteHealthy) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                                        contentDescription = null,
                                        tint = when {
                                            !isSaf -> MaterialTheme.colorScheme.onSecondaryContainer
                                            safWriteHealthy -> MaterialTheme.colorScheme.onPrimaryContainer
                                            else -> extras.warning
                                        },
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = when {
                                            !isSaf -> "App Storage"
                                            safWriteHealthy -> "Write OK"
                                            else -> "Needs Re-grant"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = when {
                                            !isSaf -> MaterialTheme.colorScheme.onSecondaryContainer
                                            safWriteHealthy -> MaterialTheme.colorScheme.onPrimaryContainer
                                            else -> extras.warning
                                        }
                                    )
                                }
                            }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item(key = "dir_choose") {
                                OutlinedButton(
                                    onClick = {
                                        onPickDownloadFolder()
                                        showOrganizePrompt = true
                                    },
                                    modifier = Modifier.testTag("pick_download_folder_button")
                                ) {
                                    Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Choose")
                                }
                            }
                            if (settings.downloadTreeUri.isNotBlank()) {
                                item(key = "dir_open") {
                                    OutlinedButton(
                                        onClick = onOpenDownloadFolder,
                                        modifier = Modifier.testTag("open_download_folder_button")
                                    ) {
                                        Text("Open Folder")
                                    }
                                }
                                item(key = "dir_reset") {
                                    TextButton(
                                        onClick = {
                                            onResetDownloadFolder()
                                            showOrganizePrompt = true
                                        },
                                        modifier = Modifier.testTag("reset_download_folder_button")
                                    ) {
                                        Text("Reset to App Storage")
                                    }
                                }
                            }
                        }
                    }
                }

                Text("File Organization Mode", style = MaterialTheme.typography.titleSmall)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(FileOrganizationMode.entries, key = { it.name }) { mode ->
                        FilterChip(
                            selected = settings.fileOrganizationMode == mode,
                            onClick = {
                                onUpdateSettings {
                                    it.copy(
                                        fileOrganizationMode = mode,
                                        fileNamingTemplate = if (mode == FileOrganizationMode.CUSTOM_TEMPLATE && it.fileNamingTemplate.isBlank()) {
                                            AppDefaults.DEFAULT_CUSTOM_TEMPLATE
                                        } else it.fileNamingTemplate
                                    )
                                }
                                showOrganizePrompt = true
                            },
                            label = { Text(mode.label) },
                            modifier = Modifier.testTag("org_mode_${mode.name.lowercase()}")
                        )
                    }
                }
                Text(
                    text = settings.fileOrganizationMode.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Live path previews
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(10.dp)
                    ) {
                        Text(
                            text = "Playlist: ${UrlUtils.previewTemplate(settings.fileNamingTemplate, settings.fileOrganizationMode, playlistName = "Roadtrip Mix")}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Single: ${UrlUtils.previewTemplate(settings.fileNamingTemplate, settings.fileOrganizationMode, playlistName = "")}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (settings.fileOrganizationMode == FileOrganizationMode.CUSTOM_TEMPLATE) {
                    var draftTemplate by remember { mutableStateOf(settings.fileNamingTemplate) }
                    LaunchedEffect(settings.fileNamingTemplate) {
                        if (draftTemplate != settings.fileNamingTemplate) {
                            draftTemplate = settings.fileNamingTemplate
                        }
                    }
                    LaunchedEffect(draftTemplate) {
                        if (draftTemplate != settings.fileNamingTemplate) {
                            delay(400L)
                            onUpdateSettings { it.copy(fileNamingTemplate = draftTemplate) }
                        }
                    }
                    OutlinedTextField(
                        value = draftTemplate,
                        onValueChange = { draftTemplate = it },
                        label = { Text("Custom Template") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("setting_naming_template")
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(NamingTokens, key = { it }) { token ->
                            SuggestionChip(
                                onClick = {
                                    val sep = if (draftTemplate.isBlank() || draftTemplate.endsWith("/")) "" else "/"
                                    draftTemplate = "$draftTemplate$sep$token"
                                },
                                label = { Text(token, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("token_chip_${token.trim('{', '}')}")
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = showOrganizePrompt || organizeProgress.isRunning) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Text(
                                text = if (organizeProgress.isRunning) {
                                    "Organizing ${organizeProgress.processed + 1}/${organizeProgress.total}: ${organizeProgress.currentTitle}"
                                } else {
                                    "Folder or layout updated. Re-organize existing library files now?"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (organizeProgress.isRunning && organizeProgress.total > 0) {
                                LinearProgressIndicator(
                                    progress = { (organizeProgress.processed.toFloat() / organizeProgress.total.toFloat()).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = {
                                            showOrganizePrompt = false
                                            onOrganizeExistingFiles()
                                        },
                                        modifier = Modifier.testTag("organize_prompt_confirm")
                                    ) {
                                        Text("Organize Now")
                                    }
                                    TextButton(onClick = { showOrganizePrompt = false }) {
                                        Text("Later")
                                    }
                                }
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = onOrganizeExistingFiles,
                    enabled = !organizeProgress.isRunning,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("organize_existing_files_button")
                ) {
                    Icon(Icons.AutoMirrored.Outlined.DriveFileMove, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (organizeProgress.isRunning) "Organizing Library…" else "Organize Existing Files Now")
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline)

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
                    items(AudioFormatOption.entries, key = { it.name }) { opt ->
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
                    items(BitrateOptions, key = { it }) { kbps ->
                        FilterChip(
                            selected = settings.preferredBitrateKbps == kbps,
                            onClick = { onUpdateSettings { it.copy(preferredBitrateKbps = kbps) } },
                            label = { Text("$kbps kbps") }
                        )
                    }
                }

                Text("Duplicate Track Handling", style = MaterialTheme.typography.titleSmall)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(DuplicatePolicy.entries, key = { it.name }) { pol ->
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
                        text = "Active .part downloads are automatically protected during cache cleanup.",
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
                Button(
                    onClick = { showClearAllConfirm = true },
                    enabled = !storageBreakdown.isClearing,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("clear_all_caches_button")
                ) {
                    Icon(Icons.Outlined.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Clear All Caches")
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
                    items(ThemeMode.entries, key = { it.name }) { mode ->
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
private fun DebouncedCredentialField(
    label: String,
    value: String,
    defaultValue: String,
    onCommit: (String) -> Unit,
    testTag: String
) {
    var visible by rememberSaveable { mutableStateOf(false) }
    var draft by remember { mutableStateOf(value) }
    LaunchedEffect(value) {
        if (draft != value) draft = value
    }
    LaunchedEffect(draft) {
        if (draft != value) {
            delay(400L)
            onCommit(draft)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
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
        if (draft != defaultValue) {
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = {
                    draft = defaultValue
                    onCommit(defaultValue)
                }) {
                    Text(stringResource(R.string.action_reset_default), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun DebouncedTextField(
    value: String,
    label: String,
    onCommit: (String) -> Unit,
    testTag: String
) {
    var draft by remember { mutableStateOf(value) }
    LaunchedEffect(value) {
        if (draft != value) draft = value
    }
    LaunchedEffect(draft) {
        if (draft != value) {
            delay(400L)
            onCommit(draft)
        }
    }
    OutlinedTextField(
        value = draft,
        onValueChange = { draft = it },
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
    )
}

@Composable
private fun DebouncedIntField(
    value: Int,
    label: String,
    fallback: Int,
    onCommit: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var draft by remember { mutableStateOf(value.toString()) }
    LaunchedEffect(value) {
        if (draft.toIntOrNull() != value) draft = value.toString()
    }
    LaunchedEffect(draft) {
        val parsed = draft.toIntOrNull()
        if (parsed != null && parsed != value) {
            delay(400L)
            onCommit(parsed)
        } else if (draft.isBlank()) {
            delay(600L)
            onCommit(fallback)
        }
    }
    OutlinedTextField(
        value = draft,
        onValueChange = { draft = it.filter(Char::isDigit) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier
    )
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
