# Melodee native API v1 — Android implementation contract

- **Status:** implemented against the released **1.17.0** contract; **not** a live-server,
  head-unit or vehicle qualification.
- **OpenAPI input:** [openapi-v1.json](openapi-v1.json) (1.17.0, tag `v1.17.0`), provenance in
  [README.md](README.md). Prior baselines: the local 1.9.0 worktree artifact, 1.6.0 and 1.3.0.
- **Per-feature detail:** [MIGRATION-MATRIX.md](MIGRATION-MATRIX.md).
- **Client entry points:** `app/src/main/java/org/melodee/android/live/api/`,
  `live/auth/`, `live/cache/`, `live/catalog/`, `live/report/`, `artwork/`.
- **Decision records:** [ADR-0014](../adr/0014-native-api-v1-device-authorization.md)
  (credential model), [ADR-0015](../adr/0015-listener-index-display-context-and-mix.md)
  (listener index, display context, shuffle mix and self avatar) and
  [ADR-0017](../adr/0017-api-1-17-catalog-adoption.md) (API 1.17.0 adoption and scope).

## 1. Transport and origin rules

- Base URL is an HTTPS origin (`scheme://host[:port]`), with no path, query, fragment or
  user-info. Cleartext loopback is accepted only in debug builds for emulator and
  `MockWebServer` tests.
- API requests use `Authorization: Bearer <opaque credential>`. Credentials are never
  attached to artwork or media URLs on another origin.
- `followRedirects = false`, `followSslRedirects = false`, `retryOnConnectionFailure = false`.
  A redirect is never followed with a credential attached.
- The client never sends `Origin` or `Sec-Fetch-*`: the server chooses the cookie/browser
  credential shape from those headers, and an app must receive the native bearer shape.
- JSON is parsed with unknown fields ignored and null-for-non-null fields coerced to their
  declared default.

## 2. Authentication

### Discovery

`GET /api/v1/auth/capabilities` is public and is used before sign-in. It reports which
interactive methods a deployment configured (`magicLink`, `recovery`, `passkey`, `google`),
whether browser sessions are available, and the installation bootstrap state. It does **not**
advertise the device grant; the grant is gated by the registered public client id.

`GET /api/v1/capabilities` is **authenticated** and is only called with a credential.

### Device authorization (the Android workflow)

1. `POST /api/v1/auth/device/code` — `{"clientId":"melodee-android","scopes":[…]}` returns
   `{deviceCode, userCode, verificationUri, expiresIn, interval}`. `verificationUri` is the
   server's Auth UI approval page (`{publicBaseUrl}/auth/device`), validated to remain on the
   configured origin before it is opened in the system browser.
2. The user signs in to the server in the browser and approves the code. The app never
   collects a password and never sees browser cookies.
3. `POST /api/v1/auth/device/token` — `{"clientId":"melodee-android","deviceCode":"…"}` is
   polled at the server's interval. Outcomes: `authorization_pending`, `slow_down` (+5 s),
   `access_denied`, `expired_token`, `invalid_client`, plus HTTP 429 without `Retry-After`.
4. A successful poll returns `{accessToken, tokenType:"Bearer", expiresIn, scopes[]}`.

This credential is a scoped **automation credential**:

- absolute lifetime of 30 days (`expiresIn = 2592000`), derived from the server value, never
  from decoding the opaque token;
- **not eligible** for `POST /api/v1/auth/refresh`; the client refuses locally before any
  request and never fabricates renewal;
- revoked with `DELETE /api/v1/auth/automation-tokens/self`;
- `POST /api/v1/auth/logout`, `/auth/sessions` and `/auth/preferences` reject it with `403`.

### Deployment requirement (narrow, explicit)

The server registers device clients with `MELODEE_DEVICE_CLIENT_ID` (primary) and
`MELODEE_DEVICE_CLIENT_IDS` (full list). Defaults are `melodee-cli` and `meloamp`; setting
the list **replaces** the defaults. A deployment serving this app must include
`melodee-android`:

