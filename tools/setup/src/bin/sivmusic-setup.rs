#![windows_subsystem = "windows"]

//! SivMusic Setup: branded per-user installer wizard (tao window + wry page).
//! Payloads are embedded at compile time - build via `tools/build-setup.ps1`,
//! which builds the app binary and the companion uninstaller first.
//!
//! Flags: `--install-silent` (headless install), `--uninstall` (confirm UI),
//! `--uninstall-now <dir>` (guarded cleanup worker).

use std::os::windows::process::CommandExt;
use std::path::Path;
use std::process::{Command, ExitCode};
use std::time::{Duration, Instant};

use sivmusic_setup::{
    APP_NAME, CREATE_NO_WINDOW, desktop_link, handle_uninstall, install_dir, install_html,
    make_shortcut, quiet, reg_add, spawn_uninstall_now, start_menu_link, window_icon,
    write_payload, write_payload_chunked,
};
use tao::dpi::LogicalSize;
use tao::event::{Event, WindowEvent};
use tao::event_loop::{ControlFlow, EventLoopBuilder};
use tao::window::WindowBuilder;
use wry::WebViewBuilder;

const PAYLOAD_MAIN: &[u8] = include_bytes!("../../../../target/release/sivmusic-app.exe");
const PAYLOAD_MPV: &[u8] = include_bytes!("../../../../src-tauri/libmpv-2.dll");
const PAYLOAD_MSVCP140: &[u8] = include_bytes!("../../../../src-tauri/vcruntime/msvcp140.dll");
const PAYLOAD_MSVCP140_1: &[u8] = include_bytes!("../../../../src-tauri/vcruntime/msvcp140_1.dll");
const PAYLOAD_VCRUNTIME140: &[u8] =
    include_bytes!("../../../../src-tauri/vcruntime/vcruntime140.dll");
const PAYLOAD_VCRUNTIME140_1: &[u8] =
    include_bytes!("../../../../src-tauri/vcruntime/vcruntime140_1.dll");
const PAYLOAD_UNINSTALL: &[u8] = include_bytes!("../../target/release/sivmusic-uninstall.exe");
const PAYLOAD_LICENSE: &[u8] = include_bytes!("../../../../LICENSE");
const PAYLOAD_NOTICE: &[u8] = include_bytes!("../../../../NOTICE");
const PAYLOAD_THIRD_PARTY: &[u8] = include_bytes!("../../../../THIRD-PARTY-NOTICES.md");
const WEBVIEW2_BOOTSTRAPPER: &[u8] = include_bytes!("../../assets/MicrosoftEdgeWebview2Setup.exe");

const WEBVIEW2_CLIENT: &str = "{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}";

mod win32 {
    use std::ffi::c_void;

    pub type Hwnd = *mut c_void;

    #[link(name = "user32")]
    unsafe extern "system" {
        pub fn MessageBoxW(hwnd: Hwnd, text: *const u16, caption: *const u16, utype: u32) -> i32;
    }

    pub const MB_OK: u32 = 0x0;
    pub const MB_YESNO: u32 = 0x4;
    pub const MB_ICONERROR: u32 = 0x10;
    pub const MB_ICONQUESTION: u32 = 0x20;
    pub const MB_SETFOREGROUND: u32 = 0x1_0000;
    pub const IDYES: i32 = 6;

    fn wide(s: &str) -> Vec<u16> {
        s.encode_utf16().chain(std::iter::once(0)).collect()
    }

    pub fn message_box(text: &str, caption: &str, flags: u32) -> i32 {
        let text = wide(text);
        let caption = wide(caption);
        // SAFETY: both UTF-16 buffers are NUL-terminated and outlive the call;
        // a null owner opens the dialog without a parent window.
        unsafe {
            MessageBoxW(
                std::ptr::null_mut(),
                text.as_ptr(),
                caption.as_ptr(),
                flags | MB_SETFOREGROUND,
            )
        }
    }
}

