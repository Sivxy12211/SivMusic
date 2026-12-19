<script lang="ts">
    import { page } from "$app/state";
    import { goto } from "$app/navigation";
    import { HugeiconsIcon } from "@hugeicons/svelte";
    import {
        PlayIcon,
        MoreHorizontalIcon,
        PlayListAddIcon,
        Radio02Icon,
        ArrowUpNarrowWideIcon,
        ArrowDownWideNarrowIcon,
        DashboardSquare02Icon,
        Share08Icon,
        BookmarkAdd02Icon,
        BookmarkCheck02Icon,
        Download01Icon,
        CheckmarkCircle02Icon,
        UserListIcon,
        CursorMagicSelection04Icon,
    } from "@hugeicons/core-free-icons";
    import TrackRow from "$lib/components/TrackRow.svelte";
    import TrackColumns, { chosen } from "$lib/components/TrackColumns.svelte";
    import { availableColumns, fitColumns } from "$lib/trackcolumns";
    import TrackSelectionBar from "$lib/components/TrackSelectionBar.svelte";
    import { trackSelection } from "$lib/selection.svelte";
    import TrackFilter, {
        filterTracks,
    } from "$lib/components/TrackFilter.svelte";
    import * as Popover from "$lib/components/ui/popover";
    import { buttonVariants } from "$lib/components/ui/button";
    import SivMusicLoader from "$lib/components/SivMusicLoader.svelte";
    import Shelf from "$lib/components/Shelf.svelte";
    import ErrorState from "$lib/components/ErrorState.svelte";
    import ArtistLine from "$lib/components/ArtistLine.svelte";
    import ShuffleMark from "$lib/components/ShuffleMark.svelte";
    import ShuffleMenu from "$lib/components/ShuffleMenu.svelte";
    import ExplicitIcon from "$lib/components/ExplicitIcon.svelte";
    import * as api from "$lib/api";
    import type { AlbumPage, BrowseItem } from "$lib/api";
    import {
        addPick,
        openShare,
        auth,
        enqueue,
        isSaved,
        playback,
        openAddManyToPlaylist,
        playFrom,
        shuffleFrom,
        shuffleModeFor,
        startRadio,
        toast,
        noteLibrary,
        toggleSaved,
    } from "$lib/player.svelte";
    import { getCached, putCached } from "$lib/pagecache";
    import { thumb } from "$lib/thumb";
    import { t } from "$lib/i18n.svelte";
    import { canDownload } from "$lib/offline";
    import { downloadSongs, isDownloaded } from "$lib/offline.svelte";

    let album = $state<AlbumPage | null>(null);
    let loading = $state(true);
    let error = $state<string | null>(null);
    let expanded = $state(false);
    // ⋯ options menu (Popover).
    let menuOpen = $state(false);

    function run(action: () => void) {
        menuOpen = false;
        action();
    }
    // Header filter box: matches title / artist / album.
    let query = $state("");

    const id = $derived(page.params.id ?? "");
    // The rows actually on screen. Identical to `album.items` with no query typed.
    const shown = $derived(filterTracks(album?.items ?? [], query));
    const selection = trackSelection(() => album?.items ?? [], () => shown, () => `${auth.epoch}:${id}`);
    // The optional columns (`TrackColumns`). Album is never one here: every row would repeat the title.
    const availCols = $derived(availableColumns(album?.items ?? [], true));
    let listPx = $state(0);
    const cols = $derived(fitColumns(availCols.filter((c) => chosen.list.includes(c)), listPx));
    // A local album has no YouTube playlist behind it: nothing to save or add to a playlist.
    // Playing, shuffling and Shortcuts all work exactly the same.
    const isLocal = $derived(api.isLocalId(id));
    const nowId = $derived(playback.now?.videoId);
    // Offline downloads (S3): local files are already on disk; streamable albums can be pinned.
    const downloadableTracks = $derived((album?.items ?? []).filter(canDownload));
    const allTracksDownloaded = $derived(
        downloadableTracks.length > 0 &&
            downloadableTracks.every((s) => isDownloaded(s.video_id)),
    );
    async function downloadAlbum() {
        if (!album?.items.length) return;
        await downloadSongs(album.items);
    }

    async function load(aid: string) {
        const key = `album:${aid}`;
        const hit = getCached<AlbumPage>(key);
        if (hit) {
            album = hit;
            loading = false;
        } else {
            loading = true;
            album = null;
        }
        error = null;
        expanded = false;
        query = "";
        try {
            const fresh = await api.getAlbum(aid);
            if (aid !== id) return; // superseded by navigation — drop the stale response
            // YouTube took this album down and re-released it (#797): open the new one at its own
            // address, so saving, sharing and Recently played all get the id that still works.
            if (fresh.movedTo) {
                putCached(`album:${fresh.movedTo}`, fresh);
                await goto(`/album/${encodeURIComponent(fresh.movedTo)}`, { replaceState: true });
                return;
            }
            album = fresh;
            putCached(key, fresh);
        } catch (e) {
            if (aid !== id) return;
            if (!hit) error = String(e);
        } finally {
            if (aid === id) loading = false;
        }
    }

    $effect(() => {
        if (id) load(id);
    });

    // A local track deleted off disk vanishes from the open page too, header count included: the
    // page is rebuilt from SQLite (already pruned) rather than patched, so nothing can go stale.
    // An album whose last file is gone has no page left to show — step back to the library.
    $effect(() => {
        const un = api.onLocalChanged(async ({ removed }) => {
            const a = album;
            if (!isLocal || !a) return;
            const gone = new Set(removed);
            const items = a.items.filter((i) => !gone.has(i.video_id));
            if (items.length === a.items.length) return; // not this album
            a.items = items; // the row goes now; the refetch below repairs the header counts
            await load(id);
            if (!album?.items.length) goto("/library?tab=local");
        });
        return () => un.then((f) => f());
    });

    // This album as a card, for the sidebar's last-played sort and the Shortcuts grid.
    const asItem = (): BrowseItem => ({
        // A local artist opens this route too — it stays an artist on the Shortcuts grid, so the
        // tile keeps its circle (see browse.ts `hrefFor`).
        kind: id.startsWith(api.LOCAL_ARTIST_PREFIX) ? "artist" : "album",
        id,
        title: album?.title ?? "Album",
        subtitle: album?.artist,
        thumbnail: album?.thumbnail,
        // Recently played keeps this object as the card it draws, so without the flag an album
        // played from its own page would lose the mark it has everywhere else.
        explicit: album?.explicit,
    });

    // `start` indexes the rows on screen, which a filter narrows. The queue is always the whole
    // album: the search box finds a track, it doesn't decide what plays after it, so playing a
    // match has to leave the same queue behind as scrolling to that row would.
    function playAll(start: number | null) {
        if (!album) return;
        const at = start === null ? null : album.items.indexOf(shown[start]);
        playFrom(asItem(), album.items, at === -1 ? null : at, album.playlistId);
    }
    function radio() {
        if (!album?.playlistId) return;
        menuOpen = false;
        startRadio("playlist", album.playlistId, album.title);
    }
    // Dynamic shuffle draws on the album's audio playlist radio; a local album has none.
    const dynamicOffered = $derived(!isLocal && !!album?.playlistId);
    const shuffleMode = $derived(shuffleModeFor(album?.playlistId));
    function shuffle(mode: "on" | "dynamic") {
        if (!album?.items.length) return;
        menuOpen = false;
        // Real order + shuffle flag — the backend shuffles (fresh each time, restorable).
        if (dynamicOffered) shuffleFrom(mode, asItem(), album.items, album.playlistId);
        // No menu here, so the button keeps meaning "shuffle this from the top", playing or not.
        else playFrom(asItem(), album.items, null, album.playlistId, true);
    }
    // Saved on YouTube (signed in) or on this machine (signed out, and anything saved before the
    // user ever signed in). The button reads both, so a local save can't show as "Save to library"
    // while its tile sits in the library.
    const savedHere = $derived(isSaved(id));
    const inLibrary = $derived((album?.inLibrary ?? false) || savedHere);

    // Signed in, saving an album is a "like" on its audio playlist: optimistic, the button flips now
    // and reverts if YouTube rejects it (mutating `album` updates the page cache, which holds this
    // same object). Signed out there is nobody to tell, so it goes in the local library instead.
    let savingLibrary = $state(false);
    async function toggleLibrary() {
        const a = album;
        if (!a || savingLibrary) return;
        const next = !inLibrary;
        if (!auth.account?.signedIn || !a.playlistId) {
            toggleSaved(asItem());
            toast.success(next ? t('library.saved_to_library') : t('toasts.removed_from_library'));
            return;
        }
        // Signed in: YouTube owns it from here. The local row is kept in step rather than dropped,
        // so a card's ⋯ menu elsewhere shows the album as being in the library (and it still renders
        // offline); `noteLibrary` flags it synced, so nothing offers a local-only removal.
        if (a.inLibrary === next) {
            noteLibrary(asItem(), next);
            toast.success(next ? t('library.saved_to_library') : t('toasts.removed_from_library'));
            return; // YouTube already agrees; only the local row had to move
        }
        a.inLibrary = next;
        savingLibrary = true;
        try {
            await api.setAlbumSaved(a.playlistId, next);
            noteLibrary(asItem(), next);
            toast.success(next ? t('library.saved_to_library') : t('toasts.removed_from_library'));
        } catch (e) {
            a.inLibrary = !next;
            toast.error(String(e));
        } finally {
            savingLibrary = false;
        }
    }

    function queue(next: boolean) {
        if (!album?.items.length) return;
        menuOpen = false;
        enqueue(album.items, next, album.title, album.continuation);
    }

    function saveToPlaylist() {
        if (!album?.items.length) return;
        menuOpen = false;
        openAddManyToPlaylist(album.items);
    }

    // A shelf's "See all" opens the same grid route the artist page uses.
    function showMore(s: { title: string; moreBrowseId?: string; moreParams?: string }) {
        const q = new URLSearchParams({ id: s.moreBrowseId!, title: s.title });
        if (s.moreParams) q.set("params", s.moreParams);
        goto(`/list?${q.toString()}`);
    }
