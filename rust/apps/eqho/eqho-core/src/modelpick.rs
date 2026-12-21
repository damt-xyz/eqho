//! Global cross-platform speech model recommendation based on real PC specs
//! (discrete GPU VRAM / Apple Silicon Metal working set, CPU logical cores, AVX2/NEON SIMD,
//! and available physical RAM) plus target language.

use crate::modelstore::{
    is_canary_v2_language, is_cohere_nano_language, is_parakeet_v3_language,
};

/// High-level compute class used to pick GPU vs CPU inference in `Auto` backend mode.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum HardwareClass {
    Gpu,
    Cpu,
}

/// Fine-grained hardware tier derived from real probed PC specs across Windows, macOS, and Linux.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum HardwareTier {
    /// Discrete GPU (or Apple Silicon Metal) with >= 6 GiB VRAM and >= 3.5 GiB available RAM.
    GpuHigh,
    /// Mid-range GPU (or 8 GB Apple Silicon Mac) with 3..6 GiB VRAM and >= 2 GiB available RAM.
    GpuMid,
    /// Entry discrete GPU with 2..3 GiB VRAM and >= 2 GiB available RAM.
    GpuEntry,
    /// Modern multi-core CPU (or integrated laptop GPU) with fast SIMD (AVX2/ARM64),
    /// >= 4 logical threads, and >= 2 GiB available RAM.
    CpuFast,
    /// Older/low-core/non-AVX2 CPU or tight-memory PC (< 2 GiB available RAM).
    CpuLight,
}

/// Cross-platform snapshot of real probed PC specs used globally (Windows, macOS, Linux) before
/// placing the `"Recommended for this PC"` label on any model card.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub struct HardwareSpecs {
    /// Dedicated VRAM of the best discrete GPU (or Apple Silicon Metal working set) in MiB.
    /// Integrated x86 iGPUs (Intel UHD/Iris, etc.) report `0` so shared RAM is never mistaken
    /// for dedicated GPU VRAM.
    pub gpu_vram_mb: u64,
    /// Logical CPU thread count (`std::thread::available_parallelism()`).
    pub cpu_threads: u32,
    /// Whether the CPU supports fast vector SIMD (x86_64 AVX2 or ARM64 NEON/Apple Silicon).
    pub cpu_fast_simd: bool,
    /// Available physical RAM in MiB at probe time (`None` if OS memory probe failed).
    pub available_ram_mb: Option<u64>,
    /// Total installed physical RAM in MiB (`None` if unavailable; preferred for stable tiering so
    /// temporary browser RAM spikes never demote a 16-32 GB PC down to `CpuLight`).
    pub total_ram_mb: Option<u64>,
}

// Real 6 GB discrete GPUs (e.g. RTX 3060 Laptop 6 GB) report ~5968-6023 MiB via DXGI/Vulkan due
// to driver reservations, so use 5.5 GiB (5632 MiB) as the 6 GB class threshold.
const GPU_HIGH_MIN_VRAM_MB: u64 = 5632;
const GPU_MID_MIN_VRAM_MB: u64 = 3 * 1024;
const GPU_ENTRY_MIN_VRAM_MB: u64 = 2 * 1024;
const GPU_HIGH_MIN_RAM_MB: u64 = 3584; // 3.5 GiB free fallback
const STANDARD_MIN_RAM_MB: u64 = 2048; // 2 GiB free fallback
const GPU_HIGH_MIN_TOTAL_RAM_MB: u64 = 7168; // 8 GB class installed RAM
const STANDARD_MIN_TOTAL_RAM_MB: u64 = 3584; // 4 GB class installed RAM

impl HardwareSpecs {
    /// Representative default specs corresponding to a coarse [`HardwareClass`] (used by tests
    /// and legacy callers that only supply `HardwareClass`).
    #[must_use]
    pub const fn from_class(hw: HardwareClass) -> Self {
        match hw {
            HardwareClass::Gpu => Self {
                gpu_vram_mb: 8 * 1024,
                cpu_threads: 8,
                cpu_fast_simd: true,
                available_ram_mb: Some(16 * 1024),
                total_ram_mb: Some(16 * 1024),
            },
            HardwareClass::Cpu => Self {
                gpu_vram_mb: 0,
                cpu_threads: 8,
                cpu_fast_simd: true,
                available_ram_mb: Some(8 * 1024),
                total_ram_mb: Some(8 * 1024),
            },
        }
    }

