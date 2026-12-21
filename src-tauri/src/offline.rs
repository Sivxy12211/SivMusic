//! Offline downloads: a bounded-range, resumable downloader plus the offline playback index.
//!
//! Tracks are pulled in 4 MiB `Range: bytes=X-Y` requests (the same request shape `audioproxy`
//! uses to get full speed out of googlevideo), written straight to `<stem>.part`, and renamed to
//! `<stem>.<ext>` only after the last byte lands. Completed rows in `offline_tracks` let
//! `AppState::resolve` hand mpv a local path with no network at all; queue rows in
//! `offline_queue` survive restarts so an interrupted job resumes from its `.part` file.

use std::collections::{HashMap, HashSet};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex as StdMutex};
use std::time::Duration;

use innertube::{AudioQuality, SongItem};
use rusqlite::OptionalExtension;
use sha2::{Digest, Sha256};
use tauri::Emitter;
use tokio::sync::Notify;

use crate::db::{now_secs, Db};
use crate::orchestrator::PlaybackData;
use crate::state::AppState;

pub const SET_QUALITY: &str = "offline_quality";
pub const SET_BUDGET_GB: &str = "offline_budget_gb";
pub const SET_ONLY: &str = "offline_only";
pub const DEFAULT_BUDGET: &str = "10";
pub const BUDGET_ERROR: &str = "offline storage budget reached";

const CHUNK_SIZE: u64 = 4 * 1024 * 1024;
const MAX_CONCURRENT: usize = 2;
const RESPONSE_TIMEOUT: Duration = Duration::from_secs(30);
const READ_TIMEOUT: Duration = Duration::from_secs(30);
const PROGRESS_INTERVAL: Duration = Duration::from_millis(400);
const GIB: f64 = 1024.0 * 1024.0 * 1024.0;
const MAX_BUDGET_GB: f64 = 10_000.0;

#[derive(Debug, Clone, serde::Serialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct OfflineTrack {
    pub video_id: String,
    pub song: SongItem,
    pub path: String,
    pub itag: i64,
    pub quality: String,
    pub bytes: u64,
    pub duration_secs: i64,
    pub downloaded_at: i64,
    pub verified_at: Option<i64>,
    pub status: String,
    pub error: Option<String>,
}

#[derive(Debug, Clone, serde::Serialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct OfflineJob {
    pub video_id: String,
    pub song: SongItem,
    pub state: String,
    pub progress_bytes: u64,
    pub total_bytes: u64,
    pub attempts: i64,
    pub error: Option<String>,
    pub added_at: i64,
    pub quality: String,
}

#[derive(Debug, Clone, serde::Serialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct OfflineSnapshot {
    pub tracks: Vec<OfflineTrack>,
    pub queue: Vec<OfflineJob>,
    pub quality: String,
    pub budget_gb: Option<f64>,
    pub offline_only: bool,
    pub used_bytes: u64,
    pub budget_bytes: Option<u64>,
}

#[derive(Debug, Clone, serde::Serialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct OfflineEnqueueResult {
    pub added: usize,
    pub skipped: usize,
}

// --- pure helpers ------------------------------------------------------------------------------

/// Normalized quality key: `"high"` or `"data_saver"`.
pub fn normalize_quality(raw: Option<&str>) -> &'static str {
    match raw.map(str::trim) {
        Some("data_saver") | Some("data-saver") | Some("low") | Some("LOW") => "data_saver",
        _ => "high",
    }
}

pub fn quality_enum(quality: &str) -> AudioQuality {
    if normalize_quality(Some(quality)) == "data_saver" {
        AudioQuality::Low
    } else {
        AudioQuality::High
    }
}

/// Normalized budget setting string: `"off"` or a GB number. Invalid/missing falls back to 10.
pub fn normalize_budget(raw: Option<&str>) -> String {
    let Some(raw) = raw.map(str::trim).filter(|s| !s.is_empty()) else {
        return DEFAULT_BUDGET.to_owned();
    };
    if raw.eq_ignore_ascii_case("off") {
        return "off".to_owned();
    }
    match raw.parse::<f64>() {
        Ok(v) if v.is_finite() && v > 0.0 && v <= MAX_BUDGET_GB => {
            if (v - v.round()).abs() < 1e-9 {
                format!("{}", v.round() as i64)
            } else {
                format!("{v}")
            }
        }
        _ => DEFAULT_BUDGET.to_owned(),
    }
}

/// Validate a user-supplied budget value for the setter command.
pub fn validate_budget(raw: &str) -> Result<String, String> {
    let trimmed = raw.trim();
    if trimmed.eq_ignore_ascii_case("off") {
        return Ok("off".to_owned());
    }
    match trimmed.parse::<f64>() {
        Ok(v) if v.is_finite() && v > 0.0 && v <= MAX_BUDGET_GB => {
            Ok(normalize_budget(Some(trimmed)))
        }
        _ => Err("budget must be off or a positive number of GB".into()),
    }
}

/// Byte ceiling for a stored budget setting; `None` means unlimited.
pub fn budget_limit_bytes(raw: Option<&str>) -> Option<u64> {
    let norm = normalize_budget(raw);
    if norm == "off" {
        return None;
    }
    norm.parse::<f64>()
        .ok()
        .filter(|v| v.is_finite() && *v > 0.0)
        .map(|gb| (gb * GIB).round() as u64)
}

pub fn budget_allows(used_other: u64, total: u64, limit: Option<u64>) -> bool {
    limit.map_or(true, |b| used_other.saturating_add(total) <= b)
}

/// A safe file stem for `video_id`: plain YouTube ids stay readable, anything else gets a digest
/// prefix so paths never carry separators or overlong names.
pub fn file_stem(video_id: &str) -> String {
    let plain = !video_id.is_empty()
        && video_id.len() <= 64
        && video_id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-');
    if plain {
        return video_id.to_owned();
    }
    let digest = Sha256::digest(video_id.as_bytes());
    let mut hex = String::with_capacity(24);
    for b in &digest[..12] {
        use std::fmt::Write;
        let _ = write!(hex, "{b:02x}");
    }
    format!("id-{hex}")
}

fn stream_part_path(dir: &Path, video_id: &str, quality: &str, itag: i64) -> PathBuf {
    dir.join(format!("{}-{}-{}.part", file_stem(video_id), normalize_quality(Some(quality)), itag))
}

fn is_current_part_for_stem(name: &str, video_id: &str) -> bool {
    let prefix = format!("{}-", file_stem(video_id));
    name.starts_with(&prefix) && name.ends_with(".part")
}

fn is_any_part_for_stem(name: &str, video_id: &str) -> bool {
    let stem = file_stem(video_id);
    name == format!("{stem}.part") || is_current_part_for_stem(name, video_id)
}

fn remove_parts_for_stem(dir: &Path, video_id: &str) {
    let Ok(entries) = std::fs::read_dir(dir) else { return };
    for entry in entries.flatten() {
        let name = entry.file_name().to_string_lossy().into_owned();
        if is_any_part_for_stem(&name, video_id) {
            let _ = std::fs::remove_file(entry.path());
        }
    }
}

