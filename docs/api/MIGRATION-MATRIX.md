# Android → native Melodee API v1 migration matrix

- **Audited upstream:** `melodee-project/melodee` at commit `ae031b014f7dd3ad8c625abca7eb87ace9a6803d`.
- **Contract:** `melodee/api/openapi/v1/openapi.json`, OpenAPI **3.1.0**, `info.version` **1.1.0**,
  sha256 `a4a46e0c855aa854ffffd60f41ea087935d0608f35e9634eca42dc7124e9b96f`, 179 paths, 204 operations.
- **Vendored copy:** [`openapi-v1.json`](openapi-v1.json) — byte-identical to the committed upstream artifact.
- **Method:** the contract was verified against the current route table
  (`api/src/http/api/mod.rs`), handlers, DTO structs, middleware scope enforcement and integration
  tests. Every row below was checked in both the OpenAPI document and the handler.
- **Upstream working-tree caveat:** the server checkout also contains in-progress dynamic-playlist
  work whose regenerated OpenAPI is `1.2.0` (sha256 `91baf404…`, 197 paths). Its delta versus
  `1.1.0` is **additive only** (24 new operations, 26 new schemas; the only changed existing schema
  is `MqlField`). It is not committed, so it is not treated as the audited client contract; the
  delta is recorded in [README.md](README.md) and must be re-audited when committed.

Status legend: **Migrated** = implemented in runtime code with test evidence;
**Removed** = the server publishes no equivalent, so the control was deleted rather than faked;
**N/A** = never existed in the Android client.

## 1. Credential and session graph

| Feature and source | Old assumption | Current Rust replacement | Credential / scope | Behaviour | Status | Evidence |
|---|---|---|---|---|---|---|
| Public pre-login discovery — `live/auth/LiveSessionManager.kt` | none (client jumped straight to password login) | `GET /api/v1/auth/capabilities` | public, no credential | Public and pre-auth. Never used as an authenticated startup probe. Reports which interactive methods exist; a missing flag is not proof that the device grant is disabled (the grant is gated by client id). | Migrated | `MelodeeApiTest.auth capabilities is a public get…`, `LiveSessionManagerTest.device sign-in discovers…` |
| Interactive sign-in — `live/auth/LiveSessionManager.kt` | `POST /api/v1/auth/authenticate` `{userName,password}` → `{token,refreshToken,expiresAt}` | `POST /api/v1/auth/device/code` `{clientId,scopes}` → `{deviceCode,userCode,verificationUri,expiresIn,interval}`; user approves in the server's Auth UI at `{publicBaseUrl}/auth/device`; `POST /api/v1/auth/device/token` `{clientId,deviceCode}` | public client `melodee-android`, no secret | OAuth-style polling: `authorization_pending`, `slow_down` (+5 s), `access_denied`, `expired_token`, `invalid_client`; server interval respected with a 2 s floor; grant lifetime enforced from the server value. Registration is a deployment setting: `MELODEE_DEVICE_CLIENT_IDS` must include `melodee-android`; the defaults are `melodee-cli,meloamp`. The client id is never borrowed from another first-party client. | Migrated (server registration required) | `MelodeeApiTest.device code request…`, `MelodeeApiTest.device token poll…`, `DeviceAuthorizationPollerTest`, `LiveSessionManagerTest` |
| Issued credential — `live/auth/KeystoreSessionStore.kt` | access + rotating refresh token pair | device authorization issues a **scoped automation credential**: `{accessToken, tokenType:"Bearer", expiresIn:2592000, scopes[]}` | — | Absolute 30-day expiry, **not eligible** for `/api/v1/auth/refresh`. The app stores the real expiry and granted scopes and never fabricates a refresh. | Migrated | `KeystoreSessionStoreTest.deviceCredentialKeepsItsScopesAndAbsoluteExpiry`, `SessionCoordinatorTest.device credential is used without any renewal call` |
| Session rotation — `live/auth/HttpTokenRefresher.kt`, `core/auth/SessionCoordinator.kt` | `POST /api/v1/auth/refresh-token` `{refreshToken,deviceId}` | `POST /api/v1/auth/refresh` `{refreshToken:"<current session credential>"}` → `{accessToken,rotateAtMillis,sessionExpiresAtMillis,accountId}` | rotating session credential only | One value is both bearer and refresh material. Single-flight, crash-safe `IN_FLIGHT` marker, rotation margin 2 min, unknown outcome never replayed, absolute family expiry honoured. A device credential is refused locally before any request. | Migrated (path only reachable with a session credential, which the Android device grant does not issue today) | `SessionCoordinatorTest`, `HttpTokenRefresherTest` |
| Logout — `live/auth/LiveSessionManager.kt` | `POST /api/v1/auth/revoke` then `/auth/logout` | device: `DELETE /api/v1/auth/automation-tokens/self`; session: `POST /api/v1/auth/logout` | own credential | Local credentials are cleared first; server revocation is best-effort and non-cancellable. `/auth/logout` rejects device credentials with 403, so it is never used for them. | Migrated | `LiveSessionManagerTest.logout revokes the automation credential…`, `MelodeeApiTest.automation credential revocation…` |
| Principal — `PlayerViewModel`, catalog gating | `GET /api/v1/user/me` | `GET /api/v1/auth/principal` | bearer, any credential | Returns account id, display name, status, admin capabilities and the automation scopes in use. | Migrated | `LiveSessionManagerTest.device sign-in…` |
| Server capability policy — `live/report/*` | none | `GET /api/v1/capabilities` | bearer | Publishes `playMinimumPlayedMs`, `playMinimumFractionBasisPoints`, `rangeStreaming`, `streamValidator`. Authenticated only; never a startup probe. | Migrated (policy surfaced; the client keeps a local default and the server re-qualifies) | `PlayReportingTest` |
| Listener preferences | none | `GET/PUT /api/v1/auth/preferences` | **interactive session only** | A device credential receives 403. The app therefore keeps its own DataStore preferences and does not present these as server settings. | N/A for device credentials | `smoke script` refuses 403 correctly |

