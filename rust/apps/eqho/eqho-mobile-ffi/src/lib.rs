//! Standalone UniFFI bridge exposing `eqho-core` and dynamic `whisper.cpp v1.8.4`
//! inference to Eqho Android (`xyz.damt.eqho.ffi`).
#![deny(clippy::unwrap_used, clippy::expect_used)]

pub mod history_ffi;
pub mod pill_ffi;
pub mod sign_ffi;
pub mod stream_ffi;
pub mod tiny_ffi;
pub mod vad_ffi;
pub mod whisper_abi;

pub use history_ffi::*;
pub use pill_ffi::*;
pub use sign_ffi::*;
pub use stream_ffi::*;
pub use tiny_ffi::*;
pub use vad_ffi::*;

use std::collections::{BTreeMap, HashMap};
use std::path::Path;
use std::sync::{LazyLock, Mutex};
use std::time::Instant;

use eqho_core::modelstore::{MODELS, model_info};
use eqho_core::settings::{LANGUAGE_TIERS, LanguageTier};
use eqho_core::textproc::{apply_replacements, clean_text, is_delete_command, match_command};
use eqho_core::vad::{
    AdaptiveVad, SAMPLE_RATE, WAVE_BLOCK_SAMPLES, filter_segments, level_meter, voice_features,
};

use crate::whisper_abi::{WhisperAbiError, WhisperEngine};

uniffi::setup_scaffolding!();

const WAVE_FORMAT_PCM: u16 = 1;
const WAVE_FORMAT_EXTENSIBLE: u16 = 0xFFFE;

static ENGINE: LazyLock<Mutex<Option<WhisperEngine>>> = LazyLock::new(|| Mutex::new(None));

fn lock_engine() -> std::sync::MutexGuard<'static, Option<WhisperEngine>> {
    ENGINE
        .lock()
        .unwrap_or_else(std::sync::PoisonError::into_inner)
}

/// Errors exposed across the UniFFI boundary to Kotlin / Swift callers.
///
/// Field is named `detail` (not `message`) to avoid colliding with `Throwable.message`
/// in generated Kotlin `Exception` subclasses.
#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error, uniffi::Error)]
pub enum MobileFfiError {
    #[error("speech engine is not initialized")]
    EngineNotInitialized,
    #[error("invalid path: {detail}")]
    InvalidPath { detail: String },
    #[error("failed to load speech engine: {detail}")]
    LoadFailed { detail: String },
    #[error("transcription failed: {detail}")]
    TranscribeFailed { detail: String },
    #[error("invalid audio: {detail}")]
    InvalidAudio { detail: String },
    #[error("storage error: {detail}")]
    StorageError { detail: String },
}

/// Supported Whisper language metadata for mobile picker sheets.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct MobileLanguage {
    pub code: String,
    pub name: String,
    pub tier: String,
}

/// Mobile-curated GGML Whisper model specification with RAM tiering.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct MobileModelSpec {
    pub key: String,
    pub label: String,
    pub size_mb: u64,
    pub ggml_name: String,
    pub ggml_filename: String,
    pub download_url: String,
    pub english_only: bool,
    pub quantized: bool,
    pub recommended: bool,
    pub min_ram_mb: u64,
}

/// Real-time microphone level & spectral features for the Eqho pill waveform.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct VoiceLevels {
    pub rms: f32,
    pub level: f32,
    pub loud: f32,
    pub tone: f32,
}

/// Completed transcription output with raw Whisper text, deterministic formatted
/// text, and elapsed wall-clock inference duration.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct TranscribeResult {
    pub raw_text: String,
    pub formatted_text: String,
    pub duration_ms: u64,
}

/// Loaded engine metadata: version, active backend (Vulkan GPU or CPU variant),
/// and model load duration plus process RSS at initialization.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct EngineInitInfo {
    pub version: String,
    pub active_backend: String,
    pub cpu_variant: String,
    pub gpu_active: bool,
    pub load_ms: u64,
    pub rss_mb: u64,
}

/// Current and peak process resident set size (MiB) from `/proc/self/status`.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct ProcessMemoryInfo {
    pub rss_mb: u64,
    pub peak_rss_mb: u64,
}

/// Parse a `VmRSS:` / `VmHWM:`-style value (in kB) from `/proc/self/status` text.
#[cfg(any(target_os = "linux", target_os = "android"))]
fn parse_proc_status_kb(status: &str, key: &str) -> Option<u64> {
    status.lines().find_map(|line| {
        let rest = line.strip_prefix(key)?;
        let kb = rest
            .trim_start_matches(|c: char| c.is_ascii_whitespace() || c == ':')
            .split_whitespace()
            .next()?;
        kb.parse::<u64>().ok()
    })
}

/// Read the process RSS and peak RSS (VmHWM) in MiB from `/proc/self/status`.
#[cfg(any(target_os = "linux", target_os = "android"))]
fn read_proc_self_memory_mb() -> Option<ProcessMemoryInfo> {
    let status = std::fs::read_to_string("/proc/self/status").ok()?;
    Some(ProcessMemoryInfo {
        rss_mb: parse_proc_status_kb(&status, "VmRSS").unwrap_or(0) / 1024,
        peak_rss_mb: parse_proc_status_kb(&status, "VmHWM").unwrap_or(0) / 1024,
    })
}

