# Melodee Android — Technical Specification

**Version:** 0.2
**Date:** 2026-12-22
**Requirements:** [PRD.md](PRD.md) • **Delivery plan:** [IMPLEMENTATION.md](IMPLEMENTATION.md)  
**Decision history:** [ADRs](docs/adr/README.md)

## 1. Delivery boundary

This repository is an authenticated native Android client for **Melodee**. Its Android application has a Compose UI, a Media3 playback service, a live native API catalog and a mandatory sign-in gate. Bundled audio previews are automated-test fixtures only; the app never presents a demo/offline library to a signed-in user.

The full production architecture below is a target specification. A Kotlin policy or coordinator with unit tests is not equivalent to an integrated, qualified streaming subsystem. As of 2026-12-26 the client targets the released native API v1 contract: the vendored **1.20.2** artifact from Melodee tag `v1.20.2` (`030dc9e`), with the prior 1.17.0 release, unreleased 1.17.0-based candidate, local 1.9.0 worktree artifact and 1.6.0 / 1.3.0 baselines retained in the contract history. Device-authorization sign-in, cursor catalog/search, direct authenticated streaming with per-connection credentials, account-scoped queue persistence, a shared bounded audio cache, the prefetch executor, idempotent play reporting and Android Auto browsing/search are implemented and tested against deterministic fixtures. The 2026-12-13 listener/UX review added the listener index, track/release display context, configurable shuffle mix, favorite releases, pinned albums, long-press Track actions, self-avatar plumbing, About versions and dynamic counts; it was exercised on a physical Galaxy S22 against a live 1.8.0 account. The 2026-12-22 API refresh adds complete search totals, Artist/Release sorting, Release count/runtime metadata and primary-artwork awareness; those additions are unit/MockWebServer tested and await live qualification. The 2026-12-26 refresh targets 1.20.2 and adds server-configured page limits: requests are capped by the advertised maximum, and Android Auto composes smaller server pages into complete numeric pages. Those changes are unit/MockWebServer tested and await live 1.20.2 qualification. The earlier 1.9.0 avatar, community-rated mix and release/artist dislike filters also await an authorized deployment. Real range/validator faults, DHU/physical-vehicle testing, a multi-hour soak and endurance remain outstanding. The implementation status table is maintained in [IMPLEMENTATION.md](IMPLEMENTATION.md); measured results belong in [VALIDATION.md](VALIDATION.md).

An approved 2026-12-22 change added the additive native surface behind capability
flags: list-level dynamic playlist counts, seeded cursor paging for Shuffle Mix, and
explicit playback presence with Admin Now Playing threshold visibility. Those additions
were released in Melodee API 1.18.0; the client retains its older-server fallbacks. The
decision and its qualification boundary are in
[ADR-0018](docs/adr/0018-paged-mix-presence-and-list-counts.md). Server-configured page
limits and the published 1.20.2 target are recorded in
[ADR-0020](docs/adr/0020-api-1-20-configurable-pagination.md).
Favorites continuation on servers without seeded paging, bounded playback recovery,
shuffle-safe appends and normalized queue storage are recorded in
[ADR-0019](docs/adr/0019-continuous-mix-recovery-and-queue-scale.md).

## 2. Build and project identity

| Item | Starter selection |
|---|---|
| Installed/application label | **Melodee** |
| Application ID and namespace | `org.melodee.android` — confirm ownership before publication |
| Minimum Android API | 29 / Android 10; compatibility decision subject to review |
| Compile/target API | Compile 37.1 (`compileSdk 37` + `compileSdkMinor 1`), target 37 |
| JDK | 21 (required to run Gradle and compile; Java/Kotlin bytecode target 17) |
| Gradle | 9.9.4 with checked-in wrapper and official distribution checksum |
| Android Gradle Plugin | 9.5.3 with built-in Kotlin and the public `android` DSL |
| Kotlin | 2.5.0 (Kotlin Gradle Plugin); KSP 2.3.16 |
| Compose BOM | 2026.12.00 (Compose UI 1.13.1) |
| Media3 | 1.11.2 |
| Navigation | Navigation Compose 2.10.2 |

