//! Shared helpers for SivMusic Setup and the `sivmusic-uninstall` companion:
//! install paths, shortcuts, registry entries, atomic payload writes and the
//! uninstall confirmation window.

use std::io::Write;
use std::path::{Path, PathBuf};
use std::process::{Command, ExitCode, Stdio};
use std::time::Duration;

use tao::dpi::LogicalSize;
use tao::event::{Event, WindowEvent};
use tao::event_loop::{ControlFlow, EventLoopBuilder};
use tao::window::WindowBuilder;
use wry::WebViewBuilder;

#[cfg(windows)]
use std::os::windows::process::CommandExt;

#[cfg(windows)]
pub const CREATE_NO_WINDOW: u32 = 0x0800_0000;

pub const APP_NAME: &str = "SivMusic";
pub const UNINSTALL_KEY: &str =
    r"HKCU\Software\Microsoft\Windows\CurrentVersion\Uninstall\SivMusic";
pub const WORDMARK_PNG: &[u8] = include_bytes!("../../../assets/sivmusic-wordmark.png");
pub const LOGO_RGBA: &[u8] = include_bytes!("../assets/logo-64.rgba");

/// `%LOCALAPPDATA%\Programs\SivMusic`, or a temp fallback when the variable is missing.
pub fn install_dir() -> PathBuf {
    if let Some(local) = std::env::var_os("LOCALAPPDATA")
        && !local.is_empty()
    {
        return PathBuf::from(local).join("Programs").join(APP_NAME);
    }
    std::env::temp_dir().join(APP_NAME)
}

/// True only for the exact per-user install directory (canonical comparison
/// where possible, lexical otherwise).
pub fn is_install_dir(dir: &Path) -> bool {
    let expected = install_dir();
    match (std::fs::canonicalize(dir), std::fs::canonicalize(&expected)) {
        (Ok(actual), Ok(want)) => actual == want,
        _ => dir == expected.as_path(),
    }
}

pub fn start_menu_link() -> Option<PathBuf> {
    let appdata = std::env::var_os("APPDATA")?;
    Some(
        PathBuf::from(appdata)
            .join("Microsoft")
            .join("Windows")
            .join("Start Menu")
            .join("Programs")
            .join("SivMusic.lnk"),
    )
}

pub fn desktop_link() -> Option<PathBuf> {
    let profile = std::env::var_os("USERPROFILE")?;
    Some(PathBuf::from(profile).join("Desktop").join("SivMusic.lnk"))
}

/// Hides the console window of helper processes (reg, powershell, the app).
pub fn quiet(cmd: &mut Command) -> &mut Command {
    #[cfg(windows)]
    cmd.creation_flags(CREATE_NO_WINDOW);
    cmd.stdout(Stdio::null()).stderr(Stdio::null())
}

fn ps_escape(text: &str) -> String {
    text.replace('\'', "''")
}

pub fn make_shortcut(link: &Path, target: &Path, workdir: &Path) -> Result<(), String> {
    if let Some(parent) = link.parent() {
        std::fs::create_dir_all(parent)
            .map_err(|e| format!("could not create {}: {e}", parent.display()))?;
    }
    let script = format!(
        "$s=(New-Object -ComObject WScript.Shell).CreateShortcut('{}');\
         $s.TargetPath='{}';$s.WorkingDirectory='{}';$s.IconLocation='{},0';$s.Save()",
        ps_escape(&link.display().to_string()),
        ps_escape(&target.display().to_string()),
        ps_escape(&workdir.display().to_string()),
        ps_escape(&target.display().to_string()),
    );
    let status = quiet(Command::new("powershell").args([
        "-NoProfile",
        "-NonInteractive",
        "-Command",
        &script,
    ]))
    .status()
    .map_err(|e| format!("could not start PowerShell for {}: {e}", link.display()))?;
    if !status.success() {
        return Err(format!("could not create shortcut {}", link.display()));
    }
    if !link.is_file() {
        return Err(format!("shortcut {} was not written", link.display()));
    }
    Ok(())
}

