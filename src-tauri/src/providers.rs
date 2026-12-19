//! Import provider registry (S2, feature 7).
//!
//! One entry point for every source an import can come from: Spotify (link, export, CSV, account
//! sync), YouTube Music (public playlist/album links through InnerTube), Deezer (public JSON),
//! Apple Music (embedded page data), Tidal (embedded session metadata, experimental) and generic /
//! Last.fm CSV/TSV. Each provider returns the existing [`SourceList`] / [`SourceTrack`] shape so
//! the matching, review and create pipeline in `import.rs` stays unchanged.
//!
//! Cross-cutting rules: the shared [`crate::http`] client, a 30 s timeout, one retry on 429/5xx
//! with a short backoff, an 8 MiB response cap, and at most 5000 tracks per list. Errors are short
//! codes the UI words in the user's language (`private`, `empty`, `unsupported_link`,
//! `rate_limited`, `too_large`, `unreadable`, ...).

use std::sync::Mutex;
use std::time::Duration;

use innertube::SongItem;
use reqwest::header::{RETRY_AFTER, USER_AGENT};
use reqwest::StatusCode;
use serde::{Deserialize, Serialize};
use serde_json::Value;

use crate::http;
use crate::spotify::{self, Library, ListKind, SourceList, SourceTrack};
use crate::state::AppState;

const TIMEOUT: Duration = Duration::from_secs(30);
const MAX_BYTES: usize = 8 * 1024 * 1024;
pub const MAX_TRACKS: usize = 5000;

// --- providers -----------------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum Provider {
    Spotify,
    YoutubeMusic,
    Deezer,
    AppleMusic,
    Tidal,
    Csv,
}

impl Provider {
    pub fn id(self) -> &'static str {
        match self {
            Provider::Spotify => "spotify",
            Provider::YoutubeMusic => "youtube_music",
            Provider::Deezer => "deezer",
            Provider::AppleMusic => "apple_music",
            Provider::Tidal => "tidal",
            Provider::Csv => "csv",
        }
    }
}

fn url_of(input: &str) -> Option<reqwest::Url> {
    let text = input.trim();
    if text.is_empty() {
        return None;
    }
    let with_scheme =
        if text.contains("://") { text.to_owned() } else { format!("https://{text}") };
    reqwest::Url::parse(&with_scheme).ok()
}

fn host_is(url: &reqwest::Url, hosts: &[&str]) -> bool {
    let Some(host) = url.host_str() else { return false };
    let host = host.trim_start_matches("www.").to_ascii_lowercase();
    hosts.iter().any(|h| *h == host)
}

/// The provider a pasted link belongs to, by host alone. `None` for hosts no provider reads.
pub fn detect(input: &str) -> Option<Provider> {
    if spotify::parse_link(input).is_some() {
        return Some(Provider::Spotify);
    }
    let url = url_of(input)?;
    if host_is(&url, &["music.youtube.com", "youtube.com", "m.youtube.com", "youtu.be"]) {
        return Some(Provider::YoutubeMusic);
    }
    if host_is(&url, &["deezer.com"]) {
        return Some(Provider::Deezer);
    }
    if host_is(&url, &["music.apple.com", "geo.music.apple.com"]) {
        return Some(Provider::AppleMusic);
    }
    if host_is(&url, &["tidal.com", "listen.tidal.com"]) {
        return Some(Provider::Tidal);
    }
    None
}

// --- shared HTTP conventions ---------------------------------------------------------------------

fn retry_after(resp: &reqwest::Response) -> Duration {
    let secs = resp
        .headers()
        .get(RETRY_AFTER)
        .and_then(|v| v.to_str().ok())
        .and_then(|s| s.trim().parse::<u64>().ok())
        .unwrap_or(1);
    Duration::from_secs(secs.clamp(1, 5))
}

/// GET text with the registry's conventions: shared client, browser UA, 30 s timeout, one retry on
/// 429 (Respects Retry-After, bounded) or 5xx, 8 MiB cap. 401/403/404/410 read as `private`.
pub(crate) async fn get_limited(url: &str) -> Result<String, String> {
    let mut retried = false;
    loop {
        let resp = http::client()
            .get(url)
            .header(USER_AGENT, http::WEB_UA)
            .timeout(TIMEOUT)
            .send()
            .await
            .map_err(|e| e.to_string())?;
        let status = resp.status();
        if status == StatusCode::TOO_MANY_REQUESTS {
            if !retried {
                retried = true;
                tokio::time::sleep(retry_after(&resp)).await;
                continue;
            }
            return Err("rate_limited".into());
        }
        if status.is_server_error() {
            if !retried {
                retried = true;
                tokio::time::sleep(Duration::from_millis(700)).await;
                continue;
            }
            return Err(format!("HTTP {}", status.as_u16()));
        }
        if matches!(
            status,
            StatusCode::UNAUTHORIZED
                | StatusCode::FORBIDDEN
                | StatusCode::NOT_FOUND
                | StatusCode::GONE
        ) {
            return Err("private".into());
        }
        if !status.is_success() {
            return Err(format!("HTTP {}", status.as_u16()));
        }
        if resp.content_length().is_some_and(|n| n as usize > MAX_BYTES) {
            return Err("too_large".into());
        }
        let mut resp = resp;
        let mut out: Vec<u8> = Vec::new();
        while let Some(chunk) = resp.chunk().await.map_err(|e| e.to_string())? {
            if out.len() + chunk.len() > MAX_BYTES {
                return Err("too_large".into());
            }
            out.extend_from_slice(&chunk);
        }
        return String::from_utf8(out).map_err(|_| "unreadable".to_string());
    }
}

fn nonempty(s: &str) -> Option<String> {
    let s = s.trim();
    (!s.is_empty()).then(|| s.to_owned())
}

/// "Ella Fitzgerald & Louis Armstrong" → two artists. Matches how the Spotify reader splits.
fn split_artists(line: &str) -> Vec<String> {
    line.split(", ")
        .flat_map(|p| p.split(" & "))
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_owned)
        .collect()
}

/// "3:45", "1:02:03" or plain seconds in milliseconds.
fn parse_clock_ms(text: &str) -> Option<u64> {
    let text = text.trim();
    if text.is_empty() {
        return None;
    }
    let mut total: u64 = 0;
    let mut parts = 0;
    for piece in text.split(':') {
        let n: u64 = piece.trim().parse().ok()?;
        total = total.checked_mul(60)?.checked_add(n)?;
        parts += 1;
    }
    (parts <= 3 && total > 0).then_some(total * 1000)
}

fn cap_tracks(list: &mut SourceList) {
    if list.tracks.len() > MAX_TRACKS {
        list.tracks.truncate(MAX_TRACKS);
        list.truncated = true;
    }
}

/// Read a link from any provider. Errors are codes or a network error as text.
pub async fn read_link(state: &AppState, link: &str) -> Result<(Provider, Library), String> {
    let text = link.trim();
    if let Some((kind, id)) = spotify::parse_link(text) {
        let list = spotify::read_link(kind, &id).await?;
        return Ok((Provider::Spotify, Library { lists: vec![list] }));
    }
    match detect(text) {
        Some(Provider::YoutubeMusic) => {
            let target = yt_link(text).ok_or("not_a_list")?;
            let list = read_ytm(state, &target).await?;
            Ok((Provider::YoutubeMusic, Library { lists: vec![list] }))
        }
        Some(Provider::Deezer) => {
            let (kind, id) = deezer_link(text).ok_or("not_a_list")?;
            let list = read_deezer(kind, &id).await?;
            Ok((Provider::Deezer, Library { lists: vec![list] }))
        }
        Some(Provider::AppleMusic) => {
            let target = apple_link(text).ok_or("not_a_list")?;
            let list = read_apple(target).await?;
            Ok((Provider::AppleMusic, Library { lists: vec![list] }))
        }
        Some(Provider::Tidal) => {
            let (kind, id) = tidal_link(text).ok_or("not_a_list")?;
            let list = read_tidal(kind, &id).await?;
            Ok((Provider::Tidal, Library { lists: vec![list] }))
        }
        _ => Err("unsupported_link".into()),
    }
}