/// Return the process resident memory footprint (RSS) and historical peak (VmHWM)
/// in MiB. Returns zeros cleanly on read/parse errors or non-Linux OSes.
#[uniffi::export]
pub fn get_process_memory_mb() -> ProcessMemoryInfo {
    #[cfg(any(target_os = "linux", target_os = "android"))]
    {
        read_proc_self_memory_mb().unwrap_or(ProcessMemoryInfo {
            rss_mb: 0,
            peak_rss_mb: 0,
        })
    }
    #[cfg(not(any(target_os = "linux", target_os = "android")))]
    {
        ProcessMemoryInfo {
            rss_mb: 0,
            peak_rss_mb: 0,
        }
    }
}

/// Return the shared `eqho-core` crate version string.
#[uniffi::export]
pub fn eqho_core_version() -> String {
    eqho_core::VERSION.to_owned()
}

/// Return all 99 supported Whisper languages from `eqho_core::settings::LANGUAGE_TIERS`.
#[uniffi::export]
pub fn list_languages() -> Vec<MobileLanguage> {
    LANGUAGE_TIERS
        .iter()
        .map(|entry| {
            let tier = match entry.tier {
                LanguageTier::Tuned => "Tuned",
                LanguageTier::Strong => "Strong",
                LanguageTier::Experimental => "Experimental",
            };
            MobileLanguage {
                code: entry.code.to_owned(),
                name: entry.name.to_owned(),
                tier: tier.to_owned(),
            }
        })
        .collect()
}

/// Recommend the default quantized mobile model key for a device's total RAM in MiB.
///
/// Sub-6 GB and 6 GB devices default to the fast 60 MB `base-q5` instead of the
/// heavy 190 MB `small-q5` to keep first-result latency low.
#[uniffi::export]
pub fn recommended_mobile_model_key(device_ram_mb: u64) -> String {
    if device_ram_mb <= 6144 {
        "base-q5".to_owned()
    } else {
        "small-q5".to_owned()
    }
}

/// Return the mobile-curated quantized GGML model catalog with RAM requirements
/// and device-specific `recommended` flag.
#[uniffi::export]
pub fn list_mobile_models(device_ram_mb: u64) -> Vec<MobileModelSpec> {
    let rec_key = recommended_mobile_model_key(device_ram_mb);
    let mut catalog = Vec::with_capacity(7);

    catalog.push(MobileModelSpec {
        key: "tiny.en-q5".to_owned(),
        label: "Tiny EN Q5 (~32 MB, instant ultra-light English)".to_owned(),
        size_mb: 32,
        ggml_name: "tiny.en-q5_1".to_owned(),
        ggml_filename: "ggml-tiny.en-q5_1.bin".to_owned(),
        download_url:
            "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny.en-q5_1.bin"
                .to_owned(),
        english_only: true,
        quantized: true,
        recommended: rec_key == "tiny.en-q5",
        min_ram_mb: 2048,
    });

    catalog.push(MobileModelSpec {
        key: "tiny-q5".to_owned(),
        label: "Tiny Q5 (~32 MB, ultra-compact multilingual)".to_owned(),
        size_mb: 32,
        ggml_name: "tiny-q5_1".to_owned(),
        ggml_filename: "ggml-tiny-q5_1.bin".to_owned(),
        download_url:
            "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny-q5_1.bin"
                .to_owned(),
        english_only: false,
        quantized: true,
        recommended: rec_key == "tiny-q5",
        min_ram_mb: 2048,
    });

    catalog.push(MobileModelSpec {
        key: "base.en-q5".to_owned(),
        label: "Base EN Q5 (~60 MB, snappy high-accuracy English)".to_owned(),
        size_mb: 60,
        ggml_name: "base.en-q5_1".to_owned(),
        ggml_filename: "ggml-base.en-q5_1.bin".to_owned(),
        download_url:
            "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.en-q5_1.bin"
                .to_owned(),
        english_only: true,
        quantized: true,
        recommended: rec_key == "base.en-q5",
        min_ram_mb: 3072,
    });

    let core_mobile_keys: [(&str, u64); 4] = [
        ("base-q5", 3072),
        ("small.en-q5", 6144),
        ("small-q5", 6144),
        ("large-v3-turbo-q5", 8192),
    ];

    for (key, min_ram_mb) in core_mobile_keys {
        if let Some(info) = model_info(key).or_else(|| MODELS.iter().find(|m| m.key == key)) {
            catalog.push(MobileModelSpec {
                key: info.key.to_owned(),
                label: info.label.to_owned(),
                size_mb: info.size_mb,
                ggml_name: info.ggml_name.to_owned(),
                ggml_filename: info.ggml_filename.to_owned(),
                download_url: info.download_url.to_owned(),
                english_only: info.english_only,
                quantized: info.quantized,
                recommended: info.key == rec_key,
                min_ram_mb,
            });
        }
    }

    catalog
}

