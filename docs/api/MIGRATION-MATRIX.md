# Android → native Melodee API v1 migration matrix

- **Current target:** released Melodee API **1.21.0**, tag `v1.21.0` at
  `fea717adb11f8af46415f2ffae0d747041bd1aca`.
- **Contract:** `melodee/api/openapi/v1/openapi.json`, OpenAPI **3.1.0**, `info.version` **1.21.0**,
  sha256 `53e3c0f518a3a12d312bcfffd3219ced971483e68ebb2edc1d7a44056f5d93b4`, 320 paths, 390 operations, 528 schemas.
- **Previous target:** published **1.20.2** (`v1.20.2`, commit `030dc9e0fb35dd7b9a38eac00339b22f6028d58a`,
  319 / 387 / 526, sha256 `920caa9d4cabb3983df0f601c2219c18189cdc10d0d0adc4caa52c4629c49ead`).
- **Vendored copy:** [`openapi-v1.json`](openapi-v1.json) — byte-identical to the
  published 1.21.0 release-tag artifact.
- **Earlier baselines:** the local coordinated **1.9.0** worktree artifact at `d64a6fb`, **1.6.0**
  at `3929300fe8b95018d35ee0f2aaaf792f1cdfaf98`, and **1.3.0** at
  `9495ab1a218eccb4416b7417503bf3099a3b9edd`.
- **Method:** the 1.3.0/1.6.0 rows below were verified against the route table
  (`api/src/http/api/mod.rs`), handlers, DTO structs, middleware scope enforcement and integration
  tests at those baselines. The 1.9.0, 1.17.0 and 1.20.2 Android work is recorded in
  the later sections and backed by the Android tests listed there where service-side integration
  was not re-run.
- **Contract refresh:** 1.20.2 is additive over 1.17.0 at the wire level: 47 new paths,
  53 new operations and 72 new schemas, with none removed. All 53 operations are
  administrative. Client-relevant changes are server-configured page bounds, new release
  classifications, WebP avatars and behavior-only shuffle changes; see §9. The 1.17.0
  release had already added complete search counts, optional Artist/Release sort, Release
  count/runtime and `hasPrimaryArtwork`.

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
| Principal — `PlayerViewModel`, catalog gating | `GET /api/v1/user/me` | `GET /api/v1/auth/principal` | bearer, any credential | Returns account id, display name, status, admin capabilities, the automation scopes in use and (1.9.0) `avatarRevision`. | Migrated | `LiveSessionManagerTest.device sign-in…` |
| Server capability policy — `live/report/*`, `MelodeeContainer` | none | `GET /api/v1/capabilities` | bearer | Publishes `defaultPageSize`, `maxPageSize`, `playMinimumPlayedMs`, `playMinimumFractionBasisPoints`, `rangeStreaming`, `streamValidator`, the version labels and the additive 1.9.0 flags `trackContext`, `mixFilters`, `communityRatings`, `favoritesReleases`, `accountAvatar`. Authenticated only; never a startup probe. The page bounds are cached per account and bound every list request. | Migrated (policy/versions/flags surfaced; the client keeps a local default and the server re-qualifies) | `PlayReportingTest`, `LiveSessionManagerTest` |
| Listener preferences | none | `GET/PUT /api/v1/auth/preferences` | **interactive session only** | A device credential receives 403. The app therefore keeps its own DataStore preferences and does not present these as server settings. | N/A for device credentials | `smoke script` refuses 403 correctly |

## 2. Catalog, search and listener state

