<script lang="ts">
	import { onMount, tick } from 'svelte';
	import { afterNavigate, goto } from '$app/navigation';
	import { page } from '$app/state';
	import { getCurrentWindow } from '@tauri-apps/api/window';
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import {
		Home01Icon, Search01Icon, LibraryIcon, ArrowDown01Icon, ArrowLeft01Icon,
		ArrowRight01Icon, Refresh03Icon, MinusSignIcon, SquareIcon, CopyIcon,
		Cancel01Icon, MinimizeScreenIcon, CheckmarkCircle01Icon, HotspotOfflineIcon,
		UserGroup02Icon, Link04Icon, Settings02Icon, Settings01Icon, Sun01Icon,
		Moon02Icon, FolderImportIcon, Download01Icon, Chart02Icon, SparklesIcon,
		HistoryIcon, SpotifyIcon, DiscordIcon
	} from '@hugeicons/core-free-icons';
	import * as Popover from '$lib/components/ui/popover';
	import LogoMark from './LogoMark.svelte';
	import PlaylistNavList from './PlaylistNavList.svelte';
	import AccountMenu from './AccountMenu.svelte';
	import LastFmIcon from './LastFmIcon.svelte';
	import SivMusicLoader from './SivMusicLoader.svelte';
	import * as api from '$lib/api';
	import { DISCORD_URL, openExternal } from '$lib/api';
	import { openMiniPlayer, prefs, refreshView, toast, ui } from '$lib/player.svelte';
	import { win } from '$lib/win.svelte';
	import { zoom } from '$lib/zoom.svelte';
	import { lt } from '$lib/lt.svelte';
	import { currentLocale, t } from '$lib/i18n.svelte';
	import { toggleMode } from 'mode-watcher';
	import { connectLastfm, disconnectLastfm, lastfm, watchLastfm } from '$lib/lastfm.svelte';
	import { watchListenBrainz } from '$lib/listenbrainz.svelte';
	import { activeCount, failedCount, offline, readyCount } from '$lib/offline.svelte';
	import { imp } from '$lib/import.svelte';

	const w = getCurrentWindow();
	const path = $derived(page.url.pathname);
	const isActive = (href: string) => (href === '/' ? path === '/' : path.startsWith(href));
	const libraryActive = $derived(['/library', '/playlist', '/album', '/artist', '/list'].some((p) => path.startsWith(p)));
	const overlayInset = $derived(win.chrome === 'overlay' ? 70 / zoom.level : 0);

	let libOpen = $state(false);
	let moreOpen = $state(false);
	let integOpen = $state(false);
	let lfOpen = $state(false);

	const moreItems = $derived([
		{ href: '/import', label: t('nav.import_hub'), icon: FolderImportIcon, badge: '' },
		{ href: '/downloads', label: t('nav.downloads'), icon: Download01Icon, badge: offline.loaded ? String(activeCount() + readyCount()) : '' },
		{ href: '/history', label: t('nav.history'), icon: HistoryIcon, badge: '' },
		{ href: '/stats', label: t('nav.stats'), icon: Chart02Icon, badge: '' },
		{ href: '/wrapped', label: t('nav.wrapped'), icon: SparklesIcon, badge: '' }
	]);
	const activeMore = $derived(moreItems.find((m) => isActive(m.href)));
	const downloadsBusy = $derived(activeCount() > 0);
	const downloadsFailed = $derived(failedCount() > 0);

	// Import progress pill, moved from Sidebar.
	const importing = $derived.by(() => {
		const s = imp.snapshot;
		if (!s) return null;
		const of = (done: number, total: number) => (total ? done / total : 0);
		if (s.update) return { label: t('import.pill_updating'), progress: null };
		switch (s.phase) {
			case 'matching': return { label: t('import.pill_matching', { percent: Math.round(of(s.done, s.total) * 100) }), progress: of(s.done, s.total) };
			case 'review': return { label: t('import.pill_review'), progress: null };
			case 'creating': return { label: t('import.pill_creating'), progress: of(s.step[0], s.step[1]) };
			case 'done': return { label: t('import.pill_done'), progress: null };
			default: return { label: t('import.pill_failed'), progress: null };
		}
	});
	function openImporting() {
		const id = imp.snapshot?.update;
		if (id) goto(`/playlist/${encodeURIComponent(id)}`);
		else imp.open = true;
	}

	// Back/forward depth, moved from Titlebar.
	let depth = $state(0);
	let deepest = $state(0);
	afterNavigate((nav) => {
		libOpen = false;
		moreOpen = false;
		if (nav.type === 'enter') depth = deepest = 0;
		else if (nav.delta !== undefined) depth = Math.max(0, depth + nav.delta);
		else deepest = depth += 1;
	});

	// Last.fm + Discord + offline state, moved from Titlebar.
	const connected = $derived(lastfm.connected);
	const username = $derived(lastfm.username);
	const connecting = $derived(lastfm.connecting);
	const discordOn = $derived(prefs.discordRpc);
	const offlineOnly = $derived(offline.loaded && offline.snapshot.offlineOnly);
	const offlinePillText = $derived(offline.online ? t('downloads.offline_only_active') : t('downloads.offline_only_disconnected'));
	const offlinePillTone = $derived(offline.online ? 'bg-primary/12 text-primary' : 'bg-amber-500/15 text-amber-500');
	const anyIntegrationActive = $derived(lt.role !== 'none' || discordOn || connected);
	const scrobblerTitle = $derived(connecting ? t('integrations.lastfm_connecting') : connected ? t('integrations.lastfm_scrobbling_as', { user: username ?? '' }) : t('integrations.lastfm_scrobble_to'));

	async function toggleDiscord() {
		const next = !discordOn;
		prefs.discordRpc = next;
		try {
			await api.setSetting('discord_rpc', next ? 'true' : 'false');
			toast.success(next ? t('integrations.discord_on') : t('integrations.discord_off'));
		} catch (e) {
			prefs.discordRpc = !next;
			toast.error(String(e));
		}
	}
	onMount(watchLastfm);
	onMount(watchListenBrainz);

	function closeInteg() { integOpen = false; lfOpen = false; }
	function onLastfmClick() {
		if (connecting) { api.lastfmDisconnect().catch(() => {}); return; }
		if (connected) { lfOpen = true; return; }
		connectLastfm();
	}
	function disconnect() { closeInteg(); disconnectLastfm(); }
	function openScrobbleSettings() {
		closeInteg();
		ui.settingsFocus = 'scrobbling';
		ui.settingsOpen = true;
	}
	function openDiscord() {
		moreOpen = false;
		openExternal(DISCORD_URL).catch((e) => toast.error(t('toasts.browser_failed', { error: String(e) })));
	}
	async function focusSearch(e: MouseEvent) {
		if (!isActive('/search') || e.button !== 0 || e.ctrlKey || e.metaKey || e.shiftKey || e.altKey) return;
		e.preventDefault();
		await goto(page.url, { keepFocus: true, replaceState: true });
		const input = document.querySelector<HTMLInputElement>('#search-form input');
		input?.focus();
		input?.select();
	}
	const iconBtn = 'relative flex h-8 w-8 shrink-0 items-center justify-center rounded-lg text-muted-foreground transition-colors after:absolute after:-inset-1 hover:bg-accent/10 hover:text-foreground disabled:pointer-events-none disabled:opacity-25';
	const tabCls = (on: boolean) => `flex h-8 items-center gap-2 rounded-lg px-2 min-[1180px]:px-2.5 text-sm font-medium transition-colors ${on ? 'bg-primary/10 text-primary' : 'text-foreground/70 hover:bg-accent/10 hover:text-foreground'}`;

	// Wordmark rule (spec 4.2 / 8.2): hide it only when the active locale makes the
	// header overflow. Measure with the wordmark forced visible, then restore and
	// store the verdict; re-run on resize, locale change and webfont settle.
	let headerEl: HTMLElement | undefined;
	let brandEl: HTMLElement | undefined;
	let brandTight = $state(false);
	let brandRaf = 0;
	function fitBrand() {
		brandRaf = 0;
		if (!headerEl || !brandEl) return;
		const prev = brandEl.style.display;
		brandEl.style.display = 'inline';
		const nav = headerEl.querySelector('nav');
		const over = headerEl.scrollWidth > headerEl.clientWidth + 1 || (nav ? nav.scrollWidth > nav.clientWidth + 1 : false);
		brandEl.style.display = prev;
		if (over !== brandTight) brandTight = over;
	}
	function scheduleFit() {
		if (brandRaf) return;
		brandRaf = requestAnimationFrame(fitBrand);
	}
	$effect(() => {
		currentLocale.id;
		void tick().then(scheduleFit);
	});
	onMount(() => {
		const ro = new ResizeObserver(scheduleFit);
		if (headerEl) ro.observe(headerEl);
		void document.fonts?.ready.then(scheduleFit);
		scheduleFit();
		return () => {
			ro.disconnect();
			if (brandRaf) cancelAnimationFrame(brandRaf);
		};
	});
