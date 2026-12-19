<script lang="ts">
	// Downloads (S3): everything pinned on this computer, active jobs, failed jobs, and the
	// storage budget. State is live from Rust events through `offline.svelte.ts`; the page only owns
	// its filter, the custom-budget editor and the confirmation dialogs.
	import { onMount } from 'svelte';
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import {
		Download01Icon,
		Delete02Icon,
		RefreshIcon,
		Cancel01Icon,
		PlayIcon,
		ShuffleIcon,
		Alert02Icon,
		CloudOffIcon,
		CheckmarkCircle02Icon,
		Loading03Icon,
		MoreHorizontalIcon,
		Settings02Icon
	} from '@hugeicons/core-free-icons';
	import * as api from '$lib/api';
	import type { OfflineJob, OfflineTrack, SongItem } from '$lib/api';
	import { Button, buttonVariants } from '$lib/components/ui/button';
	import * as Popover from '$lib/components/ui/popover';
	import * as Select from '$lib/components/ui/select';
	import { Switch } from '$lib/components/ui/switch';
	import TrackRow from '$lib/components/TrackRow.svelte';
	import TrackRowSkeleton from '$lib/components/TrackRowSkeleton.svelte';
	import { t } from '$lib/i18n.svelte';
	import {
		activeCount,
		cancelDownload,
		clearDownloads,
		failedCount,
		offline,
		offlineErrorText,
		refreshOffline,
		removeDownload,
		retryDownload,
		downloadSongs,
		setOfflineBudget,
		setOfflineOnly,
		setOfflineQuality
	} from '$lib/offline.svelte';
	import {
		BUDGET_PRESETS,
		budgetPercent,
		formatBytes,
		formatBudget,
		normalizeQuality,
		parseBudget,
		progressPercent,
		trimGb,
		type OfflineQualityValue
	} from '$lib/offline';
	import { openAddToPlaylist, openPlayer, playback, toast } from '$lib/player.svelte';

	type Filter = 'all' | 'active' | 'failed';

	let filter = $state<Filter>('all');
	let confirmRemove = $state<OfflineTrack | null>(null);
	let confirmClear = $state(false);
	let removing = $state(false);
	let clearing = $state(false);
	let customOpen = $state(false);
	let customValue = $state('');
	let budgetError = $state('');
	let budgetBusy = $state(false);
	let settingsOpen = $state(false);
	let moreOpen = $state(false);

	const snapshot = $derived(offline.snapshot);
	const quality = $derived(normalizeQuality(snapshot.quality));
	const tracks = $derived([...snapshot.tracks].sort((a, b) => b.downloadedAt - a.downloadedAt));
	const missingTracks = $derived(tracks.filter((tr) => tr.status !== 'ready'));
	const readyTracks = $derived(tracks.filter((tr) => tr.status === 'ready'));
	const jobs = $derived([...snapshot.queue].sort((a, b) => a.addedAt - b.addedAt));
	const activeJobs = $derived(jobs.filter((j) => j.state === 'queued' || j.state === 'running'));
	const failedJobs = $derived(jobs.filter((j) => j.state === 'failed'));
	const usedPercent = $derived(budgetPercent(snapshot.usedBytes, snapshot.budgetBytes));
	const budgetValue = $derived.by(() => {
		const gb = snapshot.budgetGb;
		if (gb === null) return 'off';
		const key = trimGb(gb);
		return (BUDGET_PRESETS as readonly string[]).includes(key) ? key : 'custom';
	});
	const budgetLabel = $derived.by(() => {
		const gb = snapshot.budgetGb;
		if (gb === null) return t('downloads.budget_unlimited');
		if (budgetValue === 'custom') return `${t('downloads.budget_custom')} · ${formatBudget(gb)}`;
		return `${trimGb(gb)} GB`;
	});
	const showActive = $derived(filter !== 'failed' && activeJobs.length > 0);
	const showFailed = $derived(filter !== 'active' && (failedJobs.length > 0 || missingTracks.length > 0));
	const showDownloaded = $derived(filter !== 'active' && filter !== 'failed' && readyTracks.length > 0);
	const showEmpty = $derived(
		!offline.refreshing &&
			tracks.length === 0 &&
			activeJobs.length === 0 &&
			failedJobs.length === 0
	);
	const filterEmpty = $derived(
		!showEmpty &&
			!showActive &&
			!showFailed &&
			!showDownloaded &&
			(filter !== 'all' || (activeJobs.length === 0 && readyTracks.length === 0 && failedJobs.length === 0))
	);
	const totalCount = $derived(tracks.length + activeJobs.length + failedJobs.length);
	const budgetTone = $derived(usedPercent >= 95 ? 'bg-destructive' : usedPercent >= 80 ? 'bg-amber-500' : 'bg-primary');

	onMount(() => {
		void refreshOffline();
	});

	function playAt(videoId: string) {
		const list: SongItem[] = readyTracks.map((tr) => tr.song);
		const index = readyTracks.findIndex((tr) => tr.videoId === videoId);
		if (index < 0) return;
		openPlayer();
		api
			.playPlaylist(list, index, undefined, t('downloads.title'))
			.catch((e) => toast.error(String(e)));
	}

	function shuffleAll() {
		const list: SongItem[] = readyTracks.map((tr) => tr.song);
		if (!list.length) return;
		openPlayer();
		api
			.playPlaylist(list, null, undefined, t('downloads.title'), true)
			.catch((e) => toast.error(String(e)));
	}

	async function doRemove() {
		const tr = confirmRemove;
		if (!tr || removing) return;
		removing = true;
		try {
			await removeDownload(tr.videoId);
			confirmRemove = null;
		} finally {
			removing = false;
		}
	}

	async function doClear() {
		if (clearing) return;
		clearing = true;
		try {
			await clearDownloads();
			confirmClear = false;
		} finally {
			clearing = false;
		}
	}

	async function chooseQuality(q: OfflineQualityValue) {
		if (q === quality) return;
		await setOfflineQuality(q);
	}

	async function chooseBudget(value: string) {
		budgetError = '';
		if (value === 'custom') {
			customValue = snapshot.budgetGb !== null && budgetValue === 'custom' ? trimGb(snapshot.budgetGb) : '';
			customOpen = true;
			return;
		}
		customOpen = false;
		budgetBusy = true;
		try {
			const ok = await setOfflineBudget(value);
			if (!ok) toast.error(t('downloads.budget_invalid'));
		} finally {
			budgetBusy = false;
		}
	}

	async function saveCustomBudget() {
		const parsed = parseBudget(customValue);
		if (!parsed.ok) {
			budgetError = t('downloads.budget_invalid');
			return;
		}
		budgetError = '';
		budgetBusy = true;
		try {
			const ok = await setOfflineBudget(parsed.value);
			if (ok) customOpen = false;
			else budgetError = t('downloads.budget_invalid');
		} finally {
			budgetBusy = false;
		}
	}

	function jobPercent(job: OfflineJob): number {
		return progressPercent(job.progressBytes, job.totalBytes);
	}

	async function retryMissing(tr: OfflineTrack) {
		await removeDownload(tr.videoId);
		await downloadSongs([tr.song]);
	}

	function jobError(job: OfflineJob): string {
		const raw = job.error ?? '';
		if (!raw) return t('downloads.failed_generic');
		if (/budget/i.test(raw)) return t('toasts.offline_budget_reached');
		return raw;
	}

	function switchFilter(next: Filter) {
		filter = next;
	}
