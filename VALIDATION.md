# Melodee Android — Validation

**Last validated:** 2026-12-05
**Authoritative for:** checks actually executed. A feature description elsewhere is not evidence.

## 0. Evidence honesty

- **Fixture evidence is not live evidence.** Unit tests use `MockWebServer`; instrumentation
  tests use a deterministic `MockMelodeeServer`. Neither proves a real deployment, a head unit,
  a vehicle or network resilience.
- **The simulated soak is not a real-time soak.** It drives the real service/player through
  more than four hours of *programmed* audio (32-second fixtures) and measures continuity. It
  does not reproduce four hours of wall-clock network, thermal, audio-focus or vehicle
  behaviour.
- **No live deployment or account was available.** The `melodee-android` device client id is not
  registered on any known server, so no live device grant was executed.
- The pre-change baseline test task reported success from Gradle's build cache; it is recorded
  as such rather than claimed as an executed pass.

## 1. Environment

| Item | Value |
|---|---|
| Host OS | Fedora Linux 7.3.6-300.fc45.x86_64 |
| Gradle JVM | Temurin **JDK 21** (`JAVA_HOME=/usr/lib/jvm/java-21-temurin-jdk`) |
| Default shell JDK | OpenJDK 25 (not used for Gradle; the build requires 21) |
| Gradle | 9.6.1 via the checked-in wrapper |
| Android Gradle Plugin | 9.5.3 (built-in Kotlin) |
| Kotlin / KSP | 2.4.21 / 2.3.14 |
| Compile / target SDK | 36 |
| Android SDK | `/home/steven/Android/Sdk` |
| Emulator | `Pixel_9_Pro_XL` AVD, Android 17 image, headless (`-no-window -no-audio -gpu swiftshader_indirect`) |
| Instrumentation runner | `androidx.test.runner.AndroidJUnitRunner` |

## 2. Repository revisions

| Repository | Revision | Working tree |
|---|---|---|
| Android app | `cb66e26b08441a8e80688f72b3720bb5e30ea6fc` before changes | clean before changes; changes are uncommitted |
| Rust server (authority) | `ae031b014f7dd3ad8c625abca7eb87ace9a6803d` | contains unrelated in-progress dynamic-playlist work; every file the audited contract relies on is byte-identical to that commit except `api/openapi/v1/openapi.json`, which was regenerated to `1.2.0` by that uncommitted work |

## 3. Upstream contract baseline

| Item | Value |
|---|---|
| Artifact | `melodee/api/openapi/v1/openapi.json` at commit `ae031b0` |
| OpenAPI version | 3.1.0 |
| Contract `info.version` | 1.1.0 |
| Paths / operations / schemas | 179 / 204 / 251 |
| SHA-256 | `a4a46e0c855aa854ffffd60f41ea087935d0608f35e9634eca42dc7124e9b96f` |
| Bytes | 521,599 |
| Vendored copy | `docs/api/openapi-v1.json` (verified byte-identical; see `docs/api/README.md`) |
| Upstream status | `not-published`, `not-qualified` |
| Recorded divergence | Uncommitted working-tree candidate `1.2.0`, sha256 `91baf404…`, 197 paths; delta is 24 added operations / 26 added schemas / `MqlField` changed, 0 removals. Not used by this client. |

## 4. Baseline before changes

Commands run at `cb66e26` with a clean working tree:

| Command | Result | Note |
|---|---|---|
| `./gradlew :core:test :app:testDebugUnitTest` | `BUILD SUCCESSFUL in 17s` | All tasks `FROM-CACHE`; tests were **not re-executed**. Recorded as a build result only. |
| `./gradlew :app:assembleDebug :app:lintDebug` | `BUILD SUCCESSFUL in 50s` | Lint report written; no errors. |
| `git status --short` | clean | No pre-existing user changes were present. |

No pre-existing validation **failures** were observed, but the cached test result is not
equivalent to a pass and was re-established after the migration.

## 5. Current validation commands and outcomes

Run from the repository root with `JAVA_HOME` pointing at JDK 21.

