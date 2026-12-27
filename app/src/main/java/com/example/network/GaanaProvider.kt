package com.example.network

import com.example.core.AppDefaults
import com.example.core.ArtworkUrlUpgrader
import com.example.core.ErrorCategory
import com.example.core.ProviderType
import com.example.core.SettingsRepository
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Gaana metadata provider reading dynamic auth token from Settings, properly encoding seokey,
 * fixing case-sensitive error checks, and joining genres cleanly.
 */
class GaanaProvider(
    private val settingsRepository: SettingsRepository,
    private val httpClientProvider: HttpClientProvider
) {
    private val baseApi = "https://api.gaana.com/"

    fun isConfigured(): Boolean = AppDefaults.isConfigured(settingsRepository.current.gaanaToken)

    suspend fun resolveUrl(rawUrl: String): ResolvedCollection {
        val token = settingsRepository.current.gaanaToken.trim()
        if (!AppDefaults.isConfigured(token)) {
            throw ProviderException(
                ErrorCategory.MISSING_CREDENTIALS,
                "Configure Gaana Auth Token in Settings to query Gaana links."
            )
        }

        val clean = rawUrl.substringBefore('?').trimEnd('/')
        val seokey = clean.substringAfterLast('/').ifBlank {
            throw ProviderException(ErrorCategory.INVALID_LINK, "Invalid Gaana URL.")
        }
        val type = when {
            clean.contains("/song/") -> "songDetail"
            clean.contains("/album/") -> "albumDetail"
            clean.contains("/playlist/") -> "playlistDetail"
            else -> throw ProviderException(ErrorCategory.INVALID_LINK, "Unsupported Gaana link type.")
        }

        val url = baseApi.toHttpUrl().newBuilder()
            .addQueryParameter("type", type)
            .addQueryParameter("seokey", seokey)
            .build()

        val req = Request.Builder()
            .url(url)
            .header("deviceType", "GaanaAndroidApp")
            .header("appVersion", "V7")
            .header("token", token)
            .get()
            .build()

        val raw = httpClientProvider.executeString(req, allowRetry = true)
        val root = runCatching { JSONObject(raw) }.getOrNull()
            ?: throw ProviderException(ErrorCategory.UNKNOWN, "Malformed Gaana response.")

        if (root.optString("error").equals("error", ignoreCase = true) || root.has("error_code")) {
            throw ProviderException(
                ErrorCategory.INVALID_LINK,
                root.optString("message", "Gaana returned an error for this link.")
            )
        }

        val tracksArr = root.optJSONArray("tracks") ?: JSONArray()
        val albumObj = root.optJSONObject("album")
        val playlistObj = root.optJSONObject("playlist")
        val title = albumObj?.optString("title").orEmpty()
            .ifBlank { playlistObj?.optString("title").orEmpty() }
            .ifBlank { "Gaana Collection" }
        val cover = extractGaanaObjArtwork(albumObj)
            .ifBlank { extractGaanaObjArtwork(playlistObj) }
            .ifBlank { ArtworkUrlUpgrader.extractGaanaCustomArtwork(root) }

        val tracks = buildList {
            for (i in 0 until tracksArr.length()) {
                val t = tracksArr.optJSONObject(i) ?: continue
                val trackId = t.optString("track_id").ifBlank { continue }
                val trackTitle = t.optString("track_title").ifBlank { continue }
                val artistsArr = t.optJSONArray("artist")
                val artists = buildList {
                    if (artistsArr != null) {
                        for (j in 0 until artistsArr.length()) {
                            val n = artistsArr.optJSONObject(j)?.optString("name").orEmpty()
                            if (n.isNotBlank()) add(n)
                        }
                    }
                }.ifEmpty { listOf("Unknown Artist") }

                val genresArr = t.optJSONArray("gener")
                val genres = buildList {
                    if (genresArr != null) {
                        for (j in 0 until genresArr.length()) {
                            val g = genresArr.optJSONObject(j)?.optString("name").orEmpty()
                            if (g.isNotBlank()) add(g)
                        }
                    }
                }.joinToString(", ")

                add(
                    ResolvedTrack(
                        trackId = "gn:$trackId",
                        title = trackTitle,
                        artists = artists,
                        album = t.optString("album_title", title),
                        trackNumber = i + 1,
                        genre = genres,
                        durationSec = t.optInt("duration", 0).coerceAtLeast(0),
                        platform = ProviderType.GAANA,
                        sourceUrl = rawUrl,
                        coverUrl = extractGaanaObjArtwork(t).ifBlank { cover },
                        matchScore = 0
                    )
                )
            }
        }

        if (tracks.isEmpty()) {
            throw ProviderException(ErrorCategory.INVALID_LINK, "No playable tracks found in Gaana link.")
        }

        return ResolvedCollection(
            link = rawUrl,
            title = if (type == "songDetail") tracks.first().title else title,
            subtitle = "${tracks.size} tracks",
            platform = ProviderType.GAANA,
            coverUrl = cover.ifBlank { tracks.first().coverUrl },
            tracks = tracks,
            isPlaylist = type == "playlistDetail"
        )
    }

    private fun extractGaanaObjArtwork(obj: JSONObject?): String {
        if (obj == null) return ""
        val raw = listOf("artwork_web", "artwork_large", "artwork")
            .map { obj.optString(it).trim() }
            .firstOrNull { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
            .orEmpty()
        return ArtworkUrlUpgrader.upgradeGaana(raw)
    }
}
