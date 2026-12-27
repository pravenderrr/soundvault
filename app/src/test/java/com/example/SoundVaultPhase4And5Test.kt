package com.example

import android.content.Context
import android.os.Environment
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.NetworkType
import com.example.core.AppBackupPayload
import com.example.core.StorageUtils
import com.example.data.db.AppDatabase
import com.example.data.db.LocalAudioItemEntity
import com.example.data.db.MusicRepository
import com.example.download.PlaylistSyncWorker
import com.example.player.MediaPlaybackController
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SoundVaultPhase4And5Test {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repo: MusicRepository
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = MusicRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun storageUtilsComputesBreakdownAndPreservesActivePartFiles(): Unit = runBlocking {
        val imageDir = File(context.cacheDir, "coil_image_cache").apply { mkdirs() }
        val tmpDir = File(context.cacheDir, "dl_tmp").apply { mkdirs() }
        val audioDir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)?.apply { mkdirs() }

        val imgFile = File(imageDir, "cover_1.bin").apply { writeBytes(ByteArray(2048)) }
        val staleTmp = File(tmpDir, "old_stage.tmp").apply { writeBytes(ByteArray(1024)) }
        val activePart = File(tmpDir, "track_42.m4a.part").apply { writeBytes(ByteArray(4096)) }
        val audioFile = audioDir?.let { File(it, "song.m4a").apply { writeBytes(ByteArray(8192)) } }

        val before = StorageUtils.computeBreakdown(context)
        assertTrue(before.imageCacheBytes >= 2048L)
        assertTrue(before.tempCacheBytes >= 5120L)
        if (audioFile != null) {
            assertTrue(before.appAudioBytes >= 8192L)
        }

        // Clearing temp cache with active download protection must keep .part files intact
        val freedTemp = StorageUtils.clearTempCache(context, protectActiveDownloads = true)
        assertTrue(freedTemp >= 1024L)
        assertFalse(staleTmp.exists())
        assertTrue(activePart.exists())
        assertTrue(imgFile.exists())

        // Clearing image cache must never touch user audio or active .part files
        val freedImg = StorageUtils.clearImageCache(context)
        assertTrue(freedImg >= 2048L)
        assertFalse(imgFile.exists())
        assertTrue(activePart.exists())
        if (audioFile != null) {
            assertTrue(audioFile.exists())
        }

        // Clean up test files
        activePart.delete()
        audioFile?.delete()
    }

    @Test
    fun storageUtilsFormatBytesProducesReadableUnits() {
        assertEquals("0 B", StorageUtils.formatBytes(0L))
        assertEquals("512 B", StorageUtils.formatBytes(512L))
        assertEquals("2 KB", StorageUtils.formatBytes(2048L))
        assertEquals("1.5 MB", StorageUtils.formatBytes((1.5 * 1024 * 1024).toLong()))
        assertEquals("1.25 GB", StorageUtils.formatBytes((1.25 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun localAudioBatchDeleteRemovesOnlySelectedIds() = runBlocking {
        val items = listOf(
            sampleLocal("l1", "Alpha", "Artist 1", 120_000L),
            sampleLocal("l2", "Beta", "Artist 2", 240_000L),
            sampleLocal("l3", "Gamma", "Artist 3", 180_000L)
        )
        items.forEach { repo.addLocalAudio(it) }

        val stored = repo.localAudio.first()
        assertEquals(3, stored.size)

        val toDelete = stored.filter { it.trackId == "l1" || it.trackId == "l3" }.map { it.id }
        repo.deleteLocalAudioBatch(toDelete)

        val remaining = repo.localAudio.first()
        assertEquals(1, remaining.size)
        assertEquals("Beta", remaining[0].title)
    }

    @Test
    fun playbackSpeedClampingBounds() {
        assertEquals(0.5f, MediaPlaybackController.clampSpeed(0.1f), 0.001f)
        assertEquals(1.0f, MediaPlaybackController.clampSpeed(1.0f), 0.001f)
        assertEquals(1.5f, MediaPlaybackController.clampSpeed(1.5f), 0.001f)
        assertEquals(2.5f, MediaPlaybackController.clampSpeed(4.0f), 0.001f)
    }

    @Test
    fun playlistSyncWorkerBuildsCorrectConstraints() {
        val strict = PlaylistSyncWorker.buildConstraints(wifiOnly = true, requireCharging = true)
        assertEquals(NetworkType.UNMETERED, strict.requiredNetworkType)
        assertTrue(strict.requiresCharging())

        val relaxed = PlaylistSyncWorker.buildConstraints(wifiOnly = false, requireCharging = false)
        assertEquals(NetworkType.CONNECTED, relaxed.requiredNetworkType)
        assertFalse(relaxed.requiresCharging())
    }

    @Test
    fun backupPayloadPreservesPhase4And5Settings() {
        val adapter = moshi.adapter(AppBackupPayload::class.java)
        val original = AppBackupPayload(
            playbackSpeed = 1.5f,
            skipSilenceEnabled = true,
            wifiOnlyDownloads = true,
            syncWifiOnly = true,
            syncRequireCharging = false
        )
        val json = adapter.toJson(original)
        val decoded = adapter.fromJson(json)
        assertNotNull(decoded)
        assertEquals(1.5f, decoded?.playbackSpeed ?: 0f, 0.001f)
        assertTrue(decoded?.skipSilenceEnabled == true)
        assertTrue(decoded?.wifiOnlyDownloads == true)
        assertTrue(decoded?.syncWifiOnly == true)
        assertFalse(decoded?.syncRequireCharging == true)
    }

    private fun sampleLocal(
        trackId: String,
        title: String,
        artist: String,
        durationMs: Long
    ) = LocalAudioItemEntity(
        trackId = trackId,
        title = title,
        artist = artist,
        album = "Album",
        durationMs = durationMs,
        contentUri = "content://example/$trackId.m4a",
        artworkUri = "",
        format = "M4A",
        bitrateKbps = 320,
        lyricsLrc = "",
        chaptersJson = "[]"
    )
}