async fn remove_parts_for_stem_async(dir: &Path, video_id: &str) {
    let Ok(mut entries) = tokio::fs::read_dir(dir).await else { return };
    while let Ok(Some(entry)) = entries.next_entry().await {
        let name = entry.file_name().to_string_lossy().into_owned();
        if is_any_part_for_stem(&name, video_id) {
            let _ = tokio::fs::remove_file(entry.path()).await;
        }
    }
}

async fn clean_orphan_parts(dir: &Path, queued_video_ids: &[String]) {
    let Ok(mut entries) = tokio::fs::read_dir(dir).await else { return };
    while let Ok(Some(entry)) = entries.next_entry().await {
        let name = entry.file_name().to_string_lossy().into_owned();
        if !name.ends_with(".part") {
            continue;
        }
        if queued_video_ids.iter().any(|id| is_current_part_for_stem(&name, id)) {
            continue;
        }
        let _ = tokio::fs::remove_file(entry.path()).await;
    }
}

fn queued_video_ids(db: &Db) -> Vec<String> {
    db.with_conn(|c| {
        let mut stmt = c.prepare("SELECT video_id FROM offline_queue WHERE state='queued'")?;
        let rows = stmt.query_map([], |r| r.get::<_, String>(0))?;
        Ok(rows.flatten().collect())
    })
    .unwrap_or_default()
}

/// Container extension from the URL, response content type, then the itag's family.
pub fn choose_ext(url: &str, content_type: Option<&str>, itag: i64) -> &'static str {
    let decoded = urlencoding::decode(url)
        .map(|c| c.into_owned())
        .unwrap_or_else(|_| url.to_owned())
        .to_ascii_lowercase();
    let path = decoded.split(['?', '#']).next().unwrap_or("");
    let ct = content_type.unwrap_or("").to_ascii_lowercase();
    if path.ends_with(".webm")
        || ct.contains("audio/webm")
        || ct.contains("video/webm")
        || decoded.contains("mime=audio/webm")
    {
        return "webm";
    }
    if path.ends_with(".mp3") || ct.contains("audio/mpeg") || decoded.contains("mime=audio/mpeg") {
        return "mp3";
    }
    if path.ends_with(".ogg")
        || path.ends_with(".oga")
        || ct.contains("audio/ogg")
        || decoded.contains("mime=audio/ogg")
    {
        return "ogg";
    }
    if path.ends_with(".m4a")
        || path.ends_with(".mp4")
        || ct.contains("audio/mp4")
        || decoded.contains("mime=audio/mp4")
    {
        return "m4a";
    }
    match itag {
        171 | 172 | 249 | 250 | 251 => "webm",
        256 | 257 | 258 | 139 | 140 | 141 | 160 => "m4a",
        _ => "m4a",
    }
}

/// `Content-Range: bytes START-END/TOTAL` -> `(start, end, total)`, total `None` when `*`.
pub fn parse_content_range(value: &str) -> Option<(u64, u64, Option<u64>)> {
    let rest = value.trim().strip_prefix("bytes ")?;
    let (range, total) = rest.split_once('/')?;
    let (start, end) = range.trim().split_once('-')?;
    let start: u64 = start.trim().parse().ok()?;
    let end: u64 = end.trim().parse().ok()?;
    if end < start {
        return None;
    }
    let total = match total.trim() {
        "*" => None,
        t => Some(t.parse::<u64>().ok()?),
    };
    Some((start, end, total))
}

pub fn chunk_range(offset: u64, chunk: u64) -> (u64, u64) {
    let chunk = chunk.max(1);
    (offset, offset.saturating_add(chunk - 1))
}

pub fn resume_offset(part_len: u64, total: Option<u64>) -> u64 {
    match total {
        Some(t) if t > 0 => part_len.min(t),
        _ => part_len,
    }
}

pub fn is_complete(offset: u64, total: Option<u64>) -> bool {
    total.is_some_and(|t| t > 0 && offset >= t)
}

/// `"3:02"` / `"1:04:11"` -> seconds, 0 when absent or malformed.
pub fn parse_duration_secs(value: Option<&str>) -> i64 {
    let Some(s) = value else { return 0 };
    let parts: Vec<i64> = s.split(':').filter_map(|p| p.trim().parse().ok()).collect();
    match parts.as_slice() {
        [secs] => *secs,
        [m, s] => m * 60 + s,
        [h, m, s] => h * 3600 + m * 60 + s,
        _ => 0,
    }
}

// --- DB queries --------------------------------------------------------------------------------

fn emit_changed_to(app: &tauri::AppHandle) {
    let _ = app.emit("offline-changed", serde_json::json!({}));
}

pub fn used_ready_bytes(db: &Db, exclude: Option<&str>) -> u64 {
    let out = db.with_conn(|c| {
        let n: i64 = match exclude {
            Some(id) => c.query_row(
                "SELECT COALESCE(SUM(bytes),0) FROM offline_tracks WHERE status='ready' AND video_id != ?1",
                [id],
                |r| r.get(0),
            )?,
            None => c.query_row(
                "SELECT COALESCE(SUM(bytes),0) FROM offline_tracks WHERE status='ready'",
                [],
                |r| r.get(0),
            )?,
        };
        Ok(n.max(0) as u64)
    });
    out.unwrap_or(0)
}

fn track_status_path(db: &Db, video_id: &str) -> Option<(String, String)> {
    db.with_conn(|c| {
        c.query_row(
            "SELECT status, path FROM offline_tracks WHERE video_id = ?1",
            [video_id],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )
        .optional()
    })
    .ok()
    .flatten()
}

fn track_path(db: &Db, video_id: &str) -> Option<String> {
    db.with_conn(|c| {
        c.query_row("SELECT path FROM offline_tracks WHERE video_id = ?1", [video_id], |r| r.get(0))
            .optional()
    })
    .ok()
    .flatten()
}

fn all_track_paths(db: &Db) -> Vec<String> {
    db.with_conn(|c| {
        let mut stmt = c.prepare("SELECT path FROM offline_tracks")?;
        let rows = stmt.query_map([], |r| r.get::<_, String>(0))?;
        Ok(rows.flatten().collect::<Vec<_>>())
    })
    .unwrap_or_default()
}

fn queue_state(db: &Db, video_id: &str) -> Option<String> {
    db.with_conn(|c| {
        c.query_row("SELECT state FROM offline_queue WHERE video_id = ?1", [video_id], |r| r.get(0))
            .optional()
    })
    .ok()
    .flatten()
}

fn mark_track_missing(db: &Db, video_id: &str) {
    let _ = db.with_conn(|c| {
        c.execute(
            "UPDATE offline_tracks SET status='missing', error=?2 WHERE video_id=?1",
            rusqlite::params![video_id, "file is missing"],
        )
    });
}

fn clear_budget_pauses(db: &Db) {
    let _ = db.with_conn(|c| {
        c.execute(
            "UPDATE offline_queue SET error=NULL, progress_bytes=0, total_bytes=0 \
             WHERE state='queued' AND error=?1",
            [BUDGET_ERROR],
        )
    });
}

