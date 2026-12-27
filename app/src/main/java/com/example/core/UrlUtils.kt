package com.example.core

import java.net.URI
import java.util.Locale

object UrlUtils {

    private val urlExtractRegex = Regex("""https?://[^\s<>"']+""")

    fun extractFirstHttpUrl(sharedText: String?): String? {
        if (sharedText.isNullOrBlank()) return null
        return urlExtractRegex.find(sharedText)?.value?.trimEnd('.', ',', ';', ')')
    }

    fun isSafeHttpsUrl(raw: String): Boolean {
        val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        val rawHost = uri.host?.lowercase(Locale.ROOT) ?: return false
        val host = rawHost.trim('[', ']')
        if (scheme != "https") return false
        if (host.isBlank() ||
            host == "localhost" ||
            host.endsWith(".localhost") ||
            host == "127.0.0.1" ||
            host == "0.0.0.0" ||
            host == "::1" ||
            host == "0:0:0:0:0:0:0:1" ||
            host == "169.254.169.254" ||
            host.startsWith("fc") ||
            host.startsWith("fd") ||
            host.startsWith("fe80:")
        ) {
            return false
        }
        val ipv4Parts = host.split('.')
        if (ipv4Parts.size == 4 && ipv4Parts.all { it.toIntOrNull() in 0..255 }) {
            val a = ipv4Parts[0].toInt()
            val b = ipv4Parts[1].toInt()
            val isPrivate = a == 10 ||
                a == 127 ||
                a == 0 ||
                (a == 169 && b == 254) ||
                (a == 172 && b in 16..31) ||
                (a == 192 && b == 168)
            if (isPrivate) return false
        }
        return true
    }

    fun detectProviderFromUrl(raw: String): ProviderType? {
        val lower = raw.trim().lowercase(Locale.ROOT)
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        return when {
            lower.contains("open.spotify.com/") || lower.contains("spotify.link/") -> ProviderType.SPOTIFY
            lower.contains("music.youtube.com/") || lower.contains("youtube.com/") || lower.contains("youtu.be/") -> ProviderType.YOUTUBE_MUSIC
            lower.contains("jiosaavn.com/") || lower.contains("saavn.com/") -> ProviderType.JIOSAAVN
            lower.contains("soundcloud.com/") -> ProviderType.SOUNDCLOUD
            lower.contains("gaana.com/") -> ProviderType.GAANA
            else -> null
        }
    }

    fun isLikelyUrl(query: String): Boolean {
        val trimmed = query.trim().lowercase(Locale.ROOT)
        return trimmed.startsWith("http://") || trimmed.startsWith("https://")
    }

    /**
     * Sanitizes a single path segment (folder name or filename) to prevent traversal and invalid FS chars.
     */
    fun sanitizeSegment(raw: String, fallback: String = "Unknown"): String {
        val cleaned = raw
            .replace("..", "")
            .replace(Regex("[/\\\\:*?\"<>|\\u0000-\\u001F]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.')
        return cleaned.ifBlank { fallback }.take(120)
    }

    /**
     * Splits a user-configured naming template into safe directory segments + base filename (without extension).
     */
    fun resolveTemplateSegments(
        template: String,
        artist: String,
        album: String,
        title: String,
        trackNumber: Int,
        year: String = "",
        playlist: String = ""
    ): Pair<List<String>, String> {
        val formattedTrackNum = if (trackNumber > 0) String.format(Locale.ROOT, "%02d", trackNumber) else "00"
        val resolved = template
            .replace("{playlist}", sanitizeSegment(playlist, "Singles"))
            .replace("{artist}", sanitizeSegment(artist, "Unknown Artist"))
            .replace("{album}", sanitizeSegment(album, "Singles"))
            .replace("{title}", sanitizeSegment(title, "Untitled"))
            .replace("{track_num}", formattedTrackNum)
            .replace("{year}", sanitizeSegment(year, ""))

        val parts = resolved
            .split('/', '\\')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "." && it != ".." }
            .map { sanitizeSegment(it) }

        return if (parts.isEmpty()) {
            emptyList<String>() to sanitizeSegment(title, "Untitled")
        } else {
            parts.dropLast(1) to parts.last()
        }
    }

    /**
     * Resolves folder segments + base filename according to the active [FileOrganizationMode].
     */
    fun resolveOrganizedPath(
        mode: FileOrganizationMode,
        customTemplate: String,
        playlistName: String,
        isAlbumTrack: Boolean,
        artist: String,
        album: String,
        title: String,
        trackNumber: Int,
        year: String = ""
    ): Pair<List<String>, String> {
        val safeArtist = sanitizeSegment(artist, "Unknown Artist")
        val safeAlbum = sanitizeSegment(album, "Singles")
        val safeTitle = sanitizeSegment(title, "Untitled")
        val safePlaylist = sanitizeSegment(playlistName, "Playlist")
        val trackPrefix = if (trackNumber > 0) "${String.format(Locale.ROOT, "%02d", trackNumber)} - " else ""
        val singleFileName = sanitizeSegment("$safeArtist - $safeTitle", safeTitle)
        val albumFileName = sanitizeSegment("$trackPrefix$safeTitle", safeTitle)

        return when (mode) {
            FileOrganizationMode.PLAYLIST_OR_SINGLE -> when {
                playlistName.isNotBlank() -> listOf("Playlists", safePlaylist) to albumFileName
                isAlbumTrack && album.isNotBlank() && !album.equals("Singles", ignoreCase = true) ->
                    listOf("Albums", safeAlbum) to albumFileName
                else -> listOf("Singles") to singleFileName
            }
            FileOrganizationMode.SINGLE_FLAT -> emptyList<String>() to singleFileName
            FileOrganizationMode.ARTIST_ALBUM -> listOf(safeArtist, safeAlbum) to albumFileName
            FileOrganizationMode.CUSTOM_TEMPLATE -> resolveTemplateSegments(
                template = customTemplate,
                artist = artist,
                album = album,
                title = title,
                trackNumber = trackNumber,
                year = year,
                playlist = playlistName
            )
        }
    }

    fun previewTemplate(
        template: String,
        mode: FileOrganizationMode = FileOrganizationMode.CUSTOM_TEMPLATE,
        playlistName: String = "Roadtrip Mix",
        isAlbumTrack: Boolean = false
    ): String {
        val (dirs, file) = resolveOrganizedPath(
            mode = mode,
            customTemplate = template,
            playlistName = playlistName,
            isAlbumTrack = isAlbumTrack,
            artist = "The Midnight",
            album = "Endless Summer",
            title = "Sunset",
            trackNumber = 3,
            year = "2016"
        )
        return (dirs + "$file.m4a").joinToString("/")
    }

    fun formatDuration(seconds: Int): String {
        if (seconds <= 0) return "0:00"
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) {
            String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.ROOT, "%d:%02d", m, s)
        }
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return ""
        val kb = bytesPerSec / 1024.0
        return if (kb >= 1024.0) {
            String.format(Locale.ROOT, "%.1f MB/s", kb / 1024.0)
        } else {
            String.format(Locale.ROOT, "%.0f KB/s", kb)
        }
    }
}
