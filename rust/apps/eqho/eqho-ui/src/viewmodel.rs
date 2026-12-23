//! Pure viewmodel helpers converting `eqho-core` domain state into Slint UI models.

use std::collections::BTreeMap;

use eqho_core::history::{TranscriptEntry, format_timestamp_local, local_day_ordinal};
use eqho_core::modelpick::{
    HardwareClass, HardwareSpecs, HardwareTier, proofread_model_hardware_warning,
    recommend_english_model_for_specs, recommend_model_for_specs,
    recommend_multilingual_model_for_specs, recommend_proofread_model_for_specs,
    speech_model_language_warning, speech_model_suitability_warning,
};
use eqho_core::modelstore::{
    MODELS, PARAKEET_V3_LANGUAGES, is_parakeet_v3_language, model_info,
};
use eqho_core::proofread::{
    PROOFREAD_MODELS, normalize_proofread_mode, proofread_model_info,
};
use eqho_core::settings::{
    HISTORY_TRASH_OPTIONS, LANGUAGE_TIERS, OVERLAY_FONT_FAMILIES, OVERLAY_FONT_STYLES,
    OVERLAY_MONITORS, OVERLAY_POSITIONS, OverlayPreset, Settings, VOLUME_DUCK_OPTIONS,
    is_english_only_model, normalize_overlay_font_family, normalize_overlay_font_style,
    normalize_overlay_subtitle_style, supported_language_name,
};
use slint::{ComponentHandle, ModelRc, VecModel};

use crate::{
    DashboardWindow, ExportTargetItem, HistoryRowItem, LanguageOption, ModelCardItem,
    OnboardingModelOption, QualityOption, Theme,
};

const UI_SCALE_LEVELS: [f64; 5] = [1.0, 1.25, 1.5, 1.75, 2.0];
const THEME_MODES: [&str; 3] = ["light", "dark", "system"];

/// Ordered plain-English Quality mapping for English (`en`) on GPU PCs/engines.
pub const QUALITY_TIERS_EN: [(&str, &str, &str); 3] = [
    ("small.en-q5", "Compact", "181 MB · smallest English download for 2 GB GPUs"),
    ("large-v3-turbo-q5", "Balanced", "547 MB · fast everyday GPU dictation"),
    ("medium.en", "Best", "1.5 GB · dedicated 24-layer English GPU precision"),
];

/// Ordered plain-English Quality mapping for English (`en`) on CPU-only PCs/engines.
pub const QUALITY_TIERS_EN_CPU: [(&str, &str, &str); 3] = [
    ("moonshine-base.en", "Fast", "274 MB · ~336ms light English on any CPU"),
    ("small.en-q5", "Compact", "181 MB · smallest English download"),
    ("parakeet-tdt-v2", "Best", "631 MB · ~480ms top English accuracy on CPU"),
];

/// Ordered plain-English Quality mapping for Multilingual (`!= "en"`) on GPU PCs/engines.
pub const QUALITY_TIERS_MULTI_GPU: [(&str, &str, &str); 3] = [
    ("small-q5", "Compact", "181 MB · compact 21-language model (2 GB GPUs)"),
    ("large-v3-turbo-q5", "Balanced", "547 MB · fast everyday 21-language GPU default"),
    ("large-v3", "Best", "2.9 GB · flagship 32-layer precision (6 GB+ VRAM)"),
];

/// Ordered plain-English Quality mapping for European Multilingual (`!= "en"`, Parakeet v3 supported) on CPU.
pub const QUALITY_TIERS_MULTI_CPU_EU: [(&str, &str, &str); 2] = [
    ("small-q5", "Compact", "181 MB · compact 21-language fallback"),
    ("parakeet-tdt-v3", "Best", "640 MB · ~700ms CPU for 13 European languages"),
];

/// Ordered plain-English Quality mapping for Non-EU Multilingual (`ja, ko, zh, vi, id, ms, tr, ar`) on CPU.
pub const QUALITY_TIERS_MULTI_CPU_OTHER: [(&str, &str, &str); 2] = [
    ("small-q5", "Compact", "181 MB · compact 21-language model on CPU"),
    ("large-v3-turbo-q5", "Best", "547 MB · highest accuracy (GPU recommended)"),
];

/// Backward-compatible alias for Multilingual GPU tiers.
pub const QUALITY_TIERS_MULTI: [(&str, &str, &str); 3] = QUALITY_TIERS_MULTI_GPU;

/// Backward-compatible alias for European Multilingual CPU tiers.
pub const QUALITY_TIERS_MULTI_CPU: [(&str, &str, &str); 2] = QUALITY_TIERS_MULTI_CPU_EU;

/// Determine whether the active inference engine + hardware uses GPU (`true`) or CPU (`false`).
#[must_use]
pub fn effective_uses_gpu(engine_backend: &str, specs: HardwareSpecs) -> bool {
    match engine_backend.trim().to_ascii_lowercase().as_str() {
        "cpu" => false,
        "vulkan" | "gpu" | "metal" => true,
        _ => specs.gpu_vram_mb > 0,
    }
}

/// Return the hardware-aware Quality tier slice matching `lang` and GPU/CPU hardware.
#[must_use]
pub fn quality_tiers_for_language_and_hardware(
    lang: &str,
    use_gpu: bool,
) -> &'static [(&'static str, &'static str, &'static str)] {
    if lang.eq_ignore_ascii_case("en") {
        if use_gpu {
            &QUALITY_TIERS_EN
        } else {
            &QUALITY_TIERS_EN_CPU
        }
    } else if use_gpu {
        &QUALITY_TIERS_MULTI_GPU
    } else if is_parakeet_v3_language(lang) {
        &QUALITY_TIERS_MULTI_CPU_EU
    } else {
        &QUALITY_TIERS_MULTI_CPU_OTHER
    }
}

/// Return the quality table matching `lang` (GPU default).
#[must_use]
pub fn quality_tiers_for_language(lang: &str) -> &'static [(&'static str, &'static str, &'static str); 3] {
    if lang.eq_ignore_ascii_case("en") {
        &QUALITY_TIERS_EN
    } else {
        &QUALITY_TIERS_MULTI_GPU
    }
}

/// Resolve the speech model key for Quality dropdown index `tier_idx` under `lang` & GPU/CPU mode.
#[must_use]
pub fn quality_tier_model_key_for_hardware(lang: &str, tier_idx: i32, use_gpu: bool) -> &'static str {
    let tiers = quality_tiers_for_language_and_hardware(lang, use_gpu);
    let max_idx = tiers.len().saturating_sub(1);
    let idx = (tier_idx.max(0) as usize).min(max_idx);
    tiers[idx].0
}

/// Resolve the speech model key for Quality dropdown index `tier_idx` under `lang` (GPU default).
#[must_use]
pub fn quality_tier_model_key(lang: &str, tier_idx: i32) -> &'static str {
    quality_tier_model_key_for_hardware(lang, tier_idx, true)
}

/// Map any active speech `model_key` to its corresponding Quality index under `lang` & GPU/CPU mode.
#[must_use]
pub fn quality_tier_index_for_model_and_hardware(
    lang: &str,
    model_key: &str,
    use_gpu: bool,
) -> i32 {
    let tiers = quality_tiers_for_language_and_hardware(lang, use_gpu);
    if let Some(pos) = tiers.iter().position(|(k, _, _)| *k == model_key) {
        return pos as i32;
    }
    let max_idx = tiers.len().saturating_sub(1) as i32;
    let fallback = match model_key {
        "moonshine-base.en" | "small-q5" => 0,
        "small.en-q5" if !use_gpu => 1,
        "small.en-q5" => 0,
        "large-v3-turbo-q5" if use_gpu => 1,
        "large-v3-turbo-q5"
        | "large-v3-turbo"
        | "large-v3"
        | "medium.en"
        | "parakeet-tdt-v2"
        | "parakeet-tdt-v3" => max_idx,
        _ => 0,
    };
    fallback.min(max_idx)
}

/// Map any active speech `model_key` to its corresponding Quality index under `lang` (GPU default).
#[must_use]
pub fn quality_tier_index_for_model(lang: &str, model_key: &str) -> i32 {
    quality_tier_index_for_model_and_hardware(lang, model_key, true)
}

/// Return the Quality tier label (`"Compact"`, `"Fast"`, `"Balanced"`, `"Best"`) shown on
/// each speech model card and matched by the Models tab Quality filter.
#[must_use]
pub fn model_quality_tier_for_hardware(model_key: &str, use_gpu: bool) -> &'static str {
    match model_key {
        "small.en-q5" | "small-q5" => "Compact",
        "parakeet-110m-en" | "moonshine-base.en" => "Fast",
        "large-v3-turbo-q5" | "large-v3-turbo" => "Balanced",
        "medium.en" | "large-v3" | "parakeet-tdt-v2" | "canary-1b-v2"
        | "cohere-transcribe-2.0-nano" | "kb-whisper-large-sv-q5" | "nb-whisper-large-no-q5"
        | "buzzasr-macedonian-q5" | "cminja-serbian-q5" => "Best",
        "arabic-fastconformer" | "indicconformer-hi" | "reazonspeech-ja" => "Fast",
        "parakeet-tdt-v3" => {
            if use_gpu {
                "Fast"
            } else {
                "Best"
            }
        }
        _ => "",
    }
}

/// Return the Quality tier label linked to `model_key` (GPU default).
#[must_use]
pub fn model_quality_tier(model_key: &str) -> &'static str {
    model_quality_tier_for_hardware(model_key, true)
}

/// Short one-line capability tagline for each speech model card.
#[must_use]
pub fn model_tagline(model_key: &str) -> &'static str {
    match model_key {
        "medium.en" => "Dedicated 24-layer English GPU model · sharpest phrasing nuance for English",
        "parakeet-tdt-v2" => "Top CPU English accuracy · blazing ~480ms response without a GPU",
        "parakeet-110m-en" => "Ultra-fast 130 MB English with punctuation on any PC",
        "moonshine-base.en" => "Light and snappy English on any laptop CPU (~336ms)",
        "small.en-q5" => "Compact 181 MB Whisper English download",
        "large-v3-turbo-q5" => "Fast everyday 24-language GPU default · 3x smaller with ~99.5% accuracy",
        "large-v3-turbo" => "Full uncompressed Turbo 24-language weights · crisp speed on 6 GB+ GPUs",
        "large-v3" => "Flagship 32-layer Whisper Large v3 · maximum multilingual nuance (6 GB+ GPUs)",
        "parakeet-tdt-v3" => "Fast ~700ms CPU dictation across 16 verified European languages",
        "small-q5" => "Compact 181 MB multilingual fallback · runs across curated languages",
        "canary-1b-v2" => "High-accuracy CPU European dictation (cs, hr, ro, sv, da, sl)",
        "cohere-transcribe-2.0-nano" => "Top accuracy & speed for Arabic, Greek, Japanese, Korean, and Vietnamese",
        "kb-whisper-large-sv-q5" => "National Library of Sweden specialist Swedish dictation (5.6% WER)",
        "nb-whisper-large-no-q5" => "National Library of Norway specialist Norwegian dictation (6.4% WER)",
        "buzzasr-macedonian-q5" => "Dedicated high-accuracy Macedonian dictation (6.5% WER)",
        "cminja-serbian-q5" => "Dedicated Serbian dictation with full punctuation (Latin & Cyrillic)",
        "arabic-fastconformer" => "Ultra-light 127 MB Arabic CPU dictation",
        "indicconformer-hi" => "Ultra-light 132 MB Hindi CPU dictation",
        "reazonspeech-ja" => "Compact 155 MB Japanese CPU dictation",
        _ => "Offline speech recognition model",
    }
}

/// Short display name for a local proofreading LLM key (e.g. `"Qwen3 1.7B"`).
#[must_use]
pub fn proofread_model_short_name(model_key: &str) -> String {
    proofread_model_info(model_key)
        .map(|m| m.name.to_owned())
        .unwrap_or_else(|| model_key.to_owned())
}

/// Map `Settings::proofread_mode` to the 2-segment UI tab index (`0` = Light Fix, `1` = Clear & Concise).
#[must_use]
pub fn proofread_mode_index(mode: &str) -> i32 {
    if normalize_proofread_mode(mode) == "clear" {
        1
    } else {
        0
    }
}

/// Map the 2-segment Proofread Style tab index back to a `Settings::proofread_mode` string.
#[must_use]
pub fn proofread_mode_key(idx: i32) -> &'static str {
    if idx == 1 { "clear" } else { "light" }
}

/// Distinct quality-tier label for a local proofreading LLM key (`Quick` or `Smart`).
#[must_use]
pub fn proofread_tier_label(model_key: &str) -> String {
    match model_key {
        "qwen3-0.6b" => "Quick".to_owned(),
        "qwen3-1.7b" | "qwen2.5-1.5b" => "Smart".to_owned(),
        "qwen3-4b" => "Deep".to_owned(),
        _ => proofread_model_short_name(model_key),
    }
}

/// Human-friendly status subtitle shown below the `Auto-proofread live dictation` toggle.
#[must_use]
pub fn proofread_status_text(
    enabled: bool,
    selected_key: &str,
    cached_keys: &[&str],
    downloading_key: Option<&str>,
    download_detail: &str,
    error_key: Option<&str>,
) -> String {
    let name = proofread_tier_label(selected_key);
    let size = proofread_model_info(selected_key)
        .map(|m| model_size_label(m.size_mb))
        .unwrap_or_default();
    if let Some(dk) = downloading_key {
        let dl_name = proofread_tier_label(dk);
        if download_detail.trim().is_empty() {
            return format!("Downloading {dl_name}…");
        }
        return format!("{dl_name} · {download_detail}");
    }
    if let Some(ek) = error_key {
        if cached_keys.contains(&ek) {
            return format!(
                "{} couldn't start. Dictation still works, without proofreading.",
                proofread_tier_label(ek)
            );
        }
        return format!(
            "Couldn't download {}. Click Download below to retry.",
            proofread_tier_label(ek)
        );
    }
    if cached_keys.contains(&selected_key) {
        if enabled {
            format!("Fixes typos & self-corrections locally · Using {name}")
        } else {
            format!("Fix typos & self-corrections offline · {name} ready")
        }
    } else if enabled {
        format!("Model not downloaded yet · {name} ({size})")
    } else {
        format!("Fix typos & self-corrections offline · downloads {name} ({size})")
    }
}

