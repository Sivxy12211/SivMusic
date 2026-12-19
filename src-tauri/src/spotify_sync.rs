//! Spotify account sync (S2): one-way pull of the user's own Spotify playlists and Liked Songs
//! into local SivMusic playlists.
//!
//! Auth is Authorization Code + PKCE with the user's own Client ID (no secret ships with the app).
//! The system browser is sent to Spotify, a loopback listener on `127.0.0.1` catches the redirect
//! on `/callback`, and the code is exchanged for an access + refresh token. Tokens live under the
//! dedicated `spotify_sync_auth` settings key, which `backup.rs` classifies as a credential and
//! leaves out of preferences copies. Nothing here ever writes to Spotify.
//!
//! Reads go through `api.spotify.com`; a playlist the Web API refuses (403/404) falls back to the
//! account-free link reader in `spotify.rs` while it is public and short enough to read whole.
//! Applying changes goes through `import::sync_apply`, the same matching/cache/update pipeline as
//! every other import, so `import_matches` is shared and only new tracks cost a search.
//!
//! The hub follows `spotify-sync` events carrying a [`SyncState`]; row changes also show up on
//! `import-progress` through the shared import job.

use std::collections::HashMap;
use std::net::Ipv4Addr;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use base64::Engine as _;
use reqwest::header::USER_AGENT;
use serde::{Deserialize, Serialize};
use serde_json::Value;
use sha2::{Digest, Sha256};
use tauri::Emitter;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;

use crate::db::{now_secs, SpotifySyncRow};
use crate::http;
use crate::spotify::{self, LinkKind, ListKind, SourceList, SourceTrack};
use crate::state::{AppState, LOCAL_PLAYLIST_PREFIX};

const AUTH_KEY: &str = "spotify_sync_auth";
const CLIENT_KEY: &str = "spotify_client_id";
const CACHE_KEY: &str = "spotify_sync_lists";

const AUTHORIZE_URL: &str = "https://accounts.spotify.com/authorize";
const TOKEN_URL: &str = "https://accounts.spotify.com/api/token";
const API: &str = "https://api.spotify.com/v1";
const SCOPES: &str = "playlist-read-private playlist-read-collaborative user-library-read";
const DEFAULT_PORT: u16 = 8890;
const CALLBACK_TIMEOUT: Duration = Duration::from_secs(300);
const AUTO_EVERY: i64 = 6 * 3600;
const REFRESH_MARGIN: i64 = 300;
const MAX_TRACKS: usize = 5000;
const MAX_PAGES: usize = 60;
const UA: &str = "SivMusic";

pub const LIKED_ID: &str = "liked";

// --- tokens --------------------------------------------------------------------------------------

#[derive(Clone, Debug, Serialize, Deserialize)]
struct Auth {
    #[serde(default)]
    access_token: String,
    #[serde(default)]
    refresh_token: String,
    /// Unix second the access token stops being valid.
    #[serde(default)]
    expires_at: i64,
    #[serde(default)]
    scope: String,
    #[serde(default)]
    display_name: String,
    #[serde(default)]
    user_id: String,
    /// `connected`, or `reconnect` once Spotify revoked the refresh token (`invalid_grant`).
    #[serde(default)]
    status: String,
}

impl Default for Auth {
    fn default() -> Self {
        Auth {
            access_token: String::new(),
            refresh_token: String::new(),
            expires_at: 0,
            scope: String::new(),
            display_name: String::new(),
            user_id: String::new(),
            status: "connected".to_owned(),
        }
    }
}

fn load_auth(state: &AppState) -> Option<Auth> {
    let raw = state.db.get_setting(AUTH_KEY)?;
    serde_json::from_str(&raw).ok()
}

fn save_auth(state: &AppState, auth: &Auth) {
    if let Ok(json) = serde_json::to_string(auth) {
        state.db.set_setting(AUTH_KEY, &json);
    }
}

fn mark_reconnect(state: &AppState) {
    if let Some(mut a) = load_auth(state) {
        a.status = "reconnect".into();
        save_auth(state, &a);
    }
}

fn client_id(state: &AppState) -> String {
    state.db.get_setting(CLIENT_KEY).unwrap_or_default().trim().to_owned()
}

/// Replace secrets in anything headed for a log line: `Bearer` tokens and the `code`, `state`,
/// `access_token` and `refresh_token` query/form values.
pub fn redact(text: &str) -> String {
    let mut out = text.to_owned();
    // `code`, `state`, `access_token`, `refresh_token` values wherever they sit in a query string,
    // form body or log line. The key boundary check keeps `decode=` / `estate=` untouched.
    for name in ["refresh_token", "access_token", "code", "state"] {
        let needle = format!("{name}=");
        let mut from = 0usize;
        while let Some(rel) = out[from..].find(&needle) {
            let at = from + rel;
            let start = at + needle.len();
            let boundary_ok =
                out[..at].chars().last().map_or(true, |c| !(c.is_ascii_alphanumeric() || c == '_'));
            if !boundary_ok {
                from = start;
                continue;
            }
            let end = out[start..]
                .find(|c: char| {
                    c == '&' || c.is_whitespace() || c == '"' || c == '\'' || c == ')' || c == ','
                })
                .map_or(out.len(), |i| start + i);
            if end > start {
                out.replace_range(start..end, "***");
            }
            from = start + 3;
        }
    }
    // `Bearer <token>` in an Authorization header.
    let mut out_words: Vec<String> = Vec::new();
    let mut hide_next = false;
    for word in out.split_whitespace() {
        if hide_next {
            out_words.push("***".into());
            hide_next = false;
            continue;
        }
        if word.eq_ignore_ascii_case("bearer") {
            out_words.push(word.to_owned());
            hide_next = true;
            continue;
        }
        out_words.push(word.to_owned());
    }
    out_words.join(" ")
}

// --- PKCE and the authorize URL ------------------------------------------------------------------

fn random_token(bytes: usize) -> String {
    let mut buf = [0u8; 64];
    let n = bytes.min(buf.len());
    rand::Rng::fill(&mut rand::thread_rng(), &mut buf[..n]);
    base64::engine::general_purpose::URL_SAFE_NO_PAD.encode(&buf[..n])
}

/// RFC 7636 S256: `base64url(sha256(verifier))`, unpadded.
pub fn pkce_challenge(verifier: &str) -> String {
    let mut h = Sha256::new();
    h.update(verifier.as_bytes());
    base64::engine::general_purpose::URL_SAFE_NO_PAD.encode(h.finalize())
}

fn redirect_uri(port: u16) -> String {
    format!("http://127.0.0.1:{port}/callback")
}

fn authorize_url(client_id: &str, redirect: &str, state: &str, challenge: &str) -> String {
    let mut url = reqwest::Url::parse(AUTHORIZE_URL).expect("static authorize url");
    url.query_pairs_mut()
        .append_pair("client_id", client_id)
        .append_pair("response_type", "code")
        .append_pair("redirect_uri", redirect)
        .append_pair("state", state)
        .append_pair("scope", SCOPES)
        .append_pair("code_challenge_method", "S256")
        .append_pair("code_challenge", challenge);
    url.into()
}

// --- loopback callback listener ------------------------------------------------------------------

static CANCEL: Mutex<Option<tokio::sync::oneshot::Sender<()>>> = Mutex::new(None);

/// Stop a connect that is waiting for the browser's callback ("connect cancelled").
pub fn cancel_connect() {
    if let Some(tx) = CANCEL.lock().unwrap().take() {
        let _ = tx.send(());
    }
}

async fn bind_loopback() -> std::io::Result<(TcpListener, u16)> {
    match TcpListener::bind((Ipv4Addr::LOCALHOST, DEFAULT_PORT)).await {
        Ok(l) => Ok((l, DEFAULT_PORT)),
        Err(_) => {
            let l = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).await?;
            let port = l.local_addr()?.port();
            Ok((l, port))
        }
    }
}

