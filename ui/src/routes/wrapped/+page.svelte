<script lang="ts">
	// The Wrapped hub: every year from the first play SivMusic kept to this one, newest first, each
	// card a year of listening and a way into its story. The counting is Rust's (`wrapped_years` in
	// `stats.rs`); this page only lists, draws the year's strip and hands the year to the shell.
	import { onMount } from 'svelte';
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import {
		Alert02Icon,
		ArrowRight01Icon,
		Calendar03Icon,
		Chart02Icon,
		FireIcon,
		Loading03Icon,
		MusicNote01Icon
	} from '@hugeicons/core-free-icons';
	import * as api from '$lib/api';
	import type { WrappedYear } from '$lib/api';
	import { currentLocale, t } from '$lib/i18n.svelte';
	import { tagOf } from '$lib/stats';
	import { stripColumns } from '$lib/wrapped';
	import { ui } from '$lib/player.svelte';

	const tag = $derived(tagOf(currentLocale.id));
	const num = $derived(new Intl.NumberFormat(tag));

	let years = $state.raw<WrappedYear[] | null>(null);
	let error = $state<string | null>(null);

	const load = () =>
		api.wrappedYears().then(
			(ys) => ((years = ys), (error = null)),
			(e) => (error = String(e))
		);
	onMount(load);

	// A year's strip, Sunday-first columns of seven. `null` is the padding around Jan 1 and after
	// the last day a year in progress has had.
	const columns = (y: WrappedYear) => stripColumns(y.days, y.year);
	const minutes = (y: WrappedYear) => Math.round(y.secs / 60);

	const open = (y: WrappedYear) => {
		if (!y.plays) return;
		ui.wrappedYear = y.year;
		ui.recapOpen = true;
	};
</script>

