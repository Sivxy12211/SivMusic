<script lang="ts">
	import type { ListeningStats, TopSong } from '$lib/api';
	import { currentLocale, t } from '$lib/i18n.svelte';
	import { heat, listened, tagOf } from '$lib/stats';
	import { SONG_DAYS_MIN, heatWeeks, longestRun } from '$lib/recap';
	import { thumb } from '$lib/thumb';
	import Cover from './Cover.svelte';
	import Kicker from './Kicker.svelte';
	import Sticker from './Sticker.svelte';
	import { COL, H2, fit, formatters, plays, type Art } from './kit';

	let {
		stats,
		art,
		topSong,
		songDays,
		until
	}: {
		stats: ListeningStats;
		art: Art;
		topSong: TopSong;
		songDays: [string, number][];
		until: number;
	} = $props();

	const tag = $derived(tagOf(currentLocale.id));
	const k = $derived(formatters(tag));
	// Its year day by day, GitHub's grid, from the first day the year has a play to today or 31 Dec.
	const songGrid = $derived.by(() => {
		const days = stats.days;
		if (songDays.length < SONG_DAYS_MIN || !days.length) return null;
		const to = new Date(Math.min(until * 1000 - 1, Date.now()));
		return {
			weeks: heatWeeks(songDays, new Date(`${days[0][0]}T00:00`), to),
			max: Math.max(...songDays.map(([, n]) => n)),
			run: longestRun(songDays)
		};
	});
	/** The grid's five shades by `heat`. */
	const SHADES = [
		'color-mix(in srgb, #000 18%, var(--bg))',
		...[35, 60, 80, 100].map((p) => `color-mix(in srgb, var(--pop) ${p}%, var(--ink))`)
	];
</script>

<div
	class="relative m-auto grid w-full max-w-7xl items-center gap-14 px-24 py-20 md:grid-cols-[auto_minmax(0,1fr)]"
>
	<div class="relative mx-auto">
		<!-- Sun rays behind the song: painted, still. -->
		<div class="rays pointer-events-none absolute -inset-[45%] -z-10" aria-hidden="true"></div>
		<div class="spin-in" style="--d:3">
			<Cover src={topSong.song.thumbnail} {art} cls="size-[min(46vh,30rem)]" />
		</div>
		<Sticker
			text="#1"
			cls="-left-[9%] -top-[9%] size-[min(15vh,7.5rem)] rotate-[-12deg] text-[clamp(1.75rem,4.5vh,2.75rem)]"
			d={7}
		/>
	</div>
	<div class={COL}>
		<Kicker text={t('recap.song_kicker')} d={1} />
		<p class="rise mt-5 text-xl font-semibold opacity-85" style="--d:2">{t('recap.song_lead')}</p>
		<h2 class="rise mt-2 line-clamp-3 {H2}" style="--d:4;{fit(topSong.song.title)}">{topSong.song.title}</h2>
		<p class="rise mt-3 truncate text-xl font-semibold opacity-85" style="--d:5">{topSong.song.artists}</p>
		<p
			class="rise mt-5 inline-flex rounded-full px-4 py-1.5 text-sm font-extrabold"
			style="--d:6;background:var(--ink);color:var(--bg)"
		>
			{t('recap.song_fact', { plays: plays(topSong.plays, k.num), time: listened(topSong.secs, tag) })}
		</p>
		{#if songGrid}
			{@const cols = `repeat(${songGrid.weeks.length},minmax(0,1fr))`}
			<div class="rise mt-8" style="--d:7">
				<p class="text-xs font-extrabold uppercase tracking-[0.18em] opacity-75">{t('recap.song_grid')}</p>
				<!-- 22px a week at most, so a short history doesn't blow up into big squares. -->
				<div class="mt-3 max-w-full" style="width:{songGrid.weeks.length * 22}px" aria-hidden="true">
					<div class="grid gap-x-[3px] text-[11px] font-bold opacity-75" style="grid-template-columns:{cols}">
						{#each songGrid.weeks as w, i (i)}
							<span class="h-4 whitespace-nowrap">{w.month ? k.fmt({ month: 'short' }).format(w.month) : ''}</span>
						{/each}
					</div>
					<div
						class="mt-1 grid grid-flow-col gap-[3px]"
						style="grid-template-rows:repeat(7,auto);grid-auto-columns:minmax(0,1fr)"
					>
						{#each songGrid.weeks as w, i (i)}
							{#each w.days as n, d (d)}
								<span
									class="aspect-square rounded-[3px]"
									style={n === null ? undefined : `background:${SHADES[heat(n, songGrid.max)]}`}
								></span>
							{/each}
						{/each}
					</div>
				</div>
				<p class="mt-3 flex flex-wrap gap-x-3 text-sm font-bold">
					<span>{t('recap.song_days', { days: k.long('day', songDays.length) })}</span>
					{#if songGrid.run > 1}
						<span class="opacity-75">{t('recap.song_streak', { days: k.long('day', songGrid.run) })}</span>
					{/if}
				</p>
			</div>
		{/if}
		<p class="rise mt-8 text-xs font-extrabold uppercase tracking-[0.18em] opacity-75" style="--d:8">
			{t('recap.runners_up')}
		</p>
		<ol class="mt-3 flex flex-col gap-2.5">
			{#each stats.topSongs.slice(1, 5) as s, i (s.song.video_id)}
				<li class="slide-in flex items-center gap-4" style="--d:{9 + i}">
					<span
						class="grid size-8 shrink-0 place-items-center rounded-full text-sm font-black tabular-nums"
						style="background:var(--pop);color:var(--pop-ink)">{i + 2}</span
					>
					<img src={thumb(s.song.thumbnail, 120)} alt="" draggable="false" class="size-12 shrink-0 rounded-md object-cover" />
					<div class="min-w-0 flex-1">
						<div class="truncate font-bold">{s.song.title}</div>
						<div class="truncate text-sm font-medium opacity-75">{s.song.artists}</div>
					</div>
					<span class="shrink-0 text-sm font-bold tabular-nums opacity-80">{plays(s.plays, k.num)}</span>
				</li>
			{/each}
		</ol>
	</div>
</div>
