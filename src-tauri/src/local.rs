//! Local music: scan folders on disk, read tags, and hand mpv a file path instead of a stream URL.
//!
//! Everything local rides the surfaces that already exist. A file is a `SongItem` whose `video_id`
//! is `LOCAL:<absolute path>`, an album is a `BrowseItem` with id `LOCALALBUM:<key>`, and both are
//! intercepted before anything YouTube-shaped runs: `AppState::resolve` for playback,
//! `commands::get_album` for the album page. So queueing, gapless, shuffle, media keys, Shortcuts,
//! and drag-and-drop work on local music without knowing it exists — and work offline, because
//! nothing on this path touches the network.

use std::collections::{HashMap, HashSet};
use std::io::{Cursor, Read};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex as StdMutex};
use std::time::{Duration, Instant};

use innertube::{AlbumPage, BrowseItem, PlaylistPage, SongItem};
use lofty::config::WriteOptions;
use lofty::file::{AudioFile, TaggedFileExt};
use lofty::picture::{Picture, PictureType};
use lofty::tag::{Accessor, ItemKey, TagExt};
use notify::{RecommendedWatcher, RecursiveMode, Watcher};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use tauri::Emitter;

use crate::db::{Db, LocalTrack};
use crate::state::{AppState, LOCAL_PLAYLIST_PREFIX};

/// A local file's synthetic videoId: this prefix + the absolute path.
pub const SONG_PREFIX: &str = "LOCAL:";
/// A local album's synthetic browseId: this prefix + `LocalTrack::album_key`.
pub const ALBUM_PREFIX: &str = "LOCALALBUM:";
/// A local artist's synthetic browseId: this prefix + the artist name exactly as tagged. No key or
/// digest — the name is the id, so the page finds its tracks by matching it back.
pub const ARTIST_PREFIX: &str = "LOCALARTIST:";
/// A folder under a watched root, viewed as a playlist: this prefix + percent-encoded path.
pub const FOLDER_PREFIX: &str = "LOCALFOLDER:";
/// Where the folder list lives (JSON array of absolute paths).
const FOLDERS_SETTING: &str = "local_folders";
/// Per-folder preferences and scan timestamps (JSON object, path → `FolderMeta`).
const FOLDER_META_SETTING: &str = "local_folder_meta";
/// Normalized path keys of files hidden from the library while kept on disk (JSON array).
const IGNORED_SETTING: &str = "local_ignored_paths";
/// Bumped whenever `read_track` starts producing different titles, artists or album keys. The scan
/// normally trusts stored rows whose file hasn't changed; after a bump it re-reads everything once,
/// so a library isn't left half-parsed by the old rules and half by the new ones.
const SCAN_VERSION: &str = "8";
const SCAN_VERSION_SETTING: &str = "local_scan_version";

/// Watcher debounce: rescan once changes have been quiet for this long…
const WATCH_QUIET: Duration = Duration::from_millis(2500);
/// …but never let a steady stream of events starve the rescan past this.
const WATCH_MAX: Duration = Duration::from_millis(8000);
/// Largest cover image accepted by the tag editor.
const MAX_COVER_BYTES: u64 = 12 * 1024 * 1024;

/// Extensions we pick up. Playback itself is mpv, which decodes far more than this — the list is
/// only about what a music folder plausibly holds, so a scan doesn't try to probe every stray file.
const AUDIO_EXT: [&str; 15] = [
    "mp3", "flac", "m4a", "m4b", "aac", "ogg", "oga", "opus", "wav", "wma", "aiff", "aif", "ape",
    "wv", "mka",
];
/// Cover images sitting next to the tracks, in preference order (used when nothing is embedded).
const COVER_FILES: [&str; 6] =
    ["cover.jpg", "cover.png", "folder.jpg", "folder.png", "front.jpg", "album.jpg"];

/// What an untagged file's artist reads as. Shared so the scrobbler can refuse to send it: a
/// Last.fm profile full of "Unknown artist" is worse than a gap.
pub const UNKNOWN_ARTIST: &str = "Unknown artist";

/// How deep a folder tree is walked. Music/Artist/Album/Disc 1 is four; ten is room to spare
/// without letting a symlink cycle spin forever.
const MAX_DEPTH: usize = 10;

pub fn is_local_song(video_id: &str) -> bool {
    video_id.starts_with(SONG_PREFIX)
}

/// The file behind a local videoId, or `None` when this isn't one.
pub fn song_path(video_id: &str) -> Option<&str> {
    video_id.strip_prefix(SONG_PREFIX)
}

/// What the Local tab renders. `removed` is what vanished from disk since the last scan — the UI
/// prunes those ids out of Shortcuts and recents immediately instead of leaving dead tiles.
#[derive(Debug, Default, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LocalLibrary {
    pub folders: Vec<LocalFolder>,
    pub albums: Vec<BrowseItem>,
    pub artists: Vec<BrowseItem>,
    pub songs: Vec<SongItem>,
    pub removed: Vec<String>,
}

/// One watched root as the Local tab and Settings show it.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LocalFolder {
    pub path: String,
    pub track_count: usize,
    pub last_scanned_at: Option<i64>,
    pub auto_watch: bool,
    pub reachable: bool,
}

fn default_true() -> bool {
    true
}

/// Per-folder preferences and scan bookkeeping, persisted under `local_folder_meta` keyed by
/// normalized path key.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct FolderMeta {
    #[serde(default = "default_true")]
    pub auto_watch: bool,
    pub last_scanned_at: Option<i64>,
}

impl Default for FolderMeta {
    fn default() -> Self {
        Self { auto_watch: true, last_scanned_at: None }
    }
}

// --- path keys ----------------------------------------------------------------------------------

/// Normalize a path into a comparison key: forward slashes, no `//?/` prefix (UNC re-rooted),
/// `.`/`..` collapsed, and lowercased only on case-insensitive hosts (Windows, macOS). Only ever
/// compared, never shown.
pub(crate) fn norm_path_key(path: &str) -> String {
    let mut s = path.replace('\\', "/");
    if let Some(rest) = s.strip_prefix("//?/UNC/").or_else(|| s.strip_prefix("//?/unc/")) {
        s = format!("//{rest}");
    } else if let Some(rest) = s.strip_prefix("//?/") {
        s = rest.to_string();
    } else if let Some(rest) =
        s.strip_prefix("\\\\?\\UNC\\").or_else(|| s.strip_prefix("\\\\?\\unc\\"))
    {
        s = format!("//{rest}");
    } else if let Some(rest) = s.strip_prefix("\\\\?\\") {
        s = rest.to_string();
    }
    let unc = s.starts_with("//");
    let rooted = !unc && s.starts_with('/');
    let mut parts: Vec<&str> = Vec::new();
    for part in s.split('/') {
        match part {
            "" | "." => {}
            ".." => {
                parts.pop();
            }
            p => parts.push(p),
        }
    }
    let joined = parts.join("/");
    let out = if unc {
        format!("//{joined}")
    } else if rooted {
        format!("/{joined}")
    } else {
        joined
    };
    if cfg!(any(target_os = "windows", target_os = "macos")) {
        out.to_lowercase()
    } else {
        out
    }
}

/// Whether `child_key` is `parent_key` itself or sits inside it (component boundary, not string
/// prefix: `/music/rock` is under `/music`, `/music2` is not).
pub(crate) fn path_under_key(child_key: &str, parent_key: &str) -> bool {
    if parent_key.is_empty() {
        return false;
    }
    if child_key == parent_key {
        return true;
    }
    let parent = parent_key.trim_end_matches('/');
    match child_key.strip_prefix(parent) {
        Some(rest) => rest.starts_with('/'),
        None => false,
    }
}

/// Component-safe "is `path` inside `root`" on raw paths.
pub(crate) fn path_under(path: &str, root: &str) -> bool {
    path_under_key(&norm_path_key(path), &norm_path_key(root))
}

// --- folders ------------------------------------------------------------------------------------

/// The watched roots, in the order they were added.
fn folder_paths(db: &Db) -> Vec<String> {
    db.get_setting(FOLDERS_SETTING)
        .and_then(|s| serde_json::from_str::<Vec<String>>(&s).ok())
        .unwrap_or_default()
}

fn set_folders(db: &Db, folders: &[String]) {
    db.set_setting(
        FOLDERS_SETTING,
        &serde_json::to_string(folders).unwrap_or_else(|_| "[]".into()),
    );
}

fn folder_meta(db: &Db) -> HashMap<String, FolderMeta> {
    db.get_setting(FOLDER_META_SETTING)
        .and_then(|s| serde_json::from_str::<HashMap<String, FolderMeta>>(&s).ok())
        .unwrap_or_default()
}

fn set_folder_meta(db: &Db, meta: &HashMap<String, FolderMeta>) {
    db.set_setting(
        FOLDER_META_SETTING,
        &serde_json::to_string(meta).unwrap_or_else(|_| "{}".into()),
    );
}

fn ignored_paths(db: &Db) -> HashSet<String> {
    db.get_setting(IGNORED_SETTING)
        .and_then(|s| serde_json::from_str::<Vec<String>>(&s).ok())
        .map(|v| v.into_iter().collect())
        .unwrap_or_default()
}

fn set_ignored(db: &Db, keys: &HashSet<String>) {
    let mut list: Vec<&String> = keys.iter().collect();
    list.sort();
    db.set_setting(IGNORED_SETTING, &serde_json::to_string(&list).unwrap_or_else(|_| "[]".into()));
}

fn folder_reachable(path: &str, overrides: Option<&HashMap<String, bool>>) -> bool {
    let key = norm_path_key(path);
    if let Some(o) = overrides {
        if let Some(v) = o.get(&key) {
            return *v;
        }
    }
    Path::new(path).is_dir()
}

/// Build the per-folder view from the current tracks. `overrides` carries scan-time reachability
/// so a root that failed mid-scan reports what the scan actually found.
fn folder_views(
    db: &Db,
    tracks: &[LocalTrack],
    overrides: Option<&HashMap<String, bool>>,
) -> Vec<LocalFolder> {
    let meta = folder_meta(db);
    let keys: Vec<String> = tracks.iter().map(|t| norm_path_key(&t.path)).collect();
    folder_paths(db)
        .into_iter()
        .map(|path| {
            let key = norm_path_key(&path);
            let m = meta.get(&key).cloned().unwrap_or_default();
            let track_count = keys.iter().filter(|k| path_under_key(k, &key)).count();
            LocalFolder {
                track_count,
                last_scanned_at: m.last_scanned_at,
                auto_watch: m.auto_watch,
                reachable: folder_reachable(&path, overrides),
                path,
            }
        })
        .collect()
}

/// Watched folders with their counts and status.
pub fn folders(db: &Db) -> Vec<LocalFolder> {
    let tracks = db.local_tracks(None);
    folder_views(db, &tracks, None)
}

/// Add a folder (no-op if it's already watched, or nested inside one that is). Nesting is compared
/// by path component, not by string prefix — `\` separators and a trailing slash both make the
/// textual version wrong, and a missed nesting means every file in it is scanned twice.
pub fn add_folder(db: &Db, path: String) {
    let mut list = folder_paths(db);
    let new = Path::new(&path).to_path_buf();
    if list.iter().any(|f| new.starts_with(f)) {
        return;
    }
    // A new parent supersedes the children already in the list.
    list.retain(|f| !Path::new(f).starts_with(&new));
    list.push(path);
    set_folders(db, &list);
    let surviving: HashSet<String> = list.iter().map(|p| norm_path_key(p)).collect();
    let mut meta = folder_meta(db);
    meta.retain(|k, _| surviving.contains(k));
    let new_key = norm_path_key(list.last().map(String::as_str).unwrap_or_default());
    meta.entry(new_key).or_default();
    set_folder_meta(db, &meta);
}

pub fn remove_folder(db: &Db, path: &str) {
    let key = norm_path_key(path);
    let mut list = folder_paths(db);
    list.retain(|f| norm_path_key(f) != key);
    set_folders(db, &list);
    let mut meta = folder_meta(db);
    meta.remove(&key);
    set_folder_meta(db, &meta);
    let ignored = ignored_paths(db);
    let pruned: HashSet<String> =
        ignored.into_iter().filter(|k| !path_under_key(k, &key)).collect();
    set_ignored(db, &pruned);
}

/// Flip a watched folder's auto-watch flag. Errors when the folder isn't in the list.
pub fn set_auto_watch(db: &Db, path: &str, enabled: bool) -> Result<(), String> {
    let key = norm_path_key(path);
    let Some(stored) = folder_paths(db).into_iter().find(|f| norm_path_key(f) == key) else {
        return Err("This folder is not in your library.".into());
    };
    let mut meta = folder_meta(db);
    meta.entry(norm_path_key(&stored)).or_default().auto_watch = enabled;
    set_folder_meta(db, &meta);
    Ok(())
}

// --- scanning -----------------------------------------------------------------------------------

