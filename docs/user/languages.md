# Languages

Eqho focuses on **21 curated, empirically verified languages** so every language in the picker delivers dependable dictation accuracy. Low-accuracy experimental languages were removed in `0.9.6` rather than shipping unreliable results.

You can star **Favorite languages** in **General -> Language** or directly inside the under-pill language menu to keep your most-used languages pinned at the top, and switch languages mid-dictation in a compact 3-column grid.

## Tuned (17 languages: GPU & CPU ready)

English, Spanish, German, Italian, Portuguese, French, Dutch, Polish, Russian, Ukrainian, Bulgarian, Slovak, Mandarin, Japanese, Korean, Vietnamese, Indonesian.

## Strong (4 languages: GPU recommended)

Arabic, Turkish, Malay, Finnish.

## Model language coverage

- **Global models (all 21 languages):** **Global Mini** (`small-q5`), **Global Balanced** (`large-v3-turbo-q5`), **Global Turbo** (`large-v3-turbo`), and **Global Ultra** (`large-v3`).
- **European CPU model (13 European languages):** **European Turbo** (`parakeet-tdt-v3`, fast ONNX CPU inference) covers Bulgarian, Dutch, English, Finnish, French, German, Italian, Polish, Portuguese, Russian, Slovak, Spanish, and Ukrainian.
- **English-only models:** **English Mini** (`small.en-q5`), **English Light** (`moonshine-base.en`), **English Turbo** (`parakeet-tdt-v2`), and **English Ultra** (`medium.en`). If you select a non-English language while an English-only model is active, Eqho automatically switches language to English or warns you to pick a multilingual model.
- **Local AI Proofread:** All 4 local proofreading models (`Smart Fix`, `Deep Polish`, `Steady Fix`, `Quick Fix`) support all 21 languages offline while preserving your active script and alphabet.
