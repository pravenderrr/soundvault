package com.example.core

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val Context.soundVaultDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "soundvault_settings"
)

class SettingsRepository(
    context: Context,
    scope: CoroutineScope,
    private val crypto: KeystoreCrypto = KeystoreCrypto(),
    private val moshi: Moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
) {
    private val dataStore = context.applicationContext.soundVaultDataStore
    private val credentialAdapter = moshi.adapter(EncryptedCredentialsBundle::class.java)
    private val writeMutex = Mutex()

    private object Keys {
        val ENCRYPTED_CREDENTIALS = stringPreferencesKey("encrypted_credentials_v1")
        val CORS_PROXY_URL = stringPreferencesKey("cors_proxy_url")
        val ENABLE_CORS_NATIVE = booleanPreferencesKey("enable_cors_native")
        val CONNECT_TIMEOUT = intPreferencesKey("connect_timeout_sec")
        val SOCKET_TIMEOUT = intPreferencesKey("socket_timeout_sec")
        val ANALYTICS_ENABLED = booleanPreferencesKey("analytics_enabled")
        val ANALYTICS_SERVER_URL = stringPreferencesKey("analytics_server_url")
        val DOWNLOAD_TREE_URI = stringPreferencesKey("download_tree_uri")
        val DOWNLOAD_DIR_LABEL = stringPreferencesKey("download_dir_label")
        val MAX_CONCURRENT = intPreferencesKey("max_concurrent_downloads")
        val PREFERRED_FORMAT = stringPreferencesKey("preferred_audio_format")
        val PREFERRED_BITRATE = intPreferencesKey("preferred_audio_bitrate")
        val NAMING_TEMPLATE = stringPreferencesKey("file_naming_template")
        val DUPLICATE_POLICY = stringPreferencesKey("duplicate_policy")
        val AUTO_EXPORT_M3U8 = booleanPreferencesKey("auto_export_m3u8")
        val AUTO_FETCH_LYRICS = booleanPreferencesKey("auto_fetch_lyrics")
        val AUTO_RETRY_COUNT = intPreferencesKey("auto_retry_count")
        val PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
        val SKIP_SILENCE = booleanPreferencesKey("skip_silence_enabled")
        val WIFI_ONLY_DOWNLOADS = booleanPreferencesKey("wifi_only_downloads")
        val SYNC_WIFI_ONLY = booleanPreferencesKey("sync_wifi_only")
        val SYNC_REQUIRE_CHARGING = booleanPreferencesKey("sync_require_charging")
        val THEME_MODE = stringPreferencesKey("theme_mode")
    }

    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    val current: AppSettings
        get() = _settings.value

    init {
        scope.launch {
            dataStore.data.collect { prefs ->
                _settings.value = decodeSettings(prefs)
            }
        }
    }

    suspend fun awaitLoaded(): AppSettings {
        val prefs = dataStore.data.first()
        val decoded = decodeSettings(prefs)
        _settings.value = decoded
        return decoded
    }

    private fun decodeSettings(prefs: Preferences): AppSettings {
        val creds = decodeCredentials(prefs[Keys.ENCRYPTED_CREDENTIALS])
        val format = prefs[Keys.PREFERRED_FORMAT]?.let { raw ->
            AudioFormatOption.entries.firstOrNull { it.name == raw }
        } ?: AudioFormatOption.NATIVE_PASSTHROUGH
        val dupPolicy = prefs[Keys.DUPLICATE_POLICY]?.let { raw ->
            DuplicatePolicy.entries.firstOrNull { it.name == raw }
        } ?: DuplicatePolicy.SKIP
        val theme = prefs[Keys.THEME_MODE]?.let { raw ->
            ThemeMode.entries.firstOrNull { it.name == raw }
        } ?: ThemeMode.DARK_HIGH_CONTRAST

        return AppSettings(
            spotifyClientId = creds.spotifyClientId,
            spotifyClientSecret = creds.spotifyClientSecret,
            youtubeApiKey = creds.youtubeApiKey,
            soundCloudClientId = creds.soundCloudClientId,
            soundCloudAltClientId = creds.soundCloudAltClientId,
            gaanaToken = creds.gaanaToken,
            analyticsAppKey = creds.analyticsAppKey,
            corsProxyUrl = prefs[Keys.CORS_PROXY_URL] ?: AppDefaults.CORS_PROXY_URL,
            enableCorsProxyOnNative = prefs[Keys.ENABLE_CORS_NATIVE] ?: AppDefaults.ENABLE_CORS_PROXY_ON_NATIVE,
            connectTimeoutSeconds = (prefs[Keys.CONNECT_TIMEOUT] ?: AppDefaults.HTTP_CONNECT_TIMEOUT_SECONDS).coerceIn(5, 120),
            socketTimeoutSeconds = (prefs[Keys.SOCKET_TIMEOUT] ?: AppDefaults.HTTP_SOCKET_TIMEOUT_SECONDS).coerceIn(10, 300),
            analyticsEnabled = prefs[Keys.ANALYTICS_ENABLED] ?: AppDefaults.ANALYTICS_ENABLED,
            analyticsServerUrl = prefs[Keys.ANALYTICS_SERVER_URL] ?: AppDefaults.ANALYTICS_SERVER_URL,
            downloadTreeUri = prefs[Keys.DOWNLOAD_TREE_URI].orEmpty(),
            downloadDirectoryLabel = prefs[Keys.DOWNLOAD_DIR_LABEL] ?: AppDefaults.DOWNLOAD_DIRECTORY_LABEL,
            maxConcurrentDownloads = (prefs[Keys.MAX_CONCURRENT] ?: AppDefaults.MAX_CONCURRENT_DOWNLOADS).coerceIn(1, 5),
            preferredFormat = format,
            preferredBitrateKbps = (prefs[Keys.PREFERRED_BITRATE] ?: AppDefaults.PREFERRED_AUDIO_BITRATE)
                .takeIf { it in setOf(128, 192, 256, 320) } ?: AppDefaults.PREFERRED_AUDIO_BITRATE,
            fileNamingTemplate = prefs[Keys.NAMING_TEMPLATE]?.ifBlank { AppDefaults.FILE_NAMING_TEMPLATE }
                ?: AppDefaults.FILE_NAMING_TEMPLATE,
            duplicatePolicy = dupPolicy,
            autoExportM3u8 = prefs[Keys.AUTO_EXPORT_M3U8] ?: AppDefaults.AUTO_EXPORT_M3U8,
            autoFetchLyrics = prefs[Keys.AUTO_FETCH_LYRICS] ?: AppDefaults.AUTO_FETCH_LYRICS,
            autoRetryCount = (prefs[Keys.AUTO_RETRY_COUNT] ?: AppDefaults.AUTO_RETRY_FAILED_COUNT).coerceIn(0, 5),
            playbackSpeed = (prefs[Keys.PLAYBACK_SPEED] ?: AppDefaults.PLAYBACK_SPEED).coerceIn(0.5f, 2.5f),
            skipSilenceEnabled = prefs[Keys.SKIP_SILENCE] ?: AppDefaults.SKIP_SILENCE_ENABLED,
            wifiOnlyDownloads = prefs[Keys.WIFI_ONLY_DOWNLOADS] ?: AppDefaults.WIFI_ONLY_DOWNLOADS,
            syncWifiOnly = prefs[Keys.SYNC_WIFI_ONLY] ?: AppDefaults.SYNC_WIFI_ONLY,
            syncRequireCharging = prefs[Keys.SYNC_REQUIRE_CHARGING] ?: AppDefaults.SYNC_REQUIRE_CHARGING,
            themeMode = theme
        )
    }

    private fun decodeCredentials(cipherText: String?): EncryptedCredentialsBundle {
        val defaults = EncryptedCredentialsBundle()
        if (cipherText.isNullOrBlank()) return defaults
        val json = crypto.decrypt(cipherText) ?: return defaults
        return runCatching {
            credentialAdapter.fromJson(json) ?: defaults
        }.getOrDefault(defaults)
    }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        writeMutex.withLock {
            val next = transform(_settings.value)
            val sanitized = next.copy(
                connectTimeoutSeconds = next.connectTimeoutSeconds.coerceIn(5, 120),
                socketTimeoutSeconds = next.socketTimeoutSeconds.coerceIn(10, 300),
                maxConcurrentDownloads = next.maxConcurrentDownloads.coerceIn(1, 5),
                autoRetryCount = next.autoRetryCount.coerceIn(0, 5),
                playbackSpeed = next.playbackSpeed.coerceIn(0.5f, 2.5f),
                fileNamingTemplate = next.fileNamingTemplate.ifBlank { AppDefaults.FILE_NAMING_TEMPLATE }
            )
            _settings.value = sanitized
            val bundle = EncryptedCredentialsBundle(
                spotifyClientId = sanitized.spotifyClientId,
                spotifyClientSecret = sanitized.spotifyClientSecret,
                youtubeApiKey = sanitized.youtubeApiKey,
                soundCloudClientId = sanitized.soundCloudClientId,
                soundCloudAltClientId = sanitized.soundCloudAltClientId,
                gaanaToken = sanitized.gaanaToken,
                analyticsAppKey = sanitized.analyticsAppKey
            )
            val encryptedJson = runCatching { credentialAdapter.toJson(bundle) }
                .getOrNull()
                ?.let { crypto.encrypt(it) }
                .orEmpty()

            dataStore.edit { prefs ->
                if (encryptedJson.isNotEmpty()) {
                    prefs[Keys.ENCRYPTED_CREDENTIALS] = encryptedJson
                }
                prefs[Keys.CORS_PROXY_URL] = sanitized.corsProxyUrl
                prefs[Keys.ENABLE_CORS_NATIVE] = sanitized.enableCorsProxyOnNative
                prefs[Keys.CONNECT_TIMEOUT] = sanitized.connectTimeoutSeconds
                prefs[Keys.SOCKET_TIMEOUT] = sanitized.socketTimeoutSeconds
                prefs[Keys.ANALYTICS_ENABLED] = sanitized.analyticsEnabled
                prefs[Keys.ANALYTICS_SERVER_URL] = sanitized.analyticsServerUrl
                prefs[Keys.DOWNLOAD_TREE_URI] = sanitized.downloadTreeUri
                prefs[Keys.DOWNLOAD_DIR_LABEL] = sanitized.downloadDirectoryLabel
                prefs[Keys.MAX_CONCURRENT] = sanitized.maxConcurrentDownloads
                prefs[Keys.PREFERRED_FORMAT] = sanitized.preferredFormat.name
                prefs[Keys.PREFERRED_BITRATE] = sanitized.preferredBitrateKbps
                prefs[Keys.NAMING_TEMPLATE] = sanitized.fileNamingTemplate
                prefs[Keys.DUPLICATE_POLICY] = sanitized.duplicatePolicy.name
                prefs[Keys.AUTO_EXPORT_M3U8] = sanitized.autoExportM3u8
                prefs[Keys.AUTO_FETCH_LYRICS] = sanitized.autoFetchLyrics
                prefs[Keys.AUTO_RETRY_COUNT] = sanitized.autoRetryCount
                prefs[Keys.PLAYBACK_SPEED] = sanitized.playbackSpeed
                prefs[Keys.SKIP_SILENCE] = sanitized.skipSilenceEnabled
                prefs[Keys.WIFI_ONLY_DOWNLOADS] = sanitized.wifiOnlyDownloads
                prefs[Keys.SYNC_WIFI_ONLY] = sanitized.syncWifiOnly
                prefs[Keys.SYNC_REQUIRE_CHARGING] = sanitized.syncRequireCharging
                prefs[Keys.THEME_MODE] = sanitized.themeMode.name
            }
        }
    }

    suspend fun resetCredentialsToDefaults() = update {
        it.copy(
            spotifyClientId = AppDefaults.spotifyClientId,
            spotifyClientSecret = AppDefaults.spotifyClientSecret,
            youtubeApiKey = AppDefaults.youtubeApiKey,
            soundCloudClientId = AppDefaults.soundCloudClientId,
            soundCloudAltClientId = AppDefaults.soundCloudAltClientId,
            gaanaToken = AppDefaults.gaanaToken,
            analyticsAppKey = AppDefaults.analyticsAppKey
        )
    }

    suspend fun applyBackup(payload: AppBackupPayload, restoreCredentials: Boolean) {
        update { current ->
            val creds = if (restoreCredentials && payload.includesCredentials && payload.credentials != null) {
                payload.credentials
            } else null

            current.copy(
                spotifyClientId = creds?.spotifyClientId ?: current.spotifyClientId,
                spotifyClientSecret = creds?.spotifyClientSecret ?: current.spotifyClientSecret,
                youtubeApiKey = creds?.youtubeApiKey ?: current.youtubeApiKey,
                soundCloudClientId = creds?.soundCloudClientId ?: current.soundCloudClientId,
                soundCloudAltClientId = creds?.soundCloudAltClientId ?: current.soundCloudAltClientId,
                gaanaToken = creds?.gaanaToken ?: current.gaanaToken,
                analyticsAppKey = creds?.analyticsAppKey ?: current.analyticsAppKey,
                corsProxyUrl = payload.corsProxyUrl.ifBlank { AppDefaults.CORS_PROXY_URL },
                enableCorsProxyOnNative = payload.enableCorsProxyOnNative,
                connectTimeoutSeconds = payload.connectTimeoutSeconds.coerceIn(5, 120),
                socketTimeoutSeconds = payload.socketTimeoutSeconds.coerceIn(10, 300),
                analyticsEnabled = payload.analyticsEnabled,
                analyticsServerUrl = payload.analyticsServerUrl.ifBlank { AppDefaults.ANALYTICS_SERVER_URL },
                maxConcurrentDownloads = payload.maxConcurrentDownloads.coerceIn(1, 5),
                preferredFormat = AudioFormatOption.entries.firstOrNull { it.name == payload.preferredFormat }
                    ?: AudioFormatOption.NATIVE_PASSTHROUGH,
                preferredBitrateKbps = payload.preferredBitrateKbps.takeIf { it in setOf(128, 192, 256, 320) }
                    ?: AppDefaults.PREFERRED_AUDIO_BITRATE,
                fileNamingTemplate = payload.fileNamingTemplate.ifBlank { AppDefaults.FILE_NAMING_TEMPLATE },
                duplicatePolicy = DuplicatePolicy.entries.firstOrNull { it.name == payload.duplicatePolicy }
                    ?: DuplicatePolicy.SKIP,
                autoExportM3u8 = payload.autoExportM3u8,
                autoFetchLyrics = payload.autoFetchLyrics,
                autoRetryCount = payload.autoRetryCount.coerceIn(0, 5),
                playbackSpeed = payload.playbackSpeed.coerceIn(0.5f, 2.5f),
                skipSilenceEnabled = payload.skipSilenceEnabled,
                wifiOnlyDownloads = payload.wifiOnlyDownloads,
                syncWifiOnly = payload.syncWifiOnly,
                syncRequireCharging = payload.syncRequireCharging,
                themeMode = ThemeMode.entries.firstOrNull { it.name == payload.themeMode }
                    ?: ThemeMode.DARK_HIGH_CONTRAST
            )
        }
    }
}
