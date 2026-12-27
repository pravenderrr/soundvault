# SoundVault Architecture

SoundVault is a single-module native Android app (`namespace = "com.example"`, `applicationId = "com.aistudio.soundvault.kqvrmn"`) organized by feature responsibility under `app/src/main/java/com/example/`.

---

## Package Map

| Package | Key Files | Responsibility |
| --- | --- | --- |
| `com.example` | `MainActivity.kt`, `SoundVaultApp.kt` | Edge-to-edge host Activity, `ACTION_SEND` (`text/*`) share intake, manual `AppContainer` DI graph |
| `core/` | `AppDefaults.kt`, `AppSettings.kt`, `ArtworkUrlUpgrader.kt`, `NetworkObserver.kt`, `SettingsRepository.kt`, `StorageUtils.kt`, `UrlUtils.kt` | Defaults & `FileOrganizationMode` enum, DataStore + Keystore-encrypted settings, centralized artwork upgrader & bitmap scaler, validated network connectivity observer, safe cache cleaner, SSRF guard & path template resolver |
| `data/db/` | `Entities.kt`, `Daos.kt`, `AppDatabase.kt` | Room database v2 (`exportSchema = true`), `MIGRATION_1_2`, `MusicRepository` facade over DAOs |
| `network/` | `HttpClientProvider.kt`, `ProviderCoordinator.kt`, `JioSaavnProvider.kt`, `YouTubeMusicProvider.kt`, `GaanaProvider.kt`, `SoundCloudProvider.kt`, `SpotifyProvider.kt`, `LyricsProvider.kt` | Shared OkHttp `ConnectionPool`/`Dispatcher`, interceptor-free `imageClient`, concurrent provider search/resolve, lyrics fetching |
| `download/` | `DownloadEngine.kt`, `DownloadForegroundService.kt`, `StreamingDownloader.kt`, `AudioTagger.kt`, `SafStorageHelper.kt`, `LibraryFileOrganizer.kt` | Queue scheduling & Wi-Fi enforcement, foreground notification service, `.part` download staging + stream probing, JAudioTagger embedding, SAF/app-storage I/O with mutex-protected `.m3u8` writes, verify-then-delete library organizer |
| `player/` | `MediaPlaybackController.kt`, `PlaybackService.kt` | Media3 `MediaSessionService` & `MediaController` wrapper, custom `ACTION_SET_SKIP_SILENCE` command, decoupled `positionMs` ticker, main-thread enforcement |
| `ui/` | `theme/Theme.kt`, `viewmodel/MainViewModel.kt`, `components/*`, `screens/*` | Material 3 theme & system bar contrast sync, `StateFlow` state container, `SearchScreen`, `QueueScreen`, `LibraryScreen`, `SettingsScreen`, `MiniPlayerBar`, `FullPlayerSheet`, `AlternateSourceSheet` |

---

## Core Data Flows

### 1. Artwork Upgrade & Embedding Pipeline
1. Providers parse metadata and pass cover URLs through `ArtworkUrlUpgrader`:
   - **Gaana:** Checks `playlist` cover, safely reads `custom_artworks` (`JSONObject` size map vs. string), prefers `artwork_web` → `artwork_large` → `artwork`, upgrades `http://` → `https://` and `_80x80_` / `_110x110_` / `_175x175_` / `size_s_` / `size_m_` / `_m.jpg`.
   - **YouTube Music:** Picks largest InnerTube thumbnail (`width * height`) and rewrites `lh3`/`yt3` URLs to `=w1080-h1080-l90-rj`; prefers `maxres` → `standard` → `high` in Data API; runs cached `HEAD` fallback (`maxresdefault.jpg` → `sddefault.jpg` → `hqdefault.jpg`) on `resolveUrl` via `ConcurrentHashMap`.
   - **JioSaavn:** Trims and upgrades `50x50`–`250x250` → `500x500`.
   - **SoundCloud:** Rejects literal `"null"` strings and upgrades `-large`/`-small`/`-t300x300` → `-t500x500`.
2. `StreamingDownloader` fetches cover art over `HttpClientProvider.imageClient` (after `UrlUtils.isSafeHttpsUrl`) with a 4 MB byte cap and scales embedded art via `ArtworkUrlUpgrader.scaleCoverArtForTagging(..., maxDim = 1000, jpegQuality = 85)`.
3. UI (`AlbumArtThumb`) and `MediaPlaybackController` accept `https://`, `content://`, and `file://` URIs via `ArtworkUrlUpgrader.isRenderableArtworkUri`.

