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

const MOONSHINE_TINY_EN_FILES: &[ModelFile] = &[
    ModelFile {
        filename: "preprocess.onnx",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-tiny-en-int8/resolve/main/preprocess.onnx",
        size_mb: 7,
        min_bytes: 1_000_000,
    },
    ModelFile {
        filename: "encode.int8.onnx",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-tiny-en-int8/resolve/main/encode.int8.onnx",
        size_mb: 17,
        min_bytes: 5_000_000,
    },
    ModelFile {
        filename: "uncached_decode.int8.onnx",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-tiny-en-int8/resolve/main/uncached_decode.int8.onnx",
        size_mb: 51,
        min_bytes: 10_000_000,
    },
    ModelFile {
        filename: "cached_decode.int8.onnx",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-tiny-en-int8/resolve/main/cached_decode.int8.onnx",
        size_mb: 43,
        min_bytes: 10_000_000,
    },
    ModelFile {
        filename: "tokens.txt",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-tiny-en-int8/resolve/main/tokens.txt",
        size_mb: 1,
        min_bytes: 1_000,
    },
];

/// ISO 639-1 codes empirically verified on NVIDIA Parakeet TDT 0.6B v3 (16 European languages,
/// <= 21.4% WER on FLEURS). Excludes languages where Parakeet v3 tested weak (da 24%, sv 31%,
/// hu 31%, lt 32%, sl 42%, el 43%, mt 45%, lv 45%).
pub const PARAKEET_V3_LANGUAGES: &[&str] = &[
    "bg", "cs", "de", "en", "es", "fi", "fr", "hr", "it", "nl", "pl", "pt", "ro", "ru", "sk", "uk",
];

/// Returns `true` when `lang` is one of the 16 empirically verified European languages for Parakeet TDT v3.
#[must_use]
pub fn is_parakeet_v3_language(lang: &str) -> bool {
    let norm = lang.trim();
    PARAKEET_V3_LANGUAGES
        .iter()
        .any(|code| code.eq_ignore_ascii_case(norm))
}

pub const MODELS: &[ModelInfo] = &[
    // English-optimized (GPU Whisper + CPU-instant ONNX Parakeet/Moonshine + CPU Whisper Q5)
    ModelInfo {
        key: "distil-large-v3",
        label: "Distil Large v3 (~1.5 GB, English-optimized)",
        size_mb: 1510,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "large-v3-turbo",
        ggml_filename: "ggml-large-v3-turbo.bin",
        download_url: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-large-v3-turbo.bin",
        browse_repo_url: "",
        onnx_files: &[],
        english_only: true,
        quantized: false,
    },
    ModelInfo {
        key: "distil-medium.en",
        label: "Distil Medium EN (~750 MB, fast English)",
        size_mb: 750,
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
        key: "distil-small.en",
        label: "Distil Small EN (~330 MB, fast English)",
        size_mb: 330,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "small.en",
        ggml_filename: "ggml-small.en.bin",
        download_url: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small.en.bin",
        browse_repo_url: "",
        onnx_files: &[],
        english_only: true,
        quantized: false,
    },
    ModelInfo {
        key: "parakeet-tdt-v2",
        label: "Parakeet TDT v2 (~631 MB, blazing-fast CPU English)",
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
        label: "Moonshine Base EN (~274 MB, fast CPU English)",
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
        key: "moonshine-tiny.en",
        label: "Moonshine Tiny EN (~118 MB, instant low-power CPU English)",
        size_mb: 118,
        engine: ModelEngine::SherpaMoonshine,
        ggml_name: "",
        ggml_filename: "",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-tiny-en-int8/resolve/main/encode.int8.onnx",
        browse_repo_url: "https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-tiny-en-int8",
        onnx_files: MOONSHINE_TINY_EN_FILES,
        english_only: true,
        quantized: true,
    },
    ModelInfo {
        key: "small.en-q5",
        label: "Small EN Q5 (~190 MB, CPU-fast quantized English)",
        size_mb: 190,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "small.en-q5_1",
        ggml_filename: "ggml-small.en-q5_1.bin",
        download_url: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small.en-q5_1.bin",
        browse_repo_url: "",
        onnx_files: &[],
        english_only: true,
        quantized: true,
    },
    // Multilingual (GPU Whisper + CPU-instant Parakeet TDT v3 25-EU + CPU Whisper)
    ModelInfo {
        key: "large-v3-turbo",
        label: "Large v3 Turbo (~1.6 GB, multilingual, near-large accuracy)",
        size_mb: 1620,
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
        key: "large-v3-turbo-q5",
        label: "Large v3 Turbo Q5 (~574 MB, quantized fast, low RAM/VRAM)",
        size_mb: 574,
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
        key: "medium",
        label: "Medium (~1.5 GB, multilingual)",
        size_mb: 1530,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "medium",
        ggml_filename: "ggml-medium.bin",
        download_url: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-medium.bin",
        browse_repo_url: "",
        onnx_files: &[],
        english_only: false,
        quantized: false,
    },
    ModelInfo {
        key: "parakeet-tdt-v3",
        label: "Parakeet TDT v3 (~640 MB, blazing-fast CPU, 16 verified European languages)",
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
        key: "small",
        label: "Small (~950 MB, multilingual)",
        size_mb: 970,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "small",
        ggml_filename: "ggml-small.bin",
        download_url: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small.bin",
        browse_repo_url: "",
        onnx_files: &[],
        english_only: false,
        quantized: false,
    },
    ModelInfo {
        key: "small-q5",
        label: "Small Q5 (~190 MB, CPU-fast quantized multilingual)",
        size_mb: 190,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "small-q5_1",
        ggml_filename: "ggml-small-q5_1.bin",
        download_url: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small-q5_1.bin",
        browse_repo_url: "",
        onnx_files: &[],
        english_only: false,
        quantized: true,
    },
    ModelInfo {
        key: "base",
        label: "Base (~300 MB, multilingual)",
        size_mb: 290,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "base",
        ggml_filename: "ggml-base.bin",
        download_url: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.bin",
        browse_repo_url: "",
        onnx_files: &[],
        english_only: false,
        quantized: false,
    },
    ModelInfo {
        key: "base-q5",
        label: "Base Q5 (~60 MB, ultra-lightweight CPU)",
        size_mb: 60,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "base-q5_1",
        ggml_filename: "ggml-base-q5_1.bin",
        download_url: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base-q5_1.bin",
        browse_repo_url: "",
        onnx_files: &[],
        english_only: false,
        quantized: true,
    },
    ModelInfo {
        key: "tiny",
        label: "Tiny (~150 MB, fastest, least accurate)",
        size_mb: 150,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "tiny",
        ggml_filename: "ggml-tiny.bin",
        download_url: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny.bin",
        browse_repo_url: "",
        onnx_files: &[],
        english_only: false,
        quantized: false,
    },
    ModelInfo {
        key: "large-v3",
        label: "Large v3 (~3.1 GB, highest accuracy)",
        size_mb: 3090,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "large-v3",
        ggml_filename: "ggml-large-v3.bin",
        download_url: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-large-v3.bin",
        browse_repo_url: "",
        onnx_files: &[],
        english_only: false,
        quantized: false,
    },
];

