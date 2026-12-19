//! Desktop lyrics overlay (S8): a frameless, always-on-top, transparent window that floats over
//! other apps and follows the same SPA as every other window.
//!
//! Like [`crate::mini`], the window loads `index.html` and the root layout branches on its label,
//! so it shares the global playback events with the main window and needs no second bundle. It is
//! built lazily the first time it is opened and then only hidden, never destroyed, so reopening
//! is instant and costs nothing until the feature is used.
//!
//! Two modes: interactive (drag to move, hover toolbar, edge resize) and locked, where
//! `set_ignore_cursor_events(true)` makes the whole window click-through. The lock lives in a
//! process-wide atomic, so it survives hide/show within a session and opens unlocked on the next
//! launch. Position and size are stored as physical `"x,y,w,h"` in the machine-local
//! `overlay_bounds` setting and clamped back onto the nearest display when a monitor disappears.

use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;

use tauri::{
    AppHandle, Emitter, Manager, PhysicalPosition, PhysicalSize, WebviewUrl, WebviewWindow,
    WebviewWindowBuilder,
};

use crate::state::AppState;

pub const LABEL: &str = "lyrics-overlay";
const BOUNDS_KEY: &str = "overlay_bounds";
const ENABLED_KEY: &str = "overlay_enabled";
/// Logical size the first time it opens.
const DEFAULT_SIZE: (f64, f64) = (760.0, 160.0);
const MIN_SIZE: (f64, f64) = (320.0, 88.0);
/// Logical gap between the overlay and the bottom of the work area on first open.
const MARGIN: f64 = 56.0;

/// Session-scoped lock state: reset to unlocked when the app starts.
static LOCKED: AtomicBool = AtomicBool::new(false);

/// A rectangle in physical pixels. Wire format is `"x,y,w,h"`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
pub struct Rect {
    pub x: i32,
    pub y: i32,
    pub w: u32,
    pub h: u32,
}

/// What the main window's overlay controls and the overlay itself read.
#[derive(Debug, Clone, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct OverlayState {
    pub exists: bool,
    pub visible: bool,
    pub locked: bool,
    pub bounds: Option<Rect>,
}

pub fn is_locked() -> bool {
    LOCKED.load(Ordering::Relaxed)
}

fn enabled(app: &AppHandle) -> bool {
    app.try_state::<Arc<AppState>>()
        .and_then(|s| s.db.get_setting(ENABLED_KEY))
        .map_or(true, |v| v != "false")
}

/// Build (or re-show) the overlay. **Main thread only** - GTK and Windows both want window
/// creation there. Commands and the tray/hotkey paths hop onto it.
pub fn open(app: &AppHandle) -> Result<(), String> {
    if !enabled(app) {
        return Err("the lyrics overlay is turned off in Settings".into());
    }
    if let Some(w) = app.get_webview_window(LABEL) {
        let locked = is_locked();
        let _ = w.set_ignore_cursor_events(locked);
        let _ = w.show();
        if !locked {
            let _ = w.set_focus();
        }
        let _ = app.emit("overlay-visibility", true);
        return Ok(());
    }

    let win = WebviewWindowBuilder::new(app, LABEL, WebviewUrl::App("index.html".into()))
        // Distinct from the main window's title so compositor window rules can match it.
        .title("SivMusic Lyrics Overlay")
        .inner_size(DEFAULT_SIZE.0, DEFAULT_SIZE.1)
        .min_inner_size(MIN_SIZE.0, MIN_SIZE.1)
        .resizable(true)
        .decorations(false)
        .transparent(true)
        .always_on_top(true)
        .skip_taskbar(true)
        .shadow(false)
        // Placed before it is shown, so it never flashes wherever the WM guessed first.
        .visible(false);
    let win = crate::http::proxied(win)
        .build()
        .map_err(|e| format!("couldn't open the lyrics overlay: {e}"))?;

    #[cfg(target_os = "linux")]
    let _ = win.with_webview(|wv| {
        use gtk::prelude::WidgetExt;
        wv.inner().set_size_request(1, 1);
    });
    #[cfg(target_os = "linux")]
    crate::tune_webview_labelled(app, LABEL, false);

    // A fresh window starts interactive; the lock only carries over while the window exists.
    let locked = is_locked();
    let _ = win.set_ignore_cursor_events(locked);
    place_new(app, &win);
    let _ = win.show();
    if !locked {
        let _ = win.set_focus();
    }
    let _ = app.emit("overlay-visibility", true);
    let _ = app.emit("overlay-locked", locked);
    Ok(())
}

