# SivMusic Mini Player Synced Lyric Line + Liquid Glass Implementation Plan

Date: 2026-12-22
Spec: `docs/specs/2026-12-22-miniplayer-lyrics-glass-design.md`
Status: Awaiting user approval of this plan and execution-mode choice

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give the compact 320×88 mini player one optional whole-line synced lyric row (persisted as `mini_lyrics`, default on, artist fallback) and replace the mini window's flat sheet with the fixed neutral `.mini-glass` surface, including Windows-native acrylic with a rounded window region and accessible CSS fallbacks.

**Architecture:** The Svelte mini window keeps one root component (`MiniPlayer.svelte`) for both layouts. A new `MiniLyricLine.svelte` replaces only the compact artist row while the toggle is on, reusing the shared `nowLyrics` cache and `lyricsFor`/`onLyricsUpdated` path and deriving its line from existing playback ticks. The root switches from `lg-sheet lg-sheet-strong` to `.mini-glass`, with an inner `[data-mini-tokens]` wrapper scoping six semantic CSS variables to fixed per-mode mini values. CSS handles tint, sheen, rim, crossfade, and reduced-transparency/contrast/motion fallbacks without `backdrop-filter` or SVG refraction. On Windows only, `mini.rs` applies Tauri's `Effect::Acrylic` and a 16 CSS-px rounded GDI window region, re-clipped on resize/scale events from `lib.rs`.

**Tech stack:** Svelte 5 runes + TypeScript, Tailwind CSS 4 utilities, hand-written CSS in `ui/src/routes/layout.css`, Node source self-checks (`pnpm test`), Tauri 2.11 / Rust with existing `windows` 0.61 GDI features.

**Source of truth:** `docs/specs/2026-12-22-miniplayer-lyrics-glass-design.md` (approved). If this plan and the spec disagree, stop and resolve the discrepancy before coding; do not silently reinterpret either.

## Working agreements

- The spec is approved; **this plan and the execution-mode choice are the remaining gate**. Do not edit application or test source until the user approves this plan and chooses Subagent-Driven (recommended) or Inline Execution.
- Implement tasks in order. Each task ends with its stated verification, expected result, and checkpoint. Do not skip the red step or fold later tasks into an earlier one.
- No commits, pushes, tags, or version changes. Version stays 1.1.0.
- No new dependencies, no `Cargo.toml`/`Cargo.lock` feature changes, no IPC/commands/capabilities/locale changes, and no edits to `CoverLyric.svelte`, `LyricsView.svelte`, `nowlyrics.svelte.ts`, or `api.ts`.
- Do not touch the full widget's queue/lyrics tab state, tab click behavior, right-column layout, art shade, cover fade, or white-on-art left column.
- Temporary evidence helpers live under `%LOCALAPPDATA%\Temp\opencode`, never in the repository. Read-only source inspection and build outputs are fine; clean up any test app processes you start.
- Record actual command output and measurements as you go. Never report an unexecuted check or an unobserved visual state as verified.
- If native Windows acrylic cannot be clipped cleanly or makes dragging/resizing unusable, follow the Task 7 fallback policy and report the observed Windows build and behavior. CSS glass is the complete baseline surface on every platform.

## File map

| File | Action | Responsibility |
| --- | --- | --- |
| `ui/src/lib/mini.check.ts` | New | Source checks for mini token scope, toggle/persistence, lyric line behavior, CSS material/fallbacks, Rust acrylic/clipping, and the `lib.rs` hook. |
| `ui/src/lib/layout.check.ts` | Modify (lines 365–366) | Replace the old `MiniPlayer` `lg-sheet` assertion with `.mini-glass`/no-sheet/no-card/no-blur assertions. |
| `ui/src/lib/webprefs.ts` | Modify (after line 20) | Add `'mini_lyrics', // components/MiniPlayer.svelte` to `WEB_PREF_KEYS`. |
| `ui/src/lib/components/MiniLyricLine.svelte` | New | One-line synced lyric display with shared lyrics lifecycle, artist fallback, whole-line crossfade, and `Marquee`. |
| `ui/src/lib/components/MiniPlayer.svelte` | Modify | `.mini-glass` root, `[data-mini-tokens]` wrapper, compact mic toggle, `mr-14` title, conditional lyric row, persisted `mini_lyrics`. |
| `ui/src/routes/layout.css` | Modify (insert before line 2333) | Mini light/dark tokens, `.mini-glass`, rim, token scope, crossfade, reduced-transparency/contrast fallbacks. |
| `src-tauri/src/mini.rs` | Modify | Windows-only acrylic, pure region geometry + tests, GDI rounded clip, `refit` helper, reclip after `set_compact`. |
| `src-tauri/src/lib.rs` | Modify (after line 1918) | Windows-only, label-gated mini `Resized`/`ScaleFactorChanged` reclip hook. |
| `docs/V2-EXECUTION-STATUS.md` | Modify (before line 585) | Append Task 7 verification evidence and the acrylic observation/fallback outcome. |

Out of scope: `CoverLyric.svelte`, `LyricsView.svelte`, `nowlyrics.svelte.ts`, `api.ts`, locales, `src-tauri/Cargo.toml`, `src-tauri/tauri.conf.json`, capabilities, `package.json`, lockfiles, window sizing/positioning behavior, and the full widget's tab mechanics.

## Verification commands and check counts

Run frontend commands from `ui/` and Rust commands from the repository root:

```powershell
cd ui
pnpm check
pnpm test
pnpm build
```

```powershell
cargo fmt --all -- --check
cargo clippy --workspace --all-targets -- -D warnings
cargo test --all
```

The repository currently has 43 self-checks (41 `.check.ts` + 2 `.check.mjs`). Adding `mini.check.ts` makes 44; a fully green `pnpm test` prints each `PASS`/`FAIL` line and ends with `44/44 self-checks passed`. Targeted checks during red/green cycles can be run directly with `node --experimental-strip-types src/lib/mini.check.ts` (from `ui/`) and `node --experimental-strip-types src/lib/layout.check.ts` / `node src/lib/webprefs.check.mjs`.

## Task 1: Baseline evidence and red checks

**Goal:** Record the pre-change state and turn the mini-player contract into failing source checks before touching application code.

### Step 1: Record the repository, platform, and baseline gates

From the repository root:

```powershell
Set-Location 'C:\Users\DanielsLPT\Documents\Default Project\SivMusic'
git status --short
git rev-parse HEAD
Get-ComputerInfo -Property WindowsProductName, WindowsVersion, OsBuildNumber | Format-List
Get-ItemProperty 'HKLM:\SOFTWARE\Microsoft\Windows NT\CurrentVersion' |
  Select-Object ProductName, DisplayVersion, CurrentBuildNumber, UBR | Format-List
```

Expected at plan time: only the two untracked documents (`docs/plans/2026-12-22-miniplayer-lyrics-glass.md` and `docs/specs/2026-12-22-miniplayer-lyrics-glass-design.md`), HEAD `663a71c38482c8e38c3223b09e7b2f05abc10a66`, `Win32_OperatingSystem` reporting Windows 11 Pro 10.0.26300 Build 26300, and registry `ProductName` Windows 10 Pro / `DisplayVersion` 26H2 / `UBR` 9457. Record the actual output; if HEAD differs or application files are modified, stop and resolve that before continuing.

Run the baseline frontend gates:

```powershell
Set-Location ui
pnpm check
pnpm test
pnpm build
```

Expected: `svelte-check found 0 errors and 0 warnings`; `43/43 self-checks passed`; `vite build` completes with `✓ built in ...`. If the baseline is not green, record the failure and do not proceed until it is understood.

### Step 2: Record the baseline bundle and release metrics

Inventory every file under the immutable bundle directory, with no extension filter beyond grouping:

```powershell
Set-Location ..
$inv = Get-ChildItem 'ui\build\_app\immutable' -Recurse -File
$inv | Measure-Object Length -Sum | Select-Object Count, Sum
$inv | Group-Object Extension | Sort-Object Name | ForEach-Object {
  [pscustomobject]@{
    Extension = $_.Name
    Files = $_.Count
    Bytes = ($_.Group | Measure-Object Length -Sum).Sum
  }
} | Format-Table -AutoSize
```

At plan time this was 215 files / 6,965,802 bytes total; `.js` 152 / 5,150,971; `.css` 20 / 321,836; `.js` plus `.css` 172 / 5,472,807; `.woff2` 41 / 1,421,148; `.png` 1 / 30,722; `.svg` 1 / 41,125. Re-run and record the actual pre-change inventory; the same command is the after-change comparison.

Build a baseline release binary with the production protocol feature, then record its size and date:

```powershell
$env:RUSTFLAGS='-L native=.libmpv'
$env:STATIC_VCRUNTIME='true'
cargo build --release -p sivmusic-app --features tauri/custom-protocol
Get-Item target\release\sivmusic-app.exe, target\release\libmpv-2.dll |
  Select-Object Name, Length, LastWriteTime
```

Expected: a successful release build and `sivmusic-app.exe` beside `libmpv-2.dll`. The existing binary at plan time was 137,021,952 bytes, dated 2026-12-21 09:48:24; replace that observation with the freshly built values. A release build without `tauri/custom-protocol` loads the dev URL and is not valid evidence.

Launch it with CDP for repeatable mini measurements:

```powershell
Get-Process sivmusic-app -ErrorAction SilentlyContinue | Stop-Process -Force
Start-Sleep -Seconds 2
Remove-Item Env:WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS -ErrorAction SilentlyContinue
$env:WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS='--remote-debugging-port=9222'
Start-Process 'target\release\sivmusic-app.exe'
Start-Sleep -Seconds 12
$tools = "$env:LOCALAPPDATA\Temp\opencode"
Invoke-RestMethod http://127.0.0.1:9222/json | Select-Object id,title,url | Format-Table -AutoSize
node "$tools\siv-cdp.mjs" tap 'header[data-command-deck] button[aria-label="Toggle mini player"]'
Start-Sleep -Seconds 3
Invoke-RestMethod http://127.0.0.1:9222/json | Select-Object id,title,url | Format-Table -AutoSize
$mini = (Invoke-RestMethod http://127.0.0.1:9222/json | Where-Object { $_.title -eq 'SivMusic Mini Player' }).id
node "$tools\siv-target.mjs" $mini "" "JSON.stringify({w:innerWidth,h:innerHeight,title:document.title})"
```