| # | Command | Outcome |
|---|---|---|
| 1 | `./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --rerun-tasks` | **PASS** — `BUILD SUCCESSFUL in 1m 42s`, 64 tasks executed (no cache); 53 core + 67 app unit tests, 0 failures; debug APK produced; lint 34 warnings, **0 errors**, `lintDebug` green |
| 2 | `./gradlew :app:connectedDebugAndroidTest` | **PASS** — `BUILD SUCCESSFUL in 1m 30s`, 20 instrumentation tests on `Pixel_9_Pro_XL` (Android 17), 0 failures |
| 3 | `python3 scripts/melodee_prod_smoke.py` without a server | **NOT RUN** — requires an authorised deployment (`MELODEE_BASE_URL`); no live access existed |
| 4 | DHU / physical vehicle | **NOT RUN** — no head unit or vehicle environment |
| 5 | Four-hour live playback soak | **NOT RUN** — requires an authorised deployment and real-time wall clock |

The counts below were regenerated from the JUnit XML of the final run, not transcribed from
console output.

## 6. Test inventory and results

### Totals (final run)

| Suite | Tests | Failures | Errors | Skipped |
|---|---|---|---|---|
| `:core:test` | 53 | 0 | 0 | 0 |
| `:app:testDebugUnitTest` | 67 | 0 | 0 | 0 |
| `:app:connectedDebugAndroidTest` | 20 | 0 | 0 | 0 |
| **Total** | **140** | **0** | **0** | **0** |

Lint: **0 errors**, 34 warnings — 24 are pinned-version notices (`GradleDependency`,
`NewerVersionAvailable`, `AndroidGradlePluginVersion`) that ADR-0010 requires an upgrade
decision for, 7 `VectorRaster`, 1 `OldTargetApi` (targetSdk 36), 1 `MonochromeLauncherIcon`.

### Pure Kotlin (`:core:test`)

| Area | Cases |
|---|---|
| `SessionCoordinatorTest` | device credential used without renewal; expiry → CREDENTIAL_EXPIRED; rejected device credential is not renewed; late 401 reuses the installed newer credential; session rotates inside the margin; concurrent callers share one rotation; unknown outcome persisted and never replayed; restored `IN_FLIGHT` treated as unknown; definitive rejection signs out; retryable keeps a valid credential with backoff; stale returned deadline is unknown; storage-read failure; establish/logout replace the record; scopes and expiry exposed |
| `DeviceAuthorizationPollerTest` | server interval respected; `slow_down` +5 s; denial and expiry; grant deadline; cancellation; transient-failure backoff/give-up; unusable approval rejected |
| `CursorPagerTest` | cursor/nextCursor; `null` cursor is end-of-list; repeated cursor stops; superseded generation; retryable failure; duplicate-preserving append |
| `PlayReportingTest` | threshold and fraction; completion classification; paused time not counted; seek not counted; below-threshold emits nothing; one idempotent event above threshold; distinct event identities |
| `StreamRequestPolicyTest` | per-connection bearer and no browser headers; `If-Range` only with a known validator; changed validator detected; absent validator not treated as change |
| `PrefetchPlannerTest` | album targeting, bounded forward window, retained-but-not-refetched history, byte ceiling |

### Android unit tests (`:app:testDebugUnitTest`)

| Area | Cases |
|---|---|
| `MelodeeApiTest` | public capability discovery; device code body; device token OAuth-code classification; releases cursor query with no `page=`; release membership order; GET search with `q/type/limit/cursor`; track detail asset; favorite PUT/DELETE; rating PUT body / DELETE clear; plays body; 401 vs 403 types; both error envelopes; no browser-shaped headers; stream URL with optional asset; artwork owner URL; native refresh contract; automation revocation endpoint; origin policy |
| `LiveSessionManagerTest` | device sign-in end to end (scopes, expiry, account); unregistered client message; denial; failed principal lookup; 403 does not rotate/log out; rejected device credential re-authenticates; rotating session recovers one 401 and replays once; logout revokes; last server remembered |
| `HttpTokenRefresherTest` | successful rotation deadlines; 401 rejection; 429 retryable; 5xx unknown; foreign-account rejection; device credential refused pre-network; pre-send failure retryable |
| `PlayReporterTest` | durable before dispatch; transient failure retains for idempotent replay; 403 stops without dropping; survives a process-death restart; event id reused |
| `StreamIdentityTest` | media URI round-trip with no secret; missing asset unplayable; identity changes with account/asset/digest/representation; digest validator; reserved-character ids |
| `ArtworkAuthInterceptorTest` | same-origin artwork gets the credential; foreign host does not; non-artwork untouched; anonymous when no credential |
| `PrefetchExecutorTest` | playback order, byte budget, bounded window, cancelled plan, oversized current track |
| `RequestBudgetTest` | bounded home feed; one request per cursor page; one request for a whole album membership list; search + per-type continuations; one request for the published play policy; no JSON request to start playback |
| `ArtworkHttpCacheContractTest` | `max-age` reuse with no network request; `no-store` never cached; stale entry revalidated with `If-None-Match`/304 and bytes reused; changed validator returns the new bytes |
| `ContractGuardTest` | no legacy endpoint in runtime source or smoke scripts; migrated route graph present; no credential decoding; fixtures/scripts clean |

