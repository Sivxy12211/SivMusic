# SivMusic for Android

Native Kotlin + Jetpack Compose client that brings the desktop SivMusic experience to Android with a single `app` module, Media3 playback, and local-first data. The desktop app in the repository root is unchanged.

**No mini player ships in Android.** Now Playing is a full-screen destination only, and the bottom navigation has exactly three destinations: Home, Search, and Library.

## Build

Requirements: JDK 17 or newer and an Android SDK with the API 37.1 platform (`compileSdk = 37`, `compileSdkMinor = 1`).

```powershell
cd SivMusic\android
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:assembleRelease
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug
```

- Debug APK: `app\build\outputs\apk\debug\app-debug.apk`
- Release APK (R8 minified, resources shrunk): `app\build\outputs\apk\release\app-release.apk` when release signing is configured, otherwise `app-release-unsigned.apk`.
- Release signing: create `keystore.properties` in this directory with `storeFile`, `storePassword`, `keyAlias`, and `keyPassword`. The file is gitignored, so keys and passwords are never committed; without it the release build stays unsigned.
- `local.properties` holds the machine-local SDK path and should not be committed.

Toolchain: AGP 9.3.1, Kotlin 2.5.0 with the Compose compiler plugin, Compose BOM 2026.12.00, Media3 1.11.2, Navigation Compose 2.10.2, OkHttp 5.5.1, Coil 3.7.0, Kotlin coroutines 1.11.0, minSdk 24, targetSdk 37, Java 17 bytecode with core library desugaring.

## Architecture

- One `app` module, package `com.sivmusic.android`.
- Manual dependency injection through `AppContainer` in `SivApp.kt` and the `LocalContainer` composition local. No Hilt, no KSP, no Room.
- Local library, playlists, history, stats, smart mixes, and settings live in platform `SQLiteOpenHelper` (`SivDatabase`, `LibraryStore`) with a handwritten DAO. JSON parsing uses `org.json`.
- Network browsing and search use anonymous InnerTube clients whose configuration is bundled in `assets/clients.json` and read through `ClientRegistry`. No account sign-in, cookies, or OAuth.
- Playback uses ExoPlayer through `PlaybackService` (a Media3 `MediaSessionService`) with a foreground playback notification. `PlayerController` owns the queue, shuffle, repeat, radio/autoplay, skip accounting, and the equalizer processor.
- Streaming resolution is separated into `TrackResolver`; audio is fetched over OkHttp with the app's HTTP client.
- Listen Together is a WebSocket room client (`ListenTogetherClient`) with JSON message codes in `ListenCodec`; it has no dependency on the desktop Rust sync server beyond the wire protocol.
- UI: Compose screens under `ui/screens/`, shared components in `ui/components/`, Material 3 theme in `ui/theme/` with semantic tokens, a custom vector icon set (`SivIcons.kt`), and a motion layer (`Motion.kt`) that honors the in-app Reduce motion setting and the system animator scale. `MainActivity` hosts `SivAppRoot` with the Compose Navigation graph.

## Feature matrix

| Area | Status | Notes |
| --- | --- | --- |
| Home | Implemented | Loads YouTube Music home shelves anonymously, with moods and quick picks. |
| Search | Implemented | Search suggestions, songs, albums, artists, playlists; opens directly from deep links and a query argument. |
| Library | Implemented (local) | Saved songs, albums, artists, local playlists, downloads, and local files stored on-device in SQLite. Android is signed out; there is no YouTube account library sync. |
| Album / Artist / Playlist / Mood | Implemented | Anonymous YouTube Music browsing. Album and artist pages are reachable from home, search, and now-playing links. |
| Now Playing | Implemented, full screen only | Artwork, seek, transport, shuffle, repeat, queue access, lyrics, up-next, and song actions. No mini player exists anywhere in the app. |
| Queue | Implemented | Reorder, remove, play next, and jump to a queue item. |
| Lyrics | Implemented | Time-synced lyrics view from the InnerTube next/lyrics response when available, with a plain-text fallback. |
| Equalizer | Implemented | In-app band EQ and presets processed by a Media3 `AudioProcessor` (`EqualizerProcessor`, math in `EqMath`). |
| Downloads | Implemented | Offline audio downloads with progress, cancel and delete, two concurrent transfers, and Settings controls for download quality and Wi-Fi-only downloads. |
| History | Implemented | On-device play history with per-item remove and clear, controlled by the Save history setting, plus a YouTube Music history section that loads anonymously with its own loading, error, and empty states. |
| Local files | Implemented | Scans device audio through MediaStore after `READ_MEDIA_AUDIO` (or `READ_EXTERNAL_STORAGE` on API <= 32), shows embedded artwork, and supports play/queue/remove. |
| Stats | Implemented | Listening time, play counts, unique songs/artists/albums, streaks, top songs/artists/albums/decades/sources, by-hour, by-weekday, and last-30-days charts. |
| Wrapped | Implemented | Year picker, yearly totals, top songs/artists/albums/decade, busiest day, by-month and by-hour charts. |
| Smart mixes | Implemented | Built-in presets (Recent, Most played, Forgotten, Quick, Long, Clean, Offline, Shuffle all), a rule editor over fields/title/artist/album/year/duration/plays/last played/explicit/downloaded, sorting, limits, and saved custom smart playlists. |
| Import | Implemented | Accepts pasted playlist/video links, plain video IDs, M3U, and CSV track lists; resolves up to `MAX_IMPORT_SONGS` (500) tracks and saves them into local playlists. Signed out: playlists are local to the device. |
| Listen Together | Implemented | Create or join a WebSocket room, host approval of joins and suggestions, guest suggestions, guest-playback-control toggle, kick/transfer host, copy room code, sync-to-host, and live room position. |
| Settings | Implemented | Theme mode, five accent presets, dynamic color, reduce motion, low-quality streaming, autoplay, gapless, loudness normalization, crossfade, skip threshold, save history, download quality, Wi-Fi-only downloads, smart-mix management, Listen Together server/name, and equalizer entry. |
| Deep links | Implemented | `https://music.youtube.com`, `https://www.youtube.com`, and `https://youtu.be` links open the app and route to player, playlist, or search; `MEDIA_PLAY_FROM_SEARCH` is also declared. |
| Android Auto / Wear / widgets | Not included | Out of scope for this app. |
| YouTube account features | Not included | No sign-in, account library, uploads, or account-bound recommendations; all remote browsing is anonymous. |
| System share sheet / share targets | Not implemented | External `VIEW` deep links are handled; outgoing share intents are not. |