    /// Classify real PC specs into a [`HardwareTier`].
    #[must_use]
    pub const fn tier(self) -> HardwareTier {
        let ram_ok_high = match self.total_ram_mb {
            Some(total) => total >= GPU_HIGH_MIN_TOTAL_RAM_MB,
            None => match self.available_ram_mb {
                Some(mb) => mb >= GPU_HIGH_MIN_RAM_MB,
                None => true,
            },
        };
        let ram_ok_std = match self.total_ram_mb {
            Some(total) => total >= STANDARD_MIN_TOTAL_RAM_MB,
            None => match self.available_ram_mb {
                Some(mb) => mb >= STANDARD_MIN_RAM_MB,
                None => true,
            },
        };

        if self.gpu_vram_mb >= GPU_HIGH_MIN_VRAM_MB && ram_ok_high {
            HardwareTier::GpuHigh
        } else if self.gpu_vram_mb >= GPU_MID_MIN_VRAM_MB && ram_ok_std {
            HardwareTier::GpuMid
        } else if self.gpu_vram_mb >= GPU_ENTRY_MIN_VRAM_MB && ram_ok_std {
            HardwareTier::GpuEntry
        } else if self.cpu_fast_simd && self.cpu_threads >= 4 && ram_ok_std {
            HardwareTier::CpuFast
        } else {
            HardwareTier::CpuLight
        }
    }

    /// Coarse GPU-vs-CPU class for `Auto` inference backend selection.
    #[must_use]
    pub const fn hardware_class(self) -> HardwareClass {
        match self.tier() {
            HardwareTier::GpuHigh | HardwareTier::GpuMid | HardwareTier::GpuEntry => {
                HardwareClass::Gpu
            }
            HardwareTier::CpuFast | HardwareTier::CpuLight => HardwareClass::Cpu,
        }
    }
}

/// Recommend the best English-only model key for real probed [`HardwareSpecs`].
///
/// - `GpuHigh` (>= 6 GiB VRAM): `medium.en` (dedicated 24-layer full-precision English GPU model)
/// - `GpuMid` (3..6 GiB VRAM): `None` (`large-v3-turbo-q5` leaves comfortable VRAM headroom)
/// - `GpuEntry` (2..3 GiB VRAM): `small.en-q5`
/// - `CpuFast` (>= 4 threads, AVX2/ARM64): `parakeet-tdt-v2` (blazing ~480ms ONNX CPU)
/// - `CpuLight` (older/dual-core/low RAM): `parakeet-110m-en` (130 MB, very fast ONNX CPU)
#[must_use]
pub fn recommend_english_model_for_specs(specs: HardwareSpecs) -> Option<&'static str> {
    match specs.tier() {
        HardwareTier::GpuHigh => Some("medium.en"),
        HardwareTier::GpuMid => None,
        HardwareTier::GpuEntry => Some("parakeet-110m-en"),
        HardwareTier::CpuFast => Some("parakeet-tdt-v2"),
        HardwareTier::CpuLight => Some("parakeet-110m-en"),
    }
}

/// Recommend the best multilingual model key for real probed [`HardwareSpecs`].
#[must_use]
pub fn recommend_multilingual_model_for_specs(specs: HardwareSpecs) -> &'static str {
    match specs.tier() {
        HardwareTier::GpuHigh | HardwareTier::GpuMid => "large-v3-turbo-q5",
        HardwareTier::GpuEntry | HardwareTier::CpuLight => "small-q5",
        HardwareTier::CpuFast => "parakeet-tdt-v3",
    }
}

