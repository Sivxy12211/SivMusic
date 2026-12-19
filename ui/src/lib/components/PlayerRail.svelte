<script lang="ts">
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import {
		PreviousIcon, NextIcon, PlayIcon, PauseIcon, RepeatIcon, RepeatOne01Icon,
		Queue01Icon, Comment01Icon, MusicNote01Icon, VolumeHighIcon, VolumeMute02Icon,
		FavouriteIcon, ArrowExpand01Icon, MoreHorizontalIcon, FullScreenIcon,
		PreferenceVerticalIcon, GoBackward15SecIcon, GoForward15SecIcon
	} from '@hugeicons/core-free-icons';
	import { fade } from 'svelte/transition';
	import { MediaQuery } from 'svelte/reactivity';
	import { goto } from '$app/navigation';
	import * as Popover from '$lib/components/ui/popover';
	import { Button } from '$lib/components/ui/button';
	import * as api from '$lib/api';
	import {
		np, playback, commitVolume, cycleRepeat, dragVolume, openAddToPlaylist,
		SKIP_SECS, skipBy, toggleMute, toggleNowPlayingRating, ui, wheelVolume,
		setRailMode, openPlayerView, closePlayerView
	} from '$lib/player.svelte';
	import { thumb } from '$lib/thumb';
	import { appearance } from '$lib/theme.svelte';
	import { link } from '$lib/link.svelte';
	import { currentLocale, t } from '$lib/i18n.svelte';
	import ArtistLine from './ArtistLine.svelte';
	import M3SeekWave from './M3SeekWave.svelte';
	import Marquee from './Marquee.svelte';
	import SpeedPicker from './SpeedPicker.svelte';
	import TrackMenu from './TrackMenu.svelte';
	import DevicePicker from './DevicePicker.svelte';
	import LiveBadge from './LiveBadge.svelte';
	import ShuffleMark from './ShuffleMark.svelte';
	import LogoMark from './LogoMark.svelte';
	import LyricsView from './LyricsView.svelte';
	import QueueList from './QueueList.svelte';
	import CommentsView from './CommentsView.svelte';

	const wide = new MediaQuery('(min-width: 1180px)');
	let menuOpen = $state(false);

	let justLiked = $state(false);
	function toggleLike() {
		if (playback.rating !== 'like') justLiked = true;
		toggleNowPlayingRating();
	}

	const fmt = (secs: number) => {
		if (!secs || secs < 0) return '0:00';
		const t = Math.floor(secs);
		const h = Math.floor(t / 3600);
		const m = Math.floor((t % 3600) / 60);
		const s = t % 60;
		const mm = h ? m.toString().padStart(2, '0') : `${m}`;
		return `${h ? `${h}:` : ''}${mm}:${s.toString().padStart(2, '0')}`;
	};

	const shuffleOn = $derived(playback.queue.shuffle ?? false);
	const dynamicOn = $derived(shuffleOn && !!playback.queue.dynamic);
	const shuffleLabel = $derived(t(dynamicOn ? 'player.dynamic_shuffle' : 'player.shuffle'));
	const effectsOn = $derived(playback.speed !== 1 || playback.semitones !== 0 || playback.reverb.enabled);
	const repeat = $derived(playback.queue.repeat ?? 'off');
	const episode = $derived(!!playback.now?.isEpisode);
	const local = $derived(!!playback.now && api.isLocalId(playback.now.videoId));

	const currentSong = $derived.by(() => {
		const cur = playback.queue.items[playback.queue.currentIndex];
		return cur?.video_id === playback.now?.videoId ? cur : null;
	});
	const albumId = $derived(currentSong && !api.isLocalId(currentSong.video_id) ? currentSong.album_id : undefined);
	const album = $derived(playback.now?.album ?? currentSong?.album);
	const year = $derived(currentSong?.year);

	let seekDrag = $state<number | null>(null);
	const shownPosition = $derived((seekDrag ?? playback.position) / playback.speed);
	const shownDuration = $derived(playback.duration / playback.speed);
	const seekPct = $derived(shownDuration > 0 ? Math.min(1, Math.max(0, shownPosition / shownDuration)) : 0);
	function onSeekInput(e: Event) { seekDrag = Number((e.target as HTMLInputElement).value) * playback.speed; }
	function onSeekCommit(e: Event) {
		const v = Number((e.target as HTMLInputElement).value) * playback.speed;
		playback.position = v;
		seekDrag = null;
		api.seek(v);
	}
	const onVolume = (e: Event) => dragVolume(Number((e.target as HTMLInputElement).value));
	const onVolumeCommit = (e: Event) => commitVolume(Number((e.target as HTMLInputElement).value));
	const volumePct = $derived(`${new Intl.NumberFormat(currentLocale.id).format(Math.round(playback.volume))}\u00a0%`);

	const modeLabel = $derived(
		np.mode === 'lyrics' ? t('player.lyrics') : np.mode === 'queue' ? t('player.queue') : np.mode === 'comments' ? t('player.comments') : t('player.now_playing')
	);
	function goNow() { np.mode = 'now'; }

	const isControl = (t: EventTarget | null) => !!(t as HTMLElement | null)?.closest?.('button, a, input, [role="button"]');
	let pressedControl = false;
	function onBarClick(e: MouseEvent) {
		if (!appearance.emptyClickTogglesPlayer || pressedControl || isControl(e.target)) return;
		if (np.open) closePlayerView();
		else openPlayerView();
	}
	const modeBtn = (on: boolean) =>
		`relative flex h-8 w-8 shrink-0 items-center justify-center rounded-lg transition-colors after:absolute after:-inset-1 disabled:pointer-events-none disabled:opacity-25 ${on ? 'bg-primary/10 text-primary' : 'text-muted-foreground hover:bg-accent/10 hover:text-foreground'}`;
