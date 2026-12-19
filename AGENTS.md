# SivMusic — Agent Instructions

SivMusic is a native desktop YouTube Music client. The workspace is a Rust workspace
(`crates/innertube`, `crates/player`, `crates/listen-protocol`, `crates/sync-server`,
`crates/karaoke`, `src-tauri`) with a Tauri 2 shell, a Svelte 5 / SvelteKit 2 / Vite 8 /
TypeScript 6 / Tailwind CSS 4 frontend in `ui/`, libmpv audio playback, SQLite via
`rusqlite`, and ONNX-based local karaoke separation.

v1.0.0 is live. Every change must keep the existing app working and keep user data safe.
This file is loaded for every OpenCode session in this project. Read it before acting.

## Prime directives (non-negotiable)

1. **Lightweightness is mandatory.** Every kilobyte, thread, allocation, and animation has
   to earn its place. Do not add a dependency, background task, cache, or visual effect
   without a measured need and a stated reason. Prefer the standard library, existing
   crates, and existing UI primitives over new packages.
2. **Performance is measured, never asserted.** Record a baseline before changing a hot
   path and report before/after numbers (latency, throughput, RSS, bundle size, CPU, frame
   time, xruns). No optimization claim without evidence.
3. **Preserve working functionality and user data.** Never break playback, lyrics, library,
   auth/session, playlists, settings, karaoke, or listen-together behavior. Database
   migrations must be additive, transactional, and non-destructive. Back up before any
   change that rewrites or drops user data.
4. **Never claim success without verification.** Run the relevant checks and show the
   actual output. If something could not be run or is still unverified, say so explicitly.
5. **One unified frontend design system.** One set of semantic design tokens, one component
   language, one visual direction. No ad-hoc hex colors, random radii, inconsistent shadows,
   or competing component libraries.
6. **Clear backend boundaries.** Tauri commands are thin adapters. Domain logic lives in the
   Rust crates; the UI never owns network, filesystem, audio, or database logic.

## Lightweightness and performance rules

- **No unnecessary dependencies.** Before adding a crate or npm package: check whether the
  workspace already solves it, check maintenance and license, check binary/bundle cost, and
  document why it is needed. No duplicate libraries for the same job.
- **Motion is part of the product.** SivMusic is an animation-rich, premium desktop player:
  navigation, artwork, playback, queue, lyrics, settings, dialogs and ambient effects are
  expected to move with intent. Motion must communicate state, hierarchy or brand, follow the
  shared `--motion-*` duration and `--ease-*` easing tokens in `layout.css`, and never run as
  an idle loop. Animate compositor-friendly properties (`transform`, `opacity`), keep
  durations short, avoid layout thrash, and honor `prefers-reduced-motion`. Never animate
  large blurred layers or add full-app `backdrop-filter` / glass. Do not remove an existing
  animation to hit a number: measure it first, optimize it, and only drop it with the
  measured evidence recorded in `docs/V2-EXECUTION-STATUS.md`.
- **Memory budget.** The warmed steady-state target is ~110 MB aggregate (Rust host plus the
  app-dedicated WebView2 processes), with ~150 MB as the normal-use ceiling. Report aggregate
  private working set and private commit; do not double-count shared pages. Karaoke/ONNX is
  measured separately and must unload when inactive. Any regression beyond the ceiling is
  reported honestly with the measured cause, never hidden.
- **No hidden background processes.** Do not spawn services, watchers, shell commands, or
  polling loops that outlive the operation that needs them. Any long-running work needs a
  clear owner, bounded concurrency, cancellation, and ordered teardown on app exit.
- **No unbounded caches, queues, buffers, or logs.** Every cache has a size limit and an
  eviction policy. Every channel is bounded. Every in-memory collection that grows with user
  activity (history, lyrics, images, thumbnails, search results, logs) has a cap. Long
  sessions must not grow RSS or leak handles/tasks.
