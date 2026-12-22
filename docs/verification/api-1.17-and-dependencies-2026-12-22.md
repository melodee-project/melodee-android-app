# Verification — Melodee API 1.17.0 refresh and dependency update, 2026-12-22

**Scope:** vendor the released Melodee native API 1.17.0 contract; implement the
consumer-facing catalog additions the Android device-credential client can use; update
all pinned libraries to the latest stable versions available on 2026-12-22; and remove
build/test warnings.

**Android state:** unreleased working tree on `main`; no commit or release was created.
**Server reference:** Melodee tag `v1.17.0` at
`4e6ed95737350e189bb847d1cafde475988019e4`; the server's `v1.17.0` image is published
with pinned digests, but the API is not production-qualified. The separate uncommitted
server worktree was not vendored.

## Environment

| Item | Value |
|---|---|
| Host | Linux x86_64 |
| Gradle JVM | Eclipse Temurin **21.0.13.1** |
| Gradle | **9.9.4** via checked-in wrapper, distribution SHA-256 `b2e948…f9b` |
| Wrapper JAR | SHA-256 `621008afc4f5d59357fcf06ffa644dd5aade5e091bdc363742710445f73cdaf8` (official 9.9.4) |
| Android Gradle Plugin | **9.5.3** (latest stable; 9.6 remains a preview) |
| Kotlin / Compose plugin | **2.5.0** |
| KSP | **2.3.16** |
| Android SDK | Platform **37.1**, Build Tools 36.0.0 |
| compile / target / minimum SDK | **37.1** (`compileSdk 37` + `compileSdkMinor 1`) / **37** / **29** |

## Contract audit

- Vendored from the committed server tag, not the dirty worktree:
  `api/openapi/v1/openapi.json` at `v1.17.0`. The same file has the same SHA-256 at
  server `origin/main` (`9f15bbd`); the separate uncommitted server worktree's unreleased
  fields were not included.
- OpenAPI 3.1.0, `info.version` **1.17.0**, 267 paths, 328 operations, 444 schemas.
- Byte size **1,001,077**; SHA-256
  `62b9fa6e141eb48f19d6a8a4fe965560a818d994f2c974c25568057bd1247362`.
- Relative to the previous 1.9.0 worktree target: 31 new paths, 39 new operations and 81
  new schemas; no path, operation or schema removed. Most additions are administrative,
  public-profile or interactive-only operations.
- Adopted client surface: complete search counts, version-gated Artist/Release sort,
  Release `trackCount`/runtime fields and `hasPrimaryArtwork`. The exclusions and reasons
  are recorded in [ADR-0017](../adr/0017-api-1-17-catalog-adoption.md).

## Dependency matrix

| Component | Before | After |
|---|---|---|
| Gradle | 9.6.1 | **9.9.4** |
| AGP | 9.5.3 | 9.5.3 (latest stable) |
| Kotlin | 2.4.21 | **2.5.0** |
| KSP | 2.3.14 | **2.3.16** |
| Compose BOM | 2026.06.01 | **2026.12.00** (Compose UI 1.13.1, Material 3 1.5.0) |
| Activity Compose | 1.13.0 | **1.13.1** |
| Lifecycle | 2.10.0 | **2.11.1** |
| Navigation Compose | 2.9.8 | **2.10.2** |
| core-ktx | 1.18.0 | **1.20.0** |
| Media3 | 1.11.1 | **1.11.2** |
| OkHttp / MockWebServer | 5.4.0 | **5.5.1** |
| Coil | 3.5.0 | **3.7.0** |
| Room / DataStore / Coroutines / serialization / Robolectric / JUnit / AndroidX Test | current | already latest stable |
| compile / target SDK | 36 / 36 | **37.1 / 37** |

The compileSdk 37.1 move was required by the latest Compose (UI 1.13.1) and Coil
(3.7.0) AAR metadata. SDK Platform 37.1 was installed locally and is installed by both
GitHub workflows.

