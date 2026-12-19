//! Smart playlists and Daily Mixes (S6).
//!
//! A smart playlist is rules, not tracks: the versioned rule document is stored once and
//! evaluated over a candidate pool every time the playlist is opened, so it is always current and
//! works fully offline. Daily Mixes are rule-free playlists generated once per local day from the
//! last 90 days of listening, anchored on the top artists and weighted by artist co-occurrence and
//! recency, then cached in `mixes_cache` until the local date rolls over.

use std::collections::{HashMap, HashSet};

use innertube::{BrowseItem, PlaylistPage, SongItem};
use serde::{Deserialize, Serialize};
use serde_json::Value;

use crate::db::{Db, ListenAggregate, SmartPlaylist};
use crate::local;
use crate::stats::{self, TopArtist};

pub const SMART_PLAYLIST_PREFIX: &str = "SMARTPLAYLIST:";
pub const DAILY_MIX_PREFIX: &str = "DAILYMIX:";
pub const RULES_VERSION: u32 = 1;
pub const MAX_LIMIT: usize = 1000;
pub const MAX_POOL: usize = 20_000;
pub const MAX_CONDITIONS: usize = 50;
/// Daily Mixes look back this many days of listening.
pub const MIX_WINDOW_DAYS: i64 = 90;
/// At most this many mixes a day (fewer while the window has fewer anchor artists).
pub const MIX_COUNT_MAX: usize = 6;
/// The top artists considered for anchors (only the first `MIX_COUNT_MAX` become mixes).
pub const MIX_TOP_ARTISTS: usize = 12;
/// Tracks per mix.
pub const MIX_SIZE: usize = 25;

const DAY_SECS: i64 = 86_400;
const GONE: &str = "This playlist is no longer on this device.";

pub fn is_smart_playlist(id: &str) -> bool {
    id.starts_with(SMART_PLAYLIST_PREFIX)
}

/// The row id behind `SMARTPLAYLIST:<n>`, or `None` for anything else.
pub fn smart_key(id: &str) -> Option<i64> {
    id.strip_prefix(SMART_PLAYLIST_PREFIX)?.trim().parse().ok()
}

// --- rule model (v1) ---------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "lowercase")]
pub enum MatchMode {
    #[default]
    All,
    Any,
}

fn default_rules_version() -> u32 {
    RULES_VERSION
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Condition {
    #[serde(default)]
    pub field: String,
    #[serde(default)]
    pub op: String,
    #[serde(default)]
    pub value: Value,
}

/// The stored rule document. Unknown fields are ignored and missing ones take their defaults, so
/// a newer document still loads (the version is normalised on the way in and always written as
/// [`RULES_VERSION`] on the way out).
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct SmartRules {
    #[serde(default = "default_rules_version")]
    pub version: u32,
    #[serde(default, rename = "match")]
    pub match_mode: MatchMode,
    #[serde(default)]
    pub conditions: Vec<Condition>,
}

impl Default for SmartRules {
    fn default() -> Self {
        Self { version: RULES_VERSION, match_mode: MatchMode::All, conditions: Vec::new() }
    }
}

impl SmartRules {
    /// Tolerant load: anything unreadable (a shape from a future version, a truncated write)
    /// becomes the empty rule set, which matches the whole pool.
    pub fn from_json(s: &str) -> Self {
        let mut rules: SmartRules = serde_json::from_str(s).unwrap_or_default();
        rules.version = RULES_VERSION;
        rules
    }

    pub fn to_json(&self) -> String {
        let mut clean = self.clone();
        clean.version = RULES_VERSION;
        serde_json::to_string(&clean)
            .unwrap_or_else(|_| "{\"version\":1,\"match\":\"all\",\"conditions\":[]}".into())
    }

    pub fn normalized(&self) -> Self {
        let mut r = self.clone();
        r.version = RULES_VERSION;
        r
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub enum SmartSort {
    #[default]
    Plays,
    LastPlayed,
    FirstPlayed,
    Title,
    Artist,
    Random,
}

impl SmartSort {
    /// Lenient parse for stored rows and UI strings; anything unknown falls back to `Plays`.
    pub fn parse(s: &str) -> Self {
        match s.trim().to_ascii_lowercase().replace(['_', '-', ' '], "").as_str() {
            "lastplayed" => Self::LastPlayed,
            "firstplayed" => Self::FirstPlayed,
            "title" => Self::Title,
            "artist" => Self::Artist,
            "random" => Self::Random,
            _ => Self::Plays,
        }
    }

    pub fn as_str(self) -> &'static str {
        match self {
            Self::Plays => "plays",
            Self::LastPlayed => "lastPlayed",
            Self::FirstPlayed => "firstPlayed",
            Self::Title => "title",
            Self::Artist => "artist",
            Self::Random => "random",
        }
    }
}

// --- pool --------------------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum SourceKind {
    Streamed,
    Local,
    Downloaded,
}

impl SourceKind {
    fn parse(s: &str) -> Option<Self> {
        match s.trim().to_ascii_lowercase().as_str() {
            "streamed" => Some(Self::Streamed),
            "local" => Some(Self::Local),
            "downloaded" => Some(Self::Downloaded),
            _ => None,
        }
    }
}

/// One distinct song in the candidate pool with everything rules and mixes need, joined up front.
#[derive(Debug, Clone)]
pub struct PoolSong {
    pub song: SongItem,
    pub source: SourceKind,
    pub plays: i64,
    /// Seconds actually heard, across all history.
    pub secs: i64,
    /// Unix seconds of the first play, `0` when never played.
    pub first_played: i64,
    /// Unix seconds of the last play, `0` when never played.
    pub last_played: i64,
    /// Local calendar year of the first play, `0` when never played.
    pub first_year: i64,
    /// Release year (`0` when unknown).
    pub year: i64,
    pub duration_secs: i64,
}

fn parse_year(s: Option<&str>) -> i64 {
    let Some(s) = s else { return 0 };
    let digits: String = s.trim().chars().take_while(|c| c.is_ascii_digit()).take(4).collect();
    if digits.len() == 4 {
        digits.parse().unwrap_or(0)
    } else {
        0
    }
}

fn song_duration_secs(song: &SongItem) -> i64 {
    crate::state::parse_duration_ms(song.duration.as_deref()).max(0) / 1000
}

fn push_song(
    pool: &mut Vec<PoolSong>,
    index: &mut HashMap<String, usize>,
    song: SongItem,
    source: SourceKind,
    year: i64,
    duration_secs: i64,
) {
    if index.contains_key(&song.video_id) {
        return;
    }
    let dur = if duration_secs > 0 { duration_secs } else { song_duration_secs(&song) };
    let yr = if year > 0 { year } else { parse_year(song.year.as_deref()) };
    index.insert(song.video_id.clone(), pool.len());
    pool.push(PoolSong {
        song,
        source,
        plays: 0,
        secs: 0,
        first_played: 0,
        last_played: 0,
        first_year: 0,
        year: yr,
        duration_secs: dur,
    });
}

/// The candidate pool: local files, completed downloads, listening history and local playlist
/// snapshots, deduped by videoId, with each song's listening totals attached.
///
/// Later sources fill in missing metadata but never downgrade a local/downloaded source: a
/// downloaded song heard on a stream stays `Downloaded`.
pub fn build_pool(db: &Db) -> Vec<PoolSong> {
    let mut pool: Vec<PoolSong> = Vec::new();
    let mut index: HashMap<String, usize> = HashMap::new();

    for t in db.local_tracks(None) {
        let song = local::to_song(&t);
        push_song(&mut pool, &mut index, song, SourceKind::Local, t.year, t.duration_secs);
    }

    let offline = db.offline_ready_songs();
    let downloaded: HashSet<String> = offline.iter().map(|(id, _)| id.clone()).collect();
    for (id, json) in offline {
        let Ok(mut song) = serde_json::from_str::<SongItem>(&json) else { continue };
        if song.video_id.is_empty() {
            song.video_id = id;
        }
        let year = parse_year(song.year.as_deref());
        let dur = song_duration_secs(&song);
        push_song(&mut pool, &mut index, song, SourceKind::Downloaded, year, dur);
    }

    for (_id, json) in db.listen_songs_all() {
        let Ok(song) = serde_json::from_str::<SongItem>(&json) else { continue };
        if let Some(&i) = index.get(&song.video_id) {
            let existing = &mut pool[i];
            // The listening history carries the latest metadata; local rows keep their tags.
            if matches!(existing.source, SourceKind::Downloaded | SourceKind::Streamed) {
                let year = parse_year(song.year.as_deref());
                let dur = song_duration_secs(&song);
                existing.song = song;
                if existing.year <= 0 {
                    existing.year = year;
                }
                if existing.duration_secs <= 0 {
                    existing.duration_secs = dur;
                }
            }
        } else {
            let source = if local::is_local_song(&song.video_id) {
                SourceKind::Local
            } else if downloaded.contains(&song.video_id) {
                SourceKind::Downloaded
            } else {
                SourceKind::Streamed
            };
            let year = parse_year(song.year.as_deref());
            let dur = song_duration_secs(&song);
            push_song(&mut pool, &mut index, song, source, year, dur);
        }
    }

    for (_, json) in db.local_playlist_song_jsons() {
        let Ok(song) = serde_json::from_str::<SongItem>(&json) else { continue };
        let source = if local::is_local_song(&song.video_id) {
            SourceKind::Local
        } else if downloaded.contains(&song.video_id) {
            SourceKind::Downloaded
        } else {
            SourceKind::Streamed
        };
        let year = parse_year(song.year.as_deref());
        let dur = song_duration_secs(&song);
        push_song(&mut pool, &mut index, song, source, year, dur);
    }

    pool.truncate(MAX_POOL);

    let aggs: HashMap<String, ListenAggregate> =
        db.listen_aggregates().into_iter().map(|a| (a.video_id.clone(), a)).collect();
    for p in &mut pool {
        if let Some(a) = aggs.get(&p.song.video_id) {
            p.plays = a.plays;
            p.secs = a.secs;
            p.first_played = a.first_played;
            p.last_played = a.last_played;
            p.first_year = a.first_year;
        }
    }
    pool
}

// --- evaluation --------------------------------------------------------------------------------

fn num(v: &Value) -> Option<f64> {
    match v {
        Value::Number(n) => n.as_f64().filter(|x| x.is_finite()),
        Value::String(s) => s.trim().parse::<f64>().ok().filter(|x| x.is_finite()),
        _ => None,
    }
}

/// `{ "min": a, "max": b }` or `[a, b]`; numeric strings accepted inside both.
fn range(v: &Value) -> Option<(f64, f64)> {
    let (lo, hi) = match v {
        Value::Object(m) => (m.get("min")?, m.get("max")?),
        Value::Array(a) if a.len() == 2 => (&a[0], &a[1]),
        _ => return None,
    };
    Some((num(lo)?, num(hi)?))
}

fn in_range(x: f64, v: &Value) -> bool {
    range(v).is_some_and(|(lo, hi)| x >= lo && x <= hi)
}

fn close(x: f64, n: f64) -> bool {
    (x - n).abs() < 1e-9
}

fn text_match(hay: &str, op: &str, value: &Value) -> bool {
    let Some(needle) = value.as_str() else { return false };
    let h = hay.trim().to_lowercase();
    let n = needle.trim().to_lowercase();
    match op {
        "contains" => !n.is_empty() && h.contains(&n),
        "is" => h == n,
        "isNot" => h != n,
        _ => false,
    }
}

fn year_match(year: i64, op: &str, v: &Value) -> bool {
    if year <= 0 {
        return false;
    }
    let x = year as f64;
    match op {
        "is" => num(v).is_some_and(|n| close(x, n)),
        "between" | "inRange" => in_range(x, v),
        _ => false,
    }
}

fn number_match(x: f64, op: &str, v: &Value) -> bool {
    match op {
        "atLeast" => num(v).is_some_and(|n| x >= n),
        "atMost" => num(v).is_some_and(|n| x <= n),
        _ => false,
    }
}

/// First-played year accepts the three single-value comparisons plus the two range spellings,
/// matching what the editor offers and what [`validate`] allows.
fn first_year_match(year: i64, op: &str, v: &Value) -> bool {
    if year <= 0 {
        return false;
    }
    let x = year as f64;
    match op {
        "is" => num(v).is_some_and(|n| close(x, n)),
        "atLeast" => num(v).is_some_and(|n| x >= n),
        "atMost" => num(v).is_some_and(|n| x <= n),
        "between" | "inRange" => in_range(x, v),
        _ => false,
    }
}

fn last_played_match(last: i64, op: &str, v: &Value, now: i64) -> bool {
    match op {
        "never" => last <= 0,
        "inLastDays" => num(v).is_some_and(|days| {
            days >= 0.0 && last > 0 && (now - last) as f64 <= days * DAY_SECS as f64
        }),
        "notInLastDays" => num(v).is_some_and(|days| {
            days >= 0.0 && !(last > 0 && (now - last) as f64 <= days * DAY_SECS as f64)
        }),
        _ => false,
    }
}

fn source_match(source: SourceKind, op: &str, v: &Value) -> bool {
    let Some(want) = v.as_str().and_then(SourceKind::parse) else { return false };
    match op {
        "is" => source == want,
        "isNot" => source != want,
        _ => false,
    }
}

/// Canonical field name for a normalised (trimmed, lowercased, underscore-free) field key.
fn canonical_field(field: &str) -> Option<&'static str> {
    match field {
        "title" => Some("title"),
        "artist" => Some("artist"),
        "album" => Some("album"),
        "year" => Some("year"),
        "duration" => Some("duration"),
        "plays" => Some("plays"),
        "minuteslistened" => Some("minutesListened"),
        "lastplayed" => Some("lastPlayed"),
        "firstplayedyear" => Some("firstPlayedYear"),
        "source" => Some("source"),
        _ => None,
    }
}

