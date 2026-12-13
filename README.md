# Melodee for Android

<img src="design/branding/melodee-circular-badge-1024.png" alt="Melodee circular badge" width="144">

**A greenfield native Android music application with Android Auto built into its architecture.**

The installed app is named **Melodee** and uses the supplied Melodee logo. It implements the
selected dark, artwork-led visual direction with one service-owned Media3 player, Android Auto,
the current native Melodee API v1, secure credential storage and a bounded temporary streaming
cache.

> **Authentication is mandatory.** There is no offline catalog, demo library or download
> feature. On launch the app checks for a saved credential and otherwise presents the Melodee
> sign-in screen. Once signed in, every browsing screen uses the connected server's catalog;
> if the server has no content the app shows an honest empty state.
>
> **Status:** targets the native API v1 contract. The vendored contract is the additive
> **1.9.0** artifact from the clean `melodee-api-1.9` worktree (`d64a6fb`, based on
> `263c110`); prior baselines are 1.6.0 (`3929300`) and 1.3.0 (`9495ab1`). Device
> authorization, cursor catalog/search, direct authenticated streaming, bounded prefetch,
> artwork caching, idempotent play reporting and account-scoped queue persistence are
> implemented and tested against deterministic fixtures. The **2026-12-13 listener/UX
> review** added configurable shuffle mixes, track/release context and covers, favorite
> releases, pinned albums, long-press Track actions, self-avatar plumbing, About versions,
> dynamic playlist counts and corrected tab navigation. It was exercised on a physical
> Galaxy S22 (Android 16 / API 36) against a live **1.8.0** account; the 1.9.0 self-avatar,
> community-rated mix and release/artist dislike filters are server-tested but **not
> deployed** to that live server. Earlier 2026-12-05/06 local-stack, DHU 2.0 and Android
> Auto 18.1 checks remain historical evidence.
> **Not yet qualified:** an authorized production deployment, a physical vehicle, a
> multi-hour soak, dead zones and Play Store publication. Evidence:
> [VALIDATION.md](VALIDATION.md) §27 and
> [docs/verification/listener-ux-2026-12-13.md](docs/verification/listener-ux-2026-12-13.md).
> A signed sideload APK is published on the
> [releases page](https://github.com/melodee-project/melodee-android-app/releases).

## Install a published release

Signed APK releases are built from tags by
[`.github/workflows/release.yml`](.github/workflows/release.yml). Maintainer steps and the
required secret names are documented in [docs/RELEASING.md](docs/RELEASING.md).

1. On an Android 10 (API 29) or newer phone, open the
   [latest release](https://github.com/melodee-project/melodee-android-app/releases/latest).
2. Download `melodee-<version>.apk`; `SHA256SUMS` is attached if you want to verify it.
3. Allow the browser or file manager to install unknown apps, open the APK and tap
   **Install**. A debug-enabled phone can also install it with `adb install`.
4. Launch **Melodee**, enter your server's HTTPS origin, and approve the device code in the
   browser page that opens.

The release APK is signed for sideloading with the project release key, so later releases
install over it without uninstalling. It still requires a Melodee server that registers the
`melodee-android` client, as described below.

## Open and run in Android Studio

1. Open the **`melodee-android-app` directory** containing `settings.gradle.kts`. Do not open
   only `app/`.
2. Use Android Studio **Rabbit 2 (2026.2.2) or newer**, the minimum release that supports AGP
   9.5. Install and select **JDK 21** for Gradle; the build requires it. Gradle **9.6.1** is
   supplied by the checked-in wrapper.
3. Install **Android SDK Platform 36** and Build Tools **36.0.0**. Let Gradle sync download the
   pinned dependencies; the first sync requires internet access to the standard
   Android/Maven/Gradle repositories.
4. In Device Manager, create a phone emulator running **API 29 or newer**; API 36 is the
   recommended first test.
5. Select the **app** run configuration and press **Run**.
6. On first launch, enter your server's HTTPS origin and choose **Continue with browser**.
   Melodee asks your server for a device code, opens the server's approval page in your
   browser, and completes sign-in when you approve the code there. The app never asks for
   your password and never sees browser cookies.
7. After sign-in, test the mini-player, Now Playing, queue, Search, Library and artist/album
   pages. Playback streams real audio from the server; there is no user-managed download or
   offline-library feature.

Android Studio normally creates the machine-specific `local.properties` SDK path. That file
stays untracked. No Firebase project or signing key is needed for development; release
signing and publication are covered in [docs/RELEASING.md](docs/RELEASING.md). A Melodee
server and account are required.

### Server prerequisites

The Android client is a **public** device-authorization client with the id `melodee-android`
and no secret. A deployment must:

1. register the client id:
   `MELODEE_DEVICE_CLIENT_IDS=melodee-cli,meloamp,melodee-android`
   (setting the list replaces the defaults, which contain only `melodee-cli` and `meloamp`);
2. serve the Auth UI approval page at `{MELODEE_PUBLIC_BASE_URL}/auth/device`;
3. allow the five least-privilege scopes the app requests: `catalog.read`,
   `catalog.favorite.write`, `listener.read`, `listener.write`, `playback.report`.

Until the client id is registered, sign-in fails with an actionable message naming
`MELODEE_DEVICE_CLIENT_IDS`. The app never impersonates `meloamp` or `melodee-cli`.

The credential the grant issues is a **scoped automation credential with a 30-day absolute
lifetime**. It is deliberately **not renewable**: there is no silent refresh, and when it ends
the app asks you to approve the device again. See
[ADR-0014](docs/adr/0014-native-api-v1-device-authorization.md).

### Command-line build

From the repository root with an Android SDK and JDK 21 configured:

```bash
./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
./gradlew :app:connectedDebugAndroidTest   # needs a running emulator or device
./gradlew :app:installDebug
```

The full CI-equivalent local gate is:

```bash
./gradlew --no-daemon clean :core:test :app:testDebugUnitTest :app:lintDebug \
  :app:assembleDebug :app:assembleRelease
```

Run `connectedDebugAndroidTest` on an emulator when the phone has a live session: the
instrumentation tests call `session.logout()` and clear the account. On Windows, use
`gradlew.bat` in place of `./gradlew`. The debug APK is generated under
`app/build/outputs/apk/debug/`. A local `:app:assembleRelease` without the signing
environment variables produces an unsigned APK; use [docs/RELEASING.md](docs/RELEASING.md)
or the Release workflow when you need an installable signed build.

## What is included

| Area | Included |
|---|---|
| Phone experience | Home, Search, Library, Settings, album/playlist/artist details, Now Playing, queue, device-approval sign-in with the last successful server remembered, liked songs with favorite releases/artists, **track/artist/release** hearts, 1–5 ratings, dislikes and pins, configurable Home **Shuffle mix** (Everything / Favorites / My rated / Community rated), random-favorite “From Your Library”, track artist·release·year, release artist·year and covers, pinned albums first, owned/shared/dynamic playlists, long-press Track actions with Add to playlist, favorite/dislike badges, custom avatar, About app/server/API versions, dynamic-playlist bounded counts, and a Home **At a glance** card for server catalog, 30-day listening and library counters with an explicit fresh-data refresh |
| Audio | One service-owned ExoPlayer and shared MediaLibrarySession, direct authenticated streaming, bounded temporary playback buffer, queue/position/shuffle restoration |
| Authentication | Device-authorization grant with a public client id and least-privilege scopes, Keystore-backed AES-GCM record, atomic replacement, honest non-renewable lifecycle, rotating-session coordinator retained for renewable credentials |
| Android Auto | Live MediaLibraryService hierarchy (`Home`, `Library`, `Playlists`, `Favorites`), cursor→page bridge, search, album expansion and one shared queue |
| Voice | Headless `MEDIA_PLAY_FROM_SEARCH` dispatch, `actions.intent.PLAY_MEDIA` for the classic Assistant, server-filtered title/artist/album/playlist resolution, randomized favorites and a named-assistant controller policy; Gemini phone routing is a Google-side limitation |
| Catalog | Releases/Tracks/Artists with opaque cursor pages, per-type search cursors, 400 ms/two-character debounce and superseded-request cancellation |
| Streaming identity | Content-addressed cache identity, per-connection credentials, `If-Range` validation, shared bounded cache for playback and prefetch |
| Reporting | Durable idempotent play outbox with locally qualified events |
| Artwork | Owner artwork routes and self avatar, bounded memory/disk caches, revision cache-busting, ETag/304/`no-store` handling |
| Core logic | Pure-Kotlin credential kinds, coordinator, device polling, cursor pager, play qualification and stream request policy, all Android independent |
| Preferences | DataStore-backed playback preferences, non-secret account metadata, last successful server origin |
| Product documentation | PRD, SPEC, phased IMPLEMENTATION plan, sixteen ADRs, UX/design rules, audited contract, migration matrix and sanitised fixtures |
| Design references | Exact supplied logo and selected concept image, with superseded mockup text documented |
| Build | Gradle wrapper, version catalog and reproducible native project structure |

The application has no user-managed download feature or offline library. The streaming cache
is temporary, bounded and account-scoped; it is not a browsable offline collection. Bundled
audio remains an automated-test fixture and is never presented as an app library.

## Product foundations

1. **Streaming-only consumption** — temporary playback caching, no downloadable music
   collection.
2. **Context-aware prefetch** — target the remaining album; use a bounded rolling window for
   large playlists.
3. **Transparent authentication** — one shared credential authority outside the UI, with
   concurrency and explicit failure states.

The phone, car and Android system controls operate one service-owned player and queue. There
is no Car bottom tab. Android Auto controls how its host surface appears and when media is
selected or resumed.

## Repository map

```text
app/                  Android application, Compose UI, Media3 service and live catalog adapters
core/                 Pure Kotlin auth, paging, stream-policy, reporting and prefetch foundations
gradle/               Wrapper and pinned dependency catalog
design/branding/      Supplied Melodee logo
design/reference/     Selected mockup and supersession notes
docs/adr/             Architecture decision records
docs/api/             Audited OpenAPI artifact, provenance, migration matrix, contract, fixtures
docs/design/          Design system and screen behaviour
PRD.md                Product requirements and acceptance scenarios
SPEC.md               Technical architecture and contracts
IMPLEMENTATION.md     Authenticated implementation status and phased delivery plan
CODING_AGENT_PROMPT.md Instructions for the next coordinated implementation
AGENTS.md             Repository collaboration rules
VALIDATION.md         Actual checks, evidence and remaining validation
```

### Important source entry points

- `app/src/main/java/org/melodee/android/playback/PlaybackService.kt` — sole player/session
  owner, live browse/search callbacks, play sampling and queue restoration.
- `app/src/main/java/org/melodee/android/playback/PlayerViewModel.kt` — phone MediaController,
  cursor-paged library state and search/detail loading.
- `app/src/main/java/org/melodee/android/catalog/LiveMusicCatalog.kt` — authenticated catalog,
  cursor chains and the Android Auto page bridge.
- `app/src/main/java/org/melodee/android/live/api/MelodeeApi.kt` — the whole request graph.
- `app/src/main/java/org/melodee/android/live/auth/LiveSessionManager.kt` — shared
  account/session boundary and the device-authorization flow.
- `app/src/main/java/org/melodee/android/live/auth/KeystoreSessionStore.kt` — encrypted atomic
  credential record.
- `app/src/main/java/org/melodee/android/live/cache/MelodeeStreamDataSource.kt` — per-connection
  credentialed streaming with range/validator handling.
- `app/src/main/java/org/melodee/android/live/report/PlayReporter.kt` — durable play outbox.
- `app/src/main/java/org/melodee/android/artwork/ArtworkImageLoader.kt` — bounded artwork caches.
- `app/src/main/java/org/melodee/android/data/PlaybackDatabase.kt` — account-scoped queue
  snapshot and play outbox (database v3).
- `core/src/main/kotlin/org/melodee/core/auth/SessionCoordinator.kt` — credential kinds,
  single-flight rotation and the unknown-outcome model.
- `core/src/main/kotlin/org/melodee/core/paging/CursorPager.kt` — cursor paging policy.
- `core/src/main/kotlin/org/melodee/core/stream/StreamRequestPolicy.kt` — per-connection header
  and validator rules.

The bundled 32-second Ogg previews are used by automated transport/service tests. They are not
an in-app music library and are not shown to signed-in users.

## Android Auto development

The app uses a media-library service, so Android Auto consumes browsable/playable content and
the same media session as the phone. The live roots are Home, Library, Playlists and Favorites.
The car host sends page numbers; the catalog answers them from per-node cursor chains without
downloading the whole library.

Follow Google's [Desktop Head Unit setup](https://developer.android.com/training/cars/testing/dhu)
with a supported Android Auto test environment. A phone emulator run alone is **not** Android
Auto qualification. DHU 2.0 was exercised on a Pixel 9 Pro XL with Android Auto 18.1 on
2026-12-05; physical-vehicle qualification remains outstanding for this revision.

## Voice requests

The supported phone phrase is:

> **"Hey Google, play Rosalinda's Eyes by Billy Joel on Melodee"**

The app also accepts a title alone, an album, an artist and a playlist. **"Play my
favorites"** or **"play my liked songs"** starts the same randomized favorites queue as the
Home **Favorites** shuffle: the account's favorites, disliked tracks removed, shuffled. The
assistant's title/artist/album slots are used directly; if only a sentence arrives, it is
split at " by ". Matching tolerates apostrophes, accents and punctuation, so "Rosalindas
Eyes" finds the server's "Rosalinda's Eyes". A song queues its album and starts at that
song; an album starts at track one; an artist starts at its first server-listed release.

**Assistant surface matters.** This uses the classic Google Assistant App Actions
built-in intent `actions.intent.PLAY_MEDIA`. Gemini replaced the classic Assistant on
Android phones in September 2026 and does not read App Actions; its phone media routing is
a Google-side partner list that an app cannot join from its manifest. "Ask Melodee to
play…" was the older conversational-action invocation and is not the media phrase. On a
Gemini-only phone, use Android Auto voice or the media session's transport controls
("pause", "next"); transport control still works. App Actions registration is also
Google-side and best-effort, so a sideloaded build may not appear until the app is published
through Play Console and Assistant re-indexes the device. On a classic-Assistant phone,
open **Google app → profile → Settings → Google Assistant → Music** and choose **Melodee**
(or **No default provider**) so the "on Melodee" suffix is honoured; a partner default such
as Spotify can pre-empt the request. See
[ADR-0016](docs/adr/0016-phone-voice-playback.md).

To exercise the same service path without Assistant (replace the query as needed):

```bash
adb shell "am start -a android.media.action.MEDIA_PLAY_FROM_SEARCH \
  -n org.melodee.android/.VoicePlayDispatchActivity \
  --es query 'Rosalindas Eyes by Billy Joel'"
```

A signed-in session is required. Unknown media fails without changing the current queue,
and the app never plays an external media URI submitted by a controller. Direct/legacy
intents that still carry the retired "ask Melodee to" prefix are tolerated and stripped,
but Google may not generate that intent; the media phrase remains "play … on Melodee".

## Before connecting a real server

1. Register the `melodee-android` device client id (see **Server prerequisites**).
2. Serve the Auth UI approval page at `{MELODEE_PUBLIC_BASE_URL}/auth/device`.
3. Confirm the deployment's contract version and streaming behaviour before relying on it.

The vendored contract is [docs/api/openapi-v1.json](docs/api/openapi-v1.json), the condensed
contract is [docs/api/CONTRACT.md](docs/api/CONTRACT.md), the per-request mapping is
[docs/api/MIGRATION-MATRIX.md](docs/api/MIGRATION-MATRIX.md) and provenance plus documented
upstream discrepancies are in [docs/api/README.md](docs/api/README.md).

For a read-only production check that never mints or rotates credentials:

```bash
MELODEE_BASE_URL=https://music.example.com \
  python3 scripts/melodee_prod_smoke.py

# With a device credential obtained out of band (never commit it):
MELODEE_BASE_URL=https://music.example.com MELODEE_DEVICE_TOKEN='…' \
  python3 scripts/melodee_prod_smoke.py --authenticated
```

The script checks readiness, the public auth-capability document, the deployed OpenAPI version,
and (with `--authenticated`) the principal, a release page, a release detail, a stream `HEAD`
plus a `Range` GET with `If-Range`, and that `/auth/preferences` correctly refuses a device
credential. It prints no token or transport URL.

## Stack and compatibility

Kotlin • Compose/Material 3 • Navigation Compose • Media3 • OkHttp • kotlinx.serialization •
Coil • Room • DataStore • coroutines/Flow • manual dependency injection. The client uses a
small typed OkHttp layer rather than Retrofit; exact versions live in
`gradle/libs.versions.toml`.

The build baseline is AGP 9.5.3 with AGP built-in Kotlin, Gradle 9.6.1, Kotlin 2.4.21, KSP
2.3.14, JDK 21 and compile/target SDK 36. See
[ADR-0010](docs/adr/0010-modern-build-toolchain.md).

`org.melodee.android` is the application ID; confirm namespace ownership and distribution
policy before publication. Minimum API 29 is retained by ADR-0010.

The default build uses a 2 GiB Gradle heap, two workers and in-process Kotlin compilation to
keep Android Studio and an emulator usable alongside it.

## Design references and asset notes

The concept image contains superseded names and offline/download copy. Current PRD/ADRs take
precedence; see [reference notes](design/reference/README.md). Preserve the look while
implementing **Melodee**, streaming-only behavior and host-controlled Android Auto connection.

[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) records bundled tooling and asset provenance.
The project license remains an owner decision.