/// Re-read the watched folders and return the whole library. Files whose mtime hasn't moved keep
/// their stored tags, so a rescan of an unchanged collection is a stat() per file.
///
/// Blocking (disk IO + tag parsing) — call it from `spawn_blocking`.
pub fn scan(db: &Db, covers_dir: &Path) -> LocalLibrary {
    let before: HashSet<String> = card_ids_of(&db.local_tracks(None));
    let known = db.local_mtimes();
    let ignored = ignored_paths(db);
    let reparse = db.get_setting(SCAN_VERSION_SETTING).as_deref() != Some(SCAN_VERSION);
    let mut found: HashSet<String> = HashSet::new();
    let mut fresh: Vec<LocalTrack> = Vec::new();
    // Paths a scan could not look inside (unplugged drive, permissions): kept out of the purge
    // below, because "couldn't read" is not "deleted".
    let mut problems: Vec<String> = Vec::new();
    let mut reachable: HashMap<String, bool> = HashMap::new();
    let mut meta = folder_meta(db);
    let now = crate::db::now_secs();
    let mut meta_dirty = false;

    let mut seen_dirs: HashSet<PathBuf> = HashSet::new();
    for folder in folder_paths(db) {
        let root = Path::new(&folder);
        let key = norm_path_key(&folder);
        if std::fs::read_dir(root).is_err() {
            reachable.insert(key, false);
            problems.push(folder);
            continue;
        }
        reachable.insert(key.clone(), true);
        let m = meta.entry(key).or_default();
        if m.last_scanned_at != Some(now) {
            m.last_scanned_at = Some(now);
            meta_dirty = true;
        }
        walk(
            root,
            0,
            &mut seen_dirs,
            &mut |file| {
                let path = file.to_string_lossy().to_string();
                if ignored.contains(&norm_path_key(&path)) {
                    return;
                }
                let mtime = mtime_of(file);
                found.insert(path.clone());
                if !reparse && known.get(&path) == Some(&mtime) {
                    return; // unchanged since the last scan
                }
                fresh.push(read_track(file, &path, mtime, covers_dir));
            },
            &mut problems,
        );
    }
    if meta_dirty {
        set_folder_meta(db, &meta);
    }
    // One transaction for the whole scan: a per-file INSERT is a per-file fsync, which turns a
    // first scan of a few thousand tracks into minutes of waiting.
    db.put_local_tracks(&fresh);
    if reparse {
        db.set_setting(SCAN_VERSION_SETTING, SCAN_VERSION);
    }

    let mut gone: Vec<String> = known.keys().filter(|p| !found.contains(*p)).cloned().collect();
    if !problems.is_empty() {
        let problem_keys: Vec<String> = problems.iter().map(|p| norm_path_key(p)).collect();
        gone.retain(|p| {
            let k = norm_path_key(p);
            !problem_keys.iter().any(|pk| path_under_key(&k, pk))
        });
    }
    if !gone.is_empty() {
        tracing::info!(count = gone.len(), "local files disappeared — dropped from the library");
        db.delete_local_tracks(&gone);
    }

    let tracks = db.local_tracks(None);
    let after: HashSet<String> = card_ids_of(&tracks);
    // Ids the UI may still be showing: the deleted songs, plus the albums and artists that lost
    // their last track.
    let mut removed: Vec<String> = gone.into_iter().map(|p| format!("{SONG_PREFIX}{p}")).collect();
    removed.extend(before.difference(&after).cloned());

    LocalLibrary {
        folders: folder_views(db, &tracks, Some(&reachable)),
        albums: albums_of(&tracks),
        artists: artists_of(&tracks),
        songs: songs_of(&tracks),
        removed,
    }
}

/// The library as currently stored, with no disk walk. Used right after a preference flip.
pub fn library_from(db: &Db) -> LocalLibrary {
    let tracks = db.local_tracks(None);
    LocalLibrary {
        folders: folder_views(db, &tracks, None),
        albums: albums_of(&tracks),
        artists: artists_of(&tracks),
        songs: songs_of(&tracks),
        removed: Vec::new(),
    }
}

/// Recurse into `dir`, calling `on_file` for every audio file. Errors (permissions, a folder that
/// was unplugged) are recorded in `problems` rather than failing the scan.
///
/// Symlinks are followed — a music folder full of links to an external drive is a normal setup, and
/// refusing to follow them means those users see an empty library. `seen` (canonical paths) is what
/// keeps a link that points back up the tree from recursing forever; the depth cap is the backstop
/// for paths that can't be canonicalized.
fn walk(
    dir: &Path,
    depth: usize,
    seen: &mut HashSet<PathBuf>,
    on_file: &mut impl FnMut(&Path),
    problems: &mut Vec<String>,
) {
    if depth > MAX_DEPTH || !seen.insert(dir.canonicalize().unwrap_or_else(|_| dir.to_path_buf())) {
        return;
    }
    let entries = match std::fs::read_dir(dir) {
        Ok(entries) => entries,
        Err(_) => {
            if depth > 0 {
                problems.push(dir.to_string_lossy().to_string());
            }
            return;
        }
    };
    for entry in entries {
        let Ok(entry) = entry else { continue };
        let path = entry.path();
        // `metadata` follows symlinks (unlike `entry.file_type`), so a linked album folder or a
        // linked file is treated as what it points at.
        let meta = match std::fs::metadata(&path) {
            Ok(meta) => meta,
            Err(_) => {
                problems.push(path.to_string_lossy().to_string());
                continue;
            }
        };
        if meta.is_dir() {
            walk(&path, depth + 1, seen, on_file, problems);
        } else if meta.is_file() && is_audio(&path) {
            on_file(&path);
        }
    }
}

fn is_audio(path: &Path) -> bool {
    path.extension()
        .and_then(|e| e.to_str())
        .map(|e| AUDIO_EXT.contains(&e.to_ascii_lowercase().as_str()))
        .unwrap_or(false)
}

fn mtime_of(path: &Path) -> i64 {
    std::fs::metadata(path)
        .and_then(|m| m.modified())
        .ok()
        .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0)
}

/// Read one file's tags. Missing tags fall back to the filename and the parent folder, and a file
/// lofty can't parse at all is still listed from its filename — mpv plays far more formats than
/// any tag reader understands, and a track that silently never appears is worse than one with a
/// thin label.
fn read_track(file: &Path, path: &str, mtime: i64, covers_dir: &Path) -> LocalTrack {
    let tagged = lofty::probe::Probe::open(file).ok().and_then(|p| p.read().ok());
    let duration_secs =
        tagged.as_ref().map(|t| t.properties().duration().as_secs() as i64).unwrap_or(0);
    let bitrate =
        tagged.as_ref().and_then(|t| t.properties().audio_bitrate()).map(i64::from).unwrap_or(0);
    let size_bytes = std::fs::metadata(file).map(|m| m.len() as i64).unwrap_or(0);
    let tag = tagged.as_ref().and_then(|t| t.primary_tag().or_else(|| t.first_tag()));
    let str_tag = |get: fn(&lofty::tag::Tag) -> Option<std::borrow::Cow<'_, str>>| {
        tag.and_then(get).map(|s| s.trim().to_string()).filter(|s| !s.is_empty())
    };

    let title = str_tag(|t| t.title());
    let artist = str_tag(|t| t.artist());
    let album = str_tag(|t| t.album());
    // The album artist is what groups a compilation into one album instead of one per track.
    let album_artist = tag
        .and_then(|t| t.get_string(&ItemKey::AlbumArtist).map(|s| s.trim().to_string()))
        .filter(|s| !s.is_empty());

    let dir = file.parent();
    let stem = file.file_stem().map(|s| s.to_string_lossy().to_string()).unwrap_or_default();
    // Untagged files are the common case for anything not ripped by a tagger, and "Artist - Title"
    // is what those filenames almost always say. Only consulted when the tags are silent.
    let (from_name_artist, from_name_title) = split_filename(&stem);
    let title = title.unwrap_or(from_name_title);
    let artist = artist.or(from_name_artist).unwrap_or_else(|| UNKNOWN_ARTIST.into());

    // With no album tag the folder is the album: loose files in one directory belong together
    // whoever performs them, so the key is the folder, not the folder *plus* the artist (which
    // would split "Downloads" into one album per artist).
    let tagged_album = album.is_some();
    let (album, album_key) = match album {
        Some(a) => {
            let key = tagged_album_key(&a, album_artist.as_deref(), dir);
            (a, key)
        }
        None => {
            let name = dir
                .and_then(|d| d.file_name())
                .map(|s| s.to_string_lossy().to_string())
                .unwrap_or_else(|| "Local music".into());
            let key = folder_key(dir, &name);
            (name, key)
        }
    };
    // Artwork comes from the file itself, or from a real album it belongs to. A file with no album
    // tag has neither: it sits in a folder next to unrelated downloads, so neither the folder's
    // picture nor a neighbour's embedded art is its cover. Its own picture (cached per file, not
    // per pseudo-album) or nothing, and the UI draws a music note for nothing.
    let cover = if tagged_album {
        cover_for(&album_key, tag, dir, covers_dir)
    } else {
        embedded_cover(&format!("file-{}", short_digest(path)), tag, covers_dir)
    };

    LocalTrack {
        path: path.to_owned(),
        title,
        artist,
        album,
        album_key,
        album_artist,
        track_no: number(tag, &ItemKey::TrackNumber),
        disc_no: number(tag, &ItemKey::DiscNumber),
        duration_secs,
        cover,
        mtime,
        year: tag.and_then(|t| t.year()).map(i64::from).unwrap_or(0),
        genre: str_tag(|t| t.genre()).unwrap_or_default(),
        bitrate,
        size_bytes,
    }
}

/// A track or disc number, 0 when there is none. Read by hand because lofty's `track()` and
/// `disk()` parse the whole string, and a FLAC tag often holds "1/2", which they read as nothing.
fn number(tag: Option<&lofty::tag::Tag>, key: &ItemKey) -> i64 {
    tag.and_then(|t| t.get_string(key))
        .and_then(|s| s.split('/').next()?.trim().parse().ok())
        .unwrap_or(0)
}

/// "PARTYNEXTDOOR, Drake - CN TOWER" → (artist, title). Splits on the first " - " only, so
/// "Artist - Song - Live" keeps the suffix on the title where it belongs. No separator means the
/// whole name is the title and nothing is claimed about the artist.
/// ponytail: one separator, no track-number stripping. Real tags beat any of this, so the parsing
/// only has to be better than "Unknown artist".
fn split_filename(stem: &str) -> (Option<String>, String) {
    match stem.split_once(" - ") {
        Some((artist, title)) if !artist.trim().is_empty() && !title.trim().is_empty() => {
            (Some(artist.trim().to_string()), title.trim().to_string())
        }
        _ => (None, stem.to_string()),
    }
}

/// Forget a single file the moment it turns out to be gone (a play attempt found nothing there).
/// Returns the ids the UI might still be showing: the song, plus its album when that was the last
/// track left in it. Same shape as a scan's `removed`, so both feed one prune on the UI side.
pub fn forget_missing(db: &Db, path: &str) -> Vec<String> {
    let all = db.local_tracks(None);
    db.delete_local_tracks(&[path.to_owned()]);
    let mut ids = vec![format!("{SONG_PREFIX}{path}")];
    let Some(gone) = all.iter().find(|t| t.path == path) else { return ids };
    let others: Vec<&LocalTrack> = all.iter().filter(|t| t.path != path).collect();
    if !others.iter().any(|t| t.album_key == gone.album_key) {
        ids.push(album_id_of(gone));
    }
    if !others.iter().any(|t| t.artist == gone.artist) {
        ids.push(artist_id_of(gone));
    }
    ids
}

/// Which key groups a tagged album. An AlbumArtist tag names the owner, guests and all (issue
/// #96). Without one the folder does: keying on the per-track artist splits a compilation into one
/// album per performer, which is issue #268.
///
/// ponytail: an untagged multi-disc rip in Disc 1/Disc 2 subfolders lists as two albums. Tag
/// AlbumArtist, or walk up a folder when the name reads like a disc, if anyone reports it.
fn tagged_album_key(album: &str, album_artist: Option<&str>, dir: Option<&Path>) -> String {
    match album_artist {
        Some(aa) => album_key(aa, album),
        None => folder_key(dir, album),
    }
}

/// A stable, readable album id: `artist--album`, sanitized to a safe filename (it doubles as the
/// extracted cover's name). Deliberately not a hash — this id is persisted in Shortcuts, so it has
/// to survive across releases.
fn album_key(artist: &str, album: &str) -> String {
    let raw = format!("{artist}--{album}");
    let key = sanitize(&raw);
    // Long names get cut to fit a filename, and two box-set volumes can be identical for the first
    // 80 characters. A digest of the full name keeps them apart.
    if raw.chars().count() > KEY_CHARS {
        format!("{key}-{}", short_digest(&raw))
    } else {
        key
    }
}

