# Melodee native API — audited contract reference

This directory vendors the Melodee **native v1** OpenAPI document and records the
provenance of the audit the Android client was migrated against.

## Files

| File | Purpose |
|---|---|
| `openapi-v1.json` | Byte-identical copy of the audited upstream artifact `melodee/api/openapi/v1/openapi.json`. |
| `MIGRATION-MATRIX.md` | Every Android request: old assumption, current Rust replacement, credential/scope, pagination/caching/error behaviour, status and test evidence. |
| `CONTRACT.md` | Condensed implementation contract: transport rules, envelopes, auth lifecycle, streaming, artwork. |
| `fixtures/` | Sanitised request/response captures for the **current** contract, used by tests and reviewers. |
| `README.md` | This provenance and usage record. |

## Provenance

| Item | Value |
|---|---|
| Source repository | `melodee-project/melodee` (single consolidated repository) |
| Source path | `api/openapi/v1/openapi.json` |
| Audited commit | `9495ab1a218eccb4416b7417503bf3099a3b9edd` ("feat(api)!: embed listener state in catalog detail responses (contract 1.3.0)") |
| Capture origin | The committed artifact in that commit, not a running server |
| OpenAPI version | **3.1.0** |
| Contract `info.version` | **1.3.0** |
| Paths / operations / schemas | 212 / 257 / 304 |
| Vendored file SHA-256 | `b88136758de534d5d3d4de785922d3d7bc7f7cf65e1014e3c505b8fa396c0f5e` |
| Vendored file size | 672,767 bytes |
| Publication status | `not-published` (upstream `PROVENANCE.json`) |
| Production qualification | `not-qualified` (upstream `PROVENANCE.json`) |

The copy is byte-for-byte identical to upstream. The Android project does not add,
remove or rewrite any operation.

## Verification performed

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

The audited artifact is the committed `9495ab1` contract. It is **additive at the wire
level** and adds seven paths (212 vs 205), fifteen operations (257 vs 242) and seventeen
schemas (304 vs 287), with no operation removed.

The Android-relevant change is that catalog detail responses now include the caller's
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

Refresh procedure (from the audited commit):

```bash
cd /path/to/melodee
git show 9495ab1:api/openapi/v1/openapi.json > /tmp/openapi-v1.json
cp /tmp/openapi-v1.json <android>/docs/api/openapi-v1.json
sha256sum <android>/docs/api/openapi-v1.json
python3 -c 'import json;d=json.load(open("<android>/docs/api/openapi-v1.json"));print(d["openapi"],d["info"]["version"],len(d["paths"]))'
```

## Post-1.3.0 stats endpoint

The audited 1.3.0 artifact contains `GET /api/v1/stats/listening` and
`GET /api/v1/user-state/export`. The current upstream server (1.4.9 at `e00ab80`) also
publishes `GET /api/v1/stats/catalog`, which was added after 1.3.0. The Android Home
stats card calls it additively: a server that returns `404` simply omits the catalog
section while listening and portable-state sections remain visible. The vendored JSON is
not edited to hide this difference. The endpoint returns instance-wide totals and
`Cache-Control: no-store`; the client still sends `Cache-Control: no-cache` on all stats
reads for an explicit refresh.

## Usage rules

- Treat this directory as reference material. Never hand-edit the JSON to make client
  behaviour appear correct.
- Prefer stable public ids; never persist a transport URL, signed parameter or token.
- The artifact is not a production qualification. Fixture evidence is not live-server,
  Android Auto head-unit, or vehicle evidence.
- Keep credentials, private hosts and signed URLs out of this directory and out of logs.
