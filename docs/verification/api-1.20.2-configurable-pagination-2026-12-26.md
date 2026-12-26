# Verification — Melodee API 1.20.2 target and configurable pagination, 2026-12-26

**Scope:** re-pin the vendored native API contract from the unreleased 1.17.0-based
candidate to the published 1.20.2 artifact, and make paged Android reads honor the
server-configured page bounds (Melodee 1.18.0+).

**Server reference:** tag `v1.20.2` at commit
`030dc9e0fb35dd7b9a38eac00339b22f6028d58a`.

## Contract evidence

- `api/openapi/v1/openapi.json` at that tag has SHA-256
  `920caa9d4cabb3983df0f601c2219c18189cdc10d0d0adc4caa52c4629c49ead`, 1,229,963 bytes,
  OpenAPI 3.1.0, `info.version` 1.20.2, 319 paths, 387 operations and 526 schemas.
- The vendored [docs/api/openapi-v1.json](../api/openapi-v1.json) has the same digest and
  counts. The previous coordinate was the 272 / 334 / 454 candidate.
- The 1.20.2 delta is +47 paths, +53 operations and +72 schemas with no removals. The
  added operations are administrative; no consumer operation is new. The consumer
  changes are server-configured page limits (`defaultPageSize`, configurable
  `maxPageSize`), additional release classifications, WebP avatars and behavior-only
  Shuffle Mix changes. The implementation decision is [ADR-0020](../adr/0020-api-1-20-configurable-pagination.md).

## Implemented behavior checked locally

- Capabilities are parsed with historical 25 / 100 fallbacks; a lowered maximum caps
  requests and a higher maximum does not enlarge the app's page targets.
- A cursor-native list may receive a shorter page and continues through the server
  cursor. Android Auto fills a logical page from multiple server pages (tested with
  maximum 10 and maximum 1) without sending a local buffer position as a cursor. A
  response that repeats a consumed cursor is treated as no progress and discarded rather
  than duplicating rows.
- Per-type search continuations can fill an Auto page from lower-limit server pages.
- A voice lookup follows cursors to its requested bound when the page maximum is lower.
- An invalid limit refreshes capabilities once and retries only the rejected read; a
  second invalid response surfaces rather than looping or signing out.
- Administrative/Curation, WebP upload and interactive profile surfaces were not added.

## Commands and results

Targeted capabilities and pagination suites:

```text
./gradlew :core:test --tests 'org.melodee.core.paging.ServerPageLimitsTest' --console=plain
BUILD SUCCESSFUL

./gradlew :app:testDebugUnitTest --tests 'org.melodee.android.catalog.LiveMusicCatalogTest' \
  --tests 'org.melodee.android.live.auth.LiveSessionManagerTest' --console=plain
BUILD SUCCESSFUL
```

Final local gates:

```text
./gradlew :core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug \
  :app:assembleRelease --console=plain
BUILD SUCCESSFUL in 1m 20s
```

| Gate | Result |
|---|---|
| `:core:test` | **PASS** — 96 tests, 0 failures, 0 errors, 0 skipped |
| `:app:testDebugUnitTest` | **PASS** — 230 tests, 0 failures, 0 errors, 0 skipped |
| `:app:lintDebug` | **PASS** — `No issues found.` |
| `:app:assembleDebug` / `:app:assembleRelease` | **PASS** — debug and unsigned release APKs built |

Physical-device regression:

```text
ANDROID_SERIAL=R5CT7231YFN ./gradlew :app:connectedDebugAndroidTest --console=plain
BUILD SUCCESSFUL in 3m 50s
```

- **Device:** Samsung SM-S901U1, Android 16, USB.
- **Result:** 44 tests, 0 failures, 0 errors, 0 skipped.
- The first device run exposed duplicate album rows from a repeated cursor (two Media3
  smoke tests). No-progress cursor pages are now discarded, a JVM regression test was
  added, and the full suite was rerun successfully.
- Captured logcat had no `FATAL EXCEPTION`, no Melodee ANR and no `Bearer ` or fixture-token
  string.
- After the suite, `adb install -r app-debug.apk` succeeded and the app cold-launched to
  its signed-out “Sign in to Melodee” screen (`TotalTime: 758`).

## Boundaries

| Item | Status |
|---|---|
| Live 1.20.2 server with a non-default page maximum | **NOT RUN** — only deterministic MockWebServer and device-fixture tests |
| Live-account sign-in or streaming against the user's server | **NOT RUN** — no server credentials were provided |
| Android Auto DHU or physical vehicle run | **NOT RUN** |
| Server-side qualification of 1.20.2 | **NOT CLAIMED** — server evidence is upstream; this repository exercised only its consumable contract and local tests |

The 44-test device suite uses the deterministic fixture server. It is not live-server,
phone UI with a real account, head-unit or vehicle qualification.

Fixture tests are not live-server, phone, head-unit or vehicle qualification.
