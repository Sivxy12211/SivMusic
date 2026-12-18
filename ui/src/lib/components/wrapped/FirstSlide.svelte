<script lang="ts">
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import { Clock01Icon } from '@hugeicons/core-free-icons';
	import type { ListeningStats } from '$lib/api';
	import { currentLocale, t } from '$lib/i18n.svelte';
	import { tagOf } from '$lib/stats';
	import Cover from './Cover.svelte';
	import Kicker from './Kicker.svelte';
	import { COL, H2, fit, formatters, type Art } from './kit';

	let { stats, art }: { stats: ListeningStats; art: Art } = $props();

	const tag = $derived(tagOf(currentLocale.id));
	const k = $derived(formatters(tag));
</script>

{#if stats.firstSong}
	{@const f = stats.firstSong}
	{@const at = new Date(f.at * 1000)}
	<div
		class="pointer-events-none absolute -bottom-[0.18em] -left-[0.04em] whitespace-nowrap text-[min(42vh,30vw)] font-black leading-none opacity-[0.12]"
		aria-hidden="true"
	>
		01
	</div>
	<div
		class="relative m-auto grid w-full max-w-7xl items-center gap-14 px-24 py-20 md:grid-cols-[auto_minmax(0,1fr)]"
	>
		<div class="pop relative mx-auto" style="--d:3">
			<Cover src={f.song.thumbnail} {art} cls="size-[min(46vh,30rem)] rotate-[-3deg]" />
			<!-- A timestamp label slapped on the sleeve. -->
			<div
				class="slap absolute -right-[8%] -top-[6%] z-10 flex rotate-[6deg] items-center gap-1.5 rounded-lg px-3 py-2 text-lg font-black tabular-nums shadow-lg"
				style="background:var(--pop);color:var(--pop-ink);--d:6"
			>
				<HugeiconsIcon icon={Clock01Icon} class="size-5" />{k.fmt({
					hour: 'numeric',
					minute: '2-digit'
				}).format(at)}
			</div>
		</div>
		<div class={COL}>
			<Kicker text={t('recap.first_kicker')} d={1} />
			<p class="rise mt-5 text-[clamp(1.5rem,2.8vw,2.5rem)] font-extrabold leading-tight" style="--d:2">
				{k.fmt({ weekday: 'long', month: 'long', day: 'numeric' }).format(at)}
			</p>
			<p class="rise mt-6 text-xl font-semibold opacity-80" style="--d:4">{t('recap.first_lead')}</p>
			<h2 class="rise mt-2 line-clamp-3 {H2}" style="--d:5;{fit(f.song.title)}">{f.song.title}</h2>
			<p class="rise mt-3 truncate text-xl font-semibold opacity-80" style="--d:6">{f.song.artists}</p>
		</div>
	</div>
{/if}