/// Apply deterministic Eqho text post-processing (optional voice commands,
/// literal user replacements, filler removal, and language-aware punctuation/capitalization).
#[uniffi::export]
pub fn format_transcript(
    raw_text: String,
    language: String,
    remove_fillers: bool,
    voice_commands: bool,
    replacements: HashMap<String, String>,
) -> String {
    if raw_text.trim().is_empty() {
        return String::new();
    }

    if voice_commands {
        if is_delete_command(&raw_text) {
            return String::new();
        }
        if let Some(cmd) = match_command(&raw_text) {
            return cmd.to_owned();
        }
    }

    let replaced = if replacements.is_empty() {
        raw_text
    } else {
        let sorted: BTreeMap<String, String> = replacements.into_iter().collect();
        apply_replacements(&raw_text, &sorted)
    };

    clean_text(&replaced, &language, remove_fillers)
}

fn pcm16_to_f32(samples: &[i16]) -> Vec<f32> {
    samples
        .iter()
        .map(|&s| (f32::from(s) / 32768.0).clamp(-1.0, 1.0))
        .collect()
}

fn rms_f32(samples: &[f32]) -> f32 {
    if samples.is_empty() {
        return 0.0;
    }
    let sum_sq: f64 = samples.iter().map(|&x| f64::from(x) * f64::from(x)).sum();
    (sum_sq / samples.len() as f64).sqrt() as f32
}

/// Compute normalized `[0.0, 1.0]` UI level-meter value from 16-bit PCM samples.
#[uniffi::export]
pub fn compute_rms_levels(samples: Vec<i16>) -> f32 {
    if samples.is_empty() {
        return 0.0;
    }
    let float_samples = pcm16_to_f32(&samples);
    level_meter(rms_f32(&float_samples))
}

/// Compute normalized `[0.0, 1.0]` UI level-meter value from little-endian
/// PCM16 bytes (trailing odd byte ignored).
#[uniffi::export]
pub fn compute_rms_levels_le(pcm16_le_bytes: Vec<u8>) -> f32 {
    if pcm16_le_bytes.len() < 2 {
        return 0.0;
    }
    let float_samples: Vec<f32> = pcm16_le_bytes
        .chunks_exact(2)
        .map(|b| (i16::from_le_bytes([b[0], b[1]]) as f32 / 32768.0).clamp(-1.0, 1.0))
        .collect();
    level_meter(rms_f32(&float_samples))
}

/// Compute RMS, normalized level meter, dB loudness, and FFT spectral centroid tone
/// from 16-bit PCM samples.
#[uniffi::export]
pub fn compute_voice_levels(samples: Vec<i16>) -> VoiceLevels {
    if samples.is_empty() {
        return VoiceLevels {
            rms: 0.0,
            level: 0.0,
            loud: 0.0,
            tone: 0.5,
        };
    }
    let float_samples = pcm16_to_f32(&samples);
    let rms = rms_f32(&float_samples);
    let level = level_meter(rms);
    let (loud, tone) = voice_features(&float_samples);
    VoiceLevels {
        rms,
        level,
        loud,
        tone,
    }
}

/// Validate and decode a 16 kHz mono PCM16 RIFF/WAVE byte buffer into `i16` samples,
/// skipping unknown metadata chunks (`JUNK`, `LIST`, `INFO`, etc.) cleanly.
#[uniffi::export]
pub fn decode_wav_pcm16(wav_bytes: Vec<u8>) -> Result<Vec<i16>, MobileFfiError> {
    if wav_bytes.len() < 12 || &wav_bytes[0..4] != b"RIFF" || &wav_bytes[8..12] != b"WAVE" {
        return Err(MobileFfiError::InvalidAudio {
            detail: "not a valid RIFF/WAVE header".to_owned(),
        });
    }

    let mut fmt_valid = false;
    let mut data_slice: Option<&[u8]> = None;

    let mut pos = 12_usize;
    while pos + 8 <= wav_bytes.len() {
        let chunk_id = &wav_bytes[pos..pos + 4];
        let chunk_size = u32::from_le_bytes([
            wav_bytes[pos + 4],
            wav_bytes[pos + 5],
            wav_bytes[pos + 6],
            wav_bytes[pos + 7],
        ]) as usize;
        pos += 8;

        let Some(end) = pos.checked_add(chunk_size) else {
            return Err(MobileFfiError::InvalidAudio {
                detail: "WAV chunk size overflow".to_owned(),
            });
        };
        if end > wav_bytes.len() {
            return Err(MobileFfiError::InvalidAudio {
                detail: "truncated WAV chunk payload".to_owned(),
            });
        }

        let payload = &wav_bytes[pos..end];
        if chunk_id == b"fmt " {
            if payload.len() < 16 {
                return Err(MobileFfiError::InvalidAudio {
                    detail: "WAV fmt chunk shorter than 16 bytes".to_owned(),
                });
            }
            let raw_tag = u16::from_le_bytes([payload[0], payload[1]]);
            let channels = u16::from_le_bytes([payload[2], payload[3]]);
            let sample_rate =
                u32::from_le_bytes([payload[4], payload[5], payload[6], payload[7]]);
            let bits_per_sample = u16::from_le_bytes([payload[14], payload[15]]);

            let format_tag = if raw_tag == WAVE_FORMAT_EXTENSIBLE {
                if payload.len() < 26 {
                    return Err(MobileFfiError::InvalidAudio {
                        detail: "WAV extensible fmt chunk shorter than 26 bytes".to_owned(),
                    });
                }
                u16::from_le_bytes([payload[24], payload[25]])
            } else {
                raw_tag
            };

            if format_tag != WAVE_FORMAT_PCM {
                return Err(MobileFfiError::InvalidAudio {
                    detail: format!("expected PCM format tag 1, got {format_tag}"),
                });
            }
            if channels != 1 {
                return Err(MobileFfiError::InvalidAudio {
                    detail: format!("expected mono (1 channel) WAV, got {channels} channels"),
                });
            }
            if sample_rate != SAMPLE_RATE as u32 {
                return Err(MobileFfiError::InvalidAudio {
                    detail: format!("expected 16000 Hz WAV, got {sample_rate} Hz"),
                });
            }
            if bits_per_sample != 16 {
                return Err(MobileFfiError::InvalidAudio {
                    detail: format!("expected 16-bit PCM WAV, got {bits_per_sample}-bit"),
                });
            }
            fmt_valid = true;
        } else if chunk_id == b"data" {
            if !payload.len().is_multiple_of(2) {
                return Err(MobileFfiError::InvalidAudio {
                    detail: "PCM16 data chunk has odd byte length".to_owned(),
                });
            }
            data_slice = Some(payload);
        }

        // RIFF chunks are word-aligned (padded to an even byte boundary).
        pos = end.saturating_add(chunk_size & 1);
    }

    if !fmt_valid {
        return Err(MobileFfiError::InvalidAudio {
            detail: "WAV missing fmt chunk".to_owned(),
        });
    }
    let data = data_slice.ok_or_else(|| MobileFfiError::InvalidAudio {
        detail: "WAV missing data chunk".to_owned(),
    })?;

    let mut samples = Vec::with_capacity(data.len() / 2);
    for pair in data.chunks_exact(2) {
        samples.push(i16::from_le_bytes([pair[0], pair[1]]));
    }
    Ok(samples)
}

