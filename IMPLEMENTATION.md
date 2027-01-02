# Melodee Android — Implementation Plan and Status

**Date:** 2027-01-01 • **App:** 2027.01.1 (targets API 1.21.0; adds Android 17 `ACCESS_LOCAL_NETWORK` support and avatar query fix on top of ADR-0018/ADR-0019/ADR-0020)
**Read with:** [PRD.md](PRD.md), [SPEC.md](SPEC.md), [ADRs](docs/adr/README.md), [CODING_AGENT_PROMPT.md](CODING_AGENT_PROMPT.md)

## 1. What this repository delivers

An authenticated native Android client for Melodee, targeting the **released 1.20.2**
native v1 contract (prior 1.17.0 target, 1.9.0 worktree, 1.6.0 and 1.3.0 baselines) with
capability-gated support for the now-released paged-mix, list-count and presence surface
in [ADR-0018](docs/adr/0018-paged-mix-presence-and-list-counts.md) and server-configured
pagination in [ADR-0020](docs/adr/0020-api-1-20-configurable-pagination.md). It has a branded Compose UI, a service-owned Media3 player, a
cursor-paged live catalog, a Keystore-backed credential record, direct authenticated
byte streaming and Android-independent policy foundations. Authentication is mandatory:
there is no offline catalog, demo library or user-managed download.

| Area | Delivered | Production qualification remaining |
|---|---|---|
| Build | Root Android Studio/Gradle project, wrapper, version catalog, release assembly, signed sideload release workflow | Play Store signing/publication, dependency update cadence |
| Branding | Melodee installed name and supplied circular badge | Final store artwork and package ownership confirmation |
| Phone UX | Home, Search, Library, Settings, album/playlist details, artist detail with verified related artists, player/queue, device-approval sign-in gate, Track/Artist/Release hearts, 1–5 ratings, dislikes and pins (embedded detail state), hearted-Artist list, configurable Home **Shuffle mix** (Everything/Favorites/My rated/Community rated), favorite-release/union-count Home highlight, track artist·release·year and release cover everywhere, release artist·year, self avatar, About app/server/API versions, favorite Releases, Pinned albums first, owned/shared/dynamic playlist strip, long-press Track actions with Add to playlist, favorite/dislike badges, list-level dynamic counts, complete search totals, server-aware Album/Artist sorting, Release count/runtime and primary-artwork awareness, paged Shuffle Mix continuation, explicit presence reporting, tab-root navigation, compact Now Playing with the rating on the action line and artwork yielding height on a 360 × 780 dp phone; Home “At a glance” catalog/listening/library counters with explicit refresh; targeted playlist refresh on Library/Home | Accessibility/performance audit, final visual review and authorized live qualification of the 1.17.0 catalog additions, the released 1.18.0 paged-mix/list-count/presence capabilities, the 1.20.2 pagination behavior, and the earlier 1.9.0 avatar/community deployment |
| Playback | Real Media3 service/controller, direct authenticated streaming, account-scoped queue/position/shuffle bookmarks, foreground notification | Live playback verified on a physical phone against the dev stack (2026-12-05) and against the user's 1.8.0 account (2026-12-13 listener/UX run); live range/expiry faults, codec qualification and endurance remain |
| Android Auto | Live MediaLibraryService hierarchy, cursor→page bridge, search and shared queue | DHU projected successfully on a Pixel 9 Pro XL (Auto 18.1) on 2026-12-05; physical-vehicle qualification remains |
| Voice | Headless `MEDIA_PLAY_FROM_SEARCH` dispatch, classic Assistant `PLAY_MEDIA` App Actions, server-filtered title/artist/album resolution and named-assistant controller policy | Direct device intents verified; Assistant NLU indexing, Gemini phone routing (known unsupported) and vehicle voice remain |
| Prefetch | Context-aware planner + bounded `CacheWriter` executor over the shared cache, including an unknown-content-length byte ceiling | Real disk-full/large-FLAC/throughput/eviction measurements |
| Auth | Device-authorization grant, least-privilege scopes, Keystore atomic persistence, honest non-renewable lifecycle; rotating-session path implemented and unit-tested | Live grants exercised on the local dev stack and the user's live 1.8.0 server; every deployment must still register `melodee-android` |
| Streaming identity | Content-addressed cache identity, per-connection credentials, `If-Range` validation, 416/401/403 handling | Live validator/range/expiry faults |
| Play reporting | Durable idempotent outbox, single-flight flush, exponential retry backoff, local qualification, server re-qualification, explicit playback presence and Admin Now Playing threshold signal on capable servers | Live completed/qualified play observed; delayed outbox flush across a reboot observed; 44-test fixture instrumentation suite passed on physical SM-S901U1 (Android 16), including threshold/skip presence, multi-page favorites continuation, buffering/ended refill, bounded recovery, cache cancellation and a 1,200-entry normalized queue restore; live-server qualification of the 1.18.0/1.20.2 capabilities pending |
| Artwork | Bounded Coil memory/disk caches, ETag/304/no-store handling, release-cover preference, self-avatar revisioning, credential scoped to same-origin artwork | Live artist/release/release-cover loads observed; repeat-open produced no artwork request; self-avatar end-to-end awaits a 1.9.0 deployment with a custom avatar row |
| Docs | Migration matrix, 1.20.2 contract provenance, condensed contract, baseline fixtures, ADRs, validation and verification records | Keep the current contract, quality-gate evidence and latest deployment caveat aligned after every phase |