const OK_PAGE: &str = "<!doctype html><html><head><meta charset=\"utf-8\"><title>SivMusic</title></head>\
<body style=\"margin:0;min-height:100vh;display:grid;place-items:center;background:#070B16;color:#F5F7FF;font-family:system-ui,sans-serif\">\
<main style=\"text-align:center;padding:24px\"><h1 style=\"font-weight:600;margin:0 0 8px\">You can return to SivMusic.</h1>\
<p style=\"color:#93A0BD;margin:0\">This tab can be closed.</p></main></body></html>";

const BAD_STATE_PAGE: &str = "<!doctype html><html><head><meta charset=\"utf-8\"><title>SivMusic</title></head>\
<body style=\"margin:0;min-height:100vh;display:grid;place-items:center;background:#070B16;color:#F5F7FF;font-family:system-ui,sans-serif\">\
<main style=\"text-align:center;padding:24px\"><h1 style=\"font-weight:600;margin:0 0 8px\">State mismatch.</h1>\
<p style=\"color:#93A0BD;margin:0\">Return to SivMusic and try connecting again.</p></main></body></html>";

const DENIED_PAGE: &str = "<!doctype html><html><head><meta charset=\"utf-8\"><title>SivMusic</title></head>\
<body style=\"margin:0;min-height:100vh;display:grid;place-items:center;background:#070B16;color:#F5F7FF;font-family:system-ui,sans-serif\">\
<main style=\"text-align:center;padding:24px\"><h1 style=\"font-weight:600;margin:0 0 8px\">Access was not granted.</h1>\
<p style=\"color:#93A0BD;margin:0\">You can close this tab and return to SivMusic.</p></main></body></html>";

async fn respond(sock: &mut tokio::net::TcpStream, status: &str, body: &str) {
    let resp = format!(
        "HTTP/1.1 {status}\r\ncontent-type: text/html; charset=utf-8\r\ncontent-length: {}\r\nconnection: close\r\n\r\n{body}",
        body.len()
    );
    let _ = sock.write_all(resp.as_bytes()).await;
    let _ = sock.shutdown().await;
}

/// What a `/callback?…` target carries: `code`, `error`, and the echoed `state`.
#[derive(Debug, PartialEq)]
struct Callback {
    code: Option<String>,
    error: Option<String>,
    state: Option<String>,
}

fn parse_callback(target: &str) -> Option<Callback> {
    let url = reqwest::Url::parse(&format!("http://127.0.0.1{target}")).ok()?;
    if url.path() != "/callback" {
        return None;
    }
    let mut out = Callback { code: None, error: None, state: None };
    for (k, v) in url.query_pairs() {
        match k.as_ref() {
            "code" => out.code = Some(v.into_owned()),
            "error" => out.error = Some(v.into_owned()),
            "state" => out.state = Some(v.into_owned()),
            _ => {}
        }
    }
    Some(out)
}

/// Serve the loopback listener until the callback with the matching `state` arrives, the user
/// cancels, or five minutes pass. A callback with another `state` is refused and the listener keeps
/// waiting for the real one.
async fn wait_for_code(
    listener: TcpListener,
    want_state: &str,
    cancel: tokio::sync::oneshot::Receiver<()>,
) -> Result<String, String> {
    let deadline = tokio::time::Instant::now() + CALLBACK_TIMEOUT;
    tokio::pin!(cancel);
    loop {
        tokio::select! {
            biased;
            _ = &mut cancel => return Err("cancelled".into()),
            _ = tokio::time::sleep_until(deadline) => return Err("timeout".into()),
            accepted = listener.accept() => {
                let Ok((mut sock, _)) = accepted else { continue };
                let mut buf = vec![0u8; 8192];
                let n = match tokio::time::timeout(Duration::from_secs(5), sock.read(&mut buf)).await {
                    Ok(Ok(n)) if n > 0 => n,
                    _ => continue,
                };
                let req = String::from_utf8_lossy(&buf[..n]);
                let target = req.lines().next().and_then(|l| l.split_whitespace().nth(1)).unwrap_or("");
                let Some(cb) = parse_callback(target) else {
                    respond(&mut sock, "404 Not Found", "Not found").await;
                    continue;
                };
                if cb.state.as_deref() != Some(want_state) {
                    tracing::warn!(target = %redact(target), "spotify: callback state mismatch");
                    respond(&mut sock, "400 Bad Request", BAD_STATE_PAGE).await;
                    continue;
                }
                if let Some(err) = cb.error {
                    tracing::info!(error = %err, "spotify: authorization not granted");
                    respond(&mut sock, "200 OK", DENIED_PAGE).await;
                    return Err("cancelled".into());
                }
                if let Some(code) = cb.code.filter(|c| !c.is_empty()) {
                    respond(&mut sock, "200 OK", OK_PAGE).await;
                    return Ok(code);
                }
                respond(&mut sock, "400 Bad Request", BAD_STATE_PAGE).await;
            }
        }
    }
}

// --- token endpoint -------------------------------------------------------------------------------

#[derive(Debug, Deserialize)]
struct TokenResponse {
    access_token: String,
    #[serde(default)]
    refresh_token: Option<String>,
    #[serde(default)]
    expires_in: i64,
    #[serde(default)]
    scope: String,
}

#[derive(Debug, PartialEq)]
enum TokenErr {
    /// Spotify's own `error` code (`invalid_grant`, `invalid_client`, …).
    Spotify(String),
    Other(String),
}

async fn token_request(token_url: &str, form: &[(&str, &str)]) -> Result<TokenResponse, TokenErr> {
    let resp = http::client()
        .post(token_url)
        .header(USER_AGENT, UA)
        .timeout(Duration::from_secs(30))
        .form(form)
        .send()
        .await
        .map_err(|_| TokenErr::Other("offline".into()))?;
    let status = resp.status();
    let body = resp.text().await.unwrap_or_default();
    if status.is_success() {
        return serde_json::from_str::<TokenResponse>(&body)
            .map_err(|_| TokenErr::Other("bad_response".into()));
    }
    let code = serde_json::from_str::<Value>(&body)
        .ok()
        .and_then(|v| v.get("error").and_then(Value::as_str).map(str::to_owned))
        .unwrap_or_else(|| format!("http_{}", status.as_u16()));
    tracing::warn!(status = status.as_u16(), error = %code, "spotify: token request refused");
    Err(TokenErr::Spotify(code))
}

fn apply_token(auth: &mut Auth, t: TokenResponse, now: i64) {
    auth.access_token = t.access_token;
    if let Some(r) = t.refresh_token.filter(|r| !r.is_empty()) {
        auth.refresh_token = r;
    }
    auth.expires_at = now + t.expires_in.max(0);
    if !t.scope.is_empty() {
        auth.scope = t.scope;
    }
}

/// Refresh five minutes before the access token runs out.
fn needs_refresh(expires_at: i64, now: i64) -> bool {
    now >= expires_at - REFRESH_MARGIN
}

/// Exchange the refresh token. `invalid_grant` means Spotify revoked access: the auth record is
/// marked `reconnect` and kept, so sync config and local playlists survive. `now` is a parameter
/// so the expiry arithmetic can be tested with a fake clock.
async fn refresh_tokens(
    auth: &mut Auth,
    client_id: &str,
    token_url: &str,
    now: i64,
) -> Result<(), String> {
    if client_id.is_empty() {
        return Err("not_configured".into());
    }
    if auth.refresh_token.is_empty() {
        auth.status = "reconnect".into();
        return Err("reconnect".into());
    }
    let form = [
        ("grant_type", "refresh_token"),
        ("refresh_token", auth.refresh_token.as_str()),
        ("client_id", client_id),
    ];
    match token_request(token_url, &form).await {
        Ok(t) => {
            apply_token(auth, t, now);
            auth.status = "connected".into();
            Ok(())
        }
        Err(TokenErr::Spotify(code))
            if code == "invalid_grant" || code == "unauthorized_client" =>
        {
            auth.status = "reconnect".into();
            Err("reconnect".into())
        }
        Err(TokenErr::Spotify(code)) => {
            if code == "invalid_client" {
                auth.status = "reconnect".into();
            }
            Err(code)
        }
        Err(TokenErr::Other(e)) => Err(e),
    }
}

