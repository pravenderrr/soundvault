package com.example.network

import com.example.core.ErrorCategory
import com.example.core.ProviderType
import com.example.core.UrlUtils
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Coordinates URL resolution, multi-provider keyword search, and automatic stream matching
 * (Spotify/Gaana metadata -> JioSaavn decrypted stream + YouTube Music candidates).
 */
class ProviderCoordinator(
    val spotifyProvider: SpotifyProvider,
    val jioSaavnProvider: JioSaavnProvider,
    val youTubeMusicProvider: YouTubeMusicProvider,
    val soundCloudProvider: SoundCloudProvider,
    val gaanaProvider: GaanaProvider,
    val lyricsProvider: LyricsProvider,
    private val httpClientProvider: HttpClientProvider? = null,
    private val moshi: Moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
) {
    private val matchSemaphore = Semaphore(3)
    private val candidateListAdapter = moshi.adapter<List<TrackCandidate>>(
        Types.newParameterizedType(List::class.java, TrackCandidate::class.java)
    )

    fun encodeCandidates(candidates: List<TrackCandidate>): String =
        runCatching { candidateListAdapter.toJson(candidates) }.getOrDefault("[]")

    fun decodeCandidates(json: String): List<TrackCandidate> =
        if (json.isBlank()) emptyList()
        else runCatching { candidateListAdapter.fromJson(json).orEmpty() }.getOrDefault(emptyList())

    suspend fun resolveInput(rawInput: String, filter: ProviderType? = null): SearchResponse {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) {
            throw ProviderException(ErrorCategory.INVALID_LINK, "Enter a search term or paste a link.")
        }

        if (UrlUtils.isLikelyUrl(trimmed)) {
            if (!UrlUtils.isSafeHttpsUrl(trimmed)) {
                val upgraded = trimmed.replaceFirst("http://", "https://")
                if (!UrlUtils.isSafeHttpsUrl(upgraded)) {
                    throw ProviderException(ErrorCategory.INVALID_LINK, "Only valid HTTPS links are supported.")
                }
                return resolveUrl(upgraded)
            }
            return resolveUrl(trimmed)
        }

        val tracks = searchKeyword(trimmed, filter)
        return SearchResponse.Tracks(query = trimmed, items = tracks)
    }

    suspend fun resolveUrl(url: String): SearchResponse.Collection {
        val provider = UrlUtils.detectProviderFromUrl(url)
            ?: throw ProviderException(
                ErrorCategory.INVALID_LINK,
                "Supported links: Spotify, YouTube Music, JioSaavn, SoundCloud, Gaana."
            )

        val rawCollection = when (provider) {
            ProviderType.SPOTIFY -> spotifyProvider.resolveUrl(url)
            ProviderType.JIOSAAVN -> jioSaavnProvider.resolveUrl(url)
            ProviderType.YOUTUBE_MUSIC -> youTubeMusicProvider.resolveUrl(url)
            ProviderType.SOUNDCLOUD -> soundCloudProvider.resolveUrl(url)
            ProviderType.GAANA -> gaanaProvider.resolveUrl(url)
            ProviderType.LOCAL -> throw ProviderException(ErrorCategory.INVALID_LINK, "Local files cannot be resolved by URL.")
        }

        // Automatically attach fuzzy-matched JioSaavn + YouTube Music candidates for metadata-only tracks
        val enrichedTracks = if (provider == ProviderType.SPOTIFY || provider == ProviderType.GAANA) {
            coroutineScope {
                rawCollection.tracks.mapIndexed { idx, track ->
                    async {
                        if (idx < 12) {
                            matchSemaphore.withPermit { enrichWithStreamMatches(track) }
                        } else {
                            track
                        }
                    }
                }.awaitAll()
            }
        } else {
            rawCollection.tracks
        }

        return SearchResponse.Collection(rawCollection.copy(tracks = enrichedTracks))
    }

    suspend fun searchKeyword(query: String, filter: ProviderType? = null): List<ResolvedTrack> = coroutineScope {
        val results = mutableListOf<ResolvedTrack>()
        var lastError: ProviderException? = null

        val jobs = when (filter) {
            ProviderType.SPOTIFY -> listOf(async { runSearch("sp") { spotifyProvider.searchTracks(query) } })
            ProviderType.JIOSAAVN -> listOf(async { runSearch("js") { jioSaavnProvider.searchTracks(query) } })
            ProviderType.YOUTUBE_MUSIC -> listOf(async { runSearch("yt") { youTubeMusicProvider.searchTracks(query) } })
            ProviderType.SOUNDCLOUD -> listOf(async { runSearch("sc") { soundCloudProvider.searchTracks(query) } })
            else -> buildList {
                add(async { runSearch("js") { jioSaavnProvider.searchTracks(query, limit = 8) } })
                add(async { runSearch("yt") { youTubeMusicProvider.searchTracks(query, limit = 6) } })
                if (spotifyProvider.isConfigured()) {
                    add(async { runSearch("sp") { spotifyProvider.searchTracks(query, limit = 6) } })
                }
                if (soundCloudProvider.isConfigured()) {
                    add(async { runSearch("sc") { soundCloudProvider.searchTracks(query, limit = 6) } })
                }
            }
        }

        jobs.awaitAll().forEach { (tracks, err) ->
            if (err != null) lastError = err
            results.addAll(tracks)
        }

        lastError?.let { if (results.isEmpty()) throw it }

        // Deduplicate by stable trackId and keep Spotify/metadata items ready for candidate enrichment
        results.distinctBy { it.trackId }.map { track ->
            if (track.platform == ProviderType.SPOTIFY && track.candidates.isEmpty()) {
                track.copy(matchScore = 0)
            } else track
        }
    }

    private suspend fun runSearch(
        tag: String,
        block: suspend () -> List<ResolvedTrack>
    ): Pair<List<ResolvedTrack>, ProviderException?> = try {
        block() to null
    } catch (ce: CancellationException) {
        throw ce
    } catch (pe: ProviderException) {
        emptyList<ResolvedTrack>() to pe
    } catch (e: Exception) {
        emptyList<ResolvedTrack>() to ProviderException(ErrorCategory.UNKNOWN, "[$tag] ${e.message ?: "Search failed"}", cause = e)
    }

    /**
     * Finds ranked stream candidates from JioSaavn (DES decrypted) and YouTube Music,
     * keeping the best fuzzy match selected by default while exposing alternates for swapping.
     */
    suspend fun enrichWithStreamMatches(track: ResolvedTrack): ResolvedTrack = coroutineScope {
        val jioJob = async {
            runCatching {
                jioSaavnProvider.findBestCandidates(track.title, track.artists, track.durationSec, limit = 5)
            }.getOrDefault(emptyList())
        }
        val ytJob = async {
            runCatching {
                youTubeMusicProvider.findBestCandidates(track.title, track.artists, track.durationSec, limit = 4)
            }.getOrDefault(emptyList())
        }

        val candidates = (jioJob.await() + ytJob.await())
            .sortedWith(compareByDescending<TrackCandidate> { it.matchScore }.thenByDescending { it.streamUrl.isNotBlank() })

        val best = candidates.firstOrNull() ?: return@coroutineScope track
        track.copy(
            streamUrl = best.streamUrl,
            streamFormat = best.format,
            streamBitrateKbps = best.bitrateKbps,
            streamProvider = best.provider,
            matchScore = best.matchScore,
            candidates = candidates,
            lyricsHintId = if (best.provider == ProviderType.JIOSAAVN.displayName) best.id else track.lyricsHintId
        )
    }

    /**
     * Ensures a playable/downloadable HTTPS stream URL is ready right before transfer.
     */
    suspend fun resolveStreamForDownload(
        trackId: String,
        title: String,
        artists: List<String>,
        durationSec: Int,
        currentStreamUrl: String,
        currentProvider: String,
        currentFormat: String,
        currentBitrate: Int,
        candidatesJson: String
    ): StreamResolution {
        val probe: suspend (String) -> Boolean = { url ->
            url.startsWith("https://") && (httpClientProvider?.headOk(url) ?: true)
        }

        if (probe(currentStreamUrl)) {
            return StreamResolution(currentStreamUrl, currentFormat.ifBlank { "m4a" }, currentBitrate, currentProvider)
        }

        // SoundCloud lazy progressive stream resolution
        if (trackId.startsWith("sc:")) {
            val scUrl = soundCloudProvider.resolveStreamByTrackId(trackId)
            if (probe(scUrl)) {
                return StreamResolution(scUrl, "mp3", 128, ProviderType.SOUNDCLOUD.displayName)
            }
        }

        // YouTube Music lazy Piped stream resolution
        if (trackId.startsWith("yt:")) {
            val resolved = youTubeMusicProvider.resolveAudioStream(trackId)
            if (resolved != null && probe(resolved.first)) {
                return StreamResolution(resolved.first, resolved.second.first, resolved.second.second, ProviderType.YOUTUBE_MUSIC.displayName)
            }
        }

        // Try existing ranked candidates in order, skipping dead or expired URLs
        val existing = decodeCandidates(candidatesJson)
        for (cand in existing) {
            if (cand.streamUrl != currentStreamUrl && probe(cand.streamUrl)) {
                return StreamResolution(cand.streamUrl, cand.format, cand.bitrateKbps, cand.provider, cand.matchScore, existing)
            }
            if (cand.id.startsWith("yt:")) {
                val ytStream = youTubeMusicProvider.resolveAudioStream(cand.id)
                if (ytStream != null && probe(ytStream.first)) {
                    return StreamResolution(ytStream.first, ytStream.second.first, ytStream.second.second, cand.provider, cand.matchScore, existing)
                }
            }
        }

        // Fresh match against JioSaavn (decrypted) and YouTube Music with HEAD validation
        val jioCandidates = jioSaavnProvider.findBestCandidates(title, artists, durationSec, limit = 5)
        for (jio in jioCandidates.filter { it.matchScore >= 55 }) {
            if (probe(jio.streamUrl)) {
                return StreamResolution(jio.streamUrl, jio.format, jio.bitrateKbps, jio.provider, jio.matchScore, jioCandidates)
            }
        }

        val ytCandidates = youTubeMusicProvider.findBestCandidates(title, artists, durationSec, limit = 3)
        for (yt in ytCandidates) {
            val ytStream = youTubeMusicProvider.resolveAudioStream(yt.id)
            if (ytStream != null && probe(ytStream.first)) {
                return StreamResolution(ytStream.first, ytStream.second.first, ytStream.second.second, yt.provider, yt.matchScore, jioCandidates + ytCandidates)
            }
        }

        throw ProviderException(
            ErrorCategory.STREAM_UNAVAILABLE,
            "No reachable HTTPS stream match found for \"$title\". Try swapping the source or checking network."
        )
    }

    data class StreamResolution(
        val streamUrl: String,
        val format: String,
        val bitrateKbps: Int,
        val provider: String,
        val matchScore: Int = 100,
        val candidates: List<TrackCandidate> = emptyList()
    )
}