/// Recommend the best speech model key for real probed [`HardwareSpecs`] and target language.
#[must_use]
pub fn recommend_model_for_specs(specs: HardwareSpecs, lang: &str) -> &'static str {
    let code = lang.trim().to_ascii_lowercase();
    match code.as_str() {
        "no" => return "nb-whisper-large-no-q5",
        "mk" => return "buzzasr-macedonian-q5",
        "sr" => return "cminja-serbian-q5",
        "da" | "sl" => return "canary-1b-v2",
        "hi" => return "indicconformer-hi",
        "el" => return "cohere-transcribe-2.0-nano",
        "sv" => {
            return match specs.tier() {
                HardwareTier::GpuHigh | HardwareTier::GpuMid => "kb-whisper-large-sv-q5",
                _ => "canary-1b-v2",
            };
        }
        "ar" => {
            return match specs.tier() {
                HardwareTier::CpuLight | HardwareTier::GpuEntry => "arabic-fastconformer",
                _ => "cohere-transcribe-2.0-nano",
            };
        }
        "ja" => {
            return match specs.tier() {
                HardwareTier::CpuLight | HardwareTier::GpuEntry => "reazonspeech-ja",
                _ => "cohere-transcribe-2.0-nano",
            };
        }
        "ko" | "vi" => {
            return match specs.tier() {
                HardwareTier::CpuLight => "cohere-transcribe-2.0-nano",
                HardwareTier::GpuHigh | HardwareTier::GpuMid => "cohere-transcribe-2.0-nano",
                _ => "cohere-transcribe-2.0-nano",
            };
        }
        _ => {}
    }

    let is_en = code == "en";
    match specs.tier() {
        HardwareTier::GpuHigh => {
            if is_en {
                "medium.en"
            } else {
                "large-v3-turbo-q5"
            }
        }
        HardwareTier::GpuMid => "large-v3-turbo-q5",
        HardwareTier::GpuEntry => {
            if is_en {
                "parakeet-110m-en"
            } else {
                "small-q5"
            }
        }
        HardwareTier::CpuFast => {
            if is_en {
                "parakeet-tdt-v2"
            } else if is_parakeet_v3_language(&code) {
                "parakeet-tdt-v3"
            } else {
                "small-q5"
            }
        }
        HardwareTier::CpuLight => {
            if is_en {
                "parakeet-110m-en"
            } else {
                "small-q5"
            }
        }
    }
}

/// Recommend the best local AI proofreading model key for real probed [`HardwareSpecs`].
///
/// Keeps total VRAM comfortable alongside an active Whisper model:
/// - `GpuHigh` / `GpuMid` (4 GB+ VRAM): `qwen3-1.7b` (~1.1 GB, sub-300ms cleanup, 119 languages)
/// - `GpuEntry` / `CpuFast` / `CpuLight`: `qwen3-0.6b` (~397 MB, fast on any CPU)
#[must_use]
pub fn recommend_proofread_model_for_specs(specs: HardwareSpecs) -> &'static str {
    match specs.tier() {
        HardwareTier::GpuHigh | HardwareTier::GpuMid => "qwen3-1.7b",
        HardwareTier::GpuEntry | HardwareTier::CpuFast | HardwareTier::CpuLight => "qwen3-0.6b",
    }
}

/// Plain-English warning when a speech model is likely to lag or fail on `specs` (`""` = good fit).
#[must_use]
pub fn speech_model_hardware_warning(
    model_key: &str,
    specs: HardwareSpecs,
    use_gpu: bool,
) -> &'static str {
    let tier = specs.tier();
    match model_key {
        "large-v3" => {
            if !use_gpu {
                "Flagship 32-layer GPU model (2.9 GB): very slow on CPU. English Turbo or European Turbo is much faster."
            } else if specs.gpu_vram_mb < GPU_HIGH_MIN_VRAM_MB {
                "Needs a 6 GB+ GPU: may run tight on VRAM. Global Balanced uses 5x less memory."
            } else {
                ""
            }
        }
        "medium.en" => {
            if !use_gpu {
                "Built for 4 GB+ GPUs: expect noticeable lag on CPU. English Turbo is much faster on CPU."
            } else if specs.gpu_vram_mb < GPU_MID_MIN_VRAM_MB {
                "Built for 4 GB+ GPUs: may feel tight on VRAM. English Mini uses much less memory."
            } else {
                ""
            }
        }
        "large-v3-turbo" => {
            if !use_gpu {
                "Built for 6 GB+ GPUs: expect noticeable lag on CPU. English Turbo or European Turbo is much faster."
            } else if specs.gpu_vram_mb < GPU_HIGH_MIN_VRAM_MB {
                "Built for 6 GB+ GPUs: may feel tight on VRAM. Global Balanced uses 3x less memory."
            } else {
                ""
            }
        }
        "large-v3-turbo-q5" => {
            if !use_gpu {
                "Designed for 4 GB+ GPUs: may feel slow on CPU. European Turbo or Global Mini is much faster."
            } else if specs.gpu_vram_mb < GPU_MID_MIN_VRAM_MB {
                "Designed for 4 GB+ GPUs: may lag on lower-VRAM graphics cards."
            } else {
                ""
            }
        }
        "kb-whisper-large-sv-q5" | "nb-whisper-large-no-q5" | "buzzasr-macedonian-q5"
            if !use_gpu && matches!(tier, HardwareTier::CpuLight) =>
        {
            "Large Whisper model (1.0 GB): may feel slow on older CPUs."
        }
        "canary-1b-v2" if matches!(tier, HardwareTier::CpuLight) => {
            "May feel heavy on older CPUs (1.4 GB): pick Light if available."
        }
        "parakeet-tdt-v2" | "parakeet-tdt-v3" if matches!(tier, HardwareTier::CpuLight) => {
            "May feel heavy on this PC: English Flash or Global Mini uses less memory."
        }
        _ => "",
    }
}