- **No blocking work on async runtimes or UI threads.** No synchronous network, file, or
  database I/O on a Tokio worker or the Tauri main thread. Use `spawn_blocking` for blocking
  APIs, keep locks off hot paths, and never hold a lock across `.await` or callbacks.
- **No reactive update loops.** In Svelte, avoid writing state inside effects that depend on
  that state, avoid recreating objects/arrays in hot templates, derive instead of duplicating
  state, and keep subscriptions cleaned up. No `$effect` used as a substitute for `$derived`.
- **Audio thread safety is absolute.** The audio callback / mpv render path performs no
  allocations, locks, logging, filesystem access, or panicking code. Preallocate buffers,
  use bounded lock-free or channel handoff, and keep DSP numerically stable.

## Frontend rules (Svelte 5, SvelteKit, TypeScript, Vite, Tailwind)

- Use **Svelte 5 runes** (`$state`, `$derived`, `$effect`, `$props`, `$bindable`) and
  snippets. No Svelte 4 syntax (`export let`, `$:`, `<slot>`, `on:click`, stores where runes
  belong). Before creating, editing, or reviewing any `.svelte` or `.svelte.ts`/`.svelte.js`
  file, use the `svelte-code-writer` and `svelte-core-bestpractices` skills and the Svelte
  MCP tools (`list-sections`, `get-documentation`, `svelte-autofixer`) when available.
- **Strict TypeScript.** No implicit `any`, no `@ts-ignore` without a comment explaining the
  external constraint, no unsafe casts to silence errors. Prefer discriminated unions and
  typed IPC wrappers over loose objects.
- **State has one owner.** Use the project's existing state and query patterns; do not add a
  second store library or duplicate server/IPC state. Keep derived values derived.
- **Design tokens only.** Use the shared semantic tokens and existing components in
  `ui/src/lib`. New UI consumes tokens; do not hard-code colors, spacing, radii, or shadows
  outside the token definitions. Follow the existing shadcn-svelte / bits-ui / Tailwind v4
  conventions (Svelte, not React shadcn examples).
- **Accessibility baseline:** WCAG 2.2 AA. Keyboard reachable, visible focus, semantic
  landmarks, programmatic labels, correct ARIA only where needed, `role="alert"`/live regions
  for async errors, no keyboard traps, hit targets usable in a desktop window.
- **Desktop responsiveness:** layouts must hold at minimum window size, maximized, and
  typical 1280–1920 widths; no clipped controls, horizontal scroll, or overlapping text
  (including in the 26 supported languages). Test resizing, not just one viewport.
- Theme/dark mode stays on the project's existing mode watcher and CSS variables.

## Rust, Tauri, audio, and streaming rules

- **Idiomatic Rust.** `cargo fmt --all` clean, `clippy -- -D warnings` clean. Prefer `?` and
  typed errors (`thiserror` in libraries, `anyhow` at boundaries), no `unwrap()`/`expect()` in
  production paths, no panics across FFI/IPC. Borrow at internal boundaries; own at API edges.
- **No needless allocation or cloning** in hot paths (playback, decoding, lyrics timing,
  search, streaming). Reuse buffers; measure with benchmarks or profilers before and after.
- **Tauri 2 discipline.** Keep capabilities minimal and explicit; every new command is
  validated and documented. Never expose arbitrary filesystem, shell, or HTTP access to the
  frontend. Validate paths, URLs, IDs, and sizes on the Rust side. IPC payloads are typed,
  bounded, and serialized with `serde`; no secrets or raw session tokens cross to the UI or
  logs.
- **Async discipline.** Tokio tasks are bounded and cancellable; use timeouts on network
  calls, bounded channels for streaming pipelines, and structured shutdown. Never block a
  Tokio worker with synchronous I/O or CPU-heavy DSP.