## 2. Catalog, search and listener state

| Feature and source | Old request | Current Rust replacement | Scope | Pagination / errors | Status | Evidence |
|---|---|---|---|---|---|---|
| Home — `catalog/LiveMusicCatalog.home` | `GET /user/last-played`, `/albums`, `/playlists` page/pageSize | `GET /api/v1/releases?limit=8`, `GET /api/v1/playlists?limit=8`, `GET /api/v1/history/recent?limit=8` | `catalog.read`, `listener.read` | Bounded first pages only; no eager catalog download. Recent tracks stay title-level because the endpoint returns summaries, so no per-row N+1 hydration. | Migrated | `LiveMusicCatalogTest` |
| Albums list — `LiveMusicCatalog.albums` | `GET /api/v1/albums?page&pageSize&orderBy&orderDirection` | `GET /api/v1/releases?limit&cursor` | `catalog.read` | `{items,nextCursor}`; cursor is the last public id; page numbers no longer exist. Server orders by internal id (insertion order), which the UI labels honestly as "Albums", not "recently added". | Migrated | `MelodeeApiTest.releases use an opaque cursor…` |
| Album detail and track order — `LiveMusicCatalog.album` / `albumTracks` | `GET /albums/{id}` + `GET /albums/{id}/songs?page` | `GET /api/v1/releases/{id}` | `catalog.read` | One request returns the complete ordered membership list (`discNumber`, `position`, `displayTitle`, `isAddition`); order is preserved, duplicates are legal, identity is the membership id. | Migrated | `MelodeeApiTest.release detail keeps membership order…`, `LiveMusicCatalogTest…` |
| Artists list — `LiveMusicCatalog.artists` | `GET /artists?page` | `GET /api/v1/artists?limit&cursor` | `catalog.read` | `ArtistDto` is only `{id,name}`; the list cannot show counts and the UI does not invent them. | Migrated | `MelodeeApiTest`, `LiveCatalogMapper` |
| Artist detail — `LiveMusicCatalog.artist` / `artistReleases` | `GET /artists/{id}` + `/albums` + `/songs` | `GET /api/v1/artists/{id}?limit&cursor` | `catalog.read` | Self-contained detail with a bounded nested release page (`releases.nextCursor`), alias list and real `releaseCount`/`trackCreditCount`. There is no artist-tracks endpoint; the client browses releases instead of fetching every release to build a track list. | Migrated (artist track list removed) | `MelodeeApiTest` |
| Songs list — `LiveMusicCatalog.tracks` | `GET /songs?page&pageSize&q` | `GET /api/v1/tracks?limit&cursor&q&sort&direction` | `catalog.read` | `TrackDto` is `{id,title,durationMs?,favorite}`; sort enum `title\|artist\|release\|year`, direction `asc\|desc`; cursor is opaque base64url JSON bound to the filter/sort fingerprint. | Migrated | `MelodeeApiTest`, `LiveMusicCatalogTest` |
| Song detail — `LiveMusicCatalog.fetchTrackDetail` | `GET /songs/{id}` with `streamUrl` | `GET /api/v1/tracks/{id}` | `catalog.read` | Returns editorial revision, `preferredAsset {id,format,digest,playable,streamUrl}`, genres, credits, bounded memberships. | Migrated | `MelodeeApiTest.track detail parses the preferred immutable asset` |
| Search — `LiveMusicCatalog.searchDomain`, `PlayerViewModel.search` | `POST /api/v1/search` grouped body with `artistPage/albumPage/songPage` | `GET /api/v1/search?q&type=all\|artists\|releases\|tracks&limit&cursor` | `catalog.read` | Per-type continuation cursors in `nextCursors`; a cursor is valid only with its matching `type` and query. The UI debounces 300 ms, cancels the previous job and discards superseded generations. A loaded count is never shown as a total. | Migrated | `MelodeeApiTest.search is a get…`, `CursorPagerTest.a superseded generation is discarded` |
| Favorites list — `LiveMusicCatalog.favorites` | `GET /user/songs/liked?page` | `GET /api/v1/favorites?limit&cursor` | `catalog.read` | Cursor page of `TrackDto`; ordered oldest-favorited first by the server. | Migrated | `LiveMusicCatalogTest.favoritesAndSearch…` |
| Favorite a Track — `LiveMusicCatalog.setFavorite` | `POST /songs/starred/{id}/{bool}` | `PUT` / `DELETE /api/v1/tracks/{id}/favorite` | `catalog.favorite.write` | Idempotent set; returns `{trackId,favorite}`; 404 for an unknown/retired track. | Migrated | `MelodeeApiTest.favorite mutations…` |
| Favorite an album — `PlayerViewModel.toggleAlbumFavorite` | `POST /albums/starred/{id}/{bool}` | **no published endpoint** | — | Removed from the UI and the model; no request is retained and no success is fabricated. Releases carry no listener favorite state. | Removed | `ContractGuardTest` |
| Favorite an artist — `PlayerViewModel.toggleArtistFavorite` | `POST /artists/starred/{id}/{bool}` | **no published endpoint** | — | Removed. | Removed | `ContractGuardTest` |
| Rate a Track — `PlayerViewModel.rateTrack` | `POST /songs/setrating/{id}/{0-5}` | `PUT /api/v1/tracks/{id}/rating` `{rating:1..5}`; `DELETE …/rating` clears | `listener.write` | `0` is rejected by the server, so clearing is a DELETE. 204 on success. | Migrated | `MelodeeApiTest.rating uses a body…` |
| Rate an album or artist — `rateAlbum` / `rateArtist` | `POST /albums,artists/setrating/…` | **no published endpoint** | — | Removed; ratings are Track-only on the current server. | Removed | `ContractGuardTest` |
| Listener state — not previously used | none | `GET /api/v1/tracks/{id}/listener-state` | `listener.read` | `{favorite, rating?, disliked}` — three independent facts. | Migrated (available to the repository layer) | `MelodeeApiTest` |
| Recently played — `LiveMusicCatalog.home` | `GET /user/last-played?page` | `GET /api/v1/history/recent?limit` | `listener.read` | Distinct Tracks by last qualified play; no cursor. Only **qualified** plays appear, because streaming does not create history. | Migrated | `MelodeeApiTest` |
| History — not previously exposed | none | `GET /api/v1/history?fromMillis&toMillis&limit&cursor` | `listener.read` | Qualified events only, newest first, 30-day default and 366-day cap. Not surfaced in the current UI. | N/A (client API present) | `MelodeeApiTest` |
| Playlists list — `LiveMusicCatalog.playlists` | `GET /playlists?page` | `GET /api/v1/playlists?limit&cursor` | `listener.read` | Own plus public playlists; `entryCount`, `visibility`, `kind`, `owned`, `revision`. | Migrated | `MelodeeApiTest` |
| Playlist detail — `LiveMusicCatalog.playlistTracks` | `GET /playlists/{id}` + `/songs?page` | `GET /api/v1/playlists/{id}` | `listener.read` | Static/concert playlists return every ordered entry inline (no entries pagination endpoint exists); dynamic playlists return a server-evaluated cursor page. Entry identity is `entryId`, so the same Track at two positions is preserved — the client never de-duplicates playlist entries by Track id. | Migrated | `LiveMusicCatalogTest.playlistEntriesKeepDuplicateTracksInOrder` |
| Playlist mutations | none in the client | `POST/PUT/DELETE /playlists…` with `revision` | `listener.write` | Revision-guarded, non-idempotent on stale revision. The client does not mutate playlists, so no partial support was added. | N/A | — |

