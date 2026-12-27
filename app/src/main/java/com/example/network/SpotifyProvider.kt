package com.example.network

import com.example.core.ErrorCategory
import com.example.core.ProviderType
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

class SpotifyProvider(
    private val auth: SpotifyAuth,
    private val httpClientProvider: HttpClientProvider
) {
    private val apiBase = "https://api.spotify.com/v1"

    fun isConfigured(): Boolean = auth.hasConfiguredCredentials()

    private suspend fun getJson(url: String, retriedAuth: Boolean = false): JSONObject {
        val token = auth.getAccessToken(forceRefresh = retriedAuth)
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()

        return try {
            val raw = httpClientProvider.executeString(request, allowRetry = true)
            runCatching { JSONObject(raw) }.getOrElse {
                throw ProviderException(ErrorCategory.UNKNOWN, "Invalid Spotify JSON payload.", cause = it)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (pe: ProviderException) {
            if (pe.category == ErrorCategory.MISSING_CREDENTIALS && !retriedAuth) {
                auth.invalidate()
                getJson(url, retriedAuth = true)
            } else {
                throw pe
            }
        }
    }

    suspend fun searchTracks(query: String, limit: Int = 12): List<ResolvedTrack> {
        val url = "$apiBase/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("type", "track,episode")
            .addQueryParameter("limit", limit.coerceIn(1, 25).toString())
            .build()
            .toString()

        val json = getJson(url)
        val results = mutableListOf<ResolvedTrack>()

        val tracksArr = json.optJSONObject("tracks")?.optJSONArray("items")
        if (tracksArr != null) {
            for (i in 0 until tracksArr.length()) {
                val obj = tracksArr.optJSONObject(i) ?: continue
                parseTrack(obj, index = i + 1)?.let { results.add(it) }
            }
        }

        val episodesArr = json.optJSONObject("episodes")?.optJSONArray("items")
        if (episodesArr != null) {
            for (i in 0 until episodesArr.length()) {
                val obj = episodesArr.optJSONObject(i) ?: continue
                parseEpisode(obj, showName = obj.optJSONObject("show")?.optString("name").orEmpty(), index = i + 1)
                    ?.let { results.add(it) }
            }
        }

        return results
    }

    suspend fun resolveUrl(rawUrl: String): ResolvedCollection {
        val clean = rawUrl.substringBefore('?').trimEnd('/')
        val segments = clean.split('/').filter { it.isNotBlank() }
        val typeIdx = segments.indexOfFirst { it in setOf("track", "album", "playlist", "show", "episode") }
        if (typeIdx == -1 || typeIdx + 1 >= segments.size) {
            throw ProviderException(ErrorCategory.INVALID_LINK, "Unsupported Spotify link format.")
        }
        val kind = segments[typeIdx]
        val id = segments[typeIdx + 1]

        return when (kind) {
            "track" -> {
                val obj = getJson("$apiBase/tracks/$id")
                val track = parseTrack(obj, 1)
                    ?: throw ProviderException(ErrorCategory.INVALID_LINK, "Track metadata unavailable.")
                ResolvedCollection(
                    link = rawUrl,
                    title = track.title,
                    subtitle = track.artists.joinToString(", "),
                    platform = ProviderType.SPOTIFY,
                    coverUrl = track.coverUrl,
                    tracks = listOf(track)
                )
            }
            "album" -> resolveAlbum(rawUrl, id)
            "playlist" -> resolvePlaylist(rawUrl, id)
            "show" -> resolveShow(rawUrl, id)
            "episode" -> {
                val obj = getJson("$apiBase/episodes/$id")
                val showName = obj.optJSONObject("show")?.optString("name").orEmpty()
                val ep = parseEpisode(obj, showName, 1)
                    ?: throw ProviderException(ErrorCategory.INVALID_LINK, "Episode metadata unavailable.")
                ResolvedCollection(
                    link = rawUrl,
                    title = ep.title,
                    subtitle = showName.ifBlank { "Podcast Episode" },
                    platform = ProviderType.SPOTIFY,
                    coverUrl = ep.coverUrl,
                    tracks = listOf(ep),
                    isPodcast = true
                )
            }
            else -> throw ProviderException(ErrorCategory.INVALID_LINK, "Unsupported Spotify URL type: $kind")
        }
    }

    private suspend fun resolveAlbum(link: String, id: String): ResolvedCollection {
        val albumJson = getJson("$apiBase/albums/$id")
        val albumName = albumJson.optString("name", "Spotify Album")
        val albumCover = bestImage(albumJson.optJSONArray("images"))
        val releaseYear = albumJson.optString("release_date").take(4)
        val tracks = mutableListOf<ResolvedTrack>()

        var offset = 0
        val limit = 50
        while (offset < 500) {
            val page = getJson(
                "$apiBase/albums/$id/tracks".toHttpUrl().newBuilder()
                    .addQueryParameter("offset", offset.toString())
                    .addQueryParameter("limit", limit.toString())
                    .build()
                    .toString()
            )
            val items = page.optJSONArray("items") ?: break
            if (items.length() == 0) break
            for (i in 0 until items.length()) {
                val obj = items.optJSONObject(i) ?: continue
                parseTrack(
                    obj = obj,
                    index = offset + i + 1,
                    fallbackAlbum = albumName,
                    fallbackCover = albumCover,
                    fallbackYear = releaseYear
                )?.let { tracks.add(it) }
            }
            val next = page.optString("next")
            if (next.isBlank() || next == "null") break
            offset += items.length()
        }

        val artists = parseArtists(albumJson.optJSONArray("artists"))
        return ResolvedCollection(
            link = link,
            title = albumName,
            subtitle = artists.joinToString(", ").ifBlank { "${tracks.size} tracks" },
            platform = ProviderType.SPOTIFY,
            coverUrl = albumCover,
            tracks = tracks,
            isPlaylist = false
        )
    }

    private suspend fun resolvePlaylist(link: String, id: String): ResolvedCollection {
        val plJson = getJson("$apiBase/playlists/$id")
        val name = plJson.optString("name", "Spotify Playlist")
        val owner = plJson.optJSONObject("owner")?.optString("display_name").orEmpty()
        val cover = bestImage(plJson.optJSONArray("images"))
        val tracks = mutableListOf<ResolvedTrack>()

        var offset = 0
        val limit = 100
        var prevOffset = -1
        while (offset != prevOffset && offset < 1000) {
            prevOffset = offset
            val page = getJson(
                "$apiBase/playlists/$id/tracks".toHttpUrl().newBuilder()
                    .addQueryParameter("offset", offset.toString())
                    .addQueryParameter("limit", limit.toString())
                    .build()
                    .toString()
            )
            val items = page.optJSONArray("items") ?: break
            if (items.length() == 0) break
            for (i in 0 until items.length()) {
                val entry = items.optJSONObject(i) ?: continue
                val media = entry.optJSONObject("track") ?: continue
                val trackId = media.optString("id")
                if (trackId.isBlank()) continue
                val isEp = media.optString("type") == "episode"
                val parsed = if (isEp) {
                    parseEpisode(media, media.optJSONObject("show")?.optString("name").orEmpty(), tracks.size + 1)
                } else {
                    parseTrack(media, tracks.size + 1)
                }
                parsed?.let { tracks.add(it) }
            }
            val next = page.optString("next")
            if (next.isBlank() || next == "null") break
            offset += items.length()
        }

        return ResolvedCollection(
            link = link,
            title = name,
            subtitle = listOfNotNull(owner.ifBlank { null }, "${tracks.size} items").joinToString(" • "),
            platform = ProviderType.SPOTIFY,
            coverUrl = cover,
            tracks = tracks,
            isPlaylist = true
        )
    }

    private suspend fun resolveShow(link: String, id: String): ResolvedCollection {
        val show = getJson("$apiBase/shows/$id")
        val showName = show.optString("name", "Podcast Show")
        val publisher = show.optString("publisher")
        val cover = bestImage(show.optJSONArray("images"))
        val episodes = mutableListOf<ResolvedTrack>()

        val page = getJson("$apiBase/shows/$id/episodes?limit=25")
        val items = page.optJSONArray("items")
        if (items != null) {
            for (i in 0 until items.length()) {
                val obj = items.optJSONObject(i) ?: continue
                parseEpisode(obj, showName, i + 1, fallbackCover = cover)?.let { episodes.add(it) }
            }
        }

        return ResolvedCollection(
            link = link,
            title = showName,
            subtitle = publisher.ifBlank { "${episodes.size} episodes" },
            platform = ProviderType.SPOTIFY,
            coverUrl = cover,
            tracks = episodes,
            isPlaylist = true,
            isPodcast = true
        )
    }

    private fun parseTrack(
        obj: JSONObject,
        index: Int,
        fallbackAlbum: String = "",
        fallbackCover: String = "",
        fallbackYear: String = ""
    ): ResolvedTrack? {
        val id = obj.optString("id")
        val name = obj.optString("name")
        if (id.isBlank() || name.isBlank()) return null

        val artists = parseArtists(obj.optJSONArray("artists")).ifEmpty { listOf("Unknown Artist") }
        val albumObj = obj.optJSONObject("album")
        val albumName = albumObj?.optString("name").orEmpty().ifBlank { fallbackAlbum.ifBlank { "Singles" } }
        val cover = albumObj?.optJSONArray("images")?.let { bestImage(it) }.orEmpty().ifBlank { fallbackCover }
        val year = albumObj?.optString("release_date").orEmpty().take(4).ifBlank { fallbackYear }
        val durationSec = (obj.optLong("duration_ms", 0L) / 1000L).toInt().coerceAtLeast(0)
        val extUrl = obj.optJSONObject("external_urls")?.optString("spotify")
            .orEmpty()
            .ifBlank { "https://open.spotify.com/track/$id" }

        return ResolvedTrack(
            trackId = "sp:$id",
            title = name,
            artists = artists,
            album = albumName,
            trackNumber = obj.optInt("track_number", index).coerceAtLeast(1),
            year = year,
            durationSec = durationSec,
            platform = ProviderType.SPOTIFY,
            sourceUrl = extUrl,
            coverUrl = cover,
            matchScore = 0 // Populated after JioSaavn / YouTube Music resolution
        )
    }

    private fun parseEpisode(
        obj: JSONObject,
        showName: String,
        index: Int,
        fallbackCover: String = ""
    ): ResolvedTrack? {
        val id = obj.optString("id")
        val name = obj.optString("name")
        if (id.isBlank() || name.isBlank()) return null
        val durationSec = (obj.optLong("duration_ms", 0L) / 1000L).toInt().coerceAtLeast(0)
        val cover = bestImage(obj.optJSONArray("images")).ifBlank { fallbackCover }
        val year = obj.optString("release_date").take(4)
        val description = obj.optString("description")
        val chapters = parseChaptersFromDescription(description)

        return ResolvedTrack(
            trackId = "spep:$id",
            title = name,
            artists = listOf(showName.ifBlank { "Podcast" }),
            album = showName.ifBlank { "Podcasts" },
            trackNumber = index,
            year = year,
            genre = "Podcast",
            durationSec = durationSec,
            platform = ProviderType.SPOTIFY,
            sourceUrl = obj.optJSONObject("external_urls")?.optString("spotify")
                .orEmpty()
                .ifBlank { "https://open.spotify.com/episode/$id" },
            coverUrl = cover,
            isPodcastEpisode = true,
            chapters = chapters,
            matchScore = 0
        )
    }

    private fun parseChaptersFromDescription(description: String): List<ChapterItem> {
        val regex = Regex("""(?:(\d{1,2}):)?(\d{1,2}):(\d{2})\s*[-–—]?\s*([^\n]{2,80})""")
        return regex.findAll(description).take(25).mapNotNull { match ->
            val h = match.groupValues[1].toLongOrNull() ?: 0L
            val m = match.groupValues[2].toLongOrNull() ?: return@mapNotNull null
            val s = match.groupValues[3].toLongOrNull() ?: return@mapNotNull null
            val title = match.groupValues[4].trim()
            if (title.isBlank()) return@mapNotNull null
            ChapterItem(title = title, startMs = (h * 3600L + m * 60L + s) * 1000L)
        }.toList()
    }

    private fun parseArtists(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val n = arr.optJSONObject(i)?.optString("name").orEmpty()
                if (n.isNotBlank()) add(n)
            }
        }
    }

    private fun bestImage(arr: JSONArray?): String {
        if (arr == null || arr.length() == 0) return ""
        return arr.optJSONObject(0)?.optString("url").orEmpty()
    }
}