fn field_key(field: &str) -> String {
    field.trim().to_ascii_lowercase().replace('_', "")
}

/// Evaluate one condition against one pool song. Unknown fields, unknown operators and malformed
/// values all answer false (a half-built rule never matches anything by accident).
pub fn eval_condition(c: &Condition, p: &PoolSong, now: i64) -> bool {
    let key = field_key(&c.field);
    let Some(name) = canonical_field(&key) else { return false };
    let op = c.op.trim();
    let value = &c.value;
    match name {
        "title" => text_match(&p.song.title, op, value),
        "artist" => text_match(&p.song.artists, op, value),
        "album" => text_match(p.song.album.as_deref().unwrap_or(""), op, value),
        "year" => year_match(p.year, op, value),
        "duration" => {
            matches!(op, "between" | "inRange") && in_range(p.duration_secs as f64, value)
        }
        "plays" => number_match(p.plays as f64, op, value),
        "minutesListened" => number_match(p.secs as f64 / 60.0, op, value),
        "lastPlayed" => last_played_match(p.last_played, op, value, now),
        "firstPlayedYear" => first_year_match(p.first_year, op, value),
        "source" => source_match(p.source, op, value),
        _ => false,
    }
}

/// The whole rule document against one song. Empty conditions match everything, whatever the
/// match mode says.
pub fn matches(p: &PoolSong, rules: &SmartRules, now: i64) -> bool {
    if rules.conditions.is_empty() {
        return true;
    }
    match rules.match_mode {
        MatchMode::All => rules.conditions.iter().all(|c| eval_condition(c, p, now)),
        MatchMode::Any => rules.conditions.iter().any(|c| eval_condition(c, p, now)),
    }
}

/// Validation used when saving: known field, operator supported for that field, value of the
/// right shape and range, at most [`MAX_CONDITIONS`] rules.
pub fn validate(rules: &SmartRules) -> Result<(), String> {
    if rules.conditions.len() > MAX_CONDITIONS {
        return Err(format!("A smart playlist can have at most {MAX_CONDITIONS} rules."));
    }
    for (i, c) in rules.conditions.iter().enumerate() {
        validate_condition(c).map_err(|e| format!("Rule {}: {e}", i + 1))?;
    }
    Ok(())
}

fn validate_condition(c: &Condition) -> Result<(), String> {
    let key = field_key(&c.field);
    if key.is_empty() {
        return Err("Pick a field for this rule.".into());
    }
    let Some(name) = canonical_field(&key) else {
        return Err(format!("Rule field \"{}\" isn't supported.", c.field.trim()));
    };
    let op = c.op.trim();
    if op.is_empty() {
        return Err("Pick an operator for this rule.".into());
    }
    let unsupported = || format!("Operator \"{op}\" isn't supported for {name}.");
    let text = || match &c.value {
        Value::String(s) if !s.trim().is_empty() => Ok(()),
        _ => Err("Enter some text for this rule.".to_string()),
    };
    let number = || {
        num(&c.value)
            .filter(|n| *n >= 0.0)
            .map(drop)
            .ok_or_else(|| "Enter a number of zero or more for this rule.".to_string())
    };
    let span = || {
        let (lo, hi) = range(&c.value)
            .ok_or_else(|| "Enter both a minimum and a maximum for this rule.".to_string())?;
        if lo < 0.0 || hi < 0.0 {
            return Err("Enter numbers of zero or more for this rule.".into());
        }
        if lo > hi {
            return Err("The minimum can't be greater than the maximum.".into());
        }
        Ok(())
    };
    match name {
        "title" | "artist" | "album" => match op {
            "contains" | "is" | "isNot" => text(),
            _ => Err(unsupported()),
        },
        "year" => match op {
            "is" => number(),
            "between" | "inRange" => span(),
            _ => Err(unsupported()),
        },
        "duration" => match op {
            "between" | "inRange" => span(),
            _ => Err(unsupported()),
        },
        "plays" | "minutesListened" => match op {
            "atLeast" | "atMost" => number(),
            _ => Err(unsupported()),
        },
        "lastPlayed" => match op {
            "never" => Ok(()),
            "inLastDays" | "notInLastDays" => number(),
            _ => Err(unsupported()),
        },
        "firstPlayedYear" => match op {
            "is" | "atLeast" | "atMost" => number(),
            "between" | "inRange" => span(),
            _ => Err(unsupported()),
        },
        "source" => match op {
            "is" | "isNot" => {
                if c.value.as_str().and_then(SourceKind::parse).is_some() {
                    Ok(())
                } else {
                    Err("Pick streamed, local or downloaded.".into())
                }
            }
            _ => Err(unsupported()),
        },
        _ => Err(format!("Rule field \"{}\" isn't supported.", c.field.trim())),
    }
}

// --- deterministic hashing + sorting -----------------------------------------------------------

const FNV_OFFSET: u64 = 0xcbf2_9ce4_8422_2325;
const FNV_PRIME: u64 = 0x0000_0100_0000_01b3;

fn fnv1a(bytes: &[u8]) -> u64 {
    fnv1a_from(FNV_OFFSET, bytes)
}

fn fnv1a_from(seed: u64, bytes: &[u8]) -> u64 {
    let mut h = seed;
    for &b in bytes {
        h ^= b as u64;
        h = h.wrapping_mul(FNV_PRIME);
    }
    h
}

fn splitmix64(state: &mut u64) -> u64 {
    *state = state.wrapping_add(0x9e37_79b9_7f4a_7c15);
    let mut z = *state;
    z = (z ^ (z >> 30)).wrapping_mul(0xbf58_476d_1ce4_e5b9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94d0_49bb_1331_11eb);
    z ^ (z >> 31)
}

/// Hash of `seed` followed by the key's bytes: the Random sort key and the mix PRNG seed family.
fn seeded_hash(seed: u64, key: &str) -> u64 {
    fnv1a_from(seed, key.as_bytes())
}

/// Sort a set of matches in place. Every order ends with the videoId so ties are stable across
/// platforms and runs.
pub fn sort_pool(items: &mut [PoolSong], sort: SmartSort, seed: u64) {
    use std::cmp::Reverse;
    match sort {
        SmartSort::Plays => items.sort_by_cached_key(|p| {
            (
                Reverse(p.plays),
                Reverse(p.last_played),
                p.song.title.to_lowercase(),
                p.song.video_id.clone(),
            )
        }),
        SmartSort::LastPlayed => items.sort_by_cached_key(|p| {
            (
                Reverse(p.last_played),
                Reverse(p.plays),
                p.song.title.to_lowercase(),
                p.song.video_id.clone(),
            )
        }),
        SmartSort::FirstPlayed => items.sort_by_cached_key(|p| {
            (Reverse(p.first_played), p.song.title.to_lowercase(), p.song.video_id.clone())
        }),
        SmartSort::Title => {
            items.sort_by_cached_key(|p| (p.song.title.to_lowercase(), p.song.video_id.clone()))
        }
        SmartSort::Artist => items.sort_by_cached_key(|p| {
            (p.song.artists.to_lowercase(), p.song.title.to_lowercase(), p.song.video_id.clone())
        }),
        SmartSort::Random => items
            .sort_by_cached_key(|p| (seeded_hash(seed, &p.song.video_id), p.song.video_id.clone())),
    }
}

