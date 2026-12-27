package com.example.network

import com.example.core.ErrorCategory
import com.example.core.ProviderType
import com.squareup.moshi.JsonClass

class ProviderException(
    val category: ErrorCategory,
    override val message: String,
    val retryAfterSeconds: Long? = null,
    cause: Throwable? = null
) : Exception(message, cause)

@JsonClass(generateAdapter = true)
data class TrackCandidate(
    val id: String,
    val provider: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationSec: Int,
    val coverUrl: String,
    val streamUrl: String,
    val sourceUrl: String,
    val format: String, // "m4a", "mp3", "opus"
    val bitrateKbps: Int,
    val matchScore: Int
)

@JsonClass(generateAdapter = true)
data class ChapterItem(
    val title: String,
    val startMs: Long,
    val description: String = ""
)

data class ResolvedTrack(
    val trackId: String,
    val title: String,
    val artists: List<String>,
    val album: String,
    val trackNumber: Int = 1,
    val year: String = "",
    val genre: String = "",
    val durationSec: Int = 0,
    val platform: ProviderType,
    val sourceUrl: String,
    val coverUrl: String = "",
    val streamUrl: String = "",
    val streamFormat: String = "m4a",
    val streamBitrateKbps: Int = 128,
    val streamProvider: String = "",
    val matchScore: Int = 100,
    val candidates: List<TrackCandidate> = emptyList(),
    val isDuplicate: Boolean = false,
    val isPodcastEpisode: Boolean = false,
    val chapters: List<ChapterItem> = emptyList(),
    val lyricsHintId: String = ""
)

data class ResolvedCollection(
    val link: String,
    val title: String,
    val subtitle: String,
    val platform: ProviderType,
    val coverUrl: String,
    val tracks: List<ResolvedTrack>,
    val isPlaylist: Boolean = false,
    val isPodcast: Boolean = false
)

sealed interface SearchResponse {
    data class Tracks(val query: String, val items: List<ResolvedTrack>) : SearchResponse
    data class Collection(val collection: ResolvedCollection) : SearchResponse
}