static REFRESH_LOCK: tokio::sync::Mutex<()> = tokio::sync::Mutex::const_new(());

/// A usable access token, refreshed first when it is within five minutes of expiry.
async fn fresh_token(state: &AppState, auth: &Auth) -> Result<String, String> {
    if !auth.access_token.is_empty() && !needs_refresh(auth.expires_at, now_secs()) {
        return Ok(auth.access_token.clone());
    }
    if auth.status == "reconnect" {
        return Err("reconnect".into());
    }
    let _guard = REFRESH_LOCK.lock().await;
    let mut a = load_auth(state).ok_or("reconnect")?;
    if a.status == "reconnect" {
        return Err("reconnect".into());
    }
    if !a.access_token.is_empty() && !needs_refresh(a.expires_at, now_secs()) {
        return Ok(a.access_token);
    }
    let cid = client_id(state);
    let res = refresh_tokens(&mut a, &cid, TOKEN_URL, now_secs()).await;
    save_auth(state, &a);
    res.map(|_| a.access_token)
}

// --- Web API -------------------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq)]
pub enum ApiErr {
    /// No usable token, or Spotify no longer accepts it: reconnect needed.
    Auth,
    Forbidden,
    NotFound,
    RateLimited(u64),
    Other(String),
}

impl ApiErr {
    pub fn code(&self) -> String {
        match self {
            ApiErr::Auth => "reconnect".into(),
            ApiErr::Forbidden => "forbidden".into(),
            ApiErr::NotFound => "not_found".into(),
            ApiErr::RateLimited(_) => "rate_limited".into(),
            ApiErr::Other(e) => e.clone(),
        }
    }
}

fn map_auth_err(e: String) -> ApiErr {
    match e.as_str() {
        "reconnect" | "invalid_grant" => ApiErr::Auth,
        _ => ApiErr::Other(e),
    }
}

fn retry_after(resp: &reqwest::Response) -> u64 {
    resp.headers()
        .get("retry-after")
        .and_then(|v| v.to_str().ok())
        .and_then(|v| v.trim().parse::<u64>().ok())
        .map(|s| s.clamp(1, 3600))
        .unwrap_or(30)
}

/// GET a Web API URL with the account token. A 401 gets one forced refresh; a 5xx gets one retry;
/// a 429 hands back Spotify's `Retry-After`.
async fn api_get(state: &AppState, url: &str) -> Result<Value, ApiErr> {
    let auth = load_auth(state).ok_or(ApiErr::Auth)?;
    let mut token = fresh_token(state, &auth).await.map_err(map_auth_err)?;
    let mut retried_auth = false;
    let mut retried_server = false;
    loop {
        let resp = http::client()
            .get(url)
            .bearer_auth(&token)
            .header(USER_AGENT, UA)
            .timeout(Duration::from_secs(30))
            .send()
            .await
            .map_err(|_| ApiErr::Other("offline".into()))?;
        let status = resp.status().as_u16();
        if (200..300).contains(&status) {
            return resp.json::<Value>().await.map_err(|_| ApiErr::Other("bad_response".into()));
        }
        match status {
            401 if !retried_auth => {
                retried_auth = true;
                let mut a = load_auth(state).ok_or(ApiErr::Auth)?;
                a.expires_at = 0;
                let cid = client_id(state);
                let res = refresh_tokens(&mut a, &cid, TOKEN_URL, now_secs()).await;
                save_auth(state, &a);
                res.map_err(map_auth_err)?;
                token = a.access_token.clone();
            }
            401 => {
                mark_reconnect(state);
                return Err(ApiErr::Auth);
            }
            403 => return Err(ApiErr::Forbidden),
            404 => return Err(ApiErr::NotFound),
            429 => return Err(ApiErr::RateLimited(retry_after(&resp))),
            500..=599 if !retried_server => {
                retried_server = true;
                tokio::time::sleep(Duration::from_millis(800)).await;
            }
            other => return Err(ApiErr::Other(format!("http_{other}"))),
        }
    }
}

/// Follow `items`/`next` pages. Pure over its `fetch` closure so pagination can be tested offline.
async fn collect_pages<F, Fut>(first: &str, fetch: F) -> Result<Vec<Value>, ApiErr>
where
    F: Fn(String) -> Fut,
    Fut: std::future::Future<Output = Result<Value, ApiErr>>,
{
    let mut out = Vec::new();
    let mut url = Some(first.to_owned());
    let mut pages = 0;
    while let Some(u) = url.take() {
        pages += 1;
        if pages > MAX_PAGES {
            break;
        }
        let v = fetch(u).await?;
        if let Some(items) = v.get("items").and_then(Value::as_array) {
            out.extend(items.iter().cloned());
        }
        url = v.get("next").and_then(Value::as_str).map(str::to_owned);
    }
    Ok(out)
}

async fn fetch_pages(state: &AppState, first: &str) -> Result<Vec<Value>, ApiErr> {
    collect_pages(first, |u| async move { api_get(state, &u).await }).await
}

#[derive(Serialize, Deserialize, Debug, Clone, Default, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct SyncPlaylist {
    pub id: String,
    pub name: String,
    pub owner: String,
    pub owned: bool,
    pub collaborative: bool,
    pub track_count: u64,
    pub cover: Option<String>,
}

#[derive(Serialize, Deserialize, Debug, Clone, Default)]
#[serde(rename_all = "camelCase")]
struct CachedLists {
    #[serde(default)]
    playlists: Vec<SyncPlaylist>,
    #[serde(default)]
    liked_count: u64,
    #[serde(default)]
    liked_cover: Option<String>,
}

fn load_cache(state: &AppState) -> CachedLists {
    state
        .db
        .get_setting(CACHE_KEY)
        .and_then(|raw| serde_json::from_str(&raw).ok())
        .unwrap_or_default()
}

fn save_cache(state: &AppState, cache: &CachedLists) {
    if let Ok(json) = serde_json::to_string(cache) {
        state.db.set_setting(CACHE_KEY, &json);
    }
}

fn str_at<'a>(v: &'a Value, ptr: &str) -> Option<&'a str> {
    v.pointer(ptr).and_then(Value::as_str)
}

fn playlist_from(v: &Value, user_id: &str) -> Option<SyncPlaylist> {
    let id = v.get("id").and_then(Value::as_str)?.to_owned();
    let owner_id = str_at(v, "/owner/id").unwrap_or_default();
    let owner =
        str_at(v, "/owner/display_name").filter(|s| !s.is_empty()).unwrap_or(owner_id).to_owned();
    let cover = v
        .pointer("/images/0/url")
        .and_then(Value::as_str)
        .filter(|s| !s.is_empty())
        .map(str::to_owned);
    Some(SyncPlaylist {
        id,
        name: v.get("name").and_then(Value::as_str).unwrap_or("Spotify playlist").to_owned(),
        owned: !user_id.is_empty() && owner_id == user_id,
        owner,
        collaborative: v.get("collaborative").and_then(Value::as_bool).unwrap_or(false),
        track_count: v.pointer("/tracks/total").and_then(Value::as_u64).unwrap_or(0),
        cover,
    })
}

