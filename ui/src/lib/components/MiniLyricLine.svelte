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
