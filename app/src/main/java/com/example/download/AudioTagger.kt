package com.example.download

import android.util.Log
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.images.StandardArtwork
import java.io.File
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Pure-JVM metadata tagger powered by JAudioTagger (net.jthink:jaudiotagger).
 * Embeds Title, Artist, Album, Track #, Year, Genre, Synced Lyrics, and Cover Art
 * into MP3, M4A, FLAC, and OGG/Opus files without calling javax.imageio/java.awt.
 */
object AudioTagger {
    private const val TAG = "AudioTagger"

    init {
        runCatching {
            Logger.getLogger("org.jaudiotagger").level = Level.OFF
        }
    }

    data class TrackTags(
        val title: String,
        val artist: String,
        val album: String,
        val trackNumber: Int = 1,
        val year: String = "",
        val genre: String = "",
        val lyrics: String = "",
        val coverArtBytes: ByteArray? = null,
        val coverMimeType: String = "image/jpeg"
    )

    fun embedTags(targetFile: File, tags: TrackTags): Boolean {
        if (!targetFile.exists() || targetFile.length() == 0L) return false
        return runCatching {
            val audioFile = AudioFileIO.read(targetFile)
            val tag = audioFile.tagOrCreateAndSetDefault

            if (tags.title.isNotBlank()) tag.setField(FieldKey.TITLE, tags.title)
            if (tags.artist.isNotBlank()) tag.setField(FieldKey.ARTIST, tags.artist)
            if (tags.album.isNotBlank()) tag.setField(FieldKey.ALBUM, tags.album)
            if (tags.trackNumber > 0) tag.setField(FieldKey.TRACK, tags.trackNumber.toString())
            if (tags.year.isNotBlank()) tag.setField(FieldKey.YEAR, tags.year)
            if (tags.genre.isNotBlank()) tag.setField(FieldKey.GENRE, tags.genre)
            if (tags.lyrics.isNotBlank()) {
                runCatching { tag.setField(FieldKey.LYRICS, tags.lyrics) }
            }

            val artBytes = tags.coverArtBytes
            if (artBytes != null && artBytes.isNotEmpty()) {
                runCatching {
                    val artwork = StandardArtwork().apply {
                        binaryData = artBytes
                        mimeType = tags.coverMimeType
                        description = "Cover"
                        pictureType = 3 // Front cover
                    }
                    tag.deleteArtworkField()
                    tag.setField(artwork)
                }.onFailure { err ->
                    Log.w(TAG, "Artwork embed skipped: ${err.message}")
                }
            }

            audioFile.commit()
            true
        }.onFailure { err ->
            Log.w(TAG, "JAudioTagger skipped for ${targetFile.name}: ${err.message}")
        }.getOrDefault(false)
    }
}
