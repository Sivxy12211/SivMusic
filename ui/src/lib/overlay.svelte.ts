// Shared state for the desktop lyrics overlay (S8). Both the main window and the
// `lyrics-overlay` window run this same SPA and talk to the same Rust settings, so the defaults,
// parsing and key map live in one place. The overlay window itself is created and driven from
// Rust (`src-tauri/src/overlay.rs`); here we only keep the settings, visibility and lock flags in
// sync through events and commands.
import * as api from './api';

export type OverlayFont = 'outfit' | 'oxanium' | 'system' | 'serif' | 'mono';
export type OverlayBackground = 'transparent' | 'blur' | 'solid';
export type OverlayAccent = 'gradient' | 'color';
export type OverlayLineCount = 1 | 2 | 3;

export interface OverlaySettings {
	enabled: boolean;
	fontFamily: OverlayFont;
	fontSize: number;
	opacity: number;
	background: OverlayBackground;
	accent: OverlayAccent;
	lines: OverlayLineCount;
	translation: boolean;
	romanization: boolean;
	pauseDelay: number;
	hideNoLyrics: boolean;
	autoHideStopped: boolean;
}

export const OVERLAY_DEFAULTS: OverlaySettings = {
	enabled: true,
	fontFamily: 'outfit',
	fontSize: 38,
	opacity: 100,
	background: 'blur',
	accent: 'gradient',
	lines: 2,
	translation: true,
	romanization: false,
	pauseDelay: 1,
	hideNoLyrics: false,
	autoHideStopped: true
};

export const OVERLAY_FONTS: readonly OverlayFont[] = [
	'outfit',
	'oxanium',
	'system',
	'serif',
	'mono'
];
export const OVERLAY_BACKGROUNDS: readonly OverlayBackground[] = ['transparent', 'blur', 'solid'];
export const OVERLAY_ACCENTS: readonly OverlayAccent[] = ['gradient', 'color'];
export const OVERLAY_LINE_COUNTS: readonly OverlayLineCount[] = [1, 2, 3];

/** Settings keys in the backend's `UI_SETTINGS` allow list. */
export const OVERLAY_KEYS: Record<keyof OverlaySettings, string> = {
	enabled: 'overlay_enabled',
	fontFamily: 'overlay_font_family',
	fontSize: 'overlay_font_size',
	opacity: 'overlay_opacity',
	background: 'overlay_background',
	accent: 'overlay_accent',
	lines: 'overlay_lines',
	translation: 'overlay_translation',
	romanization: 'overlay_romanization',
	pauseDelay: 'overlay_pause_delay',
	hideNoLyrics: 'overlay_hide_no_lyrics',
	autoHideStopped: 'overlay_auto_hide_stopped'
};

const clamp = (v: number, lo: number, hi: number) => Math.min(hi, Math.max(lo, v));

function readNumber(raw: Record<string, string>, key: string, fallback: number, lo: number, hi: number) {
	const v = Number(raw[key]);
	return Number.isFinite(v) ? clamp(v, lo, hi) : fallback;
}

function pick<T extends string | number>(
	raw: Record<string, string>,
	key: string,
	allowed: readonly T[],
	fallback: T
): T {
	const v = raw[key];
	if (v === undefined) return fallback;
	const n = Number(v);
	for (const a of allowed) {
		if (typeof a === 'number' ? a === n : a === v) return a;
	}
	return fallback;
}

/** Turn the raw `get_settings` map into a complete, validated settings object. Missing rows and
 *  values a later release doesn't recognise fall back to their defaults. */
