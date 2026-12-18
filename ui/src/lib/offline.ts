// Pure helpers for the offline downloads feature (S3). Kept free of Svelte, Tauri and DOM imports
// so `offline.check.ts` can exercise them under plain Node. Mirrors the rules in
// `src-tauri/src/offline.rs` (budget validation, job states, local-file exclusion).
import type { SongItem } from './api';

/** Quality tiers the backend accepts. */
export const OFFLINE_QUALITIES = ['high', 'data_saver'] as const;
export type OfflineQualityValue = (typeof OFFLINE_QUALITIES)[number];

/** Default budget in GB, matching `DEFAULT_BUDGET` in offline.rs. */
export const DEFAULT_BUDGET_GB = 10;
/** Largest budget the backend will store (`MAX_BUDGET_GB`). */
export const MAX_BUDGET_GB = 10000;
/** Quick picks offered in the budget dropdown; `off` means unlimited. */
export const BUDGET_PRESETS = ['off', '5', '10', '20', '50', '100'] as const;

const LOCAL_PREFIXES = [
	'LOCAL:',
	'LOCALALBUM:',
	'LOCALARTIST:',
	'LOCALFOLDER:',
	'LOCALPLAYLIST:'
] as const;

/** Same rule as `api.isLocalId`: anything with no YouTube item behind it. */
export function isLocalSongId(id: string | null | undefined): boolean {
	if (!id) return false;
	return LOCAL_PREFIXES.some((p) => id.startsWith(p));
}

/** Only streamable YouTube tracks can be pinned; local files are already on disk. */
export function canDownload(song: Pick<SongItem, 'video_id'> | null | undefined): boolean {
	return !!song?.video_id && !isLocalSongId(song.video_id);
}

/** A queue row that is still moving or waiting for a slot. */
export function isActiveState(state: string | null | undefined): boolean {
	return state === 'queued' || state === 'running';
}

export function isFailedState(state: string | null | undefined): boolean {
	return state === 'failed';
}

export function isQueuedState(state: string | null | undefined): boolean {
	return state === 'queued';
}

export function isRunningState(state: string | null | undefined): boolean {
	return state === 'running';
}

/** 0–100 integer for a job; 0 when total is unknown (the UI then shows an indeterminate bar). */
export function progressPercent(progressBytes: number, totalBytes: number): number {
	if (!Number.isFinite(totalBytes) || totalBytes <= 0) return 0;
	if (!Number.isFinite(progressBytes) || progressBytes <= 0) return 0;
	return Math.min(100, Math.round((progressBytes / totalBytes) * 100));
}

/** Share of the storage budget in use, 0–100. Unlimited budgets report 0. */
export function budgetPercent(usedBytes: number, budgetBytes: number | null): number {
	if (budgetBytes === null || !Number.isFinite(budgetBytes) || budgetBytes <= 0) return 0;
	if (!Number.isFinite(usedBytes) || usedBytes <= 0) return 0;
	return Math.min(100, Math.round((usedBytes / budgetBytes) * 100));
}

/** Bytes for a GB budget, matching `budget_limit_bytes` (GiB, rounded). */
export function budgetBytesOf(gb: number | null): number | null {
	if (gb === null || !Number.isFinite(gb) || gb <= 0) return null;
	return Math.round(gb * 1024 ** 3);
}

/** 0 B under a kibibyte, one decimal for KB/MB, two decimals for GB under 10 then one. */
export function formatBytes(bytes: number): string {
	if (!Number.isFinite(bytes) || bytes <= 0) return '0 B';
	if (bytes < 1024) return `${Math.round(bytes)} B`;
	const kb = bytes / 1024;
	if (kb < 1024) return `${kb.toFixed(1)} KB`;
	const mb = kb / 1024;
	if (mb < 1024) return `${mb.toFixed(1)} MB`;
	const gb = mb / 1024;
	return gb < 10 ? `${gb.toFixed(2)} GB` : `${gb.toFixed(1)} GB`;
}

/** Compact GB label for a stored budget number. */
export function formatBudget(gb: number | null): string {
	if (gb === null || !Number.isFinite(gb) || gb <= 0) return '∞';
	return Number.isInteger(gb) ? `${gb} GB` : `${gb.toFixed(1)} GB`;
}

/** Trim a positive GB number to its shortest decimal form ("10.0" -> "10"). */
export function trimGb(value: number): string {
	return String(Number(value.toFixed(2)));
}

export type BudgetParse = { ok: true; value: string } | { ok: false };

/** Mirror of `validate_budget`: "off" (any case) or a finite number in (0, 10000] GB. */
export function parseBudget(raw: string): BudgetParse {
	const trimmed = raw.trim();
	if (trimmed.toLowerCase() === 'off') return { ok: true, value: 'off' };
	if (trimmed === '') return { ok: false };
	const n = Number(trimmed);
	if (!Number.isFinite(n) || n <= 0 || n > MAX_BUDGET_GB) return { ok: false };
	return { ok: true, value: trimGb(n) };
}

/** Normalize the quality setting the way `set_quality` does (unknown values fall back to high). */
export function normalizeQuality(raw: string | null | undefined): OfflineQualityValue {
	return raw === 'data_saver' ? 'data_saver' : 'high';
}

/** Is this backend error the budget ceiling message? (Localized copy is chosen in the UI.) */
export function isBudgetError(error: string | null | undefined): boolean {
	return !!error && error.toLowerCase().includes('budget') && error.toLowerCase().includes('reach');
}
