//! Model metadata, GGML/ONNX filename & download URL mapping, SHA-256 verification metadata,
//! and memory checks.

use std::path::{Path, PathBuf};

use crate::tinypacks::tiny_pack;

pub const LOW_MEMORY_LOAD_TEXT: &str = "Not enough free memory to load the speech model. Close some programs, or pick a smaller option in Eqho -> Language.";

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
    /// Multi-file NVIDIA Canary-1B-v2 encoder-decoder ONNX model (`sherpa-onnx`, `feature_dim=128`).
    SherpaCanary,
    /// Multi-file Cohere Transcribe 2.0 Nano ONNX model (`sherpa-onnx` post-2.0.4, `feature_dim=128`).
    SherpaCohereTranscribe,
    /// Multi-file NVIDIA/AI4Bharat NeMo EncDec CTC ONNX model (`sherpa-onnx`, `feature_dim=80`).
    SherpaNemoCtc,
    /// Multi-file k2-fsa Zipformer transducer ONNX model (`sherpa-onnx`, `feature_dim=80`).
    SherpaZipformer,
    /// TinyASR language pack (`crate::tinypacks`), pure Rust on the CPU via the crate `eqho-tiny`.
    TinyAsr,
    /// Cohere Transcribe 2.0 as a GGUF file via `transcribe.cpp`, on the graphics card.
    TranscribeCpp,
}

/// One downloadable file inside a multi-file ONNX speech model directory.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ModelFile {
    pub filename: &'static str,
    /// Primary download URL (GitHub Releases `damt-xyz/eqho-models` for mirrored models).
    pub download_url: &'static str,
    /// Fallback download URL (pinned Hugging Face commit) tried when `download_url` fails.
    pub fallback_url: &'static str,
    /// Optional lowercase hex SHA-256 checksum verified before activating the downloaded file.
    pub sha256: &'static str,
    /// SHA-256 of the file at `fallback_url` when it is packed differently there (empty = the same).
    pub fallback_sha256: &'static str,
    /// Approximate size in MiB (used for combined multi-file download progress weighting).
    pub size_mb: u64,
    /// Minimum valid cached byte count to distinguish a real artifact from an empty/corrupt file.
    pub min_bytes: u64,
}

impl ModelFile {
    /// Checksum of the file at [`Self::fallback_url`].
    #[must_use]
    pub const fn sha256_at_fallback(&self) -> &'static str {
        if self.fallback_sha256.is_empty() {
            self.sha256
        } else {
            self.fallback_sha256
        }
    }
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
    /// Optional secondary mirror URL for single-file GGML downloads when `download_url` fails.
    pub fallback_url: &'static str,
    /// Optional lowercase hex SHA-256 verified before activating a single-file GGML download.
    pub sha256: &'static str,
    pub browse_repo_url: &'static str,
    /// Underlying upstream model name for attribution (shown in the (i) details panel).
    pub source_name: &'static str,
    /// Upstream model license tag (e.g. `"CC-BY-4.0"`, `"MIT"`, `"Apache-2.0"`).
    pub license: &'static str,
    /// Non-empty for multi-file `sherpa-onnx` models.
    pub onnx_files: &'static [ModelFile],
    pub english_only: bool,
    pub quantized: bool,
}

const PARAKEET_110M_EN_FILES: &[ModelFile] = &[
    ModelFile {
        filename: "encoder.int8.onnx",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/english-flash-v1/encoder.int8.onnx",
        fallback_url: "https://huggingface.co/punitd/sherpa-onnx-nemo-parakeet_tdt_transducer_110m-en-36000-int8/resolve/66a4fa70643dc7ce25c9b38b2f87e1b35ddad33d/encoder.int8.onnx",
        sha256: "0f35509ddeb9b39002fb077d979a9fe74f06eb0bc4dd5c34f512f82e5111d657",
        fallback_sha256: "",
        size_mb: 125,
        min_bytes: 50_000_000,
    },
    ModelFile {
        filename: "decoder.int8.onnx",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/english-flash-v1/decoder.int8.onnx",
        fallback_url: "https://huggingface.co/punitd/sherpa-onnx-nemo-parakeet_tdt_transducer_110m-en-36000-int8/resolve/66a4fa70643dc7ce25c9b38b2f87e1b35ddad33d/decoder.int8.onnx",
        sha256: "f7c331c5504c2e593c76ed22b728e3f554af6c4a383dde862e719ced08b1da19",
        fallback_sha256: "",
        size_mb: 4,
        min_bytes: 1_000_000,
    },
    ModelFile {
        filename: "joiner.int8.onnx",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/english-flash-v1/joiner.int8.onnx",
        fallback_url: "https://huggingface.co/punitd/sherpa-onnx-nemo-parakeet_tdt_transducer_110m-en-36000-int8/resolve/66a4fa70643dc7ce25c9b38b2f87e1b35ddad33d/joiner.int8.onnx",
        sha256: "bf7dff69e9f2cdbe9943d70da358f38b361c115ba0105bae7e908e0d6ec782f6",
        fallback_sha256: "",
        size_mb: 1,
        min_bytes: 500_000,
    },
    ModelFile {
        filename: "tokens.txt",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/english-flash-v1/tokens.txt",
        fallback_url: "https://huggingface.co/punitd/sherpa-onnx-nemo-parakeet_tdt_transducer_110m-en-36000-int8/resolve/66a4fa70643dc7ce25c9b38b2f87e1b35ddad33d/tokens.txt",
        sha256: "450e56bd2f036fe5b6aa821865838cc5aa9d8b0106134ce9a9ba0664abe6cd10",
        fallback_sha256: "",
        size_mb: 1,
        min_bytes: 1_000,
    },
];