// --- files: Spotify export / CSV / TSV -----------------------------------------------------------

/// The mapping of CSV columns, 0-based into the file's header row. `title` is required; the rest
/// are optional so a bare list of "Title" lines still imports.
#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct CsvMap {
    pub title: Option<usize>,
    pub artist: Option<usize>,
    pub album: Option<usize>,
    pub duration: Option<usize>,
}

/// What the preview tells the UI about a CSV, for the manual remap step.
#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CsvInfo {
    pub headers: Vec<String>,
    pub mapping: CsvMap,
}

/// The last CSV read, kept so a manual remap re-parses the same bytes without a second drop.
static LAST_CSV: Mutex<Option<(Vec<u8>, String)>> = Mutex::new(None);

/// Header names lowercased with everything but letters and digits dropped.
fn header_key(h: &str) -> String {
    h.chars().filter(|c| c.is_ascii_alphanumeric()).map(|c| c.to_ascii_lowercase()).collect()
}

fn column(headers: &[String], names: &[&str]) -> Option<usize> {
    names.iter().find_map(|n| headers.iter().position(|h| h == n))
}

/// RFC 4180 delimiter sniff on the first non-empty line outside quotes: comma, tab or semicolon.
pub fn sniff_delimiter(text: &str) -> u8 {
    let first = text.lines().find(|l| !l.trim().is_empty()).unwrap_or("");
    let mut counts = [(b',', 0usize), (b'\t', 0usize), (b';', 0usize)];
    let mut quoted = false;
    for b in first.bytes() {
        if b == b'"' {
            quoted = !quoted;
        } else if !quoted {
            for (c, n) in counts.iter_mut() {
                if *c == b {
                    *n += 1;
                }
            }
        }
    }
    counts.iter().max_by_key(|(_, n)| *n).map(|(c, _)| *c).unwrap_or(b',')
}

fn auto_map(headers: &[String]) -> CsvMap {
    CsvMap {
        title: column(
            headers,
            &["trackname", "title", "songname", "name", "song", "track", "tracktitle", "songtitle"],
        ),
        artist: column(
            headers,
            &["artistnames", "artistname", "artists", "artist", "albumartist", "artistname1"],
        ),
        album: column(headers, &["albumname", "album", "albumtitle", "release"]),
        duration: column(
            headers,
            &["durationms", "trackdurationms", "duration", "durations", "length", "time"],
        ),
    }
}

fn parse_duration_cell(s: &str) -> Option<u64> {
    let s = s.trim();
    if let Some((m, sec)) = s.split_once(':') {
        let (m, sec): (u64, u64) = (m.trim().parse().ok()?, sec.trim().parse().ok()?);
        return Some((m * 60 + sec) * 1000);
    }
    let n: f64 = s.parse().ok()?;
    let n = n as u64;
    (n > 0).then_some(if n > 10_000 { n } else { n * 1000 })
}

/// Parse CSV/TSV bytes into a library. `map` overrides column detection when given.
pub fn parse_csv(
    bytes: &[u8],
    file_name: &str,
    map: Option<&CsvMap>,
) -> Result<(Library, CsvInfo), String> {
    let bytes = bytes.strip_prefix(b"\xEF\xBB\xBF").unwrap_or(bytes);
    let text_lossy = String::from_utf8_lossy(bytes);
    let delimiter = sniff_delimiter(&text_lossy);
    let mut rdr = csv::ReaderBuilder::new()
        .delimiter(delimiter)
        .flexible(true)
        .has_headers(true)
        .from_reader(bytes);
    let raw_headers: Vec<String> =
        rdr.headers().map_err(|_| "unreadable")?.iter().map(|h| h.trim().to_owned()).collect();
    if raw_headers.is_empty() || raw_headers.iter().all(|h| h.is_empty()) {
        return Err("unreadable".into());
    }
    let keys: Vec<String> = raw_headers.iter().map(|h| header_key(h)).collect();
    let mut mapping = map.cloned().unwrap_or_else(|| auto_map(&keys));
    // An explicit remap that points nowhere is a bad request, not an empty file.
    if let Some(t) = mapping.title {
        if t >= raw_headers.len() {
            return Err("csv_columns".into());
        }
    }
    let title_i = mapping.title.ok_or("csv_columns")?;
    for idx in [mapping.artist, mapping.album, mapping.duration].into_iter().flatten() {
        if idx >= raw_headers.len() {
            return Err("csv_columns".into());
        }
    }
    // Keep the mapping the parser actually used, so the UI shows the detected columns.
    mapping.title = Some(title_i);
    let explicit = column(&keys, &["explicit", "explicitlyrics"]);
    let playlist = column(&keys, &["playlistname", "playlist"]);
    let fallback = std::path::Path::new(file_name)
        .file_stem()
        .and_then(|s| s.to_str())
        .filter(|s| !s.is_empty())
        .unwrap_or("Imported playlist")
        .to_owned();

    let mut lists: Vec<(String, Vec<SourceTrack>, bool)> = Vec::new();
    for record in rdr.records().flatten() {
        let cell = |i: Option<usize>| i.and_then(|i| record.get(i)).map(str::trim).unwrap_or("");
        let Some(title) = nonempty(cell(Some(title_i))) else { continue };
        let name = nonempty(cell(playlist)).unwrap_or_else(|| fallback.clone());
        let track = SourceTrack {
            id: None,
            title,
            artists: split_artists(cell(mapping.artist)),
            album: nonempty(cell(mapping.album)),
            duration_ms: parse_duration_cell(cell(mapping.duration)),
            explicit: match cell(explicit).to_ascii_lowercase().as_str() {
                "true" | "yes" | "1" => Some(true),
                "false" | "no" | "0" => Some(false),
                _ => None,
            },
        };
        match lists.iter_mut().find(|(n, _, _)| *n == name) {
            Some((_, rows, _)) => rows.push(track),
            None => lists.push((name, vec![track], false)),
        }
    }
    let mut lib = Library::default();
    for (name, mut tracks, _) in lists {
        let mut truncated = false;
        if tracks.len() > MAX_TRACKS {
            tracks.truncate(MAX_TRACKS);
            truncated = true;
        }
        lib.lists.push(SourceList {
            kind: ListKind::Playlist,
            name,
            owner: None,
            cover: None,
            url: None,
            tracks,
            skipped: 0,
            truncated,
        });
    }
    lib.lists.retain(|l| !l.tracks.is_empty());
    if lib.lists.is_empty() {
        return Err("empty".into());
    }
    Ok((lib, CsvInfo { headers: raw_headers, mapping }))
}

fn is_csv_name(name: &str) -> bool {
    let lower = name.to_ascii_lowercase();
    lower.ends_with(".csv") || lower.ends_with(".tsv") || lower.ends_with(".tab")
}

/// First row of a CSV/TSV as trimmed header names, even when auto-detection finds no title column
/// (the hub still offers the manual remap step for those).
fn csv_headers(bytes: &[u8]) -> Option<Vec<String>> {
    let bytes = bytes.strip_prefix(b"\xEF\xBB\xBF").unwrap_or(bytes);
    let delimiter = sniff_delimiter(&String::from_utf8_lossy(bytes));
    let mut rdr = csv::ReaderBuilder::new()
        .delimiter(delimiter)
        .flexible(true)
        .has_headers(true)
        .from_reader(bytes);
    let headers: Vec<String> = rdr.headers().ok()?.iter().map(|h| h.trim().to_owned()).collect();
    if headers.is_empty() || headers.iter().all(|h| h.is_empty()) {
        return None;
    }
    Some(headers)
}