/// Initialize (or replace) the singleton `whisper.cpp` engine context and return
/// detailed engine metadata.
///
/// If `lib_dir` is empty, loads `libwhisper.so` and `libggml*.so` by bare library name
/// from Android's `nativeLibraryDir` / system linker search path. Registers the best
/// dynamic GGML CPU variant (and probes Vulkan GPU with automatic CPU fallback when
/// `use_gpu` is `true`).
#[uniffi::export]
pub fn init_engine_ex(
    lib_dir: String,
    model_path: String,
    threads: u32,
    use_gpu: bool,
) -> Result<EngineInitInfo, MobileFfiError> {
    let trimmed_model = model_path.trim();
    if trimmed_model.is_empty() {
        return Err(MobileFfiError::InvalidPath {
            detail: "model_path must not be empty".to_owned(),
        });
    }
    let trimmed_lib_dir = lib_dir.trim();
    if trimmed_lib_dir.contains('\0') {
        return Err(MobileFfiError::InvalidPath {
            detail: "lib_dir contains interior NUL".to_owned(),
        });
    }
    let lib_dir_path = if trimmed_lib_dir.is_empty() {
        None
    } else {
        Some(Path::new(trimmed_lib_dir))
    };

    let mut guard = lock_engine();
    // Free any existing Whisper context before loading the replacement model so mobile RSS
    // never holds two models simultaneously.
    *guard = None;

    let engine = WhisperEngine::load(lib_dir_path, Path::new(trimmed_model), threads, use_gpu)
        .map_err(|err| match err {
            WhisperAbiError::InvalidPath(detail) => MobileFfiError::InvalidPath { detail },
            other => MobileFfiError::LoadFailed {
                detail: other.to_string(),
            },
        })?;

    let info = EngineInitInfo {
        version: engine.version().to_owned(),
        active_backend: engine.active_backend(),
        cpu_variant: engine.cpu_variant().to_owned(),
        gpu_active: engine.gpu_active(),
        load_ms: engine.load_ms(),
        rss_mb: get_process_memory_mb().rss_mb,
    };
    *guard = Some(engine);
    Ok(info)
}

/// Initialize (or replace) the singleton `whisper.cpp` engine context.
///
/// If `lib_dir` is empty, loads `libwhisper.so` and `libggml*.so` by bare library name
/// from Android's `nativeLibraryDir` / system linker search path. Returns the loaded
/// `whisper.cpp` version string (e.g. `"1.8.4"`).
#[uniffi::export]
pub fn init_engine(
    lib_dir: String,
    model_path: String,
    threads: u32,
    use_gpu: bool,
) -> Result<String, MobileFfiError> {
    Ok(init_engine_ex(lib_dir, model_path, threads, use_gpu)?.version)
}

/// Return the current engine's metadata, or `None` when no model is loaded.
#[uniffi::export]
pub fn get_engine_info() -> Option<EngineInitInfo> {
    let guard = lock_engine();
    let engine = guard.as_ref()?;
    Some(EngineInitInfo {
        version: engine.version().to_owned(),
        active_backend: engine.active_backend(),
        cpu_variant: engine.cpu_variant().to_owned(),
        gpu_active: engine.gpu_active(),
        load_ms: engine.load_ms(),
        rss_mb: get_process_memory_mb().rss_mb,
    })
}

