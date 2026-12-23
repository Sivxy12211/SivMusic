# SivMusic V2 — Execution Status

This is the working checkpoint for the V2 transformation. It records verified baseline
facts, the design decisions taken, what has been applied, and what remains. It is updated
as work lands. Nothing here is a claim of success: a row is only marked done after its
checks have run and their output recorded.

## Baseline (verified before any edit)

Recorded on the checkout at commit `e46db5a` (`main...origin/main`), working tree clean
except for the untracked `.opencode/` directory and `AGENTS.md`.

| Check | Result |
| --- | --- |
| `pnpm check` | 0 errors, 0 warnings |
| `pnpm test` | 42/42 self-checks passed |
| `pnpm build` | succeeded, ~10.6 s, site written to `ui/build` |
| `git status` | clean apart from `.opencode/` and `AGENTS.md` |

The app was also launched from `target/debug/sivmusic-app.exe` and inspected in the real
WebView2 window. It renders the live signed-out Home feed in Aurora dark with real data.

## V2 direction — "SivMusic Aurora"

Extend the existing app. No rewrite of the Svelte 5 / Tauri 2 / Rust architecture, no
second playback authority, no new component or chart libraries.

- **Surfaces.** Near-black ink and charcoal panels; colour arrives only where it means
  something: branding, the active nav item, the play button and playhead, focus rings,
  selected states, editorial accents.
- **Accents.** Mint is the action colour, sky is focus/information, violet is editorial.
  They stay as role accents; the tri-gradient is reserved for the brand wordmark, the
  primary play control, card play buttons and the active nav indicator.
- **Type.** One system, the existing local variable fonts (Outfit for UI, Oxanium for
  headings in Aurora).
- **Motion.** A shared duration/easing scale drives every transition. Motion communicates
  state and hierarchy; it does not run on repeated cards or rows, and every new effect
  respects `prefers-reduced-motion`.
- **Memory.** Target ~110 MB warmed steady state, ~150 MB ceiling in normal use, measured
  as the aggregate of the Rust host and the app-dedicated WebView2 processes. Karaoke/ONNX
  is measured separately and must unload when inactive.

## Applied so far

### Foundation — `ui/src/routes/layout.css`

- Aurora dark palette moved to a deeper ink base: `--background` `oklch(0.125 0.016 264)`,
  card `0.165`, popover `0.185`, secondary `0.225`, muted `0.205`, sidebar `0.14`,
  sidebar-accent `0.225`, foreground `0.965`. Teal/sky/violet accent values unchanged.
- Motion tokens added at `:root`: `--motion-micro` 120 ms, `--motion-standard` 200 ms,
  `--motion-panel` 260 ms, `--motion-major` 360 ms, plus `--ease-out`, `--ease-standard`,
  `--ease-in`, `--ease-spring`.
- `content-in` upgraded from an opacity-only fade to a 6 px rise over `--motion-panel`
  with `--ease-out`.
- The tri-gradient removed from ordinary default buttons. It stays on `[data-brand]`,
  the player play button, card play buttons and the active nav indicator. Ordinary
  primary buttons are solid mint.
- Player bar gains a static top hairline via `::before` and a stronger shadow while
  playing; the footer carries `relative` so the hairline anchors.
- Active nav fill softened slightly; the indicator keeps its mint→sky gradient.

## Live verification (real WebView2, debug build)

Run from `target/debug/sivmusic-app.exe` against the Vite preview of `ui/build`
(CSS `0.HH5uCC9y.css`, 289,107 bytes, hash confirmed loaded inside the webview).
Screenshots were captured over CDP from the real app window, not a browser mock:

| Screen | Evidence |
| --- | --- |
| Home (hero, mood pills, Daily Mix cards, dock playing) | `v2-26-home-final.png`, `/library` |
| Search landing (recent, moods, genres) + results | `v2-15-search.png`, `v2-29-search-results.png` |
| Playlist (`/playlist/SIVMUSIC_ON_REPEAT`, 6 real tracks) | `v2-27-playlist.png` |
| Stats (`/stats`, real 30-day totals) | `v2-16-stats.png`, `v2-24-day-stats.png` |
| Wrapped 2026 (real 21 min / 10 plays) | `v2-28-wrapped.png` |
| Now Playing overlay (queue tab, art, lyrics, metadata) | `v2-17-nowplaying.png` |
| Lyrics tab (active line, translations, synced panel) | `v2-18-lyrics.png` |
| Settings dialog | `v2-21-settings-dialog.png` |
| Appearance (11 theme chips, Light/Dark/System, accent swatches, live ThemeMock preview) | `v2-22-appearance.png` |
| Aurora Day light theme | `v2-23-appearance-light.png`, `v2-24-day-stats.png` |
| Theater mode (1536×960, art + lyrics, Esc exits) | `v2-25-theater.png` |
| 900×640 narrow window (icon rail, 2-col stats, dock intact, no horizontal overflow) | `v2-19-narrow-np.png` |
| 1600×900 wide window (4-col stat cards, chart, centered dock, no overflow) | `v2-20-wide.png` |

Screenshots live in `%LOCALAPPDATA%\Temp\opencode\`. Theme was restored to Siv Aurora dark
after testing. `docs/UI-PERFORMANCE.md` paths were left intact.

### Dialog motion finding

shadcn dialog/alert-dialog classes used `data-open:` / `data-closed:` variants, but bits-ui
actually emits `data-state="open"` / `"closed"` (no `data-open` attribute), so dialogs had
been snapping open. `layout.css` now keys the motion on `[data-state]` for dialog and
alert-dialog content and overlay (`aurora-dialog-in/out`, `aurora-veil-in/out`).

Measured with CDP `prefers-reduced-motion: no-preference` emulation:

- Open: content runs `aurora-dialog-in` 260 ms (`--motion-panel`), overlay `aurora-veil-in` 200 ms.
- Close: `data-state` flips to `closed`, runs `aurora-dialog-out` 120 ms (`--motion-micro`),
  unmounts after exit; sampled gone after ~506 ms end-to-end.
- Under OS reduced-motion: exit collapses to ~4–6 ms (kill switch honored).

`AppearanceSettings.svelte` and `ThemeMock.svelte` already implement leaf-preview + commit
(draft state only on miniatures, committed on release/debounce); left intact.

### Frame pacing (debug build, indicative)

CDP rAF sampler, 238 frames, 1200×800 @ dpr 1.25, display at 165 Hz (6.06 ms cadence),
music playing in all samples:

| State | avg | p50 | p95 | p99 | max | >16.7 ms |
| --- | --- | --- | --- | --- | --- | --- |
| Stats page, playing | 6.06 ms | 6.1 | 6.2 | 6.2 | 6.2–6.3 | 0 |
| Home, playing | 6.06 ms | 6.1 | 6.1 | 6.2 | 6.2 | 0 |
| Now Playing overlay, Lyrics tab, playing | 6.06 ms | 6.1 | 6.1 | 6.2 | 6.2 | 0 |

This is a debug binary with remote debugging enabled; numbers are indicative of the
animation path, not a release claim. Every state stayed at the display's full cadence.

### Debug memory snapshot (NOT the acceptance number)

Debug build, remote debugging on, Home + Settings open: host 40.6 MB private WS,
browser 34.3, GPU 162.1, renderer 79.7, utility 13.4 + 7.3, crashpad 3.1 → aggregate
~340.5 MB private working set (7 processes). Dev/debug + remote-debugging overhead inflates
this heavily; release measurement below is the acceptance figure.

## Release verification (real release binary, 2026-12-18)

Built from repo root with:

```powershell
$env:RUSTFLAGS='-L native=.libmpv'
$env:STATIC_VCRUNTIME='true'
cargo build --release -p sivmusic-app --features tauri/custom-protocol
```

- Result: `Finished release profile [optimized] target(s) in 15m 56s`, exit 0.
- Binary: `target/release/sivmusic-app.exe`, 137,021,952 bytes (2026-12-18 16:26:05);
  `target/release/libmpv-2.dll` present in `target/release` (117,532,160 bytes).
- Post-rebuild smoke: launched the rebuilt release binary with CDP, confirmed target
  `http://tauri.localhost/` (`location.origin` = `http://tauri.localhost`), stylesheet
  `/_app/immutable/assets/0.HH5uCC9y.css` loaded, live Home feed rendered
  (`v2-35-release-postrust.png`), then killed the app and its WebView2 children; ports
  9222/5183 free, zero leftover processes. The memory/CPU/frame tables below were measured
  on the earlier release binary before the Rust lint-cleanup edits; those edits are
  semantic no-ops, but the full table was not re-run on the 16:26 binary.