/// The user's playlists (owned and followed) and Liked Songs count/cover.
async fn fetch_library(state: &AppState) -> Result<CachedLists, ApiErr> {
    let mut user_id = load_auth(state).map(|a| a.user_id).unwrap_or_default();
    if user_id.is_empty() {
        let me = api_get(state, &format!("{API}/me")).await?;
        user_id = me.get("id").and_then(Value::as_str).unwrap_or_default().to_owned();
    }
    let raw = fetch_pages(state, &format!("{API}/me/playlists?limit=50")).await?;
    let playlists: Vec<SyncPlaylist> =
        raw.iter().filter_map(|v| playlist_from(v, &user_id)).collect();
    let (mut liked_count, mut liked_cover) = (0u64, None);
    match api_get(state, &format!("{API}/me/tracks?limit=1")).await {
        Ok(v) => {
            liked_count = v.get("total").and_then(Value::as_u64).unwrap_or(0);
            liked_cover = v
                .pointer("/items/0/track/album/images/0/url")
                .and_then(Value::as_str)
                .map(str::to_owned);
        }
        // A library without Liked Songs is still a library.
        Err(ApiErr::Forbidden | ApiErr::NotFound) => {}
        Err(e) => return Err(e),
    }
    Ok(CachedLists { playlists, liked_count, liked_cover })
}

fn source_track_from(item: &Value) -> Option<SourceTrack> {
    let t = item.get("track").unwrap_or(item);
    if t.get("type").and_then(Value::as_str) == Some("episode") {
        return None;
    }
    let title = t.get("name").and_then(Value::as_str)?.trim();
    if title.is_empty() {
        return None;
    }
    let artists = t
        .get("artists")
        .and_then(Value::as_array)
        .map(|a| {
            a.iter()
                .filter_map(|x| x.get("name").and_then(Value::as_str))
                .filter(|n| !n.is_empty())
                .map(str::to_owned)
                .collect()
        })
        .unwrap_or_default();
    Some(SourceTrack {
        id: t.get("id").and_then(Value::as_str).map(str::to_owned),
        title: title.to_owned(),
        artists,
        album: t
            .pointer("/album/name")
            .and_then(Value::as_str)
            .filter(|s| !s.is_empty())
            .map(str::to_owned),
        duration_ms: t.get("duration_ms").and_then(Value::as_u64),
        explicit: t.get("explicit").and_then(Value::as_bool),
    })
}

fn tracks_from_items(items: &[Value]) -> (Vec<SourceTrack>, usize) {
    let mut tracks = Vec::new();
    let mut skipped = 0;
    for item in items {
        if tracks.len() >= MAX_TRACKS {
            break;
        }
        match source_track_from(item) {
            Some(t) => tracks.push(t),
            None => skipped += 1,
        }
    }
    (tracks, skipped)
}

/// A playlist's metadata and every track the Web API hands over.
async fn fetch_playlist(state: &AppState, id: &str) -> Result<(SyncPlaylist, SourceList), ApiErr> {
    let user_id = load_auth(state).map(|a| a.user_id).unwrap_or_default();
    let meta = api_get(state, &format!("{API}/playlists/{}", urlencoding::encode(id))).await?;
    let info =
        playlist_from(&meta, &user_id).ok_or_else(|| ApiErr::Other("bad_response".into()))?;
    let mut items: Vec<Value> =
        meta.pointer("/tracks/items").and_then(Value::as_array).cloned().unwrap_or_default();
    let mut next: Option<String> =
        meta.pointer("/tracks/next").and_then(Value::as_str).map(str::to_owned);
    let mut pages = 0;
    while let Some(u) = next.take() {
        pages += 1;
        if pages > MAX_PAGES || items.len() >= MAX_TRACKS {
            break;
        }
        let v = api_get(state, &u).await?;
        if let Some(more) = v.get("items").and_then(Value::as_array) {
            items.extend(more.iter().cloned());
        }
        next = v.get("next").and_then(Value::as_str).map(str::to_owned);
    }
    let (tracks, skipped) = tracks_from_items(&items);
    let list = SourceList {
        kind: ListKind::Playlist,
        name: info.name.clone(),
        owner: Some(info.owner.clone()).filter(|s| !s.is_empty()),
        cover: info.cover.clone(),
        url: Some(format!("https://open.spotify.com/playlist/{id}")),
        tracks,
        skipped,
        truncated: false,
    };
    Ok((info, list))
}

/// Liked Songs, newest first, as the Web API lists them.
async fn fetch_liked(state: &AppState) -> Result<SourceList, ApiErr> {
    let auth = load_auth(state).ok_or(ApiErr::Auth)?;
    let first = format!("{API}/me/tracks?limit=50");
    let mut items: Vec<Value> = Vec::new();
    let mut url = Some(first);
    let mut pages = 0;
    while let Some(u) = url.take() {
        pages += 1;
        if pages > MAX_PAGES || items.len() >= MAX_TRACKS {
            break;
        }
        let v = api_get(state, &u).await?;
        if let Some(more) = v.get("items").and_then(Value::as_array) {
            items.extend(more.iter().cloned());
        }
        url = v.get("next").and_then(Value::as_str).map(str::to_owned);
    }
    let cover = items
        .first()
        .and_then(|v| v.pointer("/track/album/images/0/url"))
        .and_then(Value::as_str)
        .map(str::to_owned);
    let (tracks, skipped) = tracks_from_items(&items);
    let owner = Some(auth.display_name.clone()).filter(|s| !s.is_empty());
    Ok(SourceList {
        kind: ListKind::Liked,
        name: "Liked Songs".into(),
        owner,
        cover,
        url: Some("spotify:liked".into()),
        tracks,
        skipped,
        truncated: false,
    })
}

/// Read a synced playlist back through the Web API for `import.rs`'s "Update from Spotify".
/// `url` is the Spotify share link or `spotify:liked`.
pub async fn read_source_list(state: &AppState, url: &str) -> Result<SourceList, String> {
    if url == "spotify:liked" {
        return fetch_liked(state).await.map_err(|e| e.code());
    }
    let (kind, id) = spotify::parse_link(url).ok_or("not_spotify")?;
    if kind != LinkKind::Playlist {
        return Err("not_a_list".into());
    }
    fetch_playlist(state, &id).await.map(|(_, l)| l).map_err(|e| e.code())
}

// --- sync state for the hub ----------------------------------------------------------------------

#[derive(Serialize, Clone, Debug, Default)]
#[serde(rename_all = "camelCase")]
pub struct SyncProgress {
    pub running: bool,
    pub current: Option<String>,
    pub done: usize,
    pub total: usize,
}

#[derive(Serialize, Clone, Debug)]
#[serde(rename_all = "camelCase")]
pub struct SyncRowView {
    pub playlist_id: String,
    pub kind: String,
    pub name: String,
    pub owner: String,
    pub owned: bool,
    pub collaborative: bool,
    pub track_count: u64,
    pub cover: Option<String>,
    pub local_playlist_id: String,
    pub selected: bool,
    pub mirror_removals: bool,
    pub last_synced_at: Option<i64>,
    pub last_status: String,
    pub last_error: Option<String>,
}

#[derive(Serialize, Clone, Debug)]
#[serde(rename_all = "camelCase")]
pub struct SyncState {
    pub client_id: String,
    pub connected: bool,
    /// `disconnected` | `connected` | `reconnect`.
    pub status: String,
    pub display_name: Option<String>,
    pub redirect_uri: String,
    pub rows: Vec<SyncRowView>,
    /// The last playlist fetch's failure (`offline`, `reconnect`, `rate_limited`, …), if any.
    pub lists_error: Option<String>,
    pub progress: SyncProgress,
}

static PROGRESS: Mutex<Option<(Option<String>, usize, usize)>> = Mutex::new(None);
static RUNNING: AtomicBool = AtomicBool::new(false);

fn progress() -> SyncProgress {
    let running = RUNNING.load(Ordering::SeqCst);
    let guard = PROGRESS.lock().unwrap();
    match guard.as_ref() {
        Some((current, done, total)) => {
            SyncProgress { running, current: current.clone(), done: *done, total: *total }
        }
        None => SyncProgress { running, current: None, done: 0, total: 0 },
    }
}