struct QueueRow {
    song_json: String,
    quality: String,
    state: String,
    progress_bytes: u64,
    total_bytes: u64,
}

fn load_queue_row(db: &Db, video_id: &str) -> Option<QueueRow> {
    db.with_conn(|c| {
        c.query_row(
            "SELECT song_json, quality, state, progress_bytes, total_bytes FROM offline_queue WHERE video_id=?1",
            [video_id],
            |r| {
                Ok(QueueRow {
                    song_json: r.get(0)?,
                    quality: r.get(1)?,
                    state: r.get(2)?,
                    progress_bytes: r.get::<_, i64>(3)?.max(0) as u64,
                    total_bytes: r.get::<_, i64>(4)?.max(0) as u64,
                })
            },
        )
        .optional()
    })
    .ok()
    .flatten()
}

fn update_progress(db: &Db, video_id: &str, progress: u64, total: u64) {
    let _ = db.with_conn(|c| {
        c.execute(
            "UPDATE offline_queue SET progress_bytes=?2, total_bytes=?3 WHERE video_id=?1",
            rusqlite::params![video_id, progress as i64, total as i64],
        )
    });
}

fn queued_for_dispatch(db: &Db, limit: usize) -> Vec<(String, String, String)> {
    db.with_conn(|c| {
        let mut stmt = c.prepare(
            "SELECT video_id, song_json, quality FROM offline_queue \
             WHERE state='queued' AND (error IS NULL OR error != ?2) \
             ORDER BY added_at, video_id LIMIT ?1",
        )?;
        let rows = stmt.query_map(rusqlite::params![limit as i64, BUDGET_ERROR], |r| {
            Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?, r.get::<_, String>(2)?))
        })?;
        Ok(rows.flatten().collect::<Vec<_>>())
    })
    .unwrap_or_default()
}

pub fn build_snapshot(db: &Db) -> OfflineSnapshot {
    let tracks: Vec<OfflineTrack> = db
        .with_conn(|c| {
            let mut stmt = c.prepare(
                "SELECT video_id, path, song_json, itag, quality, bytes, duration_secs, \
                 downloaded_at, verified_at, status, error FROM offline_tracks \
                 ORDER BY downloaded_at DESC, video_id",
            )?;
            let rows = stmt.query_map([], |r| {
                Ok((
                    r.get::<_, String>(0)?,
                    r.get::<_, String>(1)?,
                    r.get::<_, String>(2)?,
                    r.get::<_, i64>(3)?,
                    r.get::<_, String>(4)?,
                    r.get::<_, i64>(5)?,
                    r.get::<_, i64>(6)?,
                    r.get::<_, i64>(7)?,
                    r.get::<_, Option<i64>>(8)?,
                    r.get::<_, String>(9)?,
                    r.get::<_, Option<String>>(10)?,
                ))
            })?;
            Ok(rows.flatten().collect::<Vec<_>>())
        })
        .unwrap_or_default()
        .into_iter()
        .filter_map(
            |(
                video_id,
                path,
                song_json,
                itag,
                quality,
                bytes,
                duration_secs,
                downloaded_at,
                verified_at,
                status,
                error,
            )| {
                let song: SongItem = serde_json::from_str(&song_json).ok()?;
                Some(OfflineTrack {
                    video_id,
                    song,
                    path,
                    itag,
                    quality: normalize_quality(Some(&quality)).to_owned(),
                    bytes: bytes.max(0) as u64,
                    duration_secs,
                    downloaded_at,
                    verified_at,
                    status,
                    error,
                })
            },
        )
        .collect();

    let queue: Vec<OfflineJob> = db
        .with_conn(|c| {
            let mut stmt = c.prepare(
                "SELECT video_id, song_json, state, progress_bytes, total_bytes, attempts, error, \
                 added_at, quality FROM offline_queue ORDER BY added_at, video_id",
            )?;
            let rows = stmt.query_map([], |r| {
                Ok((
                    r.get::<_, String>(0)?,
                    r.get::<_, String>(1)?,
                    r.get::<_, String>(2)?,
                    r.get::<_, i64>(3)?,
                    r.get::<_, i64>(4)?,
                    r.get::<_, i64>(5)?,
                    r.get::<_, Option<String>>(6)?,
                    r.get::<_, i64>(7)?,
                    r.get::<_, String>(8)?,
                ))
            })?;
            Ok(rows.flatten().collect::<Vec<_>>())
        })
        .unwrap_or_default()
        .into_iter()
        .filter_map(
            |(
                video_id,
                song_json,
                state,
                progress_bytes,
                total_bytes,
                attempts,
                error,
                added_at,
                quality,
            )| {
                let song: SongItem = serde_json::from_str(&song_json).ok()?;
                Some(OfflineJob {
                    video_id,
                    song,
                    state,
                    progress_bytes: progress_bytes.max(0) as u64,
                    total_bytes: total_bytes.max(0) as u64,
                    attempts,
                    error,
                    added_at,
                    quality: normalize_quality(Some(&quality)).to_owned(),
                })
            },
        )
        .collect();

    let budget_raw = db.get_setting(SET_BUDGET_GB);
    let budget_gb = if normalize_budget(budget_raw.as_deref()) == "off" {
        None
    } else {
        normalize_budget(budget_raw.as_deref()).parse::<f64>().ok()
    };
    OfflineSnapshot {
        tracks,
        queue,
        quality: normalize_quality(db.get_setting(SET_QUALITY).as_deref()).to_owned(),
        budget_gb,
        offline_only: db.get_setting(SET_ONLY).as_deref() == Some("true"),
        used_bytes: used_ready_bytes(db, None),
        budget_bytes: budget_limit_bytes(budget_raw.as_deref()),
    }
}

// --- playback hook -----------------------------------------------------------------------------

/// Look up a completed download for `video_id`. The returned bool is true when the row's status
/// changed (missing file, or a file that came back) and the UI should refetch.
pub(crate) fn playback_data_for(db: &Db, video_id: &str) -> (Option<PlaybackData>, bool) {
    let Some((path, song_json, status, itag)) = db
        .with_conn(|c| {
            c.query_row(
                "SELECT path, song_json, status, itag FROM offline_tracks WHERE video_id=?1",
                [video_id],
                |r| {
                    Ok((
                        r.get::<_, String>(0)?,
                        r.get::<_, String>(1)?,
                        r.get::<_, String>(2)?,
                        r.get::<_, i64>(3)?,
                    ))
                },
            )
            .optional()
        })
        .ok()
        .flatten()
    else {
        return (None, false);
    };
    let exists = Path::new(&path).is_file();
    if !exists {
        if status == "ready" {
            mark_track_missing(db, video_id);
            return (None, true);
        }
        return (None, false);
    }
    let mut changed = false;
    if status != "ready" {
        let _ = db.with_conn(|c| {
            c.execute(
                "UPDATE offline_tracks SET status='ready', error=NULL WHERE video_id=?1",
                [video_id],
            )
        });
        changed = true;
    }
    let Ok(song) = serde_json::from_str::<SongItem>(&song_json) else {
        return (None, changed);
    };
    let data = PlaybackData {
        video_id: video_id.to_owned(),
        stream_url: path,
        itag,
        headers: HashMap::new(),
        expires_in_seconds: i64::MAX / 2,
        loudness_db: None,
        playback_ping: None,
        title: Some(song.title).filter(|s| !s.is_empty()),
        artists: Some(song.artists).filter(|s| !s.is_empty()),
        duration: song.duration,
        thumbnail: song.thumbnail,
        is_video: Some(false),
        is_episode: Some(false),
        live: false,
        stream_client: "offline".to_owned(),
    };
    (Some(data), changed)
}