- A plain `cargo build --release` (without `--features tauri/custom-protocol`) links and
  starts, but loads `devUrl http://localhost:5183` and renders a connection-refused error
  page (`chrome-error://chromewebdata/`). Its 90.2 MB private working set reading was an
  error page, not the app, and is discarded. `cargo tauri` CLI is not installed here;
  the feature is the production switch documented on `tauri` 2.11.5 (`custom-protocol`).
- With the feature, the embedded origin is `http://tauri.localhost/`; the loaded
  stylesheet is `http://tauri.localhost/_app/immutable/assets/0.HH5uCC9y.css`.

### Release screenshots (embedded release, CDP inspection)

| Screen | Evidence |
| --- | --- |
| Now Playing overlay (Queue tab, real track) | `v2-31-release-np.png` |
| Lyrics tab (real synced lyrics; playback auto-advanced) | `v2-32-release-lyrics.png` |
| Album `/album/MPREb_lX07JG8QnvC`, "Just For Me", 5M plays | `v2-33-release-album.png` |
| Artist `/artist/UC3KTioH_s_PH1soU927n6WQ`, "Kiss the Scientist", 8.76K subs / 1.38M monthly | `v2-34-release-artist.png` |

### Release memory and CPU

Platform: Windows 11, 16 logical cores, 1200×800 window at 1.25 DPR, 165 Hz display.
Method: `siv-mem2.ps1` aggregates private working set (`Win32_PerfRawData`
`WorkingSetPrivate`) and private commit (`PageFileBytes`/`PrivateBytes`) for the host
and app-dedicated `msedgewebview2.exe` processes (`com.sivmusic.desktop` command line);
shared pages are excluded from the private figures. `siv-cpu.ps1` sums process CPU time
over a 10 s interval. Clean launch has remote debugging disabled; CDP states run with
`WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS=--remote-debugging-port=9222`.

| State | Procs | Private WS | Private commit | CPU (% one core / 10 s) |
| --- | --- | --- | --- | --- |
| Clean launch, warmed 35 s, Home (no CDP) | 7 | 169.4 MB | 394.7 MB | 0.16% (0.016 CPU-s) |
| CDP launch, settled Home, paused | 7 | 166.8 MB | 383.6 MB | — |
| Home, playing | 7 | 165.2 MB | 309.3 MB | 3.75% |
| Stats, playing | 7 | 204.7 MB | 422.4 MB | — |
| Stats + Now Playing overlay, Lyrics tab, playing | 7 | 218.9 MB | 432.1 MB | 10.15% |
| Home after closing overlay and browsing | 8 | 266.1 MB | 486.4 MB | 3.28% |
| Artist page, playing | 8 | 267.5 MB | 449.8 MB | 7.02% |
| Paused 20 s after streaming | 8 | 264.7 MB | 430.7 MB | 0.00% (0.000 CPU-s) |

Clean-launch per-process private WS: host 23.8, browser 26.9, GPU 34.0, renderer 71.9,
utility 8.0 + 2.8, crashpad 2.0 MB. Private commit: GPU 209.4, renderer 83.9, host 41.1,
browser 36.3 MB.

Measured cause of the exceedance: even the clean, warmed, paused release is 169.4 MB
private WS (394.7 MB private commit) — above the ~110 MB target and ~150 MB ceiling.
The GPU process alone starts at 34.0 MB private WS / 209.4 MB private commit, and the
main WebView2 renderer at 71.9 MB / 83.9 MB. After streaming begins, the app's existing
hidden cipher webview (`http://sivmusicharness.localhost/`, a second renderer) appears
and stays resident while paused, together with a host-process jump (23.8 → ~62 MB);
that state measures ~265–268 MB private WS. The current diff changes only CSS and one
Tailwind class, with no JS or Rust deltas, so this is the baseline architecture cost in
this WebView2 environment rather than a regression introduced by the V2 polish. It does
not meet the stated memory budget and is reported as such.

Growth recheck: an initial 2-minute sample taken while `cargo clippy` was compiling rose
264.8 → 297.8 MB WS. Rechecked after all Rust jobs stopped, on paused Home with the
harness renderer already loaded: 293.9 MB at t+0, 286.5 MB at t+45 s, 286.3 MB at t+90 s,
286.2 MB at t+135 s (private commit 557.9 → 543.7 MB). Memory is flat once quiescent;
the earlier rise was one-time post-streaming renderer cache/commit retention, not a
continuing idle climb. The post-streaming paused steady state is ~286 MB Private WS /
~544 MB Private Commit, above the ~150 MB ceiling, for the reasons above.

Karaoke/ONNX was not exercised: this pass ran no separation model or runtime download
(`real_runtime_download` is ignored in the default suite), so karaoke memory is
unmeasured and remains a separate gate.

### Release frame pacing (CDP rAF sampler, 238 frames)

| State | avg | p50 | p95 | p99 | max | >16.7 ms | fps |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Home, playing | 6.06 ms | 6.1 | 6.2 | 6.2 | 6.2 | 0 | 165.0 |
| Stats, playing | 6.06 ms | 6.1 | 6.2 | 6.2 | 6.2 | 0 | 165.0 |
| Stats + Now Playing + Lyrics, playing | 6.06 ms | 6.1 | 6.1 | 6.2 | 6.2 | 0 | 165.0 |
| Artist, playing | 6.05 ms | 6.1 | 6.2 | 6.2 | 6.2 | 0 | 165.2 |

All release states held the 165 Hz display cadence with zero frames over 16.7 ms.
Paused idle CPU after warmup measured 0.000 CPU-seconds over 10 s.

### Rust formatting gate

Correction to the earlier checkpoint: `rustfmt.toml` does exist and is tracked
(`max_width = 100`, `use_small_heuristics = "Max"`); the earlier note claiming only
`edition = "2021"` lived in `Cargo.toml` was wrong.

- Baseline `cargo fmt --all -- --check` failed with real diffs (log `siv-fmt.log`, 122 diff
  hunks across 15+ files).
- Ran `cargo fmt --all`. `cargo fmt --all -- --check` now exits 0 (rustfmt 1.11.0-stable).
- Formatting touched `src-tauri/src/{diagnostics.rs,lib.rs,m3u.rs,stats.rs}` (format-only
  files) as well as files that also carry lint edits. Working tree now: 36 tracked files
  changed (+777 / −470), including the two UI files; untracked `.opencode/`, `AGENTS.md`
  and this status doc remain untouched/uncommitted. No commits or pushes.

### Rust clippy gate

`cargo clippy --workspace --all-targets --keep-going -- -D warnings` with
`RUSTFLAGS='-L native=.libmpv'` exits 0 (rustc 1.100.1 / clippy 0.1.100), including test
targets and examples. Toolchain newer than `src-tauri` MSRV 1.80, so MSRV lints were fixed
with `map_or(true, ...)` and `repeat(..).take(..)` rather than newer std helpers.