/// Plain-English accuracy or compatibility notice for a specific `(model_key, lang)` pair
/// based on Eqho's 7-model x 21-language empirical benchmark (`""` = strong verified match).
#[must_use]
pub fn speech_model_language_warning(model_key: &str, lang: &str) -> String {
    let code = lang.trim().to_ascii_lowercase();
    if code.is_empty() {
        return String::new();
    }
    let lang_name = crate::settings::supported_language_name(&code).unwrap_or(lang);

    if crate::settings::is_english_only_model(model_key) && code != "en" {
        if is_parakeet_v3_language(&code) {
            return format!(
                "English-only model: does not transcribe {lang_name}. Use Global Balanced (GPU) or European Turbo (CPU)."
            );
        }
        return format!(
            "English-only model: does not transcribe {lang_name}. Use Global Balanced (GPU) or Global Mini (CPU)."
        );
    }

    match model_key {
        "cohere-transcribe-2.0-nano" => {
            if code == "zh" {
                "Cohere Transcribe 2.0 Nano int8 is disabled for Mandarin. Pick Whisper in Eqho -> Language.".to_owned()
            } else if !is_cohere_nano_language(&code) {
                format!(
                    "Verified for Arabic, Greek, Japanese, Korean, and Vietnamese (not tuned for {lang_name})."
                )
            } else {
                String::new()
            }
        }
        "canary-1b-v2" => {
            if !is_canary_v2_language(&code) {
                format!(
                    "Verified for Czech, Croatian, Romanian, Swedish, Danish, and Slovenian (not tuned for {lang_name})."
                )
            } else {
                String::new()
            }
        }
        "kb-whisper-large-sv-q5" if code != "sv" => {
            format!("Swedish-only model: does not transcribe {lang_name}. Pick a model for {lang_name} in Eqho -> Language.")
        }
        "nb-whisper-large-no-q5" if code != "no" => {
            format!("Norwegian-only model: does not transcribe {lang_name}. Pick a model for {lang_name} in Eqho -> Language.")
        }
        "buzzasr-macedonian-q5" if code != "mk" => {
            format!("Macedonian-only model: does not transcribe {lang_name}. Pick a model for {lang_name} in Eqho -> Language.")
        }
        "cminja-serbian-q5" if code != "sr" => {
            format!("Serbian-only model: does not transcribe {lang_name}. Pick a model for {lang_name} in Eqho -> Language.")
        }
        "arabic-fastconformer" if code != "ar" => {
            format!("Arabic-only model: does not transcribe {lang_name}. Pick a model for {lang_name} in Eqho -> Language.")
        }
        "indicconformer-hi" if code != "hi" => {
            format!("Hindi-only model: does not transcribe {lang_name}. Pick a model for {lang_name} in Eqho -> Language.")
        }
        "reazonspeech-ja" if code != "ja" => {
            format!("Japanese-only model: does not transcribe {lang_name}. Pick a model for {lang_name} in Eqho -> Language.")
        }
        "parakeet-tdt-v3" => {
            if !is_parakeet_v3_language(&code) {
                format!(
                    "Supports 16 European languages only: does not transcribe {lang_name}. Use Global Balanced (GPU) or Global Mini (CPU)."
                )
            } else if code == "fi" {
                "Fair accuracy for Finnish on CPU (~20% error). Global Balanced on a GPU is much sharper.".to_owned()
            } else {
                String::new()
            }
        }
        "small-q5" => match code.as_str() {
            "bg" | "sk" | "fi" => format!(
                "Lower accuracy for {lang_name} on Global Mini. Use European Turbo on CPU or Global Balanced on GPU."
            ),
            "ar" | "tr" => format!(
                "Lower accuracy for {lang_name} on Global Mini (~22% to 28% error). Global Balanced on a GPU is much sharper."
            ),
            "nl" | "pl" | "uk" => format!(
                "Fair accuracy for {lang_name} on Global Mini (~19% error). European Turbo (CPU) or Global Balanced (GPU) is sharper."
            ),
            "ms" => "Fair accuracy for Malay on Global Mini (~20% error). Global Balanced on a GPU is much sharper.".to_owned(),
            _ => String::new(),
        },
        _ => String::new(),
    }
}

