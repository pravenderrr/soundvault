package com.example.download

import android.content.Context
import com.example.core.ArtworkUrlUpgrader
import com.example.core.DuplicatePolicy
import com.example.core.ErrorCategory
import com.example.core.SettingsRepository
import com.example.core.UrlUtils
import com.example.data.db.LocalAudioItemEntity
import com.example.data.db.MusicRepository
import com.example.data.db.QueueStatus
import com.example.data.db.QueueTrackEntity
import com.example.network.HttpClientProvider
import com.example.network.ProviderCoordinator
import com.example.network.ProviderException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * Streams audio directly to disk in 64 KB chunks using an active `.part` temp file,
 * embeds high-res scaled artwork + metadata + synced lyrics via JAudioTagger, writes into
 * organized SAF folders, and cleans up temp files in `finally`.
 */
class StreamingDownloader(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val httpClientProvider: HttpClientProvider,
    private val providerCoordinator: ProviderCoordinator,
    private val safStorageHelper: SafStorageHelper,
    private val repository: MusicRepository
) {
    private val chunkSize = 64 * 1024 // 64 KB
    private val throttleMs = 200L

    suspend fun downloadAndStore(
        track: QueueTrackEntity,
        onProgress: suspend (status: String, progress: Float, speedBytesPerSec: Long) -> Unit
    ): QueueTrackEntity = withContext(Dispatchers.IO) {
        val cfg = settingsRepository.current
        val artists = track.artistsCsv.split(',').map { it.trim() }.filter { it.isNotBlank() }
        val primaryArtist = artists.firstOrNull().orEmpty().ifBlank { "Unknown Artist" }

        // Pre-check DuplicatePolicy.SKIP before hitting the network
        if (cfg.duplicatePolicy == DuplicatePolicy.SKIP &&
            repository.isDuplicateInDb(track.trackId, track.title, track.artistsCsv.ifBlank { primaryArtist })
        ) {
            onProgress(QueueStatus.SKIPPED, 1f, 0L)
            return@withContext track.copy(
                status = QueueStatus.SKIPPED,
                progress = 1f,
                speedBytesPerSec = 0L,
                errorCategory = "",
                errorMessage = "",
                updatedAt = System.currentTimeMillis()
            )
        }

        onProgress(QueueStatus.RESOLVING, 0.02f, 0L)
        val resolved = providerCoordinator.resolveStreamForDownload(
            trackId = track.trackId,
            title = track.title,
            artists = artists,
            durationSec = track.durationSec,
            currentStreamUrl = track.streamUrl,
            currentProvider = track.streamProvider,
            currentFormat = track.streamFormat,
            currentBitrate = track.streamBitrateKbps,
            candidatesJson = track.candidatesJson
        )

        if (!UrlUtils.isSafeHttpsUrl(resolved.streamUrl)) {
            throw ProviderException(ErrorCategory.STREAM_UNAVAILABLE, "Resolved stream URL is not a valid HTTPS link.")
        }

        val extension = resolved.format.lowercase().trimStart('.').ifBlank { "m4a" }
        val isAlbumTrack = track.playlistName.isBlank() &&
            !track.isPodcastEpisode &&
            track.album.isNotBlank() &&
            !track.album.equals("Single", ignoreCase = true) &&
            !track.album.equals(track.title, ignoreCase = true)

        val (dirSegments, baseName) = UrlUtils.resolveOrganizedPath(
            mode = cfg.fileOrganizationMode,
            customTemplate = cfg.fileNamingTemplate,
            playlistName = track.playlistName,
            isAlbumTrack = isAlbumTrack,
            artist = primaryArtist,
            album = track.album,
            title = track.title,
            trackNumber = track.trackNumber,
            year = track.year
        )

        val tempDir = File(context.cacheDir, "dl_tmp").apply { if (!exists()) mkdirs() }
        val safeId = UrlUtils.sanitizeSegment(track.trackId, "track")
        val partFile = File(tempDir, "$safeId.$extension.part")
        val tempFile = File(tempDir, "$safeId.$extension")

        try {
            // 1. Stream 64 KB chunks to active `.part` file (protected from cache cleaner)
            onProgress(QueueStatus.DOWNLOADING, 0.05f, 0L)
            val request = Request.Builder()
                .url(resolved.streamUrl)
                .header("User-Agent", "Mozilla/5.0 (Android) SoundVault/1.0")
                .get()
                .build()

            httpClientProvider.client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val cat = when (response.code) {
                        403 -> ErrorCategory.GEO_BLOCKED
                        429 -> ErrorCategory.RATE_LIMITED
                        404 -> ErrorCategory.STREAM_UNAVAILABLE
                        else -> ErrorCategory.NETWORK_OFFLINE
                    }
                    throw ProviderException(
                        cat,
                        "Stream download failed (HTTP ${response.code}).",
                        retryAfterSeconds = response.header("Retry-After")?.toLongOrNull()
                    )
                }

                val body = response.body ?: throw ProviderException(ErrorCategory.STREAM_UNAVAILABLE, "Empty stream body.")
                val totalBytes = body.contentLength()
                val buffer = ByteArray(chunkSize)
                var downloaded = 0L
                var lastEmitTime = System.currentTimeMillis()
                var bytesSinceEmit = 0L

                body.byteStream().use { input ->
                    FileOutputStream(partFile).use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            bytesSinceEmit += read

                            val now = System.currentTimeMillis()
                            val elapsed = now - lastEmitTime
                            if (elapsed >= throttleMs) {
                                val speed = if (elapsed > 0) (bytesSinceEmit * 1000L) / elapsed else 0L
                                val ratio = if (totalBytes > 0L) {
                                    (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0.05f, 0.90f)
                                } else {
                                    0.45f
                                }
                                onProgress(QueueStatus.DOWNLOADING, ratio, speed)
                                lastEmitTime = now
                                bytesSinceEmit = 0L
                            }
                        }
                        output.flush()
                    }
                }
            }

            if (!partFile.exists() || partFile.length() == 0L) {
                throw ProviderException(ErrorCategory.STREAM_UNAVAILABLE, "Downloaded file was empty.")
            }

            // Promote completed `.part` file to final extension before JAudioTagger reads/writes
            if (tempFile.exists()) tempFile.delete()
            if (!partFile.renameTo(tempFile)) {
                partFile.copyTo(tempFile, overwrite = true)
                partFile.delete()
            }

            // 2. Fetch high-res cover art via interceptor-free imageClient + scale to max 1000x1000 JPEG
            onProgress(QueueStatus.TAGGING, 0.92f, 0L)
            val upgradedCoverUrl = ArtworkUrlUpgrader.upgrade(track.coverUrl)
            val rawCover = if (UrlUtils.isSafeHttpsUrl(upgradedCoverUrl)) {
                downloadBytesLimited(upgradedCoverUrl, maxBytes = 4 * 1024 * 1024)
            } else null
            val coverArt = rawCover?.let { (bytes, mime) ->
                ArtworkUrlUpgrader.scaleCoverArtForTagging(bytes, rawMimeType = mime, maxDim = 1000, jpegQuality = 85)
            }

            val lyrics = if (cfg.autoFetchLyrics) {
                track.lyricsLrc.ifBlank {
                    runCatching {
                        providerCoordinator.lyricsProvider.fetchLyrics(
                            title = track.title,
                            artist = primaryArtist,
                            album = track.album,
                            durationSec = track.durationSec,
                            jioSaavnHintId = if (track.trackId.startsWith("js:")) track.trackId else ""
                        )
                    }.getOrDefault("")
                }
            } else ""

            AudioTagger.embedTags(
                targetFile = tempFile,
                tags = AudioTagger.TrackTags(
                    title = track.title,
                    artist = track.artistsCsv.ifBlank { primaryArtist },
                    album = track.album,
                    trackNumber = track.trackNumber,
                    year = track.year,
                    genre = track.genre,
                    lyrics = lyrics,
                    coverArtBytes = coverArt?.first,
                    coverMimeType = coverArt?.second ?: "image/jpeg"
                )
            )

            // 3. Write to organized SAF folder (or app-specific Music/SoundVault)
            val mime = SafStorageHelper.mimeForFormat(extension)
            val writeResult = safStorageHelper.writeAudioFile(
                treeUriString = cfg.downloadTreeUri,
                dirSegments = dirSegments,
                baseFileName = baseName,
                extension = extension,
                mimeType = mime,
                sourceFile = tempFile,
                duplicatePolicy = cfg.duplicatePolicy
            )

            // 4. Optional .lrc sidecar & .m3u8 playlist export
            val lyricsUri = if (cfg.autoFetchLyrics && lyrics.isNotBlank() && !writeResult.skipped) {
                runCatching {
                    safStorageHelper.writeSidecarText(
                        treeUriString = cfg.downloadTreeUri,
                        dirSegments = dirSegments,
                        fileName = "$baseName.lrc",
                        content = lyrics,
                        mimeType = "text/plain"
                    )
                }.getOrDefault("")
            } else ""

            if (cfg.autoExportM3u8 && track.playlistName.isNotBlank()) {
                runCatching {
                    safStorageHelper.appendM3u8Entry(
                        treeUriString = cfg.downloadTreeUri,
                        playlistName = track.playlistName,
                        trackTitle = "$primaryArtist - ${track.title}",
                        durationSec = track.durationSec,
                        relativePath = writeResult.displayPath
                    )
                }
            }

            // 5. Index into local audio library and record target folder URI for both track & playlist History
            val recordedFolderUri = writeResult.folderUri.ifBlank { cfg.downloadTreeUri }
            if (recordedFolderUri.isNotBlank()) {
                repository.updateHistoryFolderUriForItemOrPlaylist(
                    link = track.sourceUrl,
                    title = track.playlistName.ifBlank { track.title },
                    platform = track.platform,
                    folderUri = recordedFolderUri
                )
            }
            repository.addLocalAudio(
                LocalAudioItemEntity(
                    trackId = track.trackId,
                    title = track.title,
                    artist = track.artistsCsv.ifBlank { primaryArtist },
                    album = track.album,
                    durationMs = track.durationSec * 1000L,
                    contentUri = writeResult.contentUri,
                    artworkUri = upgradedCoverUrl.ifBlank { track.coverUrl },
                    format = extension.uppercase(),
                    bitrateKbps = resolved.bitrateKbps,
                    lyricsLrc = lyrics,
                    chaptersJson = track.chaptersJson,
                    lyricsUri = lyricsUri,
                    folderUri = recordedFolderUri,
                    playlistName = track.playlistName,
                    isAlbumTrack = isAlbumTrack
                )
            )

            val finalStatus = if (writeResult.skipped) QueueStatus.SKIPPED else QueueStatus.COMPLETED
            val updated = track.copy(
                coverUrl = upgradedCoverUrl.ifBlank { track.coverUrl },
                streamUrl = resolved.streamUrl,
                streamFormat = extension,
                streamBitrateKbps = resolved.bitrateKbps,
                streamProvider = resolved.provider,
                matchScore = if (resolved.candidates.isNotEmpty()) resolved.matchScore else track.matchScore,
                candidatesJson = if (resolved.candidates.isNotEmpty()) {
                    providerCoordinator.encodeCandidates(resolved.candidates)
                } else track.candidatesJson,
                status = finalStatus,
                progress = 1f,
                speedBytesPerSec = 0L,
                errorCategory = "",
                errorMessage = "",
                outputUri = writeResult.contentUri,
                lyricsLrc = lyrics,
                updatedAt = System.currentTimeMillis()
            )
            onProgress(finalStatus, 1f, 0L)
            updated
        } catch (ce: CancellationException) {
            throw ce
        } finally {
            runCatching { if (partFile.exists()) partFile.delete() }
            runCatching { if (tempFile.exists()) tempFile.delete() }
        }
    }

    /**
     * Streams image bytes via interceptor-free `imageClient` with a strict streaming byte cap
     * (avoids unbounded `body.bytes()` OOM risk).
     */
    private fun downloadBytesLimited(url: String, maxBytes: Int): Pair<ByteArray, String>? = runCatching {
        val req = Request.Builder().url(url).get().build()
        httpClientProvider.imageClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            val body = resp.body ?: return@runCatching null
            val contentLength = body.contentLength()
            if (contentLength > maxBytes) return@runCatching null
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            body.byteStream().use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read == -1) break
                    total += read
                    if (total > maxBytes) return@runCatching null
                    out.write(buf, 0, read)
                }
            }
            if (total == 0) return@runCatching null
            val mime = resp.header("Content-Type")?.substringBefore(';')?.trim()?.ifBlank { "image/jpeg" } ?: "image/jpeg"
            out.toByteArray() to mime
        }
    }.getOrNull()
}
