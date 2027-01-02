# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Calendar Versioning (CalVer)](https://calver.org/)
using `YYYY.MM.MICRO` (for example `2026.12.1`). Releases prior to adopting
CalVer retain their original tags (`0.1.0`, `1.0.0`).

## [Unreleased]

## [2027.01.1] - 2027-01-01

### Added
- Declared `android.permission.ACCESS_LOCAL_NETWORK` and added Android 17 (API 37) runtime permission support so self-hosted Melodee servers on LAN or split-horizon Wi-Fi remain reachable. Includes one-shot prompting in `AuthenticatedMelodeeApp` and `ConnectionScreen` (never blocking sign-in if denied), a **Local network access** row in Settings (API 37+), an **Allow local network access** recovery button on sign-in errors when denied, App Settings fallback after permanent denial, and `ON_RESUME` catalog refresh when newly granted (`LocalNetworkAccess.kt`, `LocalNetworkAccessTest.kt`).
- Vendored the published Melodee API **1.21.0** contract (tag `v1.21.0`, commit `fea717a`, SHA-256 `53e3c0f5…`): 320 paths, 390 operations and 528 schemas. The delta over 1.20.2 is purely additive (+3 admin-only artist-alias operations and +2 schemas) and requires no consumer runtime change.

### Fixed
- `LiveMusicCatalog.accountAvatar()` now appends `revision` as a query parameter (`/api/v1/profile/avatar?revision=<n>`) instead of passing it through `addPathSegments(...)` (`/api/v1/profile/avatar%3Frevision=<n>`). This restores `ArtworkAuthInterceptor` bearer attachment and fixes HTTP `401` responses when fetching custom account avatars. Added regression tests in `LiveMusicCatalogTest` and `ArtworkAuthInterceptorTest`.

### Changed
- Updated `robolectric` from `4.18.1` to `4.19`. Gradle (`9.9.4`) and all other pinned catalog dependencies were verified to be at their latest stable releases.

## [2026.12.5] - 2026-12-26

### Added
- Vendored the published Melodee API **1.20.2** contract (tag `v1.20.2`, commit `030dc9e`): 319 paths, 387 operations and 526 schemas, up from the prior unreleased 1.17.0-based candidate. The 53 added operations are administrative; no new consumer endpoint was needed.
- Added account-scoped page-limit handling from the server's `defaultPageSize` and `maxPageSize` capabilities. Requirements are capped to the deployment maximum, Android Auto composes smaller server pages into full logical pages, and a changed limit retries only the rejected paged read once after refreshing capabilities. No Room, credential, cache-key or queue schema changes.
- Added [ADR-0020](docs/adr/0020-api-1-20-configurable-pagination.md) and unit/MockWebServer coverage for capability parsing, lowered limits, full Auto pages, per-type search composition and invalid-limit recovery.

### Fixed
- A repeated cursor response now discards that no-progress page instead of appending duplicate rows. Found by physical-device regression in the Media3 smoke tests (duplicate album child); covered by a JVM regression test.

### Changed
- The vendored API contract is now the 1.20.2 release rather than a local candidate. Seeded mixing, explicit playback presence and list-level counts are documented as released 1.18.0 features; existing capability gates and older-server fallbacks remain. Administrative Curation, MusicBrainz, storage and logs surfaces, interactive-only profile writes and public profiles remain unsupported.

## [2026.12.4] - 2026-12-22

### Fixed
- Converted `art_placeholder.xml` from a `<shape>` drawable to a `<vector>` (`VectorDrawable`) so Compose `painterResource()` no longer throws `IllegalArgumentException` when rendering releases or tracks with `hasPrimaryArtwork=false` or no remote artwork. Added Robolectric (`ArtworkPlaceholderTest`) and Compose device (`CoverPlaceholderUiTest`, verified on Pixel 9 Pro XL, Android 17) regression tests.

## [2026.12.3] - 2026-12-22