</script>

<div class="p-6">
	<!-- Hero card: title, subtitle, storage meter and the page's actions. The three download
	     settings live in the gear popover; Clear all lives in the overflow menu. -->
	<section class="relative mb-6 overflow-hidden rounded-2xl border bg-card">
		<div
			class="pointer-events-none absolute inset-0 bg-[radial-gradient(120%_140%_at_0%_0%,color-mix(in_oklab,var(--primary)_16%,transparent),transparent_55%)]"
		></div>
		<div class="relative flex flex-wrap items-start gap-4 p-5">
			<div
				class="flex h-16 w-16 shrink-0 items-center justify-center rounded-2xl bg-primary/12 text-primary"
			>
				<HugeiconsIcon icon={Download01Icon} class="h-8 w-8" strokeWidth={1.8} />
			</div>
			<div class="min-w-0 flex-1 basis-72">
				<h1 class="font-heading text-2xl font-bold tracking-tight">{t('downloads.title')}</h1>
				<p class="mt-0.5 max-w-prose text-sm text-muted-foreground">{t('downloads.subtitle')}</p>

				<div class="mt-4 max-w-xl">
					<div class="mb-1.5 flex items-baseline justify-between gap-3 text-xs">
						<span class="font-medium tabular-nums text-foreground">
							{snapshot.budgetBytes === null
								? t('downloads.storage_unlimited', { used: formatBytes(snapshot.usedBytes) })
								: t('downloads.storage_used', {
										used: formatBytes(snapshot.usedBytes),
										budget: formatBytes(snapshot.budgetBytes)
									})}
						</span>
						{#if snapshot.budgetBytes !== null}
							<span class="tabular-nums text-muted-foreground">{usedPercent}%</span>
						{/if}
					</div>
					<div
						class="h-2 overflow-hidden rounded-full bg-muted"
						role="progressbar"
						aria-valuemin={0}
						aria-valuemax={100}
						aria-valuenow={snapshot.budgetBytes === null ? undefined : usedPercent}
						aria-label={t('downloads.settings_budget_title')}
					>
						<div
							class="h-full rounded-full transition-[width] duration-500 ease-out motion-reduce:transition-none {budgetTone}"
							style="width: {snapshot.budgetBytes === null ? (snapshot.usedBytes > 0 ? 100 : 0) : usedPercent}%"
						></div>
					</div>
				</div>
			</div>

			<div class="flex shrink-0 flex-wrap items-center gap-2">
				<Button class="gap-2 rounded-full" disabled={readyTracks.length === 0} onclick={() => playAt(readyTracks[0]?.videoId ?? '')}>
					<HugeiconsIcon icon={PlayIcon} class="h-4 w-4" /> {t('common.play_all')}
				</Button>
				<Button
					variant="outline"
					size="icon-sm"
					class="relative cursor-pointer rounded-full after:absolute after:-inset-1 after:content-['']"
					disabled={readyTracks.length === 0}
					onclick={shuffleAll}
					aria-label={t('common.shuffle_all')}
					title={t('common.shuffle_all')}
				>
					<HugeiconsIcon icon={ShuffleIcon} class="h-4 w-4" />
				</Button>
				<Popover.Root bind:open={settingsOpen}>
					<Popover.Trigger
						class="{buttonVariants({ variant: 'outline', size: 'icon-sm' })} relative cursor-pointer rounded-full after:absolute after:-inset-1 after:content-['']"
						aria-label={t('nav.settings')}
						title={t('nav.settings')}
					>
						<span class="relative">
							<HugeiconsIcon icon={Settings02Icon} class="size-4" />
							{#if snapshot.offlineOnly}
								<span class="absolute -right-0.5 -top-0.5 size-1.5 rounded-full bg-accent" aria-hidden="true"></span>
							{/if}
						</span>
					</Popover.Trigger>
					<Popover.Content side="bottom" align="end" sideOffset={6} class="w-[min(24rem,calc(100vw-4rem))] gap-4 p-4">
						<div class="flex items-start justify-between gap-3">
							<div class="min-w-0">
								<div class="flex items-center gap-1.5 text-sm font-medium">
									<HugeiconsIcon icon={CloudOffIcon} class="h-4 w-4 text-primary" />
									{t('downloads.settings_offline_title')}
								</div>
								<p class="mt-1 text-xs leading-relaxed text-muted-foreground">
									{t('downloads.settings_offline_desc')}
								</p>
							</div>
							<Switch
								checked={snapshot.offlineOnly}
								onCheckedChange={(v) => void setOfflineOnly(Boolean(v))}
								aria-label={t('downloads.settings_offline_title')}
							/>
						</div>

						<div>
							<div class="text-sm font-medium">{t('downloads.settings_quality_title')}</div>
							<div class="mt-2 inline-flex rounded-lg border bg-muted/40 p-0.5" role="group" aria-label={t('downloads.settings_quality_title')}>
								{#each [{ id: 'high', label: t('downloads.quality_short_high') }, { id: 'data_saver', label: t('downloads.quality_short_data_saver') }] as opt (opt.id)}
									<button
										class="rounded-md px-3 py-1 text-xs font-medium transition-colors {quality === opt.id
											? 'bg-primary text-primary-foreground shadow-sm'
											: 'text-muted-foreground hover:text-foreground'}"
										aria-pressed={quality === opt.id}
										onclick={() => void chooseQuality(opt.id as OfflineQualityValue)}
									>
										{opt.label}
									</button>
								{/each}
							</div>
						</div>

						<div>
							<div class="text-sm font-medium">{t('downloads.settings_budget_title')}</div>
							<Select.Root type="single" value={budgetValue} onValueChange={(v) => void chooseBudget(String(v))}>
								<Select.Trigger class="mt-1.5 h-8 w-full max-w-56" aria-label={t('downloads.settings_budget_title')}>
									<span class="flex-1 truncate text-left text-xs">{budgetLabel}</span>
								</Select.Trigger>
								<Select.Content>
									{#each BUDGET_PRESETS as preset (preset)}
										<Select.Item
											value={preset}
											label={preset === 'off' ? t('downloads.budget_off') : `${preset} GB`}
										>
											{preset === 'off' ? t('downloads.budget_off') : `${preset} GB`}
										</Select.Item>
									{/each}
									<Select.Item value="custom" label={t('downloads.budget_custom')}>
										{t('downloads.budget_custom')}
									</Select.Item>
								</Select.Content>
							</Select.Root>
							{#if customOpen}
								<form
									class="mt-2 flex items-start gap-1.5"
									onsubmit={(e) => {
										e.preventDefault();
										void saveCustomBudget();
									}}
								>
									<input
										type="number"
										min="0.1"
										max="10000"
										step="0.5"
										bind:value={customValue}
										placeholder={t('downloads.budget_gb_label')}
										aria-label={t('downloads.budget_gb_label')}
										class="h-8 w-24 rounded-md border bg-background px-2 text-xs tabular-nums outline-none focus-visible:ring-2 focus-visible:ring-ring"
									/>
									<Button type="submit" variant="outline" size="sm" class="h-8" disabled={budgetBusy}>
										{t('downloads.budget_save')}
									</Button>
								</form>
								{#if budgetError}
									<p class="mt-1 text-xs text-destructive" role="alert">{budgetError}</p>
								{/if}
							{/if}
						</div>
					</Popover.Content>
				</Popover.Root>
				{#if tracks.length > 0}
					<Popover.Root bind:open={moreOpen}>
						<Popover.Trigger
							class="{buttonVariants({ variant: 'outline', size: 'icon-sm' })} relative cursor-pointer rounded-full after:absolute after:-inset-1 after:content-['']"
							aria-label={t('a11y.more_options')}
						>
							<HugeiconsIcon icon={MoreHorizontalIcon} class="size-4" />
						</Popover.Trigger>
						<Popover.Content side="bottom" align="end" sideOffset={6} class="w-auto min-w-48 gap-0.5 p-1">
							<button
								class="flex w-full cursor-pointer items-center gap-2 rounded-md px-2.5 py-1.5 text-left text-sm text-destructive transition hover:bg-muted"
								onclick={() => {
									moreOpen = false;
									confirmClear = true;
								}}
							>
								<HugeiconsIcon icon={Delete02Icon} class="h-4 w-4" /> {t('downloads.clear_all')}
							</button>
						</Popover.Content>
					</Popover.Root>
				{/if}
			</div>
		</div>
	</section>

	<!-- Filters -->
	<div class="mb-4 flex flex-wrap items-center gap-2" role="tablist" aria-label={t('downloads.title')}>
		{@render filterPill('all', t('downloads.filter_all'), totalCount)}
		{@render filterPill('active', t('downloads.filter_active'), activeCount())}
		{@render filterPill('failed', t('downloads.filter_failed'), failedCount() + missingTracks.length)}
	</div>

	{#if !offline.loaded && !offline.refreshing}
		{#each Array(5) as _, i (i)}
			<TrackRowSkeleton />
		{/each}
	{:else if showEmpty}
		<!-- First-run empty state -->
		<div class="flex flex-col items-center justify-center rounded-2xl border border-dashed px-6 py-16 text-center">
			<div class="flex h-14 w-14 items-center justify-center rounded-2xl bg-primary/10 text-primary">
				<HugeiconsIcon icon={Download01Icon} class="h-7 w-7" strokeWidth={1.8} />
			</div>
			<h2 class="mt-4 font-heading text-lg font-bold tracking-tight">{t('downloads.empty_title')}</h2>
			<p class="mt-1 max-w-md text-sm leading-relaxed text-muted-foreground">
				{t('downloads.empty_desc')}
			</p>
		</div>
	{:else}
		<div class="content-in">
			{#if showActive}
				<section class="mb-6">
					<h2 class="mb-2 flex items-baseline gap-2 font-heading text-base font-bold tracking-tight">
						{t('downloads.in_progress_heading')}
						<span class="text-xs font-medium tabular-nums text-muted-foreground">{activeJobs.length}</span>
					</h2>
					<div class="overflow-hidden rounded-xl border bg-card">
						{#each activeJobs as job, i (job.videoId)}
							{@const pct = jobPercent(job)}
							{@const running = job.state === 'running'}
							<div class="flex items-center gap-3 px-3 py-2.5 {i > 0 ? 'border-t' : ''}">
								<div class="relative h-10 w-10 shrink-0 overflow-hidden rounded-md bg-muted">
									{#if job.song.thumbnail}
										<img src={job.song.thumbnail} alt="" class="h-full w-full object-cover" loading="lazy" />
									{/if}
								</div>
								<div class="min-w-0 flex-1">
									<div class="flex items-baseline justify-between gap-3">
										<div class="min-w-0">
											<div class="truncate text-sm font-medium">{job.song.title}</div>
											<div class="truncate text-xs text-muted-foreground">{job.song.artists}</div>
										</div>
										<span class="shrink-0 text-xs tabular-nums text-muted-foreground">
											{#if !running}
												{t('downloads.queued')}
											{:else if job.totalBytes > 0}
												{t('downloads.downloading_percent', { percent: pct })}
											{:else}
												{t('downloads.starting')}
											{/if}
										</span>
									</div>
									<div class="mt-2 h-1.5 overflow-hidden rounded-full bg-muted">
										{#if running && job.totalBytes <= 0}
											<div class="h-full w-1/3 animate-pulse rounded-full bg-primary motion-reduce:animate-none motion-reduce:w-full"></div>
										{:else}
											<div
												class="h-full rounded-full bg-primary transition-[width] duration-300 ease-out motion-reduce:transition-none"
												style="width: {running ? pct : 0}%"
											></div>
										{/if}
									</div>
								</div>
								<Button
									variant="ghost"
									size="icon"
									class="h-8 w-8 shrink-0 text-muted-foreground hover:text-foreground"
									title={t('downloads.action_cancel')}
									aria-label={t('downloads.action_cancel')}
									onclick={() => void cancelDownload(job.videoId)}
								>
									<HugeiconsIcon icon={Cancel01Icon} class="h-4 w-4" />
								</Button>
							</div>
						{/each}
					</div>
				</section>
			{/if}

			{#if showFailed}
				<section class="mb-6">
					<h2 class="mb-2 flex items-baseline gap-2 font-heading text-base font-bold tracking-tight">
						{t('downloads.failed_heading')}
						<span class="text-xs font-medium tabular-nums text-muted-foreground">{failedJobs.length + missingTracks.length}</span>
					</h2>
					<div class="overflow-hidden rounded-xl border border-destructive/25 bg-card">
						{#each failedJobs as job, i (job.videoId)}
							<div class="flex items-center gap-3 px-3 py-2.5 {i > 0 ? 'border-t' : ''}">
								<div class="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-destructive/10 text-destructive">
									<HugeiconsIcon icon={Alert02Icon} class="h-5 w-5" />
								</div>
								<div class="min-w-0 flex-1">
									<div class="truncate text-sm font-medium">{job.song.title}</div>
									<div class="truncate text-xs text-muted-foreground">{jobError(job)}</div>
								</div>
								<Button
									variant="outline"
									size="sm"
									class="h-7 shrink-0 gap-1.5 px-2 text-xs"
									onclick={() => void retryDownload(job.videoId)}
								>
									<HugeiconsIcon icon={RefreshIcon} class="h-3.5 w-3.5" /> {t('downloads.retry')}
								</Button>
								<Button
									variant="ghost"
									size="icon"
									class="h-7 w-7 shrink-0 text-muted-foreground hover:text-destructive"
									title={t('downloads.remove')}
									aria-label={t('downloads.remove')}
									onclick={() => void cancelDownload(job.videoId)}
								>
									<HugeiconsIcon icon={Cancel01Icon} class="h-4 w-4" />
								</Button>
							</div>
						{/each}
						{#each missingTracks as tr, i (tr.videoId)}
							<div class="flex items-center gap-3 px-3 py-2.5 {failedJobs.length > 0 || i > 0 ? 'border-t' : ''}">
								<div class="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-amber-500/10 text-amber-500">
									<HugeiconsIcon icon={Alert02Icon} class="h-5 w-5" />
								</div>
								<div class="min-w-0 flex-1">
									<div class="truncate text-sm font-medium">{tr.song.title}</div>
									<div class="truncate text-xs text-muted-foreground">
										{t('downloads.missing_file')} · {tr.song.artists}
									</div>
								</div>
								<Button
									variant="outline"
									size="sm"
									class="h-7 shrink-0 gap-1.5 px-2 text-xs"
									onclick={() => void retryMissing(tr)}
								>
									<HugeiconsIcon icon={Download01Icon} class="h-3.5 w-3.5" /> {t('downloads.action_retry')}
								</Button>
								<Button
									variant="ghost"
									size="icon"
									class="h-7 w-7 shrink-0 text-muted-foreground hover:text-destructive"
									title={t('downloads.action_remove')}
									aria-label={t('downloads.action_remove')}
									onclick={() => (confirmRemove = tr)}
								>
									<HugeiconsIcon icon={Delete02Icon} class="h-4 w-4" />
								</Button>
							</div>
						{/each}
					</div>
				</section>
			{/if}

			{#if showDownloaded}
				<section>
					<h2 class="mb-2 flex items-baseline gap-2 font-heading text-base font-bold tracking-tight">
						{t('downloads.downloaded_heading')}
						<span class="text-xs font-medium tabular-nums text-muted-foreground">{readyTracks.length}</span>
					</h2>
					{#each readyTracks as tr, i (tr.videoId)}
						{@const song = tr.song}
						<TrackRow
							{song}
							index={i}
							lazy
							active={playback.now?.videoId === tr.videoId}
							onplay={() => playAt(tr.videoId)}
							onAdd={() => openAddToPlaylist(song)}
						>
							{#snippet trailing()}
								<span
									class="hidden min-w-[4.5rem] text-right text-[11px] tabular-nums text-muted-foreground sm:inline"
									title={t('downloads.item_meta', {
										quality: tr.quality === 'data_saver' ? t('downloads.quality_short_data_saver') : t('downloads.quality_short_high'),
										size: formatBytes(tr.bytes)
									})}
								>
									{formatBytes(tr.bytes)}
								</span>
								<Button
									variant="ghost"
									size="icon"
									class="h-7 w-7 shrink-0 text-muted-foreground hover:text-destructive"
									title={t('downloads.action_remove')}
									aria-label={t('downloads.action_remove')}
									onclick={(e) => {
										e.stopPropagation();
										confirmRemove = tr;
									}}
								>
									<HugeiconsIcon icon={Delete02Icon} class="h-3.5 w-3.5" />
								</Button>
							{/snippet}
						</TrackRow>
					{/each}
				</section>
			{/if}

			{#if filterEmpty}
				<div class="flex flex-col items-center justify-center rounded-2xl border border-dashed px-6 py-12 text-center">
					{#if filter === 'failed'}
						<HugeiconsIcon icon={CheckmarkCircle02Icon} class="h-8 w-8 text-primary" />
						<h2 class="mt-3 font-heading text-base font-bold">{t('downloads.empty_filter_title')}</h2>
						<p class="mt-1 text-sm text-muted-foreground">{t('downloads.empty_filter_desc')}</p>
					{:else if filter === 'active' && activeJobs.length > 0}
						<div class="flex items-center gap-2 text-sm text-muted-foreground"><HugeiconsIcon icon={Loading03Icon} class="h-4 w-4 animate-spin motion-reduce:animate-none" /> {t('downloads.in_progress_heading')}</div>
					{:else}
						<h2 class="font-heading text-base font-bold">{t('downloads.empty_filter_title')}</h2>
						<p class="mt-1 text-sm text-muted-foreground">{t('downloads.empty_filter_desc')}</p>
					{/if}
				</div>
			{/if}
		</div>
	{/if}
</div>

{#snippet filterPill(id: Filter, label: string, count: number)}
	<button
		role="tab"
		aria-selected={filter === id}
		class="inline-flex items-center gap-1.5 rounded-full border px-3 py-1.5 text-xs font-medium transition-colors {filter === id
			? 'border-primary/40 bg-primary/12 text-primary'
			: 'border-border text-muted-foreground hover:bg-accent/40 hover:text-foreground'}"
		onclick={() => switchFilter(id)}
	>
		{label}
		<span class="rounded-full bg-background/60 px-1.5 text-[10px] tabular-nums {filter === id ? 'text-primary' : 'text-muted-foreground'}">{count}</span>
	</button>
{/snippet}

<!-- Per-track removal confirmation -->
{#if confirmRemove}
	<div class="fixed inset-0 z-[80] flex items-center justify-center p-4">
		<button
			class="absolute inset-0 bg-black/50 backdrop-blur-[2px]"
			aria-label={t('common.cancel')}
			onclick={() => !removing && (confirmRemove = null)}
		></button>
		<div
			role="alertdialog"
			aria-modal="true"
			aria-labelledby="remove-dl-title"
			class="relative w-full max-w-sm animate-in rounded-2xl border bg-card p-5 shadow-2xl duration-150 fade-in-0 zoom-in-95"
		>
			<h2 id="remove-dl-title" class="font-heading text-base font-bold">{t('downloads.remove_title')}</h2>
			<p class="mt-1.5 text-sm leading-relaxed text-muted-foreground">
				{t('downloads.remove_desc', { title: confirmRemove.song.title })}
			</p>
			<div class="mt-4 flex justify-end gap-2">
				<Button variant="outline" size="sm" disabled={removing} onclick={() => (confirmRemove = null)}>
					{t('downloads.cancel')}
				</Button>
				<Button variant="destructive" size="sm" disabled={removing} onclick={() => void doRemove()}>
					{removing ? t('common.loading') : t('downloads.remove')}
				</Button>
			</div>
		</div>
	</div>
{/if}

<!-- Remove-all confirmation -->
{#if confirmClear}
	<div class="fixed inset-0 z-[80] flex items-center justify-center p-4">
		<button
			class="absolute inset-0 bg-black/50 backdrop-blur-[2px]"
			aria-label={t('common.cancel')}
			onclick={() => !clearing && (confirmClear = false)}
		></button>
		<div
			role="alertdialog"
			aria-modal="true"
			aria-labelledby="clear-dl-title"
			class="relative w-full max-w-sm animate-in rounded-2xl border bg-card p-5 shadow-2xl duration-150 fade-in-0 zoom-in-95"
		>
			<h2 id="clear-dl-title" class="font-heading text-base font-bold">{t('downloads.clear_title')}</h2>
			<p class="mt-1.5 text-sm leading-relaxed text-muted-foreground">
				{t('downloads.clear_desc', { count: tracks.length })}
			</p>
			<div class="mt-4 flex justify-end gap-2">
				<Button variant="outline" size="sm" disabled={clearing} onclick={() => (confirmClear = false)}>
					{t('downloads.cancel')}
				</Button>
				<Button variant="destructive" size="sm" disabled={clearing} onclick={() => void doClear()}>
					{clearing ? t('common.loading') : t('downloads.clear_confirm')}
				</Button>
			</div>
		</div>
	</div>
{/if}
