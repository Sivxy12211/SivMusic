# SivMusic V2 — Layout Relayout Design

Date: 2026-12-18
Status: Approved in brainstorm (Sections 1–5), design doc awaiting final review before implementation plan
Scope: Placement and layout of all chrome, controls, panels, settings and pages. No visual restyle.

## 1. Context

SivMusic V2 shipped with the Aurora design system, but the placement of navigation, controls and page actions grew piecemeal. Five concrete layout problems were identified:

1. Navigation, transport and status controls are scattered between a left sidebar, a top titlebar, a bottom player dock and several floating panels.
2. Screens carry too many competing buttons at the same visual weight.
3. The player competes with page content for vertical space and opens overlays over it.
4. The Settings dialog still uses a long left rail that wastes horizontal space and pushes the body narrow.
5. Page-level information architecture duplicates global chrome (a second search field and history shortcut on Home, Wrapped/Import buttons scattered across pages, inconsistent title rows and action placement).

Motivation: the current button/control placement feels close to Limusic's layout. The goal is a placement that is unmistakably SivMusic's own, without touching colours, typography, theme or brand identity.

## 2. Goals and non-goals

### Goals

- One relayout of the entire shell, player, pages and Settings dialog.
- All five layout problems resolved with a single coherent placement system.
- Preserve every existing behaviour, setting, data file, shortcut, locale and Rust/backend contract.
- Keep the animation-rich character using the existing motion tokens, compositor-friendly properties and `prefers-reduced-motion`.
- Hold WCAG 2.2 AA, 60 FPS, no playback stutter, minimum window width 900 px and all 26 active locales.

### Non-goals (explicitly untouched)

- Colours, themes, Aurora surfaces, typography and font sizes of existing hero headings, radii, shadows, icon set, motion token values.
- Rust crates, Tauri commands, capabilities/CSP, libmpv pipeline, audio DSP, karaoke/ONNX runtime, listen-together protocol, SQLite schema, migrations and user data.
- Playback logic, queue semantics, lyrics timing, search backend, import pipelines, updater, global hotkeys, Discord RPC, Last.fm scrobbling.
- Copy: only one new i18n key (`nav.integrations`), English fallback in the other 33 locale files; existing translations untouched.
- Dependencies: no new npm or Cargo packages, no new stores, no second playback authority.
- Settings keys: all remain identical, including `tabbedPlayer`, `classicPlayer`, `nowPlayingPill`, `playerAlbum`, `coverLyric`, `artworkBackground`, `emptyClickTogglesPlayer`.

## 3. Decision summary

The shell chosen in brainstorm is **Option A — Deck & Inspector**:

- A single-row top command deck replaces the sidebar + titlebar split for navigation.
- A full-height stage sits below the deck.
- A permanent right Now Playing rail (expanded 320 px at ≥ 1180 px, 68 px strip at < 1180 px) replaces the bottom player dock.
- There is no left sidebar and no bottom dock.
- Settings remains a floating dialog; only its internal layout changes.
- Existing `QueuePanel` / `LyricsPanel` / `CommentsPanel` overlays are retired; their views render inside the rail body and the full Now Playing view's tabs column.

## 4. Shell layout (Section 1)

### 4.1 Structure

```
[ data-app-shell: relative flex h-screen overflow-hidden ]
  deck  (header, single row, drag region where chrome allows)
  body  (flex row, min-h-0, gap 8px, padding per existing stage inset conventions)
    stage (data-app-stage, flex-1, rounded-2xl card sheet, overflow-hidden)
      main (data-app-main, overflow-y-auto — the only page scroller)
    rail  (data-player-bar on root; 320 px expanded ≥ 1180 px, 68 px compact < 1180 px)
```

- Rail is a sibling card sheet with the same 8 px gap the dock used to have.
- Rail width is constant per breakpoint and never animated, so the stage never reflows.
- No full-app `backdrop-filter` / glass is introduced.
- When `video.hole` applies (Linux native video), existing transparent-hole behaviour is preserved.

### 4.2 Deck — left side (in order)