These are the latest stable dependency versions at the 2026-12-22 refresh and a deliberately
pinned compatibility baseline. Authoritative dependency values live in `gradle/libs.versions.toml`.
Upgrade as a reviewed change with compatibility/build evidence. The latest Compose and Coil
artifacts require compileSdk 37.1, so the earlier compileSdk 36 hold no longer applies.
Navigation 3 remains a future evaluation; it is not silently mixed with Navigation Compose in
the starter. See ADR-0004, the superseded ADR-0007 and the current ADR-0010.

### Modules

- `:app`: Android application, phone UI, Android Media3 adapters, service and live catalog integration.
- `:core`: Android-independent Kotlin policies/contracts for prefetch and authentication. Keep transport, UI, Android context and credentials out of pure decision logic.

Start with these two modules. Add modules only for a demonstrable ownership, build-isolation or reusable boundary. Feature packages do not require separate Gradle modules. Constructors declare dependencies; one application container owns long-lived service objects.

## 3. Architecture

```mermaid
flowchart TD
    Phone["Phone Compose UI"] --> Session["MediaLibrarySession"]
    Auto["Android Auto host"] --> Session
    System["System media controls"] --> Session
    Session --> Player["Service-owned ExoPlayer"]
    Session --> Queue["Queue state and catalog"]
    Queue --> Planner["Prefetch policy"]
    Planner --> Cache["Bounded account cache"]
    Player --> Source["Cache-aware source resolver"]
    Source --> Cache
    Source --> Auth["Session coordinator"]
    Auth --> API["Native Melodee API"]
    Source --> API
```

Only the service owns the player. The phone uses a MediaController; it does not construct another ExoPlayer or maintain a separate authoritative queue. Android Auto speaks to the same session and catalog. Media3 provides the service/session bridge; it does not make app-specific authentication, queue persistence or cache policy automatic.

The diagram describes production responsibilities, not a mandate for one class per box. The live catalog repository, cache-aware resolver and authenticated session boundary implement the current media path.

## 4. Phone application and visual system

Use Jetpack Compose with Material 3 primitives and a custom theme. The app renders local adaptive/branding artwork and remote server artwork through Coil. Follow [UX-SPEC.md](docs/design/UX-SPEC.md) and [DESIGN-SYSTEM.md](docs/design/DESIGN-SYSTEM.md). Primary navigation remains Home / Search / Library / Settings. Mini-player state is derived from the controller. Now Playing and Queue share the same transport state.

The supplied circular logo is the brand source of truth. Preserve its colors and proportions. Android adaptive-icon layers may provide safe-area padding and a background; do not redraw the mark or replace it with a generated approximation. The installed label has no Beta, Player, Android or StreamBeat suffix. The app requires authentication and does not display an in-app demo catalog.

The app persists preferences and account favorites through DataStore. Save transient navigation state with platform-supported state mechanisms. A screen may use view models for its presentation state, but must not own an authentication refresh timer or player lifecycle.

### Listener index and display context (additive 1.9.0)

