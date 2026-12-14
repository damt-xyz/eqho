//! Model metadata, GGML filename & HuggingFace URL mapping, and memory checks.

use std::path::{Path, PathBuf};

pub const LOW_MEMORY_LOAD_TEXT: &str = "Not enough free memory to load the speech model. Close some programs, or pick a smaller model in Eqho → Models.";

const MEMORY_ERROR_MARKERS: [&str; 5] = [
    "memoryerror",
    "mkl_malloc",
    "out of memory",
    "bad_alloc",
    "failed to allocate",
];

/// Native local inference backend required by a speech model.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum ModelEngine {
    /// Single-file GGML model executed via `whisper.cpp` (Vulkan/Metal GPU or CPU).
    WhisperCpp,
    /// Multi-file NVIDIA NeMo Parakeet TDT ONNX model executed via `sherpa-onnx` (`int8` CPU).
    SherpaParakeetTdt,
    /// Multi-file Useful Sensors Moonshine ONNX model executed via `sherpa-onnx` (`int8` CPU).
    SherpaMoonshine,
}

/// One downloadable file inside a multi-file ONNX speech model directory.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ModelFile {
    pub filename: &'static str,
    pub download_url: &'static str,
    /// Approximate size in MiB (used for combined multi-file download progress weighting).
    pub size_mb: u64,
    /// Minimum valid cached byte count to distinguish a real artifact from an empty/corrupt file.
    pub min_bytes: u64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ModelInfo {
    pub key: &'static str,
    pub label: &'static str,
    pub size_mb: u64,
    pub engine: ModelEngine,
    pub ggml_name: &'static str,
    pub ggml_filename: &'static str,
    pub download_url: &'static str,
    pub browse_repo_url: &'static str,
    /// Non-empty for multi-file `sherpa-onnx` models (`SherpaParakeetTdt` / `SherpaMoonshine`).
    pub onnx_files: &'static [ModelFile],
    pub english_only: bool,
    pub quantized: bool,
}

const PARAKEET_V2_FILES: &[ModelFile] = &[
    ModelFile {
        filename: "encoder.int8.onnx",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8/resolve/main/encoder.int8.onnx",
        size_mb: 622,
        min_bytes: 100_000_000,
    },
    ModelFile {
        filename: "decoder.int8.onnx",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8/resolve/main/decoder.int8.onnx",
        size_mb: 7,
        min_bytes: 1_000_000,
    },
    ModelFile {
        filename: "joiner.int8.onnx",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8/resolve/main/joiner.int8.onnx",
        size_mb: 2,
        min_bytes: 500_000,
    },
    ModelFile {
        filename: "tokens.txt",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8/resolve/main/tokens.txt",
        size_mb: 1,
        min_bytes: 1_000,
    },
];

const PARAKEET_V3_FILES: &[ModelFile] = &[
    ModelFile {
        filename: "encoder.int8.onnx",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/main/encoder.int8.onnx",
        size_mb: 622,
        min_bytes: 100_000_000,
    },
    ModelFile {
        filename: "decoder.int8.onnx",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/main/decoder.int8.onnx",
        size_mb: 11,
        min_bytes: 1_000_000,
    },
    ModelFile {
        filename: "joiner.int8.onnx",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/main/joiner.int8.onnx",
        size_mb: 6,
        min_bytes: 1_000_000,
    },
    ModelFile {
        filename: "tokens.txt",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/main/tokens.txt",
        size_mb: 1,
        min_bytes: 1_000,
    },
];

const MOONSHINE_BASE_EN_FILES: &[ModelFile] = &[
    ModelFile {
        filename: "preprocess.onnx",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-base-en-int8/resolve/main/preprocess.onnx",
        size_mb: 13,
        min_bytes: 1_000_000,
    },
    ModelFile {
        filename: "encode.int8.onnx",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-base-en-int8/resolve/main/encode.int8.onnx",
        size_mb: 48,
        min_bytes: 10_000_000,
    },
    ModelFile {
        filename: "uncached_decode.int8.onnx",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-base-en-int8/resolve/main/uncached_decode.int8.onnx",
        size_mb: 117,
        min_bytes: 20_000_000,
    },
    ModelFile {
        filename: "cached_decode.int8.onnx",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-base-en-int8/resolve/main/cached_decode.int8.onnx",
        size_mb: 95,
        min_bytes: 20_000_000,
    },
    ModelFile {
        filename: "tokens.txt",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-base-en-int8/resolve/main/tokens.txt",
        size_mb: 1,
        min_bytes: 1_000,
    },
];

/// ISO 639-1 codes empirically verified on NVIDIA Parakeet TDT 0.6B v3 within Eqho's 21 Ultra-Clean
/// languages (13 European languages).
pub const PARAKEET_V3_LANGUAGES: &[&str] = &[
    "bg", "de", "en", "es", "fi", "fr", "it", "nl", "pl", "pt", "ru", "sk", "uk",
];