</script>

<!-- Clicking empty rail space toggles the full Now Playing view; every real control keeps its own
     click and the rail itself stays a region (tabindex=-1 lets focus return here without adding a
     tab stop). -->
<!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_static_element_interactions, a11y_no_noninteractive_element_interactions -->
<footer
	data-player-bar
	data-playing={playback.paused ? 'false' : 'true'}
	data-refract
	tabindex="-1"
	onpointerdown={(e) => (pressedControl = isControl(e.target))}
	onclick={onBarClick}
	class="relative flex h-full w-[68px] shrink-0 flex-col overflow-hidden rounded-2xl lg-glass lg-glass-rail outline-none min-[1180px]:w-80 min-[1180px]:gap-2 min-[1180px]:px-3 min-[1180px]:py-2"
>
	{#if wide.current}
		<!-- Expanded rail header: cover (back to Now), live mode label, mode toggles, expand, more. -->
		<div class="flex shrink-0 items-center gap-1">
			<button
				type="button"
				onclick={goNow}
				class="relative size-8 shrink-0 rounded-md after:absolute after:-inset-1"
				aria-label={t('player.now_playing')}
				title={t('player.now_playing')}
			>
				<span class="block h-full w-full overflow-hidden rounded-md">
					{#if playback.now?.thumbnail}
						<img src={thumb(playback.now.thumbnail, 64)} alt="" class="h-full w-full object-cover" />
					{:else}
						<span class="flex h-full w-full items-center justify-center bg-primary/10 text-primary"
							><LogoMark class="size-5" /></span
						>
					{/if}
				</span>
			</button>
			<span
				class="min-w-0 flex-1 truncate text-[11px] font-semibold uppercase tracking-wider text-muted-foreground"
				role="status"
				aria-live="polite"
			>
				{modeLabel}
			</span>
			<button
				type="button"
				class={modeBtn(np.mode === 'lyrics')}
				onclick={() => setRailMode('lyrics')}
				aria-pressed={np.mode === 'lyrics'}
				aria-label={t('player.lyrics')}
				title={playback.karaoke ? t('karaoke.lyrics_hint') : t('player.lyrics')}
			>
				<HugeiconsIcon icon={MusicNote01Icon} class="h-4 w-4" />
				{#if playback.karaoke}
					<span class="absolute right-0.5 top-0.5 size-1.5 rounded-full bg-primary" aria-hidden="true"></span>
				{/if}
			</button>
			<button
				type="button"
				class={modeBtn(np.mode === 'queue')}
				onclick={() => setRailMode('queue')}
				aria-pressed={np.mode === 'queue'}
				aria-label={t('player.queue')}
				title={t('player.queue')}
			>
				<HugeiconsIcon icon={Queue01Icon} class="h-4 w-4" />
			</button>
			{#if !local}
				<button
					type="button"
					class={modeBtn(np.mode === 'comments')}
					onclick={() => setRailMode('comments')}
					aria-pressed={np.mode === 'comments'}
					aria-label={t('player.comments')}
					title={t('player.comments')}
				>
					<HugeiconsIcon icon={Comment01Icon} class="h-4 w-4" />
				</button>
			{/if}
			<button
				type="button"
				data-np-expand
				class="relative flex h-8 w-8 shrink-0 items-center justify-center rounded-lg text-muted-foreground transition-colors after:absolute after:-inset-1 hover:bg-accent/10 hover:text-foreground disabled:pointer-events-none disabled:opacity-25"
				onclick={() => openPlayerView()}
				disabled={!playback.now}
				aria-label={np.open ? t('player.minimize_player') : t('player.open_player')}
				aria-expanded={np.open}
				title={t('player.open_player')}
			>
				<HugeiconsIcon icon={ArrowExpand01Icon} class="h-4 w-4" />
			</button>
			<Popover.Root bind:open={menuOpen}>
				<Popover.Trigger>
					{#snippet child({ props })}
						<button
							{...props}
							type="button"
							class="relative flex h-8 w-8 shrink-0 items-center justify-center rounded-lg text-muted-foreground transition-colors after:absolute after:-inset-1 hover:bg-accent/10 hover:text-foreground"
							aria-label={t('a11y.more_options')}
							title={t('a11y.more_options')}
						>
							<HugeiconsIcon icon={MoreHorizontalIcon} class="h-4 w-4" />
							{#if !link.remote && effectsOn}
								<span class="absolute right-0.5 top-0.5 size-1.5 rounded-full bg-primary" aria-hidden="true"></span>
							{/if}
						</button>
					{/snippet}
				</Popover.Trigger>
				<Popover.Content side="bottom" align="end" sideOffset={6} class="w-52 gap-0 p-1">
					<button
						type="button"
						class="flex w-full items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm hover:bg-accent/10 disabled:pointer-events-none disabled:opacity-40"
						onclick={() => {
							menuOpen = false;
							ui.theaterOpen = true;
						}}
						disabled={!playback.now}
					>
						<HugeiconsIcon icon={FullScreenIcon} class="h-4 w-4 shrink-0" />
						{t('player.theater_mode')}
					</button>
					{#if !link.remote}
						<button
							type="button"
							class="flex w-full items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm hover:bg-accent/10"
							onclick={() => {
								menuOpen = false;
								ui.tempoPitchOpen = true;
							}}
						>
							<HugeiconsIcon icon={PreferenceVerticalIcon} class="h-4 w-4 shrink-0" />
							{t('dialogs.tempo_pitch.title')}
						</button>
					{/if}
				</Popover.Content>
			</Popover.Root>
		</div>

		<!-- Swappable body: Now / lyrics / queue / comments. Hidden while the full view covers the rail. -->
		{#if !np.open}
			<div class="min-h-0 flex-1 overflow-hidden">
				{#key np.mode}
					<div class="rail-body-in flex h-full min-h-0 flex-col overflow-hidden">
						{#if np.mode === 'lyrics'}
							<LyricsView />
						{:else if np.mode === 'queue'}
							<QueueList />
						{:else if np.mode === 'comments' && !local}
							<CommentsView />
						{:else}
							<div class="flex min-h-0 flex-1 flex-col items-center gap-2 overflow-hidden py-1" data-ctx>
								{#key playback.now?.videoId}
									{#if playback.now?.thumbnail}
										<img
											data-player-art
											src={thumb(playback.now.thumbnail, 640)}
											alt=""
											class="aspect-square w-full max-w-64 shrink-0 rounded-xl object-cover"
											in:fade={{ duration: 250 }}
										/>
									{:else}
										<div
											data-player-art
											class="flex aspect-square w-full max-w-64 shrink-0 items-center justify-center rounded-xl bg-muted"
										>
											<LogoMark class="size-1/3" dim />
										</div>
									{/if}
								{/key}
								<div class="w-full min-w-0 text-center">
									<div class="flex min-w-0 items-center justify-center gap-1">
										{#snippet title()}
											<Marquee text={playback.now?.title ?? t('player.not_playing')} class="text-sm font-semibold" />
										{/snippet}
										{#if albumId}
											<button
												type="button"
												class="min-w-0 cursor-pointer text-left hover:[&_span]:underline"
												onclick={() => goto(`/album/${encodeURIComponent(albumId)}`)}
											>
												{@render title()}
											</button>
										{:else}
											{@render title()}
										{/if}
									</div>
									<ArtistLine
										runs={playback.now?.artistRuns}
										text={playback.now?.artists ?? ''}
										marquee
										class="block max-w-full text-xs text-muted-foreground"
									/>
									{#if album && appearance.playerAlbum}
										<p class="mt-0.5 truncate text-xs text-muted-foreground/70">
											{#if albumId}
												<button
													type="button"
													class="cursor-pointer hover:underline"
													onclick={() => goto(`/album/${encodeURIComponent(albumId)}`)}>{album}</button
												>
											{:else}
												{album}
											{/if}{#if year}<span> · {year}</span>{/if}
										</p>
									{/if}
								</div>
								{#if playback.now && !local}
									<div class="flex items-center gap-0.5">
										<Button variant="ghost" size="icon-sm" onclick={toggleLike} class="relative after:absolute after:-inset-1" aria-label={t('common.like')}>
											<span
												class="inline-flex"
												class:animate-heart-pop={justLiked}
												onanimationend={() => (justLiked = false)}
											>
												<HugeiconsIcon
													icon={FavouriteIcon}
													class="h-4 w-4 {playback.rating === 'like' ? 'fill-current text-primary' : 'text-muted-foreground'}"
												/>
											</span>
										</Button>
										{#if currentSong}
											<TrackMenu
												song={currentSong}
												linksOnly
												playlistId={playback.queue.sourceId}
												queueIndex={playback.queue.currentIndex}
												onAdd={() => openAddToPlaylist(currentSong!)}
												triggerClass="inline-flex size-8 cursor-pointer items-center justify-center rounded-md text-muted-foreground transition hover:bg-muted hover:text-foreground"
											/>
										{/if}
									</div>
								{/if}
							</div>
						{/if}
					</div>
				{/key}
			</div>
		{/if}

		<!-- Pinned bottom: device row (when linked), seek rail, transport, volume. -->
		<div class="flex shrink-0 flex-col gap-1.5">
			{#if link.status !== 'off'}
				<div class="flex items-center justify-end"><DevicePicker /></div>
			{/if}
			<div class="flex w-full items-center gap-2 text-xs text-muted-foreground">
				{#if playback.now?.live}
					<div class="flex h-4 min-w-0 flex-1 items-center justify-center"><LiveBadge /></div>
				{:else}
					<span class="min-w-[5ch] text-right tabular-nums">{fmt(shownPosition)}</span>
					<div class="m3-seek relative flex flex-1 items-center" style="--pct:{seekPct * 100}%">
						<M3SeekWave pct={seekPct} paused={playback.paused} duration={shownDuration} dragging={seekDrag !== null} />
						<input
							type="range"
							class="range w-full flex-1"
							style="--pct:{seekPct * 100}%"
							min="0"
							max={shownDuration || 0}
							value={shownPosition}
							oninput={onSeekInput}
							onchange={onSeekCommit}
							disabled={!playback.now}
							aria-label={t('player.seek')}
						/>
					</div>
					<span class="min-w-[5ch] tabular-nums">{fmt(shownDuration)}</span>
				{/if}
			</div>
			<div class="flex items-center justify-center gap-1">
				{#if episode}
					<SpeedPicker
						class="inline-flex h-8 min-w-8 items-center justify-center rounded-xl px-0.5 text-xs hover:bg-muted dark:hover:bg-muted/50 aria-expanded:bg-muted"
					/>
				{:else}
					<button
						type="button"
						class="relative flex h-8 w-8 shrink-0 items-center justify-center rounded-lg text-muted-foreground transition-colors after:absolute after:-inset-1 hover:bg-accent/10 hover:text-foreground disabled:pointer-events-none disabled:opacity-25"
						onclick={() => api.toggleShuffle()}
						aria-label={shuffleLabel}
						title={shuffleLabel}
						aria-pressed={shuffleOn}
						disabled={!playback.now}
					>
						<ShuffleMark dynamic={dynamicOn} class="h-4 w-4 {shuffleOn ? 'text-primary' : 'text-muted-foreground'}" />
					</button>
				{/if}
				<button
					type="button"
					class="relative flex h-8 w-8 shrink-0 items-center justify-center rounded-lg text-foreground transition-colors after:absolute after:-inset-1 hover:bg-accent/10 disabled:pointer-events-none disabled:opacity-25"
					onclick={() => api.prevTrack()}
					disabled={!playback.now}
					aria-label={t('player.previous')}
				>
					<HugeiconsIcon icon={PreviousIcon} class="h-5 w-5" />
				</button>
				{#if episode}
					<button
						type="button"
						class="relative flex h-8 w-8 shrink-0 items-center justify-center rounded-lg text-foreground transition-colors after:absolute after:-inset-1 hover:bg-accent/10 disabled:pointer-events-none disabled:opacity-25"
						onclick={() => skipBy(-SKIP_SECS)}
						disabled={!playback.now}
						aria-label={t('player.skip_back', { seconds: SKIP_SECS })}
					>
						<HugeiconsIcon icon={GoBackward15SecIcon} class="h-5 w-5" />
					</button>
				{/if}
				<Button
					variant="default"
					size="icon"
					data-play-button
					class="rounded-full"
					onclick={() => api.togglePause()}
					disabled={!playback.now}
					aria-label={playback.paused ? t('player.play') : t('player.pause')}
				>
					<HugeiconsIcon icon={PauseIcon} altIcon={PlayIcon} showAlt={playback.paused} class="h-5 w-5" />
				</Button>
				{#if episode}
					<button
						type="button"
						class="relative flex h-8 w-8 shrink-0 items-center justify-center rounded-lg text-foreground transition-colors after:absolute after:-inset-1 hover:bg-accent/10 disabled:pointer-events-none disabled:opacity-25"
						onclick={() => skipBy(SKIP_SECS)}
						disabled={!playback.now}
						aria-label={t('player.skip_forward', { seconds: SKIP_SECS })}
					>
						<HugeiconsIcon icon={GoForward15SecIcon} class="h-5 w-5" />
					</button>
				{/if}
				<button
					type="button"
					class="relative flex h-8 w-8 shrink-0 items-center justify-center rounded-lg text-foreground transition-colors after:absolute after:-inset-1 hover:bg-accent/10 disabled:pointer-events-none disabled:opacity-25"
					onclick={() => api.nextTrack()}
					disabled={!playback.now}
					aria-label={t('player.next')}
				>
					<HugeiconsIcon icon={NextIcon} class="h-5 w-5" />
				</button>
				<button
					type="button"
					class="relative flex h-8 w-8 shrink-0 items-center justify-center rounded-lg text-muted-foreground transition-colors after:absolute after:-inset-1 hover:bg-accent/10 hover:text-foreground disabled:pointer-events-none disabled:opacity-25"
					onclick={cycleRepeat}
					disabled={!playback.now}
					aria-label={t('player.repeat_state', {
						state: repeat === 'off' ? t('player.repeat_off') : repeat === 'one' ? t('player.repeat_one') : t('player.repeat_all')
					})}
					aria-pressed={repeat !== 'off'}
				>
					<HugeiconsIcon
						icon={RepeatIcon}
						altIcon={RepeatOne01Icon}
						showAlt={repeat === 'one'}
						class="h-4 w-4 {repeat !== 'off' ? 'text-primary' : 'text-muted-foreground'}"
					/>
				</button>
			</div>
			{#if !link.remote}
				<div class="group/vol relative flex items-center gap-1">
					<button
						type="button"
						class="relative flex h-8 w-8 shrink-0 items-center justify-center rounded-lg text-muted-foreground transition-colors after:absolute after:-inset-1 hover:bg-accent/10 hover:text-foreground"
						onclick={toggleMute}
						aria-label={playback.volume === 0 ? t('player.unmute') : t('player.mute')}
					>
						<HugeiconsIcon icon={VolumeHighIcon} altIcon={VolumeMute02Icon} showAlt={playback.volume === 0} class="h-4 w-4" />
					</button>
					<input
						type="range"
						class="range w-full flex-1"
						style="--pct:{playback.volume}%"
						min="0"
						max="100"
						value={playback.volume}
						oninput={onVolume}
						onchange={onVolumeCommit}
						onwheel={wheelVolume}
						aria-label={t('player.volume')}
						aria-valuetext={volumePct}
					/>
					<span class="whitespace-nowrap text-xs tabular-nums text-muted-foreground" aria-hidden="true">{volumePct}</span>
				</div>
			{/if}
		</div>
	{:else}
		<!-- Compact strip below 1180 px: cover (opens view), play/pause, expand. -->
		<div class="flex min-h-0 flex-1 flex-col items-center justify-between py-2">
			<button
				type="button"
				data-np-cover-open
				onclick={() => openPlayerView()}
				disabled={!playback.now}
				class="relative block h-11 w-11 shrink-0 overflow-hidden rounded-lg disabled:opacity-40"
				aria-label={t('player.open_player')}
				title={t('player.open_player')}
			>
				{#if playback.now?.thumbnail}
					<img data-player-art src={thumb(playback.now.thumbnail, 120)} alt="" class="h-full w-full object-cover" />
				{:else}
					<span data-player-art class="flex h-full w-full items-center justify-center bg-primary/10 text-primary"
						><LogoMark class="size-2/3" /></span
					>
				{/if}
			</button>
			<Button
				variant="default"
				size="icon"
				data-play-button
				class="size-11 shrink-0 rounded-full"
				onclick={() => api.togglePause()}
				disabled={!playback.now}
				aria-label={playback.paused ? t('player.play') : t('player.pause')}
			>
				<HugeiconsIcon icon={PauseIcon} altIcon={PlayIcon} showAlt={playback.paused} class="h-5 w-5" />
			</Button>
			<button
				type="button"
				data-np-expand
				onclick={() => openPlayerView()}
				disabled={!playback.now}
				class="relative flex h-11 w-11 shrink-0 items-center justify-center rounded-lg text-muted-foreground transition-colors hover:bg-accent/10 hover:text-foreground disabled:pointer-events-none disabled:opacity-40"
				aria-label={t('player.open_player')}
				title={t('player.open_player')}
			>
				<HugeiconsIcon icon={ArrowExpand01Icon} class="h-5 w-5" />
			</button>
		</div>
	{/if}
</footer>