pub fn playback_data(db: &Db, app: &tauri::AppHandle, video_id: &str) -> Option<PlaybackData> {
    let (data, changed) = playback_data_for(db, video_id);
    if changed {
        emit_changed_to(app);
    }
    data
}

// --- manager -----------------------------------------------------------------------------------

enum JobOutcome {
    Done,
    Cancelled,
    BudgetPaused(u64),
    Failed(String),
}

pub struct OfflineManager {
    state: Arc<AppState>,
    dir: PathBuf,
    running: StdMutex<HashSet<String>>,
    cancelled: StdMutex<HashSet<String>>,
    notify: Notify,
}

impl OfflineManager {
    pub fn new(state: Arc<AppState>, dir: PathBuf) -> Arc<Self> {
        let _ = std::fs::create_dir_all(&dir);
        Arc::new(Self {
            state,
            dir,
            running: StdMutex::new(HashSet::new()),
            cancelled: StdMutex::new(HashSet::new()),
            notify: Notify::new(),
        })
    }

    /// Reset interrupted jobs and start the dispatcher loop. Call once at startup.
    pub fn start(self: &Arc<Self>) {
        let _ = self.state.db.with_conn(|c| {
            c.execute("UPDATE offline_queue SET state='queued' WHERE state='running'", [])?;
            c.execute(
                "UPDATE offline_queue SET error=NULL, progress_bytes=0, total_bytes=0 \
                 WHERE state='queued' AND error=?1",
                [BUDGET_ERROR],
            )?;
            Ok(())
        });
        let this = Arc::clone(self);
        tauri::async_runtime::spawn(async move {
            let ids = queued_video_ids(&this.state.db);
            clean_orphan_parts(&this.dir, &ids).await;
            loop {
                this.dispatch();
                tokio::select! {
                    _ = this.notify.notified() => {}
                    _ = tokio::time::sleep(Duration::from_millis(1200)) => {}
                }
            }
        });
        self.notify.notify_one();
    }

    pub fn snapshot(&self) -> OfflineSnapshot {
        build_snapshot(&self.state.db)
    }

    fn emit_changed(&self) {
        emit_changed_to(&self.state.app);
    }

    fn emit_progress(&self, video_id: &str, progress: u64, total: u64, state: &str) {
        let _ = self.state.app.emit(
            "offline-progress",
            serde_json::json!({
                "videoId": video_id,
                "progressBytes": progress,
                "totalBytes": total,
                "state": state,
            }),
        );
    }

    fn is_cancelled(&self, video_id: &str) -> bool {
        self.cancelled.lock().unwrap().contains(video_id)
    }

    fn dispatch(self: &Arc<Self>) {
        let mut running = self.running.lock().unwrap();
        if running.len() >= MAX_CONCURRENT {
            return;
        }
        let slots = MAX_CONCURRENT - running.len();
        let candidates = queued_for_dispatch(&self.state.db, slots + 4);
        let mut start = Vec::new();
        for (video_id, _song_json, _quality) in candidates {
            if start.len() >= slots {
                break;
            }
            if running.contains(&video_id) || self.is_cancelled(&video_id) {
                continue;
            }
            let claimed = self
                .state
                .db
                .with_conn(|c| {
                    c.execute(
                        "UPDATE offline_queue SET state='running' WHERE video_id=?1 AND state='queued'",
                        [&video_id],
                    )
                })
                .unwrap_or(0);
            if claimed > 0 {
                running.insert(video_id.clone());
                start.push(video_id);
            }
        }
        drop(running);
        for video_id in start {
            let this = Arc::clone(self);
            tauri::async_runtime::spawn(async move { this.run_job(video_id).await });
        }
    }

    async fn run_job(self: &Arc<Self>, video_id: String) {
        let outcome = self.job_inner(&video_id).await;
        match outcome {
            JobOutcome::Done => {}
            JobOutcome::Cancelled => {
                let _ = self.state.db.with_conn(|c| {
                    c.execute("DELETE FROM offline_queue WHERE video_id=?1", [&video_id])
                });
                remove_parts_for_stem_async(&self.dir, &video_id).await;
                self.emit_changed();
            }
            JobOutcome::BudgetPaused(total) => {
                remove_parts_for_stem_async(&self.dir, &video_id).await;
                let _ = self.state.db.with_conn(|c| {
                    c.execute(
                        "UPDATE offline_queue SET state='queued', progress_bytes=0, total_bytes=?2, \
                         error=?3 WHERE video_id=?1",
                        rusqlite::params![video_id, total as i64, BUDGET_ERROR],
                    )
                });
                self.emit_progress(&video_id, 0, total, "queued");
                self.emit_changed();
            }
            JobOutcome::Failed(msg) => {
                remove_parts_for_stem_async(&self.dir, &video_id).await;
                let _ = self.state.db.with_conn(|c| {
                    c.execute(
                        "UPDATE offline_queue SET state='failed', error=?2 WHERE video_id=?1",
                        rusqlite::params![video_id, msg],
                    )
                });
                let row = load_queue_row(&self.state.db, &video_id);
                let (progress, total) =
                    row.map(|r| (r.progress_bytes, r.total_bytes)).unwrap_or((0, 0));
                self.emit_progress(&video_id, progress, total, "failed");
                self.emit_changed();
            }
        }
        self.running.lock().unwrap().remove(&video_id);
        self.cancelled.lock().unwrap().remove(&video_id);
        self.notify.notify_one();
    }

    async fn resolve_job(
        &self,
        video_id: &str,
        song: &SongItem,
        quality: &str,
        duration_secs: i64,
    ) -> Result<PlaybackData, String> {
        self.state
            .resolve_for_download(video_id, song.is_upload, duration_secs, quality_enum(quality))
            .await
            .map_err(|e| e.to_string())
    }