/// Return `true` if a `whisper.cpp` model context is currently initialized in memory.
#[uniffi::export]
pub fn is_engine_loaded() -> bool {
    lock_engine().is_some()
}

/// Immediately release the active `whisper.cpp` model context (`onTrimMemory` / idle timeout).
#[uniffi::export]
pub fn unload_engine() {
    *lock_engine() = None;
}

/// Shared transcription path used by [`transcribe_pcm16`] and [`transcribe_pcm16_le`]:
/// adaptive-VAD peak/threshold capture, whisper inference, Eqho's VAD hallucination
/// filter (`eqho_core::vad::filter_segments`), and deterministic text cleanup.
fn transcribe_floats(
    engine: &mut WhisperEngine,
    float_audio: Vec<f32>,
    language: &str,
    initial_prompt: &str,
    remove_fillers: bool,
    voice_commands: bool,
) -> Result<TranscribeResult, MobileFfiError> {
    if float_audio.is_empty() {
        return Ok(TranscribeResult {
            raw_text: String::new(),
            formatted_text: String::new(),
            duration_ms: 0,
        });
    }

    let audio_duration_s = float_audio.len() as f64 / SAMPLE_RATE as f64;

    let mut vad = AdaptiveVad::default();
    let mut peak_rms = 0.0_f32;
    for block in float_audio.chunks(WAVE_BLOCK_SAMPLES) {
        let block_rms = rms_f32(block);
        peak_rms = peak_rms.max(block_rms);
        let _ = vad.update(block_rms);
    }
    let threshold = vad.threshold();

    let started = Instant::now();
    let segments = engine
        .transcribe(&float_audio, language, initial_prompt)
        .map_err(|err| MobileFfiError::TranscribeFailed {
            detail: err.to_string(),
        })?;
    let duration_ms = u64::try_from(started.elapsed().as_millis()).unwrap_or(u64::MAX);

    let raw_text =
        filter_segments(&segments, audio_duration_s, Some(peak_rms), threshold).unwrap_or_default();
    let formatted_text = if raw_text.is_empty() {
        String::new()
    } else {
        format_transcript(
            raw_text.clone(),
            language.to_owned(),
            remove_fillers,
            voice_commands,
            HashMap::new(),
        )
    };

    Ok(TranscribeResult {
        raw_text,
        formatted_text,
        duration_ms,
    })
}

/// Transcribe mono 16 kHz PCM16 audio samples using the loaded `whisper.cpp` engine,
/// applying Eqho's VAD hallucination filter (`eqho_core::vad::filter_segments`) and
/// deterministic text cleanup (`eqho_core::textproc`).
#[uniffi::export]
pub fn transcribe_pcm16(
    samples: Vec<i16>,
    language: String,
    initial_prompt: String,
    remove_fillers: bool,
    voice_commands: bool,
) -> Result<TranscribeResult, MobileFfiError> {
    let mut guard = lock_engine();
    let engine = guard.as_mut().ok_or(MobileFfiError::EngineNotInitialized)?;

    if samples.is_empty() {
        return Ok(TranscribeResult {
            raw_text: String::new(),
            formatted_text: String::new(),
            duration_ms: 0,
        });
    }

    let float_audio = pcm16_to_f32(&samples);
    transcribe_floats(
        engine,
        float_audio,
        &language,
        &initial_prompt,
        remove_fillers,
        voice_commands,
    )
}