- One account-scoped `ListenerIndex` maps the portable user-state export to favorite/disliked track, release and artist sets, track ratings, pinned releases and track→release identity. It drives row badges, the Pinned section, the Home highlight and the shuffle dislike guard. Local mutations update it in place; account change/logout clears it.
- `Track` carries `releaseYear`; display text is `artist · release · year` with unknown segments omitted. Release rows use `artist · year`. Never substitute the app brand for missing context.
- A list payload may omit context on older servers. A bounded resolver (track detail plus one release detail, four in flight, LRU-bounded) fills only returned facts. The starting track is resolved before the first MediaItem is built; no unbounded per-row fan-out is allowed on a 1.9.0 server.
- Track artwork always prefers the release cover when the release is known. The server's track-artwork route also falls back to the release cover as defense-in-depth.
- `ShuffleMix` is a persisted `(source, minRating)` pair with sources Everything, Favorites, My rated and Community rated. Community sources require the `mixFilters` and `communityRatings` capabilities. All results pass `ListenerIndex.disallows` (disliked track, any known disliked release, any known disliked artist). Favorites always obtain a service-owned continuation: confirmed seeded paging, favorite-only random batches, or the canonical favorites cursor, never a silent 100-Track cap mislabelled as the full source.
- Favorite releases use `GET /favorites/releases` when advertised, otherwise portable favorite ids plus bounded release details. Pinned releases are resolved from portable pins and rendered above the paged album grid. Home playlists prefer owned, then public/shared, then dynamic, and hide when empty.
- Dynamic playlist tiles never show a stored entry count. The detail uses a bounded evaluation and shows `N songs`, `N+ songs`, or a no-match state. Static playlists keep their honest entry count.
- A single long-press host opens Track actions (favorite, dislike, Add to playlist). New playlists are created through the idempotent import contract with the first track; existing playlists use a revision-guarded append with one conflict refresh/retry.
- A `NavController` destination listener is the only bottom-tab selection source; a tab tap pops to that tab's root. About reads `ServerInfo` (app/server/API versions) from capabilities, not from a hard-coded value. The self avatar is a revisioned same-origin artwork request with an initial fallback.

### Catalog additions (additive 1.17.0)

- Search section headers may show complete server match totals supplied by `Search.counts`. A missing count is unknown, never zero; the number of loaded rows is never presented as a catalog total.
- Library → Albums and Artists may offer server sort choices only when the connected server version is at least 1.15.0 (the contract has no capability flag). The historical order is the default; a sort change begins a new cursor generation, and a continuation from a superseded generation must not issue a request.
- Release detail uses the server's `trackCount`, `runtimeMs` and `runtimeKnownTrackCount` when present. An absent runtime is omitted; a runtime known for fewer Tracks than the release contains is a lower bound.
- A false `hasPrimaryArtwork` uses the bundled placeholder, including for the detail's track rows, without issuing an owner-artwork request; a true or absent value keeps the existing same-origin artwork path.
- Public-profile browsing, interactive profile settings/avatar writes and the administrative API surface are outside the current client. The device credential is not an interactive recent-auth session.
- From API 1.18 the server may advertise a page-size maximum below the client's local target. Read requests use the effective bound; every continuation remains server-issued. On Android Auto, a numeric page is composed from multiple server pages with any residual server-page items retained locally, never encoded as a server cursor. A changed limit retries only the rejected list read once after refreshing capabilities. The server's default page size and its 1000-item ceiling are not adopted as the app's page target.

## 5. Domain identities and queue

### Stable identity

A production playable reference includes server identity, account identity, catalog track ID, representation and revision if available. A queue entry additionally has a unique entry ID, because the same track may appear multiple times. Never use a signed URL as a database primary key, queue identity or cache identity.

A cache key can be derived from a collision-resistant encoding of:

`serverIdentity | accountIdentity | trackId | representation | revision`

The canonical server identity should survive equivalent trailing slash normalization but must not casually collapse distinct servers, users or ports. Do not include credentials, secret query parameters or expiring signatures in keys or logs. If the server cannot provide an immutable media revision, define a bounded revalidation policy before reusing existing bytes after catalog changes.

### Queue snapshot

Persist queue-entry identities, playback context, actual order, shuffle order/seed where meaningful, repeat mode, index and last useful playback position. Preserve album-disc ordering and duplicate track occurrences. Changes increment a queue generation; asynchronous fetches and restoration must validate the generation before applying results. Store large live queues as small per-entry rows with a small state row, not one unbounded JSON blob; a load failure degrades to an empty restore.

