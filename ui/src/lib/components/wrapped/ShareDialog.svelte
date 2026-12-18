<script lang="ts">
	// Share a year of Wrapped: pick a template and one of three sizes, preview the PNG the canvas
	// renderer draws, then save it, copy the image, or copy a plain-text caption.
	import { untrack } from 'svelte';
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import { ClipboardIcon, Copy01Icon, Download04Icon, Loading03Icon } from '@hugeicons/core-free-icons';
	import * as Dialog from '$lib/components/ui/dialog';
	import * as api from '$lib/api';
	import type { ListeningStats } from '$lib/api';
	import { copyText } from '$lib/clipboard';
	import { currentLocale, t } from '$lib/i18n.svelte';
	import { toast } from '$lib/player.svelte';
	import { tagOf } from '$lib/stats';
	import { drawCard } from '$lib/recapcard';
	import {
		availableTemplates,
		buildCaption,
		CARD_FORMATS,
		CARD_FORMAT_ORDER,
		cardFileName,
		type CaptionWords,
		type CardFormat,
		type CardTemplate
	} from '$lib/wrapped';
	import { buildCardData } from './card';

	let {
		open = $bindable(false),
		stats,
		year,
		soFar,
		template,
		badge
	}: {
		open?: boolean;
		stats: ListeningStats;
		year: number;
		soFar: boolean;
		template: CardTemplate;
		badge?: string;
	} = $props();

	const available = $derived(availableTemplates(stats));
	const firstTemplate = $derived(
		available.includes(template) ? template : (available[0] ?? 'cover')
	);
	const formats: Record<CardFormat, string> = {
		story: t('wrapped.format_story'),
		post: t('wrapped.format_post'),
		banner: t('wrapped.format_banner')
	};
	const names: Record<CardTemplate, string> = {
		cover: t('wrapped.template_cover'),
		numbers: t('wrapped.template_numbers'),
		top5: t('wrapped.template_top5'),
		heatmap: t('wrapped.template_heatmap'),
		decade: t('wrapped.template_decade'),
		comparison: t('wrapped.template_comparison')
	};

	let format = $state<CardFormat>('story');
	let tmpl = $state<CardTemplate>('cover');
	let png = $state<Uint8Array | null>(null);
	let url = $state<string | null>(null);
	let drawing = $state(false);
	let failed = $state(false);
	let busy = $state<'save' | 'copy' | 'caption' | null>(null);

	// Each opening starts from the slide's template, Story size.
	$effect(() => {
		if (!open) return;
		const initial = untrack(() => firstTemplate);
		untrack(() => {
			tmpl = initial;
			format = 'story';
		});
	});

	// Redraw whenever the card changes and the dialog is up.
	$effect(() => {
		if (!open) return;
		const pick = tmpl;
		const size = format;
		let alive = true;
		untrack(() => {
			drawing = true;
			failed = false;
		});
		drawCard(buildCardData(stats, year, soFar, badge), { template: pick, format: size })
			.then((bytes) => {
				if (!alive) return;
				png = bytes;
				url = URL.createObjectURL(new Blob([bytes as BlobPart], { type: 'image/png' }));
			})
			.catch((e) => {
				if (!alive) return;
				console.error('wrapped card failed', e);
				failed = true;
			})
			.finally(() => {
				if (alive) drawing = false;
			});
		return () => {
			alive = false;
		};
	});

	// Drop the previous preview once a new one replaces it, and on close.
	$effect(() => {
		const u = url;
		return () => {
			if (u) URL.revokeObjectURL(u);
		};
	});
	$effect(() => {
		if (!open && url) untrack(() => (url = null));
	});

	const dims = $derived(CARD_FORMATS[format]);
	const words = (): CaptionWords => ({
		heading: (y, so) =>
			so ? t('wrapped.caption_heading_so_far', { year: y }) : t('wrapped.caption_heading', { year: y }),
		minutes: t('wrapped.caption_minutes'),
		plays: t('wrapped.caption_plays'),
		songs: t('wrapped.caption_songs'),
		artists: t('wrapped.caption_artists'),
		topArtist: t('wrapped.caption_top_artist'),
		topSong: t('wrapped.caption_top_song'),
		topAlbum: t('wrapped.caption_top_album'),
		decade: t('wrapped.caption_decade'),
		streak: t('wrapped.caption_streak'),
		days: t('wrapped.caption_days'),
		newArtists: t('wrapped.caption_new_artists'),
		footer: t('wrapped.caption_footer')
	});
	const caption = $derived(
		buildCaption(stats, year, soFar, tagOf(currentLocale.id), words())
	);

	async function share(how: 'save' | 'copy' | 'caption') {
		if (busy) return;
		if (how !== 'caption' && !png) return;
		busy = how;
		try {
			if (how === 'caption') {
				await copyText(caption);
				toast.success(t('wrapped.caption_copied'));
			} else if (how === 'copy') {
				await api.copyRecapCard(png!);
				toast.success(t('recap.copied'));
			} else if (await api.saveRecapCard(png!, cardFileName(tmpl, year, format))) {
				toast.success(t('recap.saved'));
			}
		} catch (e) {
			toast.error(String(e));
		} finally {
			busy = null;
		}
	}
