// @ts-nocheck
// Self-check for the V2 relayout invariants that the compiler cannot see: which components
// exist, which are retired, the deck/rail/settings markup contracts, page header adoption, and
// the theme CSS remaps. Run by `pnpm test`:
//
//     node --experimental-strip-types ui/src/lib/layout.check.ts
//
// Reads source text only; no browser, build or network.
import { existsSync, readdirSync, readFileSync, statSync } from 'node:fs';
import { dirname, join, relative } from 'node:path';
import { fileURLToPath } from 'node:url';

function ok(cond, what) {
	if (!cond) throw new Error(`FAIL: ${what}`);
}

const here = dirname(fileURLToPath(import.meta.url));
const src = dirname(here);
const components = join(here, 'components');
const read = (path) => readFileSync(path, 'utf8');
const stripHtmlComments = (text) => text.replace(/<!--[\s\S]*?-->/g, '');

function svelteFiles(dir) {
	const out = [];
	for (const name of readdirSync(dir)) {
		const full = join(dir, name);
		if (statSync(full).isDirectory()) out.push(...svelteFiles(full));
		else if (name.endsWith('.svelte')) out.push(full);
	}
	return out;
}

// --- Component inventory ----------------------------------------------------------------
const retired = ['Sidebar', 'Titlebar', 'PlayerBar', 'QueuePanel', 'LyricsPanel', 'CommentsPanel'];
for (const name of retired) {
	ok(!existsSync(join(components, `${name}.svelte`)), `${name}.svelte is retired`);
}
for (const name of ['CommandDeck', 'PlayerRail', 'PlaylistNavList', 'PageHeader']) {
	ok(existsSync(join(components, `${name}.svelte`)), `${name}.svelte exists`);
}
const retiredImport = new RegExp(`from\\s+['"][^'"]*/(${retired.join('|')})\\.svelte['"]`);
const retiredMount = new RegExp(`<(${retired.join('|')})(?=[\\s/>])`);
for (const file of svelteFiles(src)) {
	const text = stripHtmlComments(read(file));
	const rel = relative(src, file);
	const imported = text.match(retiredImport);
	ok(!imported, `${rel} does not import retired ${imported?.[1]}.svelte`);
	const mounted = text.match(retiredMount);
	ok(!mounted, `${rel} does not mount retired ${mounted?.[1]}`);
}