#[allow(clippy::too_many_arguments)]
fn view_from_parts(
    playlist_id: &str,
    kind: &str,
    name: String,
    owner: String,
    owned: bool,
    collaborative: bool,
    track_count: u64,
    cover: Option<String>,
    row: Option<&SpotifySyncRow>,
) -> SyncRowView {
    SyncRowView {
        playlist_id: playlist_id.to_owned(),
        kind: kind.to_owned(),
        name,
        owner,
        owned,
        collaborative,
        track_count,
        cover,
        local_playlist_id: row.map(|r| r.local_playlist_id.clone()).unwrap_or_default(),
        selected: row.is_some_and(|r| r.selected),
        mirror_removals: row.map_or(true, |r| r.mirror_removals),
        last_synced_at: row.and_then(|r| r.last_synced_at),
        last_status: row.map(|r| r.last_status.clone()).unwrap_or_else(|| "idle".into()),
        last_error: row.and_then(|r| r.last_error.clone()),
    }
}

fn build_rows(db: &crate::db::Db, cache: &CachedLists, auth: Option<&Auth>) -> Vec<SyncRowView> {
    let db_rows = db.spotify_sync_rows();
    let by_id: HashMap<&str, &SpotifySyncRow> =
        db_rows.iter().map(|r| (r.spotify_playlist_id.as_str(), r)).collect();
    let mut rows = Vec::new();
    let me = auth.map(|a| a.display_name.clone()).unwrap_or_default();
    rows.push(view_from_parts(
        LIKED_ID,
        "liked",
        "Liked Songs".into(),
        me,
        true,
        false,
        cache.liked_count,
        cache.liked_cover.clone(),
        by_id.get(LIKED_ID).copied(),
    ));
    let mut seen: Vec<&str> = vec![LIKED_ID];
    for p in &cache.playlists {
        seen.push(p.id.as_str());
        rows.push(view_from_parts(
            &p.id,
            "playlist",
            p.name.clone(),
            p.owner.clone(),
            p.owned,
            p.collaborative,
            p.track_count,
            p.cover.clone(),
            by_id.get(p.id.as_str()).copied(),
        ));
    }
    for r in &db_rows {
        if seen.contains(&r.spotify_playlist_id.as_str()) {
            continue;
        }
        rows.push(view_from_parts(
            &r.spotify_playlist_id,
            &r.kind,
            r.spotify_playlist_id.clone(),
            String::new(),
            false,
            false,
            0,
            None,
            Some(r),
        ));
    }
    rows
}

fn state_from(state: &AppState, cache: &CachedLists, lists_error: Option<String>) -> SyncState {
    state_from_db(&state.db, client_id(state), cache, lists_error)
}

/// The hub state from the database alone (no network), so status transitions can be tested
/// against an in-memory database without a running app.
fn state_from_db(
    db: &crate::db::Db,
    client_id: String,
    cache: &CachedLists,
    lists_error: Option<String>,
) -> SyncState {
    let auth = db.get_setting(AUTH_KEY).and_then(|raw| serde_json::from_str::<Auth>(&raw).ok());
    let status = match &auth {
        None => "disconnected".to_owned(),
        Some(a) if a.status == "reconnect" => "reconnect".to_owned(),
        Some(_) => "connected".to_owned(),
    };
    let connected = status != "disconnected";
    let rows = if connected { build_rows(db, cache, auth.as_ref()) } else { Vec::new() };
    SyncState {
        client_id,
        connected,
        status,
        display_name: auth.as_ref().map(|a| a.display_name.clone()).filter(|s| !s.is_empty()),
        redirect_uri: redirect_uri(DEFAULT_PORT),
        rows,
        lists_error,
        progress: progress(),
    }
}

fn cached_state(state: &AppState) -> SyncState {
    state_from(state, &load_cache(state), None)
}

fn emit(state: &AppState) {
    let _ = state.app.emit("spotify-sync", cached_state(state));
}

/// Everything the hub draws: connection, merged playlist rows (cached when Spotify can't be
/// reached), and any error from refreshing them.
pub async fn sync_state(state: &AppState) -> SyncState {
    let mut cache = load_cache(state);
    let mut lists_error = None;
    if let Some(a) = load_auth(state) {
        if a.status == "connected" {
            match fetch_library(state).await {
                Ok(fresh) => {
                    cache = fresh;
                    save_cache(state, &cache);
                }
                Err(e) => lists_error = Some(e.code()),
            }
        }
    }
    state_from(state, &cache, lists_error)
}

// --- connect / disconnect ------------------------------------------------------------------------

async fn profile(state: &AppState, token: &str) -> Result<(String, String), ApiErr> {
    let _ = state;
    let resp = http::client()
        .get(format!("{API}/me"))
        .bearer_auth(token)
        .header(USER_AGENT, UA)
        .timeout(Duration::from_secs(30))
        .send()
        .await
        .map_err(|_| ApiErr::Other("offline".into()))?;
    if !resp.status().is_success() {
        return Err(ApiErr::Forbidden);
    }
    let v: Value = resp.json().await.map_err(|_| ApiErr::Other("bad_response".into()))?;
    let id = v.get("id").and_then(Value::as_str).unwrap_or_default().to_owned();
    let name = v
        .get("display_name")
        .and_then(Value::as_str)
        .filter(|s| !s.is_empty())
        .unwrap_or(&id)
        .to_owned();
    Ok((id, name))
}

/// Run the whole Authorization Code + PKCE flow and save the tokens. Errors are short codes:
/// `not_configured`, `cancelled`, `timeout`, `invalid_client`, `offline`, `token_failed`.
pub async fn connect(state: &Arc<AppState>) -> Result<SyncState, String> {
    let cid = client_id(state);
    if cid.is_empty() {
        return Err("not_configured".into());
    }
    let (listener, port) = bind_loopback().await.map_err(|e| e.to_string())?;
    let redirect = redirect_uri(port);
    let verifier = random_token(64);
    let challenge = pkce_challenge(&verifier);
    let state_tok = random_token(24);
    let url = authorize_url(&cid, &redirect, &state_tok, &challenge);
    let (tx, rx) = tokio::sync::oneshot::channel::<()>();
    *CANCEL.lock().unwrap() = Some(tx);
    let result: Result<(), String> = async {
        crate::lastfm::open_browser(&url)?;
        let code = wait_for_code(listener, &state_tok, rx).await?;
        let form = [
            ("grant_type", "authorization_code"),
            ("code", code.as_str()),
            ("redirect_uri", redirect.as_str()),
            ("client_id", cid.as_str()),
            ("code_verifier", verifier.as_str()),
        ];
        let token = token_request(TOKEN_URL, &form).await.map_err(|e| match e {
            TokenErr::Spotify(c)
                if matches!(
                    c.as_str(),
                    "invalid_client" | "invalid_grant" | "invalid_request" | "unauthorized_client"
                ) =>
            {
                "invalid_client".to_owned()
            }
            TokenErr::Spotify(c) if c.starts_with("http_") => "token_failed".to_owned(),
            TokenErr::Spotify(c) => c,
            TokenErr::Other(c) => c,
        })?;
        let refresh = token.refresh_token.clone().unwrap_or_default();
        if refresh.is_empty() || token.access_token.is_empty() {
            return Err("token_failed".into());
        }
        let mut auth = Auth {
            access_token: token.access_token,
            refresh_token: refresh,
            expires_at: now_secs() + token.expires_in.max(0),
            scope: token.scope,
            status: "connected".into(),
            ..Default::default()
        };
        match profile(state, &auth.access_token).await {
            Ok((id, name)) => {
                auth.user_id = id;
                auth.display_name = name;
            }
            Err(ApiErr::Other(e)) if e == "offline" => return Err("offline".into()),
            Err(_) => {}
        }
        save_auth(state, &auth);
        Ok(())
    }
    .await;
    *CANCEL.lock().unwrap() = None;
    result?;
    // Fetch the library right away so the hub opens with playlists in it.
    let fresh = sync_state(state).await;
    emit(state);
    Ok(fresh)
}

