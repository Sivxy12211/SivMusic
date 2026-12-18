<script lang="ts">
	import type { ListeningStats } from '$lib/api';
	import { currentLocale, t } from '$lib/i18n.svelte';
	import { listened, tagOf } from '$lib/stats';
	import { thumb } from '$lib/thumb';
	import Cover from './Cover.svelte';
	import Halftone from './Halftone.svelte';
	import Kicker from './Kicker.svelte';
	import { COL, H2, fit, formatters, type Art } from './kit';

	let { stats, art }: { stats: ListeningStats; art: Art } = $props();

	const tag = $derived(tagOf(currentLocale.id));
	const k = $derived(formatters(tag));
	const top = $derived(stats.topAlbums[0]);
</script>

{#if top}
	<Halftone cls="-right-[8%] -bottom-[20%] size-[60vmin]" />
	<div
		class="relative m-auto grid w-full max-w-7xl items-center gap-14 px-24 py-20 md:grid-cols-[auto_minmax(0,1fr)]"
	>
		<!-- The sleeve, its record sliding half out and spinning. -->
		<div class="relative mx-auto md:mr-[min(22vh,12rem)]">
			<div class="record-out absolute inset-y-0 left-[46%] flex items-center" aria-hidden="true">
				<div class="record spin relative size-[min(41vh,27rem)] shrink-0 rounded-full shadow-xl">
					{#if top.thumbnail}
						<img
							src={thumb(top.thumbnail, 200)}
							alt=""
							draggable="false"
							class="absolute left-[33%] top-[33%] size-[34%] rounded-full object-cover"
						/>
					{/if}
					<span class="absolute inset-[48.5%] rounded-full" style="background:var(--bg)"></span>
				</div>
			</div>
			<div class="pop relative" style="--d:2">
				<Cover src={top.thumbnail} {art} cls="size-[min(44vh,29rem)]" />
			</div>
		</div>
		<div class={COL}>
			<Kicker text={t('recap.album_kicker')} d={1} />
			<p class="rise mt-5 text-xl font-semibold opacity-85" style="--d:2">{t('recap.album_lead')}</p>
			<h2 class="rise mt-2 line-clamp-3 {H2}" style="--d:4;{fit(top.title)}">{top.title}</h2>
			<p class="rise mt-3 truncate text-xl font-semibold opacity-85" style="--d:5">{top.artist}</p>
			<p
				class="rise mt-5 inline-flex rounded-full px-4 py-1.5 text-sm font-extrabold"
				style="--d:6;background:var(--ink);color:var(--bg)"
			>
				{listened(top.secs, tag)}
			</p>
			{#if stats.topAlbums.length > 1}
				<ol class="mt-10 grid max-w-lg grid-cols-4 gap-4">
					{#each stats.topAlbums.slice(1, 5) as a, i (a.id)}
						<li class="pop min-w-0" style="--d:{7 + i};rotate:{[-4, 3, -2, 4][i]}deg">
							<div class="relative">
								<img
									src={thumb(a.thumbnail, 200)}
									alt=""
									draggable="false"
									class="aspect-square w-full rounded-md object-cover shadow-lg"
								/>
								<span
									class="absolute -left-2 -top-2 grid size-7 place-items-center rounded-full text-sm font-black"
									style="background:var(--pop);color:var(--pop-ink)">{i + 2}</span
								>
							</div>
							<div class="mt-2 truncate text-sm font-bold">{a.title}</div>
						</li>
					{/each}
				</ol>
			{/if}
		</div>
	</div>
{/if}