Cleanups applied (semantically equivalent, no behaviour change):

- `crates/player`: `chunks_exact` → `as_chunks`, `map_or` → `is_none_or`.
- `crates/karaoke`: `repeat_n` → `is_multiple_of` / type alias for `Emit`; example closure and
  `zip` cleanups.
- `crates/innertube`: hex literal grouping (`0x0123_4567`).
- `src-tauri`: MSRV `map_or(true, ...)` and `repeat().take()` in `auto_backup.rs`,
  `cipher/config.rs`, `lyrics.rs`, `romanize.rs`, `spotify_sync.rs`, `state.rs`;
  `map_or(false, ...)` → `is_some_and`; `then(|| ...)` → `then_some` in `state.rs`;
  `too_many_arguments` allow on `spotify_sync::view_from_parts` and
  `listentogether::connect_ws` `result_large_err` allow; `Role` derives `Default`; moved
  `backoff_delay` and `session::close_login/close` above test modules; `SyncView` type alias
  in `devicelink/sync.rs`; `DebounceWindow::{pending,due}` gated `#[cfg(test)]`; removed
  unused `delete_spotify_sync`, `local_year`, `SyncApplied`, `SourceKind::as_str`,
  `providers.rs` unused binding; platform `dead_code` allows on Windows-unused media/webhealth
  items; test bool-assert/`contains_key` cleanups; `appicon.rs` checked division;
  `import.rs::sync_apply` returns `Result<(), String>`; collapsed nested `if` in `commands.rs`.

### Rust tests

Re-ran after all Rust edits: `cargo test --all` → exit 0, 906 passed, 0 failed, 12 ignored.
Per crate: `innertube` 238; `karaoke` 85 passed + 1 ignored; `listen-protocol` 8; `player`
50; `sivmusic-app` (`app_lib`) 501 passed + 11 ignored (512 total); `sync-server` 24;
doc-tests 0. Full log `siv-test-final.log`.

## Frontend gates (after polish layer)

- `pnpm check` → `svelte-check found 0 errors and 0 warnings`
- `pnpm test` → `42/42 self-checks passed`
- `pnpm build` → `✓ built in 10.46s`, `ui/build` output, CSS `0.HH5uCC9y.css`

## V2 relayout (Deck & Inspector) - verification (2026-12-19)

Run against the release binary `target/release/sivmusic-app.exe` with the isolation harness
(`qwektop` profile dirs; no user database or preferences mutated). Working tree remained on
`main` at `e46db5a`, no commits or pushes. Screenshots and logs are in
`%LOCALAPPDATA%\Temp\opencode\v2-relayout\`. Every number below is from this run unless
labeled as a prior baseline row.

### Gates

| Gate | Observed result |
| --- | --- |
| `cd ui; pnpm check` | `svelte-check found 0 errors and 0 warnings` |
| `cd ui; pnpm test` | `43/43 self-checks passed` (includes `PASS layout.check.ts`) |
| `cd ui; pnpm build` | exit 0 (~11.98 s); CSS asset `0.COn24lcs.css`, 288,623 bytes |
| `cargo fmt --all -- --check` | exit 0 |
| `cargo clippy --workspace --all-targets -- -D warnings` | exit 0, `Finished dev profile ... in 40.08s` |
| `cargo test --all` | exit 0: `906 passed`, `0 failed`, `12 ignored` |
| Release binary | `--features tauri/custom-protocol`; `target/release/sivmusic-app.exe` 137,017,856 bytes, LastWriteTime 2026-12-19 12:02:40; `target/release/libmpv-2.dll` 117,532,160 bytes beside it; loaded CSS `0.COn24lcs.css`; `location.origin` = `http://tauri.localhost` |
| Release build duration | not recorded in a retained log for this run (the existing `siv-release-final.log` with `15m 56s` belongs to the prior 2026-12-18 binary, mtime 12/18 16:26); recorded as a finding |

### WebView / CDP matrix

Device matrix (real window sizes; outer → CSS via `(w−18)/1.25 × (h−10)/1.25`; overflow
counts exclude intentional `.truncate` and scrollable carousels):

| Width (CSS) | Window | Rail width | Deck overflow | Document overflow | Brand wordmark | Key-control clipping | Rail body | Evidence |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 900×640 | 1143×810 outer | 68 px compact (`railW 68`, stage===container 798) | 0 | 0 | 64×24 visible | 0 | 0 (mode toggles absent) | `w900.png`, `w900-*.png`, `np-compact-900.png` |
| 1024×700 | 1298×885 outer | 68 px compact (stage===container 922) | 0 | 0 | 64×24 visible | 0 | 0 | `w1024.png` |
| 1180×760 | 1493×960 outer | 320 px expanded (stage===container 826) | 0 | 0 | 64×24 visible | 0 | 1 | `w1180.png` |
| 1440×892 | 1818×1125 outer | 320 px expanded (stage===container 1086) | 0 | 0 | 64×24 visible | 0 | 1 | `w1440.png`, `w1440-*.png` |
| maximized | capture only | 320 px rail visible | visual only | visual only | visible | not captured numerically | not captured numerically | `wmax.png` |

- At 900×640 and 1440×892 the swept pages were Home, Search, Library, Playlists, Album,
  Artist, Playlist, History, Stats, Wrapped, Import, List and Downloads (`w900-*`,
  `w1440-*`); no horizontal overflow or clipped key controls reported.
- Themes: Aurora dark (`theme-aurora.png`), Aurora Day light (`theme-aurora-day.png`),
  Material dark (`theme-material.png`), Material Settings (`theme-material-settings.png`);
  preference restored to `theme=aurora`.
- Locales: `de`, `tr`, `ru`, `en` at 900×640 and 1440×892 (`locale-{de,tr,ru,en}-{900,1440}.png`);
  all 26 locale files' `nav.integrations` key is asserted by `layout.check.ts`.
- 200% zoom: `zoom-200.png`, `zoom-200-settings.png` (compact rail at effective width,
  Settings strip wraps; no horizontal scroll observed).
- Reduced motion, observed via CDP media emulation:
  - `reduce`: `.rail-body-in` computed `dur: 1e-05s`, `opacity: 1`, `anims: 0`; dialog open
    `state:"open", name:"enter", dur:"1e-05s"`, close log `["0ms:open","14ms:closed","20ms:gone"]`,
    `closed:true`.
  - `no-preference`: `.rail-body-in` mid-animation `name:"rail-body-in"`, `dur:"0.12s"`,
    `easing:"cubic-bezier(0.16, 1, 0.3, 1)"`, `opacity:"0"`, `state:"running"`, `durMs:120`;
    after `opacity:"1"`, `anims:["rail-body-in"]`. Dialog open `aurora-dialog-in` 260 ms +
    `aurora-veil-in` 200 ms; close `aurora-dialog-out` 120 ms.

Keyboard-only pass:

- Deck Tab order at 1440 (17 Tabs): SivMusic → Home → Search → Library → Playlists → More →
  Back → (disabled Forward skipped) → Refresh → Integrations → Toggle theme → Settings →
  Sign in → Toggle mini player → Minimize → Maximize → Close → main Edit Home → All.
- Compact rail at 900×640: Open player (artwork) → Pause → Open player (bottom expand) →
  body → deck; mode toggles and rail body absent.
- Wide rail DOM order at 1440 (Lyrics): Now Playing, Lyrics, Queue, Comments, Open player,
  More options, lyric line buttons, Lyrics from LyricsPlus, Karaoke: remove vocals, Karaoke
  options, Text size, Shuffle, Previous, Pause, Next, Repeat, Mute.