pub fn disconnect(state: &AppState) {
    cancel_connect();
    state.db.delete_setting(AUTH_KEY);
    state.db.delete_setting(CACHE_KEY);
    state.db.clear_spotify_sync();
    emit(state);
}

/// Change a sync row: selection, mirror removals, or the local playlist Liked Songs mirrors into
/// (`""` clears a binding back to "create a new playlist on first sync").
pub fn set_row(
    state: &AppState,
    playlist_id: &str,
    selected: Option<bool>,
    mirror_removals: Option<bool>,
    local_playlist_id: Option<String>,
) -> Result<(), String> {
    let kind = if playlist_id == LIKED_ID { "liked" } else { "playlist" };
    let mut row = state
        .db
        .spotify_sync_row(playlist_id)
        .unwrap_or_else(|| SpotifySyncRow::new(playlist_id, kind));
    if let Some(s) = selected {
        row.selected = s;
    }
    if let Some(m) = mirror_removals {
        row.mirror_removals = m;
    }
    if let Some(local) = local_playlist_id {
        if local.is_empty() {
            row.local_playlist_id.clear();
        } else {
            let n = local
                .strip_prefix(LOCAL_PLAYLIST_PREFIX)
                .and_then(|n| n.parse::<i64>().ok())
                .ok_or("not_local")?;
            if state.db.local_playlist(n).is_none() {
                return Err("gone".into());
            }
            row.local_playlist_id = local;
        }
    }
    state.db.upsert_spotify_sync(&row);
    emit(state);
    Ok(())
}

/// A playlist created from the S2 review flow landed as `local_playlist_id`: bind it to its
/// Spotify row so later syncs update it in place. Called from `import::run_create`.
pub fn bind_created(state: &AppState, spotify_id: &str, local_playlist_id: &str) {
    let kind = if spotify_id == LIKED_ID { "liked" } else { "playlist" };
    let mut row = state
        .db
        .spotify_sync_row(spotify_id)
        .unwrap_or_else(|| SpotifySyncRow::new(spotify_id, kind));
    row.local_playlist_id = local_playlist_id.to_owned();
    row.last_synced_at = Some(now_secs());
    row.last_status = "ok".into();
    row.last_error = None;
    state.db.upsert_spotify_sync(&row);
    emit(state);
}

/// The review for a Spotify row was put away without creating: clear the "review" status so the
/// hub offers the first sync again. Called from `import::cancel`.
pub fn review_dismissed(state: &AppState, spotify_id: &str) {
    if let Some(mut row) = state.db.spotify_sync_row(spotify_id) {
        if row.local_playlist_id.is_empty() && row.last_status == "review" {
            row.last_status = "idle".into();
            row.last_error = None;
            state.db.upsert_spotify_sync(&row);
            emit(state);
        }
    }
}

// --- the sync pass -------------------------------------------------------------------------------

enum ReadErr {
    Skip(String),
    Auth,
    RateLimited(u64),
    Other(String),
}

fn spotify_url(row: &SpotifySyncRow) -> String {
    if row.kind == "liked" {
        "spotify:liked".into()
    } else {
        format!("https://open.spotify.com/playlist/{}", row.spotify_playlist_id)
    }
}

/// The list as Spotify has it now. A playlist the Web API refuses falls back to the public link
/// reader; a link read cut short at the embed's 100 tracks is skipped instead of diffed, so the
/// tracks past 100 are never taken for removals.
async fn read_row_list(state: &AppState, row: &SpotifySyncRow) -> Result<SourceList, ReadErr> {
    if row.kind == "liked" {
        return match fetch_liked(state).await {
            Ok(list) => Ok(list),
            Err(ApiErr::Auth) => Err(ReadErr::Auth),
            Err(ApiErr::RateLimited(s)) => Err(ReadErr::RateLimited(s)),
            Err(e) => Err(ReadErr::Other(e.code())),
        };
    }
    match fetch_playlist(state, &row.spotify_playlist_id).await {
        Ok((_, list)) => Ok(list),
        Err(ApiErr::Forbidden | ApiErr::NotFound) => {
            match spotify::read_link(LinkKind::Playlist, &row.spotify_playlist_id).await {
                Ok(list) if list.truncated => Err(ReadErr::Skip("spotify_changed".into())),
                Ok(list) => Ok(list),
                Err(e) => Err(ReadErr::Skip(if e == "private" { "private".into() } else { e })),
            }
        }
        Err(ApiErr::Auth) => Err(ReadErr::Auth),
        Err(ApiErr::RateLimited(s)) => Err(ReadErr::RateLimited(s)),
        Err(e) => Err(ReadErr::Other(e.code())),
    }
}

fn update_row(state: &AppState, row: &mut SpotifySyncRow, status: &str, error: Option<&str>) {
    row.last_status = status.to_owned();
    row.last_error = error.map(str::to_owned);
    state.db.upsert_spotify_sync(row);
}

fn local_target_gone(state: &AppState, playlist_id: &str) -> bool {
    match playlist_id.strip_prefix(LOCAL_PLAYLIST_PREFIX).and_then(|n| n.parse::<i64>().ok()) {
        Some(n) => state.db.local_playlist(n).is_none(),
        None => true,
    }
}

fn schedule_resume(state: Arc<AppState>, secs: u64) {
    tauri::async_runtime::spawn(async move {
        tokio::time::sleep(Duration::from_secs(secs.min(3600) + 1)).await;
        pass(&state, true, None).await;
    });
}