/// Read a file picked or dropped: a Spotify export zip/JSON, or a CSV/TSV from any service.
/// A CSV whose title column wasn't detected comes back as an empty library plus the header row,
/// so the dialog can open the manual remap step instead of dead-ending on an error.
pub fn read_file(bytes: &[u8], name: &str) -> Result<(Provider, Library, Option<CsvInfo>), String> {
    if bytes.starts_with(b"PK\x03\x04") || !is_csv_name(name) {
        let lib = spotify::read_file(bytes, name)?;
        return Ok((Provider::Spotify, lib, None));
    }
    match parse_csv(bytes, name, None) {
        Ok((lib, info)) => {
            *LAST_CSV.lock().unwrap() = Some((bytes.to_vec(), name.to_owned()));
            Ok((Provider::Csv, lib, Some(info)))
        }
        Err(e) if e == "csv_columns" => {
            let headers = csv_headers(bytes).ok_or("unreadable")?;
            let keys: Vec<String> = headers.iter().map(|h| header_key(h)).collect();
            let info = CsvInfo { headers, mapping: auto_map(&keys) };
            *LAST_CSV.lock().unwrap() = Some((bytes.to_vec(), name.to_owned()));
            Ok((Provider::Csv, Library::default(), Some(info)))
        }
        Err(e) => Err(e),
    }
}

/// Re-parse the last CSV read with a user-picked column mapping.
pub fn remap_csv(map: &CsvMap) -> Result<(Library, CsvInfo), String> {
    let guard = LAST_CSV.lock().unwrap();
    let (bytes, name) = guard.as_ref().ok_or("nothing_read")?;
    parse_csv(bytes, name, Some(map))
}

// --- Deezer --------------------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DeezerKind {
    Playlist,
    Album,
    Track,
    Artist,
}

/// `deezer.com/[country/]playlist|album|track|artist/<digits>`.
pub fn deezer_link(input: &str) -> Option<(DeezerKind, String)> {
    let url = url_of(input)?;
    if !host_is(&url, &["deezer.com"]) {
        return None;
    }
    let segments: Vec<&str> = url.path_segments()?.filter(|s| !s.is_empty()).collect();
    segments.windows(2).find_map(|pair| {
        let kind = match pair[0] {
            "playlist" => DeezerKind::Playlist,
            "album" => DeezerKind::Album,
            "track" => DeezerKind::Track,
            "artist" => DeezerKind::Artist,
            _ => return None,
        };
        let id = pair[1];
        (!id.is_empty() && id.len() <= 24 && id.bytes().all(|b| b.is_ascii_digit()))
            .then(|| (kind, id.to_owned()))
    })
}

async fn deezer_json(url: &str) -> Result<Value, String> {
    let text = get_limited(url).await?;
    let v: Value = serde_json::from_str(&text).map_err(|_| "unreadable")?;
    if let Some(err) = v.get("error") {
        let code = err.get("code").and_then(Value::as_u64).unwrap_or(0);
        return Err(match code {
            4 => "rate_limited".into(),
            700 | 800 => "private".into(),
            _ => "unreadable".into(),
        });
    }
    Ok(v)
}

fn deezer_track(v: &Value) -> Option<SourceTrack> {
    let id = match v.get("id") {
        Some(Value::Number(n)) => n.to_string(),
        Some(Value::String(s)) => s.clone(),
        _ => return None,
    };
    let title = v.get("title").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty())?;
    let artist = v.pointer("/artist/name").and_then(Value::as_str).unwrap_or_default();
    let album = v.pointer("/album/title").and_then(Value::as_str).and_then(nonempty);
    Some(SourceTrack {
        id: Some(format!("dz:{id}")),
        title: title.to_owned(),
        artists: split_artists(artist),
        album,
        duration_ms: v.get("duration").and_then(Value::as_u64).map(|s| s * 1000),
        explicit: v.get("explicit_lyrics").and_then(Value::as_bool),
    })
}

fn deezer_rows(page: &Value) -> Vec<Value> {
    page.get("data").and_then(Value::as_array).cloned().unwrap_or_default()
}

/// Walk `data[].next` links (bounded) and collect track objects, capped at MAX_TRACKS + 1.
async fn deezer_pages(first_url: &str, inline: Option<&Value>) -> Result<Vec<Value>, String> {
    let mut rows = Vec::new();
    let mut next = String::new();
    if let Some(page) = inline {
        rows.extend(deezer_rows(page));
        next = page.get("next").and_then(Value::as_str).unwrap_or_default().to_owned();
    }
    let mut first = first_url.to_owned();
    for _ in 0..60 {
        if rows.len() > MAX_TRACKS {
            break;
        }
        let url = if !next.is_empty() {
            let parsed = reqwest::Url::parse(&next).map_err(|_| "unreadable")?;
            if !host_is(&parsed, &["deezer.com"]) {
                return Err("unreadable".into());
            }
            std::mem::take(&mut next)
        } else if !first.is_empty() {
            std::mem::take(&mut first)
        } else {
            break;
        };
        let page = deezer_json(&url).await?;
        rows.extend(deezer_rows(&page));
        next = page.get("next").and_then(Value::as_str).unwrap_or_default().to_owned();
    }
    Ok(rows)
}

fn deezer_list(
    kind: ListKind,
    name: String,
    owner: Option<String>,
    cover: Option<String>,
    url: String,
    rows: Vec<Value>,
) -> SourceList {
    let mut tracks: Vec<SourceTrack> = rows.iter().filter_map(deezer_track).collect();
    let skipped = rows.len().saturating_sub(tracks.len());
    let mut truncated = false;
    if tracks.len() > MAX_TRACKS {
        tracks.truncate(MAX_TRACKS);
        truncated = true;
    }
    SourceList { kind, name, owner, cover, url: Some(url), tracks, skipped, truncated }
}

/// Pure assembly for tests: playlist metadata plus its track pages.
pub fn deezer_playlist_from(meta: &Value, pages: &[Value]) -> Result<SourceList, String> {
    let id = meta.get("id").and_then(Value::as_u64).map(|n| n.to_string()).unwrap_or_default();
    let name =
        nonempty(meta.get("title").and_then(Value::as_str).unwrap_or("")).ok_or("unreadable")?;
    let rows: Vec<Value> = pages.iter().flat_map(deezer_rows).collect();
    let list = deezer_list(
        ListKind::Playlist,
        name,
        meta.pointer("/creator/name").and_then(Value::as_str).and_then(nonempty),
        meta.get("picture_xl").and_then(Value::as_str).and_then(nonempty),
        format!("https://www.deezer.com/playlist/{id}"),
        rows,
    );
    if list.tracks.is_empty() {
        return Err("empty".into());
    }
    Ok(list)
}

pub fn deezer_album_from(meta: &Value, pages: &[Value]) -> Result<SourceList, String> {
    let id = meta.get("id").and_then(Value::as_u64).map(|n| n.to_string()).unwrap_or_default();
    let name =
        nonempty(meta.get("title").and_then(Value::as_str).unwrap_or("")).ok_or("unreadable")?;
    let rows: Vec<Value> = pages.iter().flat_map(deezer_rows).collect();
    let list = deezer_list(
        ListKind::Album,
        name,
        meta.pointer("/artist/name").and_then(Value::as_str).and_then(nonempty),
        meta.get("cover_xl").and_then(Value::as_str).and_then(nonempty),
        format!("https://www.deezer.com/album/{id}"),
        rows,
    );
    if list.tracks.is_empty() {
        return Err("empty".into());
    }
    Ok(list)
}

pub fn deezer_track_from(meta: &Value) -> Result<SourceList, String> {
    let track = deezer_track(meta).ok_or("empty")?;
    let id = meta.get("id").and_then(Value::as_u64).map(|n| n.to_string()).unwrap_or_default();
    Ok(SourceList {
        kind: ListKind::Playlist,
        name: track.title.clone(),
        owner: track.artists.first().cloned(),
        cover: meta.pointer("/album/cover_xl").and_then(Value::as_str).and_then(nonempty),
        url: Some(format!("https://www.deezer.com/track/{id}")),
        tracks: vec![track],
        skipped: 0,
        truncated: false,
    })
}

pub fn deezer_artist_from(meta: &Value, pages: &[Value]) -> Result<SourceList, String> {
    let id = meta.get("id").and_then(Value::as_u64).map(|n| n.to_string()).unwrap_or_default();
    let name =
        nonempty(meta.get("name").and_then(Value::as_str).unwrap_or("")).ok_or("unreadable")?;
    let rows: Vec<Value> = pages.iter().flat_map(deezer_rows).collect();
    let list = deezer_list(
        ListKind::Playlist,
        format!("{name} — Top tracks"),
        Some(name),
        meta.get("picture_xl").and_then(Value::as_str).and_then(nonempty),
        format!("https://www.deezer.com/artist/{id}"),
        rows,
    );
    if list.tracks.is_empty() {
        return Err("empty".into());
    }
    Ok(list)
}

