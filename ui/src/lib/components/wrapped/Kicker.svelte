<script lang="ts">
	let { text, d = 0 }: { text: string; d?: number } = $props();
</script>

<p
	class="rise inline-flex rounded-full border-2 border-current px-3.5 py-1 text-xs font-extrabold uppercase tracking-[0.18em]"
	style="--d:{d}"
>
	{text}
</p>
