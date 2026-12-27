package com.example.network

import android.util.Base64
import com.example.core.ErrorCategory
import com.example.core.FuzzyMatcher
import com.example.core.ProviderType
import com.example.core.SettingsRepository
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * Full JioSaavn public API integration with proper URL encoding, 0..100 fuzzy matching,
 * DES/ECB/PKCS5Padding stream URL decryption, and lyrics retrieval.
 */
class JioSaavnProvider(
    private val settingsRepository: SettingsRepository,
    private val httpClientProvider: HttpClientProvider
) {
    private val baseApi = "https://www.jiosaavn.com/api.php"
    private val desKey = "38346591".toByteArray(Charsets.UTF_8)

    suspend fun searchTracks(query: String, limit: Int = 10): List<ResolvedTrack> {
        val url = baseApi.toHttpUrl().newBuilder()
            .addQueryParameter("__call", "search.getResults")
            .addQueryParameter("_format", "json")
            .addQueryParameter("_marker", "0")
            .addQueryParameter("api_version", "4")
            .addQueryParameter("ctx", "web6dot0")
            .addQueryParameter("n", limit.coerceIn(1, 25).toString())
            .addQueryParameter("p", "1")
            .addQueryParameter("q", query)
            .build()

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Android) SoundVault/1.0")
            .get()
            .build()

        val raw = httpClientProvider.executeString(request, allowRetry = true)
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
        val results = root.optJSONArray("results") ?: return emptyList()

        return buildList {
            for (i in 0 until results.length()) {
                val item = results.optJSONObject(i) ?: continue
                parseSongObject(item, index = i + 1)?.let { add(it) }
            }
        }
    }

    suspend fun findBestCandidates(
        title: String,
        artists: List<String>,
        durationSec: Int,
        limit: Int = 6
    ): List<TrackCandidate> {
        val primaryArtist = artists.firstOrNull().orEmpty()
        val query = "$title $primaryArtist".trim()
        val found = runCatching { searchTracks(query, limit = limit) }.getOrDefault(emptyList())

        return found
            .filter { it.streamUrl.isNotBlank() }
            .map { track ->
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
                    provider = ProviderType.JIOSAAVN.displayName,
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
            }
            .sortedByDescending { it.matchScore }
    }

    suspend fun resolveUrl(rawUrl: String): ResolvedCollection {
        val clean = rawUrl.substringBefore('?').trimEnd('/')
        val token = clean.substringAfterLast('/').ifBlank {
            throw ProviderException(ErrorCategory.INVALID_LINK, "Invalid JioSaavn URL.")
        }

        val type = when {
            clean.contains("/song/") -> "song"
            clean.contains("/album/") -> "album"
            clean.contains("/featured/") || clean.contains("/playlist/") -> "playlist"
            else -> throw ProviderException(ErrorCategory.INVALID_LINK, "Unsupported JioSaavn link type.")
        }

        val url = baseApi.toHttpUrl().newBuilder()
            .addQueryParameter("__call", "webapi.get")
            .addQueryParameter("token", token)
            .addQueryParameter("type", type)
            .addQueryParameter("includeMetaTags", "0")
            .addQueryParameter("ctx", "web6dot0")
            .addQueryParameter("api_version", "4")
            .addQueryParameter("_format", "json")
            .addQueryParameter("_marker", "0")
            .build()

        val raw = httpClientProvider.executeString(
            Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Android) SoundVault/1.0").get().build()
        )
        val root = runCatching { JSONObject(raw) }.getOrNull()
            ?: throw ProviderException(ErrorCategory.UNKNOWN, "Malformed JioSaavn response.")

        return when (type) {
            "song" -> {
                val arr = root.optJSONArray("songs")
                val songObj = arr?.optJSONObject(0) ?: root
                val track = parseSongObject(songObj, 1)
                    ?: throw ProviderException(ErrorCategory.INVALID_LINK, "Could not parse JioSaavn track.")
                ResolvedCollection(
                    link = rawUrl,
                    title = track.title,
                    subtitle = track.artists.joinToString(", "),
                    platform = ProviderType.JIOSAAVN,
                    coverUrl = track.coverUrl,
                    tracks = listOf(track)
                )
            }
            else -> {
                val title = decodeHtml(root.optString("title").ifBlank { root.optString("name", "JioSaavn Collection") })
                val cover = upscaleImage(root.optString("image"))
                val listArr = root.optJSONArray("list") ?: JSONArray()
                val tracks = buildList {
                    for (i in 0 until listArr.length()) {
                        val obj = listArr.optJSONObject(i) ?: continue
                        parseSongObject(obj, i + 1, fallbackAlbum = title)?.let { add(it) }
                    }
                }
                ResolvedCollection(
                    link = rawUrl,
                    title = title,
                    subtitle = "${tracks.size} tracks",
                    platform = ProviderType.JIOSAAVN,
                    coverUrl = cover,
                    tracks = tracks,
                    isPlaylist = type == "playlist"
                )
            }
        }
    }

    suspend fun fetchLyrics(songId: String): String {
        val cleanId = songId.removePrefix("js:").trim()
        if (cleanId.isBlank()) return ""
        val url = baseApi.toHttpUrl().newBuilder()
            .addQueryParameter("__call", "lyrics.getLyrics")
            .addQueryParameter("lyrics_id", cleanId)
            .addQueryParameter("ctx", "web6dot0")
            .addQueryParameter("api_version", "4")
            .addQueryParameter("_format", "json")
            .addQueryParameter("_marker", "0")
            .build()
        return runCatching {
            val raw = httpClientProvider.executeString(Request.Builder().url(url).get().build(), allowRetry = false)
            val json = JSONObject(raw)
            json.optString("lyrics")
                .replace("<br>", "\n")
                .replace("<br/>", "\n")
                .replace("<br />", "\n")
                .trim()
        }.getOrDefault("")
    }

    private fun parseSongObject(
        obj: JSONObject,
        index: Int,
        fallbackAlbum: String = ""
    ): ResolvedTrack? {
        val id = obj.optString("id")
        val title = decodeHtml(obj.optString("title").ifBlank { obj.optString("song") })
        if (id.isBlank() || title.isBlank()) return null

        val moreInfo = obj.optJSONObject("more_info")
        val encryptedUrl = moreInfo?.optString("encrypted_media_url").orEmpty()
            .ifBlank { obj.optString("encrypted_media_url") }
        val preferredBitrate = settingsRepository.current.preferredBitrateKbps
        val (decryptedUrl, actualBitrate) = decryptAndSelectQuality(encryptedUrl, preferredBitrate)

        val artistText = buildArtistString(moreInfo, obj)
        val artists = artistText.split(',').map { it.trim() }.filter { it.isNotBlank() }.ifEmpty { listOf("Unknown Artist") }
        val album = decodeHtml(moreInfo?.optString("album").orEmpty().ifBlank { obj.optString("album", fallbackAlbum) }).ifBlank { "Singles" }
        val durationSec = (moreInfo?.optString("duration")?.toIntOrNull()
            ?: obj.optString("duration").toIntOrNull()
            ?: 0).coerceAtLeast(0)
        val year = obj.optString("year")
        val cover = upscaleImage(obj.optString("image"))
        val perma = obj.optString("perma_url").ifBlank { "https://www.jiosaavn.com/song/$id" }

        return ResolvedTrack(
            trackId = "js:$id",
            title = title,
            artists = artists,
            album = album,
            trackNumber = index,
            year = year,
            genre = obj.optString("language").replaceFirstChar { it.uppercase() },
            durationSec = durationSec,
            platform = ProviderType.JIOSAAVN,
            sourceUrl = perma,
            coverUrl = cover,
            streamUrl = decryptedUrl,
            streamFormat = "m4a",
            streamBitrateKbps = actualBitrate,
            streamProvider = ProviderType.JIOSAAVN.displayName,
            matchScore = 100,
            lyricsHintId = id
        )
    }

    private fun buildArtistString(moreInfo: JSONObject?, obj: JSONObject): String {
        val artistMap = moreInfo?.optJSONObject("artistMap")
        val primary = artistMap?.optJSONArray("primary_artists")
        if (primary != null && primary.length() > 0) {
            val names = buildList {
                for (i in 0 until primary.length()) {
                    val n = primary.optJSONObject(i)?.optString("name").orEmpty()
                    if (n.isNotBlank()) add(decodeHtml(n))
                }
            }
            if (names.isNotEmpty()) return names.joinToString(", ")
        }
        return decodeHtml(
            obj.optString("subtitle")
                .substringBefore(" - ")
                .ifBlank { obj.optString("primary_artists") }
        )
    }

    /**
     * Decrypts JioSaavn DES-ECB encrypted media URLs and selects the highest stream <= preferred bitrate.
     */
    internal fun decryptAndSelectQuality(encryptedBase64: String, preferredBitrate: Int): Pair<String, Int> {
        if (encryptedBase64.isBlank()) return "" to 0
        val baseUrl = runCatching {
            val cipherBytes = Base64.decode(encryptedBase64, Base64.DEFAULT)
            val keySpec = SecretKeySpec(desKey, "DES")
            val cipher = Cipher.getInstance("DES/ECB/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, keySpec)
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8).trim()
        }.getOrNull() ?: return "" to 0

        if (!baseUrl.startsWith("http")) return "" to 0
        val httpsBase = baseUrl.replaceFirst("http://", "https://")
        val targetSuffix = when {
            preferredBitrate >= 320 -> "_320.mp4" to 320
            preferredBitrate >= 192 -> "_160.mp4" to 160
            else -> "_96.mp4" to 96
        }
        val upgraded = httpsBase
            .replace("_96.mp4", targetSuffix.first)
            .replace("_160.mp4", targetSuffix.first)
            .replace("_320.mp4", targetSuffix.first)
        return upgraded to targetSuffix.second
    }

    private fun upscaleImage(url: String): String =
        url.replace("150x150", "500x500").replace("50x50", "500x500").replaceFirst("http://", "https://")

    private fun decodeHtml(raw: String): String =
        raw.replace("&quot;", "\"")
            .replace("&#039;", "'")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .trim()
}
