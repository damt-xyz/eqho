/**
 * Single source of truth for Eqho's dictation languages on the website.
 *
 * Current release scope (Eqho v0.9.6):
 *   - 21 verified languages total (17 Tuned + 4 Strong)
 *   - 78 archived languages (12 paused Strong + 66 paused Experimental)
 *
 * How to recall a language in a future release when transcription quality improves:
 *   1. Move its `[code, endonym]` entry from `ARCHIVED_STRONG_LANGUAGES` or
 *      `ARCHIVED_EXPERIMENTAL_LANGUAGES` into `TUNED_LANGUAGES` or `STRONG_LANGUAGES`.
 *   2. Ensure the same code is re-enabled in `rust/apps/eqho/eqho-core/src/settings.rs`
 *      (`LANGUAGE_TIERS`). All SVG flags remain preserved in `public/assets/flags/`
 *      and `public/assets/flags/x/`.
 *   3. Update the language count strings in `src/i18n/*.json` and `src/pages/llms.txt.ts`,
 *      then run `npm run check-i18n && npm run build`.
 *
 * See `site/LANGUAGES.md` for full version history and recall notes.
 */

export const DICTATION_LANG_VERSION = '0.9.6';

/** 17 languages tuned for daily dictation (mirrors `LANGUAGE_TIERS` in eqho-core). */
export const TUNED_LANGUAGES: [string, string][] = [
  ['en', 'English'],
  ['es', 'Español'],
  ['de', 'Deutsch'],
  ['it', 'Italiano'],
  ['pt', 'Português'],
  ['fr', 'Français'],
  ['nl', 'Nederlands'],
  ['pl', 'Polski'],
  ['ru', 'Русский'],
  ['uk', 'Українська'],
  ['bg', 'Български'],
  ['sk', 'Slovenčina'],
  ['zh', '中文'],
  ['ja', '日本語'],
  ['ko', '한국어'],
  ['vi', 'Tiếng Việt'],
  ['id', 'Bahasa Indonesia'],
];

/** 4 additional verified languages with strong accuracy (mirrors `LANGUAGE_TIERS` in eqho-core). */
export const STRONG_LANGUAGES: [string, string][] = [
  ['ar', 'العربية'],
  ['tr', 'Türkçe'],
  ['ms', 'Bahasa Melayu'],
  ['fi', 'Suomi'],
];

/** Total active dictation languages shown on the website for the current version. */
export const ACTIVE_LANGUAGE_COUNT = TUNED_LANGUAGES.length + STRONG_LANGUAGES.length;

/**
 * Archived languages paused in v0.9.6 until local transcription accuracy meets Eqho's bar.
 * Kept here (alongside all SVG flags in `public/assets/flags/`) for effortless future recall.
 */
export const ARCHIVED_STRONG_LANGUAGES: [string, string][] = [
  ['sv', 'Svenska'],
  ['da', 'Dansk'],
  ['no', 'Norsk'],
  ['cs', 'Čeština'],
  ['ro', 'Română'],
  ['hu', 'Magyar'],
  ['el', 'Ελληνικά'],
  ['hr', 'Hrvatski'],
  ['ca', 'Català'],
  ['hi', 'हिन्दी'],
  ['th', 'ไทย'],
  ['he', 'עברית'],
];

/**
 * Archived experimental Whisper languages paused in v0.9.6 (66 languages; Whisper's `jw` is ISO `jv`).
 * Flags remain preserved in `public/assets/flags/x/`.
 */
export const ARCHIVED_EXPERIMENTAL_LANGUAGES: [string, string][] = [
  ['af', 'Afrikaans'], ['sq', 'Shqip'], ['am', 'አማርኛ'], ['hy', 'Հայերեն'], ['as', 'অসমীয়া'], ['az', 'Azərbaycan'],
  ['ba', 'Башҡорт'], ['eu', 'Euskara'], ['be', 'Беларуская'], ['bn', 'বাংলা'], ['bs', 'Bosanski'], ['br', 'Brezhoneg'],
  ['my', 'မြန်မာ'], ['et', 'Eesti'], ['fo', 'Føroyskt'], ['gl', 'Galego'], ['ka', 'ქართული'], ['gu', 'ગુજરાતી'],
  ['ht', 'Kreyòl ayisyen'], ['ha', 'Hausa'], ['haw', 'ʻŌlelo Hawaiʻi'], ['is', 'Íslenska'], ['jv', 'Jawa'], ['kn', 'ಕನ್ನಡ'],
  ['kk', 'Қазақ тілі'], ['km', 'ខ្មែរ'], ['lo', 'ລາວ'], ['la', 'Latina'], ['lv', 'Latviešu'], ['ln', 'Lingála'],
  ['lt', 'Lietuvių'], ['lb', 'Lëtzebuergesch'], ['mk', 'Македонски'], ['mg', 'Malagasy'], ['ml', 'മലയാളം'], ['mt', 'Malti'],
  ['mi', 'Māori'], ['mr', 'मराठी'], ['mn', 'Монгол'], ['ne', 'नेपाली'], ['nn', 'Norsk nynorsk'], ['oc', 'Occitan'],
  ['ps', 'پښتو'], ['fa', 'فارسی'], ['pa', 'ਪੰਜਾਬੀ'], ['sa', 'संस्कृतम्'], ['sr', 'Српски'], ['sn', 'ChiShona'],
  ['sd', 'سنڌي'], ['si', 'සිංහල'], ['sl', 'Slovenščina'], ['so', 'Soomaali'], ['su', 'Basa Sunda'], ['sw', 'Kiswahili'],
  ['tl', 'Tagalog'], ['tg', 'Тоҷикӣ'], ['ta', 'தமிழ்'], ['tt', 'Татар'], ['te', 'తెలుగు'], ['bo', 'བོད་སྐད་'],
  ['tk', 'Türkmen dili'], ['ur', 'اردو'], ['uz', 'Oʻzbek'], ['cy', 'Cymraeg'], ['yi', 'ייִדיש'], ['yo', 'Èdè Yorùbá'],
];

export const ARCHIVED_LANGUAGE_COUNT =
  ARCHIVED_STRONG_LANGUAGES.length + ARCHIVED_EXPERIMENTAL_LANGUAGES.length;