/// Transcribe mono 16 kHz little-endian PCM16 audio bytes using the loaded
/// `whisper.cpp` engine — the byte-level twin of [`transcribe_pcm16`] sharing the
/// exact same transcription, VAD hallucination filter, and text cleanup path.
#[uniffi::export]
pub fn transcribe_pcm16_le(
    pcm16_le_bytes: Vec<u8>,
    language: String,
    initial_prompt: String,
    remove_fillers: bool,
    voice_commands: bool,
) -> Result<TranscribeResult, MobileFfiError> {
    let mut guard = lock_engine();
    let engine = guard.as_mut().ok_or(MobileFfiError::EngineNotInitialized)?;

    // Single-pass little-endian u8 pair -> f32 decoding (trailing odd byte ignored).
    let float_audio: Vec<f32> = pcm16_le_bytes
        .chunks_exact(2)
        .map(|b| (i16::from_le_bytes([b[0], b[1]]) as f32 / 32768.0).clamp(-1.0, 1.0))
        .collect();

    transcribe_floats(
        engine,
        float_audio,
        &language,
        &initial_prompt,
        remove_fillers,
        voice_commands,
    )
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;
    use std::f32::consts::PI;

    fn sine_pcm16(freq_hz: f32, amplitude: f32, num_samples: usize) -> Vec<i16> {
        (0..num_samples)
            .map(|i| {
                let v = amplitude * (2.0 * PI * freq_hz * i as f32 / SAMPLE_RATE as f32).sin();
                (v.clamp(-1.0, 1.0) * 32767.0).round() as i16
            })
            .collect()
    }

    fn build_pcm16_wav(
        format_tag: u16,
        channels: u16,
        sample_rate: u32,
        bits_per_sample: u16,
        extra_chunks: &[(&[u8; 4], &[u8])],
        samples: &[i16],
    ) -> Vec<u8> {
        let mut data_bytes = Vec::with_capacity(samples.len() * 2);
        for &s in samples {
            data_bytes.extend_from_slice(&s.to_le_bytes());
        }

        let block_align = channels * (bits_per_sample / 8);
        let byte_rate = sample_rate * u32::from(block_align);

        let mut body = Vec::new();
        body.extend_from_slice(b"fmt ");
        body.extend_from_slice(&16_u32.to_le_bytes());
        body.extend_from_slice(&format_tag.to_le_bytes());
        body.extend_from_slice(&channels.to_le_bytes());
        body.extend_from_slice(&sample_rate.to_le_bytes());
        body.extend_from_slice(&byte_rate.to_le_bytes());
        body.extend_from_slice(&block_align.to_le_bytes());
        body.extend_from_slice(&bits_per_sample.to_le_bytes());

        for (id, payload) in extra_chunks {
            body.extend_from_slice(*id);
            body.extend_from_slice(&(payload.len() as u32).to_le_bytes());
            body.extend_from_slice(payload);
            if !payload.len().is_multiple_of(2) {
                body.push(0);
            }
        }

        body.extend_from_slice(b"data");
        body.extend_from_slice(&(data_bytes.len() as u32).to_le_bytes());
        body.extend_from_slice(&data_bytes);

        let mut wav = Vec::with_capacity(12 + body.len());
        wav.extend_from_slice(b"RIFF");
        wav.extend_from_slice(&((4 + body.len()) as u32).to_le_bytes());
        wav.extend_from_slice(b"WAVE");
        wav.extend_from_slice(&body);
        wav
    }

    #[test]
    fn core_version_and_99_languages() {
        assert!(!eqho_core_version().is_empty());

        let langs = list_languages();
        assert_eq!(langs.len(), 99);
        assert_eq!(langs.iter().filter(|l| l.tier == "Tuned").count(), 13);
        assert_eq!(langs.iter().filter(|l| l.tier == "Strong").count(), 20);
        assert_eq!(
            langs.iter().filter(|l| l.tier == "Experimental").count(),
            66
        );
        assert!(langs.iter().any(|l| l.code == "en" && l.name == "English"));
        assert!(langs.iter().any(|l| l.code == "bg" && l.name == "Bulgarian"));
        assert!(langs.iter().any(|l| l.code == "ja" && l.name == "Japanese"));
    }

    #[test]
    fn ram_based_mobile_model_catalog_and_recommendation() {
        assert_eq!(recommended_mobile_model_key(2048), "base-q5");
        assert_eq!(recommended_mobile_model_key(4096), "base-q5");
        assert_eq!(recommended_mobile_model_key(6144), "base-q5");
        assert_eq!(recommended_mobile_model_key(6145), "small-q5");
        assert_eq!(recommended_mobile_model_key(8192), "small-q5");

        let low_ram = list_mobile_models(4096);
        assert_eq!(low_ram.len(), 7);
        let keys: Vec<&str> = low_ram.iter().map(|m| m.key.as_str()).collect();
        assert_eq!(
            keys,
            vec![
                "tiny.en-q5",
                "tiny-q5",
                "base.en-q5",
                "base-q5",
                "small.en-q5",
                "small-q5",
                "large-v3-turbo-q5"
            ]
        );

        let tiny_en = &low_ram[0];
        assert_eq!(tiny_en.size_mb, 32);
        assert_eq!(tiny_en.ggml_filename, "ggml-tiny.en-q5_1.bin");
        assert!(tiny_en.english_only);
        assert!(tiny_en.quantized);
        assert_eq!(tiny_en.min_ram_mb, 2048);

        let tiny = &low_ram[1];
        assert_eq!(tiny.size_mb, 32);
        assert_eq!(tiny.ggml_filename, "ggml-tiny-q5_1.bin");
        assert!(tiny.quantized);
        assert!(!tiny.english_only);

        let base_en = &low_ram[2];
        assert_eq!(base_en.size_mb, 60);
        assert_eq!(base_en.ggml_filename, "ggml-base.en-q5_1.bin");
        assert!(base_en.english_only);
        assert_eq!(base_en.min_ram_mb, 3072);

        let base = &low_ram[3];
        assert_eq!(base.key, "base-q5");
        assert_eq!(base.size_mb, 60);

        let low_rec: Vec<&str> = low_ram
            .iter()
            .filter(|m| m.recommended)
            .map(|m| m.key.as_str())
            .collect();
        assert_eq!(low_rec, vec!["base-q5"]);

        let high_ram = list_mobile_models(8192);
        let high_rec: Vec<&str> = high_ram
            .iter()
            .filter(|m| m.recommended)
            .map(|m| m.key.as_str())
            .collect();
        assert_eq!(high_rec, vec!["small-q5"]);

        for spec in &high_ram {
            assert!(spec.download_url.starts_with("https://huggingface.co/"));
            assert!(spec.download_url.ends_with(&spec.ggml_filename));
            assert!(spec.quantized);
            assert!(spec.min_ram_mb >= 2048);
        }
    }

    #[test]
    fn le_pcm16_byte_level_transcoding_matches_sample_level_apis() {
        unload_engine();

        // Uninitialized engine errors cleanly for the byte-level transcription twin.
        let err = transcribe_pcm16_le(
            vec![0_u8; 3_200],
            "en".to_owned(),
            String::new(),
            false,
            false,
        )
        .unwrap_err();
        assert_eq!(err, MobileFfiError::EngineNotInitialized);

        // Empty and odd-byte buffers produce a clean 0.0 level.
        assert_eq!(compute_rms_levels_le(Vec::new()), 0.0);
        assert_eq!(compute_rms_levels_le(vec![0xAB]), 0.0);

        // Byte-level decoding matches the sample-level level meter exactly.
        let tone = sine_pcm16(440.0, 0.1, WAVE_BLOCK_SAMPLES);
        let mut le_bytes = Vec::with_capacity(tone.len() * 2);
        for &s in &tone {
            le_bytes.extend_from_slice(&s.to_le_bytes());
        }
        assert!((compute_rms_levels_le(le_bytes.clone()) - compute_rms_levels(tone)).abs() < 1e-6);
        assert!(compute_rms_levels_le(le_bytes.clone()) > 0.5);

        // A single trailing odd byte is ignored, not mis-decoded.
        let mut odd_tail = le_bytes.clone();
        odd_tail.push(0xFF);
        assert!((compute_rms_levels_le(odd_tail) - compute_rms_levels_le(le_bytes)).abs() < 1e-6);
    }

    #[test]
    fn process_memory_info_parses_proc_status_or_returns_zeroes() {
        let mem = get_process_memory_mb();
        if cfg!(any(target_os = "linux", target_os = "android")) {
            assert!(mem.rss_mb > 0, "VmRSS should parse from /proc/self/status");
            if mem.peak_rss_mb > 0 {
                assert!(mem.peak_rss_mb >= mem.rss_mb);
            }
        } else {
            assert_eq!(mem.rss_mb, 0);
            assert_eq!(mem.peak_rss_mb, 0);
        }
    }

    #[test]
    fn format_transcript_handles_english_non_english_replacements_and_commands() {
        let mut reps = HashMap::new();
        reps.insert("eqho".to_owned(), "Eqho".to_owned());
        reps.insert("c++".to_owned(), "Rust $1".to_owned());

        let formatted_en = format_transcript(
            "um i think eqho beats c++  ,  right ?".to_owned(),
            "en".to_owned(),
            true,
            false,
            reps,
        );
        assert_eq!(formatted_en, "I think Eqho beats Rust $1, right?");

        // Non-English preserves non-English "i" and "um" while capitalizing Unicode sentences.
        let formatted_de = format_transcript(
            "um i test. äpfel sind gut!".to_owned(),
            "de".to_owned(),
            true,
            false,
            HashMap::new(),
        );
        assert_eq!(formatted_de, "Um i test. Äpfel sind gut!");

        // Voice commands when enabled vs disabled
        assert_eq!(
            format_transcript(
                "new line".to_owned(),
                "en".to_owned(),
                false,
                true,
                HashMap::new()
            ),
            "\n"
        );
        assert_eq!(
            format_transcript(
                "Period.".to_owned(),
                "en".to_owned(),
                false,
                true,
                HashMap::new()
            ),
            "."
        );
        assert_eq!(
            format_transcript(
                "scratch that!".to_owned(),
                "en".to_owned(),
                false,
                true,
                HashMap::new()
            ),
            ""
        );
        assert_eq!(
            format_transcript(
                "new line".to_owned(),
                "en".to_owned(),
                false,
                false,
                HashMap::new()
            ),
            "New line"
        );
    }

    #[test]
    fn rms_and_voice_levels_track_silence_and_pitch() {
        assert_eq!(compute_rms_levels(Vec::new()), 0.0);
        let empty_levels = compute_voice_levels(Vec::new());
        assert_eq!(empty_levels.rms, 0.0);
        assert_eq!(empty_levels.level, 0.0);
        assert_eq!(empty_levels.loud, 0.0);
        assert!((empty_levels.tone - 0.5).abs() < 1e-6);

        let silence = vec![0_i16; WAVE_BLOCK_SAMPLES];
        assert_eq!(compute_rms_levels(silence.clone()), 0.0);
        let quiet_levels = compute_voice_levels(silence);
        assert_eq!(quiet_levels.loud, 0.0);
        assert!((quiet_levels.tone - 0.5).abs() < 1e-6);

        let low_tone = sine_pcm16(440.0, 0.1, WAVE_BLOCK_SAMPLES);
        let high_tone = sine_pcm16(2000.0, 0.1, WAVE_BLOCK_SAMPLES);
        assert!(compute_rms_levels(low_tone.clone()) > 0.5);

        let low_v = compute_voice_levels(low_tone);
        let high_v = compute_voice_levels(high_tone);
        assert!(low_v.rms > 0.05);
        assert!(low_v.loud > 0.5);
        assert!(high_v.tone > low_v.tone + 0.35);
    }

    #[test]
    fn decode_wav_pcm16_validates_format_and_skips_unknown_chunks() {
        let orig = vec![0_i16, 12345, -12345, i16::MAX, i16::MIN];
        let extra: [(&[u8; 4], &[u8]); 2] = [
            (b"JUNK", &[1, 2, 3]), // odd-sized chunk requiring 1-byte RIFF pad
            (b"LIST", &[4, 5, 6, 7]),
        ];
        let valid_wav = build_pcm16_wav(1, 1, 16_000, 16, &extra, &orig);
        let decoded = decode_wav_pcm16(valid_wav).unwrap();
        assert_eq!(decoded, orig);

        // Reject non-RIFF bytes
        assert!(matches!(
            decode_wav_pcm16(b"not a wav".to_vec()),
            Err(MobileFfiError::InvalidAudio { .. })
        ));

        // Reject stereo
        let stereo_wav = build_pcm16_wav(1, 2, 16_000, 16, &[], &[100, -100]);
        assert!(matches!(
            decode_wav_pcm16(stereo_wav),
            Err(MobileFfiError::InvalidAudio { .. })
        ));

        // Reject non-16kHz sample rate
        let wrong_rate_wav = build_pcm16_wav(1, 1, 44_100, 16, &[], &[100, -100]);
        assert!(matches!(
            decode_wav_pcm16(wrong_rate_wav),
            Err(MobileFfiError::InvalidAudio { .. })
        ));

        // Reject float format tag (3)
        let float_tag_wav = build_pcm16_wav(3, 1, 16_000, 16, &[], &[100, -100]);
        assert!(matches!(
            decode_wav_pcm16(float_tag_wav),
            Err(MobileFfiError::InvalidAudio { .. })
        ));
    }

    #[test]
    fn engine_uninitialized_and_invalid_path_errors() {
        unload_engine();
        assert!(!is_engine_loaded());

        let err = transcribe_pcm16(
            vec![0_i16; 1600],
            "en".to_owned(),
            String::new(),
            false,
            false,
        )
        .unwrap_err();
        assert_eq!(err, MobileFfiError::EngineNotInitialized);

        let empty_path_err =
            init_engine(String::new(), "   ".to_owned(), 0, false).unwrap_err();
        assert!(matches!(
            empty_path_err,
            MobileFfiError::InvalidPath { .. }
        ));

        let missing_model_err = init_engine(
            String::new(),
            "/nonexistent/eqho/missing-model.bin".to_owned(),
            0,
            false,
        )
        .unwrap_err();
        assert!(matches!(
            missing_model_err,
            MobileFfiError::InvalidPath { .. }
        ));
        assert!(!is_engine_loaded());
        assert!(get_engine_info().is_none());
    }

    /// Opt-in end-to-end M1 native proof against a real `whisper.cpp v1.8.4` shared library,
    /// GGML model (`ggml-base-q5_1.bin`), and 16 kHz mono PCM16 WAV clip (`samples/jfk.wav`).
    ///
    /// Run with:
    /// `EQHO_TEST_WHISPER_LIB_DIR=<dir> EQHO_TEST_MODEL_PATH=<model.bin> EQHO_TEST_WAV_PATH=<jfk.wav> cargo test --manifest-path rust/apps/eqho/eqho-mobile-ffi/Cargo.toml -- --ignored --nocapture`
    #[test]
    #[ignore = "requires local whisper.cpp v1.8.4 shared libs, a GGML model, and a 16 kHz WAV clip"]
    fn transcribe_jfk_wav_end_to_end() {
        let lib_dir =
            std::env::var("EQHO_TEST_WHISPER_LIB_DIR").expect("EQHO_TEST_WHISPER_LIB_DIR");
        let model_path = std::env::var("EQHO_TEST_MODEL_PATH").expect("EQHO_TEST_MODEL_PATH");
        let wav_path = std::env::var("EQHO_TEST_WAV_PATH").expect("EQHO_TEST_WAV_PATH");

        let wav_bytes = std::fs::read(&wav_path).expect("read WAV fixture");
        let pcm16 = decode_wav_pcm16(wav_bytes).expect("decode 16 kHz mono PCM16 WAV");
        assert!(pcm16.len() > SAMPLE_RATE, "WAV clip should exceed 1 second");

        let version = init_engine(lib_dir, model_path, 4, false).expect("init_engine");
        assert!(
            version.starts_with("1.8"),
            "expected whisper.cpp 1.8.x, got {version}"
        );
        assert!(is_engine_loaded());

        let result = transcribe_pcm16(pcm16, "en".to_owned(), String::new(), false, false)
            .expect("transcribe_pcm16");
        unload_engine();
        assert!(!is_engine_loaded());

        let lower = result.formatted_text.to_lowercase();
        assert!(
            lower.contains("fellow americans") && lower.contains("country"),
            "unexpected JFK transcript: {:?}",
            result.formatted_text
        );
        eprintln!(
            "M1 E2E PASS (whisper.cpp {version}, {} ms): {}",
            result.duration_ms, result.formatted_text
        );
    }
}