| Feature and source | Old request | Current Rust replacement | Scope | Pagination / errors | Status | Evidence |
|---|---|---|---|---|---|---|
| Home — `catalog/LiveMusicCatalog.home` | `GET /user/last-played`, `/albums`, `/playlists` page/pageSize | `GET /api/v1/releases?limit=8`, `GET /api/v1/playlists?limit=8`, `GET /api/v1/history/recent?limit=8` | `catalog.read`, `listener.read` | Bounded first pages only; no eager catalog download. Recent tracks stay title-level because the endpoint returns summaries, so no per-row N+1 hydration. The UI shows an API duration when present and never invents an artist/release for a bare summary. | Migrated | `LiveMusicCatalogTest` |
| Albums list — `LiveMusicCatalog.albums` | `GET /api/v1/albums?page&pageSize&orderBy&orderDirection` | `GET /api/v1/releases?limit&cursor&sort&direction` | `catalog.read` | `{items,nextCursor}`; page numbers no longer exist. Historical order is the default. On 1.15.0+ the Library offers Title, Artist, Year and Recently added; changing sort starts a new cursor generation, and a stale continuation is rejected before fetch. `hasPrimaryArtwork=false` uses the local placeholder and skips an owner-artwork request. | Migrated (additive 1.15.0) | `MelodeeApiTest.releases use an opaque cursor…`, `MelodeeApiTest.artist and release lists forward additive sort parameters`, `ServerInfoFeaturesTest`, `LiveCatalogMapperTest` |
| Album detail and track order — `LiveMusicCatalog.album` / `albumTracks` | `GET /albums/{id}` + `GET /albums/{id}/songs?page` | `GET /api/v1/releases/{id}` | `catalog.read` | One request returns the complete ordered membership list (`discNumber`, `position`, `displayTitle`, `isAddition`); order is preserved, duplicates are legal, identity is the membership id. 1.11.0+ supplies complete `trackCount`, `runtimeMs`, `runtimeKnownTrackCount` and `hasPrimaryArtwork`; the client shows the count/runtime, marks a partial runtime as a lower bound, and omits an absent runtime. | Migrated | `MelodeeApiTest.release detail keeps membership order…`, `LiveCatalogMapperTest`, `AlbumPresentationTest` |
| Artists list — `LiveMusicCatalog.artists` | `GET /artists?page` | `GET /api/v1/artists?limit&cursor&sort&direction` | `catalog.read` | `ArtistDto` remains `{id,name}` plus additive timestamps; the list cannot show counts and the UI does not invent them. On 1.15.0+ the Library offers Name and Recently added, with the same cursor-generation reset as Albums. | Migrated (additive 1.15.0) | `MelodeeApiTest`, `LiveCatalogMapper`, `ServerInfoFeaturesTest` |
| Artist detail — `LiveMusicCatalog.artist` / `artistReleases` | `GET /artists/{id}` + `/albums` + `/songs` | `GET /api/v1/artists/{id}?limit&cursor` | `catalog.read` | Self-contained detail with a bounded nested release page (`releases.nextCursor`), alias list and real `releaseCount`/`trackCreditCount`. There is no artist-tracks endpoint; the client browses releases instead of fetching every release to build a track list. | Migrated (artist track list removed) | `MelodeeApiTest` |
| Artist relationships — `LiveMusicCatalog.artistRelationships`, `PlayerViewModel.selectArtist` | none | `GET /api/v1/artists/{id}/relationships` (contract 1.6.0, ADR-0063) | `catalog.read` | Returns verified factual relationships only. The client keeps the navigable related artist, label and dates; a `404` is an empty list so pre-1.6.0 servers keep the artist screen intact. | Migrated (additive 1.6.0) | `MelodeeApiTest.artist relationships…`, `LiveMusicCatalogTest`, `LiveCatalogMapperTest` |
| Songs list — `LiveMusicCatalog.tracks` | `GET /songs?page&pageSize&q` | `GET /api/v1/tracks?limit&cursor&q&sort&direction` | `catalog.read` | `TrackDto` is `{id,title,durationMs?,favorite}` plus additive 1.9.0 nullable `artistId`, `artistName`, `releaseId`, `releaseTitle`, `releaseYear`; sort enum `title\|artist\|release\|year`, direction `asc\|desc`; cursor is opaque base64url JSON bound to the filter/sort fingerprint. On a 1.6.0/1.8.0 server without context the client uses a bounded detail fallback and never fabricates fields. | Migrated | `MelodeeApiTest`, `LiveMusicCatalogTest`, `LiveCatalogMapperTest` |
| Song detail — `LiveMusicCatalog.fetchTrackDetail` | `GET /songs/{id}` with `streamUrl` | `GET /api/v1/tracks/{id}` | `catalog.read` | Returns editorial revision, `preferredAsset {id,format,digest,playable,streamUrl}`, genres, credits, bounded memberships. | Migrated | `MelodeeApiTest.track detail parses the preferred immutable asset` |
| Search — `LiveMusicCatalog.searchDomain`, `PlayerViewModel.search` | `POST /api/v1/search` grouped body with `artistPage/albumPage/songPage` | `GET /api/v1/search?q&type=all\|artists\|releases\|tracks&limit&cursor` | `catalog.read` | Per-type continuation cursors in `nextCursors`; a cursor is valid only with its matching `type` and query. The UI now debounces 400 ms, requires two characters, skips unchanged trimmed queries, keeps prior results visible and discards superseded generations. 1.16.0 adds complete match totals (`counts`), shown in section headers only when present; a missing total is unknown, and a loaded page is never presented as a total. Track results carry the 1.9.0 display context when present. | Migrated | `MelodeeApiTest.search is a get…`, `LiveMusicCatalogTest.search maps complete server match totals`, `SearchPolicyTest` |
| Favorites lists — `LiveMusicCatalog.favorites`, `favoriteArtists`, `favoriteReleases` | `GET /user/songs/liked?page` | `GET /api/v1/favorites`, `/favorites/artists`, 1.9.0 `/favorites/releases` with `limit&cursor` | `catalog.read` / `listener.read` | Cursor pages of Track/Artist/Release summaries. The Library card shows true track/release/artist counts; favorite releases fall back to portable ids plus bounded release details on older servers. | Migrated | `LiveMusicCatalogTest.favoritesAndSearch…`, `MixApiTest.favorite releases…` |
| Favorite a Track — `LiveMusicCatalog.setFavorite` | `POST /songs/starred/{id}/{bool}` | `PUT` / `DELETE /api/v1/tracks/{id}/favorite` | `catalog.favorite.write` | Idempotent set; returns `{trackId,favorite}`; 404 for an unknown/retired track. | Migrated | `MelodeeApiTest.favorite mutations…` |
| Favorite an album — `PlayerViewModel.favoriteAlbum` | `POST /albums/starred/{id}/{bool}` | `GET` / `PUT` / `DELETE /api/v1/releases/{id}/favorite` | `catalog.favorite.write` | Idempotent; returns `{releaseId,favorite}`. Detail state is embedded in `ReleaseDetail.listenerState`; mutations update the selected release. | Migrated | `MelodeeApiTest.artist and release favorites…`, `LiveMusicCatalogTest.artistAndReleaseListenerStateAndMutations` |
| Favorite an artist — `PlayerViewModel.favoriteArtist` | `POST /artists/starred/{id}/{bool}` | `GET` / `PUT` / `DELETE /api/v1/artists/{id}/favorite` | `catalog.favorite.write` | Idempotent; returns `{artistId,favorite}`. Detail state is embedded in `ArtistDetail.listenerState`. | Migrated | Same as above |
| Favorite artists list — `LiveMusicCatalog.favoriteArtists` | none | `GET /api/v1/favorites/artists?limit&cursor` | `listener.read` | Bounded public-id cursor page of `Artist`; rendered in Library → Favorites. | Migrated | `MelodeeApiTest.rated and favorite artist lists…`, `LiveMusicCatalogTest` |
| Rate a Track — `PlayerViewModel.rateTrack` | `POST /songs/setrating/{id}/{0-5}` | `PUT /api/v1/tracks/{id}/rating` `{rating:1..5}`; `DELETE …/rating` clears | `listener.write` | `0` is rejected by the server, so clearing is a DELETE. 204 on success. | Migrated | `MelodeeApiTest.rating uses a body…` |
| Rate an album — `PlayerViewModel.rateAlbum` | `POST /albums/setrating/…` | `PUT /api/v1/releases/{id}/rating`; `DELETE …/rating` clears | `listener.write` | 1–5 body, idempotent DELETE, 204. Current rating is read from `ReleaseDetail.listenerState`. | Migrated | `MelodeeApiTest.artist and release ratings…`, `LiveMusicCatalogTest.artistAndReleaseListenerStateAndMutations` |
| Rate an artist — `PlayerViewModel.rateArtist` | `POST /artists/setrating/…` | `PUT /api/v1/artists/{id}/rating`; `DELETE …/rating` clears | `listener.write` | 1–5 body, idempotent DELETE, 204. Current rating is read from `ArtistDetail.listenerState`. | Migrated | Same as above |
| Rated artists/releases lists | none | `GET /api/v1/ratings/artists` and `/ratings/releases` with `minRating`/`maxRating`/`limit`/`cursor` | `listener.read` | Client API methods exist; detail screens use embedded listener state instead of scanning these lists. | N/A (client API present) | `MelodeeApiTest.rated and favorite artist lists…` |
| Listener state — Tracks | none | `TrackDetail.listenerState`; `GET /api/v1/tracks/{id}/listener-state` | `listener.read` | `{favorite, rating?, disliked, pinned}` — four independent facts. Player refreshes the current Track from the endpoint. | Migrated | `MelodeeApiTest`, `PlayerViewModel` |
| Listener state — Artists/Releases | none | `ArtistDetail.listenerState` / `ReleaseDetail.listenerState`; per-entity listener-state resources | `listener.read` | Embedded in the detail response; no rated-list scan. | Migrated | `MelodeeApiTest`, `LiveMusicCatalogTest.artistAndReleaseListenerStateAndMutations` |
| Dislike / pin — Artist, Release, Track | none | `PUT`/`DELETE /api/v1/{artists,releases,tracks}/{id}/dislike` and `/pin` | `listener.write` | Dislike is 204; pin returns `{entityId,pinned}`. Detail state is refreshed from the mutation response/local update. | Migrated | `MelodeeApiTest.dislike and pin…`, `LiveMusicCatalogTest` |
| Random tracks — `LiveMusicCatalog.randomTracks`, `PlayerViewModel.playShuffleMix` | none | `GET /api/v1/tracks/random?limit&genre&fromYear&toYear&excludeDisliked` (1.6.0) plus 1.9.0 `favoriteOnly`, `minRating`, `ratingSource`, `minCommunityRatingCount`, `excludeDislikedReleases`, `excludeDislikedArtists`, and released 1.18.0 `seed`/`cursor` + `nextCursor` | `catalog.read` / `listener.read` | Unpaged random selection for older servers; on servers advertising `seededRandomPaging`, Home starts a seeded page and the playback service continues the same sequence at source exhaustion. Every first-page result still passes `ListenerIndex.disallows`; empty/404 produces a short message. The older-server fallback remains one-shot. | Migrated (additive 1.6.0/1.9.0 plus 1.18.0 capability-gated paging) | `MelodeeApiTest.random tracks…`, `MelodeeApiTest.seeded random paging…`, `ShuffleMixTest`, `LiveMusicCatalogTest.a shuffle mix page…` |
| Recently played — `LiveMusicCatalog.home` | `GET /user/last-played?page` | `GET /api/v1/history/recent?limit` | `listener.read` | Distinct Tracks by last qualified play; no cursor. Only **qualified** plays appear, because streaming does not create history. 1.9.0 adds the same display context fields as Track. | Migrated | `MelodeeApiTest`, live phone §27 |
| History — not previously exposed | none | `GET /api/v1/history?fromMillis&toMillis&limit&cursor` | `listener.read` | Qualified events only, newest first, 30-day default and 366-day cap. Not surfaced in the current UI. | N/A (client API present) | `MelodeeApiTest` |
| Stats — catalog | none | `GET /api/v1/stats/catalog` | `listener.read` | Instance-wide artists/releases/tracks, known preferred duration and qualified play count. Added after the vendored 1.3.0 contract; a 404 hides only the catalog section. Server sends `Cache-Control: no-store`; the client also sends `no-cache`. | Migrated (additive post-1.3.0) | `StatsApiTest`, `LiveMusicCatalogTest.statsSnapshotMapsCatalogListeningAndPortableState` |
| Stats — listening | none | `GET /api/v1/stats/listening?fromMillis&toMillis&timezone&limit` | `listener.read` | Account-scoped qualified-play totals, timezone-aware day buckets and bounded top Track/Artist/Release charts. Omitted range means the server's 30-day window. Client requests `no-cache` for an explicit refresh. | Migrated (Home stats card) | `StatsApiTest`, `StatsMapperTest`, `LiveLibraryUiTest.homeStatsLoadAndRefreshFromServer` |
| Stats / listener index — portable user state | none | `GET /api/v1/user-state/export` | `listener.read` | Complete portable listener-state document. The stats panel counts the arrays; `ListenerIndex` maps favorite/dislike/pin/rating facts and (1.9.0) `releaseId`/`releaseYear`/`artistId` for badges, pinned albums and the Home highlight. It is not mirrored or persisted. | Migrated (Home stats card + listener index) | `StatsApiTest`, `StatsMapperTest`, `ListenerIndexTest`, `LiveMusicCatalogTest.statsSnapshotMapsCatalogListeningAndPortableState` |
| Playlists list — `LiveMusicCatalog.playlists` | `GET /playlists?page` | `GET /api/v1/playlists?limit&cursor[&includeDynamicCounts=true]` | `listener.read` | Own plus public playlists; `entryCount`, `visibility`, `kind`, `owned`, `revision`. When the server advertises `playlistListCounts`, the Playlists chain may request optional bounded `resultCount`/`hasMoreMatches` inline. Unknown remains nonnumeric; a confirmed zero is “No matches”. No per-row evaluation calls. | Migrated (1.18.0 capability-gated counts) | `MelodeeApiTest.playlist list counts…`, `LiveMusicCatalogTest.playlist list rows…`, `PlaylistPresentationTest` |
| Playlist detail — `LiveMusicCatalog.playlistTracks`/`playlistTracksPage` | `GET /playlists/{id}` + `/songs?page` | `GET /api/v1/playlists/{id}` | `listener.read` | Static/concert playlists return every ordered entry inline; dynamic playlists return a server-evaluated cursor page. Entry identity is `entryId`, duplicates are preserved, and 1.9.0 adds display context to entries. The detail uses a bounded evaluation (`N`/`N+`/no-match) and never `0 songs`. | Migrated | `LiveMusicCatalogTest.playlistEntriesKeepDuplicateTracksInOrder`, `PlaylistPresentationTest`, live phone §27 |
| Playlist mutations | none in the client | `POST/PUT/DELETE /playlists…` with `revision` | `listener.write` | Revision-guarded, non-idempotent on stale revision. The client does not mutate playlists, so no partial support was added. | N/A | — |

