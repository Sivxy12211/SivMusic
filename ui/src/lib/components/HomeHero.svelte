<script lang="ts">
	import { goto } from '$app/navigation';
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import { HistoryIcon, Search01Icon } from '@hugeicons/core-free-icons';
	import SearchSuggest from '$lib/components/SearchSuggest.svelte';
	import { auth, personal, playback } from '$lib/player.svelte';
	import { thumb } from '$lib/thumb';
	import { currentLocale, t, type TranslationKey } from '$lib/i18n.svelte';

	// Fixed at mount — a greeting that flips mid-session is uncanny.
	const hour = new Date().getHours();
	const daypartKey: TranslationKey =
		hour < 5
			? 'home.good_night'
			: hour < 12
				? 'home.good_morning'
				: hour < 18
					? 'home.good_afternoon'
					: 'home.good_evening';
	const daypart = $derived(t(daypartKey));
	const dateLine = $derived(
		new Intl.DateTimeFormat(currentLocale.id, {
			weekday: 'long',
			month: 'long',
			day: 'numeric'
		}).format(new Date())
	);

	let searchQuery = $state('');

	function goSearch() {
		if (!searchQuery.trim()) return;
		goto(`/search?${new URLSearchParams({ q: searchQuery }).toString()}`);
	}

	// Google's CDN doesn't serve every rewritten size, so a 404'd backdrop must degrade to nothing
	// rendered, never a broken-image glyph. Re-arm whenever the track changes, mirroring MediaCard.
	let artFailed = $state(false);
	$effect(() => {
		playback.now?.thumbnail; // re-arm when the track changes
		artFailed = false;
	});
</script>

<!-- A contained card rather than a full-bleed wash: the artwork stays inside the rounded frame
     and fades toward the text, so the page below reads as its own surface.
     `isolate` keeps the wash at -z-10 inside the card; `art-wash` on the wash container (not the
     image alone) lets the wash and the gradients fade as one layer (perf/navprobe.py --hold --wheel:
     8 of 20 captures when the image was promoted alone). -->
<header class="px-5 pt-5 sm:px-6 sm:pt-6">
	<div
		class="relative isolate overflow-hidden rounded-2xl border border-border/60 bg-card/70 px-5 py-6 sm:px-7 sm:py-7"
	>
		<div
			class="art-wash pointer-events-none absolute inset-0 -z-10 overflow-hidden"
			aria-hidden="true"
		>
			{#if personal.home.backdrop && playback.now?.thumbnail && !artFailed}
				<!-- 96px, not display size: blur-2xl is a 40px blur, so every detail above a handful of
				     pixels is thrown away anyway. -->
				<img
					src={thumb(playback.now.thumbnail, 96)}
					alt=""
					class="absolute inset-0 h-full w-full scale-110 object-cover opacity-70 blur-2xl"
					onerror={() => (artFailed = true)}
				/>
			{:else}
				<!-- Nothing playing, or the artwork switched off in Edit home: an accent wash keeps it a
				     header rather than a bare greeting. Inline style so it can't be lost to a stale dev
				     stylesheet, and it rides --primary so every preset theme gets its own. -->
				<div
					class="absolute inset-0 opacity-[0.22]"
					style="background:radial-gradient(90% 75% at 10% 0%, var(--primary) 0%, transparent 70%)"
				></div>
			{/if}
			<!-- Fade the wash into the card so the copy always reads over whatever cover is playing. -->
			<div class="absolute inset-0 bg-gradient-to-r from-background/85 via-background/60 to-background/20"></div>
			<div class="absolute inset-0 bg-gradient-to-t from-background/75 via-background/15 to-transparent"></div>
		</div>

		<p class="text-[11px] font-semibold uppercase tracking-wider text-muted-foreground">
			{dateLine}
		</p>
		<div class="mt-1.5 flex flex-wrap items-end justify-between gap-x-6 gap-y-4">
			<div class="flex min-w-0 items-center gap-3.5">
				{#if auth.account?.signedIn && auth.account.thumbnail}
					<!-- max-width:none defeats Tailwind Preflight's `img{max-width:100%}`, which in a tight box
					     clamps width to the content-box while height stays fixed → a vertical oval. Inline so it's
					     immune to Preflight and to stale dev CSS. -->
					<img
						src={thumb(auth.account.thumbnail, 128)}
						alt=""
						style="width:2.75rem;height:2.75rem;max-width:none"
						class="shrink-0 rounded-full object-cover shadow-md ring-2 ring-background/60"
					/>
				{/if}
				<h1 data-brand class="truncate font-heading text-2xl font-bold tracking-tight sm:text-3xl">
					{daypart}{auth.account?.name ? `, ${auth.account.name.split(' ')[0]}` : ''}
				</h1>
			</div>
			<div class="flex min-w-0 flex-1 items-center justify-end gap-2 sm:flex-none">
				<!-- Listen Together moved out of here and lives on the titlebar alone: history is the thing
				     you reach for from the home page. -->
				<button
					onclick={() => goto('/history')}
					title={t('nav.history')}
					aria-label={t('nav.history')}
					class="flex h-9 w-9 shrink-0 cursor-pointer items-center justify-center rounded-xl border border-border bg-background/40 text-muted-foreground transition-colors hover:bg-muted hover:text-foreground"
				>
					<HugeiconsIcon icon={HistoryIcon} class="h-5 w-5" />
				</button>
				<form
					class="relative w-full min-w-0 max-w-xs sm:w-64"
					onsubmit={(e) => {
						e.preventDefault();
						goSearch();
					}}
				>
					<HugeiconsIcon
						icon={Search01Icon}
						class="pointer-events-none absolute left-3 top-1/2 z-10 h-4 w-4 -translate-y-1/2 text-muted-foreground"
					/>
					<!-- The panel is wider than this field and hangs off its right edge: the rows carry
					     artwork and two lines of text, which 20rem can't hold. -->
					<SearchSuggest
						bind:value={searchQuery}
						placeholder={t('common.search')}
						inputClass="pl-9"
						panelClass="right-0 w-[min(26rem,calc(100vw-4rem))]"
					/>
				</form>
			</div>
		</div>
	</div>
</header>