const PARAKEET_V2_FILES: &[ModelFile] = &[
    ModelFile {
        filename: "encoder.int8.onnx",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/english-turbo-v1/encoder.int8.onnx",
        fallback_url: "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8/resolve/84b478d541cdbf0c296a7ab5f1e20a6f8f998114/encoder.int8.onnx",
        sha256: "92a10bd9c23936ea0566c29f963bc57c2a5df4261b6a8921c39abea66557ca8b",
        fallback_sha256: "",
        size_mb: 622,
        min_bytes: 100_000_000,
    },
    ModelFile {
        filename: "decoder.int8.onnx",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/english-turbo-v1/decoder.int8.onnx",
        fallback_url: "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8/resolve/84b478d541cdbf0c296a7ab5f1e20a6f8f998114/decoder.int8.onnx",
        sha256: "4d097bae3bac5c96018d5293ba39f1b657296102b142affda40378f38b020f41",
        fallback_sha256: "",
        size_mb: 7,
        min_bytes: 1_000_000,
    },
    ModelFile {
        filename: "joiner.int8.onnx",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/english-turbo-v1/joiner.int8.onnx",
        fallback_url: "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8/resolve/84b478d541cdbf0c296a7ab5f1e20a6f8f998114/joiner.int8.onnx",
        sha256: "77a29f3e5ac7d37074e0af465391b80f314015d5b97f0f90c6c7767f1d56f428",
        fallback_sha256: "",
        size_mb: 2,
        min_bytes: 500_000,
    },
    ModelFile {
        filename: "tokens.txt",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/english-turbo-v1/tokens.txt",
        fallback_url: "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8/resolve/84b478d541cdbf0c296a7ab5f1e20a6f8f998114/tokens.txt",
        sha256: "ec182b70dd42113aff6c5372c75cac58c952443eb22322f57bbd7f53977d497d",
        fallback_sha256: "",
        size_mb: 1,
        min_bytes: 1_000,
    },
];

const PARAKEET_V3_FILES: &[ModelFile] = &[
    ModelFile {
        filename: "encoder.int8.onnx",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/european-turbo-v1/encoder.int8.onnx",
        fallback_url: "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/47ae16ffe8296c615b38407145d645adf5f9e8c0/encoder.int8.onnx",
        sha256: "269c3819b33395c9a85b68afa6378d76cb52ccb2f38cb9e657285c23e0a1ebe8",
        fallback_sha256: "",
        size_mb: 622,
        min_bytes: 100_000_000,
    },
    ModelFile {
        filename: "decoder.int8.onnx",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/european-turbo-v1/decoder.int8.onnx",
        fallback_url: "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/47ae16ffe8296c615b38407145d645adf5f9e8c0/decoder.int8.onnx",
        sha256: "0222a86147299d4dee90edf95b6d13827edb42ad8b7c9cf0b2582f030937c0b5",
        fallback_sha256: "",
        size_mb: 11,
        min_bytes: 1_000_000,
    },
    ModelFile {
        filename: "joiner.int8.onnx",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/european-turbo-v1/joiner.int8.onnx",
        fallback_url: "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/47ae16ffe8296c615b38407145d645adf5f9e8c0/joiner.int8.onnx",
        sha256: "cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98",
        fallback_sha256: "",
        size_mb: 6,
        min_bytes: 1_000_000,
    },
    ModelFile {
        filename: "tokens.txt",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/european-turbo-v1/tokens.txt",
        fallback_url: "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/47ae16ffe8296c615b38407145d645adf5f9e8c0/tokens.txt",
        sha256: "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d",
        fallback_sha256: "",
        size_mb: 1,
        min_bytes: 1_000,
    },
];

const MOONSHINE_BASE_EN_FILES: &[ModelFile] = &[
    ModelFile {
        filename: "preprocess.onnx",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-base-en-int8/resolve/main/preprocess.onnx",
        fallback_url: "",
        sha256: "",
        fallback_sha256: "",
        size_mb: 13,
        min_bytes: 1_000_000,
    },
    ModelFile {
        filename: "encode.int8.onnx",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-base-en-int8/resolve/main/encode.int8.onnx",
        fallback_url: "",
        sha256: "",
        fallback_sha256: "",
        size_mb: 48,
        min_bytes: 10_000_000,
    },
    ModelFile {
        filename: "uncached_decode.int8.onnx",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-base-en-int8/resolve/main/uncached_decode.int8.onnx",
        fallback_url: "",
        sha256: "",
        fallback_sha256: "",
        size_mb: 117,
        min_bytes: 20_000_000,
    },
    ModelFile {
        filename: "cached_decode.int8.onnx",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-base-en-int8/resolve/main/cached_decode.int8.onnx",
        fallback_url: "",
        sha256: "",
        fallback_sha256: "",
        size_mb: 95,
        min_bytes: 20_000_000,
    },
    ModelFile {
        filename: "tokens.txt",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-base-en-int8/resolve/main/tokens.txt",
        fallback_url: "",
        sha256: "",
        fallback_sha256: "",
        size_mb: 1,
        min_bytes: 1_000,
    },
];