This is the current implementation boundary; [VALIDATION.md](VALIDATION.md) is
authoritative for checks actually executed. A feature's presence here is not evidence
that it was verified on a live server, a head unit or a vehicle.

### Current build baseline

Gradle 9.9.4 (official wrapper and checksum), Android Gradle Plugin 9.5.3 with built-in
Kotlin, Kotlin 2.5.0, KSP 2.3.16, JDK 21, compileSdk 37.1 (`compileSdk 37` plus
`compileSdkMinor 1`), targetSdk 37 and minimum SDK 29. See
[ADR-0010](docs/adr/0010-modern-build-toolchain.md).

### Continuous integration

[.github/workflows/android.yml](.github/workflows/android.yml) runs `:core:test`,
`:app:testDebugUnitTest`, `:app:lintDebug`, `:app:assembleDebug` and `:app:assembleRelease`
on JDK 21 for every push to `main` and every pull request; the emulator job runs only on
`workflow_dispatch`. SDK setup pins `android-actions/setup-android@v4.0.4` with an explicit
`platform-tools` package list, because the v3 default requested the legacy `tools` package
that Google withdrew and failed before any Gradle task ran. Evidence and the still-missing
green remote run: [VALIDATION.md](VALIDATION.md) §15.

[.github/workflows/release.yml](.github/workflows/release.yml) publishes a signed sideload
APK for `v*` tags and manual dispatches. It runs the same test/lint gates, assembles the
minified release with a keystore injected from repository secrets, verifies the signature,
package id, SDK levels and non-debuggable flag, writes `SHA256SUMS`, and creates or updates
the GitHub Release. The v0.1.0 artifact and install evidence are in
[VALIDATION.md](VALIDATION.md) §17; the maintainer procedure is
[docs/RELEASING.md](docs/RELEASING.md).

### Audit provenance

| Item | Value |
|---|---|
| Upstream repository | `/home/steven/src/melodee-project/melodee` |
| Current source | Melodee tag `v1.20.2` at `030dc9e0fb35dd7b9a38eac00339b22f6028d58a` |
| Contract | OpenAPI 3.1.0, `info.version` **1.20.2**, 319 paths, 387 operations, 526 schemas |
| Contract sha256 | `920caa9d4cabb3983df0f601c2219c18189cdc10d0d0adc4caa52c4629c49ead` |
| Vendored copy | [docs/api/openapi-v1.json](docs/api/openapi-v1.json) (byte-identical, 1,229,963 bytes) |
| Previous client target | Unreleased 1.17.0-based worktree candidate (272 / 334 / 454, sha256 `0ec7f49d…`); released 1.17.0 was 267 / 328 / 444 |
| Prior audited baselines | `1.6.0` at `3929300fe8b95018d35ee0f2aaaf792f1cdfaf98` (222 paths / 275 operations / 331 schemas, sha256 `6990fd53…`), additive over `1.3.0` at `9495ab1a218eccb4416b7417503bf3099a3b9edd` (212 / 257 / 304, sha256 `b8813675…`). |
| 1.20.2 nature | Additive over 1.17.0: 47 paths, 53 operations and 72 schemas, all added operations administrative. Consumer changes are server-configured page bounds, new release classifications, WebP avatars and server-side Shuffle Mix behavior. No removals. |

Per-request mapping, credential/scope, pagination, caching, error behaviour, status and
test evidence: [docs/api/MIGRATION-MATRIX.md](docs/api/MIGRATION-MATRIX.md).

### Migration status

