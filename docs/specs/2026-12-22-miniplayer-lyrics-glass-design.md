# SivMusic — Compact Mini Player Synced Lyric Line + Liquid-Glass Window

Date: 2026-12-22
Status: Design approved in brainstorm; written spec awaiting user review before the implementation plan
Scope: The mini-player window only (`mini` webview label): the compact 320×88 widget gets one optional synced lyric line, and the whole mini window (compact and full) gets a liquid-glass surface with native OS blur where supported.

## 1. Context

The mini player is a tiny, always-on-top, undecorated window that shares the main SPA. It has two
fixed layouts driven by its width:

- **Compact** (320×88): cover art fading in from the left, title, artist line, and transport
  controls. There is no room for the full widget's queue/lyrics tabs.
- **Full** (560×180): cover art and transport on the left; queue or lyrics tab on the right.

Today the compact widget shows only the title and artist, so a listener using it cannot see the
line being sung without expanding the widget. Its window also paints an opaque-ish flat sheet
(`lg-sheet lg-sheet-strong`), which reads as a small solid card rather than a light, see-through
widget floating over other windows.

Two focused improvements close those gaps:

1. **Compact synced lyric line.** Let the artist line double as a single whole-line lyric display
   that follows playback, while keeping the artist visible whenever there is no usable synced line.
2. **Liquid-glass mini window.** Give the mini player a see-through translucent surface on every
   platform, with native OS blur on Windows where it can be applied cleanly.

The full widget's queue/lyrics tabs already exist and stay behaviourally unchanged.

The app version is 1.1.0 and `main` is clean at `663a71c` before this work. No version bump or
release change is part of this spec.

## 2. Goals and non-goals

### Goals

- Show the current synced lyric line in the compact widget's second text row, replacing the
  artist line while a usable line exists.
- Provide a compact toggle for the lyric line, persisted in webview preferences, on by default.
- Fall back to the artist line whenever no usable synced lyric line exists, without turning the
  preference off.
- Keep the lyric line cheap: no word-by-word sweep, no karaoke clock, no per-frame JavaScript
  animation loop in the mini window.
- Make the mini window background a see-through neutral glass material on all platforms.
- Add native acrylic blur on Windows plus correct rounded-corner clipping, with CSS glass and
  opaque accessibility fallbacks that never depend on native blur being available.
- Meet WCAG 2.2 AA contrast for text and controls over the worst-case backdrop, and honour
  reduced transparency, increased contrast, and reduced motion.
- Add no dependencies, IPC commands, capabilities, or locale keys.

### Non-goals

- No redesign of the compact widget's transport controls, cover art, title, progress line, or
  320×88 dimensions.
- No change to the full widget's queue/lyrics tab behaviour, tab reset, or right-column layout.
- No changes to `CoverLyric.svelte`, `LyricsView.svelte`, `nowlyrics.svelte.ts`, or lyric
  fetching/provider logic.
- No word-level sweep, karaoke instrumentation, per-word highlight, translation, romanization, or
  source picker in the compact lyric line.
- No settings-dialog control for the compact lyric line; the compact toggle is the only control.
- No macOS vibrancy or Linux compositor blur in this change. Those platforms get CSS glass only;
  macOS vibrancy is a follow-up.
- No new window shadow, DWM corner preference, custom caption buttons, resize behaviour, or
  changes to always-on-top, skip-taskbar, drag-anywhere, position saving, or close/restore paths.
- No theme-specific mini glass tints derived from `--primary`/`--card`, and no new global palette.

## 3. Decision summary

1. **Compact lyric line + mic toggle.** The artist row becomes `MiniLyricLine.svelte`, displaying
   one whole synced line with a short crossfade. A 24×24 microphone toggle sits at the compact
   widget's top-right next to the existing expand button; it is on by default and stored under
   `mini_lyrics`. When no usable synced line is available, the row shows the artist exactly as
   before while the toggle stays on.
2. **Dedicated neutral mini glass material.** Replace `lg-sheet lg-sheet-strong` on the mini
   window root with an unlayered `.mini-glass` material in `layout.css`: low-alpha neutral tint,
   soft top sheen, and a 1 px specular rim/border, with no `backdrop-filter` or SVG refraction.
   Fixed light/dark material tokens guarantee contrast across every theme and custom theme;
   scoped semantic-token overrides on an inner wrapper let existing children inherit the mini
   palette.
