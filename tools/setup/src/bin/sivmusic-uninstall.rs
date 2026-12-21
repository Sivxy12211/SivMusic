#![windows_subsystem = "windows"]

//! Small companion uninstaller installed as `sivmusic-uninstall.exe`.
//! `--uninstall` opens the confirmation window; `--uninstall-now <dir>` is the
//! guarded headless cleanup worker spawned from a temp copy by that window.

use std::path::Path;
use std::process::ExitCode;

use sivmusic_setup::{handle_uninstall, is_install_dir, spawn_uninstall_now};

fn main() -> ExitCode {
    let mut args: Vec<String> = std::env::args().skip(1).collect();
    if !args.iter().any(|a| a == "--uninstall" || a == "--uninstall-now") {
        args.push("--uninstall".to_string());
    }
    // `--uninstall-now` deletes the install folder; a copy running from inside
    // that folder would lock itself, so hand off to the temp-copy worker.
    if let Some(pos) = args.iter().position(|a| a == "--uninstall-now")
        && let Some(dir) = args.get(pos + 1)
        && is_install_dir(Path::new(dir))
    {
        let dir_canon = std::fs::canonicalize(dir).ok();
        let me_canon = std::env::current_exe().ok().and_then(|me| std::fs::canonicalize(me).ok());
        if let (Some(dir_canon), Some(me_canon)) = (dir_canon, me_canon)
            && me_canon.starts_with(&dir_canon)
        {
            if let Err(e) = spawn_uninstall_now(Path::new(dir)) {
                eprintln!("{e}");
                return ExitCode::FAILURE;
            }
            return ExitCode::SUCCESS;
        }
    }
    handle_uninstall(&args).unwrap_or(ExitCode::SUCCESS)
}
