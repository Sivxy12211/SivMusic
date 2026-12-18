<script lang="ts">
	import type { ListeningStats } from '$lib/api';
	import { currentLocale, t } from '$lib/i18n.svelte';
	import { listened, tagOf } from '$lib/stats';
	import { yearDelta } from '$lib/wrapped';
	import Halftone from './Halftone.svelte';
	import Kicker from './Kicker.svelte';
	import { COL, H2, formatters } from './kit';

	let { stats, year }: { stats: ListeningStats; year: number } = $props();

	const tag = $derived(tagOf(currentLocale.id));
	const k = $derived(formatters(tag));
	const prev = $derived(year - 1);
	const delta = $derived(yearDelta(stats) ?? 0);
	const max = $derived(Math.max(stats.secs, stats.prevYearSecs, 1));
	const pct = (secs: number) => Math.max(4, Math.round((secs / max) * 100));
	const bars = $derived([
		{ label: String(year), secs: stats.secs, text: listened(stats.secs, tag), now: true },
		{ label: String(prev), secs: stats.prevYearSecs, text: listened(stats.prevYearSecs, tag), now: false }
	]);
</script>

<Halftone cls="-right-[8%] -top-[12%] size-[55vmin]" />
<Halftone cls="-bottom-[22%] -left-[8%] size-[50vmin]" />
<div
	class="relative m-auto grid w-full max-w-7xl items-center gap-14 px-24 py-20 md:grid-cols-[minmax(0,1fr)_auto]"
>
	<div class={COL}>
		<Kicker text={t('wrapped.comparison_kicker', { year: prev })} />
		<h2 class="rise mt-4 {H2}" style="--d:1;font-size:clamp(2.5rem,7cqi,5.5rem)">
			{t('wrapped.comparison_title', { year })}
		</h2>
		<p class="rise mt-4 max-w-xl text-xl font-semibold opacity-90" style="--d:2">
			{delta >= 0
				? t('wrapped.comparison_up', { delta: k.percent.format(Math.abs(delta) / 100), year: prev })
				: t('wrapped.comparison_down', { delta: k.percent.format(Math.abs(delta) / 100), year: prev })}
		</p>
		<span
			class="rise mt-7 inline-flex rounded-full px-5 py-2 text-3xl font-black tabular-nums"
			style="--d:3;background:var(--pop);color:var(--pop-ink)"
		>
			{k.signed.format(delta / 100)}
		</span>
	</div>
	<div class="rise flex h-[min(48vh,26rem)] items-end justify-center gap-8" style="--d:3">
		{#each bars as b (b.label)}
			<div class="flex h-full flex-col items-center justify-end gap-3">
				<span class="text-center text-sm font-extrabold">{b.text}</span>
				<div
					class="w-[clamp(5rem,12vw,8.5rem)] rounded-t-2xl"
					style="height:{pct(b.secs)}%;background:{b.now
						? 'var(--pop)'
						: 'color-mix(in srgb, var(--ink) 28%, transparent)'}"
				></div>
				<span class="odometer text-2xl font-bold">{b.label}</span>
			</div>
		{/each}
	</div>
</div>