/// Key length cap: long enough to stay readable, short enough for every filesystem.
const KEY_CHARS: usize = 80;

/// The key for files with no album tag: the folder is the album. Includes a digest of the full
/// path, because two different "Downloads" folders are two different albums.
fn folder_key(dir: Option<&Path>, name: &str) -> String {
    let path = dir.map(|d| d.to_string_lossy().to_string()).unwrap_or_default();
    format!("dir-{}-{}", short_digest(&path), sanitize(name))
}

/// Lowercase, keep letters and digits (any script — collapsing non-ASCII would make every Japanese
/// album the same id), everything else becomes `-`. All the characters that survive are legal in a
/// filename on every platform we ship to.
fn sanitize(raw: &str) -> String {
    raw.to_lowercase()
        .chars()
        .map(|c| if c.is_alphanumeric() || c == '-' { c } else { '-' })
        // `char`s, not bytes: truncating a String mid-codepoint panics.
        .take(KEY_CHARS)
        .collect()
}

/// Short, stable hash of a string (FNV-1a, hex). Only used to keep same-named folders apart, so
/// it needs to be deterministic across releases — which `DefaultHasher` explicitly is not.
fn short_digest(s: &str) -> String {
    let mut h: u64 = 0xcbf2_9ce4_8422_2325;
    for b in s.as_bytes() {
        h ^= *b as u64;
        h = h.wrapping_mul(0x100_0000_01b3);
    }
    // Low 48 bits: exactly 12 hex digits, so a key's length is predictable.
    format!("{:012x}", h & 0xffff_ffff_ffff)
}

/// The album's cover: the first embedded picture (written once into `covers_dir`), else an image
/// sitting next to the tracks. Extraction is skipped when the file is already there, so a rescan
/// doesn't rewrite artwork.
fn cover_for(
    album_key: &str,
    tag: Option<&lofty::tag::Tag>,
    dir: Option<&Path>,
    covers_dir: &Path,
) -> Option<String> {
    embedded_cover(album_key, tag, covers_dir).or_else(|| {
        let dir = dir?;
        COVER_FILES
            .iter()
            .map(|name| dir.join(name))
            .find(|p| p.exists())
            .map(|p| p.to_string_lossy().to_string())
    })
}

/// The picture inside the file, written once into `covers_dir` under `key` and reused after that.
/// `key` is the album for real albums (one extraction per album) and the file for everything else.
fn embedded_cover(key: &str, tag: Option<&lofty::tag::Tag>, covers_dir: &Path) -> Option<String> {
    // The extension matters: the webview gets these over Tauri's asset protocol, which types the
    // response from the file name.
    for ext in ["jpg", "png"] {
        let cached = covers_dir.join(format!("{key}.{ext}"));
        if cached.exists() {
            return Some(cached.to_string_lossy().to_string());
        }
    }
    let pic = tag.and_then(|t| t.pictures().first())?;
    let ext = match pic.mime_type() {
        Some(lofty::picture::MimeType::Png) => "png",
        _ => "jpg",
    };
    let out = covers_dir.join(format!("{key}.{ext}"));
    std::fs::create_dir_all(covers_dir).ok();
    std::fs::write(&out, pic.data()).ok().map(|_| out.to_string_lossy().to_string())
}

// --- shaping into the app's models ----------------------------------------------------------

fn album_id_of(t: &LocalTrack) -> String {
    format!("{ALBUM_PREFIX}{}", t.album_key)
}

fn artist_id_of(t: &LocalTrack) -> String {
    format!("{ARTIST_PREFIX}{}", primary_artist(&t.artist))
}

/// Every browseId a set of tracks puts on screen. A scan diffs this before and after to find the
/// cards that lost their last file, so Shortcuts tiles pointing at them go at the same moment.
fn card_ids_of(tracks: &[LocalTrack]) -> HashSet<String> {
    tracks.iter().flat_map(|t| [album_id_of(t), artist_id_of(t)]).collect()
}

pub fn to_song(t: &LocalTrack) -> SongItem {
    SongItem {
        video_id: format!("{SONG_PREFIX}{}", t.path),
        title: t.title.clone(),
        artists: t.artist.clone(),
        album: Some(t.album.clone()),
        // No `album_id`: that field is what puts "Go to album" in a track's ⋯ menu, and a file on
        // this disk has no album page worth offering there. The Local tab's album grid is how you
        // get to one. The album *name* stays — scrobbling and lyrics matching both use it.
        album_id: None,
        // 0 means "the tag reader couldn't say"; mpv fills the real length in once it plays.
        duration: (t.duration_secs > 0).then(|| fmt_duration(t.duration_secs)),
        thumbnail: t.cover.clone(),
        ..Default::default()
    }
}

fn songs_of(tracks: &[LocalTrack]) -> Vec<SongItem> {
    tracks.iter().map(to_song).collect()
}

/// One card per album, sorted by title.
fn albums_of(tracks: &[LocalTrack]) -> Vec<BrowseItem> {
    let mut groups: HashMap<&str, Vec<&LocalTrack>> = HashMap::new();
    for t in tracks {
        groups.entry(t.album_key.as_str()).or_default().push(t);
    }
    let mut albums: Vec<BrowseItem> = groups
        .values()
        .map(|ts| {
            let n = ts.len();
            // The card's face is the first track that actually has artwork.
            let face = ts.iter().find(|t| t.cover.is_some()).unwrap_or(&ts[0]);
            BrowseItem {
                kind: "album",
                id: album_id_of(face),
                title: face.album.clone(),
                subtitle: Some(format!(
                    "{} • {} song{}",
                    album_artist(ts),
                    n,
                    if n == 1 { "" } else { "s" }
                )),
                thumbnail: face.cover.clone(),
                duration: None,
                album_id: None,
                artist_runs: Vec::new(),
                play_count: None,
                is_video: false,
                is_upload: false,
                // Nothing on disk says explicit: no tag carries it and there is no row to badge.
                explicit: false,
            }
        })
        .collect();
    albums.sort_by_key(|a| a.title.to_lowercase());
    albums
}

/// Who a track counts under. A tag naming a collaboration ("Drake; 21 Savage", "Drake feat.
/// Future") belongs to whoever it names first: a circle per guest list is one-song noise, and the
/// track's row still shows the whole line.
///
/// ponytail: splits on ";" and the feat. markers only. "," and "&" are left alone on purpose —
/// they sit inside real names ("Tyler, The Creator", "Earth, Wind & Fire") often enough that
/// splitting on them invents worse artists than it merges.
pub(crate) fn primary_artist(artist: &str) -> &str {
    let mut cut = artist.find(';').unwrap_or(artist.len());
    let lower = artist.to_lowercase();
    for marker in [" feat.", " feat ", " ft.", " ft ", " featuring "] {
        if let Some(i) = lower.find(marker) {
            cut = cut.min(i);
        }
    }
    // `get`, not a slice: lowercasing can shift byte offsets (İ and friends), and the safe way to
    // be wrong is to leave the name whole.
    artist.get(..cut).unwrap_or(artist).trim()
}

/// One circle per artist, sorted by name.
fn artists_of(tracks: &[LocalTrack]) -> Vec<BrowseItem> {
    let mut groups: HashMap<&str, Vec<&LocalTrack>> = HashMap::new();
    for t in tracks {
        groups.entry(primary_artist(&t.artist)).or_default().push(t);
    }
    let mut artists: Vec<BrowseItem> = groups
        .iter()
        .map(|(name, ts)| {
            let n = ts.len();
            BrowseItem {
                kind: "artist",
                id: format!("{ARTIST_PREFIX}{name}"),
                title: (*name).to_string(),
                subtitle: Some(format!("{} song{}", n, if n == 1 { "" } else { "s" })),
                // The face is the first track that has artwork — an artist has no portrait of
                // their own on disk, so a cover from their music is the closest thing.
                thumbnail: ts.iter().find_map(|t| t.cover.clone()),
                duration: None,
                album_id: None,
                artist_runs: Vec::new(),
                play_count: None,
                is_video: false,
                is_upload: false,
                explicit: false,
            }
        })
        .collect();
    artists.sort_by_key(|a| a.title.to_lowercase());
    artists
}

/// Who an album is by. The AlbumArtist tag wins when the files carry one and agree on it: an album
/// with guests on half its tracks is still that artist's, and calling it a compilation was issue
/// #96. Failing that, the one artist on it, or "Various artists" — a folder of loose downloads is
/// grouped as one album (see `read_track`), and claiming it belongs to whichever track happened to
/// be first would be wrong on most of its rows.
fn album_artist(tracks: &[&LocalTrack]) -> String {
    let mut tagged = tracks.iter().filter_map(|t| t.album_artist.as_deref());
    if let Some(first) = tagged.next() {
        if tagged.all(|a| a == first) {
            return first.to_string();
        }
    }
    let first = tracks.first().map(|t| t.artist.as_str()).unwrap_or(UNKNOWN_ARTIST);
    if tracks.iter().all(|t| t.artist == first) {
        first.to_string()
    } else {
        "Various artists".to_string()
    }
}

/// The album page for a local album, in the same shape the YouTube one uses so the route is shared.
pub fn album_page(db: &Db, album_key: &str) -> AlbumPage {
    let tracks = db.local_tracks(Some(album_key));
    let title = tracks.first().map(|t| t.album.clone());
    let artist = (!tracks.is_empty()).then(|| album_artist(&tracks.iter().collect::<Vec<_>>()));
    page_of(title, artist, &tracks)
}

/// One local artist's page: everything of theirs on this disk, grouped by album (the query's own
/// order). It renders through the *album* route, because a file on disk has no YouTube channel
/// behind it — nothing the real artist page offers (subscribe, radio, related) applies.
pub fn artist_page(db: &Db, name: &str) -> AlbumPage {
    let tracks: Vec<LocalTrack> =
        db.local_tracks(None).into_iter().filter(|t| primary_artist(&t.artist) == name).collect();
    page_of(Some(name.to_owned()), None, &tracks)
}

/// The shared body of both: a title, a track list, and nothing YouTube-shaped.
fn page_of(title: Option<String>, artist: Option<String>, tracks: &[LocalTrack]) -> AlbumPage {
    let total: i64 = tracks.iter().map(|t| t.duration_secs).sum();
    AlbumPage {
        title,
        artist,
        artist_id: None,
        artist_runs: Vec::new(),
        artist_thumbnail: None,
        subtitle: Some("On this device".into()),
        second_subtitle: Some(format!(
            "{} song{} • {}",
            tracks.len(),
            if tracks.len() == 1 { "" } else { "s" },
            fmt_duration(total)
        )),
        description: None,
        thumbnail: tracks.iter().find_map(|t| t.cover.clone()),
        items: songs_of(tracks),
        continuation: None,
        explicit: false,
        // No YouTube playlist behind it: no radio to seed, nothing to save to the library, and
        // nothing to recommend alongside it.
        playlist_id: None,
        in_library: false,
        sections: Vec::new(),
        moved_to: None,
    }
}

/// Seconds → "3:47" / "1:08:20".
fn fmt_duration(secs: i64) -> String {
    let (h, m, s) = (secs / 3600, (secs % 3600) / 60, secs % 60);
    if h > 0 {
        format!("{h}:{m:02}:{s:02}")
    } else {
        format!("{m}:{s:02}")
    }
}

/// Everything the player needs for a local file. The "stream url" is just the path — mpv opens it
/// directly, so playback works with no network at all. Errs when the file is gone (the user
/// deleted it since the scan): the queue skips it like any other unplayable track.
pub fn playback_data(video_id: &str, path: &str) -> Result<crate::orchestrator::PlaybackData, ()> {
    if !Path::new(path).is_file() {
        return Err(());
    }
    Ok(crate::orchestrator::PlaybackData {
        video_id: video_id.to_owned(),
        stream_url: path.to_owned(),
        itag: 0,
        headers: HashMap::new(),
        // Never expires, and never enters the URL cache (see `AppState::resolve`).
        expires_in_seconds: i64::MAX / 2,
        // No loudness metadata in the general case; mpv plays the file as mastered.
        loudness_db: None,
        playback_ping: None,
        title: None,
        artists: None,
        duration: None,
        // A file on disk has no `musicVideoType`, and video mode skips local ids anyway.
        is_video: None,
        is_episode: None,
        live: false,
        thumbnail: None,
        stream_client: "local".to_owned(),
    })
}

/// Let the webview fetch exactly the artwork we hand it, and nothing else.
///
/// The asset protocol's static scope is empty on purpose: it can't name folders the user picks at
/// runtime, and the usual `"**"` shortcut would put every file on the machine behind a URL the page
/// could fetch. Both the stored path and its canonical form are allowed, because the scope check
/// canonicalizes what it is asked about — without that, a music folder that is a symlink to an
/// external drive gets its covers refused.
pub fn allow_covers(app: &tauri::AppHandle, songs: &[SongItem]) {
    use tauri::Manager;
    let scope = app.asset_protocol_scope();
    let mut seen: HashSet<&str> = HashSet::new();
    for cover in songs.iter().filter_map(|s| s.thumbnail.as_deref()) {
        if !seen.insert(cover) {
            continue;
        }
        let _ = scope.allow_file(cover);
        if let Ok(real) = Path::new(cover).canonicalize() {
            let _ = scope.allow_file(real);
        }
    }
}