/// Returns `true` when `lang` is one of the 13 empirically verified European languages for Parakeet TDT v3.
#[must_use]
pub fn is_parakeet_v3_language(lang: &str) -> bool {
    let norm = lang.trim();
    PARAKEET_V3_LANGUAGES
        .iter()
        .any(|code| code.eq_ignore_ascii_case(norm))
}

/// Curated 9-model speech catalog empirically verified across accuracy, latency, and exact
/// Hugging Face download sizes (MiB, matching Windows Explorer and Eqho's live downloader).
pub const MODELS: &[ModelInfo] = &[
    // English-optimized (dedicated 24-layer GPU English + fast ONNX CPU + compact Whisper EN)
    ModelInfo {
        key: "medium.en",
        label: "English Studio (1.5 GB, high-precision GPU English)",
        size_mb: 1462,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "medium.en",
        ggml_filename: "ggml-medium.en.bin",
        download_url: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-medium.en.bin",
        browse_repo_url: "",
        onnx_files: &[],
        english_only: true,
        quantized: false,
    },
    ModelInfo {
        key: "parakeet-tdt-v2",
        label: "English Ultra (631 MB, blazing-fast CPU English)",
        size_mb: 631,
        engine: ModelEngine::SherpaParakeetTdt,
        ggml_name: "",
        ggml_filename: "",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8/resolve/main/encoder.int8.onnx",
        browse_repo_url: "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8",
        onnx_files: PARAKEET_V2_FILES,
        english_only: true,
        quantized: true,
    },
    ModelInfo {
        key: "moonshine-base.en",
        label: "English Light (274 MB, fast light CPU English)",
        size_mb: 274,
        engine: ModelEngine::SherpaMoonshine,
        ggml_name: "",
        ggml_filename: "",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-base-en-int8/resolve/main/encode.int8.onnx",
        browse_repo_url: "https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-base-en-int8",
        onnx_files: MOONSHINE_BASE_EN_FILES,
        english_only: true,
        quantized: true,
    },
    ModelInfo {
        key: "small.en-q5",
        label: "English Mini (181 MB, smallest English download)",
        size_mb: 181,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "small.en-q5_1",
        ggml_filename: "ggml-small.en-q5_1.bin",
        download_url: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small.en-q5_1.bin",
        browse_repo_url: "",
        onnx_files: &[],
        english_only: true,
        quantized: true,
    },
    // Multilingual (GPU Whisper Turbo + CPU-instant Parakeet TDT v3 13-EU + CPU Whisper Q5)
    ModelInfo {
        key: "large-v3-turbo-q5",
        label: "Global Turbo (547 MB, fast everyday GPU multilingual)",
        size_mb: 547,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "large-v3-turbo-q5_0",
        ggml_filename: "ggml-large-v3-turbo-q5_0.bin",
        download_url: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-large-v3-turbo-q5_0.bin",
        browse_repo_url: "",
        onnx_files: &[],
        english_only: false,
        quantized: true,
    },
    ModelInfo {
        key: "large-v3-turbo",
        label: "Global Max (1.5 GB, full-precision GPU multilingual)",
        size_mb: 1549,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "large-v3-turbo",
        ggml_filename: "ggml-large-v3-turbo.bin",
        download_url: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-large-v3-turbo.bin",
        browse_repo_url: "",
        onnx_files: &[],
        english_only: false,
        quantized: false,
    },
    ModelInfo {
        key: "large-v3",
        label: "Global Studio (2.9 GB, flagship 32-layer GPU multilingual)",
        size_mb: 2952,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "large-v3",
        ggml_filename: "ggml-large-v3.bin",
        download_url: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-large-v3.bin",
        browse_repo_url: "",
        onnx_files: &[],
        english_only: false,
        quantized: false,
    },
    ModelInfo {
        key: "parakeet-tdt-v3",
        label: "European Fast (640 MB, fast CPU, 13 European languages)",
        size_mb: 640,
        engine: ModelEngine::SherpaParakeetTdt,
        ggml_name: "",
        ggml_filename: "",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/main/encoder.int8.onnx",
        browse_repo_url: "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8",
        onnx_files: PARAKEET_V3_FILES,
        english_only: false,
        quantized: true,
    },
    ModelInfo {
        key: "small-q5",
        label: "Global Compact (181 MB, compact CPU multilingual)",
        size_mb: 181,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "small-q5_1",
        ggml_filename: "ggml-small-q5_1.bin",
        download_url: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small-q5_1.bin",
        browse_repo_url: "",
        onnx_files: &[],
        english_only: false,
        quantized: true,
    },
];

