<p align="center">
  <img src="design/branding/melodee-circular-badge-1024.png" alt="Melodee circular badge logo" width="144">
</p>

<h1 align="center">Melodee for Android</h1>

<p align="center">
  A greenfield native Android and Android Auto streaming client for <a href="https://github.com/melodee-project/melodee">Melodee</a>, built with Kotlin, Jetpack Compose, and Media3.
</p>

<p align="center">
  <a href="https://github.com/melodee-project/melodee-android-app/actions/workflows/android.yml"><img src="https://github.com/melodee-project/melodee-android-app/actions/workflows/android.yml/badge.svg?branch=main" alt="Android CI build"></a>
  <a href="https://github.com/melodee-project/melodee-android-app/releases/latest"><img src="https://img.shields.io/github/v/release/melodee-project/melodee-android-app" alt="Latest release"></a>
  <a href="app/build.gradle.kts"><img src="https://img.shields.io/badge/Android-10%2B%20(API%2029%E2%80%9337)-3DDC84?logo=android&logoColor=white" alt="Android 10+ (API 29-37)"></a>
  <a href="gradle/libs.versions.toml"><img src="https://img.shields.io/badge/Kotlin-2.5-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin 2.5"></a>
  <a href="gradle/libs.versions.toml"><img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white" alt="Jetpack Compose Material 3"></a>
  <a href="docs/api/README.md"><img src="https://img.shields.io/badge/Melodee%20API-v1%20(OpenAPI%201.21.0)-8B5CF6" alt="Melodee API v1 OpenAPI 1.21.0"></a>
</p>

<p align="center">
  <a href="#features">Features</a> ·
  <a href="#install">Install</a> ·
  <a href="#server-prerequisites">Server setup</a> ·
  <a href="#android-auto">Android Auto</a> ·
  <a href="#voice">Voice</a> ·
  <a href="#architecture">Architecture</a> ·
  <a href="#development">Development</a> ·
  <a href="#documentation">Docs</a>
</p>

---

**Melodee** is a calm, artwork-led native Android music player designed to work seamlessly on your phone and in your car. Phone UI, lock-screen controls, and Android Auto all operate one service-owned Media3 `ExoPlayer` and authoritative queue.

> [!IMPORTANT]
> **Streaming-only & authentication required.** There is no offline library, demo catalog, or user-managed download feature. On first launch, Melodee requires signing in to a Melodee server via browser device approval. Temporary, bounded, account-scoped audio caching is used solely for uninterrupted playback.

## Status

