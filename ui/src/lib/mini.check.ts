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
const root = dirname(dirname(src));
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
ok(declares(base, 'border-radius', '16px'), '.mini-glass fixes the 16px card radius');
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

// --- Windows shell surface: CSS-only fallback -------------------------------------------
// Native acrylic + GDI region clipping were removed because Windows paints the acrylic
// backdrop across the full window rectangle (square corners outside the rounded region).
// `.mini-glass` is the complete surface on every platform; the native window stays transparent.
const miniRs = stripComments(read(join(root, 'src-tauri', 'src', 'mini.rs')));
ok(!miniRs.includes('Effect::Acrylic'), 'mini.rs does not request native acrylic');
ok(!miniRs.includes('set_effects'), 'mini.rs does not apply native window effects');
ok(
	!miniRs.includes('CreateRoundRectRgn') &&
		!miniRs.includes('SetWindowRgn') &&
		!miniRs.includes('DeleteObject') &&
		!miniRs.includes('region_geometry'),
	'mini.rs has no native rounded-region clipping'
);
ok(
	!miniRs.includes('fn refit') && !miniRs.includes('clip_webview'),
	'mini.rs has no native refit or clip hooks'
);
for (const expected of [
	'.decorations(false)',
	'.transparent(true)',
	'.always_on_top(true)',
	'.skip_taskbar(true)'
]) {
	ok(miniRs.includes(expected), `mini window keeps ${expected}`);
}
ok(miniRs.includes('.shadow(false)'), 'mini window keeps its shadow off');
ok(!miniRs.includes('shadow(true)'), 'mini window never enables the OS shadow');
ok(
	!miniRs.includes('DwmSetWindowAttribute') &&
		!miniRs.includes('DwmExtendFrameIntoClientArea'),
	'mini.rs avoids DWM corner and shadow alternatives'
);
const creationStart = miniRs.indexOf('let win = crate::http::proxied(win)');
const showCall = miniRs.indexOf('let _ = win.show();');
const compactFn = miniRs.indexOf('fn set_compact');
const compactEnd = miniRs.indexOf('\n/// The size to open at', compactFn);
const compactBody = compactFn > -1 ? miniRs.slice(compactFn, compactEnd > compactFn ? compactEnd : compactFn + 1200) : '';
ok(
	creationStart > -1 &&
		!miniRs.slice(creationStart, showCall).includes('#[cfg(target_os = "windows")]'),
	'mini window creation has no Windows-only native block'
);
ok(
	compactBody !== '' && !compactBody.includes('clip_webview') && !compactBody.includes('target_os = "windows"'),
	'set_compact has no Windows-only native clipping'
);

// --- lib.rs lifecycle --------------------------------------------------------------------
const libRs = stripComments(read(join(root, 'src-tauri', 'src', 'lib.rs')));
ok(!libRs.includes('mini::refit'), 'lib.rs has no native mini refit hook');
ok(
	libRs.includes('mini::LABEL =>') && libRs.includes('tray::show_main(window.app_handle());'),
	'closing the mini window still returns to the main window'
);

console.log('ok');
