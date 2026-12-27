package com.example.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Strictly opt-in analytics dispatcher reading live server URL and app key from SettingsRepository.
 */
class AnalyticsManager(
    private val settingsRepository: SettingsRepository,
    private val httpClient: OkHttpClient,
    private val scope: CoroutineScope
) {
    fun trackEvent(eventName: String, attributes: Map<String, String> = emptyMap()) {
        val cfg = settingsRepository.current
        if (!cfg.analyticsEnabled) return
        val appKey = cfg.analyticsAppKey.trim()
        val server = cfg.analyticsServerUrl.trim().trimEnd('/')
        if (appKey.isEmpty() || !UrlUtils.isSafeHttpsUrl(server) || server.contains("yourdomain.com")) return

        val endpoint = "$server/i".toHttpUrlOrNull() ?: return
        val eventsJson = JSONArray().put(
            JSONObject().apply {
                put("key", eventName)
                put("count", 1)
                if (attributes.isNotEmpty()) {
                    put("segmentation", JSONObject(attributes))
                }
            }
        ).toString()

        val url = endpoint.newBuilder()
            .addQueryParameter("app_key", appKey)
            .addQueryParameter("events", eventsJson)
            .build()

        scope.launch(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder().url(url).get().build()
                httpClient.newCall(request).execute().use { /* fire-and-forget telemetry */ }
            }
        }
    }
}
