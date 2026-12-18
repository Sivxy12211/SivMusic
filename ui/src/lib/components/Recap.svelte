<script lang="ts">
	// Wrapped: one calendar year of the plays counted for the stats page, told as a story of slides
	// over the whole app below the titlebar, plus share cards to take away. Opened from the Wrapped
	// hub (`/wrapped`) with a year, or from Home in December and January, where the current year is
	// assumed. Mounted by +layout behind `ui.recapOpen`.
	//
	// The shell owns what every slide shares: the year's stats, the palettes, the soundtrack, the
	// artist photos and cover fallbacks, the guessing game's state, and the share dialog. Each slide
	// is its own component under `wrapped/`, so the story's trimming rules live in one place
	// (`wrapped.ts`) and a slide can be read without the rest of the deck.
	//
	// COLOUR: each slide is a field of its own colour with its own ink, SivMusic's teal and violet
	// and a few loud friends, not the theme's: this is an event, and it should not look like a
	// settings page. Every colour is set together with the text that sits on it (`--bg` with
	// `--ink`, `--pop` with `--pop-ink`), so no theme can make a word unreadable.
	//
	// PERFORMANCE (docs/UI-PERFORMANCE.md): nothing behind the words repaints at rest except the
	// artist slide's name bands and the album slide's record, which loop as transforms of their own
	// layers, only while that slide is up, and not at all under reduced motion. Everything else is
	// an entrance that ends: the colour wipe between slides (a clip-path, 0.7 s), the pieces popping
	// in, the minutes rolling, one confetti burst.
	import { onDestroy, onMount } from 'svelte';
	import { MediaQuery } from 'svelte/reactivity';
	import { beforeNavigate } from '$app/navigation';
	import { fade } from 'svelte/transition';
	import { cubicInOut } from 'svelte/easing';
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import {
		ArrowLeft01Icon,
		ArrowRight01Icon,
		Cancel01Icon,
		Share08Icon,
		VolumeHighIcon,
		VolumeMute02Icon
	} from '@hugeicons/core-free-icons';
	import LogoMark from './LogoMark.svelte';
	import SivMusicLoader from './SivMusicLoader.svelte';
	import ErrorState from './ErrorState.svelte';
	import * as api from '$lib/api';
	import type { ListeningStats, SongItem, TopArtist, TopSong } from '$lib/api';
	import { artistPage } from '$lib/browse';
	import { thumb } from '$lib/thumb';
	import { openNewPlaylist, pageCover, playback, toast, ui } from '$lib/player.svelte';
	import { inRoom } from '$lib/lt.svelte';
	import { link } from '$lib/link.svelte';
	import { typing } from '$lib/shortcuts';
	import { windowCorners } from '$lib/win.svelte';
	import {
		RECAP_SEEN_KEY,
		byHour,
		lengthOf,
		listenerType,
		persona,
		previewAt,
		recapYear,
		yearWindow
	} from '$lib/recap';
	import { busiest } from '$lib/stats';
	import { t } from '$lib/i18n.svelte';
	import { drawCard } from '$lib/recapcard';
	import {
		cardFileName,
		isCurrentYear,
		shareTemplate,
		wrappedSlides,
		type Slide
	} from '$lib/wrapped';
	import { buildCardData } from './wrapped/card';
	import ShareDialog from './wrapped/ShareDialog.svelte';
	import IntroSlide from './wrapped/IntroSlide.svelte';
	import FirstSlide from './wrapped/FirstSlide.svelte';
	import TimeSlide from './wrapped/TimeSlide.svelte';
	import NumbersSlide from './wrapped/NumbersSlide.svelte';
	import GuessSlide from './wrapped/GuessSlide.svelte';
	import SongSlide from './wrapped/SongSlide.svelte';
	import ArtistSlide from './wrapped/ArtistSlide.svelte';
	import AlbumSlide from './wrapped/AlbumSlide.svelte';
	import DecadeSlide from './wrapped/DecadeSlide.svelte';
	import ClockSlide from './wrapped/ClockSlide.svelte';
	import TypeSlide from './wrapped/TypeSlide.svelte';
	import DiscoveriesSlide from './wrapped/DiscoveriesSlide.svelte';
	import ComparisonSlide from './wrapped/ComparisonSlide.svelte';
	import SourcesSlide from './wrapped/SourcesSlide.svelte';
	import OutroSlide from './wrapped/OutroSlide.svelte';
	import { CREAM, INK, LEMON, LIME, RED, VIOLET, type Art, type Pal } from './wrapped/kit';

	const close = () => {
		ui.recapOpen = false;
		ui.wrappedYear = null;
	};
	// A link out (a dialog's, say) lands on a page this would only hide.
	beforeNavigate(close);

	// The hub hands over a year; Home's banner in December and January opens the year it names.
	const year = ui.wrappedYear ?? recapYear() ?? new Date().getFullYear();
	const [since, until] = yearWindow(year);
	const soFar = isCurrentYear(year);
	const heading = $derived(soFar ? t('wrapped.heading_so_far', { year }) : t('wrapped.heading', { year }));

	let stats = $state.raw<ListeningStats | null>(null);
	let error = $state<string | null>(null);
	// 100 top songs: a few for the slides and the cards, all of them for the year's playlist.
	const load = () =>
		api.listeningStats(since, until, 100).then(
			(s) => ((stats = s), (error = null)),
			(e) => (error = String(e))
		);
	let view: HTMLElement;
	onMount(() => {
		load();
		// Seen it: Home's popup has nothing left to tell.
		localStorage.setItem(RECAP_SEEN_KEY, String(year));
		// Into the story, so a screen reader starts here and Tab walks its controls.
		view.focus();
	});

	// The page under this is taken out of rendering once the fade in is done (+layout), as under
	// theater mode. Mounted without a fade, there is no introend to wait for.
	$effect(() => {
		const frame = requestAnimationFrame(() => {
			if (!view.getAnimations().length) pageCover.recap = true;
		});
		return () => {
			cancelAnimationFrame(frame);
			pageCover.recap = false;
		};
	});

	const slides = $derived(stats ? wrappedSlides(stats) : []);
	let index = $state(0);
	const slide = $derived<Slide | undefined>(slides[index]);
	// Where the next slide's colour wipes in from: the side you moved toward.
	let from = '100% 50%';
	function go(i: number) {
		const to = Math.max(0, Math.min(slides.length - 1, i));
		if (to === index) return;
		from = to > index ? '100% 50%' : '0% 50%';
		index = to;
	}

	// Captured, so it runs before the app's own arrows (seek) and marks the key handled, which the
	// app's handler then leaves alone. Not while a dialog over this (share, new playlist) or a field
	// has it.
	function onKey(e: KeyboardEvent) {
		if (e.defaultPrevented || e.ctrlKey || e.metaKey || e.altKey || typing(e.target)) return;
		const owner =
			e.target instanceof HTMLElement && e.target.closest('[role=dialog],[role=alertdialog],[role=menu]');
		if (owner && owner !== view) return;
		const step = { ArrowRight: 1, PageDown: 1, ArrowLeft: -1, PageUp: -1 }[e.key];
		if (step) go(index + step);
		else if (e.key === 'Escape') close();
		else return;
		e.preventDefault();
	}

	const reduced = new MediaQuery('prefers-reduced-motion: reduce');
	/** The next slide's colour opens over the last one as a circle from the side it came from. */
	const wipe = (_: Element) => ({
		duration: reduced.current ? 0 : 700,
		easing: cubicInOut,
		css: (t: number) => `clip-path: circle(${(t * 150).toFixed(2)}% at ${from})`
	});
	/** The last slide stays put underneath until the wipe has covered it. */
	const hold = (_: Element) => ({
		duration: reduced.current ? 0 : 700,
		css: () => 'z-index: 0; pointer-events: none'
	});

	// --- Colour ---------------------------------------------------------------------------------
	type PalSlide = Exclude<Slide, 'clock'>;
	const PAL: Record<PalSlide, Pal> = {
		intro: { bg: LIME, ink: INK, pop: RED, popInk: CREAM },
		first: { bg: VIOLET, ink: CREAM, pop: LEMON, popInk: INK },
		time: { bg: '#FF7A1A', ink: INK, pop: VIOLET, popInk: CREAM },
		numbers: { bg: CREAM, ink: INK, pop: '#1F6BFF', popInk: CREAM },
		guess: { bg: INK, ink: CREAM, pop: LIME, popInk: INK },
		song: { bg: RED, ink: CREAM, pop: LIME, popInk: INK },
		artist: { bg: '#1F6BFF', ink: CREAM, pop: LEMON, popInk: INK },
		album: { bg: LEMON, ink: INK, pop: RED, popInk: CREAM },
		decade: { bg: LEMON, ink: INK, pop: VIOLET, popInk: CREAM },
		type: { bg: '#FF5CA8', ink: INK, pop: VIOLET, popInk: CREAM },
		discoveries: { bg: '#1F6BFF', ink: CREAM, pop: LEMON, popInk: INK },
		comparison: { bg: '#FF7A1A', ink: INK, pop: VIOLET, popInk: CREAM },
		sources: { bg: CREAM, ink: INK, pop: VIOLET, popInk: CREAM },
		outro: { bg: INK, ink: CREAM, pop: LIME, popInk: INK }
	};
	// The listening clock wears the sky of the part of the day it found.
	const STARS = Array.from({ length: 30 }, (_, i) => {
		const s = (1 + (i % 3) * 0.7).toFixed(1);
		return `radial-gradient(${s}px ${s}px at ${((i * 37.3) % 100).toFixed(1)}% ${((i * 61.7) % 75).toFixed(1)}%, #fff, transparent)`;
	}).join(',');
	const SKY: Record<'morning' | 'afternoon' | 'evening' | 'night', Pal> = {
		morning: {
			bg: '#FFB38A',
			ink: '#2A0E00',
			pop: RED,
			popInk: CREAM,
			sky: 'radial-gradient(circle at 86% 18%, #FFE9A8 0 9vmin, rgb(255 233 168 / 0.35) 9.5vmin 15vmin, transparent 30vmin)'
		},
		afternoon: {
			bg: '#7CD4FF',
			ink: '#06213A',
			// Red, not the lemon the dark skies use: lemon on light blue is 1.3:1.
			pop: RED,
			popInk: CREAM,
			sky: 'radial-gradient(circle at 84% 16%, #FFF3B0 0 9vmin, rgb(255 243 176 / 0.4) 9.5vmin 15vmin, transparent 28vmin)'
		},
		evening: {
			bg: '#FF6B4A',
			ink: CREAM,
			pop: LEMON,
			popInk: INK,
			sky: 'radial-gradient(circle at 50% 108%, #FFD36E 0 18vmin, transparent 18.5vmin), linear-gradient(#FF6B4A, #C2307A 62%, #5B2EFF)'
		},
		night: {
			bg: '#0B1030',
			ink: '#EAF0FF',
			pop: LEMON,
			popInk: INK,
			sky: `radial-gradient(circle at 84% 20%, #FFF4D6 0 6vmin, rgb(255 244 214 / 0.18) 6.5vmin 13vmin, transparent 24vmin), ${STARS}`
		}
	};
	const palOf = (s: Slide): Pal => (s === 'clock' ? SKY[who?.part ?? 'night'] : PAL[s]);
	const paint = (p: Pal) =>
		`--bg:${p.bg};--ink:${p.ink};--pop:${p.pop};--pop-ink:${p.popInk};color:${p.ink};background-color:${p.bg};background-image:${p.sky ?? 'none'}`;
	const pal = $derived(slide ? palOf(slide) : PAL.intro);

	// --- Numbers --------------------------------------------------------------------------------
	const who = $derived(stats ? persona(stats.hours) : null);
	const topSong = $derived(stats?.topSongs[0]);
	const clock = $derived(stats ? byHour(stats.hours) : []);
	const weekday = $derived(stats ? busiest(stats.hours) : null);
	const topSongs = $derived(stats?.topSongs.map((s) => s.song) ?? []);
	const playlistName = $derived(t('recap.playlist_name', { year }));
	const hundredName = $derived(t('wrapped.playlist_100_name', { year }));
	const kind = $derived(
		stats
			? listenerType({
					secs: stats.secs,
					plays: stats.plays,
					songs: stats.songs,
					topArtistSecs: stats.topArtists[0]?.secs ?? 0,
					topSongPlays: topSong?.plays ?? 0
				})
			: 'curator'
	);

	// The songs of that part of the day, for the listening clock.
	let partSongs = $state.raw<TopSong[]>([]);
	$effect(() => {
		const part = who;
		if (!part) return;
		api.recapHourSongs(since, until, part.from, part.to).then(
			(s) => (partSongs = s),
			() => {}
		);
	});

	// The top song's year day by day, GitHub's contribution grid, when it came back on enough days.
	let songDays = $state.raw<[string, number][]>([]);
	$effect(() => {
		const id = topSong?.song.video_id;
		if (id) api.recapSongDays(id, since, until).then((d) => (songDays = d), () => {});
	});

	// The minutes roll once their slide is up: the strip has to be drawn at zero first.
	let rolled = $state(false);
	$effect(() => {
		if (slide !== 'time') return;
		let frame = requestAnimationFrame(() => (frame = requestAnimationFrame(() => (rolled = true))));
		return () => {
			cancelAnimationFrame(frame);
			rolled = false;
		};
	});

	// The guessing game: the top three in an order fixed for this opening.
	const order = [0, 1, 2].sort(() => Math.random() - 0.5);
	const choices = $derived<SongItem[]>(
		stats && stats.topSongs.length >= 3 ? order.map((i) => stats!.topSongs[i].song) : []
	);
	let picked = $state<number | null>(null);

	// Artist photos only live on their pages: five at most, through the stats page's cache.
	let photos = $state<Record<string, string>>({});
	let failed = $state<Record<string, boolean>>({});
	$effect(() => {
		for (const { id } of stats?.topArtists.slice(0, 5) ?? []) {
			if (!id?.startsWith('UC')) continue;
			artistPage(id).then((p) => {
				const src = p?.avatar ?? p?.thumbnail;
				if (src) photos = { ...photos, [id]: src };
			});
		}
	});
	// A big cover may not exist at 800px (a video's maxres file, a size the CDN refuses): step down
	// to 400, then to the logo.
	let small = $state<Record<string, boolean>>({});
	const coverFailed = (src: string) => {
		if (small[src]) failed = { ...failed, [src]: true };
		else small = { ...small, [src]: true };
	};
	const fail = (src: string) => (failed = { ...failed, [src]: true });
	const artistArt = (a: TopArtist) =>
		[a.id ? photos[a.id] : undefined, a.thumbnail].find((s) => s && !failed[s]) ?? undefined;
	const art = $derived<Art>({ failed, small, photos, coverFailed, fail, artistArt });

	// --- The year's playlist and its 100-song sibling -------------------------------------------
	let localNames = $state<string[]>([]);
	const loadLocal = () =>
		api.getLocalPlaylists().then(
			(ps) => (localNames = ps.map((p) => p.title)),
			() => {}
		);
	onMount(loadLocal);
	// The create dialog has no callback; re-read when the last slide comes up again.
	$effect(() => {
		if (slide === 'outro') loadLocal();
	});
	const hasHundred = $derived(localNames.includes(hundredName));
	const makeHundred = () =>
		openNewPlaylist(stats?.topSongs.slice(0, 100).map((s) => s.song) ?? [], hundredName);

	// --- Soundtrack ---------------------------------------------------------------------------
	// Each slide plays its own song on a preview player (`preview.rs`): the queue, the stats, the
	// scrobbles and YouTube's history never see it. What was playing is paused for it and resumed
	// after. Not in a Listen Together room or as a phone's remote, where pausing would pause the
	// room or the phone.
	const canPlay = $derived(!inRoom() && !link.remote);
	let sound = $state(!inRoom() && !link.remote);
	let previewing: string | null = null;
	let pausedMain = false;
	/** Bumped by every start and stop: a start that has been overtaken does nothing more. */
	let ask = 0;
	/** An artist's song: by channel where the song links one, else by the whole credit. */
	const byArtist = (s: SongItem, a: TopArtist) => {
		const linked = s.artist_runs?.filter((r) => r.id) ?? [];
		if (a.id && linked.length) return linked.some((r) => r.id === a.id);
		const name = a.name.toLowerCase();
		return (
			s.artists.toLowerCase() === name ||
			!!s.artist_runs?.some((r) => r.text.trim().toLowerCase() === name)
		);
	};
	/** The song a slide plays; `undefined` keeps the one already playing. The guessing game keeps
	 *  the last one, so it never gives the answer away. */
	const soundtrack = $derived.by<SongItem | undefined>(() => {
		if (!stats || !slide) return undefined;
		const top = stats.topSongs;
		if (slide === 'intro' || slide === 'first') return stats.firstSong?.song ?? top[1]?.song;
		if (slide === 'song' || slide === 'outro') return top[0]?.song;
		if (slide === 'artist') {
			const a = stats.topArtists[0];
			return a && top.find((s) => byArtist(s.song, a))?.song;
		}
		if (slide === 'album') return top.find((s) => s.song.album_id === stats!.topAlbums[0]?.id)?.song;
		if (slide === 'clock') return partSongs[0]?.song;
		return undefined;
	});
	async function startSong(song: SongItem) {
		const mine = ++ask;
		previewing = song.video_id;
		if (!pausedMain && playback.now && !playback.paused) {
			try {
				await api.togglePause();
				pausedMain = true;
			} catch {
				// The music we'd pause is still playing: don't play over it.
				if (mine === ask) previewing = null;
				return;
			}
		}
		if (mine !== ask) return;
		try {
			await api.previewPlay(
				song.video_id,
				!!song.is_upload,
				lengthOf(song.duration),
				previewAt(song.duration)
			);
		} catch (e) {
			console.warn('wrapped soundtrack', e);
			if (mine === ask) stopSound();
		}
	}
	function stopSound() {
		ask++;
		previewing = null;
		api.previewStop().catch(() => {});
		if (pausedMain) {
			pausedMain = false;
			api.togglePause().catch(() => {});
		}
	}
	$effect(() => {
		if (!canPlay && sound) {
			sound = false;
			stopSound();
		}
	});
	// A beat after the slide lands, so flicking through doesn't start a song per slide.
	$effect(() => {
		const song = soundtrack;
		if (!sound || !canPlay || !song || song.video_id === previewing) return;
		const timer = setTimeout(() => startSong(song), 350);
		return () => clearTimeout(timer);
	});
	// Someone started the main player again (Space, a media key): their music wins.
	let wasPaused = playback.paused;
	$effect(() => {
		const paused = playback.paused;
		if (wasPaused && !paused && previewing) {
			ask++;
			pausedMain = false;
			sound = false;
			previewing = null;
			api.previewStop().catch(() => {});
		}
		wasPaused = paused;
	});
	function toggleSound() {
		sound = !sound;
		if (!sound) stopSound();
	}
	let alive = true;
	onDestroy(() => (alive = false));
	// Starts at the app's own level; moving it changes only the soundtrack's.
	let volume = $state(Math.round(playback.volume));
	function setVolume(v: number) {
		volume = v;
		api.previewVolume(v).catch(() => {});
	}
	onDestroy(stopSound);

	// --- Sharing --------------------------------------------------------------------------------
	let shareOpen = $state(false);
	const shareable = $derived(slide ? shareTemplate(slide) : null);
	$effect(() => {
		if (!shareable && shareOpen) shareOpen = false;
	});

	// The outro's cover card, drawn once when the last slide first comes up.
	let card = $state<{ png: Uint8Array; url: string } | null>(null);
	let cardFailed = $state(false);
	let drawing = false;
	$effect(() => {
		if (slide !== 'outro' || card || cardFailed || drawing || !stats) return;
		drawing = true;
		drawCard(buildCardData(stats, year, soFar, t(`recap.types.${kind}.name`)), {
			template: 'cover',
			format: 'story'
		})
			.then((png) => {
				if (!alive) return;
				card = { png, url: URL.createObjectURL(new Blob([png as BlobPart], { type: 'image/png' })) };
			})
			.catch((e) => {
				console.error('wrapped card failed', e);
				cardFailed = true;
			})
			.finally(() => (drawing = false));
	});
	$effect(() => () => {
		if (card) URL.revokeObjectURL(card.url);
	});

	let busy = $state(false);
	async function saveCard() {
		if (!card || busy) return;
		busy = true;
		try {
			if (await api.saveRecapCard(card.png, cardFileName('cover', year, 'story')))
				toast.success(t('recap.saved'));
		} catch (e) {
			toast.error(String(e));
		} finally {
			busy = false;
		}
	}
