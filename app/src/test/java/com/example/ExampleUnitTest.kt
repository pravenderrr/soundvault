package com.example

import com.example.core.ArtworkUrlUpgrader
import com.example.core.FileOrganizationMode
import com.example.core.UrlUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM unit tests for URL SSRF safety, FileOrganizationMode templates,
 * and centralized high-resolution artwork upgrading across all providers.
 */
class ExampleUnitTest {

    @Test
    fun ssrfGuardBlocksPrivateAndIpv6Addresses() {
        assertFalse(UrlUtils.isSafeHttpsUrl("https://localhost/audio.mp3"))
        assertFalse(UrlUtils.isSafeHttpsUrl("https://sub.localhost/audio.mp3"))
        assertFalse(UrlUtils.isSafeHttpsUrl("https://127.0.0.1/stream"))
        assertFalse(UrlUtils.isSafeHttpsUrl("https://0.0.0.0/stream"))
        assertFalse(UrlUtils.isSafeHttpsUrl("https://[::1]/stream"))
        assertFalse(UrlUtils.isSafeHttpsUrl("https://[0:0:0:0:0:0:0:1]/stream"))
        assertFalse(UrlUtils.isSafeHttpsUrl("https://[fe80::1]/stream"))
        assertFalse(UrlUtils.isSafeHttpsUrl("https://[fc00::1]/stream"))
        assertFalse(UrlUtils.isSafeHttpsUrl("https://[fd12::1]/stream"))
        assertFalse(UrlUtils.isSafeHttpsUrl("https://10.0.0.5/stream"))
        assertFalse(UrlUtils.isSafeHttpsUrl("https://172.16.0.1/stream"))
        assertFalse(UrlUtils.isSafeHttpsUrl("https://172.31.255.10/stream"))
        assertFalse(UrlUtils.isSafeHttpsUrl("https://192.168.1.2/stream"))
        assertFalse(UrlUtils.isSafeHttpsUrl("https://169.254.169.254/latest/meta-data"))
        assertFalse(UrlUtils.isSafeHttpsUrl("http://a.saavncdn.com/song.mp4"))

        assertTrue(UrlUtils.isSafeHttpsUrl("https://aac.saavncdn.com/song_320.mp4"))
        assertTrue(UrlUtils.isSafeHttpsUrl("https://i.ytimg.com/vi/abc123/maxresdefault.jpg"))
    }

    @Test
    fun fileOrganizationModesProduceExpectedSegments() {
        val (plDirs, plName) = UrlUtils.resolveOrganizedPath(
            mode = FileOrganizationMode.PLAYLIST_OR_SINGLE,
            customTemplate = "",
            playlistName = "Night Drive",
            isAlbumTrack = false,
            artist = "The Midnight",
            album = "Endless Summer",
            title = "Sunset",
            trackNumber = 3,
            year = "2016"
        )
        assertEquals(listOf("Playlists", "Night Drive"), plDirs)
        assertEquals("03 - Sunset", plName)

        val (sgDirs, sgName) = UrlUtils.resolveOrganizedPath(
            mode = FileOrganizationMode.PLAYLIST_OR_SINGLE,
            customTemplate = "",
            playlistName = "",
            isAlbumTrack = false,
            artist = "Daft Punk",
            album = "Single",
            title = "Instant Crush",
            trackNumber = 0,
            year = "2013"
        )
        assertEquals(listOf("Singles"), sgDirs)
        assertEquals("Daft Punk - Instant Crush", sgName)

        val (alDirs, _) = UrlUtils.resolveOrganizedPath(
            mode = FileOrganizationMode.PLAYLIST_OR_SINGLE,
            customTemplate = "",
            playlistName = "",
            isAlbumTrack = true,
            artist = "M83",
            album = "Hurry Up",
            title = "Midnight City",
            trackNumber = 2,
            year = "2011"
        )
        assertEquals(listOf("Albums", "Hurry Up"), alDirs)

        val (flatDirs, flatName) = UrlUtils.resolveOrganizedPath(
            mode = FileOrganizationMode.SINGLE_FLAT,
            customTemplate = "",
            playlistName = "Mix",
            isAlbumTrack = true,
            artist = "M83",
            album = "Hurry Up",
            title = "Wait",
            trackNumber = 1,
            year = "2011"
        )
        assertTrue(flatDirs.isEmpty())
        assertEquals("M83 - Wait", flatName)

        val (custDirs, custName) = UrlUtils.resolveOrganizedPath(
            mode = FileOrganizationMode.CUSTOM_TEMPLATE,
            customTemplate = "{playlist}/{artist}/{track_num} - {title}",
            playlistName = "Gym Mix",
            isAlbumTrack = false,
            artist = "Linkin Park",
            album = "Meteora",
            title = "Numb",
            trackNumber = 13,
            year = "2003"
        )
        assertEquals(listOf("Gym Mix", "Linkin Park"), custDirs)
        assertEquals("13 - Numb", custName)
    }

    @Test
    fun artworkUrlUpgraderHandlesAllProvidersAndNulls() {
        // Gaana http->https and size upgrade
        assertEquals(
            "https://a10.gaanacdn.com/gn_img/albums/abc/size_l_123.jpg",
            ArtworkUrlUpgrader.upgradeGaana("http://a10.gaanacdn.com/gn_img/albums/abc/size_s_123.jpg")
        )
        assertEquals(
            "https://a10.gaanacdn.com/images/albums/12/cover_480x480_12.jpg",
            ArtworkUrlUpgrader.upgradeGaana("http://a10.gaanacdn.com/images/albums/12/cover_80x80_12.jpg")
        )

        // YouTube GoogleUserContent resize
        assertEquals(
            "https://lh3.googleusercontent.com/xyz=w1080-h1080-l90-rj",
            ArtworkUrlUpgrader.upgradeGoogleUserContent("https://lh3.googleusercontent.com/xyz=w120-h120-l90-rj")
        )
        assertEquals(
            "https://yt3.ggpht.com/abc=w1080-h1080-l90-rj",
            ArtworkUrlUpgrader.upgradeGoogleUserContent("https://yt3.ggpht.com/abc=s88-c-k-c0x00ffffff-no-rj")
        )

        // JioSaavn
        assertEquals(
            "https://c.saavncdn.com/123/art-500x500.jpg",
            ArtworkUrlUpgrader.upgradeJioSaavn("  http://c.saavncdn.com/123/art-150x150.jpg  ")
        )

        // SoundCloud literal "null" guard & resize
        assertEquals("", ArtworkUrlUpgrader.upgradeSoundCloud("null"))
        assertEquals("", ArtworkUrlUpgrader.upgradeSoundCloud("   "))
        assertEquals(
            "https://i1.sndcdn.com/artworks-000123-t500x500.jpg",
            ArtworkUrlUpgrader.upgradeSoundCloud("https://i1.sndcdn.com/artworks-000123-large.jpg")
        )

        // Renderable URI check accepts file://, https://, content://
        assertTrue(ArtworkUrlUpgrader.isRenderableArtworkUri("https://example.com/a.jpg"))
        assertTrue(ArtworkUrlUpgrader.isRenderableArtworkUri("content://media/external/art/1"))
        assertTrue(ArtworkUrlUpgrader.isRenderableArtworkUri("file:///storage/emulated/0/art.jpg"))
        assertFalse(ArtworkUrlUpgrader.isRenderableArtworkUri("http://insecure.com/a.jpg"))
        assertFalse(ArtworkUrlUpgrader.isRenderableArtworkUri("null"))
    }
}
