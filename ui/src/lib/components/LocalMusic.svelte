<script lang="ts">
	// The Library page's Local tab: music that lives on this machine. Works signed out and offline,
	// because nothing here goes near YouTube (Rust `local.rs`). Albums open the normal album page
	// and songs play through the normal queue, so everything past this component is shared.
	//
	// Five tabs: Albums, Artists, Songs, Folders, Duplicates. Folders also shows watched roots, their
	// health (reachable / last scan / auto-watch) and the subfolder tree; each subfolder opens as a
	// read-only playlist page via the synthetic LOCALFOLDER: id. Duplicates scans on demand.
	import { onMount, untrack } from 'svelte';
	import { goto } from '$app/navigation';
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import { open, save as saveFile } from '@tauri-apps/plugin-dialog';
	import {
		Add01Icon,
		AlertCircleIcon,
		Cancel01Icon,
		Clock01Icon,
		Delete02Icon,
		Download01Icon,
		DriveIcon,
		Folder01Icon,
		GitCompareIcon,
		Loading03Icon,
		PlayIcon,
		RefreshIcon,
		ShuffleIcon,
		Upload01Icon,
		ViewIcon
	} from '@hugeicons/core-free-icons';
	import { Button } from '$lib/components/ui/button';
	import { Switch } from '$lib/components/ui/switch';
	import * as Tabs from '$lib/components/ui/tabs';
	import * as AlertDialog from '$lib/components/ui/alert-dialog';
	import MediaCard from './MediaCard.svelte';
	import MediaCardSkeleton from './MediaCardSkeleton.svelte';
	import ErrorState from './ErrorState.svelte';
	import TrackFilter from './TrackFilter.svelte';
	import TrackRow from './TrackRow.svelte';
	import TagEditDialog from './TagEditDialog.svelte';
	import * as api from '$lib/api';
	import { formatBytes } from '$lib/offline';
	import { indexCards, indexSongs, match } from '$lib/localsearch';
	import { t } from '$lib/i18n.svelte';
	import {
		addLocalFolder,
		forgetLocal,
		local,
		openAddToPlaylist,
		openPlayer,
		playback,
		refreshLocalPlaylists,
		removeLocalFolder,
		scanLocal,
		setLocalFolderWatch,
		toast
	} from '$lib/player.svelte';

	// Files come and go while the app runs, so the tab rescans when you open it (a no-op scan is a
	// stat per file). The startup scan is what keeps deleted music out of the home grid.
	onMount(() => {
		scanLocal();
	});

	let view = $state('albums');
	// A local collection can be thousands of files, and WebKitGTK does not enjoy thousands of rows.
	// Render a page at a time — Play all and Shuffle still take every song in the list.
	const PAGE = 100;
	let shown = $state(PAGE);

	// Filtering the collection. It is all in memory already, so this is a scan and not a request:
	// no debounce, no loading state, the lists narrow as you type. The one cost worth dodging is
	// Svelte's — `local` is `$state`, so reading `song.title` for thousands of songs on every
	// keystroke goes through as many proxy traps — so `localsearch.ts` flattens the text into plain
	// strings once per library change and each keystroke scans those. Reading `ix` at all is behind
	// the empty-query check below, so a library nobody searches never pays for the pass.
	let query = $state('');
	const ix = $derived({
		songs: indexSongs(local.songs),
		albums: indexCards(local.albums),
		artists: indexCards(local.artists)
	});
	const q = $derived(query.trim());
	const songs = $derived(q ? match(ix.songs, q) : local.songs);
	const albums = $derived(q ? match(ix.albums, q) : local.albums);
	const artists = $derived(q ? match(ix.artists, q) : local.artists);

	$effect(() => {
		q; // a narrower list starts from the first page again
		shown = PAGE;
	});

	// Same shape as the playlist page and home: one page per approach to the bottom. Nothing is
	// fetched here (the whole library is already in memory), so this only grows how much of it is
	// rendered — no loading state, nothing that can fail.
	function sentinel(node: HTMLElement) {
		const io = new IntersectionObserver(([e]) => e.isIntersecting && (shown += PAGE), {
			rootMargin: '600px 0px'
		});
		io.observe(node);
		return () => io.disconnect();
	}
	const nowId = $derived(playback.now?.videoId);
	// The song list as one queue — what the Play/Shuffle buttons above it do, and what the queue
	// panel calls it. Not a `playFrom`: there's no page behind "the music on this disk", so it has
	// no business landing in recents or the sidebar's last-played order.
	const SOURCE = 'Local music';

	const hasFolders = $derived(local.folders.length > 0);
	const searchable = $derived(view === 'albums' || view === 'artists' || view === 'songs');

	// --- tag editor -----------------------------------------------------------------------------
	let tagEditOpen = $state(false);
	let tagEditPath = $state<string | null>(null);
	function openTagEdit(song: { video_id: string }) {
		if (!song.video_id.startsWith(api.LOCAL_SONG_PREFIX)) return;
		tagEditPath = song.video_id.slice(api.LOCAL_SONG_PREFIX.length);
		tagEditOpen = true;
	}

	// --- utilities ------------------------------------------------------------------------------
	const rtf = new Intl.RelativeTimeFormat(undefined, { numeric: 'auto' });
	function fmtWhen(unixSecs: number | null): string {
		if (!unixSecs) return t('local.never_scanned');
		const secs = Math.max(0, Math.round(Date.now() / 1000 - unixSecs));
		if (secs < 45) return rtf.format(0, 'second');
		if (secs < 3600) return rtf.format(-Math.round(secs / 60), 'minute');
		if (secs < 86400) return rtf.format(-Math.round(secs / 3600), 'hour');
		if (secs < 86400 * 14) return rtf.format(-Math.round(secs / 86400), 'day');
		return new Date(unixSecs * 1000).toLocaleDateString();
	}
	function fmtDuration(secs: number): string {
		if (!Number.isFinite(secs) || secs <= 0) return '0:00';
		const s = Math.round(secs);
		const m = Math.floor(s / 60);
		return `${m}:${String(s % 60).padStart(2, '0')}`;
	}

	// --- folder actions -------------------------------------------------------------------------
	async function pickFolder() {
		const picked = await open({ directory: true, multiple: false, title: t('local.pick_folder_dialog') });
		if (typeof picked === 'string') await addLocalFolder(picked);
	}

	async function forget(path: string) {
		await removeLocalFolder(path);
		toast.success(t('toasts.folder_removed'));
		if (view === 'folders') loadTree();
	}

	async function rescan() {
		await scanLocal();
		if (view === 'folders') await loadTree();
	}

	async function toggleWatch(path: string, enabled: boolean) {
		await setLocalFolderWatch(path, enabled);
		toast.success(enabled ? t('local.auto_watch_on') : t('local.auto_watch_off'));
	}

	// --- folder tree ----------------------------------------------------------------------------
	let tree = $state<api.FolderNode[]>([]);
	let treeLoading = $state(false);
	type FlatNode = { node: api.FolderNode; depth: number };
	const flatTree = $derived.by(() => {
		const out: FlatNode[] = [];
		const walk = (nodes: api.FolderNode[], depth: number) => {
			for (const n of nodes) {
				out.push({ node: n, depth });
				if (n.children.length) walk(n.children, depth + 1);
			}
		};
		walk(tree, 0);
		return out;
	});

	async function loadTree() {
		if (!hasFolders) {
			tree = [];
			return;
		}
		treeLoading = true;
		try {
			tree = await api.localFolderTree();
		} catch (e) {
			toast.error(String(e));
		} finally {
			treeLoading = false;
		}
	}

	// Reload the tree whenever the Folders tab opens; the library's own changes (rescan, watcher)
	// reach this component through `local.songs`, so a length change refreshes the counts too.
	$effect(() => {
		if (view !== 'folders' || !hasFolders) return;
		void local.songs.length;
		untrack(() => void loadTree());
	});

	function openFolder(path: string) {
		goto('/playlist/' + encodeURIComponent(api.LOCAL_FOLDER_PREFIX + encodeURIComponent(path)));
	}

	// --- M3U ------------------------------------------------------------------------------------
	async function importM3u() {
		const picked = await open({
			multiple: false,
			title: t('local.pick_m3u_dialog'),
			filters: [{ name: t('local.m3u_filter'), extensions: ['m3u', 'm3u8'] }]
		});
		if (typeof picked !== 'string') return;
		try {
			const res = await api.localImportM3U(picked);
			toast.success(t('local.m3u_imported', { count: res.matched }));
			if (res.unmatched > 0) toast.info(t('local.m3u_unmatched', { count: res.unmatched }));
			await refreshLocalPlaylists();
			await goto('/playlist/' + encodeURIComponent(res.playlistId));
		} catch (e) {
			toast.error(String(e));
		}
	}

	async function exportM3u() {
		if (!songs.length) return;
		let out = await saveFile({
			defaultPath: 'local-music.m3u8',
			filters: [{ name: t('local.m3u_filter'), extensions: ['m3u8'] }]
		});
		if (typeof out !== 'string') return;
		if (!out.toLowerCase().endsWith('.m3u8') && !out.toLowerCase().endsWith('.m3u')) out += '.m3u8';
		try {
			const n = await api.localExportM3U(songs, 'Local music', out, true);
			toast.success(t('local.m3u_exported', { count: n }));
		} catch (e) {
			toast.error(String(e));
		}
	}

	// --- duplicates -----------------------------------------------------------------------------
	let dupReport = $state<api.DuplicateReport | null>(null);
	let dupBusy = $state(false);
	let dupActing = $state(false);
	let dupError = $state<string | null>(null);
	const dupReclaimable = $derived(
		dupReport ? dupReport.groups.reduce((sum, g) => sum + g.reclaimableBytes, 0) : 0
	);
	const dupFileCount = $derived(
		dupReport ? dupReport.groups.reduce((sum, g) => sum + g.files.length, 0) : 0
	);

	async function findDuplicates() {
		if (dupBusy) return;
		dupBusy = true;
		dupError = null;
		try {
			dupReport = await api.localFindDuplicates();
		} catch (e) {
			dupError = String(e);
		} finally {
			dupBusy = false;
		}
	}

	async function cancelDuplicates() {
		try {
			await api.localCancelDuplicates();
		} catch {
			/* the running scan reports the cancel on its own return */
		}
	}

	type ConfirmAction = { mode: 'forget' | 'trash'; file: api.DuplicateFile };
	let confirmOpen = $state(false);
	let confirmAction = $state<ConfirmAction | null>(null);

	function askConfirm(mode: 'forget' | 'trash', file: api.DuplicateFile) {
		confirmAction = { mode, file };
		confirmOpen = true;
	}

	// Rebuild the report without one path: drop the file, keep only groups that still hold two or
	// more files, re-elect the "keep" file (best bitrate, then biggest) and the reclaimable bytes.
	function pruneReport(path: string) {
		if (!dupReport) return;
		const groups: api.DuplicateGroup[] = [];
		for (const g of dupReport.groups) {
			const files = g.files.filter((f) => f.path !== path);
			if (files.length < 2) continue;
			const keep = files.reduce((best, f) =>
				f.bitrate > best.bitrate || (f.bitrate === best.bitrate && f.sizeBytes > best.sizeBytes)
					? f
					: best
			);
			const reclaimableBytes = files
				.filter((f) => f.path !== keep.path)
				.reduce((sum, f) => sum + f.sizeBytes, 0);
			groups.push({ ...g, files, keepPath: keep.path, reclaimableBytes });
		}
		dupReport = { ...dupReport, groups };
	}

	async function runConfirm() {
		const action = confirmAction;
		if (!action || dupActing) return;
		dupActing = true;
		try {
			const removed =
				action.mode === 'trash'
					? await api.localTrashFiles([action.file.path])
					: await api.localRemoveFromLibrary([action.file.path]);
			forgetLocal(removed);
			pruneReport(action.file.path);
			toast.success(
				action.mode === 'trash' ? t('local.toast_trashed') : t('local.toast_removed_from_library')
			);
			void scanLocal();
		} catch (e) {
			toast.error(String(e));
		} finally {
			dupActing = false;
			confirmOpen = false;
		}
	}

	async function reveal(path: string) {
		try {
			await api.localReveal(path);
		} catch (e) {
			toast.error(String(e));
		}
	}

	// The filtered list, not the whole library: Play all plays what the list shows.
	function playAll(shuffle: boolean) {
		if (!songs.length) return;
		openPlayer();
		api.playPlaylist(songs, null, undefined, SOURCE, shuffle);
	}
