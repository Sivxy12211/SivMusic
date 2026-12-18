<script lang="ts">
	// Desktop lyrics overlay (S8), in Playback ? Lyrics above the sources. Every control writes
	// straight to the backend overlay_* settings; the overlay window listens for changes and
	// restyles itself live. Sliders keep a local draft while dragging and commit once on release.
	import type { Snippet } from 'svelte';
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import { ArrowTurnBackwardIcon } from '@hugeicons/core-free-icons';
	import { Button } from '$lib/components/ui/button';
	import { Switch } from '$lib/components/ui/switch';
	import { Slider } from '$lib/components/ui/slider';
	import { toast } from '$lib/player.svelte';
	import { t, type TranslationKey } from '$lib/i18n.svelte';
	import {
		OVERLAY_ACCENTS,
		OVERLAY_BACKGROUNDS,
		OVERLAY_FONTS,
		OVERLAY_LINE_COUNTS,
		overlay,
		resetOverlayPosition,
		setOverlaySetting,
		type OverlaySettings
	} from '$lib/overlay.svelte';

	let sizeDraft = $state<number | null>(null);
	let opacityDraft = $state<number | null>(null);
	let pauseDraft = $state<number | null>(null);

	async function commit<K extends keyof OverlaySettings>(key: K, value: OverlaySettings[K]) {
		try {
			await setOverlaySetting(key, value);
		} catch (e) {
			toast.error(String(e));
		}
	}

	function toggleEnabled(on: boolean) {
		void commit('enabled', on);
	}

	const pick = {
		fontFamily: (v: string) => void commit('fontFamily', v as OverlaySettings['fontFamily']),
		background: (v: string) => void commit('background', v as OverlaySettings['background']),
		accent: (v: string) => void commit('accent', v as OverlaySettings['accent']),
		lines: (v: string) => void commit('lines', Number(v) as OverlaySettings['lines'])
	};

	async function resetPosition() {
		try {
			await resetOverlayPosition();
		} catch (e) {
			toast.error(String(e));
		}
	}

	const fontOptions = $derived(
		OVERLAY_FONTS.map((f) => ({
			value: f,
			label: t(`settings.playback.overlay_font_${f}` as TranslationKey)
		}))
	);
	const backgroundOptions = $derived(
		OVERLAY_BACKGROUNDS.map((b) => ({
			value: b,
			label: t(`settings.playback.overlay_background_${b}` as TranslationKey)
		}))
	);
	const accentOptions = $derived(
		OVERLAY_ACCENTS.map((a) => ({
			value: a,
			label: t(`settings.playback.overlay_accent_${a}` as TranslationKey)
		}))
	);
	const lineOptions = $derived(
		OVERLAY_LINE_COUNTS.map((n) => ({
			value: n,
			label: t(`settings.playback.overlay_lines_${n === 1 ? 'one' : n === 2 ? 'two' : 'three'}` as TranslationKey)
		}))
	);
</script>

