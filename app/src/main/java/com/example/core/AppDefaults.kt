package com.example.core

import com.example.BuildConfig

object AppDefaults {
    private fun envOrDefault(value: String?, fallback: String): String {
        val trimmed = value?.trim().orEmpty()
        return if (trimmed.isNotEmpty()) trimmed else fallback
    }

    // Provider credentials (optionally pre-seeded from .env / BuildConfig via Secrets plugin)
    val spotifyClientId: String
        get() = envOrDefault(readBuildConfigString("SPOTIFY_CLIENT_ID"), "YOUR_SPOTIFY_CLIENT_ID")

    val spotifyClientSecret: String
        get() = envOrDefault(readBuildConfigString("SPOTIFY_CLIENT_SECRET"), "YOUR_SPOTIFY_CLIENT_SECRET")

    val youtubeApiKey: String
        get() = envOrDefault(readBuildConfigString("YOUTUBE_API_KEY"), "YOUR_YOUTUBE_API_KEY")

    val soundCloudClientId: String
        get() = envOrDefault(readBuildConfigString("SOUNDCLOUD_CLIENT_ID"), "YOUR_SOUNDCLOUD_CLIENT_ID")

    val soundCloudAltClientId: String
        get() = envOrDefault(readBuildConfigString("SOUNDCLOUD_ALT_CLIENT_ID"), "YOUR_SOUNDCLOUD_ALT_CLIENT_ID")

    val gaanaToken: String
        get() = envOrDefault(readBuildConfigString("GAANA_TOKEN"), "YOUR_GAANA_TOKEN")

    // Network, proxy & analytics
    const val CORS_PROXY_URL = "https://cors.yourdomain.com/"
    const val ENABLE_CORS_PROXY_ON_NATIVE = false
    const val HTTP_CONNECT_TIMEOUT_SECONDS = 15
    const val HTTP_SOCKET_TIMEOUT_SECONDS = 60
    const val ANALYTICS_ENABLED = false
    const val ANALYTICS_SERVER_URL = "https://countly.yourdomain.com"

    val analyticsAppKey: String
        get() = envOrDefault(readBuildConfigString("ANALYTICS_APP_KEY"), "")

    // Download & audio engine
    const val DOWNLOAD_DIRECTORY_LABEL = "Music/SoundVault"
    const val MAX_CONCURRENT_DOWNLOADS = 3
    const val PREFERRED_AUDIO_BITRATE = 320
    const val FILE_NAMING_TEMPLATE = "{artist}/{album}/{track_num} - {title}"
    const val DEFAULT_CUSTOM_TEMPLATE = "{playlist}/{artist}/{track_num} - {title}"
    val FILE_ORGANIZATION_MODE = FileOrganizationMode.PLAYLIST_OR_SINGLE
    const val AUTO_EXPORT_M3U8 = false
    const val AUTO_FETCH_LYRICS = true
    const val AUTO_RETRY_FAILED_COUNT = 2
    const val PLAYBACK_SPEED = 1.0f
    const val SKIP_SILENCE_ENABLED = false
    const val WIFI_ONLY_DOWNLOADS = false
    const val SYNC_WIFI_ONLY = true
    const val SYNC_REQUIRE_CHARGING = true

    val PLAYBACK_SPEED_OPTIONS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

    val PLACEHOLDER_MARKERS = setOf(
        "",
        "YOUR_SPOTIFY_CLIENT_ID",
        "YOUR_SPOTIFY_CLIENT_SECRET",
        "YOUR_YOUTUBE_API_KEY",
        "YOUR_SOUNDCLOUD_CLIENT_ID",
        "YOUR_SOUNDCLOUD_ALT_CLIENT_ID",
        "YOUR_GAANA_TOKEN"
    )

    fun isConfigured(value: String): Boolean = value.trim() !in PLACEHOLDER_MARKERS

    private fun readBuildConfigString(fieldName: String): String? = runCatching {
        val field = BuildConfig::class.java.getDeclaredField(fieldName)
        field.get(null) as? String
    }.getOrNull()
}

enum class FileOrganizationMode(val label: String, val description: String) {
    PLAYLIST_OR_SINGLE(
        "Playlist / Singles",
        "Playlists/{name}, Albums/{name}, or Singles/"
    ),
    SINGLE_FLAT(
        "Flat Folder",
        "All songs directly inside download folder"
    ),
    ARTIST_ALBUM(
        "Artist / Album",
        "{artist}/{album}/{track}"
    ),
    CUSTOM_TEMPLATE(
        "Custom Template",
        "Use editable path tokens below"
    )
}

enum class AudioFormatOption(val label: String, val extension: String) {
    NATIVE_PASSTHROUGH("Native Pass-Through (M4A/Opus/MP3)", "auto"),
    MP3_PREFER("Prefer MP3 stream (if offered)", "mp3"),
    M4A_PREFER("Prefer M4A/AAC stream (if offered)", "m4a"),
    OPUS_PREFER("Prefer Opus/WebM stream (if offered)", "opus")
}

enum class DuplicatePolicy(val label: String) {
    SKIP("Skip existing"),
    OVERWRITE("Overwrite"),
    RENAME("Rename (1)")
}

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    DARK_HIGH_CONTRAST("High-Contrast Dark"),
    LIGHT_HIGH_CONTRAST("High-Contrast Light")
}

enum class ProviderType(val displayName: String) {
    SPOTIFY("Spotify"),
    YOUTUBE_MUSIC("YouTube Music"),
    JIOSAAVN("JioSaavn"),
    SOUNDCLOUD("SoundCloud"),
    GAANA("Gaana"),
    LOCAL("Local Audio")
}

enum class ErrorCategory(val label: String, val retryable: Boolean) {
    MISSING_CREDENTIALS("API key required", false),
    GEO_BLOCKED("Geo-blocked", false),
    RATE_LIMITED("Rate limited", true),
    NETWORK_OFFLINE("Network offline", true),
    INVALID_LINK("Invalid link", false),
    STREAM_UNAVAILABLE("No stream match", true),
    STORAGE_ERROR("Storage error", true),
    UNKNOWN("Transfer error", true)
}
