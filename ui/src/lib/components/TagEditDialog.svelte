<script lang="ts">
	// "Edit tags" for a local file: title, artist, album, numbers, year, genre and cover art.
	// Saving rewrites the tags inside the file itself (Rust `local::apply_tag_edit`), so the edit
	// travels with the music and the next scan reads exactly what was typed here.
	import { untrack } from 'svelte';
	import { open as pickFile } from '@tauri-apps/plugin-dialog';
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import { ImageAdd02Icon, Delete02Icon, Loading03Icon } from '@hugeicons/core-free-icons';
	import * as Dialog from '$lib/components/ui/dialog';
	import { Button } from '$lib/components/ui/button';
	import { Input } from '$lib/components/ui/input';
	import * as api from '$lib/api';
	import { scanLocal, toast } from '$lib/player.svelte';
	import { t } from '$lib/i18n.svelte';

	let {
		open = $bindable(false),
		path = null
	}: {
		open: boolean;
		/** Absolute path of the local file to edit. */
		path: string | null;
	} = $props();

	let detail = $state<api.LocalTrackDetail | null>(null);
	let loading = $state(false);
	let saving = $state(false);
	let error = $state<string | null>(null);

	let title = $state('');
	let artist = $state('');
	let album = $state('');
	let albumArtist = $state('');
	let trackNo = $state(0);
	let discNo = $state(0);
	let year = $state(0);
	let genre = $state('');
	let coverMode = $state<'keep' | 'reset' | 'file'>('keep');
	let coverPath = $state<string | null>(null);
	let coverPreview = $state<string | null>(null);

	// Pull the file's tags fresh on every open so a cancelled edit leaves nothing behind.
	$effect(() => {
		if (!open || !path) return;
		untrack(() => load(path));
	});

	async function load(p: string) {
		loading = true;
		error = null;
		detail = null;
		try {
			const d = await api.localGetTrack(p);
			detail = d;
			title = d.title;
			artist = d.artist;
			album = d.album;
			albumArtist = d.albumArtist;
			trackNo = d.trackNo;
			discNo = d.discNo;
			year = d.year;
			genre = d.genre;
			coverMode = 'keep';
			coverPath = null;
			coverPreview = d.cover;
		} catch (e) {
			error = String(e);
		} finally {
			loading = false;
		}
	}

	async function pickCover() {
		const picked = await pickFile({
			multiple: false,
			title: t('local.pick_cover'),
			filters: [{ name: t('local.image_filter'), extensions: ['jpg', 'jpeg', 'png', 'webp'] }]
		});
		if (typeof picked === 'string') {
			coverPath = picked;
			coverMode = 'file';
			coverPreview = null;
		}
	}

	function resetCover() {
		coverPath = null;
		coverMode = 'reset';
		coverPreview = null;
	}

	async function save() {
		if (!path || !detail || saving) return;
		saving = true;
		const edit: api.TagEdit = {
			title: title.trim(),
			artist: artist.trim(),
			album: album.trim(),
			albumArtist: albumArtist.trim(),
			trackNo: Math.max(0, Math.floor(trackNo) || 0),
			discNo: Math.max(0, Math.floor(discNo) || 0),
			year: Math.max(0, Math.floor(year) || 0),
			genre: genre.trim(),
			coverMode,
			coverPath: coverMode === 'file' ? coverPath : null
		};
		try {
			await api.localEditTags(path, edit);
			toast.success(t('local.tags_saved'));
			open = false;
			scanLocal();
		} catch (e) {
			toast.error(String(e));
		} finally {
			saving = false;
		}
	}
</script>