An album request supplies all known tracks in order, selects the requested start index and starts promptly. Large playlists may use repository paging but the player and prefetch planner must know a sufficient authoritative upcoming window. API pagination must not introduce a network dependency at the boundary to an already cached next track.

### Intent and restoration

User pause/stop wins over automatic recovery. Record intended play state separately from temporary buffering. On process recreation restore state as permitted by an explicit user/host request and current auth state. Service discovery or a browse connection alone must not start audible playback. Resume does not mean blindly calling `play()` during application startup. Automatic recovery is bounded: auth stops without skipping, one asset reload is allowed, transient failure uses backoff/connectivity wait, permanent track errors auto-skip up to a cap, and only READY-and-playing resets the limits.

## 6. Cache and prefetch subsystem

### Storage layers

1. In-memory playback buffer managed by Media3.
2. Temporary application-private disk cache for streamed audio.
3. Metadata/artwork cache to render and transition without needless network calls.
4. Durable queue/settings records, which are not downloaded music.

`SimpleCache` and `CacheDataSource` are candidate disk plumbing. `CacheWriter` or compatible preloading APIs can fill planned ranges. Choose one execution strategy in an integration spike; do not fetch the same item through two competing preload mechanisms. A prepare/preload operation is not proof that an entire track is durably cached. Track exact cached byte ranges and completeness.

Do not add Media3 DownloadManager/DownloadService or an offline collection schema. A bounded disposable cache may exist across process restarts but is never presented as a promised persistent download. Android or the application may evict it.

### Planner contract

Inputs: queue generation and context, actual ordered entries, current index/position, durations and estimated sizes when known, existing cached ranges/completeness, byte budget, network/data policy and active-buffer health.

Outputs: an ordered fetch plan and retention priorities. Pure planning logic performs no network I/O, changes no credentials and claims no completed fetch. The `:core` module provides `org.melodee.core.cache.PrefetchPlanner` as this boundary.

| Context | Policy |
|---|---|
| Album | Current track first; remaining album in actual playback order while resources permit. |
| Playlist or long manual queue | Three already-cached previous entries, current track, then at least three upcoming tracks plus optional duration coverage. |
| Shuffle | Plan against actual shuffled order, never original catalog order. |
| Radio/discovery | Plan only known upcoming entries; extend when the server provides more. |
| Single track | Fill the current track when feasible; repeat can reuse it. |

### Priority and budgets

The active player's read demand has first priority. Complete immediately needed missing ranges before speculative distant tracks. Use cancellation and a low concurrency ceiling; reduce or stop background work if active buffer falls below a measured threshold. Account for partial files, unknown lengths, large FLAC files and bytes already allocated. The planner uses estimated sizes to bound its candidate plan. The executor must enforce the actual hard byte budget; it cannot exceed it merely because a track-count target has not been met.

Retention protection is a relative priority inside a hard budget, not an absolute promise. A cache evictor must reserve space for the active track and near-future content before protecting a whole album. LRU alone does not express those priorities. Where whole-album caching is infeasible, degrade to nearest-track coverage and record why. Do not fetch previous tracks solely to populate a retention window.

Candidate tuning: 1 GiB audio budget, 20-minute forward target, three tracks behind/ahead, two background fetches and a 24-hour inactive-entry age ceiling. Validate in the target quality/codec matrix. Keep these parameters centralized and testable; do not promise a number of outage minutes from a byte limit.

### Invalidation

Logout/account change increments account generation, cancels reads/prefetch, stops playback as appropriate, clears credential state and removes account audio. In-flight completions must check the generation before committing. Definitive access withdrawal is not a network outage. Normal token rotation and IP changes do not invalidate already valid cached audio bytes.

Temporary loss of connectivity permits continued use of authorized cached media within the established session. A brand-new session requires the chosen authorization policy; possession of old cache entries must not become perpetual offline access.

## 7. Authentication and source authorization

### One coordinator