const CANARY_1B_V2_FILES: &[ModelFile] = &[
    ModelFile {
        filename: "encoder.int8.onnx",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/canary-1b-v2-v1/encoder.int8.onnx",
        fallback_url: "https://huggingface.co/Sarphix/canary-1b-v2-sherpa-onnx-int8/resolve/main/encoder.int8.onnx",
        sha256: "0d8f349aaa015d47c81d88c4ba3a5461c19bc09ebb72bf4c61698eec9f09e968",
        fallback_sha256: "",
        size_mb: 818,
        min_bytes: 100_000_000,
    },
    ModelFile {
        filename: "decoder.int8.onnx",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/canary-1b-v2-v1/decoder.int8.onnx",
        fallback_url: "https://huggingface.co/Sarphix/canary-1b-v2-sherpa-onnx-int8/resolve/main/decoder.int8.onnx",
        sha256: "e68d839a8939a0c1d55d03fd5c6e6d3f113cfc97038027ffe566b8e3a4be2cd8",
        fallback_sha256: "",
        size_mb: 533,
        min_bytes: 100_000_000,
    },
    ModelFile {
        filename: "tokens.txt",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/canary-1b-v2-v1/tokens.txt",
        fallback_url: "https://huggingface.co/Sarphix/canary-1b-v2-sherpa-onnx-int8/resolve/main/tokens.txt",
        sha256: "399db68418b655f50275779cfe425c55a5ef6dda12cf38375d709566927ef513",
        fallback_sha256: "",
        size_mb: 1,
        min_bytes: 1_000,
    },
];

const COHERE_NANO_FILES: &[ModelFile] = &[
    ModelFile {
        filename: "cohere-encoder.int8.onnx",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/cohere-transcribe-2.0-nano-v1/cohere-encoder.int8.onnx",
        fallback_url: "",
        sha256: "7625f9d004119645e2060e4838ac89eeece62b7908d69b210a4d33af56723104",
        fallback_sha256: "",
        size_mb: 720,
        min_bytes: 100_000_000,
    },
    ModelFile {
        filename: "cohere-decoder.int8.onnx",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/cohere-transcribe-2.0-nano-v1/cohere-decoder.int8.onnx",
        fallback_url: "",
        sha256: "2cf352c3c11f894d5bee528a5adbaa66751dd541655996085e3fb0d7a52ed706",
        fallback_sha256: "",
        size_mb: 191,
        min_bytes: 50_000_000,
    },
    ModelFile {
        filename: "tokens.txt",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/cohere-transcribe-2.0-nano-v1/tokens.txt",
        fallback_url: "",
        sha256: "21ab6cd6f8e45f78021764f2e904e66434ff3a82508463a7f0a218eada320899",
        fallback_sha256: "",
        size_mb: 1,
        min_bytes: 1_000,
    },
];

const ARABIC_FASTCONFORMER_FILES: &[ModelFile] = &[
    ModelFile {
        filename: "model.int8.onnx",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/arabic-fastconformer-v1/model.int8.onnx",
        fallback_url: "",
        sha256: "912732c8bc49e389ecd9e9223d258d70b879a2acebc8cd6e443e9f888bf50401",
        fallback_sha256: "",
        size_mb: 126,
        min_bytes: 50_000_000,
    },
    ModelFile {
        filename: "tokens.txt",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/arabic-fastconformer-v1/tokens.txt",
        fallback_url: "",
        sha256: "b5d39b52143723e71d997ed5dd8a68aa5facbd0a7c84a47669f83b0033d33164",
        fallback_sha256: "",
        size_mb: 1,
        min_bytes: 1_000,
    },
];

const INDICCONFORMER_HI_FILES: &[ModelFile] = &[
    ModelFile {
        filename: "model.int8.onnx",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/indicconformer-hi-v1/model.int8.onnx",
        fallback_url: "",
        sha256: "f52f61f264638dac41df0e6d3ac2b38df7ae61e7a069a56409119c10579bbb13",
        fallback_sha256: "",
        size_mb: 131,
        min_bytes: 50_000_000,
    },
    ModelFile {
        filename: "tokens.txt",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/indicconformer-hi-v1/tokens.txt",
        fallback_url: "",
        sha256: "152e58dc9469feb8f74fb006245616ad7cd91b3f7a5ace72ec53f970db10c981",
        fallback_sha256: "",
        size_mb: 1,
        min_bytes: 1_000,
    },
];

const REAZONSPEECH_JA_FILES: &[ModelFile] = &[
    ModelFile {
        filename: "encoder.int8.onnx",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/reazonspeech-ja-v1/encoder.int8.onnx",
        fallback_url: "",
        sha256: "2c7bd08a8a99f9ddd0d9e458456577b1f6279214e51426f114f9eced44c54e1d",
        fallback_sha256: "",
        size_mb: 148,
        min_bytes: 50_000_000,
    },
    ModelFile {
        filename: "decoder.int8.onnx",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/reazonspeech-ja-v1/decoder.int8.onnx",
        fallback_url: "",
        sha256: "8f0bff94d38797b03b762634ed03211a8e303d06cc4603cdd0cf4199d6eb1485",
        fallback_sha256: "",
        size_mb: 3,
        min_bytes: 500_000,
    },
    ModelFile {
        filename: "joiner.int8.onnx",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/reazonspeech-ja-v1/joiner.int8.onnx",
        fallback_url: "",
        sha256: "49cc7ea1d3d35a40a27442db5e89996da64bf0e683a903dce76e99e57a12e4de",
        fallback_sha256: "",
        size_mb: 3,
        min_bytes: 500_000,
    },
    ModelFile {
        filename: "tokens.txt",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/reazonspeech-ja-v1/tokens.txt",
        fallback_url: "",
        sha256: "2c3ac659818a48a0c04010e0593bbc4d7c8a24a054340b01131499c05fd52def",
        fallback_sha256: "",
        size_mb: 1,
        min_bytes: 1_000,
    },
];

/// Name of the model file of [`COHERE_KEY`].
pub const COHERE_GGUF_FILE: &str = "cohere-transcribe-2.0-Q5_K_M.gguf";
/// The big Cohere model for graphics cards.
pub const COHERE_KEY: &str = "cohere-transcribe-2.0-q5";

