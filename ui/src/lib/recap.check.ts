// Self-check for the Recap's calendar (`recap.ts`), run by `pnpm test`:
//
//     node --experimental-strip-types ui/src/lib/recap.check.ts
//
// Prints "ok" and exits 0, or throws on the first broken invariant.
import {
	backToBack,
	biggestDay,
	burst,
	byHour,
	heatWeeks,
	previewAt,
	listenerType,
	longestRun,
	persona,
	recapYear,
	yearWindow
} from './recap.ts';
import {
	CARD_FORMATS,
	CARD_TEMPLATES,
	THIN_PLAYS,
	availableTemplates,
	buildCaption,
	cardFileName,
	decadeLabel,
	isCurrentYear,
	shareTemplate,
	stripColumns,
	wrappedSlides,
	yearDelta,
	type CaptionWords
} from './wrapped.ts';
import type { ListeningStats, SongItem, TopArtist, TopSong } from './api.ts';

function eq<T>(got: T, want: T, what: string): void {
	const [g, w] = [JSON.stringify(got), JSON.stringify(want)];
	if (g !== w) throw new Error(`FAIL: ${what}: got ${g}, want ${w}`);
}

eq(recapYear(new Date(2026, 11, 1)), 2026, 'December looks back on this year');
eq(recapYear(new Date(2027, 0, 31, 23)), 2026, 'January on the year just ended');
eq(recapYear(new Date(2026, 10, 30)), null, 'no Recap in November');

const [since, until] = yearWindow(2026);
eq(new Date(since * 1000).toDateString(), new Date(2026, 0, 1).toDateString(), 'from 1 January');
eq(new Date(until * 1000).toDateString(), new Date(2027, 0, 1).toDateString(), 'to the next one');
eq(new Date(since * 1000).getHours(), 0, 'local midnight');

eq(longestRun([]), 0, 'no days, no streak');
eq(
	longestRun([['2026-02-27', 1], ['2026-02-28', 1], ['2026-03-01', 1], ['2026-03-03', 1]]),
	3,
	'a run across a month end'
);
eq(longestRun([['2026-03-28', 1], ['2026-03-29', 1], ['2026-03-30', 1]]), 3, 'across a clock change');
eq(longestRun([['2026-12-31', 1], ['2027-01-01', 1]]), 2, 'across a year end');

eq(biggestDay([]), null, 'no days');
const big = biggestDay([['2026-05-01', 30], ['2026-05-02', 90], ['2026-05-03', 90]]);
eq([big?.date.getDate(), big?.secs], [2, 90], 'the earlier day wins a tie');

const hours = Array(7 * 24).fill(0);
hours[5 * 24 + 23] = 300; // Friday 23:00
hours[1 * 24 + 2] = 100; // Monday 02:00
hours[3 * 24 + 9] = 200; // Wednesday 09:00
eq(persona(hours)?.part, 'night', 'night runs past midnight');
eq(Math.round((persona(hours)?.share ?? 0) * 100), 67, 'its share of the whole');
eq(persona(Array(168).fill(0)), null, 'nothing heard');
eq([byHour(hours)[23], byHour(hours)[2], byHour(hours).length], [300, 100, 24], 'weekdays folded');

const year = { secs: 1000, plays: 100, songs: 50, topArtistSecs: 100, topSongPlays: 2 };
eq(listenerType({ ...year, topArtistSecs: 300 }), 'loyalist', 'a quarter of the time on one artist');
eq(listenerType({ ...year, topSongPlays: 6 }), 'replayer', 'one song in twenty plays');
eq(listenerType({ ...year, songs: 20 }), 'replayer', 'few songs, many plays each');
eq(listenerType({ ...year, songs: 70 }), 'explorer', 'mostly different songs');
eq(listenerType(year), 'curator', 'a bit of everything');
eq(listenerType({ secs: 0, plays: 0, songs: 0, topArtistSecs: 0, topSongPlays: 0 }), 'curator', 'nothing');

eq(backToBack(3600, '3:45'), 16, 'an hour of a 3:45 song');
eq(backToBack(7200, '1:00:00'), 2, 'hours in the length');
eq([backToBack(3600, null), backToBack(3600, 'live')], [0, 0], 'no length, no count');

eq([previewAt('3:00'), previewAt('1:00'), previewAt(null)], [60, 15, 0], 'a third in, 45 s left');

