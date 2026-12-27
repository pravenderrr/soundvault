package com.example

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.example.core.AnalyticsManager
import com.example.core.NetworkObserver
import com.example.core.SettingsRepository
import com.example.data.db.AppDatabase
import com.example.data.db.MusicRepository
import com.example.download.DownloadEngine
import com.example.download.LibraryFileOrganizer
import com.example.download.PlaylistSyncWorker
import com.example.download.SafStorageHelper
import com.example.download.StreamingDownloader
import com.example.network.GaanaProvider
import com.example.network.HttpClientProvider
import com.example.network.JioSaavnProvider
import com.example.network.LyricsProvider
import com.example.network.ProviderCoordinator
import com.example.network.SoundCloudProvider
import com.example.network.SpotifyAuth
import com.example.network.SpotifyProvider
import com.example.network.YouTubeMusicProvider
import com.example.player.MediaPlaybackController
import com.squareup.moshi.Moshi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

class AppContainer(application: Application) {
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val moshi: Moshi = Moshi.Builder().build()

    val settingsRepository = SettingsRepository(application, appScope, moshi = moshi)
    val networkObserver = NetworkObserver(application)
    val database = AppDatabase.getInstance(application)
    val repository = MusicRepository(database)

    val httpClientProvider = HttpClientProvider(settingsRepository)
    val analyticsManager = AnalyticsManager(settingsRepository, httpClientProvider.client, appScope)

    private val spotifyAuth = SpotifyAuth(settingsRepository, httpClientProvider)
    private val spotifyProvider = SpotifyProvider(spotifyAuth, httpClientProvider)
    private val jioSaavnProvider = JioSaavnProvider(settingsRepository, httpClientProvider)
    private val youTubeMusicProvider = YouTubeMusicProvider(settingsRepository, httpClientProvider)
    private val soundCloudProvider = SoundCloudProvider(settingsRepository, httpClientProvider)
    private val gaanaProvider = GaanaProvider(settingsRepository, httpClientProvider)
    private val lyricsProvider = LyricsProvider(httpClientProvider, jioSaavnProvider)

    val providerCoordinator = ProviderCoordinator(
        spotifyProvider = spotifyProvider,
        jioSaavnProvider = jioSaavnProvider,
        youTubeMusicProvider = youTubeMusicProvider,
        soundCloudProvider = soundCloudProvider,
        gaanaProvider = gaanaProvider,
        lyricsProvider = lyricsProvider,
        httpClientProvider = httpClientProvider,
        moshi = moshi
    )

    val safStorageHelper = SafStorageHelper(application)
    private val streamingDownloader = StreamingDownloader(
        context = application,
        settingsRepository = settingsRepository,
        httpClientProvider = httpClientProvider,
        providerCoordinator = providerCoordinator,
        safStorageHelper = safStorageHelper,
        repository = repository
    )

    val downloadEngine = DownloadEngine(
        context = application,
        scope = appScope,
        settingsRepository = settingsRepository,
        repository = repository,
        streamingDownloader = streamingDownloader,
        analyticsManager = analyticsManager,
        networkObserver = networkObserver
    )

    val playbackController = MediaPlaybackController(application, appScope)

    val libraryFileOrganizer = LibraryFileOrganizer(
        settingsRepository = settingsRepository,
        repository = repository,
        safStorageHelper = safStorageHelper,
        activeDownloadIdsProvider = { downloadEngine.activeTrackIds.value },
        currentPlayingUriProvider = { playbackController.state.value.currentTrack?.contentUri }
    )
}

class SoundVaultApp : Application(), ImageLoaderFactory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.networkObserver.start()
        container.playbackController.connect()
        val cfg = container.settingsRepository.current
        runCatching {
            PlaylistSyncWorker.schedule(
                context = this,
                wifiOnly = cfg.syncWifiOnly,
                requireCharging = cfg.syncRequireCharging,
                replaceExisting = false
            )
        }.onFailure { android.util.Log.w("SoundVaultApp", "WorkManager unavailable at startup", it) }
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .okHttpClient(container.httpClientProvider.imageClient)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "coil_image_cache"))
                    .maxSizeBytes(50L * 1024L * 1024L)
                    .build()
            }
            .crossfade(true)
            .respectCacheHeaders(false)
            .build()
    }

    override fun onTerminate() {
        container.playbackController.release()
        container.networkObserver.stop()
        super.onTerminate()
    }
}
