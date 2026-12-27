package com.example.network

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject

/**
 * Fetches synced (.lrc) lyrics from LRCLIB with optional fallback to JioSaavn plain lyrics.
 */
class LyricsProvider(
    private val httpClientProvider: HttpClientProvider,
    private val jioSaavnProvider: JioSaavnProvider
) {
    suspend fun fetchLyrics(
        title: String,
        artist: String,
        album: String,
        durationSec: Int,
        jioSaavnHintId: String = ""
    ): String {
        val synced = runCatching {
            val url = "https://lrclib.net/api/get".toHttpUrl().newBuilder()
                .addQueryParameter("track_name", title)
                .addQueryParameter("artist_name", artist)
                .apply {
                    if (album.isNotBlank()) addQueryParameter("album_name", album)
                    if (durationSec > 0) addQueryParameter("duration", durationSec.toString())
                }
                .build()
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "SoundVault/1.0 (Android)")
                .get()
                .build()
            val raw = httpClientProvider.executeString(req, allowRetry = false)
            val obj = JSONObject(raw)
            obj.optString("syncedLyrics")
                .takeIf { it.isNotBlank() && it != "null" }
                ?: obj.optString("plainLyrics").takeIf { it.isNotBlank() && it != "null" }.orEmpty()
        }.getOrDefault("")

        if (synced.isNotBlank()) return synced

        if (jioSaavnHintId.isNotBlank()) {
            return runCatching { jioSaavnProvider.fetchLyrics(jioSaavnHintId) }.getOrDefault("")
        }
        return ""
    }
}
