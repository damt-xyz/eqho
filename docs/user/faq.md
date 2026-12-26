# FAQ

**Is my audio uploaded anywhere?** No. Speech recognition (`whisper.cpp`, `sherpa-onnx`, `transcribe.cpp` and TinyASR) and text cleanup run 100% locally on your GPU or CPU. Eqho goes online only to download a model you select, and, only if you agree, to send anonymous usage stats and crash reports that never include audio or text. See [Privacy](privacy.md).

**Does it cost anything?** The GitHub downloads, winget, and source builds are free and open source under AGPL-3.0, with no trial, no word limits, and no licensing code. The Microsoft Store version is free for 60 minutes of dictation every 7 days, with every feature. An optional one-time unlock ($9.99) removes the limit, with no subscription. It is signed, updates itself, and supports development.

**Does it work on AMD or Intel graphics, or without a graphics card?** Yes. `whisper.cpp` with Vulkan accelerates NVIDIA, AMD Radeon, and Intel Arc graphics without extra downloads such as the CUDA Toolkit; Macs use Metal. On PCs with integrated graphics or no dedicated GPU, Eqho recommends small models that need no graphics card, most of them a download of about 35 MB.

**How do I turn a voice note into text?** On Windows, open the chat (WhatsApp, Messenger, Instagram or Telegram) in Chrome, Edge or Firefox and click the round Eqho button beside the note (**Transcribe**). It takes as long as the note plays, and nobody hears it. If it does not work, the card offers **Try again** and **Report issue**, which opens a page on GitHub with the technical details filled in. It holds no names, messages or sound, and nothing is sent until you press the button there. Anywhere else, also in the Telegram app for Windows, save it from the chat, then drop the file on the Eqho window. You can also right-click it: **Transcribe with Eqho** in the Windows installer version (on Windows 11 under **Show more options**), or **Open with** and then Eqho in the Store version, on macOS and on Linux.

**Does Eqho change what I said?** **Clean up speech** takes out "um", repeated words and spoken corrections such as "Monday, no, Friday". It uses fixed rules, not AI, so it never rephrases a sentence. The original stays in **History**, and you can turn the switch off in the Dictation tab.

**How many languages are supported?** Eqho offers **43 languages**, 11 of them with one small model so far, with starred Favorites synced between the **Language** tab and the 3-column mid-dictation language menu. See [Languages](languages.md).

**What do I need to run it?** A 64-bit system (Windows 10 1809 or later, Windows 11, Linux x64, or macOS) and 32 MB to 1.6 GB of disk space for a speech model. A dedicated graphics card helps but is not required.

**Can I change the hotkey?** Yes. `Alt+Q` is the default. Pick another shortcut in the Dictation tab and choose Toggle or Hold-to-Talk.

**Where are my settings and history?** In your user config folder, for example `%APPDATA%\Eqho` on Windows, never in the cloud. [Install and uninstall](install.md) lists every location.

**Linux: global hotkey and pasting on Wayland?** On GNOME Wayland, Eqho registers its hotkey through GNOME settings and pastes through the desktop portals; X11 works directly.