## 3. Streaming, prefetch and reporting

| Feature and source | Old request | Current Rust replacement | Credential / scope | Behaviour | Status | Evidence |
|---|---|---|---|---|---|---|
| Audio bytes — `live/cache/MelodeeStreamDataSource.kt` | `GET /songs/{id}` to obtain a signed `/song/stream/{track}/{user}/{hmac}` URL, then anonymous bytes | `GET /api/v1/tracks/{id}/stream[?asset=]` | bearer, `catalog.read` | Bytes stream directly from the authenticated endpoint; there is **no** JSON URL-minting step and no signed URL. `Authorization` is resolved **per connection**, never captured for the player's lifetime. `Range` is forwarded; a resumed range carries `If-Range: "<sha256:digest>"` when a validator is known. | Migrated | `StreamRequestPolicyTest`, `StreamIdentityTest`, `LivePlaybackSmokeTest` |
| Status handling — `MelodeeStreamDataSource` | 401/403/416 unhandled or generic | 200 / 206 / 401 / 403 / 416 | — | 206 keeps the requested range; a `416` purges the cached representation and raises a distinct asset-changed error; a `401` is resolved by the session authority once and the connection retried with the new credential; `403` is a permission failure and is not retried as auth. | Migrated | `StreamRequestPolicyTest` |
| Cache identity — `live/cache/StreamIdentity.kt`, `core/cache/TrackKey.kt` | server/account/track/revision/bitrate | server/account/track/asset/digest/representation | — | The published digest is a strong content validator; a changed preferred asset, digest or representation yields a different cache key, so bytes from two revisions can never be spliced. Tokens and URLs never enter the key. | Migrated | `StreamIdentityTest`, `LiveMusicCatalogTest.signInCredentialIsScoped…` |
| Prefetch — `live/prefetch/*` | shared cache, bitrate-based size estimate | same authenticated stream path and `SimpleCache` | bearer, resolved per connection | Shares the playback cache and identity, so a prefetched track is a playback hit and duplicate downloads are impossible. The native API publishes no bitrate, so unknown sizes use a conservative policy reservation and are corrected by the real content length. | Migrated | `PrefetchExecutorTest`, `StreamIdentityTest` |
| Play reporting — `live/report/PlayReporter.kt`, `core/report/*` | none | `POST /api/v1/plays` `{eventId,trackId,playedMs,completion,occurredAtMillis?}` | `playback.report` | Streaming bytes never records a play. One event per qualifying listen; `eventId` is generated before dispatch and persisted in a durable outbox, so a retry is an idempotent replay (201 new / 200 replay). Server qualification: source live, `skipped`/`unknown` never qualify, `playedMs > duration+2 s` contradictory, otherwise ≥30 000 ms **and** ≥50 % of duration. Explicit presence never creates a play. | Migrated | `PlayReporterTest`, `PlayReportingTest` |
| Explicit playback presence — `PlaybackService`, `PlaybackPresenceReporter` | inferred from stream traffic | `PUT/DELETE /api/v1/playback/presence` (`nativePlaybackPresence`), plus `X-Melodee-Presence: explicit` on streams | `listener.write` / stream bearer | Service reports occurrence id, position, listened ms and playing/paused at start, pause/seek/threshold; clears on completion, skip, stop, queue replacement and account loss. Streams for capable servers opt out of inference so cache/prefetch cannot overwrite Now Playing. Presence is serialized, best-effort and never authoritative for history. The Admin Now Playing threshold is server-computed. | Implemented for the 1.18.0 capability; unit/MockWebServer tested | `MelodeeApiTest.playback presence…`, `PlaybackPresenceReporterTest`, `LivePlaybackSmokeTest`, `MelodeeStreamDataSourceTest` |
| Public share streaming | none | `GET /api/v1/public/shares/{token}` then `…/tracks/{id}/stream` | public token | Requires a metadata open within the previous 60 minutes before bytes are served. Out of scope for the authenticated app; not implemented and not pretended. | N/A | streaming audit report |