/// Combined hardware + language suitability notice for a speech model card or Quality option.
///
/// Prioritizes language compatibility/accuracy notices over hardware speed hints when both apply.
#[must_use]
pub fn speech_model_suitability_warning(
    model_key: &str,
    lang: &str,
    specs: HardwareSpecs,
    use_gpu: bool,
) -> String {
    let lang_warn = speech_model_language_warning(model_key, lang);
    if !lang_warn.is_empty() {
        return lang_warn;
    }
    speech_model_hardware_warning(model_key, specs, use_gpu).to_owned()
}

/// Plain-English warning when a local AI proofreading model is likely to lag on `specs` (`""` = good fit).
#[must_use]
pub fn proofread_model_hardware_warning(
    model_key: &str,
    specs: HardwareSpecs,
    use_gpu: bool,
) -> &'static str {
    let tier = specs.tier();
    match model_key {
        "qwen3-4b" => {
            if !use_gpu {
                "Heavy model (Qwen3 4B): needs an 8 GB+ GPU, expect multi-second pauses on CPU."
            } else if specs.gpu_vram_mb < 7168 {
                "Needs an 8 GB+ GPU alongside speech models. Smart Fix fits better on this PC."
            } else {
                ""
            }
        }
        "qwen3-1.7b" | "qwen2.5-1.5b" => {
            if !use_gpu {
                "Built for 4 GB+ GPUs: adds noticeable delay on CPU. Quick Fix is much lighter."
            } else if specs.gpu_vram_mb < GPU_MID_MIN_VRAM_MB {
                "Tight VRAM alongside speech models: Quick Fix leaves more headroom."
            } else {
                ""
            }
        }
        "qwen3-0.6b" if !use_gpu && matches!(tier, HardwareTier::CpuLight) => {
            "Runs on CPU: expect a short extra pause after each dictation on older laptops."
        }
        _ => "",
    }
}

/// Compute the optimal CPU thread count for local ML inference (Whisper, sherpa-onnx, llama.cpp).
///
/// Using all logical hyperthreads on x86 SMT CPUs saturates AVX2 execution ports and causes
/// `ggml`/ONNX spin-wait loops to starve the OS compositor, audio capture, and Eqho's overlay
/// animation. Reserving physical core headroom eliminates UI freezes and often improves throughput.
#[must_use]
pub const fn optimal_inference_threads_for_topology(
    logical_threads: u32,
    physical_cores: Option<u32>,
) -> u32 {
    let logical = if logical_threads == 0 {
        4
    } else {
        logical_threads
    };
    let phys = match physical_cores {
        Some(p) if p > 0 => p,
        _ => {
            if logical >= 4 && logical.is_multiple_of(2) {
                logical / 2
            } else {
                logical
            }
        }
    };

    if phys <= 2 {
        phys
    } else if phys == 3 {
        2
    } else if phys == 4 {
        3
    } else if phys <= 6 {
        4
    } else {
        let reserved = phys - 2;
        if reserved > 8 { 8 } else { reserved }
    }
}

