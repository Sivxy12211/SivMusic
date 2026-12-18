//! Listening stats (#396): the stats page's numbers, shaped from what [`Db::listening`] reads.
//! Worked out on every visit rather than kept up to date as songs play: a year of heavy listening is
//! tens of thousands of rows, which SQLite groups in a few milliseconds.
//!
//! [`Db::listening`]: crate::db::Db::listening

use std::collections::{HashMap, HashSet};

use innertube::SongItem;
use serde::Serialize;

use crate::db::Listening;
use crate::local;

/// Past this length a video is a stream, a VOD, a podcast episode or an hour-long mix, not a song.
/// It still counts as time listened, but never as a song, an artist or an album: an evening of a
/// streamer's VODs made the streamer a top artist, and a podcast's byline ("Sep 14") another.
/// Audio tracks and files are songs at any length (an album's twenty-minute closer is one).
const LONGEST_VIDEO_SONG_SECS: i64 = 15 * 60;

/// How much of each top list the page shows.
pub const TOP_SONGS: usize = 10;
const TOP_ARTISTS: usize = 8;
const TOP_ALBUMS: usize = 6;
/// How many new artists and new songs the Wrapped slide lists.
const TOP_DISCOVERIES: usize = 5;

#[derive(Debug, Default, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Stats {
    /// Seconds heard in the window.
    pub secs: i64,
    /// The same, for the window of the same length just before it. `None` for all time, which has
    /// nothing before it.
    pub prev_secs: Option<i64>,
    /// Seconds heard in the full local calendar year before the window's first year.
    pub prev_year_secs: i64,
    pub plays: i64,
    pub songs: i64,
    /// Songs played for the first time ever in the window.
    pub new_songs: i64,
    pub artists: i64,
    /// Seconds per local day (`2026-10-17`), oldest first, days with nothing left out.
    pub days: Vec<(String, i64)>,
    /// Seconds per local weekday (0 = Sunday) and hour: `hours[day * 24 + hour]`.
    pub hours: Vec<i64>,
    pub top_songs: Vec<TopSong>,
    pub top_artists: Vec<TopArtist>,
    pub top_albums: Vec<TopAlbum>,
    /// The first song heard in the window, and when. The Recap opens on it.
    pub first_song: Option<FirstSong>,
    /// The oldest play on record. `None` means nothing has been recorded at all.
    pub first_at: Option<i64>,
    /// Days in a row with a play, up to today (or yesterday: today isn't over), and the longest
    /// run ever. Whole history, whatever the window.
    pub streak: i64,
    pub best_streak: i64,
    /// The last song heard in the window, and when. The Wrapped's bookends slide closes on it.
    pub last_song: Option<FirstSong>,
    /// Artists heard for the first time ever in the window.
    pub new_artists: i64,
    /// The most-heard artists first played in the window, and the most-played new songs.
    pub discovered_artists: Vec<TopArtist>,
    pub discovered_songs: Vec<TopSong>,
    /// The release decade most heard in the window, from `SongItem.year`.
    pub top_decade: Option<TopDecade>,
    /// Share (0..=1) of the window's song seconds credited to the #1 artist.
    pub top_artist_share: f64,
    /// The most plays of one song in one local day inside the window.
    pub repeat_day: Option<RepeatDay>,
    /// Seconds and plays by where the audio came from.
    pub source_split: SourceSplit,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TopSong {
    pub song: SongItem,
    pub plays: i64,
    pub secs: i64,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TopDecade {
    pub decade: i64,
    pub secs: i64,
    pub plays: i64,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct RepeatDay {
    /// Local date (`2026-03-01`).
    pub date: String,
    pub song: SongItem,
    pub plays: i64,
}

#[derive(Debug, Default, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SourceSplit {
    pub streamed: SourceCount,
    pub local: SourceCount,
    pub downloaded: SourceCount,
}

#[derive(Debug, Default, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SourceCount {
    pub secs: i64,
    pub plays: i64,
}

