<script module lang="ts">
	// Geometry for canvas consumers (`recapcard.ts`): the standalone mark is now the gradient S
	// PNG, but the recap card still strokes this outline as one round-capped path.
	export const MARK_S = 'M129.5 61.4 A31 31 0 1 0 100 102 M100 100 A31 31 0 1 1 69.9 138.5';
	export const MARK_STROKE = 25;
</script>

<script lang="ts">
	import logo from '$lib/assets/logo.png';
	import { cn } from '$lib/utils';

	// The standalone gradient S (`assets/logo-256.png`). `dim` is the watermark used behind
	// missing artwork in cover placeholders.
	let { class: className = '', dim = false }: { class?: string; dim?: boolean } = $props();
</script>

<img
	src={logo}
	alt=""
	aria-hidden="true"
	draggable="false"
	class={cn('select-none object-contain', dim && 'opacity-20', className)}
/>