### Added
- Vendored the released Melodee API **1.17.0** contract (tag `v1.17.0`, commit `4e6ed95`): 267 paths, 328 operations and 444 schemas, additive over the previous 1.9.0 worktree target.
- Search section headers now show complete server match totals when the server publishes `Search.counts`; absent totals stay unknown.
- Library → Albums and Artists now offer server-aware sorting (Title, Artist, Year, Recently added; Name and Recently added) when the connected server is version 1.15.0 or newer. The default remains the historical order and a sort change starts a new cursor chain.
- Release detail now shows server-provided complete track count and runtime, marking a runtime known for only some tracks as a lower bound. Release rows honor `hasPrimaryArtwork=false` with the bundled placeholder instead of an unnecessary artwork request.
- Added [ADR-0017](docs/adr/0017-api-1-17-catalog-adoption.md) recording the 1.17.0 adoption and the deliberate exclusion of admin, interactive-profile-write and public-profile surfaces.
- Shuffle Mix can now continue beyond the first 100 Tracks on servers that advertise seeded random paging. The playback service loads the next page when 90% of the effective queue is consumed, keeps the same source/seed/cursor, persists the continuation with the queue and stops at source exhaustion.
- Admin Now Playing can show current-track progress and when the scrobble threshold is reached through explicit native playback presence on servers that advertise it. The Android service reports the current occurrence and clears it on completion, skip and stop; the server remains the authority for the threshold and history still receives one terminal play event.
- Added [ADR-0018](docs/adr/0018-paged-mix-presence-and-list-counts.md) recording the server-backed count, mix and presence decisions and their 1.17.0 fallbacks.
- Vendored an **unreleased additive contract candidate** from the local server worktree (272 paths / 334 operations / 454 schemas, SHA-256 `0ec7f49d…`) with `info.version` still 1.17.0. Its Android-relevant additions are capability-gated; the extra MusicBrainz admin paths are not used by Android. The candidate is not a published contract and must be re-vendored when the server change is committed and released.
- Added unit/API/repository tests for list counts, listener generations, seeded mix pagination, queue mix persistence, presence API/reporter, stream presence opt-out and the 90% refill policy; final JDK 21 gate: 74 core + 197 app tests pass, lint reports no issues, debug/unsigned-release/instrumentation APKs build; the 30-test instrumentation suite passed over USB on a Samsung SM-S901U1 (Galaxy S22), Android 16, including threshold/skip presence and a service-owned mix refill.
- Favorites Shuffle Mixes now continue beyond 100 Tracks on all supported servers: confirmed seeded paging, favorite-only random batches on filter-capable servers, and the canonical favorites cursor as the universal fallback. A cold-start capability probe is awaited briefly and never silently selects the finite path. Voice favorites carry the same cursor continuation.
- Playback recovery is now bounded and service-owned: auth failures stop without auto-skip, an asset/416-style validator change reloads once, transient network/5xx failures use 2/5/10/20/30-second backoff and connectivity waiting, permanently bad Tracks auto-skip to a five-failure cap, and only READY-and-playing resets the counters. User pause/stop/seek/change/replacement cancels pending work.
- Large queues are stored as a small state row plus one row per entry in Room v4, with legacy JSON read once for upgrades. Position saves are off-main and not a two-second full rewrite; 1,200-entry queues restore without a CursorWindow-sized blob.
- Added [ADR-0019](docs/adr/0019-continuous-mix-recovery-and-queue-scale.md); final JDK 21 evidence is 92 core + 220 app JVM tests, lint with no issues, debug/unsigned-release builds, and a 42-test physical fixture suite on Samsung SM-S901U1 (Android 16), including continuous mix paging, buffering/ended refill, bounded recovery, cache cancellation, Room migration and 1,200-entry persistence.

### Changed
- Updated the pinned dependency set to the latest stable versions: Gradle 9.9.4, Kotlin 2.5.0, KSP 2.3.16, Compose BOM 2026.12.00, Activity 1.13.1, Lifecycle 2.11.1, Navigation Compose 2.10.2, core-ktx 1.20.0, Media3 1.11.2, OkHttp 5.5.1 and Coil 3.7.0, with AGP 9.5.3 retained as the latest stable plugin. Compile SDK is 37.1 and target SDK is 37; minimum SDK remains 29.

### Fixed
- Dynamic playlist list rendering no longer opens a server evaluation session per row. Counts come from the bounded playlist-list summary (unknown stays nonnumeric, confirmed zero says “No matches”) and a stale count is cleared after a listener-state change instead of outliving the mutation.
- Favorite and dislike overrides now clear on a full reload or account switch; in-flight listener state and track actions from a superseded account or load cannot reapply stale values.
- A missing dynamic-playlist evaluation is reported as an unavailable playlist rather than an empty “0 songs” result.
- Fixed empty cursor-page advancement in `PlaybackService.extendShuffleMix()` so an all-filtered/duplicate cursor page advances `queueMix` to `nextCursor` instead of re-fetching the same cursor until `MAX_EMPTY_CURSOR_PAGES` trips (covered by `ShuffleMixContinuityTest.emptyCursorPageAdvancesToNextCursor` on Samsung SM-S901U1, Android 16).
- Removed the compiler/tooling warnings surfaced by the refresh: migrated the deprecated Compose clipboard/Slider APIs and auto-mirrored icon, switched the instrumentation Compose rule to the `junit4.v2` API, replaced the deprecated asset `srcDir` DSL, removed an empty `super.onCleared()` call, replaced side-effecting `runCatching` calls with explicit best-effort helpers, reduced Android Auto vector intrinsics below the lint threshold, and explicitly declared the two prebuilt native libraries as keep-debug-symbols so AGP no longer reports a failed strip pass.