/// Filter the pool by rules, sort, and apply the optional limit.
pub fn select(
    pool: &[PoolSong],
    rules: &SmartRules,
    sort: SmartSort,
    limit: Option<usize>,
    seed: u64,
    now: i64,
) -> Vec<SongItem> {
    let mut matched: Vec<PoolSong> =
        pool.iter().filter(|p| matches(p, rules, now)).cloned().collect();
    sort_pool(&mut matched, sort, seed);
    if let Some(limit) = limit {
        matched.truncate(limit);
    }
    matched.into_iter().map(|p| p.song).collect()
}

// --- DTOs + persistence ------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SmartPlaylistDto {
    pub id: i64,
    pub name: String,
    pub icon: String,
    pub rules: SmartRules,
    pub sort: SmartSort,
    pub limit: Option<usize>,
    pub pinned: bool,
    pub created_at: i64,
    pub updated_at: i64,
}

#[derive(Debug, Clone, Default, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct SmartPlaylistInput {
    pub id: Option<i64>,
    pub name: String,
    pub icon: String,
    pub rules: SmartRules,
    pub sort: Option<String>,
    pub limit: Option<usize>,
    pub pinned: bool,
}

/// The evaluated playlist: `total` is the playlist's size after its own limit; `items` holds the
/// tracks (a preview keeps only the first few while `total` still counts every match).
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct SmartTracks {
    pub total: usize,
    pub items: Vec<SongItem>,
}

fn dto_from_row(row: SmartPlaylist) -> SmartPlaylistDto {
    SmartPlaylistDto {
        id: row.id,
        name: row.name,
        icon: row.icon,
        rules: SmartRules::from_json(&row.rules_json),
        sort: SmartSort::parse(&row.sort),
        limit: row.limit_n.filter(|&n| n > 0).map(|n| (n as usize).min(MAX_LIMIT)),
        pinned: row.pinned,
        created_at: row.created_at,
        updated_at: row.updated_at,
    }
}

fn sanitize_icon(icon: &str) -> String {
    icon.chars().filter(|c| c.is_ascii_alphanumeric() || *c == '_' || *c == '-').take(40).collect()
}

fn clean_limit(limit: Option<usize>) -> Option<usize> {
    limit.filter(|&n| n > 0).map(|n| n.min(MAX_LIMIT))
}

pub fn list(db: &Db) -> Vec<SmartPlaylistDto> {
    db.smart_playlists().into_iter().map(dto_from_row).collect()
}

pub fn get(db: &Db, id: i64) -> Result<SmartPlaylistDto, String> {
    db.smart_playlist(id).map(dto_from_row).ok_or_else(|| GONE.to_string())
}

pub fn save(db: &Db, input: SmartPlaylistInput, now: i64) -> Result<SmartPlaylistDto, String> {
    let name = input.name.trim();
    if name.is_empty() {
        return Err("Give your smart playlist a name.".into());
    }
    if name.chars().count() > 80 {
        return Err("Keep the name to 80 characters or fewer.".into());
    }
    let rules = input.rules.normalized();
    validate(&rules)?;
    let sort = SmartSort::parse(input.sort.as_deref().unwrap_or_default());
    let limit = clean_limit(input.limit);
    let icon = sanitize_icon(&input.icon);
    let rules_json = rules.to_json();
    let id = db
        .save_smart_playlist(
            input.id,
            name,
            &icon,
            &rules_json,
            sort.as_str(),
            limit.map(|n| n as i64),
            input.pinned,
            now,
        )
        .map_err(|e| match e {
            rusqlite::Error::QueryReturnedNoRows => GONE.to_string(),
            other => other.to_string(),
        })?;
    get(db, id)
}

pub fn delete(db: &Db, id: i64) -> Result<(), String> {
    db.delete_smart_playlist(id).map_err(|e| match e {
        rusqlite::Error::QueryReturnedNoRows => GONE.to_string(),
        other => other.to_string(),
    })
}

pub fn tracks(db: &Db, id: i64, now: i64) -> Result<SmartTracks, String> {
    let dto = get(db, id)?;
    let pool = build_pool(db);
    let day = db.local_day(now);
    let seed = fnv1a(format!("smart:{}:{day}", dto.id).as_bytes());
    let items = select(&pool, &dto.rules, dto.sort, dto.limit, seed, now);
    Ok(SmartTracks { total: items.len(), items })
}

/// Live preview for the editor: never fails on a half-built rule (unknown conditions simply
/// match nothing), clamps `max_items` to 1..=50 (default 5).
pub fn preview(
    db: &Db,
    rules: &SmartRules,
    sort: Option<&str>,
    limit: Option<usize>,
    max_items: Option<usize>,
    now: i64,
) -> SmartTracks {
    let rules = rules.normalized();
    let sort = SmartSort::parse(sort.unwrap_or_default());
    let limit = clean_limit(limit);
    let max_items = max_items.unwrap_or(5).clamp(1, 50);
    let pool = build_pool(db);
    let day = db.local_day(now);
    let seed = fnv1a(format!("preview:{day}").as_bytes());
    let items = select(&pool, &rules, sort, limit, seed, now);
    let total = items.len();
    SmartTracks { total, items: items.into_iter().take(max_items).collect() }
}

pub fn page(db: &Db, id: i64, now: i64) -> Result<PlaylistPage, String> {
    let dto = get(db, id)?;
    let items = tracks(db, id, now)?.items;
    Ok(PlaylistPage {
        title: Some(dto.name),
        subtitle: Some(format!("{} songs", items.len())),
        thumbnail: items.first().and_then(|s| s.thumbnail.clone()),
        description: None,
        privacy: None,
        cover: None,
        items,
        continuation: None,
        owned: false,
        collaborative: false,
        contributor: false,
        sort_menu: None,
        suggestions: None,
    })
}

/// Library cards for every smart playlist, one pool build for all of them.
pub fn cards(db: &Db, now: i64) -> Vec<BrowseItem> {
    let rows = db.smart_playlists();
    if rows.is_empty() {
        return Vec::new();
    }
    let pool = build_pool(db);
    let day = db.local_day(now);
    rows.into_iter()
        .map(|row| {
            let dto = dto_from_row(row);
            let seed = fnv1a(format!("smart:{}:{day}", dto.id).as_bytes());
            let items = select(&pool, &dto.rules, dto.sort, dto.limit, seed, now);
            let thumbnail = items.first().and_then(|s| s.thumbnail.clone());
            BrowseItem {
                kind: "playlist",
                id: format!("{SMART_PLAYLIST_PREFIX}{}", dto.id),
                title: dto.name,
                subtitle: Some(format!("{} songs", items.len())),
                thumbnail,
                duration: None,
                album_id: None,
                artist_runs: Vec::new(),
                play_count: None,
                is_video: false,
                is_upload: false,
                explicit: false,
            }
        })
        .collect()
}

// --- Daily Mixes -------------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DailyMix {
    pub id: String,
    /// 1-based position of the mix (also its id suffix).
    pub index: usize,
    pub title: String,
    pub subtitle: String,
    pub artist: String,
    pub artist_id: Option<String>,
    pub thumbnail: Option<String>,
    /// Local date the mix was generated for (`YYYY-MM-DD`).
    pub day: String,
    pub items: Vec<SongItem>,
}

/// Artist co-occurrence: how often two artists show up together in one song's credits or in one
/// local playlist's artist union. Keys are lowercased names; `names` keeps the first display
/// casing seen for subtitles.
#[derive(Debug, Clone, Default)]
pub struct CoOccurrence {
    pub counts: HashMap<String, HashMap<String, u32>>,
    pub names: HashMap<String, String>,
}

impl CoOccurrence {
    fn add_group(&mut self, group: &[(String, String)]) {
        for (key, display) in group {
            self.names.entry(key.clone()).or_insert_with(|| display.clone());
        }
        for (i, (ka, _)) in group.iter().enumerate() {
            for (j, (kb, _)) in group.iter().enumerate() {
                if i == j || ka == kb {
                    continue;
                }
                *self.counts.entry(ka.clone()).or_default().entry(kb.clone()).or_insert(0) += 1;
            }
        }
    }

    pub fn count(&self, a: &str, b: &str) -> u32 {
        self.counts.get(a).and_then(|m| m.get(b)).copied().unwrap_or(0)
    }

    /// The artist's co-occurrence neighbours, strongest first, as display names.
    pub fn neighbors(&self, key: &str) -> Vec<String> {
        let Some(links) = self.counts.get(key) else { return Vec::new() };
        let mut list: Vec<(&String, &u32)> =
            links.iter().filter(|(k, _)| k.as_str() != key).collect();
        list.sort_by(|a, b| b.1.cmp(a.1).then(a.0.cmp(b.0)));
        list.into_iter()
            .map(|(k, _)| self.names.get(k).cloned().unwrap_or_else(|| k.clone()))
            .collect()
    }
}

/// `(key, display name)` for every credit on a song, deduped by key, in credit order.
fn artist_names(song: &SongItem) -> Vec<(String, String)> {
    let mut seen = HashSet::new();
    let mut out = Vec::new();
    for (_, name) in stats::credits(song) {
        let display = name.trim().to_string();
        let key = display.to_lowercase();
        if key.is_empty() || !seen.insert(key.clone()) {
            continue;
        }
        out.push((key, display));
    }
    out
}

/// Co-occurrence across the listened songs given plus each local playlist's artist union.
pub fn co_occurrence(db: &Db, songs: &[SongItem]) -> CoOccurrence {
    let mut co = CoOccurrence::default();
    for song in songs {
        let group = artist_names(song);
        if group.len() > 1 {
            co.add_group(&group);
        } else {
            for (key, display) in group {
                co.names.entry(key).or_insert(display);
            }
        }
    }
    // artist union per local playlist, in playlist id order
    let mut by_playlist: HashMap<i64, Vec<(String, String)>> = HashMap::new();
    for (pid, json) in db.local_playlist_song_jsons() {
        let Ok(song) = serde_json::from_str::<SongItem>(&json) else { continue };
        let group = by_playlist.entry(pid).or_default();
        for (key, display) in artist_names(&song) {
            if !group.iter().any(|(k, _)| *k == key) {
                group.push((key, display));
            }
        }
    }
    let mut pids: Vec<i64> = by_playlist.keys().copied().collect();
    pids.sort_unstable();
    for pid in pids {
        if let Some(group) = by_playlist.remove(&pid) {
            for (key, display) in &group {
                co.names.entry(key.clone()).or_insert_with(|| display.clone());
            }
            if group.len() > 1 {
                co.add_group(&group);
            }
        }
    }
    co
}

