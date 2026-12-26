# ADR-0018 — List-level listener counts, paged Shuffle Mix and explicit playback presence

- **Date:** 2026-12-22
- **Status:** Accepted for local implementation; the server additions were released in Melodee API 1.18.0 (reported as part of the 1.20.2 target). Live/device qualification is still pending. The finite Favorites fallback and JSON queue-blob details are superseded by [ADR-0019](0019-continuous-mix-recovery-and-queue-scale.md).
- **Related:** [ADR-0005](0005-one-playback-session.md), [ADR-0015](0015-listener-index-display-context-and-mix.md), [ADR-0017](0017-api-1-17-catalog-adoption.md)

## Context

A review of the 1.17.0 API integration found three problems that cannot be solved
correctly inside the phone UI alone:

- dynamic playlist rows opened a short-lived evaluation session per row to obtain a
  song count, so a large playlist library created hundreds of POST/DELETE requests
  and evaluation-session pressure. The count cache was keyed only by playlist
  revision, so favoriting, rating, disliking or playing a Track could leave an
  obsolete count on screen;
- a Shuffle Mix was one bounded server page. A listener with more than 1,200
  hearted Tracks could not get past the first 100 Tracks through normal playback;
- Admin Now Playing inferred playback presence from stream requests. Cached audio,
  prefetched Tracks and range requests do not reliably describe the current Track,
  and the server had no way to show when a listen reached the scrobble threshold
  before it ended. Streaming a Track is also not the same fact as reporting a play.

A local listener-state review independently showed that favorite/dislike overrides
survived a full library reload and could outlive an account switch.

## Decision

1. **Playlist counts come from the list projection.** The client requests optional
   dynamic counts with the playlist page; the server computes bounded summaries in
   one request without creating evaluation sessions. Missing means unknown, zero
   means an explicit empty result, and matches beyond the client cap are `N+`. All
   per-row count evaluations, their cancellation path and their revision-only cache
   are removed. A successful local listener mutation or server-confirmed qualified
   play invalidates displayed counts until the next Playlists refresh.
2. **Local listener overrides are account- and load-scoped.** Favorite/dislike
   rendering and toggles share one source of truth. Full reloads and account changes
   clear overrides and increment generations; in-flight reads and actions from a
   superseded account or load cannot apply. The same generation guard covers the
   adjacent rating/pin state.
3. **The playback service owns Shuffle Mix continuation.** A capable server returns
   a seeded, cursor-paged random order. The phone starts the queue through the
   session controller with a persisted mix descriptor; the service refills the next
   page when 90% of the effective queue is consumed, using the same seed and cursor,
   and persists the descriptor with the authoritative queue. It de-duplicates,
   handles failures with bounded retry, discards stale account/queue results and
   continues until the source is exhausted. Repeat modes that already prevent an
   end suspend refilling. No UI timer owns a second queue.
4. **Presence is explicit; the play fact remains terminal.** The service reports
   its current occurrence (playback id, position, listened milliseconds and
   playing/paused state) to an additive native presence endpoint at start, pause,
   seek and threshold crossing, and clears it on completion, skip, stop, queue
   replacement, sign-out or destruction. The server computes
   `scrobbleThresholdReached` from the same policy it uses for qualification and
   shows it in Admin Now Playing. That presence never creates a play. A qualifying
   listen still produces exactly one durable terminal `POST /api/v1/plays` event;
   no second event is sent at the threshold. New clients also mark their stream
   requests as explicitly presence-managed so prefetch and cached-audio traffic
   cannot overwrite Now Playing. Stream inference remains the legacy fallback.

The server additions are additive and capability-gated. The client keeps descriptive
dynamic labels and stream-inferred presence when those capabilities are absent. The
Favorites source no longer degrades to a finite one-shot mix when seeded pagination is
absent: [ADR-0019](0019-continuous-mix-recovery-and-queue-scale.md) adds confirmed-
capability fallbacks and service-owned continuation for older servers. The terminal
play report remains unchanged.

## Consequences

- Dynamic playlist list rendering no longer creates evaluation-session pressure,
  and a count that is unknown is never rendered as zero.
- A listener can play through the complete eligible Shuffle Mix source without a
  100-Track ceiling, including from Android Auto and while the phone UI is not in
  the foreground. The queue grows with the source and ends when the source is
  exhausted; it does not silently repeat Tracks to look endless.
- Now Playing is truthful for cached and prefetched playback on capable servers.
  The Admin UI can show the threshold milestone while a Track continues playing;
  completion clears the row and the history record still carries the terminal
  completion state.
- Presence is best-effort operational state and is never durable history. Losing a
  presence request can leave a stale row until its normal expiry; it cannot lose a
  qualified play, which remains in the durable outbox.
- The full seeded behavior needs the additive server contract. Favorites also work
  through the canonical favorites cursor on older servers; other one-shot sources and
  the precise live-server response distributions remain to be qualified. The 1.17.0
  fallbacks are intentional, not a claim that the new seeded behavior works on 1.17.0.

## Alternatives considered

- **Lazy-load counts one visible row at a time.** Rejected: it still creates an
  evaluation session per row and accelerates session pressure during scrolling.
- **Let a ViewModel timer append the next page.** Rejected: it would fail when the
  phone UI is gone and would create a second source of queue authority.
- **Write a play at the threshold and another at completion.** Rejected: the
  terminal play contract would double-count history or clear Now Playing early.
- **Synthesize an endless mix after source exhaustion.** Rejected: repetition would
  be hidden rather than reported; the existing repeat modes remain an explicit
  listener choice.
- **Keep stream-inferred presence and disable caching.** Rejected: caching and
  prefetch are required for uninterrupted playback, and stream bytes are not a
  reliable current-Track signal.
