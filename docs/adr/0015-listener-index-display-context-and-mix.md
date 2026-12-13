# ADR-0015 — Listener index, track display context and configurable shuffle mix

- **Date:** 2026-12-13
- **Status:** Accepted for local implementation on `6ddf418`; live 1.9.0 deployment and vehicle qualification pending
- **Related:** ADR-0001, ADR-0002, ADR-0005, ADR-0006, ADR-0013, ADR-0014
- **Contract:** [docs/api/MIGRATION-MATRIX.md](../api/MIGRATION-MATRIX.md),
  [docs/api/CONTRACT.md](../api/CONTRACT.md), [docs/api/openapi-v1.json](../api/openapi-v1.json)

## Context

The listener/UX review found that the app could not answer basic questions from its data:

- Track summaries from `/tracks`, `/search`, `/favorites`, `/tracks/random` and
  `/history/recent` carried only a title and duration. Rows therefore could not show the
  artist, release or release year, and their artwork was the track route's generic
  placeholder rather than the release cover.
- Favorite/dislike/pin state was loaded per entity detail; search and list rows had no
  account-scoped index to render badges, pinned albums or a truthful Home highlight.
- The Home “Shuffle mix” was a single server-random read with no user choice, and the
  server's random endpoint excluded disliked tracks but not tracks on a disliked release
  or by a disliked artist.
- Playlist creation/append was not implemented, so a long-press track surface could not
  offer Add to playlist.
- The 1.8.0 server exposed custom avatars only through the interactive/admin surface.

The coordinated clean server worktree (`melodee-api-1.9`, branch `feat/android-context-and-mix-clean` at `d64a6fb`) adds additive 1.9.0 fields and endpoints for all of these.
Android must remain useful on a 1.8.0 server, so the client uses feature detection and
bounded fallbacks rather than assuming the new payload.

## Decision

1. **One account-scoped `ListenerIndex`.** The portable user-state export is mapped once
   into favorite/disliked track/release/artist sets, track ratings, pinned releases and
   track→release identity. Row badges, the pinned album section, shuffle eligibility and
   the Home highlight all read this index. Local mutations update it in place. It is
   cleared on account change and logout.
2. **Server-first display context, bounded fallback.** `Track` gains `releaseYear`; the
   mapper prefers additive server context and release artwork. When a server omits a
   field, a bounded per-track resolver (track detail plus one release detail, four in
   flight, LRU-bounded results) fills only facts the server returned. Nothing is invented.
   Playback resolves the starting track before building its MediaItem so the player cover
   is the release cover.
3. **Configurable shuffle mix.** A persisted `ShuffleMix(source, minRating)` supports
   Everything, Favorites, My rated and Community rated. Personal sources use the existing
   favorites/MQL reads before the extended random filters exist. Community sources remain
   disabled unless `/capabilities` advertises both `mixFilters` and `communityRatings`.
   Every source is finally filtered through `ListenerIndex.disallows`.
4. **Additive 1.9.0 contract.** Track context fields, random dislike/rating filters,
   `GET /favorites/releases`, `GET /profile/avatar` plus `Principal.avatarRevision`,
   portable release identity, playlist import/entry append and capability flags are
   consumed through the existing `MusicCatalog` boundary. The app never sends a filter
   whose capability is absent.
5. **One track-action host and one tab-selection rule.** A composition-local long-press
   action opens a single Track actions dialog (favorite, dislike, Add to playlist). A
   `NavController` destination listener is the only source of bottom-tab selection, and a
   tab tap pops to that tab's root.

## Consequences

- A 1.8.0 server keeps working: rows may make bounded detail requests until the server is
  upgraded; community mixes and the self avatar are visibly unavailable rather than
  silently wrong; favorite releases fall back to portable ids plus release details.
- The app makes no unbounded per-row fan-out on a 1.9.0 server because the list payload
  carries the context.
- The `ListenerIndex` is derived from the complete portable export, not from paged lists;
  a very large account may need the export bounded/cached in a future iteration.
- Server deployment is required for the custom avatar and community-rated mixes. The
  client implementation and server contract/tests exist, but live acceptance on the
  user's remote server is pending an authorized 1.9.0 deployment.

## Alternatives considered

- **Derive everything client-side from per-track detail calls.** Rejected for normal list
  rendering: it is an O(rows) request fan-out and still cannot filter random candidates by
  release/artist dislike safely.
- **Add only a client-side release-artwork URL.** Rejected because artist/release/year
  text still requires context, and a random track's release identity is server-owned.
- **Treat community ratings as a client computation.** Rejected: the only community field
  is `community.has_rating`; an average/threshold must be computed server-side and must
  respect opt-in consent.
- **Use the admin avatar route.** Rejected: it requires `admin_accounts`, which a normal
  listener device credential does not hold.

## Verification

- Unit: `ListenerIndexTest`, `ShuffleMixTest`, `HomeFeatureTest`, `PlaylistPresentationTest`,
  `TrackMetadataTextTest`, `LiveCatalogMapperTest`.
- API: `MixApiTest` (random filters, MQL, favorite releases, playlist import/append).
- Phone (1.8.0 live server): track/release/year rendering, release artwork, Home highlight,
  playlist strip, pinned section, dynamic count, long-press actions, badges, About versions,
  Settings→Home and detail→tab-root navigation.
- Local 1.9.0 server: clean branch `feat/android-context-and-mix-clean` at `d64a6fb`; server prechecks 39 checks (38 passed, 1 pre-existing fixture warning), contract/version/fmt/check all pass; migrations applied;
  the connected phone remains on the remote 1.8.0 deployment until an authorized upgrade.