Every authenticated API caller uses the same session coordinator, including live catalog queries, prefetch, playback source resolution and listening-event submission. The `:core` module exposes `SessionCoordinator`, an explicit credential-kind model, an account-epoch/generation model and a durable rotation-marker store contract; the `:app` module supplies the Keystore store and HTTP adapters.

The current server publishes two deliberately different native credential families, and the coordinator models them explicitly rather than assuming one:

- **Device authorization** (`melodee-android` public client, browser approval in the server's Auth UI) issues a scoped automation credential with a 30-day absolute lifetime. It is **not eligible** for `POST /api/v1/auth/refresh`; the client refuses locally and never invents renewal. Expiry or a confirmed rejection produces an accurate reauthentication state.
- **Interactive sessions** (browser, invitation, magic link, passkey, Google, bootstrap) issue an opaque rotating credential where the same value is bearer and refresh material. Rotation uses `POST /api/v1/auth/refresh` `{"refreshToken":"<current credential>"}` and returns `rotateAtMillis` and `sessionExpiresAtMillis`.

Use only server-provided deadlines. Never decode an opaque credential or estimate an expiry from a token structure. Rotation uses a configurable safety margin and an elapsed clock for retry intervals, with conservative wall-clock handling for absolute expiry. Android obtains a device credential today; the rotating-session path is implemented and unit-tested but has no Android issuance route.

### Single-flight semantics

Under a coroutine-compatible synchronization boundary:

1. Read current credentials and account generation.
2. If another request has already installed newer valid credentials, use those.
3. If a refresh is needed, allow one exchange to own the old refresh token.
4. Other consumers await the same in-flight result; a cancelled waiter must not accidentally cancel a refresh needed by others.
5. Persist the complete rotated credential pair atomically, then publish the new generation.
6. Discard success from a superseded/logged-out account generation.

A mutex by itself is insufficient if all waiting callers blindly perform a second refresh after taking it. Recheck the generation inside the protected path. Ordinary 401 recovery is bounded; an endpoint-specific permission failure is not proof that every credential is invalid.

### Failure classification

| Class | Behavior |
|---|---|
| Access expiry (session) | Rotate silently; do not pause already authorized cached playback. |
| Access expiry (device) | No renewal exists; report reauthentication and let the user approve the device again. |
| Known pre-send network failure | Retry with backoff when useful; keep credentials. |
| Server unavailable/rate limited | Backoff, honor retry information and preserve state. |
| Credential definitively revoked/expired | Mark reauthentication required; prevent further protected retrieval. Never treat `403` as this case. |
| Rotation response lost / uncertain dispatch | Mark ambiguous; do not automatically replay a potentially consumed token. |
| Account switch during operation | Cancel/discard by generation and cleanup old account state. |

Strict refresh rotation creates a distributed transaction: a server may commit rotation while the client loses the response or crashes before persistence. No purely client-side mutex can make that transaction atomic, and presenting a rotated value on any route revokes the session family. The audited contract publishes no rotation-recovery/idempotency endpoint, so a lost rotation response is an explicit unknown-outcome state: the client stops using that credential and asks for reauthentication instead of replaying it. Any server-side recovery mechanism requires its own security decision; replay checks are never weakened and recovery is never invented.

### Secure storage

Use Android Keystore-protected encryption for credentials in app-private storage. Keystore holds cryptographic keys, not arbitrary token records. Replace the credential pair atomically; define what happens when a key becomes inaccessible or a restore lacks the original key. Exclude credentials/audio from backup where appropriate. Never retain the account password or log tokens, Authorization headers or signed URLs. A demo fixture must never be used to imply that real credentials are securely stored.

### Authenticated byte streaming

The current API has no signed stream URL. `GET /api/v1/tracks/{track_id}/stream` serves bytes to a bearer credential directly, with a strong content-addressed `ETag`, single-range `Range` support, `If-Range`, `If-None-Match`/`304` and `416` for an unsatisfiable range. The transport resolver obtains the **current credential on every connection** (never once per player), preserves `Range` intent, and sends `If-Range` only when a strong validator for that representation is known.

Cache identity is `server/account/track/asset/digest/representation`, so a changed preferred asset or representation cannot reuse or splice another's bytes. A differing response validator or a `416` purges that representation and raises a distinct asset-changed error instead of appending bytes. Fully cached playback reads cache before resolving any credential. Bearer headers are attached only to same-origin API and private-artwork requests, never to arbitrary hosts or redirects, and redirects are not followed.

## 8. Melodee API integration contract

Use the native API. Large Melodee libraries may contain tens of thousands of releases and tens of millions of tracks; never fetch the full library. Every list is a bounded cursor page: `{items,nextCursor}` with `limit` 1–100 (default 25), where `nextCursor` is the only end-of-list signal. Cursors are opaque, account-scoped and bound to the query/filter/sort fingerprint; search returns per-type continuation cursors. Expose incremental “Show more” controls, preserve playlist entry identity (the same Track may occupy two positions), and never present the number of loaded items as a catalog total. Queue construction uses a bounded initial window and loads further pages on demand rather than materializing a huge playlist.

Do not infer an OAuth/OIDC flow, HLS endpoint or server queue feature merely because another client library supports it. Audit the exact target server revision and record sanitized request/response fixtures for:

- Server discovery/version and base URL behavior.
- Login, refresh rotation, logout/revocation, expiry, clock skew and error classification.
- Catalog IDs, albums/discs/tracks, playlist order/duplicates, search and favorites.
- Pagination, filtering, nullability and safe mutation semantics.
- Direct stream authorization, range/validator behaviour, cache policy and redirects.
- Full and ranged GET, HEAD, response codes, length/type, seeking and cancellation.
- Artwork types/sizes, cache validators and missing-image behavior.
- Listening history and `POST /api/v1/plays` qualification/idempotency.

Typed OkHttp calls plus kotlinx.serialization are the implemented network stack; the client
decodes responses directly without Retrofit. Add dependencies when implementing tested
adapters, not merely to satisfy an architectural checklist. A shared auth coordinator is
authoritative; an OkHttp Authenticator is only an adapter and must not recursively invoke
itself, deadlock its dispatcher or retry unsafe mutations without a replay policy.

Direct progressive streaming is the initial path. Evaluate original formats and optional server transcoding from real capabilities. Do not require HLS packaging or a CDN to run a personal Melodee server.

## 9. Android Auto

Media3 `MediaLibraryService` exposes browsable/playable nodes and one session. Android Auto renders its host experience; phone Compose screens are not projected to the head unit. Brand colors/artwork and content hierarchy can influence presentation within host rules. Treat car mockups as UX references, not pixel-perfect custom-layout commitments.

The authenticated Android Auto hierarchy exposes Home, Library, Playlists and Favorites. Bound each level using host hints and grouping. The host asks for page numbers while the server exposes opaque cursors, so the catalog keeps one cursor chain per browsable node and advances it at most one server page per host page request; a request for page 3 never downloads the library. Search supports catalog matching and deterministic playable resolution.

Media3 search callbacks and request metadata handle search-to-play requests. Do not implement legacy `onPlayFromSearch` as if it were a `MediaLibraryService` callback. Unknown IDs return an appropriate library error; arbitrary external URIs must not be played simply because an untrusted controller submitted them.

Phone voice has a separate, deliberately narrow entry surface. A headless
`VoicePlayDispatchActivity` receives classic-Assistant `MEDIA_PLAY_FROM_SEARCH` intents and
submits one `RequestMetadata.searchQuery`/extras request to the same session. Media3's
legacy session stub has already translated `onPlayFromSearch` into `onSetMediaItems`; the
service resolves the typed `EXTRA_MEDIA_TITLE`/`EXTRA_MEDIA_ARTIST`/`EXTRA_MEDIA_ALBUM`
slots through the server's filtered `/tracks` read (title, credited artist, release) and a
punctuation-insensitive rank. Raw sentences are split at " by " only as a fallback. A song
queues its album; an album starts at its first track; an artist starts at its first
server-listed release. "Play my favorites" / "play my liked songs" uses the canonical
favorites page (not the server random endpoint, whose favorite filter older deployments do
not honor), removes disliked tracks through the account listener index, shuffles the
bounded page and starts a `RADIO` queue. A request never walks the library and never exceeds
a bounded page.
Named assistant packages receive player commands only, never library browse commands, and
the catalog still validates every media id. App Actions is the classic Assistant
mechanism; Gemini on the phone does not read App Actions and its partner list is not
app-controlled. AppFunctions is not adopted in this release. See
[ADR-0016](docs/adr/0016-phone-voice-playback.md).

Use explicit AudioAttributes with automatic focus handling where chosen. Steering-wheel and host controls operate session commands. Audio output volume belongs to platform/vehicle policy. Calls and navigation prompts are validated separately. Car setup preferences are reached from phone Settings and must not imply the app can override host auto-launch/auto-resume policy.

Production qualification includes DHU, real phones, wired/wireless connections, cold service launch, locked-screen renewal, voice queries, error states, missing art, host limits and focus transitions. Native Android Automotive OS requires a separate packaging/distribution review.

## 10. Data, lifecycle and diagnostics

The app uses Room for account-scoped queue snapshots, catalog metadata and legacy migration, and DataStore for preferences/account metadata. A bounded retry outbox remains appropriate for listening events. A single in-memory object is not durable persistence. WorkManager is for deferrable synchronization/cleanup; do not depend on periodic jobs for a three-minute token-renewal deadline or active playback continuity.

Register `ConnectivityManager` callbacks for state changes but treat connectivity reports as hints: a network can be present while the server is unreachable. Measure request results and buffer health. Do not equate a signal-strength icon with guaranteed throughput.

Use local structured diagnostics with event categories, correlation IDs, elapsed timings, queue/account generation identifiers that cannot reveal secrets, retry counts and failure classification. Redact before storage. Sanitized export is user-triggered. Diagnostic logs should not include song titles unless the user explicitly enables that detail, and must never include credentials or signed media URLs.

## 11. Testing boundaries

Pure-core tests prove deterministic planning and auth coordination. HTTP contract tests prove endpoint semantics. Android instrumentation proves actual service/controller behavior. DHU proves one host integration. Real-device endurance and fault injection prove the targeted listening journey. None substitutes for the others.

Tests should exercise duplicate queue items, unknown durations/sizes, huge tracks, exact budget boundaries, shuffle edits, cancellation, account changes, concurrent renewals, old-token 401 bursts, storage failures, lost rotation responses and paused intent during recovery. Keep implementation reports explicit about tests not executed due to environment constraints.

## References

- [Media3 background playback](https://developer.android.com/media/media3/session/background-playback)
- [MediaLibraryService](https://developer.android.com/media/media3/session/serve-content)
- [Car browse hierarchy](https://developer.android.com/training/cars/media/create-media-browser/content-hierarchy)
- [MediaSession.Callback](https://developer.android.com/reference/androidx/media3/session/MediaSession.Callback)
- [Media3 preload manager](https://developer.android.com/media/media3/exoplayer/preloading-media/preloadmanager)
- [SimpleCache](https://developer.android.com/reference/androidx/media3/datasource/cache/SimpleCache)
- [CacheDataSource](https://developer.android.com/reference/androidx/media3/datasource/cache/CacheDataSource)
- [Android Keystore](https://developer.android.com/privacy-and-security/keystore)
- [Android network state](https://developer.android.com/develop/connectivity/network-ops/reading-network-state)
- [Melodee native API audit target](https://github.com/melodee-project/melodee-rs/blob/main/docs/src/content/docs/api/melodee-api.md)
