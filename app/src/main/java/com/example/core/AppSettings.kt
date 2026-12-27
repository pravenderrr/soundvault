package com.example.core

import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class AppSettings(
    // Credentials (encrypted at rest via Android Keystore)
    val spotifyClientId: String = AppDefaults.spotifyClientId,
    val spotifyClientSecret: String = AppDefaults.spotifyClientSecret,
    val youtubeApiKey: String = AppDefaults.youtubeApiKey,
    val soundCloudClientId: String = AppDefaults.soundCloudClientId,
    val soundCloudAltClientId: String = AppDefaults.soundCloudAltClientId,
    val gaanaToken: String = AppDefaults.gaanaToken,

    // Network, proxy & analytics
    val corsProxyUrl: String = AppDefaults.CORS_PROXY_URL,
    val enableCorsProxyOnNative: Boolean = AppDefaults.ENABLE_CORS_PROXY_ON_NATIVE,
    val connectTimeoutSeconds: Int = AppDefaults.HTTP_CONNECT_TIMEOUT_SECONDS,
    val socketTimeoutSeconds: Int = AppDefaults.HTTP_SOCKET_TIMEOUT_SECONDS,
    val analyticsEnabled: Boolean = AppDefaults.ANALYTICS_ENABLED,
    val analyticsServerUrl: String = AppDefaults.ANALYTICS_SERVER_URL,
    val analyticsAppKey: String = AppDefaults.analyticsAppKey,

    // Download & audio engine
    val downloadTreeUri: String = "",
    val downloadDirectoryLabel: String = AppDefaults.DOWNLOAD_DIRECTORY_LABEL,
    val maxConcurrentDownloads: Int = AppDefaults.MAX_CONCURRENT_DOWNLOADS,
    val preferredFormat: AudioFormatOption = AudioFormatOption.NATIVE_PASSTHROUGH,
    val preferredBitrateKbps: Int = AppDefaults.PREFERRED_AUDIO_BITRATE,
    val fileOrganizationMode: FileOrganizationMode = AppDefaults.FILE_ORGANIZATION_MODE,
    val fileNamingTemplate: String = AppDefaults.FILE_NAMING_TEMPLATE,
    val duplicatePolicy: DuplicatePolicy = DuplicatePolicy.SKIP,
    val autoExportM3u8: Boolean = AppDefaults.AUTO_EXPORT_M3U8,
    val autoFetchLyrics: Boolean = AppDefaults.AUTO_FETCH_LYRICS,
    val autoRetryCount: Int = AppDefaults.AUTO_RETRY_FAILED_COUNT,

    // Playback
    val playbackSpeed: Float = AppDefaults.PLAYBACK_SPEED,
    val skipSilenceEnabled: Boolean = AppDefaults.SKIP_SILENCE_ENABLED,

    // Network & Sync constraints
    val wifiOnlyDownloads: Boolean = AppDefaults.WIFI_ONLY_DOWNLOADS,
    val syncWifiOnly: Boolean = AppDefaults.SYNC_WIFI_ONLY,
    val syncRequireCharging: Boolean = AppDefaults.SYNC_REQUIRE_CHARGING,

    // Appearance
    val themeMode: ThemeMode = ThemeMode.DARK_HIGH_CONTRAST
)

@JsonClass(generateAdapter = true)
data class EncryptedCredentialsBundle(
    val spotifyClientId: String = AppDefaults.spotifyClientId,
    val spotifyClientSecret: String = AppDefaults.spotifyClientSecret,
    val youtubeApiKey: String = AppDefaults.youtubeApiKey,
    val soundCloudClientId: String = AppDefaults.soundCloudClientId,
    val soundCloudAltClientId: String = AppDefaults.soundCloudAltClientId,
    val gaanaToken: String = AppDefaults.gaanaToken,
    val analyticsAppKey: String = AppDefaults.analyticsAppKey
)

@JsonClass(generateAdapter = true)
data class BackupHistoryItem(
    val link: String,
    val title: String,
    val subtitle: String,
    val platform: String,
    val coverUrl: String,
    val trackCount: Int,
    val folderUri: String,
    val timestamp: Long
)

@JsonClass(generateAdapter = true)
data class BackupPlaylistItem(
    val url: String,
    val name: String,
    val platform: String,
    val coverUrl: String,
    val autoSyncEnabled: Boolean,
    val syncIntervalHours: Int,
    val lastSyncedAt: Long,
    val knownTrackCount: Int
)

@JsonClass(generateAdapter = true)
data class AppBackupPayload(
    val schemaVersion: Int = 1,
    val exportedAt: Long = System.currentTimeMillis(),
    val includesCredentials: Boolean = false,
    val credentials: EncryptedCredentialsBundle? = null,
    val corsProxyUrl: String = AppDefaults.CORS_PROXY_URL,
    val enableCorsProxyOnNative: Boolean = false,
    val connectTimeoutSeconds: Int = AppDefaults.HTTP_CONNECT_TIMEOUT_SECONDS,
    val socketTimeoutSeconds: Int = AppDefaults.HTTP_SOCKET_TIMEOUT_SECONDS,
    val analyticsEnabled: Boolean = false,
    val analyticsServerUrl: String = AppDefaults.ANALYTICS_SERVER_URL,
    val maxConcurrentDownloads: Int = AppDefaults.MAX_CONCURRENT_DOWNLOADS,
    val preferredFormat: String = AudioFormatOption.NATIVE_PASSTHROUGH.name,
    val preferredBitrateKbps: Int = AppDefaults.PREFERRED_AUDIO_BITRATE,
    val fileOrganizationMode: String = AppDefaults.FILE_ORGANIZATION_MODE.name,
    val fileNamingTemplate: String = AppDefaults.FILE_NAMING_TEMPLATE,
    val duplicatePolicy: String = DuplicatePolicy.SKIP.name,
    val autoExportM3u8: Boolean = false,
    val autoFetchLyrics: Boolean = true,
    val autoRetryCount: Int = AppDefaults.AUTO_RETRY_FAILED_COUNT,
    val playbackSpeed: Float = AppDefaults.PLAYBACK_SPEED,
    val skipSilenceEnabled: Boolean = AppDefaults.SKIP_SILENCE_ENABLED,
    val wifiOnlyDownloads: Boolean = AppDefaults.WIFI_ONLY_DOWNLOADS,
    val syncWifiOnly: Boolean = AppDefaults.SYNC_WIFI_ONLY,
    val syncRequireCharging: Boolean = AppDefaults.SYNC_REQUIRE_CHARGING,
    val themeMode: String = ThemeMode.DARK_HIGH_CONTRAST.name,
    val history: List<BackupHistoryItem> = emptyList(),
    val syncedPlaylists: List<BackupPlaylistItem> = emptyList()
)
