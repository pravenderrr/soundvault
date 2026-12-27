# Rebuild SoundVault from Scratch

Follow these steps to clone, configure, test, and build **SoundVault** on a clean machine.

## 1. Clone the Repository

```bash
git clone https://github.com/pravenderrr/soundvault.git
cd soundvault
```

## 2. Verify Toolchain

- **JDK:** 17 or 21 (`java -version`)
- **Android SDK:** Installed with Platform API 37 and Build-Tools 37+
- **Environment:** Set `ANDROID_HOME` (or let Android Studio generate `local.properties` automatically; never commit `local.properties`).

## 3. Optional Environment Variables (`.env`)

SoundVault compiles and runs without any API keys. To pre-seed optional provider credentials into `BuildConfig`:

```bash
cp .env.example .env
# Edit .env and uncomment only the optional keys you want to inject
```

Alternatively, enter provider keys at runtime inside the app under **Settings**, where they are encrypted with the Android Keystore.

## 4. Run Unit & Robolectric Tests

```bash
./gradlew :app:testDebugUnitTest
```

This executes:
- Pure JVM unit tests (`ExampleUnitTest.kt`): SSRF guards, `FileOrganizationMode` path resolution, `ArtworkUrlUpgrader` normalization.
- Robolectric SDK 36 tests (`ExampleRobolectricTest.kt`, `SoundVaultPhase2And3Test.kt`, `SoundVaultPhase4And5Test.kt`): Room `MIGRATION_1_2`, `LibraryFileOrganizer` active download & playback guards, `.part`-safe cache clearing, Gaana `custom_artworks` JSON parsing, `MediaPlaybackController` state transitions, provider & backup tests.

## 5. Build Debug APK

Because `debug.keystore` is git-ignored, generate one once on a fresh clone:

```bash
keytool -genkeypair -keystore debug.keystore -storetype JKS \
  -storepass android -alias androiddebugkey -keypass android \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -dname "CN=Android Debug,O=Android,C=US"
```

Then assemble the debug APK:

```bash
./gradlew :app:assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`

## 6. Validate R8 Minification & ProGuard Rules

Verify full R8 shrinking, resource shrinking, and KSP Moshi adapters without needing a production keystore:

```bash
./gradlew :app:minifyReleaseWithR8
```

## 7. Build Signed Release APK (Production)

Supply your upload keystore through environment variables (never commit `.jks`/`.keystore` files):

```bash
export KEYSTORE_PATH=/path/to/my-upload-key.jks
export STORE_PASSWORD=your_store_password
export KEY_PASSWORD=your_key_password

./gradlew :app:assembleRelease
```

Output: `app/build/outputs/apk/release/app-release.apk`

## 8. Key Files to Know When Extending

- `gradle/libs.versions.toml` — Central dependency version catalog (`agp 9.1.1`, `kotlin 2.4.21`, `moshi 1.15.2`, `room 2.7.0`, `media3 1.5.1`).
- `app/build.gradle.kts` — Single-module Gradle config, Secrets Gradle Plugin (`.env` / `.env.example`), KSP Room schema location, R8 release settings.
- `app/proguard-rules.pro` — Keep rules for Moshi codegen, Room, JAudioTagger, OkHttp, Coil, Media3, and `BuildConfig`.
- `app/schemas/` — Exported Room schema JSON snapshots for verifying future migrations.
- `.github/workflows/android-ci.yml` — Automated CI workflow running unit/Robolectric tests and debug assembly on push/PR.
