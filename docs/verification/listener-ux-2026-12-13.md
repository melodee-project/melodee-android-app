# Verification — listener/UX review, 2026-12-13

**Scope:** the 16-item listener/UX review plus the follow-up configurable shuffle card and
search debounce.
**Android branch:** `feat/api-1.6-and-review-fixes`, code commit `6ddf418`; a documentation-only follow-up is committed separately.
**Server branch:** clean worktree `melodee-api-1.9`, branch
`feat/android-context-and-mix-clean` at `d64a6fb` (base `263c110`), local contract **1.9.0**.

## Environment

| Item | Value |
|---|---|
| Phone | Samsung `SM-S901U1` (Galaxy S22), Android 16 / API 36, 1080×2340 @480 dpi, USB |
| Phone build | repo debug `2026.12.1`, data-preserving upgrade from `0.1.0-starter` |
| Live server used by the phone | the user's remote deployment, native API **1.8.0** (not upgraded) |
| Local server | clean 1.9.0 image from `melodee-api-1.9`; dev DB migrated 85 → 104 |
| Emulator | `Pixel_9_Pro_XL` AVD, headless, Android 17 image |

## Android gates

```text
./gradlew --no-daemon clean :core:test :app:testDebugUnitTest :app:lintDebug \
  :app:assembleDebug :app:assembleRelease
BUILD SUCCESSFUL in 1m 34s
```

- 156 `:app:testDebugUnitTest` tests, 0 failures; `:core:test` also passed.
- `:app:lintDebug`: passed, 0 errors (22 pre-existing version/target warnings and 1 hint).
- Debug and unsigned release APKs assembled; R8/lintVital passed.
- Full instrumentation suite on the AVD: **27 tests, OK** in 130.0s, including
  Settings→Home and long-press Track actions.
- `git diff --check`: clean; working tree clean at `6ddf418`.

### Search and shuffle follow-ups

- One-character search shows the minimum-length hint and sends no `/search` request.
- Two-character search returns grouped results; clearing restores Browse/Quick picks.
- The 400 ms debounce, two-character minimum and unchanged-query skip are unit-tested in
  `SearchPolicyTest`.
- The larger Home Shuffle mix card is the full-width tap target; evidence
  `shuffle-mix-large.png`.

## Server gates (clean worktree)

```text
python3 scripts/contracts.py check       PASS (1.9.0, consumers byte-identical)
python3 scripts/versions.py check        PASS (product/API 1.9.0)
cargo fmt --all -- --check               PASS
cargo check --all-targets --locked       PASS
scripts/do-prechecks.py (disposable DB)  PASS — 39 checks: 38 passed, 0 failed, 1 warning
```

The single warning is the pre-existing reviewed artwork-fixture hygiene warning.

## Phone checks

| Issue | Result |
|---|---|
| 1 Configurable shuffle mix | Pass for personal sources; community disabled on 1.8.0 |
| 2 Track artist/release/year | Pass (search, Quick picks, recent, detail, mini-player, Now Playing) |
| 3 Release artist/year | Pass |
| 4 From Your Library | Pass (random favorite release and fallback logic) |
| 5 Custom avatar | Partial — plumbing/fallback pass; live 1.8.0 has no self avatar route |
| 6 About versions | Pass (app/server/API) |
| 7 Settings→Home / tab roots | Pass |
| 8 Liked songs / favorites | Pass — true counts and Releases section; live account had 0 track hearts |
| 9 Playback release cover | Pass |
| 10 Release cover in lists | Pass |
| 11 Pinned albums first | Pass |
| 12 Your playlists | Pass |
| 13 Long-press actions / Add to playlist | Pass |
| 14 Favorite/dislike badges | Pass for tracks; release/artist share the same index |
| 15 No disliked random content | Partial — client guard pass; 1.9.0 server release/artist filters not deployed |
| 16 Dynamic playlist count | Pass — never `0 songs` |

Screenshots: `app/build/evidence-2026.12.1/` (gitignored local evidence).

## Not run / gaps

- Authorized 1.9.0 deployment of the user's live server; live self-avatar with a custom
  avatar row; live community-rated shuffle and release/artist dislike filtering.
- Android Auto/DHU, physical vehicle, production soak and signed-publication checks.
- The phone's live account retains the test playlist **“Road Testj8”** created by the
  long-press verification; it should be deleted in the server UI.
