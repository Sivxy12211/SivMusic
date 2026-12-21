<script lang="ts">
	// The whole UI of the desktop lyrics overlay window (Rust `overlay.rs`). Same SPA as every
	// window, so it reads the shared `playback` store and `get_lyrics` answer directly and adds no
	// network path of its own. The window is frameless and transparent, so this root is the window:
	// it paints the rounded card (or nothing, when the backdrop is Transparent) and
	// `data-tauri-drag-region="deep"` makes the surface a drag handle except for the controls.
	import { MediaQuery } from 'svelte/reactivity';
	import { fade } from 'svelte/transition';
	import { flip } from 'svelte/animate';
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import {
		Cancel01Icon,
		LockIcon,
		MusicNote01Icon,
		Settings02Icon,
		TextIcon
	} from '@hugeicons/core-free-icons';
	import * as api from '$lib/api';
	import { playback } from '$lib/player.svelte';
	import { t } from '$lib/i18n.svelte';
	import { lyricsFor, setNowLyrics } from '$lib/nowlyrics.svelte';
	import { sweep } from '$lib/lyricmotion';
	import {
		closeOverlay,
		overlay,
		setOverlayLocked,
		setOverlaySetting,
		type OverlayFont
	} from '$lib/overlay.svelte';

	const FONT_STACK: Record<OverlayFont, string> = {
		outfit: "'Outfit Variable', sans-serif",
		oxanium: "'Oxanium Variable', sans-serif",
		system: "ui-sans-serif, system-ui, -apple-system, 'Segoe UI', Roboto, sans-serif",
		serif: "ui-serif, Georgia, 'Times New Roman', serif",
		mono: "ui-monospace, 'Cascadia Mono', 'JetBrains Mono', Consolas, monospace"
	};
	const LINE_ORDER = [1, 2, 3] as const;
	const ROOT_VARS =
		'--foreground:#F5F7FF;--background:#070B16;--muted-foreground:#93A0BD;color-scheme:dark';

	const reduced = new MediaQuery('prefers-reduced-motion: reduce');

	// --- lyrics for the playing song ----------------------------------------------------------
	let lyrics = $state<api.Lyrics | null>(null);
	let loading = $state(false);
	let requested = '';

	$effect(() => {
		const now = playback.now;
		if (!now) {
			requested = '';
			lyrics = null;
			loading = false;
			return;
		}
		if (now.videoId === requested) return;
		const id = (requested = now.videoId);
		loading = true;
		lyrics = null;
		lyricsFor(now)
			.then((l) => {
				if (requested !== id) return;
				lyrics = l;
				loading = false;
				setNowLyrics(id, l);
			})
			.catch(() => {
				if (requested !== id) return;
				lyrics = null;
				loading = false;
			});
	});

	// Another window (or the source picker) changed the answer for this song: follow it.
	$effect(() => {
		const sub = api.onLyricsUpdated((id) => {
			const now = playback.now;
			if (!now || now.videoId !== id) return;
			lyricsFor(now)
				.then((l) => {
					if (playback.now?.videoId !== id) return;
					lyrics = l;
					setNowLyrics(id, l);
				})
				.catch(() => {});
		});
		return () => void sub.then((u) => u());
	});

	// --- frame clock ---------------------------------------------------------------------------
	// mpv's position lands four times a second; a local clock bridges the gaps only while a word
	// sweep is on screen and motion is welcome. Line-level lyrics are served by the tick itself.
	let posSecs = $state(playback.position);
	const hasWords = $derived(
		!!lyrics?.synced && lyrics.lines.some((l) => (l.words?.length ?? 0) > 0)
	);

	$effect(() => {
		const pos = playback.position;
		if (playback.paused || !hasWords || reduced.current) {
			posSecs = pos;
			return;
		}
		const base = pos;
		const baseAt = performance.now();
		const speed = playback.speed || 1;
		posSecs = pos;
		let raf = requestAnimationFrame(function tick() {
			posSecs = base + ((performance.now() - baseAt) / 1000) * speed;
			raf = requestAnimationFrame(tick);
		});
		return () => cancelAnimationFrame(raf);
	});

	const posMs = $derived(posSecs * 1000 - (lyrics?.offset_ms ?? 0));
	const lines = $derived(lyrics?.lines ?? []);
	const settings = $derived(overlay.settings);

	/** Last synced line whose cue has passed by `ms` (lines arrive sorted by time). */
	function lineAt(ms: number): number {
		if (!lyrics?.synced) return -1;
		let i = -1;
		for (let j = 0; j < lines.length; j++) {
			const cue = lines[j].time_ms;
			if (cue === undefined) continue;
			if (cue > ms) break;
			i = j;
		}
		return i;
	}

	const activeIndex = $derived(lyrics?.synced ? lineAt(posMs) : -1);

	/** The few line indices the window shows, always centred on the active line. */
	const windowIndices = $derived.by((): number[] => {
		const n = lines.length;
		if (!n) return [];
		const count = settings.lines;
		const a = activeIndex;
		if (a < 0) return Array.from({ length: Math.min(count, n) }, (_, i) => i);
		if (count === 1) return [a];
		if (count === 2) return a + 1 < n ? [a, a + 1] : [Math.max(0, a - 1), a];
		let start = a - 1;
		if (start + 3 > n) start = Math.max(0, n - 3);
		return [start, start + 1, start + 2].filter((i) => i >= 0 && i < n);
	});

	/** Time span for a line swept without word timings. */
	function lineSpan(i: number): { start_ms: number; end_ms: number } {
		const cur = lines[i];
		const start = cur?.time_ms ?? 0;
		let end = cur?.end_time_ms;
		if (end === undefined && cur?.words?.length) end = cur.words[cur.words.length - 1].end_ms;
		if (end === undefined) {
			const next = lines[i + 1]?.time_ms;
			const fallback = Math.max(2500, (cur?.text.length ?? 0) * 90);
			end = next !== undefined && next > start ? next : start + fallback;
		}
		return { start_ms: start, end_ms: Math.max(end, start + 1) };
	}

	/** Dot interlude during a long instrumental gap after the active line. */
	const interlude = $derived.by(() => {
		if (!lyrics?.synced || activeIndex < 0) return false;
		const cur = lines[activeIndex];
		const next = lines[activeIndex + 1];
		if (!cur || !next || next.time_ms === undefined) return false;
		const end =
			cur.end_time_ms ??
			cur.words?.[cur.words.length - 1]?.end_ms ??
			cur.time_ms ??
			0;
		return next.time_ms - end >= 4000 && posMs >= end && posMs < next.time_ms;
	});

	// --- presentation states -------------------------------------------------------------------
	let dimmed = $state(false);
	$effect(() => {
		if (!playback.paused || !playback.now) {
			dimmed = false;
			return;
		}
		const delay = settings.pauseDelay;
		if (delay <= 0) {
			dimmed = true;
			return;
		}
		const id = setTimeout(() => (dimmed = true), delay * 1000);
		return () => clearTimeout(id);
	});

	type Stage = 'hidden' | 'idle' | 'loading' | 'instrumental' | 'none' | 'lyrics';
	const stage = $derived.by((): Stage => {
		if (!playback.now) return settings.autoHideStopped ? 'hidden' : 'idle';
		if (loading) return 'loading';
		if (lyrics?.instrumental) return settings.hideNoLyrics ? 'hidden' : 'instrumental';
		if (!lyrics || lines.length === 0) return settings.hideNoLyrics ? 'hidden' : 'none';
		return 'lyrics';
	});

	// --- transient chrome ----------------------------------------------------------------------
	let pill = $state(false);
	let pillTitle = $state('');
	let pillArtist = $state('');
	let pillTimer: ReturnType<typeof setTimeout> | undefined;
	$effect(() => {
		const now = playback.now;
		clearTimeout(pillTimer);
		if (!now) {
			pill = false;
			return;
		}
		pillTitle = now.title;
		pillArtist = now.artists;
		pill = true;
		pillTimer = setTimeout(() => (pill = false), 2400);
		return () => clearTimeout(pillTimer);
	});

	let lockToast = $state(false);
	let lockTimer: ReturnType<typeof setTimeout> | undefined;
	async function lockNow() {
		try {
			await setOverlayLocked(true);
			lockToast = true;
			clearTimeout(lockTimer);
			lockTimer = setTimeout(() => (lockToast = false), 1700);
		} catch (e) {
			console.error(e);
		}
	}
	$effect(() => {
		if (!overlay.locked) {
			clearTimeout(lockTimer);
			lockToast = false;
		}
	});

	const nextLines = $derived(LINE_ORDER[(LINE_ORDER.indexOf(settings.lines) + 1) % LINE_ORDER.length]);
	async function cycleLines() {
		try {
			await setOverlaySetting('lines', nextLines);
		} catch (e) {
			console.error(e);
		}
	}
	async function openSettings() {
		try {
			await api.overlayShowSettings();
		} catch (e) {
			console.error(e);
		}
	}
	async function closeNow() {
		try {
			await closeOverlay();
		} catch (e) {
			console.error(e);
		}
	}
