<p align="center">
  <a href="https://eqho.damt.xyz/">
    <img src="assets/logo_64_dark.png" width="80" height="80" alt="Eqho app icon" />
  </a>
</p>

<h1 align="center">Eqho</h1>

<p align="center">Free, 100% offline voice-to-text dictation for Windows, Linux, and macOS.</p>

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

Press `Alt+Q` in any app, talk, and your words appear where your cursor is. Speech recognition runs strictly on your own graphics card or processor via `whisper.cpp`, `sherpa-onnx`, `transcribe.cpp` and TinyASR, so your voice never leaves your computer. There is no account, no cloud service, and no word limit.

## What you get

- **Dictation into any app.** Word, your browser, chat, or a code editor: if you can type there, you can speak there. Text is pasted through a private clipboard that stays out of Windows clipboard history, or typed out. If you briefly click away from your text box and click back mid-thought, Eqho buffers your words and resumes pasting automatically.
- **A pill that never steals focus.** The floating listening pill breathes gently while listening and moves smoothly with your voice (Obsidian Dark and frosted Soft Ice Pebble Light themes). Hover or pin the under-pill bar to cancel quietly, switch language in a 3-column menu, or flip between Batch and Live.
- **Clean text from natural speech.** Eqho takes out "um", repeated words and spoken corrections such as "Monday, no, Friday". Fixed rules do this on your computer, instantly and without a download. History keeps the original, so you can compare both or switch it off.
- **Batch or Live.** Batch pastes the whole thought when you stop (best for longer thoughts). Live types phrase by phrase while you talk.
- **Fast on any PC (GPU or CPU-only laptops).** Vulkan acceleration on NVIDIA, AMD, and Intel graphics cards, Metal on Macs, and small, fast models (TinyASR language packs from 32 MB, NVIDIA Parakeet TDT) for laptops without a dedicated GPU. Uses about 3.4 MB of memory while waiting in the tray.
- **43 languages, each with at most 14 wrong words per 100.** Measured on real recordings. 32 have a small and a bigger model to choose from, 11 have a small one so far, with starred Favorites pinned to the top and live mid-dictation switching.
- **Your words, your way.** Custom vocabulary, literal text replacements, and optional voice commands such as `"new line"`, `"period"`, and `"delete that"`.
- **Two clear choices per language.** Pick a language, then **Light** (fast and small) or **High quality** (most accurate). Eqho uses the right speech model for your computer and shows its size before you download it.
- **Audio files and voice notes to text.** Drop a recording on the window (MP3, M4A, WAV, OGG, Opus, FLAC and more). On Windows, a small button beside voice notes in WhatsApp, Messenger, Instagram and Telegram turns them into text, right in the chat.
- **History that stays with you.** Search what you dictated, compare it with the original, copy it, or send it to Word, Markdown or another app. Everything is kept on your computer only.

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/readme/app-dark.webp" />
    <img src="assets/readme/app-light.webp" width="100%" alt="The Eqho dashboard with microphone, hotkey, language, custom vocabulary and delivery settings" />
  </picture>
</p>

## Install

- **[Microsoft Store](https://apps.microsoft.com/search/publisher?name=damt.xyz&hl=en-US) (Windows 10 and 11):** signed, updates itself, and supports development. It is free for 60 minutes of dictation every 7 days, with every feature. An optional one-time unlock ($9.99) removes the limit. There is no subscription.
- **[GitHub release](https://github.com/damt-xyz/eqho/releases/latest):** free and open source under AGPL-3.0, without a time limit.

| Platform | Download |
| --- | --- |
| Windows 10/11, 64-bit | `Eqho-Setup-<version>-win-x64.exe` (installer) or `Eqho-portable-<version>-win-x64.zip` |
| Linux x64 | `.AppImage`, `.deb` (Ubuntu, Debian, Mint), or `.tar.gz` |
| macOS | `.dmg` for Apple Silicon (`arm64`) or Intel (`x64`) |

On first run a short setup tests your microphone and downloads the voice model you pick; after that Eqho works offline. [Install and uninstall](docs/user/install.md) covers each platform, where your data lives, and updates.

## Privacy

Your audio and your text are never uploaded. Eqho goes online only to download a speech model you choose and, only if you agree, to send anonymous usage stats and crash reports (never audio or text). [Privacy](docs/user/privacy.md) has the details.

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

At **runtime**, Eqho never connects to any cloud AI service. Speech recognition runs strictly offline via `whisper.cpp`, `sherpa-onnx`, `transcribe.cpp` and TinyASR on your own GPU or CPU, and text cleanup uses fixed rules, also on your computer.

## License

Licensed under the [GNU Affero General Public License v3.0](LICENSE) (`AGPL-3.0-only`); see [NOTICE](NOTICE). Third-party components shipped with the compiled binaries, including `whisper.cpp`, `sherpa-onnx`, `transcribe.cpp`, TinyASR, Slint, and Phosphor Icons, keep their own licenses; see [THIRD_PARTY_NOTICES.txt](THIRD_PARTY_NOTICES.txt). Provided "as is", without warranty of any kind.

Copyright © 2026 [damt.xyz](https://damt.xyz) and contributors. The license covers the code. It doesn't cover the Eqho and damt.xyz names and logos, so forks should use their own.
