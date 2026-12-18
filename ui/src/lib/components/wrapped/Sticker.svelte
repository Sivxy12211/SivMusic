<script lang="ts">
	import { BURST } from './kit';

	let { text, cls = '', d = 5 }: { text: string; cls?: string; d?: number } = $props();
</script>

<div
	class="slap absolute z-10 grid place-items-center {cls}"
	style="clip-path:{BURST};background:var(--pop);color:var(--pop-ink);--d:{d}"
>
	<span class="px-[18%] text-center font-black leading-[1.05]">{text}</span>
</div>
