// Shared offline-downloads state (S3). Talks to Rust `offline.rs` through `api.ts` and keeps the
// snapshot live from the `offline-changed` / `offline-progress` events. One store for the whole
// window: sidebar badge, track menus, selection bar, downloads page and settings all read it.
import * as api from './api';
import type { OfflineEnqueueResult, OfflineJob, OfflineProgress, OfflineSnapshot, OfflineTrack, SongItem } from './api';
import {
	canDownload,
	isActiveState,
	isBudgetError,
	parseBudget,
	type OfflineQualityValue
} from './offline';
import { toast } from './player.svelte';
import { t } from './i18n.svelte';

const EMPTY_SNAPSHOT: OfflineSnapshot = {
	tracks: [],
	queue: [],
	quality: 'high',
	budgetGb: 10,
	offlineOnly: false,
	usedBytes: 0,
	budgetBytes: 10 * 1024 ** 3
};

export const offline = $state({
	snapshot: EMPTY_SNAPSHOT as OfflineSnapshot,
	loaded: false,
	online: true,
	refreshing: false,
	/** True while a snapshot fetch is in flight because an event asked for one. */
	_microtask: null as Promise<void> | null
});

/** Tracks keyed by video id (any status). Reactive to snapshot replacements and row edits. */
const tracksById = $derived(
	new Map<string, OfflineTrack>((offline.snapshot.tracks ?? []).map((tr) => [tr.videoId, tr]))
);
/** Queue rows keyed by video id. */
const jobsById = $derived(
	new Map<string, OfflineJob>((offline.snapshot.queue ?? []).map((j) => [j.videoId, j]))
);
/** Ids of tracks that are fully on disk (ready and not flagged missing). */
const readyIds = $derived(
	new Set<string>(
		(offline.snapshot.tracks ?? []).filter((tr) => tr.status === 'ready').map((tr) => tr.videoId)
	)
);
const activeJobs = $derived((offline.snapshot.queue ?? []).filter((j) => isActiveState(j.state)));
const failedJobs = $derived((offline.snapshot.queue ?? []).filter((j) => j.state === 'failed'));

export const trackOf = (videoId: string): OfflineTrack | undefined => tracksById.get(videoId);
export const jobOf = (videoId: string): OfflineJob | undefined => jobsById.get(videoId);
export const isDownloaded = (videoId: string): boolean => readyIds.has(videoId);
export const activeJobList = () => activeJobs;
export const failedJobList = () => failedJobs;
export const activeCount = () => activeJobs.length;
export const failedCount = () => failedJobs.length;
export const readyCount = () => readyIds.size;

/** Translate a backend error, swapping the raw budget string for localized copy. */
export function offlineErrorText(error: unknown): string {
	const raw = error instanceof Error ? error.message : String(error ?? '');
	if (isBudgetError(raw)) return t('toasts.offline_budget_reached');
	return raw;
}

async function fetchSnapshot(): Promise<void> {
	try {
		const next = await api.offlineList();
		// Keep the shared object identity fields that components bind to smaller pieces of.
		offline.snapshot = next;
	} catch (e) {
		console.warn('offline: could not load downloads', e);
	}
}

/** Coalesce bursts of `offline-changed` events into one fetch. */
export function refreshOffline(): Promise<void> {
	if (offline._microtask) return offline._microtask;
	offline.refreshing = true;
	const run = fetchSnapshot().finally(() => {
		offline.refreshing = false;
		offline._microtask = null;
	});
	offline._microtask = run;
	return run;
}

function patchJob(progress: OfflineProgress): void {
	const job = offline.snapshot.queue.find((j) => j.videoId === progress.videoId);
	if (!job) {
		// A job we have not seen yet (event raced the first fetch): ask for the truth.
		void refreshOffline();
		return;
	}
	if (progress.state === 'ready') {
		// The row is about to leave the queue for the track list; fetch the moved row.
		void refreshOffline();
		return;
	}
	job.state = progress.state;
	job.progressBytes = progress.progressBytes;
	job.totalBytes = progress.totalBytes;
}