## [2026.12.2] - 2026-12-13

### Added
- Configurable Home **Shuffle mix** with Everything / Favorites / My rated / Community rated sources and an inclusive minimum rating; disliked tracks, releases and artists are always excluded.
- Track rows, search results, Quick picks, Recently played, the mini-player, Now Playing and the queue now show artist, release and release year, with the release cover.
- Release rows and tiles now show artist and release year.
- **From Your Library** now shows a random favorite release, or the release with the most favorited/rated tracks, with a recent/first-album fallback.
- Custom account avatar on Home and Settings, read from the self-service avatar route with a display-name initial fallback.
- About Melodee now reports the app version, Melodee server version and native API version.
- Library favorited Releases section, true favorite counts, and a dedicated Pinned albums section.
- Long-press Track actions: favorite, dislike and Add to playlist (owned playlist or create new).
- Favorite/dislike badges on search and list rows for tracks, releases and artists.
- Dynamic playlist detail shows `N songs`/`N+ songs`/no-match instead of `0 songs`.
- Vendored the additive **1.9.0** API contract and ADR-0015 for the listener index, display context and mix policy.
- Phone voice playback: classic Assistant `actions.intent.PLAY_MEDIA` App Actions, a headless `MEDIA_PLAY_FROM_SEARCH` dispatch Activity, server-filtered title/artist/release resolution that tolerates apostrophes and accents, randomized favorites ("play my favorites"), and a named-assistant controller policy that grants player commands only.

### Changed
- Now Playing keeps the 1–5 rating on the same line as favorite, dislike and pin and sizes the artwork to the height the fixed controls leave, so a compact 360 × 780 dp phone shows the whole player without scrolling; landscape, split-screen and very large font configurations keep the scroll fallback.
- The mini-player now names its open action "Open player" for accessibility.
- Home **Your playlists** now prefers owned playlists, then public/shared playlists, then dynamic playlists, and hides the section when none exist.
- Bottom navigation now selects from a destination listener; a tab tap returns to that tab's root (fixes Settings→Home doing nothing).
- The Home **Shuffle mix** card is larger and easier to read/click: a 54 dp icon tile, title/current-source/subtitle hierarchy, full-card tap target and an accessibility description.
- Search now debounces at 400 ms, requires at least two characters, keeps the previous results visible while pending, and shows a small progress bar instead of replacing the list with "Searching…" on every keystroke.
- Documentation aligned with the additive 1.9.0 contract, the 2026-12-13 listener/UX verification, the clean quality-gate evidence and the coordinated server branch provenance.
- Tracks started from search or random resolve their release context before the first MediaItem so playback artwork is the release cover.

### Fixed
- Favorite/dislike state updates now merge into the account listener index and every loaded row.
- Playlist add-to-playlist handles a revision conflict with one refresh/retry; new playlists are created idempotently with the first track.
- Voice requests no longer search the whole spoken sentence as a track title or get rejected as an unknown controller; a no-match request leaves the current queue intact.

## [2026.12.1] - 2026-12-11

### Added
- Vendored Melodee native API OpenAPI **1.6.0** contract (`melodee` commit `3929300`, tag `v1.6.0`), updating provenance and documentation.
- Support for OpenAPI 1.6.0 `GET /api/v1/artists/{artist_id}/relationships` (ADR-0063), rendering a **Related artists** section on Artist Detail with graceful 404 fallback on older servers.
- Support for OpenAPI 1.6.0 `GET /api/v1/tracks/random`, adding a **Shuffle mix** action on Home (`QueueContext.RADIO`).
- Unit test coverage for shuffled prefetch ordering, phone `QueueContext` propagation, stream `401` recovery, in-place favorite state, `finishCurrentPlay` transition timing, `PlayReporter` backoff, bounded LRU catalog caches, and the new 1.6.0 endpoints.
- Root `CHANGELOG.md` following Keep a Changelog 1.0.0 with CalVer (`YYYY.MM.MICRO`).