```text
MELODEE_DEVICE_CLIENT_IDS=melodee-cli,meloamp,melodee-android
```

and must serve the Auth UI approval page at `{MELODEE_PUBLIC_BASE_URL}/auth/device`.
`melodee-android` is a public client id with no secret. The app never impersonates
`meloamp` or `melodee-cli`.

### Granted scopes (least privilege)

| Scope | Used for |
|---|---|
| `catalog.read` | releases, artists, tracks, search, favorites list, artwork, stream |
| `catalog.favorite.write` | `PUT`/`DELETE /api/v1/{tracks\|artists\|releases}/{id}/favorite` |
| `listener.read` | listener state, history, recently played, playlists |
| `listener.write` | Track/Artist/Release ratings, dislikes and pins |
| `playback.report` | `POST /api/v1/plays` |

### Rotating interactive sessions

The server also issues opaque **session** credentials (15-minute rotation, 30-day family
expiry) from browser, invitation, magic-link, passkey, Google and bootstrap flows. The same
value is bearer and refresh material:

`POST /api/v1/auth/refresh` — `{"refreshToken":"<current credential>"}` →
`{accessToken, rotateAtMillis, sessionExpiresAtMillis, accountId}`.

The coordinator implements this path with a single-flight exchange, a crash-safe pre-dispatch
marker, a two-minute safety margin, atomic replacement, account-generation checks and an
explicit unknown-outcome state. Two rules drive the design:

- presenting a rotated value on **any** route revokes the session family, so a possibly
  consumed credential is never replayed;
- every refresh failure is `401` with code `unauthenticated`, so the reason is treated as a
  best-effort classification and the outcome is always "re-authenticate".

The Android device grant does not issue a session credential today, so this path is
exercised by deterministic tests rather than by a live login.

## 3. Errors

```json
{ "error": { "code": "invalid_cursor", "message": "cursor is not valid", "fields": [] } }
```

- The legacy flat `{"code","message","correlationId"}` shape is still parsed for mixed
  deployments.
- JSON-extractor rejections are plain text with no envelope; the client falls back to
  `http_<status>` and never invents a code.
- `401` → `UnauthorizedApiException`: the only credential-recovery signal.
- `403` → `ForbiddenApiException`: insufficient authorization; never rotates a credential,
  replays the request or signs the user out.
- `404`/`409`/`410` on a track or asset → missing or unplayable media.
- Every response carries `X-Request-Id`; it is not persisted or logged with credentials.

## 4. Pagination

Every list is `{ "items": [...], "nextCursor": "…" | absent }`.

- `limit` 1–100 (default 25); `0` or `>100` is a plain-text `400`.
- `nextCursor` is the **only** end-of-list signal. A full page is not proof of more data;
  a loaded count is never presented as a catalog total.
- Cursors are opaque, account-scoped and bound to the query/filter/sort fingerprint
  (`/tracks`, `/search`); a foreign or mismatched cursor is a `400 invalid_cursor`.
- `/search` returns per-type continuation cursors in `nextCursors`; a cursor is valid only
  with its matching `type`.
- The client detects repeated cursors and stops, discards superseded generations, and keeps
  loading/empty/end-of-list/cancelled/failed as distinct states.

Android Auto supplies page numbers. `LiveMusicCatalog` keeps one cursor chain per browsable
node and advances it at most one server page per host page request, so a host asking for
page 3 after pages 1–2 costs exactly one request and the library is never fetched whole.

## 5. Catalog model