## 4. Artwork and images

| Feature and source | Old request | Current Rust replacement | Credential | Caching | Status | Evidence |
|---|---|---|---|---|---|---|
| Album artwork — `live/catalog/LiveCatalogMapper.ownerArtwork` | `/images/{id}/{size}` (anonymous) | `GET /api/v1/artworks/release/{id}` | public; bearer also accepted | Owner route serves the current 500 px variant: `Cache-Control: public, max-age=300`, strong `ETag`, 304 on `If-None-Match`, JPEG placeholder (200) when the owner has no art. Track artwork prefers the release cover; the 1.9.0 track route also falls back to the containing release. A 1.15.0 `hasPrimaryArtwork=false` uses the same placeholder for the Release and its detail tracks without the owner request. | Migrated | `ArtworkAuthInterceptorTest`, `LiveCatalogMapperTest`, live phone §27 |
| Artist / track / playlist artwork | same | `GET /api/v1/artworks/{artist\|track\|playlist}/{id}` | public; private playlist art needs the owner's credential | Private playlist artwork is `private, no-store` and 404 for an anonymous caller, so the shared image client attaches the current credential only to same-origin `/api/v1/artworks/` requests. | Migrated | `ArtworkAuthInterceptorTest` |
| Immutable variant | `/images/{id}/{size}` | `GET /api/v1/artworks/{artworkId}/{revision}/{size}` (size `100\|250\|500`) | public | `public, max-age=31536000, immutable`; any other size is 404, so the client requests only the owner route's supported variant. | N/A (owner route preferred) | artwork audit report |
| Image caching — `artwork/ArtworkImageLoader.kt` | default Coil singleton: no disk cache, no credential handling | same origin | — | One process-wide loader with a bounded memory cache (15 %) and a bounded disk cache (256 MiB) isolated from the audio cache. Coil 3's default `CacheStrategy` honours `Cache-Control`, `ETag`/`If-None-Match`, 304 and `no-store`, so fresh art costs no request and stale unchanged art reuses its bytes. | Migrated | `ArtworkAuthInterceptorTest`, `ArtworkCachePolicy` |

