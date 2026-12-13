# Verification records

**Current evidence (2026-12-13):**
[listener-ux-2026-12-13.md](listener-ux-2026-12-13.md) — listener/UX review, quality gates,
phone checks and the local 1.9.0 server prechecks. The authoritative status narrative is
[VALIDATION.md](../../VALIDATION.md) §27. Phone voice direct-intent and cold-start evidence
is [VALIDATION.md](../../VALIDATION.md) §29; Assistant NLU, Gemini and vehicle voice were
not exercised.

**Historical baseline captures (2026-11-26):**

| File | Contents |
|---|---|
| `android-lint.json` | Early lint summary (0 errors) from the starter baseline. |
| `core-tests.json` | Early core/unit test inventory from the starter baseline. |
| `device-smoke.txt` | Early AVD instrumentation smoke (11 tests) from the starter baseline. |
| `production-smoke.txt` | Early production-origin smoke record from 2026-11-26; it is not a current deployment qualification. |

These JSON/text captures are kept for history. They do not describe the current
`6ddf418` branch, the additive 1.9.0 contract, the 2026-12-13 phone review or the current
27-test instrumentation suite.
