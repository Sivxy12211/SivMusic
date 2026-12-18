// Shared vocabulary for the Wrapped slideshow's per-slide components: colours, palettes, number
// formatting and the picture state the shell owns (failed covers, artist photos).
import type { TopArtist } from '$lib/api';
import { t } from '$lib/i18n.svelte';
import { burst } from '$lib/recap';

export const LIME = '#2DD4BF';
export const RED = '#8B5CF6';
export const INK = '#0B1020';
export const CREAM = '#F2F7FF';
export const VIOLET = '#5B2EFF';
export const LEMON = '#FFE14D';

export type Pal = { bg: string; ink: string; pop: string; popInk: string; sky?: string };

export const BURST = burst(14, 0.8);
export const CONFETTI = [LIME, RED, LEMON, VIOLET, '#FF5CA8', CREAM];

export const H2 = 'font-black leading-[1.02] tracking-[-0.03em]';
export const COL = 'min-w-0 [container-type:inline-size]';
export const BTN =
	'inline-flex h-12 cursor-pointer items-center gap-2 rounded-full px-6 font-bold transition-transform hover:scale-[1.03] active:scale-[0.98] disabled:pointer-events-none disabled:opacity-50';

/** A title's size, from its length, in its column's width (`cqi`). */
export function fit(text: string): string {
	const n = [...text].length;
	const cq = n <= 8 ? 16 : n <= 14 ? 12 : n <= 22 ? 9.5 : n <= 34 ? 7.5 : n <= 50 ? 6 : 5;
	return `font-size:clamp(1.75rem,${cq}cqi,6rem)`;
}

/** Locale formatters for one tag, built once per slide. */
export function formatters(tag: string) {
	const num = new Intl.NumberFormat(tag);
	const percent = new Intl.NumberFormat(tag, { style: 'percent' });
	const signed = new Intl.NumberFormat(tag, { style: 'percent', signDisplay: 'exceptZero' });
	const fmt = (opts: Intl.DateTimeFormatOptions) => new Intl.DateTimeFormat(tag, opts);
	const long = (unit: 'minute' | 'hour' | 'day', n: number) =>
		new Intl.NumberFormat(tag, { style: 'unit', unit, unitDisplay: 'long' }).format(n);
	const unitWord = (unit: 'minute', n: number) =>
		new Intl.NumberFormat(tag, { style: 'unit', unit, unitDisplay: 'long' })
			.formatToParts(n)
			.filter((p) => p.type === 'unit')
			.map((p) => p.value)
			.join('');
	const hourName = (h: number) => fmt({ hour: 'numeric' }).format(new Date(2026, 0, 4, h));
	return { num, percent, signed, fmt, long, unitWord, hourName };
}

export type Kit = ReturnType<typeof formatters>;

/** "12 plays" in the UI's language. */
export const plays = (n: number, num: Intl.NumberFormat) =>
	t('library.play_count', { count: num.format(n) });

export interface Art {
	failed: Record<string, boolean>;
	small: Record<string, boolean>;
	photos: Record<string, string>;
	coverFailed: (src: string) => void;
	fail: (src: string) => void;
	artistArt: (a: TopArtist) => string | undefined;
}