const COHERE_FILES: &[ModelFile] = &[
    ModelFile {
        filename: COHERE_GGUF_FILE,
        download_url: "https://huggingface.co/handy-computer/cohere-transcribe-2.0-gguf/resolve/c5ee570b152bafdede71a08da15a10526d889209/cohere-transcribe-2.0-Q5_K_M.gguf",
        fallback_url: "",
        sha256: "dc4636fdfaee6f073eedc9f596277571b0d8ae978d5cb350aea1b68f9b1d6c72",
        fallback_sha256: "",
        size_mb: 1584,
        min_bytes: 1_600_000_000,
    },
    // The speech detector, the same file as in every TinyASR language pack.
    crate::tinypacks::TINY_PACKS[0].files[1],
];

/// ISO 639-1 codes empirically verified on NVIDIA Parakeet TDT 0.6B v3 (`<= 14%` WER).
pub const PARAKEET_V3_LANGUAGES: &[&str] = &[
    "bg", "cs", "de", "en", "es", "fi", "fr", "hr", "it", "nl", "pl", "pt", "ro", "ru", "sk", "uk",
];

/// ISO 639-1 codes empirically verified on NVIDIA Canary-1B-v2 `int8` (`<= 14%` WER).
pub const CANARY_V2_LANGUAGES: &[&str] = &["cs", "da", "hr", "ro", "sl", "sv"];

/// ISO 639-1 codes empirically verified on Cohere Transcribe 2.0 Nano `int8` (`<= 9%` WER/CER;
/// Mandarin `zh` is explicitly excluded due to an `int8` decoder repetition bug).
pub const COHERE_NANO_LANGUAGES: &[&str] = &["ar", "el", "ja", "ko", "vi"];

/// The languages of Cohere Transcribe 2.0 ([`COHERE_KEY`]).
pub const COHERE_LANGUAGES: &[&str] = &[
    "ar", "de", "el", "en", "es", "fr", "it", "ja", "ko", "nl", "pl", "pt", "vi", "zh",
];

/// Whether Cohere Transcribe 2.0 knows `lang`.
#[must_use]
pub fn is_cohere_language(lang: &str) -> bool {
    let norm = lang.trim();
    COHERE_LANGUAGES
        .iter()
        .any(|code| code.eq_ignore_ascii_case(norm))
}

/// Returns `true` when `lang` is one of the 16 empirically verified European languages for Parakeet TDT v3.
#[must_use]
pub fn is_parakeet_v3_language(lang: &str) -> bool {
    let norm = lang.trim();
    PARAKEET_V3_LANGUAGES
        .iter()
        .any(|code| code.eq_ignore_ascii_case(norm))
}

/// Returns `true` when `lang` is empirically verified on NVIDIA Canary-1B-v2 `int8`.
#[must_use]
pub fn is_canary_v2_language(lang: &str) -> bool {
    let norm = lang.trim();
    CANARY_V2_LANGUAGES
        .iter()
        .any(|code| code.eq_ignore_ascii_case(norm))
}

/// Returns `true` when `lang` is empirically verified on Cohere Transcribe 2.0 Nano `int8`.
#[must_use]
pub fn is_cohere_nano_language(lang: &str) -> bool {
    let norm = lang.trim();
    COHERE_NANO_LANGUAGES
        .iter()
        .any(|code| code.eq_ignore_ascii_case(norm))
}

