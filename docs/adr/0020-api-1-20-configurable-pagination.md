# ADR-0020 — API 1.20.2 target and server-configured pagination

- **Date:** 2026-12-26
- **Status:** Accepted for local implementation; 44-test fixture device regression passed; live 1.20.2, live-account and vehicle qualification pending
- **Related:** [ADR-0014](0014-native-api-v1-device-authorization.md), [ADR-0017](0017-api-1-17-catalog-adoption.md), [ADR-0018](0018-paged-mix-presence-and-list-counts.md)

## Context

The Android client was built against an unreleased 1.17.0-based local server
candidate. Melodee has since published API **1.20.2** (tag `v1.20.2`, commit
`030dc9e0fb35dd7b9a38eac00339b22f6028d58a`). The released contract is
additive: 319 paths, 387 operations and 526 schemas versus 272 / 334 / 454,
with no removed paths, operations or schemas. All 53 added operations are
administrative, so there is no new consumer browsing surface.

The released contract does change a rule the client must follow. Melodee 1.18.0
made pagination limits configurable through `MELODEE_DEFAULT_PAGE_SIZE` and
`MELODEE_MAX_PAGE_SIZE`, and reports them as `defaultPageSize` and `maxPageSize`
on `GET /api/v1/capabilities`. The advertised maximum can be as low as 1 and as
high as 1000. The client previously sent local sizes such as 25, 50 and 100 and
treated every server page as an Android Auto page. Against a deployment with a
smaller maximum, those requests fail with `400 invalid_limit`; a smaller server
page can also make a host treat a non-final numeric page as the end of a list.

## Decision

1. **Target the published 1.20.2 contract.** Vendor the byte-identical artifact
   from the release tag. Keep tolerant parsing and all existing fallbacks for
   older servers.

2. **Use one account-scoped capabilities policy for page sizes.** Parse
   `defaultPageSize` and `maxPageSize`, with the historical 25 / 100 defaults
   when older servers omit them. Normal reads send explicit limits capped by
   the advertised maximum. The app keeps its own small page targets; a server
   maximum of 1000 is permission, not a request target. A server's default page
   size is not used to silently enlarge a UI page.

3. **Use the cursor, not the count, to continue.** Phone lists and cursor-native
   feeds accept a shorter server page and continue through `nextCursor`. The
   persisted Shuffle Mix feed uses server-sized pages so no transient buffer is
   required to survive a process restart.

4. **Keep numeric Android Auto pages full.** The Auto bridge composes successive
   server pages to fill the requested logical page, retaining any unconsumed tail
   in its per-node chain. A client-side buffer offset never becomes a server
   cursor. Only absence or repetition of the server's cursor ends the chain. A
   response that repeats a consumed cursor makes no progress; its rows are
   discarded instead of being appended and duplicated. A request budget that
   would otherwise need unbounded calls fails visibly rather than returning a
   shorter, apparently final page. Search uses the same logical-page rule across
   its per-type cursors.

5. **Recover a changed limit without changing authentication.** An
   `invalid_limit` response on a paged read refreshes capabilities once and
   retries only that rejected read. It is never treated as a login failure, and
   mutations and play reports are never replayed by this path.

6. **Keep the consumer scope narrow.** The administrative Curation, MusicBrainz,
   storage, logs and reporting surfaces are not implemented. Interactive-only
   profile settings and avatar writes remain unavailable to the device
   credential. The new `ep`/`single`/`remix` classifications remain opaque and
   the new WebP avatar support uses the existing image decoder; neither adds a
   product surface.

## Consequences

- A deployment that lowers its maximum stays usable. It may cost more requests
  because a logical page is composed from smaller server pages; correctness is
  preferred to silently losing items.
- A deployment that raises its maximum does not cause larger phone or car pages,
  preserving memory use and existing behavior.
- A server configuration change can recover during a session without signing the
  listener out. A read that still fails after the one retry surfaces its error.
- The client now depends on capabilities before choosing a request size.
  Before discovery completes it uses the historical bounds, and the one-time
  recovery covers the changed-limit case.
- Older servers without the new fields remain supported through the same
  fallback values.

## Alternatives considered

- **Assume the old 100-item maximum.** Rejected: it rejects a supported server
  configuration and gives no correct behavior for a numeric Auto page.
- **Raise client pages to 1000 when allowed.** Rejected: the server ceiling is not
  a product requirement, and larger pages increase response size and memory.
- **Treat a short page as the end.** Rejected: the contract states that
  `nextCursor` is the only continuation signal.
- **Let the server infer pages from stream traffic.** Rejected: this ADR concerns
  listing and would undermine the established playback ownership.
- **Implement the new Curation/admin API additions.** Rejected: they are
  administrative or interactive-only and outside the current Android product.

## Verification

The artifact digest, counts and delta are recorded in
[docs/api/README.md](../api/README.md). Unit tests cover capability parsing and
invalid bounds; MockWebServer tests cover a lowered limit, Android Auto page composition,
shorter cursor-native pages, per-type search composition, no-progress cursor
replay and the one-retry limit recovery. The final 44-test instrumentation suite
passed on a USB-connected Samsung SM-S901U1 (Android 16), including the Media3
duplicate found during that run; the debug build cold-launched to the signed-out
sign-in screen. No live 1.20.2 deployment, live-account UI run, head unit or
vehicle run is claimed.
