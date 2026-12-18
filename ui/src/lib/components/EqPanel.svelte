<script lang="ts">
	// Ten-band equalizer with preamp, low-shelf bass boost and balance. Lives inside the
	// tempo/pitch popover and also feels at home on its own: every change applies on release to the
	// live player (Rust persists it), so nothing waits for Done.
	import { onMount } from 'svelte';
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import { ArrowTurnBackwardIcon, SlidersVerticalIcon } from '@hugeicons/core-free-icons';
	import { Button } from '$lib/components/ui/button';
	import { Switch } from '$lib/components/ui/switch';
	import { Slider } from '$lib/components/ui/slider';
	import * as api from '$lib/api';
	import type { EqSettings } from '$lib/api';
	import {
		EQ_BANDS,
		EQ_BALANCE_LIMIT,
		EQ_BAND_LIMIT,
		EQ_BASS_LIMIT,
		EQ_PRESETS,
		EQ_PREAMP_LIMIT,
		bandLabel,
		flatBands,
		formatEqDb,
		formatPan,
		presetOf,
		roundEq
	} from '$lib/eq';
	import { toast } from '$lib/player.svelte';
	import { t } from '$lib/i18n.svelte';

	const LABEL = 'mb-2 px-1 text-[11px] font-semibold uppercase tracking-[0.08em] text-muted-foreground';

	function clone(eq: EqSettings): EqSettings {
		return { ...eq, bandsDb: [...eq.bandsDb] };
	}

	let eq = $state<EqSettings>(clone(api.DEFAULT_EQ));
	let ready = $state(false);
	let requestId = 0;
	let draggingBand = -1;
	let draggingControl = '';

	const activePreset = $derived(presetOf(eq));
	const isFlat = $derived(
		eq.bandsDb.every((b) => Math.abs(b) < 0.05) &&
			Math.abs(eq.preampDb) < 0.05 &&
			Math.abs(eq.bassBoost) < 0.05 &&
			Math.abs(eq.balance) < 0.05
	);

	onMount(() => {
		let alive = true;
		api
			.getEq()
			.then((saved) => {
				if (!alive) return;
				if (requestId === 0 && draggingBand < 0 && !draggingControl) eq = clone(saved);
				ready = true;
			})
			.catch(() => {
				ready = true;
			});
		const unlisten = api.onEqChanged((next) => {
			// A change committed elsewhere (mini player, another window) lands here; skip it while
			// the user is mid-drag so the thumb under their finger does not jump.
			if (requestId === 0 && draggingBand < 0 && !draggingControl) eq = clone(next);
		});
		return () => {
			alive = false;
			unlisten.then((fn) => fn());
		};
	});

	async function apply(next: EqSettings) {
		eq = next;
		const id = ++requestId;
		try {
			const accepted = await api.setEq(next);
			if (id === requestId) eq = clone(accepted);
		} catch (e) {
			toast.error(t('eq.failed'));
			try {
				const back = await api.getEq();
				if (id === requestId) eq = clone(back);
			} catch {
				/* keep what we have; the next change retries the round trip */
			}
		}
	}

	function setEnabled(on: boolean) {
		apply({ ...eq, enabled: on });
	}

	function previewBand(index: number, v: number) {
		const bandsDb = eq.bandsDb.map((b, i) => (i === index ? roundEq(v) : b));
		eq = { ...eq, bandsDb };
	}

	function commitBand(index: number, v: number) {
		draggingBand = -1;
		const bandsDb = eq.bandsDb.map((b, i) => (i === index ? roundEq(v) : b));
		apply({ ...eq, bandsDb });
	}

	function commitPreamp(v: number) {
		draggingControl = '';
		apply({ ...eq, preampDb: roundEq(v) });
	}

	function commitBass(v: number) {
		draggingControl = '';
		apply({ ...eq, bassBoost: roundEq(v) });
	}

	function commitBalance(v: number) {
		draggingControl = '';
		apply({ ...eq, balance: Math.round(v * 20) / 20 });
	}

	function usePreset(id: (typeof EQ_PRESETS)[number]['id']) {
		const preset = EQ_PRESETS.find((p) => p.id === id);
		if (!preset) return;
		apply({ ...eq, enabled: true, bandsDb: [...preset.bands] });
	}

	function reset() {
		apply({
			enabled: eq.enabled,
			bandsDb: flatBands(),
			preampDb: 0,
			bassBoost: 0,
			balance: 0
		});
	}
</script>

