<script lang="ts">
	// A cover with the deck's fallback chain: 800px, then 400px, then the mark.
	import LogoMark from '../LogoMark.svelte';
	import { isMissingThumb, thumb } from '$lib/thumb';
	import type { Art } from './kit';

	let {
		src,
		art,
		cls = '',
		round = false
	}: { src: string | null | undefined; art: Art; cls?: string; round?: boolean } = $props();
</script>

<div
	class="relative overflow-hidden bg-black/20 shadow-[0_24px_60px_-12px_rgb(0_0_0/0.5)] {round
		? 'rounded-full'
		: 'rounded-2xl'} {cls}"
>
	{#if src && !art.failed[src]}
		<!-- The small copy underneath shows while the big one loads. -->
		<img
			src={thumb(src, art.small[src] ? 400 : 800)}
			alt=""
			class="h-full w-full bg-cover bg-center object-cover {round ? 'object-[center_22%]' : ''}"
			style="background-image:url('{thumb(src, 200)}')"
			draggable="false"
			onerror={() => art.coverFailed(src)}
			onload={(e) => isMissingThumb(e) && art.coverFailed(src)}
		/>
	{:else}
		<LogoMark class="absolute left-[28%] top-[28%] size-[44%] opacity-40" />
	{/if}
</div>