async fn read_deezer(kind: DeezerKind, id: &str) -> Result<SourceList, String> {
    const API: &str = "https://api.deezer.com";
    match kind {
        DeezerKind::Playlist => {
            let meta = deezer_json(&format!("{API}/playlist/{id}")).await?;
            let pages =
                deezer_pages(&format!("{API}/playlist/{id}/tracks?limit=100"), None).await?;
            deezer_playlist_from(&meta, &pages)
        }
        DeezerKind::Album => {
            let meta = deezer_json(&format!("{API}/album/{id}")).await?;
            let pages = deezer_pages(&format!("{API}/album/{id}/tracks?limit=100"), None).await?;
            deezer_album_from(&meta, &pages)
        }
        DeezerKind::Track => {
            let meta = deezer_json(&format!("{API}/track/{id}")).await?;
            deezer_track_from(&meta)
        }
        DeezerKind::Artist => {
            let meta = deezer_json(&format!("{API}/artist/{id}")).await?;
            let pages = deezer_pages(&format!("{API}/artist/{id}/top?limit=100"), None).await?;
            deezer_artist_from(&meta, &pages)
        }
    }
}

// --- Apple Music ---------------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AppleKind {
    Playlist,
    Album,
    /// A song link, or an album link carrying `?i=<track id>`.
    Song,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AppleTarget {
    pub kind: AppleKind,
    /// The page actually fetched (the album page when a track inside one was linked).
    pub fetch_url: String,
    pub share_url: String,
    /// The track to keep from the fetched page, set for an album link with `?i=`.
    pub only_track: Option<String>,
}

/// `music.apple.com/<storefront>/playlist|album|song/<slug>/<id>[?i=<track>]`.
pub fn apple_link(input: &str) -> Option<AppleTarget> {
    let url = url_of(input)?;
    if !host_is(&url, &["music.apple.com", "geo.music.apple.com"]) {
        return None;
    }
    let segments: Vec<&str> = url.path_segments()?.filter(|s| !s.is_empty()).collect();
    let region = segments
        .first()
        .filter(|s| s.len() == 2 && s.chars().all(|c| c.is_ascii_alphabetic()))
        .map(|s| s.to_ascii_lowercase())
        .unwrap_or_else(|| "us".to_owned());
    let rest: &[&str] =
        if segments.first().is_some_and(|s| s.len() == 2) { &segments[1..] } else { &segments[..] };
    let pos = rest.iter().position(|s| matches!(*s, "playlist" | "album" | "song"))?;
    let kind_word = rest[pos];
    // `/album/nitrous/6842594048` carries a slug then the id; `/album/6842594048` is id only.
    let (slug, id) = match (rest.get(pos + 1), rest.get(pos + 2)) {
        (Some(slug), Some(id)) => (Some(*slug), *id),
        (Some(id), None) => (None, *id),
        _ => return None,
    };
    let valid = |s: &str| !s.is_empty() && s.len() <= 128;
    if !valid(id) {
        return None;
    }
    let track_i = url
        .query_pairs()
        .find(|(k, _)| k == "i")
        .map(|(_, v)| v.into_owned())
        .filter(|v| !v.is_empty() && v.len() <= 32 && v.bytes().all(|b| b.is_ascii_digit()));
    let canonical = |kind: &str, id: &str| match slug.filter(|s| valid(s)) {
        Some(slug) => format!("https://music.apple.com/{region}/{kind}/{slug}/{id}"),
        None => format!("https://music.apple.com/{region}/{kind}/{id}"),
    };
    match kind_word {
        "playlist" => Some(AppleTarget {
            kind: AppleKind::Playlist,
            fetch_url: canonical("playlist", id),
            share_url: canonical("playlist", id),
            only_track: None,
        }),
        "song" => Some(AppleTarget {
            kind: AppleKind::Song,
            fetch_url: canonical("song", id),
            share_url: canonical("song", id),
            only_track: None,
        }),
        "album" => {
            let fetch_url = canonical("album", id);
            let share = match &track_i {
                Some(i) => format!("{fetch_url}?i={i}"),
                None => fetch_url.clone(),
            };
            Some(AppleTarget {
                kind: if track_i.is_some() { AppleKind::Song } else { AppleKind::Album },
                fetch_url,
                share_url: share,
                only_track: track_i,
            })
        }
        _ => None,
    }
}

fn apple_artwork(art: Option<&Value>) -> Option<String> {
    let dict = art.and_then(|a| a.get("dictionary")).unwrap_or(art?);
    let url = dict.get("url").and_then(Value::as_str)?;
    Some(url.replace("{w}x{h}bb.{f}", "632x632bb.jpg"))
}

fn apple_links_title(v: Option<&Value>) -> Vec<String> {
    v.and_then(Value::as_array)
        .map(|a| {
            a.iter()
                .filter_map(|l| l.get("title").and_then(Value::as_str))
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(str::to_owned)
                .collect()
        })
        .unwrap_or_default()
}

fn apple_artists(item: &Value) -> Vec<String> {
    let line = item
        .get("artistName")
        .and_then(Value::as_str)
        .map(str::to_owned)
        .or_else(|| {
            let links = apple_links_title(item.get("subtitleLinks"));
            (!links.is_empty()).then(|| links.join(" & "))
        })
        .unwrap_or_default();
    split_artists(&line)
}

fn apple_track(item: &Value, album_fallback: Option<&str>) -> Option<SourceTrack> {
    let title =
        item.get("title").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty())?;
    let id = item.pointer("/contentDescriptor/identifiers/storeAdamID").and_then(|v| match v {
        Value::String(s) => Some(s.clone()),
        Value::Number(n) => Some(n.to_string()),
        _ => None,
    });
    let album = item
        .get("tertiaryLinks")
        .and_then(Value::as_array)
        .and_then(|a| a.first())
        .and_then(|l| l.get("title"))
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_owned)
        .or_else(|| album_fallback.map(str::to_owned));
    Some(SourceTrack {
        id: id.map(|i| format!("am:{i}")),
        title: title.to_owned(),
        artists: apple_artists(item),
        album,
        duration_ms: item.get("duration").and_then(Value::as_u64),
        explicit: item.get("showExplicitBadge").and_then(Value::as_bool),
    })
}

fn serialized_data(html: &str) -> Option<Value> {
    let marker = html.find("serialized-server-data")?;
    let open = html[marker..].find('>')? + marker + 1;
    let close = html[open..].find("</script>")? + open;
    serde_json::from_str(html[open..close].trim()).ok()
}