export function parseOverlaySettings(raw: Record<string, string>): OverlaySettings {
	const d = OVERLAY_DEFAULTS;
	return {
		enabled: raw[OVERLAY_KEYS.enabled] === undefined ? d.enabled : raw[OVERLAY_KEYS.enabled] !== 'false',
		fontFamily: pick(raw, OVERLAY_KEYS.fontFamily, OVERLAY_FONTS, d.fontFamily),
		fontSize: Math.round(readNumber(raw, OVERLAY_KEYS.fontSize, d.fontSize, 20, 72)),
		opacity: readNumber(raw, OVERLAY_KEYS.opacity, d.opacity, 20, 100),
		background: pick(raw, OVERLAY_KEYS.background, OVERLAY_BACKGROUNDS, d.background),
		accent: pick(raw, OVERLAY_KEYS.accent, OVERLAY_ACCENTS, d.accent),
		lines: pick(raw, OVERLAY_KEYS.lines, OVERLAY_LINE_COUNTS, d.lines),
		translation:
			raw[OVERLAY_KEYS.translation] === undefined
				? d.translation
				: raw[OVERLAY_KEYS.translation] !== 'false',
		romanization:
			raw[OVERLAY_KEYS.romanization] === undefined
				? d.romanization
				: raw[OVERLAY_KEYS.romanization] === 'true',
		pauseDelay: readNumber(raw, OVERLAY_KEYS.pauseDelay, d.pauseDelay, 0, 10),
		hideNoLyrics:
			raw[OVERLAY_KEYS.hideNoLyrics] === undefined
				? d.hideNoLyrics
				: raw[OVERLAY_KEYS.hideNoLyrics] === 'true',
		autoHideStopped:
			raw[OVERLAY_KEYS.autoHideStopped] === undefined
				? d.autoHideStopped
				: raw[OVERLAY_KEYS.autoHideStopped] !== 'false'
	};
}

export function serializeOverlayValue(value: OverlaySettings[keyof OverlaySettings]): string {
	return typeof value === 'boolean' ? String(value) : String(value);
}

export const overlay = $state({
	settings: { ...OVERLAY_DEFAULTS } as OverlaySettings,
	/** The floating window is on screen right now. The Settings switch follows this. */
	visible: false,
	exists: false,
	locked: false,
	loaded: false
});

function applyRaw(raw: Record<string, string>) {
	overlay.settings = parseOverlaySettings(raw);
}

export async function refreshOverlaySettings(): Promise<void> {
	try {
		applyRaw(await api.getSettings());
	} catch {
		// Keep the values we already have: a failed read is not a reset.
	}
}

async function refreshState(): Promise<void> {
	try {
		const st = await api.overlayState();
		overlay.exists = st.exists;
		overlay.visible = st.visible;
		overlay.locked = st.locked;
	} catch {
		// No window yet or IPC away: leave the flags as they are.
	}
}

/** Load settings and state and keep them live. Both windows call this once on mount. */
export async function initOverlayStore(): Promise<() => void> {
	const subs = await Promise.all([
		api.onOverlayVisibility((visible) => {
			overlay.visible = visible;
		}),
		api.onOverlayLocked((locked) => {
			overlay.locked = locked;
		}),
		api.onOverlaySettings(() => {
			void refreshOverlaySettings();
		})
	]);
	await Promise.all([refreshOverlaySettings(), refreshState()]);
	overlay.loaded = true;
	return () => subs.forEach((u) => u());
}

/** Optimistic local write with a rollback if the backend refused it. Returns the rejection so the
 *  caller can show it (the master switch can fail if the overlay window can't be created). */
export async function setOverlaySetting<K extends keyof OverlaySettings>(
	key: K,
	value: OverlaySettings[K]
): Promise<void> {
	const prev = overlay.settings[key];
	overlay.settings[key] = value;
	try {
		await api.setSetting(OVERLAY_KEYS[key], serializeOverlayValue(value));
		if (key === 'enabled') {
			overlay.visible = Boolean(value);
			await refreshState();
		}
	} catch (e) {
		overlay.settings[key] = prev;
		throw e;
	}
}

export async function toggleOverlay(): Promise<void> {
	try {
		await api.overlayToggle();
	} finally {
		await refreshState();
	}
}

export async function setOverlayLocked(locked: boolean): Promise<void> {
	const prev = overlay.locked;
	overlay.locked = locked;
	try {
		await api.overlaySetLocked(locked);
	} catch (e) {
		overlay.locked = prev;
		throw e;
	}
}

export async function closeOverlay(): Promise<void> {
	await api.overlayClose();
	await refreshState();
}

export async function resetOverlayPosition(): Promise<void> {
	await api.overlayResetPosition();
	await refreshState();
}