</script>

<!-- Stacking context: z-50 outranks dialogs' z-49 backdrops so the window stays draggable/closable with a dialog open (#427); theater (z-40) ducks the deck to z-0. pointer-events-auto because an open dialog sets pointer-events:none on body. Tauri 2 drag regions: a bare data-tauri-drag-region only drags from clicks directly on that element, and any clickable element in the composed path (a, button, input, ..., or role=button/link/tab) blocks the drag unless it carries the attribute itself. So the header drags on its own surface, the brand wrapper drags on its overlay padding, and every anchor/button inside navigates or clicks normally; no child repeats the attribute. -->
<header
	bind:this={headerEl}
	data-tauri-drag-region
	data-command-deck
	class="pointer-events-auto relative {ui.theaterOpen ? 'z-0' : 'z-50'} flex h-10 shrink-0 select-none items-center justify-between gap-0 px-1 min-[1180px]:gap-2 min-[1180px]:px-1.5"
>
	<div class="relative lg-glass lg-glass-capsule flex min-w-0 items-center gap-0 min-[1180px]:gap-0.5" data-refract>
		<div data-tauri-drag-region class="flex h-8 min-w-0 items-center" style="padding-left:{overlayInset}px">
			<a href="/" class="flex h-8 min-w-0 items-center gap-2 rounded-lg px-1 min-[1180px]:px-1.5 transition-colors hover:bg-accent/10" aria-label="SivMusic">
				<span data-brand-mark class="flex size-8 shrink-0 items-center justify-center rounded-xl bg-primary/10 text-primary"><LogoMark class="size-6" /></span>
				<span bind:this={brandEl} data-brand class="pointer-events-none {brandTight ? 'hidden' : 'inline'} font-heading text-base font-bold tracking-tight">SivMusic</span>
			</a>
		</div>
		<div class="mx-0.5 h-4 w-px shrink-0 bg-border min-[1180px]:mx-1"></div>
		<nav class="flex min-w-0 items-center gap-0 min-[1180px]:gap-0.5">
			<a href="/" data-nav-item data-nav-active={isActive('/') ? '' : undefined} aria-current={isActive('/') ? 'page' : undefined} class={tabCls(isActive('/'))}>
				<HugeiconsIcon icon={Home01Icon} class="h-4 w-4 shrink-0" /><span class="truncate">{t('nav.home')}</span>
			</a>
			<a href="/search" onclick={focusSearch} data-nav-item data-nav-active={isActive('/search') ? '' : undefined} aria-current={isActive('/search') ? 'page' : undefined} class={tabCls(isActive('/search'))}>
				<HugeiconsIcon icon={Search01Icon} class="h-4 w-4 shrink-0" /><span class="truncate">{t('nav.search')}</span>
			</a>
			<div data-nav-active={libraryActive ? '' : undefined} class="flex items-center rounded-lg transition-colors {libraryActive ? 'bg-primary/10 text-primary' : 'text-foreground/70 hover:bg-accent/10 hover:text-foreground'}">
				<a href="/library" data-nav-item data-nav-active={libraryActive ? '' : undefined} aria-current={libraryActive ? 'page' : undefined} class="flex h-8 items-center gap-2 rounded-l-lg pl-2 pr-1.5 text-sm font-medium min-[1180px]:pl-2.5">
					<HugeiconsIcon icon={LibraryIcon} class="h-4 w-4 shrink-0" /><span class="truncate">{t('nav.library')}</span>
				</a>
				<Popover.Root bind:open={libOpen}>
					<Popover.Trigger>
						{#snippet child({ props })}
							<button {...props} class="relative flex h-8 w-7 items-center justify-center rounded-r-lg after:absolute after:-inset-1" aria-label={t('common.playlists')} aria-haspopup="menu">
								<HugeiconsIcon icon={ArrowDown01Icon} class="h-3.5 w-3.5" />
							</button>
						{/snippet}
					</Popover.Trigger>
					<Popover.Content side="bottom" align="start" sideOffset={6} class="gap-0 p-1.5"><PlaylistNavList /></Popover.Content>
				</Popover.Root>
			</div>
			<Popover.Root bind:open={moreOpen}>
				<Popover.Trigger>
					{#snippet child({ props })}
						<button {...props} data-nav-item data-nav-active={activeMore ? '' : undefined} aria-current={activeMore ? 'page' : undefined} aria-haspopup="menu" class={tabCls(!!activeMore)}>
							<span class="max-w-32 truncate">{activeMore ? activeMore.label : t('common.more')}</span>
							<HugeiconsIcon icon={ArrowDown01Icon} class="h-3.5 w-3.5 shrink-0" />
						</button>
					{/snippet}
				</Popover.Trigger>
				<Popover.Content side="bottom" align="start" sideOffset={6} class="w-56 gap-0 p-1">
					{#each moreItems as m (m.href)}
						<a href={m.href} onclick={() => (moreOpen = false)} class="flex w-full items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm hover:bg-accent/10">
							<HugeiconsIcon icon={m.icon} class="h-4 w-4 shrink-0" />
							<span class="min-w-0 flex-1 truncate">{m.label}</span>
							{#if m.badge}
								<span class="inline-flex min-w-5 items-center justify-center rounded-full bg-primary/12 px-1.5 py-0.5 text-[10px] font-semibold tabular-nums text-primary {m.href === '/downloads' && downloadsFailed && !downloadsBusy ? '!bg-destructive/15 !text-destructive' : ''}">{m.badge}</span>
							{/if}
						</a>
					{/each}
					<div class="mx-1 my-1 h-px bg-border"></div>
					<button onclick={openDiscord} class="flex w-full items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm hover:bg-accent/10">
						<HugeiconsIcon icon={DiscordIcon} class="h-4 w-4 shrink-0" /> {t('nav.discord')}
					</button>
				</Popover.Content>
			</Popover.Root>
		</nav>
	</div>
	<div class="relative lg-glass lg-glass-capsule flex min-w-0 items-center gap-0.5 min-[1180px]:gap-1" data-refract>
		{#if importing}
			<button onclick={openImporting} title={importing.label} class="flex h-7 max-w-44 shrink-0 items-center gap-1.5 rounded-full bg-primary/10 px-2.5 text-xs font-medium text-primary transition-colors hover:bg-primary/15">
				<HugeiconsIcon icon={SpotifyIcon} class="h-3.5 w-3.5 shrink-0" />
				<span class="truncate">{importing.label}</span>
			</button>
		{/if}
		{#if offlineOnly}
			<button onclick={() => goto('/downloads')} title={offlinePillText} class="flex h-7 max-w-52 shrink-0 items-center gap-1.5 rounded-full px-2.5 text-xs font-medium transition-colors {offlinePillTone}">
				<HugeiconsIcon icon={HotspotOfflineIcon} class="h-3.5 w-3.5 shrink-0" />
				<span class="truncate">{offlinePillText}</span>
			</button>
		{/if}
		<div class="flex items-center gap-0.5">
			<button class={iconBtn} onclick={() => history.back()} disabled={depth === 0} title={t('common.back')} aria-label={t('common.back')}>
				<HugeiconsIcon icon={ArrowLeft01Icon} strokeWidth={2.5} class="h-5 w-5" />
			</button>
			<button class={iconBtn} onclick={() => history.forward()} disabled={depth === deepest} title={t('common.forward')} aria-label={t('common.forward')}>
				<HugeiconsIcon icon={ArrowRight01Icon} strokeWidth={2.5} class="h-5 w-5" />
			</button>
			<button class={iconBtn} onclick={refreshView} title={t('common.refresh')} aria-label={t('common.refresh')}>
				<HugeiconsIcon icon={Refresh03Icon} strokeWidth={2.5} class="h-4 w-4" />
			</button>
		</div>
		<Popover.Root open={integOpen} onOpenChange={(o) => { integOpen = o; if (!o) lfOpen = false; }}>
			<Popover.Trigger>
				{#snippet child({ props })}
					<button {...props} class="relative flex h-8 shrink-0 items-center gap-1.5 rounded-lg px-2 text-sm font-medium transition-colors after:absolute after:-inset-1 hover:bg-accent/10 {anyIntegrationActive ? 'text-foreground' : 'text-muted-foreground hover:text-foreground'}" aria-label={t('nav.integrations')} title={t('nav.integrations')} aria-haspopup="menu">
						<span class="relative">
							<HugeiconsIcon icon={Settings02Icon} class="h-4 w-4" />
							{#if anyIntegrationActive}<span class="absolute -right-0.5 -top-0.5 h-1.5 w-1.5 rounded-full bg-primary"></span>{/if}
						</span>
						<span class="hidden min-[1180px]:inline">{t('nav.integrations')}</span>
					</button>
				{/snippet}
			</Popover.Trigger>
			<Popover.Content side="bottom" align="end" sideOffset={6} class="w-64 gap-0 p-1">
				{#if lfOpen}
					<div class="flex items-center gap-2.5 px-2 py-2">
						<LastFmIcon class="h-4 w-4 shrink-0" />
						<div class="min-w-0">
							<div class="text-sm font-medium leading-tight">Last.fm</div>
							<div class="truncate text-xs text-muted-foreground">{t('integrations.lastfm_scrobbling_as', { user: username ?? '' })}</div>
						</div>
					</div>
					<div class="mx-1 my-1 h-px bg-border"></div>
					<button onclick={openScrobbleSettings} class="flex w-full items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm hover:bg-accent/10">
						<HugeiconsIcon icon={Settings02Icon} class="h-4 w-4" /> {t('integrations.lastfm_settings')}
					</button>
					<button onclick={disconnect} class="flex w-full items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm text-destructive hover:bg-destructive/10">
						<HugeiconsIcon icon={HotspotOfflineIcon} class="h-4 w-4" /> {t('integrations.disconnect')}
					</button>
				{:else}
					<button onclick={() => { ui.linkOpen = true; closeInteg(); }} class="flex w-full items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm hover:bg-accent/10">
						<HugeiconsIcon icon={Link04Icon} class="h-4 w-4" /> {t('dialogs.link.title')}
					</button>
					<button onclick={() => { ui.ltOpen = true; closeInteg(); }} class="flex w-full items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm hover:bg-accent/10">
						<span class="relative"><HugeiconsIcon icon={UserGroup02Icon} class="h-4 w-4" />
							{#if lt.role !== 'none'}<span class="absolute -right-0.5 -top-0.5 h-1.5 w-1.5 rounded-full bg-emerald-500"></span>{/if}
						</span>
						<span class="flex-1 truncate">{t('nav.listen_together')}</span>
					</button>
					<button onclick={toggleDiscord} class="flex w-full items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm hover:bg-accent/10" title={discordOn ? t('integrations.discord_tooltip_on') : t('integrations.discord_tooltip_off')}>
						<span class="relative"><HugeiconsIcon icon={DiscordIcon} class="h-4 w-4" />
							<span class="absolute -right-0.5 -top-0.5 h-1.5 w-1.5 rounded-full ring-[1.5px] ring-popover {discordOn ? 'bg-emerald-500' : 'bg-red-500'}"></span>
						</span>
						<span class="flex-1 truncate">{t('settings.general.discord_rpc')}</span>
						{#if discordOn}<HugeiconsIcon icon={CheckmarkCircle01Icon} class="h-4 w-4 text-primary" />{/if}
					</button>
					<button onclick={onLastfmClick} class="flex w-full items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm hover:bg-accent/10" title={scrobblerTitle}>
						<span class="relative"><LastFmIcon class="h-4 w-4 {connecting ? 'animate-pulse opacity-60' : ''}" />
							{#if connecting}<SivMusicLoader class="absolute -bottom-1.5 -right-2 size-4" />{/if}
						</span>
						<span class="min-w-0 flex-1">
							<span class="block leading-tight">Last.fm</span>
							<span class="block truncate text-xs text-muted-foreground">{scrobblerTitle}</span>
						</span>
						{#if connected}<HugeiconsIcon icon={CheckmarkCircle01Icon} class="h-4 w-4 shrink-0 text-primary" />{/if}
					</button>
				{/if}
			</Popover.Content>
		</Popover.Root>
		<button class={iconBtn} onclick={toggleMode} title={t('a11y.toggle_theme')} aria-label={t('a11y.toggle_theme')}>
			<HugeiconsIcon icon={Sun01Icon} strokeWidth={2} class="h-4 w-4 dark:hidden" />
			<HugeiconsIcon icon={Moon02Icon} strokeWidth={2} class="hidden h-4 w-4 dark:block" />
		</button>
		<button class={iconBtn} onclick={() => (ui.settingsOpen = true)} title={t('nav.settings')} aria-label={t('nav.settings')}>
			<HugeiconsIcon icon={Settings01Icon} strokeWidth={2} class="h-4 w-4" />
		</button>
		<AccountMenu />
		<button class={iconBtn} onclick={openMiniPlayer} title={t('a11y.toggle_mini')} aria-label={t('a11y.toggle_mini')}>
			<HugeiconsIcon icon={MinimizeScreenIcon} class="h-4 w-4" />
		</button>
		<div class="mx-0.5 h-4 w-px shrink-0 bg-border min-[1180px]:mx-1"></div>
		{#if win.chrome === 'off'}
			{#if win.minimize}
				<button class="relative flex h-8 w-9 min-[1180px]:w-10 shrink-0 items-center justify-center rounded-lg text-muted-foreground transition-colors after:absolute after:-inset-1 hover:bg-accent/10 hover:text-foreground" data-window-control onclick={() => w.minimize()} aria-label={t('common.minimize')}>
					<HugeiconsIcon icon={MinusSignIcon} class="h-4 w-4" />
				</button>
			{/if}
			{#if win.maximize}
				<button class="relative flex h-8 w-9 min-[1180px]:w-10 shrink-0 items-center justify-center rounded-lg text-muted-foreground transition-colors after:absolute after:-inset-1 hover:bg-accent/10 hover:text-foreground" data-window-control onclick={() => w.toggleMaximize()} aria-label={win.maximized ? t('common.restore') : t('common.maximize')}>
					<HugeiconsIcon icon={SquareIcon} altIcon={CopyIcon} showAlt={win.maximized} class="h-3.5 w-3.5 {win.maximized ? 'rotate-180' : ''}" />
				</button>
			{/if}
			<button class="relative flex h-8 w-9 min-[1180px]:w-10 shrink-0 items-center justify-center rounded-lg text-muted-foreground transition-colors after:absolute after:-inset-1 hover:bg-accent/10 hover:text-destructive" data-window-control onclick={() => w.close()} aria-label={t('common.close')}>
				<HugeiconsIcon icon={Cancel01Icon} class="h-4 w-4" />
			</button>
		{:else}
			<div class="w-2 shrink-0"></div>
		{/if}
	</div>
</header>
