<script lang="ts">
	// YouTube Music's play history (`FEmusic_history`), in its own day buckets.
	//
	// Deliberately not YouTube Music's flat table: the day is the thing you actually navigate by, so
	// each bucket keeps a sticky heading with its own count and the rows sit under it as ordinary
	// TrackRows. One queue is built from every bucket at once, so Play all runs the whole history.
	import { onMount } from 'svelte';
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import { PlayIcon, ShuffleIcon } from '@hugeicons/core-free-icons';
	import { Button } from '$lib/components/ui/button';
	import { Skeleton } from '$lib/components/ui/skeleton';
	import TrackFilter, { filterTracks } from '$lib/components/TrackFilter.svelte';
	import TrackRow from '$lib/components/TrackRow.svelte';
	import TrackRowSkeleton from '$lib/components/TrackRowSkeleton.svelte';
	import ErrorState from '$lib/components/ErrorState.svelte';
	import PageHeader from '$lib/components/PageHeader.svelte';
	import * as api from '$lib/api';
	import type { HistoryGroup, SongItem } from '$lib/api';
	import { getCached, putCached } from '$lib/pagecache';
	import { auth, openAddToPlaylist, openPlayer, playback } from '$lib/player.svelte';
	import { t } from '$lib/i18n.svelte';

	const KEY = 'history';

	// `$state.raw` for the same reason the playlist page uses it: a deep proxy puts every read of
	// every row through a trap, and a year of listening is a lot of rows.
	let groups = $state.raw<HistoryGroup[]>([]);
	let loading = $state(true);
	let error = $state<string | null>(null);
	let query = $state('');

	const flat = $derived(groups.flatMap((g) => g.items));
	const filtering = $derived(!!query.trim());
	const matched = $derived(
		groups
			.map((g) => ({ title: g.title, items: filterTracks(g.items, query) }))
			.filter((g) => g.items.length)
	);
	const matchCount = $derived(matched.reduce((n, g) => n + g.items.length, 0));
	const nowId = $derived(playback.now?.videoId);

	// Rendered a slice at a time (WebKitGTK and hundreds of rows do not get along), counted across
	// buckets so the budget is rows and not days.
	// ponytail: a running count, not the windowing in `rows.ts` — this page scrolls with `main`.
	const PAGE = 80;
	let shown = $state(PAGE);
	$effect(() => {
		query; // a narrower list starts from the first page again
		shown = PAGE;
	});
	const visible = $derived.by(() => {
		let left = shown;
		const out: { title: string; items: SongItem[] }[] = [];
		for (const g of matched) {
			if (left <= 0) break;
			out.push({ title: g.title, items: g.items.slice(0, left) });
			left -= g.items.length;
		}
		return out;
	});

	onMount(() => {
		const cached = getCached<HistoryGroup[]>(KEY);
		if (cached) {
			groups = cached;
			loading = false;
			return;
		}
		load();
	});

	async function load() {
		loading = true;
		error = null;
		try {
			groups = await api.getHistory();
			putCached(KEY, groups);
		} catch (e) {
			error = String(e);
		} finally {
			loading = false;
		}
	}

	function sentinel(node: HTMLElement) {
		const io = new IntersectionObserver(([e]) => e.isIntersecting && (shown += PAGE), {
			rootMargin: '600px 0px'
		});
		io.observe(node);
		return () => io.disconnect();
	}

	// The whole history in order, never the filtered view: a filter finds a song, it doesn't decide
	// what plays after it. Not a `playFrom` either — there is no page behind "what you listened to",
	// so it has no business landing in recents.
	function play(start: number | null, shuffle = false) {
		if (!flat.length) return;
		openPlayer();
		api.playPlaylist(flat, start, undefined, t('history.title'), shuffle);
	}
</script>

<div class="p-6">
	{#if loading}
		<div class="mb-6 space-y-2">
			<PageHeader title={t('history.title')} />
			<Skeleton class="h-4 w-72 max-w-full" />
		</div>
		{#each Array(8) as _, i (i)}
			<TrackRowSkeleton />
		{/each}
	{:else if error}
		<div class="mb-6"><PageHeader title={t('history.title')} /></div>
		<ErrorState message={error} onRetry={load} />
	{:else}
		<div class="mb-6">
			<PageHeader title={t('history.title')}>
				{#snippet meta()}
					{filtering
						? t('history.matching', { count: matchCount.toLocaleString() })
						: t('history.subtitle')}
				{/snippet}
				{#snippet filter()}
					{#if flat.length}
						<TrackFilter bind:value={query} placeholder={t('history.search')} />
					{/if}
				{/snippet}
				{#snippet actions()}
					<Button size="sm" class="gap-2 rounded-full" disabled={!flat.length} onclick={() => play(0)}>
						<HugeiconsIcon icon={PlayIcon} class="h-4 w-4" /> {t('common.play_all')}
					</Button>
					<Button
						variant="outline"
						size="icon-sm"
						class="relative cursor-pointer rounded-full after:absolute after:-inset-1 after:content-['']"
						disabled={!flat.length}
						onclick={() => play(null, true)}
						aria-label={t('common.shuffle_all')}
						title={t('common.shuffle_all')}
					>
						<HugeiconsIcon icon={ShuffleIcon} class="h-4 w-4" />
					</Button>
				{/snippet}
			</PageHeader>
		</div>

		{#if visible.length}
			<div class="content-in">
				{#each visible as group (group.title)}
					<!-- Sticky per bucket, so the day you are reading stays named while you scroll it. The
					     blur is what keeps the rows legible as they pass underneath. -->
					<h2
						class="sticky top-0 z-10 mb-1 flex items-baseline gap-3 bg-background/85 py-2 backdrop-blur"
					>
						<span class="font-heading text-lg font-bold tracking-tight">{group.title}</span>
						<span class="h-px flex-1 bg-border"></span>
						<span class="text-xs text-muted-foreground">
							{t('history.songs_count', { count: group.items.length.toLocaleString() })}
						</span>
					</h2>
					<!-- Keyed on the id *and* the position: the same song can be played twice in a day. -->
					{#each group.items as song, i (song.video_id + i)}
						<TrackRow
							{song}
							lazy
							active={song.video_id === nowId}
							onplay={() => play(flat.indexOf(song))}
							onAdd={() => openAddToPlaylist(song)}
						/>
					{/each}
				{/each}
			</div>
			{#if shown < matchCount}<div {@attach sentinel}></div>{/if}
		{:else}
			<p class="text-sm text-muted-foreground">
				{filtering
					? t('common.no_matches')
					: auth.account?.signedIn
						? t('history.empty')
						: t('history.signed_out')}
			</p>
		{/if}
	{/if}
</div>
