<script lang="ts">
	// Import & Sync Hub (S2). Spotify account sync lives at the top; below it the account-free
	// ways in: a link from any supported service, or an export file / CSV. The work is all Rust's
	// (`spotify_sync.rs`, `providers.rs`, `import.rs`); this page only writes settings, asks for a
	// sync pass and draws the state events carry.
	import { onMount } from 'svelte';
	import { goto } from '$app/navigation';
	import { open as pickFile } from '@tauri-apps/plugin-dialog';
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import {
		Alert02Icon,
		AppleMusicIcon,
		ArrowDown01Icon,
		ArrowRight01Icon,
		Cancel01Icon,
		CheckmarkCircle02Icon,
		Copy01Icon,
		ExternalLinkIcon,
		FileSpreadsheetIcon,
		FolderImportIcon,
		GlobeIcon,
		HeartIcon,
		Link01Icon,
		Loading03Icon,
		MusicNote01Icon,
		RefreshIcon,
		SpotifyIcon
	} from '@hugeicons/core-free-icons';
	import * as api from '$lib/api';
	import type { SyncRow } from '$lib/api';
	import { Button } from '$lib/components/ui/button';
	import { Input } from '$lib/components/ui/input';
	import * as Select from '$lib/components/ui/select';
	import { Switch } from '$lib/components/ui/switch';
	import ExperimentalBadge from '$lib/components/ExperimentalBadge.svelte';
	import { copyText } from '$lib/clipboard';
	import { thumb } from '$lib/thumb';
	import { t } from '$lib/i18n.svelte';
	import { importError, imp, openImport, readFile } from '$lib/import.svelte';
	import { library, refreshLocalPlaylists, toast } from '$lib/player.svelte';
	import {
		cancelSyncConnect,
		connectSync,
		disconnectSync,
		loadSync,
		openSyncReview,
		setSyncRow,
		sync,
		syncAgo,
		syncNow
	} from '$lib/sync.svelte';

	const SPOTIFY_DASHBOARD = 'https://developer.spotify.com/dashboard';
	const SPOTIFY_PRIVACY = 'https://www.spotify.com/account/privacy/';
	const NEW_TARGET = '__new__';

	const S = $derived(sync.state);
	const status = $derived(S?.status ?? 'disconnected');
	const connected = $derived(status !== 'disconnected' && !!S?.connected);
	const needsReconnect = $derived(status === 'reconnect');
	const progress = $derived(S?.progress ?? { running: false, current: null, done: 0, total: 0 });
	const rows = $derived(S?.rows ?? []);
	const orderedRows = $derived.by(() => {
		const liked = rows.filter((r) => r.kind === 'liked');
		const rest = rows.filter((r) => r.kind !== 'liked');
		return [...liked, ...rest];
	});
	const selectedCount = $derived(rows.filter((r) => r.selected).length);
	const localPlaylists = $derived(library.items.filter((i) => api.isLocalPlaylist(i.id)));
	const currentName = $derived.by(() => {
		const id = progress.current;
		if (!id) return '';
		const row = rows.find((r) => r.playlistId === id);
		if (!row) return '';
		return row.kind === 'liked' ? t('import.liked_songs') : row.name;
	});
	const progressPct = $derived(
		progress.total > 0 ? Math.min(100, Math.round((progress.done / progress.total) * 100)) : 0
	);

	const rowName = (row: SyncRow) => (row.kind === 'liked' ? t('import.liked_songs') : row.name);

	// --- client id -------------------------------------------------------------------------------

	let clientId = $state('');
	let seeded = false;
	let savedFlash = $state(false);
	let savedTimer: ReturnType<typeof setTimeout> | undefined;
	let copied = $state(false);
	let copyTimer: ReturnType<typeof setTimeout> | undefined;

	// The saved id arrives once from Rust; typing after that is never overwritten by an event.
	$effect(() => {
		const s = sync.state;
		if (!seeded && s) {
			clientId = s.clientId;
			seeded = true;
		}
	});
	const dirty = $derived(clientId.trim() !== (S?.clientId ?? ''));

	async function saveClientId(): Promise<boolean> {
		const value = clientId.trim();
		if (value === (S?.clientId ?? '')) return true;
		try {
			await api.setSetting('spotify_client_id', value);
			clientId = value;
			if (sync.state) sync.state.clientId = value;
			savedFlash = true;
			clearTimeout(savedTimer);
			savedTimer = setTimeout(() => (savedFlash = false), 2000);
			return true;
		} catch (e) {
			toast.error(String(e));
			return false;
		}
	}

	async function connect() {
		if (sync.connecting) return;
		if (!(await saveClientId())) return;
		await connectSync();
	}

	async function copyRedirect() {
		const uri = S?.redirectUri ?? '';
		if (!uri) return;
		try {
			await copyText(uri);
			copied = true;
			clearTimeout(copyTimer);
			copyTimer = setTimeout(() => (copied = false), 1800);
		} catch (e) {
			toast.error(String(e));
		}
	}

	function openUrl(url: string) {
		api.openExternal(url).catch((e) => toast.error(t('toasts.browser_failed', { error: String(e) })));
	}

	// --- disconnect (two-step, never a stray click) ----------------------------------------------

	let confirmDisconnect = $state(false);

	async function doDisconnect() {
		await disconnectSync();
		confirmDisconnect = false;
	}

	// --- liked songs target picker ---------------------------------------------------------------

	const likedValue = $derived.by(() => {
		const r = rows.find((x) => x.kind === 'liked');
		return r?.localPlaylistId || NEW_TARGET;
	});
	const likedLabel = $derived.by(() => {
		const r = rows.find((x) => x.kind === 'liked');
		if (!r?.localPlaylistId) return t('hub.liked_new');
		const found = localPlaylists.find((p) => p.id === r.localPlaylistId);
		return found?.title ?? t('hub.liked_missing');
	});
	function chooseLikedTarget(value: string) {
		const v = String(value ?? '');
		void setSyncRow({ playlistId: 'liked', localPlaylistId: v === NEW_TARGET ? '' : v });
	}

	// --- status wording --------------------------------------------------------------------------

	type Tone = 'ok' | 'warn' | 'bad' | 'muted';
	function statusChip(row: SyncRow): { label: string; tone: Tone } {
		switch (row.lastStatus) {
			case 'ok':
				return { label: t('hub.status_ok'), tone: 'ok' };
			case 'review':
				return { label: t('hub.status_review'), tone: 'warn' };
			case 'failed':
				return { label: t('hub.status_failed'), tone: 'bad' };
			case 'reconnect':
				return { label: t('hub.status_reconnect'), tone: 'bad' };
			case 'rate_limited':
				return { label: t('hub.status_rate_limited'), tone: 'warn' };
			case 'skipped':
				return { label: t('hub.status_skipped'), tone: 'muted' };
			case 'offline':
				return { label: t('hub.status_offline'), tone: 'warn' };
			default:
				return row.selected
					? { label: t('hub.status_idle'), tone: 'muted' }
					: { label: t('hub.status_paused'), tone: 'muted' };
		}
	}
	const toneClass: Record<Tone, string> = {
		ok: 'bg-emerald-500/12 text-emerald-600 dark:text-emerald-400',
		warn: 'bg-amber-500/15 text-amber-600 dark:text-amber-400',
		bad: 'bg-destructive/12 text-destructive',
		muted: 'bg-muted text-muted-foreground'
	};
	const hasRowError = (row: SyncRow) =>
		!!row.lastError &&
		row.selected &&
		row.lastStatus !== 'ok' &&
		row.lastStatus !== 'idle' &&
		row.lastStatus !== 'review';
	const rowBusy = (row: SyncRow) => progress.running && progress.current === row.playlistId;

	// --- add from a service ----------------------------------------------------------------------

	let link = $state('');
	let linkInput = $state<HTMLInputElement | null>(null);
	let activeSvc = $state<string | null>(null);

	const services = $derived([
		{
			id: 'spotify',
			name: t('import.service_spotify'),
			hint: t('hub.svc_spotify_hint'),
			icon: SpotifyIcon,
			tint: 'bg-[#1DB954]/12 text-[#1DB954]',
			experimental: false,
			placeholder: t('hub.placeholder_spotify')
		},
		{
			id: 'youtube_music',
			name: t('import.service_youtube_music'),
			hint: t('hub.svc_ytm_hint'),
			icon: MusicNote01Icon,
			tint: 'bg-red-500/12 text-red-500',
			experimental: false,
			placeholder: t('hub.placeholder_ytm')
		},
		{
			id: 'deezer',
			name: t('import.service_deezer'),
			hint: t('hub.svc_deezer_hint'),
			icon: MusicNote01Icon,
			tint: 'bg-violet-500/12 text-violet-500',
			experimental: false,
			placeholder: t('hub.placeholder_deezer')
		},
		{
			id: 'apple_music',
			name: t('import.service_apple_music'),
			hint: t('hub.svc_apple_hint'),
			icon: AppleMusicIcon,
			tint: 'bg-rose-500/12 text-rose-500',
			experimental: false,
			placeholder: t('hub.placeholder_apple')
		},
		{
			id: 'tidal',
			name: t('import.service_tidal'),
			hint: t('hub.svc_tidal_hint'),
			icon: GlobeIcon,
			tint: 'bg-sky-500/12 text-sky-500',
			experimental: true,
			placeholder: t('hub.placeholder_tidal')
		}
	]);
	const active = $derived(services.find((s) => s.id === activeSvc) ?? null);
	const linkPlaceholder = $derived(active?.placeholder ?? t('hub.link_placeholder'));

	function pickService(id: string) {
		activeSvc = id;
		linkInput?.focus();
	}

	function submitLink(e: Event) {
		e.preventDefault();
		const value = link.trim();
		if (!value) return;
		link = '';
		openImport(value);
	}

	async function chooseFile() {
		const path = await pickFile({
			multiple: false,
			title: t('import.choose_file'),
			filters: [{ name: t('import.file_filter'), extensions: ['zip', 'json', 'csv', 'tsv', 'tab'] }]
		});
		if (typeof path === 'string') {
			imp.preview = null;
			imp.open = true;
			readFile(path);
		}
	}

	onMount(() => {
		void loadSync();
		void refreshLocalPlaylists();
		return () => {
			clearTimeout(savedTimer);
			clearTimeout(copyTimer);
		};
	});