### Settings that are stored but not applied in this build

These preferences are persisted and shown in Settings, but no playback or UI code reads them yet. They are labeled honestly in Settings:

- **Gapless playback** — stored only; ExoPlayer's own default behavior is unchanged.
- **Crossfade** — stored only; no crossfade mixing is implemented.
- **Hide videos in Now Playing** — stored only; the player still chooses audio/video playback by its normal stream rules.

### Playback notes

- **Loudness normalization** is implemented as attenuation only (gain is never boosted above 0 dB). It does not perform full EBU R128 re-normalization.
- **Autoplay / radio** fetches the next queue from InnerTube when the queue ends and the setting is on.
- **Skip threshold** counts a play or skip in history/stats after the configured number of seconds.
- **Playback mode** is audio-first; Media3 resolves and streams audio formats through the bundled clients.

## Permissions

Declared in `AndroidManifest.xml`:

- `INTERNET`, `ACCESS_NETWORK_STATE` — anonymous YouTube Music browsing, streaming, downloads, Listen Together.
- `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK` — playback service.
- `POST_NOTIFICATIONS` — requested when a queue first starts on Android 13+; denial does not block playback.
- `WAKE_LOCK` — keep playback alive while the screen is off.
- `READ_MEDIA_AUDIO` (Android 13+) / `READ_EXTERNAL_STORAGE` (API <= 32) — local-file scanning only; requested from the Local files screen.

Cleartext HTTP is disabled for app traffic (`usesCleartextTraffic="false"`); Listen Together validates `ws://`/`wss://` server addresses and the app's network security policy applies.

## Privacy

- No analytics, crash reporting, or ads SDKs.
- All library data, history, stats, playlists, downloads, and settings stay in the app's private storage on the device.
- No secrets or API keys are stored in the repository or in bundled assets; the InnerTube client definitions in `assets/clients.json` are public client metadata.

## Verification status

- JVM unit tests live under `app/src/test/java/com/sivmusic/android/` and cover playlist import parsing, smart-mix rules, stats aggregation, equalizer math, Listen Together codec/models/URL normalization/room list bounds, song JSON mapping, download ID validation, InnerTube response size caps, and stream URL scheme validation.
- Last verified with `.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease --console=plain` on Temurin JDK 25.0.5.1: **162 tests, 0 failures, 0 errors, 0 skipped** across 11 test classes (`PlaylistImporterTest` 9, `ListenCodecTest` 36, `ListenInviteTest` 23, `ListenTogetherBoundsTest` 8, `SongJsonTest` 24, `SmartMixesTest` 16, `StatsEngineTest` 17, `EqMathTest` 12, `DownloadManagerTest` 13, `InnerTubeBoundsTest` 2, `TrackResolverUrlTest` 2); lint **0 errors, 0 warnings, 0 hints** (`No issues found`); debug APK **19.8 MB** (20,772,198 bytes, SHA-256 `808A87AFF4CE139B808C35B490C416DBEF49F3A103ADD6F13CCF558F61EE161C`); signed release APK **3.0 MB** (3,169,745 bytes, SHA-256 `41210EEA6729AA5298074FB23550CCE2D6DD9A209C50211B149AADC8B74F455C`), verified with APK Signature Scheme v2 (RSA 4096, certificate DN `CN=SivMusic, OU=Android, O=SivMusic, C=US`) and zipalign. Both APKs report package `com.sivmusic.android`, versionCode 1, versionName 1.0.0, minSdk 24, targetSdk 37. R8 emits non-fatal Kotlin-metadata version warnings during release.
- **Not verified on a physical device or emulator.** No `adb` device and no emulator/AVD were available at verification time. UI behavior, audio output, notification/media-session behavior, local-file scanning with real media, and Listen Together against a live server have not been exercised on-device by this work. Treat the APK as build-verified, not runtime-verified, until it is installed and exercised.
- The desktop SivMusic v1.2.0 app is untouched by Android work (`android/` is self-contained; the root README now documents the Android release alongside the desktop installers).

## Known limitations

- Android is signed out by design; Library is device-local and has no YouTube account sync.
- The UI is English-only. There are no translated string resources for the desktop app's 26 locales.
- Gapless, crossfade, and hide-videos settings are stored but not applied (see above).
- Loudness normalization attenuates only.
- There is no mini player and no Android Auto, widget, or Wear integration.
- No playback progress/queue sync with the desktop app.