## Android gates

Executed with `JAVA_HOME=/usr/lib/jvm/java-21-temurin-jdk`:

```text
./gradlew clean :core:test :app:testDebugUnitTest :app:lintDebug \
  :app:assembleDebug :app:assembleRelease --warning-mode=all --console=plain
BUILD SUCCESSFUL in 1m 54s
117 actionable tasks: 71 executed, 44 from cache, 2 up-to-date
```

Following the instrumentation-only Compose test-rule migration:

```text
./gradlew :app:assembleDebugAndroidTest --warning-mode=all --console=plain
BUILD SUCCESSFUL in 2s
58 actionable tasks: 5 executed, 53 up-to-date

./gradlew :app:lintDebug --warning-mode=all --console=plain
BUILD SUCCESSFUL in 7s
32 actionable tasks: 3 executed, 29 up-to-date
```

| Check | Result |
|---|---|
| `:core:test` | **PASS** — 67 tests, 0 failures, 0 errors, 0 skipped |
| `:app:testDebugUnitTest` | **PASS** — 179 tests, 0 failures, 0 errors, 0 skipped (33 test classes) |
| `:app:lintDebug` | **PASS** — 0 errors, 0 warnings in `app/build/reports/lint-results-debug.xml` |
| `:app:assembleDebug` | **PASS** |
| `:app:assembleRelease` | **PASS** — R8 and `lintVitalRelease` passed |
| `:app:assembleDebugAndroidTest` | **PASS** — instrumentation APK compiled after migrating the Compose test rule to `junit4.v2`; 58 tasks, `BUILD SUCCESSFUL in 2s` |
| Compiler/Gradle deprecation warnings | None with `--warning-mode=all`; a post-test change `:app:lintDebug` rerun also passed in 7s |
| AGP failed-strip packaging note | Removed by explicit keep-debug-symbols declarations |
| `git diff --check` | clean |

The wrapper JAR was regenerated with Gradle 9.9.4 itself and matches the official 9.9.4
checksum; the clean gate above ran with that wrapper. Gradle still prints its optional
configuration-cache suggestion; configuration cache remains a separate, unenabled
build-policy decision.

### Feature evidence

| Feature | Verification |
|---|---|
| Search totals | `MelodeeApiTest.search…` parses `counts`; `LiveMusicCatalogTest.search maps complete server match totals` maps them; headers display only present totals. |
| Catalog sort | API tests verify `sort`/`direction`; `ServerInfoFeaturesTest` verifies the 1.15.0 gate; `CursorPagerTest.a stale continuation generation does not fetch…` verifies stale-chain rejection. |
| Release metadata | `MelodeeApiTest.release detail…`, `LiveCatalogMapperTest`, and `AlbumPresentationTest` cover count, runtime, partial runtime and missing values. |
| Primary artwork | `LiveCatalogMapperTest` verifies false uses the local placeholder for the Release and its detail tracks; true/absent retains owner artwork. |
| Dependency/warning refresh | Clean JDK 21 build, both unit suites, lint zero findings, debug/release assembly; instrumentation APK also compiles warning-free. |

## Not run / limits

| Check | Status |
|---|---|
| Live 1.17.0 server qualification | **NOT RUN** — no live 1.17.0 deployment was available |
| Phone/emulator instrumentation | **NOT RUN at that time** — the clean gate did not run `connectedDebugAndroidTest`; later physical-device instrumentation is recorded in [playback-correctness-2026-12-22.md](playback-correctness-2026-12-22.md) and `VALIDATION.md` §32. |
| Android Auto DHU / physical vehicle | **NOT RUN** — prior DHU evidence is unchanged and no vehicle was available |
| Signed release installation | **NOT RUN** — local release APK is unsigned unless signing environment variables are provided |
| Server cargo/prechecks for the 1.17.0 tag | **NOT RE-RUN** — the tag's committed contract and its recorded release evidence are the reference; the Android client was not newly qualified against a running server |
