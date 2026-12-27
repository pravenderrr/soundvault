package com.example

import android.content.Context
import android.util.Base64
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.AppBackupPayload
import com.example.core.BackupHistoryItem
import com.example.core.BackupPlaylistItem
import com.example.core.ErrorCategory
import com.example.core.SettingsRepository
import com.example.data.db.AppDatabase
import com.example.data.db.HistoryRecordEntity
import com.example.data.db.LocalAudioItemEntity
import com.example.data.db.MusicRepository
import com.example.data.db.QueueStatus
import com.example.data.db.QueueTrackEntity
import com.example.network.HttpClientProvider
import com.example.network.JioSaavnProvider
import com.example.network.ProviderException
import com.example.network.SpotifyAuth
import com.example.player.MediaPlaybackController
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SoundVaultPhase2And3Test {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repo: MusicRepository
    private lateinit var scope: CoroutineScope
    private lateinit var settingsRepo: SettingsRepository
    private lateinit var httpProvider: HttpClientProvider
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = MusicRepository(db)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        settingsRepo = SettingsRepository(context, scope)
        httpProvider = HttpClientProvider(settingsRepo)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun encryptJioSaavnUrl(plainUrl: String): String {
        val keySpec = SecretKeySpec("38346591".toByteArray(Charsets.UTF_8), "DES")
        val cipher = Cipher.getInstance("DES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, keySpec)
        val encrypted = cipher.doFinal(plainUrl.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(encrypted, Base64.NO_WRAP)
    }

    @Test
    fun jioSaavnDecryptUpgradesToHttpsAndPreferredBitrate() {
        val provider = JioSaavnProvider(settingsRepo, httpProvider)
        val encrypted = encryptJioSaavnUrl("http://aac.saavncdn.com/123/test_96.mp4")

        val (url320, br320) = provider.decryptAndSelectQuality(encrypted, 320)
        assertEquals("https://aac.saavncdn.com/123/test_320.mp4", url320)
        assertEquals(320, br320)

        val (url160, br160) = provider.decryptAndSelectQuality(encrypted, 192)
        assertEquals("https://aac.saavncdn.com/123/test_160.mp4", url160)
        assertEquals(160, br160)

        val (url96, br96) = provider.decryptAndSelectQuality(encrypted, 128)
        assertEquals("https://aac.saavncdn.com/123/test_96.mp4", url96)
        assertEquals(96, br96)

        assertEquals("" to 0, provider.decryptAndSelectQuality("", 320))
        assertEquals("" to 0, provider.decryptAndSelectQuality("not-valid-base64!!!", 320))
    }

    @Test
    fun spotifyAuthRejectsPlaceholderCredentialsWithoutNetwork() = runBlocking {
        val auth = SpotifyAuth(settingsRepo, httpProvider)
        try {
            auth.getAccessToken()
            fail("Expected ProviderException(MISSING_CREDENTIALS)")
        } catch (e: ProviderException) {
            assertEquals(ErrorCategory.MISSING_CREDENTIALS, e.category)
        }
    }

    @Test
    fun backupPayloadRoundTripAndMalformedJsonSafety() {
        val adapter = moshi.adapter(AppBackupPayload::class.java)
        val original = AppBackupPayload(
            schemaVersion = 1,
            exportedAt = 123456789L,
            includesCredentials = false,
            maxConcurrentDownloads = 4,
            preferredBitrateKbps = 320,
            history = listOf(
                BackupHistoryItem(
                    link = "https://open.spotify.com/track/abc",
                    title = "Midnight City",
                    subtitle = "M83",
                    platform = "SPOTIFY",
                    coverUrl = "https://img.example/cover.jpg",
                    trackCount = 1,
                    folderUri = "content://com.android.externalstorage.documents/tree/primary%3AMusic",
                    timestamp = 111L
                )
            ),
            syncedPlaylists = listOf(
                BackupPlaylistItem(
                    url = "https://open.spotify.com/playlist/xyz",
                    name = "Focus Mix",
                    platform = "SPOTIFY",
                    coverUrl = "",
                    autoSyncEnabled = true,
                    syncIntervalHours = 12,
                    lastSyncedAt = 222L,
                    knownTrackCount = 10
                )
            )
        )

        val json = adapter.toJson(original)
        val decoded = adapter.fromJson(json)
        assertNotNull(decoded)
        assertEquals(original.maxConcurrentDownloads, decoded?.maxConcurrentDownloads)
        assertEquals(original.preferredBitrateKbps, decoded?.preferredBitrateKbps)
        assertEquals(original.history, decoded?.history)
        assertEquals(original.syncedPlaylists, decoded?.syncedPlaylists)

        val malformed = runCatching { adapter.fromJson("{not valid json") }.getOrNull()
        assertNull(malformed)
    }

    @Test
    fun historyDaoDeduplicatesUpdatesFolderUriAndSupportsUndo() = runBlocking {
        val older = HistoryRecordEntity(
            link = "https://open.spotify.com/track/1",
            title = "Older Track",
            subtitle = "Artist A",
            platform = "SPOTIFY",
            coverUrl = "",
            trackCount = 1,
            timestamp = 1000L
        )
        val newer = HistoryRecordEntity(
            link = "https://open.spotify.com/album/2",
            title = "Newer Album",
            subtitle = "Artist B",
            platform = "JIOSAAVN",
            coverUrl = "",
            trackCount = 8,
            timestamp = 2000L
        )
        repo.recordHistory(older)
        repo.recordHistory(newer)
        // Re-insert same link with updated title (unique index replaces)
        repo.recordHistory(older.copy(title = "Older Track Updated", timestamp = 3000L))

        repo.updateHistoryFolderUri(older.link, "content://com.android.externalstorage.documents/tree/primary%3AMusic")

        val snap = repo.getHistorySnapshot()
        assertEquals(2, snap.size)
        assertEquals("Older Track Updated", snap[0].title)
        assertEquals(
            "content://com.android.externalstorage.documents/tree/primary%3AMusic",
            snap[0].folderUri
        )
        assertEquals("Newer Album", snap[1].title)

        // Delete & undo re-insert
        val toDelete = snap[1]
        repo.deleteHistory(toDelete.id)
        assertEquals(1, repo.getHistorySnapshot().size)
        repo.recordHistory(toDelete)
        assertEquals(2, repo.getHistorySnapshot().size)
    }

    @Test
    fun queueDaoSwapOrderAndRetryFailedTransition() = runBlocking {
        val t1 = sampleQueueTrack("t1", "First", QueueStatus.QUEUED)
        val t2 = sampleQueueTrack("t2", "Second", QueueStatus.FAILED, ErrorCategory.NETWORK_OFFLINE.name)
        repo.enqueueTracks(listOf(t1, t2))

        val initial = repo.queue.first()
        assertEquals(listOf("t1", "t2"), initial.map { it.trackId })

        repo.swapQueueOrder(initial[0], initial[1])
        val swapped = repo.queue.first()
        assertEquals(listOf("t2", "t1"), swapped.map { it.trackId })

        repo.retryAllFailed()
        val retried = repo.getQueueTrack("t2")
        assertEquals(QueueStatus.QUEUED, retried?.status)
        assertEquals("", retried?.errorCategory)
        assertEquals("", retried?.errorMessage)
    }

    @Test
    fun localAudioExistsByTitleArtistIsCaseInsensitive() = runBlocking {
        repo.addLocalAudio(
            LocalAudioItemEntity(
                trackId = "loc-1",
                title = "Neon Drift",
                artist = "Synthwave Trio",
                album = "Night",
                durationMs = 180_000L,
                contentUri = "content://example/neon.m4a",
                artworkUri = "",
                format = "M4A",
                bitrateKbps = 320,
                lyricsLrc = "",
                chaptersJson = ""
            )
        )
        assertTrue(db.localAudioDao().existsByTitleArtist("neon drift", "SYNTHWAVE TRIO"))
        assertFalse(db.localAudioDao().existsByTitleArtist("Other Song", "Synthwave Trio"))
    }

    @Test
    fun parseChaptersSortsByTimestampAndHandlesMalformedInput() {
        val raw = """[{"title":"Outro","startMs":120000},{"title":"Intro","startMs":0},{"title":"Topic","startMs":45000}]"""
        val chapters = MediaPlaybackController.parseChapters(raw)
        assertEquals(3, chapters.size)
        assertEquals(listOf("Intro", "Topic", "Outro"), chapters.map { it.title })
        assertEquals(listOf(0L, 45000L, 120000L), chapters.map { it.startMs })

        assertTrue(MediaPlaybackController.parseChapters("").isEmpty())
        assertTrue(MediaPlaybackController.parseChapters("[]").isEmpty())
        assertTrue(MediaPlaybackController.parseChapters("{bad").isEmpty())
    }

    @Test
    fun imageClientSharesPoolWithoutAuthOrProxyInterceptors() {
        assertSame(httpProvider.client.connectionPool, httpProvider.imageClient.connectionPool)
        assertSame(httpProvider.client.dispatcher, httpProvider.imageClient.dispatcher)
        assertTrue(httpProvider.imageClient.interceptors.isEmpty())
        assertTrue(httpProvider.imageClient.networkInterceptors.isEmpty())
    }

    @Test
    fun headOkRejectsNonHttpsUrls() = runBlocking {
        assertFalse(httpProvider.headOk("http://example.com/audio.mp3"))
        assertFalse(httpProvider.headOk("ftp://example.com/audio.mp3"))
        assertFalse(httpProvider.headOk(""))
    }

    private fun sampleQueueTrack(
        id: String,
        title: String,
        status: String,
        errorCategory: String = ""
    ) = QueueTrackEntity(
        trackId = id,
        title = title,
        artistsCsv = "Test Artist",
        album = "Test Album",
        trackNumber = 1,
        year = "2025",
        genre = "Electronic",
        durationSec = 180,
        platform = "JIOSAAVN",
        sourceUrl = "https://www.jiosaavn.com/song/$id",
        coverUrl = "",
        streamUrl = "",
        streamFormat = "m4a",
        streamBitrateKbps = 320,
        streamProvider = "JIOSAAVN",
        matchScore = 98,
        candidatesJson = "[]",
        status = status,
        progress = 0f,
        speedBytesPerSec = 0L,
        errorCategory = errorCategory,
        errorMessage = if (errorCategory.isNotEmpty()) "Simulated failure" else "",
        retryCount = 0,
        outputUri = "",
        lyricsLrc = "",
        playlistName = "",
        isPodcastEpisode = false,
        chaptersJson = "[]",
        sortOrder = 0
    )
}
