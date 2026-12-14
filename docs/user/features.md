# Features

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="../../assets/readme/app-dark.webp" />
  <img src="../../assets/readme/app-light.webp" width="100%" alt="The Eqho dashboard with microphone, hotkey, language, custom vocabulary and delivery settings" />
</picture>

## How dictation works

1. Click into any app where you want text.
2. Press **Alt+Q**. The floating pill appears and listens without stealing focus.
3. Speak naturally. Hover the pill, or pin the under-pill bar open, to cancel silently, switch language, or flip between Batch and Live.
4. Press **Alt+Q** again, or click the checkmark on the under-pill bar. Your words land in the focused app, cleaned up and capitalized.

Use toggle or hold-to-talk; the hotkey can be changed in the General tab. If you briefly click away from your text box mid-thought and click right back, Eqho buffers your words and resumes pasting automatically.

## Everything Eqho does

- **Dictation into any application** through a private clipboard paste (kept out of Windows Win+V history) or simulated Unicode typing, with per-app paste rules and non-blocking focus recovery.
- **Floating listening pill and under-pill bar.** The smooth vocal-cord pill breathes gently while listening and dances with your voice, with Obsidian Dark and frosted Soft Ice Pebble Light themes. The bar offers silent cancel, a live timer, a 3-column language menu with starred Favorites and recent chips, Batch/Live toggle, pin, and Done.
- **Optional 100% offline Local AI Proofread.** Off by default. Enable in **Models -> Proofread (AI)** to stitch broken pauses, fix typos, and resolve spoken self-corrections in **Light Fix** or **Clear & Concise** style using local GGUF models via `llama.cpp`. Every proofread entry keeps its verbatim original in History behind a `Proofread | Original` toggle.
- **Batch and Live delivery.** Batch commits the full thought when you stop (recommended when using AI Proofread); Live delivers phrase by phrase while speaking.
- **Curated 9-model speech catalog (`Mini` -> `Light` -> `Balanced` -> `Turbo` -> `Ultra`).** Vulkan/Metal GPU Whisper models (**Global Balanced**, **Global Turbo**, **English Ultra**, **Global Ultra**) plus ultra-fast ONNX CPU models (**English Turbo**, **European Turbo**, **English Light**) and compact fallbacks (**Global Mini**, **English Mini**). Group models by **GPU / CPU**, **Language**, or **Quality**, and click the top-right info icon on any card to inspect the underlying open-source model and Hugging Face page.
- **Transcript history:** searchable by keyword, date, or friendly model name; filterable by **Time period** and **Model**; includes `Proofread | Original` viewing, selectable text for partial copy, Recently Deleted trash retention, and one-click export.
- **Custom vocabulary, text replacements, and voice commands.** Teach Eqho names and jargon (shared with both speech recognition and local proofreading), fix recurring terms literally (safe for `C++`), and optionally say `"new line"`, `"period"`, or `"delete that"`.
- **Settings dashboard** with Obsidian dark, crisp light, and system themes, Liquid Glass overlay presets, and in-window UI zoom from 100% to 200%.
- **Volume ducking** lowers or mutes other audio while you dictate.

See [Languages](languages.md) for the curated 21-language list.