/// Classify a speech model into GPU-first (`true`) vs CPU-friendly (`false`) along with a plain
/// hover explanation (including technical engine/weight ID) for the Models tab hardware icon.
#[must_use]
pub fn model_hardware_meta(model_key: &str) -> (bool, &'static str) {
    match model_key {
        "medium.en" => (
            true,
            "GPU model (Whisper Medium English FP16): dedicated 24-layer English precision for 4 GB+ GPUs (1.5 GB)",
        ),
        "large-v3-turbo-q5" => (
            true,
            "GPU model (Whisper Large v3 Turbo Q5): fast everyday 21-language model for 4 GB+ GPUs (547 MB)",
        ),
        "large-v3-turbo" => (
            true,
            "GPU model (Whisper Large v3 Turbo): full-precision 21-language weights for 6 GB+ GPUs (1.5 GB)",
        ),
        "large-v3" => (
            true,
            "GPU model (Whisper Large v3 FP16): flagship 32-layer 21-language accuracy for 6 GB+ GPUs (2.9 GB)",
        ),
        "parakeet-110m-en" => (
            false,
            "CPU model (Parakeet TDT 110M ONNX): very fast 130 MB English with punctuation",
        ),
        "parakeet-tdt-v2" => (
            false,
            "CPU model (Parakeet TDT v2 ONNX): blazing ~480ms English on laptops, no GPU needed",
        ),
        "parakeet-tdt-v3" => (
            false,
            "CPU model (Parakeet TDT v3 ONNX): fast ~700ms across 16 verified European languages",
        ),
        "moonshine-base.en" => (
            false,
            "CPU model (Moonshine Base EN ONNX): fast ~336ms light English on any laptop",
        ),
        "small.en-q5" => (
            false,
            "CPU/GPU model (Whisper Small EN Q5): smallest 181 MB English download",
        ),
        "small-q5" => (
            false,
            "CPU/GPU model (Whisper Small Q5): compact 181 MB multilingual fallback for CPUs",
        ),
        "canary-1b-v2" => (
            false,
            "CPU model (NVIDIA Canary-1B-v2 INT8 ONNX): high-accuracy European dictation (1.4 GB)",
        ),
        "cohere-transcribe-2.0-nano" => (
            false,
            "CPU model (Cohere Transcribe 2.0 Nano INT8 ONNX): fast ~0.10 RTF Arabic, Greek, Japanese, Korean & Vietnamese (912 MB)",
        ),
        "kb-whisper-large-sv-q5" => (
            true,
            "GPU/CPU model (KBLab Whisper Large Swedish Q5): specialist Swedish (1.0 GB)",
        ),
        "nb-whisper-large-no-q5" => (
            true,
            "GPU/CPU model (NbAiLab Whisper Large Norwegian Q5): specialist Norwegian (1.0 GB)",
        ),
        "buzzasr-macedonian-q5" => (
            true,
            "GPU/CPU model (BuzzASR Macedonian Q5): specialist Macedonian (1.0 GB)",
        ),
        "cminja-serbian-q5" => (
            true,
            "GPU/CPU model (Whisper Medium Serbian Q5): specialist Serbian (514 MB)",
        ),
        "arabic-fastconformer" => (
            false,
            "CPU model (NVIDIA FastConformer Arabic INT8 ONNX): ultra-light 127 MB Arabic",
        ),
        "indicconformer-hi" => (
            false,
            "CPU model (AI4Bharat IndicConformer Hindi INT8 ONNX): ultra-light 132 MB Hindi",
        ),
        "reazonspeech-ja" => (
            false,
            "CPU model (ReazonSpeech Zipformer Japanese INT8 ONNX): compact 155 MB Japanese",
        ),
        _ => (false, "CPU model: runs on standard processors"),
    }
}

/// Build the `(short_label, hover_tooltip)` pair for a model's language coverage.
///
/// Single-language (`English`) models return an empty tooltip so no redundant popup opens on hover;
/// multi-language models (`13 EU langs`, `21 langs`) return the full human-readable language list.
#[must_use]
pub fn model_languages_meta(model_key: &str) -> (String, String) {
    if is_english_only_model(model_key) {
        return ("English".to_owned(), String::new());
    }
    if model_key == "parakeet-tdt-v3" {
        let mut names: Vec<&str> = PARAKEET_V3_LANGUAGES
            .iter()
            .filter_map(|code| supported_language_name(code))
            .collect();
        names.sort_unstable();
        let count = names.len();
        return (
            format!("{count} EU langs"),
            format!("{count} European languages:\n{}", names.join(", ")),
        );
    }
    let names: Vec<&str> = LANGUAGE_TIERS.iter().map(|l| l.name).collect();
    let count = names.len();
    (
        format!("{count} langs"),
        format!("{count} supported languages:\n{}", names.join(", ")),
    )
}

/// Multi-parameter filter state for the Models -> Speech view.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct SpeechModelFilter {
    /// `0` = All languages, `1` = Matches current language, `2` = English only,
    /// `3` = European (13 langs), `4` = Global (21 langs).
    pub lang_mode: i32,
    pub quality_compact: bool,
    pub quality_fast: bool,
    pub quality_balanced: bool,
    pub quality_best: bool,
    pub downloaded_only: bool,
    pub compatible_only: bool,
}

impl SpeechModelFilter {
    /// Count of active filter criteria (used for the `Filter (N)` badge next to `Engine: Auto`).
    #[must_use]
    pub const fn active_count(self) -> i32 {
        let mut n = 0;
        if self.lang_mode > 0 {
            n += 1;
        }
        if self.quality_compact {
            n += 1;
        }
        if self.quality_fast {
            n += 1;
        }
        if self.quality_balanced {
            n += 1;
        }
        if self.quality_best {
            n += 1;
        }
        if self.downloaded_only {
            n += 1;
        }
        if self.compatible_only {
            n += 1;
        }
        n
    }

    #[must_use]
    pub const fn is_active(self) -> bool {
        self.active_count() > 0
    }
}

/// Filter speech `ModelCardItem` entries by language scope, quality tier checkboxes, download status,
/// and hardware/language compatibility.
#[must_use]
pub fn filter_speech_model_cards(
    cards: Vec<ModelCardItem>,
    filter: SpeechModelFilter,
    active_lang: &str,
) -> Vec<ModelCardItem> {
    if !filter.is_active() {
        return cards;
    }
    let any_quality = filter.quality_compact
        || filter.quality_fast
        || filter.quality_balanced
        || filter.quality_best;
    let norm_lang = active_lang.trim().to_ascii_lowercase();

    cards
        .into_iter()
        .filter(|card| {
            let key = card.key.as_str();
            let lang_ok = match filter.lang_mode {
                1 => {
                    if card.is_english_only {
                        norm_lang.is_empty() || norm_lang == "en"
                    } else if key == "parakeet-tdt-v3" {
                        norm_lang.is_empty() || is_parakeet_v3_language(&norm_lang)
                    } else {
                        true
                    }
                }
                2 => card.is_english_only,
                3 => key == "parakeet-tdt-v3",
                4 => !card.is_english_only && key != "parakeet-tdt-v3",
                _ => true,
            };
            if !lang_ok {
                return false;
            }
            if any_quality {
                let tier = card.quality_tier.as_str();
                let q_ok = (filter.quality_compact && tier == "Compact")
                    || (filter.quality_fast && tier == "Fast")
                    || (filter.quality_balanced && tier == "Balanced")
                    || (filter.quality_best && tier == "Best");
                if !q_ok {
                    return false;
                }
            }
            if filter.downloaded_only && !card.is_cached {
                return false;
            }
            if filter.compatible_only && !card.hardware_warning.is_empty() {
                return false;
            }
            true
        })
        .collect()
}

/// View-model state for the General tab's language-linked Quality dropdown & inline download status.
#[derive(Debug, Clone, PartialEq)]
pub struct QualityPickerState {
    pub options: Vec<QualityOption>,
    pub current_index: i32,
    pub detail_text: String,
    pub warning_text: String,
    pub is_downloading: bool,
    pub download_progress: f32,
    pub has_error: bool,
}

/// Build the General tab Quality dropdown items, selection index, and compact model caption
/// synchronized with the current language, hardware/engine mode, active model, cached files, and download state.
#[allow(clippy::too_many_arguments)]
#[must_use]
pub fn build_quality_picker_state_for_engine(
    lang: &str,
    selected_key: &str,
    cached_keys: &[&str],
    downloading_key: Option<&str>,
    loading_key: Option<&str>,
    download_progress: f32,
    download_detail: &str,
    error_key: Option<&str>,
    specs: HardwareSpecs,
    engine_backend: &str,
) -> QualityPickerState {
    let use_gpu = effective_uses_gpu(engine_backend, specs);
    let tiers = quality_tiers_for_language_and_hardware(lang, use_gpu);
    let eff_specs = if use_gpu {
        specs
    } else {
        HardwareSpecs {
            gpu_vram_mb: 0,
            ..specs
        }
    };
    let recommended = recommend_model_for_specs(eff_specs, lang);

    let options: Vec<QualityOption> = tiers
        .iter()
        .map(|&(key, tier_name, _)| {
            let is_cached = cached_keys.contains(&key);
            let is_downloading = downloading_key == Some(key) && !is_cached;
            let hw_warn = speech_model_suitability_warning(key, lang, eff_specs, use_gpu);
            QualityOption {
                label: tier_name.into(),
                model_name: model_short_name(key).into(),
                is_recommended: key == recommended,
                is_cached,
                is_downloading,
                hardware_warning: hw_warn.into(),
            }
        })
        .collect();

    // If a tier for this language is actively downloading, reflect that tier in the dropdown so
    // clicking an un-downloaded tier stays selected while showing inline progress + Cancel.
    let active_tier_download = downloading_key
        .and_then(|dk| tiers.iter().position(|(k, _, _)| *k == dk).map(|pos| (pos, dk)));
    let active_tier_error = error_key
        .and_then(|ek| tiers.iter().position(|(k, _, _)| *k == ek).map(|pos| (pos, ek)));

    let (current_index, shown_key) = if let Some((pos, dk)) = active_tier_download {
        (pos as i32, dk)
    } else if let Some((pos, ek)) = active_tier_error {
        (pos as i32, ek)
    } else {
        let idx = quality_tier_index_for_model_and_hardware(lang, selected_key, use_gpu);
        (idx, tiers[idx as usize].0)
    };

    let is_downloading = active_tier_download.is_some();
    let has_error = !is_downloading && active_tier_error.is_some();

    let detail_text = if is_downloading {
        let name = model_short_name(shown_key);
        if download_detail.trim().is_empty() {
            format!("Downloading {name}…")
        } else {
            format!("{name} · {download_detail}")
        }
    } else if has_error {
        format!(
            "Couldn't download {}. Pick again to retry",
            model_short_name(shown_key)
        )
    } else if loading_key == Some(selected_key) {
        format!("Loading {}…", model_short_name(selected_key))
    } else {
        // Model name is already shown inline inside the Quality dropdown (`Best · Distil Large v3`).
        String::new()
    };

    let warning_text = speech_model_suitability_warning(shown_key, lang, eff_specs, use_gpu);

    QualityPickerState {
        options,
        current_index,
        detail_text,
        warning_text,
        is_downloading,
        download_progress: if is_downloading {
            download_progress.clamp(0.0, 1.0)
        } else {
            0.0
        },
        has_error,
    }
}

/// Build the General tab Quality dropdown items (using Auto engine backend).
#[allow(clippy::too_many_arguments)]
#[must_use]
pub fn build_quality_picker_state(
    lang: &str,
    selected_key: &str,
    cached_keys: &[&str],
    downloading_key: Option<&str>,
    loading_key: Option<&str>,
    download_progress: f32,
    download_detail: &str,
    error_key: Option<&str>,
    specs: HardwareSpecs,
) -> QualityPickerState {
    build_quality_picker_state_for_engine(
        lang,
        selected_key,
        cached_keys,
        downloading_key,
        loading_key,
        download_progress,
        download_detail,
        error_key,
        specs,
        "auto",
    )
}

/// Sync the General tab Quality dropdown & inline download status on `DashboardWindow`
/// for an explicit engine backend (`"auto"`, `"vulkan"`, or `"cpu"`).
#[allow(clippy::too_many_arguments)]
pub fn sync_quality_picker_to_window_for_engine(
    window: &DashboardWindow,
    lang: &str,
    selected_key: &str,
    cached_keys: &[&str],
    downloading_key: Option<&str>,
    loading_key: Option<&str>,
    download_progress: f32,
    download_detail: &str,
    error_key: Option<&str>,
    specs: HardwareSpecs,
    engine_backend: &str,
) {
    let q = build_quality_picker_state_for_engine(
        lang,
        selected_key,
        cached_keys,
        downloading_key,
        loading_key,
        download_progress,
        download_detail,
        error_key,
        specs,
        engine_backend,
    );
    window.set_quality_options(ModelRc::new(VecModel::from(q.options)));
    window.set_quality_index(q.current_index);
    window.set_quality_detail(q.detail_text.into());
    window.set_quality_warning(q.warning_text.into());
    window.set_quality_downloading(q.is_downloading);
    window.set_quality_download_progress(q.download_progress);
    window.set_quality_has_error(q.has_error);
}

/// Sync the General tab Quality dropdown & inline download status on `DashboardWindow` (Auto engine).
#[allow(clippy::too_many_arguments)]
pub fn sync_quality_picker_to_window(
    window: &DashboardWindow,
    lang: &str,
    selected_key: &str,
    cached_keys: &[&str],
    downloading_key: Option<&str>,
    loading_key: Option<&str>,
    download_progress: f32,
    download_detail: &str,
    error_key: Option<&str>,
    specs: HardwareSpecs,
) {
    sync_quality_picker_to_window_for_engine(
        window,
        lang,
        selected_key,
        cached_keys,
        downloading_key,
        loading_key,
        download_progress,
        download_detail,
        error_key,
        specs,
        "auto",
    );
}

/// Extract the short display name from a model's full label (e.g. `"Distil Large v3"`).
pub fn model_short_name(model_key: &str) -> String {
    model_info(model_key)
        .map(|m| m.label.split(" (").next().unwrap_or(m.label).to_owned())
        .unwrap_or_else(|| model_key.to_owned())
}

/// Format a model size in megabytes as `"1.5 GB"` or `"330 MB"`.
pub fn model_size_label(size_mb: u64) -> String {
    if size_mb >= 1000 {
        format!("{:.1} GB", size_mb as f64 / 1000.0)
    } else {
        format!("{size_mb} MB")
    }
}

/// Hardware summary banner text for the Models tab, reflecting real probed PC specs.
pub fn hardware_summary_for_specs(specs: HardwareSpecs, gpu_name: Option<&str>) -> String {
    let vram_gb = (specs.gpu_vram_mb as f64) / 1024.0;
    let ram_str = if let Some(total_mb) = specs.total_ram_mb {
        format!(" · {:.0} GB RAM", (total_mb as f64) / 1024.0)
    } else if let Some(avail_mb) = specs.available_ram_mb {
        format!(" · {:.0} GB RAM available", (avail_mb as f64) / 1024.0)
    } else {
        String::new()
    };
    let gpu_label = gpu_name
        .map(str::trim)
        .filter(|n| !n.is_empty())
        .unwrap_or("Graphics card");

    match specs.tier() {
        HardwareTier::GpuHigh => format!(
            "Detected: {gpu_label} ({vram_gb:.0} GB VRAM). Full GPU models run fast on this PC."
        ),
        HardwareTier::GpuMid => format!(
            "Detected: {gpu_label} ({vram_gb:.1} GB VRAM). Balanced quantized GPU models fit best here."
        ),
        HardwareTier::GpuEntry => format!(
            "Detected: {gpu_label} ({vram_gb:.1} GB VRAM). Compact quantized models fit best here."
        ),
        HardwareTier::CpuFast => {
            let simd = if specs.cpu_fast_simd { " · fast SIMD" } else { "" };
            format!(
                "Detected: {} CPU threads{simd}{ram_str}. English Turbo & European Turbo run fastest here.",
                specs.cpu_threads
            )
        }
        HardwareTier::CpuLight => format!(
            "Detected: {} CPU threads{ram_str}. English Light or Global Mini is recommended for smooth dictation.",
            specs.cpu_threads
        ),
    }
}

