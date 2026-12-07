import type { APIRoute } from 'astro';
import { RELEASES_URL, REPO_URL, STORE_URL, VERSION } from '../lib/site';
import { ACTIVE_LANGUAGE_COUNT, STRONG_LANGUAGES, TUNED_LANGUAGES } from '../lib/languages';

// Generated so the Store link and active language counts stay in sync with src/lib/.
const body = `# Eqho

> Offline dictation for Windows: press Alt + Q in any app, talk, and your words appear at the cursor. Speech recognition runs locally on your graphics card or processor, in ${ACTIVE_LANGUAGE_COUNT} verified languages. Microsoft Store, 15-day free trial, then a one-time purchase.

- Site: https://eqho.damt.xyz/
- Get it: Microsoft Store (publisher page until the listing is live), ${STORE_URL}
- Price: a one-time purchase after a 15-day free trial. No subscription, no word limits, no ads.
- Source code: ${REPO_URL} (Apache-2.0)
- Linux and macOS builds: ${RELEASES_URL}
- Support: support@damt.xyz
- Author: damt.xyz (https://damt.xyz)
- Development: built by damt.xyz with extensive use of generative AI tools (code, tests, documentation,
  packaging and CI, website, store listing and marketing materials, maintenance), steered by a real person
  who decides what is released. At runtime Eqho calls no cloud AI:
  speech recognition runs locally with whisper.cpp.

## Tech Stack (v${VERSION})
* Language & UI: Rust 1.95 + Slint 1.19 (\`renderer-software\`) + native Win32 per-pixel alpha overlay (\`Eqho.exe\`, static CRT, ~3.4 MB idle RAM, ~38 ms startup)
* Engine: OpenAI Whisper via out-of-process \`whisper.cpp 1.8.4\` (\`--model-host\` child process)
* Hardware Acceleration: Cross-vendor Vulkan GPU (NVIDIA, AMD, Intel — no CUDA Toolkit required) plus clean-PC multi-threaded CPU inference (\`GGML_OPENMP=OFF\`, multi-ISA dispatch) and compact Q5 quantized GGML models
* Environments: native Rust ${VERSION} for 64-bit Windows 10/11 (Microsoft Store), Linux x64 (AppImage, .deb, tar.gz) and macOS (Apple silicon and Intel); no 32-bit build.

## Key Features & Differentiators
* **Universal Dictation:** Types into any focused application (Word, browsers, Slack, IDEs) via private clipboard paste or simulated Unicode typing, with per-app paste rules and focus verification.
* **Fast on Any Machine:** ~0.25–0.38 s RTX 3060 Vulkan transcription; works on NVIDIA, AMD, and Intel GPUs or across all CPU cores with compact Q5 models (\`Base Q5\` 60 MB, \`Small EN Q5\` 190 MB, \`Small Q5\` 190 MB, \`Large v3 Turbo Q5\` 574 MB).
* **100% Local & Private:** No cloud, no accounts, no API keys. Audio never leaves the machine.
* **Calm Overlay & Delivery Modes:** Voice-reactive glass pill with hover-reveal/pinnable under-pill controls, optional Live Text Preview, and selectable Batch or Live delivery mode.
* **Customization:** Deep Navy Blend dark theme and light theme, custom vocabulary, opt-in voice commands ("new line", "delete that"), literal text replacements, and volume ducking.
* **${ACTIVE_LANGUAGE_COUNT} Verified Languages with Vector Flags:** ${TUNED_LANGUAGES.length} tuned for daily dictation and ${STRONG_LANGUAGES.length} strong, with crisp HiDPI vector SVG flags.
* **Distribution:** Microsoft Store (MSIX) with a 15-day free trial, then a one-time purchase. The source code is Apache-2.0.

## Build from Source (Windows x64)
\`\`\`powershell
git clone https://github.com/damt-xyz/eqho.git
cd eqho
cargo build --manifest-path rust/Cargo.toml -p eqho-app --release
\`\`\`
`;

export const GET: APIRoute = () =>
  new Response(body, { headers: { 'Content-Type': 'text/plain; charset=utf-8' } });
