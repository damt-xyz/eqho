//! User preferences persisted to a JSON config file, with 0.8.11 compatibility.

use std::collections::BTreeMap;
use std::fs::{self, OpenOptions};
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Condvar, Mutex, MutexGuard, OnceLock};
use std::thread;
use std::time::Duration;

use serde::{Deserialize, Serialize};
use serde_json::Value;
use thiserror::Error;

/// Default per-user config folder name (`%APPDATA%\Eqho` on Windows).
pub const DEFAULT_CONFIG_DIR_NAME: &str = "Eqho";

pub const HOTKEY_MODES: [&str; 2] = ["toggle", "hold"];

pub const DELIVERY_MODES: [&str; 2] = ["batch", "live"];

pub const MAX_RECENT_LANGUAGES: usize = 8;

pub const OVERLAY_POSITIONS: [&str; 6] = [
    "bottom-center",
    "top-center",
    "top-left",
    "top-right",
    "bottom-left",
    "bottom-right",
];

pub const OVERLAY_MONITORS: [&str; 3] = ["active", "cursor", "primary"];

pub const OVERLAY_FONT_FAMILIES: [&str; 6] = [
    "segoe",
    "bahnschrift",
    "arial",
    "verdana",
    "georgia",
    "consolas",
];

pub const OVERLAY_FONT_STYLES: [&str; 4] = ["regular", "bold", "italic", "bold-italic"];

/// Subtitle readability treatments applied when the Subtitles overlay mode is active.
pub const OVERLAY_SUBTITLE_STYLES: [&str; 4] = ["none", "outline", "box", "shadow"];

/// Normalize a subtitle readability style into one of [`OVERLAY_SUBTITLE_STYLES`].
pub fn normalize_overlay_subtitle_style(raw: &str) -> &'static str {
    match raw.trim().to_ascii_lowercase().as_str() {
        "outline" | "stroke" => "outline",
        "box" | "backdrop" | "caption" | "caption-box" => "box",
        "shadow" | "drop-shadow" | "dropshadow" => "shadow",
        _ => "none",
    }
}

/// Default text-box Apple-glass blur strength percentage (`0..=100`; `0` = Off by default).
pub const DEFAULT_OVERLAY_PANEL_BLUR: i32 = 0;

/// Parse a legacy text-box blur label (`"off"` / `"soft"` / `"frosted"`) or numeric string into `0..=100`.
pub fn parse_overlay_panel_blur_str(raw: &str) -> i32 {
    let trimmed = raw.trim().to_ascii_lowercase();
    if let Ok(n) = trimmed.parse::<i32>() {
        return n.clamp(0, 100);
    }
    if let Ok(f) = trimmed.parse::<f64>()
        && f.is_finite()
    {
        return (f.round() as i32).clamp(0, 100);
    }
    match trimmed.as_str() {
        "off" | "none" => 0,
        "soft" | "light" => 45,
        "frosted" | "acrylic" | "strong" | "high" | "glass" => 80,
        _ => DEFAULT_OVERLAY_PANEL_BLUR,
    }
}

fn deserialize_panel_blur<'de, D>(deserializer: D) -> Result<i32, D::Error>
where
    D: serde::Deserializer<'de>,
{
    let val = Value::deserialize(deserializer)?;
    Ok(coerce_panel_blur(&val, DEFAULT_OVERLAY_PANEL_BLUR))
}

fn coerce_panel_blur(val: &Value, default: i32) -> i32 {
    match val {
        Value::Number(n) => {
            if let Some(i) = n.as_i64() {
                (i as i32).clamp(0, 100)
            } else if let Some(f) = n.as_f64().filter(|f| f.is_finite()) {
                (f.round() as i32).clamp(0, 100)
            } else {
                default
            }
        }
        Value::String(s) => parse_overlay_panel_blur_str(s),
        _ => default,
    }
}

/// Normalize an overlay text font family key into one of [`OVERLAY_FONT_FAMILIES`].
pub fn normalize_overlay_font_family(raw: &str) -> &'static str {
    match raw.trim().to_ascii_lowercase().as_str() {
        "bahnschrift" | "din" => "bahnschrift",
        "arial" | "helvetica" => "arial",
        "verdana" => "verdana",
        "georgia" | "serif" => "georgia",
        "consolas" | "mono" | "monospace" => "consolas",
        _ => "segoe",
    }
}

/// Normalize an overlay text font style key into one of [`OVERLAY_FONT_STYLES`].
pub fn normalize_overlay_font_style(raw: &str) -> &'static str {
    match raw.trim().to_ascii_lowercase().as_str() {
        "bold" => "bold",
        "italic" | "oblique" => "italic",
        "bold-italic" | "bold italic" | "bold_italic" => "bold-italic",
        _ => "regular",
    }
}

/// Snapshot of overlay appearance & behavior settings used for presets and custom saved presets.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct OverlayPreset {
    pub overlay_enabled: bool,
    pub overlay_show_text: bool,
    pub overlay_show_level: bool,
    pub overlay_controls_enabled: bool,
    pub overlay_controls_pinned: bool,
    pub overlay_monitor: String,
    pub overlay_position: String,
    pub overlay_pill_scale: f64,
    pub overlay_opacity: f64,
    pub overlay_panel_opacity: f64,
    #[serde(deserialize_with = "deserialize_panel_blur")]
    pub overlay_panel_blur: i32,
    pub overlay_font_size: i32,
    pub overlay_font_family: String,
    pub overlay_font_style: String,
    pub overlay_subtitle_style: String,
}

impl Default for OverlayPreset {
    fn default() -> Self {
        Self {
            overlay_enabled: true,
            overlay_show_text: true,
            overlay_show_level: true,
            overlay_controls_enabled: true,
            overlay_controls_pinned: false,
            overlay_monitor: "active".to_owned(),
            overlay_position: "bottom-center".to_owned(),
            overlay_pill_scale: 0.8,
            overlay_opacity: 0.95,
            overlay_panel_opacity: 0.80,
            overlay_panel_blur: DEFAULT_OVERLAY_PANEL_BLUR,
            overlay_font_size: 14,
            overlay_font_family: "segoe".to_owned(),
            overlay_font_style: "regular".to_owned(),
            overlay_subtitle_style: "none".to_owned(),
        }
    }
}

impl OverlayPreset {
    /// Clamp numeric ranges and normalize enum strings in place.
    #[must_use]
    pub fn sanitized(mut self) -> Self {
        let m = self.overlay_monitor.trim().to_ascii_lowercase();
        self.overlay_monitor = if OVERLAY_MONITORS.contains(&m.as_str()) {
            m
        } else {
            "active".to_owned()
        };
        let p = self.overlay_position.trim().to_ascii_lowercase();
        self.overlay_position = if OVERLAY_POSITIONS.contains(&p.as_str()) {
            p
        } else {
            "bottom-center".to_owned()
        };
        self.overlay_pill_scale = if self.overlay_pill_scale.is_finite() {
            self.overlay_pill_scale.clamp(0.6, 1.4)
        } else {
            0.8
        };
        self.overlay_opacity = if self.overlay_opacity.is_finite() {
            self.overlay_opacity.clamp(0.3, 1.0)
        } else {
            0.95
        };
        self.overlay_panel_opacity = if self.overlay_panel_opacity.is_finite() {
            self.overlay_panel_opacity.clamp(0.0, 1.0)
        } else {
            0.80
        };
        self.overlay_panel_blur = self.overlay_panel_blur.clamp(0, 100);
        self.overlay_font_size = self.overlay_font_size.clamp(10, 28);
        self.overlay_font_family =
            normalize_overlay_font_family(&self.overlay_font_family).to_owned();
        self.overlay_font_style =
            normalize_overlay_font_style(&self.overlay_font_style).to_owned();
        self.overlay_subtitle_style =
            normalize_overlay_subtitle_style(&self.overlay_subtitle_style).to_owned();
        self
    }

    /// Look up a built-in overlay preset (`"default"`, `"glass"`, `"subtitles"`, `"compact"`).
    #[must_use]
    pub fn builtin(key: &str) -> Option<Self> {
        match key.trim().to_ascii_lowercase().as_str() {
            "default" => Some(Self::default()),
            "glass" => Some(Self {
                overlay_pill_scale: 0.8,
                overlay_opacity: 0.95,
                overlay_panel_opacity: 0.45,
                overlay_panel_blur: 80,
                overlay_font_size: 15,
                overlay_font_family: "segoe".to_owned(),
                overlay_font_style: "regular".to_owned(),
                overlay_subtitle_style: "none".to_owned(),
                ..Self::default()
            }),
            "subtitles" => Some(Self {
                overlay_pill_scale: 0.7,
                overlay_opacity: 0.95,
                overlay_panel_opacity: 0.0,
                overlay_panel_blur: 0,
                overlay_font_size: 18,
                overlay_font_family: "arial".to_owned(),
                overlay_font_style: "bold".to_owned(),
                overlay_subtitle_style: "outline".to_owned(),
                ..Self::default()
            }),
            "compact" => Some(Self {
                overlay_pill_scale: 0.6,
                overlay_opacity: 0.95,
                overlay_panel_opacity: 0.85,
                overlay_panel_blur: 0,
                overlay_font_size: 12,
                overlay_font_family: "consolas".to_owned(),
                overlay_font_style: "regular".to_owned(),
                overlay_subtitle_style: "none".to_owned(),
                ..Self::default()
            }),
            _ => None,
        }
    }
}

pub const VOLUME_DUCK_OPTIONS: [(&str, Option<f32>); 5] = [
    ("off", None),
    ("50%", Some(0.5)),
    ("25%", Some(0.25)),
    ("10%", Some(0.10)),
    ("mute", Some(0.0)),
];