/// Hardware summary banner text for the Models tab (coarse [`HardwareClass`] wrapper).
pub fn hardware_summary_text(hw: HardwareClass) -> String {
    match hw {
        HardwareClass::Gpu => "On this PC, speech models run on your graphics card.".to_owned(),
        HardwareClass::Cpu => {
            "On this PC, speech models run on the processor. English Turbo and European Turbo are much faster here."
                .to_owned()
        }
    }
}

/// Human-readable underlying open-source model name and runtime format shown inside the
/// expandable "Model details" drawer on each Speech and Proofread card.
pub fn model_source_label(model_key: &str) -> &str {
    match model_key {
        "medium.en" => "OpenAI Whisper Medium English (24-layer FP16 · whisper.cpp)",
        "large-v3-turbo-q5" => "OpenAI Whisper Large v3 Turbo (5-bit quantized · whisper.cpp)",
        "large-v3-turbo" => "OpenAI Whisper Large v3 Turbo (FP16 full precision · whisper.cpp)",
        "large-v3" => "OpenAI Whisper Large v3 (32-layer FP16 · whisper.cpp)",
        "parakeet-110m-en" => "NVIDIA Parakeet TDT 110M (INT8 ONNX · sherpa-onnx)",
        "parakeet-tdt-v2" => "NVIDIA Parakeet TDT 0.6B v2 (INT8 ONNX · sherpa-onnx)",
        "parakeet-tdt-v3" => "NVIDIA Parakeet TDT 0.6B v3 (INT8 ONNX · sherpa-onnx)",
        "moonshine-base.en" => "Useful Sensors Moonshine Base EN (INT8 ONNX · sherpa-onnx)",
        "small-q5" => "OpenAI Whisper Small (5-bit quantized · whisper.cpp)",
        "small.en-q5" => "OpenAI Whisper Small English (5-bit quantized · whisper.cpp)",
        "canary-1b-v2" => "NVIDIA Canary-1B-v2 (INT8 ONNX · sherpa-onnx)",
        "cohere-transcribe-2.0-nano" => "Cohere Transcribe 2.0 Nano (INT8 ONNX · sherpa-onnx)",
        "kb-whisper-large-sv-q5" => "KBLab Whisper Large Swedish (5-bit quantized · whisper.cpp)",
        "nb-whisper-large-no-q5" => "NbAiLab Whisper Large Norwegian (5-bit quantized · whisper.cpp)",
        "buzzasr-macedonian-q5" => "BuzzASR Macedonian Whisper Large (5-bit quantized · whisper.cpp)",
        "cminja-serbian-q5" => "Whisper Medium Serbian (5-bit quantized · whisper.cpp)",
        "arabic-fastconformer" => "NVIDIA FastConformer Arabic (INT8 ONNX · sherpa-onnx)",
        "indicconformer-hi" => "AI4Bharat IndicConformer Hindi (INT8 ONNX · sherpa-onnx)",
        "reazonspeech-ja" => "ReazonSpeech Zipformer Japanese (INT8 ONNX · sherpa-onnx)",
        "qwen3-1.7b" => "Qwen3 1.7B (GGUF Q4_K_M · llama.cpp)",
        "qwen3-4b" => "Qwen3 4B (GGUF Q4_K_M · llama.cpp)",
        "qwen2.5-1.5b" => "Qwen2.5 1.5B Instruct (GGUF Q4_K_M · llama.cpp)",
        "qwen3-0.6b" => "Qwen3 0.6B (GGUF Q4_K_M · llama.cpp)",
        _ => model_key,
    }
}

/// Build Slint `ModelCardItem` rows for all supported Whisper models using real probed PC specs.
#[allow(clippy::too_many_arguments)]
pub fn build_model_cards_for_specs(
    selected_key: &str,
    cached_keys: &[&str],
    downloading_key: Option<&str>,
    loading_key: Option<&str>,
    progress: f32,
    download_detail: &str,
    error_key: Option<&str>,
    specs: HardwareSpecs,
    lang: &str,
) -> Vec<ModelCardItem> {
    let rec_en = recommend_english_model_for_specs(specs);
    let rec_ml = recommend_multilingual_model_for_specs(specs);
    MODELS
        .iter()
        .map(|m| {
            let is_cached = cached_keys.contains(&m.key);
            let is_downloading = downloading_key == Some(m.key) && !is_cached;
            let is_loading = loading_key == Some(m.key) && is_cached && !is_downloading;
            // A model can never appear simultaneously active/selected and still downloading or missing.
            let is_selected = m.key == selected_key && is_cached && !is_downloading;
            let has_error = error_key == Some(m.key) && !is_cached;

            let status_text = if has_error {
                "Failed"
            } else if is_downloading {
                "Downloading…"
            } else if is_loading {
                "Loading…"
            } else if is_selected {
                "Active"
            } else if is_cached {
                "Ready"
            } else {
                "Not downloaded"
            };

            let card_progress = if is_downloading {
                progress.clamp(0.0, 1.0)
            } else if is_cached {
                1.0
            } else {
                0.0
            };

            let (lang_label, lang_tooltip) = model_languages_meta(m.key);
            let quality_tier = model_quality_tier_for_hardware(m.key, specs.gpu_vram_mb > 0);
            let (is_gpu_model, hardware_tooltip) = model_hardware_meta(m.key);
            let size_label = model_size_label(m.size_mb);
            let scope_label = lang_label.clone();
            let detail = size_label.clone();
            let is_recommended = if m.english_only {
                rec_en == Some(m.key)
            } else {
                m.key == rec_ml
            };
            let recommendation = if is_recommended {
                "Recommended for this PC"
            } else {
                ""
            };
            let card_download_detail = if is_downloading { download_detail } else { "" };
            let use_gpu = specs.hardware_class() == HardwareClass::Gpu;
            let hardware_warning = speech_model_suitability_warning(m.key, lang, specs, use_gpu);

            ModelCardItem {
                key: m.key.into(),
                name: model_short_name(m.key).into(),
                detail: detail.into(),
                size_label: size_label.into(),
                scope_label: scope_label.into(),
                lang_label: lang_label.into(),
                lang_tooltip: lang_tooltip.into(),
                tagline: model_tagline(m.key).into(),
                recommendation: recommendation.into(),
                quality_tier: quality_tier.into(),
                is_gpu_model,
                hardware_tooltip: hardware_tooltip.into(),
                hardware_warning: hardware_warning.into(),
                source_model: model_source_label(m.key).into(),
                source_url: m.browse_url().into(),
                is_english_only: m.english_only,
                is_selected,
                is_cached,
                is_downloading,
                is_loading,
                has_error,
                progress: card_progress,
                status_text: status_text.into(),
                download_detail: card_download_detail.into(),
            }
        })
        .collect()
}

/// Build Slint `ModelCardItem` rows for all 4 local AI proofreading models (GPU first, then CPU).
#[allow(clippy::too_many_arguments)]
pub fn build_proofread_model_cards_for_specs(
    selected_key: &str,
    cached_keys: &[&str],
    downloading_key: Option<&str>,
    loading_key: Option<&str>,
    progress: f32,
    download_detail: &str,
    error_key: Option<&str>,
    specs: HardwareSpecs,
) -> Vec<ModelCardItem> {
    let recommended = recommend_proofread_model_for_specs(specs);
    let mut cards: Vec<ModelCardItem> = PROOFREAD_MODELS
        .iter()
        .map(|m| {
            let is_cached = cached_keys.contains(&m.key);
            let is_downloading = downloading_key == Some(m.key) && !is_cached;
            let is_loading = loading_key == Some(m.key) && is_cached && !is_downloading;
            let is_selected = m.key == selected_key && is_cached && !is_downloading;
            let has_error = error_key == Some(m.key) && !is_cached;

            let status_text = if has_error {
                "Failed"
            } else if is_downloading {
                "Downloading…"
            } else if is_loading {
                "Loading…"
            } else if is_selected {
                "Active"
            } else if is_cached {
                "Ready"
            } else {
                "Not downloaded"
            };

            let card_progress = if is_downloading {
                progress.clamp(0.0, 1.0)
            } else if is_cached {
                1.0
            } else {
                0.0
            };

            let size_label = model_size_label(m.size_mb);
            let (lang_label, lang_tooltip) = model_languages_meta(m.key);
            let scope_label = lang_label.clone();
            let detail = size_label.clone();
            let recommendation = if m.key == recommended {
                "Recommended for this PC"
            } else {
                ""
            };
            let card_download_detail = if is_downloading { download_detail } else { "" };
            let use_gpu = specs.gpu_vram_mb > 0;
            let hardware_warning = proofread_model_hardware_warning(m.key, specs, use_gpu);

            ModelCardItem {
                key: m.key.into(),
                name: m.name.into(),
                detail: detail.into(),
                size_label: size_label.into(),
                scope_label: scope_label.into(),
                lang_label: lang_label.into(),
                lang_tooltip: lang_tooltip.into(),
                tagline: m.tagline.into(),
                recommendation: recommendation.into(),
                quality_tier: m.quality_tier.into(),
                is_gpu_model: m.is_gpu_model,
                hardware_tooltip: m.hardware_tooltip.into(),
                hardware_warning: hardware_warning.into(),
                source_model: model_source_label(m.key).into(),
                source_url: m.browse_url.into(),
                is_english_only: false,
                is_selected,
                is_cached,
                is_downloading,
                is_loading,
                has_error,
                progress: card_progress,
                status_text: status_text.into(),
                download_detail: card_download_detail.into(),
            }
        })
        .collect();
    cards.sort_by_key(|c| !c.is_gpu_model);
    cards
}

/// Build Slint `ModelCardItem` rows for all 4 local AI proofreading models (coarse hardware wrapper).
#[allow(clippy::too_many_arguments)]
pub fn build_proofread_model_cards(
    selected_key: &str,
    cached_keys: &[&str],
    downloading_key: Option<&str>,
    loading_key: Option<&str>,
    progress: f32,
    download_detail: &str,
    error_key: Option<&str>,
    hw: HardwareClass,
) -> Vec<ModelCardItem> {
    build_proofread_model_cards_for_specs(
        selected_key,
        cached_keys,
        downloading_key,
        loading_key,
        progress,
        download_detail,
        error_key,
        HardwareSpecs::from_class(hw),
    )
}

/// Build Slint `ModelCardItem` rows for all supported Whisper models.
#[allow(clippy::too_many_arguments)]
pub fn build_model_cards(
    selected_key: &str,
    cached_keys: &[&str],
    downloading_key: Option<&str>,
    loading_key: Option<&str>,
    progress: f32,
    download_detail: &str,
    error_key: Option<&str>,
    hw: HardwareClass,
    lang: &str,
) -> Vec<ModelCardItem> {
    build_model_cards_for_specs(
        selected_key,
        cached_keys,
        downloading_key,
        loading_key,
        progress,
        download_detail,
        error_key,
        HardwareSpecs::from_class(hw),
        lang,
    )
}

/// Split speech model cards into `(gpu_models, cpu_models)`, ordered best-first inside each
/// hardware group (`Large v3 Turbo Q5` first in GPU; fast ONNX models before Q5 fallbacks in CPU).
pub fn split_model_cards(cards: Vec<ModelCardItem>) -> (Vec<ModelCardItem>, Vec<ModelCardItem>) {
    let (mut gpu, mut cpu): (Vec<_>, Vec<_>) = cards.into_iter().partition(|c| c.is_gpu_model);
    let rank = |key: &str| -> usize {
        match key {
            "medium.en" => 0,
            "large-v3-turbo-q5" => 1,
            "large-v3-turbo" => 2,
            "large-v3" => 3,
            "parakeet-110m-en" => 0,
            "parakeet-tdt-v2" => 1,
            "parakeet-tdt-v3" => 2,
            "moonshine-base.en" => 3,
            "small-q5" => 4,
            "small.en-q5" => 5,
            _ => 99,
        }
    };
    gpu.sort_by_key(|c| rank(c.key.as_str()));
    cpu.sort_by_key(|c| rank(c.key.as_str()));
    (gpu, cpu)
}

/// Group filtered speech model cards into up to 4 labeled sections for the chosen grouping mode:
/// - `0`: Hardware (`GPU MODELS` / `CPU MODELS`)
/// - `1`: Language (`GLOBAL · 21 LANGUAGES`, `EUROPEAN · 13 LANGUAGES`, `ENGLISH ONLY`)
/// - `2`: Quality (`BEST`, `BALANCED`, `FAST`, `COMPACT`)
pub fn group_speech_model_cards(
    cards: Vec<ModelCardItem>,
    group_mode: i32,
    prefer_cpu: bool,
) -> Vec<(String, Vec<ModelCardItem>)> {
    let rank = |key: &str| -> usize {
        match key {
            "medium.en" => 0,
            "large-v3-turbo-q5" => 1,
            "large-v3-turbo" => 2,
            "large-v3" => 3,
            "parakeet-tdt-v2" => 4,
            "parakeet-tdt-v3" => 5,
            "moonshine-base.en" => 6,
            "small-q5" => 7,
            "small.en-q5" => 8,
            _ => 99,
        }
    };
    let mut out = Vec::new();
    match group_mode {
        1 => {
            let mut global = Vec::new();
            let mut eu = Vec::new();
            let mut english = Vec::new();
            for c in cards {
                if c.is_english_only {
                    english.push(c);
                } else if c.key.as_str() == "parakeet-tdt-v3" {
                    eu.push(c);
                } else {
                    global.push(c);
                }
            }
            global.sort_by_key(|c| rank(c.key.as_str()));
            eu.sort_by_key(|c| rank(c.key.as_str()));
            english.sort_by_key(|c| rank(c.key.as_str()));
            if !global.is_empty() {
                out.push(("GLOBAL · 21 LANGUAGES".to_owned(), global));
            }
            if !eu.is_empty() {
                out.push(("EUROPEAN · 13 LANGUAGES".to_owned(), eu));
            }
            if !english.is_empty() {
                out.push(("ENGLISH ONLY".to_owned(), english));
            }
        }
        2 => {
            let mut best = Vec::new();
            let mut balanced = Vec::new();
            let mut fast = Vec::new();
            let mut compact = Vec::new();
            for c in cards {
                match c.quality_tier.as_str() {
                    "Best" => best.push(c),
                    "Balanced" => balanced.push(c),
                    "Fast" => fast.push(c),
                    _ => compact.push(c),
                }
            }
            best.sort_by_key(|c| rank(c.key.as_str()));
            balanced.sort_by_key(|c| rank(c.key.as_str()));
            fast.sort_by_key(|c| rank(c.key.as_str()));
            compact.sort_by_key(|c| rank(c.key.as_str()));
            if !best.is_empty() {
                out.push(("BEST".to_owned(), best));
            }
            if !balanced.is_empty() {
                out.push(("BALANCED".to_owned(), balanced));
            }
            if !fast.is_empty() {
                out.push(("FAST".to_owned(), fast));
            }
            if !compact.is_empty() {
                out.push(("COMPACT".to_owned(), compact));
            }
        }
        _ => {
            let (gpu, cpu) = split_model_cards(cards);
            if prefer_cpu {
                if !cpu.is_empty() {
                    out.push(("CPU MODELS".to_owned(), cpu));
                }
                if !gpu.is_empty() {
                    out.push(("GPU MODELS".to_owned(), gpu));
                }
            } else {
                if !gpu.is_empty() {
                    out.push(("GPU MODELS".to_owned(), gpu));
                }
                if !cpu.is_empty() {
                    out.push(("CPU MODELS".to_owned(), cpu));
                }
            }
        }
    }
    out
}

