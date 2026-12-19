<!-- One title row for every list-style page: title (+ optional meta) on the left, then the
     page's filter, actions and overflow menu on the right, in that DOM order. Callers own the
     outer padding. The overflow menu is a Popover; its rows call `close()` after acting. -->
<script lang="ts">
	import type { Snippet } from 'svelte';
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import { MoreHorizontalIcon } from '@hugeicons/core-free-icons';
	import * as Popover from '$lib/components/ui/popover';
	import { buttonVariants } from '$lib/components/ui/button';
	import { t } from '$lib/i18n.svelte';

	let {
		title,
		meta,
		filter,
		actions,
		menu
	}: {
		title: string;
		meta?: Snippet;
		filter?: Snippet;
		actions?: Snippet;
		/** Overflow menu rows. `close` dismisses the menu; call it after the row's action. */
		menu?: Snippet<[() => void]>;
	} = $props();

	let open = $state(false);
	const close = () => (open = false);
</script>

<div class="flex flex-wrap items-start justify-between gap-x-4 gap-y-3">
	<div class="min-w-0 flex-1">
		<h1 class="truncate font-heading text-2xl font-bold tracking-tight">{title}</h1>
		{#if meta}
			<div class="mt-1 min-w-0 text-sm text-muted-foreground">{@render meta()}</div>
		{/if}
	</div>
	{#if filter || actions || menu}
		<div class="flex shrink-0 flex-wrap items-center gap-2">
			{#if filter}{@render filter()}{/if}
			{#if actions}{@render actions()}{/if}
			{#if menu}
				<Popover.Root bind:open>
					<Popover.Trigger
						class="{buttonVariants({ variant: 'outline', size: 'icon-sm' })} cursor-pointer"
						aria-label={t('a11y.more_options')}
					>
						<HugeiconsIcon icon={MoreHorizontalIcon} class="size-4" />
					</Popover.Trigger>
					<Popover.Content side="bottom" align="end" sideOffset={6} class="w-auto min-w-48 gap-0.5 p-1">
						{@render menu(close)}
					</Popover.Content>
				</Popover.Root>
			{/if}
		</div>
	{/if}
</div>