/// Parse an Apple Music page's embedded `serialized-server-data` JSON.
pub fn parse_apple(html: &str, target: &AppleTarget) -> Result<SourceList, String> {
    let v = serialized_data(html).ok_or("apple_changed")?;
    let root = v.as_array().and_then(|a| a.first()).unwrap_or(&v);
    let main = root.pointer("/data/0/data").or_else(|| root.pointer("/data/0")).unwrap_or(root);
    let sections = main.get("sections").and_then(Value::as_array).ok_or("apple_changed")?;
    let first_item = sections
        .iter()
        .filter_map(|s| s.get("items").and_then(Value::as_array))
        .flat_map(|items| items.iter())
        .next();

    // A song page carries everything in its single header item; there is no track list.
    if let Some(header) = sections.iter().find_map(|s| {
        let item = s.get("items")?.as_array()?.first()?;
        (item.get("artists").is_some() && item.get("album").is_some()).then_some(item)
    }) {
        let title = header
            .get("title")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .ok_or("unreadable")?;
        let id =
            header.pointer("/contentDescriptor/identifiers/storeAdamID").and_then(|v| match v {
                Value::String(s) => Some(s.clone()),
                Value::Number(n) => Some(n.to_string()),
                _ => None,
            });
        let track = SourceTrack {
            id: id.map(|i| format!("am:{i}")),
            title: title.to_owned(),
            artists: split_artists(header.get("artists").and_then(Value::as_str).unwrap_or("")),
            album: header.get("album").and_then(Value::as_str).and_then(nonempty),
            duration_ms: header.get("duration").and_then(Value::as_u64),
            explicit: header.get("showExplicitBadge").and_then(Value::as_bool),
        };
        return Ok(SourceList {
            kind: ListKind::Playlist,
            name: track.title.clone(),
            owner: track.artists.first().cloned(),
            cover: apple_artwork(header.get("artwork")),
            url: Some(target.share_url.clone()),
            tracks: vec![track],
            skipped: 0,
            truncated: false,
        });
    }

    let header = first_item.ok_or("unreadable")?;
    let name = header
        .get("title")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .ok_or("unreadable")?
        .to_owned();
    let cover = apple_artwork(header.get("artwork"));
    let owner = apple_links_title(header.get("subtitleLinks")).into_iter().next();
    let is_album = target.kind == AppleKind::Album;
    let album_name = is_album.then(|| name.clone());

    let mut tracks: Vec<SourceTrack> = Vec::new();
    let mut skipped = 0usize;
    for section in sections {
        let Some(items) = section.get("items").and_then(Value::as_array) else { continue };
        for item in items {
            // Track rows are the ones with a play action; headers and blurbs have none.
            if item.get("playAction").is_none() {
                continue;
            }
            let Some(track) = apple_track(item, album_name.as_deref()) else {
                skipped += 1;
                continue;
            };
            if let Some(only) = &target.only_track {
                let raw_id =
                    track.id.as_deref().and_then(|i| i.strip_prefix("am:")).unwrap_or_default();
                if raw_id != only {
                    continue;
                }
            }
            tracks.push(track);
        }
    }
    if target.only_track.is_some() {
        // The single track linked inside the album becomes its own one-track list.
        let track = tracks.into_iter().next().ok_or("empty")?;
        return Ok(SourceList {
            kind: ListKind::Playlist,
            name: track.title.clone(),
            owner: track.artists.first().cloned(),
            cover,
            url: Some(target.share_url.clone()),
            tracks: vec![track],
            skipped: 0,
            truncated: false,
        });
    }
    if tracks.is_empty() {
        return Err("empty".into());
    }
    let mut list = SourceList {
        kind: if is_album { ListKind::Album } else { ListKind::Playlist },
        name,
        owner,
        cover,
        url: Some(target.share_url.clone()),
        tracks,
        skipped,
        truncated: false,
    };
    cap_tracks(&mut list);
    Ok(list)
}

async fn read_apple(target: AppleTarget) -> Result<SourceList, String> {
    let html = get_limited(&target.fetch_url).await?;
    parse_apple(&html, &target)
}

// --- Tidal (experimental) ------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TidalKind {
    Playlist,
    Album,
    Track,
}

impl TidalKind {
    fn embed_segment(self) -> &'static str {
        match self {
            TidalKind::Playlist => "playlists",
            TidalKind::Album => "albums",
            TidalKind::Track => "tracks",
        }
    }
    fn page_segment(self) -> &'static str {
        match self {
            TidalKind::Playlist => "playlist",
            TidalKind::Album => "album",
            TidalKind::Track => "track",
        }
    }
}

/// `tidal.com|listen.tidal.com/[browse/]playlist|album|track/<uuid>`.
pub fn tidal_link(input: &str) -> Option<(TidalKind, String)> {
    let url = url_of(input)?;
    if !host_is(&url, &["tidal.com", "listen.tidal.com"]) {
        return None;
    }
    let segments: Vec<&str> = url.path_segments()?.filter(|s| !s.is_empty()).collect();
    segments.windows(2).find_map(|pair| {
        let kind = match pair[0] {
            "playlist" => TidalKind::Playlist,
            "album" => TidalKind::Album,
            "track" => TidalKind::Track,
            _ => return None,
        };
        let id = pair[1];
        let valid = id.len() >= 8
            && id.len() <= 64
            && id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-');
        valid.then(|| (kind, id.to_owned()))
    })
}

fn strip_tags(s: &str) -> String {
    let mut out = String::new();
    let mut in_tag = false;
    for c in s.chars() {
        match c {
            '<' => in_tag = true,
            '>' => in_tag = false,
            _ if !in_tag => out.push(c),
            _ => {}
        }
    }
    out.replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .trim()
        .to_owned()
}

/// The balanced JSON object starting at the first `{` of `s`.
fn balanced_object(s: &str) -> Option<&str> {
    let start = s.find('{')?;
    let bytes = s.as_bytes();
    let mut depth = 0i32;
    let mut in_str = false;
    let mut escape = false;
    for (i, &b) in bytes.iter().enumerate().skip(start) {
        if in_str {
            if escape {
                escape = false;
            } else if b == b'\\' {
                escape = true;
            } else if b == b'"' {
                in_str = false;
            }
            continue;
        }
        match b {
            b'"' => in_str = true,
            b'{' => depth += 1,
            b'}' => {
                depth -= 1;
                if depth == 0 {
                    return Some(&s[start..=i]);
                }
            }
            _ => {}
        }
    }
    None
}

/// Top-level keys of a JSON object in source order (serde_json sorts maps by default).
fn top_level_keys(raw: &str) -> Vec<String> {
    let bytes = raw.as_bytes();
    let mut keys = Vec::new();
    let mut depth = 0i32;
    let mut in_str = false;
    let mut escape = false;
    let mut cur = String::new();
    let mut i = 0;
    while i < bytes.len() {
        let b = bytes[i];
        if in_str {
            if escape {
                escape = false;
                if depth == 1 {
                    cur.push(b as char);
                }
            } else if b == b'\\' {
                escape = true;
            } else if b == b'"' {
                in_str = false;
                if depth == 1 {
                    let rest = raw[i + 1..].trim_start();
                    if rest.starts_with(':') {
                        keys.push(std::mem::take(&mut cur));
                    } else {
                        cur.clear();
                    }
                }
            } else if depth == 1 {
                cur.push(b as char);
            }
            i += 1;
            continue;
        }
        match b {
            b'"' => {
                in_str = true;
                cur.clear();
            }
            b'{' => depth += 1,
            b'}' => depth -= 1,
            _ => {}
        }
        i += 1;
    }
    keys
}

fn html_attr_after(html: &str, marker: &str, attr: &str) -> Option<String> {
    let pos = html.find(marker)? + marker.len();
    let rest = &html[pos..];
    let needle = format!("{attr}=\"");
    let at = rest.find(&needle)? + needle.len();
    let end = rest[at..].find('"')? + at;
    Some(rest[at..end].to_owned())
}

/// Parse `embed.tidal.com` HTML: the h1 title, cover img and `tidalMediaSessionMetadata` map.
pub fn parse_tidal_embed(html: &str, kind: TidalKind, uuid: &str) -> Result<SourceList, String> {
    let marker = "window.tidalMediaSessionMetadata=";
    let at = html.find(marker).ok_or("tidal_changed")? + marker.len();
    let raw = balanced_object(&html[at..]).ok_or("tidal_changed")?;
    let value: Value = serde_json::from_str(raw).map_err(|_| "tidal_changed")?;
    let order = top_level_keys(raw);
    let mut tracks: Vec<SourceTrack> = Vec::new();
    let mut skipped = 0usize;
    for id in order {
        let Some(item) = value.get(&id) else {
            skipped += 1;
            continue;
        };
        let Some(title) =
            item.get("title").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty())
        else {
            skipped += 1;
            continue;
        };
        let artist = item.get("artist").and_then(Value::as_str).unwrap_or("");
        tracks.push(SourceTrack {
            id: Some(format!("td:{id}")),
            title: title.to_owned(),
            artists: split_artists(artist),
            album: item.get("album").and_then(Value::as_str).and_then(nonempty),
            duration_ms: None,
            explicit: None,
        });
    }
    if tracks.is_empty() {
        return Err("empty".into());
    }
    let title = html
        .find("<h1")
        .and_then(|h| {
            let open = html[h..].find('>')? + h + 1;
            let close = html[open..].find("</h1>")? + open;
            Some(strip_tags(&html[open..close]))
        })
        .filter(|t| !t.is_empty())
        .unwrap_or_else(|| tracks[0].title.clone());
    let cover = html_attr_after(html, "class=\"cover-art\"", "src");
    let owner = match kind {
        TidalKind::Album | TidalKind::Track => tracks[0].artists.first().cloned(),
        TidalKind::Playlist => None,
    };
    let name = match kind {
        TidalKind::Track => tracks[0].title.clone(),
        _ => title,
    };
    let share = format!("https://tidal.com/{}/{uuid}", kind.page_segment());
    let tracks =
        if kind == TidalKind::Track { tracks.into_iter().take(1).collect() } else { tracks };
    let mut list = SourceList {
        kind: if matches!(kind, TidalKind::Album) { ListKind::Album } else { ListKind::Playlist },
        name,
        owner,
        cover,
        url: Some(share),
        tracks,
        skipped,
        truncated: false,
    };
    cap_tracks(&mut list);
    Ok(list)
}

