# ADR-0016 — Phone voice playback, App Actions and assistant boundaries

- **Date:** 2026-12-13
- **Status:** Accepted for local implementation; Assistant NLU routing, Gemini and vehicle qualification pending
- **Related:** ADR-0005, ADR-0011, ADR-0014, ADR-0015
- **Builds on:** the one `MediaLibrarySession` and the account-scoped live catalog

## Context

A user asked for the phone command "OK Google, ask Melodee to play Rosalinda's Eyes by
Billy Joel" to play through the app. The implementation had four gaps:

- No App Actions capability or `MEDIA_PLAY_FROM_SEARCH` Activity existed, so Assistant had
  no fulfillment target for the classic app-action path.
- `PlaybackService.onConnect` accepted the same UID, trusted system controllers and the
  media-notification controller only. An assistant arriving as an ordinary controller was
  rejected, so even the media-session path could not start playback.
- Media3 turns `onPlayFromSearch` into `setMediaItems` with `RequestMetadata.searchQuery`
  and the original extras. The app's resolver searched the raw sentence as a track title.
  The server's track search matches title text only and does not strip apostrophes, so
  "Rosalindas Eyes by Billy Joel" could not match the stored "Rosalinda's Eyes".
- The server's `/tracks` endpoint already supports `q`, `artist` and `release` filters, but
  the Android API layer did not send them.

Google has also changed the assistant surface. The classic Google Assistant used App
Actions built-in intents; Gemini replaced it on Android phones in September 2026 and does
not read App Actions. Gemini's phone media routing is a Google-side partner list
(iHeartRadio, Pandora, Spotify at the time of writing). AppFunctions is the successor
developer API but is an experimental preview and requires Connected Apps Platform
participation. Neither can be enabled by an app manifest declaration.

## Decision

1. **Keep one player and one queue.** Add a headless `VoicePlayDispatchActivity` and an
   `actions.intent.PLAY_MEDIA` capability in `res/xml/shortcuts.xml`. The Activity binds a
   normal `MediaController` to `PlaybackService`, submits one search request and finishes
   before `onResume`. It never owns an ExoPlayer, token timer or queue. It is an
   App-Actions-only shim, because App Actions can target only an Activity.
2. **Resolve typed slots, not the spoken sentence.** Parse
   `MediaStore.EXTRA_MEDIA_TITLE`, `EXTRA_MEDIA_ARTIST`, `EXTRA_MEDIA_ALBUM`,
   `EXTRA_MEDIA_PLAYLIST` and `EXTRA_MEDIA_FOCUS`; fall back to splitting an unstructured
   "title by artist" sentence. Normalize apostrophes, accents, case and punctuation for
   ranking, and try the original, normalized, first-token and singular-first-token forms.
   A title match by the wrong artist never wins when the assistant supplied an artist.
3. **Use the server's filters.** Extend the API/catalog seam with
   `searchTracks(title, artist, release, limit)` backed by `/tracks?q=&artist=&release=`.
   Every lookup is one bounded page or one album expansion. A voice request never walks
   the library. A resolved song queues its album and starts at that song; an album starts
   at track one; an artist starts at its first server-listed release. "Play my favorites"
   and "play my liked songs" read the canonical favorites page, remove disliked tracks
   through the account listener index, shuffle it and start a `RADIO` queue — the same
   favorites mix as Home's Favorites shuffle.
4. **Narrow controller trust.** Named assistant packages
   (`com.google.android.googlequicksearchbox`, the Gemini app, the standalone Assistant and
   the automotive assistant) receive player commands only, never library-browse commands.
   The service still resolves every submitted media id against the authenticated catalog,
   never accepts an external media URI, and leaves arbitrary controllers rejected.
5. **Be explicit about the assistant surface.** Android Auto voice and transport controls
   continue to use the media session. The classic Assistant App Actions path is provided
   where the classic Assistant still exists. Phone-side Gemini is not supported and cannot
   be made to route to Melodee from app code; AppFunctions is recorded as the future
   direction, not implemented in this change.

## Consequences

- The recommended phrase is **"Hey Google, play Rosalinda's Eyes by Billy Joel on
  Melodee"**, not "ask Melodee to play…". "Ask <app> to…" was the deprecated
  conversational-action invocation; `PLAY_MEDIA` is the media built-in intent. If a
  direct or legacy intent still contains the retired prefix, the client strips it and
  resolves the remaining "play …" request; that does not make Google generate the intent.
- App Actions registration is Google-side and best-effort. A sideloaded build may not be
  indexed until the app is published through Play Console and the device re-indexes; the
  `adb` entry point remains testable without Assistant.
- On a Gemini-only phone, "play … on Melodee" is refused by Gemini before any intent
  reaches the app. Transport commands ("pause", "next") can still operate the active
  session, and Android Auto voice still works through the media browser/session.
- An artist request starts one release, not a popularity-ranked artist mix: the native
  contract has no artist top-tracks endpoint. Playlist voice resolution scans one bounded
  page because the contract has no playlist search endpoint. Favorites are limited to one
  bounded favorites page (100), not the whole account.
- The headless Activity is exported because Assistant must launch it. It accepts only the
  documented search action and text slots; it cannot submit a media URI. The service
  remains the only player and the catalog remains the only media authority.

## Alternatives considered

- **Add a conversational action so "ask Melodee to play…" works.** Rejected: Google
  discontinued conversational actions in June 2023.
- **Implement AppFunctions now to reach Gemini.** Deferred: the API is experimental,
  Android 16+, and Gemini access requires the Connected Apps Platform preview and Google
  approval. Shipping it would add an unverified dependency and would not make the app
  appear in Gemini's partner list.
- **Accept every controller so Assistant can connect.** Rejected: it exposes playback to
  arbitrary apps. The allowlist grants the minimum command surface and the catalog still
  validates every media id.
- **Implement `onPlayFromSearch` as a `MediaLibraryService` callback.** Rejected: Media3's
  legacy session stub already translates it into `onSetMediaItems` with a search query.
  The app handles that request instead of inventing a non-existent callback.
- **Search the raw sentence client-side across the whole library.** Rejected: unbounded
  and wrong. The server filters title and credited artist before the page limit.

## Verification

- Unit: `VoicePlaybackTest` (slot parsing, sentence split, punctuation/accent
  normalization, scoring), `VoicePlaybackResolverTest` (apostrophe mismatch, wrong-artist
  rejection, album path) and `VoiceControllerPolicyTest`.
- API: `MelodeeApiTest` proves `q`, `artist` and `release` are sent as query parameters.
- Device (SM-S901U1, Android 16/API 36, live 1.8.0 account): direct
  `MEDIA_PLAY_FROM_SEARCH` intents to `VoicePlayDispatchActivity` played
  "Rosalinda's Eyes", "Piano Man", the *52nd Street* album, a Billy Joel artist queue and a
  randomized favorites queue; a no-match request did not crash. See
  [VALIDATION.md](../VALIDATION.md) §29.
- Not run: the actual Assistant NLU phrase, App Actions indexing on a Play-published
  build, Gemini routing (known unsupported), DHU/vehicle voice, and a multi-hour soak.