1. **Brand** — existing logo + wordmark. Click goes Home. Serves as drag region when the window chrome allows. Wordmark hides at narrow widths only if the active locale overflows (German stress test).
2. Divider.
3. **Home** tab.
4. **Search** tab.
5. **Library ▾** — split control: label navigates to Library; chevron opens a Playlists popover.
6. **More ▾** — menu: Import, Downloads (with badge/count), History (new home for History shortcut), Stats, Wrapped, Discord (footer link). The trigger displays the active page name when the current route lives in More (e.g. "Downloads ▾", "History ▾").

The existing sidebar playlists list moves into the Library split-button popover; its item interactions are unchanged.

### 4.3 Deck — right side (in order)

1. **Status chips** — import progress (only while an import runs); offline-only indicator (click → Downloads). Render only when real.
2. **Back / Forward / Refresh** group.
3. **Integrations ▾** — menu: Paste link, Listen Together, Discord RPC, Last.fm. Trigger shows an active dot when any integration is active. Under 1180 px the trigger drops its text label and keeps icon + dot.
4. **Theme toggle** (sun/moon).
5. **Settings gear**.
6. **AccountMenu**.
7. **Mini player**.
8. Divider.
9. **Window controls** — honour `win.chrome === 'off'` exactly as today.

### 4.4 Removed from chrome

- Separate search icon (Search tab plus Ctrl+K palette are the way in).
- Sidebar collapse toggle (rail auto-switches at 1180 px).
- Titlebar Theater button (Theater lives in the rail ⋯ menu and the existing full-view/theater rules).

### 4.5 Overlays relocated

- Toasts, update banner and recovery notice anchor bottom-right **inside the stage**, above the 32 px bottom gutter.
- Back-to-top moves to bottom-left inside the stage (Section 6.2), so the two never collide.

### 4.6 Data attributes and i18n

- `data-app-shell`, `data-app-stage`, `data-app-main` stay on their existing logical containers.
- `data-nav-rail`, `data-nav-item`, `data-nav-active`, `data-nav-indicator`, `data-nav-playlists` from the old sidebar are removed or remapped to deck tabs where tests rely on them (decided during implementation; no test may quietly lose coverage).
- New key: `i18n` namespace `nav.integrations`, English fallback in all 34 locale files.

## 5. Now Playing rail and full view (Section 2)

### 5.1 `PlayerRail.svelte`

New component replacing the placement role of `PlayerBar.svelte`. Root carries `data-player-bar`; play button keeps `data-play-button`; artwork keeps `data-player-art`.

Header (top, fixed height row):

- 28 px cover thumbnail — click returns to **Now** mode.
- Mode label — reads `Now Playing` / `Lyrics` / `Queue` / `Comments` (reuses existing `player.*` strings where present).
- Mode toggles, exclusive: **♪ lyrics · ≡ queue · ❝ comments · ⤢ expand · ⋯ menu**.
  - Clicking a lit mode toggle returns to Now.
  - Comments toggle is hidden for local files (same rule as today).
  - Karaoke-ready dot rides the ♪ toggle.
  - ⋯ menu: **Theater mode · Tempo & pitch** (SpeedPicker popover). Tempo entry hidden when `link.remote`. A lit dot on ⋯ shows when tempo ≠ 1×.
  - ⤢ expands the full Now Playing view.

Body (one mode measured at a time, lazy like the tabs today):

- **Now** — big square cover with existing crossfade, title / artist (album · year when `playerAlbum` is on), ♡ like and ⋮ TrackMenu (same `linksOnly` menu rules).
- **Lyrics** — `LyricsView` fills the body; the karaoke button stays inside `LyricsView`. No enlarge button in the rail.
- **Queue** — `QueueList` fills the body (rows, drag reorder, current-row highlight, autoplay section, clear queue, `NowPlayingPill` setting stay with the component).
- **Comments** — `CommentsView` fills the body; absent for local files.

Pinned bottom (never moves when modes swap):

1. `DevicePicker` row — rendered only while a listen-together link session is active.
2. Seek rail — elapsed · `M3SeekWave` + range · duration; live tracks show `LiveBadge` instead of the seek range.
3. Transport — shuffle (or `SpeedPicker` for episodes) · ±15 s skip buttons for episodes · prev · play · next · repeat.
4. Volume row — mute · slider · percentage. Hidden when `link.remote`.

Compact rail (< 1180 px, 68 px strip): cover (click → full Now Playing view) · play/pause · ⤢ expand. No mode body, no transport extras.

### 5.2 Full Now Playing view

