//! Pure state resolution and view-model builders for the Language tab
//! (cross-platform parity with Eqho Android: 32 curated languages, 2-card `Light` + `High quality`
//! model ladder, conditional 3-option/2-option `Script` toggle for multi-script languages,
//! contextual NoticeBox, grouped archive-style `Downloaded` list, and Local AI Proofread).

use std::collections::BTreeMap;

use eqho_core::modelpick::{HardwareSpecs, HardwareTier};
use eqho_core::modelstore::{MODELS, model_info};
use eqho_core::proofread::{PROOFREAD_MODELS, proofread_model_info};
use eqho_core::script::{resolve_script_for_language, script_options_for_language};
use eqho_core::settings::{LANGUAGE_TIERS, language_own_name, supported_language_name};

use crate::viewmodel::{
    effective_uses_gpu, model_short_name, model_size_label, ordered_languages_with_favorites,
};
use crate::{
    DownloadedModelItem, HeaderStatusState, LanguageNoticeState, LanguageSheetRow, QualityCardItem,
    ScriptOptionItem,
};

const BYTES_PER_MIB: u64 = 1024 * 1024;
const GPU_HIGH_MIN_VRAM_MB: u64 = 5632;
const GPU_MID_MIN_VRAM_MB: u64 = 3072;
const GPU_DEEP_PROOFREAD_MIN_VRAM_MB: u64 = 7168;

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

    #[must_use]
    pub const fn title(self) -> &'static str {
        match self {
            Self::Light => "Light",
            Self::High => "High quality",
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

/// Build the ordered speech quality options for all 32 curated languages (`Light` + `High quality`,
/// max 2 cards; 1 card when only 1 verified model clears Eqho's `<= 14%` WER/CER bar).
#[must_use]
pub fn quality_options_for_language_and_hardware(
    lang: &str,
    use_gpu: bool,
) -> Vec<DesktopQualityOption> {
    let code = lang.trim().to_ascii_lowercase();
    let specs: &[(&str, DictationQuality, &str)] = match code.as_str() {
        "en" => {
            if use_gpu {
                &[
                    ("parakeet-110m-en", DictationQuality::Light, "Fast and small"),
                    ("medium.en", DictationQuality::High, "Most accurate"),
                ]
            } else {
                &[
                    ("parakeet-110m-en", DictationQuality::Light, "Fast and small"),
                    ("parakeet-tdt-v2", DictationQuality::High, "Most accurate"),
                ]
            }
        }
        // Major Western European languages where small-q5 also clears <= 14% on CPU
        "es" | "de" | "it" | "pt" | "fr" => {
            if use_gpu {
                &[
                    ("large-v3-turbo-q5", DictationQuality::Light, "Fast everyday"),
                    ("large-v3", DictationQuality::High, "Most accurate"),
                ]
            } else {
                &[
                    ("small-q5", DictationQuality::Light, "Small download"),
                    ("parakeet-tdt-v3", DictationQuality::High, "Most accurate"),
                ]
            }
        }
        // Verified Parakeet TDT v3 European languages (small-q5 misses bar on CPU -> 1 card on CPU)
        "nl" | "pl" | "ru" | "uk" | "bg" | "sk" | "fi" => {
            if use_gpu {
                &[
                    ("large-v3-turbo-q5", DictationQuality::Light, "Fast everyday"),
                    ("large-v3", DictationQuality::High, "Most accurate"),
                ]
            } else {
                &[("parakeet-tdt-v3", DictationQuality::Light, "Fast and accurate")]
            }
        }
        // Central/Eastern European upgraded by NVIDIA Canary-1B-v2 (7.85% ro, 10.03% cs, 10.76% hr)
        "cs" | "hr" | "ro" => {
            if use_gpu {
                &[
                    ("large-v3-turbo-q5", DictationQuality::Light, "Fast everyday"),
                    ("canary-1b-v2", DictationQuality::High, "Most accurate"),
                ]
            } else {
                &[
                    ("parakeet-tdt-v3", DictationQuality::Light, "Fast everyday"),
                    ("canary-1b-v2", DictationQuality::High, "Most accurate"),
                ]
            }
        }
        // Swedish: KBLab 5.58% WER (High quality) + Canary-1B-v2 11.56% (Light on CPU) / Turbo (Light on GPU)
        "sv" => {
            if use_gpu {
                &[
                    ("large-v3-turbo-q5", DictationQuality::Light, "Fast everyday"),
                    ("kb-whisper-large-sv-q5", DictationQuality::High, "Most accurate"),
                ]
            } else {
                &[
                    ("canary-1b-v2", DictationQuality::Light, "Fast on CPU"),
                    ("kb-whisper-large-sv-q5", DictationQuality::High, "Most accurate"),
                ]
            }
        }
        // Single-winner newly unlocked specialist languages
        "no" => &[("nb-whisper-large-no-q5", DictationQuality::High, "Most accurate")],
        "da" | "sl" => &[("canary-1b-v2", DictationQuality::High, "Accurate offline")],
        "mk" => &[("buzzasr-macedonian-q5", DictationQuality::High, "Dedicated Macedonian")],
        "sr" => &[("cminja-serbian-q5", DictationQuality::High, "Dedicated Serbian")],
        "hi" => &[("indicconformer-hi", DictationQuality::Light, "Fast and small")],
        "el" => &[("cohere-transcribe-2.0-nano", DictationQuality::High, "Fast and accurate")],
        // Arabic & Japanese: compact Light ONNX + Cohere Transcribe 2.0 Nano High quality (5.24% / 5.58%)
        "ar" => &[
            ("arabic-fastconformer", DictationQuality::Light, "Fast and small"),
            ("cohere-transcribe-2.0-nano", DictationQuality::High, "Most accurate"),
        ],
        "ja" => &[
            ("reazonspeech-ja", DictationQuality::Light, "Fast and small"),
            ("cohere-transcribe-2.0-nano", DictationQuality::High, "Most accurate"),
        ],
        // Korean & Vietnamese: Cohere Nano dominates CPU & GPU (5.78% / 6.51% at ~0.10 RTF)
        "ko" | "vi" => {
            if use_gpu {
                &[
                    ("large-v3-turbo-q5", DictationQuality::Light, "Fast everyday"),
                    ("cohere-transcribe-2.0-nano", DictationQuality::High, "Most accurate"),
                ]
            } else {
                &[("cohere-transcribe-2.0-nano", DictationQuality::High, "Fast and accurate")]
            }
        }
        // Mandarin (`zh`) and remaining global Whisper languages (`id`, `ms`, `tr`):
        // Cohere Nano is intentionally excluded from `zh` due to its int8 repetition loop.
        _ => {
            if use_gpu {
                &[
                    ("large-v3-turbo-q5", DictationQuality::Light, "Fast everyday"),
                    ("large-v3", DictationQuality::High, "Most accurate"),
                ]
            } else {
                &[
                    ("small-q5", DictationQuality::Light, "Fast and small"),
                    ("large-v3-turbo-q5", DictationQuality::High, "Most accurate"),
                ]
            }
        }
    };

    specs
        .iter()
        .map(|&(key, quality, desc)| DesktopQualityOption {
            quality,
            model_key: key,
            description: desc,
            size_mb: model_info(key).map(|m| m.size_mb).unwrap_or(0),
        })
        .collect()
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
            HardwareTier::GpuHigh => {
                if matches!(
                    code.as_str(),
                    "en" | "sv" | "no" | "mk" | "sr" | "ar" | "ja" | "ko" | "vi" | "el"
                ) {
                    DictationQuality::High
                } else {
                    DictationQuality::Light
                }
            }
            HardwareTier::GpuMid => {
                if matches!(code.as_str(), "ar" | "ja" | "ko" | "vi" | "el" | "sr") {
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
                if matches!(
                    code.as_str(),
                    "en" | "es" | "de" | "it" | "pt" | "fr" | "ar" | "ja" | "ko" | "vi" | "el"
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
        "medium.en" | "large-v3-turbo-q5" | "large-v3-turbo" => {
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

fn proofread_hardware_constraint(
    model_key: &str,
    specs: HardwareSpecs,
    use_gpu: bool,
) -> Option<HardwareConstraint> {
    let have_vram_gb = (specs.gpu_vram_mb + 512) / 1024;
    match model_key {
        "qwen3-4b" => {
            if !use_gpu {
                Some(HardwareConstraint::SlowOnCpu)
            } else if specs.gpu_vram_mb < GPU_DEEP_PROOFREAD_MIN_VRAM_MB {
                Some(HardwareConstraint::Vram {
                    need_gb: 8,
                    have_gb: have_vram_gb,
                })
            } else {
                None
            }
        }
        "qwen3-1.7b" | "qwen2.5-1.5b" => {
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
        _ => None,
    }
}

#[must_use]
pub fn empty_notice() -> LanguageNoticeState {
    LanguageNoticeState {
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
    let has_other_light = chosen
        .map(|ch| {
            options
                .iter()
                .any(|o| o.quality == DictationQuality::Light && o.model_key != ch.model_key)
        })
        .unwrap_or(false);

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

        let (kind, error_kind, bottom_text, progress, indeterminate) = if is_downloading {
            let pct = input.download_progress.clamp(0.0, 1.0);
            ("downloading", "", size_label.clone(), pct, pct <= 0.005)
        } else if !is_chosen {
            if is_cached {
                ("idle_downloaded", "", "Downloaded".to_owned(), 1.0, false)
            } else if let Some(HardwareConstraint::Vram { need_gb, .. }) = constraint {
                (
                    "unavailable",
                    "ram",
                    format!("Needs {need_gb} GB VRAM"),
                    0.0,
                    false,
                )
            } else if matches!(constraint, Some(HardwareConstraint::SlowOnCpu)) {
                ("unavailable", "slow", size_label.clone(), 0.0, false)
            } else {
                ("idle", "", size_label.clone(), 0.0, false)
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
            (card_kind, "", bottom, 1.0, false)
        } else if is_failed {
            ("error", "stopped", size_label.clone(), 0.0, false)
        } else if storage_short {
            ("error", "storage", size_label.clone(), 0.0, false)
        } else if let Some(HardwareConstraint::Vram { need_gb, .. }) = constraint {
            (
                "error",
                "ram",
                format!("Needs {need_gb} GB VRAM"),
                0.0,
                false,
            )
        } else if matches!(constraint, Some(HardwareConstraint::SlowOnCpu)) {
            ("error", "slow", size_label.clone(), 0.0, false)
        } else {
            ("chosen_needs_download", "", size_label.clone(), 0.0, false)
        };

        if is_chosen {
            let card_name = opt.quality.title();
            let candidate_notice = match kind {
                "downloading" => {
                    let body1 = if input.download_detail.trim().is_empty() {
                        format!(
                            "{} of {size_label}",
                            model_size_label(((opt.size_mb as f32) * progress).round() as u64)
                        )
                    } else {
                        input.download_detail.to_owned()
                    };
                    Some((
                        "downloading",
                        LanguageNoticeState {
                            visible: true,
                            kind: "downloading".into(),
                            card_name: card_name.into(),
                            title_prefix: "Downloading ".into(),
                            title_suffix: "".into(),
                            body1: body1.into(),
                            body2: "Keeps going while you use other tabs.".into(),
                            action_label: "Cancel".into(),
                            action_kind: "cancel".into(),
                            progress,
                        },
                    ))
                }
                "chosen_needs_download" => Some((
                    "need_download",
                    LanguageNoticeState {
                        visible: true,
                        kind: "need_download".into(),
                        card_name: card_name.into(),
                        title_prefix: "".into(),
                        title_suffix: " needs a download".into(),
                        body1: "Click the download button on the card.".into(),
                        body2: "Or click Download below.".into(),
                        action_label: "Download".into(),
                        action_kind: "download".into(),
                        progress: 0.0,
                    },
                )),
                "error" => match error_kind {
                    "storage" => {
                        let free_label =
                            format_free_storage_label(input.free_storage_bytes.unwrap_or(0));
                        Some((
                            "storage",
                            LanguageNoticeState {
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
                                visible: true,
                                kind: "ram".into(),
                                card_name: card_name.into(),
                                title_prefix: "".into(),
                                title_suffix: " needs more VRAM".into(),
                                body1: format!("It needs a graphics card with {need_gb} GB of VRAM.")
                                    .into(),
                                body2: have_line.into(),
                                action_label: "Download anyway".into(),
                                action_kind: "download".into(),
                                progress: 0.0,
                            },
                        ))
                    }
                    "slow" => {
                        let body2 = if has_other_light {
                            "Light works well here."
                        } else {
                            "May take a moment on older processors."
                        };
                        Some((
                            "slow",
                            LanguageNoticeState {
                                visible: true,
                                kind: "slow".into(),
                                card_name: card_name.into(),
                                title_prefix: "".into(),
                                title_suffix: " may feel slow on this PC".into(),
                                body1: "This model is built for faster hardware.".into(),
                                body2: body2.into(),
                                action_label: "Download anyway".into(),
                                action_kind: "download".into(),
                                progress: 0.0,
                            },
                        ))
                    }
                    _ => Some((
                        "stopped",
                        LanguageNoticeState {
                            visible: true,
                            kind: "stopped".into(),
                            card_name: card_name.into(),
                            title_prefix: "".into(),
                            title_suffix: " download stopped".into(),
                            body1: "Check your internet connection.".into(),
                            body2: "".into(),
                            action_label: "Try again".into(),
                            action_kind: "download".into(),
                            progress: 0.0,
                        },
                    )),
                },
                "active_ready" => {
                    if input.ready_key == Some(opt.model_key) {
                        Some((
                            "ready",
                            LanguageNoticeState {
                                visible: true,
                                kind: "ready".into(),
                                card_name: card_name.into(),
                                title_prefix: "".into(),
                                title_suffix: " is ready".into(),
                                body1: "Works offline.".into(),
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
            icon_key: match opt.quality {
                DictationQuality::Light => "feather",
                DictationQuality::High => "diamond",
            }
            .into(),
            title: opt.quality.title().into(),
            description: opt.description.into(),
            size_label: size_label.into(),
            kind: kind.into(),
            error_kind: error_kind.into(),
            chosen: is_chosen,
            bottom_text: bottom_text.into(),
            progress,
            indeterminate,
        });
    }

    let downloaded = build_downloaded_speech_items(
        input.owned_cards,
        input.cached_keys,
        input.active_model_key,
        input.language_code,
        use_gpu,
    );

    let general_summary_quality = if let Some(ch) = chosen {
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
        format!("{} · {state_word}", ch.quality.title())
    } else {
        model_short_name(input.active_model_key)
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

/// Build the grouped archive-style `DOWNLOADED` speech rows matching Android build 24.
#[must_use]
pub fn build_downloaded_speech_items(
    owned_cards: &[String],
    cached_keys: &[&str],
    active_model_key: &str,
    current_lang: &str,
    use_gpu: bool,
) -> Vec<DownloadedModelItem> {
    struct OwnedEntry {
        row_id: String,
        lang: String,
        quality: DictationQuality,
        model_key: &'static str,
    }

    let mut owned: Vec<OwnedEntry> = Vec::new();
    for raw in owned_cards {
        let Some((lang_raw, q_raw)) = raw.split_once('|') else {
            continue;
        };
        let Some(quality) = DictationQuality::parse(q_raw) else {
            continue;
        };
        let lang = lang_raw.trim().to_ascii_lowercase();
        let opt = quality_options_for_language_and_hardware(&lang, use_gpu)
            .into_iter()
            .find(|o| o.quality == quality)
            .or_else(|| {
                quality_options_for_language_and_hardware(&lang, !use_gpu)
                    .into_iter()
                    .find(|o| o.quality == quality)
            });
        if let Some(opt) = opt
            && cached_keys.contains(&opt.model_key)
        {
            let row_id = format!("{lang}|{}", quality.id());
            if !owned.iter().any(|e| e.row_id == row_id) {
                owned.push(OwnedEntry {
                    row_id,
                    lang,
                    quality,
                    model_key: opt.model_key,
                });
            }
        }
    }

    let mut covered_keys: Vec<&str> = owned.iter().map(|e| e.model_key).collect();
    for &key in cached_keys {
        if covered_keys.contains(&key) {
            continue;
        }
        let cur_opts = quality_options_for_language_and_hardware(current_lang, use_gpu);
        if let Some(opt) = cur_opts.iter().find(|o| o.model_key == key) {
            let lang = current_lang.trim().to_ascii_lowercase();
            let row_id = format!("{lang}|{}", opt.quality.id());
            if !owned.iter().any(|e| e.row_id == row_id) {
                owned.push(OwnedEntry {
                    row_id,
                    lang,
                    quality: opt.quality,
                    model_key: opt.model_key,
                });
                covered_keys.push(opt.model_key);
                continue;
            }
        }
        let en_opts = quality_options_for_language_and_hardware("en", use_gpu);
        if let Some(opt) = en_opts.iter().find(|o| o.model_key == key) {
            let row_id = format!("en|{}", opt.quality.id());
            if !owned.iter().any(|e| e.row_id == row_id) {
                owned.push(OwnedEntry {
                    row_id,
                    lang: "en".to_owned(),
                    quality: opt.quality,
                    model_key: opt.model_key,
                });
                covered_keys.push(opt.model_key);
            }
        }
    }

    let mut rows = Vec::new();
    for entry in &owned {
        let Some(info) = model_info(entry.model_key) else {
            continue;
        };
        let lang_name = supported_language_name(&entry.lang).unwrap_or(&entry.lang);
        let label = format!("{lang_name}, {}", entry.quality.title());
        let shared_count = owned
            .iter()
            .filter(|other| other.model_key == entry.model_key && other.row_id != entry.row_id)
            .count();
        let shared_note = if shared_count == 0 {
            String::new()
        } else if shared_count == 1 {
            "Also used by 1 other language".to_owned()
        } else {
            format!("Also used by {shared_count} other languages")
        };
        let size_label = model_size_label(info.size_mb);
        let remove_note = if shared_count > 0 {
            "Other languages still use this download.".to_owned()
        } else {
            format!("This frees {size_label}.")
        };
        let is_in_use = entry.model_key.eq_ignore_ascii_case(active_model_key)
            && entry.lang.eq_ignore_ascii_case(current_lang);

        rows.push(DownloadedModelItem {
            row_id: entry.row_id.clone().into(),
            model_key: entry.model_key.into(),
            label: label.into(),
            shared_note: shared_note.into(),
            size_label: size_label.into(),
            is_in_use,
            source_credit: format!("{} · {}", info.source_name, info.license).into(),
            source_url: info.browse_url().into(),
            remove_note: remove_note.into(),
        });
    }

    for m in MODELS {
        if !cached_keys.contains(&m.key) || covered_keys.contains(&m.key) {
            continue;
        }
        let size_label = model_size_label(m.size_mb);
        let label = match m.key {
            "small-q5" => "Many languages, Light".to_owned(),
            "large-v3-turbo-q5" => "Many languages, Light (GPU)".to_owned(),
            "large-v3" => "Many languages, High quality".to_owned(),
            "parakeet-tdt-v3" => "European languages, Light".to_owned(),
            "canary-1b-v2" => "European languages, High quality".to_owned(),
            "cohere-transcribe-2.0-nano" => "Global languages, High quality".to_owned(),
            "kb-whisper-large-sv-q5" => "Swedish, High quality".to_owned(),
            "nb-whisper-large-no-q5" => "Norwegian, High quality".to_owned(),
            "buzzasr-macedonian-q5" => "Macedonian, High quality".to_owned(),
            "cminja-serbian-q5" => "Serbian, High quality".to_owned(),
            "arabic-fastconformer" => "Arabic, Light".to_owned(),
            "indicconformer-hi" => "Hindi, Light".to_owned(),
            "reazonspeech-ja" => "Japanese, Light".to_owned(),
            _ => model_short_name(m.key),
        };
        let is_in_use = m.key.eq_ignore_ascii_case(active_model_key);
        rows.push(DownloadedModelItem {
            row_id: m.key.into(),
            model_key: m.key.into(),
            label: label.into(),
            shared_note: "".into(),
            size_label: size_label.clone().into(),
            is_in_use,
            source_credit: format!("{} · {}", m.source_name, m.license).into(),
            source_url: m.browse_url().into(),
            remove_note: format!("This frees {size_label}.").into(),
        });
    }

    rows
}

/// Input snapshot for resolving the Proofread (AI) view of the Language tab.
#[derive(Debug)]
pub struct ProofreadLanguageTabInput<'a> {
    pub active_model_key: &'a str,
    pub chosen_model_key: Option<&'a str>,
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
    pub dismissed_notice_key: Option<&'a str>,
}

/// Resolved output for the Proofread (AI) view of the Language tab.
#[derive(Debug, Clone)]
pub struct ProofreadLanguageTabState {
    pub chosen_model_key: String,
    pub notice_key: String,
    pub cards: Vec<QualityCardItem>,
    pub notice: LanguageNoticeState,
    pub downloaded: Vec<DownloadedModelItem>,
}

/// Ordered 2-card Proofread model options (`Quick` + `Smart`), intentionally named differently
/// from Speech's `Light` / `High quality` tiers.
#[must_use]
pub fn proofread_quality_options_for_hardware(
    use_gpu: bool,
) -> Vec<(&'static str, &'static str, &'static str)> {
    if use_gpu {
        vec![
            ("qwen3-0.6b", "Quick", "Fast cleanup on any PC"),
            ("qwen3-1.7b", "Smart", "Deeper grammar & phrasing"),
        ]
    } else {
        vec![
            ("qwen3-0.6b", "Quick", "Fast cleanup on any CPU"),
            ("qwen2.5-1.5b", "Smart", "Deeper grammar & phrasing"),
        ]
    }
}

/// Resolve Proofread cards, contextual notice box, and grouped Downloaded rows.
#[must_use]
pub fn resolve_proofread_language_tab(
    input: &ProofreadLanguageTabInput<'_>,
) -> ProofreadLanguageTabState {
    let use_gpu = effective_uses_gpu(input.engine_backend, input.specs);
    let eff_specs = if use_gpu {
        input.specs
    } else {
        HardwareSpecs {
            gpu_vram_mb: 0,
            ..input.specs
        }
    };
    let options = proofread_quality_options_for_hardware(use_gpu);
    let chosen_key = input
        .chosen_model_key
        .filter(|k| options.iter().any(|(ok, _, _)| ok == k))
        .or_else(|| {
            options
                .iter()
                .find(|(ok, _, _)| *ok == input.active_model_key)
                .map(|(ok, _, _)| *ok)
        })
        .unwrap_or(if use_gpu { "qwen3-1.7b" } else { "qwen3-0.6b" });

    let mut notice = empty_notice();
    let mut notice_key = String::new();
    let mut cards = Vec::with_capacity(options.len());

    for &(key, title, desc) in &options {
        let size_mb = proofread_model_info(key).map(|m| m.size_mb).unwrap_or(0);
        let size_label = model_size_label(size_mb);
        let is_chosen = key == chosen_key;
        let is_cached = input.cached_keys.contains(&key);
        let is_downloading = input.downloading_key == Some(key) && !is_cached;
        let is_loading = input.loading_key == Some(key) && is_cached && !is_downloading;
        let is_active = key == input.active_model_key && is_cached && !is_downloading;
        let is_failed = input.error_key == Some(key) && !is_cached && !is_downloading;
        let load_failed = input.error_key == Some(key) && is_cached && !is_loading;
        let constraint = proofread_hardware_constraint(key, eff_specs, use_gpu);
        let storage_short = !is_cached
            && !is_downloading
            && input
                .free_storage_bytes
                .is_some_and(|free| free < size_mb * BYTES_PER_MIB);

        let (kind, error_kind, bottom_text, progress, indeterminate) = if is_downloading {
            let pct = input.download_progress.clamp(0.0, 1.0);
            ("downloading", "", size_label.clone(), pct, pct <= 0.005)
        } else if !is_chosen {
            if is_cached {
                ("idle_downloaded", "", "Downloaded".to_owned(), 1.0, false)
            } else if let Some(HardwareConstraint::Vram { need_gb, .. }) = constraint {
                (
                    "unavailable",
                    "ram",
                    format!("Needs {need_gb} GB VRAM"),
                    0.0,
                    false,
                )
            } else if matches!(constraint, Some(HardwareConstraint::SlowOnCpu)) {
                ("unavailable", "slow", size_label.clone(), 0.0, false)
            } else {
                ("idle", "", size_label.clone(), 0.0, false)
            }
        } else if load_failed {
            ("error", "load", "Couldn't start".to_owned(), 0.0, false)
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
            (card_kind, "", bottom, 1.0, false)
        } else if is_failed {
            ("error", "stopped", size_label.clone(), 0.0, false)
        } else if storage_short {
            ("error", "storage", size_label.clone(), 0.0, false)
        } else if let Some(HardwareConstraint::Vram { need_gb, .. }) = constraint {
            (
                "error",
                "ram",
                format!("Needs {need_gb} GB VRAM"),
                0.0,
                false,
            )
        } else if matches!(constraint, Some(HardwareConstraint::SlowOnCpu)) {
            ("error", "slow", size_label.clone(), 0.0, false)
        } else {
            ("chosen_needs_download", "", size_label.clone(), 0.0, false)
        };

        if is_chosen {
            let candidate_notice = match kind {
                "downloading" => {
                    let body1 = if input.download_detail.trim().is_empty() {
                        format!(
                            "{} of {size_label}",
                            model_size_label(((size_mb as f32) * progress).round() as u64)
                        )
                    } else {
                        input.download_detail.to_owned()
                    };
                    Some((
                        "downloading",
                        LanguageNoticeState {
                            visible: true,
                            kind: "downloading".into(),
                            card_name: title.into(),
                            title_prefix: "Downloading ".into(),
                            title_suffix: "".into(),
                            body1: body1.into(),
                            body2: "Keeps going while you use other tabs.".into(),
                            action_label: "Cancel".into(),
                            action_kind: "cancel".into(),
                            progress,
                        },
                    ))
                }
                "chosen_needs_download" => Some((
                    "need_download",
                    LanguageNoticeState {
                        visible: true,
                        kind: "need_download".into(),
                        card_name: title.into(),
                        title_prefix: "".into(),
                        title_suffix: " needs a download".into(),
                        body1: "Click the download button on the card.".into(),
                        body2: "Or click Download below.".into(),
                        action_label: "Download".into(),
                        action_kind: "download".into(),
                        progress: 0.0,
                    },
                )),
                "error" => match error_kind {
                    "storage" => {
                        let free_label =
                            format_free_storage_label(input.free_storage_bytes.unwrap_or(0));
                        Some((
                            "storage",
                            LanguageNoticeState {
                                visible: true,
                                kind: "storage".into(),
                                card_name: title.into(),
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
                        Some((
                            "ram",
                            LanguageNoticeState {
                                visible: true,
                                kind: "ram".into(),
                                card_name: title.into(),
                                title_prefix: "".into(),
                                title_suffix: " needs more VRAM".into(),
                                body1: format!(
                                    "It needs a graphics card with {need_gb} GB of VRAM."
                                )
                                .into(),
                                body2: if have_gb > 0 {
                                    format!("This PC has {have_gb} GB of VRAM.")
                                } else {
                                    "Light fits comfortably alongside speech models.".to_owned()
                                }
                                .into(),
                                action_label: "Download anyway".into(),
                                action_kind: "download".into(),
                                progress: 0.0,
                            },
                        ))
                    }
                    "slow" => Some((
                        "slow",
                        LanguageNoticeState {
                            visible: true,
                            kind: "slow".into(),
                            card_name: title.into(),
                            title_prefix: "".into(),
                            title_suffix: " may feel slow on this PC".into(),
                            body1: "This proofread model may add a short pause on CPU.".into(),
                            body2: "Quick works well here.".into(),
                            action_label: "Download anyway".into(),
                            action_kind: "download".into(),
                            progress: 0.0,
                        },
                    )),
                    "load" => Some((
                        "load",
                        LanguageNoticeState {
                            visible: true,
                            kind: "load".into(),
                            card_name: title.into(),
                            title_prefix: "".into(),
                            title_suffix: " couldn't start".into(),
                            body1: "Dictation still works, without proofreading.".into(),
                            body2: "".into(),
                            action_label: "Try again".into(),
                            action_kind: "reload".into(),
                            progress: 0.0,
                        },
                    )),
                    _ => Some((
                        "stopped",
                        LanguageNoticeState {
                            visible: true,
                            kind: "stopped".into(),
                            card_name: title.into(),
                            title_prefix: "".into(),
                            title_suffix: " download stopped".into(),
                            body1: "Check your internet connection.".into(),
                            body2: "".into(),
                            action_label: "Try again".into(),
                            action_kind: "download".into(),
                            progress: 0.0,
                        },
                    )),
                },
                "active_ready" if input.ready_key == Some(key) => Some((
                    "ready",
                    LanguageNoticeState {
                        visible: true,
                        kind: "ready".into(),
                        card_name: title.into(),
                        title_prefix: "".into(),
                        title_suffix: " is ready".into(),
                        body1: "Works offline.".into(),
                        body2: "".into(),
                        action_label: "".into(),
                        action_kind: "".into(),
                        progress: 1.0,
                    },
                )),
                _ => None,
            };
            if let Some((n_kind, mut n_state)) = candidate_notice {
                notice_key = format!("pr/{key}/{n_kind}");
                if input.dismissed_notice_key == Some(notice_key.as_str()) {
                    n_state.visible = false;
                }
                notice = n_state;
            }
        }

        cards.push(QualityCardItem {
            quality_id: key.into(),
            model_key: key.into(),
            icon_key: if key == "qwen3-0.6b" { "lightning" } else { "brain" }.into(),
            title: title.into(),
            description: desc.into(),
            size_label: size_label.into(),
            kind: kind.into(),
            error_kind: error_kind.into(),
            chosen: is_chosen,
            bottom_text: bottom_text.into(),
            progress,
            indeterminate,
        });
    }

    let downloaded = PROOFREAD_MODELS
        .iter()
        .filter(|m| input.cached_keys.contains(&m.key))
        .map(|m| {
            let size_label = model_size_label(m.size_mb);
            let label = match m.key {
                "qwen3-0.6b" => "Proofread, Quick",
                "qwen3-1.7b" => "Proofread, Smart",
                "qwen3-4b" => "Proofread, Deep",
                "qwen2.5-1.5b" => "Proofread, Smart (CPU)",
                _ => m.name,
            };
            let source_name = match m.key {
                "qwen3-0.6b" => "Qwen3 0.6B (Q4_K_M)",
                "qwen3-1.7b" => "Qwen3 1.7B (Q4_K_M)",
                "qwen3-4b" => "Qwen3 4B (Q4_K_M)",
                "qwen2.5-1.5b" => "Qwen2.5 1.5B Instruct (Q4_K_M)",
                _ => m.name,
            };
            DownloadedModelItem {
                row_id: m.key.into(),
                model_key: m.key.into(),
                label: label.into(),
                shared_note: "".into(),
                size_label: size_label.clone().into(),
                is_in_use: m.key == input.active_model_key,
                source_credit: format!("{source_name} · Apache-2.0").into(),
                source_url: m.browse_url.into(),
                remove_note: format!("This frees {size_label}.").into(),
            }
        })
        .collect();

    ProofreadLanguageTabState {
        chosen_model_key: chosen_key.to_owned(),
        notice_key,
        cards,
        notice,
        downloaded,
    }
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
    pub proofread_downloading_key: Option<&'a str>,
    pub proofread_download_progress: f32,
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

    if input.proofread_downloading_key.is_some() {
        let p = input.proofread_download_progress.clamp(0.0, 1.0);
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

/// Ensure all 32 curated languages have 1 or 2 valid options on both GPU and CPU hardware.
#[must_use]
pub fn all_curated_languages_have_options() -> bool {
    LANGUAGE_TIERS.len() == 32
        && LANGUAGE_TIERS.iter().all(|l| {
            let g = quality_options_for_language_and_hardware(l.code, true);
            let c = quality_options_for_language_and_hardware(l.code, false);
            (1..=2).contains(&g.len())
                && (1..=2).contains(&c.len())
                && g.iter().all(|o| model_info(o.model_key).is_some())
                && c.iter().all(|o| model_info(o.model_key).is_some())
        })
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;
    use eqho_core::modelpick::HardwareClass;

    #[test]
    fn all_32_languages_use_two_cards_max_and_verified_models() {
        assert!(all_curated_languages_have_options());

        let en_gpu = quality_options_for_language_and_hardware("en", true);
        assert_eq!(en_gpu.len(), 2);
        assert_eq!(en_gpu[0].quality, DictationQuality::Light);
        assert_eq!(en_gpu[0].model_key, "parakeet-110m-en");
        assert_eq!(en_gpu[1].quality, DictationQuality::High);
        assert_eq!(en_gpu[1].model_key, "medium.en");

        let en_cpu = quality_options_for_language_and_hardware("en", false);
        assert_eq!(en_cpu.len(), 2);
        assert_eq!(en_cpu[0].model_key, "parakeet-110m-en");
        assert_eq!(en_cpu[1].model_key, "parakeet-tdt-v2");

        let ar_cpu = quality_options_for_language_and_hardware("ar", false);
        assert_eq!(ar_cpu.len(), 2);
        assert_eq!(ar_cpu[0].model_key, "arabic-fastconformer");
        assert_eq!(ar_cpu[1].model_key, "cohere-transcribe-2.0-nano");

        let ja_gpu = quality_options_for_language_and_hardware("ja", true);
        assert_eq!(ja_gpu.len(), 2);
        assert_eq!(ja_gpu[0].model_key, "reazonspeech-ja");
        assert_eq!(ja_gpu[1].model_key, "cohere-transcribe-2.0-nano");

        let sr = quality_options_for_language_and_hardware("sr", true);
        assert_eq!(sr.len(), 1);
        assert_eq!(sr[0].model_key, "cminja-serbian-q5");

        let mk = quality_options_for_language_and_hardware("mk", true);
        assert_eq!(mk.len(), 1);
        assert_eq!(mk[0].model_key, "buzzasr-macedonian-q5");

        let hi = quality_options_for_language_and_hardware("hi", false);
        assert_eq!(hi.len(), 1);
        assert_eq!(hi[0].model_key, "indicconformer-hi");

        let el = quality_options_for_language_and_hardware("el", false);
        assert_eq!(el.len(), 1);
        assert_eq!(el[0].model_key, "cohere-transcribe-2.0-nano");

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
            dismissed_notice_key: None,
        });
        assert_eq!(need.cards.len(), 2);
        assert_eq!(need.cards[1].kind.as_str(), "chosen_needs_download");
        assert!(need.notice.visible);
        assert_eq!(need.notice.kind.as_str(), "need_download");
        assert_eq!(need.notice.action_label.as_str(), "Download");

        let dl = resolve_speech_language_tab(&SpeechLanguageTabInput {
            language_code: "en",
            language_scripts: &no_scripts,
            stored_quality: "high",
            active_model_key: "parakeet-110m-en",
            cached_keys: &["parakeet-110m-en"],
            downloading_key: Some("medium.en"),
            loading_key: None,
            download_progress: 0.42,
            download_detail: "614 MB of 1.5 GB",
            error_key: None,
            ready_key: None,
            free_storage_bytes: Some(20 * 1024 * BYTES_PER_MIB),
            specs: gpu,
            engine_backend: "auto",
            owned_cards: &["en|light".to_owned()],
            dismissed_notice_key: None,
        });
        assert_eq!(dl.cards[1].kind.as_str(), "downloading");
        assert!((dl.cards[1].progress - 0.42).abs() < 0.001);
        assert_eq!(dl.notice.kind.as_str(), "downloading");
        assert_eq!(dl.notice.action_label.as_str(), "Cancel");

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
            dismissed_notice_key: None,
        });
        assert_eq!(low_disk.cards[1].kind.as_str(), "error");
        assert_eq!(low_disk.cards[1].error_kind.as_str(), "storage");
        assert_eq!(low_disk.notice.kind.as_str(), "storage");
    }

    #[test]
    fn language_sheet_searches_native_english_and_code_and_pins_favorites() {
        let favs = vec!["de".to_owned()];
        let all = build_language_sheet_rows("en", &favs, "");
        assert_eq!(all.len(), 32);
        assert_eq!(all[0].code.as_str(), "de");
        assert_eq!(all[0].own_name.as_str(), "Deutsch");
        assert_eq!(all[0].english_name.as_str(), "German");
        assert!(all[0].is_favorite);

        let filtered = build_language_sheet_rows("en", &favs, "макед");
        assert_eq!(filtered.len(), 1);
        assert_eq!(filtered[0].code.as_str(), "mk");
        assert_eq!(filtered[0].english_name.as_str(), "Macedonian");
        assert_eq!(filtered[0].spec_warning.as_str(), "");

        // On an integrated-GPU PC (0 GB dedicated VRAM) under Vulkan mode, VRAM-only languages
        // surface a direct spec warning in the language sheet while ONNX-backed English does not.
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
        let sr_row = igpu_rows.iter().find(|r| r.code == "sr").unwrap();
        assert_eq!(en_row.spec_warning.as_str(), "");
        assert_eq!(mk_row.spec_warning.as_str(), "Needs 4 GB VRAM");
        assert_eq!(sr_row.spec_warning.as_str(), "Needs 4 GB VRAM");
    }

    #[test]
    fn downloaded_rows_include_shared_count_and_credits() {
        let owned = vec!["de|light".to_owned(), "fr|light".to_owned()];
        let rows = build_downloaded_speech_items(
            &owned,
            &["large-v3-turbo-q5", "parakeet-110m-en"],
            "large-v3-turbo-q5",
            "de",
            true,
        );
        assert_eq!(rows.len(), 3);
        assert_eq!(rows[0].label.as_str(), "German, Light");
        assert_eq!(rows[0].shared_note.as_str(), "Also used by 1 other language");
        assert!(rows[0].is_in_use);
        assert!(rows[0].source_credit.contains("MIT"));
        let flash = rows.iter().find(|r| r.model_key == "parakeet-110m-en").unwrap();
        assert!(flash.source_credit.contains("NVIDIA Parakeet TDT 110M"));
        assert!(flash.source_credit.contains("CC-BY-4.0"));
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
            proofread_downloading_key: None,
            proofread_download_progress: 0.0,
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