## 5. Transport, errors and pagination rules

| Rule | Old client | Current client |
|---|---|---|
| Pagination | `page` + `pageSize` with `meta.totalCount` | `limit` + opaque `cursor`, `{items,nextCursor}`; `nextCursor == null` is the only end-of-list signal. Repeated cursors are detected and stop the chain. From API 1.18 the server advertises `defaultPageSize`/`maxPageSize`; requests are capped to the advertised maximum, Android Auto composes server pages into full logical pages, no-progress repeated-cursor pages are discarded, and an `invalid_limit` paged read refreshes the capability once and retries once. |
| Errors | flat `{code,message,correlationId}` | `{"error":{"code","message","fields"?}}`, with the legacy flat shape still parsed for mixed deployments; JSON-extractor failures are plain text and fall back to `http_<status>`. |
| `401` vs `403` | both could trigger refresh | `401` only: one recovery and one replay for a rotating session; device credentials re-authenticate. `403` is a permission decision and never rotates or signs out. |
| Redirects | not followed | not followed (`followRedirects=false`, `followSslRedirects=false`); no cross-origin credential attachment. |
| Browser-shaped headers | none | never send `Origin` or `Sec-Fetch-*`; the server chooses the cookie credential shape from them, and an app must receive the native bearer shape. |
| Credential exposure | token in memory only | Keystore-backed AES-256-GCM record, atomic whole-record replace; no token, signed URL or `Authorization` value is logged or persisted. |