</script>

<svelte:window onkeydowncapture={onKey} />

<!-- Below the titlebar, which keeps the window's controls and its drag area (it sits at z-50 and
     drew over a full-window version of this). z-40: under dialogs and toasts, so the share dialog,
     the new-playlist dialog and the save toast land on top. -->
<div
	bind:this={view}
	transition:fade={{ duration: 220 }}
	onintroend={() => (pageCover.recap = true)}
	onoutrostart={() => (pageCover.recap = false)}
	class="recap fixed inset-x-0 bottom-0 top-10 z-40 overflow-hidden outline-none {windowCorners()
		? 'rounded-b-[12px]'
		: ''}"
	style={paint(pal)}
	tabindex="-1"
	role="dialog"
	aria-modal="true"
	aria-label={heading}
>
	{#if error && !stats}
		<div class="flex h-full bg-background text-foreground">
			<div class="m-auto"><ErrorState message={error} onRetry={load} /></div>
		</div>
	{:else if !stats}
		<div class="flex h-full"><SivMusicLoader class="m-auto size-12" /></div>
	{:else if !slides.length}
		<div class="rise flex h-full flex-col items-center justify-center gap-4 px-10 text-center">
			<LogoMark class="size-16" />
			<h2 class="text-4xl font-black tracking-tight">{t('recap.empty_title')}</h2>
			<p class="max-w-md text-lg font-medium opacity-80">{t('recap.empty', { year })}</p>
		</div>
	{:else}
		{#key slide}
			{@const p = palOf(slide!)}
			<section in:wipe out:hold class="absolute inset-0 z-[1] flex overflow-y-auto" style={paint(p)}>
				{#if slide === 'intro'}
					<IntroSlide {stats} {year} onStart={() => go(1)} />
				{:else if slide === 'first' && stats.firstSong}
					<FirstSlide {stats} {art} />
				{:else if slide === 'time'}
					<TimeSlide {stats} {since} {until} run={rolled || reduced.current} />
				{:else if slide === 'numbers'}
					<NumbersSlide {stats} />
				{:else if slide === 'guess'}
					<GuessSlide
						{topSong}
						{choices}
						{picked}
						onPick={(i) => (picked = i)}
						onNext={() => go(index + 1)}
					/>
				{:else if slide === 'song' && topSong}
					<SongSlide {stats} {art} {topSong} {songDays} {until} />
				{:else if slide === 'artist'}
					<ArtistSlide {stats} {art} />
				{:else if slide === 'album'}
					<AlbumSlide {stats} {art} />
				{:else if slide === 'decade'}
					<DecadeSlide {stats} />
				{:else if slide === 'clock' && who}
					<ClockSlide {stats} {who} {clock} {weekday} {partSongs} />
				{:else if slide === 'type'}
					<TypeSlide {stats} />
				{:else if slide === 'discoveries'}
					<DiscoveriesSlide {stats} />
				{:else if slide === 'comparison'}
					<ComparisonSlide {stats} {year} />
				{:else if slide === 'sources'}
					<SourcesSlide {stats} />
				{:else if slide === 'outro'}
					<OutroSlide
						{stats}
						{year}
						{soFar}
						{card}
						{cardFailed}
						{hasHundred}
						onShare={() => (shareOpen = true)}
						onSave={saveCard}
						onPlaylist={() => openNewPlaylist(topSongs, playlistName)}
						onPlay={() => api.playPlaylist(topSongs, 0, undefined, playlistName)}
						onMakeHundred={makeHundred}
						onAgain={() => ((picked = null), go(0))}
					/>
				{/if}
			</section>
		{/key}

		{#each [-1, 1] as dir (dir)}
			<button
				type="button"
				class="absolute top-1/2 z-20 grid size-12 -translate-y-1/2 cursor-pointer place-items-center rounded-full bg-current/10 transition-colors hover:bg-current/20 {dir <
				0
					? 'left-5'
					: 'right-5'} {(dir < 0 ? index === 0 : index === slides.length - 1) ? 'invisible' : ''}"
				style="color:{pal.ink}"
				aria-label={dir < 0 ? t('recap.previous') : t('recap.next')}
				onclick={() => go(index + dir)}
			>
				<HugeiconsIcon icon={dir < 0 ? ArrowLeft01Icon : ArrowRight01Icon} class="size-6" />
			</button>
		{/each}
	{/if}
	<!-- === Chrome, in the current slide's ink: here in every state, so the way out is too. === -->
	<header
		class="absolute inset-x-0 top-0 z-20 flex h-14 items-center gap-4 px-5"
		style="color:{error && !stats ? 'var(--foreground)' : pal.ink}"
	>
		<div class="flex shrink-0 items-center gap-2 text-sm font-extrabold">
			<LogoMark class="size-5" />{heading}
		</div>
		<nav class="flex min-w-0 flex-1 gap-1.5">
			{#each slides as s, i (s)}
				<button
					type="button"
					class="group flex-1 cursor-pointer py-2"
					aria-label={t('recap.go_to', { n: i + 1 })}
					aria-current={i === index ? 'step' : undefined}
					onclick={() => go(i)}
				>
					<span
						class="block h-1.5 rounded-full transition-colors {i <= index
							? 'bg-current'
							: 'bg-current/25 group-hover:bg-current/45'}"
					></span>
				</button>
			{/each}
		</nav>
		{#if stats && shareable}
			<button
				type="button"
				onclick={() => (shareOpen = true)}
				class="grid size-10 shrink-0 cursor-pointer place-items-center rounded-full transition-colors hover:bg-current/15"
				title={t('wrapped.share')}
				aria-label={t('wrapped.share')}
			>
				<HugeiconsIcon icon={Share08Icon} class="size-5" />
			</button>
		{/if}
		{#if canPlay}
			<!-- The soundtrack's own level, shown while the pointer is over the speaker or the
			     slider has focus. Always mounted and its width kept (docs/UI-PERFORMANCE.md:
			     nothing is inserted under the pointer), so the speaker never moves. -->
			<div class="group/vol flex shrink-0 items-center gap-1">
				<input
					type="range"
					class="range w-24 opacity-0 transition-opacity group-hover/vol:shown group-focus-within/vol:shown"
					style="--pct:{volume}%;--primary:{pal.ink};--muted:color-mix(in oklab, {pal.ink} 25%, transparent)"
					min="0"
					max="100"
					value={volume}
					oninput={(e) => setVolume(Number(e.currentTarget.value))}
					aria-label={t('recap.volume')}
				/>
				<button
					type="button"
					onclick={toggleSound}
					class="grid size-10 shrink-0 cursor-pointer place-items-center rounded-full transition-colors hover:bg-current/15"
					title={sound ? t('recap.sound_off') : t('recap.sound_on')}
					aria-label={sound ? t('recap.sound_off') : t('recap.sound_on')}
					aria-pressed={sound}
				>
					<!-- altIcon/showAlt, not a ternary: `icon` is read once at mount. -->
					<HugeiconsIcon icon={VolumeHighIcon} altIcon={VolumeMute02Icon} showAlt={!sound} class="size-5" />
				</button>
			</div>
		{/if}
		<button
			type="button"
			onclick={close}
			class="grid size-10 shrink-0 cursor-pointer place-items-center rounded-full transition-colors hover:bg-current/15"
			title="{t('recap.close')} (Esc)"
			aria-label={t('recap.close')}
		>
			<HugeiconsIcon icon={Cancel01Icon} class="size-5" />
		</button>
	</header>
</div>

{#if stats}
	<ShareDialog
		bind:open={shareOpen}
		{stats}
		{year}
		{soFar}
		template={shareable ?? 'cover'}
		badge={t(`recap.types.${kind}.name`)}
	/>
{/if}

<style>
	/* Wrapped's own type: a poster face, whatever the theme sets. Montserrat ships with the app. */
	.recap {
		font-family: 'Montserrat Variable', ui-sans-serif, system-ui, sans-serif;
	}
	.recap :global(.odometer) {
		font-family: 'Oxanium Variable', 'Montserrat Variable', ui-sans-serif, sans-serif;
	}
	.recap :global(.halftone) {
		background-image: radial-gradient(var(--ink) 1.4px, transparent 1.6px);
		background-size: 16px 16px;
		opacity: 0.16;
		mask-image: radial-gradient(closest-side, #000, transparent);
	}
	.recap :global(.rays) {
		background-image: repeating-conic-gradient(var(--ink) 0 5deg, transparent 5deg 15deg);
		opacity: 0.14;
		mask-image: radial-gradient(closest-side, #000 20%, transparent);
	}

	/* --- Entrances, each once. Global inside the view: the slides' own classes share them.
	   `translate`, `scale` and `rotate` are animated as their own properties, so a piece with a
	   resting tilt keeps it. `--d` is the order the pieces arrive in. --- */
	.recap :global(:is(.rise, .pop, .slap, .drop, .slide-in, .spin-in)) {
		animation-duration: 650ms;
		animation-timing-function: cubic-bezier(0.2, 0.8, 0.2, 1);
		animation-fill-mode: both;
		animation-delay: calc(var(--d, 0) * 80ms);
	}
	.recap :global(.rise) {
		animation-name: recap-rise;
	}
	.recap :global(.pop) {
		animation-name: recap-pop;
		animation-timing-function: cubic-bezier(0.3, 1.5, 0.5, 1);
	}
	.recap :global(.slap) {
		animation-name: recap-slap;
		animation-timing-function: cubic-bezier(0.3, 1.4, 0.5, 1);
		animation-duration: 450ms;
	}
	.recap :global(.drop) {
		animation-name: recap-drop;
		animation-timing-function: cubic-bezier(0.3, 1.45, 0.5, 1);
		animation-duration: 800ms;
	}
	.recap :global(.slide-in) {
		animation-name: recap-slide-in;
	}
	.recap :global(.spin-in) {
		animation-name: recap-spin-in;
		animation-timing-function: cubic-bezier(0.25, 1.3, 0.5, 1);
		animation-duration: 900ms;
	}
	.recap :global(.shake) {
		animation: recap-shake 420ms ease-in-out;
	}
	@keyframes -global-recap-rise {
		from {
			opacity: 0;
			translate: 0 1.5rem;
		}
	}
	@keyframes -global-recap-pop {
		from {
			opacity: 0;
			scale: 0.5;
		}
	}
	@keyframes -global-recap-slap {
		from {
			opacity: 0;
			scale: 2.2;
		}
	}
	@keyframes -global-recap-drop {
		from {
			opacity: 0;
			translate: 0 -0.6em;
		}
	}
	@keyframes -global-recap-slide-in {
		from {
			opacity: 0;
			translate: 3rem 0;
		}
	}
	@keyframes -global-recap-spin-in {
		from {
			opacity: 0;
			scale: 0.3;
			rotate: -200deg;
		}
	}
	@keyframes -global-recap-shake {
		25% {
			translate: -10px 0;
		}
		50% {
			translate: 8px 0;
		}
		75% {
			translate: -5px 0;
		}
	}

	/* --- The two loops, each only while its slide is up. --- */
	.recap :global(.marquee) {
		animation: recap-marquee 40s linear infinite;
	}
	.recap :global(.marquee.back) {
		animation-direction: reverse;
	}
	@keyframes -global-recap-marquee {
		to {
			translate: -50% 0;
		}
	}
	.recap :global(.record) {
		background:
			conic-gradient(
				from 30deg,
				transparent 0 10%,
				rgb(255 255 255 / 0.1) 15%,
				transparent 20% 60%,
				rgb(255 255 255 / 0.1) 65%,
				transparent 70%
			),
			radial-gradient(circle closest-side, transparent 0 34%, #0b0b0b 34.5% 39%, transparent 39.5%),
			repeating-radial-gradient(circle, #141414 0 1.5px, #232323 2px 3.5px);
	}
	.recap :global(.record-out) {
		animation: recap-record-out 1s cubic-bezier(0.2, 0.8, 0.2, 1) 350ms both;
	}
	.recap :global(.spin) {
		animation: recap-spin 4s linear infinite;
	}
	@keyframes -global-recap-record-out {
		from {
			translate: -32% 0;
		}
	}
	@keyframes -global-recap-spin {
		to {
			rotate: 360deg;
		}
	}

	@media (prefers-reduced-motion: reduce) {
		.recap :global(:is(.rise, .pop, .slap, .drop, .slide-in, .spin-in, .shake, .marquee, .record-out, .spin)) {
			animation: none;
		}
	}
</style>