/// `only`: run just this Spotify row for "Sync now" on a playlist page, even if its hub toggle is
/// off or its six-hour window hasn't elapsed yet.
async fn pass_inner(state: &Arc<AppState>, force: bool, only: Option<&str>) {
    let Some(auth) = load_auth(state) else { return };
    if auth.status != "connected" {
        return;
    }
    // Offline skips quietly: last_synced_at stays what it was and the hub shows it.
    if !http::network_reachable().await {
        return;
    }
    let now = now_secs();
    let due: Vec<SpotifySyncRow> = state
        .db
        .spotify_sync_rows()
        .into_iter()
        .filter(|r| {
            only.is_some_and(|id| r.spotify_playlist_id == id) || (only.is_none() && r.selected)
        })
        .filter(|r| {
            force || only.is_some() || r.last_synced_at.map_or(true, |t| now - t >= AUTO_EVERY)
        })
        .collect();
    let total = due.len();
    for (i, row) in due.into_iter().enumerate() {
        *PROGRESS.lock().unwrap() = Some((Some(row.spotify_playlist_id.clone()), i, total));
        emit(state);
        let Some(mut row) = state.db.spotify_sync_row(&row.spotify_playlist_id) else { continue };
        if !row.selected && only.is_none() {
            continue;
        }
        if !row.local_playlist_id.is_empty() && local_target_gone(state, &row.local_playlist_id) {
            // The local playlist was deleted: bind again by creating a fresh one on this pass.
            row.local_playlist_id.clear();
            state.db.upsert_spotify_sync(&row);
        }
        let list = match read_row_list(state, &row).await {
            Ok(list) => list,
            Err(ReadErr::RateLimited(secs)) => {
                update_row(state, &mut row, "rate_limited", Some("rate_limited"));
                emit(state);
                schedule_resume(Arc::clone(state), secs);
                return;
            }
            Err(ReadErr::Auth) => {
                update_row(state, &mut row, "reconnect", Some("reconnect"));
                emit(state);
                return;
            }
            Err(ReadErr::Skip(code)) => {
                row.last_synced_at = Some(now_secs());
                update_row(state, &mut row, "skipped", Some(&code));
                emit(state);
                continue;
            }
            Err(ReadErr::Other(code)) => {
                let status = if code == "offline" { "offline" } else { "failed" };
                row.last_synced_at = Some(now_secs());
                update_row(state, &mut row, status, Some(&code));
                emit(state);
                if status == "offline" {
                    return;
                }
                continue;
            }
        };
        if list.tracks.is_empty() {
            row.last_synced_at = Some(now_secs());
            update_row(state, &mut row, "skipped", Some("empty"));
            emit(state);
            continue;
        }
        let url = spotify_url(&row);
        if row.local_playlist_id.is_empty() {
            // First sync of an unbound row runs the normal import pipeline, ending in Review so the
            // user confirms the matches in the import dialog. Creating binds the local playlist.
            let bind = crate::import::SyncBind {
                spotify_id: row.spotify_playlist_id.clone(),
                url,
                mirror: row.mirror_removals,
            };
            match crate::import::sync_review(state, list, bind).await {
                Ok(()) => {
                    row.last_status = "review".into();
                    row.last_error = None;
                    state.db.upsert_spotify_sync(&row);
                    emit(state);
                }
                // The import slot is held (user's import, or an earlier review): leave it alone.
                Err(e) if e == "busy" => {
                    emit(state);
                    return;
                }
                Err(e) => {
                    let status = if e == "reconnect" { "reconnect" } else { "failed" };
                    update_row(state, &mut row, status, Some(&e));
                    emit(state);
                    if status == "reconnect" {
                        return;
                    }
                }
            }
            // The review holds the one import slot until the user creates or dismisses it.
            return;
        }
        match crate::import::sync_apply(
            state,
            row.local_playlist_id.clone(),
            list,
            &url,
            row.mirror_removals,
        )
        .await
        {
            Ok(_applied) => {
                row.last_synced_at = Some(now_secs());
                update_row(state, &mut row, "ok", None);
            }
            // The user's own import holds the one slot: leave the row as it was, next pass retries.
            Err(e) if e == "busy" => return,
            Err(e) => {
                row.last_synced_at = Some(now_secs());
                let status = if e == "reconnect" {
                    "reconnect"
                } else if e.starts_with("cooldown") {
                    "rate_limited"
                } else if e == "gone" {
                    "skipped"
                } else {
                    "failed"
                };
                update_row(state, &mut row, status, Some(&e));
                emit(state);
                if status == "reconnect" {
                    return;
                }
            }
        }
        emit(state);
    }
}

/// One sync pass over the selected rows that are due. `force` ignores the per-row six-hour
/// window ("Sync now", a manual row, the resume after a 429). `only` restricts the pass to one row.
async fn pass(state: &Arc<AppState>, force: bool, only: Option<String>) {
    if RUNNING.swap(true, Ordering::SeqCst) {
        return;
    }
    *PROGRESS.lock().unwrap() = Some((None, 0, 0));
    pass_inner(state, force, only.as_deref()).await;
    RUNNING.store(false, Ordering::SeqCst);
    *PROGRESS.lock().unwrap() = None;
    emit(state);
}

pub fn sync_now(state: Arc<AppState>) {
    tauri::async_runtime::spawn(async move { pass(&state, true, None).await });
}

/// "Sync now" on a synced playlist's own page: one row, whether or not the hub has it ticked.
pub fn sync_row_now(state: Arc<AppState>, playlist_id: String) {
    tauri::async_runtime::spawn(async move { pass(&state, true, Some(playlist_id)).await });
}

/// First pass 120 s after launch, then every 30 min; each row at most every six hours.
pub fn spawn(state: Arc<AppState>) {
    tauri::async_runtime::spawn(async move {
        tokio::time::sleep(Duration::from_secs(120)).await;
        loop {
            pass(&state, false, None).await;
            tokio::time::sleep(Duration::from_secs(30 * 60)).await;
        }
    });
}

#[cfg(test)]
mod tests {
    use super::*;

    /// RFC 7636 Appendix B: the S256 vector every PKCE implementation is held to.
    #[test]
    fn pkce_s256_vector() {
        assert_eq!(
            pkce_challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        );
    }

    #[test]
    fn pkce_verifier_is_url_safe_and_long_enough() {
        let v = random_token(64);
        assert!(v.len() >= 43 && v.len() <= 128);
        assert!(v.chars().all(|c| c.is_ascii_alphanumeric() || "-_".contains(c)));
        assert_ne!(v, random_token(64));
    }

    #[test]
    fn authorize_url_carries_the_pkce_request() {
        let url = authorize_url("cid", "http://127.0.0.1:8890/callback", "st", "ch");
        let u = reqwest::Url::parse(&url).unwrap();
        let q: HashMap<_, _> = u.query_pairs().into_owned().collect();
        assert_eq!(q.get("response_type").map(String::as_str), Some("code"));
        assert_eq!(q.get("code_challenge_method").map(String::as_str), Some("S256"));
        assert_eq!(
            q.get("redirect_uri").map(String::as_str),
            Some("http://127.0.0.1:8890/callback")
        );
        assert_eq!(q.get("scope").map(String::as_str), Some(SCOPES));
    }

    #[test]
    fn callback_parsing() {
        let cb = parse_callback("/callback?code=abc&state=xyz").unwrap();
        assert_eq!(
            cb,
            Callback { code: Some("abc".into()), error: None, state: Some("xyz".into()) }
        );
        let denied = parse_callback("/callback?error=access_denied&state=s").unwrap();
        assert_eq!(denied.error.as_deref(), Some("access_denied"));
        assert!(parse_callback("/favicon.ico").is_none());
    }

    #[tokio::test]
    async fn loopback_rejects_state_mismatch_then_takes_the_real_callback() {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).await.unwrap();
        let port = listener.local_addr().unwrap().port();
        let (_tx, rx) = tokio::sync::oneshot::channel();
        let task = tokio::spawn(wait_for_code(listener, "good-state", rx));

