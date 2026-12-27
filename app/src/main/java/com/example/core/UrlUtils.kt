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
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        if (scheme != "https") return false
        if (host.isBlank() || host == "localhost" || host == "127.0.0.1" || host == "169.254.169.254") {
            return false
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
        year: String = ""
    ): Pair<List<String>, String> {
        val formattedTrackNum = if (trackNumber > 0) String.format(Locale.ROOT, "%02d", trackNumber) else "00"
        val resolved = template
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

    fun previewTemplate(template: String): String {
        val (dirs, file) = resolveTemplateSegments(
            template = template,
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