/// How much a song's freshness boosts its mix weight: never played 1.5, not heard in over 30
/// days 1.3, 7–30 days 1.0, heard within the week 0.4.
fn recency_multiplier(last_played: i64, now: i64) -> f64 {
    if last_played <= 0 {
        return 1.5;
    }
    let age = now - last_played;
    if age > 30 * DAY_SECS {
        1.3
    } else if age >= 7 * DAY_SECS {
        1.0
    } else {
        0.4
    }
}

/// A candidate's weight for one anchor artist: 100 for the anchor itself, else 1, plus 4 per
/// co-occurrence link with the anchor, scaled by the recency multiplier.
fn candidate_score(
    p: &PoolSong,
    anchor_key: &str,
    anchor_id: Option<&str>,
    co: &CoOccurrence,
    now: i64,
) -> f64 {
    let credits = stats::credits(&p.song);
    let mut anchor_match = false;
    let mut best_co = 0u32;
    for (id, name) in &credits {
        let key = name.trim().to_lowercase();
        if key == anchor_key || (anchor_id.is_some() && id.as_deref() == anchor_id) {
            anchor_match = true;
        }
        best_co = best_co.max(co.count(anchor_key, &key));
    }
    let base = if anchor_match { 100.0 } else { 1.0 };
    (base + best_co as f64 * 4.0) * recency_multiplier(p.last_played, now)
}

/// Weighted sampling without replacement, deterministic for a given candidate order and seed.
fn weighted_sample(
    candidates: &[&PoolSong],
    anchor: &TopArtist,
    co: &CoOccurrence,
    seed: u64,
    now: i64,
) -> Vec<SongItem> {
    let anchor_key = anchor.name.trim().to_lowercase();
    let anchor_id = anchor.id.as_deref();
    let mut remaining: Vec<(&PoolSong, f64)> = candidates
        .iter()
        .map(|p| (*p, candidate_score(p, &anchor_key, anchor_id, co, now)))
        .collect();
    let mut state = seed;
    let mut out = Vec::with_capacity(MIX_SIZE.min(remaining.len()));
    while out.len() < MIX_SIZE && !remaining.is_empty() {
        let total: f64 = remaining.iter().map(|(_, w)| *w).sum();
        if !total.is_finite() || total <= 0.0 {
            break;
        }
        // 53 random bits scaled into [0, total)
        let r = ((splitmix64(&mut state) >> 11) as f64 / (1u64 << 53) as f64) * total;
        let mut acc = 0.0;
        let mut pick = remaining.len() - 1;
        for (i, (_, w)) in remaining.iter().enumerate() {
            acc += *w;
            if r < acc {
                pick = i;
                break;
            }
        }
        let (p, _) = remaining.swap_remove(pick);
        out.push(p.song.clone());
    }
    out
}

fn mix_subtitle(anchor: &TopArtist, co: &CoOccurrence) -> String {
    let key = anchor.name.trim().to_lowercase();
    let mut names = vec![anchor.name.clone()];
    for n in co.neighbors(&key).into_iter().take(2) {
        if !names.iter().any(|existing| existing.eq_ignore_ascii_case(&n)) {
            names.push(n);
        }
    }
    names.join(", ")
}