## 3. Streaming, prefetch and reporting

| Feature and source | Old request | Current Rust replacement | Credential / scope | Behaviour | Status | Evidence |
|---|---|---|---|---|---|---|
| Audio bytes — `live/cache/MelodeeStreamDataSource.kt` | `GET /songs/{id}` to obtain a signed `/song/stream/{track}/{user}/{hmac}` URL, then anonymous bytes | `GET /api/v1/tracks/{id}/stream[?asset=]` | bearer, `catalog.read` | Bytes stream directly from the authenticated endpoint; there is **no** JSON URL-minting step and no signed URL. `Authorization` is resolved **per connection**, never captured for the player's lifetime. `Range` is forwarded; a resumed range carries `If-Range: "<sha256:digest>"` when a validator is known. | Migrated | `StreamRequestPolicyTest`, `StreamIdentityTest`, `LivePlaybackSmokeTest` |
| Status handling — `MelodeeStreamDataSource` | 401/403/416 unhandled or generic | 200 / 206 / 401 / 403 / 416 | — | 206 keeps the requested range; a `416` purges the cached representation and raises a distinct asset-changed error; a `401` is resolved by the session authority once and the connection retried with the new credential; `403` is a permission failure and is not retried as auth. | Migrated | `StreamRequestPolicyTest` |
| Cache identity — `live/cache/StreamIdentity.kt`, `core/cache/TrackKey.kt` | server/account/track/revision/bitrate | server/account/track/asset/digest/representation | — | The published digest is a strong content validator; a changed preferred asset, digest or representation yields a different cache key, so bytes from two revisions can never be spliced. Tokens and URLs never enter the key. | Migrated | `StreamIdentityTest`, `LiveMusicCatalogTest.signInCredentialIsScoped…` |
| Prefetch — `live/prefetch/*` | shared cache, bitrate-based size estimate | same authenticated stream path and `SimpleCache` | bearer, resolved per connection | Shares the playback cache and identity, so a prefetched track is a playback hit and duplicate downloads are impossible. The native API publishes no bitrate, so unknown sizes use a conservative policy reservation and are corrected by the real content length. | Migrated | `PrefetchExecutorTest`, `StreamIdentityTest` |
| Play reporting — `live/report/PlayReporter.kt`, `core/report/*` | none | `POST /api/v1/plays` `{eventId,trackId,playedMs,completion,occurredAtMillis?}` | `playback.report` | Streaming bytes never records a play. One event per qualifying listen; `eventId` is generated before dispatch and persisted in a durable outbox, so a retry is an idempotent replay (201 new / 200 replay). Server qualification: source live, `skipped`/`unknown` never qualify, `playedMs > duration+2 s` contradictory, otherwise ≥30 000 ms **and** ≥50 % of duration. | Migrated | `PlayReporterTest`, `PlayReportingTest` |
| Public share streaming | none | `GET /api/v1/public/shares/{token}` then `…/tracks/{id}/stream` | public token | Requires a metadata open within the previous 60 minutes before bytes are served. Out of scope for the authenticated app; not implemented and not pretended. | N/A | streaming audit report |

