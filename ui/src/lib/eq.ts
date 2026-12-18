// Ten-band equalizer vocabulary shared by the UI: the ISO centre frequencies, gain limits and a
// handful of taste presets. Pure data plus small helpers, so the check script can exercise it
// without a DOM.
import type { EqSettings } from './api';

export const EQ_BANDS = [31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000] as const;
export const EQ_BAND_LIMIT = 12;
export const EQ_PREAMP_LIMIT = 12;
export const EQ_BASS_LIMIT = 12;
export const EQ_BALANCE_LIMIT = 1;

export type EqPresetId =
	| 'flat'
	| 'bass'
	| 'vocal'
	| 'rock'
	| 'pop'
	| 'jazz'
	| 'classical'
	| 'electronic';

export interface EqPreset {
	id: EqPresetId;
	bands: readonly number[];
}

export const EQ_PRESETS: readonly EqPreset[] = [
	{ id: 'flat', bands: [0, 0, 0, 0, 0, 0, 0, 0, 0, 0] },
	{ id: 'bass', bands: [6, 5, 4, 2, 0, 0, 0, 0, 0, 0] },
	{ id: 'vocal', bands: [-2, -2, -1, 1, 3, 4, 3, 1, 0, 0] },
	{ id: 'rock', bands: [4, 3, 1, -1, -2, 0, 2, 3, 4, 4] },
	{ id: 'pop', bands: [-1, 1, 3, 3, 1, -1, -1, 1, 2, 2] },
	{ id: 'jazz', bands: [3, 2, 1, 2, -1, -1, 0, 1, 2, 3] },
	{ id: 'classical', bands: [3, 2, 0, 0, 0, 0, -1, 2, 3, 4] },
	{ id: 'electronic', bands: [5, 4, 1, 0, -2, 1, 0, 2, 4, 5] }
];

/** Compact band caption: `31`, `250`, `1k`, `16k`. */
export function bandLabel(hz: number): string {
	return hz >= 1000 ? `${hz / 1000}k` : String(hz);
}

/** One decimal is all a ten-band slider can honestly express. */
export function roundEq(v: number): number {
	return Math.round(v * 10) / 10;
}

/** `+3.0`, `-2.5`, `0` — same shape the graph strings print. */
export function formatEqDb(v: number): string {
	if (Math.abs(v) < 0.05) return '0';
	return `${v > 0 ? '+' : ''}${v.toFixed(1)}`;
}

export function formatPan(v: number): string {
	if (Math.abs(v) < 0.005) return 'C';
	const pct = Math.round(Math.abs(v) * 100);
	return v < 0 ? `L ${pct}` : `R ${pct}`;
}

export function presetOf(eq: Pick<EqSettings, 'bandsDb'>): EqPresetId | null {
	const match = EQ_PRESETS.find(
		(p) => p.bands.length === eq.bandsDb.length && p.bands.every((b, i) => Math.abs(b - eq.bandsDb[i]) < 0.05)
	);
	return match?.id ?? null;
}

export function flatBands(): number[] {
	return EQ_BANDS.map(() => 0);
}