pub fn reg_add(name: &str, value: &str) -> Result<(), String> {
    let status = quiet(Command::new("reg").args([
        "add",
        UNINSTALL_KEY,
        "/v",
        name,
        "/t",
        "REG_SZ",
        "/d",
        value,
        "/f",
    ]))
    .status()
    .map_err(|e| format!("could not start reg to write {name}: {e}"))?;
    if !status.success() {
        return Err(format!("could not write registry value {name}"));
    }
    Ok(())
}

pub fn reg_delete() -> Result<(), String> {
    let status = quiet(Command::new("reg").args(["delete", UNINSTALL_KEY, "/f"]))
        .status()
        .map_err(|e| format!("could not start reg to remove the uninstall entry: {e}"))?;
    // A missing key means it is already gone.
    if status.success() || status.code() == Some(1) {
        return Ok(());
    }
    Err(format!("could not remove the uninstall registry key (exit {:?})", status.code()))
}

pub fn write_payload(dir: &Path, name: &str, bytes: &[u8]) -> Result<(), String> {
    write_payload_chunked(dir, name, bytes, &mut |_| {})
}

/// Streams `bytes` into `dir/name` through a `.tmp` file, reporting each chunk
/// so the wizard can drive its progress bar on the large payloads. Renaming over
/// the destination fails cleanly with a readable message when the app is running.
pub fn write_payload_chunked(
    dir: &Path,
    name: &str,
    bytes: &[u8],
    on_chunk: &mut dyn FnMut(usize),
) -> Result<(), String> {
    const CHUNK: usize = 4 * 1024 * 1024;
    let tmp = dir.join(format!("{name}.tmp"));
    let dest = dir.join(name);
    let mut write = || -> std::io::Result<()> {
        let mut file = std::fs::File::create(&tmp)?;
        for chunk in bytes.chunks(CHUNK) {
            file.write_all(chunk)?;
            on_chunk(chunk.len());
        }
        file.flush()
    };
    write().map_err(|e| {
        let _ = std::fs::remove_file(&tmp);
        format!("could not write {name}: {e}")
    })?;
    std::fs::rename(&tmp, &dest).map_err(|e| {
        let _ = std::fs::remove_file(&tmp);
        format!("could not write {name} ({e}) - close {APP_NAME} and try again")
    })
}

pub fn remove_links() -> Result<(), String> {
    for link in [start_menu_link(), desktop_link()].into_iter().flatten() {
        match std::fs::remove_file(&link) {
            Ok(()) => {}
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => {}
            Err(e) => return Err(format!("could not remove shortcut {}: {e}", link.display())),
        }
    }
    Ok(())
}

/// Headless cleanup worker. Callers must gate this on `is_install_dir`.
///
/// Shortcuts and the registry entry are removed only once the install
/// directory is actually gone; a failed removal leaves them so the user can
/// retry the uninstall instead of being left with an unlisted app.
pub fn uninstall_now(dir: &Path) -> Result<(), String> {
    // A running installed app holds SivMusic.exe open, and antivirus scanners can
    // hold a freshly written exe for a few seconds. Retry for up to ~15s rather
    // than giving up on the first sharing violation.
    #[cfg(windows)]
    {
        let _ = quiet(Command::new("taskkill").args(["/IM", "SivMusic.exe", "/F"])).status();
    }
    // The UI process is exiting; give it a moment to release handles.
    std::thread::sleep(Duration::from_millis(800));
    let mut last_err = None;
    for _ in 0..30 {
        if !dir.exists() {
            break;
        }
        if let Err(e) = std::fs::remove_dir_all(dir) {
            last_err = Some(e);
        }
        if !dir.exists() {
            break;
        }
        std::thread::sleep(Duration::from_millis(500));
    }
    if dir.exists() {
        let detail = last_err.map(|e| format!(": {e}")).unwrap_or_default();
        return Err(format!(
            "could not remove {} - close {APP_NAME} and try again{detail}",
            dir.display()
        ));
    }
    remove_links()?;
    reg_delete()?;
    if let Ok(me) = std::env::current_exe() {
        let _ = std::fs::remove_file(&me);
        // Windows keeps a running image locked, so hand the leftover temp copy to
        // a detached shell that deletes it a second after this process exits. The
        // path travels in the environment so cmd never parses it as syntax.
        if me.exists() {
            let _ = quiet(
                Command::new("cmd")
                    .env("SIVMUSIC_SELF", &me)
                    .args(["/C", "ping -n 2 127.0.0.1 >nul & del /q /f \"%SIVMUSIC_SELF%\""]),
            )
            .spawn();
        }
    }
    Ok(())
}