</script>

<div
	data-tauri-drag-region="deep"
	class="ov-root group relative flex h-screen w-screen select-none flex-col overflow-hidden rounded-2xl text-[#F5F7FF]"
	class:ov-bg-transparent={settings.background === 'transparent'}
	class:ov-bg-blur={settings.background === 'blur'}
	class:ov-bg-solid={settings.background === 'solid'}
	class:ov-accent-gradient={settings.accent === 'gradient'}
	class:ov-accent-color={settings.accent === 'color'}
	style="{ROOT_VARS};font-family:{FONT_STACK[settings.fontFamily]}"
>
	<!-- Now-playing pill: flashes in on a track change and fades after a couple of seconds. -->
	<div
		class="ov-pill pointer-events-none absolute left-1/2 top-2 z-20 flex max-w-[86%] -translate-x-1/2 items-center gap-2 rounded-full lg-glass lg-glass-pop px-3 py-1 text-xs {pill
			? 'ov-pill-on'
			: ''}"
		aria-hidden={!pill}
	>
		<span class="ov-dot size-1.5 shrink-0 rounded-full"></span>
		<span class="truncate font-medium text-white/90">{pillTitle}</span>
		{#if pillArtist}
			<span class="truncate text-white/45">— {pillArtist}</span>
		{/if}
	</div>

	<!-- Hover toolbar: lock, line count, settings, close. Hidden while click-through. -->
	{#if !overlay.locked}
		<div
			class="absolute right-2 top-2 z-30 flex items-center gap-1 opacity-0 transition-opacity duration-200 group-hover:opacity-100 focus-within:opacity-100"
		>
			<button
				type="button"
				class="ov-btn lg-glass lg-glass-clear"
				onclick={lockNow}
				title={t('overlay.lock')}
				aria-label={t('overlay.lock')}
			>
				<HugeiconsIcon icon={LockIcon} size={14} strokeWidth={2} />
			</button>
			<button
				type="button"
				class="ov-btn lg-glass lg-glass-clear gap-1 px-2"
				onclick={cycleLines}
				title={t('overlay.cycle_lines')}
				aria-label={t('overlay.lines', { n: settings.lines })}
			>
				<HugeiconsIcon icon={TextIcon} size={14} strokeWidth={2} />
				<span class="text-[11px] font-semibold tabular-nums">{settings.lines}</span>
			</button>
			<button
				type="button"
				class="ov-btn lg-glass lg-glass-clear"
				onclick={openSettings}
				title={t('overlay.settings')}
				aria-label={t('overlay.settings')}
			>
				<HugeiconsIcon icon={Settings02Icon} size={14} strokeWidth={2} />
			</button>
			<button
				type="button"
				class="ov-btn lg-glass lg-glass-clear hover:!bg-red-500/25 hover:!text-white"
				onclick={closeNow}
				title={t('overlay.close')}
				aria-label={t('overlay.close')}
			>
				<HugeiconsIcon icon={Cancel01Icon} size={14} strokeWidth={2} />
			</button>
		</div>
	{/if}

	<!-- Lyric stage. Opacity from settings and the paused dim both live on this one element. -->
	<div
		class="ov-stage relative z-10 flex min-h-0 flex-1 flex-col items-center justify-center gap-[0.22em] px-6 text-center"
		style="font-size:{settings.fontSize}px;opacity:{((settings.opacity / 100) * (dimmed ? 0.4 : 1)).toFixed(2)}"
	>
		{#if stage === 'idle' || stage === 'instrumental' || stage === 'none'}
			<div class="flex items-center gap-2 text-[0.5em] font-medium tracking-wide text-white/45">
				<HugeiconsIcon icon={MusicNote01Icon} size={16} strokeWidth={2} />
				<span>
					{stage === 'idle'
						? t('overlay.idle')
						: stage === 'instrumental'
							? t('overlay.instrumental')
							: t('overlay.no_lyrics')}
				</span>
			</div>
		{:else if stage === 'loading'}
			<span class="ov-dots" aria-hidden="true"><i></i><i></i><i></i></span>
		{:else if stage === 'lyrics'}
			{#each windowIndices as i (i)}
				{@const line = lines[i]}
				{@const active = i === activeIndex}
				<div
					class="ov-line flex w-full flex-col items-center"
					class:ov-line-active={active}
					class:ov-line-near={!active}
					in:fade={{ duration: reduced.current ? 0 : 160 }}
					animate:flip={{ duration: reduced.current ? 0 : 240 }}
				>
					<span class="ov-text">
						{#if active && line.words?.length}
							{#each line.words as word, wi (wi)}<span class="ov-sweep" style={sweep(word, posMs)}
									>{word.text}</span
								>{/each}
						{:else if active}
							<span class="ov-sweep" style={sweep(lineSpan(i), posMs)}>{line.text}</span>
						{:else}
							{line.text}
						{/if}
					</span>
					{#if active && settings.translation && line.translation}
						<span class="ov-sub">{line.translation}</span>
					{/if}
					{#if active && settings.romanization && line.romanized}
						<span class="ov-sub ov-rom">{line.romanized}</span>
					{/if}
					{#if active && interlude}
						<span class="ov-dots" aria-hidden="true"><i></i><i></i><i></i></span>
					{/if}
				</div>
			{/each}
		{/if}
	</div>

	<!-- Lock confirmation: shown for a moment before the window becomes click-through. -->
	{#if lockToast}
		<div
			class="pointer-events-none absolute bottom-2 left-1/2 z-30 -translate-x-1/2 rounded-full lg-glass lg-glass-pop px-3 py-1 text-[11px] font-medium text-white/85"
			transition:fade={{ duration: reduced.current ? 0 : 180 }}
		>
			{t('overlay.locked_toast')}
		</div>
	{/if}
</div>

<style>
	.ov-root {
		--ov-teal: #5eead4;
		--ov-sky: #38bdf8;
		--ov-violet: #a78bfa;
		--ov-gradient: linear-gradient(90deg, var(--ov-teal), var(--ov-sky), var(--ov-violet));
		/* Overlay-local Liquid Glass tokens: the window keeps its own dark palette. */
		--ov-tint-base: color-mix(in oklab, var(--foreground) 11%, var(--background));
		--lg-tint: color-mix(in oklab, var(--ov-tint-base) 16%, transparent);
		--lg-tint-clear: color-mix(in oklab, var(--ov-tint-base) 8%, transparent);
		--lg-pop-tint: color-mix(in oklab, var(--ov-tint-base) 26%, transparent);
		--lg-tint-refract: color-mix(in oklab, var(--ov-tint-base) 9%, transparent);
		--lg-tint-thick: color-mix(in oklab, var(--ov-tint-base) 94%, var(--foreground) 2%);
		--lg-sheet-tint: color-mix(in oklab, var(--ov-tint-base) 82%, transparent);
		--lg-stage-tint: color-mix(in oklab, var(--background) 72%, transparent);
		--lg-rim-1: color-mix(in oklab, #ffffff 34%, transparent);
		--lg-rim-2: color-mix(in oklab, #ffffff 10%, transparent);
		--lg-rim-3: color-mix(in oklab, var(--ov-sky) 26%, #ffffff 16%);
		--lg-sheen-color: #ffffff;
		--lg-sheen: 0.14;
		--lg-shadow-rim: inset 0 0.5px 0 color-mix(in oklab, #ffffff 18%, transparent);
		--lg-shadow: 0 12px 30px -18px rgb(0 0 0 / 0.72), 0 2px 6px -2px rgb(0 0 0 / 0.5);
		--lg-shadow-float: 0 16px 36px -18px rgb(0 0 0 / 0.78), 0 4px 10px -4px rgb(0 0 0 / 0.55);
		--lg-shadow-pop: 0 24px 52px -22px rgb(0 0 0 / 0.86), 0 6px 16px -6px rgb(0 0 0 / 0.62);
		--lg-brightness: 0.95;
		--lg-blur: 16px;
		--lg-saturate: 165%;
	}
	.ov-bg-transparent {
		background: transparent;
	}
	.ov-bg-blur {
		background: color-mix(in oklab, var(--background) 52%, transparent);
		backdrop-filter: blur(18px) saturate(1.25);
		-webkit-backdrop-filter: blur(18px) saturate(1.25);
		box-shadow: inset 0 0 0 1px color-mix(in oklab, #ffffff 8%, transparent);
	}
	.ov-bg-solid {
		background: linear-gradient(180deg, #101729 0%, #0b1120 100%);
		box-shadow: inset 0 0 0 1px rgba(255, 255, 255, 0.07);
	}
	/* A single static aurora wash on the card backdrops: no animation, no per-frame paint. */
	.ov-bg-blur::before,
	.ov-bg-solid::before {
		content: '';
		position: absolute;
		inset: 0;
		pointer-events: none;
		background:
			radial-gradient(42% 90% at 6% 100%, color-mix(in oklab, var(--ov-teal) 16%, transparent), transparent 72%),
			radial-gradient(38% 80% at 94% 0%, color-mix(in oklab, var(--ov-violet) 15%, transparent), transparent 72%);
	}

	.ov-pill {
		opacity: 0;
		transform: translate(-50%, -6px) scale(0.96);
		transition:
			opacity 260ms ease,
			transform 320ms cubic-bezier(0.22, 1, 0.36, 1);
	}
	.ov-pill-on {
		opacity: 1;
		transform: translate(-50%, 0) scale(1);
	}
	.ov-dot {
		background-image: var(--ov-gradient);
	}
	.ov-accent-color .ov-dot {
		background-image: none;
		background-color: var(--ov-teal);
	}

	.ov-btn {
		display: inline-flex;
		height: 1.75rem;
		min-width: 1.75rem;
		cursor: pointer;
		align-items: center;
		justify-content: center;
		border-radius: 0.5rem;
		color: rgba(255, 255, 255, 0.72);
		transition:
			background-color 150ms ease,
			color 150ms ease;
	}
	.ov-btn:hover {
		background-color: color-mix(in oklab, var(--lg-tint-clear), var(--lg-sheen-color) 10%);
		color: #fff;
	}
	.ov-btn:focus-visible {
		outline: 2px solid var(--ov-sky);
		outline-offset: 1px;
	}

	.ov-stage {
		transition: opacity 420ms ease;
	}
	.ov-line {
		gap: 0.1em;
		line-height: 1.2;
		transition:
			opacity 300ms ease,
			font-size 260ms cubic-bezier(0.22, 1, 0.36, 1);
	}
	.ov-line-near {
		font-size: 0.72em;
		opacity: 0.42;
	}
	.ov-line-active {
		font-size: 1em;
		opacity: 1;
	}
	.ov-text {
		max-width: 100%;
		text-wrap: balance;
		overflow-wrap: anywhere;
		overflow: hidden;
		display: -webkit-box;
		line-clamp: 2;
		-webkit-line-clamp: 2;
		-webkit-box-orient: vertical;
		font-weight: 600;
		letter-spacing: -0.01em;
	}
	/* Sweep text: the inline background-image from `sweep()` is clipped to the glyphs. */
	.ov-sweep {
		display: inline-block;
		white-space: pre;
		background-clip: text;
		-webkit-background-clip: text;
		color: transparent;
		-webkit-text-fill-color: transparent;
	}
	.ov-accent-gradient .ov-line-active .ov-text {
		filter: drop-shadow(0 0 0.28em color-mix(in oklab, var(--ov-sky) 28%, transparent));
	}
	.ov-accent-color .ov-line-active .ov-text {
		filter: drop-shadow(0 0 0.26em color-mix(in oklab, var(--ov-teal) 24%, transparent));
	}
	.ov-sub {
		font-size: 0.46em;
		line-height: 1.35;
		font-weight: 450;
		color: rgba(245, 247, 255, 0.62);
		max-width: 100%;
		overflow-wrap: anywhere;
	}
	.ov-rom {
		font-style: italic;
		color: rgba(245, 247, 255, 0.48);
	}

	.ov-dots {
		display: inline-flex;
		align-items: center;
		gap: 0.28em;
		padding-top: 0.12em;
	}
	.ov-dots i {
		width: 0.26em;
		height: 0.26em;
		border-radius: 999px;
		background: rgba(245, 247, 255, 0.75);
		animation: ov-bounce 1.15s ease-in-out infinite;
	}
	.ov-dots i:nth-child(2) {
		animation-delay: 0.16s;
	}
	.ov-dots i:nth-child(3) {
		animation-delay: 0.32s;
	}
	.ov-accent-gradient .ov-dots i {
		background: var(--ov-gradient);
	}
	.ov-accent-color .ov-dots i {
		background: var(--ov-teal);
	}
	@keyframes ov-bounce {
		0%,
		70%,
		100% {
			transform: translateY(0);
			opacity: 0.45;
		}
		35% {
			transform: translateY(-0.22em);
			opacity: 1;
		}
	}

	@media (prefers-reduced-motion: reduce) {
		.ov-pill,
		.ov-stage,
		.ov-line,
		.ov-btn {
			transition: none;
		}
		.ov-dots i {
			animation: none;
			opacity: 0.7;
		}
	}
</style>