    async fn job_inner(&self, video_id: &str) -> JobOutcome {
        if self.is_cancelled(video_id) {
            return JobOutcome::Cancelled;
        }
        let Some(row) = load_queue_row(&self.state.db, video_id) else {
            return JobOutcome::Cancelled;
        };
        if row.state != "running" && row.state != "queued" {
            return JobOutcome::Cancelled;
        }
        let song: SongItem = match serde_json::from_str(&row.song_json) {
            Ok(s) => s,
            Err(e) => return JobOutcome::Failed(format!("invalid queue entry: {e}")),
        };
        if crate::local::is_local_song(video_id) || song.is_episode {
            return JobOutcome::Failed("this track can't be downloaded".into());
        }
        let quality = normalize_quality(Some(&row.quality));
        let stem = file_stem(video_id);
        let _ = tokio::fs::create_dir_all(&self.dir).await;
        let song_secs = parse_duration_secs(song.duration.as_deref());

        let mut redownloads = 0usize;
        let mut data = match self.resolve_job(video_id, &song, quality, song_secs).await {
            Ok(d) => d,
            Err(e) => return JobOutcome::Failed(e),
        };
        if data.live || data.is_episode == Some(true) {
            return JobOutcome::Failed(
                "live streams and podcast episodes can't be downloaded".into(),
            );
        }
        let mut part_path = stream_part_path(&self.dir, video_id, quality, data.itag);
        let mut ext = choose_ext(&data.stream_url, None, data.itag);
        let mut final_path = self.dir.join(format!("{stem}.{ext}"));

        let part_len = tokio::fs::metadata(&part_path).await.map(|m| m.len()).unwrap_or(0);
        let mut offset = resume_offset(part_len, None);
        let mut total: Option<u64> = None;
        let mut budget_checked = false;
        let mut last_emit: Option<tokio::time::Instant> = None;

        loop {
            if self.is_cancelled(video_id) {
                return JobOutcome::Cancelled;
            }
            if is_complete(offset, total) {
                break;
            }
            let (start, end) = chunk_range(offset, CHUNK_SIZE);
            let range = format!("bytes={start}-{end}");
            let mut req = crate::http::client().get(&data.stream_url);
            let mut has_ua = false;
            for (k, v) in &data.headers {
                if k.eq_ignore_ascii_case("range") {
                    continue;
                }
                if k.eq_ignore_ascii_case("user-agent") {
                    has_ua = true;
                }
                req = req.header(k.as_str(), v.as_str());
            }
            if !has_ua {
                req = req.header(reqwest::header::USER_AGENT, crate::http::WEB_UA);
            }
            req = req.header(reqwest::header::RANGE, range.as_str());

            let mut resp = match tokio::time::timeout(RESPONSE_TIMEOUT, req.send()).await {
                Ok(Ok(r)) => r,
                Ok(Err(e)) => return JobOutcome::Failed(format!("download request failed: {e}")),
                Err(_) => return JobOutcome::Failed("download timed out".into()),
            };
            let status_code = resp.status().as_u16();
            if matches!(status_code, 403 | 410) {
                if redownloads >= 1 {
                    return JobOutcome::Failed(format!("stream URL was refused ({status_code})"));
                }
                redownloads += 1;
                match self.resolve_job(video_id, &song, quality, song_secs).await {
                    Ok(d) => {
                        if d.live || d.is_episode == Some(true) {
                            return JobOutcome::Failed(
                                "live streams and podcast episodes can't be downloaded".into(),
                            );
                        }
                        let next_part = stream_part_path(&self.dir, video_id, quality, d.itag);
                        if next_part != part_path {
                            let _ = tokio::fs::remove_file(&part_path).await;
                        }
                        // A refused URL is never trusted to be the same byte stream: start over.
                        let _ = tokio::fs::remove_file(&next_part).await;
                        part_path = next_part;
                        offset = 0;
                        total = None;
                        budget_checked = false;
                        data = d;
                        ext = choose_ext(&data.stream_url, None, data.itag);
                        final_path = self.dir.join(format!("{stem}.{ext}"));
                        continue;
                    }
                    Err(e) => return JobOutcome::Failed(e),
                }
            }
            let content_type = resp
                .headers()
                .get(reqwest::header::CONTENT_TYPE)
                .and_then(|v| v.to_str().ok())
                .map(str::to_owned);
            if let Some(ct) = content_type.as_deref() {
                ext = choose_ext(&data.stream_url, Some(ct), data.itag);
                final_path = self.dir.join(format!("{stem}.{ext}"));
            }
            let mut resp_total = resp.content_length();
            match status_code {
                206 => {
                    let cr = resp
                        .headers()
                        .get(reqwest::header::CONTENT_RANGE)
                        .and_then(|v| v.to_str().ok())
                        .and_then(parse_content_range);
                    let Some((rstart, _rend, rtotal)) = cr else {
                        return JobOutcome::Failed("server sent an invalid range response".into());
                    };
                    if rstart != offset {
                        if rstart == 0 {
                            let _ = tokio::fs::remove_file(&part_path).await;
                            offset = 0;
                        } else {
                            return JobOutcome::Failed(
                                "server returned an unexpected range start".into(),
                            );
                        }
                    }
                    if let Some(t) = rtotal {
                        resp_total = Some(t);
                    }
                }
                200 => {
                    if offset > 0 {
                        let _ = tokio::fs::remove_file(&part_path).await;
                        offset = 0;
                    }
                }
                _ => return JobOutcome::Failed(format!("download failed with HTTP {status_code}")),
            }
            if let Some(t) = resp_total {
                total = Some(t);
            }
            if let Some(t) = total {
                if t == 0 {
                    return JobOutcome::Failed("server sent an empty file".into());
                }
                if offset > t {
                    let _ = tokio::fs::remove_file(&part_path).await;
                    offset = 0;
                }
                if !budget_checked {
                    budget_checked = true;
                    let used_other = used_ready_bytes(&self.state.db, Some(video_id));
                    let limit =
                        budget_limit_bytes(self.state.db.get_setting(SET_BUDGET_GB).as_deref());
                    if !budget_allows(used_other, t, limit) {
                        return JobOutcome::BudgetPaused(t);
                    }
                }
            }
            if is_complete(offset, total) {
                break;
            }

            let mut file = match tokio::fs::OpenOptions::new()
                .create(true)
                .append(true)
                .open(&part_path)
                .await
            {
                Ok(f) => f,
                Err(e) => return JobOutcome::Failed(format!("could not open download file: {e}")),
            };
            use tokio::io::AsyncWriteExt;
            let offset_at_start = offset;
            let bounded_206 = status_code == 206;
            let requested_len = end.saturating_sub(start).saturating_add(1);
            let mut finished_body = false;
            loop {
                if self.is_cancelled(video_id) {
                    drop(file);
                    return JobOutcome::Cancelled;
                }
                let chunk = match tokio::time::timeout(READ_TIMEOUT, resp.chunk()).await {
                    Ok(Ok(Some(c))) => c,
                    Ok(Ok(None)) => break,
                    Ok(Err(e)) => {
                        drop(file);
                        return JobOutcome::Failed(format!("download interrupted: {e}"));
                    }
                    Err(_) => {
                        drop(file);
                        return JobOutcome::Failed("download timed out".into());
                    }
                };
                let mut bytes: &[u8] = &chunk;
                if let Some(t) = total {
                    if offset >= t {
                        finished_body = true;
                        break;
                    }
                    let remaining = (t - offset) as usize;
                    if bytes.len() > remaining {
                        bytes = &bytes[..remaining];
                    }
                }
                if bytes.is_empty() {
                    finished_body = true;
                    break;
                }
                if let Err(e) = file.write_all(bytes).await {
                    drop(file);
                    return JobOutcome::Failed(format!("could not write download: {e}"));
                }
                offset += bytes.len() as u64;
                let now = tokio::time::Instant::now();
                let due = last_emit.map_or(true, |t| now.duration_since(t) >= PROGRESS_INTERVAL);
                if due {
                    last_emit = Some(now);
                    update_progress(&self.state.db, video_id, offset, total.unwrap_or(0));
                    self.emit_progress(video_id, offset, total.unwrap_or(0), "running");
                }
                if is_complete(offset, total) {
                    finished_body = true;
                    break;
                }
            }
            drop(file);
            if finished_body && is_complete(offset, total) {
                break;
            }
            if total.is_none() {
                if bounded_206 {
                    let received = offset.saturating_sub(offset_at_start);
                    let resp_ended = match tokio::time::timeout(READ_TIMEOUT, resp.chunk()).await {
                        Ok(Ok(None)) => true,
                        Ok(Ok(Some(_))) => false,
                        Ok(Err(e)) => {
                            return JobOutcome::Failed(format!("download interrupted: {e}"));
                        }
                        Err(_) => return JobOutcome::Failed("download timed out".into()),
                    };
                    if received < requested_len || resp_ended {
                        // A bounded range that ended short is the end of the file.
                        total = Some(offset);
                        break;
                    }
                } else {
                    // A plain 200 streams to EOF without a length: what we wrote is the file.
                    total = Some(offset);
                    break;
                }
            } else if is_complete(offset, total) {
                break;
            }
            if offset == offset_at_start {
                return JobOutcome::Failed("download stalled".into());
            }
        }

        let bytes = offset;
        if bytes == 0 {
            return JobOutcome::Failed("download produced no bytes".into());
        }
        if let Some(t) = total {
            if bytes < t {
                return JobOutcome::Failed("download ended early".into());
            }
        }
        let _ = tokio::fs::remove_file(&final_path).await;
        if let Err(e) = tokio::fs::rename(&part_path, &final_path).await {
            return JobOutcome::Failed(format!("could not finish download: {e}"));
        }
        let duration_secs = data
            .duration
            .as_deref()
            .map(|d| parse_duration_secs(Some(d)))
            .filter(|s| *s > 0)
            .unwrap_or(song_secs);
        let now = now_secs();
        let path_str = final_path.to_string_lossy().into_owned();
        let stored = self.state.db.with_conn(|c| {
            c.execute(
                "INSERT INTO offline_tracks(video_id, path, song_json, itag, quality, bytes, \
                 duration_secs, downloaded_at, verified_at, status, error) \
                 VALUES(?1,?2,?3,?4,?5,?6,?7,?8,?8,'ready',NULL) \
                 ON CONFLICT(video_id) DO UPDATE SET path=excluded.path, \
                 song_json=excluded.song_json, itag=excluded.itag, quality=excluded.quality, \
                 bytes=excluded.bytes, duration_secs=excluded.duration_secs, \
                 downloaded_at=excluded.downloaded_at, verified_at=excluded.verified_at, \
                 status='ready', error=NULL",
                rusqlite::params![
                    video_id,
                    path_str,
                    row.song_json,
                    data.itag,
                    quality,
                    bytes as i64,
                    duration_secs,
                    now
                ],
            )?;
            c.execute("DELETE FROM offline_queue WHERE video_id=?1", [video_id])?;
            Ok(())
        });
        if let Err(e) = stored {
            let _ = tokio::fs::remove_file(&final_path).await;
            return JobOutcome::Failed(format!("could not save download: {e}"));
        }
        self.emit_progress(video_id, bytes, bytes, "ready");
        self.emit_changed();
        JobOutcome::Done
    }