- **API contract:** Native Melodee API v1, targeting the released **OpenAPI 1.21.0** artifact (tag `v1.21.0`, commit `fea717a`; 320 paths / 390 operations / 528 schemas; additive admin-only artist-alias delta over 1.20.2). The previous client targets were 1.20.2, 1.17.0 and an unreleased 1.17.0-based candidate; the 1.9.0, 1.6.0 and 1.3.0 baselines remain in the contract history. Custom page limits are bounded by the server's advertised capabilities, and Android Auto composes server pages into full numeric pages.
- **Verified:** Deterministic fixture tests, JVM unit tests (`:core:test` + `:app:testDebugUnitTest`), Android Lint, signed release APK verification, live dev-stack and live-account phone playback/play-reporting (Galaxy S22, 2026-12-13), Android Auto projection via DHU 2.0 (Android Auto 18.1), and direct `MEDIA_PLAY_FROM_SEARCH` phone voice dispatch on the attached Galaxy S22. The 1.17.0 catalog additions, the 1.18.0 released mix/count/presence capabilities, and the 1.20.2 configurable-pagination behavior are unit/MockWebServer tested. The final **44-test instrumentation suite passed over USB** on a Samsung SM-S901U1 (Galaxy S22), Android 16, and the installed debug build cold-launched to the signed-out sign-in screen.
- **Not yet qualified:** Authorised production deployment, live-server qualification of the 1.17.0/1.18.0/1.20.2 changes (including a lowered page maximum and a live account), live 1,200-Track favorites paging, a release-mode large-queue frame-time benchmark, physical vehicle road testing, multi-hour soak/dead-zone endurance, Google Play Store publication, actual Assistant NLU routing, Gemini phone playback (known unsupported) and vehicle voice. See [VALIDATION.md](VALIDATION.md) for exact evidence and fixture/device boundaries.
- **Release:** `2027.01.1` signed sideload APK, published from tag `v2027.01.1`; see [GitHub Releases](https://github.com/melodee-project/melodee-android-app/releases). Carries Android 17 `ACCESS_LOCAL_NETWORK` support, the profile avatar query-parameter `401` fix, the `robolectric 4.19` test upgrade, and the OpenAPI 1.21.0 contract target.

## Features

### Listening & browsing
- **Phone navigation:** Clean dark Material 3 UI with **Home**, **Search**, **Library**, and **Settings** (no separate Car tab).
- **Home dashboard:** Featured album, **Shuffle mix** (`GET /api/v1/tracks/random`), **At a glance** server catalog / 30-day listening / library totals with explicit no-cache refresh, playlists, and recently played tracks. The service owns continuation beyond the first page. Favorites always continue: confirmed seeded paging uses the server cursor, filter-only servers use favorite-only random batches, and older servers use the canonical favorites cursor; a failed cold-start capability probe never falls back to 100 Tracks. The mix ends at source exhaustion rather than inventing repeats.
- **Catalog & discovery:** Opaque cursor-paged Artists, Releases, Tracks, Playlists, Favorites, and per-type debounced Search with superseded-request cancellation. Search section headers show complete server match totals when the server publishes them. The client honors a deployment's advertised page-size maximum: phone and cursor feeds continue through the server cursor, while Android Auto composes smaller server pages into full logical pages.
- **Server-aware sorting:** Library → Albums offers Title, Artist, Year and Recently added, and Artists offers Name and Recently added, on servers version 1.15.0 or newer. The historical order remains the default and changing sort starts a new cursor chain.
- **Rich detail views:** Artist Detail with **Related artists** (`GET /api/v1/artists/{artist_id}/relationships`, graceful 404 fallback on pre-1.6.0 servers), Release Detail with server-provided track count and runtime (partial runtimes marked with `+`), and Playlist Detail preserving entry order and duplicate tracks. Release rows and their detail tracks with `hasPrimaryArtwork=false` use the bundled placeholder without an unnecessary artwork request.
- **Listener state:** Track, Artist, and Release favorites (hearts), 1–5 star ratings, dislikes, and pins from embedded detail state, with instant in-place updates. Account and reload generations prevent stale listener overrides after a refresh or account switch.
- **Truthful dynamic counts:** Library playlist rows request list-level counts on capable servers instead of opening evaluation sessions; unknown counts stay nonnumeric, confirmed zero is “No matches”, and stale values are cleared after listener changes.

### Playback, caching & reporting
- **Single player authority:** One service-owned Media3 `ExoPlayer` and `MediaLibrarySession` shared across phone, notification, and Android Auto.
- **Direct authenticated streaming:** Per-connection bearer resolution on `GET /api/v1/tracks/{id}/stream`, `Range`/`If-Range` ETag validation, `416` asset-change handling, `401` single-flight recovery, and content-addressed cache keys. A bounded service-owned recovery policy reloads an asset change once, retries transient failures with backoff/connectivity waiting, auto-skips permanently bad Tracks with a five-failure cap, and stops on authentication errors or when user pause/stop/seek wins.
- **Context-aware prefetch:** Targets remaining album tracks in playback order (including shuffled traversal order) and uses a bounded rolling window for large playlists, bounded by a shared temporary disk cache. The current Track streams through the shared cache and is never a competing speculative download.
- **Durable queue & play reporting:** Account-scoped Room queue/position/shuffle restoration uses one state row plus one row per entry, so a 1,200-Track queue is not one CursorWindow-sized JSON blob; migration reads the legacy snapshot once. Position checkpoints are off-main and periodic, not a two-second full rewrite. The idempotent play outbox (`POST /api/v1/plays`) retains single-flight flushing and exponential backoff. On capable servers the service also reports explicit occurrence presence so Admin Now Playing follows cached/prefetched playback and shows the scrobble threshold without creating a second play.

### Authentication & security
- **Browser device authorization:** Public client `melodee-android` with least-privilege scopes; the app never collects your password or sees browser cookies.
- **Encrypted atomic storage:** Keystore-backed AES-256-GCM credential storage in no-backup app storage with full cloud-backup/device-transfer exclusion.
- **Strict origin boundaries:** Bearer headers are attached only to same-origin API and artwork requests; HTTP redirects are never followed.

### Voice

- **Classic Assistant media requests:** `actions.intent.PLAY_MEDIA` App Actions plus a headless `MEDIA_PLAY_FROM_SEARCH` dispatcher, resolving title/artist/album/playlist slots through the server's filtered catalog reads and starting the song's album queue.
- **Favorites by voice:** "play my favorites" or "play my liked songs" starts the same randomized, dislike-filtered favorites mix as Home's Favorites shuffle.
- **Assistant boundary:** Gemini on the phone does not read App Actions and routes media only to its Google-side partner list; Android Auto voice and system transport controls use the media session. See [ADR-0016](docs/adr/0016-phone-voice-playback.md).

## Install

Signed sideload APKs are built from version tags by [`.github/workflows/release.yml`](.github/workflows/release.yml) and published on [GitHub Releases](https://github.com/melodee-project/melodee-android-app/releases).

1. On an **Android 10 (API 29) or newer** device, open the [latest release](https://github.com/melodee-project/melodee-android-app/releases/latest).
2. Download `melodee-<version>.apk` (and optionally `SHA256SUMS` to verify integrity with `sha256sum -c SHA256SUMS`).
3. Allow installing unknown apps if prompted, open the APK, and tap **Install**—or install via ADB:
   ```bash
   adb install melodee-<version>.apk
   ```
4. Launch **Melodee**, enter your server's `https://` origin, and approve the device code in your browser.

All releases are signed with the same project sideload key so future updates install in place without losing settings or queue state. See [docs/RELEASING.md](docs/RELEASING.md) for signing fingerprint verification and maintainer steps.

## Server prerequisites

Melodee for Android is a **public** device-authorization client (`melodee-android`) with no embedded secret. Your Melodee server must:

1. Register `melodee-android` in `MELODEE_DEVICE_CLIENT_IDS` (note that setting this variable replaces the defaults `melodee-cli,meloamp`):
   ```bash
   MELODEE_DEVICE_CLIENT_IDS=melodee-cli,meloamp,melodee-android
   ```
2. Serve the Auth UI device approval page at `{MELODEE_PUBLIC_BASE_URL}/auth/device`.
3. Permit the five least-privilege scopes requested by the app:
   `catalog.read`, `catalog.favorite.write`, `listener.read`, `listener.write`, `playback.report`.

The issued device credential has a **30-day absolute lifetime** and is intentionally non-renewable; when it expires, Melodee prompts you to approve the device again ([ADR-0014](docs/adr/0014-native-api-v1-device-authorization.md)).

### Verify a server before connecting

Run the read-only smoke script (never mints or rotates credentials, never prints tokens):

```bash
MELODEE_BASE_URL=https://music.example.com \
  python3 scripts/melodee_prod_smoke.py

# With an out-of-band device token (never commit tokens):
MELODEE_BASE_URL=https://music.example.com MELODEE_DEVICE_TOKEN='...' \
  python3 scripts/melodee_prod_smoke.py --authenticated
```

## Android Auto

`PlaybackService` extends Media3 `MediaLibraryService`, exposing **Home**, **Library**, **Playlists**, and **Favorites** roots over the same media session and queue as the phone UI. Android Auto's page-number requests are bridged onto Melodee's opaque server cursors without fetching the whole library.

- **Verified:** Desktop Head Unit (DHU 2.0) on a Pixel 9 Pro XL with Android Auto 18.1 (browse, search, queue, and transport).
- **Remaining:** Physical-vehicle qualification. Follow Google's [Desktop Head Unit setup](https://developer.android.com/training/cars/testing/dhu) when testing changes.

## Voice

The supported phone phrase is:

> **"Hey Google, play Rosalinda's Eyes by Billy Joel on Melodee"**

The app also accepts a title alone, an album, an artist, a playlist, and **"play my
favorites"** / **"play my liked songs"**. Favorites use the canonical favorites page, remove
disliked tracks through the account listener index, shuffle the bounded page and start a
`RADIO` queue — the same behavior as Home → **Shuffle mix → Your favorites**.

**Assistant surface matters.** This is the classic Google Assistant App Actions path.
Gemini replaced the classic Assistant on Android phones in September 2026 and does not read
App Actions; its phone media routing is a Google-side partner list an app cannot join from
its manifest. "Ask Melodee to play…" was the older conversational-action invocation and is
not the media phrase. On a Gemini-only phone, use Android Auto voice or the media session's
transport controls. App Actions registration is Google-side and best-effort; a sideloaded
build may not be indexed until a Play-published build is registered. On a classic-Assistant
phone, set **Google app → profile → Settings → Google Assistant → Music** to **Melodee**
(or **No default provider**) so a partner default does not pre-empt the request. See
[ADR-0016](docs/adr/0016-phone-voice-playback.md).

To exercise the same service path without Assistant:

```bash
adb shell "am start -a android.media.action.MEDIA_PLAY_FROM_SEARCH \
  -n org.melodee.android/.VoicePlayDispatchActivity \
  --es query 'Rosalindas Eyes by Billy Joel'"
```

A signed-in session is required. Unknown media fails without changing the current queue,
and the app never plays an external media URI submitted by a controller.

## Architecture

```mermaid
flowchart TD
    Phone["Phone Compose UI (MediaController)"] --> Session["MediaLibrarySession (PlaybackService)"]
    Auto["Android Auto Host"] --> Session
    System["System Media Controls"] --> Session
    Session --> Player["Service-owned ExoPlayer"]
    Session --> Catalog["LiveMusicCatalog (Bounded LRU + Cursor Bridge)"]
    Session --> Prefetch["PrefetchPlanner and PrefetchExecutor"]
    Session --> Reporter["PlayReporter (Room Outbox)"]
    Player --> Cache["Shared AudioCache (SimpleCache + MelodeeStreamDataSource)"]
    Prefetch --> Cache
    Cache --> Auth["LiveSessionManager and SessionCoordinator (KeystoreSessionStore)"]
    Catalog --> Auth
    Reporter --> Auth
    Auth --> API["MelodeeApi (OkHttp + kotlinx.serialization)"]
```

### Repository layout

```text
app/                  Android app: Compose UI, Media3 service, Room/DataStore, live API & cache
core/                 Pure-Kotlin auth coordinator, cursor pager, prefetch planner & stream policy
gradle/               Gradle 9.9.4 wrapper and pinned version catalog (libs.versions.toml)
docs/adr/             Architecture Decision Records (ADR-0001 through ADR-0019)
docs/api/             Vendored OpenAPI 1.21.0 contract, contract summary, migration matrix & fixtures
docs/design/          Design system tokens and screen UX specifications
design/               Official branding assets and reference notes
scripts/              Read-only server smoke script and test audio fixture generator
```

### Key source entry points

- [PlaybackService.kt](app/src/main/java/org/melodee/android/playback/PlaybackService.kt) — sole `ExoPlayer`/`MediaLibrarySession` owner, Android Auto browse/search, play sampling, and queue restoration.
- [PlayerViewModel.kt](app/src/main/java/org/melodee/android/playback/PlayerViewModel.kt) — `MediaController` state, cursor-paged library, search, detail screens, and stats refresh.
- [LiveMusicCatalog.kt](app/src/main/java/org/melodee/android/catalog/LiveMusicCatalog.kt) — authenticated catalog, bounded LRU caches, and Android Auto cursor→page bridge.
- [MelodeeApi.kt](app/src/main/java/org/melodee/android/live/api/MelodeeApi.kt) — typed OkHttp client for native Melodee API v1 (1.21.0 target with older-server fallbacks).
- [LiveSessionManager.kt](app/src/main/java/org/melodee/android/live/auth/LiveSessionManager.kt) & [KeystoreSessionStore.kt](app/src/main/java/org/melodee/android/live/auth/KeystoreSessionStore.kt) — device-authorization flow and encrypted atomic credential store.
- [MelodeeStreamDataSource.kt](app/src/main/java/org/melodee/android/live/cache/MelodeeStreamDataSource.kt) & [AudioCache.kt](app/src/main/java/org/melodee/android/live/cache/AudioCache.kt) — per-connection credentialed streaming, `401`/`416` handling, and shared bounded cache.
- [SessionCoordinator.kt](core/src/main/kotlin/org/melodee/core/auth/SessionCoordinator.kt) & [PrefetchPlanner.kt](core/src/main/kotlin/org/melodee/core/cache/PrefetchPlanner.kt) — Android-independent `:core` policy modules.
- [VoicePlayDispatchActivity.kt](app/src/main/java/org/melodee/android/VoicePlayDispatchActivity.kt) & [VoicePlaybackResolver.kt](app/src/main/java/org/melodee/android/catalog/VoicePlaybackResolver.kt) — App Actions/Assistant dispatch and bounded voice-to-queue resolution.

## Development

### Prerequisites

| Tool | Requirement |
|---|---|
| Android Studio | **Rabbit 2 (2026.2.2)** or newer (for AGP 9.5) |
| JDK | **JDK 21** (required to run Gradle; bytecode target 17) |
| Android SDK | **Platform 37.1** and **Build Tools 36.0.0** (min API 29) |
| Gradle | **9.9.4** via checked-in `./gradlew` wrapper |

### Open in Android Studio

1. Open the repository root containing `settings.gradle.kts` (not `app/`).
2. Configure Gradle to use **JDK 21** and ensure Android SDK Platform 37.1 is installed.
3. Select the **app** run configuration and run on an **API 29–37** emulator or device.

### Command-line build & test

```bash
# Run all pure-Kotlin and Android JVM unit tests, lint, and build debug APK
./gradlew :core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug

# Assemble minified release APK (unsigned locally unless signing env vars are set)
./gradlew :app:assembleRelease

# Run instrumentation tests on a connected emulator or device
./gradlew :app:connectedDebugAndroidTest
```

On Windows, use `gradlew.bat` instead of `./gradlew`.

### Stack & toolchain

| Layer | Technology |
|---|---|
| Language & build | Kotlin 2.5.0, AGP 9.5.3 (built-in Kotlin), Gradle 9.9.4, KSP 2.3.16 ([ADR-0010](docs/adr/0010-modern-build-toolchain.md)) |
| UI | Jetpack Compose (BOM 2026.12.00), Material 3, Navigation Compose 2.10.2, Coil 3.7.0 |
| Media | AndroidX Media3 1.11.2 (`ExoPlayer`, `MediaLibrarySession`, `SimpleCache`) |
| Networking & data | Typed OkHttp 5.5.1, `kotlinx.serialization` 1.13.0, Room 2.8.5, DataStore 1.3.0, Coroutines 1.11.0 |

Exact pinned versions live in [gradle/libs.versions.toml](gradle/libs.versions.toml).

## Documentation

- [CHANGELOG.md](CHANGELOG.md) — CalVer release history (`YYYY.MM.MICRO`)
- [PRD.md](PRD.md) — Product requirements and acceptance scenarios
- [SPEC.md](SPEC.md) — Technical architecture and subsystem contracts
- [IMPLEMENTATION.md](IMPLEMENTATION.md) — Phased implementation status
- [VALIDATION.md](VALIDATION.md) — Executed verification commands and evidence
- [docs/RELEASING.md](docs/RELEASING.md) — Signed sideload release and verification guide
- [docs/api/README.md](docs/api/README.md) — OpenAPI 1.21.0 provenance, [CONTRACT.md](docs/api/CONTRACT.md), and [MIGRATION-MATRIX.md](docs/api/MIGRATION-MATRIX.md)
- [docs/adr/README.md](docs/adr/README.md) — Architecture Decision Records
- [docs/design/DESIGN-SYSTEM.md](docs/design/DESIGN-SYSTEM.md) & [docs/design/UX-SPEC.md](docs/design/UX-SPEC.md) — Visual design tokens and UX behavior
- [AGENTS.md](AGENTS.md) — Repository engineering and collaboration rules

## License & notices

[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) records bundled tooling and asset provenance. The project license remains an owner decision (no root `LICENSE` file is currently committed).