async fn read_tidal(kind: TidalKind, uuid: &str) -> Result<SourceList, String> {
    let url = format!("https://embed.tidal.com/{}/{uuid}", kind.embed_segment());
    let html = get_limited(&url).await?;
    parse_tidal_embed(&html, kind, uuid)
}

// --- YouTube Music -------------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum YtLink {
    /// A playlist browse id (`VL` + list id).
    Playlist(String),
    /// An album browse id (`MPRE...`).
    Album(String),
}

/// `music.youtube.com/playlist?list=...`, `youtube.com/playlist?list=...`,
/// `music.youtube.com/browse/MPRE...` or `/browse/VL...`.
pub fn yt_link(input: &str) -> Option<YtLink> {
    let url = url_of(input)?;
    if !host_is(&url, &["music.youtube.com", "youtube.com", "m.youtube.com"]) {
        return None;
    }
    let segments: Vec<&str> = url.path_segments()?.filter(|s| !s.is_empty()).collect::<Vec<_>>();
    if segments.first() == Some(&"playlist") {
        let list = url.query_pairs().find(|(k, _)| k == "list").map(|(_, v)| v.into_owned())?;
        let list = list.trim();
        let bare = list.strip_prefix("VL").unwrap_or(list);
        let valid = !bare.is_empty()
            && bare.len() <= 64
            && bare.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_');
        return valid.then(|| YtLink::Playlist(format!("VL{bare}")));
    }
    if segments.first() == Some(&"browse") {
        let id = *segments.get(1)?;
        if id.starts_with("MPRE") {
            return Some(YtLink::Album(id.to_owned()));
        }
        if id.starts_with("VL") && id.len() > 2 {
            return Some(YtLink::Playlist(id.to_owned()));
        }
    }
    None
}

fn yt_share_url(link: &YtLink) -> String {
    match link {
        YtLink::Playlist(browse) => {
            let bare = browse.strip_prefix("VL").unwrap_or(browse);
            format!("https://music.youtube.com/playlist?list={bare}")
        }
        YtLink::Album(id) => format!("https://music.youtube.com/browse/{id}"),
    }
}

fn yt_tracks(items: &[SongItem]) -> (Vec<SourceTrack>, usize) {
    let mut tracks = Vec::new();
    let mut skipped = 0;
    for item in items {
        let title = item.title.trim();
        if item.video_id.is_empty() || title.is_empty() {
            skipped += 1;
            continue;
        }
        tracks.push(SourceTrack {
            id: Some(format!("yt:{}", item.video_id)),
            title: title.to_owned(),
            artists: split_artists(&item.artists),
            album: item.album.clone().and_then(|a| nonempty(&a)),
            duration_ms: item.duration.as_deref().and_then(parse_clock_ms),
            explicit: None,
        });
    }
    (tracks, skipped)
}

/// Convert a playlist or album page's songs; exposed for offline tests.
pub fn yt_list_from(
    kind: ListKind,
    name: String,
    owner: Option<String>,
    cover: Option<String>,
    url: String,
    items: &[SongItem],
) -> SourceList {
    let (tracks, skipped) = yt_tracks(items);
    let mut list =
        SourceList { kind, name, owner, cover, url: Some(url), tracks, skipped, truncated: false };
    cap_tracks(&mut list);
    list
}

async fn read_ytm(state: &AppState, link: &YtLink) -> Result<SourceList, String> {
    let client = state
        .clients
        .get(innertube::METADATA_CLIENT)
        .ok_or_else(|| "metadata client missing".to_string())?;
    let share = yt_share_url(link);
    match link {
        YtLink::Playlist(browse) => {
            let mut page = state.it.playlist(client, browse, None).await.map_err(ytm_err)?;
            let mut items = std::mem::take(&mut page.items);
            let mut token = page.continuation.take();
            let mut pages = 0;
            while let Some(t) = token.take() {
                if pages >= 52 || items.len() >= MAX_TRACKS {
                    break;
                }
                pages += 1;
                match state.it.playlist_continuation(client, &t).await {
                    Ok(more) => {
                        items.extend(more.items);
                        token = more.continuation;
                    }
                    Err(_) => break,
                }
            }
            let name = page
                .title
                .filter(|t| !t.trim().is_empty())
                .unwrap_or_else(|| "YouTube Music playlist".into());
            let list = yt_list_from(
                ListKind::Playlist,
                name,
                page.subtitle,
                page.thumbnail,
                share,
                &items,
            );
            if list.tracks.is_empty() {
                return Err("empty".into());
            }
            let truncated = list.tracks.len() >= MAX_TRACKS && token.is_some();
            Ok(SourceList { truncated: truncated || list.truncated, ..list })
        }
        YtLink::Album(id) => {
            let page = state.it.album(client, id).await.map_err(ytm_err)?;
            let name = page.title.filter(|t| !t.trim().is_empty()).ok_or("unreadable")?;
            let list = yt_list_from(
                ListKind::Album,
                name,
                page.artist,
                page.thumbnail,
                share,
                &page.items,
            );
            if list.tracks.is_empty() {
                return Err("empty".into());
            }
            Ok(list)
        }
    }
}

