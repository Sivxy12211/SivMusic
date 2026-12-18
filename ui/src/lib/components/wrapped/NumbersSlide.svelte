<script lang="ts">
	import type { ListeningStats } from '$lib/api';
	import { currentLocale, t } from '$lib/i18n.svelte';
	import { tagOf } from '$lib/stats';
	import Halftone from './Halftone.svelte';
	import Kicker from './Kicker.svelte';
	import { H2, formatters } from './kit';

	let { stats }: { stats: ListeningStats } = $props();

	const tag = $derived(tagOf(currentLocale.id));
	const k = $derived(formatters(tag));
	const tiles = $derived([
		{ value: k.num.format(stats.plays), label: t('wrapped.tile_plays') },
		{ value: k.num.format(stats.songs), label: t('wrapped.tile_songs') },
		{ value: k.num.format(stats.artists), label: t('wrapped.tile_artists') },
		{ value: k.num.format(stats.days.length), label: t('wrapped.tile_days') },
		{ value: k.num.format(stats.newSongs), label: t('wrapped.tile_new_songs') },
		{ value: k.num.format(stats.newArtists), label: t('wrapped.tile_new_artists') }
	]);
	const day = (at: number) => k.fmt({ weekday: 'short', month: 'long', day: 'numeric' }).format(new Date(at * 1000));
</script>

<Halftone cls="-right-[8%] -top-[12%] size-[55vmin]" />
<Halftone cls="-bottom-[22%] -left-[8%] size-[50vmin]" />
<div class="relative m-auto w-full max-w-6xl px-24 py-20">
	<div class="flex flex-wrap items-end justify-between gap-4">
		<div>
			<Kicker text={t('wrapped.numbers_kicker')} />
			<h2 class="rise mt-3 {H2}" style="--d:1;font-size:clamp(2.25rem,5vw,4.5rem)">
				{t('wrapped.numbers_title')}
			</h2>
		</div>
	</div>
	<div class="mt-10 grid grid-cols-3 gap-4">
		{#each tiles as tile, i (tile.label)}
			<div
				class="pop rounded-2xl border-2 px-5 py-5"
				style="--d:{2 + i};border-color:color-mix(in srgb, var(--ink) 18%, transparent);background:color-mix(in srgb, var(--ink) 6%, transparent)"
			>
				<div class="odometer text-[clamp(2rem,4.2vw,3.5rem)] font-bold leading-none" style="color:var(--pop)">
					{tile.value}
				</div>
				<div class="mt-2 text-sm font-bold uppercase tracking-wider opacity-75">{tile.label}</div>
			</div>
		{/each}
	</div>
	{#if stats.firstSong || stats.lastSong}
		<div class="mt-6 grid gap-4 md:grid-cols-2">
			{#each [['first', stats.firstSong], ['last', stats.lastSong]] as const as [kind, entry], i (kind)}
				{#if entry}
					<div
						class="rise flex items-center gap-4 rounded-2xl px-5 py-4"
						style="--d:{9 + i};background:var(--ink);color:var(--bg)"
					>
						<img
							src={entry.song.thumbnail}
							alt=""
							draggable="false"
							class="size-14 shrink-0 rounded-xl object-cover"
						/>
						<div class="min-w-0">
							<div class="text-xs font-extrabold uppercase tracking-[0.16em] opacity-70">
								{t(kind === 'first' ? 'wrapped.first_play' : 'wrapped.last_play')} · {day(entry.at)}
							</div>
							<div class="mt-0.5 truncate text-lg font-black">{entry.song.title}</div>
							<div class="truncate text-sm font-medium opacity-75">{entry.song.artists}</div>
						</div>
					</div>
				{/if}
			{/each}
		</div>
	{/if}
</div>