enum UserEvent {
    Ipc(String),
    Progress(u32, String),
    InstallDone(Result<(), String>),
}

fn main() -> ExitCode {
    let args: Vec<String> = std::env::args().skip(1).collect();
    if let Some(code) = handle_uninstall(&args) {
        return code;
    }
    if args.iter().any(|a| a == "--install-silent") {
        let dir = install_dir();
        return match do_install(&dir, &|_, _| {}) {
            Ok(()) => ExitCode::SUCCESS,
            Err(error) => {
                let log = std::env::temp_dir().join("sivmusic-setup-error.log");
                let _ = std::fs::write(&log, format!("{error}\n"));
                ExitCode::FAILURE
            }
        };
    }
    match run_install_ui() {
        Ok(()) => ExitCode::SUCCESS,
        Err(_) => ExitCode::FAILURE,
    }
}

fn webview2_keys() -> [String; 3] {
    [
        format!(r"HKLM\SOFTWARE\WOW6432Node\Microsoft\EdgeUpdate\Clients\{WEBVIEW2_CLIENT}"),
        format!(r"HKLM\SOFTWARE\Microsoft\EdgeUpdate\Clients\{WEBVIEW2_CLIENT}"),
        format!(r"HKCU\Software\Microsoft\EdgeUpdate\Clients\{WEBVIEW2_CLIENT}"),
    ]
}

fn reg_pv_installed(key: &str) -> bool {
    let output = Command::new("reg")
        .args(["query", key, "/v", "pv"])
        .creation_flags(CREATE_NO_WINDOW)
        .output();
    match output {
        Ok(out) if out.status.success() => {
            let text = String::from_utf8_lossy(&out.stdout);
            // Output row: "    pv    REG_SZ    123.0.1234.56"
            text.lines().any(|line| {
                let mut parts = line.split_whitespace();
                if parts.next() != Some("pv") {
                    return false;
                }
                let _kind = parts.next();
                parts.next().is_some_and(|version| !version.is_empty() && version != "0.0.0.0")
            })
        }
        _ => false,
    }
}

fn webview2_installed() -> bool {
    webview2_keys().iter().any(|key| reg_pv_installed(key))
}

fn wait_for_webview2(timeout: Duration) -> bool {
    let start = Instant::now();
    loop {
        if webview2_installed() {
            return true;
        }
        if start.elapsed() >= timeout {
            return false;
        }
        std::thread::sleep(Duration::from_millis(400));
    }
}

fn install_webview2_runtime() -> Result<(), String> {
    let dir = std::env::temp_dir().join(format!("sivmusic-webview2-{}", std::process::id()));
    std::fs::create_dir_all(&dir)
        .map_err(|e| format!("could not prepare the WebView2 installer: {e}"))?;
    let exe = dir.join("MicrosoftEdgeWebview2Setup.exe");
    std::fs::write(&exe, WEBVIEW2_BOOTSTRAPPER)
        .map_err(|e| format!("could not write the WebView2 installer: {e}"))?;
    let status = quiet(Command::new(&exe).args(["/silent", "/install"])).status();
    let _ = std::fs::remove_dir_all(&dir);
    match status {
        Ok(s) if s.success() => Ok(()),
        Ok(s) => Err(format!(
            "the Microsoft Edge WebView2 Runtime installer exited with {}.",
            s.code().map(|c| c.to_string()).unwrap_or_else(|| "no exit code".to_string())
        )),
        Err(e) => {
            Err(format!("could not start the Microsoft Edge WebView2 Runtime installer: {e}"))
        }
    }
}