/// Hide the overlay (the window stays alive for an instant reopen) and remember its bounds.
pub fn close(app: &AppHandle) {
    save_bounds(app);
    if let Some(w) = app.get_webview_window(LABEL) {
        let _ = w.hide();
    }
    let _ = app.emit("overlay-visibility", false);
}

/// Tray, hotkey and command-bar behaviour: hidden -> open, visible+locked -> unlock, visible and
/// interactive -> close. One entry point so those three can never disagree.
pub fn toggle(app: &AppHandle) -> Result<(), String> {
    let Some(w) = app.get_webview_window(LABEL) else {
        return open(app);
    };
    let visible = w.is_visible().unwrap_or(false);
    if !visible {
        return open(app);
    }
    if is_locked() {
        return set_locked(app, false);
    }
    close(app);
    Ok(())
}

/// Flip click-through mode. Emits `overlay-locked` so both windows can repaint their controls.
pub fn set_locked(app: &AppHandle, locked: bool) -> Result<(), String> {
    LOCKED.store(locked, Ordering::Relaxed);
    if let Some(w) = app.get_webview_window(LABEL) {
        w.set_ignore_cursor_events(locked).map_err(|e| e.to_string())?;
    }
    let _ = app.emit("overlay-locked", locked);
    Ok(())
}

pub fn state(app: &AppHandle) -> OverlayState {
    let win = app.get_webview_window(LABEL);
    let exists = win.is_some();
    let visible = win.as_ref().is_some_and(|w| w.is_visible().unwrap_or(false));
    let bounds = win.as_ref().and_then(current_rect);
    OverlayState { exists, visible, locked: is_locked(), bounds }
}

/// Move the overlay back to its default spot (bottom-centre of the primary display) and forget
/// the saved bounds. Main thread only, for the same reason as [`open`].
pub fn reset_position(app: &AppHandle) -> Result<(), String> {
    let Some(win) = app.get_webview_window(LABEL) else {
        if let Some(state) = app.try_state::<Arc<AppState>>() {
            state.db.delete_setting(BOUNDS_KEY);
        }
        return Ok(());
    };
    let monitors = monitor_rects(&win);
    let scale = win.scale_factor().unwrap_or(1.0);
    let (w, h) = physical_size(DEFAULT_SIZE, scale);
    let work = win
        .primary_monitor()
        .ok()
        .flatten()
        .map(|m| rect_of(m.work_area().position, m.work_area().size))
        .or_else(|| monitors.first().copied())
        .unwrap_or(default_display());
    let placed =
        clamp_to_monitors(default_bounds(work, w, h, (MARGIN * scale).round() as i32), &monitors);
    apply_rect(&win, placed)?;
    if let Some(state) = app.try_state::<Arc<AppState>>() {
        state.db.set_setting(BOUNDS_KEY, &format_bounds(placed));
    }
    Ok(())
}

/// Save where and how big the overlay currently is. No-op while it has no window or is hidden
/// (a hidden window keeps whatever [`close`] already wrote). Also called from `RunEvent::Exit`.
pub fn save_bounds(app: &AppHandle) {
    let Some(w) = app.get_webview_window(LABEL) else { return };
    if !w.is_visible().unwrap_or(true) {
        return;
    }
    if let (Some(rect), Some(state)) = (current_rect(&w), app.try_state::<Arc<AppState>>()) {
        state.db.set_setting(BOUNDS_KEY, &format_bounds(rect));
    }
}

fn current_rect(w: &WebviewWindow) -> Option<Rect> {
    let p = w.outer_position().ok()?;
    let s = w.inner_size().ok()?;
    Some(Rect { x: p.x, y: p.y, w: s.width, h: s.height })
}

