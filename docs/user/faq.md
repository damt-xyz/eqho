# FAQ

**Is my audio uploaded anywhere?** No. Speech recognition (`whisper.cpp` and `sherpa-onnx`) and optional local AI proofreading (`llama.cpp`, off by default) run 100% locally on your GPU or CPU. Eqho goes online only to download a model you select, and, only if you opt in, to send anonymous usage stats that never include audio or text. See [Privacy](privacy.md).

**Does it cost anything?** The GitHub downloads, winget, and source builds are free and open source under Apache-2.0, with no trial, no word limits, and no licensing code. The Microsoft Store version is a one-time purchase after a 15-day free trial, with no subscription; it is signed, updates itself, and supports development.

**Does it work on AMD or Intel graphics, or without a graphics card?** Yes. `whisper.cpp` with Vulkan accelerates NVIDIA, AMD Radeon, and Intel Arc graphics without extra downloads such as the CUDA Toolkit; Macs use Metal. On PCs with integrated graphics or no dedicated GPU, Eqho recommends fast local ONNX CPU models (**English Ultra**, **European Fast**, or **English Light**) or compact Whisper models.

**How does Local AI Proofread work?** It is optional and off by default. Turn it on in **Models -> Proofread (AI)** to run an offline Qwen GGUF model on your GPU or CPU via `llama.cpp`. It stitches broken pauses, fixes typos, and resolves mid-sentence self-corrections in **Light Fix** or **Clear & Concise** style (works best in **Batch** mode so it sees your full thought). Your verbatim original is always preserved in **History** behind a `Proofread | Original` switch.

**How many languages are supported?** Eqho focuses on **21 curated, empirically verified languages** (17 tuned for GPU & CPU + 4 strong GPU-recommended languages), with starred Favorites synced between **General -> Language** and the 3-column mid-dictation language menu. See [Languages](languages.md).

**What do I need to run it?** A 64-bit system (Windows 10 1809 or later, Windows 11, Linux x64, or macOS) and 118 MB to 1.6 GB of disk space for a speech model (plus 397 MB to 2.5 GB if you opt in to a local proofreading model). A dedicated graphics card helps but is not required.

**Can I change the hotkey?** Yes. `Alt+Q` is the default. Pick another shortcut in the General tab and choose Toggle or Hold-to-Talk.

**Where are my settings and history?** In your user config folder, for example `%APPDATA%\Eqho` on Windows, never in the cloud. [Install and uninstall](install.md) lists every location.

**Linux: global hotkey and pasting on Wayland?** On GNOME Wayland, Eqho registers its hotkey through GNOME settings and pastes through the desktop portals; X11 works directly.