{#snippet row(o: { title: string; desc: string; control?: Snippet; below?: Snippet })}
	<div data-setting-row class="px-4 py-3.5">
		<div class="flex items-center justify-between gap-6">
			<div class="min-w-0">
				<span class="text-sm font-medium">{o.title}</span>
				<p class="mt-1 max-w-prose text-xs leading-relaxed text-muted-foreground">{o.desc}</p>
			</div>
			{#if o.control}
				<div class="flex shrink-0 items-center gap-1">{@render o.control()}</div>
			{/if}
		</div>
		{#if o.below}
			<div class="mt-3">{@render o.below()}</div>
		{/if}
	</div>
{/snippet}

{#snippet seg(
	options: readonly { value: string | number; label: string }[],
	current: string | number,
	onpick: (v: string) => void
)}
	<div class="inline-flex max-w-full flex-wrap rounded-lg bg-muted p-0.5">
		{#each options as opt (opt.value)}
			<button
				type="button"
				onclick={() => onpick(String(opt.value))}
				aria-pressed={String(current) === String(opt.value)}
				class="cursor-pointer rounded-md px-3 py-1.5 text-xs font-medium transition-colors {String(current) ===
				String(opt.value)
					? 'bg-background text-foreground shadow-sm'
					: 'text-muted-foreground hover:text-foreground'}"
			>
				{opt.label}
			</button>
		{/each}
	</div>
{/snippet}

{#snippet enabledSwitch()}<Switch
		aria-label={t('settings.playback.overlay_enabled')}
		checked={overlay.visible}
		onCheckedChange={toggleEnabled}
	/>{/snippet}

{#snippet fontPicker()}{@render seg(
		fontOptions,
		overlay.settings.fontFamily,
		pick.fontFamily
	)}{/snippet}
{#snippet backgroundPicker()}{@render seg(
		backgroundOptions,
		overlay.settings.background,
		pick.background
	)}{/snippet}
{#snippet accentPicker()}{@render seg(
		accentOptions,
		overlay.settings.accent,
		pick.accent
	)}{/snippet}
{#snippet linePicker()}{@render seg(lineOptions, overlay.settings.lines, pick.lines)}{/snippet}

{#snippet sizeValue()}
	<span class="w-14 text-right font-mono text-xs text-muted-foreground tabular-nums">
		{sizeDraft ?? overlay.settings.fontSize} px
	</span>
{/snippet}
{#snippet sizeSlider()}
	<Slider
		type="single"
		aria-label={t('settings.playback.overlay_font_size')}
		min={20}
		max={72}
		step={1}
		value={sizeDraft ?? overlay.settings.fontSize}
		onValueChange={(v) => (sizeDraft = v)}
		onValueCommit={(v) => {
			sizeDraft = null;
			void commit('fontSize', v);
		}}
	/>
{/snippet}

{#snippet opacityValue()}
	<span class="w-14 text-right font-mono text-xs text-muted-foreground tabular-nums">
		{opacityDraft ?? overlay.settings.opacity}%
	</span>
{/snippet}
{#snippet opacitySlider()}
	<Slider
		type="single"
		aria-label={t('settings.playback.overlay_opacity')}
		min={20}
		max={100}
		step={5}
		value={opacityDraft ?? overlay.settings.opacity}
		onValueChange={(v) => (opacityDraft = v)}
		onValueCommit={(v) => {
			opacityDraft = null;
			void commit('opacity', v);
		}}
	/>
{/snippet}

{#snippet pauseValue()}
	<span class="w-14 text-right font-mono text-xs text-muted-foreground tabular-nums">
		{t('settings.playback.overlay_pause_seconds', {
			secs: pauseDraft ?? overlay.settings.pauseDelay
		})}
	</span>
{/snippet}
{#snippet pauseSlider()}
	<Slider
		type="single"
		aria-label={t('settings.playback.overlay_pause_delay')}
		min={0}
		max={10}
		step={1}
		value={pauseDraft ?? overlay.settings.pauseDelay}
		onValueChange={(v) => (pauseDraft = v)}
		onValueCommit={(v) => {
			pauseDraft = null;
			void commit('pauseDelay', v);
		}}
	/>
{/snippet}

{#snippet translationSwitch()}<Switch
		aria-label={t('settings.playback.overlay_translation')}
		checked={overlay.settings.translation}
		onCheckedChange={(on) => void commit('translation', on)}
	/>{/snippet}
{#snippet romanizationSwitch()}<Switch
		aria-label={t('settings.playback.overlay_romanization')}
		checked={overlay.settings.romanization}
		onCheckedChange={(on) => void commit('romanization', on)}
	/>{/snippet}
{#snippet hideNoLyricsSwitch()}<Switch
		aria-label={t('settings.playback.overlay_hide_no_lyrics')}
		checked={overlay.settings.hideNoLyrics}
		onCheckedChange={(on) => void commit('hideNoLyrics', on)}
	/>{/snippet}
{#snippet autoHideSwitch()}<Switch
		aria-label={t('settings.playback.overlay_auto_hide_stopped')}
		checked={overlay.settings.autoHideStopped}
		onCheckedChange={(on) => void commit('autoHideStopped', on)}
	/>{/snippet}

{#snippet resetPositionButton()}
	<Button variant="outline" size="sm" onclick={resetPosition}>
		<HugeiconsIcon icon={ArrowTurnBackwardIcon} size={14} strokeWidth={2} />
		{t('settings.playback.overlay_reset_position_action')}
	</Button>
{/snippet}

<div class="divide-y divide-border/60 overflow-hidden rounded-xl border bg-card">
	{@render row({
		title: t('settings.playback.overlay_enabled'),
		desc: t('settings.playback.overlay_enabled_hint'),
		control: enabledSwitch
	})}
	{@render row({
		title: t('settings.playback.overlay_font_family'),
		desc: t('settings.playback.overlay_font_family_hint'),
		below: fontPicker
	})}
	{@render row({
		title: t('settings.playback.overlay_font_size'),
		desc: t('settings.playback.overlay_font_size_hint'),
		control: sizeValue,
		below: sizeSlider
	})}
	{@render row({
		title: t('settings.playback.overlay_opacity'),
		desc: t('settings.playback.overlay_opacity_hint'),
		control: opacityValue,
		below: opacitySlider
	})}
	{@render row({
		title: t('settings.playback.overlay_background'),
		desc: t('settings.playback.overlay_background_hint'),
		below: backgroundPicker
	})}
	{@render row({
		title: t('settings.playback.overlay_accent'),
		desc: t('settings.playback.overlay_accent_hint'),
		below: accentPicker
	})}
	{@render row({
		title: t('settings.playback.overlay_lines'),
		desc: t('settings.playback.overlay_lines_hint'),
		below: linePicker
	})}
	{@render row({
		title: t('settings.playback.overlay_translation'),
		desc: t('settings.playback.overlay_translation_hint'),
		control: translationSwitch
	})}
	{@render row({
		title: t('settings.playback.overlay_romanization'),
		desc: t('settings.playback.overlay_romanization_hint'),
		control: romanizationSwitch
	})}
	{@render row({
		title: t('settings.playback.overlay_pause_delay'),
		desc: t('settings.playback.overlay_pause_delay_hint'),
		control: pauseValue,
		below: pauseSlider
	})}
	{@render row({
		title: t('settings.playback.overlay_hide_no_lyrics'),
		desc: t('settings.playback.overlay_hide_no_lyrics_hint'),
		control: hideNoLyricsSwitch
	})}
	{@render row({
		title: t('settings.playback.overlay_auto_hide_stopped'),
		desc: t('settings.playback.overlay_auto_hide_stopped_hint'),
		control: autoHideSwitch
	})}
	{@render row({
		title: t('settings.playback.overlay_reset_position'),
		desc: t('settings.playback.overlay_reset_position_hint'),
		control: resetPositionButton
	})}
</div>
<p class="mt-2 px-1 text-xs leading-relaxed text-muted-foreground">
	{t('settings.playback.overlay_fullscreen_note')}
</p>