const star = burst(4, 0.5);
eq(star.split(',').length, 8, 'two corners per spike');
eq(star.startsWith('polygon(50.00% 0.00%'), true, 'the first spike points up');

// The song grid: Sunday-first columns, blanks outside the range, a month named where it starts.
const grid = heatWeeks(
	[['2026-09-29', 2], ['2026-10-01', 5], ['2026-10-14', 1]],
	new Date(2026, 8, 29, 15), // a Tuesday, mid-afternoon: the day counts whole
	new Date(2026, 9, 14, 9)
);
eq(grid.length, 3, 'three weeks touched');
eq(grid[0].days, [null, null, 2, 0, 5, 0, 0], 'the first week opens on Tuesday 29 September');
eq(grid[2].days, [0, 0, 0, 1, null, null, null], 'and the last closes on Wednesday 14 October');
eq(grid[0].month?.getDate(), 1, 'October is named over the week holding its 1st');
eq(grid[1].month, null, 'no name where no month starts');
const march = heatWeeks([], new Date(2026, 2, 1), new Date(2026, 2, 31));
eq(march.flatMap((w) => w.days).filter((n) => n !== null).length, 31, 'every March day once, clock change or not');
eq(heatWeeks([], new Date(2026, 10, 8), new Date(2026, 11, 31))[0].month?.getDate(), 8, 'a first column names its month');
eq(heatWeeks([], new Date(2026, 10, 25), new Date(2026, 11, 31))[0].month, null, 'unless December would sit on it');

// --- SivMusic Wrapped: formats, filenames, slide trimming, caption -----------------------------
eq(CARD_FORMATS.story, { width: 1080, height: 1920 }, 'Story is 9:16');
eq(CARD_FORMATS.post, { width: 1080, height: 1080 }, 'Post is 1:1');
eq(CARD_FORMATS.banner, { width: 1200, height: 675 }, 'Banner is 16:9');
eq(CARD_TEMPLATES.length, 6, 'six card templates');
eq(
	cardFileName('cover', 2026, 'story'),
	'sivmusic-wrapped-2026-cover-story.png',
	'card file naming'
);
eq(
	cardFileName('comparison', 2025, 'banner'),
	'sivmusic-wrapped-2025-comparison-banner.png',
	'every template and format in the name'
);

const song = (id: string): SongItem => ({ video_id: id, title: `Song ${id}`, artists: `Artist ${id}` });
const topSong = (id: string, plays: number): TopSong => ({ song: song(id), plays, secs: plays * 180 });
const artist: TopArtist = { name: 'Artist a', id: 'UCa', thumbnail: null, plays: 10, secs: 1800 };
const stats = (over: Partial<ListeningStats> = {}): ListeningStats => {
	const hours = Array(168).fill(0);
	hours[30] = 600;
	return {
		secs: 6000,
		prevSecs: 3000,
		prevYearSecs: 5000,
		plays: 20,
		songs: 8,
		newSongs: 2,
		newArtists: 1,
		artists: 3,
		days: [
			['2026-01-02', 600],
			['2026-01-03', 300]
		],
		hours,
		topSongs: [topSong('a', 8), topSong('b', 6), topSong('c', 4)],
		topArtists: [artist],
		topAlbums: [{ id: 'MPRE1', title: 'Album', artist: 'Artist a', thumbnail: null, plays: 5, secs: 900 }],
		firstSong: { song: song('a'), at: 100 },
		lastSong: { song: song('b'), at: 200 },
		discoveredArtists: [artist],
		discoveredSongs: [topSong('a', 8)],
		topDecade: { decade: 1990, secs: 3000, plays: 10 },
		topArtistShare: 0.5,
		repeatDay: { date: '2026-01-02', song: song('a'), plays: 5 },
		sourceSplit: {
			streamed: { secs: 4000, plays: 14 },
			local: { secs: 1000, plays: 3 },
			downloaded: { secs: 1000, plays: 3 }
		},
		firstAt: 100,
		streak: 2,
		bestStreak: 2,
		...over
	};
};

eq(wrappedSlides(stats({ plays: 0 })), [], 'no plays, no story');
const full = wrappedSlides(stats());
eq(full[0], 'intro', 'opens on the intro');
eq(full[full.length - 1], 'outro', 'closes on the outro');
eq(full.includes('numbers'), true, 'year in numbers');
eq(full.includes('decade'), true, 'decade slide when there is a top decade');
eq(full.includes('comparison'), true, 'comparison with a previous year');
eq(full.includes('discoveries'), true, 'discoveries with new songs or repeat day');
eq(full.includes('sources'), true, 'source split always with plays');