fn place_new(app: &AppHandle, win: &WebviewWindow) {
    let monitors = monitor_rects(win);
    let saved = app
        .try_state::<Arc<AppState>>()
        .and_then(|s| s.db.get_setting(BOUNDS_KEY))
        .and_then(|v| parse_bounds(&v));
    let placed = match saved {
        Some(b) => clamp_to_monitors(b, &monitors),
        None => {
            let scale = win.scale_factor().unwrap_or(1.0);
            let (w, h) = physical_size(DEFAULT_SIZE, scale);
            let work = win
                .primary_monitor()
                .ok()
                .flatten()
                .map(|m| {
                    let area = m.work_area();
                    rect_of(area.position, area.size)
                })
                .or_else(|| monitors.first().copied())
                .unwrap_or(default_display());
            clamp_to_monitors(
                default_bounds(work, w, h, (MARGIN * scale).round() as i32),
                &monitors,
            )
        }
    };
    let _ = apply_rect(win, placed);
}

fn apply_rect(win: &WebviewWindow, r: Rect) -> Result<(), String> {
    win.set_size(PhysicalSize::new(r.w, r.h)).map_err(|e| e.to_string())?;
    // A no-op on Wayland, where the compositor owns the position.
    let _ = win.set_position(PhysicalPosition::new(r.x, r.y));
    Ok(())
}

fn rect_of(position: PhysicalPosition<i32>, size: PhysicalSize<u32>) -> Rect {
    Rect { x: position.x, y: position.y, w: size.width, h: size.height }
}

fn monitor_rects(win: &WebviewWindow) -> Vec<Rect> {
    win.available_monitors()
        .map(|ms| {
            ms.iter()
                .map(|m| {
                    let area = m.work_area();
                    rect_of(area.position, area.size)
                })
                .collect()
        })
        .unwrap_or_default()
}

fn physical_size(logical: (f64, f64), scale: f64) -> (u32, u32) {
    ((logical.0 * scale).round() as u32, (logical.1 * scale).round() as u32)
}

fn default_display() -> Rect {
    Rect { x: 0, y: 0, w: 1920, h: 1080 }
}

/// `"x,y,w,h"` in physical pixels.
pub fn parse_bounds(s: &str) -> Option<Rect> {
    let mut it = s.split(',');
    let x = it.next()?.trim().parse().ok()?;
    let y = it.next()?.trim().parse().ok()?;
    let w = it.next()?.trim().parse().ok()?;
    let h = it.next()?.trim().parse().ok()?;
    if it.next().is_some() || w == 0 || h == 0 {
        return None;
    }
    Some(Rect { x, y, w, h })
}

pub fn format_bounds(r: Rect) -> String {
    format!("{},{},{},{}", r.x, r.y, r.w, r.h)
}

/// First-open position: bottom-centre of the work area, `margin` physical pixels above its edge.
pub fn default_bounds(work: Rect, w: u32, h: u32, margin: i32) -> Rect {
    let w = w.min(work.w.max(1));
    let h = h.min(work.h.max(1));
    let x = work.x + (work.w.saturating_sub(w)) as i32 / 2;
    let y = (work.y + work.h as i32 - h as i32 - margin).max(work.y);
    Rect { x, y, w, h }
}

