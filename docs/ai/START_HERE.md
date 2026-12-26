# START HERE — Eqho

Always-on offline voice-to-text dictation app. System tray, **Alt+Q**, speak, text lands in the focused app. Everything runs on the user's own computer, with three speech engines: **whisper.cpp 1.9.6** (Vulkan or Metal graphics, or the processor), **sherpa-onnx** (a commit after 2.0.4, processor) and **TinyASR** (language packs of 32 to 41 MB, processor, compiled in).

## Now

- Next desktop version: **1.0.0** (owner decision 2026-12-26). It is on `dev` and not released. The latest release is 0.9.5.
- Before the release: `TODO.md`. Plans: `ROADMAP.md`. What changed: `CHANGELOG.md`.

## Architecture

Eqho is a **Rust 1.95 + Slint 1.19 (`renderer-software`)** Cargo workspace under **`rust/`** for Windows x64, Linux x64 and macOS. The old Python app under `src/` (up to 0.8.x) is only kept for reference.

- **Key docs:**
  - [`docs/rust/PLAN.md`](../rust/PLAN.md): workspace architecture, measured budgets (about 3.4 MB of memory in the tray, about 38 ms from launch to tray) and the parity checklist
  - [`docs/rust/RELEASE.md`](../rust/RELEASE.md): building `Eqho.exe`, the engine DLLs, the installer and the **Microsoft Store package**
  - [`docs/ai/BRAND_STYLE_GUIDE.md`](BRAND_STYLE_GUIDE.md): mandatory UI visual rules (neutral surfaces, one filled blue `#0078D4`, strict accent-only semantic rails/dots, 4x HiDPI SVG flags, Store compliance)
- **Workspace crates (`rust/`):**
  - `rust/crates/damt-*` — shared `damt.xyz` kit (`damt-app`, `damt-build`, `damt-platform`, `damt-platform-win`, `damt-theme`, `damt-ui`)
  - `rust/apps/eqho/`: `eqho-core` (pure logic: settings, history, textproc, adaptive VAD, pillfx, modelpick/modelstore), `eqho-platform` + `eqho-platform-win` (WASAPI, COM volume, `WH_KEYBOARD_LL`, clipboard/injector, DXGI), `eqho-host` (`--model-host` child + WinHTTP GGML downloader), `eqho-engine` (coordinator), `eqho-overlay` (native Win32 layered pill, under-pill micro-bar, live text panel), `eqho-ui` (Slint 1.19 Dashboard & 5-page Onboarding), `eqho-app` (`Eqho.exe` binary + optional `--features store`: 60 free minutes per 7 days and the one-time unlock)
- **Version:** `rust/Cargo.toml` (`[workspace.package] version`). Rules for new numbers: `AGENTS.md`. Never release without Daniel's explicit go.
- **Repo:** `origin` = `github.com/damt-xyz/eqho` (PUBLIC; `dev` = all work, `main` = releases). Merge `dev` → `main` ONLY on Daniel's explicit release request. If a push bounces after a GitHub web UI edit on `main`, `git pull origin main`, merge, NEVER force-push, then merge `main` back into `dev`.
- **Landing page:** `site/` (Astro) → GitHub Pages at `eqho.damt.xyz` via `.github/workflows/deploy.yml` (builds `./site` on every `main` push), plus `site/public/llms.txt`.

## Non-Negotiable Invariants

- **Out-of-process model host (`Eqho.exe --model-host`):** never load a Whisper model in the main UI/tray process. Model/engine switches kill and respawn the child so VRAM releases cleanly and native faults never crash the app.
- **Idle means idle:** Slint 1.19 `renderer-software` ONLY (never compile in `femtovg`). No dashboard window created until opened.
- **Adaptive VAD & bounded buffers:** self-calibrating noise floor + bounded pre-roll ring buffer and audio queues.
- **Brand & Store compliance:** accent-only semantic colors (`docs/ai/BRAND_STYLE_GUIDE.md`); direct-download builds compile zero licensing code; Store builds (`--features store`) contain zero GitHub links and show `"Made with Slint"` attribution.
- **Windows MSIX packaging:** `packaging/windows/AppxManifest.xml`, `build_msix.ps1` (pure ASCII), `generate_assets.py` + `packaging/windows/assets/`.

## Run / Verify

### Rust (primary)
```bash
# Workspace unit & integration tests (Linux/WSL or Windows):
CARGO_INCREMENTAL=0 CARGO_BUILD_JOBS=4 cargo test --manifest-path rust/Cargo.toml --workspace

# Cross-compile Windows x64 binary from WSL:
CARGO_INCREMENTAL=0 CARGO_BUILD_JOBS=4 \
  cargo xwin build --manifest-path rust/Cargo.toml -p eqho-app --target x86_64-pc-windows-msvc --release

# Verify MSIX logo assets & manifest:
python3 packaging/windows/generate_assets.py --check
```

```powershell
# Native Windows build + headless smoke gate:
cargo build --manifest-path rust/Cargo.toml -p eqho-app --release
.\dist\Eqho\Eqho.exe --smoke

# Build portable zip + Inno Setup installer:
powershell -ExecutionPolicy Bypass -File packaging\windows\build-rust.ps1 -DllDir <whisper-dlls>

# Build Microsoft Store MSIX package:
powershell -ExecutionPolicy Bypass -File packaging\windows\build_msix.ps1 -Store -DllDir <whisper-dlls>
```

### Legacy Python `src/` (reference only)
```bash
cmd.exe /c 'cd /d D:\Vibe Coding\Eqho && venv\Scripts\python.exe run.py --smoke'
```

## Navigate

- Code structure, callers, call paths → CodeGraph (`codegraph explore "..."`); run `codegraph sync` after edits (WSL `/mnt` has no file-watching).
- Rust architecture & benchmarks → [`docs/rust/PLAN.md`](../rust/PLAN.md) · Packaging & Store → [`docs/rust/RELEASE.md`](../rust/RELEASE.md)
- Visual & Store rules → [`docs/ai/BRAND_STYLE_GUIDE.md`](BRAND_STYLE_GUIDE.md) · Tokens & layout → [`DESIGN_SYSTEM.md`](DESIGN_SYSTEM.md)
- Durable choices → [`DECISIONS.md`](DECISIONS.md) · Traps → [`GOTCHAS.md`](GOTCHAS.md)
- Plans → `ROADMAP.md` · Shipped → `CHANGELOG.md` · Daniel's manual steps → `TODO.md`