| Phase | Status | Evidence / remaining work |
|---|---|---|
| 0 Baseline | Complete | Repository revisions and pre-change validation recorded in [VALIDATION.md](VALIDATION.md). |
| 1 Contract | Current vendored 1.20.2 release artifact (prior 1.17.0, 1.9.0 worktree and 1.3.0/1.6.0 audit baselines) | OpenAPI verified against the route table, middleware, handlers, DTOs and integration tests at the audited baselines; the additive 1.9.0/1.17.0/1.18–1.20 work is backed by Android tests and the recorded server evidence. Historical discrepancies remain recorded in [docs/api/README.md](docs/api/README.md). |
| 2 Auth and networking | Device authorization implemented; live grant exercised; rotating sessions implemented and unit-tested | `GET /auth/capabilities` discovery, `POST /auth/device/code|token` polling, `melodee-android` public client id, least-privilege scopes, `DELETE /auth/automation-tokens/self`, exact expiry from the server. A real device grant was completed on the local dev stack (2026-12-05). Session path: `POST /auth/refresh` with `{refreshToken}`, single-flight, `IN_FLIGHT` marker, unknown-outcome model. **Every deployment must register the client id.** |
| 3 Catalog, search and queue | Implemented on cursor pages | Releases/Tracks/Artists/search/favorites/playlists with opaque cursors, per-type search cursors, debounce + generation guards, Android Auto page→cursor bridge, duplicate-preserving playlist entries. Library/Home targeted playlist refresh appears without a process restart, dynamic playlists show a dynamic label rather than `0 songs`, and dynamic membership is re-evaluated on each open. Artist/Release favorites, ratings, dislikes and pins are read from embedded detail state; hearted artists render in Library → Favorites. Tracks carry server-provided display context on 1.9.0; on older servers a bounded detail fallback fills only returned facts and is merged by Track id. The 1.6.0 additions load `/artists/{id}/relationships` (404 is empty) and the 1.9.0 shuffle mix uses configurable sources/filters. The 1.17.0 additions show complete search totals, version-gated Album/Artist sorting, Release count/runtime and primary-artwork awareness. Page requests are bounded by the 1.18+ capability policy; Android Auto composes smaller server pages into full numeric pages. Home stats read `/stats/catalog`, `/stats/listening` and `/user-state/export`. |
| 4 Playback and streams | Implemented; live playback verified on a physical phone | `GET /tracks/{id}/stream` with a per-connection credential, `Range`, `If-Range`, 416/401/403 handling, content-addressed cache identity, shared bounded cache, one service-owned player. A live 400 caused by sending `asset=preferred` was found and fixed; codec matrix and endurance remain unqualified. |
| 5 Prefetch | Planner + executor implemented | Shared cache and data source, hard byte ceiling, current-first, bounded forward window, no backward backfill. Real throughput/disk measurements remain. |
| 6 Android Auto | Live hierarchy and cursor bridge implemented; DHU verified on Pixel 9 Pro XL | Same service/session; page-number bridging without whole-library fetch. A real Auto 18.1 install on a Pixel 9 Pro XL projected to DHU 2.0 and was browsed, searched and played. An Auto queue-expansion race was found and fixed; physical-vehicle qualification remains. |
| 7 Play reporting | Implemented and live-observed | Durable outbox with pre-generated `eventId`, local qualification, server re-qualification, bounded retries. Three completed plays were server-qualified on 2026-12-05; one event was queued while the app was killed and flushed after the next launch. |
| 8 Artwork | Implemented and live-observed | Owner artwork route, bounded Coil memory/disk caches, ETag/304/no-store, credential scoped to same-origin artwork. Artist, release, playlist and track-owner routes loaded on the live dev stack; repeat album open made no new artwork request. |
| 9 Qualification and release | In progress | Signed sideload v0.1.0 is published and installs on an emulator (VALIDATION §17). Independent review, live release-build exercise, 4-hour soak, physical vehicle/Android Auto re-check, Play App Signing/store rollout and dependency cadence remain. |

## 2. Delivery rules

Work through the phases as one coordinated implementation program. Continue
autonomously across normal implementation decisions. Pause only for a concrete missing
contract/access decision that cannot be resolved from the authorized scope, or an
incompatible product decision. Keep every phase buildable and maintain evidence; do not
turn all phases into a list of claims at the end.

Use a new branch/worktree for substantive work. Never copy the legacy player. Respect the
approved visual language, but apply later product corrections recorded in the design
reference README. Do not add a Car tab, downloads or an offline music library.

If a requirement cannot be completed, record the exact missing dependency, failed
scenario, attempted resolution and affected acceptance IDs. “Partial” without a reason and
a concrete remaining action is not acceptable.

## 3. Phase 0 — Establish the reproducible baseline

Record OS, JDK, SDK, emulator and results before changing code, then re-run after changes.
**Exit evidence:** reproducible debug APK, test reports and a validation record. A
historical result does not apply after changes.

## 4. Phase 1 — Freeze the current contract

1. Record the upstream commit, OpenAPI version, checksum and byte size, and vendor the
   artifact without editing it.
2. Verify the document against route registration, middleware, handlers, DTOs and
   integration tests; record every discrepancy rather than working around it silently.
3. Capture sanitised fixtures for the device grant, catalog, search, favorites, history,
   play reporting, artwork and stream validators.
4. Map UI features to real endpoints and record removed controls honestly.

**Exit evidence:** [MIGRATION-MATRIX.md](docs/api/MIGRATION-MATRIX.md),
[docs/api/README.md](docs/api/README.md), [CONTRACT.md](docs/api/CONTRACT.md), fixtures.

## 5. Phase 2 — Authentication and networking

Implement the device-authorization grant with a registered public client id, least-privilege
scopes, interval/`slow_down`/denial/expiry handling and the real server expiry. Keep one
`SessionCoordinator` and one `LiveSessionManager` for every caller. Model the credential kind
explicitly so a device credential can never enter the rotating-session path. Persist
credentials only through the Keystore-backed atomic store. Never send browser-shaped headers.

**Exit scenarios:** R-04/R-05/R-06/R-10 with accelerated expiry, storage failure,
concurrent callers, late 401 reuse, denial/expiry and a 403 that does not rotate.

## 6. Phase 3 — Catalog, search and persisted queue

Use each endpoint's real pagination. Bridge Android Auto pages onto cursor chains. Debounce
and supersede search. Keep playlist entry identity. Remove controls with no endpoint.