- Full view: Enter on `[data-np-expand]` opens `np:true`, focus inside `[data-np-view]`;
  Escape closes and focus returns to `[data-np-expand]`.
- Settings, keyboard-opened: Enter on the gear opens, focus `settings-tab-general`
  (`role=tab`); ArrowRight → themes; End → about; Home → general; ArrowLeft wraps to about;
  Tab into pane lands on "Open Discord"; Escape closes and focus returns to the gear
  (`Settings`).
- Settings, pointer-opened: Escape closes the dialog but focus lands on `BODY`
  (`focusedLabel:"BODY"`) — finding.
- Settings search: typing `volume` gives value `volume`, 62 results, panel begins
  `PLAYBACK Volume normalization...`; Escape #1 clears the value and keeps the dialog open
  on the selected tab (About); Escape #2 closes the dialog.

States:

| State | Result |
| --- | --- |
| Nothing playing | Verified (`state-nothing-playing.png`): rail placeholder, disabled transport |
| Signed out — account | Verified (`state-signed-out-account.png`) |
| Signed out — library | Verified (`state-signed-out-library.png`) |
| Error / retry | Verified (`state-error-retry.png`) |
| Search empty | Verified (`state-search-empty.png`) |
| Import running | not run — would require driving an import against user data; not exercised in the isolated profile |
| Local file | not run — no local-file fixture in the isolated profile |
| Episode | not run — no episode item in the isolated profile |
| Live stream | not run — no live-stream item in the isolated profile |
| Listen-together remote | not run — no remote peer/session in the isolated profile |

### Behaviour evidence

| Check | Observed result |
| --- | --- |
| Start playback from Home (real pointer on first card) | `playing=true`; one `[data-play-button]`, one `[data-np-expand]` |
| Playback across navigation Home → Library → Stats | `playing=true`, same track title, elapsed advances; no restart or pause |
| Rail transport pause/resume | `data-playing` flips with the single `[data-play-button]` at compact 900 CSS and expanded 1440 CSS, and once in each rail mode at 1440 (Now, Queue, Lyrics, Comments) |
| Rail mode → full view sync | Queue clicked, expand: view true, active tab Queue, `[role=tabpanel]` count 1, rail `.rail-body-in` count 0 (single mount via `{#if !np.open}`), focus inside `[data-np-view]` |
| Full view → rail sync + close | Comments tab clicked, minimize: view false, rail Comments `aria-pressed="true"`, focus returned to `[data-np-expand]` |
| Escape close and compact cover open | Rail Lyrics mode opens full view, closes with Escape; compact cover `[data-np-cover-open]` at 900 CSS opens and closing returns focus to compact rail |
| Deck interactive under full view | Settings gear opens with full view up; closing the dialog leaves view open; deck navigation navigates and closes full view via `beforeNavigate` |
| Single mount counts | Full view open: 1 tabpanel / 0 rail body. Compact strip at 900: 0 `.rail-body-in`, mode toggles absent. Expanded rail at 1440: 1 `.rail-body-in` |
| Queue drag-reorder (1440 CSS, 320 px rail) | Real pointer drag of second row above first changed row order (`np-queue-drag-before.png`, `np-queue-drag-after.png`); queue body only rail scroller; playback stayed `data-playing="true"`; navigation still worked |
| Settings search jump / Esc | As above (62 results for `volume`; first Escape clears, second closes) |
| Unsaved edit across search | Pointer-opened Settings → Playback, toggled `Enhanced Lyrics` switch `false → true`; searched `lyrics` (103 results); tapped About tab (value `""`, 8 results); returned to Playback tab (selected Playback, 75 results, Enhanced Lyrics still `"true"`); toggled back → `enhanced:"false"`, switch focused; Escape closed. LocalStorage showed `enhancedLyrics:true` then `false`; restored `enhancedLyrics=false` |

Screenshots: `np-queue-1440.png`, `np-lyrics-1440.png`, `np-comments-1440.png`,
`np-compact-900.png`, `np-compact-open-900.png`, `np-open-deck-1440.png`,
`settings-search.png`.

### Memory and CPU

Aggregate private working set and private commit for the Rust host plus app-dedicated
WebView2 processes (shared pages excluded), 16 logical cores, 10 s CPU intervals where
shown. "This run, CDP" rows used hidden launch pid 18564 on the isolated `qwektop` profile
with CDP attached (8 processes: host, browser, GPU, crashpad, 2 renderer, 2 utility).

| State | Procs | Private WS | Private commit | CPU (% one core) |
| --- | --- | --- | --- | --- |
| Baseline (2026-12-18, old binary): clean launch, warmed 35 s, Home, no CDP | 7 | 169.4 MB | 394.7 MB | 0.16% (0.016 CPU-s) |
| Baseline: CDP settled Home, paused | 7 | 166.8 MB | 383.6 MB | — |
| Baseline: Home, playing | 7 | 165.2 MB | 309.3 MB | 3.75% |
| Baseline: Stats, playing | 7 | 204.7 MB | 422.4 MB | — |
| Baseline: Stats + Now Playing overlay, Lyrics, playing | 7 | 218.9 MB | 432.1 MB | 10.15% |
| Baseline: Home after closing overlay and browsing | 8 | 266.1 MB | 486.4 MB | 3.28% |
| Baseline: Artist, playing | 8 | 267.5 MB | 449.8 MB | 7.02% |
| Baseline: paused 20 s after streaming | 8 | 264.7 MB | 430.7 MB | 0.00% |
| This run, clean no-CDP, warmed ~35 s, Home (pid 16420) | 7 | 198.0 MB | 476.4 MB | 0.47% (0.047 CPU-s; 0.03% of 16 logical) |
| This run, CDP, Home paused | 8 | 177.2 MB | 337.8 MB | — |
| This run, CDP, Home playing | 8 | 189.8 MB | 413.8 MB | 7.02% (0.703 CPU-s) |
| This run, CDP, Stats playing | 8 | 271.6 → 253.3 MB | 548.2 → 482.2 MB | 5.46% (0.547 CPU-s) |
| This run, CDP, full view Stats playing | 8 | 265.0 MB | 585.1 MB | 7.17% (0.719 CPU-s) |
| This run, CDP, Home full view open playing | 8 | 293.1 MB | 545.0 MB | 6.71% (0.672 CPU-s) |
| This run, CDP, paused 20 s | 8 | 292.4 MB | 574.9 MB | 0.16% (0.016 CPU-s) |
| This run, growth check, Home paused: t+0 | 8 | 291.1 MB | 573.5 MB | — |
| Growth t+45 s | 8 | 291.0 MB | 573.3 MB | — |
| Growth t+90 s | 8 | 297.3 MB | 579.7 MB | — (+6.3 MB WS over 90 s) |

Clean no-CDP detail (pid 16420): Private WS 198 MB / private commit 476.4 MB; per process
(browser 28.6/37.8, crashpad 2.0/3.4, GPU 41.3/270.9, host 26.3/43.1, renderer 89.1/100.8,
utility 7.9/13.0 + 2.8/7.4); working set including shared pages 532.8 MB. Delta against
the clean baseline: +28.6 MB private WS, +81.7 MB private commit, +0.31 CPU points.
The clean no-CDP state was not CDP-verified (no debugger attached).

Honest budget statement: the baseline already exceeded the ~110 MB private-WS target and
~150 MB ceiling (clean launch 169.4/394.7 MB), and every release row in this run remains
above that budget. The measured delta over the clean baseline is +28.6 MB WS / +81.7 MB
commit with the new deck/rail DOM in this WebView2 environment (and the hidden launch /
prior session state); the relayout did not bring the app within the stated budget.

### Frame pacing

CDP rAF sampler, display 165 Hz (6.06 ms cadence), release binary, playing in every
sample. All rows on Home (`/`), DPR 1.25.