3. **Opaque accessibility fallbacks.** `prefers-reduced-transparency: reduce` and
   `prefers-contrast: more` switch the card to opaque `var(--card)`, remove sheen/rim, and restore
   the active theme's normal semantic tokens; `prefers-contrast: more` adds the same inset
   foreground ring used by the existing liquid-material fallback. `prefers-reduced-motion: reduce`
   makes the lyric swap instant. The opaque fallback also covers native acrylic, so no IPC is
   needed to clear it.
4. **Windows-only native acrylic with rounded clipping.** On Windows, apply Tauri's
   `Effect::Acrylic` to the mini window and clip the window to its 16 px rounded rect
   (scaled by DPI) using `SetWindowRgn`/`CreateRoundRectRgn`. Re-apply the region on resize and
   scale changes. If acrylic or clipping cannot be made clean in the real window, do not ship it
   broken: fall back to CSS-only glass and report the result. macOS and Linux remain CSS-only.

## 4. Aesthetic direction

**Neutral liquid-glass widget.** The reference is the translucent control-surface language of
macOS 26 / iOS 26 Liquid Glass: a clear neutral tinted layer, a soft top sheen, and a thin
specular edge that catches light, sitting over real window content. It deliberately uses fixed
neutral light/dark material tokens instead of theme accent colors so the compact widget reads as
a consistent glass object and its text contrast never depends on the active theme or custom
theme. It is still built entirely from CSS tokens and rules in `layout.css`, not a new palette or
component library. The lyric line itself is restrained: one whole line in the existing compact
type slot, no karaoke color sweep or decorative lyric treatment.

## 5. Compact synced lyric line

### 5.1 Placement and layout

- **Toggle button:** top-right of the compact widget at `right-8 top-1.5`, `size-6` (24×24),
  beside the existing expand button at `right-1.5 top-1.5 size-6`. It reuses `Mic01Icon` and
  `t('player.lyrics')` for `aria-label` (and matching `title`), plus
  `aria-pressed={lyricsOn}`. It uses the existing icon-button treatment: `text-muted-foreground`
  when off, `text-primary` when on, `hover:bg-muted hover:text-foreground`, rounded-md,
  `z-10`. No new locale key is added. The button satisfies the 24×24 px minimum target size and
  keeps the expand button in its current place.
- **Title:** its reserved right margin grows from `mr-6` to `mr-14` so long titles stay clear of
  both top-right buttons. At 320 px, with the 96 px left padding and 10 px right padding, the
  title gets roughly 158 px; the existing `Marquee` continues to scroll/truncate long titles.
  The margin is on the title only.
- **Second text row:** the lyric line occupies the artist row's slot and keeps the full text
  column width (about 214 px, no `mr-14`), because the buttons sit above the row. It keeps the
  compact layout's `text-xs leading-snug` line box so the transport row does not move when the
  row switches between lyric and artist. When a lyric is shown it uses the mini foreground token
  (`text-foreground`); the artist fallback keeps `text-muted-foreground`. Both render through
  `Marquee` with a `dir="auto"` wrapper so long lines scroll and RTL text reads correctly.
- **Full widget:** the 560×180 layout is untouched behaviourally. Its transport-row mic button
  still switches the right column between queue and lyrics; it is a separate control from the
  compact lyric-line toggle. Both layouts share the new glass surface.

### 5.2 Toggle, persistence, and fetch lifecycle

- The preference key is `mini_lyrics`, stored as `'1'` (on) or `'0'` (off). It is added to
  `WEB_PREF_KEYS` in `ui/src/lib/webprefs.ts` with the comment `components/MiniPlayer.svelte`, so
  backups/restores carry it automatically and `webprefs.check.mjs` verifies it has a writer.
- **Default is on:** a missing key, or private/unreadable localStorage, yields `true`. Read and
  write use the existing localStorage-pattern try/catch style (`LyricsView` is the reference):
  when storage is unavailable, the toggle still works for the session.
- Changing the toggle writes through `setWebPref('mini_lyrics', ...)` inside a try/catch and
  updates local component state immediately. This is the deliberate persisted exception to the
  mini widget's otherwise session-local state.
- **Fetch only while the toggle is on and the compact layout is mounted.** When on,
  `MiniLyricLine.svelte` is mounted and:
  - reads the shared `nowLyrics` state (`nowLyrics.id` / `nowLyrics.lyrics`), using lyrics only
    when `nowLyrics.id === playback.now?.videoId` so a previous song's lyrics never flash on a
    track change;
  - if the current song has no lyrics in `nowLyrics` yet, asks `lyricsFor(now)` and reports the
    result with `setNowLyrics(now.videoId, lyrics)`, which drops stale late answers;
  - subscribes to `api.onLyricsUpdated` while mounted and refetches the current song through
    `lyricsFor` when its lyrics are updated (source switch, timing nudge, cache refresh), cleaning
    up the listener on destroy.
  These are the same shared primitives and deduping fetch path `CoverLyric` uses, so opening the
  full lyrics tab or the main window at the same time does not create duplicate requests.
