package com.example.network

import android.util.Base64
import com.example.core.AppDefaults
import com.example.core.ErrorCategory
import com.example.core.SettingsRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONObject

/**
 * Dynamic Spotify client-credentials token store. Never caches credentials via `by lazy`.
 */
class SpotifyAuth(
    private val settingsRepository: SettingsRepository,
    private val httpClientProvider: HttpClientProvider
) {
    private val tokenMutex = Mutex()
    private var cachedToken: String? = null
    private var cachedClientId: String = ""
    private var expiresAtMillis: Long = 0L

    fun hasConfiguredCredentials(): Boolean {
        val cfg = settingsRepository.current
        return AppDefaults.isConfigured(cfg.spotifyClientId) &&
            AppDefaults.isConfigured(cfg.spotifyClientSecret)
    }

    suspend fun getAccessToken(forceRefresh: Boolean = false): String = tokenMutex.withLock {
        val cfg = settingsRepository.current
        val clientId = cfg.spotifyClientId.trim()
        val clientSecret = cfg.spotifyClientSecret.trim()

        if (!AppDefaults.isConfigured(clientId) || !AppDefaults.isConfigured(clientSecret)) {
            throw ProviderException(
                ErrorCategory.MISSING_CREDENTIALS,
                "Configure Spotify Client ID and Secret in Settings to query Spotify."
            )
        }

        val now = System.currentTimeMillis()
        val safetyBufferMs = 60_000L
        val credentialsChanged = clientId != cachedClientId
        val validCache = !forceRefresh && !credentialsChanged &&
            !cachedToken.isNullOrBlank() &&
            now < (expiresAtMillis - safetyBufferMs)

        if (validCache) return@withLock cachedToken.orEmpty()

        val basic = Base64.encodeToString(
            "$clientId:$clientSecret".toByteArray(Charsets.UTF_8),
            Base64.NO_WRAP
        )
        val request = Request.Builder()
            .url("https://accounts.spotify.com/api/token")
            .header("Authorization", "Basic $basic")
            .post(FormBody.Builder().add("grant_type", "client_credentials").build())
            .build()

        val body = httpClientProvider.executeString(request, allowRetry = true)
        val json = runCatching { JSONObject(body) }.getOrNull()
            ?: throw ProviderException(ErrorCategory.UNKNOWN, "Malformed Spotify auth response.")
        val token = json.optString("access_token").orEmpty()
        val expiresInSec = json.optLong("expires_in", 3600L)

        if (token.isBlank()) {
            throw ProviderException(
                ErrorCategory.MISSING_CREDENTIALS,
                "Spotify auth failed: access_token missing."
            )
        }

        cachedToken = token
        cachedClientId = clientId
        expiresAtMillis = now + (expiresInSec * 1000L)
        token
    }

    suspend fun invalidate() = tokenMutex.withLock {
        cachedToken = null
        expiresAtMillis = 0L
    }
}