        let ask = |target: &'static str| async move {
            let mut s = tokio::net::TcpStream::connect(("127.0.0.1", port)).await.unwrap();
            s.write_all(format!("GET {target} HTTP/1.1\r\nhost: 127.0.0.1\r\n\r\n").as_bytes())
                .await
                .unwrap();
            let mut buf = Vec::new();
            s.read_to_end(&mut buf).await.unwrap();
            String::from_utf8_lossy(&buf).into_owned()
        };
        let bad = ask("/callback?code=evil&state=wrong").await;
        assert!(bad.contains("400 Bad Request"), "{bad}");
        assert!(bad.contains("State mismatch"), "{bad}");
        let good = ask("/callback?code=real-code&state=good-state").await;
        assert!(good.contains("200 OK"), "{good}");
        assert!(good.contains("return to SivMusic"), "{good}");
        assert_eq!(task.await.unwrap().unwrap(), "real-code");
    }

    #[tokio::test]
    async fn cancel_and_denied_end_the_wait() {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).await.unwrap();
        let (tx, rx) = tokio::sync::oneshot::channel();
        let task = tokio::spawn(wait_for_code(listener, "s", rx));
        tx.send(()).unwrap();
        assert_eq!(task.await.unwrap().unwrap_err(), "cancelled");
    }

    /// One-shot stand-in for accounts.spotify.com: answers `status` + `body` to one POST.
    async fn token_server(
        status: &'static str,
        body: &'static str,
    ) -> (String, tokio::task::JoinHandle<String>) {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).await.unwrap();
        let url = format!("http://{}/api/token", listener.local_addr().unwrap());
        let task = tokio::spawn(async move {
            let (mut sock, _) = listener.accept().await.unwrap();
            let mut buf = vec![0u8; 8192];
            let n = sock.read(&mut buf).await.unwrap();
            let req = String::from_utf8_lossy(&buf[..n]).to_string();
            let resp = format!(
                "HTTP/1.1 {status}\r\ncontent-type: application/json\r\ncontent-length: {}\r\nconnection: close\r\n\r\n{body}",
                body.len()
            );
            sock.write_all(resp.as_bytes()).await.unwrap();
            req
        });
        (url, task)
    }

    #[tokio::test]
    async fn refresh_uses_a_fake_clock_and_keeps_the_rotation() {
        let (url, req) = token_server(
            "200 OK",
            r#"{"access_token":"new-token","token_type":"Bearer","expires_in":3600,"refresh_token":"r2","scope":"playlist-read-private"}"#,
        )
        .await;
        let now = 1_800_000_000i64;
        let mut auth = Auth {
            access_token: "old".into(),
            refresh_token: "r1".into(),
            expires_at: now + 100, // inside the five-minute margin
            ..Default::default()
        };
        assert!(needs_refresh(auth.expires_at, now));
        refresh_tokens(&mut auth, "cid", &url, now).await.unwrap();
        assert_eq!(auth.access_token, "new-token");
        assert_eq!(auth.refresh_token, "r2");
        assert_eq!(auth.expires_at, now + 3600);
        assert_eq!(auth.status, "connected");
        assert!(!needs_refresh(auth.expires_at, now + 3600 - 301));
        assert!(needs_refresh(auth.expires_at, now + 3600 - 300));
        let sent = req.await.unwrap().to_lowercase();
        assert!(sent.starts_with("post /api/token "), "{sent}");
        assert!(sent.contains("grant_type=refresh_token"), "{sent}");
        assert!(sent.contains("client_id=cid"), "{sent}");
    }

    #[tokio::test]
    async fn invalid_grant_flips_to_reconnect_and_keeps_the_record() {
        let (url, _req) = token_server(
            "400 Bad Request",
            r#"{"error":"invalid_grant","error_description":"Refresh token revoked"}"#,
        )
        .await;
        let mut auth = Auth {
            access_token: "old".into(),
            refresh_token: "r1".into(),
            expires_at: 0,
            ..Default::default()
        };
        let err = refresh_tokens(&mut auth, "cid", &url, 100).await.unwrap_err();
        assert_eq!(err, "reconnect");
        assert_eq!(auth.status, "reconnect");
        // The refresh token is not thrown away: reconnecting on the same row keeps the config.
        assert_eq!(auth.refresh_token, "r1");
    }

    #[tokio::test]
    async fn pagination_follows_next_until_null() {
        let pages = [
            ("p1", serde_json::json!({"items":[{"id":"a"},{"id":"b"}],"next":"p2"})),
            ("p2", serde_json::json!({"items":[{"id":"c"}],"next":null})),
        ];
        let seen = Mutex::new(Vec::<String>::new());
        let items = collect_pages("p1", |u| {
            let seen = &seen;
            let body = pages.iter().find(|(k, _)| *k == u).map(|(_, v)| v.clone());
            async move {
                seen.lock().unwrap().push(u);
                body.ok_or(ApiErr::NotFound)
            }
        })
        .await
        .unwrap();
        assert_eq!(
            items.iter().filter_map(|v| v.get("id").and_then(Value::as_str)).collect::<Vec<_>>(),
            ["a", "b", "c"]
        );
        assert_eq!(*seen.lock().unwrap(), ["p1", "p2"]);
    }

    #[test]
    fn tracks_drop_episodes_and_keep_metadata() {
        let items = vec![
            serde_json::json!({"track":{"id":"t1","name":" Song ","type":"track","artists":[{"name":"A"},{"name":"B"}],"album":{"name":"Alb"},"duration_ms":123000,"explicit":true}}),
            serde_json::json!({"track":{"id":"e1","name":"Episode","type":"episode","show":{"name":"S"}}}),
            serde_json::json!({"track":null}),
        ];
        let (tracks, skipped) = tracks_from_items(&items);
        assert_eq!(skipped, 2);
        assert_eq!(tracks.len(), 1);
        assert_eq!(tracks[0].id.as_deref(), Some("t1"));
        assert_eq!(tracks[0].title, "Song");
        assert_eq!(tracks[0].artists, ["A", "B"]);
        assert_eq!(tracks[0].album.as_deref(), Some("Alb"));
        assert_eq!(tracks[0].duration_ms, Some(123_000));
        assert_eq!(tracks[0].explicit, Some(true));
    }

    #[test]
    fn owned_playlists_compare_owner_to_me() {
        let json = serde_json::json!({"id":"p","name":"Mine","owner":{"id":"me","display_name":"Daniels"},"images":[{"url":"http://img"}],"tracks":{"total":12},"collaborative":true});
        let p = playlist_from(&json, "me").unwrap();
        assert!(p.owned);
        assert_eq!(p.owner, "Daniels");
        assert_eq!(p.track_count, 12);
        assert_eq!(p.cover.as_deref(), Some("http://img"));
        let followed = serde_json::json!({"id":"q","name":"Theirs","owner":{"id":"other"},"tracks":{"total":3}});
        let q = playlist_from(&followed, "me").unwrap();
        assert!(!q.owned);
        assert_eq!(q.owner, "other");
        assert_eq!(q.cover, None);
    }

    #[test]
    fn logs_never_carry_tokens_or_codes() {
        let line = "GET /callback?code=AQDsecret123&state=STATE99 Bearer BQabc.def";
        let out = redact(line);
        assert!(!out.contains("AQDsecret123"), "{out}");
        assert!(!out.contains("STATE99"), "{out}");
        assert!(!out.contains("BQabc.def"), "{out}");
        assert!(out.contains("Bearer ***"), "{out}");
        assert_eq!(
            redact("refresh_token=r1&access_token=a1"),
            "refresh_token=***&access_token=***"
        );
        assert_eq!(redact("plain text state=abc"), "plain text state=***");
    }

    fn mem_db() -> crate::db::Db {
        crate::db::Db::open(std::path::Path::new(":memory:")).unwrap()
    }

    fn save_auth_db(db: &crate::db::Db, auth: &Auth) {
        db.set_setting(AUTH_KEY, &serde_json::to_string(auth).unwrap());
    }

    #[test]
    fn state_transitions_follow_the_auth_record() {
        // Disconnected: no auth, no rows.
        let db = mem_db();
        let s = state_from_db(&db, String::new(), &CachedLists::default(), None);
        assert_eq!(s.status, "disconnected");
        assert!(!s.connected);
        assert!(s.rows.is_empty());
        // Connected with a cached playlist and a selected row.
        save_auth_db(
            &db,
            &Auth { display_name: "D".into(), status: "connected".into(), ..Default::default() },
        );
        let cache = CachedLists {
            playlists: vec![SyncPlaylist {
                id: "p1".into(),
                name: "Road".into(),
                owner: "D".into(),
                owned: true,
                ..Default::default()
            }],
            liked_count: 4,
            liked_cover: None,
        };
        let mut row = SpotifySyncRow::new("p1", "playlist");
        row.selected = true;
        row.last_status = "ok".into();
        db.upsert_spotify_sync(&row);
        let s = state_from_db(&db, "cid".into(), &cache, None);
        assert_eq!(s.status, "connected");
        assert_eq!(s.rows.len(), 2, "liked pinned + one playlist");
        assert_eq!(s.rows[0].kind, "liked");
        assert_eq!(s.rows[1].playlist_id, "p1");
        assert!(s.rows[1].selected);
        assert_eq!(s.rows[1].last_status, "ok");
        // Revoked: reconnect keeps the rows and the row config.
        let mut a: Auth = serde_json::from_str(&db.get_setting(AUTH_KEY).unwrap()).unwrap();
        a.status = "reconnect".into();
        save_auth_db(&db, &a);
        let s = state_from_db(&db, "cid".into(), &cache, Some("reconnect".into()));
        assert_eq!(s.status, "reconnect");
        assert!(s.connected);
        assert_eq!(s.rows.len(), 2);
        assert!(s.rows[1].selected);
    }
}
