<p align="center">
  <img src="assets/sivmusic-wordmark.png" alt="SivMusic" width="560">
</p>

<h1 align="center">SivMusic</h1>

<p align="center"><b>Your music, without the noise.</b></p>

<p align="center">A native desktop YouTube Music client in Rust + Tauri, with a Svelte UI and libmpv audio.<br>
No Electron, no bundled browser, no ads in the audio, no telemetry.</p>

<p align="center">
  <a href="https://github.com/Sivxy12211/SivMusic/actions/workflows/checks.yml"><img src="https://github.com/Sivxy12211/SivMusic/actions/workflows/checks.yml/badge.svg" alt="CI Status"></a>
  <img src="https://img.shields.io/badge/platform-Windows%20%7C%20Linux%20%7C%20macOS-blue" alt="Platform">
  <img src="https://img.shields.io/badge/UI-Svelte%205-ff3e00" alt="Svelte 5">
  <img src="https://img.shields.io/badge/shell-Tauri%202-24c8d8" alt="Tauri 2">
  <img src="https://img.shields.io/badge/audio-libmpv-3b82f6" alt="libmpv">
  <a href="../../LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0--or--later-blueviolet" alt="License"></a>
  <a href="../../releases"><img src="https://img.shields.io/github/v/release/Sivxy12211/SivMusic?include_prereleases&amp;label=release" alt="Latest Release"></a>
</p>

<p align="center">
  <img src="assets/sivmusic-preview.png" alt="SivMusic home screen" width="800">
</p>

## Why SivMusic?

- **Ad-free listening** — SivMusic talks directly to YouTube's InnerTube API and plays the audio stream through libmpv. Nothing is injected between tracks.
- **Native and light** — a Rust core, a Tauri 2 shell, and a Svelte 5 interface. No Electron runtime and no bundled Chromium.
- **Lyrics that keep up** — word-by-word synced lyrics across nine sources, in the order you choose, with translations, duets and background vocals where the source provides them.
- **Karaoke on your machine** — takes the vocals out locally with UVR models, prepared in the background for the current song and the next two.
- **Your library, your way** — multiple accounts, playlists, likes, albums, uploads, local files, listening stats and an offline-safe local cache.
- **Bring playlists over** — import from Spotify, YouTube Music, Deezer, Apple Music, Tidal, or a CSV / export file, and keep Spotify playlists in sync.
- **Listen together** — synced rooms with join codes, a host-approved queue and the included `sync-server` relay crate.
- **Make it yours** — accent palettes, custom colors and fonts, cover-adaptive colors, Material You / Matugen / wallust / pywal, a mini player, theater mode, tray icon, media keys, and 26 languages.
- **Wrapped** — a local, private look back at your listening year, one story at a time.

## Why you should use SivMusic

- You want **YouTube Music without ads** in a real desktop window, with a queue, library and keyboard-first controls.
- You want **local files and streaming side by side**, with scrobbling to Last.fm or ListenBrainz and Discord Rich Presence.
- You like **small, auditable native apps** instead of a 200 MB web wrapper updating in the background.
- You care about **owning your data** — history, stats and Wrapped are computed on your device.

## Why you shouldn't (yet)

- **No prebuilt downloads yet.** There are no signed installers attached to Releases right now. Until there are, you need a working Rust + Node + libmpv toolchain to build from source.
- **Self-hosted extras are optional, not automatic.** Listen Together needs a relay you run or configure; lyrics, karaoke model downloads and your own Last.fm API keys need the setup described below.
- **Desktop only.** Windows, Linux and macOS are supported; there is no official SivMusic mobile app.
- **Young project.** Expect rough edges around third-party services that change without notice, and occasional platform-specific packaging quirks.

## Build from source

You need **Rust (stable)**, **Node 20+**, **pnpm**, the **Tauri 2 CLI** (`cargo install tauri-cli --version "^2"`), and **libmpv** development files for your OS.

```bash
cd ui && pnpm install && pnpm build
cd ..
cargo tauri build
```

- **Linux (Fedora):** `sudo dnf install mpv-libs mpv-libs-devel webkit2gtk4.1-devel gcc gcc-c++ make openssl-devel librsvg2-devel`
- **Linux (Debian/Ubuntu):** `sudo apt install libmpv-dev libwebkit2gtk-4.1-dev libgtk-3-dev librsvg2-dev libssl-dev libdbus-1-dev`
- **Windows:** MSVC toolchain, VS Build Tools, and a prebuilt libmpv dev package — the full steps are in [docs/BUILD-PLATFORMS.md](docs/BUILD-PLATFORMS.md).
- **macOS:** Apple Silicon, Homebrew `mpv`, and Tauri's macOS bundle config — also in [docs/BUILD-PLATFORMS.md](docs/BUILD-PLATFORMS.md).

Run the project checks:

```bash
cd ui && npm run check && npm test && npm run build
cd .. && cargo check --workspace
```

## Documentation

| Doc | What's in it |
| --- | --- |
| [docs/BUILD-PLATFORMS.md](docs/BUILD-PLATFORMS.md) | Per-OS prerequisites, libmpv setup and bundle targets |
| [docs/UI-PERFORMANCE.md](docs/UI-PERFORMANCE.md) | How the Svelte UI stays responsive on large libraries |
| [docs/SIGN-IN-SESSIONS.md](docs/SIGN-IN-SESSIONS.md) | How accounts and sessions are stored and moved |
| [docs/MATUGEN.md](docs/MATUGEN.md) | Wallpaper-driven theming |
| [NOTICE](NOTICE) | Attribution and modification history |
| [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md) | Bundled and referenced third-party work |
| [CONTRIBUTING.md](CONTRIBUTING.md) | How to contribute |
| [FORK-NOTES.md](FORK-NOTES.md) | Optional service endpoints and self-hosting notes |

## Keyboard shortcuts

| Key | Action |
| --- | --- |
| `Ctrl + K` | Open search |
| `Ctrl + H` | Show every in-app shortcut |
| `Space` | Play / pause |
| `Ctrl + Arrow` | Previous / next track |

*(The in-app `Ctrl + H` sheet is the authoritative list and covers playback, queue and navigation keys.)*

## Roadmap

Where SivMusic is and where it's going — stated plainly:

- **Done** — InnerTube playback through libmpv, Svelte 5 desktop UI, library and multi-account support, local files, synced lyrics from nine sources, karaoke, Listen Together + relay crate, service imports, Wrapped, themes, 26 languages, 42 UI self-checks.
- **Next** — signed Windows / Linux / macOS release builds, broader real-world playback testing, smoother first-run setup for optional services, more theme and accessibility polish.
- **Not planned** — a bundled browser engine, telemetry, hosted accounts, or an official mobile app.

*(Not a promise calendar — a direction. Ideas and requests go in [Issues](../../issues).)*

## Contributing

PRs welcome — read [CONTRIBUTING.md](CONTRIBUTING.md) first. Every change should pass the UI checks (`npm run check`, `npm test`, `npm run build`) and `cargo check --workspace`; CI runs the full matrix.

## License

GPL-3.0-or-later — see [LICENSE](LICENSE). SivMusic is an independent project and is not affiliated with YouTube, Google LLC, or any of their affiliates. Required attribution and modification history are recorded in [NOTICE](NOTICE); third-party components are listed in [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).

---

<p align="center"><i>If SivMusic earns a spot in your player, a star helps others find it.</i></p>