| State | avgMs | p50 | p95 | p99 | max | over16_7 | fps | switched | playing | path | vw×vh | dpr |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Home playing, steady | 6.14 | 6.1 | 6.2 | 6.3 | 18.2 | 1 | 162.9 | 0 | true | `/` | 1440×892 | 1.25 |
| Rail mode swap (Lyrics/Queue/Comments) | 7.54 | 6.1 | 18.2 | 30.4 | 42.5 | 14 | 132.7 | 10 | true | `/` | 1440×892 | 1.25 |
| Full view open, steady | 6.06 | 6.1 | 6.2 | 6.3 | 6.5 | 0 | 165.0 | 0 | true | `/` | 1440×892 | 1.25 |
| Full view open after resize (outer 1500×1000) | 6.21 | 6.1 | 6.2 | 6.3 | 36.5 | 1 | 160.9 | 0 | true | `/` | 1186×792 | 1.25 |
| Settings tab switching (9 tabs) | 7.26 | 6.1 | 12.1 | 36.4 | 78.8 | 7 | 137.8 | 10 | true | `/` | 1186×792 | 1.25 |

Additional recorded counts: Home steady `over33: 0` (238 frames); rail swap `over33: 2`;
full view steady `over33: 0`; post-resize full view `over33: 1`; Settings tab switching
`over33: 3` (238 frames). Window restored to 1818×1125 outer (1440×892 CSS) afterward.
Home steady, full view steady and full view after resize stayed near the 165 Hz cadence;
the rail mode swap and Settings tab switching have frames above 16.7 ms and 33 ms — both
reported as findings below.

### Motion deltas

| Change | Rule / place | Property & token | Observed verification |
| --- | --- | --- | --- |
| Added (spec 8.1 "Rail mode body swap") | `.rail-body-in` / `@keyframes rail-body-in`, wrapped in `prefers-reduced-motion: no-preference` | opacity only, `--motion-micro` (120 ms) `--ease-out` | no-preference mid: `rail-body-in`, `0.12s`, `cubic-bezier(0.16, 1, 0.3, 1)`, opacity 0 → opacity 1, anims `["rail-body-in"]`; reduce: `dur 1e-05s`, opacity 1, `anims 0` |
| Retained, re-measured (baseline "Dialog motion finding"; spec 8.1 "Settings dialog open/close") | `aurora-dialog-in/out`, `aurora-veil-in/out` on `[data-state]` | opacity + transform; `--motion-panel` 260 ms / `--ease-out` in, `--motion-standard` 200 ms veil in, `--motion-micro` 120 ms / `--ease-in` out | no-preference: open `aurora-dialog-in` 260 ms + `aurora-veil-in` 200 ms, close `aurora-dialog-out` 120 ms; reduce: open `enter` 1e-05s, close `0ms:open → 14ms:closed → 20ms:gone` |
| Retained (baseline V2 foundation; spec 8.1 "Page enter") | `content-in` | opacity + 6 px rise, `--motion-panel` 260 ms `--ease-out` | unchanged this pass; not a relayout delta |
| Removed (spec 8.1 "Removed" row; spec 8.2/9 component retirement) | Sidebar collapse control/state (`Sidebar.svelte` retired; `ui.sidebarCollapsed`/`toggleSidebar` removed); floating panel slide-ins (`QueuePanel`, `LyricsPanel`, `CommentsPanel` each carried Svelte `fade` 150 ms + `fly x:32` 220 ms) | removed with components | Components confirmed absent from `ui/src/lib/components/` and imports/mounts banned by `layout.check.ts`. Authorisation: spec 8.1 "Removed" row and spec 9 inventory, pre-change baseline in the earlier sections of this file (release frame pacing Home/Stats/Now Playing/Artist 6.05–6.06 ms avg, 0 frames > 16.7 ms). No isolated timing of the deleted transitions was captured before deletion — listed for approval |
| Removed / remapped (spec 8.1 "Deck tab active change") | Old `[data-nav-rail]` / `[data-side-panel]` / `[data-nav-indicator]` / `[data-nav-playlists]` CSS rules deleted; material and aurora nav rules moved to `[data-command-deck]`, brand mark to `[data-brand-mark]` | material nav transitions unchanged (260 ms/200 ms/150 ms); aurora deck nav now `--motion-standard` / `--motion-micro` `--ease-out`; old rail indicator/gradient/panel selectors gone (`[data-nav-indicator]` had `display:none` in material; aria-current/indicator markup retired with Sidebar) | `layout.check.ts` asserts retired tokens absent and `[data-command-deck]` rules present; Material/Aurora theme screenshots re-captured |

Confirmation: no added rule animates width, height, padding or the rail column (rail
expanded ↔ compact snaps at 1180 px), and no `backdrop-filter` or blurred animated layer
was introduced (none in `layout.css`; `layout.check.ts` asserts `layout.css has no
backdrop-filter`).

### Karaoke/ONNX

Measured separately in the isolated `qwektop` profile on the hidden release instance
(pid 18564), playing track `3E5_bypJzFw` on Home with the rail on Lyrics.

| Step | Observed |
| --- | --- |
| Pre-load | 342.4 MB private WS / 649.2 MB commit (renderer 152.7, GPU 77.5, host 52.9); no `karaoke-cache` |
| Toggle ON (`button[aria-label="Karaoke: remove vocals"]`) | pressed true; `karaoke runtime loaded directml=true webgpu=false load_ms=49`; RTX 5050 Laptop GPU selected; `karaoke model loaded model_key="best" pref_key="auto" load_ms=1092 device=DirectMl { device_id: 0 }`; playing stream `3E5_bypJzFw` at `position_s 73.96`, `rate 2.42` |
| Active | 764.9 MB private WS / 3127.7 MB commit (host 458.0 / 2541.6); settled 818.1 / 3125.8; CPU 10 s `12.250 CPU-s = 122.31%` of one core (7.64% of 16 logical); `karaoke-cache/tmp/` held `...stream.wav` 37,594,412 B and `...wav` 75,188,804 B |
| Toggle OFF | pressed false, title "Karaoke: remove vocals", playing true; source swapped `karaoke=false position_s=117.62 paused=false`; `karaoke prepare done ... separate_ms=52677 ... audio_seconds=213.12 rtf=0.2557 bytes=21409583`; `karaoke model unloaded reason="disabled"` |
| After OFF | Memory did NOT return to pre-load: settled 421.3 MB private WS / 720.2 MB commit (browser 25.2, GPU 78.5, host 95.6, renderer 188.4); +20 s 439.6 / 705.6; host +42.7 MB and renderer +35.7 MB vs pre-load. `karaoke-cache/` retained `UVR-MDX-NET-Inst_HQ_3__3E5_bypJzFw-4a272df6.flac` (21,409,583 B) and `tmp/...0.stream.wav` (37,594,412 B) |

Finding: the runtime/model unloads on disable, but process memory and cache files did not
return to the pre-load row within the measured window.

### Unverified / findings

- **Settings focus loss (pointer-opened)**: closing Settings with Escape after opening it
  with the pointer leaves focus on `BODY`; the keyboard-opened path returns focus to the
  Settings gear. Recorded defect.
- **Frame pacing outliers**: rail mode swap (avg 7.54 ms, 14 frames > 16.7 ms, 2 > 33 ms,
  max 42.5 ms) and Settings tab switching (avg 7.26 ms, 7 > 16.7 ms, 3 > 33 ms, max
  78.8 ms) are above the 6.06 ms baseline; Home steady had 1 frame at 18.2 ms and the
  post-resize full-view sample had 1 frame over 33 ms (36.5 ms). GPU vs JS attribution was
  not profiled in this pass.