pub const MODEL_SIZES_MB: [(&str, u64); 17] = [
    ("distil-large-v3", 1510),
    ("distil-medium.en", 750),
    ("distil-small.en", 330),
    ("parakeet-tdt-v2", 631),
    ("moonshine-base.en", 274),
    ("moonshine-tiny.en", 118),
    ("small.en-q5", 190),
    ("large-v3-turbo", 1620),
    ("large-v3-turbo-q5", 574),
    ("medium", 1530),
    ("parakeet-tdt-v3", 640),
    ("small", 970),
    ("small-q5", 190),
    ("base", 290),
    ("base-q5", 60),
    ("tiny", 150),
    ("large-v3", 3090),
];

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
        .unwrap_or("base")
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
        assert_eq!(MODELS.len(), 17);
        let dir = Path::new("/tmp/models");
        assert_eq!(
            whispercpp_model_path(dir, "distil-large-v3"),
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
            PathBuf::from("/tmp/models/whispercpp/ggml-base.bin")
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
            model_engine("moonshine-tiny.en"),
            ModelEngine::SherpaMoonshine
        );
        assert_eq!(PARAKEET_V3_LANGUAGES.len(), 16);
        assert!(is_parakeet_v3_language("bg"));
        assert!(is_parakeet_v3_language("de"));
        assert!(!is_parakeet_v3_language("el"));
        assert!(!is_parakeet_v3_language("sv"));
        assert!(!is_parakeet_v3_language("da"));
        assert!(!is_parakeet_v3_language("ja"));
        for code in PARAKEET_V3_LANGUAGES {
            assert!(
                crate::settings::supported_language_name(code).is_some(),
                "Parakeet v3 language {code} must exist in LANGUAGE_TIERS"
            );
        }
        assert_eq!(
            model_info("tiny").unwrap().download_url,
            "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny.bin"
        );
        assert_eq!(
            model_info("distil-large-v3").unwrap().browse_url(),
            "https://huggingface.co/ggerganov/whisper.cpp/blob/main/ggml-large-v3-turbo.bin"
        );
        assert_eq!(
            model_info("parakeet-tdt-v2").unwrap().browse_url(),
            "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8"
        );
    }

    #[test]
    fn memory_checks() {
        assert_eq!(required_memory_mb("tiny"), 495);
        assert!(looks_like_memory_error("std::bad_alloc in whisper"));
        assert!(!looks_like_memory_error("network timeout"));
        let msg = low_memory_warning(1024, 2048);
        assert!(msg.contains("1.0 GB free"));
        assert!(msg.contains("2.0 GB"));
    }
}
