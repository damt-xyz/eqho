import type { APIRoute } from 'astro';
import { RELEASES_URL, REPO_URL, VERSION } from '../lib/site';
import { ACTIVE_LANGUAGE_COUNT, ONE_MODEL_LANGUAGES, TWO_MODEL_LANGUAGES } from '../lib/languages';

// Generated so the Store link and active language counts stay in sync with src/lib/.
const body = `# Eqho

> Offline dictation for Windows: press Alt + Q in any app, talk, and your words appear at the cursor. Speech recognition runs locally on your graphics card or processor, in ${ACTIVE_LANGUAGE_COUNT} languages. No account and no subscription. This describes version 1.0, which is coming soon. The public version is ${VERSION}.

- Site: https://eqho.damt.xyz/
- Features: https://eqho.damt.xyz/features/
- Voice notes in chats: https://eqho.damt.xyz/voice-notes/
- Languages: https://eqho.damt.xyz/languages/
- Pricing: https://eqho.damt.xyz/pricing/ (teams: https://eqho.damt.xyz/business/, in preparation)
- Help: https://eqho.damt.xyz/help/
- Privacy: https://eqho.damt.xyz/privacy/
- Download (Windows, Linux, macOS): https://eqho.damt.xyz/download/
- Eqho for Android: in a closed beta on Google Play, how to join: https://eqho.damt.xyz/download/#android
- Price: the versions on the download page have no limit. The Microsoft Store version comes with 1.0: 60 minutes every 7 days (dictation, voice notes and audio files), unlimited use is a one-time unlock ($9.99). No subscription, no ads.
- Source code: ${REPO_URL} (AGPL-3.0)
- All releases: ${RELEASES_URL}
- Support: support@damt.xyz
- Author: damt.xyz (https://damt.xyz)
- Development: built by damt.xyz with extensive use of generative AI tools (code, tests, documentation,
  packaging and CI, website, store listing and marketing materials, maintenance), steered by a real person
  who decides what is released. At runtime Eqho calls no cloud AI:
  speech recognition runs locally with whisper.cpp, sherpa-onnx and TinyASR.

## Tech Stack (v${VERSION})
* Language & UI: Rust 1.95 + Slint 1.19 (\`renderer-software\`) + native Win32 per-pixel alpha overlay (\`Eqho.exe\`, static CRT, ~3.4 MB idle RAM, ~38 ms startup)
* Engines, all in a separate child process (\`--model-host\`): \`whisper.cpp 1.9.6\` (OpenAI Whisper), \`sherpa-onnx\` (NVIDIA Parakeet and others) and TinyASR (language packs of 32 to 41 MB for the processor)
* Hardware Acceleration: Cross-vendor Vulkan GPU (NVIDIA, AMD, Intel, no CUDA Toolkit required) plus clean-PC multi-threaded CPU inference (\`GGML_OPENMP=OFF\`, multi-ISA dispatch) and small models for PCs without a graphics card
* Environments: native Rust ${VERSION} for 64-bit Windows 10/11 (Microsoft Store), Linux x64 (AppImage, .deb, tar.gz) and macOS (Apple silicon and Intel); no 32-bit build.

## Key Features & Differentiators
* **Universal Dictation:** Types into any focused application (Word, browsers, Slack, IDEs) via private clipboard paste or simulated Unicode typing, with per-app paste rules and focus verification.
* **Fast on Any Machine:** ~0.25 to 0.38 s RTX 3060 Vulkan transcription; works on NVIDIA, AMD, and Intel GPUs or on the processor alone. You choose a language and a quality (Light or High quality), and Eqho picks the model.
* **100% Local & Private:** No cloud, no accounts, no API keys. Audio never leaves the machine.
* **Calm Overlay & Delivery Modes:** Voice-reactive glass pill with hover-reveal/pinnable under-pill controls, optional Live Text Preview, and selectable Batch or Live delivery mode.
* **Customization:** dark and light theme, custom vocabulary, opt-in voice commands ("new line", "delete that"), literal text replacements, and volume ducking.
* **${ACTIVE_LANGUAGE_COUNT} languages, each measured on real recordings:** at most 14 mistakes per 100 words. ${TWO_MODEL_LANGUAGES.length} have two models to choose from, ${ONE_MODEL_LANGUAGES.length} have one so far.
* **Audio files and voice notes:** turns recordings into text, and voice notes in WhatsApp, Messenger, Instagram and Telegram in the browser (Windows), without playing them out loud.
* **Distribution:** Microsoft Store (MSIX), free for 60 minutes every 7 days, with a one-time unlock. The source code is AGPL-3.0.

## Build from Source (Windows x64)
\`\`\`powershell
git clone https://github.com/damt-xyz/eqho.git
cd eqho
cargo build --manifest-path rust/Cargo.toml -p eqho-app --release
\`\`\`
`;

export const GET: APIRoute = () =>
  new Response(body, { headers: { 'Content-Type': 'text/plain; charset=utf-8' } });
