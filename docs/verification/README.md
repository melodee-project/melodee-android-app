# Verification records

**Current evidence (2026-12-26):**
[api-1.20.2-configurable-pagination-2026-12-26.md](api-1.20.2-configurable-pagination-2026-12-26.md)
— published 1.20.2 contract provenance, server-configured page limits, Android Auto page
composition, invalid-limit recovery, a 44-test USB device regression on a Samsung
SM-S901U1 and clean local gates. Authoritative narrative is
[VALIDATION.md](../../VALIDATION.md) §34. The device suite uses a fixture server; no live
1.20.2 account/server, DHU or vehicle qualification is claimed.

**Prior evidence (2026-12-22):**
[playback-correctness-2026-12-22.md](playback-correctness-2026-12-22.md) — listener-state
isolation, list-level playlist counts, service-owned Shuffle Mix continuation and explicit
playback presence against the then-unreleased additive contract candidate; clean JDK 21
unit/lint/build gates, 30 passing USB instrumentation tests on a Samsung SM-S901U1
(Android 16) against the deterministic fixture server, and remaining live-server/vehicle
limits. Authoritative narrative is [VALIDATION.md](../../VALIDATION.md) §32.

**Prior evidence (2026-12-22):**
[api-1.17-and-dependencies-2026-12-22.md](api-1.17-and-dependencies-2026-12-22.md) — Melodee
API 1.17.0 refresh, consumer catalog additions, latest dependency update, clean JDK 21
build/test/lint gates and remaining live/device/vehicle qualifications. The authoritative
status narrative is [VALIDATION.md](../../VALIDATION.md) §31.

**Prior evidence (2026-12-13):**
[listener-ux-2026-12-13.md](listener-ux-2026-12-13.md) — listener/UX review, quality gates,
phone checks and the local 1.9.0 server prechecks. Phone voice direct-intent and cold-start
evidence is [VALIDATION.md](../../VALIDATION.md) §29; Assistant NLU, Gemini and vehicle
voice were not exercised.

**Historical baseline captures (2026-11-26):**

| File | Contents |
|---|---|
| `android-lint.json` | Early lint summary (0 errors) from the starter baseline. |
| `core-tests.json` | Early core/unit test inventory from the starter baseline. |
| `device-smoke.txt` | Early AVD instrumentation smoke (11 tests) from the starter baseline. |
| `production-smoke.txt` | Early production-origin smoke record from 2026-11-26; it is not a current deployment qualification. |

These JSON/text captures are kept for history. They do not describe the current
2026-12-22 worktree, the 1.17.0 server contract, the 2026-12-13 phone review or the
current instrumentation suite.