## 4. Artwork and images

| Feature and source | Old request | Current Rust replacement | Credential | Caching | Status | Evidence |
|---|---|---|---|---|---|---|
| Album artwork — `live/catalog/LiveCatalogMapper.ownerArtwork` | `/images/{id}/{size}` (anonymous) | `GET /api/v1/artworks/release/{id}` | public; bearer also accepted | Owner route serves the current 500 px variant: `Cache-Control: public, max-age=300`, strong `ETag`, 304 on `If-None-Match`, JPEG placeholder (200) when the owner has no art. | Migrated | `ArtworkAuthInterceptorTest` |
| Artist / track / playlist artwork | same | `GET /api/v1/artworks/{artist\|track\|playlist}/{id}` | public; private playlist art needs the owner's credential | Private playlist artwork is `private, no-store` and 404 for an anonymous caller, so the shared image client attaches the current credential only to same-origin `/api/v1/artworks/` requests. | Migrated | `ArtworkAuthInterceptorTest` |
| Immutable variant | `/images/{id}/{size}` | `GET /api/v1/artworks/{artworkId}/{revision}/{size}` (size `100\|250\|500`) | public | `public, max-age=31536000, immutable`; any other size is 404, so the client requests only the owner route's supported variant. | N/A (owner route preferred) | artwork audit report |
| Image caching — `artwork/ArtworkImageLoader.kt` | default Coil singleton: no disk cache, no credential handling | same origin | — | One process-wide loader with a bounded memory cache (15 %) and a bounded disk cache (256 MiB) isolated from the audio cache. Coil 3's default `CacheStrategy` honours `Cache-Control`, `ETag`/`If-None-Match`, 304 and `no-store`, so fresh art costs no request and stale unchanged art reuses its bytes. | Migrated | `ArtworkAuthInterceptorTest`, `ArtworkCachePolicy` |