### Changed
- Bounded `LiveMusicCatalog` in-memory caches with LRU eviction and unified cache synchronization.
- Serialized `PlayReporter.flush()` with a mutex and enforced exponential backoff using `lastAttemptAtMillis`.
- Updated `Media3TrackDownloader` budget checks to enforce `maxBytes` even when stream `requestLength` is unknown (`C.LENGTH_UNSET`).
- Updated Now Playing favorite state to read `track.favorite` directly and applied track favorite toggles in-place without triggering a full library reload.
- Updated runtime and test dependencies to the newest stable releases compatible with compileSdk 36: Compose BOM `2026.06.01` (Compose UI `1.11.4`), Activity `1.13.0`, Navigation Compose `2.9.8`, core-ktx `1.18.0`, Media3 `1.11.1`, coroutines `1.11.0`, Room `2.8.5`, DataStore `1.3.0` and Robolectric `4.18.1`; migrated the deprecated Media3 1.11 playback-resumption callback without changing restoration behavior.
- Held Compose BOM `2026.12.00`, Lifecycle `2.11.1`, Navigation Compose `2.10.2`, core-ktx `1.19.1`, OkHttp `5.5.1` and Coil `3.6.3` at their newest compileSdk-36-compatible versions because those releases require compileSdk 37.
- Aligned `README.md`, `PRD.md`, `SPEC.md`, `IMPLEMENTATION.md`, and `docs/api/README.md` with OpenAPI 1.6.0 and recorded DHU validation.

### Fixed
- Shuffled queues now pass actual shuffled traversal order (`actualOrder()`) to `PrefetchPlanner` instead of unshuffled timeline order.
- Phone album and playlist playback now propagates `QueueContext.ALBUM` and `QueueContext.PLAYLIST` to `PlaybackService` instead of defaulting to `QueueContext.MANUAL`.
- `MelodeeStreamDataSource` now routes HTTP `401` responses through `SessionCoordinator` (retrying once on session rotation and marking revoked device credentials for reauthentication) while leaving `403` untouched.
- `PlaybackService.finishCurrentPlay()` no longer mis-samples the next track's position or drops play events when transitioning to `null`.
- Library bottom-navigation tab now remains selected when viewing Artist detail routes (`artist/{id}`).

## [1.0.0] - 2026-12-09

### Added
- Home **At a glance** card displaying server catalog totals (`/stats/catalog`), 30-day listening totals (`/stats/listening`), and portable library counters (`/user-state/export`) with explicit no-cache refresh.

### Fixed
- Display only entity-appropriate catalog metadata so Track summaries never fabricate artist or release names.
- Give Artist detail headers, Release detail metadata, and Now Playing titles full width without squeezing beside action controls.

## [0.1.0] - 2026-12-06

### Added
- Initial signed sideload APK release and GitHub Actions release workflow (`.github/workflows/release.yml`).
- Migration to the audited Melodee native API v1 contract (OpenAPI 1.3.0), including device-authorization sign-in (`melodee-android`), Keystore-backed AES-256-GCM atomic session storage, and mandatory authentication gate.
- Embedded `listenerState` support across Artists, Releases, and Tracks (favorites, 1–5 ratings, dislikes, pins) and hearted-Artist list.
- One service-owned Media3 `ExoPlayer` and `MediaLibrarySession` shared by phone UI, system controls, and Android Auto (verified via DHU 2.0 on Pixel 9 Pro XL / Auto 18.1).
- Direct authenticated streaming (`GET /api/v1/tracks/{id}/stream`) with per-connection credentials, `Range`/`If-Range` validation, shared bounded `AudioCache`, and context-aware `PrefetchPlanner`.
- Durable idempotent play outbox (`POST /api/v1/plays`), bounded Coil artwork caches, and account-scoped Room queue snapshots.

[Unreleased]: https://github.com/melodee-project/melodee-android-app/compare/v2026.12.5...HEAD
[2026.12.5]: https://github.com/melodee-project/melodee-android-app/compare/v2026.12.4...v2026.12.5
[2026.12.4]: https://github.com/melodee-project/melodee-android-app/compare/v2026.12.3...v2026.12.4
[2026.12.3]: https://github.com/melodee-project/melodee-android-app/compare/v2026.12.2...v2026.12.3
[2026.12.2]: https://github.com/melodee-project/melodee-android-app/compare/v2026.12.1...v2026.12.2
[2026.12.1]: https://github.com/melodee-project/melodee-android-app/compare/v1.0.0...v2026.12.1
[1.0.0]: https://github.com/melodee-project/melodee-android-app/compare/v0.1.0...v1.0.0
[0.1.0]: https://github.com/melodee-project/melodee-android-app/releases/tag/v0.1.0