### Instrumentation (`:app:connectedDebugAndroidTest`)

| Area | Cases |
|---|---|
| `KeystoreSessionStoreTest` | encrypted round trip and atomic replacement; device scopes/expiry preserved; session deadlines preserved; `IN_FLIGHT` marker survives; clear deletes ciphertext; corrupt record fails closed; old record format fails closed |
| `PlaybackDatabaseMigrationTest` | v1→v3 keeps the queue and adds the play outbox, drops the metadata mirror; v2→v3 drops the mirror |
| `LiveMusicCatalogTest` | device sign-in then cursor catalog and media identity; playlist duplicate entries preserved; favorites and grouped search; favorite PUT/DELETE; queue snapshot round trip without transport URLs; credential scoped and non-renewable |
| `LivePlaybackSmokeTest` | real service + `MediaBrowser`: live audio reaches active playback, queue and metadata |
| `MediaLibrarySmokeTest` | browse root/albums/album children through the media library service and play an album queue, then advance to the next track |
| `LiveLibraryUiTest` | connected library renders on the phone; logout returns to the sign-in gate with the server prefilled |
| `ArtworkLoaderConfigurationTest` | the app installs its own process-wide loader with a bounded memory cache, a bounded disk cache and an artwork-specific directory separate from the audio cache |
| `SimulatedPlaybackSoakTest` | 460 track transitions (>4 h of programmed audio) with constant queue size, no player error, authenticated stream connections, and the session still browsing afterwards |

## 7. Simulated endurance evidence

`SimulatedPlaybackSoakTest` reports:

| Metric | Value |
|---|---|
| Result | `PASS` in 29.0 s |
| Track transitions | 460 |
| Programmed audio traversed | 460 × 32 s ≈ **4.09 hours** |
| Queue entries before / after | 40 / 40 (2 canonical Tracks repeated; nothing recreated) |
| Player errors observed | 0 |
| Credential re-resolutions | every media connection resolves the current credential; authenticated stream requests were asserted |
| Session after soak | same account still browses the catalog |
| Phone UI | the soak binds `MediaBrowser` to `PlaybackService` with **no Activity launched**, so service startup and playback do not depend on the phone UI |

**Limits:** this is a compressed simulation using 32-second fixture audio over loopback. It does
not exercise real network transitions, hours of thermal load, audio-focus changes, lock-screen
behaviour or a vehicle. Because the Android credential is a 30-day non-renewable device
credential, a live soak cannot cross a rotation deadline; the rotating-session path is covered
by deterministic unit tests instead.

**Not performed:** live four-hour soak, DHU session, physical phone-in-car session, locked-screen
rotation, calls/navigation prompts.

## 8. Performance and request-budget evidence

Measured with `RequestBudgetTest` (fixture response sizes; not live bytes):

Measured from `RequestBudgetTest` `[request-budget]` output and
`ArtworkHttpCacheContractTest` (fixture bytes, not live bytes):

