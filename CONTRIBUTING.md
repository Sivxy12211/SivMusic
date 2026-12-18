# Contributing

Thanks for wanting to help. SivMusic is a rebranded fork of
[Limusic](https://github.com/SimoHypers/limusic); most of this file is upstream's
contributor guide, kept because the codebase conventions are the same.

## Before you start

- **Fork rules.** SivMusic has no issue/PR bot, no Discord and no Weblate project.
  If you are fixing something that also affects upstream Limusic, please send the
  fix upstream too — that is where most users are. If you are changing something
  fork-specific (branding, the fork's endpoints), open an issue on the fork repo
  first.
- **Downloads are out of scope.** The desktop app won't get offline downloads,
  and a PR adding them will be closed — the reasoning is upstream's, in
  [Limusic discussion #291](https://github.com/SimoHypers/limusic/discussions/291).
- **Ideas vs bugs.** Feature requests and bugs both go in the fork's Issues unless
  your repository has Discussions enabled.
- **One change per PR.** Unrelated changes in one PR can't be reviewed or merged
  separately, so open one each.

## Reporting a bug well

Include your version and system, steps to make it happen again, and a screen
recording for anything visual. A report with nothing to go on (no steps, no
version, a one-line "it doesn't work") is hard to act on.

## Getting set up

Prerequisites and the build are in the [README](README.md#building-from-source).
Windows and macOS specifics live in [docs/BUILD-PLATFORMS.md](docs/BUILD-PLATFORMS.md).

Run the app with hot reload:

```bash
cargo tauri dev
```

That is `cargo tauri`, not `pnpm tauri`: the CLI is the Rust one
(`cargo install tauri-cli`), and `ui/package.json` has no tauri script.
`tauri.conf.json`'s before-hooks call `pnpm`; if you use npm instead, run
`npm --prefix ui run build` yourself and build with the hooks disabled.

## Formatting

Run it, don't fight it:

```bash
cargo fmt --all
```

`rustfmt.toml` is committed, so `cargo fmt` matches the existing style and
should produce no changes outside the code you actually touched. Keep formatting
out of feature commits either way.

The frontend has no Prettier config, so switch off format-on-save for `ui/`
rather than letting your editor restyle the files you open (quotes, trailing
commas). Match the style of the file you are in.

## Tests

```bash
cargo test --all                                        # everything, no network
cargo test -p sivmusic-app --lib -- --ignored --nocapture   # hits live lyrics APIs
cd ui && npm run check                                  # svelte-check + types
cd ui && npm test                                       # Node self-checks (38 files)
```

Tests that talk to the network are `#[ignore]`d so the default run works
offline. If you touch a lyrics provider, run the ignored ones: a provider whose
endpoint has changed returns "no lyrics" rather than an error, so it looks
exactly like a track that simply has none. Note that the first lyrics source
(`lyrics.sivmusic.app`) is a fork placeholder and will fail until you point
`SIVMUSIC_URL` in `src-tauri/src/lyrics.rs` at a real server (see
[FORK-NOTES.md](FORK-NOTES.md)).

Live YouTube extraction checks are behind a feature flag instead, since they hit
the network:

```bash
cargo test -p innertube --features integration-tests -- --nocapture
```

Run these after changing the client list, the cipher, or anything in the resolve
path. A failure usually means YouTube changed something rather than that your
patch is wrong.

On macOS the test binaries link libmpv just like the app does, so they need the
same `LIBRARY_PATH` as the build or they fail to link with
`ld: library 'mpv' not found`:

```bash
export LIBRARY_PATH="$(brew --prefix)/lib:$LIBRARY_PATH"
```

See [docs/BUILD-PLATFORMS.md](docs/BUILD-PLATFORMS.md) for the rest of the macOS
setup.

## Pull requests

- **Say why.** For every change, the description says what problem it fixes,
  not only what the code does.
- **Say what you tested.** "Played five tracks, checked light and dark" is worth
  more than a description of the code. A PR that was never run is closed without
  a review.
- **Own every line.** You should be able to explain any change in your PR when
  asked.
- **Used AI to write the code? Say which model.** AI-assisted PRs are welcome,
  but the description has to name the model that wrote the code.

## Translations

Translations live in `ui/src/lib/locales/` as nested JSON, one file per language,
with `en.json` as the source of truth. Upstream coordinates its translations on
[Weblate](https://hosted.weblate.org/projects/limusic/); this fork has no Weblate
project, so edit the JSON directly and keep `en.json` in sync. Note that the
rebrand replaced "Limusic" with "SivMusic" inside translated sentences
mechanically, so some grammar around the name may be off — native-speaker
corrections are welcome.

Two things to know:

- Placeholders like `{count}` and `{playlist}` are substituted at runtime. Keep
  them spelled exactly as they are in the English string; you can move them
  around the sentence freely.
- A missing key is not a bug. Anything a catalog does not have falls back to
  English at runtime, so a partial translation is safe to ship.

Adding a new language: create the JSON file, then import it in
`ui/src/lib/locales/index.ts` and add the locale to `LocaleId`, `LOCALES` and
`translations` there so the picker offers it.

## House conventions

- **Icons: [HugeIcons](https://hugeicons.com) only** (`@hugeicons/svelte` plus
  `@hugeicons/core-free-icons`). Not Lucide, not a second icon set, not inline
  SVGs. Every icon draws at stroke 2 (one rule in `layout.css`); don't pass
  `strokeWidth` unless an icon really needs a different weight.
- **UI primitives: shadcn-svelte** before hand-rolling a component.
- **The frontend never talks to YouTube.** Everything YouTube-shaped stays
  behind the Rust command boundary; the UI goes through Tauri commands and
  events only.
- **Colours come from theme tokens** (`--foreground`, `--muted-foreground`, and
  friends), never hardcoded hex or rgb. There are light and dark themes, and a
  hardcoded white is invisible in half of them.
- **Visual effects follow [docs/UI-PERFORMANCE.md](docs/UI-PERFORMANCE.md).**
  Read it before adding a blur, shadow, hover animation or `backdrop-filter`.
  Linux, Windows and macOS run three different webviews, and an effect that is
  free on your machine can make the app lag on someone else's.

## A note on scope

This talks to YouTube's private API and breaks whenever YouTube changes
something. Anything extraction-related needs to be updatable: client versions in
config rather than hardcoded, and graceful degradation when a step fails.
