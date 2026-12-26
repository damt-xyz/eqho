//! Pure state resolution and view-model builders for the Language tab
//! (cross-platform parity with Eqho Android: curated languages, 2-card `Light` + `High quality`
//! model ladder, conditional 3-option/2-option `Script` toggle for multi-script languages,
//! contextual NoticeBox, and grouped archive-style `Downloaded` list).

use std::collections::BTreeMap;
use std::sync::atomic::{AtomicBool, Ordering};

use eqho_core::modelpick::{HardwareSpecs, HardwareTier};
use eqho_core::modelstore::{
    COHERE_KEY, EARLIER_MODELS, MODELS, is_cohere_language, is_parakeet_v3_language, model_info,
};
use eqho_core::script::{resolve_script_for_language, script_options_for_language};
use eqho_core::settings::{
    LANGUAGE_TIERS, Settings, has_one_small_model, language_own_name, supported_language_name,
};
use eqho_core::tinypacks::{is_wrong_pack, tiny_pack_for_language};
use slint::{Model, ModelRc, VecModel};

use crate::model_notice::{forget_card_model, own_speech_card};
use crate::viewmodel::{
    effective_uses_gpu, model_size_label, ordered_languages_with_favorites,
};
use crate::{
    DashboardWindow, DownloadedModelItem, HeaderStatusState, LanguageNoticeState, LanguageSheetRow, QualityCardItem,
    ScriptOptionItem,
};

const BYTES_PER_MIB: u64 = 1024 * 1024;
const GPU_HIGH_MIN_VRAM_MB: u64 = 5632;
const GPU_MID_MIN_VRAM_MB: u64 = 3072;

/// Quality tier on the Eqho Language tab (cross-platform parity: `Light` and `High quality`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum DictationQuality {
    Light,
    High,
}

impl DictationQuality {
    #[must_use]
    pub const fn id(self) -> &'static str {
        match self {
            Self::Light => "light",
            Self::High => "high",
        }
    }

    /// Parse stored quality tier ID, migrating legacy `"fast"` and `"standard"` values to `Light`.
    #[must_use]
    pub fn parse(raw: &str) -> Option<Self> {
        match raw.trim().to_ascii_lowercase().as_str() {
            "light" | "fast" | "standard" => Some(Self::Light),
            "high" => Some(Self::High),
            _ => None,
        }
    }
}

/// One resolved speech quality option for a language on the current hardware mode.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct DesktopQualityOption {
    pub quality: DictationQuality,
    pub model_key: &'static str,
    pub description: &'static str,
    pub size_mb: u64,
}

/// From this size on a download is not "Light" any more.
const BALANCED_MIN_MB: u64 = 400;

const FROM_OLDER_VERSION: &str = "From an older version. Safe to remove.";

impl DesktopQualityOption {
    /// What users call it: "Light", "Balanced" or "High quality".
    ///
    /// The faster choice is only "Light" when its download is small. Some languages have no small
    /// model that is good enough, and 640 MB next to the 130 MB of English is not light.
    #[must_use]
    pub const fn title(&self) -> &'static str {
        match self.quality {
            DictationQuality::Light if self.size_mb >= BALANCED_MIN_MB => "Balanced",
            DictationQuality::Light => "Light",
            DictationQuality::High => "High quality",
        }
    }

    /// Why the download is this big, and for which languages it is used. Empty for small models
    /// and for models made for one language.
    #[must_use]
    pub fn size_info(&self, use_gpu: bool) -> String {
        if self.size_mb < BALANCED_MIN_MB {
            return String::new();
        }
        let mut names: Vec<&str> = LANGUAGE_TIERS
            .iter()
            .filter(|l| {
                quality_options_for_language_and_hardware(l.code, use_gpu)
                    .iter()
                    .any(|o| o.model_key == self.model_key)
            })
            .map(|l| l.name)
            .collect();
        if names.len() < 2 {
            return String::new();
        }
        names.sort_unstable();
        format!(
            "Bigger, because one model knows many languages. This one download works for {}:\n{}",
            names.len(),
            names.join(", ")
        )
    }
}

/// Build the conditional segmented `Script` items for `lang` (empty for single-script languages).
#[must_use]
pub fn build_script_options_for_language(
    lang: &str,
    preferences: &BTreeMap<String, String>,
) -> Vec<ScriptOptionItem> {
    let options = script_options_for_language(lang);
    if options.is_empty() {
        return Vec::new();
    }
    let active = resolve_script_for_language(lang, preferences);
    options
        .iter()
        .map(|opt| ScriptOptionItem {
            id: opt.id.into(),
            label: opt.label.into(),
            selected: opt.id.eq_ignore_ascii_case(active),
        })
        .collect()
}

/// Build the ordered speech quality options for every language Eqho offers: `Light` and
/// `High quality`, or only `Light` where no bigger model is good enough yet.
#[must_use]
pub fn quality_options_for_language_and_hardware(
    lang: &str,
    use_gpu: bool,
) -> Vec<DesktopQualityOption> {
    options_for_card(lang, use_gpu, SMALL_GRAPHICS_CARD.load(Ordering::Relaxed))
}

/// Whether this PC's graphics card is too small for the big Cohere model. Set once at the start of the
/// app, because a graphics card does not change while it runs.
static SMALL_GRAPHICS_CARD: AtomicBool = AtomicBool::new(false);

/// Tell the Language tab about the graphics card of this PC.
pub fn set_graphics_card(specs: HardwareSpecs) {
    SMALL_GRAPHICS_CARD.store(specs.gpu_vram_mb < GPU_MID_MIN_VRAM_MB, Ordering::Relaxed);
}

fn options_for_card(lang: &str, use_gpu: bool, small_card: bool) -> Vec<DesktopQualityOption> {
    let mut options = options_without_cohere(lang, use_gpu);
    // With a graphics card, High quality is the big Cohere model in its 14 languages. Light stays. A
    // small card keeps the models that fit.
    if use_gpu
        && !small_card
        && is_cohere_language(lang)
        && let Some(high) = options.iter_mut().find(|o| o.quality == DictationQuality::High)
    {
        *high = option(COHERE_KEY, DictationQuality::High, "For your graphics card");
    }
    options
}

fn options_without_cohere(lang: &str, use_gpu: bool) -> Vec<DesktopQualityOption> {
    let code = lang.trim().to_ascii_lowercase();
    if has_one_small_model(&code) {
        return vec![tiny_option(&code, DictationQuality::Light, "Fast and small")];
    }
    let specs: &[(&str, DictationQuality, &str)] = match code.as_str() {
        // The same with and without a graphics card: v2 made fewer mistakes than medium.en in all our
        // English tests, and is less than half the download.
        "en" => &[
            ("parakeet-110m-en", DictationQuality::Light, "Fast and small"),
            ("parakeet-tdt-v2", DictationQuality::High, "Most accurate"),
        ],
        // Major Western European languages: the bigger models stay clearly better.
        "es" | "de" | "it" | "pt" | "fr" | "nl" | "pl" | "ru" => {
            if use_gpu {
                &[
                    ("large-v3-turbo-q5", DictationQuality::Light, "Fast everyday"),
                    ("large-v3", DictationQuality::High, "Most accurate"),
                ]
            } else {
                return tiny_and(&code, "parakeet-tdt-v3", "Bigger model");
            }
        }
        // Everywhere below, Light is the small TinyASR pack and High quality the bigger model that Eqho
        // had before. In our tests the small one often won, but only real use can decide that, so both
        // stay and neither is called the most accurate.
        "cs" | "hr" | "sl" | "ro" | "da" => {
            return tiny_and(&code, "canary-1b-v2", "Accurate offline");
        }
        "mk" => return tiny_and(&code, "buzzasr-macedonian-q5", "Dedicated Macedonian"),
        "sr" => return tiny_and(&code, "cminja-serbian-q5", "Dedicated Serbian"),
        "hi" => return tiny_and(&code, "indicconformer-hi", "Dedicated Hindi"),
        "no" => return tiny_and(&code, "nb-whisper-large-no-q5", "Dedicated Norwegian"),
        "sv" => {
            let mut options = tiny_and(&code, "kb-whisper-large-sv-q5", "Dedicated Swedish");
            if use_gpu {
                options[0] = option("large-v3-turbo-q5", DictationQuality::Light, "Fast everyday");
            }
            return options;
        }
        "ar" | "ja" | "el" | "ko" | "vi" => {
            return tiny_and(&code, "cohere-transcribe-2.0-nano", "Bigger model");
        }
        // v3 also with a graphics card: on recordings from home microphones the 3 GB model made more
        // than twice as many mistakes.
        "sk" | "uk" => return tiny_and(&code, "parakeet-tdt-v3", "Bigger model"),
        "bg" | "fi" | "tr" | "id" | "ms" => {
            return if use_gpu {
                tiny_and(&code, "large-v3", "For a strong graphics card")
            } else if is_parakeet_v3_language(&code) {
                tiny_and(&code, "parakeet-tdt-v3", "Bigger model")
            } else {
                tiny_and(&code, "large-v3-turbo-q5", "Bigger and slower")
            };
        }
        // Mandarin. The small Cohere Nano is left out, because it repeats itself there.
        _ => {
            if use_gpu {
                &[
                    ("large-v3-turbo-q5", DictationQuality::Light, "Fast everyday"),
                    ("large-v3", DictationQuality::High, "Most accurate"),
                ]
            } else {
                return tiny_and(&code, "large-v3-turbo-q5", "Bigger and slower");
            }
        }
    };

    specs
        .iter()
        .map(|&(key, quality, desc)| option(key, quality, desc))
        .collect()
}

fn option(
    model_key: &'static str,
    quality: DictationQuality,
    description: &'static str,
) -> DesktopQualityOption {
    DesktopQualityOption {
        quality,
        model_key,
        description,
        size_mb: model_info(model_key).map_or(0, |m| m.size_mb),
    }
}

/// The small language pack as Light, and the bigger model `high` as High quality.
fn tiny_and(
    code: &str,
    high: &'static str,
    description: &'static str,
) -> Vec<DesktopQualityOption> {
    vec![
        tiny_option(code, DictationQuality::Light, "Fast and small"),
        option(high, DictationQuality::High, description),
    ]
}

/// The TinyASR language pack for `code` (every language of the app has one).
fn tiny_option(
    code: &str,
    quality: DictationQuality,
    description: &'static str,
) -> DesktopQualityOption {
    let key = tiny_pack_for_language(code).map_or("small-q5", |pack| pack.key);
    option(key, quality, description)
}

/// The only name users see for a speech model: `"German, Light"`, the same words as in the
/// Language tab. Catalog names such as "Global Mini" stay internal.
///
/// Only the language (or `""`) is returned when the model is not offered for it any more.
#[must_use]
pub fn speech_model_name(model_key: &str, lang: &str) -> String {
    let quality_on = |code: &str, gpu: bool| {
        quality_options_for_language_and_hardware(code, gpu)
            .into_iter()
            .find(|o| o.model_key == model_key)
            .map(|o| o.title())
    };
    // A few models are "Balanced" on a graphics card and "High quality" on a processor. An old
    // recording does not say which one ran, so the quality is left out for them.
    let quality_for = |code: &str| match (quality_on(code, true), quality_on(code, false)) {
        (Some(a), Some(b)) => (a == b).then_some(a),
        (a, b) => a.or(b),
    };
    let code = lang.trim().to_ascii_lowercase();
    if let Some(name) = supported_language_name(&code) {
        return match quality_for(&code) {
            Some(quality) => format!("{name}, {quality}"),
            None => name.to_owned(),
        };
    }
    // No language given: models made for a single language still say which one.
    let mut offered = LANGUAGE_TIERS
        .iter()
        .filter_map(|entry| Some((entry.name, quality_for(entry.code)?)));
    match (offered.next(), offered.next()) {
        (Some((name, quality)), None) => format!("{name}, {quality}"),
        _ => String::new(),
    }
}