    // --- commands backing ----------------------------------------------------------------------

    pub fn enqueue(
        &self,
        items: Vec<SongItem>,
        quality: Option<String>,
    ) -> Result<OfflineEnqueueResult, String> {
        let db = &self.state.db;
        let quality = match quality.as_deref() {
            Some(raw) => {
                let norm = normalize_quality(Some(raw));
                db.set_setting(SET_QUALITY, norm);
                norm.to_owned()
            }
            None => normalize_quality(db.get_setting(SET_QUALITY).as_deref()).to_owned(),
        };
        let limit = budget_limit_bytes(db.get_setting(SET_BUDGET_GB).as_deref());
        if let Some(b) = limit {
            if used_ready_bytes(db, None) >= b {
                return Err(BUDGET_ERROR.to_owned());
            }
        }
        let mut added = 0usize;
        let mut skipped = 0usize;
        let now = now_secs();
        for song in items {
            let id = song.video_id.trim().to_owned();
            if id.is_empty() || crate::local::is_local_song(&id) || song.is_episode {
                skipped += 1;
                continue;
            }
            if let Some((status, path)) = track_status_path(db, &id) {
                if status == "ready" && Path::new(&path).is_file() {
                    skipped += 1;
                    continue;
                }
                if status == "ready" {
                    mark_track_missing(db, &id);
                }
            }
            if let Some(state) = queue_state(db, &id) {
                match state.as_str() {
                    "queued" | "running" => {
                        skipped += 1;
                        continue;
                    }
                    _ => {
                        let updated = db
                            .with_conn(|c| {
                                c.execute(
                                    "UPDATE offline_queue SET state='queued', progress_bytes=0, \
                                     total_bytes=0, error=NULL, quality=?2, added_at=?3 \
                                     WHERE video_id=?1",
                                    rusqlite::params![id, quality, now],
                                )
                            })
                            .unwrap_or(0);
                        if updated > 0 {
                            added += 1;
                        } else {
                            skipped += 1;
                        }
                        continue;
                    }
                }
            }
            let song_json = serde_json::to_string(&song).map_err(|e| e.to_string())?;
            let inserted = db.with_conn(|c| {
                c.execute(
                    "INSERT INTO offline_queue(video_id, song_json, state, progress_bytes, \
                     total_bytes, attempts, error, added_at, quality) \
                     VALUES(?1,?2,'queued',0,0,0,NULL,?3,?4)",
                    rusqlite::params![id, song_json, now, quality],
                )
            });
            if inserted.is_ok() {
                added += 1;
            } else {
                skipped += 1;
            }
        }
        if added > 0 {
            self.emit_changed();
            self.notify.notify_one();
        }
        Ok(OfflineEnqueueResult { added, skipped })
    }

    pub fn cancel(&self, video_id: &str) {
        let running = self.running.lock().unwrap().contains(video_id);
        if running {
            self.cancelled.lock().unwrap().insert(video_id.to_owned());
            self.notify.notify_one();
            return;
        }
        let _ = self
            .state
            .db
            .with_conn(|c| c.execute("DELETE FROM offline_queue WHERE video_id=?1", [video_id]));
        remove_parts_for_stem(&self.dir, video_id);
        clear_budget_pauses(&self.state.db);
        self.emit_changed();
        self.notify.notify_one();
    }

