package com.example.core

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.network.HttpClientProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Centralized artwork URL upgrade, validation, caching, and embedded-cover scaling utility.
 * Ensures every provider yields crisp HTTPS artwork and embedded covers stay <= 1000x1000 JPEG.
 */
object ArtworkUrlUpgrader {

    private val ytVideoIdRegex = Regex("""i\.ytimg\.com/vi/([A-Za-z0-9_-]{6,})/(?:default|mqdefault|hqdefault|sddefault|maxresdefault)\.jpg""", RegexOption.IGNORE_CASE)
    private val googleSizeSuffixRegex = Regex("""=(?:w\d+-h\d+|s\d+)[^&]*""")
    private val gaanaSizeTokenRegex = Regex("""([_/])(80x80|110x110|175x175|size_s|size_m)(_|\.|$)""", RegexOption.IGNORE_CASE)
    private val jioSaavnSizeRegex = Regex("""(?:50x50|75x75|100x100|150x150|250x250)""", RegexOption.IGNORE_CASE)

    /** In-memory cache of verified YouTube videoId -> best reachable HTTPS thumbnail URL. */
    private val ytThumbCache = ConcurrentHashMap<String, String>()

    fun clearCache() {
        ytThumbCache.clear()
    }

    /**
     * Normalizes raw provider artwork URLs: strips blank/"null" strings, upgrades http -> https,
     * and applies CDN-specific resolution upgrades without performing network calls.
     */
    fun upgrade(raw: String?): String {
        val cleaned = raw?.trim().orEmpty()
        if (cleaned.isEmpty() || cleaned.equals("null", ignoreCase = true)) return ""
        if (cleaned.startsWith("content://") || cleaned.startsWith("file://")) return cleaned

        var url = if (cleaned.startsWith("//")) "https:$cleaned"
        else cleaned.replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "https://")

