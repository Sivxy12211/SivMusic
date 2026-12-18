<script lang="ts">
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import { HeartIcon, RepeatIcon, UserIcon } from '@hugeicons/core-free-icons';
	import type { ListeningStats } from '$lib/api';
	import { currentLocale, t } from '$lib/i18n.svelte';
	import { listened, tagOf } from '$lib/stats';
	import { thumb } from '$lib/thumb';
	import Fact from './Fact.svelte';
	import Halftone from './Halftone.svelte';
	import Kicker from './Kicker.svelte';
	import { H2, formatters, plays } from './kit';

	let { stats }: { stats: ListeningStats } = $props();

	const tag = $derived(tagOf(currentLocale.id));
	const k = $derived(formatters(tag));
	const topArtist = $derived(stats.topArtists[0]);
	const repeatDate = $derived(
		stats.repeatDay
			? k.fmt({ dateStyle: 'long' }).format(new Date(`${stats.repeatDay.date}T00:00`))
			: ''
	);
</script>

<Halftone cls="-right-[8%] -top-[12%] size-[55vmin]" />
<Halftone cls="-bottom-[20%] -left-[8%] size-[50vmin]" />
<div class="relative m-auto w-full max-w-7xl px-24 py-20">
	<Kicker text={t('wrapped.discoveries_kicker')} />
	<h2 class="rise mt-3 {H2}" style="--d:1;font-size:clamp(2.25rem,5vw,4.5rem)">
		{t('wrapped.discoveries_title')}
	</h2>
	<div class="mt-8 grid gap-8 md:grid-cols-2">
		<div>
			<p class="rise text-xs font-extrabold uppercase tracking-[0.18em] opacity-75" style="--d:2">
				{t('wrapped.new_artists', { count: k.num.format(stats.newArtists) })}
			</p>
			{#if stats.discoveredArtists.length}
				<ol class="mt-4 flex flex-col gap-3">
					{#each stats.discoveredArtists.slice(0, 5) as a, i (a.id ?? a.name)}
						<li class="slide-in flex items-center gap-3" style="--d:{3 + i}">
							{#if a.thumbnail}
								<img
									src={thumb(a.thumbnail, 120)}
									alt=""
									draggable="false"
									class="size-12 shrink-0 rounded-full object-cover ring-2 ring-(--pop)"
								/>
							{:else}
								<div
									class="grid size-12 shrink-0 place-items-center rounded-full ring-2 ring-(--pop)"
									style="background:var(--ink);color:var(--bg)"
								>
									<HugeiconsIcon icon={UserIcon} class="size-5" />
								</div>
							{/if}
							<div class="min-w-0 flex-1">
								<div class="truncate text-lg font-extrabold">{a.name}</div>
								<div class="text-sm font-semibold opacity-75">{listened(a.secs, tag)}</div>
							</div>
						</li>
					{/each}
				</ol>
			{:else}
				<p class="rise mt-4 text-lg font-semibold opacity-80" style="--d:3">{t('wrapped.no_new_artists')}</p>
			{/if}
		</div>
		<div>
			<p class="rise text-xs font-extrabold uppercase tracking-[0.18em] opacity-75" style="--d:2">
				{t('wrapped.new_songs', { count: k.num.format(stats.newSongs) })}
			</p>
			{#if stats.discoveredSongs.length}
				<ol class="mt-4 flex flex-col gap-3">
					{#each stats.discoveredSongs.slice(0, 5) as s, i (s.song.video_id)}
						<li class="slide-in flex items-center gap-3" style="--d:{3 + i}">
							<img
								src={thumb(s.song.thumbnail, 120)}
								alt=""
								draggable="false"
								class="size-12 shrink-0 rounded-lg object-cover"
							/>
							<div class="min-w-0 flex-1">
								<div class="truncate text-lg font-extrabold">{s.song.title}</div>
								<div class="truncate text-sm font-semibold opacity-75">{s.song.artists}</div>
							</div>
							<span class="shrink-0 text-sm font-bold tabular-nums opacity-80">{plays(s.plays, k.num)}</span>
						</li>
					{/each}
				</ol>
			{:else}
				<p class="rise mt-4 text-lg font-semibold opacity-80" style="--d:3">{t('wrapped.no_new_songs')}</p>
			{/if}
		</div>
	</div>
	{#if topArtist || stats.repeatDay}
		<div class="mt-8 grid gap-4 md:grid-cols-2">
			{#if topArtist}
				<Fact
					icon={HeartIcon}
					label={t('wrapped.loyalty_kicker')}
					value={k.percent.format(stats.topArtistShare)}
					detail={t('wrapped.loyalty_detail', { artist: topArtist.name })}
					d={10}
					tilt={-1}
				/>
			{/if}
			{#if stats.repeatDay}
				<Fact
					icon={RepeatIcon}
					label={t('wrapped.repeat_kicker')}
					value={t('wrapped.repeat_value', {
						plays: plays(stats.repeatDay.plays, k.num),
						song: stats.repeatDay.song.title
					})}
					detail={repeatDate}
					d={11}
					tilt={1}
				/>
			{/if}
		</div>
	{/if}
</div>