- Rises **below the deck**, covering stage and rail; the deck stays visible and interactive. Existing 320 ms bottom fly-up, backdrop click and Esc rules unchanged.
- Left stage unchanged: minimize top-left, Song/Video switch top-center, cover/video with wash and glow, cover lyric line, title / artist / album, ♡, ⋮. `classicPlayer` original layout remains selectable here.
- Right tabs column (when `tabbedPlayer` is on): Queue · Lyrics · Comments with the enlarge-lyrics control, same lazy mount rule.
  - Opening from a rail mode lands on that tab; opening from Now mode lands on the last-used tab.
  - Closing writes the active tab back to the rail mode.
- Focus moves into the view on open and returns to the ⤢ trigger on close (rail root when opened from the compact cover).
- `tabbedPlayer` new meaning: on (default) = full view shows the side tabs column; off = full view is stage-only and the rail still carries the mode body. The old stacked-panel layout is retired in both cases.

### 5.3 Retired overlays

`QueuePanel.svelte`, `LyricsPanel.svelte` and `CommentsPanel.svelte` no longer mount anywhere. `QueueList`, `LyricsView` and `CommentsView` get one home each (rail body or full-view tab, never two copies mounted at once). `+layout.svelte` panel wiring is removed; `np.tab` remains the source of truth for the active mode/tab.

### 5.4 Edge cases

- Nothing playing: rail keeps its place with placeholder art, `player.not_playing` copy, disabled transport.
- Local files: no ❝ toggle, no comments tab, no like button.
- Episode/podcast: SpeedPicker replaces shuffle; ±15 s buttons flank play.
- Live stream: `LiveBadge` in the seek slot; no seek range.
- Listen Together remote: volume row hidden, DevicePicker row takes its place, tempo entry hidden, karaoke hidden by `LyricsView`.
- Music video: Song/Video switch stays in the stage top-center; fullscreen-video opens Theater as today.

## 6. Page layout (Section 3)

### 6.1 Shared page grammar

1. **Title row** — page title (one `h1` per page, shared `text-2xl`, existing 2xl on Home hero and collection heroes as art exceptions) with an optional meta line under it on the left. Right side: at most **one filled primary button**, up to two visible secondary controls, and a **⋮ overflow menu**. Actions never shrink; the title uses `min-w-0` truncation.
2. **Optional tabs or filter chips row** — aligned to the same left edge.
3. **Content** — existing grids and lists, same max widths.

Rules:

- One primary action per page.
- No page repeats global chrome (no second app search box, no duplicate History/Wrapped/Import links).
- Stage is the only scroller; page gutters `px-6`; bottom padding 32 px; sticky rows stick to the stage top.
- DOM order: title → filter → actions → ⋮.
- Title row always renders first; skeletons, empty states, sign-in prompts and error cards render in the content area below it.

New local component `PageHeader.svelte` (title, meta slot, actions snippet, optional overflow menu) shared by Search, Library, Downloads, History, Stats, Wrapped, List and Import. Home, collection heroes and utility pages keep their own headers but follow the same action order.

### 6.2 Home

- Hero keeps date line, avatar, greeting. In-hero search field and History icon removed.
- Hero right side: outline **Edit Home** button, always labeled.
- Sticky row: mood chips only; the row disappears when chips are off in Edit Home (the hero button is the way back).
- Back-to-top: bottom-left inside the stage.
- History moves to deck More ▾; Search tab / Ctrl+K is the search entry.
- Feed, shelves, shelf order, Edit Home dialog behavior unchanged.

### 6.3 Search

- `h1` drops `text-4xl` → shared `text-2xl`.
- Sticky block (field + filter chips + track-select) unchanged; results unchanged.

### 6.4 Library

- Primary **+ New playlist** · **⋮** (Import from Spotify [EXP], New smart playlist, Sync to YouTube Music when signed in and pending, with tooltip in the menu row).
- Wrapped button removed from Library (lives in More ▾).
- Seven tabs and their order unchanged; Uploads sub-tabs unchanged; grids, empty-state Spotify nudge unchanged.

### 6.5 Downloads

- Header card keeps title + subtitle + storage meter.
- Right side: **Play all** primary · **Shuffle** icon · **⚙ Download settings** popover · **⋮ Clear all**.
- The existing three controls (offline-only switch, quality segmented, storage budget select) move intact from the three-column strip into the popover; a dot on ⚙ shows offline-only is on.
- Clear all keeps destructive styling inside ⋮. Status group headings and list unchanged.