pub const HISTORY_TRASH_OPTIONS: [(&str, i32); 5] = [
    ("7 days", 7),
    ("14 days", 14),
    ("30 days", 30),
    ("90 days", 90),
    ("Never", 0),
];

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum LanguageTier {
    Tuned,
    Strong,
    Experimental,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct LanguageEntry {
    pub code: &'static str,
    pub name: &'static str,
    pub tier: LanguageTier,
}

/// All languages Eqho offers. Each has a model with a word error rate of at most 14% on read sentences
/// (characters instead of words in Chinese, Japanese, Korean, Thai and Lao):
/// - Tuned: GPU + CPU ready (27)
/// - Strong: GPU recommended (5)
/// - Experimental: only one small model so far, see [`has_one_small_model`]
pub const LANGUAGE_TIERS: &[LanguageEntry] = &[
    // Tuned: GPU + CPU ready (27)
    LanguageEntry { code: "en", name: "English", tier: LanguageTier::Tuned },
    LanguageEntry { code: "es", name: "Spanish", tier: LanguageTier::Tuned },
    LanguageEntry { code: "de", name: "German", tier: LanguageTier::Tuned },
    LanguageEntry { code: "it", name: "Italian", tier: LanguageTier::Tuned },
    LanguageEntry { code: "pt", name: "Portuguese", tier: LanguageTier::Tuned },
    LanguageEntry { code: "fr", name: "French", tier: LanguageTier::Tuned },
    LanguageEntry { code: "nl", name: "Dutch", tier: LanguageTier::Tuned },
    LanguageEntry { code: "pl", name: "Polish", tier: LanguageTier::Tuned },
    LanguageEntry { code: "ru", name: "Russian", tier: LanguageTier::Tuned },
    LanguageEntry { code: "uk", name: "Ukrainian", tier: LanguageTier::Tuned },
    LanguageEntry { code: "bg", name: "Bulgarian", tier: LanguageTier::Tuned },
    LanguageEntry { code: "sk", name: "Slovak", tier: LanguageTier::Tuned },
    LanguageEntry { code: "cs", name: "Czech", tier: LanguageTier::Tuned },
    LanguageEntry { code: "hr", name: "Croatian", tier: LanguageTier::Tuned },
    LanguageEntry { code: "ro", name: "Romanian", tier: LanguageTier::Tuned },
    LanguageEntry { code: "sv", name: "Swedish", tier: LanguageTier::Tuned },
    LanguageEntry { code: "da", name: "Danish", tier: LanguageTier::Tuned },
    LanguageEntry { code: "sl", name: "Slovenian", tier: LanguageTier::Tuned },
    LanguageEntry { code: "el", name: "Greek", tier: LanguageTier::Tuned },
    LanguageEntry { code: "zh", name: "Mandarin", tier: LanguageTier::Tuned },
    LanguageEntry { code: "ja", name: "Japanese", tier: LanguageTier::Tuned },
    LanguageEntry { code: "ko", name: "Korean", tier: LanguageTier::Tuned },
    LanguageEntry { code: "vi", name: "Vietnamese", tier: LanguageTier::Tuned },
    LanguageEntry { code: "ar", name: "Arabic", tier: LanguageTier::Tuned },
    LanguageEntry { code: "hi", name: "Hindi", tier: LanguageTier::Tuned },
    LanguageEntry { code: "id", name: "Indonesian", tier: LanguageTier::Tuned },
    LanguageEntry { code: "fi", name: "Finnish", tier: LanguageTier::Tuned },
    // Strong: GPU recommended (5)
    LanguageEntry { code: "no", name: "Norwegian", tier: LanguageTier::Strong },
    LanguageEntry { code: "mk", name: "Macedonian", tier: LanguageTier::Strong },
    LanguageEntry { code: "sr", name: "Serbian", tier: LanguageTier::Strong },
    LanguageEntry { code: "tr", name: "Turkish", tier: LanguageTier::Strong },
    LanguageEntry { code: "ms", name: "Malay", tier: LanguageTier::Strong },
    // Experimental: one small model, no bigger one that is good enough yet
    LanguageEntry { code: "lv", name: "Latvian", tier: LanguageTier::Experimental },
    LanguageEntry { code: "lt", name: "Lithuanian", tier: LanguageTier::Experimental },
    LanguageEntry { code: "et", name: "Estonian", tier: LanguageTier::Experimental },
    LanguageEntry { code: "hu", name: "Hungarian", tier: LanguageTier::Experimental },
    LanguageEntry { code: "th", name: "Thai", tier: LanguageTier::Experimental },
    LanguageEntry { code: "bs", name: "Bosnian", tier: LanguageTier::Experimental },
    LanguageEntry { code: "sq", name: "Albanian", tier: LanguageTier::Experimental },
    LanguageEntry { code: "az", name: "Azerbaijani", tier: LanguageTier::Experimental },
    LanguageEntry { code: "lo", name: "Lao", tier: LanguageTier::Experimental },
    LanguageEntry { code: "ur", name: "Urdu", tier: LanguageTier::Experimental },
    LanguageEntry { code: "fa", name: "Persian", tier: LanguageTier::Experimental },
];

/// `true` for languages that only have their small TinyASR pack. A weak model would be worse than
/// none, so there is no "High quality" until a good one exists.
#[must_use]
pub fn has_one_small_model(code: &str) -> bool {
    LANGUAGE_TIERS
        .iter()
        .any(|entry| entry.code == code && entry.tier == LanguageTier::Experimental)
}

pub fn supported_language_name(code: &str) -> Option<&'static str> {
    LANGUAGE_TIERS
        .iter()
        .find(|entry| entry.code == code)
        .map(|entry| entry.name)
}

/// Languages an earlier version offered. When one leaves [`LANGUAGE_TIERS`] it belongs here, so
/// people who used it are told by name.
pub const RETIRED_LANGUAGES: &[(&str, &str)] = &[
    ("af", "Afrikaans"),
    ("am", "Amharic"),
    ("hy", "Armenian"),
    ("as", "Assamese"),
    ("ba", "Bashkir"),
    ("eu", "Basque"),
    ("be", "Belarusian"),
    ("bn", "Bengali"),
    ("br", "Breton"),
    ("my", "Burmese"),
    ("ca", "Catalan"),
    ("fo", "Faroese"),
    ("gl", "Galician"),
    ("ka", "Georgian"),
    ("gu", "Gujarati"),
    ("ht", "Haitian Creole"),
    ("ha", "Hausa"),
    ("haw", "Hawaiian"),
    ("he", "Hebrew"),
    ("is", "Icelandic"),
    ("jw", "Javanese"),
    ("kn", "Kannada"),
    ("kk", "Kazakh"),
    ("km", "Khmer"),
    ("la", "Latin"),
    ("ln", "Lingala"),
    ("lb", "Luxembourgish"),
    ("mg", "Malagasy"),
    ("ml", "Malayalam"),
    ("mt", "Maltese"),
    ("mr", "Marathi"),
    ("mn", "Mongolian"),
    ("mi", "Māori"),
    ("ne", "Nepali"),
    ("nn", "Norwegian Nynorsk"),
    ("oc", "Occitan"),
    ("ps", "Pashto"),
    ("pa", "Punjabi"),
    ("sa", "Sanskrit"),
    ("sn", "Shona"),
    ("sd", "Sindhi"),
    ("si", "Sinhala"),
    ("so", "Somali"),
    ("su", "Sundanese"),
    ("sw", "Swahili"),
    ("tl", "Tagalog"),
    ("tg", "Tajik"),
    ("ta", "Tamil"),
    ("tt", "Tatar"),
    ("te", "Telugu"),
    ("bo", "Tibetan"),
    ("tk", "Turkmen"),
    ("uz", "Uzbek"),
    ("cy", "Welsh"),
    ("yi", "Yiddish"),
    ("yo", "Yoruba"),
];

#[must_use]
pub fn retired_language_name(code: &str) -> Option<&'static str> {
    RETIRED_LANGUAGES
        .iter()
        .find(|(c, _)| *c == code)
        .map(|(_, name)| *name)
}

/// Native (own) display name for each supported dictation language, matching Eqho Android.
#[must_use]
pub fn language_own_name(code: &str) -> &'static str {
    match code.trim().to_ascii_lowercase().as_str() {
        "en" => "English",
        "es" => "Español",
        "de" => "Deutsch",
        "it" => "Italiano",
        "pt" => "Português",
        "fr" => "Français",
        "nl" => "Nederlands",
        "pl" => "Polski",
        "ru" => "Русский",
        "uk" => "Українська",
        "bg" => "Български",
        "sk" => "Slovenčina",
        "cs" => "Čeština",
        "hr" => "Hrvatski",
        "ro" => "Română",
        "sv" => "Svenska",
        "no" => "Norsk",
        "da" => "Dansk",
        "sl" => "Slovenščina",
        "mk" => "Македонски",
        "sr" => "Srpski",
        "el" => "Ελληνικά",
        "hi" => "हिन्दी",
        "fi" => "Suomi",
        "zh" => "中文",
        "ja" => "日本語",
        "ko" => "한국어",
        "vi" => "Tiếng Việt",
        "id" => "Bahasa Indonesia",
        "ar" => "العربية",
        "tr" => "Türkçe",
        "ms" => "Bahasa Melayu",
        "lv" => "Latviešu",
        "lt" => "Lietuvių",
        "et" => "Eesti",
        "hu" => "Magyar",
        "th" => "ไทย",
        "bs" => "Bosanski",
        "sq" => "Shqip",
        "az" => "Azərbaycanca",
        "lo" => "ລາວ",
        "ur" => "اردو",
        "fa" => "فارسی",
        _ => supported_language_name(code).unwrap_or("English"),
    }
}

pub fn is_english_only_model(model_key: &str) -> bool {
    model_key.starts_with("distil")
        || model_key == "parakeet-110m-en"
        || model_key == "parakeet-tdt-v2"
        || model_key.ends_with(".en")
        || model_key.contains(".en-")
}

pub fn volume_duck_level(option: &str) -> Option<f32> {
    VOLUME_DUCK_OPTIONS
        .iter()
        .find(|(k, _)| *k == option)
        .and_then(|(_, v)| *v)
}

/// Opt-in consent for crash reports (completely separate from usage analytics).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum CrashReportsConsent {
    /// Ask once via a calm corner card on the next start after a crash (default).
    #[default]
    Ask,
    /// Send scrubbed crash reports automatically (capped at 5/day).
    Always,
    /// Never write or send crash reports, and delete any waiting reports.
    Never,
}

impl CrashReportsConsent {
    /// Leniently parse a persisted or UI string (`"ask"`, `"always"`, `"never"`).
    #[must_use]
    pub fn parse_lenient(raw: &str) -> Self {
        match raw.trim().to_ascii_lowercase().as_str() {
            "always" | "always_send" | "always-send" => Self::Always,
            "never" | "never_send" | "never-send" | "off" | "disabled" => Self::Never,
            _ => Self::Ask,
        }
    }

    /// Stable lowercase tag stored in `settings.json`.
    #[must_use]
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::Ask => "ask",
            Self::Always => "always",
            Self::Never => "never",
        }
    }

    /// Settings selector index (`0` = Ask each time, `1` = Always send, `2` = Never send).
    #[must_use]
    pub const fn ui_index(self) -> i32 {
        match self {
            Self::Ask => 0,
            Self::Always => 1,
            Self::Never => 2,
        }
    }

    /// Convert from Settings selector index (`0` = Ask, `1` = Always, `2` = Never).
    #[must_use]
    pub const fn from_ui_index(index: i32) -> Self {
        match index {
            1 => Self::Always,
            2 => Self::Never,
            _ => Self::Ask,
        }
    }
}

/// Normalize a dictation delivery mode string (`"live"` -> `"live"`,
/// anything else -> `"batch"`), case-insensitively.
pub fn normalize_delivery_mode(raw: &str) -> &'static str {
    if raw.trim().eq_ignore_ascii_case("live") {
        "live"
    } else {
        "batch"
    }
}

pub const MAX_EXPORT_TARGETS: usize = 6;

/// A user-added document format or writer/reader app destination shown alongside the built-in
/// 1-click Word (`.docx`) button on History rows.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExportTarget {
    pub id: String,
    pub name: String,
    /// Document format (`"docx"`, `"md"`, `"txt"`, `"rtf"`) or a [`crate::share::ShareTarget`].
    pub format: String,
    /// Optional path to a writer/reader executable (empty = OS default app for `format`).
    #[serde(default)]
    pub app_path: String,
}

