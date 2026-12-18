<script lang="ts">
	import { t } from '$lib/i18n.svelte';
	import { cn } from '$lib/utils';
	import { MARK_S } from './LogoMark.svelte';

	// The logo's S as an outline that traces itself in, holds, fades and starts again, round a ring
	// that turns, growing and shrinking. One colour, `currentColor` (the accent unless the caller
	// says otherwise).
	//
	// Paint only, no layer-making transform on the animated pieces: the arc turns by its dash
	// offset, so it never makes a layer, and a scroller painted after it keeps its scrollbar on
	// WebKitGTK (docs/UI-PERFORMANCE.md, #343).
	let { class: className = '' }: { class?: string } = $props();
</script>

<svg
	viewBox="0 0 200 200"
	role="status"
	aria-label={t('common.loading')}
	class={cn('size-12 shrink-0 text-primary', className)}
>
	<circle class="rind" cx="100" cy="100" r="80" />
	<!-- The S sits in the ring at two thirds of its size, centred on its own middle. -->
	<g transform="translate(100 100) scale(.62) translate(-100 -101)">
		<path class="mark" d={MARK_S} pathLength="1" />
	</g>
</svg>

<style>
	/* r = 80, so the circumference is 502.65. Dash and gap always sum to it: with any other period
	   the pattern at the end of a turn differs from the start, and the arc blinks once a turn. */
	.rind {
		fill: none;
		stroke: currentColor;
		stroke-width: 18;
		stroke-linecap: round;
		stroke-dasharray: 60 442.65;
		animation:
			rind-turn 1.1s linear infinite,
			rind-swell 1.8s ease-in-out infinite;
	}
	@keyframes rind-turn {
		to {
			stroke-dashoffset: -502.65;
		}
	}
	@keyframes rind-swell {
		50% {
			stroke-dasharray: 300 202.65;
		}
	}

	/* The S outline traces over the first 40%, holds, and fades from 75%. */
	.mark {
		fill: none;
		stroke: currentColor;
		stroke-width: 14;
		stroke-linecap: round;
		stroke-linejoin: round;
		stroke-dasharray: 1 1;
		animation: mark-trace 1.8s ease-in-out infinite;
	}
	@keyframes mark-trace {
		0% {
			stroke-dashoffset: 1;
			opacity: 1;
		}
		40%,
		75% {
			stroke-dashoffset: 0;
			opacity: 1;
		}
		100% {
			stroke-dashoffset: 0;
			opacity: 0;
		}
	}

	@media (prefers-reduced-motion: reduce) {
		.rind {
			animation: none;
			stroke-dasharray: 300 202.65;
		}
		.mark {
			animation: none;
			stroke-dashoffset: 0;
		}
	}
</style>