- **Karaoke/ONNX retention**: +78.9 MB WS / +71.0 MB commit remained after OFF vs pre-load
  (settled 421.3 / 720.2 vs 342.4 / 649.2), and cache files remained on disk; model unload
  logged `reason="disabled"`.
- **Clean no-CDP launch**: +28.6 MB private WS / +81.7 MB commit and +0.31 CPU points vs
  the 2026-12-18 clean baseline; the tiny test window was visible for ~3 s at startup
  (`854280|True|1818x1125|Tauri Window`) before `hide-main.ps1` hid it, and the state was
  not CDP-verified.
- **Memory budget**: baseline and this run are above the ~110 MB target / ~150 MB ceiling
  (see Memory and CPU above). Growth check showed +6.3 MB private WS over 90 s paused.
- **Release build duration**: no fresh build-duration log was retained for the
  2026-12-19 12:02:40 binary; the prior `15m 56s` log belongs to the 2026-12-18 binary.
- **Maximized numeric row**: captured visually in `wmax.png` (320 px rail, brand visible);
  the numeric width matrix was not re-run at maximized size.
- **Unverified states**: import running, local file, episode, live stream and
  listen-together remote were not run (would need state mutation/fixtures not present in
  the isolated profile). Karaoke/ONNX above was measured on the released runtime/model
  already present on the bench; no models were downloaded.
- **Restored preferences**: isolated profile settings confirmed `locale=en`,
  `karaoke_model=best`, `volume=28`, `start_minimized=true`; `enhancedLyrics=false`;
  appearance theme back to `aurora`.
- **Cleanup**: tester processes (16420, 18564) and watchers stopped; `sivmusic-tester2.exe`
  deleted (only `sivmusic-app.exe` remains); ports 9222/5183 free; isolated
  `com.sivmusic.qwektop`, `.tester`, `.tesktop` dirs removed; user
  `com.sivmusic.desktop` data intact and `.window-state.json` identical to backup; audio
  `PolicyConfig` export identical to backup. The user's own SIVMusic PID 15220 was no
  longer running at cleanup check and was not terminated by these commands. `HEAD e46db5a`,
  106 dirty entries, no commits or pushes.

## Liquid Glass verification (2026-12-19)

This pass adds the semantic Liquid Glass layer on top of the V2 shell. It supersedes the
earlier V2 relayout confirmation that `layout.css` contained no `backdrop-filter`:
`layout.check.ts` now allowlists the scoped `.lg-glass` selectors instead.

### Gates

- `cd ui && pnpm check` - passed (0 errors, 0 warnings; svelte-check + TypeScript).
- `cd ui && pnpm test` - 43/43 self-checks passed, including the updated
  `layout.check.ts` glass token/selector and markup/lifecycle contracts.
- `cd ui && pnpm build` - passed (Vite client+server 4.95 s, static site 10.34 s;
  built stylesheet `ui/build/_app/immutable/assets/0.DJ-zqRBl.css`, 301,312 bytes).
- `git diff --check` - clean. All changes remain uncommitted on `main` at `e46db5a`.

### Real WebView2 evidence

Debug build (`target/debug/sivmusic-app.exe`) against Vite preview
`http://localhost:5183/` with CDP on `:9222`, viewport 1440x892 CSS pixels at DPR 1.25.

- **Chromium refraction**: both CommandDeck capsules and the PlayerRail footer carry
  `data-refract` and resolve to `.is-refracting` with
  `backdrop-filter: url("#lg-refract-N") blur(10px) saturate(170%)`. Their generated SVG
  graphs contain `feImage` / `feGaussianBlur`, dispersion `feDisplacementMap`,
  `feColorMatrix`, and `feComposite`. Refracting tint thins from 68% to 40% in dark and
  Aurora Day.
- **Theme and popover glass**: Settings -> Appearance -> `Aurora Day` produced a 90%
  white `.lg-glass-pop` with `blur(24px) saturate(1.6)` at 1440x892; dark Aurora restored
  to 88% dark tint. Verified live for Settings dialog, More popover, Select popover
  (`[data-slot=select-content]`, 176x288, 8 options), and AccountMenu panel
  (288x136). Escape closes More/Select; AccountMenu closes through its backdrop.
- **Now Playing**: `[data-np-view]` root keeps `backdrop-filter: none` and zero glass
  descendants. The rail footer's `:has([data-np-view])` fallback sets computed
  `backdrop-filter: none` and the thick 98% tint while Now Playing is open. The
  `.lg-glass-clear` mode pill is statically covered only; live data had `canSwitch()`
  false, so no live `.lg-glass-clear` instance was available to inspect.
- **Accessibility / media emulation**:
  - `prefers-reduced-transparency: reduce`: refracting count 3 -> 0, inline filters
    cleared, SVG filters removed, all glass resolves to `--lg-tint-thick` (98% tint),
    `background-image: none`, `::after` rim `display: none`.
  - `prefers-contrast: more`: thick 98% tint, no sheen image, no rim; foreground inset
    1 px ring plus shadow applied; refraction remains active (3 regenerated filters).
  - `prefers-reduced-motion: reduce`: transition/animation probe duration `1e-05s`,
    `scroll-behavior: auto`.
  - `html[data-rt="1"]`: refraction pauses (0 `.is-refracting`, inline filters cleared,
    no SVG filters) while CSS blur fallback remains; removing the attribute resumes
    with regenerated filters.
- **Responsive rail**: at 1024x768 and 900x700 the rail stays 68 px, CommandDeck overlap
  is 0, `scrollWidth == clientWidth`, and the glass rail footer remains visible in
  light and dark compact captures.
