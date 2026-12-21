<script lang="ts">
	// "Made for you": the local Daily Mixes (S6). Each card carries a generated gradient cover keyed
	// on the anchor artist's name, so a mix keeps its colours day to day even as its tracks change.
	// Play/Shuffle start a queue, Queue appends, Save snapshots the mix into a local playlist.
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import {
		PlayIcon,
		ShuffleIcon,
		Queue01Icon,
		BookmarkAdd02Icon,
		MusicNote01Icon,
		SparklesIcon
	} from '@hugeicons/core-free-icons';
	import SectionHeading from './SectionHeading.svelte';
	import * as api from '$lib/api';
	import type { BrowseItem, DailyMix } from '$lib/api';
	import {
		enqueue,
		playFrom,
		refreshLocalPlaylists,
		toast
	} from '$lib/player.svelte';
	import { t } from '$lib/i18n.svelte';

	let { mixes }: { mixes: DailyMix[] } = $props();

	// Stable hue per anchor artist. HSV/HSL encoding keeps all mixes saturated and mid-dark, so the
	// white title stays legible over every cover.
	function hue(text: string): number {
		let h = 2166136261;
		for (let i = 0; i < text.length; i++) {
			h ^= text.charCodeAt(i);
			h = Math.imul(h, 16777619);
		}
		return ((h >>> 0) % 360 + 360) % 360;
	}
	function coverStyle(mix: DailyMix): string {
		const h = hue(mix.artist || mix.title);
		return `background: linear-gradient(140deg, hsl(${h} 68% 34%) 0%, hsl(${(h + 42) % 360} 74% 46%) 52%, hsl(${(h + 128) % 360} 62% 30%) 100%);`;
	}

	function sourceOf(mix: DailyMix): BrowseItem {
		return {
			kind: 'playlist',
			id: mix.id,
			title: mix.title,
			subtitle: mix.subtitle,
			thumbnail: mix.thumbnail ?? undefined
		};
	}

	function play(mix: DailyMix, shuffle = false) {
		if (!mix.items.length) return;
		void playFrom(sourceOf(mix), mix.items, shuffle ? null : 0, undefined, shuffle);
	}

	function queue(mix: DailyMix) {
		if (!mix.items.length) return;
		void enqueue(mix.items, false, mix.title);
	}

	let saving = $state<string | null>(null);
	async function save(mix: DailyMix) {
		if (!mix.items.length || saving) return;
		saving = mix.id;
		try {
			const newId = await api.createPlaylist(mix.title, true);
			await api.addToLocalPlaylist(newId, mix.items);
			await refreshLocalPlaylists();
			toast.success(t('smart.mix.saved', { name: mix.title }));
		} catch (e) {
			toast.error(`${t('smart.mix.save_failed')}: ${String(e)}`);
		} finally {
			saving = null;
		}
	}

	const actionClass =
		'flex h-8 w-8 cursor-pointer items-center justify-center rounded-full border border-foreground/10 bg-foreground/5 text-muted-foreground transition-colors hover:border-primary hover:bg-primary hover:text-primary-foreground disabled:cursor-default disabled:opacity-50';
</script>

{#if mixes.length}
	<section>
		<SectionHeading title={t('smart.mixes.title')} icon={SparklesIcon}>
			<span class="hidden text-xs text-muted-foreground sm:inline">{t('smart.mixes.subtitle')}</span>
		</SectionHeading>
		<div class="rail flex snap-x gap-4 overflow-x-auto pb-2">
			{#each mixes as mix (mix.id)}
				<article class="group/mix w-44 shrink-0 snap-start sm:w-48">
					<button
						type="button"
						class="relative block aspect-square w-full cursor-pointer overflow-hidden rounded-xl text-left shadow-md transition-transform duration-200 group-hover/mix:-translate-y-0.5 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
						style={coverStyle(mix)}
						onclick={() => play(mix)}
						aria-label="{t('smart.mix.play')} {mix.title}"
					>
						{#if mix.thumbnail}
							<img
								src={mix.thumbnail}
								alt=""
								class="absolute inset-0 h-full w-full object-cover opacity-35 mix-blend-luminosity"
								loading="lazy"
							/>
						{/if}
						<span
							class="absolute inset-0 bg-gradient-to-t from-black/55 via-black/10 to-white/5"
							aria-hidden="true"
						></span>
						<span class="absolute left-3 top-3 flex items-center gap-1 text-[10px] font-semibold uppercase tracking-widest text-white/80">
							<HugeiconsIcon icon={MusicNote01Icon} class="h-3 w-3" />
							{mix.title}
						</span>
						<span class="absolute bottom-3 left-3 right-12 truncate font-heading text-lg font-bold leading-tight text-white drop-shadow">
							{mix.artist || mix.title}
						</span>
						<span
							class="absolute bottom-3 right-3 flex h-9 w-9 items-center justify-center rounded-full bg-white text-black opacity-0 shadow-lg transition-opacity group-hover/mix:opacity-100 group-focus-visible/mix:opacity-100"
						>
							<HugeiconsIcon icon={PlayIcon} class="h-4 w-4" />
						</span>
					</button>
					<div class="mt-2 flex items-center justify-between gap-1">
						<div class="min-w-0">
							<h3 class="truncate text-sm font-semibold">{mix.title}</h3>
							<p class="truncate text-xs text-muted-foreground" title={mix.subtitle}>{mix.subtitle}</p>
						</div>
					</div>
					<div class="mt-2 flex items-center gap-1.5">
						<button type="button" class={actionClass} onclick={() => play(mix)} title={t('smart.mix.play')} aria-label="{t('smart.mix.play')} {mix.title}">
							<HugeiconsIcon icon={PlayIcon} class="h-4 w-4" />
						</button>
						<button type="button" class={actionClass} onclick={() => play(mix, true)} title={t('smart.mix.shuffle')} aria-label="{t('smart.mix.shuffle')} {mix.title}">
							<HugeiconsIcon icon={ShuffleIcon} class="h-4 w-4" />
						</button>
						<button type="button" class={actionClass} onclick={() => queue(mix)} title={t('smart.mix.queue')} aria-label="{t('smart.mix.queue')} {mix.title}">
							<HugeiconsIcon icon={Queue01Icon} class="h-4 w-4" />
						</button>
						<button
							type="button"
							class={actionClass}
							disabled={saving === mix.id}
							onclick={() => void save(mix)}
							title={t('smart.mix.save')}
							aria-label={t('smart.mix.save_label', { title: mix.title })}
						>
							<HugeiconsIcon icon={BookmarkAdd02Icon} class="h-4 w-4" />
						</button>
					</div>
				</article>
			{/each}
		</div>
	</section>
{/if}