fn ytm_err(e: innertube::Error) -> String {
    let text = e.to_string();
    let lower = text.to_ascii_lowercase();
    if lower.contains("sign in") || lower.contains("login") || lower.contains("logged") {
        "ytm_sign_in".into()
    } else {
        text
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn fixture(name: &str) -> &'static str {
        match name {
            "apple_playlist.json" => include_str!("../tests/fixtures/import/apple_playlist.json"),
            "apple_album.json" => include_str!("../tests/fixtures/import/apple_album.json"),
            "apple_song.json" => include_str!("../tests/fixtures/import/apple_song.json"),
            "deezer_playlist.json" => include_str!("../tests/fixtures/import/deezer_playlist.json"),
            "deezer_playlist_tracks.json" => {
                include_str!("../tests/fixtures/import/deezer_playlist_tracks.json")
            }
            "deezer_album.json" => include_str!("../tests/fixtures/import/deezer_album.json"),
            "deezer_album_tracks.json" => {
                include_str!("../tests/fixtures/import/deezer_album_tracks.json")
            }
            "deezer_track.json" => include_str!("../tests/fixtures/import/deezer_track.json"),
            "deezer_artist.json" => include_str!("../tests/fixtures/import/deezer_artist.json"),
            "deezer_artist_top.json" => {
                include_str!("../tests/fixtures/import/deezer_artist_top.json")
            }
            "tidal_playlist.html" => include_str!("../tests/fixtures/import/tidal_playlist.html"),
            "lastfm_export.tsv" => include_str!("../tests/fixtures/import/lastfm_export.tsv"),
            "generic_quoted.csv" => include_str!("../tests/fixtures/import/generic_quoted.csv"),
            "semicolon.csv" => include_str!("../tests/fixtures/import/semicolon.csv"),
            other => panic!("missing fixture {other}"),
        }
    }

    fn value(name: &str) -> Value {
        serde_json::from_str(fixture(name)).unwrap()
    }

    #[test]
    fn detects_each_providers_links() {
        assert_eq!(
            detect("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M"),
            Some(Provider::Spotify)
        );
        assert_eq!(
            detect("https://music.youtube.com/playlist?list=PLabc123"),
            Some(Provider::YoutubeMusic)
        );
        assert_eq!(detect("https://www.deezer.com/us/playlist/908622995"), Some(Provider::Deezer));
        assert_eq!(detect("https://music.apple.com/us/playlist/todays-hits/pl.f4d106fed2bd41149aaacabb233eb5eb"), Some(Provider::AppleMusic));
        assert_eq!(
            detect("https://tidal.com/browse/playlist/1b418bb8-90a7-4f87-901d-707993838346"),
            Some(Provider::Tidal)
        );
        assert_eq!(detect("https://example.com/playlist/1"), None);
        assert_eq!(detect("not a link"), None);
    }

    #[test]
    fn link_parsers_reject_bad_shapes() {
        assert!(deezer_link("https://www.deezer.com/us/playlist/abc").is_none());
        assert_eq!(
            deezer_link("https://deezer.com/album/12047956"),
            Some((DeezerKind::Album, "12047956".into()))
        );
        assert_eq!(
            deezer_link("deezer.com/track/116348632"),
            Some((DeezerKind::Track, "116348632".into()))
        );
        assert_eq!(
            deezer_link("https://www.deezer.com/artist/1"),
            Some((DeezerKind::Artist, "1".into()))
        );

        let apple = apple_link("https://music.apple.com/gb/playlist/todays-hits/pl.f4d106fed2bd41149aaacabb233eb5eb?l=en").unwrap();
        assert_eq!(apple.kind, AppleKind::Playlist);
        assert_eq!(
            apple.fetch_url,
            "https://music.apple.com/gb/playlist/todays-hits/pl.f4d106fed2bd41149aaacabb233eb5eb"
        );
        let apple =
            apple_link("https://music.apple.com/us/album/nitrous/6842594048?i=6842594052").unwrap();
        assert_eq!(apple.kind, AppleKind::Song);
        assert_eq!(apple.only_track.as_deref(), Some("6842594052"));
        assert_eq!(apple.fetch_url, "https://music.apple.com/us/album/nitrous/6842594048");

        assert_eq!(
            tidal_link("https://listen.tidal.com/playlist/1b418bb8-90a7-4f87-901d-707993838346"),
            Some((TidalKind::Playlist, "1b418bb8-90a7-4f87-901d-707993838346".into()))
        );
        assert_eq!(
            tidal_link("https://tidal.com/browse/album/1b418bb8-90a7-4f87-901d-707993838346"),
            Some((TidalKind::Album, "1b418bb8-90a7-4f87-901d-707993838346".into()))
        );
        assert!(tidal_link("https://tidal.com/playlist/short").is_none());

        assert_eq!(
            yt_link("https://music.youtube.com/playlist?list=PLabc123&si=x"),
            Some(YtLink::Playlist("VLPLabc123".into()))
        );
        assert_eq!(
            yt_link("https://music.youtube.com/playlist?list=VLPLabc123"),
            Some(YtLink::Playlist("VLPLabc123".into()))
        );
        assert_eq!(
            yt_link("https://music.youtube.com/browse/MPREb_abc123"),
            Some(YtLink::Album("MPREb_abc123".into()))
        );
        assert!(yt_link("https://music.youtube.com/watch?v=abc").is_none());
    }

    #[test]
    fn deezer_playlist_is_paginated_and_parsed() {
        let meta = value("deezer_playlist.json");
        let page = value("deezer_playlist_tracks.json");
        let list = deezer_playlist_from(&meta, std::slice::from_ref(&page)).unwrap();
        assert_eq!(list.kind, ListKind::Playlist);
        assert_eq!(list.name, "En mode 60");
        assert_eq!(list.owner.as_deref(), Some("Deezer"));
        assert_eq!(list.url.as_deref(), Some("https://www.deezer.com/playlist/908622995"));
        assert_eq!(list.tracks.len(), 2);
        assert_eq!(list.tracks[0].title, "Hey Jude (Remastered 2015)");
        assert_eq!(list.tracks[0].artists, vec!["The Beatles"]);
        assert_eq!(list.tracks[0].album.as_deref(), Some("1 (Remastered)"));
        assert_eq!(list.tracks[0].duration_ms, Some(429_000));
        assert_eq!(list.tracks[0].id.as_deref(), Some("dz:116348632"));
        // The third fixture row has no title and is counted as skipped.
        assert_eq!(list.skipped, 1);
    }

    #[test]
    fn deezer_album_track_and_artist() {
        let album =
            deezer_album_from(&value("deezer_album.json"), &[value("deezer_album_tracks.json")])
                .unwrap();
        assert_eq!(album.kind, ListKind::Album);
        assert_eq!(album.tracks.len(), 2);
        assert_eq!(album.owner.as_deref(), Some("Daft Punk"));

        let track = deezer_track_from(&value("deezer_track.json")).unwrap();
        assert_eq!(track.kind, ListKind::Playlist);
        assert_eq!(track.tracks.len(), 1);
        assert_eq!(track.name, "Hey Jude (Remastered 2015)");
        assert_eq!(
            track.cover.as_deref(),
            Some("https://cdn-images.dzcdn.net/images/cover/big.jpg")
        );

        let artist =
            deezer_artist_from(&value("deezer_artist.json"), &[value("deezer_artist_top.json")])
                .unwrap();
        assert_eq!(artist.name, "Daft Punk — Top tracks");
        assert_eq!(artist.tracks.len(), 1);
        assert_eq!(artist.tracks[0].id.as_deref(), Some("dz:3135556"));
    }

    #[test]
    fn apple_playlist_album_and_song() {
        let html = format!("<html><script type=\"application/json\" id=\"serialized-server-data\">{}</script></html>", fixture("apple_playlist.json"));
        let target = apple_link(
            "https://music.apple.com/us/playlist/todays-hits/pl.f4d106fed2bd41149aaacabb233eb5eb",
        )
        .unwrap();
        let list = parse_apple(&html, &target).unwrap();
        assert_eq!(list.kind, ListKind::Playlist);
        assert_eq!(list.name, "Today's Hits");
        assert_eq!(list.owner.as_deref(), Some("Apple Music"));
        assert_eq!(list.tracks.len(), 2);
        assert_eq!(list.tracks[0].title, "VOGUE (feat. Tame Impala & FKA twigs)");
        assert_eq!(list.tracks[0].artists, vec!["Don Toliver"]);
        assert_eq!(list.tracks[0].album.as_deref(), Some("NITROUS"));
        assert_eq!(list.tracks[0].duration_ms, Some(187_907));
        assert_eq!(list.tracks[0].explicit, Some(true));
        assert_eq!(list.tracks[0].id.as_deref(), Some("am:6842594052"));
        assert_eq!(list.cover.as_deref(), Some("https://is1-ssl.mzstatic.com/image/thumb/Features/v4/a8/50/34/a8503421-cb08-38e0-b2a7-5d12a1b9dee5/4ca32be7-6ce6-41a8-b08b-1ffcdb3d5cec.png/632x632bb.jpg"));

        let html = format!("<html><script type=\"application/json\" id=\"serialized-server-data\">{}</script></html>", fixture("apple_album.json"));
        let target = apple_link("https://music.apple.com/us/album/nitrous/6842594048").unwrap();
        let album = parse_apple(&html, &target).unwrap();
        assert_eq!(album.kind, ListKind::Album);
        assert_eq!(album.name, "NITROUS");
        assert_eq!(album.owner.as_deref(), Some("Don Toliver"));
        assert_eq!(album.tracks.len(), 2);
        assert_eq!(album.tracks[0].album.as_deref(), Some("NITROUS"));

        // An album link with ?i= keeps only that track.
        let target =
            apple_link("https://music.apple.com/us/album/nitrous/6842594048?i=6842594051").unwrap();
        let single = parse_apple(&html, &target).unwrap();
        assert_eq!(single.tracks.len(), 1);
        assert_eq!(single.tracks[0].title, "CENTERSTAGE");

        let html = format!("<html><script type=\"application/json\" id=\"serialized-server-data\">{}</script></html>", fixture("apple_song.json"));
        let target = apple_link(
            "https://music.apple.com/us/song/you-really-are-a-mistake-feat-zombiwebz/1851241644",
        )
        .unwrap();
        let song = parse_apple(&html, &target).unwrap();
        assert_eq!(song.tracks.len(), 1);
        assert_eq!(song.tracks[0].title, "you really are a mistake (feat. zombiwebz)");
        assert_eq!(song.tracks[0].artists, vec!["reincoltation"]);
        assert_eq!(
            song.tracks[0].album.as_deref(),
            Some("yall sleeping on reincoltation istg - Single")
        );
    }

    #[test]
    fn tidal_embed_reads_metadata_in_order() {
        let html = fixture("tidal_playlist.html");
        let list =
            parse_tidal_embed(html, TidalKind::Playlist, "1b418bb8-90a7-4f87-901d-707993838346")
                .unwrap();
        assert_eq!(list.kind, ListKind::Playlist);
        assert_eq!(list.name, "New Arrivals");
        assert_eq!(list.owner, None);
        assert_eq!(
            list.url.as_deref(),
            Some("https://tidal.com/playlist/1b418bb8-90a7-4f87-901d-707993838346")
        );
        assert_eq!(list.cover.as_deref(), Some("https://resources.tidal.com/images/e00dae11/7aeb/4240/8b6f/d7c4d535c00d/160x160.jpg"));
        assert_eq!(list.tracks.len(), 2);
        assert_eq!(list.tracks[0].title, "Section-1 - My Only Vice (feat. The Weeknd)");
        assert_eq!(list.tracks[0].artists, vec!["Popcaan"]);
        assert_eq!(list.tracks[0].album.as_deref(), Some("Forever"));
        assert_eq!(list.tracks[0].id.as_deref(), Some("td:534390952"));
        assert_eq!(list.tracks[1].title, "Diamonds");
        assert_eq!(list.tracks[1].id.as_deref(), Some("td:551590839"));
        assert_eq!(list.skipped, 0);
    }

    #[test]
    fn tidal_embed_without_metadata_is_a_changed_page() {
        assert_eq!(
            parse_tidal_embed("<html><h1>Nope</h1></html>", TidalKind::Playlist, "aaaaaaaa-bbbb")
                .unwrap_err(),
            "tidal_changed"
        );
    }

    #[test]
    fn youtube_music_songs_convert() {
        let items: Vec<SongItem> = serde_json::from_value(serde_json::json!([
            {"video_id": "abc", "title": "Night Drive", "artists": "Kavinsky & Lovefoxxx", "album": "OutRun", "duration": "4:02"},
            {"video_id": "", "title": "gone", "artists": ""},
            {"video_id": "def", "title": "Long One", "artists": "Someone", "duration": "1:02:03"}
        ]))
        .unwrap();
        let list = yt_list_from(
            ListKind::Playlist,
            "Drive".into(),
            Some("Me".into()),
            None,
            yt_share_url(&YtLink::Playlist("VLPLabc123".into())),
            &items,
        );
        assert_eq!(list.url.as_deref(), Some("https://music.youtube.com/playlist?list=PLabc123"));
        assert_eq!(list.tracks.len(), 2);
        assert_eq!(list.skipped, 1);
        assert_eq!(list.tracks[0].id.as_deref(), Some("yt:abc"));
        assert_eq!(list.tracks[0].artists, vec!["Kavinsky", "Lovefoxxx"]);
        assert_eq!(list.tracks[0].duration_ms, Some(242_000));
        assert_eq!(list.tracks[1].duration_ms, Some(3_723_000));
    }

    #[test]
    fn csv_tsv_with_bom_quotes_and_auto_columns() {
        let bytes = [b"\xEF\xBB\xBF".as_slice(), fixture("lastfm_export.tsv").as_bytes()].concat();
        let (lib, info) = parse_csv(&bytes, "lastfm_export.tsv", None).unwrap();
        assert_eq!(lib.lists.len(), 1);
        let list = &lib.lists[0];
        assert_eq!(list.name, "lastfm_export");
        assert_eq!(list.tracks.len(), 3);
        assert_eq!(list.tracks[0].title, "Dreams");
        assert_eq!(list.tracks[0].artists, vec!["Fleetwood Mac"]);
        assert_eq!(list.tracks[0].album.as_deref(), Some("Rumours"));
        assert_eq!(list.tracks[0].duration_ms, Some(257_000));
        assert_eq!(info.headers[0], "Artist Name");
        assert_eq!(info.mapping.title, Some(1));
        assert_eq!(info.mapping.artist, Some(0));
        assert_eq!(info.mapping.album, Some(2));
    }

    #[test]
    fn generic_csv_quotes_commas_in_titles() {
        let (lib, _) =
            parse_csv(fixture("generic_quoted.csv").as_bytes(), "playlist.csv", None).unwrap();
        let list = &lib.lists[0];
        assert_eq!(list.tracks.len(), 3);
        assert_eq!(list.tracks[0].title, "Song, with a comma");
        assert_eq!(list.tracks[0].artists, vec!["Artist One", "Artist Two"]);
        assert_eq!(list.tracks[0].album.as_deref(), Some("The \"Quoted\" Album"));
        assert_eq!(list.tracks[1].title, "He said \"hello\"");
        assert_eq!(list.tracks[2].title, "Plain");
    }

    #[test]
    fn semicolon_csv_and_manual_remap() {
        let bytes = fixture("semicolon.csv").as_bytes();
        let (lib, info) = parse_csv(bytes, "mix.csv", None).unwrap();
        assert_eq!(lib.lists[0].tracks.len(), 2);
        assert_eq!(lib.lists[0].tracks[0].title, "La Vie en rose");
        assert_eq!(lib.lists[0].tracks[0].artists, vec!["Édith Piaf"]);
        // Title was auto-detected; remapping swaps the artist column into the title.
        let remap = CsvMap { title: Some(0), artist: Some(1), album: None, duration: None };
        let (lib, info2) = parse_csv(bytes, "mix.csv", Some(&remap)).unwrap();
        assert_eq!(info2.mapping.title, Some(0));
        assert_eq!(lib.lists[0].tracks[0].title, "Édith Piaf");
        assert_eq!(lib.lists[0].tracks[0].artists, vec!["La Vie en rose"]);
        assert_eq!(info.headers, vec!["Artist", "Title", "Album", "Duration"]);
        assert!(parse_csv(
            bytes,
            "mix.csv",
            Some(&CsvMap { title: Some(99), ..Default::default() })
        )
        .is_err());
    }

    #[test]
    fn csv_without_title_column_reports_columns() {
        assert_eq!(parse_csv(b"year,rating\n1999,5\n", "x.csv", None).unwrap_err(), "csv_columns");
        assert_eq!(parse_csv(b"", "x.csv", None).unwrap_err(), "unreadable");
        assert_eq!(parse_csv(b"Title,Artist\n", "x.csv", None).unwrap_err(), "empty");
        // The file reader hands the header row back so the dialog can offer the remap step.
        let (provider, lib, info) = read_file(b"year,rating\n1999,5\n", "ratings.csv").unwrap();
        assert_eq!(provider, Provider::Csv);
        assert!(lib.lists.is_empty());
        let info = info.unwrap();
        assert_eq!(info.headers, vec!["year", "rating"]);
        assert_eq!(info.mapping.title, None);
        // Remapping the remembered bytes onto the rating column imports every row.
        let (lib2, _) = remap_csv(&CsvMap { title: Some(1), ..Default::default() }).unwrap();
        assert_eq!(lib2.lists[0].tracks[0].title, "5");
        // The unreadable and empty shapes stay errors.
        assert_eq!(read_file(b"", "x.csv").unwrap_err(), "unreadable");
        assert_eq!(read_file(b"Title,Artist\n", "x.csv").unwrap_err(), "empty");
    }
}