## 6. Deliberately unsupported controls

These were removed rather than kept as no-ops, silent successes or legacy calls:

1. Aggregate dislike/pin lists — the UI has no dedicated list for disliked or pinned
   entities; the state is shown on detail and Now Playing screens.
2. Username/password sign-in — the current server has no password JSON login; browser or
   device approval is required.
3. Google sign-in — requires a configured Google web client and an enrolled Android OAuth client;
   the placeholder was removed rather than left as a fake action.
4. Server-side playback queue — the server publishes no queue; the device queue remains
   authoritative (ADR-0005).
5. Offline metadata mirror — removed in database v3; the only durable client state is the
   account-scoped queue snapshot and the play outbox.
6. Playlist mutation — only the add-to-playlist path is implemented: `POST
   /api/v1/playlists/import` (create + first entry, idempotent) and `POST
   /api/v1/playlists/{id}/entries` (revision-guarded append). Editing, reordering,
   deleting and reordering playlists remain unsupported.

## 7. Android listener/UX additions (additive 1.9.0)

| Feature | Server surface | Client behaviour | Evidence |
|---|---|---|---|
| Track display context | Additive `artistId`, `artistName`, `releaseId`, `releaseTitle`, `releaseYear` on Track/RecentTrack/PlaylistEntry; `TrackMembershipRef.releaseYear` | Mapper fills `Track.releaseYear`, prefers release artwork, and a bounded fallback resolves missing context on older servers. | `LiveCatalogMapperTest`, `LiveMusicCatalogTest`, phone verification against 1.8.0 |
| Listener index | `/user-state/export` portable refs, now including `releaseId`/`releaseYear`/`artistId` | Typed `ListenerIndex` drives row badges, pinned releases and the Home highlight; local mutations update it in place. | `ListenerIndexTest`, `FavoriteStateTest` |
| Shuffle mix | `/tracks/random` favorite/rating/dislike filters plus released seeded cursor paging, `/favorites`, `/mql/execute` | Source + minimum rating; personal sources work before the extended filters, community sources require both capability flags; client dislike guard remains on the first page. On a capable server the playback service refills at 90% from the same persisted cursor until source exhaustion; otherwise the older-server one-shot behavior remains. | `ShuffleMixPolicyTest`, `LiveQueueStoreTest`, `LiveMusicCatalogTest`, phone verification |
| Favorite releases | `GET /api/v1/favorites/releases` | Direct page when advertised, otherwise portable ids plus release details. | `MixApiTest`, phone verification |
| Self avatar | `GET /api/v1/profile/avatar`, `Principal.avatarRevision` | Same-origin authenticated Coil request with revision cache-busting and display-name initial fallback. | `ArtworkAuthInterceptorTest`, server integration test |
| Add to playlist | `/playlists/import`, `/playlists/{id}/entries` | Owned-playlist picker or create-new; revision conflict refreshes once and retries. | `MixApiTest`, phone verification |
| Dynamic playlist count | Inline `resultCount`/`hasMoreMatches` on the playlist list (capability-gated); no per-row evaluation session | Library rows show the server-confirmed `N songs`/`N+ songs`, "No matches" only for a confirmed zero, otherwise "Dynamic playlist"; detail shows the evaluated page and rejects a missing evaluation instead of claiming zero. Listener-state changes remove stale counts. | `PlaylistPresentationTest`, `LiveMusicCatalogTest`, `PlaylistRefreshTest`, phone verification |
| Search flow | — (client-only) | 400 ms debounce, two-character minimum, unchanged-query skip, previous results retained with a small progress bar and a one-character hint. | `SearchPolicyTest`, phone verification |
| About versions | `/capabilities` | App version, server version and API version with an explicit unavailable/not-connected state. | `LiveSessionManagerTest`, phone verification |
| Tab root navigation | — | A tab tap pops to the tab root; a destination listener is the single selection source. | `LibraryNavigationTest`, phone verification |