| User-facing term | Server entity | Notes |
|---|---|---|
| Album | **Release** | `ReleaseDto {id,title,kind,classification,originalYear,revision,mainArtist}` |
| Album detail | `ReleaseDetail` | Ordered `tracks[]` of `MembershipDto {id,discNumber,position,isAddition,displayTitle?,track{id,title}}`. Complete and unpaginated; order is `(disc,position,id)`; duplicate tracks are legal and identity is the membership id. Carries account-scoped `listenerState`. |
| Song | **Track** | `TrackDto {id,title,durationMs?,favorite}` in lists; `TrackDetail` adds `preferredAsset`, genres, credits, bounded memberships and account-scoped `listenerState`. |
| Artist | Artist | List items are `{id,name}` only; detail adds `kind`, `aliases`, a bounded nested release page, real counts and account-scoped `listenerState`. |

User-facing copy keeps "album" and "song"; identities are Releases and Tracks.

## 6. Streaming

`GET /api/v1/tracks/{track_id}/stream[?asset=<assetPublicId>]`

- Direct bytes with a bearer credential; there is no JSON endpoint that mints a URL and no
  signed URL anywhere in the current API.
- `Range` (single inclusive range), `HEAD`, `If-Range` (exact ETag match; a mismatch returns
  `200` with the full representation), `If-None-Match` (`304`, no body), `416` with
  `Content-Range: bytes */<total>`.
- `ETag: "sha256:<asset digest>"` is content-addressed: a preferred-asset change produces a
  new validator, which is exactly what prevents splicing two revisions.
- `Cache-Control: private, max-age=0, must-revalidate`; `Accept-Ranges: bytes`.
- The server does not transcode. `Content-Type` follows the stored format
  (`audio/flac`, `audio/mp4`, `audio/ogg`, `audio/wav`, otherwise `audio/mpeg`).
- `?asset=` pins an immutable revision. When the client does not know the asset id it streams
  the current preferred asset and relies on the strong validator plus a content-addressed
  cache key.

Client rules:

- resolve the current credential on **every** connection (`MelodeeStreamDataSource`), never
  capture an `Authorization` header for the player's lifetime;
- send `If-Range` only for a resumed range with a known strong validator;
- treat a differing response validator, or a `416`, as an asset change: purge that cache
  representation instead of appending bytes;
- cache identity is `server/account/track/asset/digest/representation`; transport URLs and
  tokens never enter it, and a fully cached track plays without resolving a credential;
- playback and prefetch share the same bounded `SimpleCache` and the same data source, so a
  prefetched track is a playback hit and two downloads of the same bytes cannot race;
- reconnection respects user intent: pause/stop wins.

## 7. Playback reporting

`POST /api/v1/plays` — `{eventId, trackId, playedMs, completion, occurredAtMillis?}` where
`playedMs` is **milliseconds**, `completion` is `completed|skipped|interrupted|unknown`, and
`eventId` is a client-generated identity stable across retries.

- `201` for a newly stored event, `200` for an idempotent replay (`recorded:false`).
- The server re-qualifies every event (`policyRevision`): a play must be live-sourced, not
  `skipped`/`unknown`, not longer than `duration + 2 s`, and at least 30 000 ms **and** 50 %
  of the verified preferred-asset duration.
- Streaming bytes never records a play.
- The client generates the identity before dispatch, persists it in a durable outbox and
  retries the same identity, so a lost response cannot double-count.
- A replay does not update the stored row, so an `eventId` is never reused to "correct" a play.

## 8. Artwork

| Route | Cache policy | Notes |
|---|---|---|
| `GET /api/v1/artworks/{artist\|release\|track\|playlist}/{id}` | `public, max-age=300` | Current artwork at the server's 500 px variant; JPEG placeholder (200) when the owner has none; strong ETag and 304. Private playlist art requires the owner's credential and is `private, no-store`. |
| `GET /api/v1/artworks/{artworkId}/{revision}/{size}` | `public, max-age=31536000, immutable` | Size must be `100`, `250` or `500`; any other size is 404. |

The app requests only the owner route, uses one bounded Coil loader (15 % memory, 256 MiB
disk) separate from the audio cache, and attaches the current credential only to same-origin
`/api/v1/artworks/` requests. Coil's default cache strategy honours `Cache-Control`, `ETag`,
`If-None-Match`, `304` and `no-store`.