**Exit scenarios:** cursor completion, repeated cursors, superseded search, account switch,
duplicate playlist entries, large libraries, queue survival across process recreation.

### 6.1 Display metadata contract

`TrackDto` in list, search, favorites and recent-history responses is intentionally only
`{id,title,durationMs?,favorite}`. The UI must not manufacture an artist or album for those
rows. `TrackRow` shows a known artist (or, if the artist is unknown, a known release),
the API duration when present, and otherwise no supporting line. Album rows show the
release title plus `mainArtist`; artist rows show the artist name and no invented release
count when the list contract does not provide one. Detail screens use `ReleaseDetail`
(`mainArtist`, ordered memberships) and `TrackDetail` (primary-artist credits, memberships)
so those views have richer, correct context. Display text never substitutes the product
brand for missing server metadata. Rich metadata learned from a detail response is retained
when a later summary page refreshes the same Track id. Playlist/album detail does not show a
placeholder title or `0 songs` before the detail response arrives.

### 6.2 Stats dashboard

The Home screen carries an **At a glance** card under the featured release. It combines three
independently nullable sections so one unavailable endpoint never hides the others:

- **Your server** — instance-wide artists, releases, tracks and known-duration hours from
  `GET /api/v1/stats/catalog`. The path was absent from the prior 1.3.0 artifact and is now
  formally in the vendored 1.9.0 contract; a server that returns 404 still simply omits this
  section.
- **Your listening · last 30 days** — qualified plays, played hours, distinct artists and
  releases from `GET /api/v1/stats/listening`, plus the top artist/release when present.
  The request carries the device IANA timezone and the server's default 30-day window.
- **Your library** — liked, rated, pinned and playlist counts derived from the array sizes in
  `GET /api/v1/user-state/export`. Members stay opaque and no export is persisted.

The section has an explicit Refresh control. All three requests send
`Cache-Control: no-cache, no-store` and `Pragma: no-cache`, so a refresh is a fresh server read
rather than an app or intermediary cached envelope. The card shows the local time of the last
successful read; when a refresh fails the previous values stay visible and the error is
labelled as stale. `StatsSnapshot` records per-section availability, and cancellation is not
turned into a failed section.

Where the counts come from is deliberately explicit: `/stats/catalog` and `/stats/listening`
are server-aggregated facts, while the library counts are array sizes from the portable user
state. The app does not scan cursor pages or present loaded-page counts as totals.

### 6.3 Contract additions — 1.6.0 baseline and 1.9.0 listener/UX

The 1.6.0 baseline added two operations, and the additive 1.9.0 worktree extends the
catalog/listener surface used by the app:

- **Artist relationships** — `GET /api/v1/artists/{artist_id}/relationships` returns
  `{items:[ArtistRelationship]}`. The client maps only the display/navigation facts into
  `ArtistRelationship`, filters blank targets, de-duplicates by relationship id and renders
  a "Related artists" section on the artist screen. A `404` means the deployment predates
  1.6.0 and is treated as an empty list; any other failure is non-fatal for the artist
  screen and leaves the loaded artist and releases visible.
- **Configurable shuffle mix** — Home opens a prominent source/rating sheet (Everything,
  Favorites, My rated, Community rated) and starts the result with `QueueContext.RADIO`.
  The 1.9.0 filters (`favoriteOnly`, `minRating`, `ratingSource`,
  `minCommunityRatingCount`, `excludeDislikedReleases`, `excludeDislikedArtists`) are
  sent only when the capability flags advertise them; personal favorites/rated sources
  use the existing `/favorites`/MQL reads as fallbacks. On a server that advertises
  seeded random paging, the first page is a stable seeded order and the playback service
  owns continuation: it requests the next page once 90% of the effective queue is
  consumed, appends it with the same source/seed/cursor and persists that descriptor
  with the queue. The queue ends at source exhaustion rather than inventing repeat
  tracks. [ADR-0019](docs/adr/0019-continuous-mix-recovery-and-queue-scale.md) extends
  this to Favorites on older servers: a confirmed filter-only server uses repeated
  favorite-only random batches with bounded deduplication, while a server without the
  seeded capability uses the canonical `/favorites` cursor and shuffles each new page.
  Every result passes the client dislike guard, and an empty/404 response produces a
  short message rather than an empty queue. See
  [ADR-0018](docs/adr/0018-paged-mix-presence-and-list-counts.md).
- **1.9.0 display/listener context** — nullable `artistId`, `artistName`, `releaseId`,
  `releaseTitle`, `releaseYear` on Track/RecentTrack/PlaylistEntry; one
  account-scoped `ListenerIndex`; `GET /api/v1/favorites/releases`;
  `GET /api/v1/profile/avatar` plus `Principal.avatarRevision`; portable release identity;
  and capability flags (`trackContext`, `mixFilters`, `communityRatings`,
  `favoritesReleases`, `accountAvatar`). Details and fallback rules are in
  [ADR-0015](docs/adr/0015-listener-index-display-context-and-mix.md) and
  [CONTRACT.md](docs/api/CONTRACT.md) §8.1.

