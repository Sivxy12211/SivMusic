<script lang="ts">
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import { UserIcon } from '@hugeicons/core-free-icons';
	import type { ListeningStats } from '$lib/api';
	import { currentLocale, t } from '$lib/i18n.svelte';
	import { listened, tagOf } from '$lib/stats';
	import { thumb } from '$lib/thumb';
	import Cover from './Cover.svelte';
	import Kicker from './Kicker.svelte';
	import Sticker from './Sticker.svelte';
	import { COL, H2, fit, formatters, type Art } from './kit';

	let { stats, art }: { stats: ListeningStats; art: Art } = $props();

	const tag = $derived(tagOf(currentLocale.id));
	const k = $derived(formatters(tag));
	const top = $derived(stats.topArtists[0]);
</script>

{#if top}
	<!-- Their name, over and over, sliding past behind them. -->
	<div
		class="pointer-events-none absolute inset-0 flex flex-col justify-around overflow-hidden opacity-[0.12]"
		aria-hidden="true"
	>
		{#each [false, true] as back (back)}
			<div class="marquee flex w-max text-[clamp(4rem,17vh,12rem)] font-black uppercase leading-none {back ? 'back' : ''}">
				{#each [0, 1] as copy (copy)}
					<span class="whitespace-nowrap pr-[0.4em]">
						{top.name} ✦ {top.name} ✦ {top.name} ✦ {top.name} ✦
					</span>
				{/each}
			</div>
		{/each}
	</div>
	<div
		class="relative m-auto grid w-full max-w-7xl items-center gap-14 px-24 py-20 md:grid-cols-[auto_minmax(0,1fr)]"
	>
		<div class="pop relative mx-auto" style="--d:3">
			<div class="rounded-full p-[min(1.2vh,0.6rem)]" style="background:var(--ink)">
				<Cover src={art.artistArt(top)} {art} cls="size-[min(44vh,29rem)]" round />
			</div>
			<Sticker
				text="#1"
				cls="-right-[2%] top-[2%] size-[min(14vh,7rem)] rotate-[10deg] text-[clamp(1.75rem,4.5vh,2.75rem)]"
				d={7}
			/>
		</div>
		<div class={COL}>
			<Kicker text={t('recap.artist_kicker')} d={1} />
			<p class="rise mt-5 text-xl font-semibold opacity-85" style="--d:2">{t('recap.artist_lead')}</p>
			<h2 class="rise mt-2 line-clamp-3 {H2}" style="--d:4;{fit(top.name)}">{top.name}</h2>
			<p class="rise mt-4 max-w-xl text-lg font-semibold opacity-90" style="--d:5">
				{t('recap.artist_fact', {
					time: listened(top.secs, tag),
					percent: k.percent.format(stats.secs ? top.secs / stats.secs : 0)
				})}
			</p>
			{#if stats.topArtists.length > 1}
				<ol class="mt-10 flex flex-wrap gap-5">
					{#each stats.topArtists.slice(1, 5) as a, i (a.id ?? a.name)}
						{@const src = art.artistArt(a)}
						<li class="pop w-24 text-center" style="--d:{7 + i}">
							<div class="relative mx-auto size-20">
								{#if src}
									<img
										src={thumb(src, 160)}
										alt=""
										draggable="false"
										class="h-full w-full rounded-full object-cover object-[center_22%] ring-4 ring-(--ink)"
										onerror={() => art.fail(src)}
									/>
								{:else}
									<div
										class="grid h-full w-full place-items-center rounded-full ring-4 ring-(--ink)"
										style="background:var(--ink);color:var(--bg)"
									>
										<HugeiconsIcon icon={UserIcon} class="size-8" />
									</div>
								{/if}
								<span
									class="absolute -left-1 -top-1 grid size-7 place-items-center rounded-full text-sm font-black"
									style="background:var(--pop);color:var(--pop-ink)">{i + 2}</span
								>
							</div>
							<div class="mt-2 truncate text-sm font-bold">{a.name}</div>
						</li>
					{/each}
				</ol>
			{/if}
		</div>
	</div>
{/if}