/// Allow the watched folders and the covers directory at startup, before the window loads. Without
/// it, a restored queue whose current track is a local file asks for its artwork before the first
/// scan has finished and gets a 403 it never retries.
pub fn allow_music_paths(app: &tauri::AppHandle, db: &Db) {
    use tauri::Manager;
    let scope = app.asset_protocol_scope();
    for dir in folders(db)
        .into_iter()
        .map(|f| f.path)
        .chain([covers_dir(app).to_string_lossy().to_string()])
    {
        let _ = scope.allow_directory(&dir, true);
        if let Ok(real) = Path::new(&dir).canonicalize() {
            let _ = scope.allow_directory(real, true);
        }
    }
}

/// The covers directory, alongside the SQLite file (not inside the audio cache — "Clear caches"
/// must not wipe artwork that only a full re-tag would regenerate).
pub fn covers_dir(app: &tauri::AppHandle) -> PathBuf {
    use tauri::Manager;
    app.path().app_data_dir().unwrap_or_else(|_| std::env::temp_dir()).join("covers")
}

// --- tag / artwork editor -----------------------------------------------------------------------

/// What the Edit tags dialog sends. Every field defaults so an older UI that only knows a few of
/// them still round-trips cleanly. `cover_mode` is `"keep"` (default), `"reset"`, or `"file"`.
#[derive(Debug, Default, Clone, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct TagEdit {
    pub title: String,
    pub artist: String,
    pub album: String,
    pub album_artist: String,
    pub track_no: u32,
    pub disc_no: u32,
    pub year: u32,
    pub genre: String,
    pub cover_mode: String,
    pub cover_path: Option<String>,
}

/// Everything the Edit tags dialog needs to prefill.
#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LocalTrackDetail {
    pub path: String,
    pub title: String,
    pub artist: String,
    pub album: String,
    pub album_artist: String,
    pub track_no: u32,
    pub disc_no: u32,
    pub year: u32,
    pub genre: String,
    pub duration_secs: i64,
    pub bitrate: i64,
    pub size_bytes: i64,
    pub cover: Option<String>,
}

impl From<&LocalTrack> for LocalTrackDetail {
    fn from(t: &LocalTrack) -> Self {
        Self {
            path: t.path.clone(),
            title: t.title.clone(),
            artist: t.artist.clone(),
            album: t.album.clone(),
            album_artist: t.album_artist.clone().unwrap_or_default(),
            track_no: t.track_no.max(0) as u32,
            disc_no: t.disc_no.max(0) as u32,
            year: t.year.max(0) as u32,
            genre: t.genre.clone(),
            duration_secs: t.duration_secs,
            bitrate: t.bitrate,
            size_bytes: t.size_bytes,
            cover: t.cover.clone(),
        }
    }
}

fn in_watched_scope(db: &Db, path: &str) -> bool {
    folder_paths(db).iter().any(|root| path_under(path, root))
}

pub fn track_detail(db: &Db, path: &str) -> Result<LocalTrackDetail, String> {
    db.local_tracks(None)
        .iter()
        .find(|t| t.path == path)
        .map(LocalTrackDetail::from)
        .ok_or_else(|| "This track is no longer in your library.".into())
}

/// Write edited tags back into the file, then re-read it and refresh the stored row and cover
/// cache. Only files under a watched folder and of a supported audio type are touched. A cover
/// pick is validated and read before the tag is opened, so a bad image never leaves a half-written
/// file behind.
pub fn apply_tag_edit(
    db: &Db,
    covers_dir: &Path,
    path: &str,
    edit: &TagEdit,
) -> Result<LocalTrack, String> {
    if !in_watched_scope(db, path) {
        return Err("Only files inside a watched folder can be edited.".into());
    }
    let file = Path::new(path);
    if !is_audio(file) {
        return Err("This file type can't be tagged.".into());
    }
    if !file.is_file() {
        return Err("This file is no longer on disk.".into());
    }
    let old = db
        .local_tracks(None)
        .into_iter()
        .find(|t| t.path == path)
        .ok_or_else(|| "This track is no longer in your library.".to_string())?;

    let new_cover: Option<Picture> = match edit.cover_mode.as_str() {
        "file" => {
            let src = edit
                .cover_path
                .as_deref()
                .filter(|p| !p.is_empty())
                .ok_or_else(|| "Pick an image file first.".to_string())?;
            let meta =
                std::fs::metadata(src).map_err(|_| "That image file can't be read.".to_string())?;
            if meta.len() > MAX_COVER_BYTES {
                return Err("That image is larger than 12 MB.".into());
            }
            let mut f = std::fs::File::open(src)
                .map_err(|_| "That image file can't be read.".to_string())?;
            let mut bytes = Vec::new();
            f.read_to_end(&mut bytes).map_err(|_| "That image file can't be read.".to_string())?;
            let mut pic = Picture::from_reader(&mut Cursor::new(&bytes[..])).map_err(|_| {
                "That file isn't a supported image (JPEG or PNG works best).".to_string()
            })?;
            pic.set_pic_type(PictureType::CoverFront);
            Some(pic)
        }
        _ => None,
    };

    let tagged = lofty::probe::Probe::open(file)
        .map_err(|e| format!("Couldn't read this file's tags: {e}"))?
        .read()
        .map_err(|e| format!("Couldn't read this file's tags: {e}"))?;
    let mut tag = match tagged.primary_tag().or_else(|| tagged.first_tag()) {
        Some(t) => t.clone(),
        None => lofty::tag::Tag::new(tagged.primary_tag_type()),
    };

    let set_text = |tag: &mut lofty::tag::Tag, key: ItemKey, val: &str| {
        let v = val.trim();
        if v.is_empty() {
            tag.remove_key(&key);
        } else {
            tag.insert_text(key, v.to_string());
        }
    };
    set_text(&mut tag, ItemKey::TrackTitle, &edit.title);
    set_text(&mut tag, ItemKey::TrackArtist, &edit.artist);
    set_text(&mut tag, ItemKey::AlbumTitle, &edit.album);
    set_text(&mut tag, ItemKey::AlbumArtist, &edit.album_artist);
    set_text(&mut tag, ItemKey::Genre, &edit.genre);
    if edit.track_no > 0 {
        tag.set_track(edit.track_no);
    } else {
        tag.remove_track();
    }
    if edit.disc_no > 0 {
        tag.set_disk(edit.disc_no);
    } else {
        tag.remove_disk();
    }
    if edit.year > 0 {
        tag.set_year(edit.year);
    } else {
        tag.remove_year();
    }
    match edit.cover_mode.as_str() {
        "reset" => {
            while !tag.pictures().is_empty() {
                tag.remove_picture(0);
            }
        }
        "file" => {
            while !tag.pictures().is_empty() {
                tag.remove_picture(0);
            }
            if let Some(pic) = new_cover {
                tag.push_picture(pic);
            }
        }
        _ => {}
    }
    tag.save_to_path(file, WriteOptions::default())
        .map_err(|e| format!("Couldn't save tags: {e}"))?;

    let file_key = format!("file-{}", short_digest(path));
    for key in [old.album_key.as_str(), file_key.as_str()] {
        for ext in ["jpg", "png"] {
            let _ = std::fs::remove_file(covers_dir.join(format!("{key}.{ext}")));
        }
    }
    // Re-read so the stored row matches what's now in the file, including the fresh cover cache.
    db.delete_local_tracks(&[path.to_owned()]);
    let mtime = mtime_of(file);
    let fresh = read_track(file, path, mtime, covers_dir);
    db.put_local_tracks(std::slice::from_ref(&fresh));
    Ok(fresh)
}

// --- duplicates ---------------------------------------------------------------------------------

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DuplicateFile {
    pub path: String,
    pub title: String,
    pub artist: String,
    pub album: String,
    pub format: String,
    pub bitrate: i64,
    pub size_bytes: i64,
    pub duration_secs: i64,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DuplicateGroup {
    pub id: String,
    /// `"tags"` when the files share normalized artist + title, `"content"` when only the bytes
    /// match.
    pub reason: String,
    pub hash: String,
    pub keep_path: String,
    pub reclaimable_bytes: i64,
    pub files: Vec<DuplicateFile>,
}

#[derive(Debug, Clone, Default, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DuplicateReport {
    pub groups: Vec<DuplicateGroup>,
    pub scanned: usize,
    pub cancelled: bool,
}

fn norm_text(s: &str) -> String {
    s.chars().filter(|c| c.is_alphanumeric()).flat_map(|c| c.to_lowercase()).collect()
}

struct UnionFind {
    parent: Vec<usize>,
}

impl UnionFind {
    fn find(&mut self, mut x: usize) -> usize {
        while self.parent[x] != x {
            let p = self.parent[x];
            self.parent[x] = self.parent[p];
            x = p;
        }
        x
    }

    fn union(&mut self, a: usize, b: usize) {
        let (ra, rb) = (self.find(a), self.find(b));
        if ra != rb {
            self.parent[rb] = ra;
        }
    }
}

/// Cheap pre-filter before hashing: files share normalized artist + title, or sit within two
/// seconds of each other with a size ratio of at least 0.85.
pub(crate) fn duplicate_candidates(tracks: &[LocalTrack]) -> Vec<Vec<usize>> {
    let n = tracks.len();
    let mut uf = UnionFind { parent: (0..n).collect() };
    let mut by_tag: HashMap<(String, String), Vec<usize>> = HashMap::new();
    for (i, t) in tracks.iter().enumerate() {
        let title = norm_text(&t.title);
        if title.is_empty() {
            continue;
        }
        by_tag.entry((norm_text(&t.artist), title)).or_default().push(i);
    }
    for idxs in by_tag.values() {
        for w in idxs.windows(2) {
            uf.union(w[0], w[1]);
        }
    }
    let mut by_dur: Vec<usize> =
        (0..n).filter(|&i| tracks[i].duration_secs > 0 && tracks[i].size_bytes > 0).collect();
    by_dur.sort_by_key(|&i| tracks[i].duration_secs);
    for a in 0..by_dur.len() {
        let i = by_dur[a];
        for &j in &by_dur[(a + 1)..] {
            if tracks[j].duration_secs - tracks[i].duration_secs > 2 {
                break;
            }
            let (lo, hi) = if tracks[i].size_bytes <= tracks[j].size_bytes {
                (tracks[i].size_bytes as f64, tracks[j].size_bytes as f64)
            } else {
                (tracks[j].size_bytes as f64, tracks[i].size_bytes as f64)
            };
            if hi > 0.0 && lo / hi >= 0.85 {
                uf.union(i, j);
            }
        }
    }
    let mut buckets: HashMap<usize, Vec<usize>> = HashMap::new();
    for i in 0..n {
        let r = uf.find(i);
        buckets.entry(r).or_default().push(i);
    }
    let mut out: Vec<Vec<usize>> = buckets.into_values().filter(|v| v.len() > 1).collect();
    out.sort_by_key(|v| v[0]);
    out
}

fn format_of(path: &str) -> String {
    Path::new(path)
        .extension()
        .and_then(|e| e.to_str())
        .map(|e| e.to_ascii_lowercase())
        .unwrap_or_default()
}

/// Turn confirmed content hashes into display groups. Keeps the highest bitrate, then the largest
/// file, then the first path alphabetically.
pub(crate) fn build_duplicate_groups(
    tracks: &[LocalTrack],
    candidates: &[Vec<usize>],
    hashes: &HashMap<String, String>,
) -> Vec<DuplicateGroup> {
    let mut groups: Vec<DuplicateGroup> = Vec::new();
    for cand in candidates {
        let mut by_hash: HashMap<&str, Vec<usize>> = HashMap::new();
        for &i in cand {
            if let Some(h) = hashes.get(&tracks[i].path) {
                by_hash.entry(h.as_str()).or_default().push(i);
            }
        }
        for (hash, mut idxs) in by_hash {
            if idxs.len() < 2 {
                continue;
            }
            idxs.sort_by(|&a, &b| {
                let (ta, tb) = (&tracks[a], &tracks[b]);
                tb.bitrate
                    .cmp(&ta.bitrate)
                    .then(tb.size_bytes.cmp(&ta.size_bytes))
                    .then(ta.path.cmp(&tb.path))
            });
            let keep_idx = idxs[0];
            let tag_keys: HashSet<(String, String)> = idxs
                .iter()
                .map(|&i| (norm_text(&tracks[i].artist), norm_text(&tracks[i].title)))
                .collect();
            let reason = if tag_keys.len() == 1 { "tags" } else { "content" };
            let reclaimable_bytes: i64 =
                idxs.iter().skip(1).map(|&i| tracks[i].size_bytes.max(0)).sum();
            let files: Vec<DuplicateFile> = idxs
                .iter()
                .map(|&i| {
                    let t = &tracks[i];
                    DuplicateFile {
                        path: t.path.clone(),
                        title: t.title.clone(),
                        artist: t.artist.clone(),
                        album: t.album.clone(),
                        format: format_of(&t.path),
                        bitrate: t.bitrate,
                        size_bytes: t.size_bytes,
                        duration_secs: t.duration_secs,
                    }
                })
                .collect();
            let id = hash.chars().take(16).collect::<String>();
            groups.push(DuplicateGroup {
                id,
                reason: reason.into(),
                hash: hash.to_string(),
                keep_path: tracks[keep_idx].path.clone(),
                reclaimable_bytes,
                files,
            });
        }
    }
    groups.sort_by(|a, b| {
        b.reclaimable_bytes
            .cmp(&a.reclaimable_bytes)
            .then_with(|| a.files[0].title.to_lowercase().cmp(&b.files[0].title.to_lowercase()))
    });
    groups
}

