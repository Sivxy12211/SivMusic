// Everything the share cards print, gathered once from a year's stats and the UI's language.
// `recapcard.ts` only draws; this decides the words and numbers for each of the six templates.
import type { ListeningStats } from '$lib/api';
import type { CardData } from '$lib/recapcard';
import { currentLocale, t } from '$lib/i18n.svelte';
import { thumb } from '$lib/thumb';
import { dayKey, listened, tagOf } from '$lib/stats';
import { longestRun, yearWindow } from '$lib/recap';
import { decadeLabel, yearDelta } from '$lib/wrapped';
import { formatters } from './kit';

/** One entry per local day of the year, 1 with a play, 0 without; ends today while in progress. */
export function yearStrip(s: ListeningStats, year: number, soFar: boolean): number[] {
	const played = new Set(s.days.filter(([, secs]) => secs > 0).map(([k]) => k));
	const [start, end] = yearWindow(year);
	const last = soFar ? Math.min(Date.now(), end * 1000 - 1) : end * 1000 - 1;
	const at = new Date(start * 1000);
	const stop = new Date(last);
	const out: number[] = [];
	while (at <= stop) {
		out.push(played.has(dayKey(at)) ? 1 : 0);
		at.setDate(at.getDate() + 1);
	}
	return out;
}

export function buildCardData(
	s: ListeningStats,
	year: number,
	soFar: boolean,
	badge?: string
): CardData {
	const tag = tagOf(currentLocale.id);
	const k = formatters(tag);
	const minutes = k.num.format(Math.round(s.secs / 60));
	const heading = soFar
		? t('wrapped.heading_so_far', { year })
		: t('wrapped.heading', { year });
	const top = s.topSongs[0]?.song;
	const cover = top?.thumbnail ? thumb(top.thumbnail, 544) : undefined;
	const strip = yearStrip(s, year, soFar);
	const run = longestRun(s.days);
	const d = s.topDecade;
	const delta = yearDelta(s);
	const prev = year - 1;
	return {
		heading,
		badge,
		footer: t('wrapped.card_footer'),
		cover: {
			songLabel: t('recap.card_song'),
			song: { title: top?.title ?? '', artist: top?.artists ?? '', cover },
			minutes,
			minutesLabel: t('recap.card_minutes'),
			topArtistsLabel: t('stats.top_artists'),
			topSongsLabel: t('stats.top_songs'),
			artists: s.topArtists.slice(0, 5).map((a) => a.name),
			songs: s.topSongs.slice(0, 5).map((x) => x.song.title)
		},
		numbers: {
			minutes,
			minutesLabel: t('recap.card_minutes'),
			stats: [
				{ value: k.num.format(s.plays), label: t('wrapped.caption_plays') },
				{ value: k.num.format(s.songs), label: t('wrapped.caption_songs') },
				{ value: k.num.format(s.artists), label: t('wrapped.caption_artists') },
				{ value: k.num.format(s.days.length), label: t('recap.active_days') },
				{ value: k.num.format(s.newSongs), label: t('wrapped.stat_new_songs') },
				{ value: k.num.format(s.newArtists), label: t('wrapped.stat_new_artists') }
			]
		},
		top5: {
			kicker: t('recap.song_kicker'),
			song: { title: top?.title ?? '', artist: top?.artists ?? '', cover },
			songsLabel: t('stats.top_songs'),
			artistsLabel: t('stats.top_artists'),
			songs: s.topSongs.slice(0, 5).map((x) => ({ title: x.song.title, artist: x.song.artists })),
			artists: s.topArtists
				.slice(0, 5)
				.map((a) => ({ name: a.name, detail: listened(a.secs, tag) }))
		},
		heatmap: {
			big: k.num.format(s.days.length),
			bigLabel: t('recap.active_days'),
			streak: run > 0 ? t('wrapped.heat_streak', { days: k.long('day', run) }) : '',
			days: strip,
			legend: t('wrapped.heat_legend', { year })
		},
		decade: {
			kicker: t('wrapped.decade_kicker'),
			label: d ? decadeLabel(d.decade) : '',
			secs: d ? listened(d.secs, tag) : '',
			plays: d ? t('wrapped.decade_plays', { plays: k.num.format(d.plays) }) : '',
			note:
				d && s.secs
					? t('wrapped.decade_share', { percent: k.percent.format(d.secs / s.secs) })
					: undefined
		},
		comparison: {
			kicker: t('wrapped.comparison_kicker', { year: prev }),
			thisYear: {
				label: String(year),
				secs: s.secs,
				text: listened(s.secs, tag)
			},
			lastYear: {
				label: String(prev),
				secs: s.prevYearSecs,
				text: listened(s.prevYearSecs, tag)
			},
			delta: k.signed.format((delta ?? 0) / 100),
			deltaLabel: t('wrapped.comparison_vs', { year: prev })
		}
	};
}
