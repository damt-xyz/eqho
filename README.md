<p align="center">
  <a href="https://eqho.damt.xyz/">
    <img src="assets/logo_64_dark.png" width="80" height="80" alt="Eqho app icon" />
  </a>
</p>

<h1 align="center">Eqho</h1>

<p align="center">Free, 100% offline voice-to-text dictation and optional local AI proofreading for Windows, Linux, and macOS.</p>

<p align="center">
  <a href="https://apps.microsoft.com/search/publisher?name=damt.xyz&hl=en-US"><strong>Microsoft Store</strong></a> ·
  <a href="https://github.com/damt-xyz/eqho/releases/latest">Download</a> ·
  <a href="https://eqho.damt.xyz/">Website</a> ·
  <a href="docs/README.md">Docs</a> ·
  <a href="CHANGELOG.md">Changelog</a>
</p>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/readme/hero-dark.webp" />
    <img src="assets/readme/hero-light.webp" width="100%" alt="Eqho typing dictated words into a notes window while the listening pill moves with the voice" />
  </picture>
</p>

Press `Alt+Q` in any app, talk, and your words appear where your cursor is. Speech recognition runs strictly on your own graphics card or processor via `whisper.cpp` and `sherpa-onnx`, and optional local AI proofreading runs offline via `llama.cpp`, so your voice never leaves your computer. There is no account, no cloud service, and no word limit.

## What you get

- **Dictation into any app.** Word, your browser, chat, or a code editor: if you can type there, you can speak there. Text is pasted through a private clipboard that stays out of Windows clipboard history, or typed out. If you briefly click away from your text box and click back mid-thought, Eqho buffers your words and resumes pasting automatically.
- **A pill that never steals focus.** The floating listening pill breathes gently while listening and moves smoothly with your voice (Obsidian Dark and frosted Soft Ice Pebble Light themes). Hover or pin the under-pill bar to cancel quietly, switch language in a 3-column menu, or flip between Batch and Live.
- **Optional 100% offline Local AI Proofread.** Off by default. Enable in **Models -> Proofread (AI)** to stitch broken pauses, fix typos, and resolve spoken self-corrections using local Apache-2.0 Qwen GGUF models via `llama.cpp` (**Light Fix** or **Clear & Concise**). Every proofread entry keeps its verbatim original in History behind a `Proofread | Original` switch.
- **Batch or Live.** Batch pastes the whole thought when you stop (best paired with AI Proofread). Live types phrase by phrase while you talk.
- **Fast on any PC (GPU or CPU-only laptops).** Vulkan acceleration on NVIDIA, AMD, and Intel graphics cards, Metal on Macs, and blazing-fast local ONNX CPU models (NVIDIA Parakeet TDT & Moonshine, starting at 181 MB) for laptops without a dedicated GPU. Uses about 3.4 MB of memory while waiting in the tray.
- **21 curated, dictation-grade languages.** 17 tuned GPU & CPU languages plus 4 strong GPU-recommended languages, with starred Favorites pinned to the top and live mid-dictation switching.
- **Your words, your way.** Custom vocabulary (shared with speech recognition and proofreading), literal text replacements, and optional voice commands such as `"new line"`, `"period"`, and `"delete that"`.
- **Organized Models, Audio Tab & History.** Group speech models (`Mini`, `Light`, `Balanced`, `Turbo`, `Ultra`) by **GPU / CPU**, **Language**, or **Quality** with inline Model Details linking directly to Hugging Face. Open the **Audio** tab to transcribe pre-recorded `.wav`, `.mp3`, `.m4a`, `.ogg`, and `.flac` files offline with automatic language detection, filter local History by **Time** or **Model**, compare `Proofread | Original`, opt in to saving local WAV voice recordings with one-click **Play** and **Re-transcribe**, and send transcripts directly to Word, Markdown, or your favorite writer app. Includes a wrong-language alert chime and amber border if you start speaking in the wrong language.

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/readme/app-dark.webp" />
    <img src="assets/readme/app-light.webp" width="100%" alt="The Eqho dashboard with microphone, hotkey, language, custom vocabulary and delivery settings" />
  </picture>
</p>

## Install

- **[Microsoft Store](https://apps.microsoft.com/search/publisher?name=damt.xyz&hl=en-US) (Windows 10 and 11):** signed, updates itself, and supports development. It is a one-time purchase after a 15-day free trial, with no subscription.
- **[GitHub release](https://github.com/damt-xyz/eqho/releases/latest):** free and open source under AGPL-3.0.

| Platform | Download |
| --- | --- |
| Windows 10/11, 64-bit | `Eqho-Setup-0.9.6-win-x64.exe` (installer) or `Eqho-portable-0.9.6-win-x64.zip` |
| Linux x64 | `.AppImage`, `.deb` (Ubuntu, Debian, Mint), or `.tar.gz` |
| macOS | `.dmg` for Apple Silicon (`arm64`) or Intel (`x64`) |

On first run a short setup tests your microphone and downloads the voice model you pick; after that Eqho works offline. [Install and uninstall](docs/user/install.md) covers each platform, where your data lives, and updates.

## Privacy

Your audio and your text are never uploaded. Eqho goes online only to download a speech or proofreading model you choose and, if you opt in, to send anonymous usage stats (never audio or text). [Privacy](docs/user/privacy.md) has the details.

## Documentation

- [Install and uninstall](docs/user/install.md)
- [Features](docs/user/features.md)
- [Languages](docs/user/languages.md)
- [How it works under the hood](docs/user/how-it-works.md)
- [Privacy](docs/user/privacy.md)
- [FAQ](docs/user/faq.md)

[All docs](docs/README.md) has the full list, including building from source.

## Contributing

- Issues and pull requests are welcome; keep one feature or fix per pull request. See [CONTRIBUTING.md](CONTRIBUTING.md).
- Use conventional commits and add a `CHANGELOG.md` entry for anything user-visible.
- [Build from source](docs/development/build-from-source.md) has the steps; project conventions are in [AGENTS.md](AGENTS.md).

## Development & AI disclosure

Eqho is designed, directed, tested on real hardware, and maintained by [damt.xyz](https://damt.xyz) with extensive use of generative AI tools from start to finish: including application code, tests, documentation, packaging and CI automation, the website, store listing and marketing materials, and ongoing maintenance. Throughout, a real person steers the work and decides what is released.

At **runtime**, Eqho never connects to any cloud AI service. Speech recognition runs strictly offline via `whisper.cpp` and `sherpa-onnx` on your own GPU or CPU, deterministic text cleanup runs locally, and optional **Local AI Proofread** (off by default) runs strictly offline on your own device via `llama.cpp` with Apache-2.0 GGUF weights.

## License

Licensed under the [GNU Affero General Public License v3.0](LICENSE) (`AGPL-3.0-only`); see [NOTICE](NOTICE). Third-party components shipped with the compiled binaries, including `whisper.cpp`, `sherpa-onnx`, `llama.cpp`, Slint, and Phosphor Icons, keep their own licenses; see [THIRD_PARTY_NOTICES.txt](THIRD_PARTY_NOTICES.txt). Provided "as is", without warranty of any kind.

Copyright © 2026 [damt.xyz](https://damt.xyz) and contributors. The license covers the code. It doesn't cover the Eqho and damt.xyz names and logos, so forks should use their own.