fn hash_file_cached(path: &str, cache: &StdMutex<HashMap<String, String>>) -> Option<String> {
    let meta = std::fs::metadata(path).ok()?;
    let size = meta.len();
    let mtime = meta
        .modified()
        .ok()
        .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
        .map(|d| d.as_secs())
        .unwrap_or(0);
    let key = format!("{path}|{mtime}|{size}");
    if let Ok(c) = cache.lock() {
        if let Some(h) = c.get(&key) {
            return Some(h.clone());
        }
    }
    let mut file = std::fs::File::open(path).ok()?;
    let mut hasher = Sha256::new();
    let mut buf = [0u8; 64 * 1024];
    loop {
        let n = file.read(&mut buf).ok()?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }
    let hex = format!("{:x}", hasher.finalize());
    if let Ok(mut c) = cache.lock() {
        c.insert(key, hex.clone());
    }
    Some(hex)
}

// --- watched folders: filesystem watcher service ------------------------------------------------

/// Collapses a burst of filesystem events into one rescan: waits for `WATCH_QUIET` of silence after
/// the latest event, but never longer than `WATCH_MAX` after the first.
#[derive(Debug, Default)]
pub(crate) struct DebounceWindow {
    first: Option<Instant>,
    last: Option<Instant>,
}

impl DebounceWindow {
    #[cfg(test)]
    pub(crate) fn pending(&self) -> bool {
        self.first.is_some()
    }

    pub(crate) fn note(&mut self, now: Instant) {
        if self.first.is_none() {
            self.first = Some(now);
        }
        self.last = Some(now);
    }

    pub(crate) fn wait_time(&self, now: Instant) -> Option<Duration> {
        let first = self.first?;
        let last = self.last.unwrap_or(first);
        let due = (last + WATCH_QUIET).min(first + WATCH_MAX);
        Some(due.saturating_duration_since(now))
    }

    #[cfg(test)]
    pub(crate) fn due(&self, now: Instant) -> bool {
        self.wait_time(now).is_some_and(|d| d.is_zero())
    }

    pub(crate) fn clear(&mut self) {
        self.first = None;
        self.last = None;
    }
}

fn event_is_relevant(ev: &notify::Event) -> bool {
    if matches!(ev.kind, notify::EventKind::Access(_)) {
        return false;
    }
    if ev.paths.is_empty() {
        return false;
    }
    // A directory event carries no extension; file events must be audio. Temp files and other
    // strays are ignored so a download in progress doesn't trigger rescans until it's renamed.
    ev.paths.iter().any(|p| p.extension().is_none() || is_audio(p))
}

pub struct LocalService {
    state: Arc<AppState>,
    covers: PathBuf,
    watchers: StdMutex<HashMap<String, RecommendedWatcher>>,
    events: tokio::sync::mpsc::UnboundedSender<()>,
    events_rx: StdMutex<Option<tokio::sync::mpsc::UnboundedReceiver<()>>>,
    pub(crate) dup_cache: StdMutex<HashMap<String, String>>,
    pub(crate) dup_cancel: AtomicBool,
    pub(crate) dup_running: AtomicBool,
}

impl LocalService {
    pub fn new(state: Arc<AppState>) -> Arc<Self> {
        let covers = covers_dir(&state.app);
        let (events, events_rx) = tokio::sync::mpsc::unbounded_channel();
        Arc::new(Self {
            state,
            covers,
            watchers: StdMutex::new(HashMap::new()),
            events,
            events_rx: StdMutex::new(Some(events_rx)),
            dup_cache: StdMutex::new(HashMap::new()),
            dup_cancel: AtomicBool::new(false),
            dup_running: AtomicBool::new(false),
        })
    }

    /// Bring watchers in line with the folder list, then spawn the debounce loop. Call once at
    /// startup; `sync_watchers` is called again after every folder/preference change.
    pub fn start(self: &Arc<Self>) {
        self.sync_watchers();
        let Some(mut rx) = self.events_rx.lock().ok().and_then(|mut g| g.take()) else {
            return;
        };
        let this = self.clone();
        tauri::async_runtime::spawn(async move {
            let mut window = DebounceWindow::default();
            loop {
                match window.wait_time(Instant::now()) {
                    Some(wait) => {
                        tokio::select! {
                            msg = rx.recv() => {
                                if msg.is_none() { break; }
                                window.note(Instant::now());
                            }
                            _ = tokio::time::sleep(wait) => {
                                window.clear();
                                this.rescan_from_watcher();
                            }
                        }
                    }
                    None => match rx.recv().await {
                        Some(()) => window.note(Instant::now()),
                        None => break,
                    },
                }
            }
        });
    }

    /// Open a recursive watcher for every auto-watched reachable folder, drop the rest. Watchers
    /// stay in the map (keeping the OS handles alive) until the folder is turned off or removed.
    pub fn sync_watchers(&self) {
        let wanted: Vec<String> = folders(&self.state.db)
            .into_iter()
            .filter(|f| f.auto_watch && f.reachable)
            .map(|f| f.path)
            .collect();
        let Ok(mut watchers) = self.watchers.lock() else { return };
        let wanted_keys: HashSet<String> = wanted.iter().map(|p| norm_path_key(p)).collect();
        let existing: Vec<String> = watchers.keys().cloned().collect();
        for k in existing {
            if !wanted_keys.contains(&k) {
                watchers.remove(&k);
            }
        }
        for path in wanted {
            let key = norm_path_key(&path);
            if watchers.contains_key(&key) {
                continue;
            }
            let tx = self.events.clone();
            let watcher = notify::recommended_watcher(move |res: notify::Result<notify::Event>| {
                if let Ok(ev) = res {
                    if event_is_relevant(&ev) {
                        let _ = tx.send(());
                    }
                }
            });
            match watcher {
                Ok(mut w) => {
                    if let Err(e) = w.watch(Path::new(&path), RecursiveMode::Recursive) {
                        tracing::warn!(%e, %path, "could not watch local folder");
                    } else {
                        watchers.insert(key, w);
                    }
                }
                Err(e) => tracing::warn!(%e, %path, "could not start folder watcher"),
            }
        }
    }

    fn rescan_from_watcher(self: &Arc<Self>) {
        let this = self.clone();
        tauri::async_runtime::spawn(async move {
            let state = this.state.clone();
            let covers = this.covers.clone();
            let Ok(lib) =
                tauri::async_runtime::spawn_blocking(move || scan(&state.db, &covers)).await
            else {
                return;
            };
            allow_covers(&this.state.app, &lib.songs);
            let _ = this.state.app.emit(
                "local-changed",
                serde_json::json!({ "removed": lib.removed, "reload": true }),
            );
            this.sync_watchers();
        });
    }

    /// Blocking duplicate scan: pre-filter, hash candidates on two workers, group. Cancellable
    /// through `cancel_duplicates`; a second call while one is running answers immediately.
    pub fn find_duplicates(&self) -> DuplicateReport {
        if self.dup_running.swap(true, Ordering::SeqCst) {
            return DuplicateReport { cancelled: true, ..Default::default() };
        }
        self.dup_cancel.store(false, Ordering::SeqCst);
        let tracks = self.state.db.local_tracks(None);
        let candidates = duplicate_candidates(&tracks);
        let hashed: Vec<&LocalTrack> = candidates.iter().flatten().map(|&i| &tracks[i]).collect();
        let results: StdMutex<HashMap<String, String>> = StdMutex::new(HashMap::new());
        if !hashed.is_empty() {
            let next = AtomicUsize::new(0);
            std::thread::scope(|s| {
                for _ in 0..2 {
                    s.spawn(|| loop {
                        if self.dup_cancel.load(Ordering::Relaxed) {
                            break;
                        }
                        let i = next.fetch_add(1, Ordering::Relaxed);
                        let Some(t) = hashed.get(i) else { break };
                        if let Some(h) = hash_file_cached(&t.path, &self.dup_cache) {
                            if let Ok(mut r) = results.lock() {
                                r.insert(t.path.clone(), h);
                            }
                        }
                    });
                }
            });
        }
        let cancelled = self.dup_cancel.load(Ordering::SeqCst);
        self.dup_running.store(false, Ordering::SeqCst);
        let hashes = results.into_inner().unwrap_or_default();
        let groups = if cancelled {
            Vec::new()
        } else {
            build_duplicate_groups(&tracks, &candidates, &hashes)
        };
        DuplicateReport { groups, scanned: hashed.len(), cancelled }
    }

    pub fn cancel_duplicates(&self) {
        self.dup_cancel.store(true, Ordering::SeqCst);
    }
}

// --- removing tracks, trash, reveal -------------------------------------------------------------

/// Keep only paths that point at an audio file inside a watched folder (and optionally still
/// exist on disk).
fn owned_audio_paths(db: &Db, paths: &[String], must_exist: bool) -> Vec<String> {
    let roots = folder_paths(db);
    paths
        .iter()
        .filter(|p| {
            is_audio(Path::new(p))
                && roots.iter().any(|r| path_under(p, r))
                && (!must_exist || Path::new(p).is_file())
        })
        .cloned()
        .collect()
}

#[cfg(windows)]
pub fn trash_paths(paths: &[String]) -> Result<(), String> {
    use windows::core::PCWSTR;
    use windows::Win32::UI::Shell::{
        SHFileOperationW, FOF_ALLOWUNDO, FOF_NOCONFIRMATION, FOF_NOERRORUI, FOF_SILENT, FO_DELETE,
        SHFILEOPSTRUCTW,
    };
    if paths.is_empty() {
        return Ok(());
    }
    let mut wide: Vec<u16> = Vec::new();
    for p in paths {
        wide.extend(p.encode_utf16());
        wide.push(0);
    }
    wide.push(0);
    let op = SHFILEOPSTRUCTW {
        wFunc: FO_DELETE,
        pFrom: PCWSTR(wide.as_ptr()),
        fFlags: (FOF_ALLOWUNDO.0 | FOF_NOCONFIRMATION.0 | FOF_SILENT.0 | FOF_NOERRORUI.0) as u16,
        ..Default::default()
    };
    let rc = unsafe { SHFileOperationW(&op as *const SHFILEOPSTRUCTW as *mut SHFILEOPSTRUCTW) };
    if rc != 0 || op.fAnyOperationsAborted.as_bool() {
        return Err("Windows couldn't move those files to the Recycle Bin.".into());
    }
    Ok(())
}

#[cfg(not(windows))]
pub fn trash_paths(paths: &[String]) -> Result<(), String> {
    let dir = std::env::temp_dir().join("sivmusic-trash");
    std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    for p in paths {
        let src = Path::new(p);
        let name = src
            .file_name()
            .map(|n| n.to_string_lossy().to_string())
            .unwrap_or_else(|| "file".into());
        let dest = dir.join(format!("{}-{name}", short_digest(p)));
        std::fs::rename(src, &dest).map_err(|e| e.to_string())?;
    }
    Ok(())
}

/// Delete rows for `paths` and report every id the UI might still show.
fn purge_rows(db: &Db, paths: &[String]) -> Vec<String> {
    if paths.is_empty() {
        return Vec::new();
    }
    let before_tracks = db.local_tracks(None);
    let before = card_ids_of(&before_tracks);
    let known: HashSet<&str> = before_tracks.iter().map(|t| t.path.as_str()).collect();
    let gone: Vec<String> = paths.iter().filter(|p| known.contains(p.as_str())).cloned().collect();
    db.delete_local_tracks(&gone);
    let after = card_ids_of(&db.local_tracks(None));
    let mut removed: Vec<String> = gone.iter().map(|p| format!("{SONG_PREFIX}{p}")).collect();
    removed.extend(before.difference(&after).cloned());
    removed
}