/// One year on the Wrapped hub.
#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct WrappedYear {
    pub year: i64,
    pub secs: i64,
    pub plays: i64,
    pub active_days: i64,
    pub best_streak: i64,
    /// One byte per local day of the year (`1` with a play, `0` without), Jan 1 first. A year in
    /// progress stops at today.
    pub days: Vec<u8>,
    /// True for the local year `now` falls in.
    pub current: bool,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct FirstSong {
    pub song: SongItem,
    /// Unix secs.
    pub at: i64,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TopArtist {
    pub name: String,
    /// Their channel (`UC…`), or a local artist's page (`LOCALARTIST:…`). `None` when neither.
    pub id: Option<String>,
    /// The cover of their most-heard song in the window, for when there's no photo to show.
    pub thumbnail: Option<String>,
    pub plays: i64,
    pub secs: i64,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TopAlbum {
    pub id: String,
    pub title: String,
    pub artist: String,
    pub thumbnail: Option<String>,
    pub plays: i64,
    pub secs: i64,
}

/// `all_time`: the window reaches back past the first play, so there's no previous one to compare.
/// `top_songs`: how many top songs to keep (the Recap saves more of them as a playlist).
pub fn shape(raw: Listening, all_time: bool, top_songs: usize) -> Stats {
    let since = raw.since;
    let first_song = raw.first.into_iter().find_map(|(json, at)| {
        let song: SongItem = serde_json::from_str(&json).ok()?;
        recap_song(&song).then_some(FirstSong { song, at })
    });
    let last_song = raw.last.iter().find_map(|(json, at)| {
        let song: SongItem = serde_json::from_str(json).ok()?;
        recap_song(&song).then_some(FirstSong { song, at: *at })
    });
    let repeat_day = raw.repeated.iter().find_map(|(json, date, plays)| {
        let song: SongItem = serde_json::from_str(json).ok()?;
        recap_song(&song).then(|| RepeatDay { date: date.clone(), song, plays: *plays })
    });
    let mut parsed = parse(raw.songs);
    let secs = parsed.iter().map(|(s, _)| s.secs).sum();
    let plays = parsed.iter().map(|(s, _)| s.plays).sum();
    let source_split = tally_sources(&parsed, &raw.offline);
    parsed.retain(|(s, _)| is_song(&s.song));
    let new_songs = parsed.iter().filter(|(_, first)| *first >= since).count() as i64;

    // Discoveries: songs and artists whose first-ever play falls inside the window. Every artist
    // heard before the window opened is already known, whatever they're credited on then.
    let prior: HashSet<String> = raw
        .prior
        .iter()
        .filter_map(|json| serde_json::from_str::<SongItem>(json).ok())
        .filter(is_song)
        .flat_map(|s| credits(&s))
        .flat_map(artist_keys)
        .collect();
    let mut new_artists: Vec<TopArtist> = Vec::new();
    let mut new_index: HashMap<String, usize> = HashMap::new();
    let mut discovered_songs: Vec<TopSong> = Vec::new();
    for (s, first) in &parsed {
        if *first < since {
            continue;
        }
        discovered_songs.push(s.clone());
        for (id, name) in credits(&s.song) {
            let keys = artist_keys((id.clone(), name.clone()));
            if keys.iter().any(|k| prior.contains(k)) {
                continue;
            }
            let known = keys.iter().find_map(|k| new_index.get(k).copied());
            let i = match known {
                Some(i) => i,
                None => {
                    new_artists.push(TopArtist {
                        name: name.clone(),
                        id: None,
                        thumbnail: s.song.thumbnail.clone(),
                        plays: 0,
                        secs: 0,
                    });
                    new_artists.len() - 1
                }
            };
            let a = &mut new_artists[i];
            a.plays += s.plays;
            a.secs += s.secs;
            if a.id.is_none() {
                a.id = id;
            }
            for k in keys {
                new_index.entry(k).or_insert(i);
            }
            if let Some(id) = &a.id {
                new_index.entry(id.clone()).or_insert(i);
            }
        }
    }
    let new_artist_count = new_artists.len() as i64;
    new_artists.sort_by(|a, b| b.secs.cmp(&a.secs).then(b.plays.cmp(&a.plays)));
    new_artists.truncate(TOP_DISCOVERIES);
    discovered_songs.sort_by(|a, b| b.plays.cmp(&a.plays).then(b.secs.cmp(&a.secs)));
    discovered_songs.truncate(TOP_DISCOVERIES);

    let mut songs: Vec<TopSong> = parsed.into_iter().map(|(s, _)| s).collect();
    // Most heard first, so each artist and album takes its picture from the song heard most.
    songs.sort_by(|a, b| b.secs.cmp(&a.secs).then(b.plays.cmp(&a.plays)));
    let top_decade = top_decade(&songs);

    let mut artists = tally_artists(&songs);
    let mut albums: HashMap<&str, TopAlbum> = HashMap::new();
    for s in &songs {
        // ponytail: only albums YouTube links. A local file has no album id on its row (see
        // `local::to_song`), so a library of files has no top albums. Rebuild its `LOCALALBUM:`
        // key from the stored track if that is ever missed.
        if let (Some(id), Some(title)) = (s.song.album_id.as_deref(), s.song.album.as_ref()) {
            let al = albums.entry(id).or_insert_with(|| TopAlbum {
                id: id.to_owned(),
                title: title.clone(),
                artist: credits(&s.song).into_iter().next().map(|(_, n)| n).unwrap_or_default(),
                thumbnail: s.song.thumbnail.clone(),
                plays: 0,
                secs: 0,
            });
            al.plays += s.plays;
            al.secs += s.secs;
        }
    }

    let mut hours = vec![0; 7 * 24];
    for (day, hour, secs) in raw.hours {
        if let Some(slot) = usize::try_from(day * 24 + hour).ok().and_then(|i| hours.get_mut(i)) {
            *slot = secs;
        }
    }
    let (streak, best_streak) = streaks(&raw.day_numbers, raw.today);
    let artist_count = artists.len() as i64;
    artists.sort_by(|a, b| b.secs.cmp(&a.secs).then(b.plays.cmp(&a.plays)));
    let song_secs: i64 = songs.iter().map(|s| s.secs).sum();
    let top_artist_share = match artists.first() {
        Some(top) if song_secs > 0 => top.secs as f64 / song_secs as f64,
        _ => 0.0,
    };
    artists.truncate(TOP_ARTISTS);
    let mut albums: Vec<TopAlbum> = albums.into_values().collect();
    albums.sort_by(|a, b| b.secs.cmp(&a.secs).then(b.plays.cmp(&a.plays)));
    albums.truncate(TOP_ALBUMS);

    let stats = Stats {
        secs,
        prev_secs: (!all_time).then_some(raw.prev_secs),
        prev_year_secs: raw.prev_year_secs,
        plays,
        songs: songs.len() as i64,
        new_songs,
        artists: artist_count,
        days: raw.days,
        hours,
        top_songs: Vec::new(),
        top_artists: artists,
        top_albums: albums,
        first_song,
        first_at: raw.first_at,
        streak,
        best_streak,
        last_song,
        new_artists: new_artist_count,
        discovered_artists: new_artists,
        discovered_songs,
        top_decade,
        top_artist_share,
        repeat_day,
        source_split,
    };
    // Songs rank by plays, the way a chart counts them; artists and albums by time heard, so an
    // album of long tracks isn't beaten by a pile of short ones.
    songs.sort_by(|a, b| b.plays.cmp(&a.plays).then(b.secs.cmp(&a.secs)));
    songs.truncate(top_songs);
    Stats { top_songs: songs, ..stats }
}

/// Home's Familiar Artists (#497): the `n` most played artists in `songs` (the rows of
/// [`Listening::songs`]), counted exactly as the stats page counts them. Home used to keep a tally
/// of its own, bumped as each song started, so skips and every launch counted there and not here.
pub fn top_artists(songs: Vec<(String, i64, i64, i64)>, n: usize) -> Vec<TopArtist> {
    let mut songs: Vec<TopSong> =
        parse(songs).into_iter().map(|(s, _)| s).filter(|s| is_song(&s.song)).collect();
    songs.sort_by(|a, b| b.secs.cmp(&a.secs).then(b.plays.cmp(&a.plays)));
    let mut artists = tally_artists(&songs);
    // By plays, where the stats page goes by time: a poster shows only its play count.
    artists.sort_by(|a, b| b.plays.cmp(&a.plays).then(b.secs.cmp(&a.secs)));
    artists.truncate(n);
    artists
}

/// The Recap's soundtrack for a part of the day: the first `n` rows of [`Db::hour_songs`] that
/// parse and are songs (a stream or a podcast heard at night is not a night song).
///
/// [`Db::hour_songs`]: crate::db::Db::hour_songs
pub fn hour_songs(rows: Vec<(String, i64, i64)>, n: usize) -> Vec<TopSong> {
    rows.into_iter()
        .filter_map(|(json, plays, secs)| {
            Some(TopSong { song: serde_json::from_str(&json).ok()?, plays, secs })
        })
        .filter(|s| recap_song(&s.song))
        .take(n)
        .collect()
}

/// The rows whose song still parses, each with its first play ever.
fn parse(rows: Vec<(String, i64, i64, i64)>) -> Vec<(TopSong, i64)> {
    rows.into_iter()
        .filter_map(|(json, plays, secs, first)| {
            Some((TopSong { song: serde_json::from_str(&json).ok()?, plays, secs }, first))
        })
        .collect()
}

/// Every artist credited on `songs`. One row per lowercased name, so the same artist from a YouTube
/// song and from a file is one row, and per id, so a channel credited under two names (a renamed
/// or localized credit) is one too. `songs` come most heard first: each artist takes its picture
/// from the first.
fn tally_artists(songs: &[TopSong]) -> Vec<TopArtist> {
    let mut out: Vec<TopArtist> = Vec::new();
    // Names lowercased, ids as they are: a lowercased name can't pass for a `UC…` id.
    let mut row: HashMap<String, usize> = HashMap::new();
    for s in songs {
        for (id, name) in credits(&s.song) {
            let key = name.to_lowercase();
            let i = match id.as_ref().and_then(|id| row.get(id)).or_else(|| row.get(&key)) {
                Some(&i) => i,
                None => {
                    out.push(TopArtist {
                        name,
                        id: None,
                        thumbnail: s.song.thumbnail.clone(),
                        plays: 0,
                        secs: 0,
                    });
                    out.len() - 1
                }
            };
            let a = &mut out[i];
            a.plays += s.plays;
            a.secs += s.secs;
            if a.id.is_none() {
                a.id = id;
            }
            row.insert(key, i);
            if let Some(id) = &a.id {
                row.insert(id.clone(), i);
            }
        }
    }
    out
}

/// Whether a play counts as a song. See [`LONGEST_VIDEO_SONG_SECS`]. A video of unknown length is
/// given the benefit of the doubt.
fn is_song(s: &SongItem) -> bool {
    !s.is_video
        || crate::state::parse_duration_ms(s.duration.as_deref()) <= LONGEST_VIDEO_SONG_SECS * 1000
}

/// A song the Recap may feature on its own: a song, and not a podcast episode, which a short
/// audio-only one would otherwise pass for.
fn recap_song(s: &SongItem) -> bool {
    is_song(s) && !s.is_episode
}

/// Who a song counts toward: every artist its credit links (a collab counts for each of them), or
/// else the lead name of the plain credit, pointed at a local file's artist page where it is one.
pub(crate) fn credits(s: &SongItem) -> Vec<(Option<String>, String)> {
    let linked: Vec<_> = s
        .artist_runs
        .iter()
        .filter_map(|r| Some((Some(r.id.clone()?), r.text.trim().to_owned())))
        .collect();
    if !linked.is_empty() {
        return linked;
    }
    let name = local::primary_artist(&s.artists);
    if name.is_empty() || name == local::UNKNOWN_ARTIST {
        return Vec::new();
    }
    let id = if local::is_local_song(&s.video_id) {
        Some(format!("{}{name}", local::ARTIST_PREFIX))
    } else {
        s.artist_id.clone()
    };
    vec![(id, name.to_owned())]
}

/// `(current, longest)` run of consecutive days in `days` (ascending day numbers). The current run
/// survives until a whole day passes without a play: today isn't over until midnight.
fn streaks(days: &[i64], today: i64) -> (i64, i64) {
    let (mut run, mut best, mut last) = (0, 0, None);
    for &d in days {
        run = if last == Some(d - 1) { run + 1 } else { 1 };
        best = best.max(run);
        last = Some(d);
    }
    let current = if last.is_some_and(|d| d >= today - 1) { run } else { 0 };
    (current, best)
}

/// The keys an artist credit is known by: lowercased name, plus channel/page id when linked.
fn artist_keys((id, name): (Option<String>, String)) -> Vec<String> {
    let mut keys = vec![name.to_lowercase()];
    if let Some(id) = id {
        keys.push(id);
    }
    keys
}

/// Seconds and plays by where the audio came from: a local file, a downloaded copy, or streamed.
fn tally_sources(parsed: &[(TopSong, i64)], offline: &[String]) -> SourceSplit {
    let offline: HashSet<&str> = offline.iter().map(String::as_str).collect();
    let mut split = SourceSplit::default();
    for (s, _) in parsed {
        let id = s.song.video_id.as_str();
        let slot = if local::is_local_song(id) {
            &mut split.local
        } else if offline.contains(id) {
            &mut split.downloaded
        } else {
            &mut split.streamed
        };
        slot.secs += s.secs;
        slot.plays += s.plays;
    }
    split
}

/// The release decade with the most time heard in `songs`, from each song's `year`.
fn top_decade(songs: &[TopSong]) -> Option<TopDecade> {
    let mut decades: HashMap<i64, (i64, i64)> = HashMap::new();
    for s in songs {
        let Some(year) = s.song.year.as_deref().and_then(|y| y.trim().parse::<i64>().ok()) else {
            continue;
        };
        if !(1900..=2100).contains(&year) {
            continue;
        }
        let row = decades.entry(year / 10 * 10).or_default();
        row.0 += s.secs;
        row.1 += s.plays;
    }
    decades
        .into_iter()
        .map(|(decade, (secs, plays))| TopDecade { decade, secs, plays })
        .max_by(|a, b| {
            a.secs.cmp(&b.secs).then(a.plays.cmp(&b.plays)).then(a.decade.cmp(&b.decade))
        })
}

fn days_in_year(year: i64) -> i64 {
    if (year % 4 == 0 && year % 100 != 0) || year % 400 == 0 {
        366
    } else {
        365
    }
}

/// The Wrapped hub's year list from per-day rows `(year, day of year, secs, plays)`: every year
/// from the first listen to `today_year`, newest first, gap years left in as empty cards. Empty
/// history gives an empty list. `today_year`/`today_doy` are local and only shape the current
/// year's strip (cut at today) and `current` flag.
pub fn wrapped_years(
    raw: Vec<(i64, i64, i64, i64)>,
    today_year: i64,
    today_doy: i64,
) -> Vec<WrappedYear> {
    if raw.is_empty() {
        return Vec::new();
    }
    let first_year = raw.iter().map(|r| r.0).min().unwrap_or(today_year);
    let last_year = raw.iter().map(|r| r.0).max().unwrap_or(today_year).max(today_year);
    let mut by_year: HashMap<i64, Vec<(i64, i64, i64)>> = HashMap::new();
    for (year, doy, secs, plays) in raw {
        by_year.entry(year).or_default().push((doy, secs, plays));
    }
    let mut out = Vec::new();
    for year in (first_year..=last_year).rev() {
        let current = year == today_year;
        let strip_len = if current {
            today_doy.clamp(1, days_in_year(year)) as usize
        } else {
            days_in_year(year) as usize
        };
        let mut days_raw = by_year.remove(&year).unwrap_or_default();
        days_raw.sort_by_key(|d| d.0);
        let secs = days_raw.iter().map(|d| d.1).sum();
        let plays = days_raw.iter().map(|d| d.2).sum();
        let (mut best, mut run, mut prev) = (0i64, 0i64, None);
        let mut days = vec![0u8; strip_len];
        let mut active_days = 0i64;
        for (doy, _, _) in &days_raw {
            if *doy < 1 || *doy > strip_len as i64 {
                continue;
            }
            active_days += 1;
            run = if prev == Some(*doy - 1) { run + 1 } else { 1 };
            best = best.max(run);
            prev = Some(*doy);
            days[*doy as usize - 1] = 1;
        }
        out.push(WrappedYear {
            year,
            secs,
            plays,
            active_days,
            best_streak: best,
            days,
            current,
        });
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use innertube::models::metadata::ArtistRun;

    fn song(id: &str, artists: &str, runs: &[(&str, Option<&str>)]) -> String {
        serde_json::to_string(&SongItem {
            video_id: id.into(),
            title: id.into(),
            artists: artists.into(),
            artist_runs: runs
                .iter()
                .map(|(t, id)| ArtistRun { text: (*t).into(), id: id.map(Into::into) })
                .collect(),
            // Like `local::to_song`: a file names its album but links none.
            album: Some("Album".into()),
            album_id: (!local::is_local_song(id)).then(|| "MPREalbum".into()),
            ..Default::default()
        })
        .unwrap()
    }

    #[test]
    fn a_collab_counts_for_each_artist_and_a_file_for_its_lead() {
        let raw = Listening {
            since: 100,
            songs: vec![
                (
                    song("a", "X & Y", &[("X", Some("UCx")), (" & ", None), ("Y", Some("UCy"))]),
                    2,
                    400,
                    50,
                ),
                (song("b", "X", &[("X", Some("UCx"))]), 5, 100, 100),
                (song("LOCAL:/m/c.mp3", "x feat. Z", &[]), 1, 50, 150),
                (song("LOCAL:/m/d.mp3", local::UNKNOWN_ARTIST, &[]), 1, 999, 150),
                ("not a song".into(), 9, 9, 150),
            ],
            ..Default::default()
        };
        let s = shape(raw, false, TOP_SONGS);
        assert_eq!((s.plays, s.secs, s.songs), (9, 1549, 4), "the unreadable row is skipped");
        assert_eq!(s.new_songs, 3, "first played at or after `since`");
        let x = &s.top_artists[0];
        assert_eq!((x.name.as_str(), x.id.as_deref()), ("X", Some("UCx")));
        assert_eq!((x.plays, x.secs), (8, 550), "a, b and the file (same name, any case)");
        assert_eq!(s.top_artists[1].name, "Y");
        assert_eq!(s.artists, 2, "\"Unknown artist\" is nobody");
        assert_eq!(s.top_songs[0].song.video_id, "b", "songs rank by plays");
        assert_eq!(s.top_albums[0].secs, 500, "only the two linked songs: files have no album id");
        assert_eq!(s.prev_secs, Some(0));
        assert_eq!(shape(Listening::default(), true, TOP_SONGS).prev_secs, None);
    }

    /// Home's posters (#497) rank by plays and carry the stats page's counts, collabs included.
    #[test]
    fn familiar_artists_rank_by_plays() {
        let songs = vec![
            (
                song("a", "X & Y", &[("X", Some("UCx")), (" & ", None), ("Y", Some("UCy"))]),
                2,
                900,
                0,
            ),
            (song("b", "Y", &[("Y", Some("UCy"))]), 5, 100, 0),
            ("not a song".into(), 9, 9, 0),
        ];
        let top: Vec<_> =
            top_artists(songs.clone(), 5).into_iter().map(|a| (a.name, a.plays)).collect();
        assert_eq!(top, [("Y".to_owned(), 7), ("X".to_owned(), 2)], "X has the time, Y the plays");
        assert_eq!(top_artists(songs, 1).len(), 1, "capped at n");

        let renamed = vec![
            (song("c", "Ye", &[("Ye", Some("UCk"))]), 3, 30, 0),
            (song("d", "Kanye West", &[("Kanye West", Some("UCk"))]), 2, 20, 0),
        ];
        let top = top_artists(renamed, 5);
        assert_eq!((top.len(), top[0].plays), (1, 5), "one channel under two names is one artist");
    }

    /// A streamer's VODs and a podcast episode are listening time, not songs or artists.
    #[test]
    fn a_long_video_is_time_listened_but_not_a_song() {
        let item = |id: &str, artist: &str, video: bool, duration: &str| {
            serde_json::to_string(&SongItem {
                video_id: id.into(),
                artists: artist.into(),
                artist_runs: vec![ArtistRun { text: artist.into(), id: Some(format!("UC{id}")) }],
                is_video: video,
                duration: Some(duration.into()),
                ..Default::default()
            })
            .unwrap()
        };
        let raw = Listening {
            first: vec![
                (item("vod", "erobb221 unmuted VODs", true, "3:12:40"), 10),
                ("not a song".into(), 15),
                (item("closer", "Prog", false, "21:40"), 20),
            ],
            songs: vec![
                (item("vod", "erobb221 unmuted VODs", true, "3:12:40"), 3, 30_000, 0),
                (item("pod", "Sep 14", true, "58:02"), 1, 3_000, 0),
                (item("mv", "Band", true, "4:31"), 2, 500, 0),
                (item("closer", "Prog", false, "21:40"), 1, 1_300, 0),
            ],
            ..Default::default()
        };
        let s = shape(raw, false, TOP_SONGS);
        assert_eq!((s.plays, s.secs), (7, 34_800), "every second still counts");
        let names: Vec<_> = s.top_artists.iter().map(|a| a.name.as_str()).collect();
        assert_eq!(names, ["Prog", "Band"], "a music video and a long audio track do count");
        assert_eq!((s.songs, s.artists, s.top_songs.len()), (2, 2, 2));
        let first = s.first_song.expect("a first song");
        assert_eq!(
            (first.song.video_id.as_str(), first.at),
            ("closer", 20),
            "the VOD is passed over"
        );
    }

    #[test]
    fn a_streak_lives_until_a_whole_day_is_missed() {
        assert_eq!(streaks(&[], 100), (0, 0));
        assert_eq!(streaks(&[1, 2, 3, 10, 11], 11), (2, 3), "today counts");
        assert_eq!(streaks(&[1, 2, 3, 10, 11], 12), (2, 3), "today hasn't been played yet");
        assert_eq!(streaks(&[1, 2, 3, 10, 11], 13), (0, 3), "yesterday was missed");
    }

    #[test]
    fn hours_land_in_their_weekday_row() {
        let s = shape(
            Listening { hours: vec![(0, 0, 5), (6, 23, 7), (9, 0, 1)], ..Default::default() },
            true,
            TOP_SONGS,
        );
        assert_eq!((s.hours[0], s.hours[6 * 24 + 23], s.hours.len()), (5, 7, 168));
    }

    fn track(id: &str, artist: &str, channel: Option<&str>, year: Option<&str>) -> String {
        serde_json::to_string(&SongItem {
            video_id: id.into(),
            title: id.into(),
            artists: artist.into(),
            artist_runs: channel
                .map(|c| vec![ArtistRun { text: artist.into(), id: Some(c.into()) }])
                .unwrap_or_default(),
            year: year.map(Into::into),
            ..Default::default()
        })
        .unwrap()
    }

    /// The Wrapped insights from synthetic listens: bookends, discoveries, decade, loyalty,
    /// repeat day, source split and the previous year's total.
    #[test]
    fn wrapped_insights_from_synthetic_listens() {
        let raw = Listening {
            since: 1_000,
            prev_year_secs: 5_000,
            songs: vec![
                (track("a", "New A", Some("UCa"), Some("1999")), 3, 600, 1_000),
                (track("b", "Old B", Some("UCb"), Some("1994")), 2, 400, 100),
                (track("LOCAL:/m/c.mp3", "Local L", None, Some("2005")), 1, 300, 1_200),
                (track("off", "Off O", Some("UCo"), Some("2015")), 1, 100, 1_300),
            ],
            prior: vec![track("old", "Old B", Some("UCb"), None)],
            offline: vec!["off".into()],
            first: vec![
                (track("b", "Old B", Some("UCb"), None), 100),
                (track("a", "New A", Some("UCa"), None), 1_000),
            ],
            last: vec![
                (track("off", "Off O", Some("UCo"), None), 1_500),
                (track("a", "New A", Some("UCa"), None), 1_400),
            ],
            repeated: vec![
                ("not a song".into(), "2026-02-01".into(), 9),
                (track("a", "New A", Some("UCa"), None), "2026-02-02".into(), 3),
            ],
            ..Default::default()
        };
        let s = shape(raw, false, TOP_SONGS);
        assert_eq!((s.plays, s.secs, s.songs), (7, 1_400, 4));
        assert_eq!(s.prev_year_secs, 5_000);
        assert_eq!(
            (s.first_song.as_ref().unwrap().song.video_id.as_str(), s.first_song.as_ref().unwrap().at),
            ("b", 100)
        );
        assert_eq!(
            (s.last_song.as_ref().unwrap().song.video_id.as_str(), s.last_song.as_ref().unwrap().at),
            ("off", 1_500)
        );
        assert_eq!(s.new_songs, 3, "a, the local file and the download are new");
        assert_eq!(s.new_artists, 3, "Old B was heard before the window");
        let new_names: Vec<_> = s.discovered_artists.iter().map(|a| a.name.as_str()).collect();
        assert_eq!(new_names, ["New A", "Local L", "Off O"], "ranked by time heard");
        assert_eq!(s.discovered_songs.len(), 3);
        assert_eq!(s.discovered_songs[0].song.video_id, "a", "ranked by plays");

        let decade = s.top_decade.expect("a top decade");
        assert_eq!((decade.decade, decade.secs, decade.plays), (1990, 1_000, 5));
        assert!((s.top_artist_share - 600.0 / 1_400.0).abs() < 1e-9, "New A has 600 of 1400 s");

        let rep = s.repeat_day.expect("a repeat day");
        assert_eq!((rep.date.as_str(), rep.song.video_id.as_str(), rep.plays), ("2026-02-02", "a", 3));

        let split = &s.source_split;
        assert_eq!((split.streamed.secs, split.streamed.plays), (1_000, 5));
        assert_eq!((split.local.secs, split.local.plays), (300, 1));
        assert_eq!((split.downloaded.secs, split.downloaded.plays), (100, 1));
    }

    /// The hub's year list: newest first, every gap year kept, leap years sized right, the
    /// current year's strip cut at today, and nothing at all for empty history.
    #[test]
    fn wrapped_years_lists_every_year_from_first_to_now() {
        let raw = vec![
            (2023, 1, 60, 2),
            (2023, 2, 30, 1),
            (2023, 4, 10, 1),
            (2026, 1, 100, 1),
            (2026, 3, 50, 1),
            (2026, 50, 25, 1),
        ];
        let years = wrapped_years(raw, 2026, 60);
        let order: Vec<_> = years.iter().map(|y| (y.year, y.current)).collect();
        assert_eq!(order, [(2026, true), (2025, false), (2024, false), (2023, false)]);

        let now = &years[0];
        assert_eq!((now.secs, now.plays, now.active_days, now.best_streak), (175, 3, 3, 1));
        assert_eq!(now.days.len(), 60, "the year so far, cut at today");
        assert_eq!((now.days[0], now.days[1], now.days[2], now.days[49]), (1, 0, 1, 1));

        let gap = &years[1];
        assert_eq!((gap.secs, gap.plays, gap.active_days, gap.days.len()), (0, 0, 0, 365));
        assert!(gap.days.iter().all(|&b| b == 0));
        assert_eq!(years[2].days.len(), 366, "2024 is a leap year");

        let old = &years[3];
        assert_eq!((old.secs, old.plays, old.active_days, old.best_streak), (100, 4, 3, 2));
        assert_eq!(old.days.len(), 365);
        assert_eq!((old.days[0], old.days[1], old.days[2], old.days[3]), (1, 1, 0, 1));

        assert!(wrapped_years(Vec::new(), 2026, 60).is_empty(), "no listens, no years");
    }
}