/// Convert a stored speech model key from History into its UX-friendly display name matching the
/// Models tab (with clean fallbacks for legacy model keys from earlier versions).
pub fn history_model_display_name(model_key: &str) -> String {
    let trimmed = model_key.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    if let Some(info) = model_info(trimmed) {
        return info.label.split(" (").next().unwrap_or(info.label).to_owned();
    }
    match trimmed {
        "distil-large-v3" => "Distil Large v3".to_owned(),
        "large-v3" => "Large v3".to_owned(),
        "medium" => "Medium".to_owned(),
        "medium.en" => "Medium English".to_owned(),
        "small" => "Small".to_owned(),
        "small.en" => "Small English".to_owned(),
        "base" | "base-q5" => "Base".to_owned(),
        "base.en" | "base.en-q5" => "Base English".to_owned(),
        "tiny" | "tiny-q5" => "Tiny".to_owned(),
        "tiny.en" | "tiny.en-q5" => "Tiny English".to_owned(),
        other => other.to_owned(),
    }
}

/// Build the History tab's Model filter dropdown options (`"All models"` followed by the unique
/// friendly model names present in `entries`, ordered with current catalog models first).
pub fn build_history_model_filter_options(entries: &[TranscriptEntry]) -> Vec<String> {
    let mut seen = Vec::<String>::new();
    for e in entries {
        let name = history_model_display_name(&e.model);
        if !name.is_empty() && !seen.iter().any(|existing| existing == &name) {
            seen.push(name);
        }
    }
    let catalog_rank = |name: &str| -> usize {
        MODELS
            .iter()
            .position(|m| m.label.split(" (").next().unwrap_or(m.label) == name)
            .unwrap_or(usize::MAX)
    };
    seen.sort_by(|a, b| catalog_rank(a).cmp(&catalog_rank(b)).then_with(|| a.cmp(b)));
    let mut options = Vec::with_capacity(seen.len() + 1);
    options.push("All models".to_owned());
    options.extend(seen);
    options
}

/// Format a Unix epoch timestamp (seconds) as `YYYY-MM-DD HH:MM` in UTC.
pub fn format_timestamp_utc(ts_secs: f64) -> String {
    let secs = if ts_secs.is_finite() && ts_secs >= 0.0 {
        ts_secs.floor() as i64
    } else {
        0
    };
    let days = secs.div_euclid(86_400);
    let rem = secs.rem_euclid(86_400);
    let hour = rem / 3_600;
    let minute = (rem % 3_600) / 60;
    let (year, month, day) = civil_from_days(days);
    format!("{year:04}-{month:02}-{day:02} {hour:02}:{minute:02}")
}

/// Howard Hinnant's civil-from-days algorithm (days since 1970-01-01).
fn civil_from_days(z: i64) -> (i64, u32, u32) {
    let z = z + 719_468;
    let era = if z >= 0 { z } else { z - 146_096 } / 146_097;
    let doe = (z - era * 146_097) as u64;
    let yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365;
    let y = yoe as i64 + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    let year = y + i64::from(m <= 2);
    (year, m as u32, d as u32)
}

/// Strip leading/trailing punctuation for word-level comparison while preserving apostrophes.
fn strip_edge_punct(w: &str) -> &str {
    w.trim_matches(|c: char| !c.is_alphanumeric() && c != '\'')
}

/// Compute a concise human-readable summary of word-level edits made by AI Proofread.
/// Returns `(count_label, changes_summary)` such as `("3 edits", "\"good\" -> \"well\"  ·  \"mates\" -> \"makes\"")`.
#[must_use]
pub fn summarize_proofread_diff(original: &str, proofread: &str) -> (String, String) {
    let orig_words: Vec<&str> = original.split_whitespace().collect();
    let new_words: Vec<&str> = proofread.split_whitespace().collect();
    if orig_words.is_empty() && new_words.is_empty() {
        return (String::new(), String::new());
    }

    const MAX_LCS_WORDS: usize = 320;
    if orig_words.len() > MAX_LCS_WORDS || new_words.len() > MAX_LCS_WORDS {
        let delta = new_words.len() as isize - orig_words.len() as isize;
        let summary = if delta == 0 {
            "Phrasing and punctuation refined across long transcript".to_owned()
        } else if delta < 0 {
            format!("Trimmed {} words and refined phrasing", delta.unsigned_abs())
        } else {
            format!("Expanded by {} words and refined phrasing", delta)
        };
        return ("Edited".to_owned(), summary);
    }

    let n = orig_words.len();
    let m = new_words.len();
    let orig_norm: Vec<String> = orig_words
        .iter()
        .map(|w| strip_edge_punct(w).to_lowercase())
        .collect();
    let new_norm: Vec<String> = new_words
        .iter()
        .map(|w| strip_edge_punct(w).to_lowercase())
        .collect();

    let cols = m + 1;
    let mut dp = vec![0u16; (n + 1) * cols];
    for i in (0..n).rev() {
        for j in (0..m).rev() {
            let val = if orig_norm[i] == new_norm[j] {
                dp[(i + 1) * cols + (j + 1)] + 1
            } else {
                dp[(i + 1) * cols + j].max(dp[i * cols + (j + 1)])
            };
            dp[i * cols + j] = val;
        }
    }

    let mut i = 0usize;
    let mut j = 0usize;
    let mut hunks: Vec<(Vec<&str>, Vec<&str>)> = Vec::new();
    let mut cur_rem: Vec<&str> = Vec::new();
    let mut cur_add: Vec<&str> = Vec::new();

    while i < n || j < m {
        if i < n && j < m && orig_norm[i] == new_norm[j] {
            if !cur_rem.is_empty() || !cur_add.is_empty() {
                hunks.push((std::mem::take(&mut cur_rem), std::mem::take(&mut cur_add)));
            }
            i += 1;
            j += 1;
        } else if i < n && (j == m || dp[(i + 1) * cols + j] >= dp[i * cols + (j + 1)]) {
            cur_rem.push(orig_words[i]);
            i += 1;
        } else {
            cur_add.push(new_words[j]);
            j += 1;
        }
    }
    if !cur_rem.is_empty() || !cur_add.is_empty() {
        hunks.push((cur_rem, cur_add));
    }

    if hunks.is_empty() {
        if original.trim() != proofread.trim() {
            return (
                "Formatting".to_owned(),
                "Punctuation and capitalization refined".to_owned(),
            );
        }
        return (String::new(), String::new());
    }

    let total_edits = hunks.len();
    let count_label = if total_edits == 1 {
        "1 edit".to_owned()
    } else {
        format!("{total_edits} edits")
    };

    const MAX_SHOWN: usize = 6;
    let mut parts: Vec<String> = Vec::with_capacity(total_edits.min(MAX_SHOWN) + 1);
    for (rem, add) in hunks.iter().take(MAX_SHOWN) {
        let rem_str = rem.join(" ");
        let add_str = add.join(" ");
        if rem.is_empty() {
            parts.push(format!("+ \"{add_str}\""));
        } else if add.is_empty() {
            parts.push(format!("- \"{rem_str}\""));
        } else {
            parts.push(format!("\"{rem_str}\" -> \"{add_str}\""));
        }
    }
    if total_edits > MAX_SHOWN {
        parts.push(format!("+{} more", total_edits - MAX_SHOWN));
    }
    (count_label, parts.join("  ·  "))
}

/// Convert `TranscriptEntry` items into Slint `HistoryRowItem` structs (local timezone timestamps).
pub fn build_history_rows(entries: &[TranscriptEntry]) -> Vec<HistoryRowItem> {
    build_history_rows_with_trash_meta(entries, 30, 0.0)
}

/// Convert active or trashed `TranscriptEntry` items into Slint `HistoryRowItem` structs.
pub fn build_history_rows_with_trash_meta(
    entries: &[TranscriptEntry],
    retention_days: i32,
    now_epoch_s: f64,
) -> Vec<HistoryRowItem> {
    entries
        .iter()
        .map(|e| {
            let mut meta_parts = Vec::new();
            let friendly_model = history_model_display_name(&e.model);
            if !friendly_model.is_empty() {
                meta_parts.push(friendly_model);
            }
            if !e.lang.is_empty() {
                let lang_display = supported_language_name(&e.lang)
                    .unwrap_or(e.lang.as_str())
                    .to_owned();
                meta_parts.push(lang_display);
            }
            let trash_expiry_text = match e.deleted_at {
                None => String::new(),
                Some(_) if retention_days <= 0 => "Kept until emptied".to_owned(),
                Some(del_ts) => {
                    let elapsed_days = ((now_epoch_s - del_ts).max(0.0) / 86_400.0).floor() as i32;
                    let left = (retention_days - elapsed_days).max(0);
                    if left <= 0 {
                        "Auto-deletes soon".to_owned()
                    } else if left == 1 {
                        "Auto-deletes in 1 day".to_owned()
                    } else {
                        format!("Auto-deletes in {left} days")
                    }
                }
            };
            let (diff_count_label, diff_summary) = e
                .original_text
                .as_deref()
                .map(|orig| summarize_proofread_diff(orig, &e.text))
                .unwrap_or_default();
            HistoryRowItem {
                ts_key: format!("{:.6}", e.ts).into(),
                timestamp_text: format_timestamp_local(e.ts).into(),
                meta_text: meta_parts.join("  ·  ").into(),
                text: e.text.clone().into(),
                original_text: e.original_text.clone().unwrap_or_default().into(),
                diff_count_label: diff_count_label.into(),
                diff_summary: diff_summary.into(),
                audio_path: e.audio_path.clone().unwrap_or_default().into(),
                source_file: e.source_file.clone().unwrap_or_default().into(),
                paste_failed: e.paste_failed,
                trash_expiry_text: trash_expiry_text.into(),
            }
        })
        .collect()
}

/// Build ordered `HistoryRowItem` rows for the dedicated Transcribe tab (entries produced from
/// audio-file transcription or saved voice recordings), filtered by optional query and sorted
/// either newest-first or oldest-first.
pub fn build_transcribe_rows(
    entries: &[TranscriptEntry],
    query: &str,
    oldest_first: bool,
) -> Vec<HistoryRowItem> {
    let q = query.trim().to_ascii_lowercase();
    let mut filtered: Vec<TranscriptEntry> = entries
        .iter()
        .filter(|e| e.source_file.is_some() || e.audio_path.is_some())
        .filter(|e| {
            if q.is_empty() {
                return true;
            }
            let src_match = e
                .source_file
                .as_deref()
                .is_some_and(|s| s.to_ascii_lowercase().contains(&q));
            let orig_match = e
                .original_text
                .as_deref()
                .is_some_and(|o| o.to_ascii_lowercase().contains(&q));
            src_match
                || orig_match
                || e.text.to_ascii_lowercase().contains(&q)
                || history_model_display_name(&e.model)
                    .to_ascii_lowercase()
                    .contains(&q)
                || format_timestamp_local(e.ts).to_ascii_lowercase().contains(&q)
        })
        .cloned()
        .collect();
    if oldest_first {
        filtered.sort_by(|a, b| a.ts.total_cmp(&b.ts));
    } else {
        filtered.sort_by(|a, b| b.ts.total_cmp(&a.ts));
    }
    build_history_rows(&filtered)
}

/// Filter transcript entries by search query (text, model name, or timestamp), period index,
/// and optional friendly model filter label (`""` or `"All models"` matches every model).
pub fn filter_history_entries_with_model(
    entries: &[TranscriptEntry],
    query: &str,
    period_index: i32,
    model_filter: &str,
    now_epoch_s: f64,
) -> Vec<TranscriptEntry> {
    let q = query.trim().to_lowercase();
    let model_want = model_filter.trim();
    let filter_by_model = !model_want.is_empty() && !model_want.eq_ignore_ascii_case("All models");
    let now_day = local_day_ordinal(now_epoch_s);

    entries
        .iter()
        .filter(|e| {
            let entry_day = local_day_ordinal(e.ts);
            let day_delta = now_day - entry_day;
            let period_ok = match period_index {
                1 => day_delta == 0,
                2 => day_delta == 1,
                3 => (0..=6).contains(&day_delta),
                4 => (0..=29).contains(&day_delta),
                _ => true,
            };
            if !period_ok {
                return false;
            }
            if filter_by_model {
                let friendly = history_model_display_name(&e.model);
                if !friendly.eq_ignore_ascii_case(model_want)
                    && !e.model.eq_ignore_ascii_case(model_want)
                {
                    return false;
                }
            }
            if q.is_empty() {
                return true;
            }
            e.text.to_lowercase().contains(&q)
                || e.original_text
                    .as_deref()
                    .is_some_and(|orig| orig.to_lowercase().contains(&q))
                || history_model_display_name(&e.model).to_lowercase().contains(&q)
                || format_timestamp_local(e.ts).to_lowercase().contains(&q)
                || format_timestamp_utc(e.ts).to_lowercase().contains(&q)
        })
        .cloned()
        .collect()
}

/// Filter transcript entries by search query (text or `YYYY-MM-DD HH:MM` stamp) and period index:
/// `0` = All time, `1` = Today, `2` = Yesterday, `3` = Last 7 days, `4` = Last 30 days.
pub fn filter_history_entries(
    entries: &[TranscriptEntry],
    query: &str,
    period_index: i32,
    now_epoch_s: f64,
) -> Vec<TranscriptEntry> {
    filter_history_entries_with_model(entries, query, period_index, "", now_epoch_s)
}

/// Format a stored hotkey string (e.g. `"alt+q"`) into display form (`"Alt + Q"`).
pub fn format_hotkey_display(hotkey: &str) -> String {
    hotkey
        .split('+')
        .map(str::trim)
        .filter(|part| !part.is_empty())
        .map(|part| match part.to_ascii_lowercase().as_str() {
            "ctrl" | "control" => "Ctrl".to_owned(),
            "alt" => "Alt".to_owned(),
            "shift" => "Shift".to_owned(),
            "win" | "super" | "meta" | "cmd" => "Win".to_owned(),
            "space" => "Space".to_owned(),
            "esc" | "escape" => "Esc".to_owned(),
            other => {
                let mut chars = other.chars();
                match chars.next() {
                    Some(first) => {
                        let mut out = first.to_uppercase().to_string();
                        out.push_str(chars.as_str());
                        out
                    }
                    None => String::new(),
                }
            }
        })
        .collect::<Vec<_>>()
        .join(" + ")
}

/// Return the warning text when the active speech model is incompatible with or weak on `language`.
pub fn language_warning_text_for_specs(
    language: &str,
    model_size: &str,
    specs: HardwareSpecs,
) -> String {
    if language != "en" && is_english_only_model(model_size) {
        let lang_name = supported_language_name(language).unwrap_or(language);
        let rec = recommend_model_for_specs(specs, language);
        let rec_label = model_short_name(rec);
        return format!(
            "The current speech model only understands English. For {lang_name}, choose {rec_label} in Eqho → Models."
        );
    }
    speech_model_language_warning(model_size, language)
}

/// Return the warning text when a non-English language is paired with an English-only model.
pub fn language_warning_text(language: &str, model_size: &str, hw: HardwareClass) -> String {
    language_warning_text_for_specs(language, model_size, HardwareSpecs::from_class(hw))
}