/// Default quality tier for `lang` on real probed `specs` and active GPU/CPU mode.
#[must_use]
pub fn default_quality_for_language_and_specs(
    lang: &str,
    specs: HardwareSpecs,
    use_gpu: bool,
) -> DictationQuality {
    let code = lang.trim().to_ascii_lowercase();
    let options = quality_options_for_language_and_hardware(&code, use_gpu);
    let desired = if use_gpu {
        match specs.tier() {
            HardwareTier::GpuHigh | HardwareTier::GpuMid => {
                let strong = specs.tier() == HardwareTier::GpuHigh;
                if matches!(
                    code.as_str(),
                    "en" | "sk"
                        | "uk"
                        | "no"
                        | "mk"
                        | "sr"
                        | "ar"
                        | "ja"
                        | "ko"
                        | "vi"
                        | "el"
                        | "da"
                        | "sl"
                        | "hi"
                ) || strong && code == "sv"
                {
                    DictationQuality::High
                } else {
                    DictationQuality::Light
                }
            }
            _ => DictationQuality::Light,
        }
    } else {
        match specs.tier() {
            HardwareTier::CpuLight => DictationQuality::Light,
            _ => {
                // Not where High quality is a big Whisper model: that is slow without a graphics card.
                if matches!(
                    code.as_str(),
                    "en" | "es"
                        | "de"
                        | "it"
                        | "pt"
                        | "fr"
                        | "nl"
                        | "pl"
                        | "ru"
                        | "uk"
                        | "bg"
                        | "sk"
                        | "fi"
                        | "da"
                        | "sl"
                        | "hi"
                        | "ar"
                        | "ja"
                        | "ko"
                        | "vi"
                        | "el"
                ) {
                    DictationQuality::High
                } else {
                    DictationQuality::Light
                }
            }
        }
    };
    if options.iter().any(|o| o.quality == desired) {
        desired
    } else {
        options
            .first()
            .map(|o| o.quality)
            .unwrap_or(DictationQuality::Light)
    }
}

/// Resolve the chosen option for `(lang, stored_quality, active_model_key)`.
#[must_use]
pub fn chosen_speech_option(
    lang: &str,
    stored_quality: &str,
    active_model_key: &str,
    specs: HardwareSpecs,
    use_gpu: bool,
) -> Option<DesktopQualityOption> {
    let options = quality_options_for_language_and_hardware(lang, use_gpu);
    if options.is_empty() {
        return None;
    }
    if let Some(asked) = DictationQuality::parse(stored_quality)
        && let Some(opt) = options.iter().copied().find(|o| o.quality == asked)
    {
        return Some(opt);
    }
    if let Some(opt) = options
        .iter()
        .copied()
        .find(|o| o.model_key.eq_ignore_ascii_case(active_model_key))
    {
        return Some(opt);
    }
    let def = default_quality_for_language_and_specs(lang, specs, use_gpu);
    options
        .iter()
        .copied()
        .find(|o| o.quality == def)
        .or_else(|| options.first().copied())
}

/// Build the searchable language sheet rows (favorites pinned at top, native own name + English
/// name) without hardware-specific warnings (legacy helper for unit/render tests).
#[must_use]
pub fn build_language_sheet_rows(
    current_code: &str,
    favorites: &[String],
    query: &str,
) -> Vec<LanguageSheetRow> {
    build_language_sheet_rows_for_specs(
        current_code,
        favorites,
        query,
        HardwareSpecs {
            gpu_vram_mb: 12_288,
            cpu_threads: 8,
            cpu_fast_simd: true,
            total_ram_mb: Some(16_384),
            available_ram_mb: Some(12_288),
        },
        "auto",
    )
}

/// Return a short hardware spec warning when ALL models available for `lang` exceed this PC's
/// detected specs under `engine_backend` (e.g. `"Needs 4 GB VRAM"` or `"Slow on this PC"`).
/// Returns an empty string whenever at least one verified model for `lang` runs cleanly here.
#[must_use]
pub fn language_spec_warning_for_hardware(
    lang: &str,
    specs: HardwareSpecs,
    engine_backend: &str,
) -> String {
    let use_gpu = effective_uses_gpu(engine_backend, specs);
    let eff_specs = if use_gpu {
        specs
    } else {
        HardwareSpecs {
            gpu_vram_mb: 0,
            ..specs
        }
    };
    let options = quality_options_for_language_and_hardware(lang, use_gpu);
    if options.is_empty() {
        return String::new();
    }
    let mut min_vram_gb: Option<u64> = None;
    for opt in &options {
        match speech_hardware_constraint(opt.model_key, eff_specs, use_gpu) {
            None => return String::new(),
            Some(HardwareConstraint::Vram { need_gb, .. }) => {
                min_vram_gb = Some(min_vram_gb.map_or(need_gb, |cur| cur.min(need_gb)));
            }
            Some(HardwareConstraint::SlowOnCpu) => {}
        }
    }
    if let Some(gb) = min_vram_gb {
        format!("Needs {gb} GB VRAM")
    } else {
        "Slow on this PC".to_owned()
    }
}

/// Build the searchable language sheet rows with hardware spec warnings when all models for a
/// language exceed this PC's VRAM/CPU specs.
#[must_use]
pub fn build_language_sheet_rows_for_specs(
    current_code: &str,
    favorites: &[String],
    query: &str,
    specs: HardwareSpecs,
    engine_backend: &str,
) -> Vec<LanguageSheetRow> {
    let q = query.trim().to_lowercase();
    let cur = current_code.trim().to_ascii_lowercase();
    ordered_languages_with_favorites(favorites)
        .into_iter()
        .filter_map(|entry| {
            let own = language_own_name(entry.code);
            let eng = if own.eq_ignore_ascii_case(entry.name) {
                ""
            } else {
                entry.name
            };
            if !q.is_empty() {
                let matches = own.to_lowercase().contains(&q)
                    || entry.name.to_lowercase().contains(&q)
                    // The list says "Mandarin" and "Persian", many people look for the other name.
                    || (entry.code == "zh" && "chinese".starts_with(q.as_str()))
                    || (entry.code == "fa" && "farsi".starts_with(q.as_str()))
                    || entry.code.to_ascii_lowercase().contains(&q);
                if !matches {
                    return None;
                }
            }
            let is_favorite = favorites
                .iter()
                .any(|f| f.trim().eq_ignore_ascii_case(entry.code));
            let spec_warning =
                language_spec_warning_for_hardware(entry.code, specs, engine_backend);
            Some(LanguageSheetRow {
                code: entry.code.into(),
                own_name: own.into(),
                english_name: eng.into(),
                is_current: entry.code.eq_ignore_ascii_case(&cur),
                is_favorite,
                spec_warning: spec_warning.into(),
            })
        })
        .collect()
}

/// Native name + optional English subtitle for the Language box header.
#[must_use]
pub fn language_header_names(code: &str) -> (String, String) {
    let own = language_own_name(code);
    let eng = supported_language_name(code).unwrap_or("English");
    if own.eq_ignore_ascii_case(eng) {
        (own.to_owned(), String::new())
    } else {
        (own.to_owned(), eng.to_owned())
    }
}

/// Hardware suitability classification for a quality card on Desktop.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum HardwareConstraint {
    Vram { need_gb: u64, have_gb: u64 },
    SlowOnCpu,
}

fn speech_hardware_constraint(
    model_key: &str,
    specs: HardwareSpecs,
    use_gpu: bool,
) -> Option<HardwareConstraint> {
    let have_vram_gb = (specs.gpu_vram_mb + 512) / 1024;
    match model_key {
        "large-v3" => {
            if !use_gpu {
                Some(HardwareConstraint::SlowOnCpu)
            } else if specs.gpu_vram_mb < GPU_HIGH_MIN_VRAM_MB {
                Some(HardwareConstraint::Vram {
                    need_gb: 6,
                    have_gb: have_vram_gb,
                })
            } else {
                None
            }
        }
        "medium.en" | "large-v3-turbo-q5" | "large-v3-turbo" | COHERE_KEY => {
            if !use_gpu {
                Some(HardwareConstraint::SlowOnCpu)
            } else if specs.gpu_vram_mb < GPU_MID_MIN_VRAM_MB {
                Some(HardwareConstraint::Vram {
                    need_gb: 4,
                    have_gb: have_vram_gb,
                })
            } else {
                None
            }
        }
        "kb-whisper-large-sv-q5"
        | "nb-whisper-large-no-q5"
        | "buzzasr-macedonian-q5"
        | "cminja-serbian-q5" => {
            if !use_gpu && matches!(specs.tier(), HardwareTier::CpuLight) {
                Some(HardwareConstraint::SlowOnCpu)
            } else if use_gpu && specs.gpu_vram_mb < GPU_MID_MIN_VRAM_MB {
                Some(HardwareConstraint::Vram {
                    need_gb: 4,
                    have_gb: have_vram_gb,
                })
            } else {
                None
            }
        }
        "parakeet-tdt-v2" | "parakeet-tdt-v3" | "canary-1b-v2"
            if matches!(specs.tier(), HardwareTier::CpuLight) =>
        {
            Some(HardwareConstraint::SlowOnCpu)
        }
        _ => None,
    }
}

#[must_use]
pub fn empty_notice() -> LanguageNoticeState {
    LanguageNoticeState {
        card_index: 0,
        visible: false,
        kind: "".into(),
        card_name: "".into(),
        title_prefix: "".into(),
        title_suffix: "".into(),
        body1: "".into(),
        body2: "".into(),
        action_label: "".into(),
        action_kind: "".into(),
        progress: 0.0,
    }
}

/// Input snapshot for resolving the Speech view of the Language tab.
#[derive(Debug)]
pub struct SpeechLanguageTabInput<'a> {
    pub language_code: &'a str,
    pub language_scripts: &'a BTreeMap<String, String>,
    pub stored_quality: &'a str,
    pub active_model_key: &'a str,
    pub cached_keys: &'a [&'a str],
    pub downloading_key: Option<&'a str>,
    pub loading_key: Option<&'a str>,
    pub download_progress: f32,
    pub download_detail: &'a str,
    pub error_key: Option<&'a str>,
    pub ready_key: Option<&'a str>,
    pub free_storage_bytes: Option<u64>,
    pub specs: HardwareSpecs,
    pub engine_backend: &'a str,
    pub owned_cards: &'a [String],
    pub recent_languages: &'a [String],
    pub dismissed_notice_key: Option<&'a str>,
}

/// Complete resolved output for the Speech view of the Language tab.
#[derive(Debug, Clone)]
pub struct SpeechLanguageTabState {
    pub own_name: String,
    pub english_name: String,
    pub script_options: Vec<ScriptOptionItem>,
    pub chosen_quality_id: String,
    pub chosen_model_key: String,
    pub notice_key: String,
    pub cards: Vec<QualityCardItem>,
    pub notice: LanguageNoticeState,
    pub downloaded: Vec<DownloadedModelItem>,
    pub general_summary_quality: String,
}

