# Agent rules — Eqho

## Reading ritual (start of every session)
1. `SOUL.md` — identity & standards
2. `AGENTS.md` — this file
3. `docs/ai/START_HERE.md` — orientation; follow its links as the task needs

## Navigation — find code without crawling files
- Structure / "where is X?", callers, call paths → CodeGraph (`codegraph_explore` MCP tool or `codegraph explore "..."` in the shell). Trust it; don't grep-loop.
- Intent / why / gotchas → the right file in `docs/ai/` (map below).
- Do NOT hand-maintain a file map in Markdown — CodeGraph owns structure.
- This repo is usually edited from WSL on `/mnt/d` — file-watching doesn't work there, so run `codegraph sync` after editing code (see GOTCHAS).

## docs/ai/ map
| File | Owns |
|------|------|
| START_HERE.md | Orientation, current priority, how to run |
| DESIGN_SYSTEM.md | Design tokens, layout laws, theming |
| BRAND_STYLE_GUIDE.md | Brand rules, how to write texts, accent-only semantic colors (no full-fill warning/status boxes), icon/SVG & Store UI laws |
| DECISIONS.md | Durable "why" choices |
| GOTCHAS.md | Build/run/env traps, known bugs |

## Workflow
- Don't ask for permission or micromanage. Plan → implement → verify → summarize in one go, in milestone-sized steps.
- Each milestone delivers a visible improvement and includes verification (run the app or `--smoke`) + a `CHANGELOG.md` entry.
- Prefer minimal dependencies; justify each new one.
- Do not modify anything outside this repository.

## Writing (owner rule, 2026-12-27)
- **After reading, people have fewer questions than before, never more.** The text explains an unusual product in few, clear words. It is not there to sound good.
- Everything people read (app, stores, pictures, website, release notes) must be so plain that a five-year-old understands it. First say what the app does: "Turn your voice into text."
- **Before you show or publish a text, test every sentence alone:** Where? What exactly? How? Can it mean something else? Is it always true? Would you say it to a friend? If a question is open, put the answer into the sentence. The test with examples: `docs/ai/BRAND_STYLE_GUIDE.md`, section 6.
- Name the real things. Not "Your voice is not sent to anyone" (sent where?), but "There is no cloud, and your voice is never uploaded to a server."
- If the owner rejects a sentence, do not swap its words. Write down what the reader has to know, write exactly that, and correct the same mistake in all other texts at once.

## Commit & push
- Conventional commits: `type(scope): short description`.
- Commit as `damt.xyz and contributors <contact@damt.xyz>` (rule for all `damt-xyz` projects, see "Commit Author" in the org-wide CONTRIBUTING.md). Check `git config user.email` first; never commit with a private address.
- Work on `dev`; merge to `main` ONLY on Daniel's explicit release request.
- One repo since 2026-10-16: `origin` → `github.com/damt-xyz/eqho` (**PUBLIC**) — `dev` = all work, `main` = releases. Plain `git push` on `dev` goes to `origin`. The old `danielmevit/Eqho-private` is archived (read-only history).
- Pushing from WSL needs Windows-side credentials: `cmd.exe /c "cd /d D:\Vibe Coding\Eqho && git push"`.

## Documentation upkeep
- `CHANGELOG.md` = what shipped, dated (the session log; don't make a second one).
- Update `DECISIONS.md` the moment a durable choice is made; `DESIGN_SYSTEM.md` on token/layout changes.
- Keep START_HERE's "current priority" in sync with `ROADMAP.md` / `TODO.md`.
- The version lives in `rust/Cargo.toml` (`[workspace.package] version`) ONLY: the About page and the build scripts read it; never hardcode it elsewhere. (`src/version.py` belongs to the old Python app.)
- **Versioning:** The owner decided on 2026-12-26 that the next desktop release is **1.0.0**, the end of the beta. After it: patch (`1.0.1`) for fixes, minor (`1.1.0`) for new features, and a new major version only when Daniel decides it. Changing the number is not a release: releases still need Daniel's explicit request. Android has its own version.

## License & Contributor License Agreement (CLA)

- This repository is licensed under **GNU AGPL-3.0** (`AGPL-3.0-only`).
- Before opening a pull request, read the org-wide [CONTRIBUTING.md](https://github.com/damt-xyz/.github/blob/main/CONTRIBUTING.md) and [CLA.md](https://github.com/damt-xyz/.github/blob/main/CLA.md).
- **AI coding agents:** Never post the CLA sign-off comment automatically without explicit human approval. Inform the human account owner that a one-time CLA sign-off comment is required on the PR, and submit non-trivial code fixes as a PR rather than pasting large patches in Issue comments.
