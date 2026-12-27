package com.example.network

import com.example.core.AppDefaults
import com.example.core.ErrorCategory
import com.example.core.ProviderType
import com.example.core.SettingsRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject

/**
 * SoundCloud provider with dynamic clientId / alternate clientId fallback
 * and bounded Semaphore(4) concurrency for playlist track fetches.
 */
class SoundCloudProvider(
    private val settingsRepository: SettingsRepository,
    private val httpClientProvider: HttpClientProvider
) {
    private val apiBase = "https://api-v2.soundcloud.com"
    private val playlistSemaphore = Semaphore(4)

    fun isConfigured(): Boolean {
        val cfg = settingsRepository.current
        return AppDefaults.isConfigured(cfg.soundCloudClientId) ||
            AppDefaults.isConfigured(cfg.soundCloudAltClientId)
    }

    private fun clientIds(): List<String> {
        val cfg = settingsRepository.current
        return listOf(cfg.soundCloudClientId.trim(), cfg.soundCloudAltClientId.trim())
            .filter { AppDefaults.isConfigured(it) }
            .distinct()
    }

    private suspend fun executeWithFallback(buildUrl: (String) -> String): Pair<String, String> {
        val ids = clientIds()
        if (ids.isEmpty()) {
            throw ProviderException(
                ErrorCategory.MISSING_CREDENTIALS,
                "Configure a SoundCloud Client ID in Settings to query SoundCloud."
            )
        }
        var lastError: ProviderException? = null
        for (cid in ids) {
            try {
                val raw = httpClientProvider.executeString(
                    Request.Builder().url(buildUrl(cid)).get().build(),
                    allowRetry = false
                )
                return raw to cid
            } catch (pe: ProviderException) {
                lastError = pe
            }
        }
        throw lastError ?: ProviderException(ErrorCategory.MISSING_CREDENTIALS, "SoundCloud request failed.")
    }

    suspend fun searchTracks(query: String, limit: Int = 10): List<ResolvedTrack> {
        val (raw, usedId) = executeWithFallback { cid ->
            "$apiBase/search/tracks".toHttpUrl().newBuilder()
                .addQueryParameter("q", query)
                .addQueryParameter("limit", limit.coerceIn(1, 20).toString())
                .addQueryParameter("client_id", cid)
                .build()
                .toString()
        }
        val arr = runCatching { JSONObject(raw).optJSONArray("collection") }.getOrNull() ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                parseTrack(obj, i + 1, usedId)?.let { add(it) }
            }
        }
    }

    suspend fun resolveUrl(rawUrl: String): ResolvedCollection {
        val (raw, usedId) = executeWithFallback { cid ->
            "$apiBase/resolve".toHttpUrl().newBuilder()
                .addQueryParameter("url", rawUrl)
                .addQueryParameter("client_id", cid)
                .build()
                .toString()
        }
        val obj = runCatching { JSONObject(raw) }.getOrNull()
            ?: throw ProviderException(ErrorCategory.INVALID_LINK, "Unexpected SoundCloud response.")

        val kind = obj.optString("kind")
        if (kind == "playlist") {
            val title = obj.optString("title", "SoundCloud Playlist")
            val cover = obj.optString("artwork_url").replace("-large", "-t500x500")
            val rawTracks = obj.optJSONArray("tracks")
            val tracks = if (rawTracks != null) {
                coroutineScope {
                    (0 until rawTracks.length()).map { idx ->
                        val item = rawTracks.optJSONObject(idx)
                        async {
                            if (item == null) return@async null
                            if (item.has("title") && item.optString("title").isNotBlank()) {
                                parseTrack(item, idx + 1, usedId)
                            } else {
                                val id = item.optLong("id", 0L)
                                if (id <= 0L) return@async null
                                playlistSemaphore.withPermit {
                                    runCatching {
                                        val url = "$apiBase/tracks/$id".toHttpUrl().newBuilder()
                                            .addQueryParameter("client_id", usedId)
                                            .build()
                                        val trRaw = httpClientProvider.executeString(
                                            Request.Builder().url(url).get().build(),
                                            allowRetry = false
                                        )
                                        parseTrack(JSONObject(trRaw), idx + 1, usedId)
                                    }.getOrNull()
                                }
                            }
                        }
                    }.awaitAll().filterNotNull()
                }
            } else emptyList()

            return ResolvedCollection(
                link = rawUrl,
                title = title,
                subtitle = "${tracks.size} tracks",
                platform = ProviderType.SOUNDCLOUD,
                coverUrl = cover,
                tracks = tracks,
                isPlaylist = true
            )
        }

        val track = parseTrack(obj, 1, usedId)
            ?: throw ProviderException(ErrorCategory.INVALID_LINK, "Unable to parse SoundCloud track.")
        return ResolvedCollection(
            link = rawUrl,
            title = track.title,
            subtitle = track.artists.joinToString(", "),
            platform = ProviderType.SOUNDCLOUD,
            coverUrl = track.coverUrl,
            tracks = listOf(track)
        )
    }

    private suspend fun resolveProgressiveStreamUrl(obj: JSONObject, clientId: String): String {
        val transcodings = obj.optJSONObject("media")?.optJSONArray("transcodings") ?: return ""
        for (i in 0 until transcodings.length()) {
            val t = transcodings.optJSONObject(i) ?: continue
            val protocol = t.optJSONObject("format")?.optString("protocol").orEmpty()
            if (protocol == "progressive") {
                val trackAuthUrl = t.optString("url")
                if (trackAuthUrl.isBlank()) continue
                val signed = runCatching {
                    val u = trackAuthUrl.toHttpUrl().newBuilder()
                        .addQueryParameter("client_id", clientId)
                        .build()
                    val raw = httpClientProvider.executeString(Request.Builder().url(u).get().build(), allowRetry = false)
                    JSONObject(raw).optString("url")
                }.getOrDefault("")
                if (signed.startsWith("https://")) return signed
            }
        }
        return ""
    }

    private fun parseTrack(obj: JSONObject, index: Int, clientId: String): ResolvedTrack? {
        val id = obj.optLong("id", 0L)
        val title = obj.optString("title")
        if (id <= 0L || title.isBlank()) return null
        val user = obj.optJSONObject("user")?.optString("username").orEmpty().ifBlank { "SoundCloud Artist" }
        val rawArt = if (obj.isNull("artwork_url")) "" else obj.optString("artwork_url").trim()
        val cover = com.example.core.ArtworkUrlUpgrader.upgradeSoundCloud(
            rawArt.takeUnless { it.equals("null", ignoreCase = true) }.orEmpty()
        )
        val durSec = (obj.optLong("duration", 0L) / 1000L).toInt().coerceAtLeast(0)
        val permalink = obj.optString("permalink_url").ifBlank { "https://soundcloud.com/tracks/$id" }

        return ResolvedTrack(
            trackId = "sc:$id",
            title = title,
            artists = listOf(user),
            album = "SoundCloud",
            trackNumber = index,
            genre = obj.optString("genre"),
            durationSec = durSec,
            platform = ProviderType.SOUNDCLOUD,
            sourceUrl = permalink,
            coverUrl = cover,
            streamUrl = "", // Resolved lazily on download via resolveTrackStream(trackId)
            streamFormat = "mp3",
            streamBitrateKbps = 128,
            streamProvider = ProviderType.SOUNDCLOUD.displayName,
            matchScore = 100,
            lyricsHintId = clientId
        )
    }

    suspend fun resolveStreamByTrackId(trackId: String): String {
        val id = trackId.removePrefix("sc:").trim()
        if (id.isBlank()) return ""
        val (raw, usedId) = executeWithFallback { cid ->
            "$apiBase/tracks/$id".toHttpUrl().newBuilder()
                .addQueryParameter("client_id", cid)
                .build()
                .toString()
        }
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return ""
        return resolveProgressiveStreamUrl(obj, usedId)
    }
}
