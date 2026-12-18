# SivMusic Feature Program Plan

Date: 2026-12-17
Status: Draft for approval (no code until each spec is approved)
Owner: Operator

## 1. Scope

In scope for this program:

| Ref | Feature | Spec |
|-----|---------|------|
| UI | Siv Aurora restyle (shell + primary pages) | S1 |
| 7 | Import hub expansion: Apple Music, YouTube Music, Deezer, Tidal, Last.fm CSV + Spotify account sync | S2 |
| 1 | Offline downloads + cache manager | S3 |
| 2 | 10-band equalizer, bass boost, balance | S4 |
| 5 | Queue mastery (undo, save queue as playlist) | S4 |
| 6 | Local library upgrade (watched folders, tag editor, duplicates, M3U, folders as playlists) | S5 |
| 4 | Smart playlists + local Daily Mixes | S6 |
| 8 | SivMusic Wrapped (upgraded, year-round) | S7 |
| 9 | Desktop lyrics overlay | S8 |

Out of scope for now (revisit later): sleep timer (#3), A-B loop & practice controls, lyric share cards, auto-download rules, playlist health check, collections folders, search operators, cast/multi-room, cross-device sync, plugins/webhooks, shared queue voting in Listen Together, podcast/audiobook extras.

## 2. Guiding principles

- **Local-first.** Every new feature works on-device. Only S2 (Spotify account sync, provider link reads) talks to the network, and only to the provider the user explicitly points it at.
- **Data stays in SQLite** (`state.db`) beside existing user data; schema changes are additive migrations guarded like the existing `ALTER TABLE` checks in `db.rs`.
- **One design language.** All new UI uses Siv Aurora (S1) tokens and components; no feature-specific palettes.
- **i18n from day one.** Every new string goes through `en.json` keys; other locales fall back to English until translated, same as today.
- **Fail closed and bounded.** Caps on list sizes, response sizes, download concurrency, disk budgets, undo history. Long jobs are cancellable and emit throttled progress events.
- **Backups stay complete.** Any new user data (smart playlists, sync selections, EQ prefs) joins the backup allow-lists in `backup.rs`. Machine-bound caches (downloads, mixes cache) are excluded. Tokens live in the credentials/connections section, never in preference backups by default.
- **Tests next to code.** Rust `#[cfg(test)]` unit tests, pure TS helpers with `*.check.ts` (existing runner), fixtures for every external payload parser, manual E2E checklist per spec.

## 3. Spec breakdown and order

Each spec gets its own design doc (`docs/specs/YYYY-MM-DD-<topic>-design.md`), its own implementation plan, and ships independently.

| Order | Spec | Depends on | Rough size |
|-------|------|------------|------------|
| 1 | **S1 — Siv Aurora UI** | — | M–L |
| 2 | **S2 — Import & Sync Hub** (Spotify sync + multi-service import) | S1 hub page shell | L |
| 3 | **S3 — Offline Downloads** | S1 (sidebar entry, row menus) | L |
| 4 | **S4 — Audio & Queue Polish** (EQ + queue mastery) | S1 | M |
| 5 | **S5 — Local Library Upgrade** | S1 | L |
| 6 | **S6 — Smart Playlists & Daily Mixes** | S1, S5 (year/genre metadata) | L |
| 7 | **S7 — SivMusic Wrapped** | S1 | M–L |
| 8 | **S8 — Desktop Lyrics Overlay** | S1 (tokens), existing lyrics engine | M |

S4, S7 and S8 are independent of the rest and can be pulled forward at any time.

### Shared foundation (folded into whichever spec lands first)

- DB migration helper pattern for new tables/columns.
- `AppState` module registration and command/event naming.
- Backup allow-list and diagnostics redaction updates.
- Storage usage categories extended (downloads, covers, offline cache).
- Import source registry seam (`SourceKind`, provider trait/functions) prepared in S2 and reused by S5 (M3U) and S6 (no network).

---

## 4. S1 — Siv Aurora UI (design section 1, awaiting approval)

Recap of the direction already presented:

- **Aesthetic direction:** "Siv Aurora" — navy-ink panels with SivMusic's own teal → sky → violet tri-gradient accent (from the favicon), geometric display face (Oxanium) + Outfit UI text. No Spotify logos, assets or green.
- **Palette:** canvas `#070B16`, panels `#0F1526`, elevated `#171F35`, hairline `rgba(255,255,255,0.06)`, text `#F5F7FF`, muted `#93A0BD`; gradient accent for play button, active nav, progress, hero, focus rings.
- **Shell:** Titlebar → top bar (keeps drag region, account, scrobbler, window controls); Sidebar → "Your Library" with filter chips and Spotify/Import entry; PlayerBar → floating rounded bar; main panel scrolls independently. Radii 12 px panels, 8 px gaps, 10 px cards, 6 px art.
- **Pages:** restyle home, playlist, album, artist, search, library, new Spotify hub; shared cards/rows/dialogs. Deep views (lyrics editor, karaoke, stats, theater, settings tabs) get token/typography polish only.
- **Themes:** Aurora becomes the default preset, plus "Aurora Day" light variant; all 8 existing presets and custom overrides remain.

State coverage required in the spec for every new/restyled screen: first-run/empty, loading/skeleton, partial data, offline, error, and destructive-action confirmation.

---

## 5. S2 — Import & Sync Hub

### 5.1 Spotify account sync

**Auth (Authorization Code + PKCE, no client secret shipped):**

- User creates their own Spotify Developer app and pastes the Client ID into SivMusic's Spotify hub page. Setup accordion documents the exact steps and shows the redirect URI to register.
- Redirect: `http://127.0.0.1:<port>/callback` — IP literal (not `localhost`), path `/callback`. The loopback listener tries a fixed default port first (8890), then an ephemeral port if busy; the exact URI used is sent in both authorize and token requests. This matches Spotify's loopback rule for PKCE apps.
- Scopes: `playlist-read-private`, `playlist-read-collaborative`, `user-library-read`.
- Flow: generate PKCE verifier/challenge (S256) + random `state`; open the system browser via the existing default-browser helper (`ShellExecuteW` path in `lastfm.rs`/`listenbrainz.rs`); local `hyper` server on loopback captures the callback, validates `state`, serves a tiny "You can return to SivMusic" HTML page, and shuts down after first valid code or 5-minute timeout. Listener pattern follows `listenbrainz.rs`.
- Tokens: access + refresh token, expiry, scopes, display name stored under a dedicated settings key classified with the connection/credential keys in `backup.rs`; excluded from preferences backup. Client ID stored as a normal preference. Refresh runs 5 minutes before expiry; `invalid_grant` flips status to "Reconnect needed" without deleting sync config.
- Diagnostics/logs redact tokens and authorization codes.

**Sync model:**

- One-way pull Spotify → SivMusic. Nothing is ever written back to Spotify.
- Entities: owned + followed playlists from `/v1/me/playlists` (paginated) and Liked Songs from `/v1/me/tracks`.
- User picks which playlists are synced. Each synced playlist is a local SivMusic playlist linked to its Spotify source (extends existing `import.rs` source mapping, not a parallel pipeline).
- First sync of a selected playlist runs the existing import pipeline: read tracks → match → review → create local playlist. Later syncs reuse cached matches in `import_matches`, so only new tracks consume search budget.
- **Mirror removals** per playlist, default on: tracks removed in Spotify are removed from the SivMusic playlist. Only tracks linked to that source mapping are eligible; user-added tracks and manually picked matches behave per existing rules. Off switch = keep everything, only add new tracks.
- **Liked Songs:** first sync asks whether to create a new local playlist "Liked Songs" (default) or pick an existing local playlist to mirror into.
- **Cadence:** reuse the existing auto-update loop shape: first pass 120 s after launch, tick every 30 min, each playlist at most every 6 h (`AUTO_EVERY`); manual "Sync now" overrides the per-playlist window. Existing search pacer/hourly budget and cooldown signals stay authoritative.
- **Fallback:** if the Web API refuses a followed playlist's tracks (403/404), fall back to the existing account-free link reader (`spotify::read_link`) for public data; otherwise mark that playlist skipped with a reason.

**New persistence (additive):**

- `spotify_sync` table: Spotify playlist id, local playlist id, kind (`playlist` | `liked`), selected, mirror_removals, last_synced_at, last_status, last_error.
- Existing `import_matches` table unchanged.

**Errors and states (hub page must render each):**

Not configured · connect cancelled · timeout · invalid Client ID/redirect URI mismatch from Spotify · token expired/reconnect · revoked access · rate limited (429, respects `Retry-After`, resumes) · offline (skips quietly, shows last synced) · private/region-blocked playlist (per-row reason) · empty playlist · zero matches found (existing review flow) · partial sync (some playlists failed, others updated).

**Hub UI:**

- Spotify card: connection status, Client ID field + setup steps accordion with copyable redirect URI, Connect / Reconnect / Disconnect, account display name.
- After connect: list of Spotify playlists (owned/followed badges, track count, last synced, status) with per-row sync toggle + Mirror removals toggle; a pinned Liked Songs row; "Sync now" button; global progress reusing import progress events; per-row error text.
- Non-account path stays visible: paste link, upload export zip/CSV, drag-and-drop as today.
- `@/playlist` pages for synced playlists show a small "Synced from Spotify" chip and last-sync time; manual sync shortcut in the playlist menu.

**Tests:** PKCE S256 vector, state mismatch rejection, token refresh with fake clock, pagination, mirror-diff pure function (add/remove/keep rules, manual matches preserved), status transitions, redaction check. Manual: owner account + one additional user under the developer app's User Management (Personal tier limit: owner + up to 5 users; owner needs Premium).

### 5.2 Import hub expansion (feature 7)

Refactor the import entry point into a provider registry: detect source from URL/paste/file, return the existing `SourceList`/`SourceTrack` shape, feed the unchanged matching/review/create pipeline.

| Provider | Accepted input | Read method | Notes |
|----------|----------------|-------------|-------|
| Spotify | link, export zip, CSV, account sync | existing `spotify.rs` + S2 account sync | unchanged fallback |
| YouTube Music | public playlist/album link; signed-in user's own playlists via existing InnerTube client | existing `crates/innertube` browse/continuations | most reliable; no new parsing |
| Deezer | playlist, album, track, artist links | public `api.deezer.com` JSON, paginated | clean public JSON |
| Apple Music | public playlist, album, song links (`music.apple.com/<region>/...`) | parse embedded page JSON-LD / serialized server data | storefront-aware |
| Tidal | public playlist/album/track links (`listen.tidal.com/...`) | parse embedded page JSON | marked "Experimental" in UI; CSV fallback |
| Last.fm / generic CSV | Last.fm export CSV/TSV; generic CSV with Title/Artist/Album/Duration columns | RFC 4180 parser with BOM, quotes, delimiter detection, column auto-map + manual remap UI | covers third-party library exports |

Cross-cutting rules:

- Providers share the HTTP client (`http.rs`), 30 s timeout, single retry on 429/5xx with backoff, response size cap, max 5000 tracks per list, no login prompts for third-party services.
- Link parser recognises each host, shows a service badge in the dialog, and gives a specific message for private/unsupported links.
- Every parser gets trimmed fixture payloads under `src-tauri/tests/fixtures/import/` and offline unit tests.
- UI: Import hub shows "Add from a service" cards + one paste-any-link field; help text per service ("Share → Copy link").

Implementation order inside S2: Spotify sync first (design already scoped), then YouTube Music + Deezer readers, Apple Music, Tidal (experimental), Last.fm/generic CSV. Each reader can ship independently.

---

## 6. S3 — Offline Downloads (feature 1)

**Goal:** pin tracks, albums, playlists, and Liked/local playlists for offline playback; manage storage.

**Backend module:** new `src-tauri/src/offline.rs`.

- **DB:**
  - `offline_tracks`: `video_id` PK, `path`, `song_json`, `itag`, `quality`, `bytes`, `duration_secs`, `downloaded_at`, `verified_at`, `status`, `error`. Completed rows are the offline index.
  - `offline_queue`: `video_id` PK, `song_json`, `state` (queued/running/failed), `progress_bytes`, `total_bytes`, `attempts`, `error`, `added_at` — persisted so an interrupted queue resumes after restart.
- **Downloader:**
  - Concurrency 2; sequential 4 MiB bounded-range requests (the same request shape `audioproxy.rs` uses to bypass streaming throttle), streamed straight to disk (one buffer in RAM per job), atomic `.part` → rename on completion.
  - URL obtained via the existing `AppState::resolve` path; if the URL is expired/403 mid-job, re-resolve once and resume from current byte offset with a `Range` request.
  - Quality choice: **High** (best audio-only stream) and **Data saver** (smallest acceptable audio-only stream); stored per download so playback knows what it has. Audio-only in v1 (video mode keeps streaming).
  - Cap defaults: storage budget setting (Off / 5 / 10 / 25 GB / Custom), checked before enqueue and during run; queue pauses with a clear message when reached.
  - Not downloadable: live streams, podcasts/episodes, and local files (already local).
  - Events: `offline-progress` (throttled ~2/s), `offline-changed` on completion/failure/removal.
- **Playback hook:** in `AppState::resolve`, before local/stream/cache logic, look up `offline_tracks` for the `video_id`. If present and file exists → return `PlaybackData` pointing at the local path (no expiry, no headers, `stream_client: "offline"`). If the file vanished → mark missing, emit `offline-changed`, fall through to streaming. Applies to both normal play and crossfade preload since both go through resolve.
- **Offline-only mode:** setting that refuses stream fallback when a track is not downloaded (clear inline message + skip-to-next behavior consistent with queue rules).
- **Commands:** `offline_list`, `offline_enqueue` (items + optional quality), `offline_cancel`, `offline_remove`, `offline_clear_all`, `offline_set_quality`, `offline_set_budget`, `offline_set_only`.
- **Storage:** extend `storage_usage` and Settings → Storage with a "Downloads" row: count, bytes, clear button. Budget setting lives beside it.

**UI:**

- Track row menu + playlist/album headers: Download / Downloading (progress) / Downloaded (remove) actions; multi-select selection bar gets Download.
- Playlists can be pinned for offline as a unit (download missing tracks in it); pinned playlist tracks subsequently added are queued automatically? — Explicit scope choice: v1 pins download the current track list only; new tracks need a re-run (keeps behaviour predictable).
- Sidebar "Your Library" entry **Downloads** with count/size badge → new `/downloads` page: storage bar, budget indicator, filters (All / In progress / Failed), per-item remove/retry, "Offline only" toggle, empty state.
- Downloaded indicator on track rows everywhere (subtle icon in the duration/meta column, Aurora muted tone).
- Offline-only banner in the top bar when enabled and disconnected.

**Edge cases:** duplicate enqueues deduped; removed/unavailable source track keeps downloaded copy playable; disk full → job fails with message, no partial file left; app quit mid-download → resume; queue items survive restart; crossfade between downloaded and streamed tracks works unchanged.

**Tests:** path/container selection, resume offset math, bounded-range chunk loop against a local test server, dedupe, budget enforcement, DB round-trip, missing-file fallback, UI state helper check tests. Manual E2E: download a playlist, disable network, play through; verify gapless/crossfade; verify storage clearing.

---

## 7. S4 — Audio & Queue Polish (features 2 and 5)

### 7.1 Equalizer, bass boost, balance (feature 2)

- **Player crate (`crates/player/src/lib.rs`):** extend `AudioFilters` with `EqSettings { enabled, preset_id, bands_db: [f64; 10], preamp_db, bass_boost, balance }`.
  - 10 ISO bands (31, 62, 125, 250, 500, 1k, 2k, 4k, 8k, 16k Hz), ±12 dB in 0.5 dB steps, built as an FFmpeg lavfi graph (peaking `equalizer` filters + optional low-shelf `bass` for bass boost + `volume` preamp + `alimiter` headroom guard + stereo `balance`), inserted as a labelled `@eq` lavfi filter between track gain and reverb/stretch in the existing chain builder.
  - Validated with the existing `validate_lavfi` probe; rollback on error like `set_playback_params`; applied to both crossfade decks.
  - Unsupported filter in a build → error surfaced, EQ left off, previous chain restored.
  - Presets: Flat, Pop, Rock, Jazz, Classical, Electronic, Bass Boost, Vocal, Podcast, plus user Custom presets (JSON list in settings).
- **Persistence and commands:** dedicated `eq_get` / `eq_set` commands — Rust is the single source of truth, persists to settings and applies to the live player atomically; applied at startup before first load and in backup preferences. Presets list persisted too.
- **UI:** extend the existing effects dialog (`TempoPitchDialog` / PlayerBar effects entry) into a tabbed audio panel: Speed & Pitch, Reverb, Equalizer. EQ tab: enable switch, preset dropdown, band-curve graph, 10 vertical sliders, preamp, bass boost, balance, reset. Small "EQ on" indicator on the Effects button. Slider updates debounced ~60 ms. `prefers-reduced-motion` respected on graph animation.
- **Tests:** chain-string unit tests for flat/boost/balance/preamp combinations, bounds validation, rollback, preset round-trip; manual listening on stream + local + crossfade.

### 7.2 Queue mastery (feature 5)

Existing: play next, add to queue, remove, move, clear queued, repeat/shuffle, persisted queue panel. Add:

- **Undo queue edits:** bounded in-memory undo stack (20 entries) in the orchestrator for: remove from queue, move in queue, clear queued, shuffle change. Snapshot = queue items + current index + shuffle order. `queue_undo` command; undo restores the list while never interrupting the currently playing item — if it is not in the restored list, it is reinserted at the restored current index. Toast with Undo action after each destructive queue edit; `Ctrl+Z` in the queue panel triggers it. Redo intentionally not included (YAGNI).
- **Save queue as playlist:** `queue_save_as_playlist(name, scope)` where scope = upcoming only / entire queue, with option to exclude autoplay items. Creates a local playlist with the existing local-playlist tables; returns its id so the toast can open it. Uses queue metadata only, no network.
- **UI:** QueuePanel header gets a "Save as playlist" button (dialog: name + scope) and undo button (disabled when stack empty); queue row removals show the undo toast. Listen Together remote mode hides local-only undo/save actions when the queue is owned by the host phone.
- **Tests:** undo stack invariants (bounded, empty, current-item no longer present, idempotence), save-as-playlist selection pure functions, JS state helper checks.

---

## 8. S5 — Local Library Upgrade (feature 6)

Existing base: folder add/remove, startup + manual rescan, `lofty` tag reading, cover extraction, local search.

- **Watched folders:**
  - Filesystem watcher built on `notify` (already a dependency) for each added folder: debounce 2–3 s, filter audio extensions, coalesce events, trigger incremental rescan on a blocking worker; folder removal drops the watch.
  - Per-folder status in Local Music: path, track count, last scanned, auto-watch toggle; "Rescan now" action; unreachable drive (Windows offline path) shows a state instead of purging rows on a transient error.
- **Tag / album-art editor:**
  - Row/album menu → Edit tags dialog: title, artist, album, album artist, track/disc number, year, genre, cover (pick image file or reset). Writes via `lofty` save (preserves untouched frames; embed cover + refresh SivMusic covers cache).
  - Scope rule: only files under watched folders; validate extension/format support; read-only/locked file → clear error, no partial write; update `local_tracks` row and emit `local-changed`.
  - Schema: add `year`, `genre`, `bitrate`, `size_bytes` columns to `local_tracks` (guarded `ALTER TABLE`), populated at scan; gives smart playlists (#6) real year/genre rules.
- **Duplicate finder:**
  - Two-stage: candidate pairs by normalised artist+title (or duration within ±2 s and size ratio), confirmed by streaming SHA-256 of file contents (bounded 2 workers, cancellable, cached by path+mtime+size).
  - Results grouped with path, format/bitrate/size; "keep best" suggestion (highest bitrate/size); actions: remove from library (keeps file), reveal in folder, delete file to OS recycle bin (via `trash` crate) — always confirmed, never silent.
  - Accessible from Local Music → Duplicates tab; scans on demand.
- **M3U import/export:**
  - Import `.m3u`/`.m3u8`: parse `#EXTINF` and paths, resolve relative paths against the file's directory, map to local tracks by normalised path, show unmatched entries; result is a local playlist.
  - Export any local playlist, smart playlist, or local folder view to `.m3u8` with `#EXTINF:duration,artist - title` and UTF-8 BOM option for Windows players.
  - Pure parser/serializer with unit tests (quotes, CRLF, BOM, relative paths, Windows drive letters, extended attributes).
- **Folders as playlists:**
  - Local Music gets a Folders tab: watched roots and their subfolders with audio counts; opening a folder shows a playlist-style view (track/disc/filename order) with Play/Shuffle/Queue actions and a synthetic id `LOCALFOLDER:<encoded path>` handled in the playlist route. Any subfolder under a watched root is allowed.
- **UI:** Local Music page tabs: Songs, Albums, Artists, Folders, Duplicates (Duplicates may move to a dialog if layout crowds). Settings → Local Music lists folders with watch toggles, rescan, last scan. Row menus gain Edit tags, M3U export where relevant.
- **Tests:** m3u parser/serializer fixtures, duplicate candidate/confirm logic, tag round-trip on generated fixture files where format permits, path normalisation (Windows casing/separators), watcher debounce pure logic, DB migration check.

---

## 9. S6 — Smart Playlists & Daily Mixes (feature 4)

**Smart playlists (rule-based, virtual, always current):**

- **Data:** `smart_playlists` table: `id` (autoincrement), `name`, `icon`, `rules_json` (versioned), `sort`, `limit`, `pinned`, `created_at`, `updated_at`. Rules evaluated at open/play time — no materialised track list to go stale. Works fully offline.
- **Rule model (v1):** match `all` / `any` of conditions:
  - Fields: title, artist, album (contains/is/is not); year (is/between/in range); duration (range); `plays` (at least/at most); minutes listened; last played (in last N days / not in last N days / never); first played year; source kind (streamed / local / downloaded); in a given local playlist? (skip in v1); liked? (not available locally — omitted).
  - Sort: plays desc, last played, first played, title, artist, random; optional limit (e.g., 50, 100, 500).
  - Candidate pool: distinct songs from `listen_songs` + `local_tracks` + downloaded tracks + local playlist snapshots, with aggregates joined from `listens`. Evaluated in Rust over the bounded pool.
- **Presentation:** synthetic id `SMARTPLAYLIST:<id>` extends the existing `LOCALPLAYLIST:` handling in the playlist route; shows in Sidebar ("Your Library") when pinned and in Library → Playlists; playlist header shows "Smart playlist" badge, Edit rules, Play/Shuffle, Export M3U (from S5).
- **Editor dialog:** name, icon, match all/any, condition rows (field/operator/value), sort + limit, live preview count + first 5 matches while editing, save/delete (confirm). Starter templates: "On repeat" (plays ≥ 5, sorted plays), "Forgotten favourites" (last played > 90 days, plays ≥ 3), "Discoveries this year", "Local only".
- **Commands:** `smart_list`, `smart_get`, `smart_save`, `smart_delete`, `smart_tracks` (returns playlist-shaped payload + total count).
- **Tests:** rule evaluation unit tests for every operator/field, empty pool, tie-breaking, sort/limit, JSON schema round-trip and version tolerance; JS check tests for rule-builder serialisation.

**Daily Mixes (local, generated on device):**

- 6 mixes named "Daily Mix 1…6" (or "My Mix"), each anchored on one of the user's top artists from the last 90 days (from `listens`), filled with that artist's songs plus songs by artists that co-occur in the user's own listening/playlists, weighted toward tracks not played recently.
- Deterministic per local calendar day: seed = local date + mix index; cached in `mixes_cache (day, payload_json)`; regenerated lazily on first open of a new day, works offline. If fewer than 3 distinct artists exist, generate fewer mixes; brand-new user with no history → section hidden with nothing to compute.
- Displayed as a "Made for you" shelf on Home; each mix has a generated gradient/artwork cover; Play/Shuffle/Queue; "Save as playlist" snapshots it into a local playlist.
- **Tests:** seeding determinism (same day same order), artist-co-occurrence weighting pure tests, cache invalidation by local date, empty-history behaviour.

---

## 10. S7 — SivMusic Wrapped (feature 8)

Building on the existing Recap engine (`stats.rs`, `recap.ts`, `Recap.svelte`, `recapcard.ts`, `save_recap_card`):

- **Always available, not just Dec/Jan:** dedicated Wrapped hub page (`/wrapped`, reachable from Home banner, Stats banner, and Your Library) listing every year from the first listen to the current year: completed years and the current year as "Wrapped 2026 — so far". Opening a year runs the existing full-screen slideshow for that window (`listening_stats` with since/until), trimming slides when data is thin (<10 plays, <20 song-days, etc.).
- **Naming:** visible copy moves from "Recap" to "Wrapped" (i18n keys updated; old keys kept until all locales are migrated).
- **New insights (all on-device from `listens` + `listen_songs`):**
  - Year-over-year line: minutes vs previous year (+/-%).
  - Top decade (using `SongItem.year`), top album(s), top 5 artists/songs.
  - New discoveries: artists and songs first played this year.
  - Loyalty: share of the year's minutes from the #1 artist; repeat-day record.
  - First and last play of the year.
  - Source split: streamed vs local vs downloaded (from `local:` ids and offline index).
  - Streaks: current streak, longest, active days (existing) plus a compact streak strip on the hub.
- **Shareable story deck:**
  - Instead of one card at the end, every shareable slide offers Share: formats **Story 9:16 (1080×1920)**, **Post 1:1 (1080×1080)**, **Banner 16:9 (1200×675)**.
  - New card templates: cover slide (minutes, top artist, top song), "Year in numbers", top 5 songs/artists, heatmap, decade card, comparison card.
  - Rendered client-side to PNG (existing `recapcard.ts` → `save_recap_card` / `copy_recap_card` pipeline, generalised to accept format/filename); plus "Copy caption" with a text summary including hashtag-free plain text.
  - Playlist generation: existing top-songs playlist, plus optional "100 songs of 2026" if not already created.
- **Experience:** Siv Aurora styling, soundtrack toggle and reduced-motion handling retained; slideshow component split into per-slide components under `ui/src/lib/components/wrapped/` (current `Recap.svelte` is 1414 lines).
- **Backend:** extend stats payload with the new fields computed in SQL/Rust, `wrapped_years` command (distinct listen years), generalised card save/copy. Keep `recap_hour_songs` / `recap_song_days` contracts intact.
- **Edge cases:** no listens at all → empty hub with explainer; no listens in a selected year → year card disabled/empty state; timezone-correct year boundaries (existing `yearWindow` local-midnight rule); locale number/date formatting; recalculating while a year is in progress uses "so far" wording everywhere.
- **Tests:** synthetic listens tests for delta/decade/discovery/loyalty/source split, years list, slide trimming rules, card format dimensions and file naming, existing `recap.check.ts` coverage extended.

---

## 10a. S8 — Desktop Lyrics Overlay (feature 9)

**Goal:** a frameless, always-on-top lyrics window that floats over other apps (browser, docs, games in borderless window) showing the current synced line, with a lock mode that ignores mouse input.

**Window:**

- New Tauri `WebviewWindow` label `lyrics-overlay`, created lazily on first open (not at launch, zero cost when unused): decorations off, transparent, always-on-top, skip taskbar, no shadow flicker, resizable by drag handles when unlocked, default 760 × 160.
- **Two modes:**
  - *Interactive* (default): drag anywhere to move, hover toolbar (lock, previous/next line size, settings, close), resize edge.
  - *Locked*: `set_ignore_cursor_events(true)` — fully click-through, no hover chrome; unlock via tray menu, global hotkey, or main-window button.
- **Position and size persisted** per monitor; clamps onto the nearest visible monitor when a display is disconnected; remembers locked state per session, opens unlocked after relaunch (safer).
- **Fullscreen note:** overlays over exclusive-fullscreen apps are not possible on Windows; borderless-window and windowed apps work. Stated in the settings description, no false promise.
- Single instance: opening again focuses/toggles the existing overlay.

**Content:**

- Dedicated lightweight route (`/overlay/lyrics`) loading the same SPA bundle with Aurora tokens; window listens to the existing global playback events and fetches lyrics through the existing `get_lyrics` / source / offset / romanize / translation commands — no new lyrics pipeline. Sync uses `playback_clock` polling at ~60 ms like the main lyrics view, trimmed for a tiny view.
- Displays: previous line (dim), active line (large, weighted by Aurora display face), next line (dim) — configurable line count (1 / 2 / 3); karaoke word-level fill when the source has word timings; **translation** and **romanization** lines toggleable; long lines wrap or shrink to fit on one line (option), title + artist shown briefly on track change ("now playing flash", 3 s) when enabled; interlude indicator (dots/countdown) during instrumental gaps.
- States: no lyrics found → shows song title/artist with a quiet "No lyrics for this track" line (or hide if "hide when no lyrics" is on); paused → dims after a configurable delay; stopped/idle → shows "Nothing playing" followed by fade-out and optional auto-hide of the window; local files work the same as streamed.

**Controls and settings:**

- Entry points: PlayerBar lyrics button long-press/secondary action or a dedicated overlay icon in Lyrics panel, tray menu "Lyrics overlay", Command Palette, and an assignable global hotkey (existing global hotkeys system).
- Settings section (Appearance → Lyrics overlay or its own subsection): enabled toggle, font family (Outfit/Oxanium/custom theme font), font size 20–72 px, text opacity, background (transparent / soft blur panel / solid), accent (follow theme gradient vs single color), line count, translation on/off, romanization on/off, lock-click-through hint, hide-when-paused delay, hide-when-no-lyrics, auto-hide when playback stops, reset position.
- Colors follow the Aurora theme tokens and the active accent so it matches the app in every preset (Aurora, Aurora Day, existing 8, custom accent).
- Reduced motion: no fade/scale animations; line changes swap only.

**Backend:**

- Commands: `overlay_open`, `overlay_close`, `overlay_toggle`, `overlay_set_locked`, `overlay_state` (exists/visible/locked/bounds). Window builder in a small `overlay.rs` module using Tauri's window APIs; show/hide in tray menu; restore-bounds hygiene on monitor change.
- Settings keys: `overlay_*` added to `UI_SETTINGS` (preferences, included in backup); geometry stored separately as a machine-local key.
- No new network calls; no new dependencies expected.

**Edge cases:** multi-monitor DPI scaling (position in physical pixels), monitor unplugged, lock mode while overlay hidden, hotkey conflict, lyrics source changed in main window (overlay follows via its own fetch keyed by video id plus the shared source preference), track with no synced lyrics only plain lyrics.

**Tests:** pure helpers for line layout selection (prev/active/next windowing, wrap threshold, interlude detection), bounds clamping across monitor sets, lock-state transitions, settings round-trip and check tests for overlay state store. Manual: over browser, over borderless game, across 100%/125%/150% DPI, monitor unplug, locked click-through, multi-track transitions and no-lyrics tracks.

---

## 11. Cross-cutting changes

- **Database migrations:** `offline_tracks`, `offline_queue`, `spotify_sync`, `smart_playlists`, `mixes_cache`, plus `local_tracks` new columns (`year`, `genre`, `bitrate`, `size_bytes`). All guarded `CREATE TABLE IF NOT EXISTS` / `ALTER TABLE` checks in `db.rs`.
- **Settings:** EQ settings/presets, offline quality/budget/offline-only, Spotify Client ID + sync prefs, watcher toggles. Settings keys added to `UI_SETTINGS` where the UI writes them through `set_setting`; Rust-owned ones added to `PREFERENCE_KEYS` in `backup.rs`.
- **Backups:** include smart playlists and relevant preferences; exclude downloads/offline queue/mixes cache; connection/credential keys keep their existing dedicated backup section.
- **Storage usage:** add categories for downloads and local covers; maintain `clear_caches` behaviour (never touch user downloads unless explicitly clearing downloads).
- **Accessibility:** every new dialog/popover keyboard reachable, focus-trapped, labels on sliders (EQ bands, volume), reduced-motion variants for Wrapped and mix covers.
- **Performance budgets:** sync/download work on background runtimes with throttled events; no main-thread blocking; rule evaluation and duplicate hashing cancellable; bounded memory per job.
- **Localisation:** new strings keyed in `en.json`; other locale files fall back to English.

## 12. Risks and mitigations

| Risk | Mitigation |
|------|------------|
| Apple Music / Tidal page payloads change | Fixture tests, "Experimental" badge on Tidal, clear error + CSV fallback, provider isolated behind registry |
| mpv/FFmpeg build missing an EQ filter | Runtime `validate_lavfi` probe, previous chain restored, EQ disabled with inline message |
| Stream URL expires mid-download | Single re-resolve + Range resume; failed job leaves no partial file |
| Disk fills from downloads | Budget setting enforced, storage row visible, pause with clear message |
| Spotify Developer setup friction | Step-by-step hub onboarding, copyable redirect URI, link/export fallback stays first-class |
| Local tag write damaging files | `lofty` safe writes, watched-folder-only scope, read-only/locked detection, errors leave original untouched |
| Program scope too large for one plan | Independent specs, each approved and shipped in order; S4/S7 parallelisable |
| Wrapped feels thin with little data | Slide trimming rules and "so far" state; no empty slides |
| Lyrics overlay can't sit above exclusive-fullscreen apps | Documented limitation in settings copy; works over windowed and borderless apps; overlay never steals focus or pauses playback |
| Overlay window harms battery when idle | Window created lazily, closed/hidden when not used, clock polling pauses while paused/hidden |

## 13. Decisions needed before writing specs

1. **Order and packaging** — accept the 8-spec split and sequence (S1 → S2 → S3 → S4 → S5 → S6 → S7 → S8; S4, S7, S8 independent and pullable), or reorder?
2. **Siv Aurora UI (S1)** — approve the direction so its spec can be written first.
3. **Offline defaults** — High quality default, 10 GB budget default, audio-only v1: OK?
4. **Spotify Liked Songs target** — create a new local "Liked Songs" playlist by default, or always ask/choose existing?
5. **Wrapped scope** — year-round hub with "so far" current year + completed past years + story/post/banner share cards: matches what you want from "best SivMusic Wrapped"?