### 6.6 History

- Left: title + subtitle / match count.
- Right: `TrackFilter` (when items exist) · **Play all** primary · **Shuffle** icon.
- Sticky day headings unchanged. At 900 px the filter wraps under the title.

### 6.7 Collection heroes (Album, Playlist, Artist)

- Album / Playlist: art hero kept; action row under meta = **Play** primary + **Shuffle / ShuffleMenu** icon + **⋮**.
  - Playlist ⋮: Sync to library, Edit, Download, Share / Copy link, Delete.
  - Album ⋮: Download, Share, go to artist, and existing album actions.
  - Sync to library leaves the title strip and joins ⋮.
- Artist: hero kept (name, listeners, description + More/Less); no invented actions; shelves unchanged.

### 6.8 Other pages

| Page | Title row | Notes |
|---|---|---|
| Import hub | Import + meta left; no actions | Spotify card → Playlists → services order unchanged |
| Stats | Stats + meta left; existing range/period control right-aligned | Activity · top artists · top songs · top albums · when sections unchanged |
| Wrapped | Wrapped left; existing hub actions unchanged | Cards unchanged |
| List | List title left; no actions | Grid unchanged |
| Lyrics editor, Review, Team | Keep own back-button headers and two-pane layouts | Inherit only stage scroll, insets and shared `h1` size |

## 7. Settings dialog (Section 4)

### 7.1 Frame

- Stays a floating dialog: same rounded corners, ring, close button top-right (`pr-14` reserve kept), backdrop and Esc behavior.
- Height stays `h-[min(38rem,80vh)]`; widths stay per tab: `sm:max-w-3xl` (General, Playback, Devices, Data, About, Contributing), `sm:max-w-4xl` (Hotkeys), `sm:max-w-5xl` (Appearance, Discord, Scrobbling).
- Dialog width and height never animate.

### 7.2 Internal band (replaces left rail)

1. **Title row** — `Dialog.Title` "Settings" left; search field right (grows, caps ~18 rem, `/` kbd hint inside); close button from the frame stays top-right.
2. **Tab strip** — wrapping row of all tabs in current order with icons and labels: General · Appearance · Playback · Contributing (when it applies) · Hotkeys · Discord · Scrobbling · Devices · Data · About. Active pill keeps current background + ring + primary icon. Contributing unread dot stays on its tab. Wraps between tabs; labels never truncate; never scrolls sideways.
3. **Hint row** — active tab hint (one line, truncating) left; version `v1.0.0` right. Replaces the old 56 px content header and the rail footer version. `data-settings-header` moves here.
4. **Body** — existing tab component full width, `px-6 py-5`, body is the only scroller. Groups and `data-settings-card` cards unchanged.
5. **Aside** — Appearance keeps `data-settings-aside`, its 22 rem width, border and stacking below `lg`. Discord and Scrobbling keep their own preview columns inside their components.

### 7.3 Search

Behaviour is unchanged, only relocated:

- Typing swaps the body for grouped results; the tab strip stays visible with no tab marked active.
- Esc clears the search first, next Esc closes the dialog.
- Picking a result jumps to its tab, scrolls the row into view and flashes it; the strip marks that tab active again.
- Tab bodies stay mounted while searching (hidden, not unmounted) so unsaved edits survive.
- Empty state copy unchanged; `/` focuses the field from anywhere in the dialog.

### 7.4 Responsive and accessibility

- 900 px window: strip wraps to two rows; search shrinks to ~10 rem minimum and never disappears; body scrolls inside the fixed-height dialog.
- Long locales may take three rows — accepted release valve.
- Strip is a real `tablist`: `aria-selected` on the active tab, Left/Right move between tabs, Home/End jump to the ends, Tab moves into the body; content pane is the matching `tabpanel`.
- Opening focuses the active tab; closing returns focus to the gear.

### 7.5 Attribute moves

- `data-settings-nav` → tab strip container.
- `data-settings-header` → hint row.
- `data-settings-card`, `data-settings-aside` unchanged.

## 8. Motion, responsive, states and accessibility (Section 5)

### 8.1 Motion rules

