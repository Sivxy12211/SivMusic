# SivMusic project skill sources

This directory contains 48 skills installed for the SivMusic project under
`.opencode/skills/<id>/SKILL.md`. Each skill directory keeps its upstream `LICENSE`
(or `LICENSE.txt`) and a `SOURCE.md` recording repository, commit, original path,
license, and any local changes. Skills already installed globally were not duplicated,
except for the two addyosmani `performance` and `core-web-vitals` skills, which are
byte-identical to the global v2.0 copies and are included locally so the relative links
from `web-quality-audit` and its sibling skills resolve inside this project.

## Sources and licenses

| Source repo | Commit | License | Installed skill IDs |
| --- | --- | --- | --- |
| https://github.com/sveltejs/ai-tools | `32e081d9b0e5f444bbdfda1cdad6a67a57275692` | MIT | `svelte-code-writer`, `svelte-core-bestpractices` |
| https://github.com/terminalskills/skills | `7e76370418c652bea0e656b351cdc1644b446fee` | Apache-2.0 | `typescript`, `vite`, `eslint`, `prettier`, `vitest`, `playwright-testing`, `rust`, `tokio`, `sqlite`, `sql-optimizer`, `onnx`, `ffmpeg`, `tailwindcss` |
| https://github.com/vercel-labs/agent-skills | `18e8440f8e9eebe072fe1617bf19af957e942a97` | MIT (README; guideline upstream `vercel-labs/web-interface-guidelines` is MIT) | `web-design-guidelines` |
| https://github.com/addyosmani/web-quality-skills | `afa8da942115f2961fdbfa80807ea0b232ff6c00` | MIT | `web-quality-audit`, `accessibility`, `best-practices`, `seo`, `performance`, `core-web-vitals` |
| https://github.com/designer-skills/designer-skills | `42241ae6e1f74a536a731923b4ea3ec24a3a6a43` | MIT | `accessibility-audit`, `responsive-design`, `design-token`, `component-spec`, `design-system-governance`, `micro-interaction-spec`, `feedback-patterns`, `loading-states`, `animation-principles`, `design-qa-checklist` |
| https://github.com/fxckcode/tauri-skills | `4b1eae04966cb50e240e2b01a0b3d205694c5a8e` | MIT | `tauri-setup`, `tauri-architecture`, `tauri-frontend`, `tauri-rust`, `tauri-security`, `tauri-plugins`, `tauri-testing`, `tauri-release` |
| https://github.com/openai/skills | `49f948faa9258a0c61caceaf225e179651397431` | Apache-2.0 (per-skill `LICENSE.txt`) | `winui-app` |
| https://github.com/kunitoki/sonic-skills | `8b6dcfe89030d7de9ba9d6afcc2d927fb11fe7fa` | Unlicense (public domain) | `dsp-algorithm-guide`, `audio-dsp-review`, `audio-performance-debug`, `audio-numerics-review`, `audio-artifacts-debug`, `audio-signal-flow-explainer` |
| https://github.com/obra/superpowers | `522986dabe61efd8bee711a6ffe30df679cf6195` | MIT | `verification-before-completion` |

`fxckcode/tauri-skills` also ships two shared reference files referenced by its skills;
they are installed at `.opencode/references/official-docs.md` and
`.opencode/references/version-sensitive.md`.

## Required UI/UX identifiers and substitutions

| Requested identifier | Status | Installed equivalent |
| --- | --- | --- |
| `frontend-design` | Already global | Existing global `frontend-design` |
| `ui-ux-pro-max` | Already global | Existing global `ui-ux-pro-max` |
| `web-design-guidelines` | Installed from source | `web-design-guidelines` (vercel-labs/agent-skills) |
| `design-system` | Already global | Existing global `design-system` |
| `design-system-implementation` | Not available as a maintained skill | `design-token` + `component-spec` + `design-system-governance` (designer-skills) with global `design-system` and `ui-styling` |
| `motion-design` | Already global | Existing global `motion-design` |
| `interaction-design` | Not available as an exact maintained skill | `micro-interaction-spec` + `feedback-patterns` + `loading-states` + `animation-principles` (designer-skills) with global `motion-design` and `state-machine` |
| `accessibility-audit` | Installed from source | `accessibility-audit` (designer-skills) plus addyosmani `accessibility` and global `impeccable` / `better-accessibility` |
| `visual-qa` | Not available as an exact maintained skill | `design-qa-checklist` (designer-skills) with global `reviewing-interface-quality`, vercel `web-design-guidelines`, addyosmani `web-quality-audit`, and Playwright/agent-browser screenshot QA |
| `responsive-design` | Installed from source | `responsive-design` (designer-skills) with addyosmani `web-quality-audit` |

## Deliberately not installed

- `state-machine` from designer-skills: global skill with the same ID already exists.
- `security-audit` from terminalskills: global `security-audit` already exists; the project
  agents use global `security-audit` / `reviewing-security` plus `tauri-security`.
- `svelte` / `sveltekit` from terminalskills: written against SvelteKit 3 while SivMusic is
  on SvelteKit 2.69; the official Svelte skills are authoritative.
- `tauri` from terminalskills: covered by the eight focused fxckcode Tauri 2 skills.
- `shadcn-ui` / React-oriented skills from jezweb: SivMusic uses Svelte shadcn-svelte, not React.
- `jezweb` `design-review` / `vitest` / `responsiveness-check`: flagged `compatibility: claude-code-only`
  or overlapping with installed design QA and Vitest skills; rejected to avoid redundant skills.
- superpowers workflow skills already installed globally (`brainstorming`, `writing-plans`,
  `executing-plans`, `systematic-debugging`, `test-driven-development`, `requesting-code-review`,
  `receiving-code-review`, `subagent-driven-development`, `dispatching-parallel-agents`,
  `using-git-worktrees`, `finishing-a-development-branch`, `using-superpowers`).
- `dchuk/claude-code-tauri-skills` and `shortwavlabs/agent-skills`: no clear repository license.
- `turso-agent-skills`: targets Turso cloud, not local `rusqlite`.
- `@sveltejs/opencode` plugin: not enabled to avoid duplicate Svelte skills, an extra
  subagent, and its default plugin auto-update. The Svelte MCP server is configured directly
  in `.opencode/opencode.json` using the pinned `@sveltejs/mcp@0.1.31`.
