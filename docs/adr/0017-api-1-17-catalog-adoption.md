# ADR-0017 — Melodee API 1.17.0 adoption and catalog enhancements

- **Date:** 2026-12-22
- **Status:** Accepted for local implementation; live-server and device qualification pending
- **Related:** [ADR-0014](0014-native-api-v1-device-authorization.md), [ADR-0015](0015-listener-index-display-context-and-mix.md)

## Context

The Android client targeted a local **1.9.0** contract from the coordinated
`melodee-api-1.9` worktree. Melodee then published **1.17.0** (tag `v1.17.0` at
`4e6ed95737350e189bb847d1cafde475988019e4`). The released contract has 267 paths,
328 operations and 444 schemas, up from 236 / 289 / 363 at 1.9.0, with no paths,
operations or schemas removed. Its additions include:

- complete search match totals (`Search.counts`);
- optional sort/direction on `GET /artists` and `GET /releases`;
- Release-detail `trackCount`, `runtimeMs`, `runtimeKnownTrackCount` and aliases;
- optional `hasPrimaryArtwork` on Release summaries and details;
- interactive-only public-profile settings and avatar mutations, public profile
  reads, and a large administrative surface for artwork management, release merge,
  ingest diagnostics and MusicBrainz/Wikidata identity.

The Android product remains a streaming client with the fixed Home / Search /
Library / Settings navigation. It authenticates with a device automation credential,
not an interactive session with recent authentication, so it cannot use the new
interactive-only profile writes. Administrative operations are outside the consumer
client. The user asked to move to the latest API and add the relevant client-facing
features.

## Decision

1. Vendor the byte-identical OpenAPI artifact from Melodee tag `v1.17.0` and record
   its provenance, counts and digest. Treat it as the native v1 target, while keeping
   tolerant parsing and feature fallbacks for older deployments.
2. Adopt these client features:
   - **Search totals** — map `Search.counts` to complete song/album/artist totals and
     show them in search section headers. Absent counts stay unknown; loaded pages are
     never presented as totals.
   - **Catalog sorting** — expose server sort choices for Library → Albums and
     Artists. The capability has no dedicated flag, so the control is offered only
     when `serverVersion` is at least 1.15.0. The default remains the historical
     server order. Changing sort resets the pager generation and cursor chain, and the
     pager rejects a continuation from a superseded generation before making a request.
   - **Release metadata** — map `trackCount`, `runtimeMs` and
     `runtimeKnownTrackCount`; show the complete count and runtime. A runtime known for
     fewer tracks than the release contains is labelled as a lower bound (`+`), and an
     absent runtime is omitted.
   - **Primary-artwork availability** — when `hasPrimaryArtwork` is false, use the
     bundled release placeholder for the Release and its detail track rows instead of
     requesting owner artwork. A true or absent flag keeps the existing same-origin
     owner-artwork path and server fallback.
3. Deliberately do not add:
   - administrative artwork, release-merge, identity, storage or ingest operations;
   - interactive-only public-profile settings and avatar upload/remove, because the
     device credential cannot satisfy their recent-authentication contract;
   - public-profile browsing, which is a separate social surface outside the current
     product navigation and requirements;
   - a UI for `maxArtworkBytes`, because the app has no image-upload surface.

## Consequences

- The app can use the current catalog contract while remaining compatible with older
  servers: missing counts, runtime fields, primary-artwork flags and the historical
  sort path all fail safe rather than inventing values.
- Sort gating is version-based because the server did not add a capability flag. If a
  future deployment changes sort semantics, it needs a capability or a new decision;
  the client will not silently reinterpret a server's historical order.
- The static `hasPrimaryArtwork` optimization changes only which request is made, not
  the rendered artwork contract. A false summary uses the same local placeholder the
  server would have returned.
- Search totals and sort controls are client additions backed by unit tests and
  MockWebServer evidence. They are not yet exercised on a live 1.17.0 server. Public
  profiles, interactive profile writes and the administrative surface remain
  unimplemented and are not implied by the vendored contract.

## Alternatives considered

- **Implement every new 1.17.0 operation.** Rejected: most are administrative or
  interactive-only, and public profiles are a new product surface not required by the
  current client.
- **Send sort parameters unconditionally.** Rejected: an older server would ignore them
  while the client might label results with a sort it did not receive. Version gating
  preserves the historical order until the feature is known to exist.
- **Treat missing search counts as zero.** Rejected: that would present a partial page
  as a complete result set and repeat the false-count failure mode already prohibited
  for dynamic playlists.
- **Ignore `hasPrimaryArtwork`.** Rejected: using the flag avoids an unnecessary
  owner-artwork request while preserving the same placeholder for servers that omit it.

## Verification

- [VALIDATION.md](../../VALIDATION.md) §31 records the contract provenance, the changed
  client behavior, the dependency refresh and the exact unit/lint results.
- Unit tests cover search-count parsing and mapping, sort query formation, the
  server-version gate, Release count/runtime/artwork mapping, runtime formatting and
  stale-generation cursor rejection. No Android Auto, live 1.17.0 or vehicle evidence is
  claimed.