## 8. API 1.17.0 adoption (2026-12-22)

The 1.17.0 tag is additive over 1.9.0; no existing Android request was removed or
redefined. The adopted consumer-facing additions are:

| Feature | Server surface | Client behaviour | Evidence |
|---|---|---|---|
| Search totals | `Search.counts.artists/releases/tracks` | Show complete totals in section headers; omit when absent. Never substitute the loaded page size. | `MelodeeApiTest.search is a get…`, `LiveMusicCatalogTest.search maps complete server match totals` |
| Catalog sort | `sort`/`direction` on `GET /artists` and `GET /releases` | Version-gated at 1.15.0 because no capability flag exists; default historical order; changing sort restarts the cursor chain. | `MelodeeApiTest.artist and release lists forward additive sort parameters`, `ServerInfoFeaturesTest`, `CursorPagerTest` |
| Release detail metadata | `trackCount`, `runtimeMs`, `runtimeKnownTrackCount`, `hasPrimaryArtwork` | Show server count/runtime, mark a partial runtime `+`, omit absent runtime, and use the local placeholder when no primary artwork exists. | `LiveCatalogMapperTest`, `AlbumPresentationTest` |
| Unimplemented by design | Admin artwork/merge/ingest/storage; interactive-only profile settings and avatar writes; public-profile browsing; `maxArtworkBytes` | Not exposed as fake or disabled product controls. The device credential cannot satisfy the interactive recent-auth contract. | [ADR-0017](../adr/0017-api-1-17-catalog-adoption.md) |