#[derive(Debug, Error)]
pub enum SettingsError {
    #[error("I/O error: {0}")]
    Io(#[from] std::io::Error),
    #[error("JSON serialization error: {0}")]
    Json(#[from] serde_json::Error),
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Settings {
    pub language: String,
    pub hotkey: String,
    pub hotkey_mode: String,
    pub hotkey_backend: String,
    pub model_size: String,
    pub model_dir: String,
    pub audio_device: Option<i32>,
    pub auto_paste: bool,
    pub overlay_enabled: bool,
    pub overlay_show_text: bool,
    pub overlay_monitor: String,
    pub overlay_opacity: f64,
    pub overlay_font_size: i32,
    pub overlay_font_family: String,
    pub overlay_font_style: String,
    pub overlay_subtitle_style: String,
    pub overlay_position: String,
    pub overlay_show_level: bool,
    pub overlay_pill_scale: f64,
    pub overlay_panel_opacity: f64,
    #[serde(deserialize_with = "deserialize_panel_blur")]
    pub overlay_panel_blur: i32,
    pub overlay_custom_preset: Option<OverlayPreset>,
    pub volume_duck: String,
    pub start_with_windows: bool,
    pub theme: String,
    pub ui_scale: f64,
    pub history_enabled: bool,
    /// Days to retain soft-deleted History items in Trash before permanent deletion (`0` = never auto-delete).
    pub history_trash_days: i32,
    pub initial_prompt: String,
    pub replacements: BTreeMap<String, String>,
    pub voice_commands: bool,
    pub sound_feedback: bool,
    /// Play a gentle periodic beep (~4s) when spoken audio strongly mismatches the selected language.
    pub wrong_language_alert: bool,
    /// Show a button beside voice notes in other apps that writes them down (Windows).
    pub voice_note_button: bool,
    /// Programs such as `chrome.exe` that never get this button.
    pub voice_note_hidden_apps: Vec<String>,
    /// Opt-in: save a local 16 kHz mono WAV recording for each dictation (for replay/re-transcribe).
    pub save_voice_recordings: bool,
    /// User-added document formats or writer/reader apps shown next to the built-in Word button in History.
    #[serde(default)]
    pub export_targets: Vec<ExportTarget>,
    pub format_cleanup: bool,
    /// Remove "um", stutters and simple self-corrections ("Monday, no, Tuesday") with the rules in
    /// [`crate::spoken`]. History keeps the original whenever something was removed.
    pub clean_up_speech: bool,
    pub engine_backend: String,
    pub vad_sensitivity: f64,
    pub paste_rules: BTreeMap<String, String>,
    pub onboarding_done: bool,
    pub tour_done: bool,
    pub slow_hint_shown_for: String,
    pub delivery_mode: String,
    pub overlay_controls_enabled: bool,
    pub overlay_controls_pinned: bool,
    pub recent_languages: Vec<String>,
    /// User-starred favorite languages pinned to the top of both the floating pill picker and
    /// Dashboard General -> Language dropdown.
    #[serde(default)]
    pub favorite_languages: Vec<String>,
    /// Strictly opt-in anonymous daily summary usage analytics (PostHog EU). Defaults to `false`.
    #[serde(default)]
    pub analytics_enabled: bool,
    /// Opt-in crash-report consent (`ask` | `always` | `never`). Separate from usage analytics.
    #[serde(default)]
    pub crash_reports: CrashReportsConsent,
    /// Chosen dictation quality tier on the Language tab (`""` = auto default, `"light"`, `"high"`).
    #[serde(default)]
    pub dictation_quality: String,
    /// Per-language writing-system preference for multi-script languages (e.g. `"mk" -> "latin-casual"`,
    /// `"sr" -> "cyrillic"`, `"zh" -> "traditional"`).
    #[serde(default)]
    pub language_scripts: BTreeMap<String, String>,
    /// Owned `language|quality` entries shown in the grouped Downloaded list (e.g. `"en|high"`).
    #[serde(default)]
    pub downloaded_cards: Vec<String>,
    /// The model each owned card had, as `language|quality|gpu` or `...|cpu` and the model key. An
    /// update that puts another model on the card is noticed by it.
    #[serde(default)]
    pub card_models: BTreeMap<String, String>,
    /// The dictation language an update removed, until the user has seen the message about it.
    #[serde(default)]
    pub removed_language: String,
}

impl Default for Settings {
    fn default() -> Self {
        Self {
            language: "en".to_owned(),
            hotkey: "alt+q".to_owned(),
            hotkey_mode: "toggle".to_owned(),
            hotkey_backend: "auto".to_owned(),
            model_size: "large-v3-turbo-q5".to_owned(),
            model_dir: String::new(),
            audio_device: None,
            auto_paste: true,
            overlay_enabled: true,
            overlay_show_text: true,
            overlay_monitor: "active".to_owned(),
            overlay_opacity: 0.95,
            overlay_font_size: 14,
            overlay_font_family: "segoe".to_owned(),
            overlay_font_style: "regular".to_owned(),
            overlay_subtitle_style: "none".to_owned(),
            overlay_position: "bottom-center".to_owned(),
            overlay_show_level: true,
            overlay_pill_scale: 0.8,
            overlay_panel_opacity: 0.80,
            overlay_panel_blur: DEFAULT_OVERLAY_PANEL_BLUR,
            overlay_custom_preset: None,
            volume_duck: "off".to_owned(),
            start_with_windows: false,
            theme: "dark".to_owned(),
            ui_scale: 1.25,
            history_enabled: true,
            history_trash_days: 30,
            initial_prompt: String::new(),
            replacements: BTreeMap::new(),
            voice_commands: false,
            sound_feedback: true,
            wrong_language_alert: true,
            voice_note_button: true,
            voice_note_hidden_apps: Vec::new(),
            save_voice_recordings: false,
            export_targets: Vec::new(),
            format_cleanup: true,
            clean_up_speech: true,
            engine_backend: "auto".to_owned(),
            vad_sensitivity: 1.0,
            paste_rules: BTreeMap::new(),
            onboarding_done: false,
            tour_done: false,
            slow_hint_shown_for: String::new(),
            delivery_mode: "batch".to_owned(),
            overlay_controls_enabled: true,
            overlay_controls_pinned: false,
            recent_languages: Vec::new(),
            favorite_languages: Vec::new(),
            analytics_enabled: false,
            crash_reports: CrashReportsConsent::Ask,
            dictation_quality: String::new(),
            language_scripts: BTreeMap::new(),
            downloaded_cards: Vec::new(),
            card_models: BTreeMap::new(),
            removed_language: String::new(),
        }
    }
}

static TMP_COUNTER: AtomicU64 = AtomicU64::new(0);

/// Settings on their way to the disk. While the disk is busy (a model download, a backup) one write
/// can take many seconds, and the window must not wait for it.
#[derive(Default)]
struct SaveQueue {
    /// The newest settings per file. Older ones are never written after newer ones.
    waiting: Vec<(PathBuf, Settings)>,
    writing: Option<PathBuf>,
    writer_runs: bool,
}

static SAVE_QUEUE: Mutex<SaveQueue> = Mutex::new(SaveQueue {
    waiting: Vec::new(),
    writing: None,
    writer_runs: false,
});
static SAVE_DONE: Condvar = Condvar::new();
type SaveErrorHandler = Box<dyn Fn(&SettingsError) + Send + Sync>;
static ON_SAVE_ERROR: OnceLock<SaveErrorHandler> = OnceLock::new();

fn save_queue() -> MutexGuard<'static, SaveQueue> {
    SAVE_QUEUE.lock().unwrap_or_else(|e| e.into_inner())
}

/// Tell `handler` when [`Settings::save_soon`] could not write. Only the first handler counts.
pub fn on_save_error(handler: impl Fn(&SettingsError) + Send + Sync + 'static) {
    let _ = ON_SAVE_ERROR.set(Box::new(handler));
}

/// Wait until everything given to [`Settings::save_soon`] for `path` is on the disk.
pub fn wait_for_saves(path: &Path) {
    let mut queue = save_queue();
    while queue.writing.as_deref() == Some(path) || queue.waiting.iter().any(|(p, _)| p == path) {
        queue = SAVE_DONE.wait(queue).unwrap_or_else(|e| e.into_inner());
    }
}

/// Writes until nothing waits any more, then the thread ends.
fn write_waiting_settings() {
    let mut queue = save_queue();
    while !queue.waiting.is_empty() {
        let (path, settings) = queue.waiting.remove(0);
        queue.writing = Some(path.clone());
        drop(queue);
        if let Err(err) = settings.write_to(&path)
            && let Some(handler) = ON_SAVE_ERROR.get()
        {
            handler(&err);
        }
        queue = save_queue();
        queue.writing = None;
        SAVE_DONE.notify_all();
    }
    queue.writer_runs = false;
}

impl Settings {
    /// Load settings from `path`, tolerating a UTF-8 BOM, coercing field types
    /// leniently, applying 0.8.11 upgrade defaults, and moving corrupt files to
    /// `<filename>.bad`.
    pub fn load_from_path(path: &Path) -> Self {
        wait_for_saves(path);
        if !path.exists() {
            return Self::default();
        }

        let raw = match fs::read_to_string(path) {
            Ok(s) => s,
            Err(_) => {
                backup_corrupt_file(path);
                return Self {
                    onboarding_done: true,
                    tour_done: true,
                    ..Self::default()
                };
            }
        };

        let trimmed = raw.strip_prefix('\u{FEFF}').unwrap_or(&raw);
        let parsed: Value = match serde_json::from_str(trimmed) {
            Ok(v) => v,
            Err(_) => {
                backup_corrupt_file(path);
                return Self {
                    onboarding_done: true,
                    tour_done: true,
                    ..Self::default()
                };
            }
        };

        let Some(obj) = parsed.as_object() else {
            backup_corrupt_file(path);
            return Self {
                onboarding_done: true,
                tour_done: true,
                ..Self::default()
            };
        };

        Self::from_json_object(obj)
    }

    /// Coerce a JSON object into `Settings` with upgrade defaults and clamping.
    pub fn from_json_object(obj: &serde_json::Map<String, Value>) -> Self {
        let mut s = Self::default();

        if let Some(v) = obj.get("language") {
            s.language = coerce_string(v, &s.language);
        }
        if let Some(v) = obj.get("hotkey") {
            s.hotkey = coerce_string(v, &s.hotkey);
        }
        if let Some(v) = obj.get("hotkey_mode") {
            s.hotkey_mode = coerce_string(v, &s.hotkey_mode);
        }
        if let Some(v) = obj.get("hotkey_backend") {
            s.hotkey_backend = coerce_string(v, &s.hotkey_backend);
        }
        if let Some(v) = obj.get("model_size") {
            s.model_size = coerce_string(v, &s.model_size);
        }
        if let Some(v) = obj.get("model_dir") {
            s.model_dir = coerce_string(v, &s.model_dir);
        }
        if let Some(v) = obj.get("audio_device") {
            s.audio_device = coerce_opt_i32(v);
        }
        if let Some(v) = obj.get("auto_paste") {
            s.auto_paste = coerce_bool(v, s.auto_paste);
        }
        if let Some(v) = obj.get("overlay_enabled") {
            s.overlay_enabled = coerce_bool(v, s.overlay_enabled);
        }
        if let Some(v) = obj.get("overlay_show_text") {
            s.overlay_show_text = coerce_bool(v, s.overlay_show_text);
        }
        if let Some(v) = obj.get("overlay_monitor") {
            let m = coerce_string(v, &s.overlay_monitor).trim().to_ascii_lowercase();
            if OVERLAY_MONITORS.contains(&m.as_str()) {
                s.overlay_monitor = m;
            }
        }
        if let Some(v) = obj.get("overlay_opacity") {
            s.overlay_opacity = coerce_f64(v, s.overlay_opacity);
        }
        if let Some(v) = obj.get("overlay_font_size") {
            s.overlay_font_size = coerce_i32(v, s.overlay_font_size);
        }
        if let Some(v) = obj.get("overlay_font_family") {
            let fam = coerce_string(v, &s.overlay_font_family);
            s.overlay_font_family = normalize_overlay_font_family(&fam).to_owned();
        }
        if let Some(v) = obj.get("overlay_font_style") {
            let sty = coerce_string(v, &s.overlay_font_style);
            s.overlay_font_style = normalize_overlay_font_style(&sty).to_owned();
        }
        if let Some(v) = obj.get("overlay_subtitle_style") {
            let sub = coerce_string(v, &s.overlay_subtitle_style);
            s.overlay_subtitle_style = normalize_overlay_subtitle_style(&sub).to_owned();
        }
        if let Some(v) = obj.get("overlay_position") {
            s.overlay_position = coerce_string(v, &s.overlay_position);
        }
        if let Some(v) = obj.get("overlay_show_level") {
            s.overlay_show_level = coerce_bool(v, s.overlay_show_level);
        }
        if let Some(v) = obj.get("overlay_pill_scale") {
            s.overlay_pill_scale = coerce_f64(v, s.overlay_pill_scale);
        }
        if let Some(v) = obj.get("overlay_panel_opacity") {
            s.overlay_panel_opacity = coerce_f64(v, s.overlay_panel_opacity);
        } else if obj.contains_key("overlay_opacity") {
            s.overlay_panel_opacity = s.overlay_opacity;
        }
        if let Some(v) = obj.get("overlay_panel_blur") {
            s.overlay_panel_blur = coerce_panel_blur(v, s.overlay_panel_blur);
        }
        if let Some(v) = obj.get("overlay_custom_preset")
            && !v.is_null()
            && let Ok(preset) = serde_json::from_value::<OverlayPreset>(v.clone())
        {
            s.overlay_custom_preset = Some(preset.sanitized());
        }
        if let Some(v) = obj.get("volume_duck") {
            s.volume_duck = coerce_string(v, &s.volume_duck);
        } else {
            s.volume_duck = "mute".to_owned();
        }
        if let Some(v) = obj.get("start_with_windows") {
            s.start_with_windows = coerce_bool(v, s.start_with_windows);
        }
        if let Some(v) = obj.get("theme") {
            s.theme = coerce_string(v, &s.theme);
        }
        if let Some(v) = obj.get("ui_scale") {
            s.ui_scale = coerce_f64(v, s.ui_scale);
        }
        if let Some(v) = obj.get("history_enabled") {
            s.history_enabled = coerce_bool(v, s.history_enabled);
        }
        if let Some(v) = obj.get("initial_prompt") {
            s.initial_prompt = coerce_string(v, &s.initial_prompt);
        }
        if let Some(v) = obj.get("replacements") {
            s.replacements = coerce_string_map(v);
        }
        if let Some(v) = obj.get("voice_commands") {
            s.voice_commands = coerce_bool(v, s.voice_commands);
        }
        if let Some(v) = obj.get("sound_feedback") {
            s.sound_feedback = coerce_bool(v, s.sound_feedback);
        }
        if let Some(v) = obj.get("voice_note_button") {
            s.voice_note_button = coerce_bool(v, s.voice_note_button);
        }
        if let Some(Value::Array(apps)) = obj.get("voice_note_hidden_apps") {
            for app in apps.iter().filter_map(Value::as_str) {
                s.hide_voice_note_button_in(app);
            }
        }
        if let Some(v) = obj.get("wrong_language_alert") {
            s.wrong_language_alert = coerce_bool(v, s.wrong_language_alert);
        }
        if let Some(v) = obj.get("save_voice_recordings") {
            s.save_voice_recordings = coerce_bool(v, s.save_voice_recordings);
        }
        if let Some(v) = obj.get("export_targets") {
            s.export_targets = coerce_export_targets(v);
        }
        if let Some(v) = obj.get("format_cleanup") {
            s.format_cleanup = coerce_bool(v, s.format_cleanup);
        }
        if let Some(v) = obj.get("clean_up_speech") {
            s.clean_up_speech = coerce_bool(v, s.clean_up_speech);
        } else if let Some(v) = obj.get("remove_fillers") {
            // The switch up to 0.9.5, which only removed filler words.
            s.clean_up_speech = coerce_bool(v, s.clean_up_speech);
        }
        if let Some(v) = obj.get("engine_backend") {
            s.engine_backend = coerce_string(v, &s.engine_backend);
        }
        if let Some(v) = obj.get("vad_sensitivity") {
            s.vad_sensitivity = coerce_f64(v, s.vad_sensitivity);
        }
        if let Some(v) = obj.get("paste_rules") {
            s.paste_rules = coerce_string_map(v);
        }
        if let Some(v) = obj.get("onboarding_done") {
            s.onboarding_done = coerce_bool(v, s.onboarding_done);
        } else {
            s.onboarding_done = true;
        }
        if let Some(v) = obj.get("tour_done") {
            s.tour_done = coerce_bool(v, s.tour_done);
        } else {
            s.tour_done = true;
        }
        if let Some(v) = obj.get("slow_hint_shown_for") {
            s.slow_hint_shown_for = coerce_string(v, &s.slow_hint_shown_for);
        }
        if let Some(v) = obj.get("delivery_mode") {
            let raw = coerce_string(v, &s.delivery_mode);
            s.delivery_mode = normalize_delivery_mode(&raw).to_owned();
        }
        if let Some(v) = obj.get("overlay_controls_enabled") {
            s.overlay_controls_enabled = coerce_bool(v, s.overlay_controls_enabled);
        }
        if let Some(v) = obj.get("overlay_controls_pinned") {
            s.overlay_controls_pinned = coerce_bool(v, s.overlay_controls_pinned);
        }
        if let Some(v) = obj.get("recent_languages") {
            s.recent_languages = coerce_recent_languages(v);
        }
        if let Some(v) = obj.get("favorite_languages") {
            s.favorite_languages = coerce_favorite_languages(v);
        }
        if let Some(v) = obj.get("history_trash_days") {
            s.history_trash_days = coerce_i32(v, s.history_trash_days);
        }
        if let Some(v) = obj.get("analytics_enabled") {
            s.analytics_enabled = coerce_bool(v, s.analytics_enabled);
        }
        if let Some(v) = obj.get("crash_reports") {
            let raw = coerce_string(v, s.crash_reports.as_str());
            s.crash_reports = CrashReportsConsent::parse_lenient(&raw);
        }
        if let Some(v) = obj.get("dictation_quality") {
            let raw = coerce_string(v, &s.dictation_quality)
                .trim()
                .to_ascii_lowercase();
            s.dictation_quality = match raw.as_str() {
                "light" | "high" => raw,
                "fast" | "standard" => "light".to_owned(),
                _ => String::new(),
            };
        }
        if let Some(v) = obj.get("language_scripts")
            && let Some(map) = v.as_object()
        {
            let mut out = BTreeMap::new();
            for (k, val) in map {
                let code = k.trim().to_ascii_lowercase();
                if let Some(script_raw) = val.as_str() {
                    let script = script_raw.trim().to_ascii_lowercase();
                    if crate::script::script_options_for_language(&code)
                        .iter()
                        .any(|opt| opt.id == script)
                    {
                        out.insert(code, script);
                    }
                }
            }
            s.language_scripts = out;
        }
        if let Some(v) = obj.get("downloaded_cards")
            && let Some(arr) = v.as_array()
        {
            let mut out = Vec::new();
            for item in arr {
                if let Some(raw) = item.as_str() {
                    let trimmed = raw.trim().to_ascii_lowercase();
                    if trimmed.contains('|') && !out.contains(&trimmed) {
                        out.push(trimmed);
                    }
                }
            }
            s.downloaded_cards = out;
        }
        if let Some(v) = obj.get("card_models")
            && let Some(map) = v.as_object()
        {
            s.card_models = map
                .iter()
                .filter_map(|(card, model)| Some((card.clone(), model.as_str()?.to_owned())))
                .collect();
        }
        if let Some(v) = obj.get("removed_language") {
            s.removed_language = coerce_string(v, &s.removed_language);
        }

        s.clamp_ranges();
        s
    }

    /// Apply hardware-aware first-launch defaults before a persisted `settings.json` exists.
    ///
    /// Sets `overlay_show_text` (`Live Text Preview`) to `true` on discrete GPU / Apple Silicon
    /// systems (where mid-sentence partials stream in real time) and `false` on CPU-only PCs
    /// (where partials are skipped). Must NOT be called when an existing `settings.json` was
    /// loaded so an explicit user toggle is always respected.
    pub fn apply_first_run_hardware_defaults(&mut self, specs: crate::modelpick::HardwareSpecs) {
        self.overlay_show_text = specs.hardware_class() == crate::modelpick::HardwareClass::Gpu;
    }

    /// Normalize a dictation delivery mode string (`"live"` -> `"live"`,
    /// anything else -> `"batch"`), case-insensitively.
    pub fn normalize_delivery_mode(raw: &str) -> &'static str {
        normalize_delivery_mode(raw)
    }

    /// Record a Whisper language code in the MRU `recent_languages` list.
    ///
    /// Ignores invalid codes not present in [`LANGUAGE_TIERS`], moves `code`
    /// to the front, deduplicates, and truncates to [`MAX_RECENT_LANGUAGES`].
    pub fn record_recent_language(&mut self, code: &str) {
        let normalized = code.trim().to_ascii_lowercase();
        if supported_language_name(&normalized).is_none() {
            return;
        }
        self.recent_languages.retain(|c| c != &normalized);
        self.recent_languages.insert(0, normalized);
        self.recent_languages.truncate(MAX_RECENT_LANGUAGES);
    }

    /// Never show the voice note button in this program (a file name such as `chrome.exe`).
    pub fn hide_voice_note_button_in(&mut self, program: &str) {
        let program = program.trim().to_lowercase();
        if !program.is_empty() && !self.voice_note_hidden_apps.contains(&program) {
            self.voice_note_hidden_apps.push(program);
        }
    }

    /// Toggle whether a supported language code is starred in `favorite_languages`.
    /// Returns the new favorite state (`true` if added, `false` if removed or unsupported).
    pub fn toggle_favorite_language(&mut self, code: &str) -> bool {
        let normalized = code.trim().to_ascii_lowercase();
        if supported_language_name(&normalized).is_none() {
            return false;
        }
        if let Some(pos) = self.favorite_languages.iter().position(|c| c == &normalized) {
            self.favorite_languages.remove(pos);
            false
        } else {
            self.favorite_languages.push(normalized);
            true
        }
    }

    /// Return `true` when `code` is currently starred in `favorite_languages`.
    #[must_use]
    pub fn is_favorite_language(&self, code: &str) -> bool {
        let normalized = code.trim().to_ascii_lowercase();
        self.favorite_languages.iter().any(|c| c == &normalized)
    }

    pub fn clamp_ranges(&mut self) {
        self.overlay_pill_scale = self.overlay_pill_scale.clamp(0.6, 1.4);
        self.overlay_opacity = self.overlay_opacity.clamp(0.3, 1.0);
        self.overlay_panel_opacity = self.overlay_panel_opacity.clamp(0.0, 1.0);
        self.overlay_panel_blur = self.overlay_panel_blur.clamp(0, 100);
        self.overlay_font_size = self.overlay_font_size.clamp(10, 28);
        self.overlay_font_family =
            normalize_overlay_font_family(&self.overlay_font_family).to_owned();
        self.overlay_font_style =
            normalize_overlay_font_style(&self.overlay_font_style).to_owned();
        self.overlay_subtitle_style =
            normalize_overlay_subtitle_style(&self.overlay_subtitle_style).to_owned();
        if let Some(custom) = self.overlay_custom_preset.take() {
            self.overlay_custom_preset = Some(custom.sanitized());
        }
        self.vad_sensitivity = self.vad_sensitivity.clamp(0.5, 2.0);
        self.ui_scale = self.ui_scale.clamp(1.0, 2.0);
        self.history_trash_days = self.history_trash_days.clamp(0, 365);
        if !crate::modelstore::is_earlier_model_cached(&self.resolve_model_dir(), &self.model_size) {
            self.model_size =
                crate::modelstore::normalize_speech_model_key(&self.model_size).to_owned();
        }
        let norm_lang = self.language.trim().to_ascii_lowercase();
        if supported_language_name(&norm_lang).is_some() {
            self.language = norm_lang;
        } else {
            if retired_language_name(&norm_lang).is_some() {
                self.removed_language = norm_lang;
            }
            self.language = "en".to_owned();
        }
        if retired_language_name(&self.removed_language).is_none() {
            self.removed_language.clear();
        }
        self.recent_languages
            .retain(|c| supported_language_name(c).is_some());
        let mut clean_favs = Vec::with_capacity(self.favorite_languages.len());
        for raw in &self.favorite_languages {
            let code = raw.trim().to_ascii_lowercase();
            if supported_language_name(&code).is_some() && !clean_favs.contains(&code) {
                clean_favs.push(code);
            }
        }
        self.favorite_languages = clean_favs;
        let mut clean_targets = Vec::with_capacity(self.export_targets.len().min(MAX_EXPORT_TARGETS));
        for target in &self.export_targets {
            let id = target.id.trim().to_owned();
            let name = target.name.trim().to_owned();
            if id.is_empty() || name.is_empty() || clean_targets.iter().any(|t: &ExportTarget| t.id == id) {
                continue;
            }
            let app_path = target.app_path.trim().to_owned();
            let format = if app_path.is_empty() {
                crate::share::normalize_target_format(&target.format).to_owned()
            } else {
                crate::docx::recommended_format_for_app(Path::new(&app_path), &target.format)
                    .to_owned()
            };
            clean_targets.push(ExportTarget {
                id,
                name,
                format,
                app_path,
            });
            if clean_targets.len() >= MAX_EXPORT_TARGETS {
                break;
            }
        }
        self.export_targets = clean_targets;
    }

    /// Capture the current overlay settings into a sanitized [`OverlayPreset`].
    #[must_use]
    pub fn capture_overlay_preset(&self) -> OverlayPreset {
        OverlayPreset {
            overlay_enabled: self.overlay_enabled,
            overlay_show_text: self.overlay_show_text,
            overlay_show_level: self.overlay_show_level,
            overlay_controls_enabled: self.overlay_controls_enabled,
            overlay_controls_pinned: self.overlay_controls_pinned,
            overlay_monitor: self.overlay_monitor.clone(),
            overlay_position: self.overlay_position.clone(),
            overlay_pill_scale: self.overlay_pill_scale,
            overlay_opacity: self.overlay_opacity,
            overlay_panel_opacity: self.overlay_panel_opacity,
            overlay_panel_blur: self.overlay_panel_blur,
            overlay_font_size: self.overlay_font_size,
            overlay_font_family: self.overlay_font_family.clone(),
            overlay_font_style: self.overlay_font_style.clone(),
            overlay_subtitle_style: self.overlay_subtitle_style.clone(),
        }
        .sanitized()
    }

    /// Apply a full [`OverlayPreset`] snapshot (used for restoring the user's saved custom preset
    /// or resetting all overlay controls to defaults).
    pub fn apply_overlay_preset(&mut self, preset: &OverlayPreset) {
        let p = preset.clone().sanitized();
        self.overlay_enabled = p.overlay_enabled;
        self.overlay_show_text = p.overlay_show_text;
        self.overlay_show_level = p.overlay_show_level;
        self.overlay_controls_enabled = p.overlay_controls_enabled;
        self.overlay_controls_pinned = p.overlay_controls_pinned;
        self.overlay_monitor = p.overlay_monitor;
        self.overlay_position = p.overlay_position;
        self.overlay_pill_scale = p.overlay_pill_scale;
        self.overlay_opacity = p.overlay_opacity;
        self.overlay_panel_opacity = p.overlay_panel_opacity;
        self.overlay_panel_blur = p.overlay_panel_blur;
        self.overlay_font_size = p.overlay_font_size;
        self.overlay_font_family = p.overlay_font_family;
        self.overlay_font_style = p.overlay_font_style;
        self.overlay_subtitle_style = p.overlay_subtitle_style;
    }

    /// Apply a built-in overlay preset (`"default"`, `"glass"`, `"subtitles"`, `"compact"`).
    /// `"default"` resets every overlay field; visual style presets keep the user's screen
    /// position & display monitor intact while updating visual styling.
    pub fn apply_builtin_overlay_preset(&mut self, key: &str) -> bool {
        let normalized = key.trim().to_ascii_lowercase();
        let Some(preset) = OverlayPreset::builtin(&normalized) else {
            return false;
        };
        if normalized == "default" {
            self.apply_overlay_preset(&preset);
        } else {
            self.overlay_enabled = true;
            self.overlay_show_text = true;
            self.overlay_pill_scale = preset.overlay_pill_scale;
            self.overlay_opacity = preset.overlay_opacity;
            self.overlay_panel_opacity = preset.overlay_panel_opacity;
            self.overlay_panel_blur = preset.overlay_panel_blur;
            self.overlay_font_size = preset.overlay_font_size;
            self.overlay_font_family = preset.overlay_font_family;
            self.overlay_font_style = preset.overlay_font_style;
            self.overlay_subtitle_style = preset.overlay_subtitle_style;
        }
        true
    }

    /// Snapshot current overlay settings into `overlay_custom_preset`.
    pub fn save_custom_overlay_preset(&mut self) {
        self.overlay_custom_preset = Some(self.capture_overlay_preset());
    }

    /// Reset all overlay settings to factory defaults (preserving any saved custom preset).
    pub fn reset_overlay_defaults(&mut self) {
        self.apply_overlay_preset(&OverlayPreset::default());
    }

    /// Save in the background. The caller never waits for the disk, so this is the one to use
    /// from the window and while a lock is held. Errors go to [`on_save_error`].
    pub fn save_soon(&self, path: &Path) {
        let mut queue = save_queue();
        match queue.waiting.iter_mut().find(|(p, _)| p == path) {
            Some((_, waiting)) => *waiting = self.clone(),
            None => queue.waiting.push((path.to_owned(), self.clone())),
        }
        if queue.writer_runs {
            return;
        }
        queue.writer_runs = true;
        drop(queue);
        if thread::Builder::new()
            .name("eqho-settings-save".into())
            .spawn(write_waiting_settings)
            .is_err()
        {
            write_waiting_settings();
        }
    }

    /// Save and wait until it is on the disk. Replaces anything [`Settings::save_soon`] still has
    /// waiting for this file.
    pub fn save_to_path(&self, path: &Path) -> Result<(), SettingsError> {
        save_queue().waiting.retain(|(p, _)| p != path);
        wait_for_saves(path);
        self.write_to(path)
    }

    /// Atomically save settings to `path` via a temp file in the same directory,
    /// `sync_all()`, and up to 10 rename retries.
    fn write_to(&self, path: &Path) -> Result<(), SettingsError> {
        let dir = path.parent().unwrap_or_else(|| Path::new("."));
        fs::create_dir_all(dir)?;

        let json = serde_json::to_string_pretty(self)?;
        let seq = TMP_COUNTER.fetch_add(1, Ordering::Relaxed);
        let tmp_name = format!("settings_{}_{}.tmp", std::process::id(), seq);
        let tmp_path = dir.join(tmp_name);

        let write_res = (|| -> Result<(), std::io::Error> {
            let mut file = OpenOptions::new()
                .write(true)
                .create_new(true)
                .open(&tmp_path)?;
            file.write_all(json.as_bytes())?;
            file.flush()?;
            file.sync_all()?;
            Ok(())
        })();

        if let Err(err) = write_res {
            let _ = fs::remove_file(&tmp_path);
            return Err(SettingsError::Io(err));
        }

        let mut last_err = None;
        for attempt in 0..10 {
            match fs::rename(&tmp_path, path) {
                Ok(()) => return Ok(()),
                Err(err) => {
                    last_err = Some(err);
                    if attempt < 9 {
                        let delay_ms = (20.0 * 1.5_f64.powi(attempt)) as u64;
                        thread::sleep(Duration::from_millis(delay_ms));
                    }
                }
            }
        }

        for _ in 0..3 {
            if fs::remove_file(&tmp_path).is_ok() {
                break;
            }
            thread::sleep(Duration::from_millis(50));
        }

        Err(SettingsError::Io(last_err.unwrap_or_else(|| {
            std::io::Error::other("rename failed after retries")
        })))
    }

    pub fn resolve_model_dir(&self) -> PathBuf {
        if !self.model_dir.is_empty() {
            PathBuf::from(&self.model_dir)
        } else {
            default_model_dir()
        }
    }
}

fn backup_corrupt_file(path: &Path) {
    if let Some(name) = path.file_name().and_then(|n| n.to_str()) {
        let bad_path = path.with_file_name(format!("{name}.bad"));
        let _ = fs::rename(path, bad_path);
    }
}

fn coerce_bool(val: &Value, default: bool) -> bool {
    match val {
        Value::Bool(b) => *b,
        Value::Number(n) => {
            if let Some(i) = n.as_i64() {
                match i {
                    1 => true,
                    0 => false,
                    _ => default,
                }
            } else if let Some(f) = n.as_f64() {
                if f == 1.0 {
                    true
                } else if f == 0.0 {
                    false
                } else {
                    default
                }
            } else {
                default
            }
        }
        Value::String(s) => match s.trim().to_ascii_lowercase().as_str() {
            "true" | "1" | "yes" | "on" => true,
            "false" | "0" | "no" | "off" => false,
            _ => default,
        },
        _ => default,
    }
}

fn coerce_i32(val: &Value, default: i32) -> i32 {
    match val {
        Value::Bool(_) => default,
        Value::Number(n) => {
            if let Some(i) = n.as_i64() {
                i32::try_from(i).unwrap_or(default)
            } else if let Some(f) = n.as_f64() {
                if f.is_finite() && f >= f64::from(i32::MIN) && f <= f64::from(i32::MAX) {
                    f as i32
                } else {
                    default
                }
            } else {
                default
            }
        }
        Value::String(s) => {
            let trimmed = s.trim();
            if let Ok(i) = trimmed.parse::<i64>() {
                i32::try_from(i).unwrap_or(default)
            } else if let Ok(f) = trimmed.parse::<f64>() {
                if f.is_finite() && f >= f64::from(i32::MIN) && f <= f64::from(i32::MAX) {
                    f as i32
                } else {
                    default
                }
            } else {
                default
            }
        }
        _ => default,
    }
}

fn coerce_opt_i32(val: &Value) -> Option<i32> {
    match val {
        Value::Null | Value::Bool(_) => None,
        Value::Number(n) => {
            if let Some(i) = n.as_i64() {
                i32::try_from(i).ok()
            } else if let Some(f) = n.as_f64() {
                if f.is_finite() && f >= f64::from(i32::MIN) && f <= f64::from(i32::MAX) {
                    Some(f as i32)
                } else {
                    None
                }
            } else {
                None
            }
        }
        Value::String(s) => s.trim().parse::<i32>().ok(),
        _ => None,
    }
}

fn coerce_f64(val: &Value, default: f64) -> f64 {
    match val {
        Value::Bool(_) => default,
        Value::Number(n) => n.as_f64().filter(|f| f.is_finite()).unwrap_or(default),
        Value::String(s) => s
            .trim()
            .parse::<f64>()
            .ok()
            .filter(|f| f.is_finite())
            .unwrap_or(default),
        _ => default,
    }
}

fn coerce_string(val: &Value, default: &str) -> String {
    match val {
        Value::String(s) => s.clone(),
        Value::Number(n) => n.to_string(),
        _ => default.to_owned(),
    }
}

fn coerce_string_map(val: &Value) -> BTreeMap<String, String> {
    let mut out = BTreeMap::new();
    if let Value::Object(map) = val {
        for (k, v) in map {
            if let Value::String(s) = v {
                out.insert(k.clone(), s.clone());
            } else if let Value::Number(n) = v {
                out.insert(k.clone(), n.to_string());
            }
        }
    }
    out
}

fn coerce_recent_languages(val: &Value) -> Vec<String> {
    let mut out = Vec::new();
    if let Value::Array(items) = val {
        for item in items {
            if let Value::String(raw) = item {
                let code = raw.trim().to_ascii_lowercase();
                if supported_language_name(&code).is_some() && !out.contains(&code) {
                    out.push(code);
                    if out.len() >= MAX_RECENT_LANGUAGES {
                        break;
                    }
                }
            }
        }
    }
    out
}

fn coerce_favorite_languages(val: &Value) -> Vec<String> {
    let mut out = Vec::new();
    if let Value::Array(items) = val {
        for item in items {
            if let Value::String(raw) = item {
                let code = raw.trim().to_ascii_lowercase();
                if supported_language_name(&code).is_some() && !out.contains(&code) {
                    out.push(code);
                }
            }
        }
    }
    out
}

fn coerce_export_targets(val: &Value) -> Vec<ExportTarget> {
    let mut out = Vec::new();
    if let Value::Array(items) = val {
        for item in items {
            let Value::Object(map) = item else {
                continue;
            };
            let id = map
                .get("id")
                .and_then(Value::as_str)
                .map(str::trim)
                .unwrap_or("");
            let name = map
                .get("name")
                .and_then(Value::as_str)
                .map(str::trim)
                .unwrap_or("");
            if id.is_empty() || name.is_empty() || out.iter().any(|t: &ExportTarget| t.id == id) {
                continue;
            }
            let format = map
                .get("format")
                .and_then(Value::as_str)
                .map(crate::share::normalize_target_format)
                .unwrap_or("docx")
                .to_owned();
            let app_path = map
                .get("app_path")
                .and_then(Value::as_str)
                .map(str::trim)
                .unwrap_or("")
                .to_owned();
            out.push(ExportTarget {
                id: id.to_owned(),
                name: name.to_owned(),
                format,
                app_path,
            });
            if out.len() >= MAX_EXPORT_TARGETS {
                break;
            }
        }
    }
    out
}

/// Resolve the per-user config directory (`Eqho`), respecting `EQHO_CONFIG_DIR`.
pub fn resolve_config_dir() -> PathBuf {
    if let Ok(env_dir) = std::env::var("EQHO_CONFIG_DIR")
        && !env_dir.is_empty()
    {
        return PathBuf::from(env_dir);
    }

    #[cfg(target_os = "windows")]
    {
        if let Ok(appdata) = std::env::var("APPDATA")
            && !appdata.is_empty()
        {
            return PathBuf::from(appdata).join(DEFAULT_CONFIG_DIR_NAME);
        }
        if let Ok(profile) = std::env::var("USERPROFILE")
            && !profile.is_empty()
        {
            return PathBuf::from(profile)
                .join("AppData")
                .join("Roaming")
                .join(DEFAULT_CONFIG_DIR_NAME);
        }
        PathBuf::from(".").join(DEFAULT_CONFIG_DIR_NAME)
    }

    #[cfg(target_os = "macos")]
    {
        if let Ok(home) = std::env::var("HOME")
            && !home.is_empty()
        {
            return PathBuf::from(home)
                .join("Library")
                .join("Application Support")
                .join(DEFAULT_CONFIG_DIR_NAME);
        }
        PathBuf::from(".").join(DEFAULT_CONFIG_DIR_NAME)
    }

    #[cfg(not(any(target_os = "windows", target_os = "macos")))]
    {
        if let Ok(xdg) = std::env::var("XDG_CONFIG_HOME")
            && !xdg.is_empty()
        {
            return PathBuf::from(xdg).join(DEFAULT_CONFIG_DIR_NAME);
        }
        if let Ok(home) = std::env::var("HOME")
            && !home.is_empty()
        {
            return PathBuf::from(home)
                .join(".config")
                .join(DEFAULT_CONFIG_DIR_NAME);
        }
        PathBuf::from(".").join(DEFAULT_CONFIG_DIR_NAME)
    }
}

pub fn default_model_dir() -> PathBuf {
    #[cfg(target_os = "windows")]
    {
        if let Ok(local) = std::env::var("LOCALAPPDATA")
            && !local.is_empty()
        {
            return PathBuf::from(local).join("Eqho").join("models");
        }
        PathBuf::from(".").join("Eqho").join("models")
    }

    #[cfg(target_os = "macos")]
    {
        if let Ok(home) = std::env::var("HOME")
            && !home.is_empty()
        {
            return PathBuf::from(home)
                .join("Library")
                .join("Caches")
                .join("Eqho")
                .join("models");
        }
        PathBuf::from(".").join("Eqho").join("models")
    }

    #[cfg(not(any(target_os = "windows", target_os = "macos")))]
    {
        if let Ok(xdg) = std::env::var("XDG_CACHE_HOME")
            && !xdg.is_empty()
        {
            return PathBuf::from(xdg).join("Eqho").join("models");
        }
        if let Ok(home) = std::env::var("HOME")
            && !home.is_empty()
        {
            return PathBuf::from(home).join(".cache").join("Eqho").join("models");
        }
        PathBuf::from(".").join("Eqho").join("models")
    }
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;
    use proptest::prelude::*;
    use std::collections::HashSet;
    use std::time::{SystemTime, UNIX_EPOCH};

    fn temp_dir(name: &str) -> PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let dir = std::env::temp_dir().join(format!("eqho_core_settings_{name}_{nanos}"));
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn saving_in_the_background_keeps_the_newest_settings() {
        let dir = temp_dir("save_soon");
        let (a, b) = (dir.join("a.json"), dir.join("b.json"));
        for days in 1..=50 {
            for (path, extra) in [(&a, 0), (&b, 100)] {
                let settings = Settings { history_trash_days: days + extra, ..Settings::default() };
                settings.save_soon(path);
            }
        }
        // Loading waits for what is still on its way.
        assert_eq!(Settings::load_from_path(&a).history_trash_days, 50);
        assert_eq!(Settings::load_from_path(&b).history_trash_days, 150);

        // Saving and waiting always comes last, whatever was still waiting.
        for days in 1..=50 {
            Settings { history_trash_days: days, ..Settings::default() }.save_soon(&a);
        }
        Settings { history_trash_days: 7, ..Settings::default() }.save_to_path(&a).unwrap();
        wait_for_saves(&a);
        assert_eq!(Settings::load_from_path(&a).history_trash_days, 7);

        let mut files: Vec<_> =
            fs::read_dir(&dir).unwrap().map(|f| f.unwrap().file_name().into_string().unwrap()).collect();
        files.sort();
        assert_eq!(files, ["a.json", "b.json"], "no half-written files stay behind");
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn language_tiers_have_exact_counts_and_unique_codes() {
        assert_eq!(LANGUAGE_TIERS.len(), 43);
        let tuned = LANGUAGE_TIERS
            .iter()
            .filter(|e| e.tier == LanguageTier::Tuned)
            .count();
        let strong = LANGUAGE_TIERS
            .iter()
            .filter(|e| e.tier == LanguageTier::Strong)
            .count();
        let exp = LANGUAGE_TIERS
            .iter()
            .filter(|e| e.tier == LanguageTier::Experimental)
            .count();
        assert_eq!(tuned, 27);
        assert_eq!(strong, 5);
        assert_eq!(exp, 11);

        let codes: HashSet<&str> = LANGUAGE_TIERS.iter().map(|e| e.code).collect();
        assert_eq!(codes.len(), 43);
        // Everybody finds their language by its own name.
        for entry in LANGUAGE_TIERS {
            assert!(
                entry.code == "en" || language_own_name(entry.code) != entry.name,
                "{} has no name of its own",
                entry.name
            );
        }
        assert!(has_one_small_model("lv") && !has_one_small_model("mk") && !has_one_small_model("xx"));
        assert_eq!(supported_language_name("en"), Some("English"));
        assert_eq!(supported_language_name("cs"), Some("Czech"));
        assert_eq!(supported_language_name("hr"), Some("Croatian"));
        assert_eq!(supported_language_name("ro"), Some("Romanian"));
        assert_eq!(supported_language_name("sv"), Some("Swedish"));
        assert_eq!(supported_language_name("no"), Some("Norwegian"));
        assert_eq!(supported_language_name("da"), Some("Danish"));
        assert_eq!(supported_language_name("sl"), Some("Slovenian"));
        assert_eq!(supported_language_name("mk"), Some("Macedonian"));
        assert_eq!(supported_language_name("sr"), Some("Serbian"));
        assert_eq!(supported_language_name("hi"), Some("Hindi"));
        assert_eq!(supported_language_name("el"), Some("Greek"));
        assert_eq!(language_own_name("de"), "Deutsch");
        assert_eq!(language_own_name("mk"), "Македонски");
        assert_eq!(language_own_name("sr"), "Srpski");
        assert_eq!(language_own_name("el"), "Ελληνικά");
        assert_eq!(language_own_name("hi"), "हिन्दी");
        assert_eq!(supported_language_name("ar"), Some("Arabic"));
        assert_eq!(supported_language_name("fo"), None);
        assert_eq!(supported_language_name("xx"), None);
        assert!(is_english_only_model("parakeet-110m-en"));
    }

    #[test]
    fn legacy_removed_language_and_models_migrate_cleanly_on_load() {
        let dir = temp_dir("legacy_lang");
        let path = dir.join("settings.json");
        fs::write(
            &path,
            r#"{"language": "fo", "model_size": "distil-large-v3", "recent_languages": ["de", "fo", "ar", "mt"]}"#,
        )
        .unwrap();
        let s = Settings::load_from_path(&path);
        assert_eq!(s.language, "en");
        assert_eq!(s.model_size, "large-v3-turbo");
        assert_eq!(s.recent_languages, vec!["de".to_owned(), "ar".to_owned()]);

        let cases = [
            ("distil-large-v3", "large-v3-turbo"),
            ("distil-medium.en", "medium.en"),
            ("distil-small.en", "small.en-q5"),
            ("moonshine-tiny.en", "moonshine-base.en"),
            ("medium", "large-v3-turbo-q5"),
            ("large-v3", "large-v3"),
            ("small", "small-q5"),
            ("base", "small-q5"),
            ("base-q5", "small-q5"),
            ("tiny", "small-q5"),
            ("nonexistent-model", "large-v3-turbo-q5"),
        ];
        for (old_key, expected_key) in cases {
            let raw = serde_json::json!({ "model_size": old_key, "model_dir": dir });
            let loaded = Settings::from_json_object(raw.as_object().unwrap());
            assert_eq!(
                loaded.model_size, expected_key,
                "legacy model {old_key} should migrate to {expected_key}"
            );
        }
        // One that is still on the PC keeps working.
        fs::create_dir_all(dir.join("whispercpp")).unwrap();
        fs::write(dir.join("whispercpp/ggml-medium.bin"), vec![0; 1_100_000]).unwrap();
        for (old_key, expected_key) in [("medium", "medium"), ("small", "small-q5")] {
            let raw = serde_json::json!({ "model_size": old_key, "model_dir": dir });
            let loaded = Settings::from_json_object(raw.as_object().unwrap());
            assert_eq!(loaded.model_size, expected_key);
        }
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn english_only_model_detection() {
        assert!(is_english_only_model("distil-large-v3"));
        assert!(is_english_only_model("distil-small.en"));
        assert!(is_english_only_model("base.en"));
        assert!(!is_english_only_model("large-v3-turbo"));
        assert!(!is_english_only_model("small"));
    }

    #[test]
    fn bom_tolerance_and_upgrade_defaults() {
        let dir = temp_dir("bom");
        let path = dir.join("settings.json");
        let content = "\u{FEFF}{\"language\": \"de\", \"overlay_opacity\": 0.55, \"unknown_key\": 42}";
        fs::write(&path, content).unwrap();

        let s = Settings::load_from_path(&path);
        assert_eq!(s.language, "de");
        assert!(s.onboarding_done);
        assert_eq!(s.volume_duck, "mute");
        assert!((s.overlay_opacity - 0.55).abs() < 1e-9);
        assert!((s.overlay_panel_opacity - 0.55).abs() < 1e-9);

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn corrupt_settings_renamed_to_bad() {
        let dir = temp_dir("corrupt");
        let path = dir.join("settings.json");
        fs::write(&path, "{not valid json").unwrap();

        let s = Settings::load_from_path(&path);
        assert!(s.onboarding_done);
        assert!(!path.exists());
        assert!(dir.join("settings.json.bad").exists());

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn non_object_json_treated_as_corrupt() {
        let dir = temp_dir("array");
        let path = dir.join("settings.json");
        fs::write(&path, "[1, 2, 3]").unwrap();

        let s = Settings::load_from_path(&path);
        assert!(s.onboarding_done);
        assert!(dir.join("settings.json.bad").exists());

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn coercion_clamping_and_nan_rejection() {
        let raw: Value = serde_json::from_str(
            r#"{
                "auto_paste": "yes",
                "history_enabled": 0,
                "overlay_font_size": "18.7",
                "audio_device": "3",
                "overlay_pill_scale": 9.9,
                "overlay_opacity": 0.1,
                "overlay_panel_opacity": "NaN",
                "vad_sensitivity": "inf",
                "ui_scale": 5.0,
                "onboarding_done": false
            }"#,
        )
        .unwrap();
        let s = Settings::from_json_object(raw.as_object().unwrap());
        assert!(s.auto_paste);
        assert!(!s.history_enabled);
        assert_eq!(s.overlay_font_size, 18);
        assert_eq!(s.audio_device, Some(3));
        assert!((s.overlay_pill_scale - 1.4).abs() < 1e-9);
        assert!((s.overlay_opacity - 0.3).abs() < 1e-9);
        assert!((s.overlay_panel_opacity - 0.80).abs() < 1e-9);
        assert!((s.vad_sensitivity - 1.0).abs() < 1e-9);
        assert!((s.ui_scale - 2.0).abs() < 1e-9);
        assert!(!s.onboarding_done);
    }

    #[test]
    fn v0811_full_schema_roundtrip() {
        let dir = temp_dir("v0811_full");
        let path = dir.join("settings.json");
        let v0811_json = "\u{FEFF}{\n\
            \"audio_device\": 2,\n\
            \"auto_paste\": true,\n\
            \"engine_backend\": \"vulkan\",\n\
            \"format_cleanup\": true,\n\
            \"history_enabled\": true,\n\
            \"hotkey\": \"alt+q\",\n\
            \"hotkey_backend\": \"auto\",\n\
            \"hotkey_mode\": \"toggle\",\n\
            \"initial_prompt\": \"Eqho, Kubernetes\",\n\
            \"language\": \"en\",\n\
            \"model_dir\": \"\",\n\
            \"model_size\": \"distil-large-v3\",\n\
            \"onboarding_done\": true,\n\
            \"overlay_enabled\": true,\n\
            \"overlay_font_size\": \"16\",\n\
            \"overlay_opacity\": \"0.85\",\n\
            \"overlay_panel_opacity\": 0.8,\n\
            \"overlay_pill_scale\": 0.9,\n\
            \"overlay_position\": \"top-center\",\n\
            \"overlay_show_level\": true,\n\
            \"paste_rules\": {\"notepad.exe\": \"typing\"},\n\
            \"remove_fillers\": true,\n\
            \"replacements\": {\"c plus plus\": \"C++\"},\n\
            \"slow_hint_shown_for\": \"medium\",\n\
            \"sound_feedback\": true,\n\
            \"start_with_windows\": false,\n\
            \"theme\": \"dark\",\n\
            \"ui_scale\": 1.25,\n\
            \"vad_sensitivity\": 1.1,\n\
            \"voice_commands\": true,\n\
            \"volume_duck\": \"25%\"\n\
        }";
        fs::write(&path, v0811_json).unwrap();

        let loaded = Settings::load_from_path(&path);
        assert_eq!(loaded.audio_device, Some(2));
        assert!(loaded.auto_paste);
        assert_eq!(loaded.engine_backend, "vulkan");
        assert_eq!(loaded.hotkey, "alt+q");
        assert_eq!(loaded.hotkey_mode, "toggle");
        assert_eq!(loaded.initial_prompt, "Eqho, Kubernetes");
        assert_eq!(loaded.overlay_font_size, 16);
        assert!((loaded.overlay_opacity - 0.85).abs() < 1e-9);
        assert_eq!(loaded.overlay_position, "top-center");
        assert_eq!(loaded.paste_rules.get("notepad.exe").map(String::as_str), Some("typing"));
        assert_eq!(loaded.replacements.get("c plus plus").map(String::as_str), Some("C++"));
        assert_eq!(loaded.slow_hint_shown_for, "medium");
        assert_eq!(loaded.volume_duck, "25%");
        assert!(loaded.onboarding_done);
        assert!(loaded.clean_up_speech, "\"remove_fillers\" carries over");
        assert_eq!(loaded.delivery_mode, "batch");
        assert!(loaded.overlay_controls_enabled);
        assert!(!loaded.overlay_controls_pinned);
        assert!(loaded.recent_languages.is_empty());

        loaded.save_to_path(&path).unwrap();
        assert_eq!(Settings::load_from_path(&path), loaded);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn delivery_mode_overlay_controls_and_recent_languages_defaults_and_coercion() {
        let def = Settings::default();
        assert_eq!(def.delivery_mode, "batch");
        assert!(def.overlay_controls_enabled);
        assert!(!def.overlay_controls_pinned);
        assert!(def.recent_languages.is_empty());

        assert_eq!(normalize_delivery_mode("live"), "live");
        assert_eq!(normalize_delivery_mode("LIVE"), "live");
        assert_eq!(normalize_delivery_mode(" Live "), "live");
        assert_eq!(normalize_delivery_mode("batch"), "batch");
        assert_eq!(normalize_delivery_mode("streaming"), "batch");
        assert_eq!(Settings::normalize_delivery_mode("LIVE"), "live");
        assert_eq!(Settings::normalize_delivery_mode(""), "batch");

        // Case-insensitive valid delivery_mode + coercion of overlay controls + dedup/filter/cap recent_languages.
        let raw: Value = serde_json::from_str(
            r#"{
                "delivery_mode": "LIVE",
                "overlay_controls_enabled": "off",
                "overlay_controls_pinned": 1,
                "recent_languages": ["de", "xx", "fr", "DE", 123, null, "es", "ja", "ko", "it", "pt", "nl", "pl", "tr"]
            }"#,
        )
        .unwrap();
        let s = Settings::from_json_object(raw.as_object().unwrap());
        assert_eq!(s.delivery_mode, "live");
        assert!(!s.overlay_controls_enabled);
        assert!(s.overlay_controls_pinned);
        assert_eq!(
            s.recent_languages,
            vec!["de", "fr", "es", "ja", "ko", "it", "pt", "nl"]
        );
        assert_eq!(s.recent_languages.len(), MAX_RECENT_LANGUAGES);

        // Invalid delivery_mode and non-array recent_languages fall back cleanly.
        let invalid: Value = serde_json::from_str(
            r#"{
                "delivery_mode": "instant-magic",
                "recent_languages": "not-an-array"
            }"#,
        )
        .unwrap();
        let s_inv = Settings::from_json_object(invalid.as_object().unwrap());
        assert_eq!(s_inv.delivery_mode, "batch");
        assert!(s_inv.recent_languages.is_empty());
    }

    #[test]
    fn record_recent_language_maintains_mru_order_and_cap() {
        let mut s = Settings::default();
        // Invalid codes are ignored.
        s.record_recent_language("xx");
        s.record_recent_language("");
        assert!(s.recent_languages.is_empty());

        for code in ["en", "de", "fr", "es", "ja", "ko", "it", "pt", "nl"] {
            s.record_recent_language(code);
        }
        // "en" was pushed out once the 9th unique code arrived.
        assert_eq!(s.recent_languages.len(), MAX_RECENT_LANGUAGES);
        assert_eq!(
            s.recent_languages,
            vec!["nl", "pt", "it", "ko", "ja", "es", "fr", "de"]
        );

        // Re-recording an existing code moves it to the front without duplicating.
        s.record_recent_language("fr");
        assert_eq!(s.recent_languages.len(), MAX_RECENT_LANGUAGES);
        assert_eq!(
            s.recent_languages,
            vec!["fr", "nl", "pt", "it", "ko", "ja", "es", "de"]
        );

        // Invalid code after populating does not alter list.
        s.record_recent_language("klingon");
        assert_eq!(
            s.recent_languages,
            vec!["fr", "nl", "pt", "it", "ko", "ja", "es", "de"]
        );
    }

    #[test]
    fn a_removed_language_is_remembered_until_the_message_was_seen() {
        for (code, name) in RETIRED_LANGUAGES {
            assert!(supported_language_name(code).is_none(), "{name} is offered again");
        }
        let load = |json: &str| {
            let v: Value = serde_json::from_str(json).unwrap();
            Settings::from_json_object(v.as_object().unwrap())
        };
        let s = load(r#"{"language": "cy"}"#);
        assert_eq!((s.language.as_str(), s.removed_language.as_str()), ("en", "cy"));
        // Still there after the next save and start, although the language is English by then.
        let again = load(&serde_json::to_string(&s).unwrap());
        assert_eq!(again.removed_language, "cy");
        // Nonsense in the file and a language that came back need no message.
        assert_eq!(load(r#"{"language": "qq"}"#).removed_language, "");
        assert_eq!(load(r#"{"language": "de", "removed_language": "th"}"#).removed_language, "");
    }

    #[test]
    fn save_and_reload_roundtrip() {
        let dir = temp_dir("roundtrip");
        let path = dir.join("settings.json");
        let mut s = Settings {
            language: "fr".to_owned(),
            onboarding_done: true,
            volume_duck: "25%".to_owned(),
            card_models: BTreeMap::from([("fr|light|cpu".to_owned(), "tinyasr-fr-de".to_owned())]),
            ..Settings::default()
        };
        s.replacements.insert("eqho".to_owned(), "Eqho".to_owned());
        s.save_to_path(&path).unwrap();

        let loaded = Settings::load_from_path(&path);
        assert_eq!(loaded, s);

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn first_run_hardware_defaults_toggle_live_text_by_gpu_vs_cpu_and_analytics_defaults_off() {
        let mut gpu_settings = Settings::default();
        assert!(!gpu_settings.analytics_enabled);
        assert_eq!(gpu_settings.crash_reports, CrashReportsConsent::Ask);

        gpu_settings.apply_first_run_hardware_defaults(crate::modelpick::HardwareSpecs {
            gpu_vram_mb: 8 * 1024,
            cpu_threads: 12,
            cpu_fast_simd: true,
            available_ram_mb: Some(16 * 1024),
            total_ram_mb: Some(32 * 1024),
        });
        assert!(gpu_settings.overlay_show_text);

        let mut cpu_settings = Settings::default();
        cpu_settings.apply_first_run_hardware_defaults(crate::modelpick::HardwareSpecs {
            gpu_vram_mb: 0,
            cpu_threads: 8,
            cpu_fast_simd: true,
            available_ram_mb: Some(16 * 1024),
            total_ram_mb: Some(16 * 1024),
        });
        assert!(!cpu_settings.overlay_show_text);

        // Existing persisted settings with explicit opt-in or crash consent round-trip intact.
        let dir = temp_dir("v096_defaults");
        let path = dir.join("settings.json");
        cpu_settings.overlay_show_text = true;
        cpu_settings.analytics_enabled = true;
        cpu_settings.crash_reports = CrashReportsConsent::Always;
        cpu_settings.save_to_path(&path).unwrap();

        let reloaded = Settings::load_from_path(&path);
        assert!(reloaded.overlay_show_text);
        assert!(reloaded.analytics_enabled);
        assert_eq!(reloaded.crash_reports, CrashReportsConsent::Always);
        // Legacy analytics_distinct_id from 0.9.5 is ignored cleanly and never persisted back.
        let legacy: Value = serde_json::from_str(
            r#"{"analytics_enabled": true, "analytics_distinct_id": "550e8400-e29b-41d4-a716-446655440000", "crash_reports": "NEVER"}"#,
        )
        .unwrap();
        let parsed = Settings::from_json_object(legacy.as_object().unwrap());
        assert!(parsed.analytics_enabled);
        assert_eq!(parsed.crash_reports, CrashReportsConsent::Never);
        let serialized = serde_json::to_string(&parsed).unwrap();
        assert!(!serialized.contains("analytics_distinct_id"));
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn overlay_blur_fonts_presets_and_reset_defaults_roundtrip() {
        let dir = temp_dir("overlay_presets");
        let path = dir.join("settings.json");

        let mut s = Settings::default();
        assert_eq!(s.overlay_panel_blur, DEFAULT_OVERLAY_PANEL_BLUR);
        assert_eq!(s.overlay_font_family, "segoe");
        assert_eq!(s.overlay_font_style, "regular");
        assert!(s.overlay_custom_preset.is_none());

        s.overlay_position = "top-right".to_owned();
        s.overlay_monitor = "cursor".to_owned();
        s.overlay_panel_opacity = 0.0;
        s.overlay_panel_blur = 0;
        s.overlay_font_family = "consolas".to_owned();
        s.overlay_font_style = "bold-italic".to_owned();
        s.overlay_font_size = 20;
        s.save_custom_overlay_preset();
        assert!(s.overlay_custom_preset.is_some());

        // Built-in visual preset keeps user's position & monitor while updating style.
        assert!(s.apply_builtin_overlay_preset("glass"));
        assert_eq!(s.overlay_position, "top-right");
        assert_eq!(s.overlay_monitor, "cursor");
        assert_eq!(s.overlay_panel_blur, 80);
        assert!((s.overlay_panel_opacity - 0.45).abs() < 1e-9);
        assert_eq!(s.overlay_font_size, 15);

        // Reset to defaults resets everything (including position & monitor) while keeping saved custom preset.
        s.reset_overlay_defaults();
        assert_eq!(s.overlay_position, "bottom-center");
        assert_eq!(s.overlay_monitor, "active");
        assert_eq!(s.overlay_panel_blur, DEFAULT_OVERLAY_PANEL_BLUR);
        assert_eq!(s.overlay_font_family, "segoe");
        assert_eq!(s.overlay_font_style, "regular");
        assert!(s.overlay_custom_preset.is_some());

        // Restoring saved custom preset brings back all custom fields.
        let custom = s.overlay_custom_preset.clone().unwrap();
        s.apply_overlay_preset(&custom);
        assert_eq!(s.overlay_position, "top-right");
        assert_eq!(s.overlay_font_family, "consolas");
        assert_eq!(s.overlay_font_style, "bold-italic");
        assert_eq!(s.overlay_font_size, 20);

        // Legacy string blur values ("off" / "soft" / "frosted") coerce cleanly to 0..=100.
        let legacy: Value = serde_json::from_str(r#"{"overlay_panel_blur": "frosted"}"#).unwrap();
        assert_eq!(Settings::from_json_object(legacy.as_object().unwrap()).overlay_panel_blur, 80);

        s.save_to_path(&path).unwrap();
        let reloaded = Settings::load_from_path(&path);
        assert_eq!(reloaded, s);
        let _ = fs::remove_dir_all(&dir);
    }

    proptest! {
        #[test]
        fn arbitrary_json_object_never_panics_and_stays_clamped(
            scale in -100.0_f64..100.0,
            opacity in -100.0_f64..100.0,
            panel_opacity in -100.0_f64..100.0,
            sens in -100.0_f64..100.0,
            ui in -100.0_f64..100.0,
            junk in ".*"
        ) {
            let mut map = serde_json::Map::new();
            if let Some(n) = serde_json::Number::from_f64(scale) {
                map.insert("overlay_pill_scale".to_owned(), Value::Number(n));
            }
            if let Some(n) = serde_json::Number::from_f64(opacity) {
                map.insert("overlay_opacity".to_owned(), Value::Number(n));
            }
            if let Some(n) = serde_json::Number::from_f64(panel_opacity) {
                map.insert("overlay_panel_opacity".to_owned(), Value::Number(n));
            }
            if let Some(n) = serde_json::Number::from_f64(sens) {
                map.insert("vad_sensitivity".to_owned(), Value::Number(n));
            }
            if let Some(n) = serde_json::Number::from_f64(ui) {
                map.insert("ui_scale".to_owned(), Value::Number(n));
            }
            map.insert("auto_paste".to_owned(), Value::String(junk.clone()));
            map.insert("overlay_font_size".to_owned(), Value::String(junk.clone()));
            map.insert("audio_device".to_owned(), Value::String(junk));

            let s = Settings::from_json_object(&map);
            prop_assert!((0.6..=1.4).contains(&s.overlay_pill_scale));
            prop_assert!((0.3..=1.0).contains(&s.overlay_opacity));
            prop_assert!((0.0..=1.0).contains(&s.overlay_panel_opacity));
            prop_assert!((0.5..=2.0).contains(&s.vad_sensitivity));
            prop_assert!((1.0..=2.0).contains(&s.ui_scale));
        }
    }

    #[test]
    fn voice_note_button_is_on_and_hidden_apps_are_kept_once() {
        let mut s = Settings::default();
        assert!(s.voice_note_button && s.voice_note_hidden_apps.is_empty());
        s.hide_voice_note_button_in(" Chrome.exe ");
        s.hide_voice_note_button_in("chrome.exe");
        s.hide_voice_note_button_in("");
        assert_eq!(s.voice_note_hidden_apps, ["chrome.exe"]);
        s.voice_note_button = false;
        let json = serde_json::to_value(&s).unwrap();
        let loaded = Settings::from_json_object(json.as_object().unwrap());
        assert_eq!(loaded.voice_note_hidden_apps, ["chrome.exe"]);
        assert!(!loaded.voice_note_button);
    }

    #[test]
    fn favorite_languages_toggle_coercion_and_roundtrip() {
        let mut s = Settings::default();
        assert!(s.favorite_languages.is_empty());
        assert!(s.toggle_favorite_language("BG"));
        assert!(s.toggle_favorite_language("nl"));
        assert!(!s.toggle_favorite_language("zz"));
        assert!(s.is_favorite_language("bg"));
        assert_eq!(s.favorite_languages, vec!["bg".to_owned(), "nl".to_owned()]);
        assert!(!s.toggle_favorite_language("bg"));
        assert_eq!(s.favorite_languages, vec!["nl".to_owned()]);

        let raw: serde_json::Value = serde_json::json!({
            "favorite_languages": ["BG", "xx", "en", "bg", 42, "nl"]
        });
        let loaded = Settings::from_json_object(raw.as_object().unwrap());
        assert_eq!(
            loaded.favorite_languages,
            vec!["bg".to_owned(), "en".to_owned(), "nl".to_owned()]
        );
    }
}