    pub fn remove(&self, video_id: &str) {
        let running = self.running.lock().unwrap().contains(video_id);
        if running {
            self.cancelled.lock().unwrap().insert(video_id.to_owned());
        }
        let path = track_path(&self.state.db, video_id);
        let _ = self.state.db.with_conn(|c| {
            c.execute("DELETE FROM offline_queue WHERE video_id=?1", [video_id])?;
            c.execute("DELETE FROM offline_tracks WHERE video_id=?1", [video_id])?;
            Ok(())
        });
        if let Some(p) = path {
            let _ = std::fs::remove_file(p);
        }
        if !running {
            remove_parts_for_stem(&self.dir, video_id);
        }
        clear_budget_pauses(&self.state.db);
        self.emit_changed();
        self.notify.notify_one();
    }

    pub fn clear_all(&self) {
        let running_now: HashSet<String> = {
            let running = self.running.lock().unwrap();
            let mut cancelled = self.cancelled.lock().unwrap();
            for id in running.iter() {
                cancelled.insert(id.clone());
            }
            running.clone()
        };
        let paths = all_track_paths(&self.state.db);
        let _ = self.state.db.with_conn(|c| {
            c.execute("DELETE FROM offline_queue", [])?;
            c.execute("DELETE FROM offline_tracks", [])?;
            Ok(())
        });
        for p in paths {
            let _ = std::fs::remove_file(p);
        }
        if let Ok(entries) = std::fs::read_dir(&self.dir) {
            for entry in entries.flatten() {
                let name = entry.file_name().to_string_lossy().into_owned();
                if name.ends_with(".part")
                    && running_now.iter().any(|id| is_current_part_for_stem(&name, id))
                {
                    // A cancelled job's task removes its own `.part` when it wakes.
                    continue;
                }
                let _ = std::fs::remove_file(entry.path());
            }
        }
        self.emit_changed();
        self.notify.notify_one();
    }

    pub fn set_quality(&self, quality: &str) -> Result<(), String> {
        let norm = match quality.trim() {
            "high" => "high",
            "data_saver" | "data-saver" | "low" => "data_saver",
            _ => return Err("unknown offline quality".into()),
        };
        self.state.db.set_setting(SET_QUALITY, norm);
        self.emit_changed();
        Ok(())
    }

    pub fn set_budget(&self, budget: &str) -> Result<(), String> {
        let value = validate_budget(budget)?;
        self.state.db.set_setting(SET_BUDGET_GB, &value);
        clear_budget_pauses(&self.state.db);
        self.emit_changed();
        self.notify.notify_one();
        Ok(())
    }

