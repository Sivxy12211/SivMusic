<script lang="ts">
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import {
		Download04Icon,
		PlayIcon,
		PlayListAddIcon,
		RepeatIcon,
		Share08Icon,
		Tick02Icon
	} from '@hugeicons/core-free-icons';
	import type { ListeningStats } from '$lib/api';
	import { t } from '$lib/i18n.svelte';
	import RecapConfetti from '../RecapConfetti.svelte';
	import LogoMark from '../LogoMark.svelte';
	import Kicker from './Kicker.svelte';
	import { BTN, COL, CONFETTI, H2, fit } from './kit';

	let {
		stats,
		year,
		soFar,
		card,
		cardFailed,
		hasHundred,
		onShare,
		onSave,
		onPlaylist,
		onPlay,
		onMakeHundred,
		onAgain
	}: {
		stats: ListeningStats;
		year: number;
		soFar: boolean;
		card: { url: string } | null;
		cardFailed: boolean;
		hasHundred: boolean;
		onShare: () => void;
		onSave: () => void;
		onPlaylist: () => void;
		onPlay: () => void;
		onMakeHundred: () => void;
		onAgain: () => void;
	} = $props();

	const kicker = $derived(
		soFar
			? `${t('recap.outro_kicker', { year })} — ${t('wrapped.so_far_lower')}`
			: t('recap.outro_kicker', { year })
	);
	const canHundred = $derived(stats.topSongs.length >= 100);
</script>

<RecapConfetti colors={CONFETTI} />
<div
	class="relative m-auto grid w-full max-w-7xl items-center gap-14 px-24 py-20 md:grid-cols-[auto_minmax(0,1fr)]"
>
	<!-- A width of its own: sized from a height, it took the card image's 1080 px as its column's width. -->
	<div
		class="pop mx-auto aspect-[9/16] w-[min(37vh,22.5rem)] rotate-[-2deg] overflow-hidden rounded-2xl shadow-[0_30px_70px_-15px_rgb(0_0_0/0.7)]"
		style="--d:1"
	>
		{#if card}
			<img src={card.url} alt={t('recap.card_alt')} class="h-full w-full" draggable="false" />
		{:else}
			<div
				class="grid h-full w-full place-items-center {cardFailed ? '' : 'animate-pulse'}"
				style="background:var(--pop);color:var(--pop-ink)"
			>
				<LogoMark class="size-16 opacity-40" />
			</div>
		{/if}
	</div>
	<div class={COL}>
		<Kicker text={kicker} d={2} />
		<h2 class="rise mt-5 {H2}" style="--d:3;{fit(t('recap.outro_title'))}">{t('recap.outro_title')}</h2>
		<p class="rise mt-4 max-w-md text-lg font-medium opacity-80" style="--d:4">{t('recap.outro_body')}</p>
		<div class="rise mt-8 flex flex-wrap gap-3" style="--d:5">
			<button
				type="button"
				class={BTN}
				style="background:var(--pop);color:var(--pop-ink)"
				onclick={onShare}
			>
				<HugeiconsIcon icon={Share08Icon} class="size-5" />{t('wrapped.share')}
			</button>
			<button
				type="button"
				class="{BTN} border-2 border-current"
				disabled={!card}
				onclick={onSave}
			>
				<HugeiconsIcon icon={Download04Icon} class="size-5" />{t('recap.save_image')}
			</button>
		</div>
		<div class="rise mt-3 flex flex-wrap gap-3" style="--d:6">
			<button
				type="button"
				class="{BTN} border-2 border-current"
				onclick={onPlaylist}
			>
				<HugeiconsIcon icon={PlayListAddIcon} class="size-5" />{t('recap.save_playlist')}
			</button>
			{#if canHundred}
				<button
					type="button"
					class="{BTN} border-2 border-current"
					disabled={hasHundred}
					onclick={onMakeHundred}
				>
					<HugeiconsIcon icon={hasHundred ? Tick02Icon : PlayListAddIcon} class="size-5" />
					{hasHundred ? t('wrapped.playlist_100_saved', { year }) : t('wrapped.playlist_100', { year })}
				</button>
			{/if}
			<button
				type="button"
				class="{BTN} border-2 border-current"
				onclick={onPlay}
			>
				<HugeiconsIcon icon={PlayIcon} class="size-5" />{t('recap.play_top')}
			</button>
		</div>
		<button
			type="button"
			class="rise mt-6 inline-flex cursor-pointer items-center gap-1.5 font-bold underline-offset-4 hover:underline"
			style="--d:7"
			onclick={onAgain}
		>
			<HugeiconsIcon icon={RepeatIcon} class="size-4" />{t('recap.again')}
		</button>
	</div>
</div>