/// Curated 19-model commercial speech catalog empirically verified on 200-clip FLEURS tests
/// (`<= 14%` WER/CER across all 32 supported languages).
pub const MODELS: &[ModelInfo] = &[
    // English-optimized
    ModelInfo {
        key: "medium.en",
        label: "English Ultra (1.5 GB, full-precision 24-layer GPU English)",
        size_mb: 1462,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "medium.en",
        ggml_filename: "ggml-medium.en.bin",
        download_url: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-medium.en.bin",
        fallback_url: "",
        sha256: "",
        browse_repo_url: "",
        source_name: "OpenAI Whisper Medium English",
        license: "MIT",
        onnx_files: &[],
        english_only: true,
        quantized: false,
    },
    ModelInfo {
        key: "parakeet-tdt-v2",
        label: "English Turbo (631 MB, blazing-fast CPU English)",
        size_mb: 631,
        engine: ModelEngine::SherpaParakeetTdt,
        ggml_name: "",
        ggml_filename: "",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/english-turbo-v1/encoder.int8.onnx",
        fallback_url: "",
        sha256: "",
        browse_repo_url: "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8",
        source_name: "NVIDIA Parakeet TDT 0.6B v2",
        license: "CC-BY-4.0",
        onnx_files: PARAKEET_V2_FILES,
        english_only: true,
        quantized: true,
    },
    ModelInfo {
        key: "parakeet-110m-en",
        label: "English Flash (130 MB, very fast small English)",
        size_mb: 130,
        engine: ModelEngine::SherpaParakeetTdt,
        ggml_name: "",
        ggml_filename: "",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/english-flash-v1/encoder.int8.onnx",
        fallback_url: "",
        sha256: "",
        browse_repo_url: "https://huggingface.co/punitd/sherpa-onnx-nemo-parakeet_tdt_transducer_110m-en-36000-int8",
        source_name: "NVIDIA Parakeet TDT 110M",
        license: "CC-BY-4.0",
        onnx_files: PARAKEET_110M_EN_FILES,
        english_only: true,
        quantized: true,
    },
    ModelInfo {
        key: "moonshine-base.en",
        label: "English Light (274 MB, fast lightweight CPU English)",
        size_mb: 274,
        engine: ModelEngine::SherpaMoonshine,
        ggml_name: "",
        ggml_filename: "",
        download_url: "https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-base-en-int8/resolve/main/encode.int8.onnx",
        fallback_url: "",
        sha256: "",
        browse_repo_url: "https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-base-en-int8",
        source_name: "Useful Sensors Moonshine Base EN",
        license: "MIT",
        onnx_files: MOONSHINE_BASE_EN_FILES,
        english_only: true,
        quantized: true,
    },
    ModelInfo {
        key: "small.en-q5",
        label: "English Mini (181 MB, compact Whisper English)",
        size_mb: 181,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "small.en-q5_1",
        ggml_filename: "ggml-small.en-q5_1.bin",
        download_url: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small.en-q5_1.bin",
        fallback_url: "",
        sha256: "",
        browse_repo_url: "",
        source_name: "OpenAI Whisper Small English (Q5)",
        license: "MIT",
        onnx_files: &[],
        english_only: true,
        quantized: true,
    },
    // Multilingual & European
    ModelInfo {
        key: "large-v3-turbo-q5",
        label: "Global Balanced (547 MB, everyday GPU multilingual)",
        size_mb: 547,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "large-v3-turbo-q5_0",
        ggml_filename: "ggml-large-v3-turbo-q5_0.bin",
        download_url: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-large-v3-turbo-q5_0.bin",
        fallback_url: "",
        sha256: "",
        browse_repo_url: "",
        source_name: "OpenAI Whisper Large v3 Turbo (Q5)",
        license: "MIT",
        onnx_files: &[],
        english_only: false,
        quantized: true,
    },
    ModelInfo {
        key: "large-v3-turbo",
        label: "Global Turbo (1.5 GB, full-precision fast GPU multilingual)",
        size_mb: 1549,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "large-v3-turbo",
        ggml_filename: "ggml-large-v3-turbo.bin",
        download_url: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-large-v3-turbo.bin",
        fallback_url: "",
        sha256: "",
        browse_repo_url: "",
        source_name: "OpenAI Whisper Large v3 Turbo",
        license: "MIT",
        onnx_files: &[],
        english_only: false,
        quantized: false,
    },
    ModelInfo {
        key: "large-v3",
        label: "Global Ultra (2.9 GB, flagship 32-layer GPU multilingual)",
        size_mb: 2952,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "large-v3",
        ggml_filename: "ggml-large-v3.bin",
        download_url: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-large-v3.bin",
        fallback_url: "",
        sha256: "",
        browse_repo_url: "",
        source_name: "OpenAI Whisper Large v3",
        license: "MIT",
        onnx_files: &[],
        english_only: false,
        quantized: false,
    },
    ModelInfo {
        key: "parakeet-tdt-v3",
        label: "European Turbo (640 MB, fast CPU, 16 European languages)",
        size_mb: 640,
        engine: ModelEngine::SherpaParakeetTdt,
        ggml_name: "",
        ggml_filename: "",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/european-turbo-v1/encoder.int8.onnx",
        fallback_url: "",
        sha256: "",
        browse_repo_url: "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8",
        source_name: "NVIDIA Parakeet TDT 0.6B v3",
        license: "CC-BY-4.0",
        onnx_files: PARAKEET_V3_FILES,
        english_only: false,
        quantized: true,
    },
    ModelInfo {
        key: "small-q5",
        label: "Global Mini (181 MB, compact multilingual download)",
        size_mb: 181,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "small-q5_1",
        ggml_filename: "ggml-small-q5_1.bin",
        download_url: "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small-q5_1.bin",
        fallback_url: "",
        sha256: "",
        browse_repo_url: "",
        source_name: "OpenAI Whisper Small (Q5)",
        license: "MIT",
        onnx_files: &[],
        english_only: false,
        quantized: true,
    },
    // Verified high-accuracy multilingual & language-specialist models
    ModelInfo {
        key: "canary-1b-v2",
        label: "European High (1.4 GB, sharp European accuracy on CPU)",
        size_mb: 1352,
        engine: ModelEngine::SherpaCanary,
        ggml_name: "",
        ggml_filename: "",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/canary-1b-v2-v1/encoder.int8.onnx",
        fallback_url: "",
        sha256: "",
        browse_repo_url: "https://huggingface.co/Sarphix/canary-1b-v2-sherpa-onnx-int8",
        source_name: "NVIDIA Canary-1B-v2 (INT8)",
        license: "CC-BY-4.0",
        onnx_files: CANARY_1B_V2_FILES,
        english_only: false,
        quantized: true,
    },
    ModelInfo {
        key: "cohere-transcribe-2.0-nano",
        label: "Global High (912 MB, sharp Arabic, Greek, Japanese, Korean & Vietnamese)",
        size_mb: 912,
        engine: ModelEngine::SherpaCohereTranscribe,
        ggml_name: "",
        ggml_filename: "",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/cohere-transcribe-2.0-nano-v1/cohere-encoder.int8.onnx",
        fallback_url: "",
        sha256: "",
        browse_repo_url: "https://huggingface.co/CohereLabs/cohere-transcribe-03-2026",
        source_name: "Cohere Transcribe 2.0 Nano (INT8)",
        license: "Apache-2.0",
        onnx_files: COHERE_NANO_FILES,
        english_only: false,
        quantized: true,
    },
    ModelInfo {
        key: COHERE_KEY,
        label: "Global High for graphics cards (1.6 GB, 14 languages)",
        size_mb: 1586,
        engine: ModelEngine::TranscribeCpp,
        ggml_name: "",
        ggml_filename: "",
        download_url: COHERE_FILES[0].download_url,
        fallback_url: "",
        sha256: "",
        browse_repo_url: "https://huggingface.co/CohereLabs/cohere-transcribe-2.0",
        source_name: "Cohere Transcribe 2.0 (Q5)",
        license: "Apache-2.0",
        onnx_files: COHERE_FILES,
        english_only: false,
        quantized: true,
    },
    ModelInfo {
        key: "kb-whisper-large-sv-q5",
        label: "Swedish High (1.0 GB, KBLab National Library Swedish)",
        size_mb: 1031,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "kb-whisper-large-sv-q5_0",
        ggml_filename: "ggml-kb-whisper-large-sv-q5_0.bin",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/kb-whisper-large-sv-v1/ggml-kb-whisper-large-sv-q5_0.bin",
        fallback_url: "https://huggingface.co/KBLab/kb-whisper-large/resolve/main/ggml-model-q5_0.bin",
        sha256: "6d2863812d7410322bb7d8647a5c7260761300fa946714c9ed66d22bb30bcb19",
        browse_repo_url: "https://huggingface.co/KBLab/kb-whisper-large",
        source_name: "KBLab Whisper Large Swedish (Q5)",
        license: "Apache-2.0",
        onnx_files: &[],
        english_only: false,
        quantized: true,
    },
    ModelInfo {
        key: "nb-whisper-large-no-q5",
        label: "Norwegian High (1.0 GB, NbAiLab National Library Norwegian)",
        size_mb: 1031,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "nb-whisper-large-no-q5_0",
        ggml_filename: "ggml-nb-whisper-large-no-q5_0.bin",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/nb-whisper-large-no-v1/ggml-nb-whisper-large-no-q5_0.bin",
        fallback_url: "https://huggingface.co/NbAiLab/nb-whisper-large/resolve/main/ggml-model-q5_0.bin",
        sha256: "feb5951ae694a62cfeb81fb501f6cfa8cc50d96bcddb1e4e8215f7006bac23a2",
        browse_repo_url: "https://huggingface.co/NbAiLab/nb-whisper-large",
        source_name: "NbAiLab Whisper Large Norwegian (Q5)",
        license: "Apache-2.0",
        onnx_files: &[],
        english_only: false,
        quantized: true,
    },
    ModelInfo {
        key: "buzzasr-macedonian-q5",
        label: "Macedonian High (1.0 GB, BuzzASR Macedonian)",
        size_mb: 1031,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "macedonian-buzzasr-q5_0",
        ggml_filename: "ggml-macedonian-buzzasr-q5_0.bin",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/buzzasr-macedonian-v1/ggml-macedonian-buzzasr-q5_0.bin",
        fallback_url: "https://huggingface.co/Chatsum/macedonian-whisper-large-v3-ggml/resolve/main/ggml-model-q5_0.bin",
        sha256: "49c81024a4ad012b54c6a118afb018a31f5a368e628175e527d884bb6cffff4b",
        browse_repo_url: "https://huggingface.co/BuzzASR/macedonian",
        source_name: "BuzzASR Macedonian Whisper Large (Q5)",
        license: "MIT",
        onnx_files: &[],
        english_only: false,
        quantized: true,
    },
    ModelInfo {
        key: "cminja-serbian-q5",
        label: "Serbian High (514 MB, dedicated Serbian Whisper Medium)",
        size_mb: 514,
        engine: ModelEngine::WhisperCpp,
        ggml_name: "cminja-whisper-ft-medium-sr-q5_0",
        ggml_filename: "ggml-cminja-whisper-ft-medium-sr-q5_0.bin",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/cminja-serbian-v1/ggml-cminja-whisper-ft-medium-sr-q5_0.bin",
        fallback_url: "",
        sha256: "270380ec2a3103ee56b97eef03a8c22eef565ba45f1dc4d8e445d4b7892703bd",
        browse_repo_url: "https://huggingface.co/cminja/whisper-ft-medium-sr",
        source_name: "Whisper Medium Serbian (cminja, Q5)",
        license: "MIT",
        onnx_files: &[],
        english_only: false,
        quantized: true,
    },
    ModelInfo {
        key: "arabic-fastconformer",
        label: "Arabic Light (127 MB, fast lightweight Arabic CPU)",
        size_mb: 127,
        engine: ModelEngine::SherpaNemoCtc,
        ggml_name: "",
        ggml_filename: "",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/arabic-fastconformer-v1/model.int8.onnx",
        fallback_url: "",
        sha256: "",
        browse_repo_url: "https://huggingface.co/nvidia/stt_ar_fastconformer_hybrid_large_pc_v1.0",
        source_name: "NVIDIA FastConformer Arabic (INT8)",
        license: "CC-BY-4.0",
        onnx_files: ARABIC_FASTCONFORMER_FILES,
        english_only: false,
        quantized: true,
    },
    ModelInfo {
        key: "indicconformer-hi",
        label: "Hindi Light (132 MB, fast lightweight Hindi CPU)",
        size_mb: 132,
        engine: ModelEngine::SherpaNemoCtc,
        ggml_name: "",
        ggml_filename: "",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/indicconformer-hi-v1/model.int8.onnx",
        fallback_url: "",
        sha256: "",
        browse_repo_url: "https://huggingface.co/ai4bharat/indicconformer_stt_hi_hybrid_rnnt_large",
        source_name: "AI4Bharat IndicConformer Hindi (INT8)",
        license: "MIT",
        onnx_files: INDICCONFORMER_HI_FILES,
        english_only: false,
        quantized: true,
    },
    ModelInfo {
        key: "reazonspeech-ja",
        label: "Japanese Light (155 MB, fast lightweight Japanese CPU)",
        size_mb: 155,
        engine: ModelEngine::SherpaZipformer,
        ggml_name: "",
        ggml_filename: "",
        download_url: "https://github.com/damt-xyz/eqho-models/releases/download/reazonspeech-ja-v1/encoder.int8.onnx",
        fallback_url: "",
        sha256: "",
        browse_repo_url: "https://huggingface.co/reazon-research/reazonspeech-k2-v2",
        source_name: "ReazonSpeech Zipformer Japanese (INT8)",
        license: "Apache-2.0",
        onnx_files: REAZONSPEECH_JA_FILES,
        english_only: false,
        quantized: true,
    },
    tiny_model("tinyasr-ar", "TinyASR language pack: Arabic"),
    tiny_model(
        "tinyasr-bg-sr-hr-bs-sl-mk",
        "TinyASR language pack: Bulgarian, Serbian, Croatian, Bosnian, Slovenian, Macedonian",
    ),
    tiny_model("tinyasr-el", "TinyASR language pack: Greek"),
    tiny_model(
        "tinyasr-en-es-it-pt",
        "TinyASR language pack: English, Spanish, Italian, Portuguese",
    ),
    tiny_model("tinyasr-en-ru-uk", "TinyASR language pack: English, Russian, Ukrainian"),
    tiny_model("tinyasr-fa", "TinyASR language pack: Persian"),
    tiny_model("tinyasr-fr-de", "TinyASR language pack: French, German"),
    tiny_model("tinyasr-hi-mr-ur", "TinyASR language pack: Hindi, Marathi, Urdu"),
    tiny_model("tinyasr-hu-fi-et", "TinyASR language pack: Hungarian, Finnish, Estonian"),
    tiny_model("tinyasr-id-ms", "TinyASR language pack: Indonesian, Malay"),
    tiny_model("tinyasr-ja", "TinyASR language pack: Japanese"),
    tiny_model("tinyasr-ko", "TinyASR language pack: Korean"),
    tiny_model("tinyasr-lt-lv", "TinyASR language pack: Lithuanian, Latvian"),
    tiny_model(
        "tinyasr-nl-sv-no-da-is-af",
        "TinyASR language pack: Dutch, Swedish, Norwegian, Danish, Icelandic, Afrikaans",
    ),
    tiny_model("tinyasr-pl-cs-sk", "TinyASR language pack: Polish, Czech, Slovak"),
    tiny_model("tinyasr-ro-sq", "TinyASR language pack: Romanian, Albanian"),
    tiny_model("tinyasr-th-lo", "TinyASR language pack: Thai, Lao"),
    tiny_model("tinyasr-tr-az", "TinyASR language pack: Turkish, Azerbaijani"),
    tiny_model("tinyasr-vi", "TinyASR language pack: Vietnamese"),
    tiny_model("tinyasr-zh", "TinyASR language pack: Mandarin"),
];

