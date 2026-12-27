package com.example.network

import com.example.core.ErrorCategory
import com.example.core.SettingsRepository
import com.example.core.UrlUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlin.math.pow

/**
 * Single shared OkHttpClient using strict system TLS verification and dynamic per-request timeouts
 * + optional HTTPS CORS proxy rewriting read live from SettingsRepository.
 */
class HttpClientProvider(
    private val settingsRepository: SettingsRepository
) {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(8, 2, TimeUnit.MINUTES))
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .addInterceptor { chain ->
            val cfg = settingsRepository.current
            val original = chain.request()
            val timeoutChain = chain
                .withConnectTimeout(cfg.connectTimeoutSeconds, TimeUnit.SECONDS)
                .withReadTimeout(cfg.socketTimeoutSeconds, TimeUnit.SECONDS)
                .withWriteTimeout(cfg.socketTimeoutSeconds, TimeUnit.SECONDS)

            val rewrittenRequest = maybeApplyProxy(original, cfg.enableCorsProxyOnNative, cfg.corsProxyUrl)
            timeoutChain.proceed(rewrittenRequest)
        }
        .build()

    /**
     * Shares the ConnectionPool and Dispatcher with strict TLS for image loading,
     * stripping all interceptors so no provider credentials or proxy headers ever leak to image CDNs.
     */
    val imageClient: OkHttpClient = client.newBuilder()
        .apply {
            interceptors().clear()
            networkInterceptors().clear()
        }
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private fun maybeApplyProxy(request: Request, enabled: Boolean, proxyBase: String): Request {
        if (!enabled) return request
        val cleanProxy = proxyBase.trim()
        if (cleanProxy.isEmpty() || cleanProxy.contains("yourdomain.com") || !UrlUtils.isSafeHttpsUrl(cleanProxy)) {
            return request
        }
        val targetUrl = request.url.toString()
        if (targetUrl.startsWith(cleanProxy)) return request
        val proxied = (cleanProxy.trimEnd('/') + "/" + targetUrl).toHttpUrlOrNull() ?: return request
        return request.newBuilder().url(proxied).build()
    }

    suspend fun executeString(request: Request, allowRetry: Boolean = true): String {
        val maxRetries = if (allowRetry) settingsRepository.current.autoRetryCount.coerceIn(0, 4) else 0
        var attempt = 0
        var lastError: Throwable? = null

        while (attempt <= maxRetries) {
            try {
                val result = withContext(Dispatchers.IO) {
                    client.newCall(request).execute().use { response ->
                        handleResponse(response)
                    }
                }
                return result
            } catch (ce: CancellationException) {
                throw ce
            } catch (pe: ProviderException) {
                lastError = pe
                if (!pe.category.retryable || attempt >= maxRetries) throw pe
                val backoffMs = computeBackoffMs(attempt, pe.retryAfterSeconds)
                delay(backoffMs)
            } catch (e: UnknownHostException) {
                lastError = ProviderException(
                    ErrorCategory.NETWORK_OFFLINE,
                    "Unable to reach server. Check your internet connection.",
                    cause = e
                )
                if (attempt >= maxRetries) throw lastError
                delay(computeBackoffMs(attempt, null))
            } catch (e: SocketTimeoutException) {
                lastError = ProviderException(
                    ErrorCategory.NETWORK_OFFLINE,
                    "Request timed out (${settingsRepository.current.socketTimeoutSeconds}s).",
                    cause = e
                )
                if (attempt >= maxRetries) throw lastError
                delay(computeBackoffMs(attempt, null))
            } catch (e: IOException) {
                lastError = ProviderException(
                    ErrorCategory.NETWORK_OFFLINE,
                    e.message ?: "Network error during transfer.",
                    cause = e
                )
                if (attempt >= maxRetries) throw lastError
                delay(computeBackoffMs(attempt, null))
            }
            attempt++
        }
        throw lastError ?: ProviderException(ErrorCategory.UNKNOWN, "Unexpected network failure")
    }

    private fun handleResponse(response: Response): String {
        val body = response.body?.string().orEmpty()
        if (response.isSuccessful) return body

        val retryAfter = response.header("Retry-After")?.toLongOrNull()
        throw when (response.code) {
            401 -> ProviderException(ErrorCategory.MISSING_CREDENTIALS, "Authentication rejected (HTTP 401). Check your API key in Settings.")
            403 -> ProviderException(ErrorCategory.GEO_BLOCKED, "Access denied or geo-blocked (HTTP 403).")
            429 -> ProviderException(
                ErrorCategory.RATE_LIMITED,
                "Rate limited by provider (HTTP 429).",
                retryAfterSeconds = retryAfter ?: 2L
            )
            in 500..599 -> ProviderException(
                ErrorCategory.UNKNOWN,
                "Provider server error (HTTP ${response.code}).",
                retryAfterSeconds = 2L
            )
            404 -> ProviderException(ErrorCategory.INVALID_LINK, "Content not found (HTTP 404).")
            else -> ProviderException(ErrorCategory.UNKNOWN, "HTTP ${response.code}: ${response.message}")
        }
    }

    private fun computeBackoffMs(attempt: Int, retryAfterSec: Long?): Long {
        if (retryAfterSec != null && retryAfterSec > 0) {
            return (retryAfterSec * 1000L).coerceAtMost(30_000L)
        }
        return min(15_000L, (1000.0 * 2.0.pow(attempt)).toLong())
    }

    suspend fun headOk(url: String): Boolean = withContext(Dispatchers.IO) {
        if (!UrlUtils.isSafeHttpsUrl(url)) return@withContext false
        runCatching {
            val headReq = Request.Builder().url(url).head().build()
            val headOk = client.newCall(headReq).execute().use { resp ->
                resp.code == 200 || resp.code == 206
            }
            if (headOk) return@runCatching true
            val rangeReq = Request.Builder().url(url).header("Range", "bytes=0-0").get().build()
            client.newCall(rangeReq).execute().use { resp ->
                resp.code == 200 || resp.code == 206
            }
        }.getOrDefault(false)
    }

    /**
     * Lightweight HEAD probe using the interceptor-free imageClient (no auth/proxy leakage).
     */
    suspend fun headImageOk(url: String): Boolean = withContext(Dispatchers.IO) {
        if (!UrlUtils.isSafeHttpsUrl(url)) return@withContext false
        runCatching {
            val req = Request.Builder().url(url).head().build()
            imageClient.newCall(req).execute().use { resp ->
                resp.code == 200 || resp.code == 206
            }
        }.getOrDefault(false)
    }
}
