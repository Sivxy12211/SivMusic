<script lang="ts">
	let { cls = '' }: { cls?: string } = $props();
</script>

<div class="halftone pointer-events-none absolute {cls}" aria-hidden="true"></div>