/// Copies the current exe to a temp path and runs it detached as the cleanup
/// worker, so the running UI (and the installed copy inside `dir`) can exit.
pub fn spawn_uninstall_now(dir: &Path) -> Result<(), String> {
    let tmp = std::env::temp_dir().join(format!("sivmusic-uninstall-{}.exe", std::process::id()));
    let me =
        std::env::current_exe().map_err(|e| format!("could not locate the uninstaller: {e}"))?;
    std::fs::copy(&me, &tmp).map_err(|e| format!("could not stage the uninstaller: {e}"))?;
    let spawned = quiet(Command::new(&tmp).arg("--uninstall-now").arg(dir)).spawn();
    if let Err(e) = spawned {
        let _ = std::fs::remove_file(&tmp);
        return Err(format!("could not start the uninstaller: {e}"));
    }
    Ok(())
}

/// Handles `--uninstall-now <dir>` (guarded cleanup worker) and `--uninstall`
/// (confirmation UI). Returns `None` when the arguments are not uninstall args.
pub fn handle_uninstall(args: &[String]) -> Option<ExitCode> {
    if let Some(pos) = args.iter().position(|a| a == "--uninstall-now") {
        // Guard: this headless mode recursively deletes a directory, so it must
        // refuse anything but the real per-user install dir.
        let Some(dir) = args.get(pos + 1).filter(|d| is_install_dir(Path::new(d))) else {
            return Some(ExitCode::FAILURE);
        };
        return Some(match uninstall_now(Path::new(dir)) {
            Ok(()) => ExitCode::SUCCESS,
            Err(_) => ExitCode::FAILURE,
        });
    }
    if args.iter().any(|a| a == "--uninstall") {
        return Some(match run_uninstall_ui() {
            Ok(()) => ExitCode::SUCCESS,
            Err(_) => ExitCode::FAILURE,
        });
    }
    None
}

fn b64(data: &[u8]) -> String {
    const TABLE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity(data.len().div_ceil(3) * 4);
    for chunk in data.chunks(3) {
        let b0 = u32::from(chunk[0]);
        let b1 = u32::from(*chunk.get(1).unwrap_or(&0));
        let b2 = u32::from(*chunk.get(2).unwrap_or(&0));
        let n = (b0 << 16) | (b1 << 8) | b2;
        out.push(TABLE[(n >> 18) as usize & 63] as char);
        out.push(TABLE[(n >> 12) as usize & 63] as char);
        out.push(if chunk.len() > 1 { TABLE[(n >> 6) as usize & 63] as char } else { '=' });
        out.push(if chunk.len() > 2 { TABLE[n as usize & 63] as char } else { '=' });
    }
    out
}

pub fn window_icon() -> Option<tao::window::Icon> {
    tao::window::Icon::from_rgba(LOGO_RGBA.to_vec(), 64, 64).ok()
}

fn html_escape(text: &str) -> String {
    text.replace('&', "&amp;").replace('<', "&lt;").replace('>', "&gt;").replace('"', "&quot;")
}

fn document(title: &str, body: &str) -> String {
    format!(
        "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"color-scheme\" content=\"dark\"><title>{title}</title>{PAGE_CSS}</head><body>{body}</body></html>"
    )
}

