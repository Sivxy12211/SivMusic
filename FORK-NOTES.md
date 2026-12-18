# SivMusic Fork Notes

SivMusic is a rebranded fork of [Limusic](https://github.com/SimoHypers/limusic)
(v1.6.0-rc.4, commit `12e5776`), GPL-3.0-or-later. This file lists what the
rebrand changed and — more importantly — every place where the fork points at
infrastructure that does **not exist yet**. Nothing here is a feature removal:
the app runs, but cloud-backed features need real endpoints or self-hosting.

## What runs without any fork infrastructure

These work out of the box because they talk to third-party services directly:

- Playback, search, library, accounts (InnerTube + libmpv)
- Lyrics from Unison, LyricsPlus, Lrc.Red, LRCLIB, YouTube Music, Netease, QQ Music, Kugou
- Karaoke (models and ONNX runtime download from their official sources)
- Last.fm / ListenBrainz scrobbling (with your own Last.fm API keys)
- Discord Rich Presence, local files, imports, stats, themes, 26 locales

## Placeholders that need real infrastructure

| Feature | Current default in tree | Where | What is needed |
|---|---|---|---|
| SivMusic Lyrics service (first lyrics source, lyric editor, votes, reports, accounts, leaderboard) | `https://lyrics.sivmusic.app` | `src-tauri/src/lyrics.rs` (`SIVMUSIC_URL`, ~line 1290) | Either run a lyrics service compatible with the upstream API (the fork's `src-tauri/src/sivmusic.rs` + `ui/src/lib/sivmusic*.ts` are the client), or change this constant to your host. Contact string `contact@sivmusic.app` is in `lyrics.rs` (~line 1126). |
| Listen Together default relay | `wss://sync.sivmusic.app/ws` | `src-tauri/src/listentogether/mod.rs` (`DEFAULT_SERVER`, ~line 102) | Run `cargo run -p sync-server` (included in this repo) behind TLS and either set this default or paste the `wss://` URL in the Listen Together panel. |
| Listen Together invite links | `https://sivmusic.app/listen/#CODE` | `ui/src/lib/invite.ts`, `ui/src/lib/invite.check.ts`, `ui/src/routes/team/+page.svelte` (`https://sivmusic.app/lyrics/?u=`), recap card footer in `ui/src/lib/recapcard.ts` | A web landing page at `sivmusic.app/listen/` that shows the room code/link. Upstream's `website/` app is included and is the template. |
| Website | `sivmusic.app` | `website/` (Vite site), `ui/src/lib/i18n` strings | Deploy the `website/` app or strip the links. |
| Update feed / downloads | `github.com/SivMusic/sivmusic` releases, `releases/latest/download/latest.json` | `src-tauri/tauri.conf.json` (`plugins.updater`), `src-tauri/src/commands.rs` (~3580, ~3637), `ui/src/lib/updater.svelte.ts` (`RELEASES_URL`), `ui/src/lib/components/SettingsDialog.svelte` (~225 issue link) | A real repo `SivMusic/sivmusic` with releases, **and a new signing key**: the updater `pubkey` in `tauri.conf.json` is still upstream's key. Generate your own with `cargo tauri signer generate` and replace it, or self-updates will reject your builds. |
| Discord Rich Presence assets | `https://raw.githubusercontent.com/SivMusic/sivmusic/master/src-tauri/icons/128x128.png` and `REPO_URL` | `src-tauri/src/discord.rs` (~62, ~68) | Push the rebranded icons to the fork repo's `master` branch, or change these constants. |
| User-Agent strings | `https://github.com/SivMusic/sivmusic` | `src-tauri/src/lyrics.rs` (~956), `src-tauri/src/listenbrainz.rs` (~51) | Fine to leave, or point at your repo. |
| CI libmpv dependency URL | **fixed:** points back at upstream `SimoHypers/limusic/releases/download/deps/libmpv-2-x86_64-20260610-git-304426c.7z` | `.github/workflows/checks.yml` (~161), `.github/workflows/windows-release.yml` (~60) | Works as-is while upstream keeps the `deps` release. If the fork later mirrors the asset, swap the URL back. |
| Issue templates / funding | `github.com/SivMusic/sivmusic/discussions`, `discord.gg/jWWydPV3FF` (upstream's server); `.github/FUNDING.yml` **emptied** (upstream's funding removed) | `.github/ISSUE_TEMPLATE/config.yml`, `.github/FUNDING.yml` | Replace the Discord link with your own or remove it, and enable Discussions on the fork repo. |
| Community package repos | AUR `sivmusic-bin`, COPR `oguzkarayemis/sivmusic`, OBS `home:itachi_re/sivmusic` | were removed from `README.md` | Upstream's package names were rewritten by the rebrand script; those repos don't exist under the SivMusic name. Don't re-add until someone maintains them. |
| Weblate | `hosted.weblate.org/engage/sivmusic/`, `/projects/sivmusic/` | `README.md`, `CONTRIBUTING.md` | No SivMusic Weblate project exists. Use the upstream project or translate JSON by hand. |
| Upstream funding / Discord in app | `https://ko-fi.com/simohypers` (still upstream's account), `api.DISCORD_URL = https://discord.gg/jWWydPV3FF` (still upstream's server) | `ui/src/lib/components/SettingsDialog.svelte` (~1775), `ui/src/lib/api.ts` (~446) | These currently lead users to upstream's Ko-fi and Discord. Point them at your own or remove the buttons. Locale strings `kofi_hint`/`kofi_button` mention Ko-fi in all 26 locales. |
| Android app | `SivMusic/sivmusic-android` | references in docs / locales | Upstream's `SimoHypers/limusic-android` speaks the Listen Together protocol; there is no SivMusic Android fork. |
| Last.fm keys | `SIVMUSIC_LASTFM_API_KEY` / `SIVMUSIC_LASTFM_API_SECRET` | `src-tauri/build.rs`, `src-tauri/src/lastfm.rs` | Same as upstream: supply your own Last.fm API credentials via env, `lastfm.keys` in the config dir, or `src-tauri/lastfm.keys` at build time. |

GitHub repo owner `SivMusic` in the URLs above is a placeholder chosen by the
rebrand; if the fork lives under a different account, search-and-replace
`SivMusic/sivmusic` everywhere.

## What the rebrand actually changed

See [NOTICE](NOTICE) for the authoritative list. Summary:

1. **Text pass** (`scripts/rebrand-sivmusic.mjs`): ordered replacements
   `SimoHypers/limusic{,-android}` → `SivMusic/sivmusic{,-android}`,
   `com.limusic.desktop` → `com.sivmusic.desktop`, `LIMUSIC_` → `SIVMUSIC_`,
   `Limusic` → `SivMusic`, `limusic` → `sivmusic`. 189 files rewritten;
   10 files/dirs renamed (`src-tauri/src/sivmusic.rs`, `src-tauri/sivmusic.desktop`,
   `ui/src/lib/sivmusic{,.check,.svelte}.ts`, four `components/SivMusic*.svelte`,
   two `assets/docs/sivmusic-*.png`). The script is kept as a record of the
   migration; **do not re-run it** now that README/NOTICE cite upstream Limusic by
   name (it would rewrite those credits too).
2. **Brand assets** (`scripts/generate_brand_assets.py`, Pillow): new mark —
   ink squircle `#0B1020` with an aurora-gradient geometric "S" (teal `#2DD4BF` →
   sky `#38BDF8` → violet `#A78BFA`), two tangent r=31 arcs, stroke 25. Writes
   `ui/src/lib/assets/favicon.svg`, every `src-tauri/icons/*`, and
   `assets/docs/sivmusic-{github-image,social-preview}.png`.
3. **Mark consumers rewritten** (upstream's `RIND`/`NOTE` paths removed):
   `LogoMark.svelte` now exports `MARK_S`/`MARK_STROKE`; `SivMusicLoader.svelte`
   traces the S with a dash animation; `recapcard.ts` strokes the S on the share card.
4. **Palette**: recap/stats lime `#B8F53A` → teal `#2DD4BF`, ink `#0D0B14` →
   `#0B1020`, red `#F21B3F` → violet `#8B5CF6`, cream `#FFF6EA` → `#F2F7FF`
   (in `Recap.svelte`, `RecapPopup.svelte`, `routes/stats/+page.svelte`, `recapcard.ts`).
5. **Docs**: `README.md` rewritten as a fork README with upstream credit;
   `CONTRIBUTING.md` adapted; `NOTICE` and this file added.

## Known rough edges from the mechanical rebrand

- `src-tauri/tauri.conf.json` still has `beforeDevCommand`/`beforeBuildCommand`
  set to `pnpm dev`/`pnpm build`. Install pnpm (`corepack enable`) or run the UI
  build manually with npm.
- Locale catalogues were string-substituted (`SivMusic` inside translated
  sentences). Grammar around the name was written for "Limusic" (feminine in some
  languages, e.g. Czech "SivMusic je a zustane zdarma") and may need a native
  reviewer's pass.
- Tests/fixtures that mention `limusic` in upstream docs text inside `docs/`
  were rewritten in place; upstream docs that describe Limusic's own hosting
  (e.g. `docs/SIGN-IN-SESSIONS.md`) now name SivMusic's hosts.
- No git history is carried over (the copy excluded `.git`); get upstream via
  `git clone https://github.com/SimoHypers/limusic` and this tree as a diff.

## Verification done in this fork

- `cd ui && npm run build` — SvelteKit static build succeeds (adapter-static → `ui/build`).
- `cd ui && npm test` — 38/38 Node self-checks pass.
- `cd ui && npm run check` — svelte-check: 0 errors, 0 warnings. (With npm instead of
  pnpm, `@tauri-apps/plugin-updater` resolved to 2.14.1, whose types dropped
  `allowDowngrades`; `ui/package.json` now has an `overrides` pin to the
  pnpm-locked 2.10.1.)
- `cargo check --workspace` — all crates (innertube, player, listen-protocol,
  sync-server, karaoke, sivmusic-app) check cleanly; 2 pre-existing warnings in
  `sivmusic-app` (`media.rs` unused field, `webhealth.rs` unused variants).
  On Windows `sivmusic-app`'s build script requires `src-tauri/libmpv-2.dll`
  (gitignored); the DLL was fetched from upstream's pinned `deps` release
  (`libmpv-2-x86_64-20260610-git-304426c.7z`, SHA-256
  `af708edc…6671`, matching the workflow's pin) into `src-tauri/` and `.libmpv/`.
- A full `cargo tauri build` (MSVC import lib `mpv.lib`, installer bundling) was
  not run here; see `docs/BUILD-PLATFORMS.md` for the dumpbin/lib step.
