<script lang="ts">
	import { flip } from 'svelte/animate';
	import { cubicOut } from 'svelte/easing';
	import { MediaQuery } from 'svelte/reactivity';
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import {
		Add01Icon, PinIcon, ListRestartIcon, ComputerIcon, VolumeHighIcon,
		PlayIcon, PauseIcon, SparklesIcon
	} from '@hugeicons/core-free-icons';
	import LogoMark from './LogoMark.svelte';
	import SmartPlaylistDialog from './SmartPlaylistDialog.svelte';
	import SivMusicLoader from './SivMusicLoader.svelte';
	import PlaylistMenu from './PlaylistMenu.svelte';
	import { playItem } from '$lib/browse';
	import { Button } from '$lib/components/ui/button';
	import { ON_REPEAT_ID, isLocalPlaylist, isSmartPlaylist, togglePause, type BrowseItem } from '$lib/api';
	import { thumb } from '$lib/thumb';
	import { library, personal, playback, openNewPlaylist } from '$lib/player.svelte';
	import { mergeSaved, orderLibrary } from '$lib/personal';
	import { t } from '$lib/i18n.svelte';

	const playlists = $derived(orderLibrary(mergeSaved(personal, library.items, 'playlist'), personal));
	const playingFrom = $derived.by(() => {
		const q = playback.queue;
		const current = q.items[q.currentIndex];
		return current && !current.autoplay ? q.sourceId : null;
	});
	let starting = $state<string | null>(null);
	async function playRow(item: BrowseItem) {
		if (starting) return;
		if (playingFrom === item.id) return togglePause();
		starting = item.id;
		try {
			await playItem(item);
		} finally {
			starting = null;
		}
	}
	const reducedMotion = new MediaQuery('(prefers-reduced-motion: reduce)');
	const slide = $derived(reducedMotion.current ? 0 : 200);
	const pinnedCount = $derived(playlists.filter((p) => personal.pins.includes(p.id)).length);
	const rowSubtitle = (s?: string) =>
		s?.split('•').map((p) => p.trim()).filter((p) => /\d/.test(p)).at(-1) ?? s;
	const playlistHref = (item: BrowseItem) =>
		item.kind === 'album'
			? `/album/${encodeURIComponent(item.id)}`
			: item.kind === 'artist'
				? `/artist/${encodeURIComponent(item.id)}`
				: `/playlist/${encodeURIComponent(item.id)}`;
	let smartOpen = $state(false);
</script>

<div data-nav-playlists class="flex max-h-[min(60vh,32rem)] w-[19rem] flex-col">
	<div class="mb-1.5 flex items-center gap-0.5 px-2">
		<span class="mr-auto text-[11px] font-semibold uppercase tracking-wider text-muted-foreground"
			>{t('common.playlists')}</span
		>
		<Button variant="ghost" size="icon-sm" class="text-muted-foreground hover:text-foreground" onclick={() => openNewPlaylist()} title={t('nav.new_playlist')} aria-label={t('nav.new_playlist')}>
			<HugeiconsIcon icon={Add01Icon} class="h-4 w-4" />
		</Button>
		<Button variant="ghost" size="icon-sm" class="text-muted-foreground hover:text-foreground" onclick={() => (smartOpen = true)} title={t('smart.new_title')} aria-label={t('smart.new_title')}>
			<HugeiconsIcon icon={SparklesIcon} class="h-4 w-4" />
		</Button>
	</div>
	<div class="relative z-0 min-h-0 flex-1 overflow-y-auto">
		{#each playlists as pl, i (pl.id)}
			{@const current = playingFrom === pl.id}
			<div animate:flip={{ duration: slide, easing: cubicOut }}>
				<div class="group/row relative" data-ctx>
					<a href={playlistHref(pl)} title={pl.title} data-nav-item class="flex items-center gap-2.5 rounded-lg py-1.5 pl-2 pr-9 transition-colors group-hover/row:bg-sidebar-accent/50">
						<div class="relative h-10 w-10 shrink-0 overflow-hidden bg-muted {pl.kind === 'artist' ? 'rounded-full' : 'rounded-md'}">
							{#if isSmartPlaylist(pl.id)}
								<div class="flex h-full w-full items-center justify-center bg-primary/10 text-primary">
									<HugeiconsIcon icon={SparklesIcon} class="h-5 w-5" />
								</div>
							{:else if pl.thumbnail && pl.id !== ON_REPEAT_ID}
								<img src={thumb(pl.thumbnail, 96)} alt="" class="h-full w-full object-cover" loading="lazy" />
							{:else}
								<div class="flex h-full w-full items-center justify-center {pl.id === ON_REPEAT_ID ? 'bg-primary/10 text-primary' : ''}">
									{#if pl.id === ON_REPEAT_ID}
										<HugeiconsIcon icon={ListRestartIcon} class="h-5 w-5" />
									{:else}
										<LogoMark class="size-3/4" dim />
									{/if}
								</div>
							{/if}
						</div>
						{#if personal.pins.includes(pl.id)}
							<span class="absolute left-9 top-0.5 z-10 flex h-4 w-4 items-center justify-center rounded-full bg-primary text-primary-foreground shadow">
								<HugeiconsIcon icon={PinIcon} class="h-2.5 w-2.5" />
							</span>
						{/if}
						<div class="min-w-0 flex-1">
							<div class="truncate text-[13px] font-medium {current ? 'text-primary' : ''}">{pl.title}</div>
							{#if current}<span class="sr-only">{t('player.now_playing')}</span>{/if}
							{#if pl.subtitle}
								<div class="flex items-center gap-1 text-xs text-muted-foreground">
									{#if isSmartPlaylist(pl.id)}
										<HugeiconsIcon icon={SparklesIcon} class="h-3 w-3 shrink-0" />
									{:else if isLocalPlaylist(pl.id)}
										<HugeiconsIcon icon={ComputerIcon} class="h-3 w-3 shrink-0" />
									{/if}
									<span class="truncate">{rowSubtitle(pl.subtitle)}</span>
								</div>
							{/if}
						</div>
					</a>
					{#if pl.kind !== 'artist'}
						<button
							class="absolute inset-y-0 left-2 my-auto flex h-10 w-10 cursor-pointer items-center justify-center rounded-md bg-black/50 text-white hover:bg-black/60 {starting === pl.id ? 'visible' : 'invisible group-hover/row:visible group-focus-within/row:visible'}"
							disabled={starting === pl.id}
							aria-label={current && !playback.paused ? t('player.pause') : t('a11y.play_item', { title: pl.title })}
							onclick={() => playRow(pl)}
						>
							{#if starting === pl.id}
								<SivMusicLoader class="size-6 text-white" />
							{:else}
								<HugeiconsIcon icon={PlayIcon} altIcon={PauseIcon} showAlt={current && !playback.paused} class="h-5 w-5" />
							{/if}
						</button>
					{/if}
					{#if current && !playback.paused}
						<span class="pointer-events-none absolute inset-y-0 right-1 flex w-7 items-center justify-center text-primary group-hover/row:invisible">
							<HugeiconsIcon icon={VolumeHighIcon} class="h-4 w-4" />
						</span>
					{/if}
					<PlaylistMenu item={pl} />
				</div>
				{#if pinnedCount && i === pinnedCount - 1}
					<div class="mx-3 my-1.5 h-px bg-border"></div>
				{/if}
			</div>
		{:else}
			{#if library.loading}
				<p class="px-3 py-1.5 text-xs text-muted-foreground">{t('common.loading')}</p>
			{/if}
		{/each}
	</div>
</div>
<SmartPlaylistDialog bind:open={smartOpen} playlist={null} />
