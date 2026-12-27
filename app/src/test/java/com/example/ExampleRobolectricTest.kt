package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.core.app.ApplicationProvider
import com.example.core.AppDefaults
import com.example.core.ArtworkUrlUpgrader
import com.example.core.FileOrganizationMode
import com.example.core.SettingsRepository
import com.example.core.StorageUtils
import com.example.data.db.AppDatabase
import com.example.data.db.LocalAudioItemEntity
import com.example.data.db.MusicRepository
import com.example.download.LibraryFileOrganizer
import com.example.download.SafStorageHelper
import com.example.player.MediaPlaybackController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Robolectric verification for Room v1->v2 migration, LibraryFileOrganizer active download & playback guards,
 * cache cleanup safety, and MediaPlaybackController lifecycle helpers.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun roomMigration1To2PreservesExistingRowsAndAddsColumns() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_test_soundvault.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()

        // Create a real v1 schema SQLite database with one existing local_audio_items row
        val sqlite = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        sqlite.execSQL(
            """
            CREATE TABLE IF NOT EXISTS local_audio_items (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                trackId TEXT NOT NULL,
                title TEXT NOT NULL,
                artist TEXT NOT NULL,
                album TEXT NOT NULL,
                durationMs INTEGER NOT NULL,
                contentUri TEXT NOT NULL,
                artworkUri TEXT NOT NULL,
                format TEXT NOT NULL,
                bitrateKbps INTEGER NOT NULL,
                lyricsLrc TEXT NOT NULL,
                chaptersJson TEXT NOT NULL,
                addedAt INTEGER NOT NULL
            )
            """.trimIndent()
        )
        sqlite.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_local_audio_items_contentUri ON local_audio_items (contentUri)")
        sqlite.execSQL(
            """
            INSERT INTO local_audio_items
            (trackId, title, artist, album, durationMs, contentUri, artworkUri, format, bitrateKbps, lyricsLrc, chaptersJson, addedAt)
            VALUES ('js:101', 'Starlight', 'Muse', 'Black Holes', 240000, 'file:///music/starlight.m4a', '', 'M4A', 320, '', '[]', 1000)
            """.trimIndent()
        )
        sqlite.version = 1
        sqlite.close()

        // Run AppDatabase.MIGRATION_1_2 directly via FrameworkSQLiteOpenHelperFactory
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                override fun onCreate(db: SupportSQLiteDatabase) {}
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                    AppDatabase.MIGRATION_1_2.migrate(db)
                }
            })
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        val migratedDb = helper.writableDatabase
        migratedDb.query("SELECT title, lyricsUri, folderUri, playlistName, isAlbumTrack FROM local_audio_items").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Starlight", cursor.getString(0))
            assertEquals("", cursor.getString(1))
            assertEquals("", cursor.getString(2))
            assertEquals("", cursor.getString(3))
            assertEquals(0, cursor.getInt(4))
        }
        helper.close()
        dbFile.delete()
    }

    @Test
    fun fileOrganizerSkipsActiveDownloadAndCurrentlyPlayingTrack(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val settingsRepo = SettingsRepository(context, scope)
        settingsRepo.update {
            it.copy(
                downloadTreeUri = "",
                fileOrganizationMode = FileOrganizationMode.PLAYLIST_OR_SINGLE
            )
        }
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val repo = MusicRepository(db)
        val saf = SafStorageHelper(context)

        val srcDir = File(context.filesDir, "org_src").apply { mkdirs() }
        val activeFile = File(srcDir, "active.m4a").apply { writeBytes(ByteArray(128) { 1 }) }
        val playingFile = File(srcDir, "playing.m4a").apply { writeBytes(ByteArray(128) { 2 }) }
        val idleFile = File(srcDir, "idle.m4a").apply { writeBytes(ByteArray(128) { 3 }) }

        val activeUri = android.net.Uri.fromFile(activeFile).toString()
        val playingUri = android.net.Uri.fromFile(playingFile).toString()
        val idleUri = android.net.Uri.fromFile(idleFile).toString()

        repo.addLocalAudio(
            LocalAudioItemEntity(
                trackId = "t_active", title = "Active", artist = "A", album = "Single",
                durationMs = 1000L, contentUri = activeUri, artworkUri = "",
                format = "M4A", bitrateKbps = 320, lyricsLrc = "", chaptersJson = "[]"
            )
        )
        repo.addLocalAudio(
            LocalAudioItemEntity(
                trackId = "t_playing", title = "Playing", artist = "B", album = "Single",
                durationMs = 1000L, contentUri = playingUri, artworkUri = "",
                format = "M4A", bitrateKbps = 320, lyricsLrc = "", chaptersJson = "[]"
            )
        )
        repo.addLocalAudio(
            LocalAudioItemEntity(
                trackId = "t_idle", title = "Idle Song", artist = "C", album = "Single",
                durationMs = 1000L, contentUri = idleUri, artworkUri = "",
                format = "M4A", bitrateKbps = 320, lyricsLrc = "", chaptersJson = "[]",
                playlistName = "Road Trip"
            )
        )

        val organizer = LibraryFileOrganizer(
            settingsRepository = settingsRepo,
            repository = repo,
            safStorageHelper = saf,
            activeDownloadIdsProvider = { setOf("t_active") },
            currentPlayingUriProvider = { playingUri }
        )

        val result = organizer.organizeAll()
        assertEquals(2, result.skipped)
        assertEquals(1, result.moved + result.copiedOnly)
        assertEquals(0, result.failed)

        assertTrue(activeFile.exists())
        assertTrue(playingFile.exists())
        val movedItem = repo.localAudio.first().first { it.trackId == "t_idle" }
        assertTrue(movedItem.contentUri.contains("/Playlists/Road Trip/Idle Song.m4a") ||
            movedItem.contentUri.contains("Road%20Trip"))
        db.close()
        srcDir.deleteRecursively()
    }

    @Test
    fun clearAllCachesProtectsActivePartFiles(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val imgDir = File(context.cacheDir, "coil_image_cache").apply { mkdirs() }
        val tmpDir = File(context.cacheDir, "dl_tmp").apply { mkdirs() }
        val imgFile = File(imgDir, "thumb.jpg").apply { writeBytes(ByteArray(256)) }
        val staleFile = File(tmpDir, "stale.m4a").apply { writeBytes(ByteArray(512)) }
        val partFile = File(tmpDir, "active.m4a.part").apply { writeBytes(ByteArray(1024)) }

        val freed = StorageUtils.clearAllCaches(context, protectActiveDownloads = true)
        assertTrue(freed >= 768L)
        assertFalse(imgFile.exists())
        assertFalse(staleFile.exists())
        assertTrue(partFile.exists())
        partFile.delete()
    }

    @Test
    fun playbackControllerHandleDeletedAndDismissResetState() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = MediaPlaybackController(context, scope)
        val t1 = LocalAudioItemEntity(
            id = 1L, trackId = "1", title = "One", artist = "A", album = "X",
            durationMs = 10_000L, contentUri = "file:///one.m4a", artworkUri = "",
            format = "M4A", bitrateKbps = 256, lyricsLrc = "", chaptersJson = "[]"
        )
        val t2 = t1.copy(id = 2L, trackId = "2", title = "Two", contentUri = "file:///two.m4a")

        controller.playQueue(listOf(t1, t2), startIndex = 0)
        assertEquals(2, controller.state.value.queue.size)
        controller.handleDeletedTracks(setOf("file:///two.m4a"))
        assertEquals(1, controller.state.value.queue.size)
        controller.dismissPlayer()
        assertNull(controller.state.value.currentTrack)
        assertEquals(0L, controller.positionMs.value)
        assertEquals(AppDefaults.PLAYBACK_SPEED, controller.state.value.playbackSpeed)
        controller.release()
    }

    @Test
    fun gaanaCustomArtworksJsonExtractsHighestHttpsCover() {
        val gaanaJson = JSONObject(
            """{"custom_artworks":{"110x110":"http://a10.gaanacdn.com/a_110x110_.jpg","480x480":"http://a10.gaanacdn.com/a_480x480_.jpg"}}"""
        )
        assertEquals(
            "https://a10.gaanacdn.com/a_480x480_.jpg",
            ArtworkUrlUpgrader.extractGaanaCustomArtwork(gaanaJson)
        )
        val stringified = JSONObject("""{"custom_artworks":"{broken}"}""")
        assertEquals("", ArtworkUrlUpgrader.extractGaanaCustomArtwork(stringified))
    }
}
