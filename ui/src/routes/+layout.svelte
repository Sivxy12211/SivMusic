<script lang="ts">
	import './layout.css';
	import favicon from '$lib/assets/favicon.svg';
	import { ModeWatcher, mode } from 'mode-watcher';
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import {
		CheckmarkCircle02Icon,
		AlertCircleIcon,
		InformationCircleIcon,
		Cancel01Icon
	} from '@hugeicons/core-free-icons';
	import { browser } from '$app/environment';
	import { afterNavigate } from '$app/navigation';
	import { cancelRestore, restoreTo } from '$lib/scrollrestore';
	import { onMount, untrack } from 'svelte';
	import { getCurrentWindow } from '@tauri-apps/api/window';
	import { listen } from '@tauri-apps/api/event';
	import { fly } from 'svelte/transition';
	import { cubicOut } from 'svelte/easing';
	import {
		appearance,
		applyArtworkAccent,
		prewarmArtworkAccent,
		refreshArtworkAccent,
		initTheme
	} from '$lib/theme.svelte';
	import { loadAppIcon } from '$lib/appicon.svelte';
	import { watchSivMusic } from '$lib/sivmusic.svelte';
	import { thumb } from '$lib/thumb';
	import { t } from '$lib/i18n.svelte';
	import { blockForeignDrag, blockStrayDrag, dragScroll } from '$lib/dnd';
	import { notePress, skipSelectClick, suppressNative } from '$lib/menu';
	import ResizeBorders from '$lib/components/ResizeBorders.svelte';
	import CommandDeck from '$lib/components/CommandDeck.svelte';
	import PlayerRail from '$lib/components/PlayerRail.svelte';
	import AddToPlaylist from '$lib/components/AddToPlaylist.svelte';
	import NewPlaylistDialog from '$lib/components/NewPlaylistDialog.svelte';
	import SettingsDialog from '$lib/components/SettingsDialog.svelte';
	import TempoPitchDialog from '$lib/components/TempoPitchDialog.svelte';
	import ShareDialog from '$lib/components/ShareDialog.svelte';
	import ChannelPicker from '$lib/components/ChannelPicker.svelte';
	import ListenTogether from '$lib/components/ListenTogether.svelte';
	import LinkDialog from '$lib/components/LinkDialog.svelte';
	import LinkSharePrompt from '$lib/components/LinkSharePrompt.svelte';
	import ImportDialog from '$lib/components/ImportDialog.svelte';
	import BackupDialog from '$lib/components/BackupDialog.svelte';
	import KaraokeSetupDialog from '$lib/components/KaraokeSetupDialog.svelte';
	import { handleImportDrop, initImport } from '$lib/import.svelte';
	import { initSync } from '$lib/sync.svelte';
	import MiniPlayer from '$lib/components/MiniPlayer.svelte';
	import OverlayLyrics from '$lib/components/OverlayLyrics.svelte';
	import { initOverlayStore } from '$lib/overlay.svelte';
	import { initOffline } from '$lib/offline.svelte';
	import NowPlaying from '$lib/components/NowPlaying.svelte';
	import { refreshRefraction, disposeRefraction } from '$lib/glass/refraction';
	import TheaterMode from '$lib/components/TheaterMode.svelte';
	import Recap from '$lib/components/Recap.svelte';
	import VideoSurface from '$lib/components/VideoSurface.svelte';
	import CommandPalette from '$lib/components/CommandPalette.svelte';
	import KeyboardShortcuts from '$lib/components/KeyboardShortcuts.svelte';
	import { Button } from '$lib/components/ui/button';
	import { auth, initApp, np, pageCover, playback, prefs, toast, ui } from '$lib/player.svelte';
	import { autoBackupStatus, diagnostics, onOpenOverlaySettings } from '$lib/api';
	import { syncBackupWebPrefs } from '$lib/automatic-backup';
	import { watchWebPrefs } from '$lib/webprefs';
	import { copyText } from '$lib/clipboard';
	import { video } from '$lib/video.svelte';
	import { initWin, windowCorners } from '$lib/win.svelte';
	import { initZoom } from '$lib/zoom.svelte';
	import { initShortcuts } from '$lib/shortcuts';
	import { initErrorLog } from '$lib/errlog';
	import {
		updateState,
		availableMessage,
		installUpdate,
		openDownloadPage,
		checkForUpdatesQuiet,
		QUIET_INTERVAL_MS
	} from '$lib/updater.svelte';

	// SvelteKit's `snapshot` keys a saved scroll to the *history entry*: two visits to the same URL
	// each restore the position they left at, where a URL→scroll Map would collapse both onto the
	// last save. Kit 2.69 reads `.snapshot` off the bound component *instance* (the generated
	// root.svelte does `bind:this`), so it must be exported from this script, not the module. This
	// covers every route that scrolls `<main>` (`$lib/scrollrestore`); /playlist/[id] scrolls its
	// own container and exports a snapshot of its own.
	let scroller = $state<HTMLElement | null>(null);
	/** Scroll offsets inside the page while it is out of rendering (below). */
	let parked: [Element, number, number][] | null = null;
	export const snapshot = {
		capture: () =>
			scroller ? (parked?.find(([el]) => el === scroller)?.[1] ?? scroller.scrollTop) : null,
		restore: (y: unknown) => {
			if (!scroller || typeof y !== 'number') return;
			restoreTo(scroller, y);
		}
	};
	// The page under the player view or theater is out of rendering while one of them covers it.
	// Left in, it paid for every restyle nobody could see: a song change restyles the document, and
	// with Home under the player view it took twice the main-thread time it does without
	// (docs/UI-PERFORMANCE.md), which is what showed up as a hitch in a game on another monitor.
	// display:none forgets every scroll offset inside, so the scrolled elements are parked and put
	// back. Both views close on navigation; `snapshot.capture` reads the parked offset all the same.
	$effect(() => {
		const covered = pageCover.player || pageCover.theater || pageCover.recap;
		untrack(() => {
			const main = scroller;
			if (!main || covered === (parked !== null)) return;
			if (covered) {
				parked = [main, ...main.querySelectorAll('*')]
					.filter((el) => el.scrollTop || el.scrollLeft)
					.map((el) => [el, el.scrollTop, el.scrollLeft]);
				main.style.display = 'none';
			} else {
				main.style.display = '';
				for (const [el, top, left] of parked!) {
					el.scrollTop = top;
					el.scrollLeft = left;
				}
				parked = null;
			}
		});
	});
	afterNavigate((nav) => {
		if (!scroller || !nav.to) return;
		// Kit invokes snapshot.restore after afterNavigate on its own, so back/forward needs
		// nothing here. Direct navigation (a link, the sidebar, a fresh history entry) starts at
		// the top instead.
		if (nav.type === 'popstate') return;
		// A direct navigation mid-restore must kill the settle loop — a link clicked while the
		// previous page's restore was still re-applying would otherwise keep writing y beneath it.
		cancelRestore();
		scroller.scrollTop = 0;
	});

	let { children } = $props();

	// "Adapt colors to artwork": re-run on every track change and on the toggle itself. The 120px
	// cover is the one the player bar has already loaded, so this costs no extra request. A Matugen
	// palette owns every colour while it's on, so the artwork stands down.
	const artworkTint = $derived(appearance.artworkAccent && !appearance.matugen);
	$effect(() => {
		applyArtworkAccent(artworkTint ? thumb(playback.now?.thumbnail, 120) : null);
	});
	// The accent is banded against the active theme (a cover's colour that reads on a light page is
	// mud on a dark one, #137), so flipping light/dark has to re-derive it from the same cover.
	$effect(() => {
		refreshArtworkAccent(mode.current === 'dark');
	});
	// Same colour, one track early. Reading it off the queue instead of the track change means the
	// palette starts moving on the frame the artwork swaps, not after a fetch and a decode.
	$effect(() => {
		if (!artworkTint) return;
		const q = playback.queue;
		prewarmArtworkAccent(thumb(q.items[q.currentIndex + 1]?.thumbnail, 120));
	});

	// The recovery notice's copy button (#807): the same report as Settings > About. The reload
	// kept the Rust process, so the log in it still holds the crash or the hang.
	let recoveryCopy = $state<'idle' | 'busy' | 'copied'>('idle');
	async function copyRecoveryDiagnostics() {
		recoveryCopy = 'busy';
		try {
			await copyText(await diagnostics());
			recoveryCopy = 'copied';
			setTimeout(() => (recoveryCopy = 'idle'), 2500);
		} catch (e) {
			recoveryCopy = 'idle';
			toast.error(String(e));
		}
	}

	// The mini player runs this same SPA in a second window (Rust `mini.rs`), so the window label is
	// what tells the two apart: `mini` gets the widget instead of the app chrome, and none of the
	// routes below it are ever rendered. Constant for the window's lifetime.
	const isMini = browser && getCurrentWindow().label === 'mini';
	const isOverlay = browser && getCurrentWindow().label === 'lyrics-overlay';

	// Apply the saved accent color before the first paint (ssr=false → nothing renders until now).
	if (browser) initTheme();
	// The custom app icon (#173) is a file on disk, so the titlebar has to ask Rust for it.
	if (browser) loadAppIcon();

	// Wire the Tauri event bridge once for the whole app; teardown on destroy. Check for an update
	// on every app open (silent unless one exists).
	onMount(() => {
		// Before the mini-window bail-out: both windows run this SPA and both can throw.
		initErrorLog();
		if (isMini) {
			// The widget gets the transport keys too. No zoom: it is a fixed-size card.
			const teardownMiniApp = initApp(true);
			const teardownMiniKeys = initShortcuts(true);
			return () => {
				teardownMiniApp();
				teardownMiniKeys();
			};
		}
		if (isOverlay) {
			// Same SPA, its own window: shared playback only, plus the overlay settings store. No
			// shortcuts, zoom, update checks or import handling - the main window owns those.
			const teardownOverlayApp = initApp(true);
			let teardownOverlayStore: (() => void) | undefined;
			void initOverlayStore().then((u) => (teardownOverlayStore = u));
			return () => {
				teardownOverlayApp();
				teardownOverlayStore?.();
			};
		}
		// First: it reveals the window (see initWin).
		refreshRefraction();
		const teardownWin = initWin();
		checkForUpdatesQuiet();
		// Repeat while the app stays open: ✕ hides to tray by default, so this component can stay
		// mounted for days and a mount-only check would never see a release published in between.
		const updateTimer = setInterval(checkForUpdatesQuiet, QUIET_INTERVAL_MS);
		const teardownApp = initApp();
		let teardownOverlayStore: (() => void) | undefined;
		void initOverlayStore().then((u) => (teardownOverlayStore = u));
		const teardownOverlayMenu = onOpenOverlaySettings(() => {
			ui.settingsFocus = 'lyrics';
			ui.settingsOpen = true;
		});
		let teardownOfflineStore: (() => void) | undefined;
		void initOffline().then((u) => (teardownOfflineStore = u));
		const teardownSivMusic = watchSivMusic();
		const teardownZoom = initZoom();
		const teardownShortcuts = initShortcuts();
		initImport();
		initSync();
		let syncing = false;
		let changed = false;
		let mounted = true;
		const syncPrefs = async () => {
			changed = true;
			if (syncing) return;
			syncing = true;
			while (mounted && changed) {
				changed = false;
				try {
					await syncBackupWebPrefs();
				} catch (error) {
					console.error('Could not cache web preferences for automatic backup', error);
				}
			}
			syncing = false;
		};
		const stopWatchingPrefs = watchWebPrefs(syncPrefs);
		window.addEventListener('storage', syncPrefs);
		let reportedBackupFailure = false;
		const showBackupFailure = (error: string) => {
			reportedBackupFailure = true;
			toast.error(t('settings.data.auto_backup_failed', { error }));
		};
		const backupListener = listen<string>('auto-backup-failed', ({ payload: error }) => {
			showBackupFailure(error);
		}).catch((error) => {
			console.error('Automatic backup listener failed', error);
		});
		void backupListener.then(async () => {
			// A persisted schedule can fail before the webview has mounted.
			const status = await autoBackupStatus();
			if (mounted && !reportedBackupFailure && status.schedule.enabled && status.error) {
				showBackupFailure(status.error);
			}
		}).catch((error) => console.error('Could not read automatic backup status', error));
		void syncPrefs();
		return () => {
			mounted = false;
			stopWatchingPrefs();
			window.removeEventListener('storage', syncPrefs);
			void backupListener.then((unlisten) => unlisten?.());
			void teardownOverlayMenu.then((unlisten) => unlisten?.());
			teardownOverlayStore?.();
			teardownOfflineStore?.();
			clearInterval(updateTimer);
			teardownApp();
			teardownSivMusic();
			teardownWin();
			teardownZoom();
			teardownShortcuts();
			disposeRefraction();
		};
	});
