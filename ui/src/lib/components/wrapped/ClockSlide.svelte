<script lang="ts">
	import type { ListeningStats, TopSong } from '$lib/api';
	import { currentLocale, t } from '$lib/i18n.svelte';
	import { tagOf } from '$lib/stats';
	import { thumb } from '$lib/thumb';
	import Kicker from './Kicker.svelte';
	import { COL, H2, formatters, plays } from './kit';

	let {
		stats,
		who,
		clock,
		weekday,
		partSongs
	}: {
		stats: ListeningStats;
		who: { part: 'morning' | 'afternoon' | 'evening' | 'night'; share: number };
		clock: number[];
		weekday: { day: number; hour: number } | null;
		partSongs: TopSong[];
	} = $props();

	const tag = $derived(tagOf(currentLocale.id));
	const k = $derived(formatters(tag));
	const peak = $derived(clock.indexOf(Math.max(...clock)));
</script>

<div
	class="relative m-auto grid w-full max-w-7xl items-center gap-16 px-24 py-20 md:grid-cols-[minmax(0,1.1fr)_minmax(0,1fr)]"
>
	<div class={COL}>
		<Kicker text={t('stats.when')} />
		<h2 class="rise mt-5 {H2}" style="--d:1;font-size:clamp(3rem,15cqi,8rem)">
			{t(`stats.persona.${who.part}`)}
		</h2>
		<p class="rise mt-3 text-[clamp(1.25rem,4.5cqi,2rem)] font-extrabold leading-snug" style="--d:2">
			{t(`recap.persona_line.${who.part}`)}
		</p>
		<!-- The hour itself, set like a clock radio. -->
		<div class="rise mt-10 flex flex-wrap items-end gap-x-5 gap-y-1" style="--d:4">
			<span
				class="odometer text-[clamp(3.5rem,14cqi,7rem)] font-bold leading-none tracking-tight"
				style="color:var(--pop)">{k.hourName(peak)}</span
			>
			<span class="mb-2 text-xs font-extrabold uppercase tracking-[0.18em] opacity-70">
				{t('recap.peak_hour')}
			</span>
		</div>
		<div class="rise mt-6 flex flex-col gap-1 text-lg font-semibold opacity-85" style="--d:5">
			<p>{t(`recap.share_line.${who.part}`, { percent: k.percent.format(who.share) })}</p>
			{#if weekday}
				<p>
					{t('recap.weekday_line', {
						day: k.fmt({ weekday: 'long' }).format(new Date(2026, 0, 4 + weekday.day))
					})}
				</p>
			{/if}
		</div>
	</div>
	{#if partSongs.length}
		<div class={COL}>
			<p class="rise text-xs font-extrabold uppercase tracking-[0.18em] opacity-70" style="--d:3">
				{t(`recap.part_songs.${who.part}`)}
			</p>
			<ol class="mt-5 flex flex-col gap-4">
				{#each partSongs as s, i (s.song.video_id)}
					<li class="slide-in flex items-center gap-4" style="--d:{5 + i}">
						<img
							src={thumb(s.song.thumbnail, 200)}
							alt=""
							draggable="false"
							class="size-[clamp(3.5rem,10vh,6rem)] shrink-0 rounded-xl object-cover shadow-[0_12px_30px_-10px_rgb(0_0_0/0.6)]"
						/>
						<div class="min-w-0 flex-1">
							<div class="truncate text-xl font-extrabold">{s.song.title}</div>
							<div class="truncate font-medium opacity-75">{s.song.artists}</div>
						</div>
						<span class="shrink-0 text-sm font-bold tabular-nums opacity-75">{plays(s.plays, k.num)}</span>
					</li>
				{/each}
			</ol>
		</div>
	{/if}
</div>
