# Install and uninstall

Eqho runs on 64-bit Windows 10 (1809 or later) and Windows 11, Linux x64 and macOS (Apple Silicon and Intel).
There is no 32-bit build: local speech models need a 64-bit system.

## Microsoft Store (Windows)

Get Eqho from the [Microsoft Store](https://apps.microsoft.com/search/publisher?name=damt.xyz&hl=en-US). The Store version
is signed and updates itself, and buying the unlock supports development. It is free for 60 minutes of dictation every
7 days, with every feature. An optional one-time unlock ($9.99) removes the limit, with no subscription. It uses the
same local dictation engine as the GitHub build.

## GitHub downloads (free)

Every file below is on the [latest release](https://github.com/damt-xyz/eqho/releases/latest), free and open source
under AGPL-3.0, with no time limit and no licensing code. `<version>` stands for the number of the release.

### Windows

- `Eqho-Setup-<version>-win-x64.exe` (about 14 MB): per-user installer, no admin prompt.
- `Eqho-portable-<version>-win-x64.zip` (about 29 MB): unzip and run, nothing to install.

No Visual C++ Redistributable is needed. The GitHub builds are not code-signed yet, so Windows SmartScreen may warn on
the first run: choose **More info → Run anyway**.

Eqho is also listed on winget: `winget install eqho`. The winget package may lag behind the GitHub release.

### Linux

- `Eqho-<version>-linux-x64.AppImage`
- `Eqho-<version>-linux-x64.deb` for Ubuntu, Debian and Mint
- `Eqho-<version>-linux-x64.tar.gz`

They bundle whisper.cpp 1.9.6 with Vulkan GPU support and CPU backends for many processor types. Eqho captures the
microphone through PipeWire or PulseAudio and works on X11 and GNOME Wayland.

### macOS

- `Eqho-<version>-macos-arm64.dmg` for Apple Silicon (M1 to M4): Metal GPU, Apple Accelerate and NEON.
- `Eqho-<version>-macos-x64.dmg` for Intel Macs: Metal and Accelerate.

The macOS builds are ad-hoc signed. On first launch, right-click `Eqho.app` and choose **Open**, then grant
Microphone and Accessibility permissions in System Settings → Privacy & Security.

## First run

A short setup tests your microphone, picks your language, recommends a speech model for your hardware and downloads
it, and lets you try a first sentence. After the model download, Eqho works fully offline.

## Where your data lives

| | Windows | Linux | macOS |
| --- | --- | --- | --- |
| Settings and history | `%APPDATA%\Eqho` | `~/.config/Eqho` | `~/Library/Application Support/Eqho` |
| Voice models | `%LOCALAPPDATA%\Eqho\models` | `~/.cache/Eqho/models` | `~/Library/Caches/Eqho/models` |

Settings are in `settings.json` and history in `history.jsonl`; both stay compatible with 0.8.x profiles. The log is
`eqho.log` in the same folder.

## Updates

The Store version updates itself. For GitHub builds, download the new release; your settings and models are kept.

## Uninstall

- **Microsoft Store version:** uninstall it from Windows Settings → Apps.
- **Windows installer:** uninstall it from Windows Settings → Apps.
- **Portable, AppImage, tar.gz or dmg:** quit Eqho and delete the app.

To remove your data too, delete the folders in the table above.