| Place | Motion | Property & token |
|---|---|---|
| Deck tab active change | Existing pill transition | colors, `--motion-micro` (120 ms) `--ease-out` |
| Rail mode body swap | Crossfade out/in | opacity, `--motion-micro` (120 ms) `--ease-out` |
| Rail expanded ↔ compact at 1180 px | Instant snap | none |
| Full Now Playing view | Existing 320 ms fly-up from bottom | translate + opacity, `cubicOut` |
| Full view / settings tab switch | Instant | none |
| Track change | Existing art crossfade / scale-in | opacity / scale, existing tokens |
| Settings dialog open/close | Existing zoom-fade | `aurora-dialog-in/out` (260 / 120 ms) |
| Menus, popovers, toasts, banners | Existing motion, repositioned only | existing values |
| Page enter | Existing `content-in` | `--motion-panel` (260 ms) `--ease-out` |
| Reduced motion | Existing global kill rules apply to all new transitions | `prefers-reduced-motion: reduce` |
| Removed | Sidebar collapse animation; floating panel slide-ins | — |

Hard rules: new motion uses transform/opacity only; never animate width, height, padding or the rail column; no `backdrop-filter`; no blurred animated layers; no idle loops. Every added or removed animation is listed here and checked against `docs/V2-EXECUTION-STATUS.md`.

### 8.2 Responsive matrix

| Width | Deck | Rail | Stage/pages |
|---|---|---|---|
| ≥ 1180 px | Single row, all labels | 320 px expanded, header + body + pinned transport | Stage remaining width; full view stage + tabs column (34%, min 170, max 250) |
| 900–1179 px | Single row; Integrations drops text label (icon + dot); brand wordmark hides only if active locale overflows | 68 px compact strip (cover, play/pause, expand) | Pages wrap actions per Section 6; full view is the only place rail modes appear |
| 200% zoom | Breakpoints by effective width | Compact | Settings strip wraps; History filter wraps; no horizontal scroll |
| 26 locales | Tabs never truncate | Mode label truncates before toggles | Titles `min-w-0` + truncate; action buttons never shrink; filters wrap |

### 8.3 State coverage

- Title row renders first; skeletons, empty states, sign-in prompts, error cards sit in the content area below it.
- Nothing playing: rail in place with placeholder art, `player.not_playing`, disabled transport; full view cannot open on nothing; pages unaffected.
- Deck status chips only when real (import progress, offline-only).
- Offline-only, signed-out, import running states keep their existing behaviour and copy.
- Toasts, update banner, recovery notice: bottom-right of stage above 32 px gutter; back-to-top bottom-left; no overlap.
- Full view / Theater: existing `covered` page-parking logic; deck interactive in full view; Theater rules unchanged.
- Queue drag-reorder operates in the 320 px rail; compact strip has no queue body.

### 8.4 Accessibility contract

- Landmarks: deck is top `header`; rail is a labelled `aside` ("Now Playing"); stage keeps `main` and scroll ownership.
- Keyboard order, deck: brand → Home → Search → Library → More → status → back/forward/refresh → Integrations → theme → Settings → Account → Mini player → window controls.
- Keyboard order, rail: header toggles → body → device → seek → transport → volume.
- Visible focus ring on all interactive elements; focus moves into the full view on open and returns to ⤢ on close; rail mode toggles keep focus and expose pressed/current states; rail mode label is a polite live region on mode change only.
- Settings strip and full-view tabs use `role="tablist"` with arrow-key roving; menus keep the anchored-menu focus trap and Esc.
- Hit targets: icon buttons ≥ 32 px visual / ≥ 40 px hit area in deck and rail; compact rail controls 44 px tall.
- Contrast unchanged (zero colour edits); relocated text sits on the same token surfaces as before.
- Toasts, update and recovery keep existing `role="alert"`/status wiring.
- No keyboard traps; full view, Theater, dialogs and menus close with Esc; focus returns to opener.

## 9. Component inventory

### New

- `PlayerRail.svelte` — right rail root, mode header, body switch, pinned transport, compact strip (data attributes moved from `PlayerBar`).
- `PageHeader.svelte` — shared title row for Search, Library, Downloads, History, Stats, Wrapped, List, Import.
- Deck shell pieces (e.g. `CommandDeck.svelte` + menu components) as implementation decides; replaces `Titlebar` and `Sidebar` placement roles.