<div class="px-4 py-4">
	<div class="flex items-center justify-between gap-4">
		<div class="flex min-w-0 items-center gap-3">
			<span
				class="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-primary/10 text-primary"
			>
				<HugeiconsIcon icon={SlidersVerticalIcon} class="h-4.5 w-4.5" />
			</span>
			<div class="min-w-0">
				<div class="text-sm font-medium">{t('eq.title')}</div>
				<p class="mt-0.5 text-xs leading-relaxed text-muted-foreground">{t('eq.desc')}</p>
			</div>
		</div>
		<Switch
			checked={eq.enabled}
			disabled={!ready}
			onCheckedChange={setEnabled}
			aria-label={t('eq.enable')}
		/>
	</div>

	<div class="mt-4 {eq.enabled ? '' : 'pointer-events-none opacity-50'}" aria-disabled={!eq.enabled}>
		<div class="mb-2 flex flex-wrap gap-1.5">
			{#each EQ_PRESETS as preset (preset.id)}
				<button
					type="button"
					class="cursor-pointer rounded-full border px-2.5 py-1 text-[11px] font-medium outline-none transition-colors focus-visible:ring-2 focus-visible:ring-ring {activePreset ===
					preset.id
						? 'border-primary bg-primary/10 text-foreground'
						: 'border-border text-muted-foreground hover:border-foreground/25 hover:text-foreground'}"
					aria-pressed={activePreset === preset.id}
					onclick={() => usePreset(preset.id)}
				>
					{t(`eq.preset.${preset.id}`)}
				</button>
			{/each}
		</div>

		<div class="mt-4 rounded-lg bg-muted/40 p-3">
			<div class="flex items-end justify-between gap-1">
				{#each EQ_BANDS as hz, i (hz)}
					<div class="flex min-w-0 flex-1 flex-col items-center gap-1.5">
						<span
							class="text-[10px] font-medium tabular-nums {Math.abs(eq.bandsDb[i]) < 0.05
								? 'text-muted-foreground/60'
								: 'text-foreground'}"
						>
							{formatEqDb(eq.bandsDb[i])}
						</span>
						<Slider
							type="single"
							orientation="vertical"
							min={-EQ_BAND_LIMIT}
							max={EQ_BAND_LIMIT}
							step={0.5}
							value={eq.bandsDb[i]}
							disabled={!eq.enabled}
							class="h-28"
							onValueChange={(v) => {
								draggingBand = i;
								previewBand(i, v);
							}}
							onValueCommit={(v) => commitBand(i, v)}
							aria-label="{bandLabel(hz)} Hz"
						/>
						<span class="text-[10px] font-medium tabular-nums text-muted-foreground">
							{bandLabel(hz)}
						</span>
					</div>
				{/each}
			</div>
		</div>

		<div class="mt-4 grid gap-4">
			<div>
				<div class="mb-2 flex items-baseline justify-between gap-3">
					<span class="text-sm font-medium">{t('eq.preamp')}</span>
					<span class="text-xs tabular-nums text-muted-foreground">
						{formatEqDb(eq.preampDb)} dB
					</span>
				</div>
				<Slider
					type="single"
					min={-EQ_PREAMP_LIMIT}
					max={EQ_PREAMP_LIMIT}
					step={0.5}
					value={eq.preampDb}
					disabled={!eq.enabled}
					onValueChange={(v) => {
						draggingControl = 'preamp';
						eq = { ...eq, preampDb: roundEq(v) };
					}}
					onValueCommit={commitPreamp}
					aria-label={t('eq.preamp')}
				/>
			</div>
			<div>
				<div class="mb-2 flex items-baseline justify-between gap-3">
					<span class="text-sm font-medium">{t('eq.bass')}</span>
					<span class="text-xs tabular-nums text-muted-foreground">
						{formatEqDb(eq.bassBoost)} dB
					</span>
				</div>
				<Slider
					type="single"
					min={0}
					max={EQ_BASS_LIMIT}
					step={0.5}
					value={eq.bassBoost}
					disabled={!eq.enabled}
					onValueChange={(v) => {
						draggingControl = 'bass';
						eq = { ...eq, bassBoost: roundEq(v) };
					}}
					onValueCommit={commitBass}
					aria-label={t('eq.bass')}
				/>
			</div>
			<div>
				<div class="mb-2 flex items-baseline justify-between gap-3">
					<span class="text-sm font-medium">{t('eq.balance')}</span>
					<span class="text-xs tabular-nums text-muted-foreground">{formatPan(eq.balance)}</span>
				</div>
				<Slider
					type="single"
					min={-EQ_BALANCE_LIMIT}
					max={EQ_BALANCE_LIMIT}
					step={0.05}
					value={eq.balance}
					disabled={!eq.enabled}
					onValueChange={(v) => {
						draggingControl = 'balance';
						eq = { ...eq, balance: Math.round(v * 20) / 20 };
					}}
					onValueCommit={commitBalance}
					aria-label={t('eq.balance')}
				/>
			</div>
		</div>

		<div class="mt-3 flex items-center justify-between">
			<p class="text-[11px] leading-relaxed text-muted-foreground">
				{eq.enabled ? '' : t('eq.disabled_hint')}
			</p>
			<Button
				variant="ghost"
				size="xs"
				class="h-7 shrink-0 cursor-pointer rounded-md px-2 text-muted-foreground hover:text-foreground"
				disabled={isFlat}
				onclick={reset}
			>
				<HugeiconsIcon icon={ArrowTurnBackwardIcon} class="size-3.5" />
				{t('eq.reset')}
			</Button>
		</div>
	</div>
</div>
