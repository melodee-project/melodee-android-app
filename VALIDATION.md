# Melodee Android — Validation

**Last validated:** 2026-12-13 (listener/UX review on a physical phone against a live 1.8.0 account, phone voice direct-intent checks, and a coordinated local 1.9.0 server; the full migration run is 2026-12-06)
**Authoritative for:** checks actually executed. A feature description elsewhere is not evidence.

## 0. Evidence honesty

- **Fixture evidence is not live evidence.** Unit tests use `MockWebServer`; instrumentation
  tests use a deterministic `MockMelodeeServer`. Neither proves a real deployment, a head unit,
  a vehicle or network resilience.
- **The simulated soak is not a real-time soak.** It drives the real service/player through
  more than four hours of *programmed* audio (32-second fixtures) and measures continuity. It
  does not reproduce four hours of wall-clock network, thermal, audio-focus or vehicle
  behaviour.
- **A live 1.8.0 account was used for the 2026-12-13 listener/UX review** on a physical
  phone. The additive 1.9.0 server features (self avatar, community-rated shuffle,
  release/artist dislike filters) are implemented and tested locally but are **not**
  deployed to that live server, so they are not live-qualified.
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
| Android app (current) | `f64be29` (compact Now Playing) plus the working-tree phone voice change | modified |
| Rust server (current) | clean worktree `melodee-api-1.9`, branch `feat/android-context-and-mix-clean` at `d64a6fb` (base `263c110`) | clean; local additive 1.9.0 contract |
| Android app (pre-review baseline) | `cb66e26b08441a8e80688f72b3720bb5e30ea6fc` | historical |
| Rust server (pre-review baseline) | `9495ab1a218eccb4416b7417503bf3099a3b9edd` | historical 1.3.0 contract |

## 3. Upstream contract baseline (historical 1.3.0 audit)

> The current vendored contract is the additive **1.9.0** artifact
> (236 paths / 289 operations / 363 schemas, sha256 `59eb0a56…b4ba45`); this section records
> the 1.3.0 audit baseline. Current provenance is in
> [docs/api/README.md](docs/api/README.md) and current verification in §27.

| Item | Value |
|---|---|
| Artifact | `melodee/api/openapi/v1/openapi.json` at commit `9495ab1` |
| OpenAPI version | 3.1.0 |
| Contract `info.version` | 1.3.0 |
| Paths / operations / schemas | 212 / 257 / 304 |
| SHA-256 | `b88136758de534d5d3d4de785922d3d7bc7f7cf65e1014e3c505b8fa396c0f5e` |
| Bytes | 672,767 |
| Vendored copy | `docs/api/openapi-v1.json` (verified byte-identical; see `docs/api/README.md`) |
| Upstream status | `not-published`, `not-qualified` |
| Recorded prior baseline | `1.2.0` at `2ab4d6d`, sha256 `2ea3992…`, 205 paths; superseded at wire level by 1.3.0 (7 new paths, 15 new operations, 17 new schemas, 0 removals). |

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
| 1 | `./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --rerun-tasks` | **PASS** — `BUILD SUCCESSFUL in 2m 25s`, 64 tasks executed (no cache); 53 core + 156 app unit tests, 0 failures; debug APK produced; lint 22 warnings + 1 hint, **0 errors**, `lintDebug` green |
| 2 | `adb -s emulator-5554 shell am instrument -w -r org.melodee.android.test/androidx.test.runner.AndroidJUnitRunner` after installing the debug and androidTest APKs | **PASS** — `OK (28 tests)` in 143.6 s on `Pixel_9_Pro_XL` (Android 17), 0 failures; the all-device `connectedDebugAndroidTest` task was deliberately not used so the phone's live session was not wiped |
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
| `:app:testDebugUnitTest` | 156 | 0 | 0 | 0 |
| Instrumentation (manual `am instrument`, `emulator-5554`) | 28 | 0 | 0 | 0 |
| **Total** | **237** | **0** | **0** | **0** |

Lint: **0 errors**, 22 warnings (14 pinned-version notices — `GradleDependency`,
`NewerVersionAvailable`, `AndroidGradlePluginVersion` — that ADR-0010 requires an upgrade
decision for, 7 `VectorRaster`, 1 `OldTargetApi`) and 1 `AutoboxingStateCreation` hint.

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

### Instrumentation (`am instrument`, `emulator-5554`)

| Area | Cases |
|---|---|
| `KeystoreSessionStoreTest` | encrypted round trip and atomic replacement; device scopes/expiry preserved; session deadlines preserved; `IN_FLIGHT` marker survives; clear deletes ciphertext; corrupt record fails closed; old record format fails closed |
| `PlaybackDatabaseMigrationTest` | v1→v3 keeps the queue and adds the play outbox, drops the metadata mirror; v2→v3 drops the mirror |
| `LiveMusicCatalogTest` | device sign-in then cursor catalog and media identity; playlist duplicate entries preserved; favorites and grouped search; favorite PUT/DELETE; queue snapshot round trip without transport URLs; credential scoped and non-renewable |
| `LivePlaybackSmokeTest` | real service + `MediaBrowser`: live audio reaches active playback, queue and metadata |
| `MediaLibrarySmokeTest` | browse root/albums/album children through the media library service and play an album queue, then advance to the next track |
| `LiveLibraryUiTest` | connected library renders on the phone; logout returns to the sign-in gate with the server prefilled; Now Playing fits the phone with the rating on the favorite/dislike/pin line (asserted from node bounds) |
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
| `docs/api/openapi-v1.json` byte-identical to upstream commit | **PASS** (`sha256 b881367…`, 672,767 bytes) |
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

- Authorised **production** deployment and account; the dev-stack live grant was executed on 2026-12-05, but production range/validator/429/5xx faults remain.
- Android Auto DHU projected successfully on a Pixel 9 Pro XL (2026-12-05); a physical-vehicle run remains outstanding.
- A real four-hour soak with network transitions, locked screen, calls/navigation prompts and
  thermal variation.
- Codec matrix (FLAC/AAC/MP3/Ogg), large lossless files, disk-full and low-storage behaviour.
- Dependency-update cadence and Play Store publication/rollout. A signed **sideload** APK is
  published from tags (v0.1.0), but store signing, listing and staged rollout are not done.
  See §17.
- Accessibility and performance audits against the final visual design.

### Product reductions requiring acknowledgement

Album and artist favorites/ratings were restored on 2026-12-06 against the committed
`1.3.0` entity-listener/detail API (ADR-0039/0041/0042 upstream). They are first-class account facts, not
Track aggregates. Entity dislikes remain unavailable; Track dislike is unchanged. See
[VALIDATION.md §16](VALIDATION.md) and [MIGRATION-MATRIX.md §2](docs/api/MIGRATION-MATRIX.md).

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

# 5. Signed sideload release (requires the repository signing secrets; see docs/RELEASING.md)
MELODEE_KEYSTORE_FILE=/path/to/melodee-release.jks \
MELODEE_KEYSTORE_PASSWORD="$MELODEE_KEYSTORE_PASSWORD" \
MELODEE_KEY_ALIAS=melodee \
MELODEE_KEY_PASSWORD="$MELODEE_KEYSTORE_PASSWORD" \
  ./gradlew :app:assembleRelease -Pmelodee.versionName=0.1.0 -Pmelodee.versionCode=100

# Or publish through the workflow:
git tag v0.1.1 && git push origin v0.1.1

Reports: `core/build/reports/tests/test/`, `app/build/reports/tests/testDebugUnitTest/`,
`app/build/reports/androidTests/connected/debug/`, `app/build/reports/lint-results-debug.html`.

## 12. Live physical-device run — 2026-12-05

This section records a **live** run against the local development deployment. It is not a
production or vehicle qualification. Fixture instrumentation remains separate evidence.

### 12.1 Environment

| Item | Value |
|---|---|
| Device | Samsung **SM-S901U1** (`R5CT7231YFN`), USB |
| OS | Android **16** (API 36), build as shipped on the test phone |
| Server | `melodee-dev` stack at `https://melodee.localhost:8443`; API reports `1.3.0`; contract matches the vendored 1.3.0 |
| Network path | `adb reverse tcp:8443 tcp:8443`; phone resolves `melodee.localhost` to loopback |
| Build | debug APK from this working tree, including a **temporary debug-only** overlay that trusted the dev CA for `melodee.localhost` and permitted loopback cleartext for MockWebServer tests. The overlay was removed from source after the run; a copy remains under the ignored `app/build/test-env/debug-overlay/`. Release behavior is unchanged. |
| Client registration | API container recreated with `MELODEE_DEVICE_CLIENT_IDS=melodee-cli,meloamp,melodee-android`. The checked-in `compose.dev.yaml` still sets only `MELODEE_DEVICE_CLIENT_ID: melodee-cli`; a normal `./scripts/dev up` drops the Android registration again. |
| Account | `steven` (account 1), already present on the dev stack |

A verified email contact and a four-entry static playlist (`Road Test Mix`, including one
duplicated track) were created through the real API solely to cover sign-in and playlist
rendering. Both were retired after the run; the test playlist and contact remain soft-retired
rows with `retired_at` set.

### 12.2 Live flows exercised

| Area | Observation |
|---|---|
| Device sign-in | Real device code -> host approval with an interactive session -> `melodee-android` token with `catalog.read`, `catalog.favorite.write`, `listener.read`, `listener.write`, `playback.report` |
| Session persistence | App signed in before a phone reboot; after reboot the account, queue snapshot and current item restored without re-authentication |
| Home | Featured release, artwork, `Your playlists`, `Recently played`; list and artwork requests completed |
| Library | Albums, Artists, Playlists, Songs, Liked songs; Songs and Albums cursor paging with `Show more` appended the next page |
| Artist | Artist image and metadata (`1 albums · 4 songs`), release list |
| Release | Full artwork, title/artist, **4 songs**, ordered membership, play album |
| Search | Debounced one-request search for `Waxing`, grouped Songs/Albums/Artists results, no-match state |
| Playlist | List tile and detail loaded after retry (`Road Test Mix`, description, 4 songs); duplicate occurrence preserved in the queue at positions 1 and 3 |
| Favorites/rating | Heart toggled and persisted (`track_favorite`); 4-star rating persisted (`track_rating`) |
| Now Playing | Artwork, progress, seek bar, favorite, 1–5 star rating, queue, shuffle/repeat controls |
| Queue | Reorder, remove, clear, duplicate preservation; queue restored after reboot |
| Mini-player | Persistent across tabs; starts/pauses; opens Now Playing |
| Background/system | Playback continued with the launcher foreground; media keys paused/resumed; lock-screen and notification media controls rendered |
| Settings | Account, device access, restore/pause preferences, Android Auto explanation, About/version |
| Playback | Authenticated range stream, first track and subsequent queue transitions; no ExoPlayer source error after the fix below |
| Scrobbling | See 12.3 |

### 12.3 Scrobbling evidence

The server's `listening_event` rows for the run:

| Event | Track | Played | Completion | Qualification | Occurred | Received |
|---|---|---|---|---|---|---|
| 11 | 1 | 395,287 ms | `completed` | `qualified` | 23:03:32 | 23:10:09 |
| 12 | 3 | 411,507 ms | `completed` | `qualified` | 23:10:09 | 23:17:01 |
| 13 | 5 | 418,898 ms | `completed` | `qualified` | 23:17:01 | 23:31:10 |

Event 13 was qualified locally while the app was later killed for the Auto investigation and
was delivered only after the next launch/reboot. That is direct evidence that the durable
outbox survives process death and flushes idempotently; it is not a duplicate play.

### 12.4 Measured performance (local dev server)

| Flow | Observation |
|---|---|
| Cold start | `am start -W`: `LaunchState: COLD`, `TotalTime: 548 ms`, `WaitTime: 550 ms` |
| Home/catalog requests | `/releases` 2–7 ms, `/playlists` 2–5 ms, `/history/recent` 2 ms, `/capabilities` 7 ms |
| Startup request count | 10 lightweight API requests on this COLD start, because the Library tabs are eagerly preloaded as well as Home. No request exceeded 7 ms, but eager tab loading is a measurable optimization opportunity on a slower network. |
| Release detail | One `/releases/{id}` request, 7 ms; cached reopen made **0** requests and still showed 4 songs |
| Search | Six characters typed at 120 ms intervals produced **one** `/search` request, 6 ms |
| Songs paging | One `/tracks` request, 3 ms; `Show more` appended the next page |
| Playback start | Media session reached `PLAYING` 291 ms after a cached-track tap; uncached requests use the fixed authenticated stream path |
| Artwork | Artist/release/track owner routes returned 200 in 0–2 ms; repeat release open made no artwork request (Coil cache) |

These are loopback/dev-stack latencies. They do not represent cellular, congested Wi-Fi or a
production deployment.

### 12.5 Live defects found and fixed

1. **Every membership-derived playback started with `asset=preferred`.** The server correctly
   rejected the invented asset id with HTTP 400 and ExoPlayer reported `Source error`. Fix:
   a blank asset id now means "current preferred asset"; the media URI omits `asset=` and the
   stream URL passes `null`. `StreamIdentityTest` and `LiveMusicCatalogTest` were updated.
   Live playback then streamed and advanced through the queue.
2. **Album detail showed `0 songs` when opened from a browse-cached release summary.** The
   summary legitimately had no membership count; the detail screen used that stale value even
   though the four tracks were present. Fix: `PlayerViewModel.openAlbum` adopts the fetched
   membership count/order. Live detail now shows `4 songs`.
3. **The temporary debug CA overlay initially blocked the instrumentation MockWebServer.**
   The temporary debug network-security config denied loopback cleartext, so ten
   device-sign-in tests failed with "Could not reach the Melodee server". Fix: the debug-only
   overlay permitted loopback cleartext; the 20-test suite passed on the phone. This was test
   scaffolding, not a product regression; the overlay was removed after the run.

### 12.6 Android Auto attempt and blocker

> **Superseded for DHU:** this was the **Samsung** device. A Pixel 9 Pro XL with a real
> Android Auto 18.1 install projected successfully on the same day; see §13. The Samsung
> result was a device/package limitation, not a universal DHU failure.

- The phone shipped only `AndroidAutoStub` and had no Google account. Play Store setup is
  **not** required for DHU as such; the missing piece is a functional Auto/DHU pairing.
- A Google-signed Auto package was installed for the test (signer `a60b`, matching the stub's
  rotation certificate): Auto 18.2.664604 and then 12.9.643814.
- Auto developer mode was enabled and the head unit server listened on port 5277; DHU 2.0
  (Google SDK package, build 2022-03-30) connected over `adb forward`.