/// Keep a saved rectangle usable after a monitor layout change. The middle decides which display
/// the overlay belongs to (a corner may only be an invisible edge); if no display holds it, the
/// nearest one does and the overlay is re-centred there. Too large for its display, it shrinks to
/// fit. When the middle is already on a display and the size fits, it is left exactly as it was.
pub fn clamp_to_monitors(b: Rect, monitors: &[Rect]) -> Rect {
    let Some(first) = monitors.first() else { return b };
    let cx = b.x + b.w as i32 / 2;
    let cy = b.y + b.h as i32 / 2;
    let mut best = *first;
    let mut best_d = i64::MAX;
    let mut inside = false;
    for m in monitors {
        let right = m.x + m.w as i32;
        let bottom = m.y + m.h as i32;
        let dx = if cx < m.x {
            m.x - cx
        } else if cx >= right {
            cx - (right - 1)
        } else {
            0
        };
        let dy = if cy < m.y {
            m.y - cy
        } else if cy >= bottom {
            cy - (bottom - 1)
        } else {
            0
        };
        let d = dx as i64 * dx as i64 + dy as i64 * dy as i64;
        if d == 0 {
            inside = true;
            best = *m;
            break;
        }
        if d < best_d {
            best_d = d;
            best = *m;
        }
    }
    if inside && b.w <= best.w && b.h <= best.h {
        return b;
    }
    let w = b.w.min(best.w);
    let h = b.h.min(best.h);
    let max_x = best.x + (best.w - w) as i32;
    let max_y = best.y + (best.h - h) as i32;
    let x = (cx - w as i32 / 2).clamp(best.x, max_x.max(best.x));
    let y = (cy - h as i32 / 2).clamp(best.y, max_y.max(best.y));
    Rect { x, y, w, h }
}

#[cfg(test)]
mod tests {
    use super::{clamp_to_monitors, default_bounds, format_bounds, parse_bounds, Rect};

    fn r(x: i32, y: i32, w: u32, h: u32) -> Rect {
        Rect { x, y, w, h }
    }

    #[test]
    fn bounds_round_trip() {
        assert_eq!(parse_bounds("120,64,760,160"), Some(r(120, 64, 760, 160)));
        assert_eq!(parse_bounds("-1800,-200,760,160"), Some(r(-1800, -200, 760, 160)));
        assert_eq!(parse_bounds("1,2,3"), None);
        assert_eq!(parse_bounds("1,2,3,4,5"), None);
        assert_eq!(parse_bounds("1,2,0,4"), None);
        assert_eq!(parse_bounds("garbage"), None);
        assert_eq!(format_bounds(r(-4, 8, 900, 120)), "-4,8,900,120");
        assert_eq!(parse_bounds(&format_bounds(r(10, 20, 760, 160))), Some(r(10, 20, 760, 160)));
    }

    #[test]
    fn default_sits_bottom_centre() {
        let work = r(0, 0, 1920, 1032);
        let b = default_bounds(work, 760, 160, 56);
        assert_eq!(b, r(580, 816, 760, 160));
        // A second display left of the primary: negative origin.
        let left = r(-1920, 40, 1920, 1040);
        assert_eq!(default_bounds(left, 760, 160, 56), r(-1340, 864, 760, 160));
        // Too big for the display: clamped to it.
        assert_eq!(default_bounds(r(0, 0, 600, 300), 760, 160, 56), r(0, 84, 600, 160));
    }

    #[test]
    fn saved_spot_on_a_connected_display_is_untouched() {
        let primary = r(0, 0, 1920, 1032);
        let left = r(-1920, 0, 1920, 1032);
        let b = r(-900, 800, 760, 160);
        assert_eq!(clamp_to_monitors(b, &[primary, left]), b);
    }

    #[test]
    fn disconnected_display_moves_to_the_nearest_one() {
        let primary = r(0, 0, 1920, 1032);
        let right = r(1920, 0, 2560, 1400);
        // Saved on the right-hand display, which is now unplugged: lands on the primary, centred
        // on its middle, inside the work area.
        let gone = r(2400, 1000, 760, 160);
        let got = clamp_to_monitors(gone, &[primary]);
        assert_eq!(got.w, 760);
        assert_eq!(got.h, 160);
        assert!(got.x >= primary.x && got.x + got.w as i32 <= primary.x + primary.w as i32);
        assert!(got.y >= primary.y && got.y + got.h as i32 <= primary.y + primary.h as i32);
        // With both connected, the same rectangle stays where it was.
        assert_eq!(clamp_to_monitors(gone, &[primary, right]), gone);
    }

    #[test]
    fn oversized_overlay_shrinks_onto_its_display() {
        let small = r(0, 0, 800, 600);
        let b = r(100, 50, 1200, 900);
        let got = clamp_to_monitors(b, &[small]);
        assert_eq!(got, r(0, 0, 800, 600));
        // No monitors at all: safe fallback.
        assert_eq!(clamp_to_monitors(b, &[]), b);
    }
}