- **Screenshots** (in `%TEMP%\opencode\lg-verify\`, local evidence): `01-home-default.png`
  through `15-dark-compact-1024.png`, including `05-light-settings-dialog.png`,
  `06-light-home.png`, `07-light-select-popover.png`, `08-light-account-menu.png`,
  `09-light-nowplaying.png`, `10-light-nowplaying-clean.png`,
  `11-reduced-transparency.png`, `12-contrast-more.png`, `13-light-compact-1024.png`,
  `14-light-compact-900.png`, and `15-dark-compact-1024.png`.
- **Frame pacing** (rAF probe, dark Home with 3 refracting surfaces): 826 frames, avg
  6.055 ms, p50 6.1 ms, p95 6.2 ms, p99 6.2 ms, max 13.1 ms, 0 frames above 16.7 ms or
  20 ms (165 Hz cadence). Console showed only known manifest fallback and Edge tracking
  prevention notices.
- **Debug memory snapshot** (warm dark Home, preview + CDP overhead, 7 processes):
  336.6 MB private working set / 577.1 MB private commit (host 28.6, browser 27.0, GPU
  76.7, renderer 190.9, utility 8.9 + 2.8, crashpad 1.7); 5 s CPU sample 0.000 CPU-s.
  This is a debug measurement with test overhead, not the release acceptance number.
- **Release caveat**: `target/release/sivmusic-app.exe` (137,017,856 bytes, 2026-12-19
  12:02:40) predates this UI build, so clean-release memory, frame pacing, and the
  built-release capture were not re-measured for this pass. The earlier release baseline
  and its above-budget memory finding remain in the sections above.
- **Restored state**: theme returned to `theme-aurora` + `dark`; Home restored with 3
  glass surfaces / 3 refracting, no open dialog/popover/Now Playing view. Test processes
  and preview server were stopped after capture; changes remain uncommitted.

## Mini player lyric line + glass (2026-12-22)

This pass adds the compact mini-player synced lyric row, the persisted `mini_lyrics`
toggle (default on), and the mini glass surface. Work remained uncommitted on `main` at
`663a71c`; no commits, pushes, tags, dependency changes, new IPC commands, or locale
changes were made and the app version stays `1.1.0`.

### Gates (fresh run)

- `cd ui && pnpm check` - exit 0, `svelte-check found 0 errors and 0 warnings`.
- `cd ui && pnpm test` - exit 0, `44/44 self-checks passed`, including
  `mini.check.ts`, `layout.check.ts`, and `webprefs.check.mjs`.
- `cd ui && pnpm build` - exit 0, `✓ built in 28.45s`, `Wrote site to "build"`, `done`.
- `cargo fmt --all -- --check` - exit 0 (no output).
- `cargo clippy --workspace --all-targets -- -D warnings` - exit 0,
  `Finished dev profile ... in 25.30s` (no warnings).
- `$env:RUSTFLAGS='-L native=.libmpv'; cargo test --all` - exit 0; 18 test binaries,
  `915 passed; 0 failed; 12 ignored` (239, 88, 8, 50, 503 + 11 ignored, 27, plus
  zero-test/doc binaries and one ignored suite). Plain `cargo test --all` without
  `RUSTFLAGS` fails at link with `LNK1181: cannot open input file 'mpv.lib'`; the
  rerun with `RUSTFLAGS` is the passing result above.
- Release build:
  `$env:RUSTFLAGS='-L native=.libmpv'; $env:STATIC_VCRUNTIME='true'; cargo build --release -p sivmusic-app --features tauri/custom-protocol`
  - exit 0, 6m 42s; `target\release\sivmusic-app.exe` = 137,299,456 bytes,
    2026-12-23 10:20:24; `libmpv-2.dll` present beside it (117,532,160 bytes,
    2026-10-10 02:16:23).
  - vs Task 1 baseline 137,021,952 bytes (2026-12-21 09:48:24): **+277,504 bytes**.
  - vs the pre-fallback acrylic build 137,304,576 bytes: **-5,120 bytes**.
- `git diff --check` clean; content changes are limited to four tracked UI files, two
  new UI files, and the spec/plan docs. `src-tauri/src/mini.rs` and
  `src-tauri/src/lib.rs` are byte-identical to HEAD (`git hash-object` matches
  `d5026e6...` / `65cd4ef...`); `mini.rs` appears modified only from line endings.

### Bundle inventory (`ui/build/_app/immutable`)

Task 1 baseline: 215 files / 6,965,802 bytes; `.js` 152 / 5,150,971; `.css` 20 /
321,836; `.woff2` 41 / 1,421,148; remaining `.png` + `.svg` 71,847 bytes.

Fresh Step 2 inventory: 215 files / 6,971,017 bytes; `.js` 152 / 5,153,509
(+2,538); `.css` 20 / 324,513 (+2,677); `.woff2` 41 / 1,421,148 (0); `.png` 1 /
30,722; `.svg` 1 / 41,125. Delta: **+0 files / +5,215 bytes**.

Built CSS `ui/build/_app/immutable/assets/0.DWaGmLfE.css` contains the `.mini-glass`
rules. The full built CSS has 2 minified `backdrop-filter` matches, both from existing
liquid-glass/subscriber-bar/utility rules; the 3,156-character `.mini-glass` block
adds 0 `backdrop-filter` matches, and there is no new animation loop.

### Real-window checklist (release build, WebView2)

1. **Compact lyric line - passed.** A synced track shows the current line in the
   second row and advances with playback. Line changes use the grid-cell crossfade
   (`mini-lyric-in/out 0.2s`) and the progress indicator is a `scaleX` transform.
   A long line scrolls with `Marquee` (`--marquee-dx: 259px`, 8.6s); under
   `prefers-reduced-motion: reduce` it truncates instead. No word sweep, no per-word
   spans, and 0 `requestAnimationFrame` callbacks owned by the mini lyric path over a
   40 s probe; instrumentation was removed.
2. **Toggle - passed.** Fresh profile starts on. Turning it off sets
   `localStorage.mini_lyrics='0'`, `aria-pressed=false`, replaces the lyric row with
   the muted artist line, and stops further `get_lyrics` calls on Next. Turning it on
   sets `'1'`, `aria-pressed=true`, restores the grid and fetching; before the first
   cue the artist is shown and then the cue appears. The choice survives closing and
   reopening the mini window and an app restart. A preference backup export includes
   `mini_lyrics`; `webprefs.check.mjs` passes.
3. **Fallbacks - passed.** `t7-fallbacks.mjs` covered loading, track change, toggle
   on/off, null/unsynced/instrumental lyrics, `EMPTY_CUE`, `PURE_NOTE_CUE`,
   `VALID_LINE_A`, `UPDATED_B`, and fetch error: the artist remains visible with the
   toggle on, 1 `get_lyrics` request per state, `stale_prev_lyric_flash=0`, the test
   wrapper was uninstalled, and real lyrics were restored.
4. **Glass and contrast - passed (liked visual only).** Tested compact and full layouts
   over pure white and pure black in `default-light`, `default-dark`,
   `aurora-day-dark` (stays light tokens), `amoled-dark`, and `tokyonight-dark`.
   Checked title, lyric, artist, icons, toggle on/off, focus ring, hover fills,
   lyrics-tab and liked states: no title/lyric collision with expand/mic buttons, the
   compact cover fade remains, and the full-layout art shade and white text remain.
   Because the app is signed out, the real `api.rate` write fails with a login error
   and reverts; liked visual state was verified only through a temporary `/rate`
   fetch stub (removed).
5. **Fallback media features - passed.** At AMOLED baseline compact/full computed
   `rgba(22, 22, 26, 0.74)`, sheen `linear-gradient(rgba(255, 255, 255, 0.05)...)`,
   and `::after` rim. `prefers-reduced-transparency: reduce` gives opaque
   `var(--card)` (`oklch(0 0 0)` / `[0,0,0,255]`), no sheen, border
   `[255,255,255,36]`, no rim, and semantic tokens equal root tokens.
   `prefers-contrast: more` gives the same plus the inset foreground ring
   (`[250,250,250,255]`) and wins when both media queries match. Clearing emulation
   restores the baseline. With no reduced-motion preference the long line truncates
   (`ellipsis`, no marquee); with `prefers-reduced-motion: reduce` swaps are instant
   (`1e-05s`, `outCount:0`) and button transitions are `1e-05s`. Injected test style
   count is 0; `i5-*` screenshots inspected.
6. **Windows native acrylic - failed on this machine; CSS-only fallback shipped under
   Step 6.** Test machine registry reports `ProductName=Windows 10 Pro`,
   `DisplayVersion=26H2`, `CurrentBuild=26300`, `UBR=9457`; single display 1920x1200
   (working area 1920x1140) at 120 DPI (125%).
   - Pre-fallback native acrylic at 125%: compact (400x110) and full (700x225) had
     solid `84,84,84` square corners. With acrylic off, corner pixels showed the real
     backdrop (compact TL `88,86,214`, TR `255,149,0`, BL `255,255,255`, BR
     `255,149,0`; full TL `255,45,85`, TR `255,149,0`, BL `255,45,85`, BR
     `255,149,0`, plus a different background), so `SetWindowRgn` cannot clip the DWM
     acrylic corners and the plan forbids DWM corner/shadow calls. Native effect and
     region code were removed from `mini.rs`/`lib.rs`; both files now match HEAD.
   - Shipped CSS `.mini-glass`: 16px radius, 1px gradient-mask rim via `::after`, no
     `backdrop-filter`, with reduced-transparency/contrast/motion fallbacks. Window
     flags remain `.decorations(false).transparent(true).always_on_top(true).skip_taskbar(true).shadow(false).resizable(false)`.
     Captures `i6-css-compact-pattern.png` / `i6-css-full-pattern.png` show the
     pattern visible through the tint with clean rounded corners and 1px rim; corner
     pixels match the old acrylic-off values, region `[none]`, DWM attr 38 `0x0`.
   - Transparency off (`EnableTransparency=0` + fresh launch): the pattern is no
     longer visible through the tint (opaque dark card over black); rounded corners
     and content remain clean; registry value removed and re-verified absent.
   - Drag/resize: native drag moved 1:1 from `(420,230)` to `(170,290)` in ~369 ms
     with no lag; an earlier neutral-point drag moved 1:1 `(1190,190)` to `(890,270)`
     in ~339 ms. Resize layout transitions measured compact ~86-98 ms and full
     ~90-95 ms. These are CSS-only observations; native-acrylic drag/CPU/GPU could not
     be measured after removal.
7. **No regressions - passed with notes.** Widget queue/lyrics tabs switch and render
   (queue 4 items -> lyrics 23 lines -> queue); seek moved 121 -> 150; volume moved
   100 -> 44 -> mute/unmute; hover reveal works; play/pause paused drift 0; Next ->
   `Eroplanong Papel`, Previous -> `Pusong Ligaw` (loaded in 28,246 ms,
   `seekMax 303.901 -> 246.661`, auto-played, paused drift 0). Compact/full state and
   `mini_position` persist in SQLite; tray restore while compact destroyed mini and
   showed main; Back closed mini; reopening restored compact/full, position, `ls`, and
   theme. Startup console: mini 20 events (all Tracking Prevention `log.warning`,
   0 exceptions); main 241 events (1 existing updater manifest `console.error` +
   240 Tracking Prevention warnings, 0 exceptions); `globals:[]`, `styleCount:0`,
   `injected:0`. An earlier item-7 run logged 2 `Uncaught (in promise)` from
   `api.seek(v)` during rapid Next -> Previous while mpv was loading (same pattern as
   existing `PlayerRail`/`LyricsView`/`player.svelte.ts`); follow-up clean runs had
   zero mini exceptions and no source change was made.

### Step 4 measurements (release PID 16672, CSS-only surface)

Method: `siv-mem2.ps1` aggregates `WorkingSetPrivate` (private WS) and private commit
for the Rust host plus app-dedicated `msedgewebview2.exe` processes
(`com.sivmusic.desktop` command line), excluding shared pages; `siv-cpu.ps1` sums
process CPU time over 10 s and reports % of one core. All rows ran with CDP `:9222`
active, so they include debug-attach overhead. n = process count.

| State | n | Private WS | Private commit | CPU (% one core / 10 s) | GPU dedicated / 3D |
| --- | --- | --- | --- | --- | --- |
| main only, cold paused | 8 | 252.0 MB | 448.4 MB | 0.16% (0.016 CPU-s) | - |
| mini full, cold paused, lyric on | 9 | 303.7 MB | 562.7 MB | 0.000% | - |
| main + mini compact, paused, lyric on (accidental) | 9 | 303.9 MB | 564.1 MB | 0.16% | - |
| main only, playing New Release Mix | 8 | 296.6 MB | 689.3 MB | 66.83% (6.688 CPU-s) | 265.1 MB / 3.56% avg, 4.38% max |
| main only, playing Pusong Ligaw | 8 | 349.0 MB | 725.5 MB | 64.68% (6.469 CPU-s) | 277.2 MB / 3.94% avg, 5.08% max |
| mini full, warm paused, lyric on | 9 | 388.1 MB | 757.3 MB | 0.000% | - |
| mini compact, paused, lyric on | 9 | 393.3 MB | 766.2 MB | 0.31% (0.031/10.01 s) | 264.9 MB / 0% |
| mini compact, paused, lyric off | 9 | 394.4 MB | 769.2 MB | 0.31% (0.031/10.00 s) | 265.7 MB / 0% |
| mini full, playing, lyrics tab on (Waltz of Four Left Feet) | 9 | 526.5 MB | 951.5 MB | 67.79% (6.781/10.00 s) | 300.5 MB / 5.23% avg, 7.03% max |
| mini compact, playing, lyric on | 9 | 515.9 MB | 883.0 MB | 47.01% (4.703/10.00 s) | 254.6 MB / counter sample invalid |
| mini compact, playing, lyric off | 9 | 403.6 MB | 690.7 MB | 8.59% (0.859/10.00 s), 8.43% (0.844/10.01 s) | 172.4 MB / 0.15% avg, 0.22% max |

Paused lyric on/off is identical within noise; playing with lyrics on adds the
observed renderer/GPU work and memory. The warmed aggregate figures (388-526 MB) are
above the documented ~110 MB target / ~150 MB ceiling and are recorded honestly rather
than claimed as fixed. Task 1 mini-process baseline numbers are not present in the
repo or this session, so memory/CPU before/after deltas are only available for bundle
bytes and the release binary; older V2 release numbers are not a Task 1 mini baseline.

### Cleanup and restored state

- Helpers and evidence remained under `%LOCALAPPDATA%\Temp\opencode` only; no test
  helpers in the repo.
- Test app and helpers stopped; verified `sivmusic-app procs: 0` and app-dedicated
  `msedgewebview2.exe procs: 0`.
- SQLite backup written to `%LOCALAPPDATA%\Temp\opencode\sivmusic.sqlite.t7-backup`.
  Restored settings read back as `mini_compact="false"`, `mini_position="170,290"`,
  `volume="100"`; `localStorage.mini_lyrics` removed (default on); test `mini_lyrics`
  key removed from the `auto_backup_web_prefs` snapshot (keys now `appearance`,
  `custom-theme`, `lyrics_size`, `primary-theme`, `sivmusic:personal`, `zoom`).
  Theme left at `amoled` + `dark`.
- Registry `EnableTransparency` restored to absent; `AppsUseLightTheme=0`;
  `.window-state.json` unchanged (main maximized and visible). Original Pusong Ligaw
  queue/radio context (4-item queue, "Playing from Balang Araw Radio") is held in
  memory only and was not restorable after stop.
- Remaining working tree changes: `ui/src/lib/components/MiniPlayer.svelte` (+48/-5),
  `ui/src/lib/layout.check.ts` (+11/-2), `ui/src/lib/webprefs.ts` (+1), `ui/src/routes/layout.css`
  (+142), new `ui/src/lib/components/MiniLyricLine.svelte`, new `ui/src/lib/mini.check.ts`,
  plus the untracked spec and plan docs. No commits or pushes.

### Not verified on this machine / with this tooling

- 100% and 150% display scaling and dragging between monitors with different scale:
  only one 1920x1200 @125% display; display configuration was not changed.
- Windows native acrylic CPU/GPU behavior and drag/resize feel on the shipped build:
  native acrylic and region code were removed under Step 6; only pre-fallback
  square-corner evidence and CSS-only measurements exist.
- Task 1 mini-player memory/CPU baseline (not stored in the repo/session; only bundle
  and binary before numbers exist).
- Real YouTube like/dislike write and account persistence while signed out: only the
  optimistic/liked visual state was checked via a temporary `/rate` stub, since real
  `api.rate` fails fast with a login error and reverts.
- Original listening queue/radio context after stopping the app (in-memory only and
  modified by auto-advance/queue replacement before the final restore).

## Rules that do not change

- Rust/libmpv remains the single playback authority. Position ticks stay isolated.
- No fake data, no fake backend, no destructive migrations, no weakening of CSP,
  capabilities or permissions.
- Existing settings, themes, shortcuts and all 26 locales keep working.
- Every preset theme remains selectable and renders correctly; Aurora is the default look,
  not the only look.
- `docs/UI-PERFORMANCE.md` and `docs/UI-PERF-COMPLAINTS.md` are not weakened. Any change
  to a documented hot path is backed by a measurement.