The full 1.17.0 contract also adds public profile reads and a broad administrative
surface. Their omission is a scope decision with the credential model recorded in
ADR-0014, not a claim that the server lacks them.


## 9. API 1.20.2 adoption (2026-12-26)

The 1.20.2 contract is additive over the prior target: 319 paths / 387 operations /
526 schemas versus 272 / 334 / 454, with all 53 added operations administrative.
The client has no new consumer endpoint to call. The consumer-visible work is:

| Feature | Server surface | Client behaviour | Evidence |
|---|---|---|---|
| Configurable pagination | `GET /capabilities` `defaultPageSize`/`maxPageSize`; list limits up to the configured maximum (1.18+) | A per-account policy caps every request, composes numeric Auto pages from successive server pages, and keeps local page targets. A lowered limit stays usable without losing rows. | `ServerPageLimitsTest`, `LiveSessionManagerTest.server-configured page bounds…`, `LiveMusicCatalogTest` lowered-limit/composition tests |
| Invalid-limit recovery | `400 invalid_limit` when a deployment lowered its maximum | Refresh capabilities once and retry only the rejected paged read; no auth reset and no replay of mutations or play reports. A second failure surfaces. | `LiveMusicCatalogTest.an invalid limit refreshes capabilities…`, `…cannot create an unbounded retry loop` |
| Released capability features | Seeded random paging, explicit presence and playlist list counts (1.18.0) | Existing capability gates and old-server fallbacks are unchanged; the 1.17.0 “unreleased” labels are historical. | Existing mix, presence and playlist tests |
| Added release classifications | `ep`, `single`, `remix` on Release representations and request schemas | The Android model remains a string; no new UI or enum restriction. | Code inspection (`ReleaseDto.classification: String`); no client enum |
| WebP avatars | Account-avatar media type and avatar upload/fetch accept `image/webp` | Display-only image loading already goes through content-sniffing Coil; there is no avatar upload UI and no device-credential profile write. | Code inspection (Coil image loader); no media-type allowlist |
| Shuffle Mix de-duplication | 1.19 server deduplicates canonical songs and spaces artists/releases | Additive server behavior; client duplicate/dislike guards remain for older servers. | Existing shuffle tests |
| Interactive step-up removal | 1.20.0 removes the five-minute age gate but keeps interactive-only isolation | No auth change: device automation credentials cannot call those interactive routes. | ADR-0020, ADR-0014 review |

Administrative Curation, MusicBrainz, storage, logs, reports and interactive profile
editing remain unsupported controls. The 1.20.2 PATCH itself adds no consumer contract
change. See [ADR-0020](../adr/0020-api-1-20-configurable-pagination.md).

## 10. API 1.21.0 adoption (2027-01-01)

The 1.21.0 contract is purely additive over 1.20.2: 320 paths / 390 operations /
528 schemas versus 319 / 387 / 526, with zero removed or modified operations or
schemas. The 3 added operations (`GET`, `PATCH`, `DELETE` under
`/api/v1/admin/artists/{artist_id}/aliases`) and 2 added schemas
(`AdminArtistAlias`, `AdminArtistAliasPage`) are administrative only and require no
consumer Android runtime change.
