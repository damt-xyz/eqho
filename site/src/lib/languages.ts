/**
 * Single source of truth for Eqho's dictation languages on the website.
 *
 * Eqho 1.0: 43 languages, the same as `LANGUAGE_TIERS` in `rust/apps/eqho/eqho-core/src/settings.rs`.
 * A language is only offered when a model for it makes at most 14 mistakes per 100 words
 * (see docs/user/languages.md). To add one: move its entry from `ARCHIVED_LANGUAGES`,
 * update the counts in `src/i18n/*.json`, then run `npm run check-i18n && npm run build`.
 * No flags: a language is not a country (docs/ai/DECISIONS.md).
 */

export const DICTATION_LANG_VERSION = '1.0.0';

/** 31 languages with two models to choose from. */
export const TWO_MODEL_LANGUAGES: [string, string][] = [
  ['en', 'English'], ['es', 'Español'], ['de', 'Deutsch'], ['it', 'Italiano'], ['pt', 'Português'],
  ['fr', 'Français'], ['nl', 'Nederlands'], ['pl', 'Polski'], ['ru', 'Русский'], ['uk', 'Українська'],
  ['bg', 'Български'], ['sk', 'Slovenčina'], ['cs', 'Čeština'], ['hr', 'Hrvatski'], ['ro', 'Română'],
  ['sv', 'Svenska'], ['sl', 'Slovenščina'], ['el', 'Ελληνικά'], ['zh', '中文'],
  ['ja', '日本語'], ['ko', '한국어'], ['vi', 'Tiếng Việt'], ['ar', 'العربية'], ['hi', 'हिन्दी'],
  ['id', 'Bahasa Indonesia'], ['fi', 'Suomi'], ['no', 'Norsk'], ['mk', 'Македонски'], ['sr', 'Српски'],
  ['tr', 'Türkçe'], ['ms', 'Bahasa Melayu'],
];

/** 12 languages with one model: the others we tried make too many mistakes, or are not better. */
export const ONE_MODEL_LANGUAGES: [string, string][] = [
  ['lv', 'Latviešu'], ['lt', 'Lietuvių'], ['et', 'Eesti'], ['hu', 'Magyar'], ['th', 'ไทย'],
  ['bs', 'Bosanski'], ['sq', 'Shqip'], ['az', 'Azərbaycan'], ['lo', 'ລາວ'], ['ur', 'اردو'],
  ['fa', 'فارسی'], ['da', 'Dansk'],
];

export const ACTIVE_LANGUAGE_COUNT = TWO_MODEL_LANGUAGES.length + ONE_MODEL_LANGUAGES.length;

/** Whisper languages Eqho does not offer, because no model is good enough yet (Whisper's `jw` is ISO `jv`). */
export const ARCHIVED_LANGUAGES: [string, string][] = [
  ['ca', 'Català'], ['he', 'עברית'], ['af', 'Afrikaans'], ['am', 'አማርኛ'], ['hy', 'Հայերեն'],
  ['as', 'অসমীয়া'], ['ba', 'Башҡорт'], ['eu', 'Euskara'], ['be', 'Беларуская'], ['bn', 'বাংলা'],
  ['br', 'Brezhoneg'], ['my', 'မြန်မာ'], ['fo', 'Føroyskt'], ['gl', 'Galego'], ['ka', 'ქართული'],
  ['gu', 'ગુજરાતી'], ['ht', 'Kreyòl ayisyen'], ['ha', 'Hausa'], ['haw', 'ʻŌlelo Hawaiʻi'], ['is', 'Íslenska'],
  ['jv', 'Jawa'], ['kn', 'ಕನ್ನಡ'], ['kk', 'Қазақ тілі'], ['km', 'ខ្មែរ'], ['la', 'Latina'],
  ['ln', 'Lingála'], ['lb', 'Lëtzebuergesch'], ['mg', 'Malagasy'], ['ml', 'മലയാളം'], ['mt', 'Malti'],
  ['mi', 'Māori'], ['mr', 'मराठी'], ['mn', 'Монгол'], ['ne', 'नेपाली'], ['nn', 'Norsk nynorsk'],
  ['oc', 'Occitan'], ['ps', 'پښتو'], ['pa', 'ਪੰਜਾਬੀ'], ['sa', 'संस्कृतम्'], ['sn', 'ChiShona'],
  ['sd', 'سنڌي'], ['si', 'සිංහල'], ['so', 'Soomaali'], ['su', 'Basa Sunda'], ['sw', 'Kiswahili'],
  ['tl', 'Tagalog'], ['tg', 'Тоҷикӣ'], ['ta', 'தமிழ்'], ['tt', 'Татар'], ['te', 'తెలుగు'],
  ['bo', 'བོད་སྐད་'], ['tk', 'Türkmen dili'], ['uz', 'Oʻzbek'], ['cy', 'Cymraeg'], ['yi', 'ייִדיש'],
  ['yo', 'Èdè Yorùbá'],
];
