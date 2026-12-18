<script lang="ts">
	import { HugeiconsIcon, type IconSvgElement } from '@hugeicons/svelte';

	let {
		icon,
		label,
		value,
		detail,
		d = 0,
		tilt = 0
	}: {
		icon: IconSvgElement;
		label: string;
		value: string;
		detail?: string;
		d?: number;
		tilt?: number;
	} = $props();
</script>

<div
	class="rise rounded-2xl px-5 py-4 text-left shadow-[0_12px_30px_-10px_rgb(0_0_0/0.45)]"
	style="background:var(--ink);color:var(--bg);rotate:{tilt}deg;--d:{d}"
>
	<div class="flex items-center gap-1.5 text-xs font-bold uppercase tracking-wider opacity-75">
		<HugeiconsIcon {icon} class="size-3.5" />{label}
	</div>
	<div class="mt-1.5 text-2xl font-black tabular-nums">{value}</div>
	{#if detail}<div class="mt-0.5 text-sm font-medium opacity-75">{detail}</div>{/if}
</div>