/// Status summary title for tray tooltip / window status.
pub fn status_summary_title(is_dictating: bool, hotkey: &str) -> String {
    let hk = format_hotkey_display(hotkey);
    if is_dictating {
        format!("Listening… (press {hk} to stop)")
    } else {
        format!("Ready · press {hk} to dictate")
    }
}

/// Parse `spoken => written` lines into a sorted replacement map.
pub fn parse_replacements_text(raw: &str) -> BTreeMap<String, String> {
    let mut rules = BTreeMap::new();
    for line in raw.lines() {
        if let Some((src, dst)) = line.split_once("=>") {
            let src = src.trim();
            let dst = dst.trim();
            if !src.is_empty() {
                rules.insert(src.to_owned(), dst.to_owned());
            }
        }
    }
    rules
}

/// Format replacement rules as `spoken => written` lines.
pub fn format_replacements_text(map: &BTreeMap<String, String>) -> String {
    map.iter()
        .map(|(k, v)| format!("{k} => {v}"))
        .collect::<Vec<_>>()
        .join("\n")
}

/// Parse `app.exe = typing` (or `= clipboard`) lines into a sorted paste-rules map.
pub fn parse_paste_rules_text(raw: &str) -> BTreeMap<String, String> {
    let mut rules = BTreeMap::new();
    for line in raw.lines() {
        if let Some((app, mode)) = line.split_once('=') {
            let app = app.trim().to_ascii_lowercase();
            let mode = mode.trim().to_ascii_lowercase();
            if !app.is_empty() && (mode == "typing" || mode == "clipboard") {
                rules.insert(app, mode);
            }
        }
    }
    rules
}

/// Format per-app paste rules as `app.exe = mode` lines.
pub fn format_paste_rules_text(map: &BTreeMap<String, String>) -> String {
    map.iter()
        .map(|(k, v)| format!("{k} = {v}"))
        .collect::<Vec<_>>()
        .join("\n")
}

/// Display names for all 21 verified languages in tier order.
pub fn language_display_names() -> Vec<String> {
    LANGUAGE_TIERS
        .iter()
        .map(|e| e.name.to_owned())
        .collect()
}

/// Ordered 21 verified languages with user-starred `favorites` pinned to the top (in favorite
/// order), followed by remaining languages in canonical tier order.
pub fn ordered_languages_with_favorites(
    favorites: &[String],
) -> Vec<&'static eqho_core::settings::LanguageEntry> {
    let mut fav_codes: Vec<String> = Vec::with_capacity(favorites.len());
    for raw in favorites {
        let code = raw.trim().to_ascii_lowercase();
        if !code.is_empty() && !fav_codes.contains(&code) {
            fav_codes.push(code);
        }
    }
    if fav_codes.is_empty() {
        return LANGUAGE_TIERS.iter().collect();
    }
    let mut out = Vec::with_capacity(LANGUAGE_TIERS.len());
    for fav in &fav_codes {
        if let Some(entry) = LANGUAGE_TIERS
            .iter()
            .find(|e| e.code.eq_ignore_ascii_case(fav))
        {
            out.push(entry);
        }
    }
    for entry in LANGUAGE_TIERS {
        if !fav_codes.iter().any(|f| entry.code.eq_ignore_ascii_case(f)) {
            out.push(entry);
        }
    }
    out
}

/// Canonical speech model order for the Transcribe tab Model selector dropdown.
pub const TRANSCRIBE_MODEL_KEYS: [&str; 10] = [
    "medium.en",
    "large-v3",
    "large-v3-turbo-q5",
    "large-v3-turbo",
    "parakeet-tdt-v2",
    "parakeet-110m-en",
    "parakeet-tdt-v3",
    "moonshine-base.en",
    "small.en-q5",
    "small-q5",
];

/// Resolve the clean 2-tier (`Light` / `High quality`) quality options for the Audio tab given
/// the selected audio language (`"auto"` or any of the 32 curated codes) and GPU/CPU mode.
#[must_use]
pub fn transcribe_quality_options(
    lang_code: &str,
    use_gpu: bool,
) -> Vec<crate::language_tab::DesktopQualityOption> {
    if lang_code.trim().eq_ignore_ascii_case("auto") {
        let specs: &[(&str, crate::language_tab::DictationQuality, &str)] = if use_gpu {
            &[
                (
                    "large-v3-turbo-q5",
                    crate::language_tab::DictationQuality::Light,
                    "Fast everyday",
                ),
                (
                    "large-v3",
                    crate::language_tab::DictationQuality::High,
                    "Most accurate",
                ),
            ]
        } else {
            &[
                (
                    "small-q5",
                    crate::language_tab::DictationQuality::Light,
                    "Small download",
                ),
                (
                    "large-v3-turbo-q5",
                    crate::language_tab::DictationQuality::High,
                    "Most accurate",
                ),
            ]
        };
        return specs
            .iter()
            .map(|&(model_key, quality, description)| {
                let size_mb = model_info(model_key).map(|m| m.size_mb).unwrap_or(0);
                crate::language_tab::DesktopQualityOption {
                    quality,
                    model_key,
                    description,
                    size_mb,
                }
            })
            .collect();
    }
    crate::language_tab::quality_options_for_language_and_hardware(lang_code, use_gpu)
}

/// Build clean `Light` / `High quality` dropdown labels for the Audio tab given the selected
/// language, hardware mode, and cached model keys (never raw model names like `"Flash Euro"`).
#[must_use]
pub fn build_transcribe_model_options_for_language(
    lang_code: &str,
    use_gpu: bool,
    cached_keys: &[&str],
) -> Vec<String> {
    transcribe_quality_options(lang_code, use_gpu)
        .into_iter()
        .map(|opt| {
            let title = opt.quality.title();
            if cached_keys.contains(&opt.model_key) {
                title.to_owned()
            } else {
                format!("{title} (Download)")
            }
        })
        .collect()
}

/// Resolve the active Quality dropdown index (`0` = Light or single card, `1` = High quality)
/// for the Audio tab.
#[must_use]
pub fn transcribe_model_index_for_language(
    lang_code: &str,
    use_gpu: bool,
    stored_quality: &str,
    active_model_key: &str,
) -> i32 {
    let opts = transcribe_quality_options(lang_code, use_gpu);
    if opts.is_empty() {
        return 0;
    }
    if let Some(pos) = opts.iter().position(|o| o.model_key == active_model_key) {
        return pos as i32;
    }
    if let Some(q) = crate::language_tab::DictationQuality::parse(stored_quality)
        && let Some(pos) = opts.iter().position(|o| o.quality == q)
    {
        return pos as i32;
    }
    (opts.len() - 1) as i32
}

/// Resolve the underlying speech model key from the Audio tab Quality dropdown index.
#[must_use]
pub fn transcribe_model_key_for_language(
    lang_code: &str,
    use_gpu: bool,
    quality_idx: i32,
) -> &'static str {
    let opts = transcribe_quality_options(lang_code, use_gpu);
    let idx = (quality_idx.max(0) as usize).min(opts.len().saturating_sub(1));
    opts.get(idx).map(|o| o.model_key).unwrap_or("large-v3-turbo-q5")
}

/// Default Audio tab Language dropdown index matching the user's active dictation language
/// (`"Auto-detect"` remains available at index `0`).
#[must_use]
pub fn default_transcribe_language_index_for_lang(active_lang: &str, favorites: &[String]) -> i32 {
    let norm = active_lang.trim().to_ascii_lowercase();
    if norm.is_empty() || norm == "auto" {
        return 0;
    }
    language_index_for_code_with_favorites(&norm, favorites) + 1
}

/// Calm inline note shown on the Audio tab only when the chosen Quality tier is not downloaded yet.
#[must_use]
pub fn transcribe_language_hint_for_quality(
    lang_code: &str,
    use_gpu: bool,
    quality_idx: i32,
    cached_keys: &[&str],
) -> String {
    let opts = transcribe_quality_options(lang_code, use_gpu);
    let idx = (quality_idx.max(0) as usize).min(opts.len().saturating_sub(1));
    let Some(opt) = opts.get(idx) else {
        return String::new();
    };
    if cached_keys.contains(&opt.model_key) {
        return String::new();
    }
    let size = model_size_label(opt.size_mb);
    format!(
        "{} ({size}) isn't downloaded yet. Pick it from the Quality menu or Language tab to download.",
        opt.quality.title()
    )
}

/// Build dropdown labels for the Transcribe tab Speech Model picker, appending `(Download)` only
/// on models not yet downloaded locally.
#[must_use]
pub fn build_transcribe_model_options(cached_keys: &[&str]) -> Vec<String> {
    TRANSCRIBE_MODEL_KEYS
        .iter()
        .map(|&key| {
            let name = model_short_name(key);
            if cached_keys.contains(&key) {
                name
            } else {
                format!("{name} (Download)")
            }
        })
        .collect()
}

/// Map a speech `model_key` to its index in [`TRANSCRIBE_MODEL_KEYS`].
#[must_use]
pub fn transcribe_model_index_for_key(model_key: &str) -> i32 {
    TRANSCRIBE_MODEL_KEYS
        .iter()
        .position(|&k| k == model_key)
        .unwrap_or(0) as i32
}

/// Resolve a speech model key from the Transcribe tab Model dropdown index.
#[must_use]
pub fn transcribe_model_key_for_index(idx: i32) -> &'static str {
    TRANSCRIBE_MODEL_KEYS
        .get(idx.max(0) as usize)
        .copied()
        .unwrap_or("medium.en")
}

/// Build dropdown labels for the Transcribe tab Language picker (`"Auto-detect"` at index `0`,
/// followed by all 21 curated languages with favorites pinned at the top).
#[must_use]
pub fn build_transcribe_language_options(favorites: &[String]) -> Vec<String> {
    let mut out = Vec::with_capacity(LANGUAGE_TIERS.len() + 1);
    out.push("Auto-detect".to_owned());
    for entry in ordered_languages_with_favorites(favorites) {
        out.push(entry.name.to_owned());
    }
    out
}

/// Default Transcribe Language dropdown index for a given speech model and favorites:
/// English-only models automatically select `"English"`, while multilingual models default to
/// index `0` (`"Auto-detect"`).
#[must_use]
pub fn default_transcribe_language_index(model_key: &str, favorites: &[String]) -> i32 {
    if is_english_only_model(model_key) {
        language_index_for_code_with_favorites("en", favorites) + 1
    } else {
        0
    }
}

/// Resolve the Transcribe language code from dropdown index (`0` -> `"auto"`).
#[must_use]
pub fn transcribe_language_code_for_index(idx: i32, favorites: &[String]) -> &'static str {
    if idx <= 0 {
        "auto"
    } else {
        language_code_for_index_with_favorites(idx - 1, favorites)
    }
}

/// Helpful one-line note when Auto-detect or a non-English language is selected on an English-only model.
#[must_use]
pub fn transcribe_language_hint(model_key: &str, lang_code: &str) -> String {
    if !is_english_only_model(model_key) {
        if model_key == "parakeet-tdt-v3"
            && lang_code != "auto"
            && !is_parakeet_v3_language(lang_code)
        {
            let name = supported_language_name(lang_code).unwrap_or(lang_code);
            return format!(
                "European Turbo supports 16 European languages (not {name}). Pick Global Ultra or Global Balanced."
            );
        }
        return String::new();
    }
    let model_name = model_short_name(model_key);
    if lang_code.eq_ignore_ascii_case("auto") {
        format!(
            "{model_name} is English-only. Pick Global Ultra or Global Balanced to auto-detect all 32 languages."
        )
    } else if !lang_code.eq_ignore_ascii_case("en") {
        let name = supported_language_name(lang_code).unwrap_or(lang_code);
        format!(
            "{model_name} only transcribes English (not {name}). Pick Global Ultra or Global Balanced."
        )
    } else {
        String::new()
    }
}

/// Build Slint `LanguageOption` rows (clean text-only) for all 21 verified languages,
/// with starred `favorites` pinned at the top.
pub fn build_language_options_with_favorites(favorites: &[String]) -> Vec<LanguageOption> {
    ordered_languages_with_favorites(favorites)
        .into_iter()
        .map(|e| {
            let is_favorite = favorites
                .iter()
                .any(|f| f.trim().eq_ignore_ascii_case(e.code));
            LanguageOption {
                code: e.code.into(),
                label: e.name.into(),
                flag: slint::Image::default(),
                is_favorite,
            }
        })
        .collect()
}

/// Build Slint `LanguageOption` rows (clean text-only) for all 21 verified languages.
pub fn build_language_options() -> Vec<LanguageOption> {
    build_language_options_with_favorites(&[])
}

/// Moment of the onboarding demo shown as a still picture: speaking, with every word visible.
pub const ONBOARDING_DEMO_STILL_MS: f32 = 5400.0;

/// 64 frames (4.2 s at the demo's 66 ms per frame) of the real pill at twice its shown size.
pub fn onboarding_pill_frames(light_mix: f32) -> Vec<slint::SharedPixelBuffer<slint::Rgba8Pixel>> {
    const WIDTH: u32 = 232;
    const HEIGHT: u32 = 56;
    (0..64)
        .map(|frame| {
            let t = frame as f32 * 0.066;
            // Rises and falls like speech instead of holding one level.
            let loud = 0.55 + 0.25 * (t * 5.1).sin() * (t * 1.7).cos();
            let voice = Some((loud, 0.5, t * 2.2));
            let mut pixels = eqho_core::pillfx::render_premul_bgra(
                WIDTH, HEIGHT, t, loud, light_mix, 1.0, voice,
            );
            for px in pixels.chunks_exact_mut(4) {
                px.swap(0, 2);
            }
            slint::SharedPixelBuffer::clone_from_slice(&pixels, WIDTH, HEIGHT)
        })
        .collect()
}

/// Hugging Face `blob/main/...` page for a model, shown as "About this model" in onboarding.
pub fn onboarding_model_url(model_key: &str) -> String {
    model_info(model_key)
        .map(eqho_core::modelstore::ModelInfo::browse_url)
        .unwrap_or_default()
}

/// Build curated `Light` / `High quality` model choices for Onboarding Step 4 tailored to
/// all 32 supported languages & real PC specs.
pub fn build_onboarding_model_options_for_specs(
    specs: HardwareSpecs,
    lang: &str,
    selected_key: &str,
    cached_keys: &[&str],
) -> Vec<OnboardingModelOption> {
    let use_gpu = specs.hardware_class() == HardwareClass::Gpu;
    let opts = crate::language_tab::quality_options_for_language_and_hardware(lang, use_gpu);
    let recommended = crate::language_tab::chosen_speech_option(lang, "", "", specs, use_gpu)
        .map(|o| o.model_key)
        .unwrap_or_else(|| recommend_model_for_specs(specs, lang));

    let active_key = if opts.iter().any(|o| o.model_key == selected_key) {
        selected_key
    } else {
        recommended
    };

    opts.iter()
        .filter_map(|opt| {
            let info = model_info(opt.model_key)?;
            let hw_warn = speech_model_suitability_warning(info.key, lang, specs, use_gpu);
            Some(OnboardingModelOption {
                key: info.key.into(),
                name: opt.quality.title().into(),
                size_label: model_size_label(info.size_mb).into(),
                tagline: match (opt.quality, opt.description) {
                    (crate::language_tab::DictationQuality::High, _) if use_gpu => {
                        "Most accurate. Uses your graphics card."
                    }
                    (crate::language_tab::DictationQuality::High, _) => {
                        "Most accurate, but a little slower."
                    }
                    (_, "Fast and small" | "Small download") => {
                        "Fast and small. Runs well on any computer."
                    }
                    (_, "Fast and accurate") => "Fast and accurate.",
                    _ => "Fast for everyday use.",
                }
                .into(),
                browse_url: info.browse_url().into(),
                is_recommended: info.key == recommended,
                is_selected: info.key == active_key,
                is_cached: cached_keys.contains(&info.key),
                hardware_warning: hw_warn.into(),
            })
        })
        .collect()
}