## 8.1 Additive 1.9.0 listener/UX fields

The local 1.9.0 worktree adds the following, all optional to the client until the
`/capabilities` flags say otherwise:

| Area | Addition | Client rule |
|---|---|---|
| Track display | `artistId`, `artistName`, `releaseId`, `releaseTitle`, `releaseYear` on `Track`, `RecentTrack`, `PlaylistEntry`; `TrackMembershipRef.releaseYear` | Fill missing values only from a real detail response; never invent an artist, release or year. |
| Random mix | `favoriteOnly`, `minRating`, `ratingSource=mine\|community`, `minCommunityRatingCount`, `excludeDislikedReleases`, `excludeDislikedArtists` | The app sends all dislike flags; community sources stay disabled unless `mixFilters` and `communityRatings` are both advertised. |
| Favorites | `GET /api/v1/favorites/releases` | Fall back to portable favorite release ids plus release detail reads on older servers. |
| Avatar | `GET /api/v1/profile/avatar` (device credential, `listener.read`) and `Principal.avatarRevision` | Build `?revision=` URLs, attach the bearer only on the same origin, fall back to the display-name initial on 404/offline. |
| Portable state | `PortableTrackRef.releaseId`, `releaseYear`, `artistId` | Used for Release badges, pinned releases and the Home highlight ranking. |
| Artwork | Track artwork route falls back to the representative Release cover | Kept as defense-in-depth behind explicit release-art URLs. |
| Capabilities | `trackContext`, `mixFilters`, `communityRatings`, `favoritesReleases`, `accountAvatar` | Missing flags mean "not supported", not "send the filter anyway and hope". |

These fields are additive; a 1.6.0/1.8.0 server keeps the app's fallback paths, including
bounded per-track detail context and a display-name avatar initial.

## 8.2 Additive 1.17.0 catalog fields

The released 1.17.0 contract adds the following consumer-facing fields and parameters.
Each is optional to this client so older deployments keep working:

| Area | Addition | Client rule |
|---|---|---|
| Search | `Search.counts` with complete `artists`/`releases`/`tracks` totals | Show totals in section headers only when present. A missing count is unknown, never zero; loaded pages are not totals. |
| Catalog sorting | `sort`/`direction` on `GET /api/v1/artists` (`artist`, `created`) and `GET /api/v1/releases` (`mainArtist`, `release`, `originalYear`, `created`, `updated`) | Offer the controls only when `serverVersion` is at least 1.15.0 because there is no capability flag. The default remains the historical server order. Changing sort starts a new pager generation and cursor chain; a stale continuation is rejected before fetch. |
| Release metadata | `ReleaseDetail.trackCount`, `runtimeMs`, `runtimeKnownTrackCount` | Prefer the server count, fall back to the loaded membership count on older servers. Omit an absent runtime; mark a runtime known for fewer Tracks than the release contains as a lower bound (`+`). |
| Release artwork | Optional `hasPrimaryArtwork` on Release summaries/details | A false value uses the bundled placeholder for the Release and its detail track rows without an owner-artwork request. True or absent keeps the same-origin owner route and its server fallback. |
| Artwork limit | Optional `maxArtworkBytes` capability | Present in the contract but not consumed in the app; there is no image-upload surface. |

Not adopted by this client: the admin artwork provider/merge/ingest/storage surfaces;
interactive-only `GET/PATCH /profile/settings` and `POST/DELETE /profile/avatar` (the
device credential must not satisfy recent authentication); and public-profile browsing
(`/public/profiles/...`), a separate social product surface. These exclusions do not
reduce what the client can read for the signed-in account.

## 8.3 Unreleased additive playback and list capabilities

The following are additive to 1.17.0 in the unreleased Melodee server tree and carry
no API version bump yet. The Android client uses them only when the corresponding
`/api/v1/capabilities` flag is true; the 1.17.0 fallbacks remain.

