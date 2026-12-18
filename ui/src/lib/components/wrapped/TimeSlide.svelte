<script lang="ts">
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import { Calendar03Icon, FireIcon, MusicNote01Icon } from '@hugeicons/core-free-icons';
	import type { ListeningStats } from '$lib/api';
	import { currentLocale, t } from '$lib/i18n.svelte';
	import { listened, tagOf } from '$lib/stats';
	import { backToBack, biggestDay, longestRun } from '$lib/recap';
	import RecapOdometer from '../RecapOdometer.svelte';
	import Fact from './Fact.svelte';
	import Halftone from './Halftone.svelte';
	import { formatters } from './kit';

	let {
		stats,
		since,
		until,
		run
	}: { stats: ListeningStats; since: number; until: number; run: boolean } = $props();

	const tag = $derived(tagOf(currentLocale.id));
	const k = $derived(formatters(tag));
	const minutes = $derived(Math.round(stats.secs / 60));
	const days = $derived(stats.days);
	const big = $derived(biggestDay(days));
	const streak = $derived(longestRun(days));
	// Days the year has had so far, from where counting started.
	const dayCount = $derived.by(() => {
		const from = Math.max(since, stats.firstAt ?? since) * 1000;
		const to = Math.min(until * 1000 - 1, Date.now());
		const midnight = (ms: number) => new Date(new Date(ms).toDateString()).getTime();
		return Math.round((midnight(to) - midnight(from)) / 864e5) + 1;
	});
	const topSong = $derived(stats.topSongs[0]);
	const repeats = $derived(topSong ? backToBack(stats.secs, topSong.song.duration) : 0);
</script>

<Halftone cls="-left-[8%] -top-[15%] size-[55vmin]" />
<Halftone cls="-bottom-[25%] -right-[5%] size-[65vmin]" />
<div class="relative m-auto flex w-full max-w-5xl flex-col items-center px-24 py-20 text-center">
	<p class="rise text-[clamp(1.25rem,2.4vw,2rem)] font-extrabold" style="--d:0">{t('recap.time_lead')}</p>
	<p class="odometer pop mt-4 text-[clamp(5rem,15vw,13rem)] font-bold tracking-tight" style="--d:1">
		<RecapOdometer value={minutes} {tag} run={run} />
	</p>
	<p class="rise -mt-1 text-[clamp(1.75rem,3.5vw,3rem)] font-black uppercase tracking-tight" style="--d:2">
		{k.unitWord('minute', minutes)}
	</p>
	<p class="rise mt-5 max-w-2xl text-xl font-semibold" style="--d:9">
		{repeats >= 2 && topSong
			? t('recap.time_repeat', { song: topSong.song.title, count: k.num.format(repeats) })
			: t('recap.time_hours', { hours: k.long('hour', Math.round(minutes / 60)) })}
	</p>
	<div class="mt-12 grid w-full max-w-3xl gap-4 sm:grid-cols-3">
		<Fact
			icon={Calendar03Icon}
			label={t('recap.active_days')}
			value={k.num.format(days.length)}
			detail={days.length >= dayCount
				? t('recap.every_day')
				: t('recap.active_days_of', { count: k.num.format(dayCount) })}
			d={10}
			tilt={-2}
		/>
		<Fact icon={FireIcon} label={t('recap.longest_streak')} value={k.long('day', streak)} d={11} tilt={1.5} />
		{#if big}
			<Fact
				icon={MusicNote01Icon}
				label={t('recap.biggest_day')}
				value={k.fmt({ month: 'long', day: 'numeric' }).format(big.date)}
				detail={`${listened(big.secs, tag)}. ${t('recap.biggest_day_hint')}`}
				d={12}
				tilt={-1}
			/>
		{/if}
	</div>
</div>
