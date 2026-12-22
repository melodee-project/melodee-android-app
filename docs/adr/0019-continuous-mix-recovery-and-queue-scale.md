# ADR-0019 — Continuous favorite mix, bounded playback recovery and scalable queue persistence

- **Date:** 2026-12-22
- **Status:** Accepted for local implementation; physical-device fixture verification is recorded in VALIDATION.md; live-server, multi-hour screen-off and vehicle qualification remain pending
- **Related:** [ADR-0005](0005-one-playback-session.md), [ADR-0015](0015-listener-index-display-context-and-mix.md), [ADR-0018](0018-paged-mix-presence-and-list-counts.md)

## Context

ADR-0018 gave a Shuffle Mix a seamless continuation only when the server advertised
both seeded random paging and the mix filters. On every released server up to 1.17.0,
Favorites therefore stopped at the first 100 Tracks. A cold start could also read the
default `false` capability flags before `/capabilities` completed and choose that
limited path. Several failures then interacted badly with long queues:

- refill was gated on `isPlaying`, which is false while ExoPlayer buffers a skip and
  false at `STATE_ENDED`; adding items to an ended player did not resume it;
- there was no listener for player errors, so a transient network change, 416/ETag
  change, 404/410 or decoder error stopped playback until the user intervened;
- `addMediaItems` with shuffle enabled scattered a new page through ExoPlayer's
  shuffle order, including before the current item, and the UI rebuilt every queued
  Track every 250 ms;
- the whole queue was serialized and rewritten to one JSON row every two seconds. A
  sufficiently large queue could exceed SQLite's per-row CursorWindow ceiling, and the
  reader did not catch DAO failures;
- speculative prefetch also downloaded the current track, created competing cache
  writers during rapid skips, and probed all 1,200 queue entries on every schedule.

The server presence contract tombstones an occurrence when a new `playbackId` replaces
it. Replaying every queued presence observation behind an unlimited channel was
therefore both unnecessary and unbounded during skips or offline periods.

## Decision

1. **Favorites always have a continuation.** The phone waits for confirmed
   capabilities when their initial read has not completed, with a bounded non-fatal
   wait. Confirmed seeded+filter servers keep the stable `/tracks/random` cursor;
   confirmed filter-only servers use repeated favorite-only random batches with local
   deduplication and a bounded no-new-batch stop; all other cases, including a failed
   capability probe, use the canonical `/favorites` cursor. Each newly fetched
   favorites-cursor page is shuffled before append. Cursor null, a repeated cursor,
   or a bounded empty-page guard ends the source. A cursorless random source is not
   treated as exhausted merely because it has no cursor. The continuation mode,
   seed, cursor and exhaustion are persisted with the authoritative queue. The same
   favorites-cursor continuation is carried by a voice “play my favorites” request.
2. **Refill follows play intent and can recover an ended player.** The pure policy
   accepts `playWhenReady` and a player phase. Buffering with play intent can refill;
   pause, stop, clear, idle-from-error or an active repeat mode cannot. If a page
   arrives after the queue ended with play intent, the service appends it, seeks to
   the first new item, prepares and resumes. Pause or queue replacement wins over an
   in-flight page. New Tracks are never appended under ExoPlayer's shuffling; if the
   user enables shuffle during a mix, the service preserves the old traversal order
   and appends new physical indices after it.
3. **Recovery is a bounded policy, not blind retry.** Authentication errors never
   retry or skip. An asset/validator change gets one reload from byte zero. Transient
   network/I/O and 5xx errors use a 2/5/10/20/30-second allowance and wait for
   connectivity when offline; exhaustion with a usable network and permanent
   track/decoder errors auto-skip, capped at five consecutive failed Tracks. Only a
   track that reaches READY and actually plays resets the limits. Pending work is
   canceled on user pause, stop, seek, track change or queue replacement. The service
   observes connectivity and never logs exception messages that can contain URLs.
4. **Prefetch cannot race the active stream.** The current Track is protected and
   still reserves budget but is never a whole-track speculative fetch. Cache probes
   and the schedule signature are limited to the planner's active window for bounded
   contexts; `ALBUM` may still inspect the full remaining album. One failed upcoming
   item no longer abandons the rest of the window; authentication/offline failures do.
   Coroutine cancellation reaches `CacheWriter.cancel()` while the blocking write is
   still active and closes its data source.
5. **Queue durability uses rows, not one growing blob.** A v4 Room schema stores one
   small state row and one row per entry, with a transactional DAO. Position-only
   checkpoints update the state row; page appends insert only the new rows. The full
   queue history is retained, so random-favorites deduplication survives restart.
   The legacy `queue_snapshot` JSON is still decoded once for upgrades and is no
   longer written. Loads are guarded end to end and degrade to no snapshot. Saves are
   serialized off the main thread, coalesced, checkpointed every 15 seconds while
   playing and on pause, and never rewritten every two seconds while paused.
6. **Presence keeps the latest state per account.** The reporter replaces a pending
   operation for the same account and sends at most one at a time. The server's
   replacement/tombstone contract makes obsolete updates and clears unnecessary when
   a newer occurrence exists. A final clear remains deliverable.
7. **UI progress is separated from queue structure.** The 250 ms ticker updates only
   time/playing/buffering fields. Queue and order lists are rebuilt on structural
   player/listener events, and the order walk uses a HashSet on both sides. The player
   uses `WAKE_MODE_NETWORK` for active streaming/buffering.

## Consequences

- A listener with more than 1,200 favorites can traverse the full seeded or
  favorites-cursor source without a 100-Track ceiling. A server that offers only
  random favorite batches may stop when fresh random batches stop producing unseen
  Tracks; the client reports that end rather than spinning forever or inventing
  repeats. Track order on the fallback is canonical-page order with each page shuffled.
- More favorites continuation works on servers that do not implement the unreleased
  seeded paging capability. Live-server qualification of the exact server response
  distributions remains required.
- Failures become bounded user-visible interruptions rather than permanent stalls.
  Authentication remains a sign-in decision; this policy never logs out on its own.
- The queue schema migration is additive and backward-readable. A newer app no longer
  relies on one two-megabyte SQLite row, and a corrupt snapshot cannot crash restore.
- `WAKE_MODE_NETWORK` may keep a Wi-Fi lock during active network playback; it is
  released on pause/stop and is not an offline-download feature.
- The physical suite proves the fixture HTTP/player path on a Samsung SM-S901U1
  (Android 16). It does not qualify a live 1,200-Track server, a real multi-hour
  screen-off session or a vehicle.

## Alternatives considered

- **Keep the first-page fallback for old servers.** Rejected: it is the reported
  100-Track ceiling.
- **Loop random requests until all favorites are seen.** Rejected: without server
  exclusions/cursors there is no completion signal and duplicates can spin forever;
  the bounded no-new-batch stop is honest.
- **Treat all player errors as transient and retry indefinitely.** Rejected: it would
  burn data, delay auth decisions, spin through a broken queue and violate user pause.
- **Let the UI fetch the next page.** Rejected: it would fail with the phone screen
  off and create a second queue authority.
- **Keep a single JSON blob and just trim history.** Considered, but it does not
  bound the current/future side of a very large queue. Rows remove the per-row ceiling
  for the whole queue and allow metadata-only checkpoints.
- **Retry every superseded presence operation.** Rejected: the server explicitly
  ignores stale occurrences and replacing operations, so replay is waste during
  skips and offline periods.