| Area | Addition | Client rule |
|---|---|---|
| Dynamic list counts | `GET /api/v1/playlists` accepts `includeDynamicCounts=true`; Playlist rows may carry optional `resultCount` and `hasMoreMatches`. Capability: `playlistListCounts`. | Request counts only for the Library Playlists chain. Missing remains unknown and must not render as zero; a confirmed zero is “No matches”. The client makes no per-row `/evaluations` calls. |
| Seeded mix paging | `GET /api/v1/tracks/random` accepts optional `seed` and `cursor` and returns `nextCursor` for the stable sequence. Capability: `seededRandomPaging`. | The first page is 100 Tracks; the playback service requests the next page when 90% of the effective queue is consumed and appends it while the source continues. `nextCursor` is opaque, not a UUID. |
| Explicit presence | `PUT /api/v1/playback/presence` with JSON `{trackId, playbackId, positionMs, playedMs, state}` and `DELETE /api/v1/playback/presence?trackId=…&playbackId=…`; both return 204. Capability: `nativePlaybackPresence`. | Presence is operational state, tagged by occurrence and never queued as a play. The terminal `POST /api/v1/plays` remains the only listening fact. |
| Presence-aware streaming | Documented `X-Melodee-Presence: explicit` request header on the stream route. | Sent only when `nativePlaybackPresence` is advertised, so prefetch and cache requests cannot overwrite Admin Now Playing. |
| Admin progress | `GET /api/v1/admin/now-playing` exposes optional `playedMs` and `scrobbleThresholdReached`. | Server-computed for the Admin UI; the Android client does not consume this administrative response. |

The capability flags are `playlistListCounts`, `seededRandomPaging` and
`nativePlaybackPresence`. A server that does not advertise them keeps the descriptive
playlist label, the finite one-shot mix and stream-inferred presence. The candidate also
documents `PageTrack.nextCursor` as an opaque string rather than a UUID format, because a
seeded continuation is account/seed/filter-bound; the Android client already treats every
cursor as opaque.

## 9. Unsupported controls

Artist, Release and Track detail responses embed the authenticated caller's
`listenerState` — `{favorite, rating?, disliked, pinned}`. The current contract also
provides per-entity favorite, rating, dislike, pin and listener-state resources.
Removing a rating uses `DELETE` (0 is not a valid stored rating). Removed rather than
faked: username/password and Google sign-in (no usable Android workflow), server-side queue
(does not exist) and offline metadata mirror (removed in database v3). Playlist mutation is
now limited to the add-to-playlist path (idempotent import create, revision-guarded entry
append); edit/reorder/delete are still not implemented. Public-profile editing and
public-profile browsing are additionally outside the current product surface; the client
does not present them as unavailable controls.
See §6 of [MIGRATION-MATRIX.md](MIGRATION-MATRIX.md).

## 10. Not qualified

- A live **1.8.0** account/deployment was exercised from the physical phone for the
  listener/UX review (navigation, metadata, artwork fallbacks, favorites, pinned albums,
  playlists, long-press actions, badges, dynamic counts and About). That is not a
  qualification of the additive **1.9.0** or **1.17.0** contract. Search totals, catalog
  sort, release runtime/count and the primary-artwork flag are implemented and
  unit/MockWebServer tested; a live 1.17.0 deployment still requires authorized
  qualification.
- The paged Shuffle Mix, list-level counts and explicit presence are implemented and
  unit/MockWebServer tested against the additive unreleased contract; they are not
  qualified against a running server, the 1200-Track live library, a phone or a vehicle.
- No four-hour live soak, no Android Auto Desktop Head Unit run, no physical vehicle run.
- No live refresh rotation (the Android credential cannot rotate), no dead-zone endurance,
  no disk-full or large-lossless measurement.
- Fixture and local-dev-server evidence is not production or vehicle qualification.

These gaps are recorded in [VALIDATION.md](../../VALIDATION.md).