/// The part of a download message after "Downloading 42%", which the card shows by itself.
fn download_amount(detail: &str) -> &str {
    match detail.split_once(" · ") {
        Some((first, rest)) if first.starts_with("Downloading") => rest,
        _ => detail,
    }
}

/// Put `rows` on the screen. While the number of rows stays the same, only the changed ones are
/// drawn again. A new list would build every row anew, which is far too much work for something
/// that happens several times a second, like the progress of a download.
pub fn update_rows<T: Clone + PartialEq + 'static>(
    shown: &ModelRc<T>,
    rows: Vec<T>,
    replace: impl FnOnce(ModelRc<T>),
) {
    if shown.row_count() != rows.len() {
        replace(ModelRc::new(VecModel::from(rows)));
        return;
    }
    for (i, row) in rows.into_iter().enumerate() {
        if shown.row_data(i).as_ref() != Some(&row) {
            shown.set_row_data(i, row);
        }
    }
}

/// Show `cards`. Cards of the same models change in place, so they can grow smoothly and keep the
/// pointer and the keyboard focus while a download runs.
pub fn show_speech_quality_cards(dash: &DashboardWindow, cards: Vec<QualityCardItem>) {
    let shown = dash.get_speech_quality_cards();
    let same_models = shown
        .iter()
        .zip(&cards)
        .all(|(a, b)| a.model_key == b.model_key && a.quality_id == b.quality_id);
    if same_models {
        update_rows(&shown, cards, |rows| dash.set_speech_quality_cards(rows));
    } else {
        dash.set_speech_quality_cards(ModelRc::new(VecModel::from(cards)));
    }
}

fn format_free_storage_label(bytes: u64) -> String {
    let mb = bytes / BYTES_PER_MIB;
    model_size_label(mb)
}

/// Resolve every card, conditional Script toggle, contextual notice box, grouped Downloaded row,
/// and General summary caption for the Speech section of the Language tab.
#[must_use]
pub fn resolve_speech_language_tab(input: &SpeechLanguageTabInput<'_>) -> SpeechLanguageTabState {
    let use_gpu = effective_uses_gpu(input.engine_backend, input.specs);
    let eff_specs = if use_gpu {
        input.specs
    } else {
        HardwareSpecs {
            gpu_vram_mb: 0,
            ..input.specs
        }
    };
    let (own_name, english_name) = language_header_names(input.language_code);
    let script_options =
        build_script_options_for_language(input.language_code, input.language_scripts);
    let options = quality_options_for_language_and_hardware(input.language_code, use_gpu);
    let chosen = chosen_speech_option(
        input.language_code,
        input.stored_quality,
        input.active_model_key,
        eff_specs,
        use_gpu,
    );
    // The faster choice next to the chosen one, by the name the user sees.
    let other_light = chosen.and_then(|ch| {
        options
            .iter()
            .find(|o| o.quality == DictationQuality::Light && o.model_key != ch.model_key)
            .map(|o| o.title())
    });

    let own_english = supported_language_name(input.language_code).unwrap_or(&own_name);

    let mut notice = empty_notice();
    let mut notice_key = String::new();
    let mut cards = Vec::with_capacity(options.len());

    for opt in &options {
        let is_chosen = chosen.map(|c| c.quality == opt.quality).unwrap_or(false);
        let is_cached = input.cached_keys.contains(&opt.model_key);
        let is_downloading = input.downloading_key == Some(opt.model_key) && !is_cached;
        let is_loading = input.loading_key == Some(opt.model_key) && is_cached && !is_downloading;
        let is_active = opt.model_key.eq_ignore_ascii_case(input.active_model_key)
            && is_cached
            && !is_downloading;
        let is_failed = input.error_key == Some(opt.model_key) && !is_cached && !is_downloading;
        let size_label = model_size_label(opt.size_mb);
        let constraint = speech_hardware_constraint(opt.model_key, eff_specs, use_gpu);
        let storage_short = !is_cached
            && !is_downloading
            && input
                .free_storage_bytes
                .is_some_and(|free| free < opt.size_mb * BYTES_PER_MIB);

        let (kind, error_kind, bottom_text, progress) = if is_downloading {
            let pct = input.download_progress.clamp(0.0, 1.0);
            ("downloading", "", size_label.clone(), pct)
        } else if !is_chosen {
            if is_cached {
                ("idle_downloaded", "", "Downloaded".to_owned(), 1.0)
            } else if let Some(HardwareConstraint::Vram { need_gb, .. }) = constraint {
                (
                    "unavailable",
                    "ram",
                    format!("Needs {need_gb} GB VRAM"),
                    0.0,
                )
            } else if matches!(constraint, Some(HardwareConstraint::SlowOnCpu)) {
                ("unavailable", "slow", size_label.clone(), 0.0)
            } else {
                ("idle", "", size_label.clone(), 0.0)
            }
        } else if is_cached {
            let bottom = if is_loading {
                "Loading…".to_owned()
            } else if is_active {
                "In use".to_owned()
            } else {
                "Downloaded".to_owned()
            };
            let card_kind = if is_active || is_loading {
                "active_ready"
            } else {
                "idle_downloaded"
            };
            (card_kind, "", bottom, 1.0)
        } else if is_failed {
            ("error", "stopped", size_label.clone(), 0.0)
        } else if storage_short {
            ("error", "storage", size_label.clone(), 0.0)
        } else if let Some(HardwareConstraint::Vram { need_gb, .. }) = constraint {
            (
                "error",
                "ram",
                format!("Needs {need_gb} GB VRAM"),
                0.0,
            )
        } else if matches!(constraint, Some(HardwareConstraint::SlowOnCpu)) {
            ("error", "slow", size_label.clone(), 0.0)
        } else {
            ("chosen_needs_download", "", size_label.clone(), 0.0)
        };

        // The bottom line of the card. Only the chosen card and a running download open it.
        let (foot_kind, foot_text, foot_open) = match (kind, error_kind) {
            ("downloading", _) => (
                "progress",
                format!("Downloading {}%", (progress * 100.0).round() as i32),
                true,
            ),
            ("chosen_needs_download", _) => ("download", "Download".to_owned(), true),
            ("error", "stopped") => ("download", "Try again".to_owned(), true),
            ("error", "storage") => ("off", "Not enough space".to_owned(), true),
            ("error", _) => ("download", "Download anyway".to_owned(), true),
            ("idle", _) => ("other", "Download".to_owned(), false),
            ("unavailable", _) => ("choose", "Download".to_owned(), false),
            _ => ("done", "Downloaded".to_owned(), false),
        };

        if is_chosen {
            let card_name = opt.title();
            let candidate_notice = match kind {
                "error" => match error_kind {
                    "storage" => {
                        let free_label =
                            format_free_storage_label(input.free_storage_bytes.unwrap_or(0));
                        Some((
                            "storage",
                            LanguageNoticeState {
                                card_index: 0,
                                visible: true,
                                kind: "storage".into(),
                                card_name: card_name.into(),
                                title_prefix: "".into(),
                                title_suffix: " needs storage".into(),
                                body1: format!("It needs {size_label} of free storage.").into(),
                                body2: format!("This drive has {free_label} free.").into(),
                                action_label: "Open folder".into(),
                                action_kind: "open_folder".into(),
                                progress: 0.0,
                            },
                        ))
                    }
                    "ram" => {
                        let (need_gb, have_gb) = match constraint {
                            Some(HardwareConstraint::Vram { need_gb, have_gb }) => {
                                (need_gb, have_gb)
                            }
                            _ => (4, 0),
                        };
                        let have_line = if have_gb > 0 {
                            format!("This PC has {have_gb} GB of VRAM.")
                        } else {
                            "This PC does not have a dedicated GPU with enough VRAM.".to_owned()
                        };
                        Some((
                            "ram",
                            LanguageNoticeState {
                                card_index: 0,
                                visible: true,
                                kind: "ram".into(),
                                card_name: card_name.into(),
                                title_prefix: "".into(),
                                title_suffix: " needs more VRAM".into(),
                                body1: format!("It needs a graphics card with {need_gb} GB of VRAM.")
                                    .into(),
                                body2: have_line.into(),
                                action_label: "".into(),
                                action_kind: "".into(),
                                progress: 0.0,
                            },
                        ))
                    }
                    "slow" => {
                        let body2 = match other_light {
                            Some(name) => format!("{name} works well here."),
                            None => "May take a moment on older processors.".to_owned(),
                        };
                        Some((
                            "slow",
                            LanguageNoticeState {
                                card_index: 0,
                                visible: true,
                                kind: "slow".into(),
                                card_name: card_name.into(),
                                title_prefix: "".into(),
                                title_suffix: " may feel slow on this PC".into(),
                                body1: "This model is built for faster hardware.".into(),
                                body2: body2.into(),
                                action_label: "".into(),
                                action_kind: "".into(),
                                progress: 0.0,
                            },
                        ))
                    }
                    _ => Some((
                        "stopped",
                        LanguageNoticeState {
                            card_index: 0,
                            visible: true,
                            kind: "stopped".into(),
                            card_name: card_name.into(),
                            title_prefix: "".into(),
                            title_suffix: " download stopped".into(),
                            body1: "Check your internet connection.".into(),
                            body2: "".into(),
                            action_label: "".into(),
                            action_kind: "".into(),
                            progress: 0.0,
                        },
                    )),
                },
                "active_ready" => {
                    if input.ready_key == Some(opt.model_key) && !is_loading {
                        let shared_with = languages_sharing_model(input, opt.model_key, use_gpu);
                        Some((
                            "ready",
                            LanguageNoticeState {
                                card_index: 0,
                                visible: true,
                                kind: "ready".into(),
                                card_name: card_name.into(),
                                title_prefix: "".into(),
                                title_suffix: " is ready".into(),
                                body1: if shared_with.is_empty() {
                                    "Works offline.".into()
                                } else {
                                    format!("{own_english} uses the same model as {shared_with}, so there is nothing to download.").into()
                                },
                                body2: "".into(),
                                action_label: "".into(),
                                action_kind: "".into(),
                                progress: 1.0,
                            },
                        ))
                    } else {
                        None
                    }
                }
                _ => None,
            };

            if let Some((n_kind, mut n_state)) = candidate_notice {
                n_state.card_index = cards.len() as i32;
                notice_key = format!("{}/{}", opt.model_key, n_kind);
                if input.dismissed_notice_key == Some(notice_key.as_str()) {
                    n_state.visible = false;
                }
                notice = n_state;
            }
        }

        cards.push(QualityCardItem {
            quality_id: opt.quality.id().into(),
            model_key: opt.model_key.into(),
            icon_key: match opt.title() {
                "Light" => "feather",
                "Balanced" => "scales",
                _ => "diamond",
            }
            .into(),
            title: opt.title().into(),
            description: opt.description.into(),
            size_label: size_label.into(),
            kind: kind.into(),
            error_kind: error_kind.into(),
            chosen: is_chosen,
            bottom_text: bottom_text.into(),
            progress,
            detail: if is_downloading {
                download_amount(input.download_detail).into()
            } else {
                "".into()
            },
            info: opt.size_info(use_gpu).into(),
            foot_kind: foot_kind.into(),
            foot_text: foot_text.into(),
            foot_open,
            row_open: false,
        });
    }
    let row_open = cards.iter().any(|c| c.foot_open);
    for card in &mut cards {
        card.row_open = row_open;
    }

    let downloaded = build_downloaded_speech_items(
        input.owned_cards,
        input.cached_keys,
        input.active_model_key,
        input.language_code,
        input.recent_languages,
        use_gpu,
    );

    let active_there = input.cached_keys.contains(&input.active_model_key)
        && !is_wrong_pack(input.active_model_key, input.language_code);
    let has_card = |key: &str| options.iter().any(|o| o.model_key == key);
    let general_summary_quality = if let Some(ch) = chosen
        && active_there
        && !has_card(input.active_model_key)
        && !input.cached_keys.contains(&ch.model_key)
        && input.downloading_key != Some(ch.model_key)
    {
        // A model from an earlier version: dictation works, so nothing is "needed".
        format!("Earlier model in use · {} available", ch.title())
    } else if let Some(ch) = chosen {
        let state_word = if input.downloading_key == Some(ch.model_key) {
            let pct = (input.download_progress.clamp(0.0, 1.0) * 100.0).round() as i32;
            format!("Downloading {pct}%")
        } else if input.loading_key == Some(ch.model_key) {
            "Loading…".to_owned()
        } else if input.cached_keys.contains(&ch.model_key) {
            "Ready".to_owned()
        } else {
            "Download needed".to_owned()
        };
        format!("{} · {state_word}", ch.title())
    } else {
        speech_model_name(input.active_model_key, input.language_code)
    };

    SpeechLanguageTabState {
        own_name,
        english_name,
        script_options,
        chosen_quality_id: chosen
            .map(|c| c.quality.id().to_owned())
            .unwrap_or_default(),
        chosen_model_key: chosen
            .map(|c| c.model_key.to_owned())
            .unwrap_or_else(|| input.active_model_key.to_owned()),
        notice_key,
        cards,
        notice,
        downloaded,
        general_summary_quality,
    }
}