Expected: the mini target reports `w` 320 or 560 and `h` 88 or 180, depending on the last saved mini size. Record the target id and dimensions. The main window is hidden but remains resident, which is the normal mini-player memory shape.

Measure the baseline mini state while idle:

```powershell
& "$tools\siv-mem2.ps1" -Label "baseline mini idle"
& "$tools\siv-cpu.ps1" -Seconds 10 -Label "baseline mini idle"
```

Then start a track through the normal UI and confirm playback is advancing before measuring the playing state. Use a track already in the user's library or queue; do not add, download, or alter library data just to produce a row. If no track can be started, record the playing row as unavailable and why.

```powershell
& "$tools\siv-mem2.ps1" -Label "baseline mini playing"
& "$tools\siv-cpu.ps1" -Seconds 10 -Label "baseline mini playing"
```

Observe compact/full resize and drag before the change: use the mini's Expand and Shrink buttons, drag by the title area, and record whether either action stutters. This is the feel baseline, not a numeric gate.

Stop the app and confirm no test process remains:

```powershell
Get-Process sivmusic-app -ErrorAction SilentlyContinue | Stop-Process -Force
Start-Sleep -Seconds 2
Get-CimInstance Win32_Process -Filter "Name='msedgewebview2.exe'" |
  Where-Object { $_.CommandLine -match 'com\.sivmusic\.desktop' } |
  Select-Object ProcessId
Remove-Item Env:WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS -ErrorAction SilentlyContinue
```

### Step 3: Add `ui/src/lib/mini.check.ts`

Create the file with exactly this source. It is a source-only check in the style of `layout.check.ts`; `run-checks.mjs` discovers it automatically.