### 6.4 Playlist refresh and dynamic evaluation

`GET /api/v1/playlists` returns personal playlists and public catalog dynamic playlists
(`kind = "dynamic"`, `visibility = "public"`, `entryCount = 0`), but a library reload used
to run only at sign-in or from an error retry. A playlist created while the process was
alive therefore stayed invisible until relaunch. The playlist surface now behaves as
follows:

- `PlayerViewModel.refreshPlaylists()` is a targeted first-page read. It cancels a prior
  targeted refresh, takes a monotonic generation token, resets `playlistPager` for the new
  page chain, and writes the result only while that token is current. It updates both
  `playlists` and `home.playlists`; the previous rows and the rest of the library remain
  intact on failure, with the error surfaced through `CursorPageState.error`. A full
  `refresh()` still performs the complete library reload.
- `LibraryScreen` calls `refreshPlaylists()` when the listener switches to the
  **Playlists** tab and exposes an explicit refresh control that targets the active tab.
  Home exposes the same targeted playlist refresh, and its "Your playlists" row reads
  `home.playlists`, so it stays in sync. Show-more results are ignored when their playlist
  generation was superseded.
- `playlistSubtitle(playlist, preferDescription)` is the shared label rule. Dynamic
  playlists prefer a confirmed list-level match count, then a non-blank server
  description on Home tiles/Auto, and otherwise say `Dynamic playlist`; the compact
  Library row says `Dynamic playlist` when no count is available. Unknown means no
  numeric claim, a confirmed zero is `No matches` and a capped count is `N+ songs`.
  Static playlists keep the honest `countLabel(entryCount, "song")` text. The Home tile
  eyebrow reads `DYNAMIC PLAYLIST` when applicable.
- **Dynamic song counts in Library → Playlists:** the client requests list-level
  `resultCount`/`hasMoreMatches` with the playlist page when the server advertises
  `playlistListCounts`; the server computes bounded summaries in one request without
  creating evaluation sessions. The client no longer creates, reads or cancels per-row
  evaluation sessions, and no longer keeps a revision-only count cache. The current
  Playlists chain carries the capability-gated request through Show-more. A local
  favorite/dislike/rating/pin mutation or a server-confirmed qualified play increments
  the shared listener-state revision, which removes numeric counts until the next
  Playlists refresh rather than showing a value known to be stale. A server without the
  capability keeps the non-numeric label. A dynamic detail response without its
  `evaluated` payload is an unavailable/error state, never a false `0 songs`.
- `LiveMusicCatalog.playlistTracks(id)` never serves or pins a dynamic playlist's
  evaluated tracks in the in-memory cache, so a subsequent open performs a fresh server
  evaluation (including random ordering). Static/concert playlists remain cached.
  `playPlaylist(id)` reuses the evaluation already visible on the open detail screen
  instead of evaluating a dynamic playlist a second time.

Verification for the playlist-refresh work is in [VALIDATION.md](VALIDATION.md) §26 and was
MockWebServer/JVM evidence only at the time; the 2026-12-13 live phone run in §27 now also
exercises the playlist strip, dynamic labels and tab-root navigation on a live 1.8.0 server.

### 6.5 API 1.17.0 catalog additions (2026-12-22)

The released 1.17.0 contract is additive over 1.9.0. The Android client adopts these
consumer-facing additions, with older-server fallbacks retained:

- **Complete search totals** — `Search.counts` maps to complete song/album/artist totals.
  Section headers show them only when present; a missing count stays unknown and a loaded
  page is never presented as a total.
- **Catalog sorting** — Library → Albums offers Title, Artist, Year and Recently added;
  Artists offers Name and Recently added. Because the contract has no sort capability flag,
  controls appear only when `serverVersion` is at least 1.15.0. The historical order remains
  the default; changing sort resets the pager generation and cursor chain, and a superseded
  continuation is rejected before a network request.
- **Release metadata** — `trackCount`, `runtimeMs` and `runtimeKnownTrackCount` map into
  `Album`; Release detail shows the server count and runtime, marks a partial runtime `+`
  and omits an absent runtime.
- **Primary-artwork awareness** — a false `hasPrimaryArtwork` uses the bundled placeholder
  for the Release and its detail track rows without an owner-artwork request. A true or
  absent value keeps the existing same-origin owner-artwork path and server fallback.
- **Deliberate exclusions** — public-profile browsing, interactive-only profile
  settings/avatar writes (the device credential lacks recent authentication), the
  administrative artwork/merge/ingest/identity surface and a `maxArtworkBytes` UI. See
  [ADR-0017](docs/adr/0017-api-1-17-catalog-adoption.md).

Unit/MockWebServer evidence for these additions is in [VALIDATION.md](VALIDATION.md) §31.
They have not been exercised against a live 1.17.0 server, a phone or a vehicle.

### 6.6 Paged mix, explicit presence and listener override isolation (2026-12-22)