/// Move files to the Recycle Bin (or the temp trash on other platforms), then drop their rows.
pub fn trash_files(db: &Db, paths: &[String]) -> Result<Vec<String>, String> {
    let owned = owned_audio_paths(db, paths, true);
    if owned.is_empty() {
        return Err("None of those files are in your watched folders.".into());
    }
    trash_paths(&owned)?;
    Ok(purge_rows(db, &owned))
}

/// Hide files from the library without touching them on disk: remembered as ignored so future
/// scans skip them.
pub fn remove_from_library(db: &Db, paths: &[String]) -> Vec<String> {
    let owned = owned_audio_paths(db, paths, false);
    if owned.is_empty() {
        return Vec::new();
    }
    let mut ignored = ignored_paths(db);
    for p in &owned {
        ignored.insert(norm_path_key(p));
    }
    set_ignored(db, &ignored);
    purge_rows(db, &owned)
}

/// Show a file in the system file manager.
pub fn reveal_path(path: &str) -> Result<(), String> {
    let p = Path::new(path);
    if !p.exists() {
        return Err("That file is no longer on disk.".into());
    }
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        std::process::Command::new("explorer.exe")
            .raw_arg(format!("/select,\"{path}\""))
            .creation_flags(CREATE_NO_WINDOW)
            .spawn()
            .map(|_| ())
            .map_err(|e| format!("Couldn't open Explorer: {e}"))
    }
    #[cfg(target_os = "macos")]
    {
        std::process::Command::new("open")
            .arg("-R")
            .arg(path)
            .spawn()
            .map(|_| ())
            .map_err(|e| format!("Couldn't open Finder: {e}"))
    }
    #[cfg(all(unix, not(target_os = "macos")))]
    {
        let dir = p.parent().unwrap_or(p);
        std::process::Command::new("xdg-open")
            .arg(dir)
            .spawn()
            .map(|_| ())
            .map_err(|e| format!("Couldn't open the folder: {e}"))
    }
}

// --- M3U import / export ------------------------------------------------------------------------

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct M3uImportResult {
    pub playlist_id: String,
    pub name: String,
    pub matched: usize,
    pub total: usize,
    pub unmatched: usize,
}

/// Import an M3U/M3U8 file as a local playlist. Entries are matched against the local library by
/// normalized absolute path; entries that aren't in the library are counted and skipped.
pub fn import_m3u(db: &Db, list_path: &str) -> Result<M3uImportResult, String> {
    let path = Path::new(list_path);
    let bytes = std::fs::read(path).map_err(|e| format!("Couldn't read the playlist file: {e}"))?;
    let text = String::from_utf8_lossy(&bytes);
    let base_dir = path.parent().unwrap_or_else(|| Path::new("."));
    let parsed = crate::m3u::parse(&text, base_dir);
    if parsed.entries.is_empty() {
        return Err("That playlist file has no tracks in it.".into());
    }
    let tracks = db.local_tracks(None);
    let by_key: HashMap<String, &LocalTrack> =
        tracks.iter().map(|t| (norm_path_key(&t.path), t)).collect();
    let mut seen: HashSet<String> = HashSet::new();
    let mut matched: Vec<&LocalTrack> = Vec::new();
    for e in &parsed.entries {
        let key = norm_path_key(&e.path);
        if let Some(t) = by_key.get(&key) {
            if seen.insert(key) {
                matched.push(t);
            }
        }
    }
    let total = parsed.entries.len();
    if matched.is_empty() {
        return Err("None of the tracks in that playlist are in your local library.".into());
    }
    let name = parsed.name.clone().unwrap_or_else(|| {
        path.file_stem()
            .map(|s| s.to_string_lossy().to_string())
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| "Imported playlist".into())
    });
    let now = crate::db::now_secs();
    let pid = db.create_local_playlist(&name, now).map_err(|e| e.to_string())?;
    let rows: Vec<(String, String)> = matched
        .iter()
        .filter_map(|t| {
            let song = crate::commands::playlist_row(to_song(t));
            Some((song.video_id.clone(), serde_json::to_string(&song).ok()?))
        })
        .collect();
    db.add_local_playlist_tracks(pid, &rows, now).map_err(|e| e.to_string())?;
    let unmatched = total - matched.len();
    Ok(M3uImportResult {
        playlist_id: format!("{LOCAL_PLAYLIST_PREFIX}{pid}"),
        name,
        matched: matched.len(),
        total,
        unmatched,
    })
}

fn parse_duration_text(text: &str) -> i64 {
    let mut total: i64 = 0;
    for part in text.split(':') {
        let Ok(n) = part.trim().parse::<i64>() else { return 0 };
        total = total * 60 + n.max(0);
    }
    total
}

/// Write the local songs in `songs` to an M3U file at `out_path`. Non-local songs are skipped,
/// duplicates by normalized path are collapsed, and metadata prefers the freshest DB row.
pub fn export_m3u(
    db: &Db,
    songs: &[SongItem],
    name: &str,
    out_path: &str,
    bom: bool,
) -> Result<usize, String> {
    let fresh = db.local_tracks(None);
    let by_path: HashMap<&str, &LocalTrack> = fresh.iter().map(|t| (t.path.as_str(), t)).collect();
    let mut seen: HashSet<String> = HashSet::new();
    let mut out: Vec<crate::m3u::M3uSong> = Vec::new();
    for s in songs {
        let Some(path) = song_path(&s.video_id) else { continue };
        let key = norm_path_key(path);
        if !seen.insert(key) {
            continue;
        }
        match by_path.get(path) {
            Some(t) => out.push(crate::m3u::M3uSong {
                path: t.path.clone(),
                duration_secs: t.duration_secs,
                artist: t.artist.clone(),
                title: t.title.clone(),
            }),
            None => out.push(crate::m3u::M3uSong {
                path: path.to_owned(),
                duration_secs: s.duration.as_deref().map(parse_duration_text).unwrap_or(0),
                artist: s.artists.clone(),
                title: s.title.clone(),
            }),
        }
    }
    if out.is_empty() {
        return Err("There are no local tracks to export.".into());
    }
    let text = crate::m3u::serialize(Some(name), &out, bom);
    std::fs::write(out_path, text.as_bytes())
        .map_err(|e| format!("Couldn't write the playlist file: {e}"))?;
    Ok(out.len())
}

// --- folder tree & folder-as-playlist -----------------------------------------------------------

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct FolderNode {
    pub path: String,
    pub name: String,
    /// Tracks anywhere in this folder or below it.
    pub count: usize,
    /// Tracks sitting directly in this folder.
    pub direct_count: usize,
    pub children: Vec<FolderNode>,
}

fn insert_folder_count(node: &mut FolderNode, dirs: &[String], base: &Path) {
    node.count += 1;
    let Some((first, rest)) = dirs.split_first() else {
        node.direct_count += 1;
        return;
    };
    let child_path = base.join(first);
    let key = first.to_lowercase();
    let idx = match node.children.iter().position(|c| c.name.to_lowercase() == key) {
        Some(i) => i,
        None => {
            node.children.push(FolderNode {
                path: child_path.to_string_lossy().to_string(),
                name: first.clone(),
                count: 0,
                direct_count: 0,
                children: Vec::new(),
            });
            node.children.len() - 1
        }
    };
    insert_folder_count(&mut node.children[idx], rest, &child_path);
}

fn sort_folder_tree(nodes: &mut [FolderNode]) {
    nodes.sort_by_key(|a| a.name.to_lowercase());
    for n in nodes.iter_mut() {
        sort_folder_tree(&mut n.children);
    }
}

/// One tree per watched root: every directory holding tracks, with counts per folder.
pub fn folder_tree(db: &Db) -> Vec<FolderNode> {
    let roots = folder_paths(db);
    let mut out: Vec<FolderNode> = roots
        .iter()
        .map(|r| FolderNode {
            path: r.clone(),
            name: Path::new(r)
                .file_name()
                .map(|n| n.to_string_lossy().to_string())
                .unwrap_or_else(|| r.clone()),
            count: 0,
            direct_count: 0,
            children: Vec::new(),
        })
        .collect();
    let root_keys: Vec<String> = roots.iter().map(|r| norm_path_key(r)).collect();
    for t in db.local_tracks(None) {
        let tkey = norm_path_key(&t.path);
        let Some(idx) = root_keys.iter().position(|rk| path_under_key(&tkey, rk)) else {
            continue;
        };
        let root = Path::new(&roots[idx]);
        let parent = Path::new(&t.path).parent().unwrap_or(root);
        let dirs: Vec<String> = parent
            .strip_prefix(root)
            .ok()
            .map(|rel| {
                rel.components()
                    .filter(|c| matches!(c, std::path::Component::Normal(_)))
                    .map(|c| c.as_os_str().to_string_lossy().to_string())
                    .collect()
            })
            .unwrap_or_default();
        insert_folder_count(&mut out[idx], &dirs, root);
    }
    sort_folder_tree(&mut out);
    out
}

fn folder_name(path: &str) -> String {
    Path::new(path)
        .file_name()
        .map(|n| n.to_string_lossy().to_string())
        .filter(|n| !n.is_empty())
        .unwrap_or_else(|| path.to_string())
}