// --- Shell composition ----------------------------------------------------------------
const layout = stripHtmlComments(read(join(src, 'routes', '+layout.svelte')));
ok((layout.match(/\bdata-app-main\b/g) ?? []).length === 1, '+layout.svelte has one data-app-main');
ok(layout.includes('<CommandDeck />'), '+layout.svelte mounts <CommandDeck />');
const deckIdx = layout.indexOf('<CommandDeck />');
const mainIdx = layout.indexOf('data-app-main');
ok(deckIdx > -1 && mainIdx > deckIdx, 'CommandDeck renders above the page main');
const aside = layout.match(/<aside\b[^>]*\baria-label=\{t\('player\.now_playing'\)\}[^>]*>/);
ok(aside && aside[0].includes('class="flex shrink-0"'), 'PlayerRail aside is named player.now_playing and shrink-0');
ok(
	aside && /^\s*<PlayerRail\s*\/>\s*<\/aside>/.test(layout.slice(layout.indexOf(aside[0]) + aside[0].length)),
	'aside wraps <PlayerRail />'
);
ok(
	/\{#if np\.open && playback\.now\}\s*<NowPlaying\s*\/>\s*\{\/if\}/.test(layout),
	'full NowPlaying mounts only when open with a track'
);
for (const prop of ['queueOpen', 'lyricsOpen', 'onLyrics=']) {
	ok(!layout.includes(prop), `+layout.svelte has no temporary ${prop}`);
}

// --- CommandDeck ------------------------------------------------------------------------
const deck = stripHtmlComments(read(join(components, 'CommandDeck.svelte')));
const deckHeader = deck.match(/<header\b[^>]*>/)?.[0] ?? '';
ok(
	/\bdata-tauri-drag-region\b/.test(deckHeader) && /\bdata-command-deck\b/.test(deckHeader),
	'deck header is the drag region and carries data-command-deck'
);
ok((deck.match(/\bdata-tauri-drag-region\b/g) ?? []).length === 2, 'deck has two drag regions: header + brand wrapper');
for (const match of deck.matchAll(/\bdata-tauri-drag-region\b/g)) {
	const tagStart = deck.lastIndexOf('<', match.index);
	const tagName = (deck.slice(tagStart + 1).match(/^[a-zA-Z][\w-]*/) ?? [null])[0];
	ok(tagName !== 'a' && tagName !== 'button', 'no <a>/<button> carries data-tauri-drag-region');
}
ok((deck.match(/\bdata-nav-item\b/g) ?? []).length === 4, 'deck has four data-nav-item controls (Home, Search, Library, More)');
ok(/<[^>]*\bdata-brand-mark\b[^>]*>/.test(deck), 'logo tile carries data-brand-mark');
ok(/\sdata-brand(?=[\s=>])/.test(deck), 'wordmark carries bare data-brand');
ok(
	deck.includes('bind:this={headerEl}') && deck.includes('bind:this={brandEl}'),
	'deck measures the header and wordmark to fit the active locale'
);
ok(/brandTight\s*\?\s*'hidden'\s*:\s*'inline'/.test(deck), 'wordmark visibility follows the measured overflow flag');
ok(!deck.includes('min-[1180px]:inline">SivMusic'), 'wordmark is not hard-hidden by viewport width alone');
ok(deck.includes('new ResizeObserver'), 'deck re-measures the wordmark on resize');
ok(
	deckHeader.includes('gap-0 px-1') &&
		deckHeader.includes('min-[1180px]:gap-2') &&
		deckHeader.includes('min-[1180px]:px-1.5'),
	'deck tightens horizontal rhythm below 1180 px and restores it at desktop widths'
);
ok(
	deck.includes('gap-0 min-[1180px]:gap-0.5') &&
		deck.includes('gap-0.5 min-[1180px]:gap-1') &&
		deck.includes('px-2 min-[1180px]:px-2.5'),
	'deck nav and action groups reclaim width for the 900 px minimum window'
);
ok(
	(deck.match(/h-8 w-9 min-\[1180px\]:w-10 shrink-0/g) ?? []).length === 3,
	'window controls are 36 px below 1180 px with 44 px hit areas and restore to 40 px at desktop widths'
);

// --- PlayerRail -------------------------------------------------------------------------
const rail = read(join(components, 'PlayerRail.svelte'));
ok(/<footer\b[^>]*\bdata-player-bar\b/.test(rail), 'PlayerRail root element is <footer data-player-bar>');
for (const [what, needle] of [
	['68 px compact width', 'w-[68px]'],
	['320 px expanded width', 'min-[1180px]:w-80'],
	['mode-keyed body', '{#key np.mode}'],
	['body fade class', 'rail-body-in'],
	['play button hook', 'data-play-button'],
	['artwork hook', 'data-player-art'],
	['expand hook', 'data-np-expand']
]) {
	ok(rail.includes(needle), `PlayerRail has ${what}`);
}
ok(!rail.includes('h-7 w-7'), 'rail has no sub-32 px icon buttons');
const modeBtnDef = rail.slice(rail.indexOf('const modeBtn'), rail.indexOf('</script>'));
ok(modeBtnDef.includes('h-8 w-8') && modeBtnDef.includes('after:-inset-1'), 'rail mode toggles are 32 px visual with a 40 px hit area');
ok(rail.includes('size-11 shrink-0 rounded-full'), 'compact rail play button is 44 px');
ok((rail.match(/h-11 w-11/g) ?? []).length >= 2, 'compact rail cover and expand controls are 44 px tall');

// --- SettingsDialog ---------------------------------------------------------------------
const settings = stripHtmlComments(read(join(components, 'SettingsDialog.svelte')));
ok((settings.match(/\bdata-settings-nav\b/g) ?? []).length === 1, 'SettingsDialog has one data-settings-nav strip');
const navIdx = settings.indexOf('data-settings-nav');
const navOpen = settings.slice(settings.lastIndexOf('<div', navIdx), settings.indexOf('>', navIdx) + 1);
ok(/\brole="tablist"/.test(navOpen), 'settings strip is role=tablist');
ok(navOpen.includes('onkeydown={onTabListKey}'), 'settings strip handles roving arrow keys');
ok(navOpen.includes('bind:this={tabList}'), 'settings strip binds tabList');
const tabTag = settings.match(/<button\b[^>]*\brole="tab"[^>]*>/)?.[0] ?? '';
ok(tabTag.length > 0, 'settings tab button exists');
for (const attr of [
	'type="button"',
	'role="tab"',
	'aria-selected={active}',
	'aria-controls="settings-panel"',
	'tabindex={i === tabIndex ? 0 : -1}'
]) {
	ok(tabTag.includes(attr), `settings tab carries ${attr}`);
}
ok((settings.match(/\brole="tabpanel"/g) ?? []).length === 1, 'SettingsDialog has one tabpanel');
const panelTag = settings.match(/<div\b[^>]*\brole="tabpanel"[^>]*>/)?.[0] ?? '';
ok(panelTag.includes('id="settings-panel"'), 'settings pane id is settings-panel');
ok(panelTag.includes('aria-labelledby={`settings-tab-${currentTab.id}`}'), 'settings pane labelled by its tab');
ok((settings.match(/\bdata-settings-header\b/g) ?? []).length === 1, 'SettingsDialog has one hint/version row');
ok(!/<nav\b[^>]*\bdata-settings-nav\b/.test(settings), 'settings nav is no longer a <nav> column');
ok(!settings.includes('aria-current'), 'settings strip uses aria-selected, not aria-current');
ok(!settings.includes('onCloseAutoFocus'), 'close focus restore stays with the FocusScope default');
ok(settings.includes('onOpenAutoFocus={(e) => e.preventDefault()}'), 'dialog open autofocus is deferred to the active tab');
ok(/if\s*\(opened\)\s*tick\(\)\.then\(focusActiveTab\)/.test(settings), 'opening focuses the active tab');
for (const key of ["'ArrowRight'", "'ArrowLeft'", "'Home'", "'End'"]) {
	ok(settings.includes(`e.key === ${key}`), `settings tablist handles ${key}`);
}

// --- Page headers -----------------------------------------------------------------------
for (const route of ['lyrics-editor', 'review', 'team']) {
	const file = read(join(src, 'routes', route, '+page.svelte'));
	ok(
		/<h1[^>]*\btext-2xl\b/.test(file) && !file.includes('text-[1.375rem]'),
		`${route} title uses the shared text-2xl size`
	);
}
for (const route of ['search', 'library', 'history', 'import', 'stats', 'wrapped', 'list']) {
	const file = read(join(src, 'routes', route, '+page.svelte'));
	ok(
		/import\s+PageHeader\s+from\s+['"]\$lib\/components\/PageHeader\.svelte['"]/.test(file),
		`${route} imports PageHeader`
	);
	ok(/<PageHeader\b/.test(file), `${route} renders PageHeader`);
}

// --- Downloads keeps its hero card ------------------------------------------------------
const downloads = read(join(src, 'routes', 'downloads', '+page.svelte'));
ok(!downloads.includes('PageHeader'), 'downloads keeps its hero card instead of PageHeader');
ok((downloads.match(/<h1\b/g) ?? []).length === 1, 'downloads has exactly one h1');
for (const token of [
	'Settings02Icon',
	'MoreHorizontalIcon',
	'Popover.Content',
	"Hero card: title, subtitle, storage meter and the page's actions."
]) {
	ok(downloads.includes(token), `downloads contains ${token}`);
}

// --- Home hero --------------------------------------------------------------------------
const homeHero = read(join(components, 'HomeHero.svelte'));
ok(homeHero.includes('let { onedit }: { onedit: () => void } = $props();'), 'HomeHero exposes onedit');
ok(!homeHero.includes('searchQuery') && !homeHero.includes('goSearch'), 'HomeHero drops its embedded search');
const home = read(join(src, 'routes', '+page.svelte'));
ok(home.includes('<HomeHero onedit={() => (editing = true)} />'), 'Home passes the edit trigger to HomeHero');

// --- Album and Playlist heroes ----------------------------------------------------------
const album = read(join(src, 'routes', 'album', '[id]', '+page.svelte'));
ok(album.includes('MoreHorizontalIcon'), 'album hero uses horizontal overflow icon');
ok(!album.includes('MoreVerticalIcon'), 'album drops vertical overflow icon');
ok(!album.includes('TrackSelectButton'), 'album drops TrackSelectButton');
ok(!/\b(anchorMenu|fitMenu|NO_ANCHOR)\b/.test(album), 'album drops anchored-menu helpers');
const playlist = read(join(src, 'routes', 'playlist', '[id]', '+page.svelte'));
ok(playlist.includes('MoreHorizontalIcon'), 'playlist hero uses horizontal overflow icon');
ok(!playlist.includes('MoreVerticalIcon'), 'playlist drops vertical overflow icon');
ok(!playlist.includes('TrackSelectButton'), 'playlist drops TrackSelectButton');
ok(
	/\banchorMenu\b/.test(playlist) && /\bfitMenu\b/.test(playlist) && /\bNO_ANCHOR\b/.test(playlist),
	'playlist keeps anchored-menu helpers for its sort menu'
);

// --- Locales ----------------------------------------------------------------------------
const localesDir = join(here, 'locales');
const localeFiles = readdirSync(localesDir)
	.filter((f) => f.endsWith('.json'))
	.sort();
ok(localeFiles.length === 34, `34 locale files present (found ${localeFiles.length})`);
for (const name of localeFiles) {
	const data = JSON.parse(read(join(localesDir, name)));
	ok(data?.nav?.integrations === 'Integrations', `${name} keeps nav.integrations = Integrations`);
}

// --- Theme CSS --------------------------------------------------------------------------
const css = read(join(src, 'routes', 'layout.css'))
	.replace(/\r\n/g, '\n')
	.replace(/\/\*[\s\S]*?\*\//g, '');
for (const token of ['data-nav-rail', 'data-side-panel', 'data-nav-indicator', 'aria-current', 'data-settings-header']) {
	ok(!css.includes(token), `layout.css has no retired ${token}`);
}
const glassStart = css.indexOf('.lg-glass {');
const motionGuard = css.lastIndexOf('@media (prefers-reduced-motion: reduce)');
ok(glassStart > -1 && motionGuard > glassStart, 'layout.css defines the Liquid Glass layer before the reduced-motion guard');
const glassCss = css.slice(glassStart, motionGuard);
for (const token of [
	'--lg-tint',
	'--lg-tint-thick',
	'--lg-tint-refract',
	'--lg-pop-tint',
	'--lg-tint-clear',
	'--lg-sheet-tint',
	'--lg-stage-tint',
	'--lg-brightness',
	'--lg-refract-bezel',
	'--lg-refract-blur',
	'--lg-refract-dispersion',
	'--lg-refract-magnify',
	'--lg-hover-tint',
	'--lg-rim-1',
	'--lg-rim-2',
	'--lg-rim-3',
	'--lg-sheen-color',
	'--lg-sheen',
	'--lg-shadow-rim',
	'--lg-shadow',
	'--lg-shadow-float',
	'--lg-shadow-pop',
	'--lg-blur',
	'--lg-saturate'
]) {
	ok(css.includes(`${token}:`), `layout.css defines glass token ${token}`);
}
for (const selector of [
	'.lg-glass {',
	'.lg-glass::after {',
	'.lg-glass-interactive {',
	'.lg-glass-interactive:hover {',
	'.lg-glass-capsule {',
	'.lg-glass-rail {',
	'.lg-glass-pop {',
	'.lg-glass-clear {',
	'.lg-sheet {',
	'.lg-sheet-strong {',
	'.lg-stage {',
	'.lg-glass.is-refracting {',
	'.lg-glass-pop.is-refracting {',
	'@media (prefers-reduced-transparency: reduce)',
	'@media (prefers-contrast: more)',
	'@supports not ((backdrop-filter: blur(1px)) or (-webkit-backdrop-filter: blur(1px)))'
]) {
	ok(css.includes(selector), `layout.css contains glass selector ${selector}`);
}
ok((css.match(/--lg-hover-tint:\s*var\(--lg-tint-thick\)/g) ?? []).length >= 3, 'every glass fallback resets the hover tint to the thick flat fill');
const hoverIdx = css.indexOf('.lg-glass-interactive:hover {');
ok(hoverIdx > css.indexOf('.lg-glass.is-refracting {') && hoverIdx < css.indexOf('[data-app-shell]:has([data-np-view])'), 'interactive hover rule follows the refracting rules and precedes the overrides');
const glassBlock = css.slice(glassStart, css.indexOf('}', glassStart) + 1);
ok(!/\bposition\s*:/.test(glassBlock), '.lg-glass primitive does not force position');
ok(/\bbackdrop-filter\s*:/.test(glassBlock) && /-webkit-backdrop-filter\s*:/.test(glassBlock), '.lg-glass sets both prefixed and standard backdrop-filter');
const backdropSelectors = [];
for (const match of css.matchAll(/^[ \t]*(?:-webkit-)?backdrop-filter\s*:/gm)) {
	const before = css.slice(0, match.index);
	const open = before.lastIndexOf('{');
	const headStart = Math.max(before.lastIndexOf('{', open - 1), before.lastIndexOf('}', open - 1)) + 1;
	const blockHead = before.slice(headStart, open);
	const selectorList = blockHead.slice(blockHead.lastIndexOf(';') + 1).trim();
	for (const selector of selectorList.split(',')) {
		backdropSelectors.push(selector.trim().replace(/\s+/g, ' '));
	}
}
ok(backdropSelectors.length >= 4, 'layout.css declares scoped Liquid Glass backdrop filters');
const railPause = '[data-app-shell]:has([data-np-view]) [data-player-bar]';
for (const selector of backdropSelectors) {
	ok(
		selector.startsWith('.lg-glass') || selector === railPause,
		`backdrop-filter stays on glass chrome (found on ${selector || '<unknown>'})`
	);
}
ok(css.includes(glassCss) && /\.lg-glass\b/.test(glassCss), 'glass layer is present');

// Liquid Glass markup contracts: only functional chrome carries the material.
const popoverContent = read(join(components, 'ui', 'popover', 'popover-content.svelte'));
const selectContent = read(join(components, 'ui', 'select', 'select-content.svelte'));
const dialogContent = read(join(components, 'ui', 'dialog', 'dialog-content.svelte'));
const alertDialogContent = read(join(components, 'ui', 'alert-dialog', 'alert-dialog-content.svelte'));
const accountMenu = read(join(components, 'AccountMenu.svelte'));
const nowPlaying = read(join(components, 'NowPlaying.svelte'));
for (const [name, text] of [
	['popover-content', popoverContent],
	['select-content', selectContent],
	['dialog-content', dialogContent],
	['alert-dialog-content', alertDialogContent],
	['AccountMenu', accountMenu]
]) {
	ok(text.includes('lg-glass lg-glass-pop'), `${name} uses the glass pop surface`);
	ok(!text.includes('bg-popover'), `${name} drops opaque bg-popover fill`);
}
const scrollUp = read(join(components, 'ui', 'select', 'select-scroll-up-button.svelte'));
const scrollDown = read(join(components, 'ui', 'select', 'select-scroll-down-button.svelte'));
for (const [name, text] of [['select scroll-up', scrollUp], ['select scroll-down', scrollDown]]) {
	ok(text.includes('bg-transparent') && !text.includes('bg-popover'), `${name} stays transparent inside glass`);
}
ok((deck.match(/\bdata-refract\b/g) ?? []).length === 2, 'both CommandDeck capsules opt into refraction');
ok((deck.match(/\blg-glass lg-glass-capsule\b/g) ?? []).length === 2, 'both CommandDeck clusters use the glass capsule');
const footerStart = rail.indexOf('<footer');
const footerClass = rail.indexOf('lg-glass-rail', footerStart);
const railFooter = footerStart > -1 && footerClass > footerStart
	? rail.slice(footerStart, rail.indexOf('>', footerClass))
	: '';
ok(
	railFooter.includes('lg-glass lg-glass-rail') && railFooter.includes('data-refract'),
	'PlayerRail footer is a refracting glass rail'
);
const npMarker = nowPlaying.search(/\n[ \t]*data-np-view\s*\n/);
const npRootStart = npMarker > -1 ? nowPlaying.lastIndexOf('<div', npMarker) : -1;
const npRoot = npRootStart > -1 ? nowPlaying.slice(npRootStart, nowPlaying.indexOf('\n>', npRootStart)) : '';
ok(npRoot !== '' && !npRoot.includes('lg-glass'), 'NowPlaying overlay stays unglassed');
const modePill = nowPlaying.match(/<div\b(?=[^>]*\blg-glass-clear\b)[^>]*>/)?.[0] ?? '';
ok(modePill.includes('lg-glass lg-glass-clear') && !modePill.includes('bg-foreground'), 'NowPlaying mode switch uses clear glass without an opaque fill');
ok(layout.includes("import { refreshRefraction, disposeRefraction } from '$lib/glass/refraction';"), '+layout imports the refraction lifecycle');
ok(layout.includes('refreshRefraction();') && layout.includes('disposeRefraction();'), '+layout starts and tears down refraction');
ok((layout.match(/lg-glass lg-glass-pop/g) ?? []).length === 3, 'layout banners and toast use glass pop surfaces');
const nowPlayingPill = read(join(components, 'NowPlayingPill.svelte'));
ok(nowPlayingPill.includes('lg-glass lg-glass-pop lg-glass-interactive') && !nowPlayingPill.includes('bg-popover'), 'NowPlayingPill uses interactive glass pop without an opaque fill');
const trackSelectionBar = read(join(components, 'TrackSelectionBar.svelte'));
ok(trackSelectionBar.includes('lg-glass lg-glass-pop') && !trackSelectionBar.includes('bg-card'), 'TrackSelectionBar floats on glass pop');
for (const name of ['FamiliarArtists', 'PortraitCard', 'CommunityCard']) {
	const file = read(join(components, `${name}.svelte`));
	ok(!file.includes('backdrop-blur'), `${name} grid artwork controls carry no blur`);
}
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
const theater = stripHtmlComments(read(join(components, 'TheaterMode.svelte')));
ok(theater.includes('lg-glass lg-glass-pop lg-glass-interactive'), 'Theater up-next plate uses interactive glass pop');
ok(!theater.includes('backdrop-blur'), 'Theater mode carries no backdrop blur');
const historyPage = read(join(src, 'routes', 'history', '+page.svelte'));
ok(historyPage.includes('lg-sheet') && !historyPage.includes('backdrop-blur'), 'History sticky headers use the non-blur sheet');
const downloadsPage = read(join(src, 'routes', 'downloads', '+page.svelte'));
ok((downloadsPage.match(/lg-glass lg-glass-pop/g) ?? []).length === 2, 'Downloads confirmation dialogs use glass pop');
ok(!downloadsPage.includes('backdrop-blur'), 'Downloads overlays carry no blur');
for (const name of ['HomeLayoutDialog', 'SearchSuggest', 'PlaylistSuggestions']) {
	const file = read(join(components, `${name}.svelte`));
	ok(file.includes('lg-glass lg-glass-pop'), `${name} floating panel uses glass pop`);
}
const karaokePanel = read(join(components, 'KaraokePanel.svelte'));
ok(!karaokePanel.includes('bg-muted/60') && karaokePanel.includes('bg-foreground/8'), 'KaraokePanel notice uses a translucent foreground fill');
const refraction = read(join(here, 'glass', 'refraction.ts'));
ok(refraction.includes('export function refreshRefraction('), 'refraction exports refreshRefraction');
ok(refraction.includes('export function disposeRefraction('), 'refraction exports disposeRefraction');
for (const selector of [
	".theme-material [data-settings-nav] button[aria-selected='true']",
	'.theme-material header[data-command-deck] nav > a[data-nav-item]',
	'.theme-material header[data-command-deck] nav > button[data-nav-item]',
	'.theme-material header[data-command-deck] nav > div:has(> a[data-nav-item])',
	':is(.theme-aurora, .theme-aurora-day) [data-command-deck] nav > a[data-nav-item]',
	':is(.theme-aurora, .theme-aurora-day) [data-command-deck] nav > button[data-nav-item]',
	':is(.theme-aurora, .theme-aurora-day) [data-command-deck] nav > div:has(> a[data-nav-item])',
	':is(.theme-aurora, .theme-aurora-day) [data-command-deck] nav > a[data-nav-active]',
	':is(.theme-aurora, .theme-aurora-day) [data-command-deck] nav > button[data-nav-active]',
	':is(.theme-aurora, .theme-aurora-day) [data-command-deck] nav > div[data-nav-active]',
	':is(.theme-aurora, .theme-aurora-day) [data-brand-mark]'
]) {
	ok(css.includes(selector), `layout.css contains ${selector}`);
}
ok(
	!/:is\(\.theme-aurora, \.theme-aurora-day\) \[data-nav-playlists\]/.test(css),
	'layout.css drops the aurora rail-playlist border rule'
);
const keyframes = css.match(/@keyframes rail-body-in\s*\{\n([\s\S]*?)\n\}/);
ok(keyframes, 'layout.css defines @keyframes rail-body-in');
ok(/from\s*\{\s*opacity:\s*0;\s*\}/.test(keyframes[1]), 'rail fade starts at opacity 0');
ok(/to\s*\{\s*opacity:\s*1;\s*\}/.test(keyframes[1]), 'rail fade ends at opacity 1');
ok(!/\b(transform|width|height|padding|infinite)\b/.test(keyframes[1]), 'rail fade animates opacity only');
ok(
	/\.rail-body-in\s*\{[^}]*animation:\s*rail-body-in\s+var\(--motion-micro\)\s+var\(--ease-out\)/.test(css),
	'.rail-body-in uses the micro motion token and ease-out'
);
const fadeIdx = css.indexOf('@keyframes rail-body-in');
const reduceIdx = css.lastIndexOf('@media (prefers-reduced-motion: reduce)');
ok(fadeIdx > -1 && reduceIdx > fadeIdx, 'rail fade is defined before the reduced-motion guard');

console.log('ok');