/// Catalog entry of a language pack. The build stops when `key` is not in [`crate::tinypacks`].
const fn tiny_model(key: &'static str, label: &'static str) -> ModelInfo {
    let Some(pack) = tiny_pack(key) else {
        panic!("unknown language pack");
    };
    ModelInfo {
        key: pack.key,
        label,
        size_mb: pack.download_bytes.div_ceil(1024 * 1024),
        engine: ModelEngine::TinyAsr,
        ggml_name: "",
        ggml_filename: "",
        download_url: pack.files[0].download_url,
        fallback_url: pack.files[0].fallback_url,
        sha256: pack.files[0].sha256,
        browse_repo_url: "https://github.com/dkaraush/tinyasr",
        source_name: "TinyASR",
        license: "GPL-3.0-or-later",
        onnx_files: pack.files,
        english_only: false,
        quantized: true,
    }
}

pub const MODEL_SIZES_MB: [(&str, u64); 20] = [
    ("medium.en", 1462),
    ("parakeet-tdt-v2", 631),
    ("parakeet-110m-en", 130),
    ("moonshine-base.en", 274),
    ("small.en-q5", 181),
    ("large-v3-turbo-q5", 547),
    ("large-v3-turbo", 1549),
    ("large-v3", 2952),
    ("parakeet-tdt-v3", 640),
    ("small-q5", 181),
    ("canary-1b-v2", 1352),
    ("cohere-transcribe-2.0-nano", 912),
    (COHERE_KEY, 1586),
    ("kb-whisper-large-sv-q5", 1031),
    ("nb-whisper-large-no-q5", 1031),
    ("buzzasr-macedonian-q5", 1031),
    ("cminja-serbian-q5", 514),
    ("arabic-fastconformer", 127),
    ("indicconformer-hi", 132),
    ("reazonspeech-ja", 155),
];