/// The wizard window itself needs WebView2, so this runs before tao/wry start
/// and falls back to a native message box if the runtime is missing.
fn ensure_webview2_interactive() -> Result<(), String> {
    if webview2_installed() {
        return Ok(());
    }
    let answer = win32::message_box(
        "SivMusic Setup needs the Microsoft Edge WebView2 Runtime to show its window.\n\nInstall it now? This needs an internet connection and may ask for administrator permission. Windows 11 and up-to-date Windows 10 usually include it already.",
        "SivMusic Setup",
        win32::MB_YESNO | win32::MB_ICONQUESTION,
    );
    if answer != win32::IDYES {
        return Err("Microsoft Edge WebView2 Runtime is required to run SivMusic Setup.".into());
    }
    let installed = install_webview2_runtime().and_then(|()| {
        if wait_for_webview2(Duration::from_secs(20)) {
            Ok(())
        } else {
            Err("the installer finished but the runtime was not found in the registry.".to_string())
        }
    });
    if let Err(error) = installed {
        win32::message_box(
            &format!(
                "The Microsoft Edge WebView2 Runtime could not be installed.\n\n{error}\n\nInstall it manually from https://developer.microsoft.com/microsoft-edge/webview2/ and run SivMusic Setup again."
            ),
            "SivMusic Setup",
            win32::MB_OK | win32::MB_ICONERROR,
        );
        return Err(error);
    }
    Ok(())
}

fn copy_with_progress(
    dir: &Path,
    name: &str,
    label: &str,
    bytes: &[u8],
    base: u32,
    span: u32,
    progress: &dyn Fn(u32, &str),
) -> Result<(), String> {
    let total = bytes.len().max(1) as u64;
    let mut done: u64 = 0;
    let mut last = base;
    progress(base, label);
    write_payload_chunked(dir, name, bytes, &mut |n| {
        done += n as u64;
        let pct = base + ((done * span as u64) / total) as u32;
        if pct > last {
            last = pct;
            progress(pct.min(base + span), label);
        }
    })
}

fn do_install(dir: &Path, progress: &dyn Fn(u32, &str)) -> Result<(), String> {
    std::fs::create_dir_all(dir)
        .map_err(|e| format!("could not create the install folder: {e}"))?;
    progress(4, "Preparing\u{2026}");
    progress(6, "Checking Microsoft Edge WebView2 Runtime\u{2026}");
    if !webview2_installed() {
        progress(8, "Installing Microsoft Edge WebView2 Runtime\u{2026}");
        install_webview2_runtime()?;
        if !wait_for_webview2(Duration::from_secs(20)) {
            return Err("Microsoft Edge WebView2 Runtime did not finish installing. Install it from https://developer.microsoft.com/microsoft-edge/webview2/ and run SivMusic Setup again.".into());
        }
    }
    progress(24, "Copying SivMusic\u{2026}");
    copy_with_progress(
        dir,
        "SivMusic.exe",
        "Copying SivMusic\u{2026}",
        PAYLOAD_MAIN,
        24,
        24,
        progress,
    )?;
    copy_with_progress(
        dir,
        "libmpv-2.dll",
        "Copying the libmpv playback engine\u{2026}",
        PAYLOAD_MPV,
        48,
        28,
        progress,
    )?;
    progress(76, "Copying the Microsoft Visual C++ runtime\u{2026}");
    let vc_dir = dir.join("vcruntime");
    std::fs::create_dir_all(&vc_dir)
        .map_err(|e| format!("could not create vcruntime folder: {e}"))?;
    write_payload(&vc_dir, "msvcp140.dll", PAYLOAD_MSVCP140)?;
    write_payload(&vc_dir, "msvcp140_1.dll", PAYLOAD_MSVCP140_1)?;
    write_payload(&vc_dir, "vcruntime140.dll", PAYLOAD_VCRUNTIME140)?;
    write_payload(&vc_dir, "vcruntime140_1.dll", PAYLOAD_VCRUNTIME140_1)?;
    progress(86, "Writing licenses and notices\u{2026}");
    write_payload(dir, "LICENSE", PAYLOAD_LICENSE)?;
    write_payload(dir, "NOTICE", PAYLOAD_NOTICE)?;
    write_payload(dir, "THIRD-PARTY-NOTICES.md", PAYLOAD_THIRD_PARTY)?;
    write_payload(dir, "sivmusic-uninstall.exe", PAYLOAD_UNINSTALL)?;
    progress(90, "Creating shortcuts\u{2026}");
    let exe = dir.join("SivMusic.exe");
    if let Some(link) = start_menu_link() {
        make_shortcut(&link, &exe, dir)?;
    }
    if let Some(link) = desktop_link() {
        make_shortcut(&link, &exe, dir)?;
    }
    progress(95, "Registering SivMusic\u{2026}");
    reg_add("DisplayName", APP_NAME)?;
    reg_add("DisplayVersion", env!("CARGO_PKG_VERSION"))?;
    reg_add("Publisher", APP_NAME)?;
    reg_add("InstallLocation", &dir.display().to_string())?;
    reg_add("DisplayIcon", &format!("{},0", exe.display()))?;
    reg_add(
        "UninstallString",
        &format!("\"{}\" --uninstall", dir.join("sivmusic-uninstall.exe").display()),
    )?;
    progress(100, "Finishing\u{2026}");
    Ok(())
}

