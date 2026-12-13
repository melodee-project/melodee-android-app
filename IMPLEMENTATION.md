# Melodee Android — Implementation Plan and Status

**Date:** 2026-12-11 • **App:** 2026.12.1
**Read with:** [PRD.md](PRD.md), [SPEC.md](SPEC.md), [ADRs](docs/adr/README.md), [CODING_AGENT_PROMPT.md](CODING_AGENT_PROMPT.md)

## 1. What this repository delivers

An authenticated native Android client for Melodee, migrated to the **audited current**
native v1 API. It has a branded Compose UI, a service-owned Media3 player, a
cursor-paged live catalog, a Keystore-backed credential record, direct authenticated
byte streaming and Android-independent policy foundations. Authentication is mandatory:
there is no offline catalog, demo library or user-managed download.

| Area | Delivered | Production qualification remaining |
|---|---|---|
| Build | Root Android Studio/Gradle project, wrapper, version catalog, release assembly, signed sideload release workflow | Play Store signing/publication, dependency update cadence |
| Branding | Melodee installed name and supplied circular badge | Final store artwork and package ownership confirmation |
| Phone UX | Home, Search, Library, Settings, album/playlist details, artist detail with verified related artists, player/queue, device-approval sign-in gate, Track/Artist/Release hearts, 1–5 ratings, dislikes and pins (embedded detail state), hearted-Artist list, configurable Home **Shuffle mix** (Everything/Favorites/My rated/Community rated), favorite-release/union-count Home highlight, track artist·release·year and release cover everywhere, release artist·year, self avatar, About app/server/API versions, favorite Releases, Pinned albums first, owned/shared/dynamic playlist strip, long-press Track actions with Add to playlist, favorite/dislike badges, dynamic-playlist bounded counts, tab-root navigation; Home “At a glance” catalog/listening/library counters with explicit refresh; targeted playlist refresh on Library/Home | Accessibility/performance audit, final visual review and authorized 1.9.0 server deployment for avatar/community live acceptance |
| Playback | Real Media3 service/controller, direct authenticated streaming, account-scoped queue/position/shuffle bookmarks, foreground notification | Live playback verified on a physical phone against the dev stack (2026-12-05); live range/expiry faults, codec qualification and endurance remain |
| Android Auto | Live MediaLibraryService hierarchy, cursor→page bridge, search and shared queue | DHU projected successfully on a Pixel 9 Pro XL (Auto 18.1) on 2026-12-05; physical-vehicle qualification remains |
| Prefetch | Context-aware planner + bounded `CacheWriter` executor over the shared cache, including an unknown-content-length byte ceiling | Real disk-full/large-FLAC/throughput/eviction measurements |
| Auth | Device-authorization grant, least-privilege scopes, Keystore atomic persistence, honest non-renewable lifecycle; rotating-session path implemented and unit-tested | Live grant exercised on the local dev stack; every deployment must still register `melodee-android` |
| Streaming identity | Content-addressed cache identity, per-connection credentials, `If-Range` validation, 416/401/403 handling | Live validator/range/expiry faults |
| Play reporting | Durable idempotent outbox, single-flight flush, exponential retry backoff, local qualification, server re-qualification | Live completed/qualified play observed; delayed outbox flush across a reboot observed |
| Artwork | Bounded Coil memory/disk caches, ETag/304/no-store handling, credential scoped to same-origin artwork | Live artist/release artwork loads observed; repeat-open produced no artwork request |
| Docs | Migration matrix, audited contract provenance, condensed contract, fixtures, ADRs, validation | Update with evidence after every phase |

This is the current implementation boundary; [VALIDATION.md](VALIDATION.md) is
authoritative for checks actually executed. A feature's presence here is not evidence
that it was verified on a live server, a head unit or a vehicle.

### Current build baseline

Gradle 9.6.1 (official wrapper and checksum), Android Gradle Plugin 9.5.3 with built-in
Kotlin, Kotlin 2.4.21, KSP 2.3.14, JDK 21, compile/target SDK 36 and minimum SDK 29. See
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
| Upstream commit | `3929300fe8b95018d35ee0f2aaaf792f1cdfaf98` (tag `v1.6.0` / `api-v1.6.0`) |
| Contract | OpenAPI 3.1.0, `info.version` 1.6.0, 222 paths, 275 operations, 331 schemas |
| Contract sha256 | `6990fd53df470d09e22a5d3ae2c8d36cba4a3d6e559eabff908ee8126193c98e` |
| Vendored copy | [docs/api/openapi-v1.json](docs/api/openapi-v1.json) (byte-identical, 741,770 bytes) |
| Recorded prior baseline | `1.3.0` at `9495ab1a218eccb4416b7417503bf3099a3b9edd` (sha256 `b8813675…`, 212 paths / 257 operations / 304 schemas); superseded additively at wire level by `1.6.0` (10 new paths, 18 new operations, 27 new schemas, 0 removals). |