### 2. Download Queue & File Organization
1. `DownloadEngine` atomically transitions dispatched tracks to `RESOLVING` under `stateMutex` and exposes `activeTrackIds`.
2. `NetworkObserver` requires both `NET_CAPABILITY_INTERNET` and `NET_CAPABILITY_VALIDATED`; Wi-Fi-only mode pauses/re-queues transfers when unmetered status drops and auto-resumes when restored.
3. `StreamingDownloader` checks `DuplicatePolicy.SKIP`, probes streams (`HEAD` / `Range: bytes=0-0`, accepting HTTP `200`/`206`), writes to `<id>.<ext>.part`, promotes to final temp file before tagging, embeds tags + scaled cover + lyrics, resolves target folder/filename via `UrlUtils.resolveOrganizedPath`, writes audio and optional `.lrc` sidecar, updates `.m3u8` under a `Mutex`, and inserts Room records (`lyricsUri`, `folderUri`, `playlistName`, `isAlbumTrack`).
4. `LibraryFileOrganizer` migrates existing tracks to match the active `FileOrganizationMode` using verify-then-delete (copy-only fallback if source deletion is restricted), skipping both `activeDownloadIds` and the currently playing URI.

### 3. Room Schema v1 → v2
Schema JSON is exported to `app/schemas/com.example.data.db.AppDatabase/`.

`AppDatabase.MIGRATION_1_2` adds four non-null `TEXT`/`INTEGER` columns with safe defaults to `local_audio_items` without dropping user records:
- `lyricsUri TEXT NOT NULL DEFAULT ''`
- `folderUri TEXT NOT NULL DEFAULT ''`
- `playlistName TEXT NOT NULL DEFAULT ''`
- `isAlbumTrack INTEGER NOT NULL DEFAULT 0`

### 4. Media3 Threading & Custom Commands
- All `MediaController` reads and writes execute on the main/application thread (`Dispatchers.Main.immediate`).
- `positionMs: StateFlow<Long>` is decoupled from the full `PlaybackState` snapshot and only ticks while `isPlaying == true`, preventing full-screen recompositions.
- `PlaybackService` explicitly whitelists `ACTION_SET_SKIP_SILENCE` in `MediaSession.Callback.onConnect()`.
- `MediaPlaybackController.handleDeletedTracks()` skips or removes deleted items safely; `dismissPlayer()` stops playback, clears items, and resets `positionMs` and `pauseAfterCurrentTrack`.

---

## Security Model
- **Zero-Credential Image Requests:** `HttpClientProvider.imageClient` shares the OkHttp `ConnectionPool` and `Dispatcher` via `newBuilder()` with provider auth/header interceptors stripped.
- **SSRF Protection:** `UrlUtils.isSafeHttpsUrl()` enforces HTTPS and blocks `localhost`, `*.localhost`, `0.0.0.0`, `127.0.0.0/8`, RFC1918 private ranges, `169.254.0.0/16`, and IPv6 loopback/link-local/ULA (`::1`, `0:0:0:0:0:0:0:1`, `fe80:`, `fc`, `fd`).
- **Encrypted Credentials:** Provider keys entered in Settings are encrypted with Android Keystore AES-GCM in `SettingsRepository`. Failures surface via `credentialSaveError` instead of silently desyncing memory and disk.
- **Minimal Permissions:** No `READ_EXTERNAL_STORAGE` / `READ_MEDIA_IMAGES` / `READ_MEDIA_VIDEO`. All user folder access goes through SAF.
- **Temp Cache Safety:** `StorageUtils.clearAllCaches(context, protectActiveDownloads = true)` preserves active `.part` files during cleanup.

---

## Serialization & R8
- Every Moshi model uses `@JsonClass(generateAdapter = true)` with KSP codegen (`ksp(libs.moshi.kotlin.codegen)`).
- Reflection-based `moshi-kotlin` is intentionally commented out in `app/build.gradle.kts` to eliminate `kotlin-reflect` overhead.
- `app/proguard-rules.pro` keeps generated Moshi adapters, Room DAOs/entities, JAudioTagger, OkHttp, Coil, Media3, and `BuildConfig`.
