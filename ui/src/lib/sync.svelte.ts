// Spotify account sync (S2): shared state for the Import & Sync hub, the sidebar indicator and the
// root layout. `spotify-sync` events carry the whole hub state after every change, so this only
// keeps the latest one and refreshes local playlists when a sync pass finishes.
import * as api from './api';
import { imp, importError } from './import.svelte';
import { refreshLocalPlaylists, refreshView, toast } from './player.svelte';

export const sync = $state({
	state: null as api.SpotifySyncState | null,
	loaded: false,
	loading: false,
	connecting: false,
	/** Error code from the last connect attempt, worded by `importError`. */
	connectError: null as string | null,
	disconnecting: false
});

let started = false;
let wasRunning = false;

function apply(next: api.SpotifySyncState) {
	const running = next.progress.running;
	const landed = wasRunning && !running;
	sync.state = next;
	sync.loaded = true;
	wasRunning = running;
	if (landed) {
		refreshLocalPlaylists();
		// A playlist page open while its synced source updated itself: re-read the rows.
		if (location.pathname.startsWith('/playlist/')) refreshView();
	}
}

export function initSync() {
	if (started) return;
	started = true;
	api.onSpotifySync(apply);
	api
		.spotifySyncState()
		.then(apply)
		.catch(() => {});
}

export async function loadSync() {
	if (sync.loading) return;
	sync.loading = true;
	try {
		apply(await api.spotifySyncState());
	} catch (e) {
		console.error('Could not read Spotify sync state', e);
	} finally {
		sync.loading = false;
	}
}

export async function connectSync() {
	if (sync.connecting) return;
	sync.connecting = true;
	sync.connectError = null;
	try {
		apply(await api.spotifySyncConnect());
	} catch (e) {
		sync.connectError = String(e ?? '');
	} finally {
		sync.connecting = false;
	}
}

export function cancelSyncConnect() {
	api.spotifySyncCancelConnect().catch(() => {});
}

export async function disconnectSync() {
	if (sync.disconnecting) return;
	sync.disconnecting = true;
	try {
		await api.spotifySyncDisconnect();
		apply(await api.spotifySyncState());
	} catch (e) {
		console.error('Could not disconnect Spotify sync', e);
	} finally {
		sync.disconnecting = false;
	}
}

export type SyncRowPatch = Parameters<typeof api.spotifySyncSetRow>[0];

/** Flip a row switch. Optimistic so the switch doesn't lag, rolled back if Rust refuses. */
export async function setSyncRow(patch: SyncRowPatch) {
	const row = sync.state?.rows.find((r) => r.playlistId === patch.playlistId);
	const before = row ? { ...row } : null;
	if (row) {
		if (patch.selected !== undefined) row.selected = patch.selected;
		if (patch.mirrorRemovals !== undefined) row.mirrorRemovals = patch.mirrorRemovals;
		if (patch.localPlaylistId !== undefined) row.localPlaylistId = patch.localPlaylistId;
	}
	try {
		await api.spotifySyncSetRow(patch);
	} catch (e) {
		if (row && before) Object.assign(row, before);
		toast.error(importError(e));
	}
}

export async function syncNow() {
	try {
		await api.spotifySyncNow();
	} catch (e) {
		toast.error(importError(e));
	}
}

/** Manual sync from a synced playlist's own page: just that row. */
export async function syncRowNow(playlistId: string) {
	try {
		await api.spotifySyncRowNow(playlistId);
	} catch (e) {
		toast.error(importError(e));
	}
}

/** Open the import dialog on the review a first sync left waiting (re-reads it if lost). */
export async function openSyncReview() {
	imp.open = true;
	if (!imp.snapshot) {
		try {
			const s = await api.importStatus();
			if (s && !s.update) imp.snapshot = s;
		} catch {
			// The dialog's own pick view is still usable.
		}
	}
}

const REL = new Intl.RelativeTimeFormat(undefined, { numeric: 'auto' });

/** A unix second as "5 minutes ago" / "yesterday" / a short date, or null for never. */
export function syncAgo(secs?: number | null): string | null {
	if (!secs) return null;
	const diff = secs * 1000 - Date.now();
	const abs = Math.abs(diff);
	if (abs < 45_000) return REL.format(0, 'second');
	if (abs < 3_600_000) return REL.format(diff / 60_000, 'minute');
	if (abs < 86_400_000) return REL.format(diff / 3_600_000, 'hour');
	if (abs < 7 * 86_400_000) return REL.format(diff / 86_400_000, 'day');
	return new Date(secs * 1000).toLocaleDateString(undefined, { dateStyle: 'medium' });
}