<div class="p-6">
	<header class="mb-6 flex items-start gap-4">
		<div class="flex h-14 w-14 shrink-0 items-center justify-center rounded-2xl bg-primary/12 text-primary">
			<HugeiconsIcon icon={Chart02Icon} class="h-7 w-7" strokeWidth={1.8} />
		</div>
		<div class="min-w-0">
			<h1 class="font-heading text-2xl font-bold tracking-tight">{t('wrapped.hub_title')}</h1>
			<p class="mt-0.5 max-w-prose text-sm text-muted-foreground">{t('wrapped.hub_lead')}</p>
		</div>
	</header>

	{#if error}
		<div class="flex items-center gap-2 rounded-xl border border-destructive/30 bg-destructive/5 p-4 text-sm">
			<HugeiconsIcon icon={Alert02Icon} class="h-4 w-4 text-destructive" />
			<span class="min-w-0 flex-1">{error}</span>
			<button type="button" class="cursor-pointer font-semibold text-primary" onclick={load}>
				{t('common.retry')}
			</button>
		</div>
	{:else if !years}
		<div class="flex items-center gap-2 text-sm text-muted-foreground">
			<HugeiconsIcon icon={Loading03Icon} class="h-4 w-4 animate-spin motion-reduce:animate-none" />
			{t('hub.loading')}
		</div>
	{:else if !years.length}
		<section class="relative overflow-hidden rounded-2xl border bg-card">
			<div class="pointer-events-none absolute inset-0 bg-[radial-gradient(120%_140%_at_0%_0%,color-mix(in_oklab,var(--primary)_14%,transparent),transparent_55%)]"></div>
			<div class="relative flex flex-col items-center gap-3 px-6 py-16 text-center">
				<div class="grid size-14 place-items-center rounded-2xl bg-primary/12 text-primary">
					<HugeiconsIcon icon={Calendar03Icon} class="h-7 w-7" strokeWidth={1.8} />
				</div>
				<h2 class="font-heading text-xl font-bold tracking-tight">{t('wrapped.hub_empty_title')}</h2>
				<p class="max-w-md text-sm text-muted-foreground">{t('wrapped.hub_empty')}</p>
			</div>
		</section>
	{:else}
		<ul class="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
			{#each years as y (y.year)}
				{@const cols = columns(y)}
				{@const empty = y.plays === 0}
				<li class="min-w-0">
					<button
						type="button"
						disabled={empty}
						onclick={() => open(y)}
						class="group flex h-full w-full flex-col rounded-2xl border bg-card p-5 text-left transition-[transform,border-color,background-color] enabled:cursor-pointer enabled:hover:-translate-y-0.5 enabled:hover:border-primary/45 enabled:hover:bg-primary/[0.04] disabled:opacity-60"
					>
						<div class="flex items-start justify-between gap-3">
							<div class="min-w-0">
								<div class="font-heading text-lg font-bold tracking-tight">
									{y.current ? t('wrapped.heading_so_far', { year: y.year }) : t('wrapped.heading', { year: y.year })}
								</div>
								<div class="mt-0.5 text-xs font-medium text-muted-foreground">
									{y.current ? t('wrapped.hub_current') : t('wrapped.hub_open', { year: y.year })}
								</div>
							</div>
							{#if !empty}
								<span class="grid size-8 shrink-0 place-items-center rounded-full bg-primary/10 text-primary transition-colors group-hover:bg-primary group-hover:text-primary-foreground">
									<HugeiconsIcon icon={ArrowRight01Icon} class="h-4 w-4" />
								</span>
							{/if}
						</div>

						{#if empty}
							<p class="mt-6 text-sm text-muted-foreground">{t('wrapped.hub_disabled', { year: y.year })}</p>
						{:else}
							<dl class="mt-4 flex flex-wrap gap-x-5 gap-y-1.5 text-sm">
								<div class="flex items-center gap-1.5">
									<HugeiconsIcon icon={MusicNote01Icon} class="h-4 w-4 text-muted-foreground" strokeWidth={1.8} />
									<dd class="font-semibold">{num.format(minutes(y))}</dd>
									<dt class="text-muted-foreground">{t('wrapped.hub_minutes')}</dt>
								</div>
								<div class="flex items-center gap-1.5">
									<HugeiconsIcon icon={Chart02Icon} class="h-4 w-4 text-muted-foreground" strokeWidth={1.8} />
									<dd class="font-semibold">{num.format(y.plays)}</dd>
									<dt class="text-muted-foreground">{t('wrapped.caption_plays')}</dt>
								</div>
								<div class="flex items-center gap-1.5">
									<HugeiconsIcon icon={Calendar03Icon} class="h-4 w-4 text-muted-foreground" strokeWidth={1.8} />
									<dd class="font-semibold">{num.format(y.activeDays)}</dd>
									<dt class="text-muted-foreground">{t('wrapped.hub_days')}</dt>
								</div>
								{#if y.bestStreak > 0}
									<div class="flex items-center gap-1.5">
										<HugeiconsIcon icon={FireIcon} class="h-4 w-4 text-muted-foreground" strokeWidth={1.8} />
										<dd class="font-semibold">{num.format(y.bestStreak)}</dd>
										<dt class="text-muted-foreground">{t('wrapped.hub_streak')}</dt>
									</div>
								{/if}
							</dl>

							<!-- The year's own strip: a column per week, Sunday first, the days with a play
							     in the primary. Decorative here; the numbers above carry the meaning. -->
							{#if cols.length}
								<div class="mt-5 flex h-16 items-stretch gap-[3px] overflow-hidden" aria-hidden="true">
									{#each cols as col, i (i)}
										<div class="flex min-w-0 flex-1 flex-col gap-[3px]">
											{#each col as d, j (j)}
												<span
													class="min-h-[3px] flex-1 rounded-[2px] {d ? 'bg-primary' : d === 0 ? 'bg-muted' : ''}"
												></span>
											{/each}
										</div>
									{/each}
								</div>
							{/if}
						{/if}
					</button>
				</li>
			{/each}
		</ul>
	{/if}
</div>
