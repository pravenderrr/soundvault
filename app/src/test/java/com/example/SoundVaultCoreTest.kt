package com.example

import com.example.core.FuzzyMatcher
import com.example.core.ProviderType
import com.example.core.UrlUtils
import com.example.player.MediaPlaybackController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundVaultCoreTest {

    @Test
    fun `fuzzy matcher ranks exact match higher than remix`() {
        val exact = FuzzyMatcher.scoreTrackMatch(
            targetTitle = "Sunset",
            targetArtists = listOf("The Midnight"),
            targetDurationSec = 270,
            candidateTitle = "Sunset",
            candidateArtist = "The Midnight",
            candidateDurationSec = 271
        )
        val karaoke = FuzzyMatcher.scoreTrackMatch(
            targetTitle = "Sunset",
            targetArtists = listOf("The Midnight"),
            targetDurationSec = 270,
            candidateTitle = "Sunset (Karaoke Version)",
            candidateArtist = "Cover Band",
            candidateDurationSec = 210
        )
        assertTrue("Expected exact >= 90, got $exact", exact >= 90)
        assertTrue("Expected exact > karaoke ($exact vs $karaoke)", exact > karaoke)
    }

    @Test
    fun `template resolution sanitizes path traversal and formats track number`() {
        val (dirs, fileName) = UrlUtils.resolveTemplateSegments(
            template = "{artist}/{album}/{track_num} - {title}",
            artist = "../Bad:Artist",
            album = "Night/Drive",
            title = "Echo?*",
            trackNumber = 3
        )
        assertEquals(2, dirs.size)
        assertFalse(dirs[0].contains(".."))
        assertFalse(dirs[1].contains("/"))
        assertTrue(fileName.startsWith("03 - "))
        assertFalse(fileName.contains("?"))
    }

    @Test
    fun `url utils detects supported providers and rejects localhost`() {
        assertEquals(ProviderType.SPOTIFY, UrlUtils.detectProviderFromUrl("https://open.spotify.com/track/123"))
        assertEquals(ProviderType.JIOSAAVN, UrlUtils.detectProviderFromUrl("https://www.jiosaavn.com/song/test/abc"))
        assertEquals(ProviderType.YOUTUBE_MUSIC, UrlUtils.detectProviderFromUrl("https://music.youtube.com/watch?v=xyz"))
        assertEquals(ProviderType.SOUNDCLOUD, UrlUtils.detectProviderFromUrl("https://soundcloud.com/a/b"))
        assertEquals(ProviderType.GAANA, UrlUtils.detectProviderFromUrl("https://gaana.com/song/xyz"))
        assertNull(UrlUtils.detectProviderFromUrl("not a url"))
        assertFalse(UrlUtils.isSafeHttpsUrl("https://127.0.0.1/secret"))
        assertFalse(UrlUtils.isSafeHttpsUrl("http://example.com/song"))
        assertTrue(UrlUtils.isSafeHttpsUrl("https://api.spotify.com/v1/tracks/123"))
    }

    @Test
    fun `parseLrc handles synced timestamps and unsynced fallback`() {
        val synced = MediaPlaybackController.parseLrc(
            """
            [00:12.50]First lyric line
            [00:25.00]Second lyric line
            """.trimIndent()
        )
        assertEquals(2, synced.size)
        assertEquals(12_500L, synced[0].timeMs)
        assertEquals("First lyric line", synced[0].text)
        assertEquals(25_000L, synced[1].timeMs)

        val plain = MediaPlaybackController.parseLrc("Line one\nLine two")
        assertEquals(2, plain.size)
        assertEquals("Line one", plain[0].text)
    }
}