</script>

<div class="p-6">
	<header class="mb-6 flex items-start gap-4">
		<div
			class="flex h-14 w-14 shrink-0 items-center justify-center rounded-2xl bg-primary/12 text-primary"
		>
			<HugeiconsIcon icon={FolderImportIcon} class="h-7 w-7" strokeWidth={1.8} />
		</div>
		<div class="min-w-0">
			<h1 class="font-heading text-2xl font-bold tracking-tight">{t('hub.title')}</h1>
			<p class="mt-0.5 max-w-prose text-sm text-muted-foreground">{t('hub.subtitle')}</p>
		</div>
	</header>

	<!-- Spotify account sync -->
	<section class="relative mb-8 overflow-hidden rounded-2xl border bg-card">
		<div
			class="pointer-events-none absolute inset-0 bg-[radial-gradient(120%_140%_at_0%_0%,color-mix(in_oklab,var(--primary)_14%,transparent),transparent_55%)]"
		></div>
		<div class="relative p-5">
			<div class="flex flex-wrap items-start gap-3">
				<div
					class="flex h-11 w-11 shrink-0 items-center justify-center rounded-xl bg-[#1DB954]/12 text-[#1DB954]"
				>
					<HugeiconsIcon icon={SpotifyIcon} class="h-6 w-6" strokeWidth={1.8} />
				</div>
				<div class="min-w-0 flex-1">
					<h2 class="font-heading text-lg font-bold tracking-tight">{t('hub.spotify_title')}</h2>
					<p class="mt-0.5 max-w-prose text-sm text-muted-foreground">{t('hub.spotify_desc')}</p>
				</div>
				<span
					class="inline-flex shrink-0 items-center gap-1.5 rounded-full px-2.5 py-1 text-xs font-medium {needsReconnect
						? toneClass.bad
						: connected
							? toneClass.ok
							: toneClass.muted}"
				>
					{#if connected && !needsReconnect}
						<span class="relative flex h-1.5 w-1.5">
							<span class="absolute inline-flex h-full w-full animate-ping rounded-full bg-emerald-500 opacity-60 motion-reduce:hidden"></span>
							<span class="relative inline-flex h-1.5 w-1.5 rounded-full bg-emerald-500"></span>
						</span>
					{/if}
					{#if needsReconnect}
						{t('hub.status_reconnect')}
					{:else if connected}
						{t('hub.status_connected')}
					{:else}
						{t('hub.status_disconnected')}
					{/if}
				</span>
			</div>

			{#if !sync.loaded}
				<div class="mt-5 flex items-center gap-2 text-sm text-muted-foreground">
					<HugeiconsIcon icon={Loading03Icon} class="h-4 w-4 animate-spin motion-reduce:animate-none" />
					{t('hub.loading')}
				</div>
			{:else}
				<!-- Connection -->
				<div class="mt-5 rounded-xl border bg-background/50 p-4">
					{#if connected}
						<div class="flex flex-wrap items-center gap-x-3 gap-y-2">
							<div class="min-w-0 flex-1">
								<div class="flex items-center gap-1.5 text-sm font-medium">
									<HugeiconsIcon icon={CheckmarkCircle02Icon} class="h-4 w-4 text-emerald-500" />
									{#if S?.displayName}
										{t('hub.connected_as', { name: S.displayName })}
									{:else}
										{t('hub.status_connected')}
									{/if}
								</div>
								{#if needsReconnect}
									<p class="mt-1 text-xs text-destructive">{t('hub.reconnect_hint')}</p>
								{:else}
									<p class="mt-1 text-xs text-muted-foreground">{t('hub.connected_hint')}</p>
								{/if}
							</div>
							{#if !confirmDisconnect}
								<div class="flex flex-wrap items-center gap-2">
									<Button
										variant={needsReconnect ? 'default' : 'outline'}
										size="sm"
										class="gap-2"
										disabled={sync.connecting}
										onclick={() => void connect()}
									>
										{#if sync.connecting}
											<HugeiconsIcon icon={Loading03Icon} class="h-4 w-4 animate-spin motion-reduce:animate-none" />
										{:else}
											<HugeiconsIcon icon={RefreshIcon} class="h-4 w-4" />
										{/if}
										{t('hub.reconnect')}
									</Button>
									<Button
										variant="ghost"
										size="sm"
										class="text-muted-foreground hover:text-destructive"
										disabled={sync.disconnecting || sync.connecting}
										onclick={() => (confirmDisconnect = true)}
									>
										{t('hub.disconnect')}
									</Button>
								</div>
							{:else}
								<div class="flex flex-wrap items-center gap-2" role="group" aria-label={t('hub.disconnect_confirm')}>
									<span class="text-xs font-medium">{t('hub.disconnect_confirm')}</span>
									<Button
										variant="destructive"
										size="sm"
										disabled={sync.disconnecting}
										onclick={() => void doDisconnect()}
									>
										{t('hub.disconnect')}
									</Button>
									<Button variant="outline" size="sm" onclick={() => (confirmDisconnect = false)}>
										{t('common.cancel')}
									</Button>
								</div>
							{/if}
						</div>
					{:else if sync.connecting}
						<div class="flex flex-wrap items-center gap-3">
							<HugeiconsIcon
								icon={Loading03Icon}
								class="h-5 w-5 shrink-0 animate-spin text-primary motion-reduce:animate-none"
							/>
							<div class="min-w-0 flex-1">
								<div class="text-sm font-medium">{t('hub.connecting')}</div>
								<p class="mt-0.5 text-xs text-muted-foreground">{t('hub.connecting_hint')}</p>
							</div>
							<Button variant="outline" size="sm" class="gap-2" onclick={() => cancelSyncConnect()}>
								<HugeiconsIcon icon={Cancel01Icon} class="h-4 w-4" />
								{t('hub.cancel_connect')}
							</Button>
						</div>
					{:else}
						<div class="flex flex-wrap items-center gap-3">
							<div class="min-w-0 flex-1">
								<div class="text-sm font-medium">{t('hub.status_disconnected')}</div>
								<p class="mt-0.5 text-xs text-muted-foreground">{t('hub.connect_hint')}</p>
							</div>
							<Button
								size="sm"
								class="gap-2"
								disabled={!clientId.trim() || sync.connecting}
								onclick={() => void connect()}
							>
								<HugeiconsIcon icon={Link01Icon} class="h-4 w-4" />
								{t('hub.connect')}
							</Button>
						</div>
					{/if}

					{#if sync.connecting && connected}
						<p class="mt-2 flex items-center gap-2 text-xs text-muted-foreground">
							<HugeiconsIcon icon={Loading03Icon} class="h-3.5 w-3.5 animate-spin motion-reduce:animate-none" />
							{t('hub.connecting')}
							<button
								type="button"
								class="underline underline-offset-2 hover:text-foreground"
								onclick={() => cancelSyncConnect()}
							>
								{t('hub.cancel_connect')}
							</button>
						</p>
					{/if}

					{#if sync.connectError}
						<p class="mt-2 flex items-start gap-1.5 text-xs text-destructive" role="alert">
							<HugeiconsIcon icon={Alert02Icon} class="mt-0.5 h-3.5 w-3.5 shrink-0" />
							<span>{importError(sync.connectError)}</span>
						</p>
					{/if}

					<!-- Client ID -->
					<div class="mt-4 border-t pt-4">
						<label for="spotify-client-id" class="text-xs font-medium">{t('hub.client_id')}</label>
						<div class="mt-1.5 flex flex-wrap items-center gap-2">
							<Input
								id="spotify-client-id"
								bind:value={clientId}
								onblur={() => void saveClientId()}
								onkeydown={(e) => {
									if (e.key === 'Enter') {
										e.preventDefault();
										void saveClientId();
									}
								}}
								placeholder={t('hub.client_id_placeholder')}
								autocomplete="off"
								spellcheck={false}
								class="h-9 max-w-md font-mono text-xs"
							/>
							{#if savedFlash && !dirty}
								<span class="flex items-center gap-1 text-xs text-emerald-600 dark:text-emerald-400">
									<HugeiconsIcon icon={CheckmarkCircle02Icon} class="h-3.5 w-3.5" />
									{t('hub.client_id_saved')}
								</span>
							{:else if dirty}
								<Button variant="outline" size="sm" class="h-9" onclick={() => void saveClientId()}>
									{t('common.save')}
								</Button>
							{/if}
						</div>
						<p class="mt-1.5 text-xs text-muted-foreground">{t('hub.client_id_hint')}</p>
					</div>

					<!-- Setup accordion -->
					<details class="group mt-3 border-t pt-3">
						<summary
							class="flex cursor-pointer list-none items-center gap-2 rounded-md text-xs font-medium text-muted-foreground transition-colors hover:text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring [&::-webkit-details-marker]:hidden"
						>
							<HugeiconsIcon
								icon={ArrowRight01Icon}
								class="h-3.5 w-3.5 transition-transform duration-200 group-open:rotate-90 motion-reduce:transition-none"
							/>
							{t('hub.setup_title')}
						</summary>
						<div class="mt-3 space-y-3 pl-5 text-xs leading-relaxed text-muted-foreground">
							<p>{t('hub.setup_intro')}</p>
							<ol class="list-decimal space-y-1.5 pl-4">
								<li>{t('hub.setup_1')}</li>
								<li>{t('hub.setup_2')}</li>
								<li>{t('hub.setup_3')}</li>
								<li>{t('hub.setup_4')}</li>
							</ol>
							<div class="rounded-lg border bg-background/60 p-2.5">
								<div class="text-[11px] font-medium text-foreground">{t('hub.redirect_uri')}</div>
								<div class="mt-1.5 flex flex-wrap items-center gap-2">
									<code class="min-w-0 flex-1 select-all break-all rounded bg-muted px-2 py-1 font-mono text-[11px] text-foreground">
										{S?.redirectUri ?? ''}
									</code>
									<Button variant="outline" size="sm" class="h-8 gap-1.5" onclick={() => void copyRedirect()}>
										<HugeiconsIcon
											icon={copied ? CheckmarkCircle02Icon : Copy01Icon}
											class="h-3.5 w-3.5"
										/>
										{copied ? t('hub.copied_uri') : t('hub.copy_uri')}
									</Button>
								</div>
								<p class="mt-1.5 text-[11px]">{t('hub.redirect_hint')}</p>
							</div>
							<Button
								variant="outline"
								size="sm"
								class="gap-1.5"
								onclick={() => openUrl(SPOTIFY_DASHBOARD)}
							>
								<HugeiconsIcon icon={ExternalLinkIcon} class="h-3.5 w-3.5" />
								{t('hub.open_dashboard')}
							</Button>
						</div>
					</details>
				</div>

				<!-- Playlists, once connected -->
				{#if connected}
					<div class="mt-5">
						<div class="flex flex-wrap items-center gap-3">
							<div class="min-w-0 flex-1">
								<h3 class="font-heading text-base font-bold tracking-tight">{t('hub.playlists_title')}</h3>
								<p class="mt-0.5 text-xs text-muted-foreground">
									{t('hub.selected_count', { selected: selectedCount, total: rows.length })}
								</p>
							</div>
							<Button
								size="sm"
								class="gap-2"
								disabled={progress.running || needsReconnect || sync.connecting || selectedCount === 0}
								onclick={() => void syncNow()}
							>
								<HugeiconsIcon
									icon={progress.running ? Loading03Icon : RefreshIcon}
									class="h-4 w-4 {progress.running ? 'animate-spin motion-reduce:animate-none' : ''}"
								/>
								{progress.running ? t('hub.syncing') : t('hub.sync_now')}
							</Button>
						</div>

						{#if progress.running}
							<div class="mt-3 rounded-xl border bg-background/50 p-3" aria-live="polite">
								<div class="flex items-baseline justify-between gap-3 text-xs">
									<span class="min-w-0 truncate font-medium">
										{#if currentName}
											{t('hub.syncing_name', { name: currentName })}
										{:else}
											{t('hub.syncing')}
										{/if}
									</span>
									{#if progress.total > 0}
										<span class="shrink-0 tabular-nums text-muted-foreground">
											{t('hub.sync_count', { done: progress.done, total: progress.total })}
										</span>
									{/if}
								</div>
								<div class="mt-2 h-1.5 overflow-hidden rounded-full bg-muted">
									{#if progress.total > 0}
										<div
											class="h-full rounded-full bg-primary transition-[width] duration-300 ease-out motion-reduce:transition-none"
											style="width: {progressPct}%"
										></div>
									{:else}
										<div
											class="h-full w-1/3 animate-pulse rounded-full bg-primary motion-reduce:w-full motion-reduce:animate-none"
										></div>
									{/if}
								</div>
							</div>
						{/if}

						{#if S?.listsError}
							<p
								class="mt-3 flex items-start gap-2 rounded-xl border border-destructive/25 bg-destructive/8 px-3 py-2 text-xs text-destructive"
								role="alert"
							>
								<HugeiconsIcon icon={Alert02Icon} class="mt-0.5 h-4 w-4 shrink-0" />
								<span>{t('hub.lists_error', { error: importError(S.listsError) })}</span>
							</p>
						{/if}

						{#if rows.length === 0}
							<div class="mt-3 flex flex-col items-center justify-center rounded-xl border border-dashed px-6 py-10 text-center">
								<div class="flex h-11 w-11 items-center justify-center rounded-xl bg-primary/10 text-primary">
									<HugeiconsIcon icon={MusicNote01Icon} class="h-5 w-5" />
								</div>
								<h4 class="mt-3 text-sm font-semibold">{t('hub.empty_title')}</h4>
								<p class="mt-1 max-w-sm text-xs leading-relaxed text-muted-foreground">
									{t('hub.empty_desc')}
								</p>
							</div>
						{:else}
							<p class="mt-1 text-xs text-muted-foreground">{t('hub.select_hint')}</p>
							<div class="mt-3 overflow-hidden rounded-xl border bg-background/40">
								{#each orderedRows as row, i (row.playlistId)}
									{@const chip = statusChip(row)}
									{@const name = rowName(row)}
									{@const synced = syncAgo(row.lastSyncedAt)}
									<div class="px-3 py-3 {i > 0 ? 'border-t' : ''} {row.selected ? '' : 'opacity-75'}">
										<div class="flex items-start gap-3">
											<div
												class="relative flex h-11 w-11 shrink-0 items-center justify-center overflow-hidden rounded-lg bg-muted text-muted-foreground"
											>
												{#if row.cover}
													<img
														src={thumb(row.cover, 96)}
														alt=""
														class="h-full w-full object-cover"
														loading="lazy"
													/>
												{:else if row.kind === 'liked'}
													<HugeiconsIcon icon={HeartIcon} class="h-5 w-5 text-primary" />
												{:else}
													<HugeiconsIcon icon={MusicNote01Icon} class="h-5 w-5" />
												{/if}
											</div>

											<div class="min-w-0 flex-1">
												<div class="flex flex-wrap items-center gap-x-2 gap-y-1">
													<span class="truncate text-sm font-medium">{name}</span>
													{#if row.kind === 'liked'}
														<span class="rounded-full bg-primary/12 px-1.5 py-0.5 text-[10px] font-semibold uppercase tracking-wide text-primary">
															{t('hub.pinned')}
														</span>
													{:else}
														<span class="rounded-full bg-muted px-1.5 py-0.5 text-[10px] font-medium text-muted-foreground">
															{row.owned ? t('hub.badge_owned') : t('hub.badge_followed')}
														</span>
														{#if row.collaborative}
															<span class="rounded-full bg-muted px-1.5 py-0.5 text-[10px] font-medium text-muted-foreground">
																{t('hub.badge_collab')}
															</span>
														{/if}
													{/if}
												</div>

												<div class="mt-0.5 flex flex-wrap items-center gap-x-1.5 text-xs text-muted-foreground">
													{#if row.owner}
														<span class="truncate">{t('import.by', { owner: row.owner })}</span>
													{/if}
													{#if row.owner && row.trackCount > 0}
														<span aria-hidden="true">•</span>
													{/if}
													{#if row.trackCount > 0}
														<span class="tabular-nums">{t('import.songs_count', { count: row.trackCount })}</span>
													{/if}
												</div>

												<div class="mt-1.5 flex flex-wrap items-center gap-x-2 gap-y-1 text-xs">
													{#if rowBusy(row)}
														<span class="inline-flex items-center gap-1.5 rounded-full bg-primary/12 px-2 py-0.5 text-[11px] font-medium text-primary">
															<HugeiconsIcon
																icon={Loading03Icon}
																class="h-3 w-3 animate-spin motion-reduce:animate-none"
															/>
															{t('hub.syncing')}
														</span>
													{:else}
														<span class="rounded-full px-2 py-0.5 text-[11px] font-medium {toneClass[chip.tone]}">
															{chip.label}
														</span>
													{/if}
													{#if row.selected && synced}
														<span class="text-muted-foreground">{t('hub.last_synced', { when: synced })}</span>
													{:else if row.selected && !row.localPlaylistId && row.lastStatus !== 'review'}
														<span class="text-muted-foreground">{t('hub.never_synced')}</span>
													{/if}
												</div>

												{#if hasRowError(row)}
													<p class="mt-1.5 flex items-start gap-1.5 text-xs text-destructive">
														<HugeiconsIcon icon={Alert02Icon} class="mt-0.5 h-3.5 w-3.5 shrink-0" />
														<span>{importError(row.lastError)}</span>
													</p>
												{/if}
												{#if row.selected && row.lastStatus === 'review' && !row.localPlaylistId}
													<p class="mt-1.5 text-xs text-muted-foreground">{t('hub.review_hint')}</p>
												{/if}
												{#if row.selected && row.lastStatus === 'review' && !row.localPlaylistId}
													<div class="mt-2">
														<Button size="sm" variant="outline" class="gap-1.5" onclick={() => void openSyncReview()}>
															<HugeiconsIcon icon={ArrowRight01Icon} class="h-3.5 w-3.5" />
															{t('hub.open_review')}
														</Button>
													</div>
												{/if}

												{#if row.localPlaylistId}
													<div class="mt-2">
														<Button
															size="sm"
															variant="outline"
															class="gap-1.5"
															onclick={() => goto(`/playlist/${encodeURIComponent(row.localPlaylistId)}`)}
														>
															{t('hub.open_playlist')}
														</Button>
													</div>
												{/if}
											</div>

											<Switch
												checked={row.selected}
												onCheckedChange={(v) =>
													void setSyncRow({ playlistId: row.playlistId, selected: Boolean(v) })}
												aria-label={t('hub.keep_synced_label', { name })}
											/>
										</div>

										{#if row.selected}
											<div class="mt-2.5 flex flex-wrap items-center gap-x-5 gap-y-2 border-t pt-2.5 sm:pl-14">
												<label class="flex items-center gap-2 text-xs">
													<Switch
														size="sm"
														checked={row.mirrorRemovals}
														onCheckedChange={(v) =>
															void setSyncRow({
																playlistId: row.playlistId,
																mirrorRemovals: Boolean(v)
															})}
														aria-label={t('hub.mirror_label', { name })}
													/>
													<span class="font-medium">{t('hub.mirror_removals')}</span>
												</label>
												{#if row.kind === 'liked'}
													<div class="flex min-w-0 flex-1 flex-wrap items-center gap-2 sm:justify-end">
														<span class="text-xs text-muted-foreground">{t('hub.liked_mirror')}</span>
														<Select.Root type="single" value={likedValue} onValueChange={(v) => v && chooseLikedTarget(String(v))}>
															<Select.Trigger class="h-8 w-full max-w-60" aria-label={t('hub.liked_mirror')}>
																<span class="flex-1 truncate text-left text-xs">{likedLabel}</span>
															</Select.Trigger>
															<Select.Content>
																<Select.Item value={NEW_TARGET} label={t('hub.liked_new')}>
																	{t('hub.liked_new')}
																</Select.Item>
																{#each localPlaylists as p (p.id)}
																	<Select.Item value={p.id} label={p.title}>
																		{p.title}
																	</Select.Item>
																{/each}
															</Select.Content>
														</Select.Root>
													</div>
												{/if}
											</div>
										{/if}
									</div>
								{/each}
							</div>
							<p class="mt-3 text-xs leading-relaxed text-muted-foreground">
								{t('hub.mirror_hint')}
							</p>
							<p class="mt-1 text-xs leading-relaxed text-muted-foreground">{t('hub.cadence')}</p>
						{/if}
					</div>
				{/if}
			{/if}
		</div>
	</section>

	<!-- Account-free imports -->
	<section>
		<div class="mb-3">
			<h2 class="font-heading text-lg font-bold tracking-tight">{t('hub.services_title')}</h2>
			<p class="mt-0.5 max-w-prose text-sm text-muted-foreground">{t('hub.services_desc')}</p>
		</div>

		<div class="grid gap-3 sm:grid-cols-2 xl:grid-cols-3">
			{#each services as s (s.id)}
				<button
					type="button"
					onclick={() => pickService(s.id)}
					aria-pressed={activeSvc === s.id}
					class="group flex items-start gap-3 rounded-xl border bg-card p-4 text-left transition-colors hover:border-primary/40 hover:bg-primary/4 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring {activeSvc === s.id
						? 'border-primary/50 bg-primary/4'
						: ''}"
				>
					<span class="flex h-10 w-10 shrink-0 items-center justify-center rounded-lg {s.tint}">
						<HugeiconsIcon icon={s.icon} class="h-5 w-5" strokeWidth={1.8} />
					</span>
					<span class="min-w-0 flex-1">
						<span class="flex flex-wrap items-center gap-2">
							<span class="text-sm font-semibold">{s.name}</span>
							{#if s.experimental}
								<ExperimentalBadge tooltip={t('import.tidal_experimental')} />
							{/if}
						</span>
						<span class="mt-1 block text-xs leading-relaxed text-muted-foreground">{s.hint}</span>
					</span>
				</button>
			{/each}

			<div class="flex items-start gap-3 rounded-xl border bg-card p-4">
				<span class="flex h-10 w-10 shrink-0 items-center justify-center rounded-lg bg-primary/12 text-primary">
					<HugeiconsIcon icon={FileSpreadsheetIcon} class="h-5 w-5" strokeWidth={1.8} />
				</span>
				<div class="min-w-0 flex-1">
					<div class="text-sm font-semibold">{t('hub.svc_file_title')}</div>
					<p class="mt-1 text-xs leading-relaxed text-muted-foreground">{t('hub.svc_file_hint')}</p>
					<div class="mt-2.5 flex flex-wrap items-center gap-2">
						<Button variant="outline" size="sm" class="gap-1.5" onclick={() => void chooseFile()}>
							<HugeiconsIcon icon={FolderImportIcon} class="h-3.5 w-3.5" />
							{t('import.choose_file')}
						</Button>
						<Button
							variant="ghost"
							size="sm"
							class="gap-1.5 text-muted-foreground"
							onclick={() => openUrl(SPOTIFY_PRIVACY)}
						>
							<HugeiconsIcon icon={ExternalLinkIcon} class="h-3.5 w-3.5" />
							{t('import.request_data')}
						</Button>
					</div>
				</div>
			</div>
		</div>

		<form
			class="mt-4 flex flex-col gap-2 rounded-2xl border bg-card p-4 sm:flex-row sm:items-center"
			onsubmit={submitLink}
		>
			<div class="min-w-0 flex-1">
				<label for="hub-link" class="text-sm font-medium">{t('hub.link_label')}</label>
				<p class="mt-0.5 text-xs text-muted-foreground">
					{#if active}
						{t('hub.link_active', { service: active.name })}
					{:else}
						{t('hub.link_desc')}
					{/if}
				</p>
			</div>
			<div class="flex items-center gap-2 sm:w-[26rem]">
				<Input
					id="hub-link"
					bind:ref={linkInput}
					bind:value={link}
					placeholder={linkPlaceholder}
					autocomplete="off"
					spellcheck={false}
					class="h-9 flex-1"
				/>
				<Button type="submit" class="h-9 shrink-0 gap-1.5" disabled={!link.trim()}>
					<HugeiconsIcon icon={Link01Icon} class="h-4 w-4" />
					{t('hub.link_submit')}
				</Button>
			</div>
		</form>
		<p class="mt-2 text-xs text-muted-foreground">{t('hub.drop_hint')}</p>
	</section>
</div>