- **Audio/DSP discipline.** Real-time safety on audio threads, guard against NaN/Inf and
  denormals, keep sample-rate/channel handling explicit, and verify changes with numerical
  tests, signal-level checks, and artifact listening/reporting where relevant.
- **Streaming/network resilience.** Treat InnerTube and third-party endpoints as untrusted
  and unstable inputs: timeouts, retries with backoff and jitter, response-size caps, version
  validation, and graceful degradation. Never log tokens or full signed URLs.
- **Platform code (Windows/Linux/macOS)** stays behind `#[cfg(...)]` or small platform
  modules. Windows work must keep WebView2/Tauri integration, tray/media keys, single-instance,
  and installer behavior intact.

## Data and SQLite rules

- All SQL is parameterized; never build SQL from untrusted strings. Use existing migrations
  and schema conventions; migrations run in a transaction and record a schema version.
- Migrations must be **forward-only, additive, and safe on existing user databases**: copy
  and back up before rewriting tables, avoid `DROP`/destructive rewrites without a backup,
  and make migrations idempotent where feasible.
- Add indexes for real query patterns; verify with `EXPLAIN QUERY PLAN` / the sqlite and
  sql-optimizer skills. Close statements/transactions promptly. Never block async or UI
  threads on SQLite; use the existing database access layer.
- Caches backed by SQLite need eviction/TTL and size limits. User-owned data (library,
  playlists, settings, history) is never silently deleted.

## Security rules

- No secrets, API keys, tokens, or credentials in source, fixtures, logs, or test output.
  Do not weaken Tauri capabilities, CSP, or permissions to make a test pass.
- Review every diff that touches IPC commands, file paths, process spawning, network fetches,
  deserialization, or HTML rendering. Validate and bound all untrusted input.
- Check dependency risk before adding crates/packages; run `cargo audit` and `cargo deny`
  when changing dependencies. Do not disable safety checks in CI or code.

## Verification and checks

Run what applies to the change; all of these must pass before a change is called done:

```bash
# Rust
cargo fmt --all -- --check
cargo clippy --workspace --all-targets -- -D warnings
cargo test --all
cargo nextest run --workspace          # once cargo-nextest is installed
cargo audit                            # dependency changes
cargo deny check                       # dependency changes

# Frontend
cd ui && pnpm check                    # svelte-check + TypeScript
cd ui && pnpm test                     # existing Node self-checks
cd ui && pnpm build                    # production build
```

- Run `cargo test -p sivmusic-app --lib -- --ignored --nocapture` only when touching the
  live lyrics/network paths it covers; those tests hit external APIs.
- For UI changes, run the app and verify in a real browser/webview (Playwright or
  agent-browser): keyboard flow, resize behavior, no console errors, and relevant visual states.
- Significant behavior changes need tests (Rust unit/integration or frontend checks/Vitest
  where configured). Do not mark work complete with failing, skipped, or unrun checks;
  state exactly what was and was not verified.
- `cargo tauri` is the Rust Tauri CLI in this repo (there is no `tauri` npm script in `ui/`).
  `ui/package.json` intentionally has no Prettier config; match surrounding style.

## Agents and skills

- **`siv-architect`** is the coordinating primary agent. It plans, sets boundaries, delegates
  to specialists with `subagent`, and integrates results.
- Specialists: `siv-rust-engineer`, `siv-frontend-engineer`, `siv-ui-designer`,
  `siv-motion-engineer`, `siv-windows-engineer`, `siv-audio-engineer`,
  `siv-streaming-engineer`, `siv-karaoke-engineer`, `siv-database-engineer`,
  `siv-performance-engineer`, `siv-security-auditor` (read-only), `siv-qa-engineer`.
- Load relevant project skills from `.opencode/skills/` with the `skill` tool instead of
  guessing APIs. Skill provenance and substitutions are documented in
  `.opencode/SKILL-SOURCES.md`. When a skill conflicts with this file, this file wins.
- Use `verification-before-completion` before declaring any task done.