- **Shuffle Mix continuation:** the service-owned queue carries a persisted
  `ShuffleMixState` (source, minimum rating, continuation mode, seed, cursor and
  exhaustion). The service refills at the 90% effective-queue point, applies a
  10-Track minimum lookahead, serializes the request, retries failures with bounded
  backoff, de-duplicates against queued Tracks and discards a page if its
  account/queue generation was superseded. It saves the new cursor with the queue
  snapshot so a service restart can continue. Repeat-one/all suspend refilling because
  those modes already prevent the queue ending. Confirmed seeded servers retain the
  seeded cursor; Favorites fall back to favorite-only random batches or the canonical
  `/favorites` cursor rather than stopping at 100. Refill runs from play intent, not
  `isPlaying`, and an ended queue resumes when a late page arrives. See ADR-0019.
- **Listener override isolation:** favorite/dislike overrides are one account-scoped
  state used by both rendering and toggles; they clear on reload/account change.
  `ListenerRequestGeneration` invalidates listener-state reads after a reload or account
  change while allowing a same-account accepted toggle to apply; all local track-action
  results capture the account token.
- **Explicit presence:** when the server advertises `nativePlaybackPresence`, the
  service sends occurrence-tagged position, listened milliseconds and state at start,
  pause/resume, seek and threshold crossing, and clears on completion, skip, stop,
  queue replacement, account loss and destruction. Stream requests carry the explicit
  presence marker so prefetch/cache traffic cannot overwrite Now Playing. Presence is
  ephemeral and never opens the durable play outbox; the single terminal `POST /plays`
  remains the history fact and Admin Now Playing derives its threshold badge from the
  reported listened time. See [ADR-0018](docs/adr/0018-paged-mix-presence-and-list-counts.md).

### 6.7 Continuous favorites, bounded recovery and large-queue scaling (2026-12-22)

- **Favorites beyond 100 Tracks:** a cold Shuffle Mix waits for confirmed
  capabilities with a five-second bound. Favorites use the seeded cursor when
  supported, favorite-only random batches when only `mixFilters` is confirmed, and
  the canonical favorites cursor otherwise. Continuation mode/cursor persists in the
  queue; each favorites-cursor page is shuffled before append and every page is
  filtered against the current dislike index.
- **Refill and shuffle:** refill is keyed on `playWhenReady` and player phase, so it
  can start while buffering and resume after `STATE_ENDED`; pause cancels it. Starting
  a mix disables shuffle, and a later user-enabled shuffle preserves the existing
  traversal order and appends new items after it instead of scattering them.
- **Playback recovery:** a pure `PlaybackRecoveryPolicy` implements auth stop,
  one-shot asset reload, 2/5/10/20/30-second transient backoff, offline waiting,
  permanent 404/410/decoder auto-skip with a five-failure cap, and reset only on
  READY-and-playing. The service maps Media3 errors and cancels pending retries on
  user pause/stop/seek/change/replacement. It observes network changes and never logs
  exception messages.
- **Prefetch and cancellation:** current playback is no longer a speculative
  `CacheWriter` target; cache probes and signatures are windowed; per-track failures
  continue within the window; coroutine cancellation reaches `CacheWriter.cancel()`
  and closes the source.
- **Queue scale:** the Room v4 queue stores one state row and one small row per entry.
  Position checkpoints update only state, saves encode off-main, and the old JSON
  row is decoded only for upgrades. A load failure degrades to no snapshot. Two-second
  full rewrites are gone; periodic checkpoints are every 15 seconds while playing.
- **UI/presence/wake:** the 250 ms ticker no longer rebuilds 1,200-entry lists;
  presence collapses to the latest operation per account; the player uses
  `WAKE_MODE_NETWORK`.
- **Evidence:** JVM/MockWebServer tests cover the modes and policies; the 42-test
  physical fixture suite covers service refill during buffering, ended resume, safe
  shuffle append, multi-page continuation, 404/5xx/416 recovery, pause winning,
  prefetch cancellation, migration and a 1,200-entry Room restore. This is not
  live-server, multi-hour screen-off or vehicle qualification. A debug UI frame
  capture still showed janky frames in general navigation tests, so zero dropped
  frames is not claimed; a release-mode 1,200-Track UI benchmark remains outstanding.

## 7. Phase 4 — Streaming and recovery

Stream bytes directly with a credential resolved per connection, preserve ranges and
validators, and keep a content-addressed cache identity. Never splice revisions. Respect
user pause/stop.

**Exit scenarios:** seek, next/previous, token renewal while locked, validator change,
416/401/403, network transition without restarting a track.

## 8. Phase 5 — Prefetch and eviction

Consume planner output, enforce the byte ceiling, deduplicate with playback, cancel on
queue/account change, never backfill history.

## 9. Phase 6 — Android Auto completion

Bounded roots, cursor-paged children, deterministic search, unknown-id rejection, shared
queue, service cold start. DHU/vehicle evidence remains outstanding.

## 10. Phase 7 — Play reporting

Report only observed, locally qualified listens with a durable pre-dispatch identity.
Streaming must never create a play.

## 11. Phase 8 — Polish, accessibility and diagnostics

Shared visual tokens, useful empty/loading/error/signed-out states, TalkBack semantics and a
diagnostic bundle that contains no secrets.

## 12. Phase 9 — Independent qualification and release