/// One language and quality that uses a downloaded speech model.
#[derive(Debug, Clone, PartialEq, Eq)]
struct SpeechCard {
    row_id: String,
    lang: String,
    quality: DictationQuality,
    title: &'static str,
    model_key: &'static str,
}

impl SpeechCard {
    fn new(lang: &str, opt: DesktopQualityOption) -> Self {
        Self {
            row_id: format!("{lang}|{}", opt.quality.id()),
            lang: lang.to_owned(),
            quality: opt.quality,
            title: opt.title(),
            model_key: opt.model_key,
        }
    }

    fn language_name(&self) -> &str {
        supported_language_name(&self.lang).unwrap_or(&self.lang)
    }
}

/// The cards the user really has: saved in settings, with their model still on disk.
fn owned_speech_cards(
    owned_cards: &[String],
    cached_keys: &[&str],
    use_gpu: bool,
) -> Vec<SpeechCard> {
    let mut owned: Vec<SpeechCard> = Vec::new();
    for raw in owned_cards {
        let Some((lang_raw, q_raw)) = raw.split_once('|') else {
            continue;
        };
        let Some(quality) = DictationQuality::parse(q_raw) else {
            continue;
        };
        let lang = lang_raw.trim().to_ascii_lowercase();
        if supported_language_name(&lang).is_none() {
            continue;
        }
        let find = |gpu: bool| {
            quality_options_for_language_and_hardware(&lang, gpu)
                .into_iter()
                .find(|o| o.quality == quality)
        };
        if let Some(opt) = find(use_gpu).or_else(|| find(!use_gpu))
            && cached_keys.contains(&opt.model_key)
        {
            let card = SpeechCard::new(&lang, opt);
            if !owned.iter().any(|c| c.row_id == card.row_id) {
                owned.push(card);
            }
        }
    }
    owned
}

/// Cards for models that no saved card covers, such as downloads from an older version. They go
/// to the languages the user has really picked (current, then recent), and to English last.
fn implied_speech_cards(
    owned: &[SpeechCard],
    cached_keys: &[&str],
    current_lang: &str,
    recent_languages: &[String],
    use_gpu: bool,
) -> Vec<SpeechCard> {
    let mut known: Vec<String> = Vec::new();
    for lang in std::iter::once(current_lang).chain(recent_languages.iter().map(String::as_str)) {
        let lang = lang.trim().to_ascii_lowercase();
        if !lang.is_empty() && !known.contains(&lang) {
            known.push(lang);
        }
    }
    let mut implied: Vec<SpeechCard> = Vec::new();
    for &key in cached_keys {
        if owned.iter().any(|c| c.model_key == key) {
            continue;
        }
        let card_for = |lang: &str| {
            quality_options_for_language_and_hardware(lang, use_gpu)
                .into_iter()
                .find(|o| o.model_key == key)
                .map(|o| SpeechCard::new(lang, o))
        };
        let mut cards: Vec<SpeechCard> = known.iter().filter_map(|l| card_for(l)).collect();
        if cards.is_empty() {
            cards.extend(card_for("en"));
        }
        implied.extend(cards);
    }
    implied
}

/// What changed after the user picked a language or a quality.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct SpeechSwitch {
    /// Another model that is already on disk is active now and has to be loaded.
    pub loads_model: bool,
    /// The language is new in the list, and it uses a model that was already downloaded.
    pub reuses_model: bool,
}

fn switch_speech_card(
    s: &mut Settings,
    opt: Option<DesktopQualityOption>,
    cached_keys: &[&str],
    use_gpu: bool,
) -> SpeechSwitch {
    let Some(opt) = opt.filter(|o| cached_keys.contains(&o.model_key)) else {
        return SpeechSwitch {
            loads_model: false,
            reuses_model: false,
        };
    };
    let card_id = format!("{}|{}", s.language, opt.quality.id());
    let reuses_model = !s.downloaded_cards.contains(&card_id);
    own_speech_card(s, card_id, opt.model_key, use_gpu);
    let loads_model = s.model_size != opt.model_key;
    if loads_model {
        s.model_size = opt.model_key.to_owned();
    }
    SpeechSwitch {
        loads_model,
        reuses_model,
    }
}

/// Keep a row for each model the user already has, before the choice below changes who uses it.
pub(crate) fn save_implied_speech_cards(s: &mut Settings, cached_keys: &[&str], use_gpu: bool) {
    let owned = owned_speech_cards(&s.downloaded_cards, cached_keys, use_gpu);
    let implied = implied_speech_cards(
        &owned,
        cached_keys,
        &s.language,
        &s.recent_languages,
        use_gpu,
    );
    for card in implied {
        if !s.downloaded_cards.contains(&card.row_id) {
            own_speech_card(s, card.row_id, card.model_key, use_gpu);
        }
    }
}

/// Switch dictation to `lang` with the best quality for this PC. When that quality is not
/// downloaded but the language's other one is, use the one that works right away.
pub fn switch_speech_language(
    s: &mut Settings,
    lang: &str,
    cached_keys: &[&str],
    specs: HardwareSpecs,
) -> SpeechSwitch {
    let use_gpu = effective_uses_gpu(&s.engine_backend, specs);
    let specs = if use_gpu {
        specs
    } else {
        HardwareSpecs {
            gpu_vram_mb: 0,
            ..specs
        }
    };
    save_implied_speech_cards(s, cached_keys, use_gpu);
    s.language = lang.to_owned();
    s.removed_language.clear();
    s.record_recent_language(lang);
    let best = default_quality_for_language_and_specs(lang, specs, use_gpu);
    let options = quality_options_for_language_and_hardware(lang, use_gpu);
    let is_cached = |o: &&DesktopQualityOption| cached_keys.contains(&o.model_key);
    let opt = options
        .iter()
        .filter(is_cached)
        .find(|o| o.quality == best)
        .or_else(|| options.iter().find(is_cached))
        .copied();
    s.dictation_quality = opt.map_or(best, |o| o.quality).id().to_owned();
    if opt.is_none()
        && let Some(older) = older_model_for(lang, cached_keys)
    {
        // Its card shows the download, but until then dictation works with what is there.
        let loads_model = s.model_size != older;
        s.model_size = older.to_owned();
        return SpeechSwitch {
            loads_model,
            reuses_model: false,
        };
    }
    switch_speech_card(s, opt, cached_keys, use_gpu)
}

/// After an update: a model that was Light can be High quality now. The card of the model that is
/// in use stays the chosen one, unless the chosen card's own model is there too. When the model in
/// use is gone, another one of the language that is on this PC takes over.
pub fn keep_card_of_model_in_use(s: &mut Settings, cached_keys: &[&str], specs: HardwareSpecs) {
    let use_gpu = effective_uses_gpu(&s.engine_backend, specs);
    let options = quality_options_for_language_and_hardware(&s.language, use_gpu);
    let chosen = DictationQuality::parse(&s.dictation_quality);
    let there = |o: &DesktopQualityOption| cached_keys.contains(&o.model_key);
    if !cached_keys.contains(&s.model_size.as_str()) {
        let of_chosen_card = options.iter().find(|o| Some(o.quality) == chosen && there(o));
        if let Some(o) = of_chosen_card.or_else(|| options.iter().find(|o| there(o))) {
            s.model_size = o.model_key.to_owned();
            s.dictation_quality = o.quality.id().to_owned();
        } else if let Some(older) = older_model_for(&s.language, cached_keys) {
            s.model_size = older.to_owned();
        }
        return;
    }
    if options.iter().any(|o| Some(o.quality) == chosen && there(o)) {
        return;
    }
    if let Some(used) = options.iter().find(|o| o.model_key == s.model_size && there(o)) {
        s.dictation_quality = used.quality.id().to_owned();
    }
}

/// A downloaded model that earlier versions offered for `lang`, best first. It is not on a card any
/// more, but nobody should have to download something new to keep a language they already had.
pub(crate) fn older_model_for(lang: &str, cached_keys: &[&str]) -> Option<&'static str> {
    let code = lang.trim().to_ascii_lowercase();
    let own: &[&'static str] = match code.as_str() {
        "en" => &[
            "parakeet-tdt-v2",
            "medium.en",
            "large-v3-turbo-q5",
            "large-v3-turbo",
            "large-v3",
            "distil-small.en",
            "small.en-q5",
            "medium",
            "small",
            "small-q5",
            "base",
            "base-q5",
        ],
        "da" | "no" | "mk" | "sr" | "sl" | "hi" => &[],
        "el" => &["cohere-transcribe-2.0-nano"],
        "sv" => &["canary-1b-v2"],
        "ar" => &["cohere-transcribe-2.0-nano", "arabic-fastconformer"],
        "ja" => &["cohere-transcribe-2.0-nano", "reazonspeech-ja"],
        "ko" | "vi" => &["cohere-transcribe-2.0-nano", "large-v3-turbo-q5"],
        _ if is_parakeet_v3_language(&code) => {
            &["parakeet-tdt-v3", "large-v3-turbo-q5", "large-v3-turbo", "large-v3", "medium", "small", "small-q5"]
        }
        _ => &["large-v3-turbo-q5", "large-v3-turbo", "large-v3", "medium", "small", "small-q5"],
    };
    own.iter().copied().find(|key| cached_keys.contains(key))
}