/// Build 4 curated light-to-heavy model choices for Onboarding Step 4 tailored to language & hardware.
pub fn build_onboarding_model_options(
    hw: HardwareClass,
    lang: &str,
    selected_key: &str,
    cached_keys: &[&str],
) -> Vec<OnboardingModelOption> {
    build_onboarding_model_options_for_specs(
        HardwareSpecs::from_class(hw),
        lang,
        selected_key,
        cached_keys,
    )
}

/// Find the dropdown index for a language code given favorite ordering (defaults to `0`).
pub fn language_index_for_code_with_favorites(code: &str, favorites: &[String]) -> i32 {
    ordered_languages_with_favorites(favorites)
        .iter()
        .position(|e| e.code.eq_ignore_ascii_case(code))
        .unwrap_or(0) as i32
}

/// Resolve a language code from a dropdown index given favorite ordering (defaults to `"en"`).
pub fn language_code_for_index_with_favorites(idx: i32, favorites: &[String]) -> &'static str {
    ordered_languages_with_favorites(favorites)
        .get(idx.max(0) as usize)
        .map(|e| e.code)
        .unwrap_or("en")
}

/// Find the dropdown index for a language code (defaults to `0` = English).
pub fn language_index_for_code(code: &str) -> i32 {
    language_index_for_code_with_favorites(code, &[])
}

/// Resolve a language code from a dropdown index (defaults to `"en"`).
pub fn language_code_for_index(idx: i32) -> &'static str {
    language_code_for_index_with_favorites(idx, &[])
}

pub fn overlay_position_index(pos: &str) -> i32 {
    OVERLAY_POSITIONS
        .iter()
        .position(|&p| p == pos)
        .unwrap_or(0) as i32
}

pub fn overlay_position_key(idx: i32) -> &'static str {
    OVERLAY_POSITIONS
        .get(idx.max(0) as usize)
        .copied()
        .unwrap_or("bottom-center")
}

pub fn overlay_monitor_index(monitor: &str) -> i32 {
    OVERLAY_MONITORS
        .iter()
        .position(|&m| m == monitor)
        .unwrap_or(0) as i32
}

pub fn overlay_monitor_key(idx: i32) -> &'static str {
    OVERLAY_MONITORS
        .get(idx.max(0) as usize)
        .copied()
        .unwrap_or("active")
}

pub fn overlay_font_family_index(family: &str) -> i32 {
    let norm = normalize_overlay_font_family(family);
    OVERLAY_FONT_FAMILIES
        .iter()
        .position(|&f| f == norm)
        .unwrap_or(0) as i32
}

pub fn overlay_font_family_key(idx: i32) -> &'static str {
    OVERLAY_FONT_FAMILIES
        .get(idx.max(0) as usize)
        .copied()
        .unwrap_or("segoe")
}

pub fn overlay_font_style_index(style: &str) -> i32 {
    let norm = normalize_overlay_font_style(style);
    OVERLAY_FONT_STYLES
        .iter()
        .position(|&s| s == norm)
        .unwrap_or(0) as i32
}

pub fn overlay_font_style_key(idx: i32) -> &'static str {
    OVERLAY_FONT_STYLES
        .get(idx.max(0) as usize)
        .copied()
        .unwrap_or("regular")
}

/// Map `Settings::overlay_subtitle_style` to the 3-segment UI tab index (`0` = Outline,
/// `1` = Caption Box, `2` = Drop Shadow) or `-1` when Subtitle Style is inactive (`"none"`).
#[must_use]
pub fn overlay_subtitle_style_index(style: &str) -> i32 {
    match normalize_overlay_subtitle_style(style) {
        "outline" => 0,
        "box" => 1,
        "shadow" => 2,
        _ => -1,
    }
}

/// Map the 3-segment Subtitle Style tab index back to a `Settings::overlay_subtitle_style` key.
#[must_use]
pub fn overlay_subtitle_style_key(idx: i32) -> &'static str {
    match idx {
        0 => "outline",
        1 => "box",
        2 => "shadow",
        _ => "none",
    }
}

fn overlay_visual_matches(settings: &Settings, preset: &OverlayPreset) -> bool {
    let s_sub = normalize_overlay_subtitle_style(&settings.overlay_subtitle_style);
    let p_sub = normalize_overlay_subtitle_style(&preset.overlay_subtitle_style);
    let subtitle_ok = if p_sub == "none" {
        s_sub == "none"
    } else {
        s_sub != "none"
    };
    (settings.overlay_pill_scale - preset.overlay_pill_scale).abs() < 0.005
        && (settings.overlay_opacity - preset.overlay_opacity).abs() < 0.005
        && (settings.overlay_panel_opacity - preset.overlay_panel_opacity).abs() < 0.005
        && settings.overlay_panel_blur == preset.overlay_panel_blur
        && settings.overlay_font_size == preset.overlay_font_size
        && normalize_overlay_font_family(&settings.overlay_font_family)
            == normalize_overlay_font_family(&preset.overlay_font_family)
        && normalize_overlay_font_style(&settings.overlay_font_style)
            == normalize_overlay_font_style(&preset.overlay_font_style)
        && subtitle_ok
}

/// Detect which overlay preset (`"default"`, `"glass"`, `"subtitles"`, `"compact"`, `"custom"`,
/// or `""` when manually customized) matches the current visual overlay settings.
#[must_use]
pub fn detect_active_overlay_preset(settings: &Settings) -> &'static str {
    for key in ["default", "glass", "subtitles", "compact"] {
        if let Some(preset) = OverlayPreset::builtin(key)
            && overlay_visual_matches(settings, &preset)
        {
            return key;
        }
    }
    if let Some(custom) = settings.overlay_custom_preset.as_ref()
        && overlay_visual_matches(settings, custom)
    {
        return "custom";
    }
    ""
}

/// Sync all Overlay Settings modal controls on `DashboardWindow` from `Settings`.
pub fn sync_overlay_settings_to_window(window: &DashboardWindow, settings: &Settings) {
    window.set_overlay_enabled(settings.overlay_enabled);
    window.set_overlay_show_text(settings.overlay_show_text);
    window.set_overlay_show_level(settings.overlay_show_level);
    window.set_overlay_controls_enabled(settings.overlay_controls_enabled);
    window.set_overlay_controls_pinned(settings.overlay_controls_pinned);
    window.set_overlay_monitor_index(overlay_monitor_index(&settings.overlay_monitor));
    window.set_overlay_position_index(overlay_position_index(&settings.overlay_position));
    window.set_overlay_pill_scale_pct((settings.overlay_pill_scale * 100.0).round() as i32);
    window.set_overlay_see_through_pct(((1.0 - settings.overlay_opacity) * 100.0).round() as i32);
    window.set_overlay_panel_see_through_pct(
        ((1.0 - settings.overlay_panel_opacity) * 100.0).round() as i32,
    );
    window.set_overlay_panel_blur_pct(settings.overlay_panel_blur.clamp(0, 100));
    window.set_overlay_font_size(settings.overlay_font_size);
    window.set_overlay_font_family_index(overlay_font_family_index(&settings.overlay_font_family));
    window.set_overlay_font_style_index(overlay_font_style_index(&settings.overlay_font_style));
    window.set_overlay_subtitle_style_index(overlay_subtitle_style_index(
        &settings.overlay_subtitle_style,
    ));
    window.set_overlay_has_custom_preset(settings.overlay_custom_preset.is_some());
    window.set_overlay_active_preset(detect_active_overlay_preset(settings).into());
}

pub fn volume_duck_index(opt: &str) -> i32 {
    VOLUME_DUCK_OPTIONS
        .iter()
        .position(|(k, _)| *k == opt)
        .unwrap_or(0) as i32
}

pub fn volume_duck_key(idx: i32) -> &'static str {
    VOLUME_DUCK_OPTIONS
        .get(idx.max(0) as usize)
        .map(|(k, _)| *k)
        .unwrap_or("off")
}

pub fn theme_mode_index(theme: &str) -> i32 {
    THEME_MODES
        .iter()
        .position(|&t| t == theme)
        .unwrap_or(1) as i32
}

pub fn theme_mode_key(idx: i32) -> &'static str {
    THEME_MODES
        .get(idx.max(0) as usize)
        .copied()
        .unwrap_or("dark")
}

pub fn ui_scale_index(scale: f64) -> i32 {
    UI_SCALE_LEVELS
        .iter()
        .enumerate()
        .min_by(|(_, a), (_, b)| {
            (*a - scale)
                .abs()
                .partial_cmp(&(*b - scale).abs())
                .unwrap_or(std::cmp::Ordering::Equal)
        })
        .map(|(i, _)| i as i32)
        .unwrap_or(1)
}

pub fn ui_scale_value(idx: i32) -> f64 {
    UI_SCALE_LEVELS
        .get(idx.max(0) as usize)
        .copied()
        .unwrap_or(1.25)
}

/// Convert `Settings::ui_scale` (`1.0..=2.0`, default `1.25`) into a balanced `Theme.scale`
/// multiplier relative to the `125%` baseline (`100% -> 0.88`, `125% -> 1.00`, `150% -> 1.12`,
/// `175% -> 1.24`, `200% -> 1.38`) so every control stays crisp and proportional across zooms.
#[must_use]
pub fn ui_zoom_factor(scale: f64) -> f32 {
    if !scale.is_finite() {
        return 1.0;
    }
    match ui_scale_index(scale) {
        0 => 0.88,
        1 => 1.00,
        2 => 1.12,
        3 => 1.24,
        _ => 1.38,
    }
}

/// Recommended logical `(width, height)` for the dashboard window at a given `Settings::ui_scale`.
#[must_use]
pub fn ui_window_size_for_scale(scale: f64) -> (f32, f32) {
    let factor = ui_zoom_factor(scale);
    let w = (940.0 * factor).clamp(800.0, 1340.0).round();
    let h = (560.0 * factor).clamp(500.0, 820.0).round();
    (w, h)
}

/// Map `Settings::engine_backend` to the Models tab `TabList` index (`0` = Auto, `1` = GPU/Vulkan, `2` = CPU).
pub fn engine_backend_index(backend: &str) -> i32 {
    match backend.trim().to_ascii_lowercase().as_str() {
        "vulkan" | "gpu" => 1,
        "cpu" => 2,
        _ => 0,
    }
}

/// Map the Models tab `TabList` index back to a stored `Settings::engine_backend` string.
pub fn engine_backend_key(idx: i32) -> &'static str {
    match idx {
        1 => "vulkan",
        2 => "cpu",
        _ => "auto",
    }
}

/// Map `Settings::delivery_mode` to the General tab `TabList` index (`0` = Batch, `1` = Live).
#[must_use]
pub fn delivery_mode_index(mode: &str) -> i32 {
    if mode.trim().eq_ignore_ascii_case("live") {
        1
    } else {
        0
    }
}

/// Map the General tab `TabList` index back to a stored `Settings::delivery_mode` string.
#[must_use]
pub fn delivery_mode_key(idx: i32) -> &'static str {
    if idx == 1 { "live" } else { "batch" }
}

/// Map `Settings::history_trash_days` to the Settings dropdown index.
#[must_use]
pub fn history_trash_days_index(days: i32) -> i32 {
    HISTORY_TRASH_OPTIONS
        .iter()
        .position(|(_, d)| *d == days)
        .unwrap_or(2) as i32
}

/// Map the Settings trash-retention dropdown index back to days (`0` = Never).
#[must_use]
pub fn history_trash_days_value(idx: i32) -> i32 {
    HISTORY_TRASH_OPTIONS
        .get(idx.max(0) as usize)
        .map(|(_, d)| *d)
        .unwrap_or(30)
}

fn gpu_driver_label() -> &'static str {
    #[cfg(target_os = "macos")]
    {
        "Metal"
    }
    #[cfg(not(target_os = "macos"))]
    {
        "Vulkan"
    }
}

/// Clear human-readable description of the currently active speech engine & hardware backend.
#[must_use]
pub fn format_active_engine_display(
    engine_backend: &str,
    hw: HardwareClass,
    gpu_name: Option<&str>,
    cpu_threads: u32,
) -> String {
    let pref = engine_backend.trim().to_ascii_lowercase();
    let using_gpu = match pref.as_str() {
        "cpu" => false,
        "vulkan" | "gpu" | "metal" => true,
        _ => hw == HardwareClass::Gpu,
    };
    let drv = gpu_driver_label();
    if using_gpu {
        if let Some(name) = gpu_name.filter(|n| !n.trim().is_empty()) {
            format!("GPU ({drv}: {}) · whisper.cpp 1.9.6", name.trim())
        } else {
            format!("GPU ({drv}) · whisper.cpp 1.9.6")
        }
    } else {
        format!("CPU ({cpu_threads} threads) · whisper.cpp 1.9.6")
    }
}

/// Concise hardware driver / backend line for `Settings -> About -> Driver`.
#[must_use]
pub fn format_active_driver_display(
    engine_backend: &str,
    hw: HardwareClass,
    gpu_name: Option<&str>,
    cpu_threads: u32,
) -> String {
    let pref = engine_backend.trim().to_ascii_lowercase();
    let using_gpu = match pref.as_str() {
        "cpu" => false,
        "vulkan" | "gpu" | "metal" => true,
        _ => hw == HardwareClass::Gpu,
    };
    let drv = gpu_driver_label();
    if using_gpu {
        if let Some(name) = gpu_name.filter(|n| !n.trim().is_empty()) {
            format!("{drv} · {}", name.trim())
        } else {
            drv.to_owned()
        }
    } else {
        format!("CPU · {cpu_threads} threads")
    }
}

/// Dynamic window title showing the active model (and live listening indicator when dictating).
pub fn dashboard_window_title(model_key: &str, is_dictating: bool) -> String {
    let model = model_short_name(model_key);
    if is_dictating {
        format!("Eqho · {model} · Listening…")
    } else {
        format!("Eqho · {model}")
    }
}

/// Push user-added History/Transcribe export targets and resolved OS app icons onto `DashboardWindow`.
pub fn sync_export_targets_with_icons<F>(
    window: &DashboardWindow,
    settings: &Settings,
    word_icon: Option<slint::Image>,
    mut resolve_app_icon: F,
) where
    F: FnMut(&str) -> Option<slint::Image>,
{
    window.set_word_export_icon(word_icon.unwrap_or_else(crate::logo::word_badge_image));
    let items: Vec<ExportTargetItem> = settings
        .export_targets
        .iter()
        .map(|t| {
            let norm_fmt = eqho_core::docx::normalize_export_format(&t.format);
            let fmt_label = eqho_core::docx::export_format_label(norm_fmt);
            let short_badge = eqho_core::docx::short_format_badge(norm_fmt);
            let app_path = t.app_path.trim();
            let (short_label, tooltip, detail, icon, has_icon) = if app_path.is_empty() {
                (
                    short_badge.to_owned(),
                    format!("Open as {fmt_label}"),
                    format!("Default app ({fmt_label})"),
                    slint::Image::default(),
                    false,
                )
            } else {
                let extracted = resolve_app_icon(app_path);
                let has = extracted.is_some();
                (
                    t.name.clone(),
                    format!("Open in {} (.{norm_fmt})", t.name),
                    format!("{app_path} ({fmt_label})"),
                    extracted.unwrap_or_default(),
                    has,
                )
            };
            ExportTargetItem {
                id: t.id.clone().into(),
                name: t.name.clone().into(),
                short_label: short_label.into(),
                format_label: fmt_label.into(),
                tooltip: tooltip.into(),
                detail: detail.into(),
                icon,
                has_icon,
            }
        })
        .collect();
    window.set_export_targets(ModelRc::new(VecModel::from(items)));
}

