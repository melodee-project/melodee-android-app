# Melodee native API — vendored contract reference

This directory vendors the Melodee **native v1** OpenAPI document and records the
provenance of the contract the Android client targets. The current file is an
**unreleased additive candidate** taken from a local server worktree based on the
1.17.0 release. Its `info.version` and contract-provenance metadata still say 1.17.0
because the server release process owns version bumps; it is not a published contract.
The last released baseline is the committed **1.17.0** tag contract, and the prior local
1.9.0 worktree artifact plus the 1.6.0 / 1.3.0 audit baselines are retained below as
history.

## Files

| File | Purpose |
|---|---|
| `openapi-v1.json` | Byte-identical copy of the unreleased additive candidate in `melodee/api/openapi/v1/openapi.json` (based on the 1.17.0 release). |
| `MIGRATION-MATRIX.md` | Every Android request: old assumption, current Rust replacement, credential/scope, pagination/caching/error behaviour, status and test evidence. |
| `CONTRACT.md` | Condensed implementation contract: transport rules, envelopes, auth lifecycle, streaming, artwork and the additive 1.17.0 catalog fields. |
| `fixtures/` | Sanitised request/response captures from the 1.6.0 baseline; later additive fields are documented in CONTRACT and covered by unit tests rather than captured as fixtures. |
| `README.md` | This provenance and usage record. |

## Provenance

| Item | Value |
|---|---|
| Source repository | `melodee-project/melodee` (single consolidated repository) |
| Source path | `api/openapi/v1/openapi.json` |
| Source ref | Unreleased server worktree on branch `sph.2026-12-22.01` at base commit `1a584c9a106e042dd38796c39f9d74e73230bd5c` plus uncommitted changes. Not committed, tagged or published. |
| Released baseline | Tag `v1.17.0` at `4e6ed95737350e189bb847d1cafde475988019e4`; SHA-256 `62b9fa6e141eb48f19d6a8a4fe965560a818d994f2c974c25568057bd1247362`; 267 / 328 / 444. |
| Previous vendored artifacts | Local 1.9.0 worktree artifact at `d64a6fb`; released 1.17.0 tag artifact documented above and below |
| Prior audited baselines | `1.6.0` at `3929300fe8b95018d35ee0f2aaaf792f1cdfaf98`; `1.3.0` at `9495ab1a218eccb4416b7417503bf3099a3b9edd` |
| Capture origin | The local server worktree, not a running production server. Its `info.version` and provenance metadata remain at the 1.17.0 release-baseline values because the server release process owns version bumps. |
| OpenAPI version | **3.1.0** |
| Contract `info.version` | **1.17.0** (unreleased additive content, no bump yet) |
| Paths / operations / schemas | 272 / 334 / 454 |
| Vendored file SHA-256 | `0ec7f49d92f2f52a4ce72ee0995c5d1d0668ce1f3fbd6003fb642387dec58d04` |
| Vendored file size | 1,020,312 bytes |
| Publication status | Unreleased local candidate; not a published server contract and not a release tag |
| Production qualification | `not-qualified` |

The copy is byte-for-byte identical to the server worktree artifact above. The Android
project does not add, remove or rewrite any operation. It must be re-vendored from a
committed server ref once the server change lands; until then this artifact is evidence
of the integrated candidate, not of a published API.

## Unreleased additive candidate (2026-12-22)

The candidate adds **5 paths, 6 operations and 10 schemas** over the released 1.17.0
artifact, with no removed paths, operations or schemas. Four of the new paths are the
server's unreleased MusicBrainz administration surface; the Android client does not use
them. The candidate paths it does consume are:

- `GET /api/v1/playlists` optional `includeDynamicCounts` with optional
  `resultCount`/`hasMoreMatches` (capability `playlistListCounts`);
- `GET /api/v1/tracks/random` optional `seed`/`cursor` with opaque `nextCursor`
  (capability `seededRandomPaging`);