<Dialog.Root bind:open>
	<Dialog.Content class="sm:max-w-xl">
		<Dialog.Header>
			<Dialog.Title>{t('local.edit_tags')}</Dialog.Title>
			<Dialog.Description>{t('local.edit_tags_hint')}</Dialog.Description>
		</Dialog.Header>
		{#if loading}
			<div class="flex items-center justify-center gap-2 py-10 text-sm text-muted-foreground">
				<HugeiconsIcon icon={Loading03Icon} class="h-4 w-4 animate-spin" />
				{t('common.loading')}
			</div>
		{:else if error}
			<p class="py-6 text-sm text-destructive">{error}</p>
		{:else if detail}
			<form
				class="flex flex-col gap-4"
				onsubmit={(e) => {
					e.preventDefault();
					save();
				}}
			>
				<div class="flex gap-4">
					<div class="flex shrink-0 flex-col items-center gap-1.5">
						<button
							type="button"
							class="group relative h-28 w-28 cursor-pointer overflow-hidden rounded-xl border bg-muted"
							onclick={pickCover}
							aria-label={t('local.pick_cover')}
						>
							{#if coverPreview}
								<img src={coverPreview} alt="" class="h-full w-full object-cover" />
							{:else if coverMode === 'file' && coverPath}
								<span class="flex h-full w-full items-center justify-center break-all px-2 text-center text-[11px] text-muted-foreground">
									{coverPath.split(/[\\/]/).pop()}
								</span>
							{:else}
								<span class="flex h-full w-full items-center justify-center text-xs text-muted-foreground">
									{t('local.no_cover')}
								</span>
							{/if}
							<span
								class="absolute inset-0 flex flex-col items-center justify-center gap-1 bg-black/60 text-xs font-medium text-white opacity-0 transition group-hover:opacity-100 group-focus-visible:opacity-100"
							>
								<HugeiconsIcon icon={ImageAdd02Icon} class="h-6 w-6" />
								{t('local.pick_cover')}
							</span>
						</button>
						{#if detail.cover || coverMode === 'file'}
							<Button
								type="button"
								variant="ghost"
								size="sm"
								class="gap-1.5 text-xs text-muted-foreground"
								onclick={resetCover}
							>
								<HugeiconsIcon icon={Delete02Icon} class="h-3.5 w-3.5" />
								{t('local.remove_cover')}
							</Button>
						{/if}
					</div>
					<div class="grid min-w-0 flex-1 gap-3">
						<label class="flex flex-col gap-1 text-xs text-muted-foreground">
							{t('local.field_title')}
							<Input bind:value={title} aria-label={t('local.field_title')} />
						</label>
						<label class="flex flex-col gap-1 text-xs text-muted-foreground">
							{t('local.field_artist')}
							<Input bind:value={artist} aria-label={t('local.field_artist')} />
						</label>
						<label class="flex flex-col gap-1 text-xs text-muted-foreground">
							{t('local.field_album')}
							<Input bind:value={album} aria-label={t('local.field_album')} />
						</label>
						<label class="flex flex-col gap-1 text-xs text-muted-foreground">
							{t('local.field_album_artist')}
							<Input bind:value={albumArtist} aria-label={t('local.field_album_artist')} />
						</label>
					</div>
				</div>
				<div class="grid grid-cols-2 gap-3 sm:grid-cols-4">
					<label class="flex flex-col gap-1 text-xs text-muted-foreground">
						{t('local.field_track_no')}
						<Input type="number" min={0} bind:value={trackNo} aria-label={t('local.field_track_no')} />
					</label>
					<label class="flex flex-col gap-1 text-xs text-muted-foreground">
						{t('local.field_disc_no')}
						<Input type="number" min={0} bind:value={discNo} aria-label={t('local.field_disc_no')} />
					</label>
					<label class="flex flex-col gap-1 text-xs text-muted-foreground">
						{t('local.field_year')}
						<Input type="number" min={0} bind:value={year} aria-label={t('local.field_year')} />
					</label>
					<label class="flex flex-col gap-1 text-xs text-muted-foreground">
						{t('local.field_genre')}
						<Input bind:value={genre} aria-label={t('local.field_genre')} />
					</label>
				</div>
				<p class="truncate font-mono text-[11px] text-muted-foreground" title={detail.path}>
					{detail.path}
				</p>
				<Dialog.Footer>
					<Button type="button" variant="outline" onclick={() => (open = false)}>
						{t('common.cancel')}
					</Button>
					<Button type="submit" disabled={saving || !title.trim()}>
						{saving ? t('common.loading') : t('local.save_tags')}
					</Button>
				</Dialog.Footer>
			</form>
		{/if}
	</Dialog.Content>
</Dialog.Root>
