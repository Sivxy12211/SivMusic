<script lang="ts">
	import type { ListeningStats } from '$lib/api';
	import { currentLocale, t } from '$lib/i18n.svelte';
	import { listened, tagOf } from '$lib/stats';
	import Halftone from './Halftone.svelte';
	import Kicker from './Kicker.svelte';
	import { H2, formatters } from './kit';

	let { stats }: { stats: ListeningStats } = $props();

	const tag = $derived(tagOf(currentLocale.id));
	const k = $derived(formatters(tag));
	const rows = $derived([
		{
			key: 'streamed',
			label: t('wrapped.source_streamed'),
			...stats.sourceSplit.streamed,
			fill: 'var(--ink)'
		},
		{
			key: 'local',
			label: t('wrapped.source_local'),
			...stats.sourceSplit.local,
			fill: 'var(--pop)'
		},
		{
			key: 'downloaded',
			label: t('wrapped.source_downloaded'),
			...stats.sourceSplit.downloaded,
			fill: '#FFE14D'
		}
	]);
	const total = $derived(rows.reduce((sum, r) => sum + r.secs, 0));
	const width = (secs: number) => (total && secs > 0 ? Math.max(2, Math.round((secs / total) * 100)) : 0);
</script>

<Halftone cls="-right-[8%] -bottom-[15%] size-[55vmin]" />
<Halftone cls="-left-[8%] -top-[12%] size-[50vmin]" />
<div class="relative m-auto w-full max-w-5xl px-24 py-20">
	<Kicker text={t('wrapped.sources_kicker')} />
	<h2 class="rise mt-3 {H2}" style="--d:1;font-size:clamp(2.25rem,5vw,4.5rem)">
		{t('wrapped.sources_title')}
	</h2>
	<p class="rise mt-3 max-w-2xl text-lg font-semibold opacity-85" style="--d:2">
		{t('wrapped.sources_lead')}
	</p>
	<ul class="mt-10 flex flex-col gap-6">
		{#each rows as r, i (r.key)}
			<li class="rise" style="--d:{3 + i}">
				<div class="flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1">
					<span class="text-xl font-black">{r.label}</span>
					<span class="text-sm font-bold tabular-nums opacity-85">
						{listened(r.secs, tag)} · {t('wrapped.decade_plays', { plays: k.num.format(r.plays) })}
					</span>
				</div>
				<div
					class="mt-2 h-5 overflow-hidden rounded-full"
					style="background:color-mix(in srgb, var(--ink) 14%, transparent)"
				>
					<div class="h-full rounded-full" style="width:{width(r.secs)}%;background:{r.fill}"></div>
				</div>
			</li>
		{/each}
	</ul>
</div>