| Flow | Requests | Fixture response bytes |
|---|---|---|
| Home first paint (releases 8 + playlists 8 + recent 8) | 3 | 1,649 |
| Two cursor pages of 25 releases | 2 | 9,942 |
| Album detail with 3 memberships | 1 | 541 |
| Search all + 2 type continuations | 3 | 591 |
| Published play policy (`GET /api/v1/capabilities`) | 1 | 278 |
| Starting playback (stream URL and identity) | 0 | 0 |
| Artwork: first load / repeat load / disk hit | 1 / 0 / 0 | — |
| Artwork: `no-store` | 1 per load | — |
| Artwork: stale unchanged | 2 (second is a 304 with no body) | — |

Legacy contrast (from the audited old client, for context only): opening an album required
`GET /albums/{id}` + `GET /albums/{id}/songs` pages, and playing a track required
`GET /songs/{id}` to mint a signed URL before the first byte. The migrated graph uses one
request for the whole ordered album and zero JSON requests before bytes.

No live transfer measurement exists (no authorised server).

## 9. Repository checks

| Check | Result |
|---|---|
| `docs/api/openapi-v1.json` byte-identical to upstream commit | **PASS** (`sha256 a4a46e0…`, 521,599 bytes) |
| No legacy endpoint in runtime source or smoke script | **PASS** (`ContractGuardTest`) |
| No credential/token/signed URL in runtime source, fixtures or docs | **PASS** (manual review; live device id and account are placeholders) |
| `scripts/melodee_prod_smoke.py` syntax | **PASS** (`python3 -m py_compile`) |
| Debug APK produced | **PASS** (`app/build/outputs/apk/debug/app-debug.apk`) |

## 10. Remaining validation and blockers

### Server-side blockers (narrow)

1. **`melodee-android` is not a registered device client by default.** Until
   `MELODEE_DEVICE_CLIENT_IDS` includes it, sign-in returns `invalid_client`. The app reports
   this precisely. Proposed fix: add `melodee-android` to `DEFAULT_DEVICE_CLIENT_IDS` and the
   server documentation.
2. **No Android-usable renewable session issuance.** Session credentials are minted only by
   browser cookie flows, invitation acceptance, magic-link confirmation, passkey sign-in,
   Google sign-in, recovery and bootstrap. A native Android session would need either a
   bootstrap/hand-off deep-link flow or a Google/passkey client registration for the app.
   Consequence: the Android credential is non-renewable for 30 days by design.
3. **No rotation-recovery/idempotency contract.** A lost refresh response remains an explicit
   unknown outcome that requires reauthentication. This does not affect the device credential
   (it never rotates) but limits the session path.

### Remaining qualification work

- Authorised live deployment and account; live device grant; live range/validator/429/5xx faults.
- Android Auto Desktop Head Unit session and a physical vehicle run.
- A real four-hour soak with network transitions, locked screen, calls/navigation prompts and
  thermal variation.
- Codec matrix (FLAC/AAC/MP3/Ogg), large lossless files, disk-full and low-storage behaviour.
- Release signing, publication and dependency-update cadence.
- Accessibility and performance audits against the final visual design.

### Product reductions requiring acknowledgement

Album and artist favorites/ratings were removed because the current server publishes only
Track-level listener state. No request, fake success or silent no-op was retained. This reduces
previously delivered UI scope and is recorded in [ADR-0014](docs/adr/0014-native-api-v1-device-authorization.md)
and [MIGRATION-MATRIX.md §6](docs/api/MIGRATION-MATRIX.md).

## 11. How to reproduce

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-temurin-jdk
export ANDROID_SDK_ROOT=$HOME/Android/Sdk

# 1. Fast, deterministic
./gradlew :core:test :app:testDebugUnitTest --rerun-tasks

# 2. Build and static analysis
./gradlew :app:assembleDebug :app:lintDebug

# 3. Instrumentation (needs a booted emulator/device)
adb wait-for-device
./gradlew :app:connectedDebugAndroidTest

# 4. Live smoke (needs an authorised deployment)
MELODEE_BASE_URL=https://music.example.com python3 scripts/melodee_prod_smoke.py
MELODEE_BASE_URL=https://music.example.com MELODEE_DEVICE_TOKEN='…' \
  python3 scripts/melodee_prod_smoke.py --authenticated
```

Reports: `core/build/reports/tests/test/`, `app/build/reports/tests/testDebugUnitTest/`,
`app/build/reports/androidTests/connected/debug/`, `app/build/reports/lint-results-debug.html`.