pub const MODEL_SIZES_MB: [(&str, u64); 9] = [
    ("medium.en", 1462),
    ("parakeet-tdt-v2", 631),
    ("moonshine-base.en", 274),
    ("small.en-q5", 181),
    ("large-v3-turbo-q5", 547),
    ("large-v3-turbo", 1549),
    ("large-v3", 2952),
    ("parakeet-tdt-v3", 640),
    ("small-q5", 181),
];

/// Map any current or legacy/removed speech model key onto a valid key in [`MODELS`].
///
/// Existing users upgrading from older releases with removed models (such as `distil-large-v3`,
/// `distil-medium.en`, `medium`, `tiny`, `base`, or `moonshine-tiny.en`) migrate cleanly to the
/// closest verified replacement reusing cached files already on disk.
#[must_use]
pub fn normalize_speech_model_key(raw: &str) -> &'static str {
    let trimmed = raw.trim();
    if let Some(info) = model_info(trimmed) {
        return info.key;
    }
    match trimmed.to_ascii_lowercase().as_str() {
        "distil-large-v3" => "large-v3-turbo",
        "distil-medium.en" => "medium.en",
        "medium" => "large-v3-turbo-q5",
        "distil-small.en" | "small.en" | "base.en" | "base.en-q5" | "tiny.en" => "small.en-q5",
        "moonshine-tiny.en" => "moonshine-base.en",
        "small" | "base" | "base-q5" | "tiny" => "small-q5",
        _ => "large-v3-turbo-q5",
    }
}

pub fn model_info(model_key: &str) -> Option<&'static ModelInfo> {
    MODELS.iter().find(|m| m.key == model_key)
}

/// Return the inference engine required for `model_key` (defaults to [`ModelEngine::WhisperCpp`]).
#[must_use]
pub fn model_engine(model_key: &str) -> ModelEngine {
    model_info(model_key)
        .map(|m| m.engine)
        .unwrap_or(ModelEngine::WhisperCpp)
}

/// Returns `true` when `model_key` runs on `sherpa-onnx` (Parakeet TDT or Moonshine).
#[must_use]
pub fn is_onnx_speech_model(model_key: &str) -> bool {
    !matches!(model_engine(model_key), ModelEngine::WhisperCpp)
}

impl ModelInfo {
    /// Human-browsable Hugging Face model page so clicking opens file details/checksums rather
    /// than triggering a blind binary download.
    #[must_use]
    pub fn browse_url(&self) -> String {
        if !self.browse_repo_url.is_empty() {
            return self.browse_repo_url.to_owned();
        }
        format!(
            "https://huggingface.co/ggerganov/whisper.cpp/blob/main/{}",
            self.ggml_filename
        )
    }
}

pub fn whispercpp_name(model_key: &str) -> &'static str {
    model_info(model_key)
        .filter(|m| !m.ggml_name.is_empty())
        .map(|m| m.ggml_name)
        .unwrap_or("small-q5_1")
}

pub fn whispercpp_models_dir(model_dir: &Path) -> PathBuf {
    model_dir.join("whispercpp")
}

pub fn whispercpp_model_path(model_dir: &Path, model_key: &str) -> PathBuf {
    let name = whispercpp_name(model_key);
    whispercpp_models_dir(model_dir).join(format!("ggml-{name}.bin"))
}

/// Directory storing extracted multi-file ONNX speech models (`<model_dir>/onnx/<model_key>`).
#[must_use]
pub fn onnx_model_dir(model_dir: &Path, model_key: &str) -> PathBuf {
    model_dir.join("onnx").join(model_key)
}

/// Canonical filesystem entry (file for Whisper GGML, directory for multi-file ONNX) for a model.
#[must_use]
pub fn speech_model_storage_path(model_dir: &Path, model_key: &str) -> PathBuf {
    if is_onnx_speech_model(model_key) {
        onnx_model_dir(model_dir, model_key)
    } else {
        whispercpp_model_path(model_dir, model_key)
    }
}

/// Returns `true` when every required model file for `model_key` is downloaded and non-trivial.
#[must_use]
pub fn is_speech_model_cached(model_dir: &Path, model_key: &str) -> bool {
    if let Some(info) = model_info(model_key)
        && !info.onnx_files.is_empty()
    {
        let dir = onnx_model_dir(model_dir, model_key);
        return info.onnx_files.iter().all(|f| {
            dir.join(f.filename)
                .metadata()
                .map(|m| m.is_file() && m.len() >= f.min_bytes)
                .unwrap_or(false)
        });
    }
    whispercpp_model_path(model_dir, model_key)
        .metadata()
        .map(|m| m.is_file() && m.len() > 1_048_576)
        .unwrap_or(false)
}