/// Switch the current language to `quality`.
pub fn switch_speech_quality(
    s: &mut Settings,
    quality: DictationQuality,
    cached_keys: &[&str],
    specs: HardwareSpecs,
) -> SpeechSwitch {
    let use_gpu = effective_uses_gpu(&s.engine_backend, specs);
    save_implied_speech_cards(s, cached_keys, use_gpu);
    s.dictation_quality = quality.id().to_owned();
    let opt = quality_options_for_language_and_hardware(&s.language, use_gpu)
        .into_iter()
        .find(|o| o.quality == quality);
    switch_speech_card(s, opt, cached_keys, use_gpu)
}

/// Remove one row of the downloaded list. Returns whether the model files can be deleted, which
/// is only the case when no other language uses the model.
pub fn remove_speech_card(
    s: &mut Settings,
    row_id: &str,
    model_key: &str,
    cached_keys: &[&str],
    specs: HardwareSpecs,
) -> bool {
    let use_gpu = effective_uses_gpu(&s.engine_backend, specs);
    save_implied_speech_cards(s, cached_keys, use_gpu);
    s.downloaded_cards
        .retain(|id| !id.eq_ignore_ascii_case(row_id));
    forget_card_model(s, row_id);
    let still_used = owned_speech_cards(&s.downloaded_cards, cached_keys, use_gpu)
        .iter()
        .any(|c| c.model_key == model_key);
    if still_used {
        return false;
    }
    if s.model_size.eq_ignore_ascii_case(model_key) {
        let next = quality_options_for_language_and_hardware(&s.language, use_gpu)
            .into_iter()
            .map(|o| o.model_key)
            .find(|k| *k != model_key && cached_keys.contains(k));
        if let Some(next) = next {
            s.model_size = next.to_owned();
        }
    }
    true
}

/// "German", "German and French", "German, French and 2 more".
pub(crate) fn join_language_names(names: &[&str]) -> String {
    match names {
        [] => String::new(),
        [one] => (*one).to_owned(),
        [one, two] => format!("{one} and {two}"),
        [one, two, rest @ ..] => format!("{one}, {two} and {} more", rest.len()),
    }
}

/// Every curated language that offers `model_key`, on this kind of PC first.
fn languages_offering_model(model_key: &str, use_gpu: bool) -> Vec<&'static str> {
    let mut names: Vec<&'static str> = Vec::new();
    for gpu in [use_gpu, !use_gpu] {
        for entry in LANGUAGE_TIERS {
            if quality_options_for_language_and_hardware(entry.code, gpu)
                .iter()
                .any(|o| o.model_key == model_key)
                && !names.contains(&entry.name)
            {
                names.push(entry.name);
            }
        }
    }
    names
}

/// The user's other languages that use `model_key`, as text, or empty when there are none.
fn languages_sharing_model(
    input: &SpeechLanguageTabInput<'_>,
    model_key: &str,
    use_gpu: bool,
) -> String {
    let owned = owned_speech_cards(input.owned_cards, input.cached_keys, use_gpu);
    let names: Vec<&str> = owned
        .iter()
        .filter(|c| c.model_key == model_key && !c.lang.eq_ignore_ascii_case(input.language_code))
        .map(SpeechCard::language_name)
        .collect();
    join_language_names(&names)
}

/// Build the `DOWNLOADED MODELS` rows: one row per language the user has set up. Languages that
/// share a model sit next to each other, and only the first one shows the size.
#[must_use]
pub fn build_downloaded_speech_items(
    owned_cards: &[String],
    cached_keys: &[&str],
    active_model_key: &str,
    current_lang: &str,
    recent_languages: &[String],
    use_gpu: bool,
) -> Vec<DownloadedModelItem> {
    let mut cards = owned_speech_cards(owned_cards, cached_keys, use_gpu);
    let implied =
        implied_speech_cards(&cards, cached_keys, current_lang, recent_languages, use_gpu);
    cards.extend(implied);

    let mut rows = Vec::new();
    for (i, first) in cards.iter().enumerate() {
        if cards[..i].iter().any(|c| c.model_key == first.model_key) {
            continue;
        }
        let Some(info) = model_info(first.model_key) else {
            continue;
        };
        let size_label = model_size_label(info.size_mb);
        let group: Vec<&SpeechCard> = cards
            .iter()
            .filter(|c| c.model_key == first.model_key)
            .collect();
        for (n, card) in group.iter().enumerate() {
            let others: Vec<&str> = group
                .iter()
                .filter(|c| c.row_id != card.row_id)
                .map(|c| c.language_name())
                .collect();
            let shared_note = match (others.is_empty(), n) {
                (true, _) => String::new(),
                (false, 0) => format!("Also used by {}", join_language_names(&others)),
                (false, _) => format!("Uses the same model as {}", first.language_name()),
            };
            let remove_note = if others.is_empty() {
                format!("This frees {size_label}.")
            } else {
                format!("The model stays for {}.", join_language_names(&others))
            };
            rows.push(DownloadedModelItem {
                row_id: card.row_id.clone().into(),
                model_key: card.model_key.into(),
                label: format!("{}, {}", card.language_name(), card.title).into(),
                shared_note: shared_note.into(),
                size_label: if n == 0 { size_label.clone() } else { String::new() }.into(),
                is_in_use: card.model_key.eq_ignore_ascii_case(active_model_key)
                    && card.lang.eq_ignore_ascii_case(current_lang),
                source_credit: format!("{} · {}", info.source_name, info.license).into(),
                source_url: info.browse_url().into(),
                remove_note: remove_note.into(),
            });
        }
    }

    for (key, _, size_mb) in EARLIER_MODELS {
        if cached_keys.contains(key) {
            let size_label = model_size_label(*size_mb);
            let is_in_use = key.eq_ignore_ascii_case(active_model_key);
            rows.push(DownloadedModelItem {
                row_id: (*key).into(),
                model_key: (*key).into(),
                label: if is_in_use { "Earlier model" } else { "Unused model" }.into(),
                shared_note: if is_in_use { "" } else { FROM_OLDER_VERSION }.into(),
                size_label: size_label.clone().into(),
                is_in_use,
                source_credit: "OpenAI Whisper · MIT License".into(),
                source_url: "https://huggingface.co/ggerganov/whisper.cpp".into(),
                remove_note: format!("This frees {size_label}.").into(),
            });
        }
    }

    // Models that none of the user's languages use on this PC right now.
    for m in MODELS {
        if !cached_keys.contains(&m.key) || cards.iter().any(|c| c.model_key == m.key) {
            continue;
        }
        let size_label = model_size_label(m.size_mb);
        let is_in_use = m.key.eq_ignore_ascii_case(active_model_key);
        let languages = languages_offering_model(m.key, use_gpu);
        let note = match (is_in_use, languages.as_slice()) {
            (true, _) => String::new(),
            (false, []) => FROM_OLDER_VERSION.to_owned(),
            (false, names) => format!("For {}. Safe to remove.", join_language_names(names)),
        };
        rows.push(DownloadedModelItem {
            row_id: m.key.into(),
            model_key: m.key.into(),
            label: if is_in_use { "Earlier model" } else { "Unused model" }.into(),
            shared_note: note.into(),
            size_label: size_label.clone().into(),
            is_in_use,
            source_credit: format!("{} · {}", m.source_name, m.license).into(),
            source_url: m.browse_url().into(),
            remove_note: format!("This frees {size_label}.").into(),
        });
    }

    rows
}

/// Input snapshot for resolving the header status dot, bottom strip, and popup
/// (matching Android `EqhoStatus.kt` priority: Problem > Listening > Working > SetupNeeded > Ready).
#[derive(Debug, Clone, Copy)]
pub struct HeaderStatusInput<'a> {
    pub has_mic: bool,
    pub any_model_installed: bool,
    pub is_dictating: bool,
    pub transcribing_file: bool,
    pub downloading_key: Option<&'a str>,
    pub download_progress: f32,
    pub loading_key: Option<&'a str>,
    pub active_model_key: &'a str,
    pub chosen_model_key: &'a str,
    pub download_error_key: Option<&'a str>,
}

/// Pure derivation of the top-bar status dot, 2px bottom status strip, and click popup.
#[must_use]
pub fn resolve_header_status(input: &HeaderStatusInput<'_>) -> HeaderStatusState {
    let active_failed = input.download_error_key.is_some_and(|err_k| {
        err_k.eq_ignore_ascii_case(input.active_model_key)
            || err_k.eq_ignore_ascii_case(input.chosen_model_key)
    });
    let any_failed = input.download_error_key.is_some();

    if active_failed || (any_failed && !input.any_model_installed) {
        return HeaderStatusState {
            kind: "problem".into(),
            progress: 0.0,
            indeterminate: false,
            title: "Download stopped".into(),
            detail: "The offline model did not finish downloading.".into(),
            action_label: "Retry >".into(),
            action_kind: "retry".into(),
            spoken_label: "Eqho status: problem, Download stopped".into(),
        };
    }

    if input.is_dictating {
        return HeaderStatusState {
            kind: "listening".into(),
            progress: 0.0,
            indeterminate: false,
            title: "Listening".into(),
            detail: "Eqho is turning your speech into text.".into(),
            action_label: "".into(),
            action_kind: "".into(),
            spoken_label: "Eqho status: listening".into(),
        };
    }

    if input.downloading_key.is_some() {
        let p = input.download_progress.clamp(0.0, 1.0);
        let pct = (p * 100.0).round().clamp(0.0, 100.0) as i32;
        return HeaderStatusState {
            kind: "working".into(),
            progress: p,
            indeterminate: false,
            title: format!("Working · {pct}%").into(),
            detail: "A download or transcription is running.".into(),
            action_label: "".into(),
            action_kind: "".into(),
            spoken_label: "Eqho status: working".into(),
        };
    }

    if input.transcribing_file || input.loading_key.is_some() {
        return HeaderStatusState {
            kind: "working".into(),
            progress: 0.0,
            indeterminate: true,
            title: "Working".into(),
            detail: "A download or transcription is running.".into(),
            action_label: "".into(),
            action_kind: "".into(),
            spoken_label: "Eqho status: working".into(),
        };
    }

    let steps_done = i32::from(input.has_mic) + i32::from(input.any_model_installed);
    if steps_done < 2 {
        let detail = if !input.any_model_installed && input.has_mic {
            "The offline model is still to download."
        } else if !input.has_mic && input.any_model_installed {
            "Connect a microphone to start dictating."
        } else {
            "Microphone and an offline model get you started."
        };
        return HeaderStatusState {
            kind: "setup".into(),
            progress: (steps_done as f32 / 2.0).clamp(0.0, 1.0),
            indeterminate: false,
            title: format!("Setup needed · {steps_done} of 2").into(),
            detail: detail.into(),
            action_label: "Finish setup >".into(),
            action_kind: "setup".into(),
            spoken_label: format!("Eqho status: setup needed, {steps_done} of 2 steps done").into(),
        };
    }

    HeaderStatusState {
        kind: "ready".into(),
        progress: 1.0,
        indeterminate: false,
        title: "Ready".into(),
        detail: "Dictation works offline on this PC.".into(),
        action_label: "".into(),
        action_kind: "".into(),
        spoken_label: "Eqho status: ready".into(),
    }
}

