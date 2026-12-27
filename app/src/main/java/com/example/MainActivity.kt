package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.db.QueueStatus
import com.example.ui.components.AlternateSourceSheet
import com.example.ui.components.FullPlayerSheet
import com.example.ui.components.MiniPlayerBar
import com.example.ui.components.OfflineBanner
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.QueueScreen
import com.example.ui.screens.SearchScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.SoundVaultTheme
import com.example.ui.viewmodel.MainViewModel

private object Routes {
    const val SEARCH = "search"
    const val QUEUE = "queue"
    const val LIBRARY = "library"
    const val SETTINGS = "settings"
}

private data class NavDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            SoundVaultTheme(themeMode = settings.themeMode) {
                SoundVaultShell(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!shared.isNullOrBlank()) {
                intent.removeExtra(Intent.EXTRA_TEXT)
                viewModel.handleSharedText(shared)
            }
        }
    }
}

@Composable
private fun SoundVaultShell(viewModel: MainViewModel) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val offlineDismissed by viewModel.offlineBannerDismissed.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val providerFilter by viewModel.providerFilter.collectAsStateWithLifecycle()
    val searchState by viewModel.searchState.collectAsStateWithLifecycle()
    val selectedIds by viewModel.selectedTrackIds.collectAsStateWithLifecycle()
    val queue by viewModel.queue.collectAsStateWithLifecycle()
    val progressMap by viewModel.progressMap.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val localAudio by viewModel.localAudio.collectAsStateWithLifecycle()
    val syncedPlaylists by viewModel.syncedPlaylists.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val playbackPositionMs by viewModel.playbackPositionMs.collectAsStateWithLifecycle()
    val alternatePicker by viewModel.alternatePicker.collectAsStateWithLifecycle()
    val waitingForWifi by viewModel.waitingForWifi.collectAsStateWithLifecycle()
    val downloadsRunning by viewModel.downloadsRunning.collectAsStateWithLifecycle()
    val storageBreakdown by viewModel.storageBreakdown.collectAsStateWithLifecycle()
    val organizeProgress by viewModel.organizeProgress.collectAsStateWithLifecycle()
    val credentialSaveError by viewModel.credentialSaveError.collectAsStateWithLifecycle()

    var showFullPlayer by rememberSaveable { mutableStateOf(false) }
    var pendingExportCreds by remember { mutableStateOf(false) }
    var pendingImportCreds by remember { mutableStateOf(false) }

    // Android 13+ POST_NOTIFICATIONS runtime request triggered on first download
    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { /* handled gracefully regardless of result */ }
    )

    LaunchedEffect(Unit) {
        viewModel.requestNotificationPermission.collect {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) {
                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.snackbarMessage.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.deletedHistoryUndo.collect { deleted ->
            val result = snackbarHostState.showSnackbar(
                message = "Removed \"${deleted.title}\" from history",
                actionLabel = "Undo",
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                viewModel.undoDeleteHistory(deleted)
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.deletedLocalAudioUndo.collect { deleted ->
            val result = snackbarHostState.showSnackbar(
                message = "Removed \"${deleted.title}\" from library",
                actionLabel = "Undo",
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                viewModel.undoDeleteLocalAudio(deleted)
            }
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
        onResult = { uri -> if (uri != null) viewModel.setDownloadTreeUri(uri) }
    )

    val audioImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
        onResult = { uris -> if (uris.isNotEmpty()) viewModel.importLocalAudioUris(uris) }
    )

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
        onResult = { uri -> if (uri != null) viewModel.exportBackupToUri(uri, pendingExportCreds) }
    )

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri -> if (uri != null) viewModel.importBackupFromUri(uri, pendingImportCreds) }
    )

    val destinations = remember {
        listOf(
            NavDestination(Routes.SEARCH, R.string.nav_search, Icons.Rounded.Search, Icons.Outlined.Search),
            NavDestination(Routes.QUEUE, R.string.nav_queue, Icons.AutoMirrored.Rounded.QueueMusic, Icons.AutoMirrored.Outlined.QueueMusic),
            NavDestination(Routes.LIBRARY, R.string.nav_library, Icons.Rounded.LibraryMusic, Icons.Outlined.LibraryMusic),
            NavDestination(Routes.SETTINGS, R.string.nav_settings, Icons.Rounded.Settings, Icons.Outlined.Settings)
        )
    }

    val activeQueueCount = queue.count {
        val st = progressMap[it.trackId]?.status ?: it.status
        st == QueueStatus.DOWNLOADING || st == QueueStatus.QUEUED || st == QueueStatus.RESOLVING || st == QueueStatus.TAGGING
    }

    val navBackStack by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStack?.destination?.route ?: Routes.SEARCH

    val navigateTo: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    LaunchedEffect(Unit) {
        viewModel.navigateToSearchEvent.collect {
            navigateTo(Routes.SEARCH)
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                Column(modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)) {
                    AnimatedVisibility(visible = playbackState.currentTrack != null) {
                        MiniPlayerBar(
                            state = playbackState,
                            positionMs = playbackPositionMs,
                            onExpand = { showFullPlayer = true },
                            onTogglePlayPause = viewModel::togglePlayPause,
                            onSkipNext = viewModel::skipNext,
                            onDismiss = viewModel::dismissPlayer
                        )
                    }
                    if (!useRail) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        ) {
                            destinations.forEach { dest ->
                                val selected = currentRoute == dest.route
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { navigateTo(dest.route) },
                                    icon = {
                                        if (dest.route == Routes.QUEUE && activeQueueCount > 0) {
                                            BadgedBox(badge = { Badge { Text("$activeQueueCount") } }) {
                                                Icon(
                                                    if (selected) dest.selectedIcon else dest.unselectedIcon,
                                                    contentDescription = stringResource(dest.labelRes)
                                                )
                                            }
                                        } else {
                                            Icon(
                                                if (selected) dest.selectedIcon else dest.unselectedIcon,
                                                contentDescription = stringResource(dest.labelRes)
                                            )
                                        }
                                    },
                                    label = { Text(stringResource(dest.labelRes)) },
                                    modifier = Modifier.testTag("nav_${dest.route}")
                                )
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        destinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    if (dest.route == Routes.QUEUE && activeQueueCount > 0) {
                                        BadgedBox(badge = { Badge { Text("$activeQueueCount") } }) {
                                            Icon(
                                                if (selected) dest.selectedIcon else dest.unselectedIcon,
                                                contentDescription = stringResource(dest.labelRes)
                                            )
                                        }
                                    } else {
                                        Icon(
                                            if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = stringResource(dest.labelRes)
                                        )
                                    }
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier.testTag("rail_${dest.route}")
                            )
                        }
                    }
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    AnimatedVisibility(visible = !isOnline && !offlineDismissed) {
                        OfflineBanner(onDismiss = viewModel::dismissOfflineBanner)
                    }

                    NavHost(
                        navController = navController,
                        startDestination = Routes.SEARCH,
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 840.dp)
                    ) {
                        composable(Routes.SEARCH) {
                            SearchScreen(
                                query = searchQuery,
                                providerFilter = providerFilter,
                                searchState = searchState,
                                selectedIds = selectedIds,
                                onQueryChange = viewModel::updateSearchQuery,
                                onFilterChange = viewModel::setProviderFilter,
                                onSubmitSearch = { viewModel.performSearch() },
                                onToggleSelect = viewModel::toggleTrackSelection,
                                onSelectAll = viewModel::selectAllTracks,
                                onSelectUnfetched = viewModel::selectUnfetchedOnly,
                                onClearSelection = viewModel::clearSelection,
                                onEnqueueSelected = viewModel::enqueueSelectedTracks,
                                onEnqueueSingle = viewModel::enqueueSingleTrack,
                                onOpenMatchPicker = viewModel::openAlternateSourcePicker,
                                onSavePlaylistSync = viewModel::saveCurrentPlaylistForSync,
                                onOpenSettings = { navigateTo(Routes.SETTINGS) },
                                onImportLocalAudio = { audioImportLauncher.launch(arrayOf("audio/*")) }
                            )
                        }
                        composable(Routes.QUEUE) {
                            QueueScreen(
                                queue = queue,
                                progressMap = progressMap,
                                waitingForWifi = waitingForWifi,
                                onPauseTrack = viewModel::pauseTrack,
                                onResumeTrack = viewModel::resumeTrack,
                                onCancelTrack = viewModel::cancelTrack,
                                onMoveUp = viewModel::moveQueueTrackUp,
                                onMoveDown = viewModel::moveQueueTrackDown,
                                onPauseAll = viewModel::pauseAllQueue,
                                onRetryFailed = viewModel::retryFailedQueue,
                                onClearCompleted = viewModel::clearCompletedQueue,
                                onPlayCompleted = viewModel::playCompletedQueueTrack,
                                onOpenFolder = viewModel::openFolder,
                                onOpenSettings = { navigateTo(Routes.SETTINGS) },
                                onOpenMatchPickerForQueue = viewModel::openAlternateSourcePickerForQueue,
                                onCheckNow = viewModel::kickQueueNow,
                                onNavigateSearch = { navigateTo(Routes.SEARCH) }
                            )
                        }
                        composable(Routes.LIBRARY) {
                            LibraryScreen(
                                history = history,
                                localAudio = localAudio,
                                syncedPlaylists = syncedPlaylists,
                                onOpenHistoryLink = { url ->
                                    viewModel.performSearch(url)
                                    navigateTo(Routes.SEARCH)
                                },
                                onOpenFolder = viewModel::openFolder,
                                onDeleteHistory = viewModel::deleteHistoryItem,
                                onClearHistory = viewModel::clearHistory,
                                onImportLocalAudio = { audioImportLauncher.launch(arrayOf("audio/*")) },
                                onPlayLocalAudio = viewModel::playLocalTrack,
                                onDeleteLocalAudio = viewModel::deleteLocalAudio,
                                onBatchDeleteLocalAudio = viewModel::deleteLocalAudioBatch,
                                onTogglePlaylistSync = viewModel::togglePlaylistAutoSync,
                                onSyncPlaylistNow = { pl ->
                                    viewModel.syncPlaylistNow(pl)
                                    navigateTo(Routes.SEARCH)
                                },
                                onDeletePlaylist = viewModel::deleteSyncedPlaylist
                            )
                        }
                        composable(Routes.SETTINGS) {
                            val safHealthy = remember(settings.downloadTreeUri) {
                                viewModel.hasSafWritePermission(settings.downloadTreeUri)
                            }
                            SettingsScreen(
                                settings = settings,
                                storageBreakdown = storageBreakdown,
                                downloadsRunning = downloadsRunning,
                                safWriteHealthy = safHealthy,
                                organizeProgress = organizeProgress,
                                credentialSaveError = credentialSaveError,
                                onDismissCredentialError = viewModel::clearCredentialSaveError,
                                onUpdateSettings = viewModel::updateSettings,
                                onResetCredentials = viewModel::resetCredentials,
                                onPickDownloadFolder = { folderPickerLauncher.launch(null) },
                                onOpenDownloadFolder = { viewModel.openFolder(settings.downloadTreeUri) },
                                onResetDownloadFolder = viewModel::resetDownloadLocationToAppStorage,
                                onOrganizeExistingFiles = viewModel::organizeExistingFiles,
                                onRefreshStorage = viewModel::refreshStorageBreakdown,
                                onClearImageCache = viewModel::clearImageCache,
                                onClearTempCache = viewModel::clearTempCache,
                                onClearAllCaches = viewModel::clearAllCaches,
                                onExportBackup = { includeCreds ->
                                    pendingExportCreds = includeCreds
                                    exportBackupLauncher.launch("soundvault_backup.json")
                                },
                                onImportBackup = { restoreCreds ->
                                    pendingImportCreds = restoreCreds
                                    importBackupLauncher.launch(arrayOf("application/json", "text/plain"))
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    alternatePicker?.let { pickerState ->
        AlternateSourceSheet(
            state = pickerState,
            onDismiss = viewModel::dismissAlternatePicker,
            onRefresh = { viewModel.refreshAlternateCandidates(pickerState.track) },
            onSelectCandidate = { cand -> viewModel.selectAlternateCandidate(pickerState.track, cand) }
        )
    }

    if (showFullPlayer && playbackState.currentTrack != null) {
        FullPlayerSheet(
            state = playbackState,
            positionMs = playbackPositionMs,
            onDismiss = { showFullPlayer = false },
            onTogglePlayPause = viewModel::togglePlayPause,
            onSkipNext = viewModel::skipNext,
            onSkipPrevious = viewModel::skipPrevious,
            onSeekTo = viewModel::seekTo,
            onToggleShuffle = viewModel::toggleShuffle,
            onCycleRepeat = viewModel::cycleRepeatMode,
            onSetPlaybackSpeed = viewModel::setPlaybackSpeed,
            onToggleSkipSilence = viewModel::setSkipSilence,
            onSelectSleepTimer = viewModel::setSleepTimer,
            onPlayQueueItem = viewModel::playLocalTrack
        )
    }
}
