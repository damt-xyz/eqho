# Languages of the Eqho website

Two separate lists. Neither is written down twice: the files below are the source.

| What | Where | Now |
| --- | --- | --- |
| Languages Eqho can dictate | `src/lib/languages.ts` | 43 (32 with two models, 11 with one), the same as `LANGUAGE_TIERS` in `rust/apps/eqho/eqho-core/src/settings.rs` |
| Languages the website speaks | `SITE_LANGS` in `src/lib/i18n.ts`, texts in `src/i18n/*.json` | 21 |
| Paused website translations | `ARCHIVED_SITE_LANGS`, `src/i18n/_archived/*.json` | 14 |

The rule for dictation languages is in `docs/user/languages.md`: at most 14 mistakes per 100 words.

## Pages

`src/pages/[...path].astro` builds every page in every website language. The list of pages is `LOCALIZED_PAGES` in
`src/lib/i18n.ts`. `/business/` and `/changelog/` are only in English, and so is `/privacy/` until
`PRIVACY_TRANSLATED` in `src/lib/features.ts` is true.

## Change a text

1. Change it in `src/i18n/en.json`, then in every other `src/i18n/<tag>.json`.
2. `clean.before` and `clean.after` show what "Clean up speech" does. They have to be what the app really does:
   `cargo test --manifest-path rust/Cargo.toml -p eqho-core --test website_example`.
3. `npm run check-i18n && npm run build`

## Add a dictation language

1. Add it to `LANGUAGE_TIERS` in the app.
2. Move its line in `src/lib/languages.ts` out of `ARCHIVED_LANGUAGES`, and copy its flag from
   `public/assets/flags/x/` to `public/assets/flags/`.
3. Change the numbers in the texts (`43`, `32`, `11`) in all `src/i18n/*.json`, and in `docs/user/languages.md`.

## Bring back a paused website language

Move its file from `src/i18n/_archived/` to `src/i18n/` and its line from `ARCHIVED_SITE_LANGS` to `SITE_LANGS`, then
translate everything that `npm run check-i18n` reports as missing.

## Pictures

The app pictures come from the UI tests: see `tools/site_pictures.py`. The icons in `src/icons/` are Phosphor's, the
same set as in the app.
