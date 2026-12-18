<script lang="ts">
	// Subtle "pinned for offline" mark for track rows (S3). A small muted disc-arrow glyph in the
	// meta cluster; sits in a fixed slot so the duration column never shifts when a row downloads.
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import { Download01Icon } from '@hugeicons/core-free-icons';
	import { t } from '$lib/i18n.svelte';

	let { show = false, compact = false }: { show?: boolean; compact?: boolean } = $props();
</script>

{#if show}
	<span
		class="flex shrink-0 items-center justify-center text-primary/70"
		class:size-4={compact}
		class:size-5={!compact}
		title={t('nav.downloads')}
		aria-label={t('nav.downloads')}
		role="img"
	>
		<HugeiconsIcon icon={Download01Icon} strokeWidth={2} class="h-3.5 w-3.5" />
	</span>
{/if}