fn header() -> String {
    format!(
        "<img class=\"wm\" src=\"data:image/png;base64,{}\" alt=\"SivMusic\"><div class=\"tag\">Your music, without the noise.</div>",
        b64(WORDMARK_PNG)
    )
}

const PAGE_CSS: &str = r#"<style>
:root{--bg:#0a1020;--panel2:#0d1526;--border:#22314d;--text:#edf3ff;--muted:#93a4c3;--faint:#6f82a3;--teal:#58f0d8;--sky:#48c8f0;--violet:#a040f8;--grad:linear-gradient(110deg,#58f0d8 0%,#48c8f0 50%,#a040f8 100%)}
*{box-sizing:border-box}
html,body{min-height:100%;margin:0}
body{background:radial-gradient(720px 340px at 12% -8%,rgba(88,240,216,.14),transparent 62%),radial-gradient(760px 380px at 96% 108%,rgba(160,64,248,.18),transparent 62%),var(--bg);color:var(--text);font-family:'Segoe UI Variable Text','Segoe UI',system-ui,-apple-system,sans-serif;display:flex;flex-direction:column;align-items:center;justify-content:center;padding:30px 30px 26px;text-align:center;overflow:hidden;user-select:none;-webkit-user-select:none}
.wm{width:300px;max-width:84vw;height:auto;display:block;margin:0 auto 2px;pointer-events:none}
.tag{color:var(--muted);font-size:13.5px;letter-spacing:.03em;margin:4px 0 20px}
.card{width:100%;max-width:452px;background:linear-gradient(180deg,rgba(19,29,49,.92),rgba(13,21,38,.92));border:1px solid var(--border);border-radius:18px;padding:26px 26px 22px;box-shadow:0 28px 70px rgba(0,0,0,.5),inset 0 1px 0 rgba(255,255,255,.04)}
h2{font-size:22px;font-weight:650;letter-spacing:-.01em;margin:0 0 8px}
p.sub{color:var(--muted);font-size:13.5px;line-height:1.6;margin:0 auto 16px;max-width:390px}
.chips{display:flex;gap:8px;justify-content:center;flex-wrap:wrap;margin:0 0 18px}
.chip{font-size:11.5px;color:var(--muted);border:1px solid var(--border);border-radius:999px;padding:4px 11px;background:rgba(255,255,255,.02)}
.pathbox{background:var(--panel2);border:1px solid var(--border);border-radius:11px;padding:10px 14px;margin:0 0 20px;text-align:left}
.pathbox span{display:block;color:var(--faint);font-size:10.5px;text-transform:uppercase;letter-spacing:.09em;margin-bottom:4px}
.pathbox code{font-family:'Cascadia Mono',Consolas,monospace;font-size:12px;color:var(--text);word-break:break-all}
button{font-family:inherit;font-size:14.5px;font-weight:650;border-radius:999px;padding:12px 26px;border:none;cursor:pointer;transition:transform .14s ease-out,filter .14s ease-out,background-color .14s ease-out;color:var(--text)}
button:focus-visible{outline:2px solid var(--sky);outline-offset:2px}
button.primary{background:var(--grad);color:#081120;box-shadow:0 8px 26px rgba(72,200,240,.24)}
button.primary:hover{filter:brightness(1.08)}
button.primary:active{transform:scale(.97);filter:brightness(.96)}
button.danger{background:linear-gradient(110deg,#ff6b81,#e0475e);color:#1c0509;box-shadow:0 8px 24px rgba(224,71,94,.22)}
button.danger:hover{filter:brightness(1.08)}
button.danger:active{transform:scale(.97)}
button.ghost{background:transparent;color:var(--muted);border:1px solid var(--border)}
button.ghost:hover{background:rgba(255,255,255,.05);color:var(--text)}
button:disabled{opacity:.6;cursor:default;transform:none;filter:none}
.btnrow{display:flex;gap:10px;justify-content:center;margin-top:6px}
.fine{color:var(--faint);font-size:11.5px;line-height:1.55;margin-top:16px}
.progress{width:100%;height:10px;border-radius:999px;background:#0a1324;border:1px solid var(--border);overflow:hidden;margin:20px 0 14px;position:relative}
.progress .fill{height:100%;width:0%;border-radius:999px;background:var(--grad);transition:width .28s ease-out;position:relative;overflow:hidden}
.progress .fill::after{content:'';position:absolute;inset:0;background:linear-gradient(100deg,transparent 20%,rgba(255,255,255,.35) 50%,transparent 80%);transform:translateX(-100%);animation:sheen 1.6s linear infinite}
@keyframes sheen{to{transform:translateX(100%)}}
.status{display:flex;justify-content:space-between;align-items:baseline;gap:12px;text-align:left}
#working-text{color:var(--muted);font-size:13px;line-height:1.5}
#pct{color:var(--text);font-size:13px;font-weight:650;font-variant-numeric:tabular-nums}
.spinner{width:46px;height:46px;border-radius:50%;border:4px solid #22314d;border-top-color:var(--sky);border-right-color:var(--teal);animation:spin .8s linear infinite;margin:4px auto 16px}
@keyframes spin{to{transform:rotate(360deg)}}
.check{width:58px;height:58px;border-radius:50%;background:var(--grad);color:#081120;font-size:31px;font-weight:800;margin:2px auto 16px;display:flex;align-items:center;justify-content:center;box-shadow:0 10px 30px rgba(88,240,216,.22)}
.errbox{background:#26131a;border:1px solid #5c2836;color:#ffc2cc;border-radius:11px;padding:12px 15px;font-size:12.5px;line-height:1.55;margin:14px 0 18px;text-align:left;word-break:break-word}
@media (prefers-reduced-motion: reduce){button:active{transform:none}.spinner{animation:none}.progress .fill::after{animation:none}.progress .fill{transition:none}}
</style>"#;

const INSTALL_BODY: &str = r#"<main class="card">
<div id="page-install" hidden>
<h2>Install SivMusic</h2>
<p class="sub">Ad-free YouTube Music in a native desktop player, with synced lyrics and your local library side by side.</p>
<div class="chips"><span class="chip">Ad-free playback</span><span class="chip">Synced lyrics</span><span class="chip">Local files</span></div>
<div class="pathbox"><span>Install location</span><code>__DIR__</code></div>
<button id="b-install" class="primary">Install SivMusic</button>
<div class="fine">Installs for this Windows account - no administrator rights needed.<br>Ships SivMusic, libmpv and the Microsoft Visual C++ runtime. WebView2 Runtime installs automatically if missing.</div>
</div>
<div id="page-working" hidden>
<div class="spinner" aria-hidden="true"></div>
<div class="progress" role="progressbar" aria-label="Installation progress" aria-valuemin="0" aria-valuemax="100" aria-valuenow="0" id="bar-track"><div id="bar" class="fill"></div></div>
<div class="status"><span id="working-text">Preparing&#8230;</span><span id="pct">0%</span></div>
</div>
<div id="page-done" hidden>
<div class="check" aria-hidden="true">&#10003;</div>
<h2>SivMusic is installed</h2>
<p class="sub">Find SivMusic on your desktop and in the Start menu. Your music, without the noise.</p>
<div class="btnrow"><button id="b-launch" class="primary">Launch SivMusic</button><button id="b-close" class="ghost">Close</button></div>
</div>
<div id="page-error" hidden>
<h2>Something went wrong</h2>
<div class="errbox" id="errtext"></div>
<div class="btnrow"><button id="b-retry" class="primary">Try again</button><button id="b-close2" class="ghost">Close</button></div>
</div>
</main>
<script>
function sivIpc(m){try{window.ipc.postMessage(m);}catch(e){}}
function sivShow(id){['page-install','page-working','page-done','page-error'].forEach(function(p){var el=document.getElementById(p);if(el)el.hidden=(p!==id);});}
function sivError(msg){document.getElementById('errtext').textContent=msg;sivShow('page-error');}
function sivProgress(p,t){p=Math.max(0,Math.min(100,Math.round(p)));document.getElementById('bar').style.width=p+'%';document.getElementById('bar-track').setAttribute('aria-valuenow',String(p));document.getElementById('pct').textContent=p+'%';document.getElementById('working-text').textContent=t;}
function sivStart(){sivShow('page-working');sivProgress(0,'Preparing\u2026');sivIpc('install');}
document.getElementById('b-install').onclick=sivStart;
document.getElementById('b-retry').onclick=sivStart;
document.getElementById('b-launch').onclick=function(){sivIpc('launch');};
document.getElementById('b-close').onclick=function(){sivIpc('close');};
document.getElementById('b-close2').onclick=function(){sivIpc('close');};
sivShow('page-install');
</script>"#;

const UNINSTALL_BODY: &str = r#"<main class="card">
<div id="page-uninstall">
<h2>Uninstall SivMusic?</h2>
<p class="sub">This removes SivMusic and its shortcuts from this PC. Your settings, cache and listening history stay on disk.</p>
<div class="pathbox"><span>Removing from</span><code>__DIR__</code></div>
<div class="btnrow"><button id="b-uninstall" class="danger">Uninstall</button><button id="b-cancel" class="ghost">Cancel</button></div>
</div>
</main>
<script>
function sivIpc(m){try{window.ipc.postMessage(m);}catch(e){}}
var ub=document.getElementById('b-uninstall');
ub.onclick=function(){ub.disabled=true;ub.textContent='Uninstalling\u2026';sivIpc('uninstall');};
document.getElementById('b-cancel').onclick=function(){sivIpc('close');};
</script>"#;

/// Full installer wizard page. The caller reveals pages with `sivShow`.
pub fn install_html(dir: &Path) -> String {
    let body = INSTALL_BODY.replace("__DIR__", &html_escape(&dir.display().to_string()));
    document("SivMusic Setup", &format!("{}{}", header(), body))
}

/// Uninstall confirmation page.
pub fn uninstall_html(dir: &Path) -> String {
    let body = UNINSTALL_BODY.replace("__DIR__", &html_escape(&dir.display().to_string()));
    document("Uninstall SivMusic", &format!("{}{}", header(), body))
}

fn run_uninstall_ui() -> Result<(), String> {
    let mut builder = EventLoopBuilder::<String>::with_user_event();
    let event_loop = builder.build();
    let proxy = event_loop.create_proxy();
    let dir = install_dir();
    let window = WindowBuilder::new()
        .with_title("Uninstall SivMusic")
        .with_inner_size(LogicalSize::new(560.0, 560.0))
        .with_resizable(false)
        .with_window_icon(window_icon())
        .build(&event_loop)
        .map_err(|e| e.to_string())?;
    let html = uninstall_html(&dir);
    let webview = WebViewBuilder::new()
        .with_html(html)
        .with_ipc_handler(move |req| {
            let _ = proxy.send_event(req.body().clone());
        })
        .build(&window)
        .map_err(|e| e.to_string())?;
    let _ = &webview;
    event_loop.run(move |event, _target, control_flow| {
        *control_flow = ControlFlow::Wait;
        match event {
            Event::WindowEvent { event: WindowEvent::CloseRequested, .. } => {
                *control_flow = ControlFlow::Exit
            }
            Event::UserEvent(msg) => match msg.as_str() {
                "uninstall" => {
                    if let Err(e) = spawn_uninstall_now(&dir) {
                        eprintln!("{e}");
                    }
                    *control_flow = ControlFlow::Exit;
                }
                "close" => *control_flow = ControlFlow::Exit,
                _ => {}
            },
            _ => {}
        }
    })
}