</script>

<Dialog.Root {open} onOpenChange={(v) => (open = v)}>
	<Dialog.Content stacked class="flex max-h-[88dvh] flex-col gap-0 overflow-hidden p-0 sm:max-w-2xl">
		<div class="flex items-start gap-3 px-6 pb-4 pr-14 pt-6">
			<div class="min-w-0">
				<Dialog.Title class="font-heading text-base font-semibold">
					{t('wrapped.share_title', { year })}
				</Dialog.Title>
				<Dialog.Description class="text-xs leading-relaxed text-muted-foreground">
					{t('wrapped.share_desc')}
				</Dialog.Description>
			</div>
		</div>

		<div class="min-h-0 flex-1 overflow-y-auto px-6 pb-4">
			<div class="grid gap-4 sm:grid-cols-[minmax(0,1fr)_minmax(0,1fr)]">
				<!-- Preview, held to a steady frame whichever size is picked. -->
				<div
					class="flex min-h-64 items-center justify-center rounded-2xl bg-muted/50 p-3"
					aria-live="polite"
				>
					{#if url}
						<img
							src={url}
							alt={t('recap.card_alt')}
							class="max-h-[44dvh] w-auto max-w-full rounded-lg shadow-lg"
							style="aspect-ratio:{dims.width}/{dims.height}"
							draggable="false"
						/>
					{:else if failed}
						<p class="text-sm text-muted-foreground">{t('wrapped.card_failed')}</p>
					{:else}
						<div class="flex flex-col items-center gap-2 text-sm text-muted-foreground">
							<HugeiconsIcon icon={Loading03Icon} class="size-6 animate-spin" />
							{t('wrapped.card_drawing')}
						</div>
					{/if}
				</div>

				<div class="flex flex-col gap-5">
					<div>
						<p class="mb-2 text-xs font-semibold uppercase tracking-wider text-muted-foreground">
							{t('wrapped.share_format')}
						</p>
						<div class="grid grid-cols-3 gap-2">
							{#each CARD_FORMAT_ORDER as f (f)}
								<button
									type="button"
									class="cursor-pointer rounded-xl border px-2 py-2 text-center text-xs font-semibold transition-colors {format ===
									f
										? 'border-primary bg-primary/10 text-foreground'
										: 'border-border text-muted-foreground hover:bg-muted'}"
									aria-pressed={format === f}
									onclick={() => (format = f)}
								>
									<span class="block">{formats[f]}</span>
									<span class="mt-0.5 block text-[10px] font-medium tabular-nums opacity-70">
										{CARD_FORMATS[f].width}×{CARD_FORMATS[f].height}
									</span>
								</button>
							{/each}
						</div>
					</div>

					<div>
						<p class="mb-2 text-xs font-semibold uppercase tracking-wider text-muted-foreground">
							{t('wrapped.share_template')}
						</p>
						<div class="flex flex-wrap gap-2">
							{#each available as tpl (tpl)}
								<button
									type="button"
									class="cursor-pointer rounded-full border px-3.5 py-1.5 text-xs font-semibold transition-colors {tmpl ===
									tpl
										? 'border-primary bg-primary/10 text-foreground'
										: 'border-border text-muted-foreground hover:bg-muted'}"
									aria-pressed={tmpl === tpl}
									onclick={() => (tmpl = tpl)}
								>
									{names[tpl]}
								</button>
							{/each}
						</div>
					</div>

					<div class="mt-auto flex flex-col gap-2">
						<button
							type="button"
							class="inline-flex h-10 cursor-pointer items-center justify-center gap-2 rounded-full bg-primary px-4 text-sm font-bold text-primary-foreground transition-transform hover:scale-[1.02] disabled:pointer-events-none disabled:opacity-50"
							disabled={!png || !!busy || drawing}
							onclick={() => share('save')}
						>
							<HugeiconsIcon icon={Download04Icon} class="size-4" />{t('recap.save_image')}
						</button>
						<div class="grid grid-cols-2 gap-2">
							<button
								type="button"
								class="inline-flex h-10 cursor-pointer items-center justify-center gap-2 rounded-full border px-3 text-sm font-semibold transition-colors hover:bg-muted disabled:pointer-events-none disabled:opacity-50"
								disabled={!png || !!busy || drawing}
								onclick={() => share('copy')}
							>
								<HugeiconsIcon icon={Copy01Icon} class="size-4" />{t('recap.copy_image')}
							</button>
							<button
								type="button"
								class="inline-flex h-10 cursor-pointer items-center justify-center gap-2 rounded-full border px-3 text-sm font-semibold transition-colors hover:bg-muted disabled:pointer-events-none disabled:opacity-50"
								disabled={!!busy}
								onclick={() => share('caption')}
							>
								<HugeiconsIcon icon={ClipboardIcon} class="size-4" />{t('wrapped.copy_caption')}
							</button>
						</div>
					</div>
				</div>
			</div>
		</div>
	</Dialog.Content>
</Dialog.Root>