- When the toggle is off, `MiniLyricLine` is unmounted: no fetch, no `onLyricsUpdated` listener,
  and the compact widget renders the existing artist `Marquee` directly. Turning the toggle off
  also stops any lyric display immediately. Turning it on again resumes fetching/display from the
  shared cache or a fresh `lyricsFor` call.
- Fetch failures are swallowed to the fallback (no error banner in an 88 px widget, matching
  `CoverLyric`'s handling); the next song or a lyrics-updated event tries again.

### 5.3 Line selection and text rules

`MiniLyricLine.svelte` mirrors `CoverLyric`'s selection logic without its word/clock machinery:

- Usable lines exist only when `lyrics?.synced && !lyrics.instrumental`; otherwise `lines` is
  `null` and the artist fallback shows.
- Elapsed lyric time is `ms = playback.position * 1000 - (lyrics?.offset_ms ?? 0)`. It uses the
  position ticks the player already delivers; there is no local clock, no `requestAnimationFrame`,
  and no `playback.speed` scaling.
- The active line is the last entry in `lines` whose `time_ms !== undefined` and
  `time_ms <= ms` (lines arrive sorted). Before the first cue (`index = -1`) there is no active
  line and the artist fallback shows.
- Candidate text is `line.text.trim()`. If it is empty or matches `/^[♪\s]+$/u` (a pure musical-note
  or whitespace line), that line counts as missing and the artist fallback shows. This covers
  instrumental/intro breaks and provider placeholder lines.
- When a valid line exists, display that trimmed line text only. Do **not** substitute
  `romanized` or `translation`, even when the user enabled those in the lyrics tabs. Word timing
  data (`words`) is ignored; word-synced and line-synced lyrics both render as one whole line.
- No line text is displayed when the toggle is off; the artist line is shown as today.

### 5.4 Rendering and motion

- One line only: long text uses the existing `Marquee` component, so it scrolls when it overflows
  and truncates when `prefers-reduced-motion: reduce` is active. No new text layout primitive.
- Line changes use a whole-line crossfade keyed on the displayed text, with the outgoing and
  incoming lines sharing the row's single cell during the transition. Timing uses the shared
  `--motion-standard` (200 ms) and `--ease-out` tokens; opacity only (optionally a very small
  vertical settle), no per-word coloring, blur, or sweep. If the same text repeats on consecutive
  lines, no visual change is required.
- Under `prefers-reduced-motion: reduce`, the swap is instant (the global animation/transition
  guard plus the component's own reduced-motion handling, without relying on a per-frame clock).
- When the selected line is missing and the row falls back to the artist, switch without a lyric
  crossfade (the artist `Marquee` behaves as existing). When a lyric line becomes available while
  the artist is visible, crossfade it in normally; under reduced motion both swaps are instant.
- The crossfade must be compositor-friendly (opacity/transform on the text spans) and must not
  run as an idle loop. No timers or clocks tick between line changes.

### 5.5 State coverage

| State | Second row in compact widget | Toggle / fetch |
| --- | --- | --- |
| Toggle off | Existing artist `Marquee` (muted) | `MiniLyricLine` unmounted; no fetch or listener |
| On, no track / no artist | Empty artist line as today | No current song to fetch |
| On, lyrics loading or fetch failed | Artist fallback; no spinner | Toggle stays on; one deduped `lyricsFor` request |
| On, no lyrics / unsynced / instrumental | Artist fallback | Toggle stays on; state cached in `nowLyrics` |
| On, before first synced cue | Artist fallback | Position ticks update derived index |
| On, active line text empty or pure `♪`/whitespace | Artist fallback | Same as above |
| On, valid synced line | Whole trimmed line, foreground color; crossfade on change; `Marquee` if long | Derived from position ticks only |
| On, paused or seeking | Selected line follows `playback.position`; no independent clock | Paused holds current line; seeks jump to the new line |
| On, track change | Previous song's lyrics are never shown for the new song (id guard); artist fallback until the new lyrics arrive | `lyricsFor(now)` → `setNowLyrics`; stale answers dropped |
| On, `lyrics-updated` event | Refetch current song and update line | Listener cleaned up on unmount |
| On, RTL or long lyric | `dir="auto"` wrapper; `Marquee` scroll/truncate | Same rules |
| On, reduced motion | Whole-line swap instant; long line truncated | Toggle/fetch unchanged |
| On, toggle turned off then on | Artist immediately; lyric returns from cache or refetch | Persisted `'0'`/`'1'` under try/catch |

## 6. Mini glass material

### 6.1 Material and scope

- Add an unlayered `.mini-glass` material in `ui/src/routes/layout.css`, beside the existing
  liquid-material rules, and replace `lg-sheet lg-sheet-strong` on the `MiniPlayer.svelte` root
  with `mini-glass`. The root keeps its layout classes (`rounded-2xl border`, sizing, overflow,
  drag region) and its `lg-`/sheet classes are removed. No `bg-card` is added.
- `.mini-glass` supplies:
  - a low-alpha neutral tint as `background-color` using the fixed per-mode token;
  - a soft top sheen as `background-image` (white at 5% alpha at the top fading to transparent
    by about 48%);
  - a 1 px specular rim/border: a neutral border color plus an inset/gradient rim (the same
    layered-rim idea as liquid glass, using mini rim tokens rather than theme colors).
- It deliberately has **no `backdrop-filter` / `-webkit-backdrop-filter`** and no SVG refraction.
  See-through comes from the translucent tint over the transparent Tauri window (sharp live
  desktop behind it when there is no native blur, blurred desktop behind it when Windows acrylic
  is active).
- It applies to both the compact and full mini layouts. The compact cover-art fade and the full
  layout's cover-art fade plus existing left-side art shade stay in place; cover art remains over
  the glass tint, with the rim overlay above content at the edge.
- Because `.mini-glass` is unlayered, it outranks utility fills without `!important`, matching
  the existing material section's convention.

### 6.2 Fixed material tokens and contrast floor

The mini material does not derive its tint or semantic colors from `--card`, `--primary`, or
other theme tokens, because custom themes can make those arbitrarily low-contrast over a
see-through backdrop. The token values are fixed per light/dark mode and declared in selector
blocks after the theme palette rules:

- Light (first block): `:root` and `.theme-aurora-day` (including `.dark.theme-aurora-day`,
  because Aurora Day is always light even under `html.dark`).
- Dark (second block, so it overrides `:root` at equal specificity): `.dark`, `.theme-aurora`
  (always dark: its palette block is `.theme-aurora, .dark.theme-aurora`), and `.theme-amoled`
  (always dark). Other `.theme-*` and custom themes inherit the light or dark set from
  `:root` / `.dark`; `.dark.theme-aurora-day` keeps the light set because its two-class selector
  outranks `.dark`.

Material token values:

| Token | Light | Dark |
| --- | --- | --- |
| `--mini-tint` | `rgb(250 250 252 / 74%)` | `rgb(22 22 26 / 74%)` |
| `--mini-sheen` | `rgb(255 255 255 / 5%)` | `rgb(255 255 255 / 5%)` |
| `--mini-fg` | `#141418` | `#f7f7fb` |
| `--mini-muted-fg` | `#3f3f46` | `#dcdce2` |
| `--mini-accent` | `#4338ca` | `#c4ceff` |
| `--mini-accent-fg` | `#ffffff` | `#101018` |
| `--mini-muted` | `rgb(0 0 0 / 8%)` | `rgb(255 255 255 / 12%)` |
| `--mini-border` | `rgb(20 20 24 / 14%)` | `rgb(255 255 255 / 16%)` |
| `--mini-rim-1` (top-left) | `rgb(255 255 255 / 85%)` | `rgb(255 255 255 / 34%)` |
| `--mini-rim-2` (mid) | `rgb(20 20 24 / 12%)` | `rgb(255 255 255 / 10%)` |
| `--mini-rim-3` (bottom-right) | `rgb(67 56 202 / 30%)` | `rgb(196 206 255 / 28%)` |

`--mini-muted` is a surface fill (hover states, skeletons, empty cover placeholder), not a text
color. The border/rim/sheen are decorative material tokens; the contrast acceptance floor below
applies to text, icons, focus rings, and active controls.

**Worst-case contrast check.** The tint is composited over the worst backdrops for its mode:
dark tint over pure white (brightest result) and light tint over pure black (darkest result),
including the 5% white sheen at the top. Ratios below use sRGB alpha compositing with the tokens
above (computed 2026-12-22; rounding is ±0.01):

| Mode | Worst backdrop (bottom / top-with-sheen) | Pair | Ratio (bottom / top) | Floor |
| --- | --- | --- | --- | --- |
| Dark | `rgb(83 83 86)` / `rgb(92 92 94)` | `--mini-fg` on tint | 7.17 / 6.24 | Text ≥ 4.5 |
| Dark | same | `--mini-muted-fg` on tint | 5.61 / 4.89 | Text ≥ 4.5 |
| Dark | same | `--mini-accent` on tint | 4.97 / 4.33 | UI/icons/ring ≥ 3 |
| Dark | accent button | `--mini-accent-fg` on `--mini-accent` | 12.28 | Text ≥ 4.5 |
| Light | `rgb(185 185 186)` / `rgb(189 189 189)` | `--mini-fg` on tint | 9.37 / 9.78 | Text ≥ 4.5 |
| Light | same | `--mini-muted-fg` on tint | 5.33 / 5.56 | Text ≥ 4.5 |
| Light | same | `--mini-accent` on tint | 4.03 / 4.21 | UI/icons/ring ≥ 3 |
| Light | accent button | `--mini-accent-fg` on `--mini-accent` | 7.90 | Text ≥ 4.5 |

Acceptance: all full-opacity text meets ≥ 4.5:1, and icons, focus rings, active toggles, and
other UI indicators meet ≥ 3:1, in both modes, against both the bottom and sheened worst-case
backdrop. The final values must be re-checked in the real webview over pure white and pure black
backgrounds. De-emphasized inactive lyric lines in the full widget's `LyricsView compact` keep
their existing opacity dimming (the active line uses the full foreground token).

### 6.3 Scoped semantic-token overrides

Existing children inside the widget consume semantic theme tokens (`text-foreground`,
`text-muted-foreground`, `bg-muted`, `bg-primary`, `text-primary-foreground`, `text-primary`,
`ring-ring`, etc.). To make all of them use the mini palette without editing shared components:

- The root `.mini-glass` element keeps only the material visuals and layout. Move the content
  (compact and full layouts) inside one inner wrapper carrying a mini token-scope attribute/class
  (for example `data-mini-tokens`) and the default `text-foreground`; the root no longer sets a
  resolved text color. The wrapper is `relative flex h-full w-full` (or equivalent) so layout is
  unchanged.
- The scope sets only these semantic overrides:
  - `--foreground: var(--mini-fg)`
  - `--muted-foreground: var(--mini-muted-fg)`
  - `--primary: var(--mini-accent)`
  - `--primary-foreground: var(--mini-accent-fg)`
  - `--muted: var(--mini-muted)`
  - `--ring: var(--mini-accent)`
- This covers the compact controls, title/artist/lyric text, play button, progress line, hover
  fills, full-layout queue rows, `LyricsView compact` (active line, muted inactive lines,
  `bg-muted` loading skeleton), and focus rings. The full-layout left side keeps its existing
  white-on-art treatment and art shade; it is not converted to semantic tokens.

### 6.4 Accessibility and OS fallbacks

All fallbacks live with the `.mini-glass` rules in `layout.css`, in the same media-query pattern
as the existing liquid-material fallbacks:

- **`prefers-reduced-transparency: reduce`:** `.mini-glass` becomes fully opaque
  `background-color: var(--card)`, drops the sheen/rim gradient and pseudo-element, and uses a
  normal neutral theme border/edge; the token-scope wrapper resets its six semantic overrides
  (for example via `inherit` so the theme's `:root`/`.dark` values show through). Because the
  card is fully opaque, it also hides any native acrylic behind it; no IPC is needed to clear the
  native effect.
- **`prefers-contrast: more`:** same opaque `var(--card)` + normal theme tokens + no sheen/rim
  mask, plus the inset `1px var(--foreground)` ring used by the existing sheet/glass high-contrast
  fallback.
- **`prefers-reduced-motion: reduce`:** lyric line crossfade is instant; `Marquee` shows plain
  truncated text. Existing global reduced-motion rules remain in force.
- **Native effect unavailable / unsupported OS:** CSS glass is already the complete visual
  surface; the native effect only adds blur behind it. No layout or readability depends on native
  blur.
- **Windows "Transparency effects" or "Animation effects" off:** verify in the real app that the
  widget remains readable and does not rely on acrylic; CSS fallbacks must still hold if WebView
  reports reduced transparency or native effects are rejected.

## 7. Windows native acrylic and rounded clipping

### 7.1 Effects

- In `src-tauri/src/mini.rs`, behind `#[cfg(target_os = "windows")]`, apply Tauri's acrylic effect
  to the mini window when it is built:
  `EffectsBuilder::new().effect(Effect::Acrylic).build()` passed to `win.set_effects(...)`, using
  `tauri::window::{Effect, EffectsBuilder}`. No explicit effect color is passed; the CSS mini
  tint supplies the visual color so contrast tokens stay authoritative.
- Failures are ignored (for example effect unsupported or refused by the OS); the widget falls
  back to CSS glass. No error dialog, no crash, no change to window creation.
- The call is made once per mini window creation, before or as the window is shown. No new crate
  is added: Tauri's `window-vibrancy` path is already in the dependency tree.
- No changes are made to `Cargo.toml`: the `windows` crate 0.61 features already enabled include
  `Win32_Foundation` and `Win32_Graphics_Gdi`, which cover the region APIs; `tauri`'s existing
  features already expose `EffectsBuilder`/`Effect`/`set_effects`.
- macOS and Linux get no native effect call in this change. macOS vibrancy is noted as a
  follow-up.

### 7.2 Rounded region clipping

DWM acrylic fills the window rectangle, while the CSS card is rounded (`rounded-2xl` = 16 CSS
px). If left alone, acrylic would show square corners behind the rounded CSS card. To keep the
window itself rounded:

- Add a small Windows-only helper (called from `mini::open` on creation and idempotently after
  size/scale changes) that:
  1. Reads the window's physical size (`inner_size` / current physical width and height) and
     current scale factor.
  2. Computes physical radius `r = round(16.0 * scale_factor)` and calls
     `CreateRoundRectRgn(0, 0, width + 1, height + 1, 2 * r, 2 * r)`.
  3. Calls `SetWindowRgn(hwnd, region, true)` with `win.hwnd()`. On success Windows owns the region
     (do not delete it); on failure delete the region with `DeleteObject` so no GDI object leaks.
  4. Ignores a failed `SetWindowRgn` (CSS glass remains; the helper never panics or blocks).
- Re-apply the region:
  - after `mini::set_compact` resizes the window;
  - from the existing `src-tauri/src/lib.rs` `.on_window_event` handler for the mini label on
    `WindowEvent::Resized` and `WindowEvent::ScaleFactorChanged`, delegating to a `mini` helper.
    Keep the handler label-gated so the main window, cipher, overlay, and other windows are
    unaffected.
- Keep the region geometry calculation as a small pure helper with unit tests in `mini.rs`'s
  existing test module (radius and `width + 1`/`height + 1` bounds, including fractional DPI
  rounding), so the math is covered on all build platforms without calling GDI in tests.
- Deliberately reject alternatives that do not match the CSS radius: DWM's built-in corner
  preference (about 8 px, not 16 px) and enabling the OS window shadow (`shadow(true)` gives a
  square-ish 1 px border/shadow mismatch around the rounded transparent window). The window stays
  `shadow(false)`.

### 7.3 Verification and failure policy

DWM acrylic's interaction with `SetWindowRgn` is not guaranteed by the CSS design and must be
verified in a real Windows mini window:

- Acceptance: native acrylic visibly blurs what is behind the glass, all four corners are rounded
  with no square acrylic corner or 1 px rim artifact, in both compact and full sizes and at
  100%/125%/150% display scaling (and after moving between monitors with different scale).
- If acrylic ignores the region or corners cannot be clipped cleanly, do not ship a visibly
  broken result: disable the Windows native effect (leaving CSS glass only) or fix the clipping,
  and report what was observed.
- Measure drag-anywhere and compact/full resize feel with acrylic active. Legacy acrylic on
  Windows 10 and DWM acrylic on Windows 11 have known drag-performance caveats; if the widget is
  unusably slow on the test machine, report it and prefer disabling native acrylic over shipping
  a laggy widget. Record the Windows build and observed behavior in the final report.

## 8. Files and component changes

### New

- `ui/src/lib/components/MiniLyricLine.svelte` — one-line synced lyric display with artist
  fallback, shared-lyrics fetch/listener lifecycle, whole-line crossfade, and `Marquee` overflow
  handling.
- `ui/src/lib/mini.check.ts` — Node self-check (discovered automatically by `run-checks.mjs`)
  covering the mini-specific invariants: `mini-glass` is used instead of sheet classes; no blur
  or rAF clock in the mini lyric path; `mini_lyrics` is in `WEB_PREF_KEYS`; `MiniLyricLine`
  reuses `lyricsFor`/`onLyricsUpdated`/`setNowLyrics`; `layout.css` defines the mini material,
  token blocks, and fallback media queries; `mini.rs` carries the Windows-only acrylic/region
  code. Keep the checks as simple source assertions in the style of `layout.check.ts`.
- `docs/plans/2026-12-22-miniplayer-lyrics-glass.md` — implementation plan (written after this
  spec is approved).

### Modified

- `ui/src/lib/components/MiniPlayer.svelte` — root `mini-glass` + inner token-scope wrapper;
  compact mic toggle at `right-8 top-1.5`, title `mr-14`, conditional `MiniLyricLine`/artist
  fallback; full layout otherwise unchanged.
- `ui/src/lib/webprefs.ts` — add `'mini_lyrics'` to `WEB_PREF_KEYS` with the writer comment.
- `ui/src/routes/layout.css` — `.mini-glass` material, light/dark mini token blocks, scoped
  token override rule, reduced-transparency/contrast/reduced-motion fallbacks.
- `ui/src/lib/layout.check.ts` — update the existing MiniPlayer assertion (currently expects
  `lg-sheet lg-sheet-strong`) to expect `mini-glass` and no `lg-sheet`/`bg-card`.
- `src-tauri/src/mini.rs` — Windows-only acrylic application, rounded region clip helper,
  region re-application on creation/resize/scale, pure geometry unit test.
- `src-tauri/src/lib.rs` — label-gated mini resize/scale hook in `.on_window_event` calling the
  `mini` region helper (Windows-only or internally cfg-gated).

### Unchanged

`CoverLyric.svelte`, `LyricsView.svelte`, `nowlyrics.svelte.ts`, `api.ts`, locale files,
`src-tauri/Cargo.toml`, `src-tauri/tauri.conf.json`, capabilities, window sizes/positioning, and
the full widget's tab state.

## 9. Testing and verification

### Automated gates

Run all of these and record actual output before calling the work done:

- `cd ui && pnpm check`
- `cd ui && pnpm test` (includes `webprefs.check.mjs`, updated `layout.check.ts`, new
  `mini.check.ts`)
- `cd ui && pnpm build`
- From the repository root:
  - `cargo fmt --all -- --check`
  - `cargo clippy --workspace --all-targets -- -D warnings`
  - `cargo test --all`

No dependency changes are expected, so `cargo audit`/`cargo deny` are only needed if dependency
files unexpectedly change. No live-network ignored lyrics tests are required for this UI/state
work.

### Real-window / WebView verification

Run the app on Windows (the primary target for native acrylic) and check:

1. **Compact lyric line:** current synced line appears in the second row and changes with the
   song; whole-line crossfade; long lines scroll via `Marquee`; no word sweep; no per-frame
   requestAnimationFrame loop in the mini webview.
2. **Toggle:** starts on for a fresh profile; turning it off immediately shows the artist and
   stops lyric fetching; turning it on restores the lyric line; state survives closing/reopening
   the mini window and app restart; backup/restore includes `mini_lyrics`.
3. **Fallbacks:** loading, no lyrics, unsynced, instrumental, before the first cue, empty/pure-`♪`
   lines, and fetch failure all show the artist with the toggle still on. On a track change, the
   old song's lyric does not flash. A lyrics update (source/timing change) refreshes the line.
4. **Glass and contrast:** inspect compact and full layouts over pure white and pure black
   backgrounds, in default light and dark, Aurora Day under dark mode, AMOLED, and at least one
   other/custom theme. Text, icons, focus rings, liked/active states, and hover fills stay
   readable; title and lyric do not overlap the expand/mic buttons; cover fade and full-layout art
   shade remain intact.
5. **Fallback media features:** simulate/verify `prefers-reduced-transparency: reduce`,
   `prefers-contrast: more`, and `prefers-reduced-motion: reduce` (DevTools emulation and/or OS
   settings): opaque theme card with no sheen/rim, high-contrast inset ring, normal theme tokens
   restored, instant lyric/text swaps, truncated long lines under reduced motion.
6. **Windows native acrylic:** verify visible blur behind the glass, rounded corners with no
   square acrylic artifacts, compact/full sizes, 100%/125%/150% scaling and cross-monitor DPI
   changes, and acrylic remaining behind the CSS tint. Confirm CSS fallback still looks right if
   transparency/effects are disabled. Check drag-anywhere and resize feel; record Windows build
   and observations.
7. **No regressions:** full widget queue/lyrics tab still works; play/pause/prev/next/seek/volume/
   like behave; drag, position memory, collapse/expand, close-to-main, and tray restore behave;
   no new console errors or warnings.

### Performance evidence

Because lightweightness is mandatory, record before/after evidence rather than asserting it:

- production build output delta (JS/CSS size) from `pnpm build`;
- mini + main WebView2 aggregate private working set and private commit while idle/playing before
  and after the change (same measurement method, reported honestly; temporary scripts stay out of
  the repo);
- verify the mini lyric line adds no rAF loop and no `backdrop-filter` in app CSS, and note
  observed CPU/GPU behavior with and without Windows acrylic, including drag/resize feel.

### Automated test additions

- Pure region geometry/radius unit test in `mini.rs`.
- `mini.check.ts` invariants as listed in Section 8, plus the updated `layout.check.ts`
  assertion; `webprefs.check.mjs` automatically validates `mini_lyrics`.

## 10. Risks, limits, and follow-ups

- **DWM acrylic vs `SetWindowRgn` (highest risk):** Windows may paint the system backdrop outside
  the clipped region or behave differently across builds. Must be verified in a real window; ship
  CSS-only Windows glass rather than square acrylic if it cannot be clipped cleanly.
- **Acrylic drag latency and GPU cost:** known caveat, especially legacy acrylic on Windows 10.
  Measure; disable native acrylic if the widget is unusable, and report the trade-off.
- **Fixed neutral mini palette trade-off:** the mini glass no longer picks up theme accent colors
  (unlike the rest of the app's liquid material). This is intentional so contrast tokens hold for
  all themes/custom themes; the neutral tint/sheen still follows the app's glass language.
- **Contrast math vs real rendering:** the table assumes sRGB alpha compositing over pure
  white/black; real compositor blending, DPI, display profiles, and acrylic blur may shift pixels
  slightly. The worst-case margins (text ≥ 4.89 at the sheened top) leave headroom, and the real
  webview check over pure white/black is required. Sheen opacity must not be raised above 5% or
  the tint lowered in alpha without recomputing the table.
- **Extra lyrics request when compact + toggle on:** the default-on line fetches lyrics for the
  current song when the compact mini opens and nothing is cached, similar to `CoverLyric`.
  `lyricsFor` dedupes concurrent requests and the toggle prevents fetching when off. Slower/offline
  providers simply leave the artist fallback visible.
- **Transparency fallback relies on CSS, not effect teardown:** native acrylic stays applied under
  an opaque fallback card, which is visually hidden. If a future platform cares about disabling
  the effect itself, that would be a separate change.
- **macOS vibrancy** is not included; macOS/Linux get the see-through CSS glass surface only.
- **No per-window live lyric sync across windows:** the compact toggle is local to the mini
  webview and shared via localStorage; like other webview prefs, it is persisted for backup rather
  than driving main-window UI.

## 11. Acceptance checklist

- [ ] Compact widget shows one whole synced lyric line, crossfading on line changes, with
      `Marquee` overflow handling and no per-frame clock.
- [ ] Mic toggle is top-right beside expand, uses existing icon/label, persists `mini_lyrics`
      default on, and is keyboard reachable with `aria-pressed` and visible focus.
- [ ] All missing/unusable lyric states fall back to the artist while keeping the toggle on; toggle
      off restores today's artist line and stops lyric fetching.
- [ ] `.mini-glass` replaces sheet classes on the mini root, has no `backdrop-filter`/refraction,
      and applies to compact and full layouts.
- [ ] Fixed light/dark tokens meet the recorded contrast ratios (text ≥ 4.5:1, UI ≥ 3:1) over
      worst-case white/black backdrops with sheen, across themes.
- [ ] Reduced-transparency/high-contrast fallbacks use opaque `var(--card)`, restore theme semantic
      tokens, and drop sheen/rim; high contrast adds the inset ring; reduced motion makes swaps
      instant.
- [ ] Windows acrylic is applied behind `cfg(target_os = "windows")` with clean rounded clipping or
      is disabled/reported if it cannot be made clean; CSS-only remains on macOS/Linux.
- [ ] `pnpm check`, `pnpm test`, `pnpm build`, `cargo fmt --all -- --check`,
      `cargo clippy --workspace --all-targets -- -D warnings`, and `cargo test --all` pass.
- [ ] Real-window verification checklist and before/after size/memory/drag observations are
      recorded; full widget queue/lyrics tabs remain unchanged.