### Modified (placement only)

- `ui/src/routes/+layout.svelte` — new shell composition; remove panel wiring; relocate toasts/update/recovery; adjust `covered` logic.
- `PlayerBar.svelte` — its internals (seek, transport, volume, device, speed, live badge) move into `PlayerRail.svelte`; file retired or reduced to dead code removed.
- `NowPlaying.svelte` — anchored below deck; stage unchanged; tabs column retained; focus return added.
- `QueueList.svelte`, `LyricsView.svelte`, `CommentsView.svelte`, `NowPlayingPill.svelte` — placement unchanged internally; mounted by rail and full view.
- Page routes: `+page.svelte` (Home), `search`, `library`, `downloads`, `history`, `album/[id]`, `playlist/[id]`, `artist/[id]`, `import`, `stats`, `wrapped`, `list`.
- `HomeHero.svelte` — drop search + history; host Edit Home action.
- `SettingsDialog.svelte` — band layout, hint row, tablist semantics; `data-settings-nav` move.
- `AppearanceSettings.svelte` — untouched internals (aside keeps `data-settings-aside`).
- `Sidebar.svelte`, `Titlebar.svelte` — retired as placement roles; surviving pieces (window controls, account, mini player, playlists list) move to deck.
- `QueuePanel.svelte`, `LyricsPanel.svelte`, `CommentsPanel.svelte` — retired.
- `ui/src/lib/locales/*.json` — add `nav.integrations` (English fallback).

## 10. Testing and verification

### Gates

- `ui/`: `pnpm check`, `pnpm test`, `pnpm build`.
- Repo root with `RUSTFLAGS='-L native=.libmpv'`: `cargo fmt --all -- --check`, `cargo clippy --workspace --all-targets -- -D warnings`, `cargo test --all`.

### Real WebView / CDP passes

- Widths: 900, 1024, 1180, 1440, maximized.
- Themes: dark + light (existing `theme-aurora`, `theme-aurora-day`).
- Locales: DE, TR, RU, EN.
- Keyboard-only pass across deck, rail, full view, settings dialog, page headers and menus.
- 200% zoom pass; reduced-motion pass.
- States: empty library, signed out, error/retry, nothing playing, local file, episode, live stream, listen-together remote, import running.

### Behaviour evidence

- Playback continues across navigations and relayout states; transport works from the rail in every mode.
- Full view opens/closes with focus returning to the ⤢ trigger; rail mode ↔ full-view tab sync both ways.
- Only one mode body / tab panel mounted at a time.
- Queue drag-reorder works in the 320 px rail.
- Settings search jumps to rows, Esc order preserved, unsaved edits survive search.
- Existing tests plus new checks for the layout moves; no selector losses.

### Performance and memory

- Record before/after warmed steady-state aggregate private working set and private commit (baseline already exceeds the 110 MB target / 150 MB ceiling; report honestly with measured cause).
- Frame timing during full-view open, rail mode swap, settings tab switch.
- Karaoke/ONNX measured separately; must unload when inactive.
- No existing animation removed without recorded measurements; all motion deltas listed in Section 8.1.

### Documentation

- Update `docs/V2-EXECUTION-STATUS.md` with measured results, verified states and anything unverified.

## 11. Risks and watch list

- **Muscle memory:** History and Wrapped move into More ▾; Downloads settings move behind ⚙; search leaves Home; settings search moves to the title row.
- **Deck crowding at 900 px and in long locales:** wordmark hide is the release valve; status chips must stay conditional.
- **Rail scrolling:** rail mode bodies (Lyrics/Queue/Comments) must be the only scroller at 320 px; check long lines and 200% zoom.
- **`data-player-bar` and control attributes:** move to the rail; update any tests relying on old locations.
- **`tabbedPlayer` semantic change:** on = full view tabs column, off = stage-only full view with rail bodies; document in settings hint if the existing copy no longer matches (copy change out of scope unless approved).
- **Deck drag region:** brand area must remain draggable only where `win.chrome` allows; window controls honour `win.chrome === 'off'`.
- **Video hole (Linux):** existing transparent-hole rules must survive the new shell container.
- **Full-view background coverage:** now must cover stage + rail while deck stays visible.

## 12. Open items

None. Scope approved in section review. Next step after final review of this document: `writing-plans` to produce the implementation plan.
