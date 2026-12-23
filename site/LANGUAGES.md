# Eqho Website Languages Registry

This document tracks the exact language coverage published on `eqho.damt.xyz` and explains how to recall paused languages in future versions as local speech-to-text accuracy improves.

## Current Version (`v0.9.6`)

- **Active dictation languages:** **21 verified languages** (`17 Tuned` + `4 Strong`), matching `LANGUAGE_TIERS` in `rust/apps/eqho/eqho-core/src/settings.rs`.
- **Active website UI locales:** **21 matching locales** in `site/src/lib/i18n.ts` and `site/src/i18n/*.json`.
- **Archived dictation languages:** **78 languages** (`12 paused Strong` + `66 paused Experimental`), preserved in `site/src/lib/languages.ts`.
- **Archived website UI locales:** **14 locales**, preserved in `site/src/i18n/_archived/*.json` and `ARCHIVED_SITE_LANGS` in `site/src/lib/i18n.ts`.
- **Flag assets:** All SVG flags remain untouched in `site/public/assets/flags/` and `site/public/assets/flags/x/` so re-enabling any language requires zero asset recreation.

## Active 21 Languages (v0.9.6)

### Tuned for Dictation (17)

| Code | Endonym | Site Locale Tag |
| --- | --- | --- |
| `en` | English | `en` |
| `es` | Español | `es` |
| `de` | Deutsch | `de` |
| `it` | Italiano | `it` |
| `pt` | Português | `pt-BR` |
| `fr` | Français | `fr` |
| `nl` | Nederlands | `nl` |
| `pl` | Polski | `pl` |
| `ru` | Русский | `ru` |
| `uk` | Українська | `uk` |
| `bg` | Български | `bg` |
| `sk` | Slovenčina | `sk` |
| `zh` | 中文 | `zh-Hans` |
| `ja` | 日本語 | `ja` |
| `ko` | 한국어 | `ko` |
| `vi` | Tiếng Việt | `vi` |
| `id` | Bahasa Indonesia | `id` |

### Strong (4)

| Code | Endonym | Site Locale Tag |
| --- | --- | --- |
| `ar` | العربية | `ar` |
| `tr` | Türkçe | `tr` |
| `ms` | Bahasa Melayu | `ms` |
| `fi` | Suomi | `fi` |

## Archived Languages (Ready for Recall)

- **12 paused Strong languages** (in `ARCHIVED_STRONG_LANGUAGES` in `site/src/lib/languages.ts`): `sv, da, no, cs, ro, hu, el, hr, ca, hi, th, he`.
- **66 paused Experimental languages** (in `ARCHIVED_EXPERIMENTAL_LANGUAGES` in `site/src/lib/languages.ts`): `af` through `yo`.
- **14 paused website UI translations** (in `site/src/i18n/_archived/`): `sv, da, nb, cs, ro, hu, el, hr, ca, hi, th, he, mk, sr-Latn`.

## How to Recall a Language in a Future Release

When a future speech engine (e.g., newer Whisper, Parakeet, or Moonshine releases) achieves reliable real-world accuracy for a paused language:

1. **App:** Re-add the language entry to `LANGUAGE_TIERS` in `rust/apps/eqho/eqho-core/src/settings.rs` (and `PARAKEET_V3_LANGUAGES` in `modelstore.rs` if applicable).
2. **Website dictation list:** Move its `[code, endonym]` tuple in `site/src/lib/languages.ts` from `ARCHIVED_STRONG_LANGUAGES` or `ARCHIVED_EXPERIMENTAL_LANGUAGES` into `TUNED_LANGUAGES` or `STRONG_LANGUAGES`.
   - Note: For languages formerly in `ARCHIVED_EXPERIMENTAL_LANGUAGES`, copy its flag SVG from `site/public/assets/flags/x/<code>.svg` to `site/public/assets/flags/<code>.svg` if not already present.
3. **Website UI translation (optional):** Move `site/src/i18n/_archived/<tag>.json` back to `site/src/i18n/<tag>.json`, move its entry from `ARCHIVED_SITE_LANGS` back to `SITE_LANGS` in `site/src/lib/i18n.ts`, and sync any keys changed since `v0.9.6`.
4. **Update counts and verify:** Update the count strings in `site/src/i18n/*.json`, `site/src/pages/llms.txt.ts`, and this file, then run:
   ```bash
   cd site
   npm run check-i18n
   npm run build
   ```