- `PUT`/`DELETE /api/v1/playback/presence` with occurrence identity and the documented
  stream header `X-Melodee-Presence: explicit` (capability `nativePlaybackPresence`);
- admin Now Playing optional `playedMs`/`scrobbleThresholdReached`, used by the Admin UI
  rather than Android.

The client fallbacks for a 1.17.0 server remain. The server-side candidate was validated
by the server's API/Admin gates; not every server repository check passed, and those
gaps are recorded in the server work report and not waived here. See
[ADR-0018](../adr/0018-paged-mix-presence-and-list-counts.md).

## Contract refresh — 1.17.0 (2026-12-22)

The 1.17.0 release is additive at the wire level over the 1.9.0 client baseline: 267 / 328 /
444 versus 236 / 289 / 363, with no paths, operations or schemas removed. The delta adds 31
paths, 39 operations and 81 schemas across catalog context, public profiles, artwork
management, release merge, ingest diagnostics, identity metadata and storage administration.
The Android client adopts the consumer-facing additions it can use with its device
credential and current navigation:

- complete search match totals (`Search.counts`);
- optional `sort`/`direction` on `GET /artists` and `GET /releases`;
- Release-detail `trackCount`, `runtimeMs` and `runtimeKnownTrackCount`;
- optional `hasPrimaryArtwork` on Release summaries and details.

The client deliberately leaves the administrative operations, interactive-only profile
settings/avatar writes (the device credential lacks recent authentication), and public
profile browsing unimplemented. Those decisions are recorded in
[ADR-0017](../adr/0017-api-1-17-catalog-adoption.md). The older servers' missing fields
keep their fallback behavior; the optional catalog sort is offered only when the
connected server version is 1.15.0 or newer because this addition has no capability flag.
Search totals and sort controls are unit/MockWebServer qualified only; no live 1.17.0
deployment, device or vehicle qualification is claimed.

## Contract refresh — 1.9.0 (2026-12-13)

The 1.9.0 artifact is additive over 1.6.0 and is **not** an audited upstream release;
it is the local coordinated server worktree used to implement the Android listener/UX
fixes. It adds:

- nullable `artistId`, `artistName`, `releaseId`, `releaseTitle`, `releaseYear` to
  `Track`, `RecentTrack` and `PlaylistEntry`; `TrackMembershipRef.releaseYear` is
  present;
- `favoriteOnly`, `minRating`, `ratingSource`, `minCommunityRatingCount`,
  `excludeDislikedReleases` and `excludeDislikedArtists` on
  `GET /api/v1/tracks/random`;
- `GET /api/v1/favorites/releases` and `GET /api/v1/profile/avatar`;
- `avatarRevision` on `Principal`, and `releaseId`/`releaseYear`/`artistId` on
  `PortableTrackRef`;
- `trackContext`, `mixFilters`, `communityRatings`, `favoritesReleases` and
  `accountAvatar` capability flags.

The server worktree reports `cargo test`/prechecks green for these changes. The Android
client keeps feature-detection and fallbacks so a 1.6.0/1.8.0 server still renders
reachable data and never fabricates unavailable context. The client decision is recorded in
[ADR-0015](../adr/0015-listener-index-display-context-and-mix.md).

## Verification performed (1.3.0 audit)

The OpenAPI document was **not** trusted on its own. It was checked against the
current route table, middleware, handlers, DTO structs and integration tests:

- route registration: `api/src/http/api/mod.rs` (explicit route table);
- credential enforcement and the 12-value automation scope vocabulary:
  `api/src/http/api/mod.rs::{require_auth, automation_scope_for, admin_capability_for}`;
- device authorization: `api/src/http/api/device.rs`, `api/src/auth/device.rs`;
- native session issuance and refresh shapes: `api/src/http/api/session_issue.rs`,
  `api/src/http/api/refresh.rs`, `api/src/auth/durable.rs`;
- streaming: `api/src/http/api/stream.rs` (range, `If-Range`, `If-None-Match`, ETag,
  `Cache-Control`, 416);