/// Every language has valid models with and without a graphics card: two, or one small one.
#[must_use]
pub fn all_curated_languages_have_options() -> bool {
    !LANGUAGE_TIERS.is_empty()
        && LANGUAGE_TIERS.iter().all(|l| {
            let g = quality_options_for_language_and_hardware(l.code, true);
            let c = quality_options_for_language_and_hardware(l.code, false);
            let models = if has_one_small_model(l.code) { 1 } else { 2 };
            g.len() == models
                && c.len() == models
                && g.iter().all(|o| model_info(o.model_key).is_some())
                && c.iter().all(|o| model_info(o.model_key).is_some())
        })
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;
    use eqho_core::modelpick::HardwareClass;

    /// Someone who comes from version 0.9.5 keeps dictating with the model they have, and sees it.
    #[test]
    fn a_model_of_an_earlier_version_keeps_working() {
        use crate::viewmodel::{audio_file_model_key, transcribe_language_hint_for_quality};
        let specs = HardwareSpecs::from_class(HardwareClass::Gpu);
        for (lang, old) in [("en", "large-v3-turbo-q5"), ("en", "medium"), ("lv", "small"), ("hu", "large-v3-turbo")] {
            let mut s = Settings { language: lang.into(), model_size: old.into(), ..Settings::default() };
            keep_card_of_model_in_use(&mut s, &[old], specs);
            assert_eq!(s.model_size, old);
            // Away to a language without a model, and back.
            switch_speech_language(&mut s, "mk", &[old], specs);
            switch_speech_language(&mut s, lang, &[old], specs);
            assert_eq!(s.model_size, old, "{lang}");

            let cached = [old];
            let empty = BTreeMap::new();
            let tab = resolve_speech_language_tab(&SpeechLanguageTabInput {
                language_code: lang,
                language_scripts: &empty,
                stored_quality: "",
                active_model_key: old,
                cached_keys: &cached,
                downloading_key: None,
                loading_key: None,
                download_progress: 0.0,
                download_detail: "",
                error_key: None,
                ready_key: None,
                free_storage_bytes: None,
                specs,
                engine_backend: "auto",
                owned_cards: &[],
                recent_languages: &[],
                dismissed_notice_key: None,
            });
            assert!(tab.general_summary_quality.starts_with("Earlier model in use · "), "{}", tab.general_summary_quality);
            let rows = tab.downloaded;
            assert_eq!((rows.len(), rows[0].is_in_use, rows[0].label.as_str()), (1, true, "Earlier model"));

            assert_eq!(audio_file_model_key(lang, true, 1, &cached), old);
            assert!(transcribe_language_hint_for_quality(lang, true, 1, &cached).starts_with("Eqho uses the model you already have."));
            let new = quality_options_for_language_and_hardware(lang, true)[0].model_key;
            assert_eq!(audio_file_model_key(lang, true, 0, &[old, new]), new);
        }
        // Not in use any more: it can be removed.
        let rows = build_downloaded_speech_items(&[], &["tiny"], "parakeet-tdt-v2", "en", &[], true);
        assert_eq!((rows[0].label.as_str(), rows[0].shared_note.as_str()), ("Unused model", FROM_OLDER_VERSION));
        // The model in use was deleted: one that is there takes over.
        let mut s = Settings { language: "en".into(), model_size: "small.en-q5".into(), ..Settings::default() };
        keep_card_of_model_in_use(&mut s, &["parakeet-110m-en"], specs);
        assert_eq!((s.model_size.as_str(), s.dictation_quality.as_str()), ("parakeet-110m-en", "light"));
    }

    #[test]
    fn rows_change_in_place_until_their_number_changes() {
        let shown = ModelRc::new(VecModel::from(vec![1, 2, 3]));
        update_rows(&shown, vec![1, 5, 3], |_| panic!("the same number of rows needs no new list"));
        assert_eq!(shown.iter().collect::<Vec<_>>(), [1, 5, 3]);
        let mut new = None;
        update_rows(&shown, vec![1], |rows| new = Some(rows));
        assert_eq!(new.unwrap().iter().collect::<Vec<_>>(), [1]);
        assert_eq!(shown.row_count(), 3);
    }

    #[test]
    fn every_language_uses_two_cards_max_and_verified_models() {
        assert!(all_curated_languages_have_options());

        let en_gpu = quality_options_for_language_and_hardware("en", true);
        assert_eq!(en_gpu.len(), 2);
        assert_eq!(en_gpu[0].quality, DictationQuality::Light);
        assert_eq!(en_gpu[0].model_key, "parakeet-110m-en");
        assert_eq!(en_gpu[1].quality, DictationQuality::High);
        assert_eq!(en_gpu[1].model_key, COHERE_KEY);

        let en_cpu = quality_options_for_language_and_hardware("en", false);
        assert_eq!(en_cpu.len(), 2);
        assert_eq!(en_cpu[0].model_key, "parakeet-110m-en");
        assert_eq!(en_cpu[1].model_key, "parakeet-tdt-v2");

        let ar_cpu = quality_options_for_language_and_hardware("ar", false);
        assert_eq!(ar_cpu.len(), 2);
        assert_eq!(ar_cpu[0].model_key, "tinyasr-ar");
        assert_eq!(ar_cpu[1].model_key, "cohere-transcribe-2.0-nano");

        let ja_gpu = quality_options_for_language_and_hardware("ja", true);
        assert_eq!(ja_gpu.len(), 2);
        assert_eq!(ja_gpu[0].model_key, "tinyasr-ja");
        assert_eq!(ja_gpu[1].model_key, COHERE_KEY);

        // The small pack is Light, and the bigger model from before stays High quality.
        for (code, high) in [
            ("sr", "cminja-serbian-q5"),
            ("mk", "buzzasr-macedonian-q5"),
            ("hi", "indicconformer-hi"),
            ("hr", "canary-1b-v2"),
            ("ko", COHERE_KEY),
        ] {
            let options = quality_options_for_language_and_hardware(code, true);
            assert!(options[0].model_key.starts_with("tinyasr-"), "{code}");
            assert_eq!(options[0].quality, DictationQuality::Light);
            assert_eq!(options[1].model_key, high);
            assert_eq!(options[1].quality, DictationQuality::High);
        }

        let el = quality_options_for_language_and_hardware("el", false);
        assert_eq!(el.len(), 2);
        assert_eq!(el[1].model_key, "cohere-transcribe-2.0-nano");

        for (code, use_gpu) in [("sk", true), ("uk", true), ("sk", false), ("uk", false)] {
            let options = quality_options_for_language_and_hardware(code, use_gpu);
            assert_eq!(options[1].model_key, "parakeet-tdt-v3", "{code}");
        }

        // The big Cohere model is High quality in its languages, and only with a graphics card.
        for entry in LANGUAGE_TIERS {
            let has = |gpu| {
                quality_options_for_language_and_hardware(entry.code, gpu)
                    .iter()
                    .any(|o| o.model_key == COHERE_KEY && o.quality == DictationQuality::High)
            };
            assert_eq!(has(true), is_cohere_language(entry.code), "{}", entry.code);
            assert!(!has(false), "{}", entry.code);
        }

        // A small graphics card has no room for it and keeps what it had.
        for (code, key) in [("en", "parakeet-tdt-v2"), ("ja", "cohere-transcribe-2.0-nano"), ("de", "large-v3")] {
            assert_eq!(options_for_card(code, true, true)[1].model_key, key);
            assert_eq!(options_for_card(code, true, false)[1].model_key, COHERE_KEY);
        }

        // Only a small model so far: one card, called Light, and no weak "High quality" next to it.
        for (code, key) in [
            ("lv", "tinyasr-lt-lv"),
            ("lt", "tinyasr-lt-lv"),
            ("et", "tinyasr-hu-fi-et"),
            ("hu", "tinyasr-hu-fi-et"),
            ("th", "tinyasr-th-lo"),
            ("bs", "tinyasr-bg-sr-hr-bs-sl-mk"),
            ("sq", "tinyasr-ro-sq"),
            ("fa", "tinyasr-fa"),
        ] {
            for use_gpu in [true, false] {
                let options = quality_options_for_language_and_hardware(code, use_gpu);
                assert_eq!(options.len(), 1, "{code}");
                assert_eq!((options[0].model_key, options[0].title()), (key, "Light"));
            }
        }

        // Mandarin must NEVER route to Cohere Nano int8
        for use_gpu in [true, false] {
            let zh = quality_options_for_language_and_hardware("zh", use_gpu);
            assert!(zh.iter().all(|o| o.model_key != "cohere-transcribe-2.0-nano"));
        }

        // Legacy saved quality tiers map cleanly to Light
        assert_eq!(DictationQuality::parse("fast"), Some(DictationQuality::Light));
        assert_eq!(DictationQuality::parse("standard"), Some(DictationQuality::Light));
        assert_eq!(DictationQuality::parse("light"), Some(DictationQuality::Light));
        assert_eq!(DictationQuality::parse("high"), Some(DictationQuality::High));
    }

    /// What the guide downloads is what the Language tab then shows as the choice for this PC.
    #[test]
    fn the_recommended_model_is_the_default_choice() {
        let pc = |gpu_vram_mb, cpu_threads, ram_mb| HardwareSpecs {
            gpu_vram_mb,
            cpu_threads,
            cpu_fast_simd: true,
            available_ram_mb: Some(ram_mb),
            total_ram_mb: Some(ram_mb),
        };
        let mut wrong = Vec::new();
        // A strong graphics card, a normal laptop, an old laptop.
        for specs in [pc(12_288, 12, 32_768), pc(0, 8, 16_384), pc(0, 2, 8_192)] {
            let gpu = specs.gpu_vram_mb > 0;
            for entry in LANGUAGE_TIERS {
                let quality = default_quality_for_language_and_specs(entry.code, specs, gpu);
                let shown = quality_options_for_language_and_hardware(entry.code, gpu)
                    .into_iter()
                    .find(|o| o.quality == quality)
                    .unwrap()
                    .model_key;
                let recommended = eqho_core::modelpick::recommend_model_for_specs(specs, entry.code);
                if shown != recommended {
                    wrong.push((specs.tier(), entry.code, shown, recommended));
                }
            }
        }
        assert!(wrong.is_empty(), "{wrong:#?}");
    }

    #[test]
    fn conditional_script_options_match_multi_script_languages() {
        let mut prefs = BTreeMap::new();
        assert!(build_script_options_for_language("en", &prefs).is_empty());
        assert!(build_script_options_for_language("de", &prefs).is_empty());

        let mk_default = build_script_options_for_language("mk", &prefs);
        assert_eq!(mk_default.len(), 3);
        assert_eq!(mk_default[0].label.as_str(), "Cyrillic");
        assert!(mk_default[0].selected);
        assert_eq!(mk_default[1].label.as_str(), "Latin (sh, ch)");
        assert_eq!(mk_default[2].label.as_str(), "Latin (š, č)");

        prefs.insert("mk".to_owned(), "latin-casual".to_owned());
        let mk_casual = build_script_options_for_language("mk", &prefs);
        assert!(!mk_casual[0].selected);
        assert!(mk_casual[1].selected);

        let sr = build_script_options_for_language("sr", &prefs);
        assert_eq!(sr.len(), 3);
        assert_eq!(sr[0].label.as_str(), "Latin (č, š)");
        assert!(sr[0].selected);
        assert_eq!(sr[1].label.as_str(), "Cyrillic");
        assert_eq!(sr[2].label.as_str(), "Latin (c, s)");

        let zh = build_script_options_for_language("zh", &prefs);
        assert_eq!(zh.len(), 2);
        assert_eq!(zh[0].label.as_str(), "Simplified");
        assert!(zh[0].selected);
    }

    #[test]
    fn resolves_need_download_downloading_storage_and_ready_notices() {
        let gpu = HardwareSpecs::from_class(HardwareClass::Gpu);
        let no_scripts = BTreeMap::new();

        let need = resolve_speech_language_tab(&SpeechLanguageTabInput {
            language_code: "en",
            language_scripts: &no_scripts,
            stored_quality: "high",
            active_model_key: "parakeet-110m-en",
            cached_keys: &["parakeet-110m-en"],
            downloading_key: None,
            loading_key: None,
            download_progress: 0.0,
            download_detail: "",
            error_key: None,
            ready_key: None,
            free_storage_bytes: Some(20 * 1024 * BYTES_PER_MIB),
            specs: gpu,
            engine_backend: "auto",
            owned_cards: &["en|light".to_owned()],
            recent_languages: &[],
            dismissed_notice_key: None,
        });
        assert_eq!(need.cards.len(), 2);
        assert_eq!(need.cards[1].kind.as_str(), "chosen_needs_download");
        // The card asks for the download itself, so there is no message below it.
        assert!(!need.notice.visible);
        assert_eq!(feet(&need), [("done", "Downloaded", false), ("download", "Download", true)]);
        assert!(need.cards.iter().all(|c| c.row_open));

        let dl = resolve_speech_language_tab(&SpeechLanguageTabInput {
            language_code: "en",
            language_scripts: &no_scripts,
            stored_quality: "high",
            active_model_key: "parakeet-110m-en",
            cached_keys: &["parakeet-110m-en"],
            downloading_key: Some(COHERE_KEY),
            loading_key: None,
            download_progress: 0.42,
            download_detail: "Downloading 42% · 265 MB / 631 MB · 14.2 MB/s",
            error_key: None,
            ready_key: None,
            free_storage_bytes: Some(20 * 1024 * BYTES_PER_MIB),
            specs: gpu,
            engine_backend: "auto",
            owned_cards: &["en|light".to_owned()],
            recent_languages: &[],
            dismissed_notice_key: None,
        });
        assert_eq!(dl.cards[1].kind.as_str(), "downloading");
        assert!((dl.cards[1].progress - 0.42).abs() < 0.001);
        assert!(!dl.notice.visible);
        assert_eq!(feet(&dl), [("done", "Downloaded", false), ("progress", "Downloading 42%", true)]);
        assert_eq!(dl.cards[1].detail.as_str(), "265 MB / 631 MB · 14.2 MB/s");

        let low_disk = resolve_speech_language_tab(&SpeechLanguageTabInput {
            language_code: "de",
            language_scripts: &no_scripts,
            stored_quality: "high",
            active_model_key: "small-q5",
            cached_keys: &["small-q5"],
            downloading_key: None,
            loading_key: None,
            download_progress: 0.0,
            download_detail: "",
            error_key: None,
            ready_key: None,
            free_storage_bytes: Some(500 * BYTES_PER_MIB),
            specs: gpu,
            engine_backend: "auto",
            owned_cards: &[],
            recent_languages: &[],
            dismissed_notice_key: None,
        });
        assert_eq!(low_disk.cards[1].kind.as_str(), "error");
        assert_eq!(low_disk.cards[1].error_kind.as_str(), "storage");
        assert_eq!(low_disk.notice.kind.as_str(), "storage");
        assert_eq!(low_disk.notice.card_index, 1);
        assert_eq!(feet(&low_disk)[1], ("off", "Not enough space", true));
    }

    fn feet(state: &SpeechLanguageTabState) -> Vec<(&str, &str, bool)> {
        state
            .cards
            .iter()
            .map(|c| (c.foot_kind.as_str(), c.foot_text.as_str(), c.foot_open))
            .collect()
    }

    /// A card grows only when it, or the card beside it, has something to download.
    #[test]
    fn cards_open_only_for_a_download() {
        let state = |quality: &str, cached: &[&str], downloading: Option<&str>, specs| {
            resolve_speech_language_tab(&SpeechLanguageTabInput {
                language_code: "en",
                language_scripts: &BTreeMap::new(),
                stored_quality: quality,
                active_model_key: "parakeet-110m-en",
                cached_keys: cached,
                downloading_key: downloading,
                loading_key: None,
                download_progress: 0.0,
                download_detail: "",
                error_key: None,
                ready_key: None,
                free_storage_bytes: Some(20 * 1024 * BYTES_PER_MIB),
                specs,
                engine_backend: "auto",
                owned_cards: &[],
                recent_languages: &[],
                dismissed_notice_key: None,
            })
        };
        let gpu = HardwareSpecs::from_class(HardwareClass::Gpu);

        // The chosen model is there. The other one is not, but nobody asked for it.
        let ready = state("light", &["parakeet-110m-en"], None, gpu);
        assert_eq!(feet(&ready), [("done", "Downloaded", false), ("other", "Download", false)]);
        assert!(ready.cards.iter().all(|c| !c.row_open));

        // Neither is there: both cards can be downloaded, the chosen one stands out.
        let none = state("light", &[], None, gpu);
        assert_eq!(feet(&none), [("download", "Download", true), ("other", "Download", false)]);
        assert!(none.cards.iter().all(|c| c.row_open));

        // A download keeps running, and can be stopped, after going back to the other card.
        let big = quality_options_for_language_and_hardware("en", true)[1].model_key;
        let other = state("light", &["parakeet-110m-en"], Some(big), gpu);
        assert_eq!(feet(&other), [("done", "Downloaded", false), ("progress", "Downloading 0%", true)]);
        assert!(other.cards.iter().all(|c| c.row_open));

        // Too slow for this computer: the warning stays, and the button is on the card.
        let old_pc = HardwareSpecs {
            cpu_threads: 2,
            cpu_fast_simd: false,
            ..HardwareSpecs::from_class(HardwareClass::Cpu)
        };
        let slow = state(
            "high",
            &["parakeet-110m-en"],
            None,
            old_pc,
        );
        assert_eq!(feet(&slow)[1], ("download", "Download anyway", true));
        assert_eq!(slow.notice.kind.as_str(), "slow");
        assert!(slow.notice.visible);
        assert_eq!(slow.notice.action_label.as_str(), "");

        // The same model beside a chosen card: its button chooses it first, which shows the warning.
        let beside = state("light", &[], None, old_pc);
        assert_eq!(feet(&beside), [("download", "Download", true), ("choose", "Download", false)]);
        assert!(!beside.notice.visible);
    }

    #[test]
    fn language_sheet_searches_native_english_and_code_and_pins_favorites() {
        let favs = vec!["de".to_owned()];
        let all = build_language_sheet_rows("en", &favs, "");
        assert_eq!(all.len(), LANGUAGE_TIERS.len());
        assert_eq!(all[0].code.as_str(), "de");
        assert_eq!(all[0].own_name.as_str(), "Deutsch");
        assert_eq!(all[0].english_name.as_str(), "German");
        assert!(all[0].is_favorite);

        let filtered = build_language_sheet_rows("en", &favs, "макед");
        assert_eq!(filtered.len(), 1);
        assert_eq!(filtered[0].code.as_str(), "mk");
        assert_eq!(filtered[0].english_name.as_str(), "Macedonian");
        assert_eq!(filtered[0].spec_warning.as_str(), "");
        let chinese = build_language_sheet_rows("en", &favs, "Chinese");
        assert_eq!(chinese.len(), 1);
        assert_eq!(chinese[0].code.as_str(), "zh");

        // On an integrated-GPU PC (0 GB dedicated VRAM) under Vulkan mode, VRAM-only languages
        // surface a direct spec warning in the language sheet, languages with a small model do not.
        let igpu = HardwareSpecs {
            gpu_vram_mb: 0,
            cpu_threads: 8,
            cpu_fast_simd: true,
            total_ram_mb: Some(16_384),
            available_ram_mb: Some(12_288),
        };
        let igpu_rows = build_language_sheet_rows_for_specs("en", &favs, "", igpu, "vulkan");
        let en_row = igpu_rows.iter().find(|r| r.code == "en").unwrap();
        let mk_row = igpu_rows.iter().find(|r| r.code == "mk").unwrap();
        let sv_row = igpu_rows.iter().find(|r| r.code == "sv").unwrap();
        assert_eq!(en_row.spec_warning.as_str(), "");
        assert_eq!(mk_row.spec_warning.as_str(), "");
        assert_eq!(sv_row.spec_warning.as_str(), "Needs 4 GB VRAM");
    }

    fn labels(rows: &[DownloadedModelItem]) -> Vec<(&str, &str, &str)> {
        rows.iter()
            .map(|r| (r.label.as_str(), r.shared_note.as_str(), r.size_label.as_str()))
            .collect()
    }

    #[test]
    fn downloaded_rows_name_the_languages_that_share_a_model() {
        let owned = vec!["de|light".to_owned(), "fr|light".to_owned()];
        let rows = build_downloaded_speech_items(
            &owned,
            &["large-v3-turbo-q5", "parakeet-110m-en"],
            "large-v3-turbo-q5",
            "de",
            &[],
            true,
        );
        let turbo = model_size_label(model_info("large-v3-turbo-q5").unwrap().size_mb);
        let flash = model_size_label(model_info("parakeet-110m-en").unwrap().size_mb);
        assert_eq!(
            labels(&rows),
            [
                ("German, Balanced", "Also used by French", turbo.as_str()),
                ("French, Balanced", "Uses the same model as German", ""),
                ("English, Light", "", flash.as_str()),
            ]
        );
        assert!(rows[0].is_in_use && !rows[1].is_in_use);
        assert_eq!(rows[0].remove_note.as_str(), "The model stays for French.");
        assert!(rows[0].source_credit.contains("MIT"));
        assert!(rows[2].source_credit.contains("NVIDIA Parakeet TDT 110M"));
        assert!(rows[2].source_credit.contains("CC-BY-4.0"));
    }

    #[test]
    fn only_small_downloads_are_called_light() {
        for entry in LANGUAGE_TIERS {
            for gpu in [true, false] {
                let options = quality_options_for_language_and_hardware(entry.code, gpu);
                let titles: Vec<&str> = options.iter().map(DesktopQualityOption::title).collect();
                for o in &options {
                    assert!(o.size_mb > 0, "{}", o.model_key);
                    assert!(o.title() != "Light" || o.size_mb < 300, "{}: {}", entry.code, o.size_mb);
                }
                assert!(titles.len() < 2 || titles[0] != titles[1], "{}: {titles:?}", entry.code);
            }
        }
    }

    #[test]
    fn big_models_say_which_languages_they_cover() {
        let info = |lang: &str, title: &str| {
            quality_options_for_language_and_hardware(lang, false)
                .into_iter()
                .find(|o| o.title() == title)
                .map(|o| o.size_info(false))
                .unwrap()
        };
        let german = info("de", "High quality");
        assert!(german.contains("works for 12:"), "{german}");
        assert!(german.contains("Finnish, French, German"), "{german}");
        assert!(!german.contains("Croatian"));
        // Small, or made for one language.
        assert_eq!(info("en", "Light"), "");
        assert_eq!(info("en", "High quality"), "");
        assert_eq!(info("mk", "High quality"), "");
    }

    #[test]
    fn models_are_named_by_language_and_quality_only() {
        assert_eq!(speech_model_name("tinyasr-fr-de", "de"), "German, Light");
        assert_eq!(speech_model_name("parakeet-tdt-v3", "de"), "German, High quality");
        assert_eq!(speech_model_name("parakeet-110m-en", ""), "English, Light");
        assert_eq!(speech_model_name("nb-whisper-large-no-q5", "auto"), "Norwegian, High quality");
        // A model that is not offered for this language, and one from an older version.
        assert_eq!(speech_model_name("parakeet-tdt-v2", "ja"), "Japanese");
        assert_eq!(speech_model_name("distil-large-v3", "auto"), "");
        // Every offered model has such a name in every language.
        for entry in LANGUAGE_TIERS {
            for gpu in [true, false] {
                for o in quality_options_for_language_and_hardware(entry.code, gpu) {
                    let name = speech_model_name(o.model_key, entry.code);
                    let on_other = quality_options_for_language_and_hardware(entry.code, !gpu)
                        .into_iter()
                        .find(|other| other.model_key == o.model_key);
                    let want = if on_other.is_some_and(|other| other.quality != o.quality) {
                        entry.name.to_owned()
                    } else {
                        format!("{}, {}", entry.name, o.title())
                    };
                    assert_eq!(name, want);
                }
            }
        }
    }

    #[test]
    fn older_downloads_are_listed_under_languages_the_user_picked() {
        let recent = vec!["it".to_owned(), "es".to_owned()];
        let rows =
            build_downloaded_speech_items(&[], &["tinyasr-en-es-it-pt"], "tinyasr-en-es-it-pt", "en", &recent, false);
        let names: Vec<&str> = rows.iter().map(|r| r.label.as_str()).collect();
        assert_eq!(names, ["Italian, Light", "Spanish, Light"]);

        // Nobody picked a language for it: say what the model is and that it is not needed.
        let rows =
            build_downloaded_speech_items(&[], &["tinyasr-en-es-it-pt"], "parakeet-110m-en", "en", &[], false);
        assert_eq!(rows.len(), 1);
        assert_eq!(rows[0].label.as_str(), "Unused model");
        assert!(
            rows[0]
                .shared_note
                .starts_with("For Spanish, Italian and "),
            "{}",
            rows[0].shared_note
        );
        assert_eq!(rows[0].row_id.as_str(), "tinyasr-en-es-it-pt");
    }

    #[test]
    fn a_language_keeps_its_older_model_until_the_new_one_is_downloaded() {
        let specs = HardwareSpecs::from_class(HardwareClass::Cpu);
        let mut s = Settings {
            language: "mk".to_owned(),
            model_size: "buzzasr-macedonian-q5".to_owned(),
            ..Settings::default()
        };
        let mut cached = vec!["buzzasr-macedonian-q5", "parakeet-tdt-v2"];
        switch_speech_language(&mut s, "en", &cached, specs);
        assert_eq!(s.model_size, "parakeet-tdt-v2");
        assert!(switch_speech_language(&mut s, "mk", &cached, specs).loads_model);
        assert_eq!(s.model_size, "buzzasr-macedonian-q5");

        // Without a graphics card the small pack is the first choice, so it is used once it is there.
        cached.push("tinyasr-bg-sr-hr-bs-sl-mk");
        switch_speech_language(&mut s, "en", &cached, specs);
        switch_speech_language(&mut s, "mk", &cached, specs);
        assert_eq!(s.model_size, "tinyasr-bg-sr-hr-bs-sl-mk");

        // Every older model named here exists and knows its language.
        for entry in LANGUAGE_TIERS {
            for m in MODELS.iter().map(|m| m.key).chain(EARLIER_MODELS.iter().map(|m| m.0)) {
                if let Some(key) = older_model_for(entry.code, &[m]) {
                    let warning = eqho_core::modelpick::speech_model_language_warning(key, entry.code);
                    assert!(!warning.contains("does not transcribe"), "{key} {}: {warning}", entry.code);
                }
            }
        }
    }

    #[test]
    fn english_keeps_older_models_until_the_new_one_is_there() {
        let specs = HardwareSpecs::from_class(HardwareClass::Gpu);
        let mut s = Settings {
            language: "de".to_owned(),
            model_size: "large-v3-turbo-q5".to_owned(),
            dictation_quality: "high".to_owned(),
            ..Settings::default()
        };
        let mut cached = vec!["large-v3-turbo-q5"];
        for key in ["medium.en", "parakeet-tdt-v2", COHERE_KEY] {
            cached.push(key);
            switch_speech_language(&mut s, "en", &cached, specs);
            assert_eq!(s.model_size, key);
            switch_speech_language(&mut s, "mk", &cached, specs);
        }
    }

    #[test]
    fn an_update_keeps_the_card_of_the_model_in_use() {
        let specs = HardwareSpecs::from_class(HardwareClass::Cpu);
        // Parakeet was the Light model for Polish, now it is High quality.
        let mut s = Settings {
            language: "pl".to_owned(),
            model_size: "parakeet-tdt-v3".to_owned(),
            dictation_quality: "light".to_owned(),
            ..Settings::default()
        };
        keep_card_of_model_in_use(&mut s, &["parakeet-tdt-v3"], specs);
        assert_eq!(s.dictation_quality, "high");
        s.dictation_quality = "light".to_owned();
        keep_card_of_model_in_use(&mut s, &["parakeet-tdt-v3", "tinyasr-pl-cs-sk"], specs);
        assert_eq!(s.dictation_quality, "light");
    }

    #[test]
    fn a_language_that_reuses_a_model_is_added_and_removed_without_touching_the_files() {
        let specs = HardwareSpecs::from_class(HardwareClass::Gpu);
        let cached = ["large-v3-turbo-q5"];
        // German was downloaded with an older version that saved no card for it.
        let mut s = Settings {
            language: "de".to_owned(),
            model_size: "large-v3-turbo-q5".to_owned(),
            ..Settings::default()
        };

        let switch = switch_speech_language(&mut s, "fr", &cached, specs);
        assert_eq!(
            switch,
            SpeechSwitch {
                loads_model: false,
                reuses_model: true
            }
        );
        assert_eq!(s.downloaded_cards, ["de|light", "fr|light"]);

        let state = resolve_speech_language_tab(&SpeechLanguageTabInput {
            language_code: &s.language,
            language_scripts: &BTreeMap::new(),
            stored_quality: &s.dictation_quality,
            active_model_key: &s.model_size,
            cached_keys: &cached,
            downloading_key: None,
            loading_key: None,
            download_progress: 0.0,
            download_detail: "",
            error_key: None,
            ready_key: Some("large-v3-turbo-q5"),
            free_storage_bytes: None,
            specs,
            engine_backend: "auto",
            owned_cards: &s.downloaded_cards,
            recent_languages: &s.recent_languages,
            dismissed_notice_key: None,
        });
        assert_eq!(state.notice.kind.as_str(), "ready");
        assert_eq!(state.notice.card_index, 0);
        assert_eq!(
            state.notice.body1.as_str(),
            "French uses the same model as German, so there is nothing to download."
        );

        // Choosing it again is not news.
        assert!(!switch_speech_language(&mut s, "fr", &cached, specs).reuses_model);

        assert!(!remove_speech_card(&mut s, "de|light", "large-v3-turbo-q5", &cached, specs));
        assert_eq!(s.downloaded_cards, ["fr|light"]);
        assert_eq!(s.model_size, "large-v3-turbo-q5");
        assert!(remove_speech_card(&mut s, "fr|light", "large-v3-turbo-q5", &cached, specs));
        assert!(s.downloaded_cards.is_empty());
    }

    #[test]
    fn removing_a_model_for_the_other_engine_mode_frees_it() {
        // On a GPU, German Light is Turbo. The small model is left over from CPU mode, and the
        // German card must not keep it on disk forever.
        let specs = HardwareSpecs::from_class(HardwareClass::Gpu);
        let cached = ["large-v3-turbo-q5", "small-q5"];
        let mut s = Settings {
            language: "de".to_owned(),
            model_size: "large-v3-turbo-q5".to_owned(),
            downloaded_cards: vec!["de|light".to_owned()],
            ..Settings::default()
        };
        assert!(remove_speech_card(&mut s, "small-q5", "small-q5", &cached, specs));
        assert_eq!(s.downloaded_cards, ["de|light"]);
        assert_eq!(s.model_size, "large-v3-turbo-q5");
    }

    #[test]
    fn header_status_follows_priority_and_ignores_unrelated_errors() {
        let base = HeaderStatusInput {
            has_mic: true,
            any_model_installed: true,
            is_dictating: false,
            transcribing_file: false,
            downloading_key: None,
            download_progress: 0.0,
            loading_key: None,
            active_model_key: "parakeet-tdt-v2",
            chosen_model_key: "parakeet-tdt-v2",
            download_error_key: None,
        };

        let ready = resolve_header_status(&base);
        assert_eq!(ready.kind.as_str(), "ready");
        assert_eq!(ready.title.as_str(), "Ready");
        assert_eq!(ready.action_label.as_str(), "");

        let unrelated_err = resolve_header_status(&HeaderStatusInput {
            download_error_key: Some("large-v3"),
            ..base
        });
        assert_eq!(unrelated_err.kind.as_str(), "ready");

        let problem = resolve_header_status(&HeaderStatusInput {
            is_dictating: true,
            download_error_key: Some("parakeet-tdt-v2"),
            ..base
        });
        assert_eq!(problem.kind.as_str(), "problem");
        assert_eq!(problem.title.as_str(), "Download stopped");
        assert_eq!(problem.action_kind.as_str(), "retry");

        let problem_empty = resolve_header_status(&HeaderStatusInput {
            any_model_installed: false,
            download_error_key: Some("large-v3"),
            ..base
        });
        assert_eq!(problem_empty.kind.as_str(), "problem");

        let listening = resolve_header_status(&HeaderStatusInput {
            is_dictating: true,
            downloading_key: Some("medium.en"),
            download_progress: 0.5,
            ..base
        });
        assert_eq!(listening.kind.as_str(), "listening");

        let dl = resolve_header_status(&HeaderStatusInput {
            downloading_key: Some("medium.en"),
            download_progress: 0.42,
            ..base
        });
        assert_eq!(dl.kind.as_str(), "working");
        assert!(!dl.indeterminate);
        assert_eq!(dl.title.as_str(), "Working · 42%");

        let tr = resolve_header_status(&HeaderStatusInput {
            transcribing_file: true,
            ..base
        });
        assert_eq!(tr.kind.as_str(), "working");
        assert!(tr.indeterminate);
        assert_eq!(tr.title.as_str(), "Working");

        let setup1 = resolve_header_status(&HeaderStatusInput {
            any_model_installed: false,
            ..base
        });
        assert_eq!(setup1.kind.as_str(), "setup");
        assert!((setup1.progress - 0.5).abs() < 0.001);
        assert_eq!(setup1.title.as_str(), "Setup needed · 1 of 2");
        assert_eq!(setup1.action_kind.as_str(), "setup");

        let setup0 = resolve_header_status(&HeaderStatusInput {
            has_mic: false,
            any_model_installed: false,
            ..base
        });
        assert_eq!(setup0.kind.as_str(), "setup");
        assert!((setup0.progress - 0.0).abs() < 0.001);
        assert_eq!(setup0.title.as_str(), "Setup needed · 0 of 2");
    }
}
