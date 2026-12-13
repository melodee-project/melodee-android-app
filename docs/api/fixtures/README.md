# Fixtures — native API v1 baseline captures

These files capture the **1.6.0 baseline** Melodee native API shapes used by the Android
client. They are sanitised, contract-derived request/response captures: every identity,
digest, cursor and credential is a placeholder (`<…>`, `{melodee-origin}`). They contain
no real host, account, token, signed URL or private path.

The vendored contract is now the additive **1.9.0** artifact. Its new fields and endpoints
(track/recent/playlist context, extended random filters, favorite releases, self avatar,
portable release identity and capability flags) are documented in
[`../CONTRACT.md`](../CONTRACT.md) §8.1; this fixture set has not yet been extended for them.

They are fixtures, not evidence of a live deployment. The authoritative artifact is
[`../openapi-v1.json`](../openapi-v1.json) with provenance in [`../README.md`](../README.md);
per-feature mapping is in [`../MIGRATION-MATRIX.md`](../MIGRATION-MATRIX.md).

| File | Route |
|---|---|
| `auth-capabilities.json` | `GET /api/v1/auth/capabilities` (public) |
| `device-code.json` | `POST /api/v1/auth/device/code` |
| `device-token.json` | `POST /api/v1/auth/device/token` (pending, slow-down, denial, expiry, invalid client, approval) |
| `principal.json` | `GET /api/v1/auth/principal` |
| `server-capabilities.json` | `GET /api/v1/capabilities` (authenticated) |
| `releases-page.json` | `GET /api/v1/releases` |
| `artist-detail.json` | `GET /api/v1/artists/{id}` (embedded `listenerState`) |
| `release-detail.json` | `GET /api/v1/releases/{id}` (embedded `listenerState`) |
| `tracks-page.json` | `GET /api/v1/tracks` |
| `track-detail.json` | `GET /api/v1/tracks/{id}` (embedded `listenerState`) |
| `search-response.json` | `GET /api/v1/search` |
| `favorites-page.json` | `GET /api/v1/favorites` |
| `catalog-stats.json` | `GET /api/v1/stats/catalog` (post-1.3.0 server addition) |
| `listening-stats.json` | `GET /api/v1/stats/listening` |
| `user-state-export.json` | `GET /api/v1/user-state/export` |
| `favorite-artists-page.json` | `GET /api/v1/favorites/artists` |
| `artist-favorite.json` | `GET`/`PUT`/`DELETE /api/v1/artists/{id}/favorite` |
| `release-favorite.json` | `GET`/`PUT`/`DELETE /api/v1/releases/{id}/favorite` |
| `rated-artists-page.json` | `GET /api/v1/ratings/artists` |
| `rated-releases-page.json` | `GET /api/v1/ratings/releases` |
| `plays.json` | `POST /api/v1/plays` (request, 201 recorded, 200 replay) |
| `stream-metadata.json` | `GET /api/v1/tracks/{id}/stream` statuses, ranges and validators |
| `error-envelope.json` | current and legacy error envelopes |

## Using these fixtures

- Tests may use them to assert request shapes and error classification.
- Do not copy a fixture into production configuration; placeholders are not real ids.
- Do not add a captured credential, cookie, signature or private hostname. If a real
  response is ever used as evidence, sanitise it first and record the provenance.
- The old `authenticate`/`refresh-token`/`albums`/`songs`/starred/setrating fixtures were
  deleted because those routes do not exist on the current server. A contract guard test
  fails the build if any of them reappears in runtime source.