        val lower = url.lowercase(Locale.ROOT)
        url = when {
            lower.contains("saavncdn.com") || lower.contains("jiosaavn.com") -> upgradeJioSaavn(url)
            lower.contains("gaana.com") || lower.contains("gaanacdn.com") -> upgradeGaana(url)
            lower.contains("sndcdn.com") || lower.contains("soundcloud.com") -> upgradeSoundCloud(url)
            lower.contains("lh3.googleusercontent.com") || lower.contains("yt3.ggpht.com") -> upgradeGoogleUserContent(url)
            lower.contains("i.ytimg.com") -> {
                val match = ytVideoIdRegex.find(url)
                val vid = match?.groupValues?.getOrNull(1)
                if (!vid.isNullOrBlank()) {
                    ytThumbCache[vid] ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
                } else url
            }
            else -> url
        }
        return url.trim()
    }

    fun upgradeGaana(url: String): String {
        var out = url.trim().replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "https://")
        if (out.isEmpty() || out.equals("null", ignoreCase = true)) return ""
        out = out.replace(gaanaSizeTokenRegex) { m ->
            val lead = m.groupValues[1]
            val token = m.groupValues[2].lowercase(Locale.ROOT)
            val trail = m.groupValues[3]
            val upgraded = if (token.startsWith("size_")) "size_l" else "480x480"
            "$lead$upgraded$trail"
        }
        if (out.endsWith("_m.jpg", ignoreCase = true)) {
            out = out.dropLast(6) + "_l.jpg"
        }
        return out
    }

    /**
     * Safely parses Gaana's `custom_artworks` field whether returned as a URL string or size-keyed JSONObject.
     */
    fun extractGaanaCustomArtwork(root: JSONObject): String {
        val rawObj = root.optJSONObject("custom_artworks")
        if (rawObj != null) {
            val preferredKeys = listOf("1000x1000", "640x640", "480x480", "500x500", "175x175", "110x110", "large", "medium")
            for (k in preferredKeys) {
                val v = rawObj.optString(k).trim()
                if (v.startsWith("http", ignoreCase = true) && !v.equals("null", ignoreCase = true)) {
                    return upgradeGaana(v)
                }
            }
            val keys = rawObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = rawObj.optString(k).trim()
                if (v.startsWith("http", ignoreCase = true) && !v.equals("null", ignoreCase = true)) {
                    return upgradeGaana(v)
                }
            }
            return ""
        }
        val str = root.optString("custom_artworks").trim()
        if (str.isEmpty() || str.equals("null", ignoreCase = true) || str.startsWith("{")) return ""
        return upgradeGaana(str)
    }

    fun upgradeJioSaavn(url: String): String {
        val out = url.trim().replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "https://")
        if (out.isEmpty() || out.equals("null", ignoreCase = true)) return ""
        return out.replace(jioSaavnSizeRegex, "500x500")
    }

    fun upgradeSoundCloud(url: String): String {
        val out = url.trim().replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "https://")
        if (out.isEmpty() || out.equals("null", ignoreCase = true)) return ""
        return out
            .replace("-large.", "-t500x500.")
            .replace("-badge.", "-t500x500.")
            .replace("-small.", "-t500x500.")
            .replace("-tiny.", "-t500x500.")
            .replace("-t300x300.", "-t500x500.")
    }

    fun upgradeGoogleUserContent(url: String): String {
        val out = url.trim().replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "https://")
        if (out.isEmpty() || out.equals("null", ignoreCase = true)) return ""
        return if (googleSizeSuffixRegex.containsMatchIn(out)) {
            out.replaceFirst(googleSizeSuffixRegex, "=w1080-h1080-l90-rj")
        } else out
    }

    /**
     * Resolves and caches the best reachable YouTube `i.ytimg.com` thumbnail using lightweight HEAD fallback:
     * `maxresdefault.jpg` -> `sddefault.jpg` -> `hqdefault.jpg`.
     * Never throws; returns `hqdefault.jpg` immediately if offline or probe fails.
     */
    suspend fun resolveBestYouTubeThumbnail(
        videoId: String,
        httpClientProvider: HttpClientProvider
    ): String = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (cleanId.isEmpty()) return@withContext ""
        ytThumbCache[cleanId]?.let { return@withContext it }

        val candidates = listOf(
            "https://i.ytimg.com/vi/$cleanId/maxresdefault.jpg",
            "https://i.ytimg.com/vi/$cleanId/sddefault.jpg",
            "https://i.ytimg.com/vi/$cleanId/hqdefault.jpg"
        )
        for (url in candidates) {
            if (url.endsWith("hqdefault.jpg")) {
                ytThumbCache[cleanId] = url
                return@withContext url
            }
            if (httpClientProvider.headImageOk(url)) {
                ytThumbCache[cleanId] = url
                return@withContext url
            }
        }
        val fallback = candidates.last()
        ytThumbCache[cleanId] = fallback
        fallback
    }

    /**
     * Downscales embedded cover art cleanly to at most [maxDim] x [maxDim] JPEG (~85% quality).
     * Returns original bytes if decoding is unavailable or bytes are already small JPEG.
     */
    fun scaleCoverArtForTagging(
        rawBytes: ByteArray,
        rawMimeType: String,
        maxDim: Int = 1000,
        jpegQuality: Int = 85
    ): Pair<ByteArray, String> {
        if (rawBytes.isEmpty()) return rawBytes to rawMimeType
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
            val w = bounds.outWidth
            val h = bounds.outHeight
            if (w <= 0 || h <= 0) return@runCatching rawBytes to rawMimeType

            if (w <= maxDim && h <= maxDim && rawMimeType.equals("image/jpeg", ignoreCase = true) && rawBytes.size <= 700_000) {
                return@runCatching rawBytes to "image/jpeg"
            }

            var sample = 1
            while ((w / sample) > maxDim * 2 || (h / sample) > maxDim * 2) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                ?: return@runCatching rawBytes to rawMimeType

            val largest = max(decoded.width, decoded.height)
            val scaled: Bitmap = if (largest > maxDim) {
                val factor = maxDim.toFloat() / largest.toFloat()
                val tw = (decoded.width * factor).roundToInt().coerceAtLeast(1)
                val th = (decoded.height * factor).roundToInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(decoded, tw, th, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else decoded

            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(50, 95), out)
            scaled.recycle()
            out.toByteArray() to "image/jpeg"
        }.getOrDefault(rawBytes to rawMimeType)
    }

    /**
     * Checks whether a URI string is loadable by Coil and Media3 (`https://`, `content://`, `file://`).
     */
    fun isRenderableArtworkUri(uri: String?): Boolean {
        if (uri.isNullOrBlank() || uri.equals("null", ignoreCase = true)) return false
        return uri.startsWith("https://", ignoreCase = true) ||
            uri.startsWith("content://", ignoreCase = true) ||
            uri.startsWith("file://", ignoreCase = true)
    }
}