Independent review against PRD/SPEC/ADRs, dependency audit, clean-checkout build, extended
endurance, fault matrix, storage/account isolation and release signing/publication. The
sideload signing key, tag workflow and v0.1.0 release are in place; Play App Signing, store
listing and staged rollout are not.

## 12.1 Phase 10 — Listener/UX review (2026-12-13)

Implemented the 16-item listener/UX review from the approved plan:

- **Display context and artwork:** additive 1.9.0 `Track`/`RecentTrack`/`PlaylistEntry`
  context and release-year mapping, a bounded per-track fallback for older servers, and
  release-artwork preference in every track creation path.
- **Listener index:** one account-scoped `ListenerIndex` from the portable user-state
  export drives badges, pinned albums and the Home highlight; local mutations merge into
  it.
- **Shuffle mix:** persisted source + inclusive minimum rating; personal favorites/MQL
  sources work on 1.8.0, community sources are capability-gated, and every result passes
  the client dislike guard.
- **Favorites:** true track count with loading/error states, favorite release/artist
  counts, a Releases section (new endpoint with portable-id fallback) and Refresh.
- **Pinned/playlists:** pinned release details rendered above the album grid; Home
  playlists prefer owned, then public/shared, then dynamic, and hide when empty.
- **Track actions:** one long-press host with favorite, dislike and Add to playlist
  (create via idempotent import or revision-guarded append with one conflict retry).
- **Navigation and About:** destination-listener tab selection, tab-root popping, About
  app/server/API versions with refresh.
- **Dynamic counts:** tiles keep the dynamic label; detail shows a bounded `N`/`N+`/no-match
  count and never `0 songs`.
- **Search flow:** 400 ms debounce, two-character minimum, unchanged-query skip, previous
  results retained with a small progress bar, and a one-character hint instead of a false
  "No matches" state.
- **Home polish:** the Shuffle mix card is a large, readable full-width target with a
  54 dp icon tile, title/current-source/subtitle hierarchy and an accessibility description.

Quality gates on the committed branch (`6ddf418`): clean `:core:test`,
`:app:testDebugUnitTest` (156 tests), `:app:lintDebug` (0 errors), `:app:assembleDebug`,
`:app:assembleRelease` and the full 27-test instrumentation suite on the Pixel_9_Pro_XL AVD
all pass. Live phone verification against the user's live 1.8.0 account covers navigation,
metadata, artwork, favorites, pinned, playlists, long-press actions, badges, dynamic counts,
search behaviour and About. The coordinated 1.9.0 server branch
`feat/android-context-and-mix-clean` at `d64a6fb` passes contract/version checks and the full
39-check server prechecks; an authorized deployment is still required for live acceptance of
the self avatar, community mix and release/artist dislike filters.

## 12.2 Phase 11 — Phone voice requests (2026-12-13)

- **App Actions:** `res/xml/shortcuts.xml` declares `actions.intent.PLAY_MEDIA` for artist,
  album, song, playlist and unstructured media. A headless
  `VoicePlayDispatchActivity` receives `MEDIA_PLAY_FROM_SEARCH`, binds one
  `MediaController` to the existing service and finishes before `onResume`.
- **Resolution:** typed `EXTRA_MEDIA_*` slots take precedence over the raw sentence.
  `MusicCatalog.searchTracks` sends the server's `q`, `artist` and `release` filters.
  Ranking normalizes apostrophes, accents, case and punctuation, and rejects a title match
  by a different credited artist when the assistant supplied one. A song queues its album
  and starts at that song; an album starts at track one. "Play my favorites" uses the
  canonical favorites page, removes disliked tracks through the listener index, shuffles
  and starts a `RADIO` queue.
- **Controller boundary:** named assistant packages receive player commands only; they do
  not receive library browse commands. Arbitrary controllers stay rejected and the catalog
  remains the only media authority.
- **Limits:** App Actions is the classic Assistant path. Gemini on the phone does not read
  App Actions and routes only to Google's partner list; AppFunctions is an experimental
  preview and is not adopted. Sideloaded builds may not be indexed by Assistant until a
  Play-published build is registered. See [ADR-0016](docs/adr/0016-phone-voice-playback.md).

## 12.3 Phase 12 — API 1.20.2 target and configurable pagination (2026-12-26)

- **Contract:** v1.20.2 vendored from tag `v1.20.2` at commit `030dc9e`, SHA-256
  `920caa9d…`: 319 paths / 387 operations / 526 schemas. The 53 added operations are
  administrative; no new consumer operation is required by the current product.
- **Page policy:** capabilities now supply account-scoped `defaultPageSize` and
  `maxPageSize`; older servers keep 25 / 100. Every catalog list request is capped by
  the advertised maximum. Phone and cursor feeds continue through `nextCursor`;
  Android Auto composes server pages into complete logical pages without sending a
  local continuation to the server. A changed limit refreshes capabilities once and
  retries only the rejected paged read.
- **Scope:** no new Room, credential, cache-key, queue or consumer surface. The
  administrative/curation additions, WebP-only upload actions and interactive-only
  profile mutations remain unimplemented. Released 1.18 mix/count/presence features and
  older-server fallbacks are unchanged. See [ADR-0020](docs/adr/0020-api-1-20-configurable-pagination.md).