- Auto 18.2 closed the projection transport; Auto 12.9 returned the explicit error
  `PROTOCOL_AUTH_FAILED_BY_CAR_CERT_EXPIRED` / **error 14** ("Your car's software didn't pass
  Android Auto security checks"). The DHU binary's 2022 car certificate has expired, and the
  phone clock cannot be set both within that certificate and the dev server's certificate
  window (dev cert `notBefore` 2026-12-02; the DHU certificate is already expired at
  2026-12-02/03).
- The phone was restored to the original Auto stub and automatic date/time. Reinstalling the
  app and re-approving the device restored the live session.
- Therefore **no DHU or vehicle qualification was completed**. `MediaLibrarySmokeTest`,
  `LivePlaybackSmokeTest` and `LiveMusicCatalogTest` passed on the same physical phone,
  exercising the media-library hierarchy, queue and service that Android Auto consumes, but
  they are not a rendered car-host run.

### 12.7 Gates executed on 2026-12-05

| Command | Result |
|---|---|
| `:core:test` | **PASS** — 53 tests, 0 failures |
| `:app:testDebugUnitTest` | **PASS** — 67 tests, 0 failures |
| `:app:assembleDebug` | **PASS** — debug APK produced |
| `:app:lintDebug` | **PASS** — 0 errors, 34 warnings on the clean tree (33 with the temporary debug overlay) |
| `ANDROID_SERIAL=R5CT7231YFN ./gradlew :app:connectedDebugAndroidTest` | **PASS** — 20 tests on SM-S901U1/API 36, 0 failures |

Instrumentation uninstalls the app at the end of the run; the debug APK was reinstalled and
the live device grant repeated afterwards to leave the phone usable.

### 12.8 Limits of this run

- Dev deployment and loopback latency, not an authorised production server.
- No production/Cell/Wi-Fi loss, 401/403 burst, range/validator fault or large-FLAC run.
- This Samsung attempt did not produce a DHU session; the Pixel DHU run in §13 did.
  A physical vehicle remains unqualified.
- No real-time four-hour soak (the only long-run evidence is the deterministic simulated soak).
- The temporary debug CA/loopback overlay used for this live run was local test scaffolding,
  is not release configuration, and was removed from the source tree after the run. A
  separate, permanent **debug-only** cleartext exception for loopback fixture servers now
  exists under `app/src/debug/`; the release manifest remains `usesCleartextTraffic=false`
  with no network-security override (verified in §18.2).


## 13. Android Auto DHU on Pixel 9 Pro XL — 2026-12-05

### 13.1 Environment

| Item | Value |
|---|---|
| Device | Google **Pixel 9 Pro XL** (`45301FDAS000M0`), Android **17** (API 37) |
| Auto | **Android Auto 18.1.664444-release**, real installation, Google account signed in |
| Server | same local `melodee-dev` stack at `https://melodee.localhost:8443` |
| App | debug build with the temporary local-CA overlay; the overlay was removed from source after the run |
| DHU | Google Desktop Head Unit 2.0, build 2022-03-30, `config/default_720p.ini`, `-a 5277`, 1280×720 |
| Transport | Auto **Start head unit server** + `adb -s 45301FDAS000M0 forward tcp:5277 tcp:5277` |
| Runtime | DHU needs `libc++.so.1`/`libc++abi.so.1`; Fedora 45 libcxx RPMs were extracted to an ignored local directory |

### 13.2 Results

| Area | Observation |
|---|---|
| Projection | DHU left **Waiting for phone** behind and rendered the Auto home/map with the Melodee media card |
| Launcher | Auto app launcher lists **Melodee** and opens the media app |
| Roots | `Home`, `Library`, `Playlists`, `Favorites` tabs |
| Library | Albums, Artists, Songs, Favorites categories |
| Albums | Release grid loaded; Rez Bina opened to its four tracks in order |
| Album playback | Selecting a track started it and produced a **four-track queue** at the correct index |
| Queue | Auto queue screen showed all four tracks and the current-item indicator |
| Transport | Pause, resume and **Next** worked from the Auto surface; current metadata advanced correctly |
| Favorites | Three saved tracks rendered in the Favorites tab |
| Playlists | Honest `No items` empty state (the temporary test playlist had been retired) |
| Search | Auto keyboard search for `re` returned `Real T.V.`, `Reason To Live`, `Red Line Train`; playing a result streamed and updated the session |
| Session sharing | Auto playback, queue and metadata matched the phone's authoritative MediaSession |
| Artwork | Now-playing artwork rendered; **browse-grid artwork did not** because the Auto process does not trust the local dev CA (`CertPathValidatorException`/Glide failures) |

### 13.3 Defect found and fixed during the Auto run

**Symptom:** selecting one album row in Auto could replace the queue with a single track instead
of the release. This was reproducible after the app process/session had just restarted, and the
phone queue then showed `1 tracks`.

**Cause:** `onSetMediaItems` expanded a selected track by calling `expandSelection(trackId)`,
which fetches track detail and its membership album. That request can race session restoration
or fail transiently; the `runCatching` fallback then silently resolved only the one item.

**Fix:** the selected Auto row already carries its album id in MediaItem extras. A new
`MusicCatalog.expandSelectionFor(item)` uses that id directly and expands the album without a
track-detail request. `PlaybackService.onSetMediaItems` now calls it. A regression assertion was
added to `LiveMusicCatalogTest`.

**Verified live:** selecting `One To See` from the Auto album list produced `4 tracks` in the
phone queue, current index 2; selecting `Waxing Crescent` then **Next** advanced to
`Ride The Spiral`.

### 13.4 Gates on the Pixel

| Command | Result |
|---|---|
| `:core:test` | **PASS** — 53 tests, 0 failures |
| `:app:testDebugUnitTest` | **PASS** — 67 tests, 0 failures |
| `:app:assembleDebug` | **PASS** |
| `:app:lintDebug` | **PASS** — 0 errors, 34 warnings on the clean tree |
| `ANDROID_SERIAL=45301FDAS000M0 ./gradlew :app:connectedDebugAndroidTest` | **PASS** — 20 tests on Pixel 9 Pro XL/API 37, 0 failures |

Instrumentation uninstalls the app afterward; the debug APK was reinstalled and the live device
grant repeated. The temporary `pixel-e2e@melodee.localhost` contact was retired.

### 13.5 Limits

- This is a **DHU emulator**, not a physical vehicle or factory head unit.
- Auto browse-grid artwork is blocked by the private dev CA in this local setup; a server with
  a publicly trusted certificate should not have that limitation.
- Playback from Auto was exercised for browse/select/pause/resume/next and queue, but a
  full-length Auto-only qualify-and-scrobble run was not repeated; the phone scrobble evidence
  in §12.3 uses the same service-owned player and queue.
- No night/day, vehicle motion, call/navigation focus, wireless Auto or multi-hour Auto soak.

## 14. Track ratings and favorites — Pixel, 2026-12-05

> **Superseded for entity state by §16 (2026-12-06).** This section records the
> Track-only contract that existed on 2026-12-05. Artist and Release favorites and
> ratings were added by server commit `2ab4d6d`, then embedded in detail by `9495ab1`
> (OpenAPI 1.3.0).

### 14.1 Scope at the time of this run

The native API exposed listener state for **tracks only**:

- `PUT/DELETE /api/v1/tracks/{track_id}/favorite`
- `PUT/DELETE /api/v1/tracks/{track_id}/rating`
- `GET /api/v1/tracks/{track_id}/listener-state`

This was true for the 1.1.0 contract in force on 2026-12-05; it is no longer the current
contract. See §16 for the Artist/Release implementation.

The user-facing controls are on **Now Playing**: a heart toggles the current Track and five
stars set 1–5; tapping the active star or **Clear** removes the rating. Album/artist detail
screens intentionally have no such controls.

### 14.2 Live results

| Action | UI | Server state |
|---|---|---|
| Open a Track with an existing 4-star rating after process death | Four stars filled, `Clear 4-star rating`, Clear visible | `track_rating` row for account 1/track 1 = 4 |
| Remove heart | Label changes to `Add to favorites` | Account 1 `track_favorite` row deleted |
| Add heart back (immediately after removal) | Label changes to `Remove from favorites` | Account 1 row recreated |
| Tap the active 4-star | All stars clear, Clear disappears | `track_rating` row deleted |
| Set 4 stars again | Four stars filled | `track_rating` row = 4 |
| Force-stop and relaunch, reopen the Track | Four stars restored from `GET listener-state` | Row remains 4 |

This verifies add, remove, re-add, rating set, rating clear and persistence across process
restart. The earlier in-session-only rating display gap was closed by loading
`listener-state` once per current Track.

### 14.3 Defect found and fixed

After removing a heart, an immediate re-add sent another DELETE: the queue/player MediaItem
metadata still carried the old `favorite=true`, and the toggle derived its target from that
snapshot. Fix: [PlayerViewModel.kt](app/src/main/java/org/melodee/android/playback/PlayerViewModel.kt#L389)
keeps explicit favorite overrides, applies them to current/queue rendering, and loads
`GET /tracks/{id}/listener-state` once per track via
[MusicCatalog.listenerState](app/src/main/java/org/melodee/android/catalog/MusicCatalog.kt#L78)
and [LiveMusicCatalog.kt](app/src/main/java/org/melodee/android/catalog/LiveMusicCatalog.kt#L578).
The catalog instrumentation assertion covers the listener-state mapping.

### 14.4 Gates

- `LiveMusicCatalogTest` on the Pixel: **6/6 pass**
- `:core:test`: **53/53 pass**
- `:app:testDebugUnitTest`: **67/67 pass**
- `:app:lintDebug`: **0 errors, 34 warnings**
- clean `:app:assembleDebug`: **PASS**

Remaining limit: there is no server contract for artist or release listener state; adding
those controls without a matching endpoint would be fake. Only Track ratings/favorites can
be honestly implemented against this API.

## 15. CI workflow — Android SDK setup repair (2026-12-06)

### 15.1 Defect

[Run 47576765643](https://github.com/melodee-project/melodee-android-app/actions/runs/47576765643)
(commit `0cc993b`) failed after 13 s inside `Run android-actions/setup-android@v3`, before a
single Gradle task:

```
[command]/usr/local/lib/android/sdk/cmdline-tools/16.0/bin/sdkmanager tools
Warning: Failed to find package 'tools'
Error: The process '.../sdkmanager' failed with exit code 1
```

This was not a regression from the v1 API migration: **all 10** runs recorded for this
workflow failed at that same step, so no CI execution had ever compiled, tested or linted the
app, and the artifact step never had files to upload.

### 15.2 Root cause

`setup-android@v3` defaults to `packages: tools platform-tools`. Google withdrew the legacy
`tools` SDK package from the repository index, so `sdkmanager tools` now exits 1. Upstream
changed that default in `setup-android` v4.0.2; v3 receives no further fixes and also runs on
the deprecated Node 20 runtime.

### 15.3 Fix

[.github/workflows/android.yml](.github/workflows/android.yml), both jobs:
`android-actions/setup-android@v3` → `@v4.0.4` (the release that drops `tools`, on Node 24),
with `packages: platform-tools` stated explicitly so a future default change cannot silently
break SDK setup again. The `sdkmanager 'platforms;android-36' 'build-tools;36.0.0'` pin is
unchanged, as are the JDK, Gradle and Gradle-action pins.

### 15.4 Evidence

Local run of the exact CI command with a `clean` build on Temurin JDK 21, working tree with
the uncommitted API-migration changes above `6e95b59`:

| Gate | Result |
|---|---|
| `:core:test` | **53/53** pass, 0 skipped |
| `:app:testDebugUnitTest` | **70/70** pass, 0 skipped |
| `:app:lintDebug` | **0 errors, 33 warnings** |
| `:app:assembleDebug` | **PASS** — `app-debug.apk` |
| `:app:assembleRelease` | **PASS** — `app-release-unsigned.apk` |
| `actionlint .github/workflows/android.yml` | exit 0 |

The clean build reported `BUILD SUCCESSFUL in 4m 40s` (117 tasks: 95 executed, 3 from the
local Gradle build cache, 19 up-to-date); an earlier full run of the same gates without
`clean` also passed in 4m 26s. Dependency artifacts were resolved from the existing local
Gradle cache, so CI-side network resolution was not re-exercised. The local
`/home/steven/.android/analytics.settings` warning is a sandbox write restriction on this
host, not a build failure.

### 15.5 Not yet evidenced

- The repaired workflow has **not** executed on GitHub Actions, so there is still no green CI
  run. A push or `workflow_dispatch` is required to close this.
- The `emulator` job (`workflow_dispatch` only) was not exercised here; it still requires KVM
  and an API 36 system image.
- The CI job uses a clean checkout, so its first run downloads the Gradle distribution and all
  dependencies. The 30-minute job timeout was not measured against a cold cache.


## 16. Embedded listener state and entity dislikes/pins — 2026-12-06

### 16.1 Contract 1.3.0

Server commit `9495ab1` (`feat(api)!: embed listener state in catalog detail responses`)
is now the audited contract: **1.3.0**, 212 paths / 257 operations / 304 schemas,
sha256 `b881367…`, 672,767 bytes.

`ArtistDetail`, `ReleaseDetail` and `TrackDetail` now each carry:

```json
"listenerState": {
  "favorite": true,
  "rating": 4,
  "disliked": false,
  "pinned": true
}
```

`rating` is `null` when unrated. The state is resolved for the authenticated account;
favorite, rating, dislike and pin are independent facts. The contract also exposes the
per-entity `listener-state`, `favorite`, `rating`, `dislike` and `pin` resources, which
the client uses for mutations and refresh.

### 16.2 App integration

- Artist, Release and Track DTOs parse the embedded `listenerState`.
- Artist/Release detail load one response and render favorite, dislike, pin and 1–5 stars;
  clearing a rating uses `DELETE`.
- Now Playing renders the same four Track states; the track snapshot persists them.
- Library → Favorites still renders the hearted-Artist section.
- The previous `/ratings/artists` and `/ratings/releases` page scan was removed. Detail
  opens no longer walk bounded rating lists to discover one entity's rating.

### 16.3 Live API evidence

Against the rebuilt `melodee-dev` API reporting `1.3.0`:

| Request | Observation |
|---|---|
| `GET /artists/{id}?limit=1` | Artist detail contained `listenerState` |
| Set artist dislike, pin and rating | Re-read detail returned `{favorite:true, rating:4, disliked:true, pinned:true}` |
| `GET /releases/{id}` | Release detail contained `listenerState` |
| Set release dislike, pin and rating | Re-read detail returned `{favorite:false, rating:3, disliked:true, pinned:true}` |
| `GET /tracks/{id}` | Track detail contained `listenerState` |
| Set track dislike and pin | Re-read detail returned `{favorite:true, rating:5, disliked:true, pinned:true}` |

### 16.4 Live UI evidence — physical Pixel 9 Pro XL, Android 17/API 37

Physical device: Pixel 9 Pro XL, serial `45301FDAS000M0`, Android 17/API 37, connected over USB;
debug build signed against the local development CA and pointed at `https://melodee.localhost:8443`.

| Screen | Observation |
|---|---|
| Artist detail | `Remove from favorites`, `Remove dislike`, `Unpin` and four filled stars |
| Release detail | `Remove from favorites`, `Remove dislike`, `Unpin` and three filled stars |
| Release toggles | Dislike and pin switched to `Dislike` / `Pin`; heart cleared then restored; rating cleared then set back to 3; server rows matched each action |
| Now Playing | `Remove from favorites`, `Remove dislike`, `Unpin` and five filled stars |
| Track toggles | Dislike and pin cleared; server Track state became `disliked:false, pinned:false` |
| Queue/playback | Album played from the physical device; the 4-track queue and streaming continued normally |

### 16.5 Gates

- `:app:testDebugUnitTest`: **72/72** including embedded detail state, dislike and pin methods
- `LiveMusicCatalogTest`: **7/7** on the emulator, including embedded state and mutations
- Full `connectedDebugAndroidTest`: **21/21** on Pixel_9_Pro_XL AVD/API 37
- Live phone UI: manual exercise on physical Pixel 9 Pro XL/API 37, as in §16.4
- `:core:test`: **53/53**
- `:app:lintDebug`: **0 errors, 34 warnings**
- `:app:assembleDebug`: **PASS**

### 16.6 Limits

- The new controls were verified on a physical Pixel 9 Pro XL over USB. Android Auto was not
  re-exercised with the new dislike/pin controls; the prior Auto run predates this UI addition.
- Pinned and disliked state has no dedicated aggregate list in the UI; it is shown on the
  entity detail and Now Playing screens.
- The API contract is marked `feat(api)!` upstream; the Android client was updated in the
  same change window and does not claim compatibility with pre-1.3.0 detail payloads.

## 17. Signed sideload release — 2026-12-06

### 17.1 Scope

The first installable release, **v0.1.0**, was built and published at commit `d59486c`
(`feat(release): publish signed APK from version tags`). The workflow is
[`.github/workflows/release.yml`](.github/workflows/release.yml); the maintainer
procedure and secret names are in [docs/RELEASING.md](docs/RELEASING.md).

This is a **sideload** release for Android 10+ phones. It is not Play Store publication,
does not use Play App Signing and was not installed on the physical Pixel named in §16.
The signing key is a project release key held in GitHub Actions secrets, with a backup
outside the repository. No key material, password or base64 keystore was committed.

### 17.2 Build and signing integration

- `app/build.gradle.kts` reads optional `melodee.versionName` / `melodee.versionCode` Gradle
  properties and optional `MELODEE_KEYSTORE_FILE`, `MELODEE_KEYSTORE_PASSWORD`,
  `MELODEE_KEY_ALIAS` and `MELODEE_KEY_PASSWORD` environment variables. Without them the
  release build remains unsigned, preserving the existing verification workflow.
- A `v*` tag or manual dispatch runs `:core:test`, `:app:testDebugUnitTest`,
  `:app:lintDebug` and `:app:assembleRelease`, then asserts with `apksigner` and `aapt2` that
  the APK is signed, is `org.melodee.android` with the expected version, has minimum SDK 29
  and target SDK 36, and is not debuggable. It writes `SHA256SUMS` and release notes, then
  creates or updates the GitHub Release.
- Version code is derived from the semantic version (`0.1.0` → `100`), so later releases
  increase monotonically without relying on workflow run numbers.

### 17.3 Local signed-build evidence

Run with Temurin JDK 21 and the local signing keystore in the environment:

```bash
./gradlew --no-daemon :app:assembleRelease \
  -Pmelodee.versionName=0.1.0 -Pmelodee.versionCode=100
```

| Check | Result |
|---|---|
| Gradle | **PASS** — `BUILD SUCCESSFUL in 2m 8s`; 55 tasks, 25 executed |
| Artifact | `app/build/outputs/apk/release/app-release.apk`, 5,423,033 bytes |
| `apksigner verify --print-certs` | **Verifies**; APK Signature Scheme v2; certificate SHA-256 `cc6fa4155e4807b8420dc37a0a18072d3c0e6e84a79f89b19acad092674c8096` |
| `aapt2 dump badging` | `org.melodee.android`, versionCode `100`, versionName `0.1.0`, minSdk 29, targetSdk 36, not debuggable |
| `:core:test` | 53/53 pass, 0 failures (local XML; the release-workflow invocation reused this result from the Gradle cache) |
| `:app:testDebugUnitTest` | 72/72 pass, 0 failures |
| `:app:lintDebug` | 0 errors, 34 warnings |
| `actionlint .github/workflows/release.yml` | exit 0 |

The signed APK was installed on the `sdk_gphone16k_x86_64` emulator (API 37) with
`adb install -r`. Installation returned `Success`; `MainActivity` displayed in 685 ms; the
process remained alive and the sign-in screen rendered. No `FATAL EXCEPTION` was logged by
`org.melodee.android`; a concurrent crash came from `com.google.android.apps.wellbeing` and
was unrelated.

### 17.4 Published GitHub Release

| Item | Value |
|---|---|
| Workflow run | [47714181834](https://github.com/melodee-project/melodee-android-app/actions/runs/47714181834) — **success**, 5m 20s |
| Tag / commit | `v0.1.0` / `d59486c2a8d898f1931859f2f8461fce7d996ecc` |
| Release | [v0.1.0](https://github.com/melodee-project/melodee-android-app/releases/tag/v0.1.0) |
| Gates | `:core:test` **FROM-CACHE**, `:app:testDebugUnitTest` executed, `:app:lintDebug` executed, `:app:assembleRelease` executed; `BUILD SUCCESSFUL in 4m 48s` |
| APK asset | `melodee-0.1.0.apk`, 5,423,033 bytes, SHA-256 `625624cd16dc64eae755975e6bc5b9d9c11e526484d1c83e6bf5da2b84857bdb` |
| `SHA256SUMS` | Downloaded and verified: `melodee-0.1.0.apk: OK` |
| Signature | `apksigner` verifies the downloaded asset; certificate SHA-256 matches `cc6f…8096` |
| Install of the downloaded asset | `adb install -r` → `Success`; `org.melodee.android` running as pid 8129 and `MainActivity` top-resumed |

The published APK and the local APK have different SHA-256 values despite the same signing
certificate; the build is not claimed to be bit-reproducible. The published `SHA256SUMS` is
authoritative for the downloadable artifact.

### 17.5 Limits

- The artifact was installed on an **emulator**, not on a physical phone through the phone
  browser. The browser-download and install-unknown-apps path still needs one manual phone
  run; `adb install` is the only install path evidenced here.
- R8/minified release behaviour was smoke-tested to the sign-in screen only. Live sign-in,
  catalog, playback, queue restoration and Android Auto were exercised on the **debug**
  build in §12–§16, not on this minified artifact. A live release-build pass remains.
- Play App Signing, store listing, staged rollout, AAB publication and key rotation are not
  implemented. The sideload key must be backed up; losing it forces an uninstall (and data
  loss) before any future APK can be installed.
- The release workflow depends on four repository secrets and will fail closed if any is
  missing.

## 18. Metadata-display audit (2026-12-09)

This pass reviewed Home, Search, Library, Album/Playlist detail, Artist detail, Now Playing,
Queue, MiniPlayer and Android Auto metadata. It was a fixture/unit/instrumentation pass:
no live deployment or vehicle was used. The deterministic fixture suite was also run on a
physical Samsung SM-S901U1 (Android 16/API 36) over USB, not against a live server.

### 18.1 Defects corrected

| Area | Defect | Correction |
|---|---|---|
| Track rows (Search, Library Songs/Favorites, recent, queue, playlist) | Every bare `TrackDto` fell back to the product name `Melodee` in the supporting line. | The brand fallback is removed. A row shows a known artist, else a known release, else no supporting line; the API duration is shown when present. |
| Track detail artist | Credits are ordered by role name, so the previous "first credit" could be a composer/arranger rather than the performer. | Primary-artist credits are preferred; featured credits are the fallback, then the first named credit. Multiple primary artists are joined in credit order. |
| Track detail release | The first membership could be an accepted addition on a different release. | A non-addition membership is preferred for display context, with the first membership as fallback. |
| Summary refreshes | A later tracks/favorites/search response replaced rich artist/release metadata with blanks. | Summary mapping now merges by Track id with metadata already learned from detail; list response fields it owns (`title`, `durationMs`, `favorite`) still win. |
| Album/artist list rows | Artist-list rows printed the literal type `Artist` because the list contract has no release count. Artist-page releases printed the artist's own name under every release. | Unknown counts are omitted instead of fabricated; artist-page releases show the original year only when the API provides one. |
| Album/Playlist detail | Before the detail response arrived the screen rendered a placeholder title, `0 songs` and an enabled play button. | Loading is shown until the entity exists; the real title, count, controls and play action appear only with loaded data. |
| Playlist track rows | Two occurrences of the same Track both used `indexOf`, so tapping the second queued the first. | Rows are indexed and the tapped occurrence is queued. |
| Search | A failed search rendered the "No matches yet" state. | A dedicated search error state shows a retry instead of an empty result. |
| Counts | `1 albums`, `1 songs`, `1 tracks` were possible. | Shared singular/plural formatting is used for album, song, track and saved-song counts. |
| Search Browse tiles | The tiles had a no-op click target. | They now open the album detail. |
| Real-phone fixture tests | `MockWebServer` bound via `localhost` and the debug APK inherited the release cleartext ban, so every network-backed instrumentation test failed on the physical Samsung phone despite passing on the emulator. | The fixture server binds IPv4 `127.0.0.1`; a **debug-only** network security config permits cleartext to loopback. The release manifest still has `usesCleartextTraffic=false` and no network security override. |

### 18.2 Checks run

| # | Command | Outcome |
|---|---|---|
| 1 | `./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug :app:lintDebug` | **PASS** — `BUILD SUCCESSFUL`; `:core:test` 53/53 (task up-to-date from the unchanged core module), `:app:testDebugUnitTest` **81/81 executed, 0 failures/errors**; debug APK produced; lint **0 errors, 33 warnings** in the final run (the version/tooling notices described in §6; the final debug network-config change removed one) |
| 2 | `ANDROID_SERIAL=emulator-5554 ./gradlew :app:connectedDebugAndroidTest` | **PASS** — `BUILD SUCCESSFUL in 1m 34s`; **23/23** instrumentation tests, 0 failures/errors on `Pixel_9_Pro_XL` (Android 17) |
| 3 | `ANDROID_SERIAL=R5CT7231YFN ./gradlew :app:connectedDebugAndroidTest` | **PASS** — `BUILD SUCCESSFUL in 1m 34s`; **23/23** instrumentation tests, 0 failures/errors on a physical **Samsung SM-S901U1 (Android 16, API 36)** over USB |
| 4 | First physical-phone attempt before the fixture/network fix | **FAILED** — 12 network-backed tests reported `Could not reach the Melodee server`; non-network tests passed. The emulator passed the same suite. Root cause was test transport policy (`usesCleartextTraffic=false` for the debug APK plus loopback resolution), not a product API regression; corrected by the IPv4 binding and debug-only loopback config above. |
| 5 | First instrumentation attempt on the already-running emulator | **FAILED TO INSTALL** — stale package version code 100 was newer than the local debug version code 1 (`INSTALL_FAILED_VERSION_DOWNGRADE`). After `adb install -r -d app/build/outputs/apk/debug/app-debug.apk`, the suite ran and passed. This was test-environment state, not a product failure. |

New automated cases:

| Test | Coverage |
|---|---|
| `LiveCatalogMapperTest` (5) | summary refresh retains detail metadata; a bare summary invents no artist/release; primary artist beats an alphabetically earlier composer; multiple primary artists are joined; featured/other roles remain display fallbacks |
| `TrackMetadataTextTest` (4) | artist preferred, release fallback, no brand/artist for a bare summary, singular/plural counts |
| `LiveMusicCatalogTest.summaryCollectionsPreserveMetadataLearnedFromDetail` | after `albumTracks`, the tracks/favorites/search summary paths retain `Aurora` and `Northern Lights` instead of blanking them |
| `LiveLibraryUiTest.searchTrackRowDoesNotUseProductNameAsArtist` | on a real Compose surface, searches and asserts the bare `Solar Wind` track row does not render the exact product name `Melodee` as its supporting artist |

### 18.3 Remaining limits

- `TrackDto` really has no artist or release fields. A first-seen search/song row may therefore
  show only its title and duration. This is deliberate: displaying a fabricated artist or
  running an unbounded per-row detail fetch would be worse than the honest summary. The
  request graph remains bounded (no N+1 added); richer context appears when that Track was
  already loaded through a release or detail response.
- The fix was not exercised against a live server, DHU or a vehicle in this pass. The physical
  Samsung phone ran the deterministic fixture suite only; fixture evidence is not live-server
  or vehicle qualification.
- The release artifact was rebuilt to verify that the debug loopback exception does not leak:
  `usesCleartextTraffic=false` remains in the release manifest and no `networkSecurityConfig`
  override is present.
- Product chrome such as the `MELODEE SERVER` footer and the `STREAMING` label remains
  intentionally unchanged; it is not Track/Artist/Release metadata.

## 19. Catalog and user stats (2026-12-09)

### 19.1 Placement and behavior

The stats surface is a Home card titled **At a glance**, placed under the featured release
and above the playlist/recent sections. This was the suggested placement because Home is the
first screen after sign-in and the card stays in the same scroll context as the catalog it
describes; Settings would hide live listening numbers behind an extra navigation step.

The card combines three independently fetched sections:

| Section | Source | Values |
|---|---|---|
| Your server | `GET /api/v1/stats/catalog` | Artists, releases, tracks, known-duration hours |
| Your listening · last 30 days | `GET /api/v1/stats/listening?timezone=<IANA>&limit=10` | Plays, played hours, distinct artists, distinct releases, optional top artist/release |
| Your library | `GET /api/v1/user-state/export` | Liked, rated, pinned, playlist counts (and disliked when non-zero) |

The refresh control is in the card header. Every stats request carries
`Cache-Control: no-cache, no-store` and `Pragma: no-cache`, so a refresh is a fresh
server read rather than a cached app/intermediary response. The card shows the local time
of the last successful read. A failed refresh keeps the previous values visible but labels
the failure as stale; a first-load failure shows the error with the refresh action still
available. Sections are nullable: a server without `/stats/catalog` still renders listening
and library counts, and `/stats/catalog` is documented as a post-1.3.0 additive endpoint.

### 19.2 Checks run

| # | Command | Outcome |
|---|---|---|
| 1 | `./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug :app:lintDebug` | **PASS** — `BUILD SUCCESSFUL in 38s`; `:core:test` 53/53 (task up-to-date; unchanged core), `:app:testDebugUnitTest` **85/85 executed, 0 failures/errors**; debug APK produced; lint **0 errors, 33 warnings** |
| 2 | `ANDROID_SERIAL=R5CT7231YFN ./gradlew :app:connectedDebugAndroidTest` | **PASS** — **25/25** instrumentation tests, 0 failures/errors on a physical **Samsung SM-S901U1 (Android 16, API 36)** over USB for this stats implementation. A later exact-final rerun was blocked because the phone had locked (`mWakefulness=Dozing`, `Bouncer` focus); Android UI tests require an unlocked screen. |
| 3 | `ANDROID_SERIAL=emulator-5554 ./gradlew :app:connectedDebugAndroidTest` | **PASS** — `BUILD SUCCESSFUL in 1m 48s`; **25/25** instrumentation tests, 0 failures/errors on `Pixel_9_Pro_XL` (Android 17) as the final full-suite run |

New automated cases:

| Test | Coverage |
|---|---|
| `StatsApiTest` (1) | catalog/listening/user-state paths, query parameters, parsing, and `Cache-Control`/`Pragma` no-cache headers on every stats read |
| `StatsMapperTest` (3) | catalog totals; listening totals and all three chart types; every portable-state array feeds the correct liked/rated/pinned/playlist count |
| `LiveMusicCatalogTest.statsSnapshotMapsCatalogListeningAndPortableState` | one catalog call produces a three-section snapshot with the mock server's counts and per-section availability flags |
| `LiveLibraryUiTest.homeStatsLoadAndRefreshFromServer` | scrolls Home to **At a glance**, asserts catalog/listening numbers render, clicks the refresh control, and observes a second set of all three stats requests |

### 19.3 Limits

- The physical phone ran the deterministic fixture server. No live deployment, DHU or
  vehicle was used, so the stats card is not live-server or vehicle-qualified.
- `GET /api/v1/stats/catalog` is not in the vendored 1.3.0 artifact. The client handles a
  missing endpoint by omitting only the catalog section; a server must be 1.4.x or newer to
  show that section.
- `/api/v1/user-state/export` is a complete portable-state document, not a count endpoint.
  Its size grows with the listener's favourites/ratings/pins/playlists; the client counts the
  arrays and never persists them.
- The 30-day listening window is the server default, not a user-selectable period in this
  pass.
- The physical phone passed the 25-test suite for this feature; the final code-level rerun
  was blocked by the phone's secure lock screen. The final full suite was therefore run on
  the emulator. A first emulator attempt immediately after cold boot ended in a system
  low-memory process crash before the tests settled; the rerun after boot completed passed.
  Neither is a product-code failure.

## 20. Artist detail layout review (2026-12-09)

Live phone review against the user's live deployment after the device grant completed.

### 20.1 Defect found and corrected

| Defect | Cause | Correction |
|---|---|---|
| Long artist names wrapped one character per line and `0 albums · 1 song` split across words. | The three fixed-width action buttons (`favorite`, `dislike`, `pin`) shared the same row as the artist name/count column, leaving only a few dozen dp for text. | The artwork/name/count row now uses the full width. The three actions moved to their own end-aligned row below the header, followed by the rating row. Names wrap up to 3 lines and counts up to 2 lines with ellipsis. |

### 20.2 Live observations

- **Reba McEntire** — header now renders correctly: name, `0 albums · 1 song`, actions, rating. The server's artist detail returns no releases, so the screen shows `No albums`.
- **Reba McEntire/Trisha Yearwood** — the long collaboration name now wraps over three readable lines instead of one character per line.
- **5 Seconds Of Summer** — name, `5 albums · 66 songs`, actions and the release grid all render correctly.
- Artist artwork for these three artists is the same generic server-provided image. This is the artwork owner route's placeholder for artists without ingested art, not a client crop/render bug. Release artwork varies normally.
- The album cover for `5 Seconds Of Summer` visibly contains a `Not Found` placeholder; again this is the server's missing-art response, not a client error.

### 20.3 Checks

| Check | Result |
|---|---|
| `./gradlew :app:assembleDebug :app:lintDebug :app:testDebugUnitTest` | **PASS** — debug APK; lint 0 errors/33 warnings; 85/85 unit tests |
| Physical phone review | **PASS** — fixed APK installed on SM-S901U1 (Android 16/API 36), signed in, artist screens inspected live |

This was a live phone UI review, not a vehicle, Android Auto, endurance or production-qualification run. The placeholder-artwork and missing-release data are server catalog observations; the client displays the API response without inventing replacements.

## 21. Release detail layout review (2026-12-09)

Live phone review of `Wasted Feeling Remixes` by Abakus on
the user's live deployment.

### 21.1 Defect found and corrected

| Defect | Cause | Correction |
|---|---|---|
| `2010 · 1 song` collapsed into a narrow column and wrapped as `201` / `0 · 1` / `son`. | The count text shared a row with three fixed-width action buttons and the `Play album` button. | The count now occupies its own full-width line under the artist. The action row contains only the three icon buttons plus a weighted `Play album` button, so the count cannot be squeezed. Titles and supporting text are bounded to 3 lines. |

### 21.2 Live observations

- Artwork, `Wasted Feeling Remixes`, `Abakus`, `2010 · 1 song`, actions, `Play album` and the rating row all render correctly after the fix.
- The single track row shows `Wasted Feeling (Kobana & Mario Hatchet Remix)` with artist `Abakus`.
- The cover is the server's `Not Found` placeholder, not real release artwork. This is a server catalog/artwork issue, not a client layout bug.
- The membership track has no duration in the release-detail contract, so no duration is shown on that row. The client does not add a per-track detail request just to fill it.
- `Play album` is enabled for the one-track release and remains the primary action.

### 21.3 Checks

| Check | Result |
|---|---|
| `./gradlew :app:assembleDebug :app:lintDebug :app:testDebugUnitTest` | **PASS** — debug APK; lint 0 errors/33 warnings; 85/85 unit tests |
| Physical phone review | **PASS** — fixed APK installed and the live release screen was inspected on SM-S901U1 (Android 16/API 36) |

This was a live phone UI review, not a vehicle, Android Auto, endurance or production-qualification run. The `Not Found` artwork and missing release membership duration are server-contract observations.

## 22. Now Playing title review (2026-12-09)

Live phone review of `Songs In The Attic` / `Miami(Seen The Lights Go Out On Broadway)`.

### 22.1 App-side layout correction

| Defect | Cause | Correction |
|---|---|---|
| The long title wrapped into four narrow lines because it shared a row with the favorite/dislike/pin buttons. | The title column had `weight(1f)` beside three fixed-width 48 dp action buttons. | The title and artist now use the full player width. The three actions are in their own end-aligned row beneath the artist. The title is bounded to five lines with ellipsis. The live title now renders in two lines. |

### 22.2 Title data observation

The displayed title is exactly what the server returns:

```text
Miami(Seen The Lights Go Out On Broadway)
```

It is missing the space before `(` and the year `2017` from the commonly known title
`Miami 2017 (Seen the Lights Go Out on Broadway)`. A live search for `Miami 2017` returned no
matches, while the album membership and player both carry the malformed text. This is a
catalog-metadata defect at the server/source-tag level, not client truncation or formatting.
The app must not invent a missing year; the correct fix is to edit the Track/Release display
title on the Melodee server. The corrected title will appear after the release/detail cache is
refreshed.

### 22.3 Checks

| Check | Result |
|---|---|
| `./gradlew :app:assembleDebug :app:lintDebug :app:testDebugUnitTest` | **PASS** — debug APK; lint 0 errors/33 warnings; 85/85 unit tests |
| Physical phone review | **PASS** — fixed APK installed and the live Now Playing screen inspected on SM-S901U1 (Android 16/API 36) |

The player remains scrollable at this screen height; transport controls sit below the artwork,
title, actions, rating and seek bar. No live reset of the malformed catalog title was possible
from the app.

## 23. Review-fix unit coverage (2026-12-11)

Targeted corrections for shuffled prefetch ordering, phone `QueueContext` transport,
stream `401` recovery, Now Playing favorite state, play-transition reporting and
Library-tab selection.

### 23.1 Checks

| Check | Result |
|---|---|
| `./gradlew :core:test :app:testDebugUnitTest` | **PASS** — `BUILD SUCCESSFUL`; 53 core + 102 app unit tests, 0 failures/errors/skips |
| `./gradlew :app:lintDebug` | **PASS** — `BUILD SUCCESSFUL`; no lint errors |

The test runs used a workspace `GRADLE_USER_HOME` and a sandbox-only Gradle init script
because the session home directory was read-only; neither is a repository change.

### 23.2 New unit coverage

| Area | Cases |
|---|---|
| `OrderedPrefetchQueueTest` | unshuffled media order; shuffled traversal order and translated current index; incomplete shuffled order rejected |
| `QueueContextMediaItemTest` | album context round-trips through `MediaMetadata.extras`; resolution preserves playlist context; absent context defaults to `MANUAL`/`null` |
| `MelodeeStreamDataSourceTest` | device `401` → `REAUTHENTICATION_REQUIRED` with no retry; session `401` rotates once and retries with the new bearer; `403` neither rotates nor retries; `416` still reports an asset change |
| `FavoriteStateTest` | Now Playing heart uses authoritative `Track.favorite`; in-place unfavorite updates favorites and all loaded summaries without clearing detail selections; in-place favorite inserts the track |
| `PlaybackFinishTimingTest` | an already-advanced player is not sampled for the finished track; the finish event keeps the tracker-owned track id |
| `LibraryNavigationTest` | album/playlist/artist detail routes keep Library selected; unrelated destinations do not |

These are JVM unit tests with a Robolectric Android runtime for Media3/`Bundle` and
`DataSpec` contracts. They do not qualify live streaming, a vehicle, DHU, endurance or a
production server.

## 24. Reliability and OpenAPI 1.6.0 adoption (2026-12-11)

### 24.1 Implemented corrections

| Area | Change |
|---|---|
| `LiveMusicCatalog` | The eight browse caches are now bounded, access-ordered `LinkedHashMap` LRUs (2,000 tracks; 500 albums/artists/playlists; 100 album/playlist track lists; 64 node/search chains). All cache reads and mutations, including scope resets in `context()`, are under `synchronized(this)`. |
| `PlayReporter` | `flush()` is guarded by a `Mutex` so concurrent callers cannot replay one outbox row or double-increment attempts. Rows with `attempts > 0` now respect 30 s, 60 s, 120 s, 240 s and 480 s exponential backoff based on `lastAttemptAtMillis`. |
| `Media3TrackDownloader` | The prefetch byte ceiling now applies when `requestLength == C.LENGTH_UNSET` by checking cumulative cached bytes as well as the declared length. |
| Artist relationships | `ArtistRelationshipDto`/`ArtistRelationshipListDto`, `MelodeeApi.artistRelationships`, `ArtistRelationship`, mapper, catalog method, `LibraryUiState.selectedArtistRelationships`, artist-screen section and related-artist navigation. Catalog treats HTTP 404 as `emptyList()`. |
| Random tracks | `MelodeeApi.randomTracks` with `limit` and `excludeDisliked`, catalog `randomTracks`, `PlayerViewModel.playRandomTracks` using `QueueContext.RADIO`, and the Home "Shuffle mix" action. |

### 24.2 Unit coverage added or extended

| Test | Cases |
|---|---|
| `MelodeeApiTest` | artist-relationship list parsing and path/credential; `tracks/random?limit=7&excludeDisliked=false` query and response parsing |
| `LiveMusicCatalogTest` | relationship mapping; 404 → empty list; random request query and Track summarization; all eight caches have the documented capacity and evict the oldest entry; access refreshes LRU recency |
| `LiveCatalogMapperTest` | relationship fallback label, target artist, retirement/ended flags and years |
| `PlayReporterTest` | premature retry skipped at 29,999 ms and sent at 30,000 ms; second failure waits 60 s; concurrent flushes issue one request and one attempt |
| `Media3TrackDownloaderTest` | unknown length bounded by cached bytes; known length bounded by request length |

### 24.3 Gate results

The sandbox makes `$HOME` read-only for test processes. The first run of the requested
command reached the Robolectric runner and failed only because it tried to create
`/home/steven/.robolectric-download-lock`. The repository was not changed for this
environment constraint; the final run redirected the test JVM home and Maven cache to the
writable `/home/steven/.gradle` area.

```bash
GRADLE_USER_HOME=/home/steven/.gradle \
JAVA_HOME=/usr/lib/jvm/java-21-temurin-jdk \
JAVA_TOOL_OPTIONS='-Duser.home=/home/steven/.gradle -Dmaven.repo.local=/home/steven/.gradle/robolectric-m2' \
./gradlew :core:test :app:testDebugUnitTest :app:lintDebug
```

| Gate | Result |
|---|---|
| `:core:test` | **PASS** — task up-to-date in the gate run; forced re-run below executed **53/53**, 0 failures/errors/skips |
| `:app:testDebugUnitTest` | **PASS** — **115/115** executed, 0 failures/errors/skips |
| `:app:lintDebug` | **PASS** — 0 errors, 34 warnings; no new lint errors introduced |
| Overall | `BUILD SUCCESSFUL in 55s`, 47 actionable tasks (13 executed, 34 up-to-date) |
| Extra compile check | `:app:compileDebugAndroidTestKotlin` **PASS** — instrumentation sources compile against the extended `MusicCatalog` interface (test APK not run) |

A separate `:core:test :app:testDebugUnitTest --rerun-tasks` run executed all 168 tests
without cache (`BUILD SUCCESSFUL in 43s`; 53 core + 115 app, 0 failures/errors/skips).

These are JVM unit tests with a Robolectric runtime for the Media3 tests where required.
They do not qualify live-server behavior, Android Auto, a vehicle or endurance. The two
new endpoints were exercised against MockWebServer only; no live 1.6.0 server or live
relationship/random-selection data was verified in this session.

## 25. Runtime and test dependency upgrade (2026-12-11)

### 25.1 Scope and selections

AGP lint advisories prompted a stable-only dependency sweep. The ADR-0010 build
baseline was not changed: AGP 9.5.3, Gradle 9.6.1, Kotlin 2.4.21, KSP 2.3.14,
compileSdk/targetSdk 36 and minSdk 29 remain pinned. A trial with the requested
newest targets failed `:app:checkDebugAarMetadata` with **23** compileSdk 37
issues covering Navigation 2.10.2, Coil 3.6.3, Compose 1.13.1/Material3 1.5.0
transitives, core 1.19.1, Lifecycle 2.11.1 and `okhttp-android` 5.5.1. The
compatible set below was then re-checked successfully on compileSdk 36.

| Catalog key | Before | Selected | Notes |
|---|---|---|---|
| `compose-bom` | 2025.10.01 | **2026.06.01** | Newest stable BOM whose artifacts compile on compileSdk 36. BOM 2026.06.01 resolves Compose UI/foundation/animation 1.11.4 (`minCompileSdk=35`) and Material3 1.4.0. The requested 2026.12.00 resolves Compose UI 1.13.1 (`minCompileSdk=37`); BOM 2026.08.00 and newer already require 37. |
| `activity` | 1.11.0 | **1.13.0** | `activity`/`activity-compose` 1.13.0 require `minCompileSdk=36`. |
| `lifecycle` | 2.10.0 | **2.10.0** | Held. `lifecycle-runtime-compose` 2.11.0/2.11.1 requires `minCompileSdk=37`; 2.10.0 is the newest 2.10.x stable. |
| `navigation` | 2.9.5 | **2.9.8** | Held back from 2.10.2. `navigation-compose` 2.10.0–2.10.2 require `minCompileSdk=37`; 2.9.8 is the newest 2.9.x stable (`minCompileSdk=35`). |
| `core-ktx` | 1.17.0 | **1.18.0** | Held back from 1.19.1. 1.19.0/1.19.1 require `minCompileSdk=37`; 1.18.0 requires 36. |
| `media3` | 1.8.0 | **1.11.1** | `media3-exoplayer`/`media3-session` 1.11.1 require `minCompileSdk=36`. |
| `coroutines` | 1.10.2 | **1.11.0** | Latest stable. |
| `room` | 2.8.3 | **2.8.5** | `room-runtime` 2.8.5 requires `minCompileSdk=34`; schemas unchanged. |
| `datastore` | 1.1.7 | **1.3.0** | `datastore-preferences` 1.3.0 requires `minCompileSdk=34`. |
| `okhttp` | 5.4.0 | **5.4.0** | Held. `okhttp-android` 5.5.0/5.5.1 require `minCompileSdk=37`; 5.4.0 requires 36. |
| `coil` | 3.5.0 | **3.5.0** | Held. `coil-compose-android` 3.6.0–3.6.3 (and 3.7.0) require `minCompileSdk=37`; 3.5.0 requires 36. |
| `robolectric` | 4.16.1 | **4.18.1** | Latest stable; JVM test runtime only. |

Other catalog entries were checked against Maven metadata and were already at
their newest stable versions: `junit` 4.13.2, `androidx-test-ext` 1.3.0,
`androidx-test-runner` 1.7.0, `espresso` 3.7.0 and `serialization` 1.13.0.

### 25.2 Code and schema effects

- Media3 1.11 added `MediaSession.Callback.onPlaybackResumption(session, controller, isForPlayback)` and deprecated the two-argument overload. `PlaybackService` now overrides the three-argument overload and runs the same full-queue restoration for both metadata-only (`isForPlayback = false`) and playback requests. No queue, persistence or resumption behavior changed.
- Room 2.8.5 KSP generation produced no changes under `app/schemas/org.melodee.android.data.PlaybackDatabase/`; `git status --short app/schemas` and `git diff --stat app/schemas` are empty. No migration or destructive fallback was added.
- No Android manifest, player/session ownership, cache/auth policy or Android Auto declaration changed.

### 25.3 Verification

Command, exactly as requested:

```bash
GRADLE_USER_HOME=/home/steven/.gradle \
JAVA_HOME=/usr/lib/jvm/java-21-temurin-jdk \
JAVA_TOOL_OPTIONS='-Duser.home=/home/steven/.gradle -Dmaven.repo.local=/home/steven/.gradle/robolectric-m2' \
./gradlew :core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease :app:compileDebugAndroidTestKotlin
```

| Gate | Result |
|---|---|
| `:app:checkDebugAarMetadata` / `:app:checkReleaseAarMetadata` | **PASS** — both variants accepted on compileSdk 36 after holding the six compileSdk-37 dependencies |
| `:core:test` | **PASS** — 53 tests, 0 failures/errors/skips |
| `:app:testDebugUnitTest` | **PASS** — 115 tests, 0 failures/errors/skips |
| `:app:lintDebug` | **PASS** — 0 errors, 22 warnings (`abortOnError` satisfied) |
| `:app:assembleDebug` | **PASS** — `app/build/outputs/apk/debug/app-debug.apk` (118,587,349 bytes) |
| `:app:assembleRelease` | **PASS** — minified `app/build/outputs/apk/release/app-release-unsigned.apk` (5,671,181 bytes) via R8 |
| `:app:compileDebugAndroidTestKotlin` | **PASS** — instrumentation sources compiled; test APK 2,925,800 bytes |
| Overall | `BUILD SUCCESSFUL in 2m 28s`; 125 actionable tasks (76 executed, 4 from cache, 45 up-to-date) |

The 22 remaining lint warnings are 7 `VectorRaster` (pre-existing Auto icons), 7
`NewerVersionAvailable` (Kotlin 2.5.0 and the held OkHttp/Coil releases), 6
`GradleDependency` (compileSdk 37 plus the held Compose/Lifecycle/Navigation/core
releases), 1 `OldTargetApi` (targetSdk 36 baseline) and 1
`AndroidGradlePluginVersion` (Gradle 9.9.3 advisory). The dependency advisories
for held modules are the deliberate compileSdk 36 compatibility pins above.

These are JVM/Robolectric and build gates. No live server, DHU, vehicle or
endurance qualification was performed in this dependency-only change.

## 26. Playlist refresh and dynamic-playlist presentation (2026-12-11)

### 26.1 Scope

The server already lists personal and public catalog dynamic playlists from
`GET /api/v1/playlists`. This change makes newly created server playlists visible
without killing the app, gives dynamic playlists an honest label instead of
`0 songs`, and re-evaluates dynamic membership when a playlist is opened.

| Area | Change |
|---|---|
| Targeted refresh | `PlayerViewModel.refreshPlaylists()` cancels the prior targeted request, takes a monotonic generation token, resets `playlistPager`, reads the first `GET /api/v1/playlists` page, and updates `playlists` plus `home.playlists`. A failure keeps the previous rows and reports `CursorPageState.error`; a superseded result is discarded. Full `refresh()` is unchanged. |
| Navigation/UI | `LibraryScreen` refreshes when the listener switches to the **Playlists** tab and has an explicit refresh control for the active tab. Home has a targeted playlist refresh control. Show-more results are generation-guarded. |
| Labels | Shared `isDynamicPlaylist()` / `playlistSubtitle()` helpers are used by the Library row, Home tile and Android Auto `playlistNode`. Dynamic playlists show a non-blank description on Home/Auto or `Dynamic playlist`; the Library row shows `Dynamic playlist`; static playlists keep `N songs`. Home tiles add a `DYNAMIC PLAYLIST` eyebrow. |
| Evaluation | `LiveMusicCatalog.playlistTracks(id)` no longer serves or pins dynamic playlist tracks in the in-memory `playlistTracks` LRU, so each open re-evaluates server membership (including random order). Static/concert playlists stay cached. `playPlaylist(id)` reuses the already-visible detail evaluation for the same playlist. |

No ADR change was required: the work stays inside the existing streaming-only,
one-session, cursor-paged catalog and account-generation boundaries.

### 26.2 Unit coverage added

| Test | Cases |
|---|---|
| `LiveMusicCatalogTest` | public dynamic playlist list mapping (`kind`, `visibility`, `entryCount = 0`); dynamic `playlistTracks` re-evaluates on a second call while a static playlist is fetched once and cached; `playlistNode` returns `Dynamic playlist`, a dynamic description, and `4 songs` for a static playlist |
| `PlaylistPresentationTest` | no `0 songs` for dynamic playlists; description preferred on tiles/Auto; blank description fallback; static `0/1/4 songs`; case-insensitive `dynamic` |
| `PlaylistRefreshTest` | refresh updates `playlists` and `home.playlists` together; Home keeps at most 8; superseded generations are rejected; failure preserves the previous rows/cursor and the rest of the library; generation tokens accept only the newest refresh; playback reuses only the matching open-playlist evaluation |

These tests exercise the refresh state/generation helpers used by
`refreshPlaylists()`, not an instrumented `PlayerViewModel` or a live server.
The tab-switch and refresh controls compile but were not exercised on a device in
this pass.

### 26.3 Final gate run

Command, run from the repository root:

```bash
GRADLE_USER_HOME=/home/steven/.gradle \
JAVA_HOME=/usr/lib/jvm/java-21-temurin-jdk \
JAVA_TOOL_OPTIONS='-Duser.home=/home/steven/.gradle -Dmaven.repo.local=/home/steven/.gradle/robolectric-m2' \
./gradlew :core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease :app:compileDebugAndroidTestKotlin --rerun-tasks
```

| Gate | Result |
|---|---|
| `:core:test` | **PASS** — 53 tests in 6 classes, 0 failures/errors/skips |
| `:app:testDebugUnitTest` | **PASS** — 129 tests in 24 classes, 0 failures/errors/skips |
| `:app:lintDebug` | **PASS** — 0 errors, 22 warnings (`abortOnError` satisfied; unchanged warning set) |
| `:app:assembleDebug` | **PASS** — `app/build/outputs/apk/debug/app-debug.apk` (77,596,830 bytes) |
| `:app:assembleRelease` | **PASS** — minified `app/build/outputs/apk/release/app-release-unsigned.apk` (5,671,185 bytes) via R8; `lintVitalRelease` green |
| `:app:compileDebugAndroidTestKotlin` | **PASS** — instrumentation sources compiled; no instrumentation test was executed |
| Overall | `BUILD SUCCESSFUL in 2m 4s`; 125 actionable tasks, all 125 executed |

The test counts were regenerated from the JUnit XML (`core/build/test-results/test`
and `app/build/test-results/testDebugUnitTest`), not transcribed from console output.

An earlier non-clean invocation of the same Gradle test task ended with a Gradle
worker `java.io.EOFException` before lint/build ran; the `--rerun-tasks` execution
above then completed all suites successfully. That earlier failure produced no
failing test case and is recorded here rather than hidden.

### 26.4 Not run / limits

| Check | Status |
|---|---|
| Live 1.6.0 server with a newly created playlist | **NOT RUN** — MockWebServer only |
| Physical phone UI for tab switch, refresh, Home sync and labels | **NOT RUN** |
| Android Auto/DHU browse of a dynamic playlist | **NOT RUN** — `playlistNode` is unit-tested, not host-qualified |
| `:app:connectedDebugAndroidTest` | **NOT RUN** — instrumentation sources compiled only |
| Vehicle, endurance and production deployment | **NOT RUN** |

Consequently this evidence supports mapping, cache/label rules, refresh state
handling and build/lint integrity; it does not qualify live-server playlist
refresh, phone rendering or vehicle behaviour.

## 27. 2026-12-13 listener/UX review — live phone and local 1.9.0 server

This section records the checks executed for the 16-item listener/UX review. It
supersedes the "no live deployment" note for the UI checks only; the 1.9.0 server
features are still **not** deployed to the user's live server. A condensed record is in
[docs/verification/listener-ux-2026-12-13.md](docs/verification/listener-ux-2026-12-13.md).

### 27.1 Environment and revisions

| Item | Value |
|---|---|
| Physical phone | Samsung `SM-S901U1` (Galaxy S22), Android **16 / API 36**, 1080×2340 @480 dpi, authorized over USB |
| Installed build | Repo debug build `2026.12.1` (versionCode 20261201), data-preserving upgrade from `0.1.0-starter` |
| Live server used by the phone | the user's remote deployment, native API **1.8.0**, contract 1.6.0 fields — deliberately not upgraded during this task |
| Local dev server | coordinated `melodee` clean worktree `melodee-api-1.9`, branch `feat/android-context-and-mix-clean`, commit `d64a6fb` (base `263c110`), API **1.9.0**, contract **1.9.0**, SHA-256 `59eb0a56…b4ba45` |
| Android contract copy | `docs/api/openapi-v1.json` 1.9.0, 236 paths / 289 operations / 363 schemas |
| Emulator | `Pixel_9_Pro_XL` AVD available; automated connected tests are run only there so the phone's live session is not wiped |

### 27.2 Android gates (executed)

```text
./gradlew --no-daemon clean :core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
BUILD SUCCESSFUL
```

- Clean full gate (including release/R8): **passed**; 156 `:app:testDebugUnitTest` tests plus the `:core:test` suite.
- `:app:testDebugUnitTest`: **156 tests, 0 failed** (includes `ListenerIndexTest`,
  `ShuffleMixTest`, `HomeFeatureTest`, `PlaylistPresentationTest`,
  `TrackMetadataTextTest`, `LiveCatalogMapperTest`, `MixApiTest`, `FavoriteStateTest`,
  `LibraryNavigationTest`, `ContractGuardTest`).
- `:core:test`, `:app:lintDebug` (0 errors; 22 pre-existing version/target warnings and 1 hint),
  `:app:assembleDebug` and `:app:assembleRelease`: passed.
- Debug APK installed on the phone with `adb install -r`; the existing account/session
  survived the upgrade.
- Code commit `6ddf418`; the gate ran on a clean working tree. A documentation-only commit follows without code or test changes (`git diff --check` clean).

### 27.2.1 Search debounce (phone)

- One-character query **"a"** shows "Type at least 2 characters to search." and does not call `/search`.
- Two-character query **"ab"** returns grouped results.
- Clearing the field restores Browse / Quick picks.
- The 400 ms debounce and two-character policy are unit-tested in `SearchPolicyTest`; rapid typing cancels the previous job before the request starts. Evidence: `search-min-length.png`.

### 27.3 Live phone checks (1.8.0 server)

| Issue | Result | Evidence |
|---|---|---|
| 1. Configurable shuffle mix | **PASS for personal sources** — sheet opens, Everything/Favorites/My rated, threshold stars, persisted summary; community disabled with "Not available on this server" | `fixed-shuffle-sheet.png`, `fixed-shuffle-favorites.png`, `shuffle-mix-large.png` |
| 2. Track artist/release/year | **PASS** — search results, Quick picks, Recently played, album/playlist detail, mini-player and Now Playing show `Artist · Release · 1981`; bounded detail fallback used on 1.8.0 | `fixed-home-2.png`, `fixed-album-detail-scrolled.png`, `fixed-search.png` |
| 3. Release artist/year | **PASS** — search release rows and album tiles show `Artist · Year` | `fixed-library.png` |
| 4. From Your Library | **PASS** — random favorite release (Slippery When Wet; Ring Ring), fallback path implemented and unit-tested | `fixed-home.png`, `server19-home.png` |
| 5. Custom avatar | **PARTIAL** — self-avatar request/revision/fallback implemented; live 1.8.0 server has no self route, so the phone shows the display-name initial. Local 1.9.0 route is tested server-side; requires an authorized deployment and an avatar row for end-to-end proof | `fixed-home.png`, `fixed-settings.png` |
| 6. About versions | **PASS** — App 2026.12.1, server 1.8.0, Native API v1, with refresh | `fixed-about.png` |
| 7. Settings→Home | **PASS** — reproduced only when Settings was opened from the Home account icon; unified tab navigation + destination listener fixed it; tab taps now also pop to the tab root | phone transcript, `fixed-*` |
| 8. Liked songs / favorites | **PASS once a track was hearted** — card shows true count, `2 favorite releases · 2 favorite artists`, Favorites tab lists Releases/Artists/Songs; loading/error states added; the 1.8.0 account had 0 track hearts and 2 artist hearts, so the original "0" was accurate for tracks but the missing favorite releases made it look broken | `fixed-library.png`, `fixed-favorites.png` |
| 9. Playback release cover | **PASS** — album, random, favorite and recent tracks show release covers in Now Playing/mini-player; starting context resolved before the first MediaItem | `fixed-album-detail-scrolled.png`, `fixed-dynamic-playlist.png` |
| 10. Release cover in lists | **PASS** — rows use release artwork after context resolution/server context | `fixed-album-detail.png`, search screenshots |
| 11. Pinned albums first | **PASS** — pin action persisted; Library Albums showed a Pinned section above the grid; unpin removed it | `fixed-pinned-albums.png` |
| 12. Your playlists | **PASS** — Home showed owned dynamic playlists, then a newly created static playlist; owned/shared/dynamic ordering is unit-tested; section hides when empty | Home screenshots |
| 13. Long-press actions | **PASS** — Track actions dialog with Favorite/Dislike/Add to playlist; created "Road Testj8" and added a track on the live server | `fixed-track-actions.png`, `fixed-playlist-created.png` |
| 14. Favorite/dislike badges | **PASS for tracks** — favoriting via the dialog immediately showed the Favorited badge on the search row; release/artist badges share the same `ListenerIndex` and are unit-covered | search screenshot |
| 15. No disliked random content | **PARTIAL** — client dislike guard implemented and unit-tested; server release/artist filters are implemented in 1.9.0 but not deployed, so the live 1.8.0 server can only exclude disliked tracks | `ShuffleMixTest` |
| 16. Dynamic playlist count | **PASS** — tiles say "Dynamic playlist"; detail showed "1 song"; empty/`N+` states implemented; never `0 songs` | `fixed-playlists.png`, `fixed-dynamic-playlist.png` |

### 27.4 Local 1.9.0 server integration

- Built `melodee-dev-context/api:local` from the worktree; started it against the
  existing `melodee-dev` Postgres/volumes; `/healthz` returned `200` and logs reported
  `version="1.9.0"`.
- Applied pending migrations to the dev database: schema version 85 → 104; the
  `artwork_owner_kind_known` constraint now includes `account`. A pre-migration
  `pg_dump` was saved at `/tmp/melodee-dev-pre-1.9.0.sql`.
- Clean server worktree `melodee-api-1.9` branch `feat/android-context-and-mix-clean` at
  commit `d64a6fb`: `cargo fmt --all -- --check`, `cargo check --all-targets --locked`,
  `python3 scripts/contracts.py check` and `python3 scripts/versions.py check` all **PASS**
  (product/API 1.9.0).
- Full server prechecks on the clean branch (disposable PostgreSQL):
  `scripts/do-prechecks.py` → **39 checks: 38 passed, 0 failed, 1 pre-existing artwork
  fixture warning**, 138.9s; `RESULT: PASS`. Contract `1.9.0` 236/289/363; `api_v1` suite
  **123 tests**; new integration tests for track context, random filters (including
  community opt-in privacy), favorite releases, self avatar and track artwork fallback.
- The phone was **not** pointed at the local 1.9.0 server; it remained on the user's
  live 1.8.0 deployment. The avatar and community-rated shuffle therefore have server
  tests and Android fallback tests but no end-to-end phone pass yet.
- Reproduce the local 1.9.0 API image from the clean worktree:

  ```sh
  docker build -t melodee-dev-context/api:local \
    --build-arg VERSION=1.9.0 /home/steven/src/melodee-project/melodee-api-1.9/api
  cd /home/steven/src/melodee-project/melodee
  MELODEE_API_SRC=/home/steven/src/melodee-project/melodee-api-1.9/api \
  MELODEE_DEV_IMAGE_PREFIX=melodee-dev-context \
  docker compose --env-file dev/dev.env -f compose.dev.yaml \
    up -d --no-deps --no-build api
  ```

  The dev stack was left running this 1.9.0 image with migrations 86–104 applied. The
  original `melodee-dev/api:local` 1.8.0 image and the pre-migration dump at
  `/tmp/melodee-dev-pre-1.9.0.sql` are retained; restoring the old API against the
  forward-migrated schema is not guaranteed.

### 27.5 Cleanup / known data changes on the live account

- Test favorites and the pinned album were toggled back off after verification.
- A test playlist named **"Road Testj8"** and its entry were created on the live server
  to verify Add to playlist; it remains and should be deleted in the server UI.
- The persisted shuffle summary may remain "Your favorites" until changed again.

### 27.6 Not run / limits

| Check | Status |
|---|---|
| Authorized 1.9.0 deployment of the user's live server | **NOT RUN** — requires explicit authorization |
| Live self-avatar end-to-end with a custom avatar row | **NOT RUN** — blocked on deployment/avatar upload |
| Live community-rated shuffle and release/artist dislike filtering | **NOT RUN** — 1.9.0 filters not deployed |
| Automated instrumentation | **PASS on AVD** — app + androidTest APKs installed on `emulator-5554`; the **full** suite (27 tests, including `LiveLibraryUiTest`'s Settings→Home and long-press actions, catalog, playback and soak checks) ran in 130.0s, `OK (27 tests)`. Gradle's all-device `connectedDebugAndroidTest` was deliberately not used so the phone's live session was not wiped. |
| Physical-vehicle/Android Auto live qualification | **NOT RUN** |
| Production readiness / soak / codec/network fault matrix | **NOT RUN** |

Fixture, local-server and live-1.8.0 evidence are explicitly separated; none of the
above is a production or vehicle qualification.

## 28. Now Playing compact layout — attached SM-S901U1, 2026-12-13

The track playing view stacked favorite/dislike/pin on one row and the 1–5 rating on a
second row. On the attached device the transport row was clipped and **Up next** plus the
streaming note were below the fold, so the player required a scroll gesture.

Verified in this session:

- The rating shares the favorite/dislike/pin line. In compact mode the five stars divide the
  width left by the three buttons (capped at 200 dp on wider screens); tapping the active star
  still clears the rating and changes its content description to `Clear N-star rating`.
- The artwork takes the height left by the fixed controls, capped at 320 dp; the title is
  bounded to two lines and vertical spacing is tightened.
- Configurations with less than 600 dp of height or font scale above 1.6 keep the previous
  scrollable layout, so landscape and split-screen controls remain reachable.

### 28.1 Evidence

| Check | Result |
|---|---|
| Attached device | SM-S901U1 (`R5CT7231YFN`), Android 16 (API 36), 1080 × 2340 px @ 480 dpi = 360 × 780 dp, 3-button navigation |
| Debug build | `:app:assembleDebug` succeeded; `adb install -r` kept the existing app data and live session |
| Portrait, font scale 1.0 | **PASS** — no scrollable node remains. `uiautomator` bounds: favorite/dislike/pin `y=1329–1401`; rate 1–5 stars `y=1332–1398` (same line); play `y=1707–1821`; Up next `y=1938–1998`; streaming note `y=2070–2142`, above the navigation bar at ~2196 px |
| Portrait, font scale 1.3 | **PASS** — cover shrank and every control, including the streaming note, stayed visible |
| Portrait, font scale 1.5 | **PASS** — play `y=1670–1784`; Up next `y=1884–1979`; streaming note `y=2033–2142`; rating still on the action line (`y=1273–1345`) |
| Landscape (`user_rotation=1`) | **PASS** — the sub-600 dp scroll fallback engaged; after one swipe, rating (`y=251–317`) shared the action line (`y=248–320`) and Up next/streaming note were reachable at `y=857–917` / `y=989–1044` |
| Rating interaction | **PASS** — tapping the 4th star produced `Clear 4-star rating`; tapping it again cleared the stars; the server state was left unchanged |
| Instrumentation | **PASS** — `LiveLibraryUiTest.nowPlayingFitsOnPhoneWithRatingOnTheActionLine` asserts Up next and the streaming note are displayed and the rating bounds overlap the action line; full suite `OK (28 tests)` in 143.6 s |
| Landscape/very-large-font review | **PASS for reachability only** — the fallback scrolls; no claim is made that every control fits simultaneously in landscape |

## 29. Phone voice request path — attached SM-S901U1, 2026-12-13

Implemented the classic-Assistant App Actions path plus a headless
`MEDIA_PLAY_FROM_SEARCH` entry point. The session, queue and album expansion remain
service-owned; a voice request never creates a second player. "Play my favorites" maps to
the Favorites shuffle source rather than a user-created playlist.

### 29.1 Build and automated tests

| Check | Result |
|---|---|
| `./gradlew :core:test :app:testDebugUnitTest` | **PASS** — core and app unit suites, including `VoicePlaybackTest`, `VoicePlaybackResolverTest`, `VoiceControllerPolicyTest` and the `/tracks` filter API test |
| `./gradlew :app:lintDebug :app:assembleDebug` | **PASS** |
| Debug APK installed with `adb install -r` | **PASS** — existing app data and live account retained |

### 29.2 Attached-device direct-intent checks

Device: SM-S901U1 (`R5CT7231YFN`), Android 16 (API 36), live 1.8.0 account. Each command
targeted the exported Activity directly, which exercises the same service/session path the
App Actions fulfillment uses. The assistant NLU itself was not involved.

| Request | Result |
|---|---|
| `--es query 'Rosalindas Eyes by Billy Joel'` | **PASS** — played **Rosalinda's Eyes**, *52nd Street*, queue size 8. The apostrophe-free spoken form still matched through the shortened title term. |
| `--es query 'Piano Man by Billy Joel'` | **PASS** — played **Piano Man**, *Piano Man*, queue size 10. |
| `--es query '52nd Street by Billy Joel'` | **PASS** — resolved the album and started at **Big Shot**, track 1, queue size 8. |
| Artist focus with `--es android.intent.extra.focus 'vnd.android.cursor.item/artist'` and artist **Billy Joel** | **PASS** — played **Say Goodbye To Hollywood** from the first server-listed release (*Turnstiles*), context ARTIST. |
| `--es query 'zzzzzzzzzz'` | **PASS (safe failure)** — no crash; the current queue and playback continued unchanged. |
| Explicit title/artist/focus slots for Rosalinda's Eyes | **PASS** — title and artist slots took precedence over the raw query. |
| Cold start: `am force-stop org.melodee.android` then the Rosalinda's Eyes intent | **PASS** — the Activity cold-started the service, restored the account, resolved the song and started its album queue without opening the phone UI. |
| `--es query 'play my favorites on Melodee'` | **PASS** — started a shuffled 12-track favorites queue (`You're My Thrill`, Joni Mitchell). The same canonical favorites page and listener-index dislike filter are used by Home's Favorites shuffle. |
| `--es query 'my favorites'` with `--es android.intent.extra.playlist 'my favorites'` and playlist focus | **PASS** — resolved the favorites request through the typed playlist slot. |
| `--es query 'ask Melodee to play my favorites'` | **PASS (app-side only)** — the retired invocation is stripped and the same 12-track shuffled favorites queue starts. This does not prove Google generates that intent. |

Observation: the artist request started a 71-track first release. The native contract has
no artist top-tracks endpoint, so "play <artist>" deliberately starts one server-listed
release rather than inventing a popularity ranking.

### 29.3 Not run / limits

| Check | Status |
|---|---|
| Actual "Hey Google, play … on Melodee" Assistant NLU routing | **NOT RUN** — requires speaking to the assistant and Google-side App Actions indexing |
| App Actions indexing of the sideloaded build | **NOT RUN** — registration is Google-side; a Play-published build may be required |
| Gemini phone playback request | **NOT RUN / known unsupported** — Gemini does not read App Actions and routes media only to its partner list |
| `adb` legacy `MediaControllerCompat.playFromSearch` path | **NOT RUN** — the Media3 controller path above goes through the same `onSetMediaItems` resolver; a legacy-controller instrumentation pass remains |
| DHU/vehicle voice and a physical vehicle | **NOT RUN** — prior DHU browse/play evidence is unchanged; voice is not vehicle-qualified |
| Automated instrumentation for the voice Activity | **NOT RUN** — the direct attached-device intents are the current evidence; a test would need an isolated signed-in fixture session |

## 30. Library playlist song counts, including dynamic playlists — 2026-12-22

> **Historical evidence:** this per-row evaluation-session design was removed by the
> 2026-12-22 correctness follow-up. Current behavior (list-level summaries, unknown
> versus confirmed zero, and listener-state invalidation) is in §32 and ADR-0018.

Library → Playlists now shows each playlist's song count. Dynamic playlists, whose
stored `entryCount` is always zero, read a bounded evaluated count instead of a
placeholder label.

### 30.1 Implementation evidence

| Check | Result |
|---|---|
| Capability | `ServerCapabilitiesDto.dynamicPlaylists` is parsed and mapped through `ServerPolicySnapshot`/`ServerInfo`; counts are requested only when the server publishes it. |
| API | `POST /api/v1/playlists/{id}/evaluations` sends `{revision, mode:"explicit", pageSize:1}` with an idempotency key; `DELETE /api/v1/playlist-evaluations/{evaluationId}` releases the session in `NonCancellable` cleanup. |
| Count loading | `PlayerViewModel` serializes count reads one at a time, keys results by playlist id + revision, reuses them across tab switches and Show-more loads, clears them on account/library reload, and ignores failures so the non-numeric label remains. |
| Fallback | `409 result_policy_required` counts bounded detail evaluation pages (max 10 × 100) and marks excess matches as `N+`; `404`/`405` or a missing capability returns no count. |
| Rendering | `playlistSubtitle(..., count = library.playlistCountFor(playlist))` shows `N songs` / `N+ songs` only for a matching playlist revision; static `entryCount` behavior and the never-`0 songs` rule are preserved. |

### 30.2 Automated checks

`./gradlew :app:testDebugUnitTest --tests 'org.melodee.android.ui.PlaylistPresentationTest' --tests 'org.melodee.android.live.api.MelodeeApiTest' --tests 'org.melodee.android.catalog.LiveMusicCatalogTest' --tests 'org.melodee.android.live.auth.LiveSessionManagerTest' --console=plain`

**PASS** — `BUILD SUCCESSFUL`. New cases cover the bounded count label and revision
guard (`PlaylistPresentationTest`), the create/cancel request shape
(`MelodeeApiTest`), the evaluation plus legacy fallback and cancellation
(`LiveMusicCatalogTest`), and capability gating (`LiveSessionManagerTest`).

### 30.3 Not run / limits

| Check | Status |
|---|---|
| Live server evaluation counts shown in Library → Playlists | **NOT RUN** — no live 1.9+/1.17 server or attached device was exercised in this change; evidence is JVM/MockWebServer only |
| Instrumentation UI assertion for the Library playlist row count | **NOT RUN** — the fixture server does not yet expose a dynamic playlist or evaluation route |
| Older server without the `dynamicPlaylists` capability | Behaviour is unit-tested as the non-numeric label fallback; no older live server was contacted |

## 31. Melodee API 1.17.0 refresh, dependency update and clean gates — 2026-12-22

The client moved from the local 1.9.0 worktree contract to the released **1.17.0** tag
(`v1.17.0` at `4e6ed95737350e189bb847d1cafde475988019e4`) and refreshed every pinned
dependency to its latest stable release available that day. Detailed provenance, the
dependency matrix and the feature mapping are in
[docs/verification/api-1.17-and-dependencies-2026-12-22.md](docs/verification/api-1.17-and-dependencies-2026-12-22.md).

### 31.1 Contract and client evidence

| Check | Result |
|---|---|
| Contract | OpenAPI 3.1.0, `info.version` **1.17.0**, 267 paths / 328 operations / 444 schemas; byte size 1,001,077; SHA-256 `62b9fa6e141eb48f19d6a8a4fe965560a818d994f2c974c25568057bd1247362` |
| Delta | 31 new paths, 39 new operations, 81 new schemas over the 1.9.0 target; **0 removed** paths/operations/schemas |
| Adopted features | Complete `Search.counts`; optional Artist/Release sort (server-version-gated at 1.15.0); Release `trackCount`/`runtimeMs`/`runtimeKnownTrackCount`; `hasPrimaryArtwork` placeholder short-circuit |
| Deliberate exclusions | Admin artwork/merge/ingest/identity/storage operations; interactive-only profile settings and avatar writes; public-profile browsing; `maxArtworkBytes` UI. See [ADR-0017](docs/adr/0017-api-1-17-catalog-adoption.md) |
| Sort safety | `CursorPager` now rejects a superseded continuation generation before fetching; sort changes begin a new generation |
| Fallbacks | Absent search counts remain unknown; absent release runtime is omitted; partial runtime is marked `+`; old servers keep historical order and owner-artwork fallback |

### 31.2 Dependency/build refresh

| Item | Result |
|---|---|
| Gradle | **9.9.4**, official distribution and wrapper JAR checksums verified (wrapper JAR SHA-256 `621008afc4f5d59357fcf06ffa644dd5aade5e091bdc363742710445f73cdaf8`) |
| Toolchain | AGP **9.5.3** (latest stable), Kotlin **2.5.0**, KSP **2.3.16**, JDK **21** |
| SDK | compileSdk **37.1** (`compileSdk 37` + `compileSdkMinor 1`), targetSdk **37**, minSdk **29**; Platform 37.1 installed locally and in both workflows |
| Libraries | Compose BOM **2026.12.00** (Compose UI 1.13.1, Material 3 1.5.0), Activity 1.13.1, Lifecycle 2.11.1, Navigation 2.10.2, core-ktx 1.20.0, Media3 1.11.2, OkHttp/MockWebServer 5.5.1, Coil 3.7.0; Room, DataStore, Coroutines, serialization, Robolectric, JUnit and AndroidX Test already latest stable |
| Warning cleanup | Compose clipboard/Slider/auto-mirrored icon migrations; instrumentation Compose rule migrated to `junit4.v2`; asset `srcDir` DSL replacement; empty `super.onCleared()` removal; explicit best-effort helpers replacing side-effecting `runCatching`; Auto vector intrinsics at 200dp; explicit keep-debug-symbols for the two prebuilt native libraries |

### 31.3 Automated gates

Executed with `JAVA_HOME=/usr/lib/jvm/java-21-temurin-jdk`:

```text
./gradlew clean :core:test :app:testDebugUnitTest :app:lintDebug \
  :app:assembleDebug :app:assembleRelease --warning-mode=all --console=plain
BUILD SUCCESSFUL in 1m 54s
117 actionable tasks: 71 executed, 44 from cache, 2 up-to-date
```

| Gate | Result |
|---|---|
| `:core:test` | **PASS** — 67 tests, 0 failures, 0 errors, 0 skipped |
| `:app:testDebugUnitTest` | **PASS** — 179 tests, 0 failures, 0 errors, 0 skipped |
| `:app:lintDebug` | **PASS** — 0 errors and 0 warnings (`app/build/reports/lint-results-debug.xml`) |
| `:app:assembleDebug` / `:app:assembleRelease` | **PASS** — release R8 and `lintVitalRelease` completed |
| `:app:assembleDebugAndroidTest` | **PASS** — instrumentation APK compiled warning-free after the Compose test rule migration; 58 tasks in 2s |
| Post-test-change `:app:lintDebug` | **PASS** — rerun after the instrumentation source change, 7s, still 0 errors / 0 warnings |
| Compiler/Gradle deprecation warnings | None reported with `--warning-mode=all`; AGP's failed-strip packaging note is gone |
| Official wrapper | Regenerated with Gradle 9.9.4 itself; the wrapper JAR matches the official checksum and the clean gate above ran with it |

### 31.4 Not run / limits

| Check | Status |
|---|---|
| Live 1.17.0 server qualification | **NOT RUN** — no live 1.17.0 deployment was available; evidence is committed-contract plus JVM/MockWebServer only |
| Phone/emulator instrumentation | **NOT RUN at that time** — the debug instrumentation APK compiled but `connectedDebugAndroidTest` was not executed for the 1.17.0 refresh; later physical-device instrumentation is recorded in §32. |
| Android Auto DHU and physical vehicle | **NOT RUN** — prior DHU evidence is unchanged; no vehicle was available |
| Signed release installation | **NOT RUN** — local release APK is unsigned without signing environment variables |
| Server cargo/prechecks at the 1.17.0 tag | **NOT RE-RUN** — the tag's committed contract and recorded release evidence were used as the reference; the Android client was not newly qualified against a running server |

## 32. Listener-state, paged Shuffle Mix, presence and contract-candidate work — 2026-12-22

This change implements the approved follow-up from the 2026-12-22 review: remove
per-row dynamic-playlist count evaluations, make listener overrides account/load
safe, continue Shuffle Mix beyond its first 100 Tracks, and make Admin Now Playing
show scrobble-threshold progress from explicit presence without changing the
terminal-play contract. The server and Admin UI side was implemented in the sibling
`melodee` checkout; the Android client consumes it only when the capabilities are
advertised.

### 32.1 Contract and server capability

| Item | Result |
|---|---|
| Released baseline | OpenAPI 1.17.0 from tag `v1.17.0` at `4e6ed95`; 267 paths / 328 operations / 444 schemas; SHA-256 `62b9fa6e…`. |
| Current unreleased candidate | Local server worktree on `sph.2026-12-22.01`, base commit `1a584c9`, with uncommitted additive changes; `info.version` remains **1.17.0**; 272 paths / 334 operations / 454 schemas; 1,020,312 bytes; SHA-256 `0ec7f49d92f2f52a4ce72ee0995c5d1d0668ce1f3fbd6003fb642387dec58d04`. Not committed, tagged or published. |
| Delta over released 1.17.0 | +5 paths / +6 operations / +10 schemas, no removals. Four new paths are the server's unreleased MusicBrainz administration surface and are not used by Android; the Android-relevant additions are list-level dynamic counts, seeded random paging and explicit playback presence plus the Admin Now Playing threshold fields. |
| New capability flags | `playlistListCounts`, `seededRandomPaging`, `nativePlaybackPresence`. |
| Android-side wire use | `GET /playlists?includeDynamicCounts=true` with optional `resultCount`/`hasMoreMatches`; `GET /tracks/random?seed&cursor` with `nextCursor`; `PUT`/`DELETE /playback/presence`; stream header `X-Melodee-Presence: explicit`. |
| Unreleased status | The Android vendored [openapi-v1.json](docs/api/openapi-v1.json) is a candidate copy, not a published contract. Its `info.version` and provenance metadata remain the 1.17.0 release-baseline values because the server release process owns version bumps. |

The server work added ADR-0105 and covered the list summaries, seeded keyset
pagination, presence occurrence/tombstone storage, stream opt-out, Admin threshold
badges, the presence migration, OpenAPI/consumer re-vendoring and changelogs.

### 32.2 Android implementation

- **Playlist counts:** removed the per-row evaluation routine, its cancellation job,
  count DTOs/API methods and revision-only cache. Playlist list rows now carry the
  server-summary fields; unknown stays nonnumeric, confirmed zero is “No matches” and
  more matches render `N+`. A missing dynamic-detail evaluation is an error, not
  `0 songs`.
- **Listener state:** one account-scoped override source for favorite/dislike display
  and toggles; full reloads and account switches clear overrides; a tested generation
  guard discards superseded listener reads and accepts only same-account local
  results. A listener revision invalidates displayed counts, including on a
  server-confirmed qualified play. Home playlist refresh is separate and count-free so
  it cannot erase the Library chain.
- **Shuffle Mix continuation:** a persisted `ShuffleMixState` (source, minimum rating,
  seed, cursor) is attached to the first page and to the queue snapshot. The playback
  service refills 100 Tracks at the 90% effective-queue point, with a 10-Track minimum
  lookahead, single-flight/generation checks, de-duplication, bounded retry, persisted
  cursor and source-exhaustion stop. Repeat modes that prevent an end suspend
  refilling. The 1.17.0 one-shot path remains the fallback.
- **Presence:** the service reports occurrence id, position, listened milliseconds and
  playing/paused state through a serialized best-effort reporter; streams opt out of
  server inference on capable servers; completion/skip/stop/queue/account loss clear
  presence; the terminal play outbox is unchanged and remains the one listening fact.
- **Tests:** added core policy and tracker tests, API/contract and repository tests,
  listener-generation/reset tests, queue mix round-trip and media metadata tests,
  presence reporter serialization/account-filter tests, stream opt-out tests and physical
  instrumentation assertions for explicit presence, threshold/skip completion and service
  mix refilling. No new Android dependencies were added.

### 32.3 Automated gates

Executed with `JAVA_HOME=/usr/lib/jvm/java-21-temurin-jdk`:

```text
./gradlew clean :core:test :app:testDebugUnitTest :app:lintDebug \
  :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease \
  --warning-mode=all --console=plain
BUILD SUCCESSFUL in 4s
150 actionable tasks: 63 executed, 83 from cache, 4 up-to-date
```

| Gate | Result |
|---|---|
| `:core:test` | **PASS** — 74 tests, 0 failures, 0 errors, 0 skipped |
| `:app:testDebugUnitTest` | **PASS** — 197 tests, 0 failures, 0 errors, 0 skipped |
| `:app:lintDebug` | **PASS** — “No issues found” (`app/build/reports/lint-results-debug.txt`) |
| `:app:assembleDebug` / `:app:assembleRelease` | **PASS** — debug APK built; unsigned release APK produced (5,951,496 bytes) |
| `:app:assembleDebugAndroidTest` | **PASS** — instrumentation APK built |
| `:app:connectedDebugAndroidTest` | **PASS** — **30 tests, 0 failures, 0 errors, 0 skipped** on a USB-connected Samsung SM-S901U1 (Galaxy S22), Android 16; `BUILD SUCCESSFUL in 2m 26s` |
| Physical playback smoke | **PASS** — `LivePlaybackSmokeTest`: the signed stream/queue path and explicit presence PUT; the new shuffle test set a one-item queue with a synthetic mix descriptor and observed the service append the next page from `GET /api/v1/tracks/random` |
| Physical presence lifecycle | **PASS** — `PresenceLifecycleTest`: fixture policy 1,000 ms/1%; service sent a threshold presence PUT with `playedMs >= 1000`, then after a skip sent a presence DELETE and a terminal `POST /api/v1/plays` |
| Compiler/Gradle warnings | None reported in the final `--warning-mode=all` run |

Server-side evidence from the sibling work (not an Android claim):

| Check | Result |
|---|---|
| `cargo nextest run --lib` | **PASS** — 379 passed (server agent run; no library code changed by the final Android-side integration adjustment) |
| `cargo nextest run --test api_v1 --test dynamic_playlists` | **PASS** — 159 passed (server agent run before the final fail-open summary adjustment) |
| Final fail-open summary adjustment | The Android integration made optional playlist summaries omit counts on timeout/actor failure instead of failing the list. `cargo fmt --all`, `cargo clippy --all-targets --all-features -- -D warnings` and the targeted disposable-DB test `playlist_list_dynamic_counts_are_opt_in_bounded_and_sessionless` all **PASS** afterward. |
| `cargo clippy --all-targets --all-features -- -D warnings` and `cargo fmt --all -- --check` | **PASS** (after fixes) |
| Admin UI `npm run gate` | **PASS** — format, lint (0 errors), typecheck, contract/version/secrets/licenses/deps checks, 309 tests, production build |
| `contract_api` | **PARTIAL** — 7/8; an existing MusicBrainz admin route-scope/inventory mismatch remains outside this change |
| Full server aggregate gate / website precheck | **NOT RUN / BLOCKED** — the final root aggregate was not run; the website check is environment-blocked by the installed npm version; the release-version check intentionally still pins the tagged v1.17.0 digest because no release bump was authorized |

### 32.4 Not run / limits

| Check | Status |
|---|---|
| Live server qualification of the new capabilities | **NOT RUN** — no running server with the unreleased candidate was contacted; evidence is deterministic server/Android tests plus MockWebServer. |
| Live 1,200-Track Shuffle Mix | **NOT RUN** — the 90% refill policy, page/cursor mapping, source exhaustion and queue persistence are unit-tested, and the physical fixture test exercises a service refill; the full live queue crawl was not performed. |
| Instrumentation against a real candidate server | **NOT RUN** — the 30-test physical suite uses the deterministic `MockMelodeeServer` fixture, not the user's live server or the unreleased candidate deployment. |
| Admin Now Playing on a live server | **NOT RUN** — server/Admin unit and component tests cover the threshold fields; no live UI/browser qualification was performed. |
| Android Auto DHU and physical vehicle | **NOT RUN** — no vehicle/DHU run for this change. |
| Signed release installation | **NOT RUN** — local release output is unsigned without signing environment variables. |

## 33. Continuous favorites, recovery and large-queue qualification (2026-12-22)

This section records the continuous-playback work in ADR-0019. The working branch
is `feat/continuous-shuffle-playback` from `e289cf9`; the evidence below is from
that working tree and does not include a release version bump.

### 33.1 JVM and MockWebServer gates

Executed with the baseline JDK 21:

```text
JAVA_HOME=/usr/lib/jvm/java-21-temurin-jdk \
  PATH=/usr/lib/jvm/java-21-temurin-jdk/bin:$PATH \
  ./gradlew :core:test :app:testDebugUnitTest :app:lintDebug \
    :app:assembleDebug :app:assembleRelease --console=plain
BUILD SUCCESSFUL in 38s
```

The test tasks were then forced to execute under JDK 21 rather than reusing cached
results:

```text
JAVA_HOME=/usr/lib/jvm/java-21-temurin-jdk \
  PATH=/usr/lib/jvm/java-21-temurin-jdk/bin:$PATH \
  ./gradlew :core:test :app:testDebugUnitTest --rerun-tasks --console=plain
BUILD SUCCESSFUL in 39s
```

| Gate | Result |
|---|---|
| `:core:test` | **PASS** — 92 tests, 0 failures, 0 errors, 0 skipped |
| `:app:testDebugUnitTest` | **PASS** — 220 tests, 0 failures, 0 errors, 0 skipped |
| `:app:lintDebug` | **PASS** — `No issues found.` |
| `:app:assembleDebug` / `:app:assembleRelease` | **PASS** — both APK tasks completed; release remains unsigned without signing secrets |
| Continuation tests | **PASS** — MockWebServer seeded pages beyond 1,200 Tracks, favorite-only random deduplication/exhaustion, favorites-cursor paging, current-dislike filtering and capability-to-mode fallback |
| Policy/store tests | **PASS** — `ShuffleMixPolicyTest`, `PlaybackRecoveryPolicyTest`, `PrefetchPlannerTest`, `PlaybackFailureFactsMapperTest`, `PrefetchExecutorTest`, `CancellableDownloadTest`, `LiveQueueStoreTest`, `PlaybackUiProgressTest` |

The physical queue-size test uses 1,200 Tracks through real Room rows. The persistence
probe measured a 26 ms maximum main-looper gap while encoding and saving that queue;
this is a scheduling probe, not a frame-rendering benchmark.

### 33.2 Physical device fixture suite

Device confirmed with `adb devices -l` and `getprop`:

- **Model:** Samsung SM-S901U1 (Galaxy S22)
- **Android:** 16 (API 36), serial `R5CT7231YFN`, USB-connected
- **Build under test:** debug APK and debug instrumentation APK from the JDK 21 tree
- **Fixture:** `MockMelodeeServer` over loopback; fixture token is synthetic

```text
JAVA_HOME=/usr/lib/jvm/java-21-temurin-jdk \
  PATH=/usr/lib/jvm/java-21-temurin-jdk/bin:$PATH \
  ./gradlew :app:connectedDebugAndroidTest --console=plain
BUILD SUCCESSFUL in 3m 40s
```

**42 tests, 0 failures, 0 errors, 0 skipped.**

Coverage added for this change:

- `ShuffleMixContinuityTest` (5): multi-page service continuation; refill while
  skipping in `STATE_BUFFERING`; resume after a late page following `STATE_ENDED`;
  pause cancels an in-flight refill; shuffle disabled at mix start and a later
  re-enabled shuffle preserves the old order and appends new items after it.
- `PlaybackRecoveryDeviceTest` (4): 404 auto-skip, transient 5xx same-track retry,
  416 asset-change reload, and user pause canceling a pending retry.
- `CacheWriterCancellationTest` (1): a throttled real `CacheWriter` download is
  cancelled and the coroutine completes promptly.
- `LargeQueuePersistenceTest` (1): 1,200 entries save and restore through Room rows;
  main-looper probe, not a frame benchmark.
- `PlaybackDatabaseMigrationTest` (3): the existing 1→3 tests plus 3→4 table
  creation and legacy row preservation.
- Existing playback, presence, catalog, startup, artwork, session, and soak tests
  remained in the suite. `PresenceLifecycleTest` now accepts replacement by a new
  occurrence's PUT as well as an explicit DELETE, matching the server's tombstone
  contract and the coalescing policy.

### 33.3 Logcat, leak and responsiveness evidence

Logcat was cleared, the 42-test suite was run, and the full `adb logcat -d -v
threadtime` buffer was scanned:

| Check | Result |
|---|---|
| Uncaught exceptions / `FATAL EXCEPTION` in the Melodee process | **None found** |
| `ANR in org.melodee` | **None found** |
| `SQLiteBlobTooBigException` | **None found** |
| Fixture token, `Bearer` header, or signed/loopback stream URL in Melodee-tagged logs | **None found** |
| Expected playback-fault logs | Present only as stable `MelodeePlayback` kind/action records from the injected 404/5xx/416 tests |
| Rapid-skip main-looper probe | **Max gap 31 ms** in the final JDK 21 run |
| 1,200-entry persistence main-looper probe | **Max gap 26 ms** |
| Debug UI frame capture during `LiveLibraryUiTest` | **147 frames, 28 janky (19.05%)**, 90th/95th/99th percentiles 34/109/250 ms |

The frame capture is not a queue-specific 1,200-Track UI benchmark. It shows that
absolute “zero dropped frames” is **not established** by this evidence; the O(N²)
tick rebuild and two-second full-queue rewrite were removed and tested, while a
release-mode frame-time benchmark and a 1,200-Track live UI/soak run remain required.
The existing caught warning `Playback state could not be restored` can appear when a
service starts without a restorable account/queue; it did not produce an uncaught
failure.

The debug APK was installed and cold-launched on the same phone:

```text
./gradlew :app:installDebug
BUILD SUCCESSFUL
adb shell am start -W -n org.melodee.android/.MainActivity
Status: ok / TotalTime: 605 ms
```

The signed-out smoke process remained alive and produced no fatal exception. The
debug instrumentation suite, not a live server, provided playback evidence.

### 33.4 Not qualified

| Item | Status |
|---|---|
| Live Melodee server with 1,200+ favorites and continuous history | **NOT RUN** — no live server credentials/candidate deployment were used |
| Exact server distributions for old-server favorites cursor and random-batch exhaustion | **NOT RUN** live; MockWebServer/fixture only |
| Real multi-hour screen-off/network-transition soak | **NOT RUN** — fixture playback is not a genuine endurance run |
| Release-mode 1,200-Track UI frame-time and animation benchmark | **NOT RUN** — debug capture above is not qualifying evidence |
| Physical vehicle/Android Auto qualification for this change | **NOT RUN** |
| Google Play/production deployment | **NOT RUN** |

## 34. Melodee API 1.20.2 target and configurable pagination — 2026-12-26

**Scope:** replace the unreleased 1.17.0-based contract candidate with the published
1.20.2 artifact and make paged reads honor the server-configured page limits introduced
in Melodee 1.18.0. No playback, credential, Room, cache-key or queue behavior changed.

### 34.1 Contract and implementation

- The vendored [docs/api/openapi-v1.json](docs/api/openapi-v1.json) is byte-identical to
  tag `v1.20.2` at commit `030dc9e0fb35dd7b9a38eac00339b22f6028d58a`: SHA-256
  `920caa9d4cabb3983df0f601c2219c18189cdc10d0d0adc4caa52c4629c49ead`, 1,229,963 bytes,
  OpenAPI 3.1.0, contract 1.20.2, 319 paths / 387 operations / 526 schemas. The prior
  candidate was 272 / 334 / 454.
- Delta: +47 paths, +53 operations and +72 schemas; no removals. All added operations are
  administrative and none is used by this client. Consumer-visible changes are
  `defaultPageSize`, configurable `maxPageSize`, additional release classifications,
  WebP avatars and server-side Shuffle Mix behavior. [ADR-0020](docs/adr/0020-api-1-20-configurable-pagination.md)
  records the scope.
- One account-scoped [ServerPageLimits](core/src/main/kotlin/org/melodee/core/paging/ServerPageLimits.kt)
  policy supplies requests to catalog reads. Older servers fall back to 25 / 100; a
  deployment maximum can lower the request but a larger maximum is not adopted as a
  bigger client page.
- Phone and cursor-native pages may be shorter and continue through the server cursor.
  Android Auto and bounded voice lookups fill the requested count from successive server
  pages; any unconsumed server-page tail stays local and is never sent as a cursor. Search
  composition preserves the per-type continuation cursors. A response that repeats a
  consumed cursor makes no progress and its rows are discarded, preventing duplicate
  entries in a composed page.
- An `invalid_limit` on a paged read refreshes capabilities once and retries that read;
  a second invalid response surfaces. No mutation or play report uses the retry path and
  no authentication state is changed.

### 34.2 Tests and gates

Commands executed from the Android repository:

```text
./gradlew :core:test --tests 'org.melodee.core.paging.ServerPageLimitsTest' --console=plain
BUILD SUCCESSFUL

./gradlew :app:testDebugUnitTest --tests 'org.melodee.android.catalog.LiveMusicCatalogTest' \
  --tests 'org.melodee.android.live.auth.LiveSessionManagerTest' --console=plain
BUILD SUCCESSFUL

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
| `:app:compileDebugAndroidTestKotlin` | **PASS** — instrumentation sources compile |

New coverage includes the policy's old-server fallback, sanitized bounds, a lowered and
a raised server maximum, a phone page shorter than requested with an intact cursor,
Android Auto pages composed at maximum 10 and maximum 1, per-type search composition,
discarding a no-progress repeated-cursor page instead of duplicating rows, a
cursor-filled voice lookup, the one-time `invalid_limit` recovery and its no-loop
counterpart, and capability parsing scoped to the signed-in account.

The detailed record is
[api-1.20.2-configurable-pagination-2026-12-26.md](docs/verification/api-1.20.2-configurable-pagination-2026-12-26.md).

### 34.3 Physical-device regression — 2026-12-26

- **Device:** Samsung SM-S901U1 (Galaxy S22), Android 16, serial `R5CT7231YFN`, USB.
- **Command:** `ANDROID_SERIAL=R5CT7231YFN ./gradlew :app:connectedDebugAndroidTest --console=plain`
- **Final result:** **BUILD SUCCESSFUL in 3m 50s — 44 tests, 0 failures, 0 errors, 0 skipped**
  on the physical phone. This is the fixture-server instrumentation suite, including the
  UI, catalog, session, streaming, playback, presence, Shuffle Mix, recovery and soak
  tests.
- **Regression found and fixed by this run:** two Media3 smoke tests initially failed
  because the Auto page composer followed a repeated cursor and duplicated the album row.
  A repeated cursor is now treated as no progress and its rows are discarded, for both
  node and per-type search continuations; a JVM regression test covers it. The full device
  suite then passed.
- **Log scan:** no `FATAL EXCEPTION`, no `ANR in org.melodee`, no `Bearer ` string and no
  fixture-token string in the captured logcat.
- **Clean launch after installation:** `adb install -r app-debug.apk` succeeded; cold
  launch reported `Status: ok`, `TotalTime: 758`, with
  `org.melodee.android/.MainActivity` resumed. The visible screen was the signed-out
  “Sign in to Melodee” gate with server-address input and browser-approval copy. This is
  an application launch check, not a live-server sign-in.

### 34.4 Not qualified

| Item | Status |
|---|---|
| Live 1.20.2 server with a lowered page maximum | **NOT RUN** — no live deployment was exercised |
| Live-account sign-in or streaming against the user's server | **NOT RUN** — no server credentials were provided |
| Android Auto DHU or physical vehicle run for this change | **NOT RUN** |
| Release publication or server production qualification | **NOT RUN / NOT CLAIMED** |

The 44-test suite uses the deterministic fixture server. It is not live-server,
head-unit or vehicle qualification.

## 35. Android 17 `ACCESS_LOCAL_NETWORK` support (2027-01-01)

### 35.1 Commands and results

- `./gradlew :app:testDebugUnitTest --tests "org.melodee.android.LocalNetworkAccessTest" --console=plain`
  — **BUILD SUCCESSFUL in 24s** (36 actionable tasks: 16 executed, 20 up-to-date).
- `./gradlew testDebugUnitTest :app:lintDebug :app:assembleDebug --console=plain`
  — **BUILD SUCCESSFUL in 51s** (62 actionable tasks: 12 executed, 50 up-to-date).
  - App JVM unit tests: **233 total, 0 failed, 0 skipped**.
  - Lint: passed with 0 errors (`abortOnError = true`); no lint findings on
    `LocalNetworkAccess`, `ACCESS_LOCAL_NETWORK`, or `CINNAMON_BUN`.
  - Debug APK assembled cleanly.

### 35.2 On-device Android 17 verification (Pixel 9 Pro XL)

- **Device:** Google Pixel 9 Pro XL (`komodo`), Android 17, API 37, serial `45301FDAS000M0`,
  USB, Wi-Fi `wlan0` IP `192.168.8.13/16` (SSID `MilkyWay`, DNS `192.168.1.1`).
- **Install:** Previously installed APK had a different signing cert, so uninstalled and
  installed `app/build/outputs/apk/debug/app-debug.apk`:
  - `adb -s 45301FDAS000M0 uninstall org.melodee.android` → `Success`
  - `adb -s 45301FDAS000M0 install app/build/outputs/apk/debug/app-debug.apk` → `Success`
  - `dumpsys package org.melodee.android` confirmed `android.permission.ACCESS_LOCAL_NETWORK`
    declared and initially `granted=false`.
- **Cold launch:** `am start -W -n org.melodee.android/.MainActivity` → `Status: ok`,
  `LaunchState: COLD`, `TotalTime: 578` ms; displayed the **Sign in to Melodee** gate.
- **Runtime permission + live Wi-Fi connectivity:**
  - Entered `https://music.shildreth.com` and tapped **Continue with browser**.
  - Android 17 `GrantPermissionsActivity` launched for `android.permission.ACCESS_LOCAL_NETWORK`
    (`android.permission-group.NEARBY_DEVICES`, `targetSdk=37`).
  - After user tapped Allow (`USER_SET`, `granted=true`, `result=4`), sign-in immediately
    continued and reached Caddy over Wi-Fi (`192.168.8.13` in
    `/var/log/caddy/music_access.log`):
    - `/api/v1/auth/capabilities` → `200`
    - `/api/v1/auth/device/code` → `200`
    - `/api/v1/auth/device/token` → `400` (`authorization_pending` poll while awaiting
      browser approval)
    - Chrome opened `music.shildreth.com/auth/device?userCode=...` with a valid cert.
- **Log scan:** `0` `FATAL EXCEPTION`, `0` `ANR in org.melodee`, `0` `Bearer ` entries.

### 35.3 Not qualified

| Item | Status |
|---|---|
| On-device Android 17 denial/settings-fallback UX flow | **NOT RUN** — user approved the first prompt |
| Audio streaming playback end-to-end verification in this session | **NOT RUN** |
| Android Auto DHU or physical vehicle run | **NOT RUN** |

## 36. Profile avatar `401` fix (2027-01-01)

### 36.1 Root cause and fix

- `LiveMusicCatalog.accountAvatar()` passed `?revision=$revision` into
  `ServerOrigin.api(...)` (`addPathSegments`), sending `/api/v1/profile/avatar%3Frevision=1`
  without a matching `encodedPath` in `ArtworkAuthInterceptor`, which omitted the `Bearer`
  header and produced HTTP `401`.
- Changed `accountAvatar()` to use `.newBuilder().addQueryParameter("revision", revision.toString()).build()`.
- Added regression tests in `LiveMusicCatalogTest` and `ArtworkAuthInterceptorTest`.

### 36.2 Commands and results

- `./gradlew :app:testDebugUnitTest --tests "org.melodee.android.catalog.LiveMusicCatalogTest" --tests "org.melodee.android.artwork.ArtworkAuthInterceptorTest" --console=plain`
  — **BUILD SUCCESSFUL in 14s** (36 actionable tasks: 7 executed, 29 up-to-date).
- `./gradlew testDebugUnitTest :app:lintDebug :app:assembleDebug --console=plain`
  — **BUILD SUCCESSFUL in 35s** (62 actionable tasks: 12 executed, 50 up-to-date).
  - App JVM unit tests: **235 total, 0 failed, 0 skipped**.
  - Lint: passed with 0 errors (`abortOnError = true`).
  - Debug APK assembled cleanly.

### 36.3 On-device Android 17 verification (Pixel 9 Pro XL)

- `adb -s 45301FDAS000M0 install -r app/build/outputs/apk/debug/app-debug.apk` → `Success`
  (preserved sign-in and `ACCESS_LOCAL_NETWORK` grant).
- Launched `org.melodee.android/.MainActivity` on Wi-Fi (`192.168.8.13`) and inspected
  `/var/log/caddy/music_access.log` after line `31718`:
  - All 23 requests from `192.168.8.13` returned HTTP **`200`**, including
    `/api/v1/profile/avatar?revision=1` → **`200`**.
  - Zero `%3F` requests and zero `401` responses.
- Log scan: `FATAL/ANR: 0`, `BEARER: 0`.

## 37. Dependency refresh and API 1.21.0 contract vendoring (2027-01-01)

### 37.1 Changes

- **Gradle / dependencies:** Checked Gradle `9.9.4` and all 20 pinned catalog versions in
  `gradle/libs.versions.toml` against Google Maven, Maven Central, and
  `services.gradle.org/versions/current`. Updated `robolectric` `4.18.1` → `4.19`; all other
  19 dependencies and Gradle `9.9.4` were already at latest stable.
- **OpenAPI v1.21.0:** Copied `melodee/api/openapi/v1/openapi.json` from tag `v1.21.0`
  (`fea717adb11f8af46415f2ffae0d747041bd1aca`) byte-identically to
  `docs/api/openapi-v1.json` (SHA-256
  `53e3c0f518a3a12d312bcfffd3219ced971483e68ebb2edc1d7a44056f5d93b4`, 1,238,504 bytes;
  320 paths / 390 operations / 528 schemas). Delta vs `1.20.2`: +3 admin artist-alias
  operations and +2 schemas, 0 removed/changed.
- Updated `docs/api/README.md`, `docs/api/CONTRACT.md`, `docs/api/MIGRATION-MATRIX.md`,
  and `README.md`.

### 37.2 Commands and results

- `./gradlew :core:test testDebugUnitTest :app:lintDebug :app:assembleDebug --console=plain`
  — **BUILD SUCCESSFUL in 14s** (64 actionable tasks: 7 executed, 57 up-to-date).
  - `:core:test`: **96 total, 0 failed, 0 skipped**.
  - `:app:testDebugUnitTest`: **235 total, 0 failed, 0 skipped** (including Robolectric
    `4.19` tests and `ContractGuardTest` against OpenAPI `1.21.0`).
  - `:app:lintDebug`: passed with 0 errors (`abortOnError = true`).
  - `:app:assembleDebug`: succeeded (up-to-date; no main source changes since §36).
  - Note: cached `lintAnalyzeDebug` reported the pre-edit `robolectric 4.18.1 → 4.19`
    suggestion only; no other dependency version warnings were reported.
