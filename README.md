# SoundVault

SoundVault is a modern, high-contrast native Android music manager, concurrent download queue, metadata tagger, and offline **Media3/ExoPlayer** audio player built with **Kotlin**, **Jetpack Compose**, **Material 3**, **Room**, **OkHttp**, **Coil**, **JAudioTagger**, and the **Storage Access Framework (SAF)**.

Repository: `https://github.com/pravenderrr/soundvault.git`

---

## Features

| Area | Highlights |
| --- | --- |
| **Multi-Provider Discovery & Resolution** | JioSaavn, YouTube Music (InnerTube / Piped / Data API), Gaana, SoundCloud, and Spotify metadata matching with alternate-source swapping |
| **High-Resolution Album Art** | Centralized `ArtworkUrlUpgrader` upgrades HTTP→HTTPS, extracts Gaana `custom_artworks` safely, rewrites JioSaavn (`500x500`), SoundCloud (`t500x500`), GoogleUserContent (`=w1080-h1080-l90-rj`), and cached YouTube `maxresdefault.jpg` → `sddefault.jpg` → `hqdefault.jpg` probes; scales embedded covers to max `1000×1000` JPEG |
| **Concurrent Download Queue** | Foreground-service engine with configurable concurrency, Wi-Fi-only auto-pause/resume, `.part` atomic download staging, `HEAD` / `Range: bytes=0-0` stream probing, `DuplicatePolicy.SKIP`, and grouped error filtering with one-tap source swapping |
| **File Organizer & SAF Storage** | Supports `PLAYLIST_OR_SINGLE` (default: `Playlists/`, `Albums/`, `Singles/`), `SINGLE_FLAT`, `ARTIST_ALBUM`, and `CUSTOM_TEMPLATE` (`{playlist}`, `{artist}`, `{album}`, `{title}`, `{track_num}`, `{year}`) with live previews, SAF health badge, Open Folder intent, Reset to App Storage, and safe verify-then-delete library migration |
| **Offline Metadata & Lyrics** | Embeds ID3/MP4 tags, resized cover art, and `.lrc` lyrics via JAudioTagger; exports `.m3u8` playlists safely with mutex locking and exact-line deduplication |
| **Offline Media3 Player** | `MediaSessionService` background playback, custom `ACTION_SET_SKIP_SILENCE` session command, podcast playback speed, sleep timer, chapter & synced-lyrics auto-scroll sheets, decoupled position ticks, and safe delete handling |
| **Security & Reliability** | Android Keystore-encrypted credential storage with surfaced save errors, strict SSRF host blocking (private IPv4, loopback, link-local, IPv6), interceptor-free Coil/artwork `OkHttpClient`, `.part`-safe cache cleaner, DataStore + JSON backup/restore |
| **Release Hardening** | Full R8 minification & resource shrinking (`isMinifyEnabled = true`, `isShrinkResources = true`), KSP-generated Moshi adapters (no `kotlin-reflect`), exported Room schema v2 with explicit `MIGRATION_1_2` |

---

## Architecture

```mermaid
flowchart TD
    UI[Jetpack Compose UI<br/>Search · Queue · Library · Settings] --> VM[MainViewModel]
    VM --> PC[ProviderCoordinator<br/>JioSaavn · YTM · Gaana · SoundCloud · Spotify]
    VM --> DE[DownloadEngine &<br/>DownloadForegroundService]
    VM --> ORG[LibraryFileOrganizer]
    VM --> MPC[MediaPlaybackController<br/>Media3 MediaController]
    PC --> AU[ArtworkUrlUpgrader]
    PC --> HCP[HttpClientProvider<br/>apiClient / streamClient / imageClient]
    DE --> SD[StreamingDownloader]
    SD --> AT[AudioTagger<br/>JAudioTagger]
    SD --> SAF[SafStorageHelper<br/>SAF & App Storage]
    ORG --> SAF
    DE --> DB[(Room AppDatabase v2)]
    ORG --> DB
    VM --> DB
    VM --> SR[SettingsRepository<br/>DataStore + Android Keystore]
    MPC --> PS[PlaybackService<br/>MediaSessionService / ExoPlayer]
```

See [ARCHITECTURE.md](ARCHITECTURE.md) for the complete package map, schema migration details, and threading/security model.

---

## Prerequisites

- **Android Studio** (latest stable supporting AGP `9.1.1`)
- **JDK 17** or **JDK 21** (compilation targets Java 11 bytecode)
- **Android SDK** with `compileSdk 37` (`targetSdk 37`, `minSdk 24`)
- No external API keys are required to compile or run core JioSaavn/Piped/InnerTube flows.

---

## Configuration & Optional API Keys

Optional provider credentials can be configured dynamically inside **Settings** (encrypted with Android Keystore) or pre-seeded at build time via `.env` (managed by the Secrets Gradle Plugin):

| Key | Purpose | Required |
| --- | --- | --- |
| `SPOTIFY_CLIENT_ID` / `SPOTIFY_CLIENT_SECRET` | Spotify catalog metadata & playlist import | Optional |
| `YOUTUBE_API_KEY` | YouTube Data API v3 search fallback | Optional |
| `SOUNDCLOUD_CLIENT_ID` / `SOUNDCLOUD_ALT_CLIENT_ID` | SoundCloud API requests | Optional |
| `GAANA_TOKEN` | Authenticated Gaana requests | Optional |
| `ANALYTICS_APP_KEY` | Optional endpoint key placeholder | Optional |

1. Copy `.env.example` to `.env` (git-ignored) and uncomment only the keys you want to inject into `BuildConfig`.
2. See `local.properties.example` for SDK path notes (do **not** put API keys in `local.properties`).

---

## Build, Test & Verify Commands

```bash
# Run pure JVM unit tests + Robolectric tests (Room migration, File Organizer, cache safety, Media3)
./gradlew :app:testDebugUnitTest

# Assemble debug APK
./gradlew :app:assembleDebug

# Validate R8 minification, ProGuard rules, and Moshi KSP codegen
./gradlew :app:minifyReleaseWithR8

# Assemble signed release APK (requires KEYSTORE_PATH, STORE_PASSWORD, KEY_PASSWORD env vars)
./gradlew :app:assembleRelease
```

---

## Troubleshooting

- **`google-services.json` warning during build:** Expected when Firebase isn't used locally (`missingGoogleServicesStrategy = WARN`). Builds continue cleanly.
- **SAF folder permission lost after reboot:** Open **Settings → Storage & File Organizer**. The SAF health badge detects revoked permissions and lets you re-pick a folder or tap **Reset to App Storage**.
- **Low-resolution album art from older history items:** New searches and downloads automatically run through `ArtworkUrlUpgrader` to prefer high-res HTTPS covers.
- **Release signing errors:** `signingConfigs.release` reads `KEYSTORE_PATH`, `STORE_PASSWORD`, and `KEY_PASSWORD` from environment variables. Use `:app:minifyReleaseWithR8` to verify R8 rules without a release keystore.
- **`debug.keystore not found` on a fresh clone:** `debug.keystore` is git-ignored. Generate a local debug keystore once before running `:app:assembleDebug`:
  ```bash
  keytool -genkeypair -keystore debug.keystore -storetype JKS -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
  ```

For a clean machine setup guide, see [REBUILD_FROM_SCRATCH.md](REBUILD_FROM_SCRATCH.md).