</script>

<!-- oncontextmenu: the app's own menus handle their right-click and stop the event, so anything
     that reaches the window is a place where WebKit would have offered back / reload / inspect.
     Text fields and selections keep the native menu (see `suppressNative`). A click that ends a
     drag-select reaches nothing (`skipSelectClick`, #262). -->
<!-- A Spotify export, CSV or link dropped anywhere opens the import (#375); anything else foreign is
     refused as before. -->
<svelte:window
	ondragstartcapture={blockStrayDrag}
	ondragover={blockForeignDrag}
	ondrop={(e) => handleImportDrop(e) || blockForeignDrag(e)}
	oncontextmenu={suppressNative}
	onpointerdowncapture={notePress}
	onclickcapture={skipSelectClick}
/>

<svelte:head><link rel="icon" href={favicon} /></svelte:head>
<ModeWatcher />

<!-- The mini player is the whole window when it is the window: no titlebar, no sidebar, no routes,
     and no toasts (a banner would cover most of a 560x180 widget). -->
{#if isOverlay}
	<OverlayLyrics />
{:else if isMini}
	<MiniPlayer />
{:else}
	<!-- The window itself is transparent; this root paints the background and, when not maximized,
	     rounds the corners (the compositor can't round an undecorated window for us on Linux).
	     Theater mode counts as maximized here: it is fullscreen, and rounding it clips the corners
	     of a view that is meant to reach every edge (#139). With a system frame (win.chrome), or on
	     Windows 11, the compositor rounds for us, so ours would only fight it (#504).
	     Invisible while theater mode shows mpv's picture: theater is transparent over the hole, and
	     the deck, stage or rail under it would paint over the video. -->
	<div
		data-app-shell
		data-video-hole={video.hole ? '' : undefined}
		class="relative flex h-screen flex-col overflow-hidden text-foreground {video.hole
			? ''
			: 'bg-background'} {windowCorners()} {ui.theaterOpen && video.hole ? 'invisible' : ''}"
	>
		{#if video.hole}
			<!-- Linux: mpv draws the music video underneath the page (nativevideo.rs), so the page
			     paints its background everywhere except the picture's box: a spread shadow, not a
			     blur, so it costs one static paint. At -z-10 it sits under everything else, and the
			     shell's own backgrounds and <main> step aside while it is up (both paint the box). -->
			<div
				aria-hidden="true"
				class="pointer-events-none visible absolute -z-10 rounded-2xl"
				style="left:{video.hole.x}px;top:{video.hole.y}px;width:{video.hole.w}px;height:{video.hole
					.h}px;box-shadow:0 0 0 100vmax var(--background)"
			></div>
		{/if}
		<ResizeBorders />
		<!-- Top command deck: brand, navigation, integrations and window controls in one row. -->
		<CommandDeck />
		<!-- Body row under the deck: stage sheet + Now Playing rail share one 8 px well. -->
		<div class="relative flex min-h-0 min-w-0 flex-1 gap-2 p-2 pt-0">
			<!-- Stage sheet: the page lives inside this rounded, clipped sheet. While mpv's picture
			     is up it steps aside entirely (borderless, transparent) so the video hole shows through. -->
			<div
				data-app-stage
				class="relative flex min-h-0 min-w-0 flex-1 overflow-hidden rounded-2xl border {video.hole
					? 'border-transparent bg-transparent'
					: 'border-border/60 bg-background'}"
			>
				<!-- dragScroll: dragging a card up to home's Shortcuts grid has to be possible from
				     anywhere in the feed, so aiming at the top edge scrolls this container while
				     the drag is in flight. -->
				<main
					data-app-main
					class="min-w-0 flex-1 overflow-y-auto {video.hole ? 'invisible' : ''}"
					bind:this={scroller}
					{@attach dragScroll}
				>
					<!-- Remount the current page on sign-in/out so it refetches with the new account, and on
					     a refresh (deck button / F5), which drops the browse cache first. -->
					{#key `${auth.epoch}:${ui.epoch}`}
						{@render children()}
					{/key}
				</main>
				<!-- Always mounted, unlike the player view: it owns the one <video> element, which
				     has to keep playing while the view is closed. Not on Linux, where mpv draws the
				     picture itself (prefs.nativeVideo). -->
				{#if !prefs.nativeVideo}<VideoSurface />{/if}

				<!-- Status banners, bottom-right inside the stage above the 32 px page gutter so they
				     never collide with the bottom-left back-to-top/dock slot or the rail. z-[100] keeps
				     recovery above theater mode, as before. pointer-events-auto on each card only:
				     an open dialog sets pointer-events:none on body. -->
				<div
					class="pointer-events-none absolute bottom-8 right-6 z-[100] flex max-w-[min(34rem,calc(100%-3rem))] flex-col items-end gap-2"
				>
					{#if ui.webRecovery}
						<div
							transition:fly={{ y: 16, duration: 220, easing: cubicOut }}
							class="pointer-events-auto max-w-full"
						>
							<div
								role="alert"
								class="relative flex items-center gap-3 rounded-xl lg-glass lg-glass-pop px-4 py-2 text-sm"
							>
								<HugeiconsIcon icon={AlertCircleIcon} class="h-4 w-4 shrink-0 text-muted-foreground" />
								<span class="min-w-0">
									{ui.webRecovery.reason === 'unresponsive'
										? t('recovery.unresponsive')
										: t('recovery.crashed')}
								</span>
								<Button
									size="sm"
									variant="outline"
									class="shrink-0"
									disabled={recoveryCopy === 'busy'}
									onclick={copyRecoveryDiagnostics}
								>
									{recoveryCopy === 'copied'
										? t('settings.about.diagnostics_copied')
										: t('settings.about.diagnostics')}
								</Button>
								<Button
									variant="ghost"
									size="icon-sm"
									class="-mr-2 shrink-0 text-muted-foreground hover:text-foreground"
									aria-label={t('common.close')}
									onclick={() => (ui.webRecovery = null)}
								>
									<HugeiconsIcon icon={Cancel01Icon} strokeWidth={2} />
								</Button>
							</div>
						</div>
					{/if}

					{#if updateState.available}
						<div
							transition:fly={{ y: 16, duration: 220, easing: cubicOut }}
							class="pointer-events-auto max-w-full"
						>
							<div class="relative flex items-center gap-3 rounded-xl lg-glass lg-glass-pop px-4 py-2 text-sm">
								<span class="min-w-0">{availableMessage(updateState.available)}</span>
								{#if updateState.canInstall}
									<Button size="sm" onclick={installUpdate} disabled={updateState.installing}>
										{updateState.installing ? t('common.loading') : t('settings.about.install_update')}
									</Button>
								{:else}
									<!-- Packaged build (.rpm, AUR): the updater can only rewrite an AppImage, so send them
									     to the releases page and let their package manager do it. -->
									<Button size="sm" onclick={openDownloadPage}>{t('settings.about.download_page')}</Button>
								{/if}
								{#if !updateState.installing}
									<Button
										variant="ghost"
										size="icon-sm"
										class="-mr-2 shrink-0 text-muted-foreground hover:text-foreground"
										aria-label={t('common.close')}
										onclick={() => (updateState.available = null)}
									>
										<HugeiconsIcon icon={Cancel01Icon} strokeWidth={2} />
									</Button>
								{/if}
							</div>
						</div>
					{/if}

					{#if ui.toast}
						{@const toastItem = ui.toast}
						<div
							transition:fly={{ y: 16, duration: 220, easing: cubicOut }}
							class="pointer-events-auto max-w-full"
						>
							<div class="relative flex items-center gap-2 rounded-xl lg-glass lg-glass-pop px-4 py-2 text-sm">
								<!-- Three branches instead of a ternary on `icon`: HugeiconsIcon freezes `icon` at mount, so a
								     new toast replacing a visible one would keep the old glyph. -->
								{#if toastItem.kind === 'success'}
									<HugeiconsIcon icon={CheckmarkCircle02Icon} class="h-4 w-4 shrink-0 text-primary" />
								{:else if toastItem.kind === 'error'}
									<HugeiconsIcon icon={AlertCircleIcon} class="h-4 w-4 shrink-0 text-destructive" />
								{:else}
									<HugeiconsIcon icon={InformationCircleIcon} class="h-4 w-4 shrink-0 text-muted-foreground" />
								{/if}
								<span class="min-w-0">{toastItem.msg}</span>
								{#if toastItem.action}
									{@const action = toastItem.action}
									<Button
										size="sm"
										variant="outline"
										class="-my-1 ml-1 h-7 shrink-0"
										onclick={() => {
											ui.toast = null;
											action.run();
										}}
									>
										{action.label}
									</Button>
								{/if}
							</div>
						</div>
					{/if}
				</div>
			</div>

			<!-- Right Now Playing rail; label gives the sibling landmark a name for screen readers. -->
			<aside aria-label={t('player.now_playing')} class="flex shrink-0">
				<PlayerRail />
			</aside>

			<!-- Full Now Playing view: absolutely covers stage + rail inside this row, below the deck. -->
			{#if np.open && playback.now}
				<NowPlaying />
			{/if}
		</div>
	</div>

	<!-- Theater mode covers everything, deck included, and puts the window in fullscreen for as
	     long as it is mounted. Nothing playing means nothing to show, and that guard is also what
	     closes it (and leaves fullscreen) when the queue runs out. -->
	{#if ui.theaterOpen && playback.now}<TheaterMode />{/if}
	{#if ui.recapOpen}<Recap />{/if}

	<CommandPalette />
	<KeyboardShortcuts />
	<AddToPlaylist />
	<NewPlaylistDialog />
	<ShareDialog />
	<SettingsDialog />
	<TempoPitchDialog bind:open={ui.tempoPitchOpen} />
	<ChannelPicker />
	<ListenTogether />
	<LinkDialog />
	<LinkSharePrompt />
	<ImportDialog />
	<BackupDialog />
	<KaraokeSetupDialog />
{/if}
