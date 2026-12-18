<script lang="ts">
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import { ArrowRight01Icon } from '@hugeicons/core-free-icons';
	import type { ListeningStats } from '$lib/api';
	import { currentLocale, t } from '$lib/i18n.svelte';
	import { tagOf } from '$lib/stats';
	import { yearWindow } from '$lib/recap';
	import { thumb } from '$lib/thumb';
	import Halftone from './Halftone.svelte';
	import Kicker from './Kicker.svelte';
	import Sticker from './Sticker.svelte';
	import { BTN, formatters } from './kit';

	let { stats, year, onStart }: { stats: ListeningStats; year: number; onStart: () => void } =
		$props();

	const tag = $derived(tagOf(currentLocale.id));
	const k = $derived(formatters(tag));
	const span = $derived(yearWindow(year));
	const now = Date.now() / 1000;
	// The history may start inside the year: plays were only kept for good from 1.3.0 on.
	const partial = $derived(stats.firstAt != null && stats.firstAt > span[0]);
	const soFar = $derived(now >= span[0] && now < span[1]);
	const covers = $derived(
		[...new Set(stats.topSongs.map((s) => s.song.thumbnail).filter(Boolean))].slice(0, 5)
	);
	const SPOTS = [
		'left-[20%] top-[16%] z-50 w-[58%] rotate-[-4deg]',
		'left-[-2%] top-[0%] z-40 w-[42%] rotate-[-13deg]',
		'right-[-4%] top-[4%] z-30 w-[40%] rotate-[11deg]',
		'bottom-[-2%] left-[2%] z-20 w-[38%] rotate-[9deg]',
		'bottom-[-4%] right-[0%] z-10 w-[42%] rotate-[-8deg]'
	];
</script>

<Halftone cls="-right-[5%] -top-[10%] size-[60vmin]" />
<Halftone cls="-bottom-[20%] -left-[10%] size-[50vmin]" />
<div
	class="relative m-auto grid w-full max-w-6xl items-center gap-12 px-24 py-20 md:grid-cols-[minmax(0,1fr)_auto]"
>
	<!-- A size container, so the year is set to the width its column has. -->
	<div class="[container-type:inline-size]">
		<Kicker text={t('recap.intro_kicker')} />
		<h1
			class="mt-4 flex text-[min(15rem,36cqi)] font-black leading-[0.85] tracking-[-0.05em] tabular-nums"
			style="text-shadow:0.05em 0.05em 0 var(--pop)"
			aria-label={String(year)}
		>
			{#each String(year) as ch, i (i)}
				<span class="drop inline-block" style="--d:{1 + i}" aria-hidden="true">{ch}</span>
			{/each}
		</h1>
		{#if soFar}
			<p class="rise mt-4 inline-flex rounded-full px-3.5 py-1 text-sm font-extrabold uppercase tracking-[0.14em]" style="--d:5;background:var(--ink);color:var(--bg)">
				{t('wrapped.so_far')}
			</p>
		{/if}
		<p class="rise mt-4 text-[clamp(1.5rem,2.6vw,2.25rem)] font-extrabold leading-tight" style="--d:5">
			{t('recap.intro_title')}
		</p>
		{#if partial}
			<p class="rise mt-3 max-w-md font-medium opacity-75" style="--d:6">
				{t('recap.intro_partial', {
					date: k.fmt({ dateStyle: 'long' }).format(new Date(stats.firstAt! * 1000))
				})}
			</p>
		{/if}
		<button
			type="button"
			class="rise mt-8 {BTN}"
			style="--d:7;background:var(--ink);color:var(--bg)"
			onclick={onStart}
		>
			{t('recap.start')}<HugeiconsIcon icon={ArrowRight01Icon} class="size-5" />
		</button>
	</div>
	<!-- The year's top covers as polaroids taped to the page. -->
	<div class="relative mx-auto size-[min(52vh,28rem)]" aria-hidden="true">
		{#each covers as src, i (src)}
			<div
				class="pop absolute bg-white p-[3.5%] pb-[14%] shadow-[0_18px_40px_-10px_rgb(0_0_0/0.45)] {SPOTS[i]}"
				style="--d:{2 + i}"
			>
				<img src={thumb(src, 400)} alt="" draggable="false" class="aspect-square w-full object-cover" />
				<span class="absolute -top-[6%] left-[30%] h-[12%] w-[40%] rotate-[-5deg] bg-white/55"></span>
			</div>
		{/each}
		<Sticker
			text={t('recap.intro_sticker', { count: k.num.format(stats.songs) })}
			cls="-bottom-[6%] left-[36%] size-[min(16vh,8.5rem)] rotate-[-10deg] text-[clamp(0.85rem,1.9vh,1.15rem)]"
			d={8}
		/>
	</div>
</div>
