<script module lang="ts">
	// SivMusic's mark (`assets/favicon.svg`) in its 200x200 viewport: the geometric "S",
	// two tangent 31-unit bowls drawn as one round-capped stroke.
	export const MARK_S = 'M129.5 61.4 A31 31 0 1 0 100 102 M100 100 A31 31 0 1 1 69.9 138.5';
	export const MARK_STROKE = 25;
</script>

<script lang="ts">
	// The logo in one colour (`currentColor`), for cover placeholders: inline so it takes a theme
	// token, which an <img> of the favicon can't.
	let { class: className = '' }: { class?: string } = $props();
</script>

<svg viewBox="0 0 200 200" fill="none" aria-hidden="true" class={className}>
	<path
		d={MARK_S}
		stroke="currentColor"
		stroke-width={MARK_STROKE}
		stroke-linecap="round"
		stroke-linejoin="round"
	/>
</svg>