- catalog and search: `api/src/http/api/catalog.rs` (cursor shapes, per-type search
  cursors, `TrackDto`, `ReleaseDetail`, `preferredAsset`);
- listener state and reporting: `api/src/http/api/{favorites,listener,plays,history}.rs`,
  the entity listener migration `api/migrations/0083_entity_listener_state.sql`, and
  `melodee-domain/src/reporting/playback.rs`;
- artwork: `api/src/http/api/artworks.rs` (owner route, sizes, cache policy);
- configuration: `api/src/config.rs` (`MELODEE_DEVICE_CLIENT_ID`,
  `MELODEE_DEVICE_CLIENT_IDS`, defaults `melodee-cli`, `meloamp`).

## Documented discrepancies (upstream docs vs implementation)

These are recorded rather than silently worked around. The Android client follows the
implemented behaviour.

| Area | Upstream documentation | Implemented behaviour |
|---|---|---|
| Device client ids | `api/docs/cli-device-authorization.md` describes a CLI-only flow | Two defaults (`melodee-cli`, `meloamp`); `MELODEE_DEVICE_CLIENT_IDS` replaces the whole list; **no Android client id is registered by default** |
| Device approval page | The doc says browser approval is unimplemented | The Auth UI implements `/auth/device`; approval requires an interactive session and ≤5 min freshness |
| Refresh contract | `api/docs/auth-refresh.md` omits rotation fields | Native refresh returns `accessToken`, `rotateAtMillis`, `sessionExpiresAtMillis`, `accountId`; request body is `{refreshToken}` and the *same* opaque value is the bearer |
| Refresh failures | Documented as distinguishable | Every failure is `401 {"error":{"code":"unauthenticated"}}`; replay vs expiry vs revocation differ only in message text |
| Session lifetime | `api/docs/browser-sessions.md` says a 90-day family | Session absolute expiry is 30 days (`api/src/auth/mod.rs`) |
| Automation revocation | `api/docs/cli-admin-scopes.md` implies `/auth/sessions` revokes automation credentials | It does not; only `DELETE /api/v1/auth/automation-tokens/self`, expiry or account disablement ends one |
| `DELETE /auth/sessions` | OpenAPI `204` | Implemented as `200 {"revoked":n}` |
| `POST /api/v1/plays` | OpenAPI documents only `201` | `201` for a new event, `200` for an idempotent replay, plus `404`, `409`, `422` |
| `/tracks` cursor | OpenAPI declares `format: uuid` | Opaque base64url JSON bound to filter/sort; only `/favorites` uses UUID cursors |
| Stream `asset` query | Undocumented | Implemented and documented by the handler; pins an exact immutable asset |
| Artwork caching | No ETag/304/`Cache-Control` documented | Strong `ETag`, `304`, `public, max-age=300` (owner route), immutable variant, `private, no-store` for private playlist art |
| Public shares | View cursor documented as integer | Handler requires an opaque string cursor (not used by Android) |
| 429 handling | Only device approve/deny documented | Auth budgets return 429 **without** `Retry-After` |

## Contract refresh — 1.3.0 (2026-12-06)

The 1.3.0 audited artifact was the committed `9495ab1` contract. It is **additive at the
wire level** and adds seven paths (212 vs 205), fifteen operations (257 vs 242) and
seventeen schemas (304 vs 287), with no operation removed.

The Android-relevant change was that catalog detail responses now include the caller's
account-scoped state directly:

- `ArtistDetail.listenerState`
- `ReleaseDetail.listenerState`
- `TrackDetail.listenerState`

Each is `{favorite, rating, disliked, pinned}` (`rating` is `null` when unrated). The
same contract also exposes per-entity listener-state, dislike and pin resources:

- `GET/PUT/DELETE /api/v1/{artists,releases}/{id}/favorite`
- `PUT/DELETE /api/v1/{artists,releases,tracks}/{id}/rating`
- `PUT/DELETE /api/v1/{artists,releases,tracks}/{id}/dislike`
- `GET/PUT/DELETE /api/v1/{artists,releases,tracks}/{id}/pin`
- `GET /api/v1/{artists,releases,tracks}/{id}/listener-state`
- `GET /api/v1/favorites/artists`
- `GET /api/v1/ratings/{artists,releases,tracks}`

The client uses the embedded detail state; it does not scan the rated lists to render a
detail screen. The per-entity listener-state resources remain available for refresh.

Refresh procedure (from the 1.3.0 commit):

```bash
cd /path/to/melodee
git show 9495ab1:api/openapi/v1/openapi.json > /tmp/openapi-v1.json
cp /tmp/openapi-v1.json <android>/docs/api/openapi-v1.json
sha256sum <android>/docs/api/openapi-v1.json
python3 -c 'import json;d=json.load(open("<android>/docs/api/openapi-v1.json"));print(d["openapi"],d["info"]["version"],len(d["paths"]))'
```

## Contract refresh — 1.6.0 (2026-12-10)

The vendored artifact is now the committed `3929300` contract (tags `v1.6.0` and
`api-v1.6.0`). The refresh is **additive at the wire level**: 222 paths, 275 operations
and 331 schemas versus 212 / 257 / 304 at the 1.3.0 baseline (`9495ab1`), with no path,
operation or schema removed. Ten paths and eighteen operations are new.

- `GET /api/v1/stats/catalog` — instance-wide catalog and qualified-play totals. It was
  added after 1.3.0 and is now formally part of the contract; the Home stats card still
  treats a `404` as an unavailable section so pre-1.6.0 servers keep working.
- `GET /api/v1/artists/{artist_id}/relationships` — verified factual Artist-to-Artist
  relationships, added by upstream ADR-0063. The Android client maps the list to
  `ArtistRelationship` and treats a `404` as an empty list so a pre-1.6.0 server keeps
  rendering the artist normally.
- `GET /api/v1/tracks/random` — uniformly random, unpaged selection from Tracks eligible
  for automatic playback. The client requests a bounded `limit` with `excludeDisliked`
  for the Home "Shuffle mix" action.
- `GET /api/v1/profile` — interactive-session-only self-service account profile with device
  inventory; an automation credential is not permitted.

The six new admin routes are `/api/v1/admin/accounts/{account_id}/avatar`,
`/api/v1/admin/accounts/{account_id}/profile`,
`/api/v1/admin/artists/{artist_id}/relationships`,
`/api/v1/admin/artist-relationships/{relationship_id}`, `/api/v1/admin/now-playing` and
`/api/v1/admin/reports/completeness`. Four further admin mutations were added to existing
account/Artist/Release/Track paths. `OwnerArtwork.role` is now required (`primary` or
`additional`).

This is an artifact and provenance refresh. The route/handler findings above are the 1.3.0
audit; the 1.6.0 artifact was verified by SHA-256, byte size and OpenAPI counts against tag
`v1.6.0`. The client's request graph now adds exactly the two catalog operations above;
everything else remains on the previously audited 1.3.0 route set.

Refresh procedure (from the tagged commit):

```bash
cd /path/to/melodee
git show 3929300:api/openapi/v1/openapi.json > /tmp/openapi-v1.json
cp /tmp/openapi-v1.json <android>/docs/api/openapi-v1.json
sha256sum <android>/docs/api/openapi-v1.json
python3 -c 'import json;d=json.load(open("<android>/docs/api/openapi-v1.json"));print(d["openapi"],d["info"]["version"],len(d["paths"]),len(d["components"]["schemas"]))'
```

## Usage rules

- Treat this directory as reference material. Never hand-edit the JSON to make client
  behaviour appear correct.
- Prefer stable public ids; never persist a transport URL, signed parameter or token.
- The artifact is not a production qualification. Fixture evidence is not live-server,
  Android Auto head-unit, or vehicle evidence.
- Keep credentials, private hosts and signed URLs out of this directory and out of logs.