</script>

<div class="flex flex-col gap-5">
	{#if local.error}
		<ErrorState message={local.error} onRetry={() => rescan()} />
	{:else if local.loading && !local.scanned}
		<div class="card-grid">
			{#each Array(6) as _, i (i)}
				<MediaCardSkeleton />
			{/each}
		</div>
	{:else}
		<!-- Toolbar: always available so a library with zero tracks can still add folders and import M3U. -->
		<div class="flex flex-wrap items-center gap-2">
			<Button size="sm" class="gap-2 rounded-full" disabled={!songs.length} onclick={() => playAll(false)}>
				<HugeiconsIcon icon={PlayIcon} class="h-4 w-4" /> {t('common.play_all')}
			</Button>
			<Button
				size="sm"
				variant="outline"
				class="gap-2 rounded-full"
				disabled={!songs.length}
				onclick={() => playAll(true)}
			>
				<HugeiconsIcon icon={ShuffleIcon} class="h-4 w-4" /> {t('common.shuffle')}
			</Button>
			<span class="flex-1"></span>
			<Button
				variant="ghost"
				size="sm"
				class="gap-2"
				disabled={local.loading || !hasFolders}
				onclick={() => rescan()}
			>
				<HugeiconsIcon
					icon={local.loading ? Loading03Icon : RefreshIcon}
					class="h-4 w-4 {local.loading ? 'animate-spin' : ''}"
				/>
				{local.loading ? t('local.scanning') : t('local.rescan')}
			</Button>
			<Button variant="ghost" size="sm" class="gap-2" onclick={() => importM3u()}>
				<HugeiconsIcon icon={Upload01Icon} class="h-4 w-4" /> {t('local.import_m3u')}
			</Button>
			<Button
				variant="ghost"
				size="sm"
				class="gap-2"
				disabled={!songs.length}
				onclick={() => exportM3u()}
			>
				<HugeiconsIcon icon={Download01Icon} class="h-4 w-4" /> {t('local.export_m3u')}
			</Button>
			<Button variant="outline" size="sm" class="gap-2" onclick={() => pickFolder()}>
				<HugeiconsIcon icon={Add01Icon} class="h-4 w-4" /> {t('local.add_folder')}
			</Button>
		</div>

		{#if !hasFolders && !local.songs.length}
			<div class="flex flex-col items-center gap-3 rounded-xl border bg-card/40 px-6 py-10 text-center">
				<HugeiconsIcon icon={DriveIcon} class="h-8 w-8 text-muted-foreground" />
				<p class="max-w-md text-sm text-muted-foreground">{t('local.no_folders')}</p>
				<Button variant="outline" size="sm" class="gap-2" onclick={() => pickFolder()}>
					<HugeiconsIcon icon={Add01Icon} class="h-4 w-4" /> {t('local.add_folder')}
				</Button>
			</div>
		{:else if hasFolders || local.songs.length}
			<Tabs.Root bind:value={view}>
				<!-- The counts follow the filter, so the tabs say where the matches are. -->
				<div class="mb-4 flex flex-wrap items-center justify-between gap-3">
					<Tabs.List>
						<Tabs.Trigger value="albums">{t('local.albums_count', { count: albums.length })}</Tabs.Trigger>
						<Tabs.Trigger value="artists">{t('local.artists_count', { count: artists.length })}</Tabs.Trigger>
						<Tabs.Trigger value="songs">{t('local.songs_count', { count: songs.length })}</Tabs.Trigger>
						<Tabs.Trigger value="folders">{t('local.folders')}</Tabs.Trigger>
						<Tabs.Trigger value="duplicates">{t('local.duplicates')}</Tabs.Trigger>
					</Tabs.List>
					{#if searchable}
						<TrackFilter bind:value={query} placeholder={t('common.search_your_music')} />
					{/if}
				</div>
				{#if searchable && q && !songs.length && !albums.length && !artists.length}
					<p class="text-sm text-muted-foreground">{t('local.nothing_matches_device', { query: q })}</p>
				{/if}

				<!-- Gated on `view`: bits-ui hides an inactive panel rather than unmounting it, so all
				     views of the same collection would be built on every visit. -->
				<Tabs.Content value="albums">
					{#if view === 'albums'}
						{#if albums.length}
							<div class="card-grid content-in">
								{#each albums as album (album.id)}
									<MediaCard item={album} />
								{/each}
							</div>
						{:else if !q && !local.songs.length}
							<p class="text-sm text-muted-foreground">{t('local.nothing_playable')}</p>
						{/if}
					{/if}
				</Tabs.Content>

				<Tabs.Content value="artists">
					{#if view === 'artists'}
						{#if artists.length}
							<div class="card-grid content-in">
								{#each artists as artist (artist.id)}
									<MediaCard item={artist} />
								{/each}
							</div>
						{:else if !q && !local.songs.length}
							<p class="text-sm text-muted-foreground">{t('local.nothing_playable')}</p>
						{/if}
					{/if}
				</Tabs.Content>

				<Tabs.Content value="songs">
					{#if view === 'songs'}
						{#if songs.length}
							<div class="content-in">
								{#each songs.slice(0, shown) as song, i (song.video_id)}
									<TrackRow
										{song}
										index={i}
										lazy
										active={song.video_id === nowId}
										onplay={() => {
											openPlayer();
											api.playPlaylist(songs, i, undefined, SOURCE);
										}}
										onAdd={() => openAddToPlaylist(song)}
										onEditTags={() => openTagEdit(song)}
									/>
								{/each}
							</div>
							{#if songs.length > shown}
								<div {@attach sentinel}></div>
							{/if}
						{:else if !q}
							<p class="text-sm text-muted-foreground">{t('local.nothing_playable')}</p>
						{/if}
					{/if}
				</Tabs.Content>

				<Tabs.Content value="folders">
					{#if view === 'folders'}
						<div class="content-in flex flex-col gap-5">
							<section class="rounded-xl border bg-card/40">
								<div class="flex items-center justify-between gap-3 border-b px-4 py-3">
									<div class="min-w-0">
										<div class="flex items-center gap-2 text-sm font-medium">
											<HugeiconsIcon icon={DriveIcon} class="h-4 w-4" /> {t('local.watched_folders')}
										</div>
										<p class="mt-0.5 text-xs text-muted-foreground">{t('local.folders_hint')}</p>
									</div>
								</div>
								{#if local.folders.length}
									<ul class="divide-y divide-border/60">
										{#each local.folders as folder (folder.path)}
											<li class="flex flex-col gap-2 px-4 py-3 sm:flex-row sm:items-center sm:justify-between">
												<div class="min-w-0 flex-1">
													<div class="flex items-center gap-2">
														<span class="truncate font-mono text-xs text-foreground" title={folder.path}>
															{folder.path}
														</span>
														{#if !folder.reachable}
															<span
																class="inline-flex shrink-0 items-center gap-1 rounded-full bg-destructive/12 px-2 py-0.5 text-[10px] font-semibold text-destructive"
															>
																<HugeiconsIcon icon={AlertCircleIcon} class="h-3 w-3" />
																{t('local.unreachable')}
															</span>
														{/if}
													</div>
													<div class="mt-1 flex flex-wrap items-center gap-x-3 gap-y-0.5 text-[11px] text-muted-foreground">
														<span>{t('local.track_count', { count: folder.trackCount })}</span>
														<span class="inline-flex items-center gap-1">
															<HugeiconsIcon icon={Clock01Icon} class="h-3 w-3" />
															{folder.lastScannedAt
																? t('local.last_scanned', { when: fmtWhen(folder.lastScannedAt) })
																: t('local.never_scanned')}
														</span>
													</div>
												</div>
												<div class="flex shrink-0 items-center gap-2">
													<label class="flex cursor-pointer items-center gap-2 text-xs text-muted-foreground">
														{t('local.auto_watch')}
														<Switch
															size="sm"
															checked={folder.autoWatch}
															onCheckedChange={(v) => toggleWatch(folder.path, v)}
															aria-label={t('local.auto_watch')}
														/>
													</label>
													<Button
														variant="outline"
														size="sm"
														class="gap-2"
														disabled={local.loading}
														onclick={() => rescan()}
													>
														<HugeiconsIcon icon={RefreshIcon} class="h-3.5 w-3.5" /> {t('local.rescan_short')}
													</Button>
													<button
														class="flex h-7 w-7 shrink-0 cursor-pointer items-center justify-center rounded-full text-muted-foreground transition hover:bg-destructive/10 hover:text-destructive"
														aria-label={t('a11y.remove_folder')}
														onclick={() => forget(folder.path)}
													>
														<HugeiconsIcon icon={Delete02Icon} class="h-4 w-4" />
													</button>
												</div>
											</li>
										{/each}
									</ul>
								{:else}
									<p class="px-4 py-4 text-sm text-muted-foreground">{t('local.no_folders')}</p>
								{/if}
							</section>

							<section>
								<div class="mb-2 flex items-center justify-between gap-3 px-1">
									<h3 class="text-[11px] font-semibold uppercase tracking-[0.08em] text-muted-foreground">
										{t('local.subfolders')}
									</h3>
									<Button
										variant="ghost"
										size="sm"
										class="h-7 gap-1.5 px-2 text-xs"
										disabled={treeLoading}
										onclick={() => loadTree()}
									>
										<HugeiconsIcon
											icon={treeLoading ? Loading03Icon : RefreshIcon}
											class="h-3.5 w-3.5 {treeLoading ? 'animate-spin' : ''}"
										/>
										{t('local.rescan_short')}
									</Button>
								</div>
								{#if flatTree.length}
									<ul class="overflow-hidden rounded-xl border bg-card/40 py-1">
										{#each flatTree as row (row.node.path)}
											<li>
												<button
													class="flex w-full cursor-pointer items-center gap-2 py-1.5 pr-3 text-left text-sm transition hover:bg-accent/10"
													style:padding-left="{row.depth * 18 + 12}px"
													onclick={() => openFolder(row.node.path)}
												>
													<HugeiconsIcon icon={Folder01Icon} class="h-4 w-4 shrink-0 text-muted-foreground" />
													<span class="min-w-0 flex-1 truncate">{row.node.name}</span>
													<span class="shrink-0 rounded-full bg-muted px-2 py-0.5 text-[11px] tabular-nums text-muted-foreground">
														{row.node.count}
													</span>
												</button>
											</li>
										{/each}
									</ul>
								{:else if !treeLoading}
									<p class="px-1 text-sm text-muted-foreground">
										{t('local.folder_tree_empty')}
									</p>
								{/if}
							</section>
						</div>
					{/if}
				</Tabs.Content>

				<Tabs.Content value="duplicates">
					{#if view === 'duplicates'}
						<div class="content-in flex flex-col gap-4">
							<div class="rounded-xl border bg-card/40 p-4">
								<div class="flex flex-wrap items-center justify-between gap-3">
									<div class="min-w-0">
										<div class="flex items-center gap-2 text-sm font-medium">
											<HugeiconsIcon icon={GitCompareIcon} class="h-4 w-4" /> {t('local.duplicates')}
										</div>
										<p class="mt-0.5 max-w-prose text-xs text-muted-foreground">
											{t('local.duplicates_hint')}
										</p>
									</div>
									<div class="flex shrink-0 items-center gap-2">
										{#if dupBusy}
											<Button variant="outline" size="sm" class="gap-2" onclick={() => cancelDuplicates()}>
												<HugeiconsIcon icon={Cancel01Icon} class="h-4 w-4" /> {t('local.cancel_scan')}
											</Button>
										{:else}
											<Button size="sm" class="gap-2" onclick={() => findDuplicates()}>
												<HugeiconsIcon icon={GitCompareIcon} class="h-4 w-4" /> {t('local.find_duplicates')}
											</Button>
										{/if}
									</div>
								</div>
								{#if dupBusy}
									<div class="mt-3 flex items-center gap-2 text-xs text-muted-foreground">
										<HugeiconsIcon icon={Loading03Icon} class="h-4 w-4 animate-spin" />
										{t('local.scanning_duplicates')}
									</div>
								{/if}
							</div>

							{#if dupError}
								<p class="text-sm text-destructive">{dupError}</p>
							{/if}

							{#if dupReport}
								{#if dupReport.cancelled}
									<p class="text-xs text-muted-foreground">{t('local.duplicates_cancelled')}</p>
								{/if}
								{#if dupReport.groups.length}
									<p class="px-1 text-xs text-muted-foreground">
										{t('local.duplicates_summary', {
											groups: dupReport.groups.length,
											files: dupFileCount,
											size: formatBytes(dupReclaimable)
										})}
									</p>
									{#each dupReport.groups as group (group.id)}
										<div class="rounded-xl border bg-card/40">
											<div class="flex flex-wrap items-center justify-between gap-2 border-b px-4 py-2.5">
												<div class="flex items-center gap-2 text-xs">
													<span class="rounded-full bg-primary/12 px-2 py-0.5 text-[10px] font-semibold uppercase tracking-wide text-primary">
														{group.reason === 'content' ? t('local.same_content') : t('local.same_tags')}
													</span>
													<span class="text-muted-foreground">
														{t('local.group_files', { count: group.files.length })}
													</span>
												</div>
												<span class="text-xs tabular-nums text-muted-foreground">
													{t('local.reclaimable', { size: formatBytes(group.reclaimableBytes) })}
												</span>
											</div>
											<ul class="divide-y divide-border/60">
												{#each group.files as file (file.path)}
													{@const keep = file.path === group.keepPath}
													<li class="flex flex-col gap-2 px-4 py-3 lg:flex-row lg:items-center lg:justify-between">
														<div class="min-w-0 flex-1">
															<div class="flex items-center gap-2">
																<span class="truncate text-sm font-medium">{file.title || t('local.untitled')}</span>
																{#if file.artist}
																	<span class="truncate text-xs text-muted-foreground">{file.artist}</span>
																{/if}
																{#if keep}
																	<span class="shrink-0 rounded-full bg-emerald-500/15 px-2 py-0.5 text-[10px] font-semibold text-emerald-500">
																		{t('local.keep_best')}
																	</span>
																{/if}
															</div>
															<p class="mt-0.5 truncate font-mono text-[11px] text-muted-foreground" title={file.path}>
																{file.path}
															</p>
															<div class="mt-1 flex flex-wrap items-center gap-x-3 gap-y-0.5 text-[11px] text-muted-foreground">
																<span class="uppercase">{file.format || '—'}</span>
																{#if file.bitrate > 0}
																	<span>{file.bitrate} kbps</span>
																{/if}
																<span>{formatBytes(file.sizeBytes)}</span>
																<span>{fmtDuration(file.durationSecs)}</span>
															</div>
														</div>
														<div class="flex shrink-0 flex-wrap items-center gap-1.5">
															<Button
																variant="ghost"
																size="sm"
																class="h-7 gap-1.5 px-2 text-xs"
																onclick={() => reveal(file.path)}
															>
																<HugeiconsIcon icon={ViewIcon} class="h-3.5 w-3.5" /> {t('local.reveal')}
															</Button>
															<Button
																variant="outline"
																size="sm"
																class="h-7 gap-1.5 px-2 text-xs"
																disabled={dupActing}
																onclick={() => askConfirm('forget', file)}
															>
																<HugeiconsIcon icon={Delete02Icon} class="h-3.5 w-3.5" /> {t('local.remove_from_library')}
															</Button>
															<Button
																variant="outline"
																size="sm"
																class="h-7 gap-1.5 border-destructive/40 px-2 text-xs text-destructive hover:bg-destructive/10 hover:text-destructive"
																disabled={dupActing}
																onclick={() => askConfirm('trash', file)}
															>
																<HugeiconsIcon icon={Delete02Icon} class="h-3.5 w-3.5" /> {t('local.delete_file')}
															</Button>
														</div>
													</li>
												{/each}
											</ul>
										</div>
									{/each}
								{:else if !dupBusy}
									<p class="px-1 text-sm text-muted-foreground">{t('local.duplicates_none')}</p>
								{/if}
							{/if}
						</div>
					{/if}
				</Tabs.Content>
			</Tabs.Root>
		{/if}
	{/if}
</div>

<TagEditDialog bind:open={tagEditOpen} path={tagEditPath} />

<AlertDialog.Root bind:open={confirmOpen}>
	<AlertDialog.Content>
		<AlertDialog.Header>
			<AlertDialog.Title>
				{confirmAction?.mode === 'trash' ? t('local.confirm_trash_title') : t('local.confirm_forget_title')}
			</AlertDialog.Title>
			<AlertDialog.Description>
				{#if confirmAction}
					{confirmAction.mode === 'trash'
						? t('local.confirm_trash_body', { name: confirmAction.file.path })
						: t('local.confirm_forget_body', { name: confirmAction.file.path })}
				{/if}
			</AlertDialog.Description>
		</AlertDialog.Header>
		<AlertDialog.Footer>
			<AlertDialog.Cancel>{t('common.cancel')}</AlertDialog.Cancel>
			<AlertDialog.Action onclick={() => runConfirm()}>
				{confirmAction?.mode === 'trash' ? t('local.delete_file') : t('local.remove_from_library')}
			</AlertDialog.Action>
		</AlertDialog.Footer>
	</AlertDialog.Content>
</AlertDialog.Root>