/// Whisper models of version 0.9.5 that Eqho does not offer any more: key, file name and size. One that
/// is still on the PC keeps working until its owner downloads a newer one.
pub const EARLIER_MODELS: &[(&str, &str, u64)] = &[
    ("medium", "medium", 1460),
    ("small", "small", 465),
    ("distil-small.en", "small.en", 465),
    ("base", "base", 141),
    ("base-q5", "base-q5_1", 57),
    ("tiny", "tiny", 74),
];

fn earlier_model(model_key: &str) -> Option<&'static (&'static str, &'static str, u64)> {
    EARLIER_MODELS.iter().find(|m| m.0 == model_key)
}

/// Download size of a model in MB, 0 for an unknown one.
#[must_use]
pub fn speech_model_size_mb(model_key: &str) -> u64 {
    model_info(model_key)
        .map(|m| m.size_mb)
        .or_else(|| earlier_model(model_key).map(|m| m.2))
        .unwrap_or(0)
}

/// `true` for a model of an earlier version that is not offered any more, but still on this PC.
#[must_use]
pub fn is_earlier_model_cached(model_dir: &Path, model_key: &str) -> bool {
    earlier_model(model_key).is_some() && is_speech_model_cached(model_dir, model_key)
}

/// Map any current or legacy/removed speech model key onto a valid key in [`MODELS`].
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