const thin = wrappedSlides(
	stats({
		plays: THIN_PLAYS - 1,
		topSongs: [topSong('a', 5), topSong('b', 4)],
		prevYearSecs: 0,
		hours: Array(168).fill(0)
	})
);
eq(thin.includes('guess'), false, 'guess needs 3 top songs and 10 plays');
eq(thin.includes('clock'), false, 'clock trimmed under 10 plays');
eq(thin.includes('type'), false, 'type trimmed under 10 plays');
eq(thin.includes('comparison'), false, 'comparison trimmed without a previous year');
eq(thin.includes('song'), true, 'the song slide stays on thin data');
eq(thin.includes('intro'), true, 'intro stays on thin data');

eq(
	wrappedSlides(stats({ prevYearSecs: 0 })).includes('comparison'),
	false,
	'no comparison against zero last year'
);
eq(
	wrappedSlides(stats({ topDecade: null })).includes('decade'),
	false,
	'no decade slide without release years'
);
eq(
	wrappedSlides(stats({ newSongs: 0, discoveredArtists: [], discoveredSongs: [], repeatDay: null })).includes(
		'discoveries'
	),
	false,
	'no discoveries slide without discovery data'
);

eq(shareTemplate('guess'), null, 'the guessing game has nothing to share');
eq(shareTemplate('song'), 'top5', 'song slide shares the top 5 card');
eq(shareTemplate('clock'), 'heatmap', 'clock slide shares the heatmap card');
eq(shareTemplate('comparison'), 'comparison', 'comparison slide shares the comparison card');
eq(shareTemplate('decade'), 'decade', 'decade slide shares the decade card');
eq(availableTemplates(stats({ topDecade: null, days: [] })), ['cover', 'numbers', 'top5', 'comparison'], 'only templates with data');

eq(yearDelta(stats({ secs: 6000, prevYearSecs: 5000 })), 20, 'up a fifth year over year');
eq(yearDelta(stats({ secs: 5000, prevYearSecs: 5000 })), 0, 'flat year over year');
eq(yearDelta(stats({ secs: 5000, prevYearSecs: 0 })), null, 'nothing to compare with');
eq(decadeLabel(1990), '1990s', 'decade label');
eq(isCurrentYear(2026, new Date(2026, 5, 1)), true, 'current year');
eq(isCurrentYear(2025, new Date(2026, 5, 1)), false, 'past year');

const cols = stripColumns([1, 0, 1, 1], 2026); // 1 Jan 2026 is a Thursday (4 leading blanks)
eq(cols[0], [null, null, null, null, 1, 0, 1], 'the strip opens on the weekday of 1 January');
eq(cols[1], [1, null, null, null, null, null, null], 'and closes on a padded week');
eq(stripColumns([], 2026), [], 'no days, no strip');

const words: CaptionWords = {
	heading: (y, soFar) => `My ${y} SivMusic Wrapped${soFar ? ' — so far' : ''}`,
	minutes: 'minutes',
	plays: 'plays',
	songs: 'songs',
	artists: 'artists',
	topArtist: 'Top artist',
	topSong: 'Top song',
	topAlbum: 'Top album',
	decade: 'Top decade',
	streak: 'Longest streak',
	days: 'days',
	newArtists: 'New artists',
	footer: 'SivMusic'
};
const caption = buildCaption(stats(), 2026, true, 'en', words);
eq(caption.split('\n')[0], 'My 2026 SivMusic Wrapped — so far', 'caption heading carries so-far wording');
eq(caption.includes('100 minutes · 20 plays'), true, 'caption headline numbers');
eq(caption.includes('Top artist: Artist a'), true, 'caption names the top artist');
eq(caption.includes('Top decade: 1990s'), true, 'caption names the top decade');
eq(caption.includes('#'), false, 'caption is hashtag-free plain text');
const bare = buildCaption(stats({ topArtists: [], topSongs: [], topAlbums: [], topDecade: null, days: [], newArtists: 0 }), 2025, false, 'en', words);
eq(bare.includes('Top artist'), false, 'missing rows are left out of the caption');
eq(bare.split('\n')[0], 'My 2025 SivMusic Wrapped', 'finished year has no so-far wording');

console.log('ok');