## 5. Transport, errors and pagination rules

| Rule | Old client | Current client |
|---|---|---|
| Pagination | `page` + `pageSize` with `meta.totalCount` | `limit` + opaque `cursor`, `{items,nextCursor}`; `nextCursor == null` is the only end-of-list signal. Repeated cursors are detected and stop the chain. |
| Errors | flat `{code,message,correlationId}` | `{"error":{"code","message","fields"?}}`, with the legacy flat shape still parsed for mixed deployments; JSON-extractor failures are plain text and fall back to `http_<status>`. |
| `401` vs `403` | both could trigger refresh | `401` only: one recovery and one replay for a rotating session; device credentials re-authenticate. `403` is a permission decision and never rotates or signs out. |
| Redirects | not followed | not followed (`followRedirects=false`, `followSslRedirects=false`); no cross-origin credential attachment. |
| Browser-shaped headers | none | never send `Origin` or `Sec-Fetch-*`; the server chooses the cookie credential shape from them, and an app must receive the native bearer shape. |
| Credential exposure | token in memory only | Keystore-backed AES-256-GCM record, atomic whole-record replace; no token, signed URL or `Authorization` value is logged or persisted. |

## 6. Deliberately unsupported controls

These were removed rather than kept as no-ops, silent successes or legacy calls:

1. Album and artist favorites (`POST /albums|artists/starred/…`) — no published endpoint.
2. Album and artist ratings (`POST /albums|artists/setrating/…`) — no published endpoint.
3. Username/password sign-in — the current server has no password JSON login; browser or
   device approval is required.
4. Google sign-in — requires a configured Google web client and an enrolled Android OAuth client;
   the placeholder was removed rather than left as a fake action.
5. Server-side playback queue — the server publishes no queue; the device queue remains
   authoritative (ADR-0005).
6. Offline metadata mirror — removed in database v3; the only durable client state is the
   account-scoped queue snapshot and the play outbox.
7. Playlist mutation — no client feature existed and the revision/idempotency contract is not
   implemented; nothing was added partially.