/// Returns `true` when `model_key` is a folder with several files (everything except Whisper, which
/// is one file).
#[must_use]
pub fn is_onnx_speech_model(model_key: &str) -> bool {
    !matches!(model_engine(model_key), ModelEngine::WhisperCpp)
}

impl ModelInfo {
    /// Human-browsable upstream model page so clicking opens attribution/license info rather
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
        .or_else(|| earlier_model(model_key).map(|m| m.1))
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
        "Your computer is short on free memory (about {:.1} GB free; this speech model needs about {:.1} GB). Close some programs, or pick a smaller option in Eqho -> Language.",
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
        assert_eq!(MODEL_SIZES_MB.len(), 20);
        let packs = MODELS.iter().filter(|m| m.engine == ModelEngine::TinyAsr);
        assert_eq!(MODELS.len(), 20 + packs.count());
        for (k, sz) in MODEL_SIZES_MB {
            assert_eq!(model_info(k).unwrap().size_mb, sz);
        }
        let dir = Path::new("/tmp/models");
        assert_eq!(
            whispercpp_model_path(dir, "large-v3-turbo"),
            PathBuf::from("/tmp/models/whispercpp/ggml-large-v3-turbo.bin")
        );
        assert_eq!(
            whispercpp_model_path(dir, "cminja-serbian-q5"),
            PathBuf::from("/tmp/models/whispercpp/ggml-cminja-whisper-ft-medium-sr-q5_0.bin")
        );
        assert_eq!(
            whispercpp_model_path(dir, "kb-whisper-large-sv-q5"),
            PathBuf::from("/tmp/models/whispercpp/ggml-kb-whisper-large-sv-q5_0.bin")
        );
        assert_eq!(
            whispercpp_model_path(dir, "unknown-model"),
            PathBuf::from("/tmp/models/whispercpp/ggml-small-q5_1.bin")
        );
        assert_eq!(
            speech_model_storage_path(dir, "canary-1b-v2"),
            PathBuf::from("/tmp/models/onnx/canary-1b-v2")
        );
        assert_eq!(model_engine("canary-1b-v2"), ModelEngine::SherpaCanary);
        assert_eq!(
            model_engine("cohere-transcribe-2.0-nano"),
            ModelEngine::SherpaCohereTranscribe
        );
        assert_eq!(
            model_engine("arabic-fastconformer"),
            ModelEngine::SherpaNemoCtc
        );
        assert_eq!(model_engine("indicconformer-hi"), ModelEngine::SherpaNemoCtc);
        assert_eq!(
            model_engine("reazonspeech-ja"),
            ModelEngine::SherpaZipformer
        );
        assert!(is_canary_v2_language("da"));
        assert!(is_canary_v2_language("sl"));
        assert!(!is_canary_v2_language("el"));
        assert!(is_cohere_nano_language("ar"));
        assert!(is_cohere_nano_language("el"));
        assert!(!is_cohere_nano_language("zh"));
        for code in PARAKEET_V3_LANGUAGES
            .iter()
            .chain(CANARY_V2_LANGUAGES.iter())
            .chain(COHERE_NANO_LANGUAGES.iter())
            .chain(COHERE_LANGUAGES.iter())
        {
            assert!(
                crate::settings::supported_language_name(code).is_some(),
                "language {code} must exist in LANGUAGE_TIERS"
            );
        }
        // Every mirrored release must carry valid 64-char SHA-256 digests.
        for key in [
            "canary-1b-v2",
            "cohere-transcribe-2.0-nano",
            "arabic-fastconformer",
            "indicconformer-hi",
            "reazonspeech-ja",
        ] {
            let m = model_info(key).unwrap();
            assert!(!m.onnx_files.is_empty());
            for f in m.onnx_files {
                assert!(f.download_url.starts_with("https://github.com/damt-xyz/eqho-models/"));
                assert_eq!(f.sha256.len(), 64, "missing sha256 for {key}/{}", f.filename);
            }
        }
        for key in [
            "kb-whisper-large-sv-q5",
            "nb-whisper-large-no-q5",
            "buzzasr-macedonian-q5",
            "cminja-serbian-q5",
        ] {
            let m = model_info(key).unwrap();
            assert!(m.download_url.starts_with("https://github.com/damt-xyz/eqho-models/"));
            assert_eq!(m.sha256.len(), 64, "missing sha256 for {key}");
        }
        assert_eq!(normalize_speech_model_key("distil-large-v3"), "large-v3-turbo");
        assert_eq!(normalize_speech_model_key("tiny"), "small-q5");
    }

    #[test]
    fn earlier_models_have_their_own_files() {
        let mut names: Vec<_> = MODELS.iter().filter(|m| !m.ggml_name.is_empty()).map(|m| m.ggml_name).collect();
        for (key, name, _) in EARLIER_MODELS {
            assert!(model_info(key).is_none(), "{key}");
            assert_eq!(whispercpp_name(key), *name);
            assert!(!names.contains(name), "{key} would share the file of another model");
            names.push(name);
        }
    }

    /// The catalog has the packs for Eqho's languages, each with the list's own files and size.
    #[test]
    fn language_packs_are_models_like_the_others() {
        for lang in crate::settings::LANGUAGE_TIERS {
            let pack = crate::tinypacks::tiny_pack_for_language(lang.code).unwrap();
            let model = model_info(pack.key).unwrap();
            assert_eq!(model.engine, ModelEngine::TinyAsr);
            assert_eq!(model.onnx_files, pack.files);
            assert!(model.label.contains(lang.name), "{} in {}", lang.name, model.label);
            assert!((31..=42).contains(&model.size_mb), "{}: {}", model.key, model.size_mb);
            assert_eq!(normalize_speech_model_key(pack.key), pack.key);
        }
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