</script>

{#if loading}
    <div class="p-6">
        <h1 class="font-heading text-2xl font-bold tracking-tight">{t("common.album_singular")}</h1>
        <div class="flex h-64 items-center justify-center"><SivMusicLoader /></div>
    </div>
{:else if error}
    <div class="p-6">
        <h1 class="font-heading text-2xl font-bold tracking-tight">{t("common.album_singular")}</h1>
        <ErrorState message={error} onRetry={() => load(id)} />
    </div>
{:else if album}
    <!-- Header with the blurred album cover as a hero backdrop -->
    <div class="content-in relative overflow-hidden">
        <!-- The wash and its fade share one layer (`art-wash` on the wrapper): see HomeHero. -->
        <div class="art-wash absolute inset-0 overflow-hidden">
            {#if album.thumbnail}
                <!-- Blurred backdrop: blur-2xl destroys any detail a bigger source would carry, so
                     ask for the smallest thing that still reads as the cover's colours. -->
                <img
                    src={thumb(album.thumbnail, 96)}
                    alt=""
                    class="absolute inset-0 h-full w-full scale-110 object-cover opacity-50 blur-2xl"
                />
            {/if}
            <div
                class="absolute inset-0 bg-gradient-to-t from-background via-background/75 to-background/40"
            ></div>
        </div>

        <div class="relative flex flex-col gap-5 p-6 pt-10">
            <div class="flex items-end gap-5">
                <!-- Inline width/height so the size holds even against a stale dev-server CSS that -->
                <!-- hasn't regenerated a newly-used spacing utility (would fall back to intrinsic size). -->
                {#if album.thumbnail}
                    <img
                        src={thumb(album.thumbnail, 400)}
                        alt=""
                        style="width:7rem;height:7rem"
                        class="shrink-0 rounded-xl object-cover shadow-2xl"
                    />
                {:else}
                    <div
                        style="width:7rem;height:7rem"
                        class="shrink-0 rounded-xl bg-muted"
                    ></div>
                {/if}
                <div class="min-w-0">
                    <div
                        class="text-xs font-semibold uppercase tracking-wide text-muted-foreground"
                    >
                        {album.subtitle ?? "Album"}
                    </div>
                    <h1
                        class="mt-1 font-heading text-4xl font-bold tracking-tight drop-shadow"
                    >
                        {album.title ?? "Album"}
                    </h1>
                    <div
                        class="mt-2 flex flex-wrap items-center gap-x-2 gap-y-1 text-sm text-muted-foreground"
                    >
                        {#if album.explicit}
                            <ExplicitIcon class="h-4 w-4 shrink-0" />
                        {/if}
                        {#if album.artist}
                            <span
                                class="flex items-center gap-1.5 font-medium text-foreground"
                            >
                                {#if album.artistThumbnail}
                                    <img
                                        src={album.artistThumbnail}
                                        alt=""
                                        class="h-5 w-5 rounded-full object-cover"
                                    />
                                {/if}
                                <ArtistLine
                                    runs={album.artistRuns}
                                    text={album.artist}
                                />
                            </span>
                        {/if}
                        {#if album.secondSubtitle}
                            <span class="text-muted-foreground/60">•</span>
                            <span>{album.secondSubtitle}</span>
                        {/if}
                    </div>
                </div>
            </div>

            {#if album.description}
                <div class="max-w-2xl">
                    <p
                        class="text-sm text-foreground/80 {expanded
                            ? ''
                            : 'line-clamp-2'}"
                    >
                        {album.description}
                    </p>
                    <button
                        class="mt-1 cursor-pointer text-xs font-semibold uppercase text-muted-foreground hover:text-foreground"
                        onclick={() => (expanded = !expanded)}
                    >
                        {expanded ? t("common.less") : t("common.more")}
                    </button>
                </div>
            {/if}

            <div class="absolute right-6 top-6 z-10">
                <TrackFilter bind:value={query} placeholder={t("common.search_this_album")} />
            </div>

            <!-- Controls: Play primary, Shuffle icon, overflow. Everything else lives in ?. -->
            <div class="relative flex flex-wrap items-center gap-3">
                <button
                    class="flex cursor-pointer items-center gap-2 rounded-full text-foreground bg-primary px-6 py-2.5 text-sm font-semibold transition hover:opacity-90 disabled:opacity-50"
                    onclick={() => playAll(null)}
                    disabled={!album.items.length}
                >
                    <HugeiconsIcon icon={PlayIcon} class="h-4 w-4" /> {t("player.play")}
                </button>
                <ShuffleMenu
                    dynamic={dynamicOffered}
                    active={shuffleMode}
                    onpick={shuffle}
                    label={t("common.shuffle")}
                    disabled={!album.items.length}
                    class="{buttonVariants({ variant: 'outline', size: 'icon-sm' })} relative cursor-pointer after:absolute after:-inset-1 after:content-['']"
                >
                    <ShuffleMark dynamic={shuffleMode === "dynamic"} class="h-4 w-4" />
                </ShuffleMenu>
                <Popover.Root bind:open={menuOpen}>
                    <Popover.Trigger
                        class="{buttonVariants({ variant: 'outline', size: 'icon-sm' })} relative cursor-pointer after:absolute after:-inset-1 after:content-['']"
                        aria-label={t("a11y.more_options")}
                    >
                        <HugeiconsIcon icon={MoreHorizontalIcon} class="size-4" />
                    </Popover.Trigger>
                    <Popover.Content
                        side="bottom"
                        align="end"
                        sideOffset={6}
                        class="w-auto min-w-52 gap-0.5 p-1"
                    >
                        <button
                            class="flex w-full cursor-pointer items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm hover:bg-accent/10"
                            onclick={() => run(() => queue(true))}
                        >
                            <HugeiconsIcon icon={ArrowUpNarrowWideIcon} class="h-4 w-4" />
                            {t("player.play_next")}
                        </button>
                        <button
                            class="flex w-full cursor-pointer items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm hover:bg-accent/10"
                            onclick={() => run(() => queue(false))}
                        >
                            <HugeiconsIcon icon={ArrowDownWideNarrowIcon} class="h-4 w-4" />
                            {t("player.add_to_queue")}
                        </button>
                        {#if !isLocal}
                            <button
                                class="flex w-full cursor-pointer items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm hover:bg-accent/10 disabled:opacity-50"
                                disabled={savingLibrary}
                                onclick={() => run(() => void toggleLibrary())}
                            >
                                <HugeiconsIcon
                                    icon={BookmarkAdd02Icon}
                                    altIcon={BookmarkCheck02Icon}
                                    showAlt={inLibrary}
                                    class="h-4 w-4"
                                />
                                {inLibrary
                                    ? t("library.remove_from_library")
                                    : t("library.save_to_library")}
                            </button>
                            <button
                                class="flex w-full cursor-pointer items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm hover:bg-accent/10 disabled:opacity-50"
                                disabled={!downloadableTracks.length}
                                onclick={() => run(() => void downloadAlbum())}
                            >
                                {#if allTracksDownloaded}
                                    <HugeiconsIcon
                                        icon={CheckmarkCircle02Icon}
                                        class="h-4 w-4 text-primary"
                                    />
                                {:else}
                                    <HugeiconsIcon icon={Download01Icon} class="h-4 w-4" />
                                {/if}
                                {allTracksDownloaded
                                    ? t("downloads.album_downloaded")
                                    : t("downloads.album_pin")}
                            </button>
                        {/if}
                        {#if !isLocal && album.playlistId}
                            <button
                                class="flex w-full cursor-pointer items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm hover:bg-accent/10"
                                onclick={() => run(radio)}
                            >
                                <HugeiconsIcon icon={Radio02Icon} class="h-4 w-4" />
                                {t("player.start_radio")}
                            </button>
                        {/if}
                        {#if album.artistId}
                            <button
                                class="flex w-full cursor-pointer items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm hover:bg-accent/10"
                                onclick={() =>
                                    run(() => {
                                        const artistId = album?.artistId;
                                        if (artistId) {
                                            goto(`/artist/${encodeURIComponent(artistId)}`);
                                        }
                                    })}
                            >
                                <HugeiconsIcon icon={UserListIcon} class="h-4 w-4" />
                                {t("player.go_to_artist")}
                            </button>
                        {/if}
                        <button
                            class="flex w-full cursor-pointer items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm hover:bg-accent/10"
                            onclick={() => run(saveToPlaylist)}
                        >
                            <HugeiconsIcon icon={PlayListAddIcon} class="h-4 w-4" />
                            {t("player.save_to_playlist")}
                        </button>
                        <button
                            class="flex w-full cursor-pointer items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm hover:bg-accent/10"
                            onclick={() => run(() => addPick(asItem()))}
                        >
                            <HugeiconsIcon icon={DashboardSquare02Icon} class="h-4 w-4" />
                            {t("home.add_shortcut")}
                        </button>
                        <button
                            class="flex w-full cursor-pointer items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm hover:bg-accent/10"
                            onclick={() =>
                                run(() =>
                                    selection.active ? selection.exit() : selection.enter(),
                                )}
                        >
                            <HugeiconsIcon icon={CursorMagicSelection04Icon} class="h-4 w-4" />
                            {selection.active ? t("selection.exit") : t("selection.enter")}
                        </button>
                        {#if !isLocal}
                            <button
                                class="flex w-full cursor-pointer items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm hover:bg-accent/10"
                                onclick={() => run(() => openShare(asItem()))}
                            >
                                <HugeiconsIcon icon={Share08Icon} class="h-4 w-4" />
                                {t("player.share")}
                            </button>
                        {/if}
                    </Popover.Content>
                </Popover.Root>
            </div>
        </div>
    </div>

    <!-- Numbered track list -->
    <div class="content-in p-6 pt-2">
        <TrackSelectionBar {selection} from={album.title} />
        {#if shown.length}
            <!-- Its width decides which columns fit (`fitColumns`). -->
            <div bind:clientWidth={listPx}>
                <TrackColumns available={availCols} columns={cols} selecting={selection.active} />
                {#each shown as item, i (JSON.stringify([item.video_id, i]))}
                    <TrackRow
                        song={item}
                        {selection}
                        selectionKey={selection.visibleKeys[i]}
                        index={i}
                        hideThumb
                        columns={cols}
                        active={item.video_id === nowId}
                        onplay={() => playAll(i)}
                        onAdd={() => openAddManyToPlaylist([item])}
                    />
                {/each}
            </div>
        {:else}
            <p class="p-4 text-sm text-muted-foreground">
                {query.trim()
                    ? t("library.no_matching_tracks", { query: query.trim() })
                    : t("library.empty_album")}
            </p>
        {/if}
    </div>

    <!-- Other versions of this release, and what sits near it. Ruled off from the tracks so the
         page reads as the album first and its surroundings second. -->
    {#if album.sections?.length}
        <div class="content-in mt-2 flex flex-col gap-8 border-t px-6 pb-8 pt-8">
            {#each album.sections as section, i (i + ":" + section.title)}
                <Shelf
                    title={section.title}
                    items={section.items}
                    onMore={section.moreBrowseId
                        ? () => showMore(section)
                        : undefined}
                />
            {/each}
        </div>
    {/if}
{/if}
