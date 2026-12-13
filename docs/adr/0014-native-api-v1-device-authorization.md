# ADR-0014 — Native API v1 migration and the Android device-authorization credential model

- **Date:** 2026-12-05
- **Status:** Accepted for local implementation; live-server and vehicle qualification pending
- **Supersedes:** [ADR-0011](0011-live-native-api-integration.md) (endpoint graph, signed-URL
  streaming, page-based pagination, metadata mirror)
- **Related:** ADR-0001, ADR-0002, ADR-0003, ADR-0005, ADR-0006, ADR-0009, ADR-0010, ADR-0013, ADR-0015
- **Contract:** [docs/api/MIGRATION-MATRIX.md](../api/MIGRATION-MATRIX.md),
  [docs/api/CONTRACT.md](../api/CONTRACT.md)

## Context

The Android client was built against an older capture of the Melodee API. The current
Rust server (`melodee-project/melodee`, commit `ae031b0`, contract `1.1.0`) no longer
publishes that request graph:

- `POST /api/v1/auth/authenticate`, `/auth/refresh-token` and `/auth/revoke` do not exist;
  the server has **no username/password JSON login at all**.
- Albums and Songs were replaced by **Releases** and **Tracks**, with release memberships,
  listener state and cursor pages.
- Song `starred`/`setrating` routes and `/user/songs/liked`, `/user/last-played`,
  `/user/me` do not exist.
- Signed `/song/stream/{track}/{user}/{hmac}` URLs were replaced by direct authenticated
  byte streaming at `GET /api/v1/tracks/{id}/stream`.
- `page`/`pageSize` with `meta.totalCount` was replaced by `limit`/opaque `cursor` with
  `{items,nextCursor}`.

Two things make the authentication decision non-obvious, and both were verified in the
handlers rather than in prose:

1. **Device authorization issues a scoped automation credential, not a session.** It has a
   fixed 30-day absolute lifetime and is explicitly **not eligible** for
   `POST /api/v1/auth/refresh`. A device credential is also refused by
   `/api/v1/auth/logout`, `/auth/sessions` and `/auth/preferences`.
2. **Native sessions cannot be obtained by an Android app today without additional
   deployment work.** Session credentials are minted by bootstrap, invitation acceptance,
   magic-link confirmation, account recovery, passkey sign-in, Google sign-in and refresh.
   Browser flows return `HttpOnly` cookies; the Google `sign-in/token` and passkey paths
   require a Google web client / Digital Asset Links for the app; magic-link confirmation
   requires the raw token from the e-mail delivery. None is a supported out-of-the-box
   Android login.
3. **The server decides the credential shape from browser headers.** Any request carrying
   `Origin` or `Sec-Fetch-*` is treated as a browser and receives cookies and a token-less
   body. An app must send none of them.

## Decision

### 1. Use device authorization with a dedicated public client id

The app signs in with `POST /api/v1/auth/device/code`, sends the user to the server's own
Auth UI approval page in the system browser, and polls `POST /api/v1/auth/device/token`.
The client id is `melodee-android`, a public client with no secret. The app never
impersonates `melodee-cli` or `meloamp`.

Requested scopes are the least privilege the implemented features need:

```text
catalog.read, catalog.favorite.write, listener.read, listener.write, playback.report
```

Explicit deployment requirement: `MELODEE_DEVICE_CLIENT_IDS` must include
`melodee-android`, and the Auth UI approval page must be served at
`{MELODEE_PUBLIC_BASE_URL}/auth/device`. With no list configured the server accepts only
`melodee-cli` and `meloamp`, and the app reports that gap honestly instead of borrowing
another client id.

### 2. Model two credential families, never one ambiguous one

`Credential` carries an explicit `CredentialKind`:

- `DEVICE` — absolute expiry, granted scopes, no rotation. Used until expiry; a `401`
  with the current value is a confirmed revocation/expiry and produces reauthentication.
  The coordinator **refuses** to rotate it locally before any request is made.
- `SESSION` — rotating. `rotateAtMillis`, `sessionExpiresAtMillis`, single-flight exchange
  through `POST /api/v1/auth/refresh` `{refreshToken}`, a two-minute safety margin, a
  crash-safe pre-dispatch `IN_FLIGHT` marker, atomic replacement, generation checks and the
  ADR-0009 unknown-outcome model.

Percent-of-life heuristics and fabricated deadlines are not used; every deadline is the
server's value, and an opaque credential is never decoded.

Reauthentication states are accurate: device expiry reports `CREDENTIAL_EXPIRED`, a
rejected device credential reports `REVOKED`, a session family limit reports
`ROTATION_EXPIRED`, and an ambiguous rotation reports "outcome unknown" rather than
guessing.

### 3. Repoint the whole request graph, remove what has no endpoint

Every runtime request is in `MelodeeApi` and mapped in
[MIGRATION-MATRIX.md](../api/MIGRATION-MATRIX.md). Album and artist favorites/ratings have
no published endpoint, so those controls were deleted together with their model fields;
no legacy call, fake success or silent no-op remains. A contract-guard test fails the build
if any obsolete path returns to runtime source or to a smoke script.

User-facing "album" and "song" wording is kept; identities are Releases and Tracks.

### 4. Stream bytes directly, resolving the credential per connection

`MelodeeStreamDataSource` rewrites the app-private `melodee://` URI to
`GET /api/v1/tracks/{id}/stream[?asset=]` **on every connection** and adds the current
bearer there. No `Authorization` header is captured for the player's lifetime, and no
JSON call mints a URL.