fn js_str(s: &str) -> String {
    serde_json::to_string(s).unwrap_or_else(|_| "\"\"".to_string())
}

fn run_install_ui() -> Result<(), String> {
    ensure_webview2_interactive()?;
    let mut builder = EventLoopBuilder::<UserEvent>::with_user_event();
    let event_loop = builder.build();
    let proxy = event_loop.create_proxy();
    let dir = install_dir();
    let window = WindowBuilder::new()
        .with_title("SivMusic Setup")
        .with_inner_size(LogicalSize::new(560.0, 680.0))
        .with_resizable(false)
        .with_window_icon(window_icon())
        .build(&event_loop)
        .map_err(|e| e.to_string())?;
    let html = install_html(&dir);
    let ipc_proxy = proxy.clone();
    let webview = WebViewBuilder::new()
        .with_html(html)
        .with_ipc_handler(move |req| {
            let _ = ipc_proxy.send_event(UserEvent::Ipc(req.body().clone()));
        })
        .build(&window)
        .map_err(|e| e.to_string())?;
    let dir2 = dir.clone();
    event_loop.run(move |event, _target, control_flow| {
        *control_flow = ControlFlow::Wait;
        match event {
            Event::WindowEvent { event: WindowEvent::CloseRequested, .. } => {
                *control_flow = ControlFlow::Exit
            }
            Event::UserEvent(UserEvent::Ipc(msg)) => match msg.as_str() {
                "install" => {
                    let thread_proxy = proxy.clone();
                    let thread_dir = dir2.clone();
                    std::thread::spawn(move || {
                        let result = do_install(&thread_dir, &|pct, label| {
                            let _ = thread_proxy
                                .send_event(UserEvent::Progress(pct, label.to_string()));
                        });
                        let _ = thread_proxy.send_event(UserEvent::InstallDone(result));
                    });
                }
                "launch" => {
                    let exe = dir2.join("SivMusic.exe");
                    let _ = quiet(Command::new(&exe).current_dir(&dir2)).spawn();
                    *control_flow = ControlFlow::Exit;
                }
                "uninstall" => {
                    if let Err(e) = spawn_uninstall_now(&dir2) {
                        eprintln!("{e}");
                    }
                    *control_flow = ControlFlow::Exit;
                }
                "close" => *control_flow = ControlFlow::Exit,
                _ => {}
            },
            Event::UserEvent(UserEvent::Progress(pct, label)) => {
                let script = format!("sivProgress({pct},{});", js_str(&label));
                let _ = webview.evaluate_script(&script);
            }
            Event::UserEvent(UserEvent::InstallDone(result)) => match result {
                Ok(()) => {
                    let _ = webview.evaluate_script("sivShow('page-done');");
                }
                Err(error) => {
                    let script = format!("sivError({});", js_str(&error));
                    let _ = webview.evaluate_script(&script);
                }
            },
            _ => {}
        }
    })
}