/** Subscribe to backend events and browser connectivity. Call once per window. */
export async function initOffline(): Promise<() => void> {
	const browser = typeof window !== 'undefined';
	const setOnline = () => {
		offline.online = browser ? window.navigator.onLine : true;
	};
	setOnline();
	if (browser) {
		window.addEventListener('online', setOnline);
		window.addEventListener('offline', setOnline);
	}
	const unlisteners = await Promise.all([
		api.onOfflineChanged(() => {
			void refreshOffline();
		}),
		api.onOfflineProgress((p) => patchJob(p))
	]);
	await refreshOffline();
	offline.loaded = true;
	return () => {
		if (browser) {
			window.removeEventListener('online', setOnline);
			window.removeEventListener('offline', setOnline);
		}
		unlisteners.forEach((u) => u());
	};
}

/** Queue songs for download. Returns what the backend accepted, or null when nothing was sent. */
export async function downloadSongs(
	songs: readonly SongItem[],
	quality?: OfflineQualityValue
): Promise<OfflineEnqueueResult | null> {
	const eligible = songs.filter((s) => canDownload(s));
	const localSkipped = songs.length - eligible.length;
	if (eligible.length === 0) {
		if (localSkipped > 0) toast.info(t('toasts.offline_local_skipped'));
		return null;
	}
	try {
		const result = await api.offlineEnqueue(eligible as SongItem[], quality);
		const total = result.added + result.skipped + localSkipped;
		if (result.added > 0) {
			toast.success(t('toasts.offline_added', { count: result.added }));
		} else if (result.skipped > 0) {
			toast.info(t('toasts.offline_already_saved'));
		} else {
			toast.info(t('toasts.offline_nothing_added'));
		}
		void total;
		await refreshOffline();
		return result;
	} catch (e) {
		toast.error(offlineErrorText(e));
		return null;
	}
}

export async function cancelDownload(videoId: string): Promise<void> {
	try {
		await api.offlineCancel(videoId);
		await refreshOffline();
	} catch (e) {
		toast.error(offlineErrorText(e));
	}
}

export async function removeDownload(videoId: string): Promise<void> {
	const song = trackOf(videoId)?.song;
	try {
		await api.offlineRemove(videoId);
		toast.success(t('toasts.offline_removed'));
		await refreshOffline();
	} catch (e) {
		toast.error(offlineErrorText(e));
	}
	void song;
}

export async function retryDownload(videoId: string): Promise<void> {
	const job = jobOf(videoId);
	const song = job?.song;
	if (!song) return;
	await downloadSongs([song]);
}

/** One-click menu action for a row: cancel / retry / remove / download depending on state. */
export async function toggleDownload(song: SongItem): Promise<void> {
	if (!canDownload(song)) return;
	const job = jobOf(song.video_id);
	if (job && isActiveState(job.state)) return cancelDownload(song.video_id);
	if (job && job.state === 'failed') return retryDownload(song.video_id);
	if (isDownloaded(song.video_id)) return removeDownload(song.video_id);
	await downloadSongs([song]);
}

export async function clearDownloads(): Promise<void> {
	try {
		await api.offlineClearAll();
		toast.success(t('toasts.offline_cleared'));
		await refreshOffline();
	} catch (e) {
		toast.error(offlineErrorText(e));
	}
}

export async function setOfflineQuality(quality: OfflineQualityValue): Promise<void> {
	const prev = offline.snapshot.quality;
	offline.snapshot.quality = quality;
	try {
		await api.offlineSetQuality(quality);
	} catch (e) {
		offline.snapshot.quality = prev;
		toast.error(offlineErrorText(e));
	}
}

/** Validate and store a budget string. Returns false (and keeps the old value) when invalid. */
export async function setOfflineBudget(raw: string): Promise<boolean> {
	const parsed = parseBudget(raw);
	if (!parsed.ok) return false;
	try {
		await api.offlineSetBudget(parsed.value);
		await refreshOffline();
		return true;
	} catch (e) {
		toast.error(offlineErrorText(e));
		return false;
	}
}

export async function setOfflineOnly(enabled: boolean): Promise<void> {
	const prev = offline.snapshot.offlineOnly;
	offline.snapshot.offlineOnly = enabled;
	try {
		await api.offlineSetOnly(enabled);
	} catch (e) {
		offline.snapshot.offlineOnly = prev;
		toast.error(offlineErrorText(e));
	}
}
