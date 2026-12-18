// SivMusic Wrapped's pure layer: the hub's strip, the story deck's slide list and trimming rules,
// the share cards' formats/templates/file names, and the plain-text caption. Rust counts; this
// decides what is worth showing. Pure, so `recap.check.ts` pins the edges without a browser.
import type { ListeningStats } from './api.ts';
import { longestRun } from './recap.ts';
import { busiest, change } from './stats.ts';

// --- Share cards ----------------------------------------------------------------------------

export type CardFormat = 'story' | 'post' | 'banner';

/** The three sizes a card can leave in: Story 9:16, Post 1:1, Banner 16:9. */
export const CARD_FORMATS: Record<CardFormat, { width: number; height: number }> = {
	story: { width: 1080, height: 1920 },
	post: { width: 1080, height: 1080 },
	banner: { width: 1200, height: 675 }
};
export const CARD_FORMAT_ORDER: CardFormat[] = ['story', 'post', 'banner'];

export type CardTemplate = 'cover' | 'numbers' | 'top5' | 'heatmap' | 'decade' | 'comparison';
export const CARD_TEMPLATES: CardTemplate[] = [
	'cover',
	'numbers',
	'top5',
	'heatmap',
	'decade',
	'comparison'
];

/** `sivmusic-wrapped-2026-cover-story.png`: one stable name per template, year and format. */
export function cardFileName(template: CardTemplate, year: number, format: CardFormat): string {
	return `sivmusic-wrapped-${year}-${template}-${format}.png`;
}

/** The templates that have the data to draw something, for the share dialog. */
export function availableTemplates(s: ListeningStats): CardTemplate[] {
	return CARD_TEMPLATES.filter((t) => {
		if (t === 'top5') return s.topSongs.length > 0 || s.topArtists.length > 0;
		if (t === 'heatmap') return s.days.some(([, secs]) => secs > 0);
		if (t === 'decade') return !!s.topDecade;
		return s.plays > 0;
	});
}

// --- Story deck -----------------------------------------------------------------------------

export type Slide =
	| 'intro'
	| 'first'
	| 'time'
	| 'numbers'
	| 'guess'
	| 'song'
	| 'artist'
	| 'album'
	| 'decade'
	| 'clock'
	| 'type'
	| 'discoveries'
	| 'comparison'
	| 'sources'
	| 'outro';

/** Under this many plays a year is too thin for the guessing game, clock, type and comparison. */
export const THIN_PLAYS = 10;

/** The slides a year has earned, in story order. No plays, no story. */
export function wrappedSlides(s: ListeningStats): Slide[] {
	if (!s.plays) return [];
	const has: [Slide, unknown][] = [
		['intro', true],
		['first', s.firstSong],
		['time', true],
		['numbers', true],
		['guess', s.topSongs.length >= 3 && s.plays >= THIN_PLAYS],
		['song', s.topSongs.length > 0],
		['artist', s.topArtists.length > 0],
		['album', s.topAlbums.length > 0],
		['decade', s.topDecade],
		['clock', s.plays >= THIN_PLAYS && busiest(s.hours)],
		['type', s.plays >= THIN_PLAYS && s.songs > 0],
		['discoveries', s.newSongs > 0 || s.discoveredArtists.length > 0 || s.repeatDay],
		['comparison', s.plays >= THIN_PLAYS && s.prevYearSecs > 0],
		['sources', s.plays > 0],
		['outro', true]
	];
	return has.filter(([, ok]) => ok).map(([s]) => s);
}

/** The card a slide's Share button opens on. The guessing game gives nothing away. */
export function shareTemplate(slide: Slide): CardTemplate | null {
	switch (slide) {
		case 'guess':
			return null;
		case 'intro':
		case 'first':
		case 'time':
		case 'outro':
			return 'cover';
		case 'numbers':
		case 'type':
		case 'discoveries':
		case 'sources':
			return 'numbers';
		case 'song':
		case 'artist':
		case 'album':
			return 'top5';
		case 'decade':
			return 'decade';
		case 'clock':
			return 'heatmap';
		case 'comparison':
			return 'comparison';
	}
}

/** Percent change in listening time against the year before (integer), or null without one. */
export function yearDelta(s: { secs: number; prevYearSecs: number }): number | null {
	return change(s.secs, s.prevYearSecs || null);
}

/** `1990` → `1990s`. */
export function decadeLabel(decade: number): string {
	return `${decade}s`;
}

/** A year's day strip as Sunday-first columns (`null` pads the first and last week). */
export function stripColumns(days: number[], year: number): (number | null)[][] {
	if (!days.length) return [];
	const lead = new Date(year, 0, 1).getDay();
	const cols: (number | null)[][] = [];
	let col: (number | null)[] = Array.from({ length: lead }, () => null);
	for (const d of days) {
		col.push(d ? 1 : 0);
		if (col.length === 7) {
			cols.push(col);
			col = [];
		}
	}
	if (col.length) {
		while (col.length < 7) col.push(null);
		cols.push(col);
	}
	return cols;
}

/** Is `year` the calendar year `now` falls in ("so far" wording). */
export function isCurrentYear(year: number, now = new Date()): boolean {
	return year === now.getFullYear();
}

// --- Caption --------------------------------------------------------------------------------

/** The localized words the caption is built from (see `wrapped.caption_*` in the catalogs). */
export interface CaptionWords {
	heading: (year: number, soFar: boolean) => string;
	minutes: string;
	plays: string;
	songs: string;
	artists: string;
	topArtist: string;
	topSong: string;
	topAlbum: string;
	decade: string;
	streak: string;
	days: string;
	newArtists: string;
	footer: string;
}

/** Plain-text caption for a post: no hashtags, no links, just the year's headline numbers. */
export function buildCaption(
	s: ListeningStats,
	year: number,
	soFar: boolean,
	tag: string,
	w: CaptionWords
): string {
	const num = (n: number) => new Intl.NumberFormat(tag).format(n);
	const minutes = Math.round(s.secs / 60);
	const lines: string[] = [w.heading(year, soFar)];
	lines.push(
		`${num(minutes)} ${w.minutes} · ${num(s.plays)} ${w.plays} · ${num(s.songs)} ${w.songs} · ${num(s.artists)} ${w.artists}`
	);
	const artist = s.topArtists[0];
	if (artist) lines.push(`${w.topArtist}: ${artist.name}`);
	const song = s.topSongs[0];
	if (song) lines.push(`${w.topSong}: ${song.song.title} — ${song.song.artists}`);
	const album = s.topAlbums[0];
	if (album) lines.push(`${w.topAlbum}: ${album.title} — ${album.artist}`);
	if (s.topDecade) lines.push(`${w.decade}: ${decadeLabel(s.topDecade.decade)}`);
	const run = longestRun(s.days);
	if (run > 0) lines.push(`${w.streak}: ${num(run)} ${w.days}`);
	if (s.newArtists > 0) lines.push(`${w.newArtists}: ${num(s.newArtists)}`);
	lines.push(w.footer);
	return lines.join('\n');
}
