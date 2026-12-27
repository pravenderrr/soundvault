package com.example.network

import com.example.core.AppDefaults
import com.example.core.ArtworkUrlUpgrader
import com.example.core.ErrorCategory
import com.example.core.FuzzyMatcher
import com.example.core.ProviderType
import com.example.core.SettingsRepository
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * YouTube Music provider using InnerTube search (plus optional dynamic YouTube Data API key)
 * and safe JSON indexing with zero assumptions on English labels or fixed array lengths.
 */
class YouTubeMusicProvider(
    private val settingsRepository: SettingsRepository,
    private val httpClientProvider: HttpClientProvider
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val pipedInstances = listOf(
        "https://pipedapi.kavin.rocks",
        "https://api.piped.private.coffee"
    )

    suspend fun searchTracks(query: String, limit: Int = 10): List<ResolvedTrack> {
        val apiKey = settingsRepository.current.youtubeApiKey.trim()
        val dataApiResults = if (AppDefaults.isConfigured(apiKey)) {
            runCatching { searchViaDataApi(query, apiKey, limit) }.getOrNull()
        } else null
        if (!dataApiResults.isNullOrEmpty()) return dataApiResults

        return runCatching { searchViaInnerTube(query, limit) }.getOrDefault(emptyList())
    }

    suspend fun findBestCandidates(
        title: String,
        artists: List<String>,
        durationSec: Int,
        limit: Int = 4
    ): List<TrackCandidate> {
        val query = "$title ${artists.firstOrNull().orEmpty()}".trim()
        val tracks = runCatching { searchTracks(query, limit = limit) }.getOrDefault(emptyList())

        return tracks.map { track ->
            val score = FuzzyMatcher.scoreTrackMatch(
                targetTitle = title,
                targetArtists = artists,
                targetDurationSec = durationSec,
                candidateTitle = track.title,
                candidateArtist = track.artists.joinToString(", "),
                candidateDurationSec = track.durationSec
            )
            TrackCandidate(
                id = track.trackId,
                provider = ProviderType.YOUTUBE_MUSIC.displayName,
                title = track.title,
                artist = track.artists.joinToString(", "),
                album = track.album,
                durationSec = track.durationSec,
                coverUrl = track.coverUrl,
                streamUrl = track.streamUrl,
                sourceUrl = track.sourceUrl,
                format = track.streamFormat,
                bitrateKbps = track.streamBitrateKbps,
                matchScore = score
            )
        }.sortedByDescending { it.matchScore }
    }

    /**
     * Resolves a direct audio stream URL for a YouTube video ID via Piped public API,
     * honoring native pass-through format preference (m4a / opus).
     */
    suspend fun resolveAudioStream(videoId: String): Pair<String, Pair<String, Int>>? {
        val cleanId = videoId.removePrefix("yt:").trim()
        if (cleanId.isBlank()) return null

        val preferred = settingsRepository.current.preferredFormat.extension
        for (base in pipedInstances) {
            val streamInfo = runCatching {
                val req = Request.Builder().url("$base/streams/$cleanId").get().build()
                val raw = httpClientProvider.executeString(req, allowRetry = false)
                val obj = JSONObject(raw)
                val audioStreams = obj.optJSONArray("audioStreams") ?: return@runCatching null
                pickBestAudioStream(audioStreams, preferred)
            }.getOrNull()
            if (streamInfo != null) return streamInfo
        }
        return null
    }

    private fun pickBestAudioStream(arr: JSONArray, preferredExt: String): Pair<String, Pair<String, Int>>? {
        data class StreamChoice(val url: String, val ext: String, val bitrateKbps: Int)
        val choices = buildList {
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                val url = s.optString("url")
                if (!url.startsWith("https://")) continue
                val mime = s.optString("mimeType").lowercase()
                val ext = when {
                    mime.contains("mp4") || mime.contains("m4a") -> "m4a"
                    mime.contains("webm") || mime.contains("opus") -> "opus"
                    else -> "m4a"
                }
                val bitrate = (s.optInt("bitrate", 128000) / 1000).coerceAtLeast(32)
                add(StreamChoice(url, ext, bitrate))
            }
        }
        if (choices.isEmpty()) return null
        val targetBitrate = settingsRepository.current.preferredBitrateKbps
        val filtered = if (preferredExt in setOf("m4a", "opus")) {
            choices.filter { it.ext == preferredExt }.ifEmpty { choices }
        } else choices

        val best = filtered.filter { it.bitrateKbps <= targetBitrate + 32 }
            .maxByOrNull { it.bitrateKbps }
            ?: filtered.maxByOrNull { it.bitrateKbps }
            ?: return null

        return best.url to (best.ext to best.bitrateKbps)
    }

    suspend fun resolveUrl(rawUrl: String): ResolvedCollection {
        val httpUrl = rawUrl.toHttpUrl()
        val videoId = when {
            rawUrl.contains("youtu.be/") -> rawUrl.substringAfter("youtu.be/").substringBefore('?').substringBefore('/')
            else -> httpUrl.queryParameter("v").orEmpty()
        }
        val listId = httpUrl.queryParameter("list").orEmpty()

        if (videoId.isNotBlank()) {
            val streamData = resolveAudioStream(videoId)
            val oembed = runCatching {
                val req = Request.Builder()
                    .url("https://www.youtube.com/oembed?url=https://www.youtube.com/watch?v=$videoId&format=json")
                    .get().build()
                JSONObject(httpClientProvider.executeString(req, allowRetry = false))
            }.getOrNull()

            val title = oembed?.optString("title").orEmpty().ifBlank { "YouTube Track" }
            val author = oembed?.optString("author_name").orEmpty().ifBlank { "YouTube Music" }
            val oembedThumb = oembed?.optString("thumbnail_url").orEmpty()
            val thumb = ArtworkUrlUpgrader.resolveBestYouTubeThumbnail(videoId, httpClientProvider)
                .ifBlank { ArtworkUrlUpgrader.upgrade(oembedThumb) }

            val track = ResolvedTrack(
                trackId = "yt:$videoId",
                title = title,
                artists = listOf(author),
                album = "YouTube Music",
                platform = ProviderType.YOUTUBE_MUSIC,
                sourceUrl = "https://music.youtube.com/watch?v=$videoId",
                coverUrl = thumb,
                streamUrl = streamData?.first.orEmpty(),
                streamFormat = streamData?.second?.first ?: "m4a",
                streamBitrateKbps = streamData?.second?.second ?: 128,
                streamProvider = ProviderType.YOUTUBE_MUSIC.displayName,
                matchScore = 100
            )
            return ResolvedCollection(
                link = rawUrl,
                title = title,
                subtitle = author,
                platform = ProviderType.YOUTUBE_MUSIC,
                coverUrl = thumb,
                tracks = listOf(track)
            )
        }

        if (listId.isNotBlank()) {
            return resolvePlaylistViaPiped(rawUrl, listId)
        }

        throw ProviderException(ErrorCategory.INVALID_LINK, "Could not extract video or playlist ID from YouTube URL.")
    }

    private suspend fun resolvePlaylistViaPiped(rawUrl: String, listId: String): ResolvedCollection {
        for (base in pipedInstances) {
            val result = runCatching {
                val req = Request.Builder().url("$base/playlists/$listId").get().build()
                val raw = httpClientProvider.executeString(req, allowRetry = false)
                val obj = JSONObject(raw)
                val title = obj.optString("name", "YouTube Playlist")
                val cover = ArtworkUrlUpgrader.upgrade(obj.optString("thumbnailUrl"))
                val items = obj.optJSONArray("relatedStreams") ?: JSONArray()
                val tracks = buildList {
                    for (i in 0 until items.length()) {
                        val s = items.optJSONObject(i) ?: continue
                        val vid = s.optString("url").substringAfter("v=").substringBefore('&')
                        if (vid.isBlank()) continue
                        val itemTitle = s.optString("title").ifBlank { continue }
                        val artist = s.optString("uploaderName").ifBlank { "YouTube" }
                        val dur = s.optInt("duration", 0).coerceAtLeast(0)
                        val rawThumb = s.optString("thumbnail")
                        // Avoid sequential blocking HEAD probes on large playlists; use cached/upgraded URL immediately
                        val bestThumb = ArtworkUrlUpgrader.upgrade(rawThumb).ifBlank { cover }
                        add(
                            ResolvedTrack(
                                trackId = "yt:$vid",
                                title = itemTitle,
                                artists = listOf(artist),
                                album = title,
                                trackNumber = i + 1,
                                durationSec = dur,
                                platform = ProviderType.YOUTUBE_MUSIC,
                                sourceUrl = "https://music.youtube.com/watch?v=$vid",
                                coverUrl = bestThumb,
                                streamFormat = "opus",
                                streamBitrateKbps = 128,
                                streamProvider = ProviderType.YOUTUBE_MUSIC.displayName,
                                matchScore = 100
                            )
                        )
                    }
                }
                ResolvedCollection(
                    link = rawUrl,
                    title = title,
                    subtitle = "${tracks.size} tracks",
                    platform = ProviderType.YOUTUBE_MUSIC,
                    coverUrl = cover.ifBlank { tracks.firstOrNull()?.coverUrl.orEmpty() },
                    tracks = tracks,
                    isPlaylist = true
                )
            }.getOrNull()
            if (result != null) return result
        }
        throw ProviderException(ErrorCategory.NETWORK_OFFLINE, "Could not load YouTube playlist metadata right now.")
    }

    private suspend fun searchViaDataApi(query: String, apiKey: String, limit: Int): List<ResolvedTrack> {
        val url = "https://www.googleapis.com/youtube/v3/search".toHttpUrl().newBuilder()
            .addQueryParameter("part", "snippet")
            .addQueryParameter("type", "video")
            .addQueryParameter("videoCategoryId", "10")
            .addQueryParameter("maxResults", limit.coerceIn(1, 20).toString())
            .addQueryParameter("q", query)
            .addQueryParameter("key", apiKey)
            .build()

        val raw = httpClientProvider.executeString(Request.Builder().url(url).get().build(), allowRetry = false)
        val items = JSONObject(raw).optJSONArray("items") ?: return emptyList()
        return buildList {
            for (i in 0 until items.length()) {
                val obj = items.optJSONObject(i) ?: continue
                val vid = obj.optJSONObject("id")?.optString("videoId").orEmpty()
                if (vid.isBlank()) continue
                val snippet = obj.optJSONObject("snippet") ?: continue
                val title = snippet.optString("title").trim()
                if (title.isBlank()) continue
                val channel = snippet.optString("channelTitle").ifBlank { "YouTube Music" }
                val thumbsObj = snippet.optJSONObject("thumbnails")
                val pickedThumb = listOf("maxres", "standard", "high", "medium", "default")
                    .mapNotNull { key -> thumbsObj?.optJSONObject(key)?.optString("url")?.takeIf { it.isNotBlank() && it != "null" } }
                    .firstOrNull()
                    .orEmpty()
                val thumb = ArtworkUrlUpgrader.upgrade(pickedThumb)
                    .ifBlank { "https://i.ytimg.com/vi/$vid/hqdefault.jpg" }
                add(
                    ResolvedTrack(
                        trackId = "yt:$vid",
                        title = title,
                        artists = listOf(channel),
                        album = "YouTube Music",
                        trackNumber = i + 1,
                        platform = ProviderType.YOUTUBE_MUSIC,
                        sourceUrl = "https://music.youtube.com/watch?v=$vid",
                        coverUrl = thumb,
                        streamFormat = "opus",
                        streamBitrateKbps = 128,
                        streamProvider = ProviderType.YOUTUBE_MUSIC.displayName,
                        matchScore = 100
                    )
                )
            }
        }
    }

    private suspend fun searchViaInnerTube(query: String, limit: Int): List<ResolvedTrack> {
        val payload = JSONObject().apply {
            put("context", JSONObject().put(
                "client", JSONObject()
                    .put("clientName", "WEB_REMIX")
                    .put("clientVersion", "1.20240101.01.00")
                    .put("hl", "en")
                    .put("gl", "US")
            ))
            put("query", query)
            put("params", "EgWKAQIIAWoMEAMQBBAJEAoQBRAV")
        }
        val request = Request.Builder()
            .url("https://music.youtube.com/youtubei/v1/search?prettyPrint=false")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) SoundVault/1.0")
            .header("Origin", "https://music.youtube.com")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        val raw = httpClientProvider.executeString(request, allowRetry = false)
        val root = JSONObject(raw)
        val found = mutableListOf<ResolvedTrack>()
        collectMusicItems(root, found, limit)
        return found
    }

    private fun collectMusicItems(node: Any?, out: MutableList<ResolvedTrack>, limit: Int) {
        if (out.size >= limit || node == null) return
        when (node) {
            is JSONObject -> {
                val renderer = node.optJSONObject("musicResponsiveListItemRenderer")
                if (renderer != null) {
                    parseInnerTubeRenderer(renderer, out.size + 1)?.let { out.add(it) }
                    if (out.size >= limit) return
                }
                val keys = node.keys()
                while (keys.hasNext() && out.size < limit) {
                    collectMusicItems(node.opt(keys.next()), out, limit)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    if (out.size >= limit) break
                    collectMusicItems(node.opt(i), out, limit)
                }
            }
        }
    }

    private fun parseInnerTubeRenderer(renderer: JSONObject, index: Int): ResolvedTrack? {
        val videoId = renderer.optJSONObject("playlistItemData")?.optString("videoId").orEmpty()
        if (videoId.isBlank() || videoId == "null") return null

        val flexCols = renderer.optJSONArray("flexColumns") ?: return null
        val title = extractRunsText(flexCols.optJSONObject(0))
        if (title.isBlank()) return null

        val subtitleParts = extractRunsList(flexCols.optJSONObject(1))
            .filter { it.isNotBlank() && it != "•" && it != "·" }
        val durationText = subtitleParts.lastOrNull { it.contains(":") }
        val durationSec = parseDurationSec(durationText.orEmpty()).coerceAtLeast(0)
        val artist = subtitleParts.firstOrNull { !it.contains(":") }.orEmpty().ifBlank { "YouTube Music" }

        val thumbs = renderer.optJSONObject("thumbnail")
            ?.optJSONObject("musicThumbnailRenderer")
            ?.optJSONObject("thumbnail")
            ?.optJSONArray("thumbnails")
        var bestThumbUrl = ""
        var bestArea = -1
        if (thumbs != null) {
            for (i in 0 until thumbs.length()) {
                val tObj = thumbs.optJSONObject(i) ?: continue
                val u = tObj.optString("url").trim()
                if (u.isEmpty() || u.equals("null", ignoreCase = true)) continue
                val area = tObj.optInt("width", 0) * tObj.optInt("height", 0)
                if (area >= bestArea) {
                    bestArea = area
                    bestThumbUrl = u
                }
            }
        }
        val cover = ArtworkUrlUpgrader.upgrade(bestThumbUrl)
            .ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" }

        return ResolvedTrack(
            trackId = "yt:$videoId",
            title = title,
            artists = listOf(artist),
            album = "YouTube Music",
            trackNumber = index,
            durationSec = durationSec,
            platform = ProviderType.YOUTUBE_MUSIC,
            sourceUrl = "https://music.youtube.com/watch?v=$videoId",
            coverUrl = cover,
            streamFormat = "opus",
            streamBitrateKbps = 128,
            streamProvider = ProviderType.YOUTUBE_MUSIC.displayName,
            matchScore = 100
        )
    }

    private fun extractRunsText(col: JSONObject?): String =
        extractRunsList(col).joinToString("").trim()

    private fun extractRunsList(col: JSONObject?): List<String> {
        val runs = col?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text")
            ?.optJSONArray("runs") ?: return emptyList()
        return buildList {
            for (i in 0 until runs.length()) {
                val t = runs.optJSONObject(i)?.optString("text").orEmpty()
                if (t.isNotBlank()) add(t)
            }
        }
    }

    private fun parseDurationSec(text: String): Int {
        val parts = text.split(':').mapNotNull { it.trim().toIntOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> 0
        }
    }
}