- `Range` is preserved end to end; a resumed range sends `If-Range` only when a strong
  validator is known.
- A differing response validator or a `416` purges that cached representation and raises a
  distinct asset-changed error instead of appending bytes.
- Cache identity is `server/account/track/asset/digest/representation` (`StreamIdentity` →
  `TrackKey`), independent of tokens and transport URLs. A fully cached track plays without
  touching the network.
- Playback and prefetch share one bounded `SimpleCache` and one data source, so prefetch is
  a playback cache hit and duplicate downloads cannot race.
- `401` is resolved by the shared session authority and the connection retried once; `403`
  is a permission decision and is not retried as authentication.

### 5. Cursor pagination everywhere, with a bridge for Android Auto

`CursorPager` (pure Kotlin) owns generation checks, single in-flight loads, repeated-cursor
loop detection, completion/empty/failure states and duplicate-preserving append. Search is
debounced and superseded generations are discarded.

Android Auto asks for page numbers. `LiveMusicCatalog` keeps one cursor chain per browsable
node and advances it at most one server page per host page request, so the library is never
fetched whole and previously answered pages are not refetched.

Playlist entries keep `entryId` identity: the same Track at two positions is two entries and
is never de-duplicated by Track id.

### 6. Report plays from playback observation only

`PlaySessionTracker` accumulates only while the player is actually playing, ignores seeks,
and is sampled by the service independently of the UI. A locally qualified listen becomes a
`POST /api/v1/plays` event whose `eventId` is generated **before** dispatch and persisted in
a durable outbox. A retry is an idempotent replay; the server re-qualifies every event.
Streaming bytes never records a play.

### 7. Bounded artwork pipeline honouring the server's cache contract

Artwork is addressed by owner (`/api/v1/artworks/{kind}/{id}`), never by an invented URL.
One process-wide Coil loader has a bounded memory cache (15 %) and a bounded disk cache
(256 MiB) separate from the audio cache. Coil 3's default cache strategy honours
`Cache-Control`, `ETag`, `If-None-Match`, `304` and `no-store`, so fresh artwork costs no
request and unchanged stale artwork reuses its bytes. The current credential is attached
only to same-origin `/api/v1/artworks/` requests, which is what makes private playlist
artwork render without leaking the credential to another host.

### 8. Remove the offline metadata mirror

Database v3 drops `cached_catalog`. The only durable client state is the account-scoped
queue snapshot and the unsent play outbox. The catalog is server-cursor paged; the app must
not resemble an offline library it is not allowed to provide.

## Consequences

- Multi-hour playback no longer depends on a 15-minute refresh cycle: the device credential
  is valid for 30 days, so ordinary rotation cannot interrupt a session. The trade-off is
  that the credential is **not renewable**; when it ends the user must approve the device
  again, and the app says so.
- Account continuity across a rotation still applies to the session path, and the explicit
  unknown-outcome behaviour is retained rather than replaced by optimistic replay.
- Album and artist favorites/ratings are gone. This is a real product reduction, recorded
  rather than hidden.
- A deployment must register `melodee-android`; until it does, sign-in fails with an
  actionable message.
- Because the Android credential cannot refresh, the "proactive renewal" requirement is
  satisfied by *not needing* renewal during playback, plus honest expiry states. A live
  multi-hour soak crossing rotation deadlines is impossible for this credential and is
  documented as such (simulated renewal coverage exists only for the session path).

## Alternatives considered

- **Copy MeloAmp's Electron relay and client id.** Rejected: the relay exists because
  Electron cannot reach the API directly under its CORS/origin assumptions; Android can,
  and borrowing `meloamp` would impersonate another first-party client.
- **Browser sign-in and steal the cookie/token from the callback.** Rejected: the server
  deliberately returns an `HttpOnly` cookie and no body token to browser-shaped requests.
  Attempting to look like a browser is exactly what the server is defending against.
- **Google sign-in with a web client id.** Deferred: it needs a registered Android OAuth
  client and deployment configuration, and it is not usable today.
- **Passkey via Credential Manager.** Deferred: it needs Digital Asset Links hosted by the
  deployment and an enrolled passkey.
- **Pretend a device credential is refreshable.** Rejected: the server refuses it, and
  inventing renewal would be a silent failure in the field.
- **Keep album/artist favorite and rating buttons and ignore the error.** Rejected by the
  repository rules: no fabricated success and no expanding server authority.
- **Keep a Room mirror of the catalog for faster cold starts.** Rejected: it duplicates the
  cursor contract and drifts toward an offline library. The queue snapshot already covers
  the only continuity requirement.
- **Cache audio by transport URL.** Rejected: URLs and tokens rotate; identity must be
  stable and content-addressed.

## Verification

Local, deterministic evidence (see [VALIDATION.md](../../VALIDATION.md)):

- `:core:test` — credential-kind behaviour, single-flight rotation, unknown outcomes,
  device polling policy, cursor paging, play qualification and the pure stream request
  policy.
- `:app:testDebugUnitTest` — every migrated request family against `MockWebServer`, error
  classification, device grant transport, artwork credential scoping, play outbox
  idempotency and a contract guard against legacy endpoints.
- Instrumentation on an emulator — Keystore round-trip for both credential kinds, database
  v1/v2→v3 migration, catalog/stream/queue behaviour against `MockMelodeeServer`, and
  service-owned playback through a real `MediaBrowser`.

Not verified: authorised live deployment, a registered `melodee-android` client, DHU or
physical vehicle, a four-hour soak, dead zones, disk-full, large lossless files, and live
session-credential rotation.