- **Evidence:** unit/MockWebServer tests and the physical SM-S901U1 regression in §34 of
  [VALIDATION.md](VALIDATION.md): 44 device tests passed after a repeated-cursor duplicate
  found on device was fixed, and the debug build launched to the sign-in gate. A live
  account/server, head-unit or vehicle run remains unclaimed.

## 12.4 Android 17 Local Network Protection (2027-01-01)

- **Cause:** Because the app targets API 37 (`targetSdk = 37`), Android 17 blocks private
  RFC1918 LAN connections by default unless `android.permission.ACCESS_LOCAL_NETWORK` is
  declared and granted at runtime. Self-hosted Melodee servers reached over Wi-Fi (including
  split-horizon DNS resolving a public hostname to a LAN IP) require this permission.
- **Changes:**
  - Declared `<uses-permission android:name="android.permission.ACCESS_LOCAL_NETWORK" />` in
    `app/src/main/AndroidManifest.xml`.
  - Added `app/src/main/java/org/melodee/android/LocalNetworkAccess.kt` with API 37+ gating
    (`Build.VERSION_CODES.CINNAMON_BUN`), permission checks, a settings-fallback helper for
    permanently denied prompts, and `Activity` unwrapping.
  - Integrated one-shot runtime permission prompting and `ON_RESUME` re-checking in
    `AuthenticatedMelodeeApp`, `ConnectionScreen` (never blocking sign-in if denied, so
    public-only servers still work), and `SettingsScreen` (API 37+ only).
  - Added unit tests in `app/src/test/java/org/melodee/android/LocalNetworkAccessTest.kt`.
- **Evidence:** targeted and full JVM unit tests, `:app:lintDebug`, and `:app:assembleDebug`
  passed (see §35 of [VALIDATION.md](VALIDATION.md)). Live Android 17 Wi-Fi verification on
  a Pixel 9 Pro XL (`45301FDAS000M0`) passed with authenticated catalog loading and avatar
  retrieval returning HTTP `200`.

## 12.5 Profile avatar URL query fix (2027-01-01)

- **Cause:** `LiveMusicCatalog.accountAvatar()` passed `"api/v1/profile/avatar?revision=$revision"`
  to `ServerOrigin.api(...)`, which feeds the string into `HttpUrl.Builder.addPathSegments(...)`.
  That percent-encoded `?` as `%3F` (`/api/v1/profile/avatar%3Frevision=1`), which both missed
  the route and skipped `ArtworkAuthInterceptor.isArtworkRequest()` (`encodedPath ==
  "/api/v1/profile/avatar"`), omitting the `Authorization` header and returning `401`.
- **Changes:**
  - Updated `app/src/main/java/org/melodee/android/catalog/LiveMusicCatalog.kt` to append
    `revision` via `.newBuilder().addQueryParameter("revision", revision.toString()).build()`.
  - Added regression tests in `LiveMusicCatalogTest.kt` and `ArtworkAuthInterceptorTest.kt`.
- **Evidence:** 235 app unit tests, `:app:lintDebug`, `:app:assembleDebug`, and live Pixel 9
  Pro XL Wi-Fi verification against `music.shildreth.com` confirmed
  `/api/v1/profile/avatar?revision=1` returning `200` (see §35–§36 of
  [VALIDATION.md](VALIDATION.md)).

## 12.6 Dependency check and API 1.21.0 contract refresh (2027-01-01)

- **Dependencies:** Checked Gradle (`9.9.4`) and all 20 pinned dependencies in
  `gradle/libs.versions.toml` against Maven Central, Google Maven, and Android Lint. Only
  `org.robolectric:robolectric` had a newer stable release (`4.18.1` → `4.19`); updated it.
- **API contract:** Vendored byte-identical OpenAPI **1.21.0** from local Melodee tag
  `v1.21.0` (`fea717adb11f8af46415f2ffae0d747041bd1aca`, SHA-256
  `53e3c0f518a3a12d312bcfffd3219ced971483e68ebb2edc1d7a44056f5d93b4`, 1,238,504 bytes;
  320 paths / 390 operations / 528 schemas). Delta over 1.20.2 is +1 path, +3 admin-only
  artist-alias operations, and +2 schemas, with 0 removed or modified; no consumer code
  change required.
- **Docs:** Updated `docs/api/README.md`, `docs/api/CONTRACT.md`,
  `docs/api/MIGRATION-MATRIX.md`, and `README.md`.
- **Evidence:** `:core:test` (96/96), `:app:testDebugUnitTest` (235/235), `:app:lintDebug`,
  and `:app:assembleDebug` passed (see §37 of [VALIDATION.md](VALIDATION.md)).

## 13. Evidence format

Each phase report records the exact commit/build and server revision, commands and results,
device/emulator/host conditions, requirement IDs covered, known failures, and updated
ADRs/fixtures when a decision changed. Write assertions narrowly: a planner test does not
prove disk enforcement; an assembled APK does not prove it launched; fixture evidence is not
live or vehicle qualification.