/// Delete all cached files (and partial downloads) for `model_key` under `model_dir`.
pub fn remove_speech_model_files(model_dir: &Path, model_key: &str) -> std::io::Result<()> {
    if is_onnx_speech_model(model_key) {
        let dir = onnx_model_dir(model_dir, model_key);
        if dir.exists() {
            std::fs::remove_dir_all(&dir)?;
        }
        Ok(())
    } else {
        let path = whispercpp_model_path(model_dir, model_key);
        if path.exists() {
            std::fs::remove_file(&path)?;
        }
        let part = path.with_extension("bin.part");
        if part.exists() {
            let _ = std::fs::remove_file(&part);
        }
        Ok(())
    }
}

pub fn required_memory_mb(model_key: &str) -> u64 {
    let size = model_info(model_key).map(|m| m.size_mb).unwrap_or(1000);
    (size as f64 * 1.3 + 300.0).round() as u64
}

pub fn low_memory_warning(free_mb: u64, need_mb: u64) -> String {
    format!(
        "Your computer is short on free memory (about {:.1} GB free; this speech model needs about {:.1} GB). Close some programs, or pick a smaller model in Eqho → Models.",
        free_mb as f64 / 1024.0,
        need_mb as f64 / 1024.0
    )
}

pub fn looks_like_memory_error(text: &str) -> bool {
    let low = text.to_lowercase();
    MEMORY_ERROR_MARKERS.iter().any(|m| low.contains(m))
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    #[test]
    fn model_table_and_paths() {
        assert_eq!(MODELS.len(), 9);
        assert_eq!(MODEL_SIZES_MB.len(), 9);
        for (k, sz) in MODEL_SIZES_MB {
            assert_eq!(model_info(k).unwrap().size_mb, sz);
        }
        let dir = Path::new("/tmp/models");
        assert_eq!(
            whispercpp_model_path(dir, "large-v3-turbo"),
            PathBuf::from("/tmp/models/whispercpp/ggml-large-v3-turbo.bin")
        );
        assert_eq!(
            whispercpp_model_path(dir, "large-v3-turbo-q5"),
            PathBuf::from("/tmp/models/whispercpp/ggml-large-v3-turbo-q5_0.bin")
        );
        assert_eq!(
            whispercpp_model_path(dir, "small.en-q5"),
            PathBuf::from("/tmp/models/whispercpp/ggml-small.en-q5_1.bin")
        );
        assert_eq!(
            whispercpp_model_path(dir, "unknown-model"),
            PathBuf::from("/tmp/models/whispercpp/ggml-small-q5_1.bin")
        );
        assert_eq!(
            speech_model_storage_path(dir, "parakeet-tdt-v2"),
            PathBuf::from("/tmp/models/onnx/parakeet-tdt-v2")
        );
        assert_eq!(
            model_engine("parakeet-tdt-v2"),
            ModelEngine::SherpaParakeetTdt
        );
        assert_eq!(
            model_engine("moonshine-base.en"),
            ModelEngine::SherpaMoonshine
        );
        assert_eq!(PARAKEET_V3_LANGUAGES.len(), 13);
        assert!(is_parakeet_v3_language("bg"));
        assert!(is_parakeet_v3_language("de"));
        assert!(is_parakeet_v3_language("fi"));
        assert!(!is_parakeet_v3_language("el"));
        assert!(!is_parakeet_v3_language("sv"));
        assert!(!is_parakeet_v3_language("da"));
        assert!(!is_parakeet_v3_language("ar"));
        assert!(!is_parakeet_v3_language("ja"));
        for code in PARAKEET_V3_LANGUAGES {
            assert!(
                crate::settings::supported_language_name(code).is_some(),
                "Parakeet v3 language {code} must exist in LANGUAGE_TIERS"
            );
        }
        assert_eq!(
            model_info("small-q5").unwrap().download_url,
            "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small-q5_1.bin"
        );
        assert_eq!(
            model_info("large-v3-turbo").unwrap().browse_url(),
            "https://huggingface.co/ggerganov/whisper.cpp/blob/main/ggml-large-v3-turbo.bin"
        );
        assert_eq!(
            model_info("parakeet-tdt-v2").unwrap().browse_url(),
            "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8"
        );
        assert_eq!(normalize_speech_model_key("distil-large-v3"), "large-v3-turbo");
        assert_eq!(normalize_speech_model_key("moonshine-tiny.en"), "moonshine-base.en");
        assert_eq!(normalize_speech_model_key("tiny"), "small-q5");
    }

    #[test]
    fn memory_checks() {
        assert_eq!(required_memory_mb("small-q5"), 535);
        assert!(looks_like_memory_error("std::bad_alloc in whisper"));
        assert!(!looks_like_memory_error("network timeout"));
        let msg = low_memory_warning(1024, 2048);
        assert!(msg.contains("1.0 GB free"));
        assert!(msg.contains("2.0 GB"));
    }
}
