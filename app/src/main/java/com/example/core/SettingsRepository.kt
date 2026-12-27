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
    private val moshi: Moshi = Moshi.Builder().build()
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
        val FILE_ORGANIZATION_MODE = stringPreferencesKey("file_organization_mode")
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

    private val _credentialSaveError = MutableStateFlow<String?>(null)
    val credentialSaveError: StateFlow<String?> = _credentialSaveError.asStateFlow()

    fun clearCredentialSaveError() {
        _credentialSaveError.value = null
    }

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
        val orgMode = prefs[Keys.FILE_ORGANIZATION_MODE]?.let { raw ->
            FileOrganizationMode.entries.firstOrNull { it.name == raw }
        } ?: AppDefaults.FILE_ORGANIZATION_MODE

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
            fileOrganizationMode = orgMode,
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
            val prev = _settings.value
            val credsChanged = prev.spotifyClientId != sanitized.spotifyClientId ||
                prev.spotifyClientSecret != sanitized.spotifyClientSecret ||
                prev.youtubeApiKey != sanitized.youtubeApiKey ||
                prev.soundCloudClientId != sanitized.soundCloudClientId ||
                prev.soundCloudAltClientId != sanitized.soundCloudAltClientId ||
                prev.gaanaToken != sanitized.gaanaToken ||
                prev.analyticsAppKey != sanitized.analyticsAppKey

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

            val effectiveState = if (credsChanged && encryptedJson.isNullOrEmpty()) {
                _credentialSaveError.value =
                    "Could not encrypt API credentials with Android Keystore. Changes to keys were not saved."
                sanitized.copy(
                    spotifyClientId = prev.spotifyClientId,
                    spotifyClientSecret = prev.spotifyClientSecret,
                    youtubeApiKey = prev.youtubeApiKey,
                    soundCloudClientId = prev.soundCloudClientId,
                    soundCloudAltClientId = prev.soundCloudAltClientId,
                    gaanaToken = prev.gaanaToken,
                    analyticsAppKey = prev.analyticsAppKey
                )
            } else {
                if (credsChanged) _credentialSaveError.value = null
                sanitized
            }
            _settings.value = effectiveState

            dataStore.edit { prefs ->
                if (!encryptedJson.isNullOrEmpty()) {
                    prefs[Keys.ENCRYPTED_CREDENTIALS] = encryptedJson
                }
                prefs[Keys.CORS_PROXY_URL] = effectiveState.corsProxyUrl
                prefs[Keys.ENABLE_CORS_NATIVE] = effectiveState.enableCorsProxyOnNative
                prefs[Keys.CONNECT_TIMEOUT] = effectiveState.connectTimeoutSeconds
                prefs[Keys.SOCKET_TIMEOUT] = effectiveState.socketTimeoutSeconds
                prefs[Keys.ANALYTICS_ENABLED] = effectiveState.analyticsEnabled
                prefs[Keys.ANALYTICS_SERVER_URL] = effectiveState.analyticsServerUrl
                prefs[Keys.DOWNLOAD_TREE_URI] = effectiveState.downloadTreeUri
                prefs[Keys.DOWNLOAD_DIR_LABEL] = effectiveState.downloadDirectoryLabel
                prefs[Keys.MAX_CONCURRENT] = effectiveState.maxConcurrentDownloads
                prefs[Keys.PREFERRED_FORMAT] = effectiveState.preferredFormat.name
                prefs[Keys.PREFERRED_BITRATE] = effectiveState.preferredBitrateKbps
                prefs[Keys.FILE_ORGANIZATION_MODE] = effectiveState.fileOrganizationMode.name
                prefs[Keys.NAMING_TEMPLATE] = effectiveState.fileNamingTemplate
                prefs[Keys.DUPLICATE_POLICY] = effectiveState.duplicatePolicy.name
                prefs[Keys.AUTO_EXPORT_M3U8] = effectiveState.autoExportM3u8
                prefs[Keys.AUTO_FETCH_LYRICS] = effectiveState.autoFetchLyrics
                prefs[Keys.AUTO_RETRY_COUNT] = effectiveState.autoRetryCount
                prefs[Keys.PLAYBACK_SPEED] = effectiveState.playbackSpeed
                prefs[Keys.SKIP_SILENCE] = effectiveState.skipSilenceEnabled
                prefs[Keys.WIFI_ONLY_DOWNLOADS] = effectiveState.wifiOnlyDownloads
                prefs[Keys.SYNC_WIFI_ONLY] = effectiveState.syncWifiOnly
                prefs[Keys.SYNC_REQUIRE_CHARGING] = effectiveState.syncRequireCharging
                prefs[Keys.THEME_MODE] = effectiveState.themeMode.name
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
                fileOrganizationMode = FileOrganizationMode.entries.firstOrNull { it.name == payload.fileOrganizationMode }
                    ?: AppDefaults.FILE_ORGANIZATION_MODE,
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