#[cfg(target_os = "linux")]
fn detect_physical_cores_linux() -> Option<u32> {
    use std::collections::BTreeSet;
    let entries = std::fs::read_dir("/sys/devices/system/cpu").ok()?;
    let mut pairs: BTreeSet<(String, String)> = BTreeSet::new();
    for entry in entries.flatten() {
        let name = entry.file_name();
        let Some(name_str) = name.to_str() else {
            continue;
        };
        let Some(rest) = name_str.strip_prefix("cpu") else {
            continue;
        };
        if rest.is_empty() || !rest.bytes().all(|b| b.is_ascii_digit()) {
            continue;
        }
        let topo = entry.path().join("topology");
        let Ok(core_id) = std::fs::read_to_string(topo.join("core_id")) else {
            continue;
        };
        let pkg_id = std::fs::read_to_string(topo.join("physical_package_id"))
            .unwrap_or_else(|_| "0".to_owned());
        pairs.insert((pkg_id.trim().to_owned(), core_id.trim().to_owned()));
    }
    let count = u32::try_from(pairs.len()).ok()?;
    (count > 0).then_some(count)
}

#[cfg(not(target_os = "linux"))]
fn detect_physical_cores_linux() -> Option<u32> {
    None
}

/// Runtime CPU thread budget for local speech/LLM workers.
///
/// Honors `EQHO_CPU_THREADS` (clamped `1..=16`) when explicitly set for diagnostics or tuning;
/// otherwise picks physical-core-aware threads that leave headroom for the UI and compositor.
#[must_use]
pub fn optimal_cpu_inference_threads() -> u32 {
    if let Ok(raw) = std::env::var("EQHO_CPU_THREADS")
        && let Ok(parsed) = raw.trim().parse::<u32>()
        && parsed > 0
    {
        return parsed.clamp(1, 16);
    }
    let logical = std::thread::available_parallelism()
        .map(|n| n.get() as u32)
        .unwrap_or(4);
    optimal_inference_threads_for_topology(logical, detect_physical_cores_linux())
}