```ts
// @ts-nocheck
// Self-check for the compact mini-player lyric row and liquid-glass window. Run by `pnpm test`:
//
//     node --experimental-strip-types ui/src/lib/mini.check.ts
//
// Source text only: no browser, build or network. Complements `layout.check.ts` (which owns the
// app-wide glass rules) with the mini-specific contracts the compiler cannot see.
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

function ok(cond, what) {
	if (!cond) throw new Error(`FAIL: ${what}`);
}

const here = dirname(fileURLToPath(import.meta.url));
const src = dirname(here);
const root = dirname(src);
const components = join(here, 'components');
const read = (path) => readFileSync(path, 'utf8').replace(/\r\n/g, '\n');
const stripComments = (text) =>
	text
		.replace(/<!--[\s\S]*?-->/g, '')
		.replace(/\/\*[\s\S]*?\*\//g, '')
		.replace(/^[ \t]*\/\/.*$/gm, '');
const esc = (text) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
const norm = (text) => text.replace(/\s+/g, ' ').trim();

function blockAt(text, open) {
	let depth = 0;
	for (let i = open; i < text.length; i++) {
		if (text[i] === '{') depth++;
		else if (text[i] === '}' && --depth === 0) return text.slice(open + 1, i);
	}
	return '';
}

function ruleBody(css, selector) {
	const match = new RegExp(`(?:^|\\n)\\s*${esc(selector)}\\s*\\{`).exec(css);
	return match ? blockAt(css, css.indexOf('{', match.index)) : '';
}

function mediaBody(css, header) {
	const at = css.indexOf(header);
	return at < 0 ? '' : blockAt(css, css.indexOf('{', at));
}

const declares = (body, property, value) => norm(body).includes(`${property}: ${value};`);

// --- MiniPlayer root and compact row ----------------------------------------------------
const playerPath = join(components, 'MiniPlayer.svelte');
ok(existsSync(playerPath), 'MiniPlayer.svelte exists');
const player = stripComments(read(playerPath));
const rootTag = player.match(/<div\b(?=[^>]*\bdata-tauri-drag-region="deep")[^>]*>/)?.[0] ?? '';
ok(rootTag !== '' && /\bmini-glass\b/.test(rootTag), 'MiniPlayer root uses .mini-glass');
ok(!/\blg-sheet(?:-strong)?\b/.test(player), 'MiniPlayer drops the sheet classes');
ok(!/\bbg-card\b/.test(player), 'MiniPlayer has no opaque bg-card');
ok(!/backdrop-blur|backdrop-filter/.test(player), 'MiniPlayer uses no backdrop blur');
ok(!/\btext-foreground\b/.test(rootTag), 'MiniPlayer root does not resolve its own text colour');

const wrapperTag = player.match(/<div\b(?=[^>]*\bdata-mini-tokens\b)[^>]*>/)?.[0] ?? '';
ok(wrapperTag !== '', 'MiniPlayer has a data-mini-tokens wrapper');
ok(
	['relative', 'flex', 'h-full', 'w-full', 'min-w-0', 'text-foreground'].every((c) =>
		wrapperTag.includes(c)
	),
	'mini token wrapper keeps the layout and default foreground'
);
const rootAt = player.indexOf(rootTag);
const wrapperAt = player.indexOf(wrapperTag);
const compactAt = player.indexOf('{#if compact}');
ok(wrapperAt > rootAt && wrapperAt < compactAt, 'mini token wrapper encloses both layouts');
ok((player.match(/data-mini-tokens/g) ?? []).length === 1, 'mini token scope is declared once');

const toggleAt = player.indexOf('onclick={toggleLyrics}');
ok(toggleAt > -1, 'compact lyric toggle calls toggleLyrics');
const toggleOpen = player.lastIndexOf('<button', toggleAt);
const toggleClose = player.indexOf('</button>', toggleAt);
const toggle = toggleOpen > -1 && toggleClose > toggleAt ? player.slice(toggleOpen, toggleClose) : '';
for (const part of [
	'absolute',
	'right-8',
	'top-1.5',
	'z-10',
	'size-6',
	'rounded-md',
	'text-primary',
	'text-muted-foreground',
	'hover:bg-muted',
	'hover:text-foreground'
]) {
	ok(toggle.includes(part), `compact lyric toggle has ${part}`);
}
ok(toggle.includes("title={t('player.lyrics')}"), 'compact lyric toggle has a title');
ok(toggle.includes("aria-label={t('player.lyrics')}"), 'compact lyric toggle has an aria-label');
ok(toggle.includes('aria-pressed={lyricsOn}'), 'compact lyric toggle exposes aria-pressed');
ok(toggle.includes('icon={Mic01Icon}'), 'compact lyric toggle uses Mic01Icon');

const fullAt = player.indexOf('w-[56%] object-cover');
ok(fullAt > toggleAt, 'compact lyric toggle sits in the compact layout');

const expandAt = player.indexOf('onclick={() => setCompact(false)}');
ok(expandAt > toggleAt, 'compact expand button follows the lyric toggle');
const expandOpen = player.lastIndexOf('<button', expandAt);
const expandClose = player.indexOf('</button>', expandAt);
const expand = expandOpen > -1 && expandClose > expandAt ? player.slice(expandOpen, expandClose) : '';
for (const part of [
	'right-1.5',
	'top-1.5',
	'size-6',
	'z-10',
	'rounded-md',
	'text-muted-foreground',
	'hover:bg-muted',
	'hover:text-foreground'
]) {
	ok(expand.includes(part), `compact expand button keeps ${part}`);
}
ok(expand.includes('icon={ArrowExpand01Icon}'), 'compact expand button keeps its icon');

const compactSlice = player.slice(compactAt, fullAt);
ok(compactSlice.includes('mr-14'), 'compact title clears both top-right buttons');
ok(!compactSlice.includes('mr-6'), 'compact title drops the old single-button margin');
const rowPattern =
	/\{#if lyricsOn\}\s*<MiniLyricLine\s+artist=\{now\?\.artists \?\? ''\}\s*\/>\s*\{:else\}\s*<Marquee\s+text=\{now\?\.artists \?\? ''\}\s+class="text-xs leading-snug text-muted-foreground"\s*\/>\s*\{\/if\}/;
ok(rowPattern.test(compactSlice), 'compact second row switches between lyric and artist');

ok(player.includes("import MiniLyricLine from './MiniLyricLine.svelte';"), 'MiniPlayer imports MiniLyricLine');
ok(player.includes("import { setWebPref } from '$lib/webprefs';"), 'MiniPlayer imports setWebPref');
ok(player.includes('let lyricsOn = $state(true);'), 'mini lyric preference defaults on');
ok(
	/let lyricsOn = \$state\(true\);[\s\S]*?try\s*\{\s*lyricsOn = localStorage\.getItem\('mini_lyrics'\) !== '0';\s*\}\s*catch\s*\{/.test(
		player
	),
	'mini lyric preference reads localStorage defensively'
);
const fnAt = player.indexOf('function toggleLyrics()');
const fnBody = fnAt < 0 ? '' : blockAt(player, player.indexOf('{', fnAt));
ok(fnBody.includes('lyricsOn = !lyricsOn;'), 'lyric toggle flips local state immediately');
ok(
	/try\s*\{\s*setWebPref\('mini_lyrics', lyricsOn \? '1' : '0'\);\s*\}\s*catch\s*\{/.test(fnBody),
	'lyric toggle persists mini_lyrics through setWebPref'
);

ok(player.includes("let tab = $state<'queue' | 'lyrics'>('queue');"), 'full widget tab state is unchanged');
ok(
	player.includes("onclick={() => (tab = tab === 'lyrics' ? 'queue' : 'lyrics')}"),
	'full widget lyrics tab still toggles'
);
ok(
	player.includes("aria-label={tab === 'lyrics' ? t('player.queue') : t('player.lyrics')}"),
	'full widget tab keeps its label'
);
ok(player.includes("aria-pressed={tab === 'lyrics'}"), 'full widget tab keeps aria-pressed');
ok(player.includes('<LyricsView compact />'), 'full widget still mounts the compact lyrics view');
ok(
	(player.match(/icon=\{Mic01Icon\}/g) ?? []).length === 2,
	'both compact and full mic controls remain'
);
ok(
	player.includes('class="pointer-events-none absolute inset-y-0 left-0 w-[56%]"'),
	'full art shade remains'
);
ok(
	player.includes('class="font-heading text-[0.95rem] font-semibold leading-tight text-white"'),
	'full title stays white on art'
);
ok(
	player.includes('class="text-xs leading-snug text-white/75"'),
	'full artist stays white on art'
);
ok(compactSlice.includes('w-[88px] object-cover'), 'compact cover fade remains');

// --- MiniLyricLine ----------------------------------------------------------------------
const lyricPath = join(components, 'MiniLyricLine.svelte');
ok(existsSync(lyricPath), 'MiniLyricLine.svelte exists');
const lyric = stripComments(read(lyricPath));
ok(lyric.includes("import { MediaQuery } from 'svelte/reactivity';"), 'MiniLyricLine uses MediaQuery');
ok(lyric.includes("import * as api from '$lib/api';"), 'MiniLyricLine imports the lyrics update API');
ok(
	lyric.includes("import { lyricsFor, nowLyrics, setNowLyrics } from '$lib/nowlyrics.svelte';"),
	'MiniLyricLine shares the now-lyrics cache'
);
ok(lyric.includes("import Marquee from './Marquee.svelte';"), 'MiniLyricLine reuses Marquee');
ok(
	lyric.includes('lyricsFor(now).then((l) => setNowLyrics(now.videoId, l), () => {});'),
	'MiniLyricLine fetches only a missing song'
);
ok(lyric.includes('api.onLyricsUpdated((id) => {'), 'MiniLyricLine listens for lyrics updates');
ok(
	lyric.includes('return () => void sub.then((u) => u());'),
	'MiniLyricLine cleans up the update listener'
);
ok(
	lyric.includes('nowLyrics.id === playback.now?.videoId'),
	'MiniLyricLine guards against a previous song’s lyrics'
);
ok(
	lyric.includes('lyrics?.synced && !lyrics.instrumental ? lyrics.lines : null'),
	'MiniLyricLine uses only usable synced lines'
);
ok(
	lyric.includes('playback.position * 1000 - (lyrics?.offset_ms ?? 0)'),
	'MiniLyricLine derives time from playback ticks and offset'
);
ok(lyric.includes('l.time_ms === undefined'), 'MiniLyricLine skips untimed cues');
ok(lyric.includes('l.time_ms > ms'), 'MiniLyricLine stops at the first future cue');
ok(lyric.includes('lines?.[at]?.text.trim()'), 'MiniLyricLine trims the active line');
ok(lyric.includes('/^[♪\\s]+$/u'), 'MiniLyricLine treats note-only lines as missing');
ok(lyric.includes('const text = $derived(isLyric ? raw : artist);'), 'MiniLyricLine falls back to the artist');
ok(!lyric.includes('requestAnimationFrame'), 'MiniLyricLine has no rAF loop');
ok(
	!lyric.includes('setInterval') && !lyric.includes('setTimeout'),
	'MiniLyricLine has no timer clock'
);
ok(!lyric.includes('performance.now'), 'MiniLyricLine has no local wall clock');
ok(
	!lyric.includes('.words') && !lyric.includes('.translation') && !lyric.includes('.romanized'),
	'MiniLyricLine ignores word, translation, and romanization data'
);
ok(!lyric.includes('.speed'), 'MiniLyricLine does not scale by playback speed');
ok(
	lyric.includes('let outgoing = $state<{ text: string; id: number } | null>(null);'),
	'MiniLyricLine keeps the outgoing line state'
);
ok(
	lyric.includes('previousLyric && lyric && previousText !== nextText'),
	'MiniLyricLine crossfades only lyric-to-lyric changes'
);
ok(
	lyric.includes("e.animationName === 'mini-lyric-out' && outgoing?.id === layer.id"),
	'MiniLyricLine clears only its own outgoing layer'
);
ok(lyric.includes('aria-hidden="true"'), 'outgoing lyric layer is hidden from assistive tech');
ok(
	lyric.includes('{#each outgoing ? [outgoing] : [] as layer (layer.id)}'),
	'outgoing and incoming lines share one keyed layer'
);
ok(
	lyric.includes('class="mini-lyric-out pointer-events-none [grid-area:1/1] min-w-0 text-foreground"'),
	'outgoing layer is a composited grid cell'
);
ok(
	lyric.includes('class="mini-lyric-in [grid-area:1/1] min-w-0 text-foreground"'),
	'incoming lyric is a composited grid cell'
);
ok(
	lyric.includes('class="[grid-area:1/1] min-w-0"'),
	'artist fallback shares the same grid cell'
);
ok((lyric.match(/dir="auto"/g) ?? []).length === 3, 'all three text states opt into bidi detection');
ok(
	(lyric.match(/\[grid-area:1\/1\]/g) ?? []).length === 3,
	'all three text states share the row cell'
);
ok(
	lyric.includes('<Marquee text={layer.text} class="text-foreground" />'),
	'outgoing lyric uses Marquee'
);
ok(
	lyric.includes('<Marquee text={text} class="text-foreground" />'),
	'incoming lyric uses Marquee'
);
ok(
	lyric.includes('<Marquee text={artist} class="text-muted-foreground" />'),
	'artist fallback uses the muted Marquee'
);

// --- Preference list --------------------------------------------------------------------
const prefs = read(join(here, 'webprefs.ts'));
ok(
	/'mini_lyrics',\s*\/\/\s*components\/MiniPlayer\.svelte/.test(prefs),
	"'mini_lyrics' is listed with its writer comment"
);

// --- Mini glass CSS ---------------------------------------------------------------------
const cssRaw = read(join(src, 'routes', 'layout.css'));
const marker = '/* --- Mini player glass material ------------------------------------------- */';
const markerAt = cssRaw.indexOf(marker);
ok(markerAt > -1, 'layout.css has the mini glass section');
const guardAt = cssRaw.lastIndexOf('@media (prefers-reduced-motion: reduce)');
ok(guardAt > markerAt, 'mini glass section precedes the global reduced-motion guard');
const miniCss = cssRaw.slice(markerAt, guardAt).replace(/\/\*[\s\S]*?\*\//g, '');
const light = ruleBody(miniCss, ':root, .theme-aurora-day, .dark.theme-aurora-day');
const dark = ruleBody(miniCss, '.dark, .theme-aurora, .theme-amoled');
ok(light !== '' && dark !== '', 'mini material declares light and dark token sets');
const lightAt = miniCss.indexOf(':root, .theme-aurora-day, .dark.theme-aurora-day');
const darkAt = miniCss.indexOf('.dark, .theme-aurora, .theme-amoled');
ok(darkAt > lightAt, 'dark mini tokens follow light tokens');
for (const [property, value] of [
	['--mini-tint', 'rgb(250 250 252 / 74%)'],
	['--mini-sheen', 'rgb(255 255 255 / 5%)'],
	['--mini-fg', '#141418'],
	['--mini-muted-fg', '#3f3f46'],
	['--mini-accent', '#4338ca'],
	['--mini-accent-fg', '#ffffff'],
	['--mini-muted', 'rgb(0 0 0 / 8%)'],
	['--mini-border', 'rgb(20 20 24 / 14%)'],
	['--mini-rim-1', 'rgb(255 255 255 / 85%)'],
	['--mini-rim-2', 'rgb(20 20 24 / 12%)'],
	['--mini-rim-3', 'rgb(67 56 202 / 30%)']
]) {
	ok(declares(light, property, value), `light ${property} is fixed`);
}
for (const [property, value] of [
	['--mini-tint', 'rgb(22 22 26 / 74%)'],
	['--mini-sheen', 'rgb(255 255 255 / 5%)'],
	['--mini-fg', '#f7f7fb'],
	['--mini-muted-fg', '#dcdce2'],
	['--mini-accent', '#c4ceff'],
	['--mini-accent-fg', '#101018'],
	['--mini-muted', 'rgb(255 255 255 / 12%)'],
	['--mini-border', 'rgb(255 255 255 / 16%)'],
	['--mini-rim-1', 'rgb(255 255 255 / 34%)'],
	['--mini-rim-2', 'rgb(255 255 255 / 10%)'],
	['--mini-rim-3', 'rgb(196 206 255 / 28%)']
]) {
	ok(declares(dark, property, value), `dark ${property} is fixed`);
}

const base = ruleBody(miniCss, '.mini-glass');
ok(base !== '', 'layout.css defines .mini-glass');
ok(declares(base, 'isolation', 'isolate'), '.mini-glass isolates its stacking context');
ok(declares(base, 'background-color', 'var(--mini-tint)'), '.mini-glass uses the mini tint');
ok(
	declares(
		base,
		'background-image',
		'linear-gradient(180deg, var(--mini-sheen) 0%, transparent 48%)'
	),
	'.mini-glass has a soft top sheen'
);
ok(declares(base, 'border-color', 'var(--mini-border)'), '.mini-glass uses the mini border');
ok(!base.includes('backdrop-filter'), '.mini-glass has no backdrop-filter');
ok(!base.includes('box-shadow'), '.mini-glass has no base shadow');
ok(!base.includes('url('), '.mini-glass has no SVG refraction');

const rim = ruleBody(miniCss, '.mini-glass::after');
ok(rim !== '', 'layout.css defines the mini specular rim');
for (const part of [
	"content: '';",
	'position: absolute;',
	'inset: 0;',
	'z-index: 2;',
	'border-radius: inherit;',
	'padding: 1px;',
	'pointer-events: none;'
]) {
	ok(norm(rim).includes(part), `mini rim keeps ${part}`);
}
ok(
	norm(rim).includes(
		'background: linear-gradient(135deg, var(--mini-rim-1) 0%, var(--mini-rim-2) 45%, var(--mini-rim-3) 100%);'
	),
	'mini rim uses the fixed rim gradient'
);
ok(norm(rim).includes('-webkit-mask-composite: xor;'), 'mini rim masks with xor');
ok(
	norm(rim).includes(
		'mask: linear-gradient(black 0 0) content-box exclude, linear-gradient(black 0 0);'
	),
	'mini rim masks the border band'
);

const scope = ruleBody(miniCss, '[data-mini-tokens]');
ok(scope !== '', 'layout.css scopes mini semantic tokens');
for (const [property, value] of [
	['--foreground', 'var(--mini-fg)'],
	['--muted-foreground', 'var(--mini-muted-fg)'],
	['--primary', 'var(--mini-accent)'],
	['--primary-foreground', 'var(--mini-accent-fg)'],
	['--muted', 'var(--mini-muted)'],
	['--ring', 'var(--mini-accent)']
]) {
	ok(declares(scope, property, value), `mini scope maps ${property}`);
}

const kfIn = ruleBody(miniCss, '@keyframes mini-lyric-in');
const kfOut = ruleBody(miniCss, '@keyframes mini-lyric-out');
ok(kfIn !== '' && kfOut !== '', 'layout.css defines the lyric crossfade keyframes');
ok(norm(kfIn).includes('opacity: 0; transform: translate3d(0, 2px, 0);'), 'incoming lyric fades and settles');
ok(norm(kfIn).includes('opacity: 1; transform: translate3d(0, 0, 0);'), 'incoming lyric ends at rest');
ok(norm(kfOut).includes('opacity: 1; transform: translate3d(0, 0, 0);'), 'outgoing lyric starts at rest');
ok(norm(kfOut).includes('opacity: 0; transform: translate3d(0, -2px, 0);'), 'outgoing lyric fades and lifts');
ok(declares(ruleBody(miniCss, '.mini-lyric-out'), 'pointer-events', 'none'), 'outgoing lyric ignores pointers');
const noPref = mediaBody(miniCss, '@media (prefers-reduced-motion: no-preference)');
ok(noPref !== '', 'lyric motion is gated behind no-preference');
ok(
	norm(ruleBody(noPref, '.mini-lyric-in')).includes(
		'animation: mini-lyric-in var(--motion-standard) var(--ease-out) both;'
	),
	'incoming lyric uses the shared motion tokens'
);
ok(
	norm(ruleBody(noPref, '.mini-lyric-out')).includes(
		'animation: mini-lyric-out var(--motion-standard) var(--ease-out) both;'
	),
	'outgoing lyric uses the shared motion tokens'
);

for (const [name, header] of [
	['reduced transparency', '@media (prefers-reduced-transparency: reduce)'],
	['high contrast', '@media (prefers-contrast: more)']
]) {
	const block = mediaBody(miniCss, header);
	const glass = ruleBody(block, '.mini-glass');
	ok(glass !== '', `mini glass has a ${name} fallback`);
	ok(declares(glass, 'background-color', 'var(--card)'), `${name} uses the opaque card`);
	ok(declares(glass, 'background-image', 'none'), `${name} drops the sheen`);
	ok(declares(glass, 'border-color', 'var(--border)'), `${name} uses the neutral border`);
	ok(
		norm(ruleBody(block, '.mini-glass::after')).includes('display: none;'),
		`${name} hides the rim`
	);
	const fallbackScope = ruleBody(block, '[data-mini-tokens]');
	for (const property of [
		'--foreground',
		'--muted-foreground',
		'--primary',
		'--primary-foreground',
		'--muted',
		'--ring'
	]) {
		ok(declares(fallbackScope, property, 'inherit'), `${name} restores ${property}`);
	}
}
const transparency = mediaBody(miniCss, '@media (prefers-reduced-transparency: reduce)');
const contrast = mediaBody(miniCss, '@media (prefers-contrast: more)');
ok(
	declares(ruleBody(transparency, '.mini-glass'), 'box-shadow', 'none'),
	'reduced transparency removes the base shadow'
);
ok(
	declares(
		ruleBody(contrast, '.mini-glass'),
		'box-shadow',
		'inset 0 0 0 1px var(--foreground)'
	),
	'high contrast adds the inset ring'
);
ok(
	miniCss.indexOf('@media (prefers-contrast: more)') >
		miniCss.indexOf('@media (prefers-reduced-transparency: reduce)'),
	'high contrast wins when both media features match'
);
ok(!miniCss.includes('backdrop-filter'), 'mini CSS never uses backdrop-filter');
ok(!miniCss.includes('url('), 'mini CSS has no SVG refraction');

// --- Windows acrylic and rounded clipping ------------------------------------------------
const miniRs = stripComments(read(join(root, 'src-tauri', 'src', 'mini.rs')));
ok(
	miniRs.includes('use tauri::window::{Effect, EffectsBuilder};'),
	'mini.rs imports the Tauri window effects'
);
ok(miniRs.includes('use windows::Win32::Foundation::HWND;'), 'mini.rs imports HWND');
for (const item of ['CreateRoundRectRgn', 'DeleteObject', 'HGDIOBJ', 'SetWindowRgn']) {
	ok(miniRs.includes(item), `mini.rs imports ${item}`);
}
ok(miniRs.includes('const RADIUS: f64 = 16.0;'), 'mini.rs fixes the card radius at 16 CSS px');
ok(
	miniRs.includes(
		'fn region_geometry(size: PhysicalSize<u32>, scale: f64) -> Option<(i32, i32, i32)>'
	),
	'mini.rs has a pure region geometry helper'
);
ok(
	miniRs.includes('size.width.checked_add(1)?') &&
		miniRs.includes('i32::try_from(size.width.checked_add(1)?).ok()?'),
	'region width is bounds-checked'
);
ok(miniRs.includes('let radius = (RADIUS * scale).round();'), 'region radius follows the DPI scale');
ok(miniRs.includes('(2.0 * radius) as i32'), 'region uses the diameter GDI expects');
ok(
	miniRs.includes('EffectsBuilder::new().effect(Effect::Acrylic).build()'),
	'mini.rs requests native acrylic'
);
ok(miniRs.includes('let _ = win.set_effects('), 'acrylic failures are ignored');
const clipCall = miniRs.indexOf('clip_webview(&win);');
const showCall = miniRs.indexOf('let _ = win.show();');
ok(clipCall > -1 && showCall > clipCall, 'mini window is clipped before it is shown');
ok(
	miniRs.includes('CreateRoundRectRgn(0, 0, right, bottom, diameter, diameter)'),
	'mini.rs creates the rounded region'
);
ok(miniRs.includes('SetWindowRgn(hwnd, Some(region), true)'), 'mini.rs applies the rounded region');
ok(miniRs.includes('DeleteObject(HGDIOBJ(region.0))'), 'mini.rs deletes a refused region');
const ownedAt = miniRs.indexOf('let owned = unsafe { SetWindowRgn(');
const deleteAt = miniRs.indexOf('DeleteObject(HGDIOBJ(region.0))');
const guardAt = miniRs.lastIndexOf('if owned == 0', deleteAt);
ok(
	ownedAt > -1 && guardAt > ownedAt && deleteAt > guardAt,
	'mini.rs deletes the region only when SetWindowRgn refuses it'
);
ok(miniRs.includes('fn clip_webview(win: &WebviewWindow)'), 'mini.rs has a WebviewWindow clip helper');
ok(
	miniRs.includes('pub(crate) fn refit(win: &tauri::Window)'),
	'mini.rs has a window-event refit helper'
);
const compactFn = miniRs.indexOf('fn set_compact');
ok(
	compactFn > -1 && miniRs.indexOf('clip_webview(&win);', compactFn) > compactFn,
	'set_compact reclips after resizing'
);
ok(
	miniRs.includes('use super::{anchored, contains, fit_into, middle, parse_pos, region_geometry};'),
	'mini tests import the geometry helper'
);
for (const expected of [
	'Some((321, 89, 32))',
	'Some((561, 181, 32))',
	'Some((401, 111, 40))',
	'Some((481, 133, 48))',
	'Some((353, 98, 36))'
]) {
	ok(miniRs.includes(expected), `mini geometry test covers ${expected}`);
}
ok(
	miniRs.includes('assert_eq!(region_geometry(PhysicalSize::new(0, 88), 1.0), None)'),
	'geometry rejects zero width'
);
ok(
	miniRs.includes('assert_eq!(region_geometry(PhysicalSize::new(320, 88), 0.0), None)'),
	'geometry rejects zero scale'
);
ok(
	miniRs.includes('assert_eq!(region_geometry(PhysicalSize::new(320, 88), f64::NAN), None)'),
	'geometry rejects NaN scale'
);
ok(miniRs.includes('.shadow(false)'), 'mini window keeps its shadow off');
ok(!miniRs.includes('shadow(true)'), 'mini window never enables the OS shadow');
ok(
	!miniRs.includes('DwmSetWindowAttribute') &&
		!miniRs.includes('DwmExtendFrameIntoClientArea'),
	'mini.rs avoids DWM corner and shadow alternatives'
);
ok(
	miniRs.includes('#[cfg(target_os = "windows")]\nuse tauri::window'),
	'acrylic imports are Windows-only'
);
ok(
	miniRs.includes('#[cfg(any(target_os = "windows", test))]\nconst RADIUS'),
	'radius is available to Windows and tests'
);
const creationStart = miniRs.indexOf('let win = crate::http::proxied(win)');
const creation = creationStart > -1 ? miniRs.slice(creationStart, showCall) : '';
ok(
	creation.includes('#[cfg(target_os = "windows")]'),
	'acrylic and clipping block is Windows-only'
);

// --- lib.rs hook -------------------------------------------------------------------------
const libRs = stripComments(read(join(root, 'src-tauri', 'src', 'lib.rs')));
const refitAt = libRs.indexOf('mini::refit(window);');
ok(refitAt > -1, 'lib.rs reclips the mini window on resize/scale');
const refitStart = libRs.lastIndexOf('#[cfg(target_os = "windows")]', refitAt);
const refit = refitStart > -1 ? libRs.slice(refitStart, refitAt + 40) : '';
ok(refit.includes('window.label() == mini::LABEL'), 'mini refit hook is label-gated');
ok(
	/WindowEvent::Resized\(_\)/.test(refit) && /WindowEvent::ScaleFactorChanged/.test(refit),
	'mini refit hook handles resize and scale changes'
);
ok(
	libRs.indexOf('if let tauri::WindowEvent::CloseRequested', refitAt) > refitAt,
	'refit hook stays outside the close handler'
);

console.log('ok');
```

### Step 4: Update `ui/src/lib/layout.check.ts`

Replace the old MiniPlayer assertion at lines 365–366 with this exact block:

```ts
const miniPlayer = stripHtmlComments(read(join(components, 'MiniPlayer.svelte')));
const miniRoot =
	miniPlayer.match(/<div\b(?=[^>]*\bdata-tauri-drag-region="deep")[^>]*>/)?.[0] ?? '';
ok(
	miniRoot.includes('mini-glass') && !miniPlayer.includes('lg-sheet'),
	'MiniPlayer root uses .mini-glass instead of the sheet'
);
ok(
	!miniPlayer.includes('bg-card') && !miniPlayer.includes('backdrop-blur'),
	'MiniPlayer has no opaque card or blur'
);
```

The comment stripping and root-tag extraction keep the assertion tied to the actual window root, not a class name mentioned in a comment.

### Step 5: Add the preference key

In `ui/src/lib/webprefs.ts`, insert after the `'lyrics_translated'` line:

```ts
	'mini_lyrics', // components/MiniPlayer.svelte
```

### Step 6: Run the red checks

From `ui/`:

```powershell
pnpm test
```

Expected: the suite exits non-zero with `41/44 self-checks passed` and exactly these failures:

```text
FAIL layout.check.ts
FAIL mini.check.ts
FAIL webprefs.check.mjs
```

`mini.check.ts` must stop at `FAIL: MiniPlayer root uses .mini-glass`; `layout.check.ts` at `FAIL: MiniPlayer root uses .mini-glass instead of the sheet`; `webprefs.check.mjs` at `FAIL: nothing writes mini_lyrics, so a backup would never carry it`. If `mini.check.ts` fails earlier, fix the check itself before continuing.

Run `pnpm check` and `pnpm build` once more. Expected: both still pass; the new check and preference key do not affect compilation or the production bundle.

- [ ] **Checkpoint:** baseline gates, bundle, release metrics, and resize/drag feel are recorded; `mini.check.ts` exists and fails first at the old root; `layout.check.ts` and `webprefs.check.mjs` fail for the expected reasons; no application file has changed yet.

## Task 2: Build `MiniLyricLine.svelte`

**Goal:** One whole synced lyric line for the compact widget, sharing the existing now-lyrics cache and update channel, with whole-line crossfade and artist fallback.

### Step 1: Create `ui/src/lib/components/MiniLyricLine.svelte`

Create the file with exactly this source:

```svelte
<script lang="ts">
	import { MediaQuery } from 'svelte/reactivity';
	import * as api from '$lib/api';
	import { playback } from '$lib/player.svelte';
	import { lyricsFor, nowLyrics, setNowLyrics } from '$lib/nowlyrics.svelte';
	import Marquee from './Marquee.svelte';

	// One whole synced line in the compact mini player, replacing the artist row. Plain line
	// lyrics only: no word sweep, no local clock. Position arrives in playback ticks (the same
	// clock CoverLyric and LyricsView follow), so the line changes with no per-frame loop here.
	// Anything unusable (loading, unsynced, instrumental, an empty or note-only cue) falls back
	// to the artist.
	let { artist }: { artist: string } = $props();

	// Asked only when nothing in this window has the song's lyrics yet; `lyricsFor` shares the
	// request with the lyrics tab and the full mini widget.
	$effect(() => {
		const now = playback.now;
		if (!now || nowLyrics.id === now.videoId) return;
		lyricsFor(now).then((l) => setNowLyrics(now.videoId, l), () => {});
	});
	// The cache refreshed the song's lyrics behind the ones on screen (`refresh_stale`).
	$effect(() => {
		const sub = api.onLyricsUpdated((id) => {
			const now = playback.now;
			if (now?.videoId === id) lyricsFor(now).then((l) => setNowLyrics(id, l), () => {});
		});
		return () => void sub.then((u) => u());
	});

	const lyrics = $derived(nowLyrics.id === playback.now?.videoId ? nowLyrics.lyrics : null);
	const lines = $derived(lyrics?.synced && !lyrics.instrumental ? lyrics.lines : null);
	const ms = $derived(playback.position * 1000 - (lyrics?.offset_ms ?? 0));

	// Last line whose cue has passed (lines arrive sorted), held until the next one starts.
	const at = $derived.by(() => {
		let i = -1;
		for (const [j, l] of (lines ?? []).entries()) {
			if (l.time_ms === undefined) continue;
			if (l.time_ms > ms) break;
			i = j;
		}
		return i;
	});
	const raw = $derived(lines?.[at]?.text.trim() ?? '');
	// A note-only cue is the instrumental marker, not a lyric worth replacing the artist with.
	const isLyric = $derived(raw !== '' && !/^[♪\s]+$/u.test(raw));
	const text = $derived(isLyric ? raw : artist);

	const still = new MediaQuery('(prefers-reduced-motion: reduce)');
	let outgoing = $state<{ text: string; id: number } | null>(null);
	// Plain locals, read and written only by the effect below: the first run records the current
	// line without animating, and a repeated identical line keeps whatever is on screen.
	let previousText = '';
	let previousLyric = false;
	let started = false;
	let nextLayerId = 0;

	// Crossfade only lyric-to-lyric changes: the old line leaves upward while the new one settles
	// in. Artist fallbacks swap instantly, and reduced motion keeps every swap instant.
	$effect(() => {
		const nextText = text;
		const lyric = isLyric;
		const reduced = still.current;
		if (!started) {
			started = true;
			previousText = nextText;
			previousLyric = lyric;
			return;
		}
		if (nextText === previousText && lyric === previousLyric) {
			if (reduced) outgoing = null;
			return;
		}
		outgoing =
			!reduced && previousLyric && lyric && previousText !== nextText
				? { text: previousText, id: ++nextLayerId }
				: null;
		previousText = nextText;
		previousLyric = lyric;
	});
</script>

<div class="grid min-w-0 text-xs leading-snug">
	{#each outgoing ? [outgoing] : [] as layer (layer.id)}
		<div
			class="mini-lyric-out pointer-events-none [grid-area:1/1] min-w-0 text-foreground"
			dir="auto"
			aria-hidden="true"
			onanimationend={(e) => {
				if (e.animationName === 'mini-lyric-out' && outgoing?.id === layer.id) outgoing = null;
			}}
		>
			<Marquee text={layer.text} class="text-foreground" />
		</div>
	{/each}
	{#if isLyric}
		{#key text}
			<div class="mini-lyric-in [grid-area:1/1] min-w-0 text-foreground" dir="auto">
				<Marquee text={text} class="text-foreground" />
			</div>
		{/key}
	{:else}
		<div class="[grid-area:1/1] min-w-0" dir="auto">
			<Marquee text={artist} class="text-muted-foreground" />
		</div>
	{/if}
</div>
```

The component chooses behavior from values already on screen, not from `requestAnimationFrame` or timers: `ms` re-derives only when a playback position tick or offset arrives, and `at` changes only when a cue boundary passes. The outgoing layer is `aria-hidden`, ignores pointers, and clears on its own `mini-lyric-out` animation end (filtered by `animationName` because `Marquee`'s looping `marquee` animation ends bubble through the same element). Under reduced motion the keyframes are never applied and `outgoing` is never set.

### Step 2: Verify the component compiles warning-free

From `ui/`:

```powershell
pnpm check
pnpm test
```

Expected: `svelte-check found 0 errors and 0 warnings`; `pnpm test` still ends `41/44 self-checks passed` with the same three failures as Task 1. `mini.check.ts` still stops at its first assertion (`MiniPlayer root uses .mini-glass`) because `MiniPlayer.svelte` has not changed yet; its `MiniLyricLine` assertions run once Task 3 lands the root. If `pnpm check` reports any rune warning (`state_referenced_locally`, non-reactive updates, etc.), fix the component before continuing — the plain-local state shape above is deliberate.

- [ ] **Checkpoint:** `MiniLyricLine.svelte` exists, compiles with zero errors and warnings, and uses the shared lyrics cache, offset, note-only fallback, three grid-cell states, and reduced-motion-aware lyric-to-lyric crossfade. No other application file has changed.

## Task 3: Wire the compact lyric row, toggle, and glass root into `MiniPlayer.svelte`

**Goal:** Make the compact widget show the lyric line when enabled, persist the toggle, and move the window visuals onto `.mini-glass` with the inner token wrapper, leaving the full widget's behavior intact.

### Step 1: Add imports

In `ui/src/lib/components/MiniPlayer.svelte`, replace:

```svelte
	import ShuffleMark from './ShuffleMark.svelte';
```

with:

```svelte
	import ShuffleMark from './ShuffleMark.svelte';
	import MiniLyricLine from './MiniLyricLine.svelte';
	import { setWebPref } from '$lib/webprefs';
```

### Step 2: Add the persisted toggle state

Replace:

```svelte
	let tab = $state<'queue' | 'lyrics'>('queue');
```

with:

```svelte
	let tab = $state<'queue' | 'lyrics'>('queue');

	// The compact widget's synced lyric row, remembered across launches ('1' on, '0' off). Storage
	// can throw in a hardened webview; the default stays on and the toggle still works in-session.
	let lyricsOn = $state(true);
	try {
		lyricsOn = localStorage.getItem('mini_lyrics') !== '0';
	} catch {
		// Keep the default.
	}
```

### Step 3: Add `toggleLyrics`

Replace:

```svelte
	// A failed resize leaves the window, and so the layout, as it was: nothing to roll back.
	const setCompact = (on: boolean) => api.setMiniCompact(on).catch(() => {});
```

with:

```svelte
	// A failed resize leaves the window, and so the layout, as it was: nothing to roll back.
	const setCompact = (on: boolean) => api.setMiniCompact(on).catch(() => {});
	// Compact lyric-row toggle: state flips immediately; the remembered value goes through
	// `setWebPref` so preference backup and restore carry it.
	function toggleLyrics() {
		lyricsOn = !lyricsOn;
		try {
			setWebPref('mini_lyrics', lyricsOn ? '1' : '0');
		} catch {
			// A failed write costs only the remembered choice.
		}
	}
```

### Step 4: Replace the root sheet with `.mini-glass` and add the token wrapper

Replace:

```svelte
<div
	data-tauri-drag-region="deep"
	class="group relative flex h-screen w-screen select-none overflow-hidden rounded-2xl border lg-sheet lg-sheet-strong text-foreground"
>
	{#if compact}
```

with:

```svelte
<div
	data-tauri-drag-region="deep"
	class="group relative flex h-screen w-screen select-none overflow-hidden rounded-2xl border mini-glass"
>
	<!-- Mini token scope: the material's fixed palette replaces the theme's semantic colours
	     inside the widget, so children resolve mini contrast tokens without touching shared UI. -->
	<div data-mini-tokens class="relative flex h-full w-full min-w-0 text-foreground">
	{#if compact}
```

The inner wrapper deliberately opens without reindenting the existing layouts. At the end of the file, replace:

```svelte
	{/if}
</div>
```

with:

```svelte
	{/if}
	</div>
</div>
```

Only one `</div>` at column zero closes the window root; the extra `</div>` closes the token wrapper. The root keeps `group`, `relative`, `flex`, `h-screen`, `w-screen`, `select-none`, `overflow-hidden`, `rounded-2xl`, and `border`, and drops `lg-sheet`, `lg-sheet-strong`, and `text-foreground`.

### Step 5: Add the compact lyric toggle before expand

Replace:

```svelte
		<button
			class="absolute right-1.5 top-1.5 z-10 flex size-6 cursor-pointer items-center justify-center rounded-md text-muted-foreground transition-colors hover:bg-muted hover:text-foreground"
			onclick={() => setCompact(false)}
			title={t('player.mini_expand')}
			aria-label={t('player.mini_expand')}
		>
			<HugeiconsIcon icon={ArrowExpand01Icon} class="h-3.5 w-3.5" />
		</button>
```

with:

```svelte
		<!-- The compact lyric-row toggle sits beside expand; the full widget's mic button still
		     switches the queue/lyrics column and is a separate control. -->
		<button
			class="absolute right-8 top-1.5 z-10 flex size-6 cursor-pointer items-center justify-center rounded-md transition-colors {lyricsOn
				? 'text-primary'
				: 'text-muted-foreground'} hover:bg-muted hover:text-foreground"
			onclick={toggleLyrics}
			title={t('player.lyrics')}
			aria-label={t('player.lyrics')}
			aria-pressed={lyricsOn}
		>
			<HugeiconsIcon icon={Mic01Icon} class="h-3.5 w-3.5" />
		</button>

		<button
			class="absolute right-1.5 top-1.5 z-10 flex size-6 cursor-pointer items-center justify-center rounded-md text-muted-foreground transition-colors hover:bg-muted hover:text-foreground"
			onclick={() => setCompact(false)}
			title={t('player.mini_expand')}
			aria-label={t('player.mini_expand')}
		>
			<HugeiconsIcon icon={ArrowExpand01Icon} class="h-3.5 w-3.5" />
		</button>
```

The toggle is 24×24 at `right-8 top-1.5` (32–56 px from the right edge); expand stays at `right-1.5 top-1.5` (6–30 px from the right edge), leaving a 2 px gap.

### Step 6: Update the compact title margin and second row

Replace:

```svelte
			<!-- mr-6 keeps the title clear of the expand button. A margin, not padding: Marquee measures
			     its box with clientWidth, which counts padding as room to spare. -->
			<Marquee
				text={now?.title ?? t('player.not_playing')}
				class="mr-6 font-heading text-sm font-semibold leading-tight"
			/>
			<Marquee text={now?.artists ?? ''} class="text-xs leading-snug text-muted-foreground" />
```

with:

```svelte
			<!-- mr-14 keeps the title clear of both top-right buttons. A margin, not padding: Marquee
			     measures its box with clientWidth, which counts padding as room to spare. -->
			<Marquee
				text={now?.title ?? t('player.not_playing')}
				class="mr-14 font-heading text-sm font-semibold leading-tight"
			/>
			{#if lyricsOn}
				<MiniLyricLine artist={now?.artists ?? ''} />
			{:else}
				<Marquee text={now?.artists ?? ''} class="text-xs leading-snug text-muted-foreground" />
			{/if}
```

The lyric row keeps the full column width (no right margin): the buttons sit above it. The full layout's markup (art fade, art shade, back button, white title/artist, `tab` state, queue rows, transport and full mic tab button) is not edited.

### Step 7: Run the checks

From `ui/`:

```powershell
pnpm check
pnpm test
```

Expected: `svelte-check found 0 errors and 0 warnings`; the suite reports `42/44 self-checks passed` with exactly one failure:

```text
FAIL mini.check.ts
```

and its message is `FAIL: layout.css has the mini glass section`. `layout.check.ts` and `webprefs.check.mjs` now pass; every `MiniPlayer.svelte` and `MiniLyricLine.svelte` assertion in `mini.check.ts` has run and passed before it reaches the missing CSS section. If any earlier `mini.check.ts` assertion fails, fix the markup above (not the check's contract) before continuing.

- [ ] **Checkpoint:** compact widget has the mic toggle beside expand with persisted `mini_lyrics`, title clears both buttons, second row switches between `MiniLyricLine` and the muted artist `Marquee`; the root is `.mini-glass` wrapping both layouts in `data-mini-tokens`; full layout behavior is untouched; only the CSS assertion in `mini.check.ts` remains red.

## Task 4: Add the mini glass material to `layout.css`

**Goal:** Give the widget its fixed-palette translucent material, token scope, lyric crossfade, and accessibility fallbacks without any backdrop blur.

### Step 1: Insert the mini material section

In `ui/src/routes/layout.css`, insert the following block immediately after the closing `}` of the `@supports not ((backdrop-filter: blur(1px)) or (-webkit-backdrop-filter: blur(1px)))` block (currently line 2331) and immediately before the `/* Respect users who ask the OS to minimise motion. */` comment (currently line 2333). Do not alter the existing glass rules or the final reduced-motion guard.

```css
/* --- Mini player glass material ------------------------------------------- */

/* Fixed per-mode material tokens: the mini window is its own material, so custom themes cannot
   lower its contrast over a see-through backdrop. Light first; dark second so it wins on :root,
   while `.dark.theme-aurora-day` keeps the light set through its two-class specificity. */
:root, .theme-aurora-day, .dark.theme-aurora-day {
	--mini-tint: rgb(250 250 252 / 74%);
	--mini-sheen: rgb(255 255 255 / 5%);
	--mini-fg: #141418;
	--mini-muted-fg: #3f3f46;
	--mini-accent: #4338ca;
	--mini-accent-fg: #ffffff;
	--mini-muted: rgb(0 0 0 / 8%);
	--mini-border: rgb(20 20 24 / 14%);
	--mini-rim-1: rgb(255 255 255 / 85%);
	--mini-rim-2: rgb(20 20 24 / 12%);
	--mini-rim-3: rgb(67 56 202 / 30%);
}

.dark, .theme-aurora, .theme-amoled {
	--mini-tint: rgb(22 22 26 / 74%);
	--mini-sheen: rgb(255 255 255 / 5%);
	--mini-fg: #f7f7fb;
	--mini-muted-fg: #dcdce2;
	--mini-accent: #c4ceff;
	--mini-accent-fg: #101018;
	--mini-muted: rgb(255 255 255 / 12%);
	--mini-border: rgb(255 255 255 / 16%);
	--mini-rim-1: rgb(255 255 255 / 34%);
	--mini-rim-2: rgb(255 255 255 / 10%);
	--mini-rim-3: rgb(196 206 255 / 28%);
}

/* No backdrop-filter and no refraction: the tint is translucent over the transparent Tauri
   window, and Windows adds native acrylic behind it when available. */
.mini-glass {
	isolation: isolate;
	background-color: var(--mini-tint);
	background-image: linear-gradient(180deg, var(--mini-sheen) 0%, transparent 48%);
	border-color: var(--mini-border);
}

/* Same 1px gradient-mask rim as liquid glass, using the fixed mini rim tokens. */
.mini-glass::after {
	content: '';
	position: absolute;
	inset: 0;
	z-index: 2;
	border-radius: inherit;
	padding: 1px;
	pointer-events: none;
	background: linear-gradient(135deg, var(--mini-rim-1) 0%, var(--mini-rim-2) 45%, var(--mini-rim-3) 100%);
	-webkit-mask: linear-gradient(black 0 0) content-box, linear-gradient(black 0 0);
	-webkit-mask-composite: xor;
	mask: linear-gradient(black 0 0) content-box exclude, linear-gradient(black 0 0);
}

/* Children inside the widget consume semantic tokens; map the six they use onto the mini palette. */
[data-mini-tokens] {
	--foreground: var(--mini-fg);
	--muted-foreground: var(--mini-muted-fg);
	--primary: var(--mini-accent);
	--primary-foreground: var(--mini-accent-fg);
	--muted: var(--mini-muted);
	--ring: var(--mini-accent);
}

/* Whole-line crossfade for the compact lyric row: compositor-only opacity and translate. */
@keyframes mini-lyric-in {
	from {
		opacity: 0;
		transform: translate3d(0, 2px, 0);
	}
	to {
		opacity: 1;
		transform: translate3d(0, 0, 0);
	}
}
@keyframes mini-lyric-out {
	from {
		opacity: 1;
		transform: translate3d(0, 0, 0);
	}
	to {
		opacity: 0;
		transform: translate3d(0, -2px, 0);
	}
}
.mini-lyric-out {
	pointer-events: none;
}
@media (prefers-reduced-motion: no-preference) {
	.mini-lyric-in {
		animation: mini-lyric-in var(--motion-standard) var(--ease-out) both;
	}
	.mini-lyric-out {
		animation: mini-lyric-out var(--motion-standard) var(--ease-out) both;
	}
}

/* Opaque fallbacks: the fixed mini palette gives way to the theme's own card and text tokens.
   Declared before high contrast so high contrast wins when both media features match. */
@media (prefers-reduced-transparency: reduce) {
	.mini-glass {
		background-color: var(--card);
		background-image: none;
		border-color: var(--border);
		box-shadow: none;
	}
	.mini-glass::after {
		display: none;
	}
	[data-mini-tokens] {
		--foreground: inherit;
		--muted-foreground: inherit;
		--primary: inherit;
		--primary-foreground: inherit;
		--muted: inherit;
		--ring: inherit;
	}
}
@media (prefers-contrast: more) {
	.mini-glass {
		background-color: var(--card);
		background-image: none;
		border-color: var(--border);
		box-shadow: inset 0 0 0 1px var(--foreground);
	}
	.mini-glass::after {
		display: none;
	}
	[data-mini-tokens] {
		--foreground: inherit;
		--muted-foreground: inherit;
		--primary: inherit;
		--primary-foreground: inherit;
		--muted: inherit;
		--ring: inherit;
	}
}
```

Ordering and specificity notes to preserve exactly:

- Light tokens come before dark tokens; the dark block lists `.dark, .theme-aurora, .theme-amoled` at the same single-class specificity so it overrides `:root`, while `.dark.theme-aurora-day` (two classes) stays light from the first block.
- `.mini-glass` sets no `position` (the root already has `relative`), no `box-shadow`, no `backdrop-filter`, and no `url(...)`; the 1 px rim is the masked `::after` at `z-index: 2`, so it draws over the widget's content at the edge.
- The crossfade rules are gated inside `@media (prefers-reduced-motion: no-preference)`; the existing global reduced-motion guard at the end of the file stays last and untouched, and `layout.check.ts` still finds it with `lastIndexOf`.
- The reduced-transparency block precedes the high-contrast block. Both use `var(--card)`, `background-image: none`, `border-color: var(--border)`, hide the rim, and reset all six scope tokens with `inherit`; reduced transparency adds `box-shadow: none`, high contrast uses `box-shadow: inset 0 0 0 1px var(--foreground)` (the root is outside `[data-mini-tokens]`, so that `--foreground` is the theme value, as in the existing sheet/glass contrast fallback).

### Step 2: Run the checks

From `ui/`:

```powershell
pnpm check
pnpm test
pnpm build
```

Expected: `pnpm check` still 0 errors / 0 warnings; `pnpm test` reports `43/44 self-checks passed` with only `FAIL mini.check.ts`, now stopping at `FAIL: mini.rs imports the Tauri window effects`; `pnpm build` succeeds. If `mini.check.ts` stops at any earlier message (`layout.css has the mini glass section`, any `light … is fixed` / `dark … is fixed`, any rim/animation/fallback assertion), correct the CSS above to match the stated contract before continuing.

- [ ] **Checkpoint:** `layout.css` defines the fixed light/dark mini tokens, `.mini-glass` (tint, sheen, border, no blur, no base shadow), the masked specular rim, the six-token `[data-mini-tokens]` scope, no-preference-gated lyric keyframes, and the reduced-transparency and high-contrast opaque fallbacks before the untouched global motion guard. Every CSS assertion in `mini.check.ts` passes.

## Task 5: Windows native acrylic, rounded region clipping, and geometry tests in `mini.rs`

**Goal:** On Windows only, request Tauri acrylic for the mini window and clip the window to the 16 CSS-px rounded card using a GDI region, re-applying it on creation, compact/full resize, and scale changes; keep the geometry pure and unit-tested on every platform.

### Step 1: Add the Windows-only imports

In `src-tauri/src/mini.rs`, after the `use tauri::{ ... };` block (lines 17–20), add:

```rust
#[cfg(target_os = "windows")]
use tauri::window::{Effect, EffectsBuilder};
#[cfg(target_os = "windows")]
use windows::Win32::Foundation::HWND;
#[cfg(target_os = "windows")]
use windows::Win32::Graphics::Gdi::{CreateRoundRectRgn, DeleteObject, SetWindowRgn, HGDIOBJ};
```

`windows` is already a `cfg(target_os = "windows")` dependency in `src-tauri/Cargo.toml` with `Win32_Foundation` and `Win32_Graphics_Gdi`; do not edit `Cargo.toml` or `Cargo.lock`.

### Step 2: Add the radius constant

After `const POS_KEY: &str = "mini_position";` (line 36), add:

```rust

/// CSS corners are `rounded-2xl` (16 px); the native window region matches that radius.
#[cfg(any(target_os = "windows", test))]
const RADIUS: f64 = 16.0;
```

### Step 3: Add the pure geometry helper and clipping helpers

After the `middle` function (currently lines 236–238), insert:

```rust
/// Rounded-rectangle geometry for `CreateRoundRectRgn`: right/bottom are one past the last
/// pixel because GDI regions exclude the far edge, and the corner diameter is twice the
/// physical radius. `None` when the inputs cannot be represented as valid GDI coordinates.
#[cfg(any(target_os = "windows", test))]
fn region_geometry(size: PhysicalSize<u32>, scale: f64) -> Option<(i32, i32, i32)> {
    if size.width == 0 || size.height == 0 || !scale.is_finite() || scale <= 0.0 {
        return None;
    }
    let right = i32::try_from(size.width.checked_add(1)?).ok()?;
    let bottom = i32::try_from(size.height.checked_add(1)?).ok()?;
    let radius = (RADIUS * scale).round();
    if !radius.is_finite() || radius <= 0.0 || radius > f64::from(i32::MAX / 2) {
        return None;
    }
    Some((right, bottom, (2.0 * radius) as i32))
}

/// Shape the window to the rounded card. `SetWindowRgn` takes ownership of the region on
/// success; a refused region is deleted here so no GDI object leaks.
#[cfg(target_os = "windows")]
fn clip_rounded(hwnd: HWND, size: PhysicalSize<u32>, scale: f64) {
    let Some((right, bottom, diameter)) = region_geometry(size, scale) else {
        return;
    };
    // SAFETY: plain GDI region creation; the handle is checked before use and either handed
    // to `SetWindowRgn` or deleted below.
    let region = unsafe { CreateRoundRectRgn(0, 0, right, bottom, diameter, diameter) };
    if region.is_invalid() {
        return;
    }
    // SAFETY: `hwnd` is a live window handle and `region` is a valid HRGN.
    let owned = unsafe { SetWindowRgn(hwnd, Some(region), true) };
    if owned == 0 {
        // SAFETY: `SetWindowRgn` refused the region, so its ownership stayed with us.
        unsafe {
            DeleteObject(HGDIOBJ(region.0));
        }
    }
}

#[cfg(target_os = "windows")]
fn clip_webview(win: &WebviewWindow) {
    let (Ok(hwnd), Ok(size), Ok(scale)) = (win.hwnd(), win.inner_size(), win.scale_factor()) else {
        return;
    };
    clip_rounded(hwnd, size, scale);
}

/// Re-apply the rounded region after a resize or scale change. The window-event hook calls
/// this for the mini label only; other platforms have no native region to maintain.
#[cfg(target_os = "windows")]
pub(crate) fn refit(win: &tauri::Window) {
    let (Ok(hwnd), Ok(size), Ok(scale)) = (win.hwnd(), win.inner_size(), win.scale_factor()) else {
        return;
    };
    clip_rounded(hwnd, size, scale);
}
```

### Step 4: Apply acrylic and the region when the window is created

In `open`, after the placement block (currently lines 77–79) and before the Linux webview-tune comment (line 80), add:

```rust
        // Windows only: native acrylic sits behind the CSS mini tint, and the rounded region
        // matches the 16 px CSS card. Both are best effort — a refusal leaves CSS glass alone.
        #[cfg(target_os = "windows")]
        {
            let _ = win.set_effects(EffectsBuilder::new().effect(Effect::Acrylic).build());
            clip_webview(&win);
        }
```

Keep `.shadow(false)` untouched, and do not add DWM corner/shadow calls.

### Step 5: Re-apply the region after a compact/full resize

In `set_compact`, after the `if let Some(p) = to { ... }` block (currently lines 111–113) and before the `AppState` block (line 114), add:

```rust
    // The region is in physical pixels, so it is rebuilt for the new size and DPI.
    #[cfg(target_os = "windows")]
    clip_webview(&win);
```

The `Resized` event hook in Task 6 re-applies it as well once the new size lands, covering any case where `inner_size` still reports the old size at this point.

### Step 6: Add the geometry unit test

In the `#[cfg(test)] mod tests` block, replace the import line (line 274):

```rust
    use super::{anchored, contains, fit_into, middle, parse_pos};
```

with:

```rust
    use super::{anchored, contains, fit_into, middle, parse_pos, region_geometry};
```

and add this test before the closing `}` of the module (after `a_window_bigger_than_its_display_shrinks_onto_it`, line 370):

```rust

    #[test]
    fn rounded_region_follows_size_and_scale() {
        // Logical 320×88 and 560×180 at 100%: GDI regions exclude the far edge.
        assert_eq!(
            region_geometry(PhysicalSize::new(320, 88), 1.0),
            Some((321, 89, 32))
        );
        assert_eq!(
            region_geometry(PhysicalSize::new(560, 180), 1.0),
            Some((561, 181, 32))
        );
        // Fractional display scaling rounds the radius to whole pixels.
        assert_eq!(
            region_geometry(PhysicalSize::new(400, 110), 1.25),
            Some((401, 111, 40))
        );
        assert_eq!(
            region_geometry(PhysicalSize::new(480, 132), 1.5),
            Some((481, 133, 48))
        );
        assert_eq!(
            region_geometry(PhysicalSize::new(352, 97), 1.1),
            Some((353, 98, 36))
        );
        // Inputs that cannot produce a valid GDI region are refused.
        assert_eq!(region_geometry(PhysicalSize::new(0, 88), 1.0), None);
        assert_eq!(region_geometry(PhysicalSize::new(320, 0), 1.0), None);
        assert_eq!(region_geometry(PhysicalSize::new(320, 88), 0.0), None);
        assert_eq!(region_geometry(PhysicalSize::new(320, 88), -1.0), None);
        assert_eq!(region_geometry(PhysicalSize::new(320, 88), f64::NAN), None);
        assert_eq!(region_geometry(PhysicalSize::new(320, 88), f64::INFINITY), None);
        assert_eq!(region_geometry(PhysicalSize::new(320, 88), f64::MAX), None);
        assert_eq!(region_geometry(PhysicalSize::new(320, 88), 1e9), None);
        assert_eq!(region_geometry(PhysicalSize::new(u32::MAX, 88), 1.0), None);
        assert_eq!(region_geometry(PhysicalSize::new(2_147_483_648, 88), 1.0), None);
        assert_eq!(region_geometry(PhysicalSize::new(320, u32::MAX), 1.0), None);
    }
```

### Step 7: Verify Rust and the remaining red check

From the repository root:

```powershell
cargo fmt --all -- --check
cargo clippy -p sivmusic-app --all-targets -- -D warnings
cargo test -p sivmusic-app --lib mini::
```

From `ui/`:

```powershell
pnpm test
```

Expected: fmt and clippy clean; the six `mini::tests` tests pass (the five existing plus `rounded_region_follows_size_and_scale`); `pnpm test` reports `43/44 self-checks passed` with only `FAIL mini.check.ts`, now stopping at `FAIL: lib.rs reclips the mini window on resize/scale`. If a Rust check fails on Windows, fix the code above (not `mini.check.ts`) before continuing. If `cargo fmt --check` flags only formatting in the newly added Rust blocks, run `cargo fmt --all` and re-run the check.

- [ ] **Checkpoint:** `mini.rs` has Windows-only acrylic and GDI rounded-region code, the pure `region_geometry` helper with passing bounds/DPI tests on all platforms, creation-time acrylic+clip, post-`set_compact` reclip, and a `refit` helper; only the `lib.rs` hook assertion in `mini.check.ts` remains red.

## Task 6: Re-clip the mini window on resize and scale changes in `lib.rs`

**Goal:** Wire the existing window-event handler to `mini::refit` for the mini label on Windows so DPI moves and any asynchronous resize re-shape the rounded region, without touching other windows.

### Step 1: Add the label-gated hook

In `src-tauri/src/lib.rs`, in `.on_window_event`, insert the following immediately after the `match event { ... }` block that calls `tray::sync_main_visible` (currently lines 1913–1918) and before the `// Close-to-tray:` comment (line 1920):

```rust

            // Windows only: the acrylic backdrop fills the window rectangle, so the mini
            // window's rounded region follows its size and DPI.
            #[cfg(target_os = "windows")]
            if window.label() == mini::LABEL
                && matches!(
                    event,
                    tauri::WindowEvent::Resized(_) | tauri::WindowEvent::ScaleFactorChanged { .. }
                )
            {
                mini::refit(window);
            }
```

This stays outside the `CloseRequested` block, and `mini::refit` itself is `#[cfg(target_os = "windows")]`, so non-Windows builds compile unchanged. Do not modify the existing `Resized | Focused` match arms, the close handler, or any other window label.

### Step 2: Verify all checks are green

From `ui/`:

```powershell
pnpm check
pnpm test
pnpm build
```

From the repository root:

```powershell
cargo fmt --all -- --check
cargo clippy --workspace --all-targets -- -D warnings
cargo test --all
```

Expected: `svelte-check found 0 errors and 0 warnings`; `pnpm test` ends `44/44 self-checks passed` with no `FAIL` lines; `pnpm build` succeeds; fmt and clippy clean; all workspace tests pass (record the actual test counts from the output). If any assertion in `mini.check.ts` now fails, re-read the failing message and correct the source — the checks are the executable contract from the approved spec.

- [ ] **Checkpoint:** every automated gate passes and `mini.check.ts` is green, with Tasks 2–6 source edits complete. No real-window, performance, or acrylic observation has been claimed yet.

## Task 7: Release build, real-window verification, measurements, and status record

**Goal:** Build the Windows release binary with the custom protocol, verify the real transparent mini window behavior (lyrics, toggle, glass, fallbacks, acrylic and rounded clipping), collect before/after bundle and process measurements, and record the evidence in `docs/V2-EXECUTION-STATUS.md`.

### Step 1: Build the Windows release binary

From the repository root (PowerShell), using the same custom-protocol release build as the baseline in Task 1:

```powershell
$env:RUSTFLAGS='-L native=.libmpv'
$env:STATIC_VCRUNTIME='true'
cargo build --release -p sivmusic-app --features tauri/custom-protocol
Get-Item target\release\sivmusic-app.exe | Select-Object Length, LastWriteTime
```

Expected: a successful release build and an updated `sivmusic-app.exe` beside `libmpv-2.dll`. Record the new size and timestamp against the Task 1 baseline (137,021,952 bytes, 2026-12-21 09:48:24). A build without `tauri/custom-protocol` loads the dev URL and is not valid evidence — do not use it.

### Step 2: Measure bundle delta and CSS/JS invariants

From `ui/`, rebuild and inventory `ui/build/_app/immutable` with the same grouping as Task 1:

```powershell
pnpm build
Get-ChildItem build\_app\immutable -Recurse -File | Group-Object Extension | ForEach-Object {
  [pscustomobject]@{ Ext = $_.Name; Files = $_.Count; Bytes = ($_.Group | Measure-Object Length -Sum).Sum }
} | Sort-Object Ext | Format-Table -AutoSize
```

Record the delta against the Task 1 baseline (215 files / 6,965,802 bytes; 152 `.js` / 5,150,971; 20 `.css` / 321,836; 41 `.woff2` / 1,421,148). Also confirm the built CSS has no `backdrop-filter` from the mini material and no new animation loop:

```powershell
Get-ChildItem build\_app\immutable -Recurse -Filter *.css | Select-String -Pattern 'mini-glass' -List | Select-Object -First 3 Path
Get-ChildItem build\_app\immutable -Recurse -Filter *.css | Select-String -Pattern 'backdrop-filter' | Measure-Object | Select-Object Count
```

The `backdrop-filter` matches, if any, must belong only to the existing liquid-glass/subscriber-bar rules; the mini rules add none. Record counts honestly.

### Step 3: Real-window / WebView verification on Windows

Launch the release app (`target\release\sivmusic-app.exe`) with the existing temporary helpers under `%LOCALAPPDATA%\Temp\opencode` (never in the repo). Open the mini window from the deck button (`header[data-command-deck] button[aria-label="Toggle mini player"]`), and walk this checklist, capturing screenshots/console notes and recording actual observations for each item:

1. **Compact lyric line:** a synced track shows the current line in the second row and it advances with playback; line-to-line changes crossfade; a long line scrolls via `Marquee`; there is no word sweep and no per-frame `requestAnimationFrame` callback owned by the mini lyric path (inspect/instrument briefly, then remove instrumentation).
2. **Toggle:** fresh profile starts on; pressing the mic toggle immediately replaces the lyric row with the muted artist line and stops further lyrics fetching; toggling back restores the lyric; the choice survives closing/reopening the mini window and an app restart (`localStorage.mini_lyrics` is `'1'`/`'0'`); a preference backup/restore includes `mini_lyrics`.
3. **Fallbacks:** loading, no lyrics, unsynced, instrumental, before the first cue, empty/pure-`♪` cues, and fetch failure all leave the artist visible with the toggle still on; a track change never flashes the previous song's lyric; a lyrics update refreshes the line.
4. **Glass and contrast over pure white and pure black backdrops:** compact and full layouts in default light, default dark, Aurora Day under dark mode (stays light tokens), AMOLED, and one other/custom theme. Check title, lyric, artist, icons, the toggle on/off states, focus ring, liked/active states, and hover fills; confirm title/lyric never collide with the expand/mic buttons, the compact cover fade remains, and the full-layout art shade and white text remain.
5. **Fallback media features** (DevTools emulation and/or OS settings): `prefers-reduced-transparency: reduce` gives opaque `var(--card)`, no sheen, neutral border, no rim, and restored theme semantic tokens; `prefers-contrast: more` gives the same plus the inset `var(--foreground)` ring and wins when both match; `prefers-reduced-motion: reduce` makes lyric/text swaps instant and long lines still truncate/scroll correctly. Remove any injected test CSS after verifying.
6. **Windows native acrylic:** record the Windows build (`winver` or registry build already observed: Windows 11 Pro 10.0.26300, DisplayVersion 26H2, UBR 9457 — re-check and record what the test machine reports). Verify visible blur of content behind the glass in compact and full sizes; all four corners rounded with no square acrylic corner or 1 px rim artifact; at 100%, 125%, and 150% scaling and after dragging between monitors with different scale; acrylic remains behind the CSS tint; with Windows transparency effects disabled, CSS glass still renders correctly; drag-anywhere and compact/full resize feel responsive and not laggy. Capture screenshots at both sizes and at each scale.
7. **No regressions:** full widget queue and lyrics tabs switch and render as before; play/pause, prev/next, seek, volume, and like work; drag, position memory, collapse/expand, close-to-main, and tray restore work; no new console errors or warnings in either webview.

### Step 4: Measure memory, CPU, and drag/resize feel

Using the same temporary measurement helpers as Task 1 (`siv-mem2.ps1`, `siv-cpu.ps1`, plus a short drag/resize probe), record after-change numbers with the same method:

- mini idle and mini playing: aggregate private working set and private commit for the app's processes (Rust host + app-dedicated WebView2 processes; do not double-count shared pages), with the lyric row on and off;
- main + mini idle and playing aggregate, to compare against the Task 1 baseline;
- CPU while idle and while a lyric line is playing, and observed CPU/GPU behavior with Windows acrylic active;
- subjective/measured drag and resize feel with acrylic active, recorded honestly.

Never put these helper scripts in the repository, and stop any test app processes you started when done.

### Step 5: Append the verification record to `docs/V2-EXECUTION-STATUS.md`

Before the `## Rules that do not change` heading (currently line 585), add a dated section `## Mini player lyric line + glass (2026-12-22)` with:

- the exact commands run and their actual results for `pnpm check`, `pnpm test` (44/44), `pnpm build`, `cargo fmt --all -- --check`, `cargo clippy --workspace --all-targets -- -D warnings`, `cargo test --all`, and the release build;
- bundle inventory before/after (Task 1 vs Step 2) and the release binary size/date;
- memory/CPU/drag-resize before/after numbers, measured as described;
- real-window checklist outcomes for all seven items, including Windows build and observed acrylic/clipping behavior;
- an explicit list of anything that could not be verified on this machine or with this tooling.

Use actual observed output only; for any item not executed or not visually confirmable, write that plainly rather than marking it passed.

### Step 6: Acrylic fallback policy

If Step 3 item 6 shows that acrylic cannot be clipped cleanly (square corners, rim artifacts) or makes dragging/resizing unusably slow, do not ship the broken result:

1. Remove the Windows native effect (and the then-unneeded region clipping) from `mini.rs` and the hook from `lib.rs`, leaving CSS `.mini-glass` as the complete surface on Windows too; alternatively fix the clipping and re-verify if the cause is clear.
2. Do not edit the approved spec or `docs/plans/2026-12-22-miniplayer-lyrics-glass.md`. Update only the affected Rust assertions in `ui/src/lib/mini.check.ts` so they describe the shipped CSS-only implementation truthfully (or, if the native code stays present but disabled, gate it so checks stay truthful), then re-run every automated gate from Task 6 Step 2.
3. Record the exact observed behavior (Windows build, sizes, scales, drag feel) and why native acrylic was disabled in the status log, and report it to the user.

If acrylic works cleanly and responsively, keep the code as planned and record the observed evidence.

- [ ] **Checkpoint:** release binary rebuilt with custom protocol; all automated gates green; real-window checklist and acrylic outcome observed and recorded with actual numbers and screenshots/output; `docs/V2-EXECUTION-STATUS.md` updated; test processes cleaned up; no commits or pushes made.

