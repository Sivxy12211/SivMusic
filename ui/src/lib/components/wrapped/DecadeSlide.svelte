<script lang="ts">
	import type { ListeningStats } from '$lib/api';
	import { currentLocale, t } from '$lib/i18n.svelte';
	import { listened, tagOf } from '$lib/stats';
	import { decadeLabel } from '$lib/wrapped';
	import Halftone from './Halftone.svelte';
	import Kicker from './Kicker.svelte';
	import { COL, H2, formatters } from './kit';

	let { stats }: { stats: ListeningStats } = $props();

	const tag = $derived(tagOf(currentLocale.id));
	const k = $derived(formatters(tag));
	const d = $derived(stats.topDecade);
	const span = $derived(d ? `${d.decade}–${d.decade + 9}` : '');
</script>

{#if d}
	<Halftone cls="-right-[10%] -top-[15%] size-[60vmin]" />
	<Halftone cls="-bottom-[22%] -left-[8%] size-[55vmin]" />
	<div
		class="relative m-auto grid w-full max-w-7xl items-center gap-14 px-24 py-20 md:grid-cols-[minmax(0,1fr)_auto]"
	>
		<div class={COL}>
			<Kicker text={t('wrapped.decade_kicker')} />
			<p class="rise mt-5 text-xl font-semibold opacity-80" style="--d:2">{t('wrapped.decade_lead')}</p>
			<h2 class="rise mt-2 {H2}" style="--d:3;font-size:clamp(4rem,20cqi,12rem);line-height:0.95">
				<span class="odometer inline-block" style="text-shadow:0.05em 0.05em 0 var(--pop)">
					{decadeLabel(d.decade)}
				</span>
			</h2>
			<div class="rise mt-8 flex flex-wrap gap-3" style="--d:5">
				<span
					class="rounded-full px-4 py-1.5 text-sm font-extrabold"
					style="background:var(--ink);color:var(--bg)"
				>
					{listened(d.secs, tag)}
				</span>
				<span
					class="rounded-full border-2 border-current px-4 py-1.5 text-sm font-extrabold"
				>
					{t('wrapped.decade_plays', { plays: k.num.format(d.plays) })}
				</span>
				<span
					class="rounded-full px-4 py-1.5 text-sm font-extrabold"
					style="background:var(--pop);color:var(--pop-ink)"
				>
					{t('wrapped.decade_share', { percent: k.percent.format(stats.secs ? d.secs / stats.secs : 0) })}
				</span>
			</div>
		</div>
		<div
			class="pop relative mx-auto grid size-[min(40vh,24rem)] rotate-[4deg] place-items-center rounded-[2.5rem] border-4 shadow-[0_30px_70px_-20px_rgb(0_0_0/0.5)]"
			style="--d:4;border-color:var(--ink);background:var(--pop);color:var(--pop-ink)"
		>
			<div class="px-8 text-center">
				<div class="text-xs font-black uppercase tracking-[0.22em] opacity-75">
					{t('wrapped.decade_stamp')}
				</div>
				<div class="odometer mt-3 text-[clamp(2.25rem,6vh,4rem)] font-bold leading-none">
					{span}
				</div>
			</div>
		</div>
	</div>
{/if}