/// Convenience wrapper for callers with only a coarse [`HardwareClass`].
#[must_use]
pub fn recommend_model(hw: HardwareClass, lang: &str) -> &'static str {
    recommend_model_for_specs(HardwareSpecs::from_class(hw), lang)
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    #[test]
    fn recommends_expected_models() {
        assert_eq!(recommend_model(HardwareClass::Gpu, "en"), "medium.en");
        assert_eq!(recommend_model(HardwareClass::Gpu, "de"), "large-v3-turbo-q5");
        assert_eq!(recommend_model(HardwareClass::Cpu, "en"), "parakeet-tdt-v2");
        assert_eq!(recommend_model(HardwareClass::Cpu, "fr"), "parakeet-tdt-v3");
        assert_eq!(recommend_model(HardwareClass::Cpu, "ja"), "cohere-transcribe-2.0-nano");
        assert_eq!(recommend_model(HardwareClass::Cpu, "ar"), "cohere-transcribe-2.0-nano");
        assert_eq!(recommend_model(HardwareClass::Cpu, "sr"), "cminja-serbian-q5");
        assert_eq!(recommend_model(HardwareClass::Cpu, "mk"), "buzzasr-macedonian-q5");
        assert_eq!(recommend_model(HardwareClass::Cpu, "no"), "nb-whisper-large-no-q5");
        assert_eq!(recommend_model(HardwareClass::Gpu, "sv"), "kb-whisper-large-sv-q5");
        assert_eq!(recommend_model(HardwareClass::Cpu, "da"), "canary-1b-v2");
        assert_eq!(recommend_model(HardwareClass::Cpu, "hi"), "indicconformer-hi");
        assert_eq!(recommend_model(HardwareClass::Cpu, "el"), "cohere-transcribe-2.0-nano");
    }

    #[test]
    fn recommends_models_across_all_pc_spec_tiers() {
        // High-VRAM discrete GPU (RTX 3060 6 GB Laptop reports ~5968 MiB via DXGI)
        let rtx_3060_laptop = HardwareSpecs {
            gpu_vram_mb: 5968,
            cpu_threads: 16,
            cpu_fast_simd: true,
            available_ram_mb: Some(12 * 1024),
            total_ram_mb: Some(16 * 1024),
        };
        assert_eq!(rtx_3060_laptop.tier(), HardwareTier::GpuHigh);
        assert_eq!(recommend_english_model_for_specs(rtx_3060_laptop), Some("medium.en"));
        assert_eq!(
            recommend_multilingual_model_for_specs(rtx_3060_laptop),
            "large-v3-turbo-q5"
        );

        // High-VRAM discrete GPU (RTX 3060 12 GB) or 16 GB Apple Silicon (~11 GB Metal)
        let high_gpu = HardwareSpecs {
            gpu_vram_mb: 12 * 1024,
            cpu_threads: 12,
            cpu_fast_simd: true,
            available_ram_mb: Some(16 * 1024),
            total_ram_mb: Some(32 * 1024),
        };
        assert_eq!(high_gpu.tier(), HardwareTier::GpuHigh);
        assert_eq!(high_gpu.hardware_class(), HardwareClass::Gpu);
        assert_eq!(recommend_model_for_specs(high_gpu, "en"), "medium.en");
        assert_eq!(recommend_model_for_specs(high_gpu, "bg"), "large-v3-turbo-q5");

        // Mid-VRAM laptop GPU (4 GB GTX 1650 / RTX 3050) or 8 GB Apple Silicon (~5.3 GB Metal)
        let mid_gpu = HardwareSpecs {
            gpu_vram_mb: 4 * 1024,
            cpu_threads: 8,
            cpu_fast_simd: true,
            available_ram_mb: Some(6 * 1024),
            total_ram_mb: Some(16 * 1024),
        };
        assert_eq!(mid_gpu.tier(), HardwareTier::GpuMid);
        assert_eq!(mid_gpu.hardware_class(), HardwareClass::Gpu);
        assert_eq!(recommend_model_for_specs(mid_gpu, "en"), "large-v3-turbo-q5");
        assert_eq!(recommend_model_for_specs(mid_gpu, "de"), "large-v3-turbo-q5");

        // Entry 2 GB GPU (MX450 / GT 1030)
        let entry_gpu = HardwareSpecs {
            gpu_vram_mb: 2 * 1024,
            cpu_threads: 8,
            cpu_fast_simd: true,
            available_ram_mb: Some(8 * 1024),
            total_ram_mb: Some(16 * 1024),
        };
        assert_eq!(entry_gpu.tier(), HardwareTier::GpuEntry);
        assert_eq!(recommend_model_for_specs(entry_gpu, "en"), "parakeet-110m-en");
        assert_eq!(recommend_model_for_specs(entry_gpu, "es"), "small-q5");

        // Modern iGPU laptop (e.g. Intel i7-8650U + UHD 620, 8 threads, AVX2, 32 GB total RAM)
        let fast_cpu = HardwareSpecs {
            gpu_vram_mb: 0,
            cpu_threads: 8,
            cpu_fast_simd: true,
            available_ram_mb: Some(1200), // Temporarily busy browser tabs must NOT demote a 32 GB PC!
            total_ram_mb: Some(32 * 1024),
        };
        assert_eq!(fast_cpu.tier(), HardwareTier::CpuFast);
        assert_eq!(fast_cpu.hardware_class(), HardwareClass::Cpu);
        assert_eq!(recommend_model_for_specs(fast_cpu, "en"), "parakeet-tdt-v2");
        assert_eq!(recommend_model_for_specs(fast_cpu, "fr"), "parakeet-tdt-v3");
        assert_eq!(recommend_model_for_specs(fast_cpu, "bg"), "parakeet-tdt-v3");
        assert_eq!(recommend_model_for_specs(fast_cpu, "ja"), "cohere-transcribe-2.0-nano");
        assert_eq!(recommend_model_for_specs(fast_cpu, "zh"), "small-q5");
        assert!(!speech_model_hardware_warning("large-v3-turbo", fast_cpu, false).is_empty());
        assert!(!speech_model_hardware_warning("large-v3-turbo-q5", fast_cpu, false).is_empty());
        assert!(speech_model_hardware_warning("parakeet-tdt-v2", fast_cpu, false).is_empty());
        assert!(!proofread_model_hardware_warning("qwen3-1.7b", fast_cpu, false).is_empty());
        assert!(proofread_model_hardware_warning("qwen3-0.6b", fast_cpu, false).is_empty());

        // Per-(model, language) accuracy warnings match our empirical matrix
        assert!(speech_model_language_warning("small-q5", "es").is_empty());
        assert!(speech_model_language_warning("small-q5", "ja").is_empty());
        assert!(speech_model_language_warning("small-q5", "bg").contains("Bulgarian"));
        assert!(speech_model_language_warning("small-q5", "ar").contains("Arabic"));
        assert!(speech_model_language_warning("parakeet-tdt-v3", "de").is_empty());
        assert!(speech_model_language_warning("parakeet-tdt-v3", "fi").contains("Finnish"));
        assert!(speech_model_language_warning("parakeet-tdt-v3", "ja").contains("16 European"));
        assert!(speech_model_language_warning("parakeet-tdt-v3", "cs").is_empty());
        assert!(speech_model_language_warning("parakeet-tdt-v3", "hr").is_empty());
        assert!(speech_model_language_warning("parakeet-tdt-v3", "ro").is_empty());
        assert!(speech_model_language_warning("parakeet-tdt-v2", "de").contains("English-only"));
        assert!(speech_model_language_warning("parakeet-110m-en", "de").contains("English-only"));
        assert!(speech_model_language_warning("parakeet-tdt-v2", "en").is_empty());

        // Low-spec / older CPU (dual-core or no AVX2) or tight RAM (< 2 GiB when total unknown)
        let dual_core = HardwareSpecs {
            gpu_vram_mb: 0,
            cpu_threads: 2,
            cpu_fast_simd: true,
            available_ram_mb: Some(4096),
            total_ram_mb: Some(8192),
        };
        assert_eq!(dual_core.tier(), HardwareTier::CpuLight);
        assert_eq!(recommend_model_for_specs(dual_core, "en"), "parakeet-110m-en");
        assert!(!speech_model_hardware_warning("parakeet-tdt-v2", dual_core, false).is_empty());
        assert!(speech_model_hardware_warning("parakeet-110m-en", dual_core, false).is_empty());

        let no_avx2 = HardwareSpecs {
            gpu_vram_mb: 0,
            cpu_threads: 4,
            cpu_fast_simd: false,
            available_ram_mb: Some(8192),
            total_ram_mb: Some(8192),
        };
        assert_eq!(no_avx2.tier(), HardwareTier::CpuLight);
        assert_eq!(recommend_model_for_specs(no_avx2, "de"), "small-q5");

        let tight_ram = HardwareSpecs {
            gpu_vram_mb: 8 * 1024,
            cpu_threads: 8,
            cpu_fast_simd: true,
            available_ram_mb: Some(1200),
            total_ram_mb: None,
        };
        assert_eq!(tight_ram.tier(), HardwareTier::CpuLight);
        assert_eq!(recommend_model_for_specs(tight_ram, "en"), "parakeet-110m-en");
    }

    #[test]
    fn optimal_inference_threads_preserves_ui_headroom() {
        // 4C/8T laptop (e.g. Intel i7-8650U): 3 threads leaves 1 physical core for UI/compositor.
        assert_eq!(optimal_inference_threads_for_topology(8, Some(4)), 3);
        assert_eq!(optimal_inference_threads_for_topology(8, None), 3);
        // Dual-core stays at 2 threads.
        assert_eq!(optimal_inference_threads_for_topology(2, Some(2)), 2);
        assert_eq!(optimal_inference_threads_for_topology(4, Some(2)), 2);
        // 6C/12T uses 4 threads; 8C/16T uses 6 threads; 16C/32T caps at 8 threads.
        assert_eq!(optimal_inference_threads_for_topology(12, Some(6)), 4);
        assert_eq!(optimal_inference_threads_for_topology(16, Some(8)), 6);
        assert_eq!(optimal_inference_threads_for_topology(32, Some(16)), 8);
    }
}