    pub fn set_only(&self, enabled: bool) {
        self.state.db.set_setting(SET_ONLY, if enabled { "true" } else { "false" });
        self.emit_changed();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn song(id: &str, title: &str) -> SongItem {
        SongItem {
            video_id: id.to_owned(),
            title: title.to_owned(),
            artists: "Artist".to_owned(),
            duration: Some("3:02".into()),
            ..Default::default()
        }
    }

    #[test]
    fn stream_parts_are_scoped_by_quality_itag_and_cleanup_by_stem() {
        let dir = tempfile::tempdir().unwrap();
        let high = stream_part_path(dir.path(), "abc", "high", 251);
        let low = stream_part_path(dir.path(), "abc", "data-saver", 249);
        assert_ne!(high, low);
        assert_eq!(high.file_name().unwrap(), "abc-high-251.part");
        assert_eq!(low.file_name().unwrap(), "abc-data_saver-249.part");
        std::fs::write(dir.path().join("abc.part"), b"legacy").unwrap();
        std::fs::write(&high, b"new").unwrap();
        std::fs::write(&low, b"new").unwrap();
        std::fs::write(dir.path().join("other-high-251.part"), b"keep").unwrap();
        remove_parts_for_stem(dir.path(), "abc");
        assert!(!high.exists());
        assert!(!low.exists());
        assert!(!dir.path().join("abc.part").exists());
        assert!(dir.path().join("other-high-251.part").exists());
    }

    #[test]
    fn stem_keeps_plain_ids_and_hashes_the_rest() {
        assert_eq!(file_stem("dQw4w9WgXcQ"), "dQw4w9WgXcQ");
        assert_eq!(file_stem("abc_DEF-123"), "abc_DEF-123");
        let hashed = file_stem("weird/id:with spaces");
        assert!(hashed.starts_with("id-"));
        assert_eq!(hashed.len(), 3 + 24);
        assert!(hashed.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-'));
        assert_eq!(hashed, file_stem("weird/id:with spaces"));
        assert_ne!(hashed, file_stem("weird/id:with spaces2"));
        let long = "a".repeat(65);
        assert!(file_stem(&long).starts_with("id-"));
    }

    #[test]
    fn extension_from_url_mime_and_itag() {
        assert_eq!(
            choose_ext("https://x/videoplayback?mime=audio%2Fwebm&itag=251", None, 251),
            "webm"
        );
        assert_eq!(choose_ext("https://x/videoplayback?itag=251", None, 251), "webm");
        assert_eq!(
            choose_ext("https://x/videoplayback?mime=audio%2Fmp4&itag=140", None, 140),
            "m4a"
        );
        assert_eq!(choose_ext("https://x/file.mp3?x=1", None, 0), "mp3");
        assert_eq!(choose_ext("https://x/file.ogg", None, 0), "ogg");
        assert_eq!(choose_ext("https://x/blob", Some("audio/webm; codecs=opus"), 0), "webm");
        assert_eq!(choose_ext("https://x/blob", Some("audio/mpeg"), 0), "mp3");
        assert_eq!(choose_ext("https://x/blob", None, 0), "m4a");
    }

    #[test]
    fn content_range_parses_and_rejects_bad_values() {
        assert_eq!(
            parse_content_range("bytes 0-4194303/12345678"),
            Some((0, 4194303, Some(12345678)))
        );
        assert_eq!(parse_content_range("bytes 4194304-8388607/*"), Some((4194304, 8388607, None)));
        assert_eq!(parse_content_range("bytes 10-5/100"), None);
        assert_eq!(parse_content_range("bytes */100"), None);
        assert_eq!(parse_content_range("items 0-1/2"), None);
        assert_eq!(parse_content_range("bytes 0-1/xx"), None);
    }

    #[test]
    fn range_and_resume_math() {
        assert_eq!(chunk_range(0, 4), (0, 3));
        assert_eq!(chunk_range(4, 4), (4, 7));
        assert_eq!(chunk_range(u64::MAX - 1, 4), (u64::MAX - 1, u64::MAX));
        assert_eq!(resume_offset(1000, None), 1000);
        assert_eq!(resume_offset(1000, Some(500)), 500);
        assert_eq!(resume_offset(1000, Some(2000)), 1000);
        assert!(is_complete(500, Some(500)));
        assert!(is_complete(600, Some(500)));
        assert!(!is_complete(400, Some(500)));
        assert!(!is_complete(0, None));
        assert!(!is_complete(0, Some(0)));
    }

    #[test]
    fn budget_rules() {
        assert!(budget_allows(0, 100, None));
        assert!(budget_allows(0, 100, Some(100)));
        assert!(!budget_allows(1, 100, Some(100)));
        assert!(!budget_allows(u64::MAX, 1, Some(100)));
        assert_eq!(budget_limit_bytes(None), Some(10 * (1u64 << 30)));
        assert_eq!(budget_limit_bytes(Some("off")), None);
        assert_eq!(budget_limit_bytes(Some("OFF")), None);
        assert_eq!(budget_limit_bytes(Some("5")), Some(5 * (1u64 << 30)));
        assert_eq!(budget_limit_bytes(Some("2.5")), Some((2.5 * GIB).round() as u64));
    }

    #[test]
    fn quality_and_budget_normalization() {
        assert_eq!(normalize_quality(Some("data_saver")), "data_saver");
        assert_eq!(normalize_quality(Some("data-saver")), "data_saver");
        assert_eq!(normalize_quality(Some("low")), "data_saver");
        assert_eq!(normalize_quality(Some("high")), "high");
        assert_eq!(normalize_quality(Some("nonsense")), "high");
        assert!(matches!(quality_enum("data_saver"), AudioQuality::Low));
        assert!(matches!(quality_enum("high"), AudioQuality::High));
        assert_eq!(normalize_budget(None), "10");
        assert_eq!(normalize_budget(Some("off")), "off");
        assert_eq!(normalize_budget(Some("25")), "25");
        assert_eq!(normalize_budget(Some("bad")), "10");
        assert_eq!(validate_budget("off").unwrap(), "off");
        assert_eq!(validate_budget(" 25 ").unwrap(), "25");
        assert!(validate_budget("0").is_err());
        assert!(validate_budget("-3").is_err());
        assert!(validate_budget("nope").is_err());
    }

    #[test]
    fn duration_parsing() {
        assert_eq!(parse_duration_secs(Some("3:02")), 182);
        assert_eq!(parse_duration_secs(Some("1:04:11")), 3851);
        assert_eq!(parse_duration_secs(Some("45")), 45);
        assert_eq!(parse_duration_secs(None), 0);
        assert_eq!(parse_duration_secs(Some("")), 0);
        assert_eq!(parse_duration_secs(Some("a:b")), 0);
    }

    #[test]
    fn snapshot_round_trips_tracks_and_queue() {
        let dir = tempfile::tempdir().unwrap();
        let db = Db::open(&dir.path().join("test.sqlite")).unwrap();
        let now = now_secs();
        let audio = song("abc123", "Song A");
        let json = serde_json::to_string(&audio).unwrap();
        let queued_song = song("def456", "Song B");
        let queued_json = serde_json::to_string(&queued_song).unwrap();
        db.with_conn(|c| {
            c.execute(
                "INSERT INTO offline_tracks(video_id, path, song_json, itag, quality, bytes, \
                 duration_secs, downloaded_at, verified_at, status, error) \
                 VALUES(?1,?2,?3,140,'high',?4,182,?5,?5,'ready',NULL)",
                rusqlite::params!["abc123", "/tmp/abc123.m4a", json, 1_500_000i64, now],
            )?;
            c.execute(
                "INSERT INTO offline_queue(video_id, song_json, state, progress_bytes, \
                 total_bytes, attempts, error, added_at, quality) \
                 VALUES(?1,?2,'queued',100,1000,0,NULL,?3,'data_saver')",
                rusqlite::params!["def456", queued_json, now],
            )?;
            Ok(())
        })
        .unwrap();
        db.set_setting(SET_BUDGET_GB, "5");
        db.set_setting(SET_ONLY, "true");

        let snap = build_snapshot(&db);
        assert_eq!(snap.tracks.len(), 1);
        assert_eq!(snap.tracks[0].video_id, "abc123");
        assert_eq!(snap.tracks[0].song.title, "Song A");
        assert_eq!(snap.tracks[0].bytes, 1_500_000);
        assert_eq!(snap.tracks[0].status, "ready");
        assert_eq!(snap.queue.len(), 1);
        assert_eq!(snap.queue[0].video_id, "def456");
        assert_eq!(snap.queue[0].state, "queued");
        assert_eq!(snap.queue[0].quality, "data_saver");
        assert_eq!(snap.queue[0].progress_bytes, 100);
        assert_eq!(snap.used_bytes, 1_500_000);
        assert_eq!(snap.budget_gb, Some(5.0));
        assert_eq!(snap.budget_bytes, Some(5 * (1u64 << 30)));
        assert!(snap.offline_only);
        assert_eq!(snap.quality, "high");
        assert_eq!(used_ready_bytes(&db, Some("abc123")), 0);
        assert_eq!(used_ready_bytes(&db, Some("other")), 1_500_000);
    }

    #[test]
    fn playback_uses_ready_file_and_marks_missing() {
        let dir = tempfile::tempdir().unwrap();
        let db = Db::open(&dir.path().join("test.sqlite")).unwrap();
        let file = dir.path().join("track.m4a");
        std::fs::write(&file, b"audio").unwrap();
        let json = serde_json::to_string(&song("v1", "Title")).unwrap();
        db.with_conn(|c| {
            c.execute(
                "INSERT INTO offline_tracks(video_id, path, song_json, itag, quality, bytes, \
                 duration_secs, downloaded_at, verified_at, status, error) \
                 VALUES('v1',?1,?2,140,'high',5,182,1,1,'ready',NULL)",
                rusqlite::params![file.to_string_lossy(), json],
            )
        })
        .unwrap();

        let (data, changed) = playback_data_for(&db, "v1");
        let data = data.expect("ready file plays");
        assert_eq!(data.stream_client, "offline");
        assert_eq!(data.stream_url, file.to_string_lossy());
        assert_eq!(data.is_video, Some(false));
        assert!(!data.live);
        assert!(data.headers.is_empty());
        assert!(data.expires_in_seconds > 1_000_000);
        assert!(!changed);
        assert!(playback_data_for(&db, "missing-id").0.is_none());

        std::fs::remove_file(&file).unwrap();
        let (data, changed) = playback_data_for(&db, "v1");
        assert!(data.is_none());
        assert!(changed);
        let snap = build_snapshot(&db);
        assert_eq!(snap.tracks[0].status, "missing");
        assert_eq!(snap.used_bytes, 0);
        // Second lookup doesn't emit again.
        let (data, changed) = playback_data_for(&db, "v1");
        assert!(data.is_none());
        assert!(!changed);
    }

    #[test]
    fn budget_pauses_are_cleared_and_retried() {
        let dir = tempfile::tempdir().unwrap();
        let db = Db::open(&dir.path().join("test.sqlite")).unwrap();
        let json = serde_json::to_string(&song("v2", "Paused")).unwrap();
        db.with_conn(|c| {
            c.execute(
                "INSERT INTO offline_queue(video_id, song_json, state, progress_bytes, total_bytes, \
                 attempts, error, added_at, quality) VALUES('v2',?1,'queued',0,100,1,?2,1,'high')",
                rusqlite::params![json, BUDGET_ERROR],
            )
        })
        .unwrap();
        assert!(queued_for_dispatch(&db, 10).is_empty());
        clear_budget_pauses(&db);
        assert_eq!(queued_for_dispatch(&db, 10).len(), 1);
    }
}
