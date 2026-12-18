// Self-check for `offline.ts` (run by `npm run test`):
//     node --experimental-strip-types ui/src/lib/offline.check.ts
// @ts-nocheck: plain Node run, no DOM or Tauri types needed.
import {
	BUDGET_PRESETS,
	MAX_BUDGET_GB,
	budgetBytesOf,
	budgetPercent,
	canDownload,
	formatBudget,
	formatBytes,
	isActiveState,
	isBudgetError,
	isFailedState,
	isLocalSongId,
	normalizeQuality,
	parseBudget,
	progressPercent
} from './offline.ts';

function ok(cond: boolean, what: string): void {
	if (!cond) throw new Error(`FAIL: ${what}`);
}
function eq<T>(got: T, want: T, what: string): void {
	if (got !== want) throw new Error(`FAIL: ${what} (got ${JSON.stringify(got)}, want ${JSON.stringify(want)})`);
}

// Local ids (mirrors api.isLocalId)
ok(isLocalSongId('LOCAL:abc'), 'LOCAL: prefix');
ok(isLocalSongId('LOCALPLAYLIST:123'), 'LOCALPLAYLIST: prefix');
ok(!isLocalSongId('dQw4w9WgXcQ'), 'youtube id is streamable');
ok(!isLocalSongId(''), 'empty id is not local');
ok(canDownload({ video_id: 'dQw4w9WgXcQ' }), 'youtube song downloadable');
ok(!canDownload({ video_id: 'LOCAL:x' }), 'local song excluded');
ok(!canDownload(null), 'null song excluded');

// States
ok(isActiveState('queued') && isActiveState('running'), 'queued/running active');
ok(!isActiveState('failed') && !isActiveState('ready'), 'failed/ready not active');
ok(isFailedState('failed') && !isFailedState('ready'), 'failed state');

// Progress
eq(progressPercent(0, 0), 0, 'unknown total');
eq(progressPercent(50, 100), 50, 'half');
eq(progressPercent(150, 100), 100, 'clamped above');
eq(progressPercent(-5, 100), 0, 'clamped below');
eq(progressPercent(1, 3), 33, 'rounded');

// Budget math
eq(budgetBytesOf(null), null, 'off budget is unlimited');
eq(budgetBytesOf(0), null, 'zero budget is unlimited');
eq(budgetBytesOf(10), 10 * 1024 ** 3, '10 GB in bytes');
eq(budgetPercent(5 * 1024 ** 3, 10 * 1024 ** 3), 50, 'half budget');
eq(budgetPercent(100, null), 0, 'unlimited reports zero');
eq(budgetPercent(20 * 1024 ** 3, 10 * 1024 ** 3), 100, 'clamped to 100');

// formatBytes / formatBudget
eq(formatBytes(0), '0 B', 'zero bytes');
eq(formatBytes(-1), '0 B', 'negative bytes');
eq(formatBytes(512), '512 B', 'bytes');
eq(formatBytes(1536), '1.5 KB', 'kilobytes');
eq(formatBytes(5 * 1024 ** 2), '5.0 MB', 'megabytes');
eq(formatBytes(1.5 * 1024 ** 3), '1.50 GB', 'small gigabytes');
eq(formatBytes(10 * 1024 ** 3), '10.0 GB', 'large gigabytes');
eq(formatBudget(null), '∞', 'unlimited budget label');
eq(formatBudget(10), '10 GB', 'whole budget label');
eq(formatBudget(2.5), '2.5 GB', 'fractional budget label');

// parseBudget mirrors validate_budget
eq(parseBudget('off').ok && parseBudget('off').value, 'off', 'off accepted');
eq(parseBudget(' OFF ').ok && parseBudget(' OFF ').value, 'off', 'off is case-insensitive');
eq(parseBudget('10.0').ok && parseBudget('10.0').value, '10', 'trailing zero trimmed');
eq(parseBudget('2.50').ok && parseBudget('2.50').value, '2.5', 'shortest decimal');
ok(!parseBudget('').ok, 'empty rejected');
ok(!parseBudget('0').ok, 'zero rejected');
ok(!parseBudget('-5').ok, 'negative rejected');
ok(!parseBudget('abc').ok, 'text rejected');
ok(!parseBudget(String(MAX_BUDGET_GB + 1)).ok, 'over max rejected');
ok(parseBudget(String(MAX_BUDGET_GB)).ok, 'max accepted');
ok(BUDGET_PRESETS.includes('10'), 'default preset present');

// quality + error mapping
eq(normalizeQuality('data_saver'), 'data_saver', 'data saver kept');
eq(normalizeQuality('high'), 'high', 'high kept');
eq(normalizeQuality('weird'), 'high', 'unknown falls back to high');
eq(normalizeQuality(null), 'high', 'null falls back to high');
ok(isBudgetError('offline storage budget reached'), 'budget error recognized');
ok(!isBudgetError('network timed out'), 'other errors not budget');
ok(!isBudgetError(null), 'null is not budget');

console.log('ok');
