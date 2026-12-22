# Playback/listener correctness and unreleased contract candidate — 2026-12-22

The approved follow-up after the 1.17.0 review removed per-row dynamic-playlist
evaluation traffic, scoped listener overrides to their account/load, added
service-owned Shuffle Mix continuation and explicit playback presence for Admin Now
Playing. The authoritative narrative and detailed tables are in
[VALIDATION.md](../../VALIDATION.md) §32; this record keeps the evidence pointers and
qualification limits in one place.

## Contract candidate

- Released baseline: Melodee OpenAPI 1.17.0 tag `v1.17.0`, 267 / 328 / 444,
  SHA-256 `62b9fa6e141eb48f19d6a8a4fe965560a818d994f2c974c25568057bd1247362`.
- Current vendored candidate: local server worktree on `sph.2026-12-22.01` at
  `1a584c9` with uncommitted changes, `info.version` still 1.17.0, 272 / 334 / 454,
  SHA-256 `0ec7f49d92f2f52a4ce72ee0995c5d1d0668ce1f3fbd6003fb642387dec58d04`.
  It is **not committed, tagged or published**.
- The Android client uses only the capability-gated additions
  `playlistListCounts`, `seededRandomPaging` and `nativePlaybackPresence`. The
  candidate also carries four unreleased MusicBrainz admin paths that Android does
  not consume.

## Android evidence

Final clean run, JDK 21:

```text
./gradlew clean :core:test :app:testDebugUnitTest :app:lintDebug \
  :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease \
  --warning-mode=all --console=plain
BUILD SUCCESSFUL in 4s
```

- `:core:test`: 74 tests, 0 failures.
- `:app:testDebugUnitTest`: 197 tests, 0 failures.
- `:app:lintDebug`: no issues reported.
- Debug, unsigned release and instrumentation APKs built.
- New coverage includes list-summary/count invalidation, listener generations and
  resets, seeded mix API mapping, queue mix persistence, presence API/reporter,
  stream opt-out and the 90% refill policy.
- USB instrumentation on a Samsung SM-S901U1 (Galaxy S22), Android 16:
  `:app:connectedDebugAndroidTest` **30 tests, 0 failures** in 2m26s. This includes
  `LivePlaybackSmokeTest` (queue/stream plus explicit presence; a synthetic one-item mix
  descriptor triggered the service to append the next page from
  `GET /api/v1/tracks/random`) and `PresenceLifecycleTest` (fixture policy 1,000 ms/1%:
  threshold presence PUT with `playedMs >= 1000`, then skip -> presence DELETE and
  terminal `POST /api/v1/plays`).

## Server evidence (sibling checkout)

- `cargo nextest run --lib`: 379 passed (server agent run).
- `cargo nextest run --test api_v1 --test dynamic_playlists`: 159 passed (server agent run before the final fail-open summary adjustment).
- The Android-side final adjustment made optional playlist summaries fail open (omit counts on timeout/actor failure). Clippy/format and the targeted disposable-DB playlist-count integration test then passed.
- Clippy and formatting pass after fixes; Admin UI `npm run gate` passed with 309 tests.
- The server's complete aggregate gate was not run. One pre-existing MusicBrainz
  admin scope/inventory mismatch means `contract_api` reports 7/8; a website precheck
  is environment-blocked by the installed npm version; release-baseline documents
  intentionally still pin the v1.17.0 digest because no release bump was authorized.

## Not qualified

No live server with the candidate was contacted, the 1,200-Track live mix was not
crawled, the physical instrumentation ran against the deterministic fixture server
rather than the user's live server, and no DHU/vehicle/Admin-browser or
signed-release-install qualification was performed. Fixture, JVM, device and component
evidence is not a claim of those qualifications.
