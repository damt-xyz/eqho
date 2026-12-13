# Contributing to Eqho

Thanks for your interest! Eqho is a small, focused project — contributions that keep it fast, private, and local are very welcome.

## Ground rules

- **Speech stays local.** Recognition runs on the user's own computer. Eqho goes online only to download a voice model the user picks and, if they opt in, to send anonymous usage stats (never audio or text). PRs that add other network calls won't be accepted.
- **License & CLA:** Eqho is licensed under **GNU AGPL-3.0** (`AGPL-3.0-only`). Before a pull request can be merged, contributors must sign the [damt.xyz Contributor License Agreement (CLA.md)](https://github.com/damt-xyz/.github/blob/main/CLA.md). See the org-wide [CONTRIBUTING.md](https://github.com/damt-xyz/.github/blob/main/CONTRIBUTING.md) for human and AI coding agent rules (AI agents must never self-sign the CLA without explicit human approval, and non-trivial code fixes should be opened as PRs rather than pasted in Issue comments).
- **One feature or fix per PR**, with a clear description of the user-visible behavior.

## Dev setup

Eqho is a Rust workspace in `rust/`. [Build from source](docs/development/build-from-source.md) has the steps for Windows, Linux and macOS. Run the tests with:

```bash
cargo test --manifest-path rust/Cargo.toml --workspace
```

## Before you open a PR

1. **Tests pass,** and for app changes the headless smoke gate passes too: build `eqho-app` in release mode and run `Eqho.exe --smoke` ([docs/ai/START_HERE.md](docs/ai/START_HERE.md) has the exact commands).
2. **Read the two files that will save you pain:** [docs/ai/GOTCHAS.md](docs/ai/GOTCHAS.md) (real traps) and [docs/ai/DECISIONS.md](docs/ai/DECISIONS.md) (choices we won't relitigate). UI work: also [docs/ai/DESIGN_SYSTEM.md](docs/ai/DESIGN_SYSTEM.md).
3. **The version lives in one place:** `[workspace.package] version` in `rust/Cargo.toml`.
4. **Commit style:** conventional commits (`type(scope): description`), and add a `CHANGELOG.md` entry for anything user-visible.

## Reporting bugs

Open an issue with: your OS + GPU, the voice model in use, steps to reproduce, and the end of `eqho.log` (it sits next to `settings.json`; [Install and uninstall](docs/user/install.md) lists the folder for each system).

## Good first areas

Check [ROADMAP.md](ROADMAP.md) for open ideas and the backlog.