/// Today's Daily Mixes, cached per local date. Empty history gives no mixes (and no cache row);
/// a new local date regenerates and replaces the cached row.
pub fn daily_mixes(db: &Db, now: i64) -> Vec<DailyMix> {
    let day = db.local_day(now);
    if let Some(json) = db.mix_cache_get(&day) {
        if let Ok(cached) = serde_json::from_str::<Vec<DailyMix>>(&json) {
            if !cached.is_empty() {
                return cached;
            }
        }
    }
    let rows = db.listened_songs(now - MIX_WINDOW_DAYS * DAY_SECS, now + 1);
    let listened: Vec<SongItem> = rows
        .iter()
        .filter_map(|(json, _, _, _)| serde_json::from_str::<SongItem>(json).ok())
        .collect();
    let top = stats::top_artists(rows.clone(), MIX_TOP_ARTISTS);
    if top.is_empty() {
        return Vec::new();
    }
    let co = co_occurrence(db, &listened);
    let pool = build_pool(db);
    let mut candidates: Vec<&PoolSong> =
        pool.iter().filter(|p| !stats::credits(&p.song).is_empty()).collect();
    candidates.sort_by(|a, b| a.song.video_id.cmp(&b.song.video_id));
    if candidates.is_empty() {
        return Vec::new();
    }
    let count = top.len().min(MIX_COUNT_MAX);
    let mut mixes = Vec::with_capacity(count);
    for (i, anchor) in top.iter().take(count).enumerate() {
        let index = i + 1;
        let seed = fnv1a(format!("{day}:{index}").as_bytes());
        let items = weighted_sample(&candidates, anchor, &co, seed, now);
        if items.is_empty() {
            continue;
        }
        let subtitle = mix_subtitle(anchor, &co);
        let thumbnail =
            anchor.thumbnail.clone().or_else(|| items.first().and_then(|s| s.thumbnail.clone()));
        mixes.push(DailyMix {
            id: format!("{DAILY_MIX_PREFIX}{index}"),
            index,
            title: format!("Daily Mix {index}"),
            subtitle,
            artist: anchor.name.clone(),
            artist_id: anchor.id.clone(),
            thumbnail,
            day: day.clone(),
            items,
        });
    }
    if mixes.is_empty() {
        return mixes;
    }
    if let Ok(json) = serde_json::to_string(&mixes) {
        db.mix_cache_put(&day, &json, now);
    }
    mixes
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::db::LocalTrack;
    use innertube::models::metadata::ArtistRun;
    use serde_json::json;
    use std::path::Path;

    const NOW: i64 = 1_800_000_000;

    fn db() -> Db {
        Db::open(Path::new(":memory:")).unwrap()
    }

    fn c(field: &str, op: &str, value: Value) -> Condition {
        Condition { field: field.into(), op: op.into(), value }
    }

    fn rules(mode: MatchMode, conds: Vec<Condition>) -> SmartRules {
        SmartRules { version: RULES_VERSION, match_mode: mode, conditions: conds }
    }

    fn entry(
        id: &str,
        title: &str,
        artist: &str,
        album: &str,
        year: i64,
        dur: i64,
        source: SourceKind,
    ) -> PoolSong {
        PoolSong {
            song: SongItem {
                video_id: id.into(),
                title: title.into(),
                artists: artist.into(),
                album: Some(album.into()),
                ..Default::default()
            },
            source,
            plays: 0,
            secs: 0,
            first_played: 0,
            last_played: 0,
            first_year: 0,
            year,
            duration_secs: dur,
        }
    }

    fn demo() -> PoolSong {
        let mut p = entry(
            "v1",
            "Midnight City",
            "M83",
            "Hurry Up, We're Dreaming",
            2011,
            243,
            SourceKind::Streamed,
        );
        p.plays = 12;
        p.secs = 1800; // 30 minutes
        p.first_played = NOW - 400 * DAY_SECS;
        p.last_played = NOW - 2 * DAY_SECS;
        p.first_year = 2025;
        p
    }

    fn yt(id: &str, title: &str, artists: &[(&str, Option<&str>)], album: &str) -> SongItem {
        SongItem {
            video_id: id.into(),
            title: title.into(),
            artists: artists.iter().map(|(t, _)| *t).collect::<Vec<_>>().join(" & "),
            artist_runs: artists
                .iter()
                .map(|(t, i)| ArtistRun { text: (*t).into(), id: i.map(Into::into) })
                .collect(),
            album: Some(album.into()),
            ..Default::default()
        }
    }

    // --- evaluation: text fields ---

    #[test]
    fn text_fields_contains_is_is_not_are_case_insensitive() {
        let p = demo();
        assert!(eval_condition(&c("title", "contains", json!("night")), &p, NOW));
        assert!(!eval_condition(&c("title", "contains", json!("morning")), &p, NOW));
        assert!(eval_condition(&c("title", "is", json!("  midnight city ")), &p, NOW));
        assert!(!eval_condition(&c("title", "isNot", json!("midnight city")), &p, NOW));
        assert!(eval_condition(&c("title", "isNot", json!("other")), &p, NOW));
        // artist
        assert!(eval_condition(&c("artist", "contains", json!("m83")), &p, NOW));
        assert!(eval_condition(&c("ARTIST", "is", json!("M83")), &p, NOW));
        assert!(!eval_condition(&c("artist", "isNot", json!("m83")), &p, NOW));
        // album
        assert!(eval_condition(&c("album", "contains", json!("dreaming")), &p, NOW));
        assert!(eval_condition(&c("album", "is", json!("hurry up, we're dreaming")), &p, NOW));
        assert!(eval_condition(&c("album", "isNot", json!("other")), &p, NOW));
        // missing album never matches contains/is, always matches isNot
        let mut bare = demo();
        bare.song.album = None;
        assert!(!eval_condition(&c("album", "contains", json!("x")), &bare, NOW));
        assert!(!eval_condition(&c("album", "is", json!("x")), &bare, NOW));
        assert!(eval_condition(&c("album", "isNot", json!("x")), &bare, NOW));
        // bad values / ops
        assert!(!eval_condition(&c("title", "contains", json!("")), &p, NOW));
        assert!(!eval_condition(&c("title", "contains", json!(5)), &p, NOW));
        assert!(!eval_condition(&c("title", "atLeast", json!("a")), &p, NOW));
    }

    #[test]
    fn unknown_fields_and_ops_evaluate_false() {
        let p = demo();
        assert!(!eval_condition(&c("tempo", "is", json!("fast")), &p, NOW));
        assert!(!eval_condition(&c("", "is", json!("x")), &p, NOW));
        assert!(!eval_condition(&c("plays", "between", json!([1, 20])), &p, NOW));
        assert!(!eval_condition(&c("source", "contains", json!("local")), &p, NOW));
        assert!(!eval_condition(&c("lastPlayed", "is", json!(2)), &p, NOW));
    }

    // --- evaluation: numeric fields ---

    #[test]
    fn year_is_between_and_in_range_with_numeric_strings() {
        let p = demo();
        assert!(eval_condition(&c("year", "is", json!(2011)), &p, NOW));
        assert!(eval_condition(&c("year", "is", json!("2011")), &p, NOW));
        assert!(!eval_condition(&c("year", "is", json!(2012)), &p, NOW));
        assert!(eval_condition(&c("year", "between", json!({"min": 2010, "max": 2011})), &p, NOW));
        assert!(eval_condition(&c("year", "inRange", json!(["2000", "2020"])), &p, NOW));
        assert!(!eval_condition(&c("year", "between", json!({"min": 2012, "max": 2020})), &p, NOW));
        assert!(!eval_condition(&c("year", "between", json!({"min": 2000})), &p, NOW));
        // unknown year (0) fails every year condition
        let mut unknown = demo();
        unknown.year = 0;
        assert!(!eval_condition(&c("year", "is", json!(0)), &unknown, NOW));
        assert!(!eval_condition(&c("year", "between", json!([0, 3000])), &unknown, NOW));
        assert!(!eval_condition(&c("year", "atLeast", json!(1900)), &unknown, NOW));
    }

    #[test]
    fn duration_range_only() {
        let p = demo();
        assert!(eval_condition(
            &c("duration", "between", json!({"min": 180, "max": 300})),
            &p,
            NOW
        ));
        assert!(eval_condition(&c("duration", "inRange", json!([243, 243])), &p, NOW));
        assert!(!eval_condition(&c("duration", "between", json!([0, 200])), &p, NOW));
        assert!(!eval_condition(&c("duration", "atLeast", json!(60)), &p, NOW));
        assert!(!eval_condition(&c("duration", "is", json!(243)), &p, NOW));
    }

    #[test]
    fn plays_and_minutes_listened_at_least_and_at_most() {
        let p = demo();
        assert!(eval_condition(&c("plays", "atLeast", json!(12)), &p, NOW));
        assert!(eval_condition(&c("plays", "atLeast", json!("1")), &p, NOW));
        assert!(!eval_condition(&c("plays", "atLeast", json!(13)), &p, NOW));
        assert!(eval_condition(&c("plays", "atMost", json!(12)), &p, NOW));
        assert!(!eval_condition(&c("plays", "atMost", json!(11)), &p, NOW));
        // 1800 secs = 30.0 minutes
        assert!(eval_condition(&c("minutesListened", "atLeast", json!(30)), &p, NOW));
        assert!(!eval_condition(&c("minutesListened", "atLeast", json!(30.5)), &p, NOW));
        assert!(eval_condition(&c("minutesListened", "atMost", json!(30)), &p, NOW));
        assert!(!eval_condition(&c("minutesListened", "atMost", json!(29.9)), &p, NOW));
        assert!(!eval_condition(&c("plays", "atLeast", json!("lots")), &p, NOW));
        assert!(eval_condition(&c("plays", "atLeast", json!(-1)), &p, NOW));
    }

    #[test]
    fn last_played_ops_with_edges() {
        let mut p = demo();
        p.last_played = NOW - 7 * DAY_SECS;
        assert!(eval_condition(&c("lastPlayed", "inLastDays", json!(7)), &p, NOW));
        assert!(eval_condition(&c("lastPlayed", "inLastDays", json!(10)), &p, NOW));
        assert!(!eval_condition(&c("lastPlayed", "inLastDays", json!(6)), &p, NOW));
        assert!(!eval_condition(&c("lastPlayed", "notInLastDays", json!(7)), &p, NOW));
        assert!(eval_condition(&c("lastPlayed", "notInLastDays", json!(6)), &p, NOW));
        assert!(!eval_condition(&c("lastPlayed", "never", Value::Null), &p, NOW));
        // never played: inLastDays false, notInLastDays true, never true
        p.last_played = 0;
        assert!(!eval_condition(&c("lastPlayed", "inLastDays", json!(3650)), &p, NOW));
        assert!(eval_condition(&c("lastPlayed", "notInLastDays", json!(1)), &p, NOW));
        assert!(eval_condition(&c("lastPlayed", "never", Value::Null), &p, NOW));
        // bad day value
        p.last_played = NOW;
        assert!(!eval_condition(&c("lastPlayed", "inLastDays", json!(-1)), &p, NOW));
        assert!(!eval_condition(&c("lastPlayed", "inLastDays", json!("many")), &p, NOW));
    }

    #[test]
    fn first_played_year_ops() {
        let p = demo(); // first_year = 2025
        assert!(eval_condition(&c("firstPlayedYear", "is", json!(2025)), &p, NOW));
        assert!(eval_condition(&c("firstPlayedYear", "atLeast", json!(2020)), &p, NOW));
        assert!(eval_condition(&c("firstPlayedYear", "atMost", json!(2025)), &p, NOW));
        assert!(!eval_condition(&c("firstPlayedYear", "atLeast", json!(2026)), &p, NOW));
        assert!(eval_condition(&c("firstPlayedYear", "between", json!([2024, 2026])), &p, NOW));
        assert!(!eval_condition(
            &c("firstPlayedYear", "inRange", json!(["2026", "2030"])),
            &p,
            NOW
        ));
        // never played has no first year: fails every op
        let mut never = demo();
        never.first_year = 0;
        for (op, v) in [
            ("is", json!(0)),
            ("atLeast", json!(0)),
            ("atMost", json!(2025)),
            ("between", json!([0, 3000])),
        ] {
            assert!(!eval_condition(&c("firstPlayedYear", op, v), &never, NOW), "{op}");
        }
    }

    #[test]
    fn source_is_and_is_not() {
        let mut p = demo();
        for (src, name) in [
            (SourceKind::Streamed, "streamed"),
            (SourceKind::Local, "local"),
            (SourceKind::Downloaded, "downloaded"),
        ] {
            p.source = src;
            assert!(eval_condition(&c("source", "is", json!(name)), &p, NOW));
            assert!(!eval_condition(&c("source", "isNot", json!(name)), &p, NOW));
        }
        p.source = SourceKind::Local;
        assert!(eval_condition(&c("source", "isNot", json!("streamed")), &p, NOW));
        assert!(!eval_condition(&c("source", "is", json!("stream")), &p, NOW));
        assert!(!eval_condition(&c("source", "is", json!("vinyl")), &p, NOW));
        assert!(!eval_condition(&c("source", "is", json!(1)), &p, NOW));
    }

    #[test]
    fn match_all_any_and_empty_conditions() {
        let p = demo();
        let is_m83 = c("artist", "is", json!("m83"));
        let plays_100 = c("plays", "atLeast", json!(100));
        let all = rules(MatchMode::All, vec![is_m83.clone(), plays_100.clone()]);
        let any = rules(MatchMode::Any, vec![is_m83.clone(), plays_100]);
        assert!(!matches(&p, &all, NOW));
        assert!(matches(&p, &any, NOW));
        // empty conditions match everything in both modes
        assert!(matches(&p, &rules(MatchMode::All, vec![]), NOW));
        assert!(matches(&p, &rules(MatchMode::Any, vec![]), NOW));
    }

    // --- validation ---

    #[test]
    fn validate_accepts_every_supported_field_and_operator() {
        let ok_conds = vec![
            c("title", "contains", json!("a")),
            c("title", "is", json!("a")),
            c("title", "isNot", json!("a")),
            c("artist", "is", json!("a")),
            c("album", "contains", json!("a")),
            c("year", "is", json!(2020)),
            c("year", "between", json!({"min": 2000, "max": 2020})),
            c("year", "inRange", json!([2000, 2020])),
            c("duration", "between", json!([0, 300])),
            c("duration", "inRange", json!({"min": "0", "max": "300"})),
            c("plays", "atLeast", json!(0)),
            c("plays", "atMost", json!(5)),
            c("minutesListened", "atLeast", json!(30)),
            c("minutesListened", "atMost", json!("30.5")),
            c("lastPlayed", "inLastDays", json!(30)),
            c("lastPlayed", "notInLastDays", json!(30)),
            c("lastPlayed", "never", Value::Null),
            c("firstPlayedYear", "is", json!(2024)),
            c("firstPlayedYear", "atLeast", json!(2020)),
            c("firstPlayedYear", "atMost", json!(2024)),
            c("firstPlayedYear", "between", json!([2020, 2024])),
            c("firstPlayedYear", "inRange", json!([2020, 2024])),
            c("source", "is", json!("streamed")),
            c("source", "isNot", json!("local")),
            c("source", "is", json!("downloaded")),
        ];
        for cond in ok_conds {
            let r = rules(MatchMode::All, vec![cond.clone()]);
            assert!(validate(&r).is_ok(), "{cond:?} -> {:?}", validate(&r));
        }
    }

    #[test]
    fn validate_rejects_bad_shapes() {
        let bad = [
            c("", "is", json!("x")),
            c("tempo", "is", json!("x")),
            c("title", "", json!("x")),
            c("title", "atLeast", json!("x")),
            c("title", "contains", json!("")),
            c("title", "contains", json!(5)),
            c("year", "atLeast", json!(2020)),
            c("year", "is", json!("soon")),
            c("year", "is", json!(-1)),
            c("year", "between", json!({"min": 2020})),
            c("year", "between", json!([2025, 2020])),
            c("duration", "is", json!(100)),
            c("duration", "between", json!({"min": -1, "max": 10})),
            c("plays", "atLeast", json!(-1)),
            c("plays", "atLeast", json!("many")),
            c("plays", "between", json!([1, 2])),
            c("minutesListened", "is", json!(1)),
            c("lastPlayed", "inLastDays", json!(-5)),
            c("lastPlayed", "atLeast", json!(5)),
            c("firstPlayedYear", "never", Value::Null),
            c("source", "is", json!("vinyl")),
            c("source", "contains", json!("local")),
        ];
        for cond in bad {
            let r = rules(MatchMode::All, vec![cond.clone()]);
            assert!(validate(&r).is_err(), "{cond:?} should be rejected");
        }
        // never may carry any value (ignored)
        assert!(validate(&rules(MatchMode::All, vec![c("lastPlayed", "never", json!(""))])).is_ok());
        // rule ceiling
        let many = vec![c("plays", "atLeast", json!(1)); MAX_CONDITIONS + 1];
        assert!(validate(&rules(MatchMode::All, many)).is_err());
        let at_ceiling = vec![c("plays", "atLeast", json!(1)); MAX_CONDITIONS];
        assert!(validate(&rules(MatchMode::All, at_ceiling)).is_ok());
    }

    // --- JSON round-trip + tolerance ---

    #[test]
    fn rules_json_round_trips_and_ignores_unknown_shape_details() {
        let r = rules(
            MatchMode::Any,
            vec![c("title", "contains", json!("night")), c("lastPlayed", "never", Value::Null)],
        );
        let out = r.to_json();
        let back = SmartRules::from_json(&out);
        assert_eq!(back, r);
        let parsed: Value = serde_json::from_str(&out).unwrap();
        assert_eq!(parsed["version"], 1);
        assert_eq!(parsed["match"], "any");
        assert_eq!(parsed["conditions"].as_array().unwrap().len(), 2);

        // default shape
        let d = SmartRules::default();
        assert_eq!(d.version, RULES_VERSION);
        assert_eq!(d.match_mode, MatchMode::All);
        assert!(d.conditions.is_empty());
        assert!(matches(&demo(), &d, NOW));

        // missing fields take defaults
        let minimal =
            SmartRules::from_json(r#"{"conditions":[{"field":"plays","op":"atLeast","value":2}]}"#);
        assert_eq!(minimal.version, 1);
        assert_eq!(minimal.match_mode, MatchMode::All);
        assert_eq!(minimal.conditions.len(), 1);
        assert_eq!(minimal.conditions[0].field, "plays");

        // unknown top-level and condition fields are ignored
        let future = SmartRules::from_json(
            r#"{"version":9,"match":"any","futureThing":true,
                "conditions":[{"field":"title","op":"is","value":"x","color":"red"}]}"#,
        );
        assert_eq!(future.version, RULES_VERSION);
        assert_eq!(future.match_mode, MatchMode::Any);
        assert_eq!(future.conditions[0].field, "title");
        assert!(future.to_json().contains("\"version\":1"));

        // garbage becomes the empty rule set
        for junk in ["", "not json", "[]", "{\"match\":\"sometimes\"}", "{\"conditions\":7}"] {
            assert_eq!(SmartRules::from_json(junk), SmartRules::default(), "{junk}");
        }
    }

    // --- sorting + limits ---

    fn sort_fixture() -> Vec<PoolSong> {
        let mut a = entry("a", "beta", "Zed", "Al", 2020, 200, SourceKind::Streamed);
        a.plays = 5;
        a.last_played = 100;
        a.first_played = 500;
        let mut b = entry("b", "Alpha", "adam", "Al", 2020, 200, SourceKind::Streamed);
        b.plays = 5;
        b.last_played = 100;
        b.first_played = 400;
        let mut c = entry("c", "alpha", "Adam", "Al", 2020, 200, SourceKind::Streamed);
        c.plays = 5;
        c.last_played = 300;
        c.first_played = 900;
        let mut d = entry("d", "gamma", "Beta", "Al", 2020, 200, SourceKind::Streamed);
        d.plays = 9;
        d.last_played = 50;
        d.first_played = 100;
        vec![d, c, b, a]
    }

    fn ids(items: &[PoolSong]) -> Vec<&str> {
        items.iter().map(|p| p.song.video_id.as_str()).collect()
    }

    #[test]
    fn sort_orders_and_tie_breaks() {
        // plays desc, then last_played desc, then title lower, then video_id
        let mut v = sort_fixture();
        sort_pool(&mut v, SmartSort::Plays, 0);
        assert_eq!(ids(&v), vec!["d", "c", "b", "a"]);

        let mut v = sort_fixture();
        sort_pool(&mut v, SmartSort::LastPlayed, 0);
        assert_eq!(ids(&v), vec!["c", "b", "a", "d"]);

        let mut v = sort_fixture();
        sort_pool(&mut v, SmartSort::FirstPlayed, 0);
        assert_eq!(ids(&v), vec!["c", "a", "b", "d"]);

        let mut v = sort_fixture();
        sort_pool(&mut v, SmartSort::Title, 0);
        // "Alpha" (b) and "alpha" (c) tie on lowercase title -> video_id; "beta" next; "gamma" last
        assert_eq!(ids(&v), vec!["b", "c", "a", "d"]);

        let mut v = sort_fixture();
        sort_pool(&mut v, SmartSort::Artist, 0);
        // adam (artist of b) vs Adam (c) tie -> title "Alpha" vs "alpha" tie -> video_id
        assert_eq!(ids(&v), vec!["b", "c", "d", "a"]);

        // random is deterministic for a seed and depends on it
        let mut r1 = sort_fixture();
        sort_pool(&mut r1, SmartSort::Random, 42);
        let mut r2 = sort_fixture();
        sort_pool(&mut r2, SmartSort::Random, 42);
        assert_eq!(ids(&r1), ids(&r2));
        let mut r3 = sort_fixture();
        sort_pool(&mut r3, SmartSort::Random, 43);
        assert_ne!(ids(&r1), ids(&r3));
        let mut sorted = ids(&r1);
        sorted.sort_unstable();
        assert_eq!(sorted, vec!["a", "b", "c", "d"]);
    }

    #[test]
    fn sort_parse_falls_back_to_plays() {
        assert_eq!(SmartSort::parse("lastPlayed"), SmartSort::LastPlayed);
        assert_eq!(SmartSort::parse("last_played"), SmartSort::LastPlayed);
        assert_eq!(SmartSort::parse("FIRSTPLAYED"), SmartSort::FirstPlayed);
        assert_eq!(SmartSort::parse("title"), SmartSort::Title);
        assert_eq!(SmartSort::parse("artist"), SmartSort::Artist);
        assert_eq!(SmartSort::parse("random"), SmartSort::Random);
        assert_eq!(SmartSort::parse("nonsense"), SmartSort::Plays);
        assert_eq!(SmartSort::parse(""), SmartSort::Plays);
        assert_eq!(SmartSort::LastPlayed.as_str(), "lastPlayed");
        assert_eq!(SmartSort::FirstPlayed.as_str(), "firstPlayed");
    }

    #[test]
    fn select_filters_sorts_and_limits() {
        let mut pool = sort_fixture();
        pool[0].plays = 9;
        let all = rules(MatchMode::All, vec![]);
        let got = select(&pool, &all, SmartSort::Plays, Some(2), 0, NOW);
        assert_eq!(got.iter().map(|s| s.video_id.as_str()).collect::<Vec<_>>(), vec!["d", "c"]);
        let got = select(&pool, &all, SmartSort::Plays, None, 0, NOW);
        assert_eq!(got.len(), 4);
        let only_z = rules(MatchMode::All, vec![c("artist", "is", json!("zed"))]);
        let got = select(&pool, &only_z, SmartSort::Title, Some(50), 0, NOW);
        assert_eq!(got.iter().map(|s| s.video_id.as_str()).collect::<Vec<_>>(), vec!["a"]);
        let none = rules(MatchMode::All, vec![c("plays", "atLeast", json!(1000))]);
        assert!(select(&pool, &none, SmartSort::Plays, None, 0, NOW).is_empty());
    }

    // --- pool from the database ---

    fn local_track(path: &str, title: &str, artist: &str, year: i64, dur: i64) -> LocalTrack {
        LocalTrack {
            path: path.into(),
            title: title.into(),
            artist: artist.into(),
            album: "Local Album".into(),
            album_key: "local--local-album".into(),
            album_artist: None,
            track_no: 1,
            disc_no: 0,
            duration_secs: dur,
            cover: None,
            mtime: 1,
            year,
            genre: String::new(),
            bitrate: 0,
            size_bytes: 0,
        }
    }

    fn insert_offline(db: &Db, song: &SongItem, dur: i64, at: i64) {
        let json = serde_json::to_string(song).unwrap();
        db.with_conn(|c| {
            c.execute(
                "INSERT INTO offline_tracks(video_id, path, song_json, itag, quality, bytes,
                 duration_secs, downloaded_at, verified_at, status, error)
                 VALUES (?1, ?2, ?3, 0, 'high', 0, ?4, ?5, NULL, 'ready', NULL)",
                rusqlite::params![
                    song.video_id,
                    format!("C:/dl/{}.webm", song.video_id),
                    json,
                    dur,
                    at
                ],
            )
            .map(drop)
        })
        .unwrap();
    }

    fn listen(db: &Db, song: &SongItem, at: i64, secs: i64) {
        let json = serde_json::to_string(song).unwrap();
        db.record_listen(&song.video_id, &json, at, secs).unwrap();
    }

    #[test]
    fn build_pool_merges_sources_dedupes_and_attaches_aggregates() {
        let db = db();
        // local track
        db.put_local_tracks(&[local_track(
            "C:/music/a.mp3",
            "Local One",
            "Local Artist",
            1999,
            210,
        )]);
        // downloaded stream
        let mut dl = yt("dl1", "Downloaded One", &[("Dee", Some("UCdl"))], "DL Album");
        dl.year = Some("2018".into());
        dl.duration = Some("4:00".into());
        dl.thumbnail = Some("dl-thumb".into());
        insert_offline(&db, &dl, 240, NOW - 100);
        // streamed listen (3 plays, one outside, two inside)
        let st = yt("st1", "Old Stream Title", &[("Ess", Some("UCst"))], "ST Album");
        listen(&db, &st, NOW - 5000, 30);
        listen(&db, &st, NOW - 4000, 30);
        listen(&db, &st, NOW - 3000, 30);
        // newer metadata for the same streamed song
        let mut st_new = st.clone();
        st_new.title = "New Stream Title".into();
        st_new.year = Some("2021".into());
        listen(&db, &st_new, NOW - 2000, 30);
        // a downloaded song that was also streamed: stay Downloaded, metadata follows history
        let mut dl_play = dl.clone();
        dl_play.title = "Downloaded One (Live)".into();
        listen(&db, &dl_play, NOW - 1000, 10);
        // local track that was played: stays Local with its tag year, gets totals
        let local_song =
            local::to_song(&local_track("C:/music/a.mp3", "Local One", "Local Artist", 1999, 210));
        listen(&db, &local_song, NOW - 900, 20);
        // a song only in a local playlist snapshot
        let snap = yt("pl1", "Playlist Only", &[("Pee", Some("UCpl"))], "PL Album");
        let pid = db.create_local_playlist("Mix", NOW - 10).unwrap();
        db.add_local_playlist_tracks(
            pid,
            &[("pl1".into(), serde_json::to_string(&snap).unwrap())],
            NOW,
        )
        .unwrap();
        // another snapshot of a downloaded id: stays Downloaded
        let pid2 = db.create_local_playlist("Mix2", NOW - 9).unwrap();
        db.add_local_playlist_tracks(
            pid2,
            &[("dl1".into(), serde_json::to_string(&dl).unwrap())],
            NOW,
        )
        .unwrap();

        let pool = build_pool(&db);
        let by_id: HashMap<&str, &PoolSong> =
            pool.iter().map(|p| (p.song.video_id.as_str(), p)).collect();
        assert_eq!(pool.len(), 4);

        let local_key = "LOCAL:C:/music/a.mp3";
        let lp = by_id[local_key];
        assert_eq!(lp.source, SourceKind::Local);
        assert_eq!(lp.year, 1999);
        assert_eq!(lp.duration_secs, 210);
        assert_eq!(lp.plays, 1);
        assert_eq!(lp.secs, 20);

        let d = by_id["dl1"];
        assert_eq!(d.source, SourceKind::Downloaded);
        assert_eq!(d.song.title, "Downloaded One (Live)");
        assert_eq!(d.year, 2018);
        assert_eq!(d.duration_secs, 240);
        assert_eq!(d.plays, 1);
        assert_eq!(d.secs, 10);

        let s = by_id["st1"];
        assert_eq!(s.source, SourceKind::Streamed);
        assert_eq!(s.song.title, "New Stream Title");
        assert_eq!(s.year, 2021);
        assert_eq!(s.plays, 4);
        assert_eq!(s.secs, 120);
        assert_eq!(s.first_played, NOW - 5000);
        assert_eq!(s.last_played, NOW - 2000);
        assert!(s.first_year >= 2020);

        let p = by_id["pl1"];
        assert_eq!(p.source, SourceKind::Streamed);
        assert_eq!(p.plays, 0);
        assert_eq!(p.song.title, "Playlist Only");
    }

    // --- persistence: save / list / get / delete ---

    #[test]
    fn save_normalises_input_and_persists() {
        let db = db();
        let dto = save(
            &db,
            SmartPlaylistInput {
                name: "  Late Night  ".into(),
                icon: "../music!@#".into(),
                rules: SmartRules {
                    version: 7,
                    match_mode: MatchMode::Any,
                    conditions: vec![c("artist", "contains", json!("M83"))],
                },
                sort: Some("lastPlayed".into()),
                limit: Some(0),
                pinned: true,
                ..Default::default()
            },
            NOW,
        )
        .unwrap();
        assert_eq!(dto.name, "Late Night");
        assert_eq!(dto.icon, "music");
        assert_eq!(dto.rules.version, RULES_VERSION);
        assert_eq!(dto.rules.match_mode, MatchMode::Any);
        assert_eq!(dto.sort, SmartSort::LastPlayed);
        assert_eq!(dto.limit, None); // 0 means unlimited
        assert!(dto.pinned);
        assert_eq!(dto.created_at, NOW);
        assert_eq!(dto.updated_at, NOW);

        let again = get(&db, dto.id).unwrap();
        assert_eq!(again, dto);

        // limit over the ceiling clamps; unknown sort falls back
        let big = save(
            &db,
            SmartPlaylistInput {
                name: "Big".into(),
                rules: SmartRules::default(),
                sort: Some("bogus".into()),
                limit: Some(999_999),
                ..Default::default()
            },
            NOW + 1,
        )
        .unwrap();
        assert_eq!(big.limit, Some(MAX_LIMIT));
        assert_eq!(big.sort, SmartSort::Plays);
        assert_eq!(big.icon, "");

        // update in place
        let updated = save(
            &db,
            SmartPlaylistInput {
                id: Some(dto.id),
                name: "Late Night 2".into(),
                rules: SmartRules::default(),
                limit: Some(50),
                pinned: false,
                ..Default::default()
            },
            NOW + 5,
        )
        .unwrap();
        assert_eq!(updated.id, dto.id);
        assert_eq!(updated.name, "Late Night 2");
        assert_eq!(updated.created_at, NOW);
        assert_eq!(updated.updated_at, NOW + 5);
        assert_eq!(updated.limit, Some(50));

        // pinned first, then most recently updated
        let listed = list(&db);
        // Pinned rows come first regardless of update time (SQL: pinned DESC, updated_at DESC, id DESC).
        assert_eq!(
            listed.iter().map(|d| d.name.as_str()).collect::<Vec<_>>(),
            vec!["Late Night 2", "Big"]
        );

        // deleting
        delete(&db, big.id).unwrap();
        assert_eq!(get(&db, big.id).unwrap_err(), GONE);
        assert_eq!(delete(&db, big.id).unwrap_err(), GONE);
    }

    #[test]
    fn save_rejects_bad_input() {
        let db = db();
        let base = |name: &str, rules: SmartRules| SmartPlaylistInput {
            name: name.into(),
            rules,
            ..Default::default()
        };
        assert!(save(&db, base("   ", SmartRules::default()), NOW).is_err());
        assert!(save(&db, base(&"x".repeat(81), SmartRules::default()), NOW).is_err());
        assert!(save(&db, base(&"x".repeat(80), SmartRules::default()), NOW).is_ok());
        let bad_rules = rules(MatchMode::All, vec![c("tempo", "is", json!("fast"))]);
        assert!(save(&db, base("Bad", bad_rules), NOW).is_err());
        // updating a row that no longer exists reports the friendly error
        let missing = SmartPlaylistInput { id: Some(4242), ..base("Ghost", SmartRules::default()) };
        assert_eq!(save(&db, missing, NOW).unwrap_err(), GONE);
        // Only the valid 80-char save from above landed; every rejected input left no row.
        assert_eq!(list(&db).len(), 1);
    }

    #[test]
    fn tracks_evaluate_live_and_page_shapes_the_playlist() {
        let db = db();
        let m83 = yt("a1", "Midnight City", &[("M83", Some("UCm83"))], "Hurry Up");
        let other = yt("a2", "Other Song", &[("Someone", Some("UCx"))], "X");
        listen(&db, &m83, NOW - 100, 60);
        listen(&db, &m83, NOW - 50, 60);
        listen(&db, &other, NOW - 40, 60);

        let dto = save(
            &db,
            SmartPlaylistInput {
                name: "M83 Most".into(),
                rules: rules(MatchMode::All, vec![c("artist", "contains", json!("m83"))]),
                sort: Some("plays".into()),
                ..Default::default()
            },
            NOW,
        )
        .unwrap();
        let got = tracks(&db, dto.id, NOW).unwrap();
        assert_eq!(got.total, 1);
        assert_eq!(got.items[0].video_id, "a1");

        // playing another M83 song makes it appear without touching the playlist row
        let newer = yt("a3", "Outro", &[("M83", Some("UCm83"))], "Hurry Up");
        listen(&db, &newer, NOW - 10, 60);
        let got = tracks(&db, dto.id, NOW).unwrap();
        assert_eq!(got.total, 2);
        assert_eq!(got.items[0].video_id, "a1"); // 2 plays beats 1
        assert_eq!(got.items[1].video_id, "a3");

        let pg = page(&db, dto.id, NOW).unwrap();
        assert_eq!(pg.title.as_deref(), Some("M83 Most"));
        assert_eq!(pg.subtitle.as_deref(), Some("2 songs"));
        assert!(!pg.owned);
        assert!(pg.continuation.is_none());
        assert_eq!(pg.items.len(), 2);

        assert_eq!(tracks(&db, 999, NOW).unwrap_err(), GONE);
        assert_eq!(page(&db, 999, NOW).unwrap_err(), GONE);

        // limit applies before total
        let limited = save(
            &db,
            SmartPlaylistInput {
                name: "One".into(),
                rules: rules(MatchMode::All, vec![]),
                limit: Some(1),
                ..Default::default()
            },
            NOW,
        )
        .unwrap();
        let got = tracks(&db, limited.id, NOW).unwrap();
        assert_eq!(got.total, 1);
        assert_eq!(got.items.len(), 1);

        // cards carry the count and face
        let cards = cards(&db, NOW);
        assert_eq!(cards.len(), 2);
        let m83_card =
            cards.iter().find(|c| c.id == format!("{SMART_PLAYLIST_PREFIX}{}", dto.id)).unwrap();
        assert_eq!(m83_card.title, "M83 Most");
        assert_eq!(m83_card.subtitle.as_deref(), Some("2 songs"));
        assert_eq!(m83_card.kind, "playlist");
    }

    #[test]
    fn preview_is_tolerant_and_clamps() {
        let db = db();
        for i in 0..8 {
            let id = format!("s{i}");
            let s = yt(&id, &format!("Song {i}"), &[("Artist", Some("UCa"))], "Al");
            listen(&db, &s, NOW - 100 - i, 30);
        }
        let all = SmartRules::default();
        let p = preview(&db, &all, None, None, None, NOW);
        assert_eq!(p.total, 8);
        assert_eq!(p.items.len(), 5); // default max_items 5

        let p = preview(&db, &all, Some("title"), None, Some(3), NOW);
        assert_eq!(p.total, 8);
        assert_eq!(p.items.len(), 3);
        assert_eq!(p.items[0].title, "Song 0");

        // max_items clamps to 1..=50
        assert_eq!(preview(&db, &all, None, Some(2), Some(0), NOW).items.len(), 1);
        assert_eq!(preview(&db, &all, None, Some(2), Some(0), NOW).total, 2);
        let many = preview(&db, &all, None, None, Some(500), NOW);
        assert_eq!(many.items.len(), 8);

        // a half-built rule never errors, it just matches nothing
        let broken = rules(MatchMode::All, vec![c("title", "contains", Value::Null)]);
        let p = preview(&db, &broken, None, None, None, NOW);
        assert_eq!(p.total, 0);
        assert!(p.items.is_empty());

        // limit is respected in total and items
        let p = preview(&db, &all, None, Some(0), Some(4), NOW);
        assert_eq!(p.total, 8);
        let p = preview(&db, &all, None, Some(1), Some(4), NOW);
        assert_eq!(p.total, 1);
        assert_eq!(p.items.len(), 1);
    }

    // --- Daily Mixes ---

    fn seed_mix_db() -> Db {
        let db = db();
        // Anchor A with 3 songs, B with 2, C with 1
        for (id, title, artist, artist_id) in [
            ("a1", "A One", "Ancho", "UCa"),
            ("a2", "A Two", "Ancho", "UCa"),
            ("a3", "A Three", "Ancho", "UCa"),
            ("b1", "B One", "Bee", "UCb"),
            ("b2", "B Two", "Bee", "UCb"),
            ("c1", "C One", "Cee", "UCc"),
        ] {
            let s = yt(id, title, &[(artist, Some(artist_id))], "Album");
            listen(&db, &s, NOW - 1000, 120);
            listen(&db, &s, NOW - 900, 120);
        }
        // a collab A & Bee gives co-occurrence between them, played once
        let collab = yt("ab", "Together", &[("Ancho", Some("UCa")), ("Bee", Some("UCb"))], "Duo");
        listen(&db, &collab, NOW - 800, 60);
        db
    }

    #[test]
    fn co_occurrence_counts_symmetrically_for_credits_and_local_playlists() {
        let db = seed_mix_db();
        let songs = vec![
            yt("ab", "Together", &[("Ancho", Some("UCa")), ("Bee", Some("UCb"))], "Duo"),
            yt("solo", "Solo", &[("Ancho", Some("UCa"))], "X"),
        ];
        let co = co_occurrence(&db, &songs);
        assert_eq!(co.count("ancho", "bee"), 1);
        assert_eq!(co.count("bee", "ancho"), 1);
        assert_eq!(co.count("ancho", "ancho"), 0);
        assert_eq!(co.neighbors("ancho"), vec!["Bee".to_string()]);

        // a local playlist with three artists bumps every ordered pair once
        let pid = db.create_local_playlist("Road", NOW).unwrap();
        let rows = [
            ("p1", yt("p1", "P1", &[("Ancho", Some("UCa"))], "X")),
            ("p2", yt("p2", "P2", &[("Zed", Some("UCz"))], "X")),
            ("p3", yt("p3", "P3", &[("Zed", Some("UCz"))], "X")),
            ("p4", yt("p4", "P4", &[("Mia", Some("UCm"))], "X")),
        ]
        .iter()
        .map(|(id, s)| ((*id).to_string(), serde_json::to_string(s).unwrap()))
        .collect::<Vec<_>>();
        db.add_local_playlist_tracks(pid, &rows, NOW).unwrap();
        let co = co_occurrence(&db, &[]);
        // union is {ancho, zed, mia}: each ordered pair once, duplicates of Zed collapsed
        assert_eq!(co.count("ancho", "zed"), 1);
        assert_eq!(co.count("zed", "mia"), 1);
        assert_eq!(co.count("mia", "ancho"), 1);
        assert_eq!(co.count("zed", "zed"), 0);
        assert_eq!(co.count("ancho", "mia"), 1);
        assert_eq!(co.count("ancho", "bee"), 0);
        // every count is mirrored
        assert_eq!(co.count("zed", "ancho"), co.count("ancho", "zed"));
    }

    #[test]
    fn candidate_score_rewards_anchor_links_and_freshness() {
        let mut co = CoOccurrence::default();
        co.add_group(&[("m83".into(), "M83".into()), ("bee".into(), "Bee".into())]);
        let anchor = "m83";
        let id = Some("UCm83");
        let mut fresh = demo();
        fresh.last_played = NOW - 2 * DAY_SECS;
        let mut stale = demo();
        stale.last_played = NOW - 40 * DAY_SECS;
        let mut never = demo();
        never.last_played = 0;
        let anchor_song = candidate_score(&fresh, anchor, id, &co, NOW);
        assert_eq!(anchor_song, 100.0 * 0.4);
        assert_eq!(candidate_score(&stale, anchor, id, &co, NOW), 100.0 * 1.3);
        assert_eq!(candidate_score(&never, anchor, id, &co, NOW), 100.0 * 1.5);
        // match by channel id even when the display name differs
        let mut other = demo();
        other.song.artists = "M83 (channel)".into();
        other.song.artist_runs = vec![innertube::models::metadata::ArtistRun {
            text: "M83 (channel)".into(),
            id: Some("UCm83".into()),
        }];
        other.last_played = NOW - 10 * DAY_SECS;
        assert_eq!(candidate_score(&other, anchor, id, &co, NOW), 100.0);
        // neighbour: base 1 + 1 link * 4
        let mut neighbour = entry("n", "N", "Someone", "Al", 0, 100, SourceKind::Streamed);
        neighbour.song = yt("n", "N", &[("Bee", Some("UCb"))], "Al");
        neighbour.last_played = NOW - 10 * DAY_SECS;
        assert_eq!(candidate_score(&neighbour, anchor, id, &co, NOW), 5.0);
        // recency buckets 7-30 days = 1.0, <7 = 0.4, >30 = 1.3, never = 1.5
        assert_eq!(recency_multiplier(NOW - 7 * DAY_SECS, NOW), 1.0);
        assert_eq!(recency_multiplier(NOW - 30 * DAY_SECS, NOW), 1.0);
        assert_eq!(recency_multiplier(NOW - 6 * DAY_SECS, NOW), 0.4);
        assert_eq!(recency_multiplier(NOW - 31 * DAY_SECS, NOW), 1.3);
        assert_eq!(recency_multiplier(0, NOW), 1.5);
    }

    #[test]
    fn daily_mixes_empty_history_gives_nothing_and_caches_nothing() {
        let db = db();
        let day = db.local_day(NOW);
        assert!(daily_mixes(&db, NOW).is_empty());
        assert!(db.mix_cache_get(&day).is_none());
    }

    #[test]
    fn daily_mixes_are_deterministic_anchored_and_complete() {
        let db = seed_mix_db();
        let day = db.local_day(NOW);
        let mixes = daily_mixes(&db, NOW);
        assert_eq!(mixes.len(), 3); // three distinct artists -> three mixes
        for (i, m) in mixes.iter().enumerate() {
            assert_eq!(m.index, i + 1);
            assert_eq!(m.title, format!("Daily Mix {}", i + 1));
            assert_eq!(m.id, format!("{DAILY_MIX_PREFIX}{}", i + 1));
            assert_eq!(m.day, day);
            assert!(!m.items.is_empty());
            assert!(m.items.len() <= MIX_SIZE);
            // no duplicates inside one mix
            let ids: HashSet<&str> = m.items.iter().map(|s| s.video_id.as_str()).collect();
            assert_eq!(ids.len(), m.items.len());
            let first = stats::credits(&m.items[0])[0].1.clone();
            assert_eq!(m.artist, m.subtitle.split(", ").next().unwrap().to_string());
            let _ = first;
        }
        // deterministic: second call (cached) matches exactly
        assert_eq!(daily_mixes(&db, NOW), mixes);
        // even after wiping the cache, regeneration for the same day and time is identical
        db.with_conn(|c| c.execute("DELETE FROM mixes_cache", [])).unwrap();
        assert_eq!(daily_mixes(&db, NOW), mixes);

        // anchors are the top artists by plays: Ancho, Bee, Cee (4, 3, 2 plays)
        assert_eq!(mixes[0].artist, "Ancho");
        assert_eq!(mixes[1].artist, "Bee");
        assert_eq!(mixes[2].artist, "Cee");
        // Ancho's mix leads with Ancho songs and its subtitle names co-occurring Bee
        assert!(stats::credits(&mixes[0].items[0]).iter().any(|(_, n)| n == "Ancho"));
        assert_eq!(mixes[0].subtitle, "Ancho, Bee");
        assert_eq!(mixes[0].artist_id.as_deref(), Some("UCa"));
    }

    #[test]
    fn daily_mixes_cache_rolls_over_and_clears_with_history() {
        let db = seed_mix_db();
        let now = NOW;
        let day1 = db.local_day(now);
        let mixes1 = daily_mixes(&db, now);
        assert!(!mixes1.is_empty());
        assert!(db.mix_cache_get(&day1).is_some());

        // same day: cached payload wins even if the data underneath changes
        let extra = yt("z1", "Zed Song", &[("Zed", Some("UCz"))], "Z");
        listen(&db, &extra, now + 1, 600);
        listen(&db, &extra, now + 2, 600);
        listen(&db, &extra, now + 3, 600);
        let cached = daily_mixes(&db, now + 10);
        assert_eq!(cached, mixes1);
        assert!(!cached.iter().any(|m| m.artist == "Zed"));

        // next day: regenerated (`Zed` now has plays and appears), old cache row is gone
        let tomorrow = now + DAY_SECS;
        let day2 = db.local_day(tomorrow);
        assert_ne!(day1, day2);
        let mixes2 = daily_mixes(&db, tomorrow);
        assert!(mixes2.iter().all(|m| m.day == day2));
        assert!(db.mix_cache_get(&day1).is_none());
        assert!(db.mix_cache_get(&day2).is_some());
        assert!(mixes2.len() <= MIX_COUNT_MAX);

        // clearing history drops the mixes and the cache
        db.clear_listens();
        assert!(db.mix_cache_get(&day2).is_none());
        assert!(daily_mixes(&db, tomorrow).is_empty());
    }

    #[test]
    fn daily_mixes_need_artist_credits_and_cap_at_six() {
        let db = db();
        // eight artists with one song each -> capped at six mixes
        for i in 0..8 {
            let name = format!("Artist{i}");
            let id = format!("id{i}");
            let s =
                yt(&format!("m{i}"), &format!("Track {i}"), &[(&name, Some(id.as_str()))], "Al");
            listen(&db, &s, NOW - 500 - i, 60);
        }
        // a song with no artist credit never becomes a candidate
        let no_credit = SongItem {
            video_id: "orphan".into(),
            title: "Orphan".into(),
            artists: "".into(),
            album: Some("Al".into()),
            ..Default::default()
        };
        listen(&db, &no_credit, NOW - 10, 60);
        let mixes = daily_mixes(&db, NOW);
        assert_eq!(mixes.len(), MIX_COUNT_MAX);
        for m in &mixes {
            // Other credited songs may fill out a mix as candidates; the uncredited one never may.
            assert!(!m.items.iter().any(|s| s.video_id == "orphan"));
        }
        // fewer than three distinct artists gives fewer mixes: one artist alone -> one mix
        let db2 = Db::open(Path::new(":memory:")).unwrap();
        let solo = yt("s1", "Solo", &[("Only", Some("UCo"))], "Al");
        listen(&db2, &solo, NOW - 50, 60);
        let mixes = daily_mixes(&db2, NOW);
        assert_eq!(mixes.len(), 1);
        assert_eq!(mixes[0].artist, "Only");
        assert_eq!(mixes[0].subtitle, "Only");
    }
}