Per-request mapping, credential/scope, pagination, caching, error behaviour, status and
test evidence: [docs/api/MIGRATION-MATRIX.md](docs/api/MIGRATION-MATRIX.md).

### Migration status

| Phase | Status | Evidence / remaining work |
|---|---|---|
| 0 Baseline | Complete | Repository revisions and pre-change validation recorded in [VALIDATION.md](VALIDATION.md). |
| 1 Contract audit | Complete for the committed contract | OpenAPI verified against the route table, middleware, handlers, DTOs and integration tests. Twelve documentation discrepancies are recorded in [docs/api/README.md](docs/api/README.md). |
| 2 Auth and networking | Device authorization implemented; live grant exercised; rotating sessions implemented and unit-tested | `GET /auth/capabilities` discovery, `POST /auth/device/code|token` polling, `melodee-android` public client id, least-privilege scopes, `DELETE /auth/automation-tokens/self`, exact expiry from the server. A real device grant was completed on the local dev stack (2026-12-05). Session path: `POST /auth/refresh` with `{refreshToken}`, single-flight, `IN_FLIGHT` marker, unknown-outcome model. **Every deployment must register the client id.** |
| 3 Catalog, search and queue | Implemented on cursor pages | Releases/Tracks/Artists/search/favorites/playlists with opaque cursors, per-type search cursors, debounce + generation guards, Android Auto page→cursor bridge, duplicate-preserving playlist entries. Library/Home targeted playlist refresh appears without a process restart, dynamic playlists show a dynamic label rather than `0 songs`, and dynamic membership is re-evaluated on each open. Artist/Release favorites, ratings, dislikes and pins are read from embedded detail state; hearted artists render in Library → Favorites. Tracks summaries display only API-provided fields; detail metadata already known from a release/credit response is carried forward without per-row N+1 hydration. Home stats read `/stats/catalog`, `/stats/listening` and `/user-state/export`. The 1.6.0 additions load `/artists/{id}/relationships` on the artist screen (404 is empty) and `/tracks/random` for the Home shuffle mix. |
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
  formally in the vendored 1.6.0 contract; a server that returns 404 still simply omits this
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

### 6.3 Contract 1.6.0 catalog additions

Two additive OpenAPI 1.6.0 operations are now part of the live catalog:

- **Artist relationships** — `GET /api/v1/artists/{artist_id}/relationships` returns
  `{items:[ArtistRelationship]}`. The client maps only the display/navigation facts into
  `ArtistRelationship`, filters blank targets, de-duplicates by relationship id and renders
  a "Related artists" section on the artist screen. A `404` means the deployment predates
  1.6.0 and is treated as an empty list; any other failure is non-fatal for the artist
  screen and leaves the loaded artist and releases visible.
- **Shuffle mix** — `GET /api/v1/tracks/random` returns an unpaged `PageTrack`. Home offers
  an understated "Shuffle mix" action that requests a bounded `limit` with
  `excludeDisliked=true`, then starts the result with `QueueContext.RADIO`. An empty
  selection or a `404`/unavailable response produces a short message rather than an empty
  queue.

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
- `playlistSubtitle(playlist)` is the shared label rule. Dynamic playlists prefer a
  non-blank server description on Home tiles/Auto and otherwise say `Dynamic playlist`;
  the compact Library row always says `Dynamic playlist`. Static playlists keep the
  honest `countLabel(entryCount, "song")` text. The Home tile eyebrow reads
  `DYNAMIC PLAYLIST` when applicable.
- `LiveMusicCatalog.playlistTracks(id)` never serves or pins a dynamic playlist's
  evaluated tracks in the in-memory cache, so a subsequent open performs a fresh server
  evaluation (including random ordering). Static/concert playlists remain cached.
  `playPlaylist(id)` reuses the evaluation already visible on the open detail screen
  instead of evaluating a dynamic playlist a second time.

Verification for this work is in [VALIDATION.md](VALIDATION.md) §26. It is
MockWebServer/JVM unit evidence only; no live 1.6.0 server, phone, DHU or vehicle was
exercised for these playlist changes.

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

Evidence: 156 Android JVM tests, `:core:test`, `:app:lintDebug`, `:app:assembleDebug`, and
live phone verification against `music.shildreth.com` (1.8.0) for navigation, metadata,
artwork, favorites, pinned, playlists, long-press actions, badges, dynamic counts and About.
The coordinated 1.9.0 server worktree (branch `feat/android-context-and-mix-clean`, contract
1.9.0, API tests/prechecks green) provides the avatar, community and extended random
filters; an authorized deployment is still required for live acceptance of those three.

## 13. Evidence format

Each phase report records the exact commit/build and server revision, commands and results,
device/emulator/host conditions, requirement IDs covered, known failures, and updated
ADRs/fixtures when a decision changed. Write assertions narrowly: a planner test does not
prove disk enforcement; an assembled APK does not prove it launched; fixture evidence is not
live or vehicle qualification.