/// Push user-added History export targets (`.md`, `.txt`, `.rtf`, or custom writer/reader apps)
/// onto a live `DashboardWindow` using default fallback icons.
pub fn sync_export_targets(window: &DashboardWindow, settings: &Settings) {
    sync_export_targets_with_icons(window, settings, None, |_| None);
}

/// Push `Settings` and real probed PC specs onto a live `DashboardWindow`.
pub fn apply_settings_to_window_with_specs(
    window: &DashboardWindow,
    settings: &Settings,
    specs: HardwareSpecs,
    gpu_name: Option<&str>,
    is_dark: bool,
) {
    window.global::<Theme>().set_dark(is_dark);
    window.set_window_title(dashboard_window_title(&settings.model_size, false).into());
    window.set_active_speech_model_name(model_short_name(&settings.model_size).into());
    window.set_current_language_name(
        supported_language_name(&settings.language)
            .unwrap_or("English")
            .into(),
    );

    window.set_language_options(ModelRc::new(VecModel::from(
        build_language_options_with_favorites(&settings.favorite_languages),
    )));
    window.set_transcribe_language_options(ModelRc::new(VecModel::from(
        build_transcribe_language_options(&settings.favorite_languages)
            .into_iter()
            .map(slint::SharedString::from)
            .collect::<Vec<_>>(),
    )));
    let use_gpu = effective_uses_gpu(&settings.engine_backend, specs);
    let default_tr_idx =
        default_transcribe_language_index_for_lang(&settings.language, &settings.favorite_languages);
    let default_tr_code =
        transcribe_language_code_for_index(default_tr_idx, &settings.favorite_languages);
    window.set_transcribe_language_index(default_tr_idx);
    window.set_transcribe_model_options(ModelRc::new(VecModel::from(
        build_transcribe_model_options_for_language(default_tr_code, use_gpu, &[])
            .into_iter()
            .map(slint::SharedString::from)
            .collect::<Vec<_>>(),
    )));
    let default_tr_model_idx = transcribe_model_index_for_language(
        default_tr_code,
        use_gpu,
        &settings.dictation_quality,
        &settings.model_size,
    );
    window.set_transcribe_model_index(default_tr_model_idx);
    window.set_transcribe_language_hint(String::new().into());
    window.set_language_index(language_index_for_code_with_favorites(
        &settings.language,
        &settings.favorite_languages,
    ));
    window.set_language_warning(
        language_warning_text_for_specs(&settings.language, &settings.model_size, specs).into(),
    );

    window.set_vad_sensitivity_pct((settings.vad_sensitivity * 100.0).round() as i32);
    window.set_hotkey_display(format_hotkey_display(&settings.hotkey).into());
    window.set_hotkey_mode_index(if settings.hotkey_mode == "hold" { 1 } else { 0 });
    window.set_initial_prompt(settings.initial_prompt.clone().into());
    window.set_format_cleanup(settings.format_cleanup);
    window.set_proofread_enabled(settings.proofread_enabled);
    window.set_proofread_mode_index(proofread_mode_index(&settings.proofread_mode));
    window.set_proofread_keep_tone(settings.proofread_keep_tone);
    window.set_proofread_trim_fillers(settings.proofread_trim_fillers);
    window.set_proofread_fix_corrections(settings.proofread_fix_corrections);
    window.set_proofread_instructions(settings.proofread_instructions.clone().into());
    window.set_proofread_status_text(
        proofread_status_text(
            settings.proofread_enabled,
            &settings.proofread_model,
            &[],
            None,
            "",
            None,
        )
        .into(),
    );
    window.set_sound_feedback(settings.sound_feedback);
    window.set_wrong_language_alert(settings.wrong_language_alert);
    window.set_history_enabled(settings.history_enabled);
    window.set_save_voice_recordings(settings.save_voice_recordings);
    sync_export_targets(window, settings);
    window.set_delivery_mode_index(delivery_mode_index(&settings.delivery_mode));
    window.set_paste_mode_index(if settings.auto_paste { 0 } else { 1 });

    window.set_hardware_summary(hardware_summary_for_specs(specs, gpu_name).into());
    window.set_engine_backend_index(engine_backend_index(&settings.engine_backend));
    window.set_model_dir_display(settings.resolve_model_dir().display().to_string().into());

    window.set_theme_mode_index(theme_mode_index(&settings.theme));
    window.set_ui_scale_index(ui_scale_index(settings.ui_scale));
    window.global::<Theme>().set_scale(ui_zoom_factor(settings.ui_scale));
    window.set_history_trash_days_index(history_trash_days_index(settings.history_trash_days));
    window.set_remove_fillers(settings.remove_fillers);
    window.set_voice_commands(settings.voice_commands);
    window.set_replacements_text(format_replacements_text(&settings.replacements).into());
    window.set_paste_rules_text(format_paste_rules_text(&settings.paste_rules).into());
    window.set_volume_duck_index(volume_duck_index(&settings.volume_duck));
    window.set_start_with_windows(settings.start_with_windows);
    #[cfg(windows)]
    window.set_autostart_label("Start with Windows".into());
    #[cfg(not(windows))]
    window.set_autostart_label("Start at login".into());
    window.set_analytics_enabled(settings.analytics_enabled);
    window.set_crash_reports_index(settings.crash_reports.ui_index());

    sync_overlay_settings_to_window(window, settings);

    window.set_onboarding_active(!settings.onboarding_done);
    window.set_onboarding_duck_mute(settings.volume_duck == "mute");
    let rec_key = recommend_model_for_specs(specs, &settings.language);
    let selected_key = if settings.onboarding_done {
        settings.model_size.as_str()
    } else {
        rec_key
    };
    window.set_onboarding_selected_model(selected_key.into());
    window.set_onboarding_model_url(onboarding_model_url(selected_key).into());
    window.set_onboarding_model_options(ModelRc::new(VecModel::from(
        build_onboarding_model_options_for_specs(specs, &settings.language, selected_key, &[]),
    )));
}