/// A directory inside a watched root, presented as a playlist page: every track under it in disc /
/// track / filename order. `encoded` is the percent-encoded path after `LOCALFOLDER:`.
pub fn folder_page(db: &Db, encoded: &str) -> Result<PlaylistPage, String> {
    let raw =
        urlencoding::decode(encoded).map_err(|_| "That folder link is malformed.".to_string())?;
    let folder = raw.into_owned();
    let roots = folder_paths(db);
    if !roots.iter().any(|r| path_under(&folder, r)) {
        return Err("That folder is not inside your watched folders.".into());
    }
    let key = norm_path_key(&folder);
    let mut tracks: Vec<LocalTrack> = db
        .local_tracks(None)
        .into_iter()
        .filter(|t| path_under_key(&norm_path_key(&t.path), &key))
        .collect();
    tracks.sort_by_cached_key(|t| (t.disc_no, t.track_no, t.path.to_lowercase()));
    let items = songs_of(&tracks);
    let thumbnail = items.first().and_then(|s| s.thumbnail.clone());
    Ok(PlaylistPage {
        title: Some(folder_name(&folder)),
        subtitle: Some(format!("{} songs", items.len())),
        thumbnail,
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

#[cfg(test)]
mod tests {
    use super::*;

    /// Test helper: the fields a grouping test cares about, the rest defaulted.
    fn track(path: &str, artist: &str, album: &str, key: &str) -> LocalTrack {
        LocalTrack {
            path: path.into(),
            title: path.into(),
            artist: artist.into(),
            album: album.into(),
            album_key: key.into(),
            album_artist: None,
            track_no: 1,
            disc_no: 0,
            duration_secs: 10,
            cover: None,
            mtime: 1,
            year: 0,
            genre: String::new(),
            bitrate: 0,
            size_bytes: 0,
        }
    }

    #[test]
    fn album_key_is_stable_and_filename_safe() {
        let k = album_key("Daft Punk", "Discovery / Deluxe");
        assert_eq!(k, "daft-punk--discovery---deluxe");
        assert_eq!(album_key("Daft Punk", "Discovery / Deluxe"), k, "same album, same key");
        assert!(!k.contains('/'), "the key doubles as the cover's filename");

        // Non-Latin titles have to stay distinct: mapping them all to `-` merged every Japanese
        // album into one, and truncating mid-codepoint used to be a panic waiting to happen.
        let a = album_key("米津玄師", "アルバムA");
        let b = album_key("米津玄師", "アルバムB");
        assert_ne!(a, b, "two Japanese albums are two albums");
        let long = album_key("x", &"あ".repeat(200));
        assert!(long.chars().count() <= KEY_CHARS + 16, "keys stay filename-sized");
        // Two albums that only differ past the cut are still two albums.
        assert_ne!(
            album_key("x", &format!("{} one", "long ".repeat(30))),
            album_key("x", &format!("{} two", "long ".repeat(30)))
        );

        // Two folders called "Downloads" are two different albums.
        assert_ne!(
            folder_key(Some(Path::new("/a/Downloads")), "Downloads"),
            folder_key(Some(Path::new("/b/Downloads")), "Downloads")
        );
    }

    #[test]
    fn a_local_song_offers_no_album_to_go_to() {
        let s = to_song(&track("/m/x/a.mp3", "Drake", "Views", "drake--views"));
        assert_eq!(s.album.as_deref(), Some("Views"), "the name still travels (scrobbles, lyrics)");
        assert_eq!(s.album_id, None, "but nothing for the ⋯ menu to navigate to");
    }

    #[test]
    fn a_folder_of_loose_files_is_one_album_by_various_artists() {
        // No album tag → the folder groups them, whoever the per-file artist is. Splitting on
        // artist made "My music" show up once per singer, each with one track.
        let (_, key_a) = (0, folder_key(Some(Path::new("/m/My music")), "My music"));
        let tracks = vec![
            track("/m/My music/a.mp3", "Drake", "My music", &key_a),
            track("/m/My music/b.mp3", "PARTYNEXTDOOR", "My music", &key_a),
        ];
        let albums = albums_of(&tracks);
        assert_eq!(albums.len(), 1, "one folder, one album");
        assert_eq!(albums[0].subtitle.as_deref(), Some("Various artists • 2 songs"));

        let same = vec![track("/m/x/a.mp3", "Drake", "Views", "drake--views")];
        assert_eq!(albums_of(&same)[0].subtitle.as_deref(), Some("Drake • 1 song"));
    }

    #[test]
    fn one_folder_of_one_album_is_one_album_whoever_performs_it() {
        let dir = Path::new("/m/Guardians Vol. 2");
        // No AlbumArtist tag: the folder groups them, so a compilation stays one album (#268).
        assert_eq!(
            tagged_album_key("Awesome Mix", None, Some(dir)),
            tagged_album_key("Awesome Mix", None, Some(dir))
        );
        // Two different albums that share a title are still two albums.
        assert_ne!(
            tagged_album_key("Greatest Hits", None, Some(Path::new("/m/Queen"))),
            tagged_album_key("Greatest Hits", None, Some(Path::new("/m/Abba")))
        );
        // A tagged AlbumArtist keeps the old id: it is persisted in Shortcuts.
        assert_eq!(
            tagged_album_key("Discovery", Some("Daft Punk"), Some(dir)),
            "daft-punk--discovery"
        );
    }

    #[test]
    fn a_tagged_album_artist_beats_the_per_track_artists() {
        // Issue #96: features made every real album read as a compilation.
        let mut tracks = vec![
            track("/m/Views/a.mp3", "Drake", "Views", "drake--views"),
            track("/m/Views/b.mp3", "Drake, Future", "Views", "drake--views"),
        ];
        for t in &mut tracks {
            t.album_artist = Some("Drake".into());
        }
        assert_eq!(albums_of(&tracks)[0].subtitle.as_deref(), Some("Drake • 2 songs"));
    }

    #[test]
    fn a_collaboration_counts_under_the_first_artist() {
        // A guest list is not an artist: all four of these are Drake's, and the featured names get
        // no circle of their own. Commas stay put, so "Tyler, The Creator" survives whole.
        let tracks = vec![
            track("/m/a.mp3", "Drake", "Views", "drake--views"),
            track("/m/b.mp3", "Drake", "Views", "drake--views"),
            track("/m/c.mp3", "Drake; 21 Savage", "Views", "drake--views"),
            track("/m/d.mp3", "Drake Feat. Future", "Views", "drake--views"),
            track("/m/e.mp3", "Tyler, The Creator", "Igor", "tyler--igor"),
        ];
        let artists = artists_of(&tracks);
        assert_eq!(artists.len(), 2, "Drake and Tyler — no 21 Savage, no Future");
        assert_eq!(artists[0].kind, "artist", "which is what draws it as a circle");
        assert_eq!(artists[0].title, "Drake");
        assert_eq!(artists[0].subtitle.as_deref(), Some("4 songs"));
        assert_eq!(artists[1].title, "Tyler, The Creator");

        // The id is the name, and it has to find its way back to exactly those files.
        let db = Db::open(Path::new(":memory:")).unwrap();
        db.put_local_tracks(&tracks);
        let page = artist_page(&db, artists[0].id.strip_prefix(ARTIST_PREFIX).unwrap());
        assert_eq!(page.title.as_deref(), Some("Drake"));
        assert_eq!(page.items.len(), 4, "the page picks up the collaborations too");
        assert_eq!(page.playlist_id, None, "nothing YouTube-shaped on a page built from disk");
    }

    #[test]
    fn untagged_filenames_give_up_an_artist_and_title() {
        assert_eq!(
            split_filename("PARTYNEXTDOOR, Drake - CN TOWER"),
            (Some("PARTYNEXTDOOR, Drake".into()), "CN TOWER".into())
        );
        // Only the first separator splits — the rest belongs to the title.
        assert_eq!(
            split_filename("Artist - Song - Live"),
            (Some("Artist".into()), "Song - Live".into())
        );
        // Nothing claimed when there's no separator, or when either side would be empty.
        assert_eq!(split_filename("CN TOWER"), (None, "CN TOWER".into()));
        assert_eq!(split_filename(" - CN TOWER"), (None, " - CN TOWER".into()));
        // A hyphen that isn't a separator stays put.
        assert_eq!(split_filename("Jay-Z"), (None, "Jay-Z".into()));
    }

    #[test]
    fn a_file_with_no_album_never_borrows_artwork() {
        let dir = std::env::temp_dir().join("sivmusic-cover-test");
        std::fs::create_dir_all(&dir).unwrap();
        std::fs::write(dir.join("cover.jpg"), b"not really a jpeg").unwrap();
        let covers = dir.join("covers");

        // A real album takes the picture sitting next to its tracks.
        assert!(cover_for("band--album", None, Some(dir.as_path()), &covers).is_some());
        // A file with no album tag and no picture of its own gets nothing — not the folder's
        // cover.jpg, and not whatever a neighbouring download extracted earlier.
        assert_eq!(embedded_cover("file-deadbeef", None, &covers), None);
        std::fs::remove_dir_all(&dir).ok();
    }

    #[test]
    fn durations_format_like_the_rest_of_the_app() {
        assert_eq!(fmt_duration(227), "3:47");
        assert_eq!(fmt_duration(4100), "1:08:20");
        assert_eq!(fmt_duration(5), "0:05");
    }

    #[test]
    fn folders_ignore_nesting_in_both_directions() {
        let db = Db::open(std::path::Path::new(":memory:")).unwrap();
        let paths = |db: &Db| folders(db).into_iter().map(|f| f.path).collect::<Vec<_>>();
        add_folder(&db, "/music".into());
        add_folder(&db, "/music/rock".into()); // already covered by the parent
        assert_eq!(paths(&db), vec!["/music".to_string()]);
        add_folder(&db, "/other/jazz".into());
        add_folder(&db, "/other".into()); // supersedes the child
        assert_eq!(paths(&db), vec!["/music".to_string(), "/other".to_string()]);
        remove_folder(&db, "/music");
        assert_eq!(paths(&db), vec!["/other".to_string()]);
    }

    #[test]
    fn a_scan_reports_what_left_the_disk() {
        let db = Db::open(std::path::Path::new(":memory:")).unwrap();
        let dir = std::env::temp_dir().join("sivmusic-local-scan-test");
        std::fs::create_dir_all(&dir).unwrap();
        add_folder(&db, dir.to_string_lossy().to_string());
        // Two tracks the library "knows" about; neither file exists any more.
        for (n, key) in [("a", "band--one"), ("b", "band--two")] {
            let path = dir.join(format!("{n}.mp3")).to_string_lossy().to_string();
            db.put_local_tracks(&[track(&path, "Band", n, key)]);
        }

        let lib = scan(&db, &dir.join("covers"));
        assert!(
            lib.songs.is_empty() && lib.albums.is_empty(),
            "the rows are gone from the library"
        );
        assert_eq!(lib.removed.len(), 5, "two songs, two albums and the one artist are removed");
        assert!(lib.removed.contains(&format!("{ARTIST_PREFIX}Band")), "the artist's circle too");
        assert!(lib.removed.iter().any(|id| id.ends_with("a.mp3")), "the song id the UI knows");
        assert!(
            lib.removed.contains(&format!("{ALBUM_PREFIX}band--one")),
            "and the album id, so its Shortcuts tile can go too"
        );
        assert!(scan(&db, &dir.join("covers")).removed.is_empty(), "a second scan reports nothing");
        std::fs::remove_dir_all(&dir).ok();
    }

    #[test]
    fn forgetting_one_file_only_reports_the_album_when_it_empties() {
        let db = Db::open(std::path::Path::new(":memory:")).unwrap();
        db.put_local_tracks(&[
            track("/m/a.mp3", "Band", "Album", "band--album"),
            track("/m/b.mp3", "Band", "Album", "band--album"),
        ]);

        assert_eq!(
            forget_missing(&db, "/m/a.mp3"),
            vec!["LOCAL:/m/a.mp3".to_string()],
            "the album still has a track, so only the song id is reported"
        );
        assert_eq!(
            forget_missing(&db, "/m/b.mp3"),
            vec![
                "LOCAL:/m/b.mp3".to_string(),
                "LOCALALBUM:band--album".to_string(),
                "LOCALARTIST:Band".to_string()
            ],
            "the last track takes the album and the artist with it"
        );
        assert!(db.local_tracks(None).is_empty(), "and both rows are gone");
        assert!(forget_missing(&db, "/m/a.mp3").len() == 1, "forgetting twice is harmless");
    }

    #[test]
    fn a_two_disc_album_plays_disc_by_disc() {
        // Issue #315: both discs number from 1, so sorting on the track alone interleaved them.
        let t = |path: &str, title: &str, disc: i64, n: i64| LocalTrack {
            title: title.into(),
            disc_no: disc,
            track_no: n,
            ..track(path, "Various", "Expeditions", "sasha--expeditions")
        };
        let titles = |tracks: &[LocalTrack]| {
            let db = Db::open(Path::new(":memory:")).unwrap();
            db.put_local_tracks(tracks);
            let page = album_page(&db, "sasha--expeditions");
            page.items.into_iter().map(|s| s.title).collect::<Vec<_>>()
        };

        // Tagged discs, all in one folder.
        assert_eq!(
            titles(&[
                t("/m/2-01.flac", "Waters of Jericho", 2, 1),
                t("/m/1-02.flac", "Stage One", 1, 2),
                t("/m/1-01.flac", "Tyrantanic", 1, 1),
                t("/m/2-02.flac", "Sexual Movement", 2, 2),
            ]),
            ["Tyrantanic", "Stage One", "Waters of Jericho", "Sexual Movement"]
        );
        // No disc tag, but a folder per disc.
        assert_eq!(
            titles(&[
                t("/m/CD2/01.flac", "Waters of Jericho", 0, 1),
                t("/m/CD1/02.flac", "Stage One", 0, 2),
                t("/m/CD1/01.flac", "Tyrantanic", 0, 1),
                t("/m/CD2/02.flac", "Sexual Movement", 0, 2),
            ]),
            ["Tyrantanic", "Stage One", "Waters of Jericho", "Sexual Movement"]
        );
    }

    #[test]
    fn two_albums_sharing_a_title_stay_apart() {
        // Title then disc used to deal two two-disc "Greatest Hits" out a disc at a time.
        let t = |path: &str, aa: Option<&str>, key: &str, disc: i64| LocalTrack {
            album_artist: aa.map(Into::into),
            disc_no: disc,
            ..track(path, "x", "Greatest Hits", key)
        };
        let paths = |tracks: &[LocalTrack]| {
            let db = Db::open(Path::new(":memory:")).unwrap();
            db.put_local_tracks(tracks);
            db.local_tracks(None).into_iter().map(|t| t.path).collect::<Vec<_>>()
        };
        let want = ["/a/1.flac", "/a/2.flac", "/q/1.flac", "/q/2.flac"];

        let (abba, queen) = (Some("ABBA"), Some("Queen"));
        assert_eq!(
            paths(&[
                t("/q/2.flac", queen, "queen--greatest-hits", 2),
                t("/a/1.flac", abba, "abba--greatest-hits", 1),
                t("/q/1.flac", queen, "queen--greatest-hits", 1),
                t("/a/2.flac", abba, "abba--greatest-hits", 2),
            ]),
            want
        );
        // No album artist: the key is a folder digest, whose order means nothing, so the folder
        // decides. These digests sort the other way round on purpose.
        assert_eq!(
            paths(&[
                t("/q/2.flac", None, "dir-00-greatest-hits", 2),
                t("/a/1.flac", None, "dir-ff-greatest-hits", 1),
                t("/q/1.flac", None, "dir-00-greatest-hits", 1),
                t("/a/2.flac", None, "dir-ff-greatest-hits", 2),
            ]),
            want
        );
    }

    #[test]
    fn numbers_read_through_a_total() {
        let mut tag = lofty::tag::Tag::new(lofty::tag::TagType::VorbisComments);
        tag.insert_text(ItemKey::DiscNumber, "2/2".into());
        tag.insert_text(ItemKey::TrackNumber, " 07 ".into());
        assert_eq!(number(Some(&tag), &ItemKey::DiscNumber), 2);
        assert_eq!(number(Some(&tag), &ItemKey::TrackNumber), 7);
        tag.insert_text(ItemKey::DiscNumber, "A".into());
        assert_eq!(number(Some(&tag), &ItemKey::DiscNumber), 0, "junk reads as no disc");
        assert_eq!(number(None, &ItemKey::DiscNumber), 0);
    }

    #[test]
    fn a_missing_file_is_not_playable() {
        assert!(playback_data("LOCAL:/nope/gone.mp3", "/nope/gone.mp3").is_err());
    }

    #[test]
    fn path_keys_compare_by_component() {
        #[cfg(any(target_os = "windows", target_os = "macos"))]
        {
            assert_eq!(norm_path_key("C:\\Music\\Rock\\"), "c:/music/rock");
            assert_eq!(norm_path_key("\\\\?\\C:\\Music\\.\\Rock\\..\\Jazz"), "c:/music/jazz");
            assert_eq!(norm_path_key("//?/UNC/Server/Share/A"), "//server/share/a");
            assert_eq!(norm_path_key("\\\\server\\share\\A"), "//server/share/a");
            assert!(path_under("C:\\Music\\Rock\\a.mp3", "c:\\music"));
            assert!(!path_under("C:\\Music2\\a.mp3", "C:\\Music"));
            assert!(!path_under("C:\\Music\\a.mp3", "D:\\Music"));
        }
        #[cfg(not(any(target_os = "windows", target_os = "macos")))]
        {
            assert_eq!(norm_path_key("/Music/Rock/"), "/Music/Rock");
            assert_eq!(norm_path_key("/Music/./Rock/../Jazz"), "/Music/Jazz");
            assert_ne!(norm_path_key("/Music/Rock"), norm_path_key("/music/rock"));
            assert!(path_under("/Music/Rock/a.mp3", "/Music/Rock"));
            assert!(!path_under("/Music/Rock/a.mp3", "/music/rock"));
        }
        assert!(path_under_key("music/rock", "music"));
        assert!(path_under_key("music", "music"));
        assert!(!path_under_key("music2", "music"));
        assert!(!path_under_key("music", ""));
    }

    #[test]
    fn folder_meta_survives_edits_and_cleans_up() {
        let db = Db::open(std::path::Path::new(":memory:")).unwrap();
        assert!(set_auto_watch(&db, "/music", false).is_err(), "unknown folder rejected");
        add_folder(&db, "/music".into());
        add_folder(&db, "/other".into());
        set_auto_watch(&db, "/music", false).unwrap();
        let lib = library_from(&db);
        assert!(!lib.folders[0].auto_watch);
        assert!(lib.folders[1].auto_watch, "other folder keeps its default");
        add_folder(&db, "/music/rock".into()); // no-op, already covered
        assert!(folder_meta(&db).contains_key(&norm_path_key("/music")));
        let mut ignored = ignored_paths(&db);
        ignored.insert(norm_path_key("/music/rock/a.mp3"));
        ignored.insert(norm_path_key("/other/b.mp3"));
        set_ignored(&db, &ignored);
        remove_folder(&db, "/music");
        let meta = folder_meta(&db);
        assert!(!meta.contains_key(&norm_path_key("/music")));
        assert!(meta.contains_key(&norm_path_key("/other")));
        let ignored = ignored_paths(&db);
        assert!(!ignored.contains(&norm_path_key("/music/rock/a.mp3")));
        assert!(ignored.contains(&norm_path_key("/other/b.mp3")));
    }

    #[test]
    fn an_unreachable_root_keeps_its_rows_and_reports_the_state() {
        let db = Db::open(std::path::Path::new(":memory:")).unwrap();
        let base = std::env::temp_dir().join("sivmusic-local-unreachable-test");
        let root = base.join("root");
        std::fs::create_dir_all(&root).unwrap();
        add_folder(&db, root.to_string_lossy().to_string());
        let existing = root.join("kept.mp3").to_string_lossy().to_string();
        db.put_local_tracks(&[track(&existing, "Band", "Album", "band--album")]);
        // Folder exists and is readable: a file that vanished is purged as before.
        let lib = scan(&db, &base.join("covers"));
        assert!(lib.songs.is_empty(), "reachable folder still purges missing files");
        assert!(lib.folders[0].reachable);
        assert!(lib.folders[0].last_scanned_at.is_some());

        // Now the root disappears (unplugged drive): rows survive and the folder reads unreachable.
        db.put_local_tracks(&[track(&existing, "Band", "Album", "band--album")]);
        std::fs::remove_dir_all(&root).unwrap();
        let lib = scan(&db, &base.join("covers"));
        assert_eq!(lib.songs.len(), 1, "transient error does not purge rows");
        assert!(!lib.folders[0].reachable);
        assert_eq!(lib.folders[0].track_count, 1);
        assert!(lib.removed.is_empty());
        std::fs::remove_dir_all(&base).ok();
    }

    #[test]
    fn debounce_waits_for_quiet_then_caps_at_max() {
        let t0 = Instant::now();
        let mut w = DebounceWindow::default();
        assert!(!w.pending());
        assert_eq!(w.wait_time(t0), None);
        w.note(t0);
        w.note(t0 + Duration::from_secs(2));
        assert_eq!(w.wait_time(t0 + Duration::from_secs(3)), Some(Duration::from_millis(1500)));
        assert!(!w.due(t0 + Duration::from_secs(3)));
        assert!(w.due(t0 + Duration::from_millis(4500)));
        // A steady stream can't push the rescan past WATCH_MAX from the first event.
        w.note(t0 + Duration::from_secs(6));
        w.note(t0 + Duration::from_secs(7));
        assert_eq!(w.wait_time(t0 + Duration::from_secs(7)), Some(Duration::from_secs(1)));
        w.clear();
        assert!(!w.pending());
    }

    #[test]
    fn duplicate_prefilter_pairs_by_tag_or_shape() {
        let mk = |path: &str, artist: &str, title: &str, dur: i64, size: i64| LocalTrack {
            artist: artist.into(),
            title: title.into(),
            duration_secs: dur,
            size_bytes: size,
            ..track(path, artist, "Album", "a--b")
        };
        let tracks = vec![
            mk("/m/a.mp3", "Drake", "One Dance", 200, 1000),
            mk("/m/a copy.mp3", "DRAKE!", "one dance", 201, 1200),
            mk("/m/b.flac", "Drake", "Other", 200, 1010),
            mk("/m/c.mp3", "Drake", "Unrelated", 300, 9999),
        ];
        let cands = duplicate_candidates(&tracks);
        assert_eq!(cands, vec![vec![0, 1, 2]], "tag twins and shape twins join; 3 is unrelated");

        let mut hashes = HashMap::new();
        hashes.insert("/m/a.mp3".into(), "f".repeat(64));
        hashes.insert("/m/a copy.mp3".into(), "f".repeat(64));
        hashes.insert("/m/b.flac".into(), "f".repeat(64));
        let groups = build_duplicate_groups(&tracks, &cands, &hashes);
        assert_eq!(groups.len(), 1);
        assert_eq!(groups[0].reason, "content", "b.flac has different tags");
        assert_eq!(groups[0].keep_path, "/m/a copy.mp3", "larger file wins");
        assert_eq!(groups[0].reclaimable_bytes, 2010);
        assert_eq!(groups[0].id.len(), 16);
        assert_eq!(groups[0].files[0].path, "/m/a copy.mp3");

        let mut same_tags = HashMap::new();
        same_tags.insert("/m/a.mp3".into(), "d".repeat(64));
        same_tags.insert("/m/a copy.mp3".into(), "d".repeat(64));
        let groups = build_duplicate_groups(&tracks, &cands[..1], &same_tags);
        assert_eq!(groups[0].reason, "tags");
        assert_eq!(groups[0].files.len(), 2);
    }

    #[test]
    fn tag_edit_rejects_outside_scope_and_writes_nothing() {
        let db = Db::open(std::path::Path::new(":memory:")).unwrap();
        let base = std::env::temp_dir().join("sivmusic-local-tag-test");
        let root = base.join("root");
        std::fs::create_dir_all(&root).unwrap();
        add_folder(&db, root.to_string_lossy().to_string());
        let txt = root.join("notes.txt");
        std::fs::write(&txt, "x").unwrap();
        let outside = base.join("outside.mp3");
        std::fs::write(&outside, "x").unwrap();
        let edit = TagEdit { title: "T".into(), ..Default::default() };
        assert!(apply_tag_edit(&db, &base, &outside.to_string_lossy(), &edit).is_err());
        assert!(apply_tag_edit(&db, &base, &txt.to_string_lossy(), &edit).is_err());
        std::fs::remove_dir_all(&base).ok();
    }

    #[test]
    fn m3u_round_trips_through_a_local_playlist() {
        let db = Db::open(std::path::Path::new(":memory:")).unwrap();
        let base = std::env::temp_dir().join("sivmusic-local-m3u-test");
        std::fs::create_dir_all(&base).unwrap();
        add_folder(&db, base.to_string_lossy().to_string());
        let a = base.join("a.mp3").to_string_lossy().to_string();
        let b = base.join("b.flac").to_string_lossy().to_string();
        let mut ta = track(&a, "Band", "One", "band--one");
        ta.title = "First".into();
        let mut tb = track(&b, "Band", "One", "band--one");
        tb.title = "Second".into();
        db.put_local_tracks(&[ta.clone(), tb.clone()]);

        let out = base.join("list.m3u8");
        let songs = vec![to_song(&ta), to_song(&ta), SongItem::default(), to_song(&tb)];
        let written = export_m3u(&db, &songs, "Mix", &out.to_string_lossy(), true).unwrap();
        assert_eq!(written, 2, "duplicate collapsed, non-local skipped");

        let res = import_m3u(&db, &out.to_string_lossy()).unwrap();
        assert_eq!((res.matched, res.total, res.unmatched), (2, 2, 0));
        assert_eq!(res.name, "Mix");
        assert!(res.playlist_id.starts_with(LOCAL_PLAYLIST_PREFIX));
        let id: i64 = res.playlist_id.strip_prefix(LOCAL_PLAYLIST_PREFIX).unwrap().parse().unwrap();
        assert_eq!(db.local_playlist_tracks(id).len(), 2);

        // Unmatched entries are counted, and a list with nothing local is refused.
        std::fs::write(&out, "#EXTM3U\r\nC:\\nope\\x.mp3\r\n").unwrap();
        assert!(import_m3u(&db, &out.to_string_lossy()).is_err());
        std::fs::remove_dir_all(&base).ok();
    }

    #[test]
    fn folder_tree_and_folder_page_group_under_the_root() {
        let db = Db::open(std::path::Path::new(":memory:")).unwrap();
        let base = std::env::temp_dir().join("sivmusic-local-tree-test");
        let root = base.join("Music");
        add_folder(&db, root.to_string_lossy().to_string());
        let p1 = root.join("Band").join("Album").join("01.mp3").to_string_lossy().to_string();
        let p2 = root.join("Band").join("Album").join("02.mp3").to_string_lossy().to_string();
        let p3 = root.join("Loose.mp3").to_string_lossy().to_string();
        let mk = |path: &str, title: &str, n: i64| {
            let mut t = track(path, "Band", "Album", "band--album");
            t.title = title.into();
            t.track_no = n;
            t
        };
        db.put_local_tracks(&[mk(&p2, "Two", 2), mk(&p1, "One", 1), mk(&p3, "Loose", 0)]);

        let tree = folder_tree(&db);
        assert_eq!(tree.len(), 1);
        assert_eq!(tree[0].name, "Music");
        assert_eq!((tree[0].count, tree[0].direct_count), (3, 1));
        assert_eq!(tree[0].children.len(), 1);
        let band = &tree[0].children[0];
        assert_eq!((band.name.as_str(), band.count, band.direct_count), ("Band", 2, 0));
        let album = &band.children[0];
        assert_eq!((album.name.as_str(), album.count, album.direct_count), ("Album", 2, 2));

        let encoded = urlencoding::encode(&album.path).into_owned();
        let page = folder_page(&db, &encoded).unwrap();
        let titles: Vec<String> = page.items.iter().map(|s| s.title.clone()).collect();
        assert_eq!(titles, vec!["One".to_string(), "Two".to_string()]);
        assert!(!page.owned);
        assert_eq!(page.title.as_deref(), Some("Album"));
        // A folder outside every watched root is refused.
        let outside = urlencoding::encode("/etc").into_owned();
        assert!(folder_page(&db, &outside).is_err());
        std::fs::remove_dir_all(&base).ok();
    }

    #[test]
    fn watcher_events_ignore_access_and_stray_files() {
        let ev = |kind, path: &str| notify::Event {
            kind,
            paths: vec![PathBuf::from(path)],
            attrs: Default::default(),
        };
        assert!(event_is_relevant(&ev(
            notify::EventKind::Modify(notify::event::ModifyKind::Any),
            "C:\\m\\a.mp3"
        )));
        assert!(event_is_relevant(&ev(
            notify::EventKind::Create(notify::event::CreateKind::Folder),
            "C:\\m\\Sub"
        )));
        assert!(!event_is_relevant(&ev(
            notify::EventKind::Access(notify::event::AccessKind::Any),
            "C:\\m\\a.mp3"
        )));
        assert!(!event_is_relevant(&ev(
            notify::EventKind::Modify(notify::event::ModifyKind::Any),
            "C:\\m\\a.mp3.part"
        )));
    }
}
