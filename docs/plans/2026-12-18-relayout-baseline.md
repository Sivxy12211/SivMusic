# SivMusic V2 Relayout Baseline

Recorded: 2026-12-18
Branch: `main`
HEAD: `e46db5a release: SivMusic v1.0.0 with gradient S brand and Windows installers`

## Workspace state (`git status --short`)

```text
 M crates/innertube/src/transport.rs
 M crates/karaoke/examples/separate.rs
 M crates/karaoke/src/mdx.rs
 M crates/karaoke/src/pipeline.rs
 M crates/karaoke/src/stft.rs
 M crates/player/src/lib.rs
 M crates/player/src/transition_tests.rs
 M crates/player/src/video.rs
 M src-tauri/src/appicon.rs
 M src-tauri/src/auto_backup.rs
 M src-tauri/src/backup.rs
 M src-tauri/src/cipher/config.rs
 M src-tauri/src/commands.rs
 M src-tauri/src/db.rs
 M src-tauri/src/devicelink/sync.rs
 M src-tauri/src/diagnostics.rs
 M src-tauri/src/discord.rs
 M src-tauri/src/import.rs
 M src-tauri/src/lib.rs
 M src-tauri/src/listentogether/mod.rs
 M src-tauri/src/local.rs
 M src-tauri/src/lyrics.rs
 M src-tauri/src/m3u.rs
 M src-tauri/src/media.rs
 M src-tauri/src/offline.rs
 M src-tauri/src/overlay.rs
 M src-tauri/src/providers.rs
 M src-tauri/src/romanize.rs
 M src-tauri/src/session.rs
 M src-tauri/src/smart.rs
 M src-tauri/src/spotify_sync.rs
 M src-tauri/src/state.rs
 M src-tauri/src/stats.rs
 M src-tauri/src/webhealth.rs
 M ui/src/lib/components/PlayerBar.svelte
 M ui/src/routes/layout.css
?? .opencode/
?? AGENTS.md
?? docs/V2-EXECUTION-STATUS.md
?? docs/plans/
?? docs/specs/2026-12-18-relayout-design.md
```

All pre-existing modifications are preserved; no commits or pushes are made during this plan.

## Frontend gates

`cd ui; pnpm check` -> `svelte-check found 0 errors and 0 warnings`

`cd ui; pnpm test` -> `42/42 self-checks passed`

## Memory baseline (old binary, already captured on this build)

- Home (warmed, clean): 169.4 MB private working set / 394.7 MB private commit.
- Paused: ~286 MB private working set / ~544 MB private commit.
- Debug build: ~340.5 MB private working set.
- Frame pacing: 165 Hz, 0 frames > 16.7 ms.
- Karaoke/ONNX: not measured at baseline; measure separately when active.

Re-measure before/after numbers in Task 15 only when a pre-relayout `ui/build` is still available; otherwise cite these values.