/// Push `Settings` and hardware metadata onto a live `DashboardWindow`.
pub fn apply_settings_to_window(
    window: &DashboardWindow,
    settings: &Settings,
    hw: HardwareClass,
    is_dark: bool,
) {
    apply_settings_to_window_with_specs(
        window,
        settings,
        HardwareSpecs::from_class(hw),
        None,
        is_dark,
    );
    window.set_hardware_summary(hardware_summary_text(hw).into());
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    #[test]
    fn delivery_mode_index_and_key_normalize_case_and_fallback() {
        assert_eq!(delivery_mode_index("batch"), 0);
        assert_eq!(delivery_mode_index("BATCH"), 0);
        assert_eq!(delivery_mode_index("live"), 1);
        assert_eq!(delivery_mode_index("LIVE"), 1);
        assert_eq!(delivery_mode_index("  LiVe  "), 1);
        assert_eq!(delivery_mode_index(""), 0);
        assert_eq!(delivery_mode_index("unknown"), 0);

        assert_eq!(delivery_mode_key(0), "batch");
        assert_eq!(delivery_mode_key(1), "live");
        assert_eq!(delivery_mode_key(-1), "batch");
        assert_eq!(delivery_mode_key(2), "batch");
    }

    #[test]
    fn model_card_recommended_badge_tracks_real_pc_specs_globally() {
        let cases: [(HardwareSpecs, &str, Option<&str>, &str, &str); 5] = [
            (
                HardwareSpecs {
                    gpu_vram_mb: 12 * 1024,
                    cpu_threads: 12,
                    cpu_fast_simd: true,
                    available_ram_mb: Some(16 * 1024),
                    total_ram_mb: Some(32 * 1024),
                },
                "en",
                Some("medium.en"),
                "large-v3-turbo-q5",
                "medium.en",
            ),
            // 6 GB RTX 3060 Laptop reports ~5968 MiB dedicated VRAM and must still get GpuHigh recs.
            (
                HardwareSpecs {
                    gpu_vram_mb: 5968,
                    cpu_threads: 16,
                    cpu_fast_simd: true,
                    available_ram_mb: Some(16 * 1024),
                    total_ram_mb: Some(16 * 1024),
                },
                "en",
                Some("medium.en"),
                "large-v3-turbo-q5",
                "medium.en",
            ),
            (
                HardwareSpecs {
                    gpu_vram_mb: 4 * 1024,
                    cpu_threads: 8,
                    cpu_fast_simd: true,
                    available_ram_mb: Some(8 * 1024),
                    total_ram_mb: Some(16 * 1024),
                },
                "en",
                None,
                "large-v3-turbo-q5",
                "parakeet-110m-en",
            ),
            (
                HardwareSpecs {
                    gpu_vram_mb: 0,
                    cpu_threads: 8,
                    cpu_fast_simd: true,
                    available_ram_mb: Some(16 * 1024),
                    total_ram_mb: Some(32 * 1024),
                },
                "en",
                Some("parakeet-tdt-v2"),
                "parakeet-tdt-v3",
                "parakeet-tdt-v2",
            ),
            (
                HardwareSpecs {
                    gpu_vram_mb: 0,
                    cpu_threads: 2,
                    cpu_fast_simd: false,
                    available_ram_mb: Some(3072),
                    total_ram_mb: Some(4096),
                },
                "en",
                Some("parakeet-110m-en"),
                "small-q5",
                "parakeet-110m-en",
            ),
        ];

        for (specs, lang, expected_en, expected_ml, expected_onb) in cases {
            let cards = build_model_cards_for_specs(
                "small.en-q5",
                &[],
                None,
                None,
                0.0,
                "",
                None,
                specs,
                lang,
            );
            let (gpu_cards, cpu_cards) = split_model_cards(cards);
            assert_eq!(gpu_cards.len(), 8);
            assert_eq!(cpu_cards.len(), 11);
            let all_cards: Vec<_> = gpu_cards.iter().chain(cpu_cards.iter()).collect();
            let rec_en: Vec<_> = all_cards
                .iter()
                .filter(|c| c.is_english_only && !c.recommendation.is_empty())
                .map(|c| c.key.as_str())
                .collect();
            let rec_ml: Vec<_> = all_cards
                .iter()
                .filter(|c| !c.is_english_only && !c.recommendation.is_empty())
                .map(|c| c.key.as_str())
                .collect();
            assert_eq!(rec_en.first().copied(), expected_en);
            assert_eq!(rec_en.len(), usize::from(expected_en.is_some()));
            assert_eq!(rec_ml, vec![expected_ml]);

            let onboarding = build_onboarding_model_options_for_specs(specs, lang, "", &[]);
            let rec_onb: Vec<_> = onboarding.iter().filter(|o| o.is_recommended).collect();
            assert_eq!(rec_onb.len(), 1);
            assert_eq!(rec_onb[0].key.as_str(), expected_onb);
        }

        // Verify per-(model, language) amber accuracy warnings populate on model cards.
        let bg_cards = build_model_cards_for_specs(
            "parakeet-tdt-v3",
            &["parakeet-tdt-v3", "small-q5"],
            None,
            None,
            0.0,
            "",
            None,
            HardwareSpecs::from_class(HardwareClass::Cpu),
            "bg",
        );
        let small_bg = bg_cards.iter().find(|c| c.key == "small-q5").unwrap();
        assert!(small_bg.hardware_warning.contains("Bulgarian"));
        let p3_bg = bg_cards.iter().find(|c| c.key == "parakeet-tdt-v3").unwrap();
        assert!(p3_bg.hardware_warning.is_empty());

        let summary = hardware_summary_for_specs(
            HardwareSpecs {
                gpu_vram_mb: 0,
                cpu_threads: 8,
                cpu_fast_simd: true,
                available_ram_mb: Some(23 * 1024),
                total_ram_mb: Some(32 * 1024),
            },
            None,
        );
        assert!(summary.contains("8 CPU threads"));
        assert!(summary.contains("32 GB RAM"));
    }

    #[test]
    fn detect_active_overlay_preset_tracks_builtins_custom_and_tweaked() {
        let mut s = Settings::default();
        assert_eq!(detect_active_overlay_preset(&s), "default");

        assert!(s.apply_builtin_overlay_preset("glass"));
        assert_eq!(detect_active_overlay_preset(&s), "glass");

        assert!(s.apply_builtin_overlay_preset("subtitles"));
        assert_eq!(detect_active_overlay_preset(&s), "subtitles");
        assert_eq!(overlay_subtitle_style_index(&s.overlay_subtitle_style), 0);

        // Switching subtitle readability styles keeps Subtitles preset highlighted.
        s.overlay_subtitle_style = "box".to_owned();
        assert_eq!(detect_active_overlay_preset(&s), "subtitles");
        assert_eq!(overlay_subtitle_style_index(&s.overlay_subtitle_style), 1);

        s.overlay_subtitle_style = "shadow".to_owned();
        assert_eq!(detect_active_overlay_preset(&s), "subtitles");
        assert_eq!(overlay_subtitle_style_index(&s.overlay_subtitle_style), 2);

        assert!(s.apply_builtin_overlay_preset("compact"));
        assert_eq!(detect_active_overlay_preset(&s), "compact");
        assert_eq!(overlay_subtitle_style_index(&s.overlay_subtitle_style), -1);

        s.overlay_font_size = 21;
        assert_eq!(detect_active_overlay_preset(&s), "");

        s.save_custom_overlay_preset();
        assert_eq!(detect_active_overlay_preset(&s), "custom");
    }

    #[test]
    fn quality_picker_maps_english_and_multilingual_tiers_and_download_state() {
        let gpu_high = HardwareSpecs {
            gpu_vram_mb: 12 * 1024,
            cpu_threads: 12,
            cpu_fast_simd: true,
            available_ram_mb: Some(32 * 1024),
            total_ram_mb: Some(32 * 1024),
        };
        let cpu_only = HardwareSpecs {
            gpu_vram_mb: 0,
            cpu_threads: 8,
            cpu_fast_simd: true,
            available_ram_mb: Some(16 * 1024),
            total_ram_mb: Some(16 * 1024),
        };
        assert_eq!(quality_tier_model_key("en", 0), "small.en-q5");
        assert_eq!(quality_tier_model_key("en", 1), "large-v3-turbo-q5");
        assert_eq!(quality_tier_model_key("en", 2), "medium.en");
        // Multilingual GPU maps Compact -> Small Q5, Balanced -> Turbo Q5, Best -> Large v3
        assert_eq!(quality_tier_model_key_for_hardware("bg", 0, true), "small-q5");
        assert_eq!(quality_tier_model_key_for_hardware("bg", 1, true), "large-v3-turbo-q5");
        assert_eq!(quality_tier_model_key_for_hardware("bg", 2, true), "large-v3");
        // English CPU exposes 3 curated CPU tiers: Moonshine Base -> Small EN Q5 -> Parakeet TDT v2
        assert_eq!(quality_tier_model_key_for_hardware("en", 0, false), "moonshine-base.en");
        assert_eq!(quality_tier_model_key_for_hardware("en", 1, false), "small.en-q5");
        assert_eq!(quality_tier_model_key_for_hardware("en", 2, false), "parakeet-tdt-v2");
        // European Multilingual CPU exposes Small Q5 -> Parakeet TDT v3 (13 EU); non-EU exposes Small Q5 -> Turbo Q5
        assert_eq!(quality_tier_model_key_for_hardware("bg", 0, false), "small-q5");
        assert_eq!(quality_tier_model_key_for_hardware("bg", 1, false), "parakeet-tdt-v3");
        assert_eq!(quality_tier_model_key_for_hardware("ja", 0, false), "small-q5");
        assert_eq!(quality_tier_model_key_for_hardware("ja", 1, false), "large-v3-turbo-q5");
        assert_eq!(model_quality_tier("large-v3-turbo-q5"), "Balanced");
        assert_eq!(model_quality_tier("large-v3-turbo"), "Balanced");
        assert_eq!(model_quality_tier("medium.en"), "Best");
        assert_eq!(model_quality_tier("large-v3"), "Best");
        assert_eq!(model_quality_tier_for_hardware("small-q5", false), "Compact");
        assert_eq!(model_quality_tier_for_hardware("parakeet-tdt-v2", false), "Best");
        assert_eq!(model_quality_tier_for_hardware("parakeet-tdt-v3", false), "Best");
        assert_eq!(model_quality_tier("parakeet-tdt-v2"), "Best");
        assert_eq!(model_quality_tier("parakeet-tdt-v3"), "Fast");

        let en_state = build_quality_picker_state(
            "en",
            "large-v3-turbo-q5",
            &["large-v3-turbo-q5", "small.en-q5"],
            None,
            None,
            0.0,
            "",
            None,
            gpu_high,
        );
        assert_eq!(en_state.current_index, 1);
        assert!(!en_state.is_downloading);
        assert_eq!(en_state.options[1].label.as_str(), "Balanced");
        assert_eq!(en_state.options[1].model_name.as_str(), "Global Balanced");
        assert!(en_state.options[2].is_recommended);
        assert_eq!(en_state.options[2].model_name.as_str(), "English Ultra");
        assert!(en_state.options[1].is_cached);
        assert!(!en_state.options[1].is_downloading);
        assert!(en_state.options[0].is_cached);
        assert!(!en_state.options[2].is_cached);
        assert_eq!(en_state.detail_text, "");

        // Multilingual on CPU exposes 2 EU CPU tiers and recommends Parakeet TDT v3 for EU languages.
        let cpu_multi = build_quality_picker_state_for_engine(
            "es",
            "parakeet-tdt-v3",
            &["parakeet-tdt-v3"],
            None,
            None,
            0.0,
            "",
            None,
            cpu_only,
            "auto",
        );
        assert_eq!(cpu_multi.options.len(), 2);
        assert_eq!(cpu_multi.current_index, 1);
        assert!(cpu_multi.options[1].is_recommended);

        // Non-European Whisper language (`zh`) on CPU recommends Small Q5 cleanly and hides Parakeet v3.
        let cpu_zh = build_quality_picker_state_for_engine(
            "zh",
            "small-q5",
            &["small-q5"],
            None,
            None,
            0.0,
            "",
            None,
            cpu_only,
            "auto",
        );
        assert_eq!(cpu_zh.options.len(), 2);
        assert_eq!(cpu_zh.current_index, 0);
        assert!(cpu_zh.options[0].is_recommended);

        // Active download highlights the tier being downloaded and sets `is_downloading` on that option.
        let dl_state = build_quality_picker_state(
            "es",
            "large-v3-turbo",
            &["large-v3-turbo"],
            Some("large-v3-turbo-q5"),
            None,
            0.45,
            "Downloading 45%",
            None,
            gpu_high,
        );
        assert_eq!(dl_state.current_index, 1);
        assert!(dl_state.is_downloading);
        assert!(dl_state.options[1].is_downloading);
        assert!(!dl_state.options[2].is_downloading);
        assert!((dl_state.download_progress - 0.45).abs() < 1e-6);
        assert!(dl_state.detail_text.contains("Downloading 45%"));
    }

    #[test]
    fn proofread_model_cards_and_history_original_search_work() {
        assert_eq!(proofread_mode_index("light"), 0);
        assert_eq!(proofread_mode_index("clear"), 1);
        assert_eq!(proofread_mode_index("CLEAR"), 1);
        assert_eq!(proofread_mode_key(0), "light");
        assert_eq!(proofread_mode_key(1), "clear");

        let gpu_mid = HardwareSpecs {
            gpu_vram_mb: 6 * 1024,
            cpu_threads: 12,
            cpu_fast_simd: true,
            available_ram_mb: Some(16 * 1024),
            total_ram_mb: Some(16 * 1024),
        };
        let cards = build_proofread_model_cards_for_specs(
            "qwen3-1.7b",
            &["qwen3-1.7b"],
            Some("qwen3-4b"),
            None,
            0.35,
            "Downloading 35%",
            None,
            gpu_mid,
        );
        assert_eq!(cards.len(), 4);
        assert!(cards[0].is_gpu_model);
        assert!(cards[1].is_gpu_model);
        assert!(!cards[2].is_gpu_model);
        assert!(!cards[3].is_gpu_model);

        let q17 = cards.iter().find(|c| c.key == "qwen3-1.7b").unwrap();
        assert!(q17.is_selected);
        assert!(q17.is_cached);
        assert_eq!(q17.recommendation.as_str(), "Recommended for this PC");
        assert_eq!(q17.size_label.as_str(), "1.1 GB");
        assert_eq!(q17.detail.as_str(), "1.1 GB");
        assert!(q17.source_model.as_str().contains("Qwen3 1.7B"));
        assert!(q17.source_url.as_str().starts_with("https://huggingface.co/"));

        let q4 = cards.iter().find(|c| c.key == "qwen3-4b").unwrap();
        assert!(q4.is_downloading);
        assert_eq!(q4.download_detail.as_str(), "Downloading 35%");

        let status = proofread_status_text(true, "qwen3-1.7b", &["qwen3-1.7b"], None, "", None);
        assert!(status.contains("Smart"));

        let entries = vec![TranscriptEntry {
            ts: 1_700_000_000.0,
            text: "The text box blur works well.".into(),
            original_text: Some("The textbook, not textbook, text box blur works good.".into()),
            duration: 2.0,
            model: "distil-large-v3".into(),
            lang: "en".into(),
            paste_failed: false,
            deleted_at: None,
            audio_path: None,
            source_file: None,
        }];
        let rows = build_history_rows(&entries);
        assert_eq!(
            rows[0].original_text.as_str(),
            "The textbook, not textbook, text box blur works good."
        );
        // Searching for a word from the verbatim original also matches the proofread row.
        let filtered = filter_history_entries(&entries, "textbook", 0, 1_700_000_050.0);
        assert_eq!(filtered.len(), 1);
    }

    #[test]
    fn model_languages_meta_and_speech_filter_work() {
        let (en_lbl, en_tip) = model_languages_meta("parakeet-tdt-v2");
        assert_eq!(en_lbl, "English");
        assert!(en_tip.is_empty());

        let (eu_lbl, eu_tip) = model_languages_meta("parakeet-tdt-v3");
        assert_eq!(eu_lbl, "16 EU langs");
        assert!(eu_tip.contains("Bulgarian"));
        assert!(eu_tip.contains("Czech"));
        assert!(eu_tip.contains("Croatian"));
        assert!(eu_tip.contains("Romanian"));
        assert!(eu_tip.contains("German"));
        assert!(!eu_tip.contains("Arabic"));

        let (all_lbl, all_tip) = model_languages_meta("large-v3-turbo-q5");
        assert_eq!(all_lbl, "32 langs");
        assert!(all_tip.contains("Arabic"));
        assert!(all_tip.contains("Japanese"));
        assert!(all_tip.contains("Macedonian"));
        assert!(all_tip.contains("Serbian"));

        let gpu = HardwareSpecs::from_class(HardwareClass::Gpu);
        let cards = build_model_cards_for_specs(
            "large-v3-turbo-q5",
            &["large-v3-turbo-q5", "small-q5"],
            None,
            None,
            0.0,
            "",
            None,
            gpu,
            "ar",
        );
        assert_eq!(cards.len(), 19);
        for c in &cards {
            assert!(!c.source_model.is_empty(), "missing source_model for {}", c.key);
            assert!(
                c.source_url.as_str().starts_with("https://huggingface.co/"),
                "invalid source_url for {}: {}",
                c.key,
                c.source_url
            );
            assert!(
                !c.detail.as_str().contains("Q5") && !c.detail.as_str().contains("ONNX"),
                "technical jargon leaked into card detail for {}: {}",
                c.key,
                c.detail
            );
        }

        // Matches current language ("ar"): hides English-only (5) and Parakeet v3 (1) -> leaves 13 non-EN/non-v3 models
        let match_ar = filter_speech_model_cards(
            cards.clone(),
            SpeechModelFilter {
                lang_mode: 1,
                ..SpeechModelFilter::default()
            },
            "ar",
        );
        assert_eq!(match_ar.len(), 13);
        assert!(match_ar.iter().all(|c| !c.is_english_only && c.key != "parakeet-tdt-v3"));

        // Compatible only on GPU + Arabic: keeps only the 5 verified Arabic models (3 Whisper GPU + Cohere Nano + Arabic FastConformer)
        let compat_ar = filter_speech_model_cards(
            cards.clone(),
            SpeechModelFilter {
                compatible_only: true,
                ..SpeechModelFilter::default()
            },
            "ar",
        );
        assert_eq!(compat_ar.len(), 5);

        // Multi-check Quality (Balanced + Compact) + Downloaded only -> leaves cached Global Balanced & Global Mini
        let multi = filter_speech_model_cards(
            cards,
            SpeechModelFilter {
                quality_balanced: true,
                quality_compact: true,
                downloaded_only: true,
                ..SpeechModelFilter::default()
            },
            "ar",
        );
        assert_eq!(multi.len(), 2);
        assert_eq!(
            SpeechModelFilter {
                lang_mode: 1,
                quality_best: true,
                downloaded_only: true,
                ..SpeechModelFilter::default()
            }
            .active_count(),
            3
        );
    }

    #[test]
    fn history_friendly_model_names_filter_and_model_grouping_work() {
        assert_eq!(history_model_display_name("large-v3-turbo-q5"), "Global Balanced");
        assert_eq!(history_model_display_name("parakeet-tdt-v2"), "English Turbo");
        assert_eq!(history_model_display_name("parakeet-tdt-v3"), "European Turbo");
        assert_eq!(history_model_display_name("distil-large-v3"), "Distil Large v3");

        let entries = vec![
            TranscriptEntry {
                ts: 1_700_000_000.0,
                text: "First note".into(),
                original_text: None,
                duration: 1.5,
                model: "large-v3-turbo-q5".into(),
                lang: "en".into(),
                paste_failed: false,
                deleted_at: None,
                audio_path: Some("rec_1.wav".into()),
                source_file: Some("interview.mp3".into()),
            },
            TranscriptEntry {
                ts: 1_700_000_010.0,
                text: "Second note".into(),
                original_text: None,
                duration: 1.5,
                model: "parakeet-tdt-v2".into(),
                lang: "en".into(),
                paste_failed: false,
                deleted_at: None,
                audio_path: None,
                source_file: None,
            },
        ];
        let tr_rows = build_transcribe_rows(&entries, "", false);
        assert_eq!(tr_rows.len(), 1);
        assert_eq!(tr_rows[0].source_file.as_str(), "interview.mp3");
        assert_eq!(build_transcribe_rows(&entries, "interview", false).len(), 1);
        assert_eq!(build_transcribe_rows(&entries, "nonexistent", false).len(), 0);
        let rows = build_history_rows(&entries);
        assert!(rows[0].meta_text.as_str().contains("Global Balanced"));
        assert!(rows[0].meta_text.as_str().contains("English"));
        assert!(rows[1].meta_text.as_str().contains("English Turbo"));

        let opts = build_history_model_filter_options(&entries);
        assert_eq!(opts, vec!["All models", "English Turbo", "Global Balanced"]);

        let only_turbo = filter_history_entries_with_model(
            &entries,
            "",
            0,
            "English Turbo",
            1_700_000_020.0,
        );
        assert_eq!(only_turbo.len(), 1);
        assert_eq!(only_turbo[0].text, "Second note");

        let gpu = HardwareSpecs::from_class(HardwareClass::Gpu);
        let cards = build_model_cards_for_specs(
            "large-v3-turbo-q5",
            &["large-v3-turbo-q5"],
            None,
            None,
            0.0,
            "",
            None,
            gpu,
            "en",
        );
        let by_lang = group_speech_model_cards(cards.clone(), 1, false);
        assert_eq!(by_lang.len(), 3);
        assert!(by_lang[0].0.contains("GLOBAL"));
        assert!(by_lang[1].0.contains("EUROPEAN"));
        assert!(by_lang[2].0.contains("ENGLISH"));

        let by_quality = group_speech_model_cards(cards, 2, false);
        assert_eq!(by_quality.len(), 4);
        assert_eq!(by_quality[0].0, "BEST");
        assert_eq!(by_quality[1].0, "BALANCED");
        assert_eq!(by_quality[2].0, "FAST");
        assert_eq!(by_quality[3].0, "COMPACT");
    }

    #[test]
    fn proofread_diff_and_audio_light_hq_options_work() {
        let (cnt, summary) = summarize_proofread_diff(
            "I think the textbook blur is working good and the AI mates piece is weird.",
            "I think the text box blur is working well, and the AI makes piece is weird.",
        );
        assert_eq!(cnt, "3 edits");
        assert!(summary.contains("\"textbook\" -> \"text box\""));
        assert!(summary.contains("\"good\" -> \"well,\""));
        assert!(summary.contains("\"mates\" -> \"makes\""));

        let (fmt_cnt, fmt_sum) = summarize_proofread_diff("hello world", "Hello, world.");
        assert_eq!(fmt_cnt, "Formatting");
        assert!(fmt_sum.contains("Punctuation"));

        // Audio Quality dropdown uses clean Light / High quality tiers (no raw model names).
        let en_opts =
            build_transcribe_model_options_for_language("en", true, &["medium.en"]);
        assert_eq!(en_opts, vec!["Light (Download)", "High quality"]);
        assert_eq!(
            transcribe_model_key_for_language("en", true, 0),
            "parakeet-110m-en"
        );
        assert_eq!(transcribe_model_key_for_language("en", true, 1), "medium.en");

        let mk_opts = build_transcribe_model_options_for_language("mk", true, &[]);
        assert_eq!(mk_opts, vec!["High quality (Download)"]);
        assert_eq!(
            transcribe_model_key_for_language("mk", true, 0),
            "buzzasr-macedonian-q5"
        );

        let auto_opts =
            build_transcribe_model_options_for_language("auto", true, &["large-v3-turbo-q5"]);
        assert_eq!(auto_opts, vec!["Light", "High quality (Download)"]);
    }
}
