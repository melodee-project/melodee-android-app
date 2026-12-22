# Melodee UX Specification

## 1. Global shell

Home / Search / Library / Settings are the four primary phone tabs. Keep their order stable and preserve each tab's useful state. A mini-player appears above navigation once a queue exists, with artwork, track title/artist, actual play/pause and access to Now Playing. It must not cover list content or system gesture areas.

The full player replaces the content surface rather than cramming a full control set into the home page. Back returns to the previous destination without changing music. A Queue view or sheet is reached from the player. No phone Car tab, Offline tab or Download action exists.

The app is authenticated-only; do not show demo content. The bottom bar's selected item always follows the visible destination, and tapping a tab returns to that tab's root. The account's custom avatar (or a display-name initial) appears in the Home header and Settings.

## 2. Home

Use a concise greeting or product title, a prominent but uncluttered artwork-led feature, a small recent/continue group and one or two supporting sections. Use a horizontal row where it avoids showing too much at once. Do not render every library category on the first screen. A recommendation label is truthful to its data source.

Tapping an album opens its details or plays according to the explicit affordance; the play control starts the album queue. Home must not automatically reset existing playback when revisited. “From Your Library” shows a random favorite release, else the release with the most favorited/rated tracks, else the recent/first album. The prominent Shuffle mix card opens a small sheet: source (Everything / My favorites / My rated / Community rated), an inclusive minimum rating when rated, and a “Shuffle now” action; disliked tracks, releases and credited artists are always excluded. “Your playlists” prefers owned playlists, then public/shared, then dynamic, and is hidden when empty.

## 3. Search

A prominent search field and clear results grouped by useful content type. Keep the field instantaneous, debounce the network at 400 ms, require at least two characters, and keep previous results visible with a small progress bar while a new query is pending. Debounce/cancel requests in live mode and preserve the user's query. Distinguish no matches from network failure. Keyboard and back behavior are predictable. Track results show artist · release · year and the release cover; release results show artist · year. Search section headers show complete server match totals when the server publishes them; a missing total is omitted rather than inferred from loaded rows. Each result shows the account's favorite/dislike state for its own track, release or artist. Long-pressing a track opens favorite, dislike and Add to playlist.

## 4. Library and details

Prioritize albums, artists, playlists and favorites. Detail screens have artwork, title, useful metadata and one primary playback action, followed by ordered tracks. Track rows show title, artist · release · year, duration and the release cover. Release detail uses the server's track count and runtime when available, marks a partial runtime as a lower bound, and never invents an absent runtime. Library → Albums and Artists offer sort choices only when the connected server supports them; the historical order stays the default and changing sort starts a new cursor chain. The favorites card keeps an honest track count with loading/error/retry states and shows favorite release/artist counts; Library → Favorites has Releases, Artists and Songs sections. Pinned releases appear in a Pinned section above the paged album grid and are not repeated. Put secondary queue/playlist actions in an overflow. Preserve album-disc order. Long lists remain performant and must not fan out unbounded detail requests.

A cache status is not a download status. Do not add downloaded filters or offline badges. If a diagnostic view exposes cache coverage, it must be clearly about temporary playback protection.

## 5. Now Playing and queue

Give artwork breathing room. Show the release cover, track title/artist and release · year, elapsed/total time, a usable seek control, previous/play-pause/next, shuffle and repeat. Keep tertiary actions secondary. The 1–5 rating shares the tertiary action line with favorite, dislike and pin, and the artwork yields height so the full control set fits a compact 360 × 780 dp phone without scrolling; short or very large-font configurations retain a scroll fallback. Transport controls mirror Media3 state; no separate timer simulates playback. Favorite state is functional only if backed by an actual repository.

Queue order is the playback order, including shuffle. Reordering, Play Next and removing a track update the same service-owned queue and prefetch priorities. An active entry is identifiable without color alone. When a user pauses during a fault, reconnection must not override that choice.

## 6. Settings

Organize a short list of clear groups: connection/account, playback, temporary cache and network policy, appearance, connected experiences and diagnostics. Show advanced details only when useful. Proposed cache tuning does not need to become a page of expert controls. Normal token renewal has no switch; reliable authentication is baseline behavior.

Android Auto preferences explain automatic availability when connected and host-controlled launch/resume. The app must not offer a misleading guaranteed “launch automatically” behavior it cannot enforce. The user does not need to launch a car mode manually. Settings shows the account avatar and an About dialog with the app version, connected server version and native API version (or an honest unavailable/not-connected state) plus a refresh action.

## 7. Failure and recovery language

| Situation | UX |
|---|---|
| Normal token refresh | Invisible; preserve controls and playback. |
| Brief connection loss with cached music | Continue; show a subtle status only if it helps. |
| Cache exhausted | “Waiting for connection” with retained position and a useful retry action. |
| Server unavailable | Explain server reachability; do not call it a wrong password. |
| Confirmed expired/revoked login | Clear account action; preserve queue identity where appropriate. |
| Missing artwork | Branded neutral placeholder with stable layout. |
| Empty library/search | Explain state and a relevant next action. |

## 8. Android Auto information architecture

Candidate roots: Home, Library, Playlists and Favorites. Home includes Continue listening, recent items and a bounded set of useful shortcuts. Library groups large artist/album collections meaningfully. Search and voice resolve to a predictable queue rather than an arbitrary first match when ambiguity matters.

Android Auto chooses layouts, item limits and action presentation. Artwork, metadata, hierarchy and reliable session behavior are the app's main design responsibilities. Test with the DHU and real supported hosts; phone mockup fidelity is not evidence of car usability.
