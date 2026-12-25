//! Dynamic `sherpa-onnx` (post-`v2.0.4`, commit `bf08db5e63`) C ABI bindings via `libloading`.
//!
//! Struct layouts and function signatures match `rust/vendor/sherpa-onnx-v2.0.5-dev/c-api.h` verbatim.
//! `sherpa-onnx-c-api.dll` / `libsherpa-onnx-c-api.so` / `libsherpa-onnx-c-api.dylib` and its
//! co-located `onnxruntime` library are loaded from an isolated `onnx/` directory so they never
//! collide with `whisper.cpp`.

use std::ffi::{CStr, CString, c_char};
#[cfg(unix)]
use std::ffi::c_int;
use std::fmt;
use std::path::{Path, PathBuf};
use std::ptr::null;

use eqho_core::modelstore::ModelEngine;
use libloading::{Library, Symbol};

use crate::error::HostError;
use crate::protocol::HostSegment;

#[repr(C)]
struct SherpaOnnxOfflineRecognizer {
    _private: [u8; 0],
}

#[repr(C)]
struct SherpaOnnxOfflineStream {
    _private: [u8; 0],
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxFeatureConfig {
    sample_rate: i32,
    feature_dim: i32,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxOfflineTransducerModelConfig {
    encoder: *const c_char,
    decoder: *const c_char,
    joiner: *const c_char,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxOfflineParaformerModelConfig {
    model: *const c_char,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxOfflineNemoEncDecCtcModelConfig {
    model: *const c_char,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxOfflineWhisperModelConfig {
    encoder: *const c_char,
    decoder: *const c_char,
    language: *const c_char,
    task: *const c_char,
    tail_paddings: i32,
    enable_token_timestamps: i32,
    enable_segment_timestamps: i32,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxOfflineTdnnModelConfig {
    model: *const c_char,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxOfflineLMConfig {
    model: *const c_char,
    scale: f32,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxOfflineSenseVoiceModelConfig {
    model: *const c_char,
    language: *const c_char,
    use_itn: i32,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxOfflineMoonshineModelConfig {
    preprocessor: *const c_char,
    encoder: *const c_char,
    uncached_decoder: *const c_char,
    cached_decoder: *const c_char,
    merged_decoder: *const c_char,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxOfflineFireRedAsrModelConfig {
    encoder: *const c_char,
    decoder: *const c_char,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxOfflineDolphinModelConfig {
    model: *const c_char,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxOfflineZipformerCtcModelConfig {
    model: *const c_char,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxOfflineCanaryModelConfig {
    encoder: *const c_char,
    decoder: *const c_char,
    src_lang: *const c_char,
    tgt_lang: *const c_char,
    use_pnc: i32,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxOfflineWenetCtcModelConfig {
    model: *const c_char,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxOfflineOmnilingualAsrCtcModelConfig {
    model: *const c_char,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxOfflineMedAsrCtcModelConfig {
    model: *const c_char,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxOfflineFunASRNanoModelConfig {
    encoder_adaptor: *const c_char,
    llm: *const c_char,
    embedding: *const c_char,
    tokenizer: *const c_char,
    system_prompt: *const c_char,
    user_prompt: *const c_char,
    max_new_tokens: i32,
    temperature: f32,
    top_p: f32,
    seed: i32,
    language: *const c_char,
    itn: i32,
    hotwords: *const c_char,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxOfflineFireRedAsrCtcModelConfig {
    model: *const c_char,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxOfflineQwen3ASRModelConfig {
    conv_frontend: *const c_char,
    encoder: *const c_char,
    decoder: *const c_char,
    tokenizer: *const c_char,
    max_total_len: i32,
    max_new_tokens: i32,
    temperature: f32,
    top_p: f32,
    seed: i32,
    hotwords: *const c_char,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxOfflineCohereTranscribeModelConfig {
    encoder: *const c_char,
    decoder: *const c_char,
    language: *const c_char,
    use_punct: i32,
    use_itn: i32,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxOfflineW2vBertCtcModelConfig {
    model: *const c_char,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxKaldiModelConfig {
    model_dir: *const c_char,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxOfflineModelConfig {
    transducer: SherpaOnnxOfflineTransducerModelConfig,
    paraformer: SherpaOnnxOfflineParaformerModelConfig,
    nemo_ctc: SherpaOnnxOfflineNemoEncDecCtcModelConfig,
    whisper: SherpaOnnxOfflineWhisperModelConfig,
    tdnn: SherpaOnnxOfflineTdnnModelConfig,
    tokens: *const c_char,
    num_threads: i32,
    debug: i32,
    provider: *const c_char,
    model_type: *const c_char,
    modeling_unit: *const c_char,
    bpe_vocab: *const c_char,
    telespeech_ctc: *const c_char,
    sense_voice: SherpaOnnxOfflineSenseVoiceModelConfig,
    moonshine: SherpaOnnxOfflineMoonshineModelConfig,
    fire_red_asr: SherpaOnnxOfflineFireRedAsrModelConfig,
    dolphin: SherpaOnnxOfflineDolphinModelConfig,
    zipformer_ctc: SherpaOnnxOfflineZipformerCtcModelConfig,
    canary: SherpaOnnxOfflineCanaryModelConfig,
    wenet_ctc: SherpaOnnxOfflineWenetCtcModelConfig,
    omnilingual: SherpaOnnxOfflineOmnilingualAsrCtcModelConfig,
    medasr: SherpaOnnxOfflineMedAsrCtcModelConfig,
    funasr_nano: SherpaOnnxOfflineFunASRNanoModelConfig,
    fire_red_asr_ctc: SherpaOnnxOfflineFireRedAsrCtcModelConfig,
    qwen3_asr: SherpaOnnxOfflineQwen3ASRModelConfig,
    cohere_transcribe: SherpaOnnxOfflineCohereTranscribeModelConfig,
    w2v_bert_ctc: SherpaOnnxOfflineW2vBertCtcModelConfig,
    kaldi: SherpaOnnxKaldiModelConfig,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxHomophoneReplacerConfig {
    dict_dir: *const c_char,
    lexicon: *const c_char,
    rule_fsts: *const c_char,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxOfflineCtcFstDecoderConfig {
    graph: *const c_char,
    max_active: i32,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct SherpaOnnxOfflineRecognizerConfig {
    feat_config: SherpaOnnxFeatureConfig,
    model_config: SherpaOnnxOfflineModelConfig,
    lm_config: SherpaOnnxOfflineLMConfig,
    decoding_method: *const c_char,
    max_active_paths: i32,
    hotwords_file: *const c_char,
    hotwords_score: f32,
    rule_fsts: *const c_char,
    rule_fars: *const c_char,
    blank_penalty: f32,
    hr: SherpaOnnxHomophoneReplacerConfig,
    ctc_fst_decoder_config: SherpaOnnxOfflineCtcFstDecoderConfig,
}

#[repr(C)]
struct SherpaOnnxOfflineRecognizerResult {
    text: *const c_char,
    timestamps: *mut f32,
    count: i32,
    tokens: *const c_char,
    tokens_arr: *const *const c_char,
    json: *const c_char,
    lang: *const c_char,
    emotion: *const c_char,
    event: *const c_char,
    durations: *mut f32,
    ys_log_probs: *mut f32,
    segment_timestamps: *const f32,
    segment_durations: *const f32,
    segment_texts: *const c_char,
    segment_texts_arr: *const *const c_char,
    segment_count: i32,
}

struct SherpaApi {
    _c_api_lib: Library,
    _ort_lib: Option<Library>,
    get_version_str: unsafe extern "C" fn() -> *const c_char,
    create_offline_recognizer: unsafe extern "C" fn(
        *const SherpaOnnxOfflineRecognizerConfig,
    ) -> *const SherpaOnnxOfflineRecognizer,
    set_offline_recognizer_config: unsafe extern "C" fn(
        *const SherpaOnnxOfflineRecognizer,
        *const SherpaOnnxOfflineRecognizerConfig,
    ),
    destroy_offline_recognizer: unsafe extern "C" fn(*const SherpaOnnxOfflineRecognizer),
    create_offline_stream: unsafe extern "C" fn(
        *const SherpaOnnxOfflineRecognizer,
    ) -> *const SherpaOnnxOfflineStream,
    set_offline_stream_option: unsafe extern "C" fn(
        *const SherpaOnnxOfflineStream,
        *const c_char,
        *const c_char,
    ),
    destroy_offline_stream: unsafe extern "C" fn(*const SherpaOnnxOfflineStream),
    accept_waveform_offline: unsafe extern "C" fn(
        *const SherpaOnnxOfflineStream,
        i32,
        *const f32,
        i32,
    ),
    decode_offline_stream: unsafe extern "C" fn(
        *const SherpaOnnxOfflineRecognizer,
        *const SherpaOnnxOfflineStream,
    ),
    get_offline_stream_result: unsafe extern "C" fn(
        *const SherpaOnnxOfflineStream,
    ) -> *const SherpaOnnxOfflineRecognizerResult,
    destroy_offline_recognizer_result:
        unsafe extern "C" fn(*const SherpaOnnxOfflineRecognizerResult),
}

#[cfg(unix)]
fn find_first_existing(dir: &Path, names: &[&str]) -> Option<PathBuf> {
    names.iter().map(|n| dir.join(n)).find(|p| p.is_file())
}

#[cfg(unix)]
fn open_unix_global(path: &Path) -> Option<Library> {
    use libloading::os::unix::Library as UnixLibrary;
    const RTLD_NOW: c_int = 0x2;
    #[cfg(target_os = "macos")]
    const RTLD_GLOBAL: c_int = 0x8;
    #[cfg(not(target_os = "macos"))]
    const RTLD_GLOBAL: c_int = 0x100;
    // SAFETY: Loading a verified co-located shared library with RTLD_NOW | RTLD_GLOBAL so
    // `libsherpa-onnx-c-api` resolves `libonnxruntime` symbols from the bundled directory.
    unsafe { UnixLibrary::open(Some(path), RTLD_NOW | RTLD_GLOBAL) }
        .ok()
        .map(Library::from)
}

#[cfg(windows)]
fn strip_verbatim_prefix(path: &str) -> &str {
    path.strip_prefix(r"\\?\").unwrap_or(path)
}

#[cfg(windows)]
fn add_windows_dll_dir(dll_dir: &Path) {
    use windows::Win32::System::LibraryLoader::{
        AddDllDirectory, LOAD_LIBRARY_SEARCH_DEFAULT_DIRS, SetDefaultDllDirectories,
    };
    use windows::core::PCWSTR;

    let abs = std::fs::canonicalize(dll_dir).unwrap_or_else(|_| dll_dir.to_path_buf());
    let wide: Vec<u16> = strip_verbatim_prefix(&abs.to_string_lossy())
        .encode_utf16()
        .chain(std::iter::once(0))
        .collect();
    // SAFETY: Adding `onnx_dll_dir` to Win32 DLL search path so `sherpa-onnx-c-api.dll`
    // resolves co-located `onnxruntime.dll`.
    unsafe {
        let _ = SetDefaultDllDirectories(LOAD_LIBRARY_SEARCH_DEFAULT_DIRS);
        let _ = AddDllDirectory(PCWSTR(wide.as_ptr()));
    }
}

fn preload_onnxruntime(dll_dir: &Path) -> Option<Library> {
    let abs = std::fs::canonicalize(dll_dir).unwrap_or_else(|_| dll_dir.to_path_buf());
    #[cfg(windows)]
    {
        let p = abs.join("onnxruntime.dll");
        if p.is_file() {
            // SAFETY: Loading co-located `onnxruntime.dll` from `onnx_dll_dir`.
            return unsafe { Library::new(&p) }.ok();
        }
        None
    }
    #[cfg(target_os = "macos")]
    {
        let p = find_first_existing(&abs, &["libonnxruntime.dylib", "libonnxruntime.1.dylib"])?;
        open_unix_global(&p)
    }
    #[cfg(all(unix, not(target_os = "macos")))]
    {
        let p = find_first_existing(&abs, &["libonnxruntime.so", "libonnxruntime.so.1"])?;
        open_unix_global(&p)
    }
}

impl SherpaApi {
    fn load(dll_dir: &Path) -> Result<Self, HostError> {
        #[cfg(windows)]
        add_windows_dll_dir(dll_dir);

        let ort_lib = preload_onnxruntime(dll_dir);

        #[cfg(windows)]
        let lib_path = dll_dir.join("sherpa-onnx-c-api.dll");
        #[cfg(target_os = "macos")]
        let lib_path = find_first_existing(
            dll_dir,
            &["libsherpa-onnx-c-api.dylib", "libsherpa-onnx-c-api.1.dylib"],
        )
        .unwrap_or_else(|| dll_dir.join("libsherpa-onnx-c-api.dylib"));
        #[cfg(all(unix, not(target_os = "macos")))]
        let lib_path = find_first_existing(
            dll_dir,
            &["libsherpa-onnx-c-api.so", "libsherpa-onnx-c-api.1.so"],
        )
        .unwrap_or_else(|| dll_dir.join("libsherpa-onnx-c-api.so"));

        if !lib_path.is_file() {
            return Err(HostError::InitModelFailed(format!(
                "sherpa-onnx runtime library not found at {}",
                lib_path.display()
            )));
        }

        // SAFETY: Loading verified `sherpa-onnx` C API shared library from `dll_dir`.
        let lib = unsafe { Library::new(&lib_path) }.map_err(|source| HostError::LoadLibrary {
            path: lib_path.display().to_string(),
            source,
        })?;

        unsafe fn load_sym<T: Copy>(
            lib: &Library,
            sym_label: &'static str,
            name: &[u8],
        ) -> Result<T, HostError> {
            let sym: Symbol<'_, T> =
                // SAFETY: Caller verifies symbol name and C ABI signature against `c-api.h`.
                unsafe { lib.get(name) }.map_err(|source| HostError::MissingSymbol {
                    symbol: sym_label,
                    source,
                })?;
            Ok(*sym)
        }

        // SAFETY: All signatures match `rust/vendor/sherpa-onnx-v2.0.5-dev/c-api.h`.
        unsafe {
            Ok(Self {
                get_version_str: load_sym(
                    &lib,
                    "SherpaOnnxGetVersionStr",
                    b"SherpaOnnxGetVersionStr\0",
                )?,
                create_offline_recognizer: load_sym(
                    &lib,
                    "SherpaOnnxCreateOfflineRecognizer",
                    b"SherpaOnnxCreateOfflineRecognizer\0",
                )?,
                set_offline_recognizer_config: load_sym(
                    &lib,
                    "SherpaOnnxOfflineRecognizerSetConfig",
                    b"SherpaOnnxOfflineRecognizerSetConfig\0",
                )?,
                destroy_offline_recognizer: load_sym(
                    &lib,
                    "SherpaOnnxDestroyOfflineRecognizer",
                    b"SherpaOnnxDestroyOfflineRecognizer\0",
                )?,
                create_offline_stream: load_sym(
                    &lib,
                    "SherpaOnnxCreateOfflineStream",
                    b"SherpaOnnxCreateOfflineStream\0",
                )?,
                set_offline_stream_option: load_sym(
                    &lib,
                    "SherpaOnnxOfflineStreamSetOption",
                    b"SherpaOnnxOfflineStreamSetOption\0",
                )?,
                destroy_offline_stream: load_sym(
                    &lib,
                    "SherpaOnnxDestroyOfflineStream",
                    b"SherpaOnnxDestroyOfflineStream\0",
                )?,
                accept_waveform_offline: load_sym(
                    &lib,
                    "SherpaOnnxAcceptWaveformOffline",
                    b"SherpaOnnxAcceptWaveformOffline\0",
                )?,
                decode_offline_stream: load_sym(
                    &lib,
                    "SherpaOnnxDecodeOfflineStream",
                    b"SherpaOnnxDecodeOfflineStream\0",
                )?,
                get_offline_stream_result: load_sym(
                    &lib,
                    "SherpaOnnxGetOfflineStreamResult",
                    b"SherpaOnnxGetOfflineStreamResult\0",
                )?,
                destroy_offline_recognizer_result: load_sym(
                    &lib,
                    "SherpaOnnxDestroyOfflineRecognizerResult",
                    b"SherpaOnnxDestroyOfflineRecognizerResult\0",
                )?,
                _c_api_lib: lib,
                _ort_lib: ort_lib,
            })
        }
    }
}

fn c_path(path: &Path) -> Result<CString, HostError> {
    let raw = path.to_string_lossy();
    #[cfg(windows)]
    let normalized = strip_verbatim_prefix(&raw);
    #[cfg(not(windows))]
    let normalized = raw.as_ref();
    CString::new(normalized.as_bytes()).map_err(HostError::from)
}

unsafe fn cstr_to_string(ptr: *const c_char) -> String {
    if ptr.is_null() {
        return String::new();
    }
    // SAFETY: Caller guarantees `ptr` is a valid NUL-terminated C string.
    unsafe { CStr::from_ptr(ptr) }
        .to_string_lossy()
        .into_owned()
}

/// Live `sherpa-onnx` offline recognizer wrapping Parakeet TDT, Moonshine, Canary-1B-v2,
/// Cohere Transcribe 2.0 Nano, NeMo CTC, or Zipformer ONNX models.
pub struct SherpaEngine {
    api: SherpaApi,
    recognizer: *const SherpaOnnxOfflineRecognizer,
    engine_kind: ModelEngine,
    model_dir: PathBuf,
    threads: u32,
    active_canary_lang: String,
    version: String,
}

impl fmt::Debug for SherpaEngine {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("SherpaEngine")
            .field("version", &self.version)
            .finish_non_exhaustive()
    }
}

impl Drop for SherpaEngine {
    fn drop(&mut self) {
        if !self.recognizer.is_null() {
            // SAFETY: `self.recognizer` was returned by `SherpaOnnxCreateOfflineRecognizer`.
            unsafe { (self.api.destroy_offline_recognizer)(self.recognizer) };
            self.recognizer = null();
        }
    }
}

/// Normalize a language code for `sherpa-onnx` multilingual decoders (`Canary` / `Cohere`),
/// stripping region tags (`"ar-EG"` -> `"ar"`) and falling back to `fallback` for empty/`"auto"`.
fn normalize_sherpa_lang(language: &str, fallback: &str) -> String {
    let trimmed = language.trim().to_ascii_lowercase();
    if trimmed.is_empty() || trimmed == "auto" {
        return fallback.to_owned();
    }
    trimmed
        .split(['-', '_'])
        .next()
        .filter(|s| !s.is_empty())
        .unwrap_or(fallback)
        .to_owned()
}

impl SherpaEngine {
    /// Load a Parakeet TDT or Moonshine ONNX model from `model_dir` using `onnx_dll_dir`.
    pub fn load(
        onnx_dll_dir: &Path,
        model_dir: &Path,
        engine_kind: ModelEngine,
        threads: u32,
    ) -> Result<Self, HostError> {
        let api = SherpaApi::load(onnx_dll_dir)?;
        // SAFETY: `SherpaOnnxGetVersionStr` returns a static NUL-terminated string.
        let version = unsafe { cstr_to_string((api.get_version_str)()) };

        // SAFETY: `SherpaOnnxOfflineRecognizerConfig` is a plain C struct of pointers/ints/floats
        // designed to be zero-initialized (`memset(&config, 0, sizeof(config))` per `c-api.h`).
        let mut cfg: SherpaOnnxOfflineRecognizerConfig = unsafe { std::mem::zeroed() };
        cfg.feat_config.sample_rate = 16_000;
        cfg.feat_config.feature_dim = 80;
        cfg.model_config.num_threads = threads.clamp(1, 16) as i32;
        cfg.model_config.debug = 0;

        let provider = CString::new("cpu")?;
        let decoding_method = CString::new("greedy_search")?;
        let tokens = c_path(&model_dir.join("tokens.txt"))?;
        cfg.model_config.provider = provider.as_ptr();
        cfg.model_config.tokens = tokens.as_ptr();
        cfg.decoding_method = decoding_method.as_ptr();

        // Keep owned CStrings alive across `SherpaOnnxCreateOfflineRecognizer`.
        let mut owned: Vec<CString> = Vec::new();
        let mut initial_canary_lang = String::new();
        match engine_kind {
            ModelEngine::SherpaParakeetTdt => {
                let encoder = c_path(&model_dir.join("encoder.int8.onnx"))?;
                let decoder = c_path(&model_dir.join("decoder.int8.onnx"))?;
                let joiner = c_path(&model_dir.join("joiner.int8.onnx"))?;
                let model_type = CString::new("nemo_transducer")?;
                cfg.model_config.transducer.encoder = encoder.as_ptr();
                cfg.model_config.transducer.decoder = decoder.as_ptr();
                cfg.model_config.transducer.joiner = joiner.as_ptr();
                cfg.model_config.model_type = model_type.as_ptr();
                owned.extend([encoder, decoder, joiner, model_type]);
            }
            ModelEngine::SherpaZipformer => {
                let encoder = c_path(&model_dir.join("encoder.int8.onnx"))?;
                let decoder = c_path(&model_dir.join("decoder.int8.onnx"))?;
                let joiner = c_path(&model_dir.join("joiner.int8.onnx"))?;
                cfg.model_config.transducer.encoder = encoder.as_ptr();
                cfg.model_config.transducer.decoder = decoder.as_ptr();
                cfg.model_config.transducer.joiner = joiner.as_ptr();
                owned.extend([encoder, decoder, joiner]);
            }
            ModelEngine::SherpaNemoCtc => {
                let model = c_path(&model_dir.join("model.int8.onnx"))?;
                cfg.model_config.nemo_ctc.model = model.as_ptr();
                owned.push(model);
            }
            ModelEngine::SherpaCanary => {
                cfg.feat_config.feature_dim = 128;
                let encoder = c_path(&model_dir.join("encoder.int8.onnx"))?;
                let decoder = c_path(&model_dir.join("decoder.int8.onnx"))?;
                let lang = CString::new("en")?;
                cfg.model_config.canary.encoder = encoder.as_ptr();
                cfg.model_config.canary.decoder = decoder.as_ptr();
                cfg.model_config.canary.src_lang = lang.as_ptr();
                cfg.model_config.canary.tgt_lang = lang.as_ptr();
                cfg.model_config.canary.use_pnc = 1;
                initial_canary_lang = "en".to_owned();
                owned.extend([encoder, decoder, lang]);
            }
            ModelEngine::SherpaCohereTranscribe => {
                cfg.feat_config.feature_dim = 128;
                let encoder = c_path(&model_dir.join("cohere-encoder.int8.onnx"))?;
                let decoder = c_path(&model_dir.join("cohere-decoder.int8.onnx"))?;
                let lang = CString::new("en")?;
                cfg.model_config.cohere_transcribe.encoder = encoder.as_ptr();
                cfg.model_config.cohere_transcribe.decoder = decoder.as_ptr();
                cfg.model_config.cohere_transcribe.language = lang.as_ptr();
                cfg.model_config.cohere_transcribe.use_punct = 1;
                cfg.model_config.cohere_transcribe.use_itn = 1;
                owned.extend([encoder, decoder, lang]);
            }
            ModelEngine::SherpaMoonshine => {
                let pre = c_path(&model_dir.join("preprocess.onnx"))?;
                let enc = c_path(&model_dir.join("encode.int8.onnx"))?;
                let unc = c_path(&model_dir.join("uncached_decode.int8.onnx"))?;
                let cac = c_path(&model_dir.join("cached_decode.int8.onnx"))?;
                cfg.model_config.moonshine.preprocessor = pre.as_ptr();
                cfg.model_config.moonshine.encoder = enc.as_ptr();
                cfg.model_config.moonshine.uncached_decoder = unc.as_ptr();
                cfg.model_config.moonshine.cached_decoder = cac.as_ptr();
                owned.extend([pre, enc, unc, cac]);
            }
            ModelEngine::WhisperCpp | ModelEngine::TinyAsr | ModelEngine::TranscribeCpp => {
                return Err(HostError::InitModelFailed(
                    "this model does not run on sherpa-onnx".into(),
                ));
            }
        }

        // SAFETY: All pointer fields in `cfg` remain valid for the duration of this call.
        let recognizer = unsafe { (api.create_offline_recognizer)(&cfg) };
        drop(owned);
        drop((provider, decoding_method, tokens));

        if recognizer.is_null() {
            return Err(HostError::InitModelFailed(format!(
                "sherpa-onnx failed to initialize model from {}",
                model_dir.display()
            )));
        }

        Ok(Self {
            api,
            recognizer,
            engine_kind,
            model_dir: model_dir.to_path_buf(),
            threads,
            active_canary_lang: initial_canary_lang,
            version,
        })
    }

    /// Update the Canary-1B-v2 `src_lang` / `tgt_lang` in-place (0 ms, no model reload).
    fn ensure_canary_language(&mut self, language: &str) -> Result<(), HostError> {
        let norm = normalize_sherpa_lang(language, "en");
        if self.active_canary_lang == norm {
            return Ok(());
        }
        // SAFETY: Zero-initialized C config struct matching `c-api.h`.
        let mut cfg: SherpaOnnxOfflineRecognizerConfig = unsafe { std::mem::zeroed() };
        cfg.feat_config.sample_rate = 16_000;
        cfg.feat_config.feature_dim = 128;
        cfg.model_config.num_threads = self.threads.clamp(1, 16) as i32;
        let provider = CString::new("cpu")?;
        let decoding_method = CString::new("greedy_search")?;
        let tokens = c_path(&self.model_dir.join("tokens.txt"))?;
        let encoder = c_path(&self.model_dir.join("encoder.int8.onnx"))?;
        let decoder = c_path(&self.model_dir.join("decoder.int8.onnx"))?;
        let lang_c = CString::new(norm.as_str())?;
        cfg.model_config.provider = provider.as_ptr();
        cfg.model_config.tokens = tokens.as_ptr();
        cfg.decoding_method = decoding_method.as_ptr();
        cfg.model_config.canary.encoder = encoder.as_ptr();
        cfg.model_config.canary.decoder = decoder.as_ptr();
        cfg.model_config.canary.src_lang = lang_c.as_ptr();
        cfg.model_config.canary.tgt_lang = lang_c.as_ptr();
        cfg.model_config.canary.use_pnc = 1;
        // SAFETY: `self.recognizer` and all pointer fields in `cfg` remain valid for this call.
        unsafe { (self.api.set_offline_recognizer_config)(self.recognizer, &cfg) };
        drop((provider, decoding_method, tokens, encoder, decoder, lang_c));
        self.active_canary_lang = norm;
        Ok(())
    }

    /// Return the loaded `sherpa-onnx` version string (e.g. `"2.0.5"`).
    #[must_use]
    pub fn version(&self) -> &str {
        &self.version
    }

    /// Transcribe mono 16 kHz `f32` PCM samples using the loaded ONNX model.
    pub fn transcribe(
        &mut self,
        audio: &[f32],
        language: &str,
    ) -> Result<Vec<HostSegment>, HostError> {
        if audio.is_empty() {
            return Ok(Vec::new());
        }

        if self.engine_kind == ModelEngine::SherpaCanary {
            self.ensure_canary_language(language)?;
        }

        // SAFETY: `self.recognizer` is a valid non-null handle.
        let stream = unsafe { (self.api.create_offline_stream)(self.recognizer) };
        if stream.is_null() {
            return Err(HostError::InferenceFailed(-1));
        }

        struct StreamGuard<'a> {
            api: &'a SherpaApi,
            stream: *const SherpaOnnxOfflineStream,
        }
        impl Drop for StreamGuard<'_> {
            fn drop(&mut self) {
                // SAFETY: `self.stream` was created by `create_offline_stream`.
                unsafe { (self.api.destroy_offline_stream)(self.stream) };
            }
        }
        let _stream_guard = StreamGuard {
            api: &self.api,
            stream,
        };

        if self.engine_kind == ModelEngine::SherpaCohereTranscribe {
            let norm = normalize_sherpa_lang(language, "en");
            if norm == "zh" {
                return Err(HostError::InitModelFailed(
                    "Cohere Transcribe 2.0 Nano int8 is disabled for Mandarin (zh) due to decoder repetition; select Whisper for Mandarin.".into(),
                ));
            }
            let key = CString::new("language")?;
            let val = CString::new(norm.as_str())?;
            // SAFETY: `stream`, `key`, and `val` are valid for the duration of the call.
            unsafe { (self.api.set_offline_stream_option)(stream, key.as_ptr(), val.as_ptr()) };
        }

        // Pad 0.55 s of trailing silence so offline Conformer/Transducer/CTC/Canary encoders
        // flush final lookahead frames instead of clipping the last words of a sentence.
        const TAIL_SILENCE_SAMPLES: usize = 8_800;
        let mut padded = Vec::with_capacity(audio.len() + TAIL_SILENCE_SAMPLES);
        padded.extend_from_slice(audio);
        padded.resize(audio.len() + TAIL_SILENCE_SAMPLES, 0.0_f32);
        let padded_samples = i32::try_from(padded.len())
            .map_err(|_| HostError::AudioTooLarge(padded.len()))?;

        // SAFETY: `stream` is valid and `padded` holds `padded_samples` contiguous 16 kHz `f32` samples.
        unsafe {
            (self.api.accept_waveform_offline)(stream, 16_000, padded.as_ptr(), padded_samples);
            (self.api.decode_offline_stream)(self.recognizer, stream);
        }

        // SAFETY: `stream` has been decoded.
        let result = unsafe { (self.api.get_offline_stream_result)(stream) };
        if result.is_null() {
            return Ok(Vec::new());
        }

        // SAFETY: `result` is non-null and valid until `destroy_offline_recognizer_result`.
        let text = unsafe { cstr_to_string((*result).text) };
        // SAFETY: Free snapshot returned by `get_offline_stream_result`.
        unsafe { (self.api.destroy_offline_recognizer_result)(result) };

        let trimmed = text.trim();
        if trimmed.is_empty() {
            return Ok(Vec::new());
        }

        Ok(vec![HostSegment {
            text: trimmed.to_owned(),
            no_speech_prob: 0.0,
            avg_logprob: 0.0,
        }])
    }
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use std::mem::{offset_of, size_of};

    use super::*;

    /// Ground-truth 64-bit C ABI layout verified directly with `gcc` against
    /// `rust/vendor/sherpa-onnx-v2.0.5-dev/c-api.h` (commit `bf08db5e63`).
    #[test]
    #[cfg(target_pointer_width = "64")]
    fn c_abi_struct_layout_matches_v2_0_5_dev_header() {
        assert_eq!(size_of::<SherpaOnnxOfflineModelConfig>(), 520);
        assert_eq!(offset_of!(SherpaOnnxOfflineModelConfig, transducer), 0);
        assert_eq!(offset_of!(SherpaOnnxOfflineModelConfig, tokens), 96);
        assert_eq!(offset_of!(SherpaOnnxOfflineModelConfig, num_threads), 104);
        assert_eq!(offset_of!(SherpaOnnxOfflineModelConfig, provider), 112);
        assert_eq!(offset_of!(SherpaOnnxOfflineModelConfig, model_type), 120);
        assert_eq!(offset_of!(SherpaOnnxOfflineModelConfig, moonshine), 176);
        assert_eq!(offset_of!(SherpaOnnxOfflineModelConfig, canary), 248);
        assert_eq!(
            offset_of!(SherpaOnnxOfflineModelConfig, cohere_transcribe),
            472
        );
        assert_eq!(offset_of!(SherpaOnnxOfflineModelConfig, w2v_bert_ctc), 504);
        assert_eq!(offset_of!(SherpaOnnxOfflineModelConfig, kaldi), 512);

        assert_eq!(size_of::<SherpaOnnxOfflineRecognizerConfig>(), 640);
        assert_eq!(
            offset_of!(SherpaOnnxOfflineRecognizerConfig, model_config),
            8
        );
        assert_eq!(
            offset_of!(SherpaOnnxOfflineRecognizerConfig, decoding_method),
            544
        );
        assert_eq!(
            offset_of!(SherpaOnnxOfflineRecognizerConfig, ctc_fst_decoder_config),
            624
        );

        assert_eq!(size_of::<SherpaOnnxOfflineRecognizerResult>(), 128);
        assert_eq!(offset_of!(SherpaOnnxOfflineRecognizerResult, text), 0);
        assert_eq!(offset_of!(SherpaOnnxOfflineRecognizerResult, lang), 48);
    }

    /// Optional live integration benchmark (runs only when `EQHO_LIVE_ONNX_DLL_DIR`,
    /// `EQHO_LIVE_ONNX_MODEL_DIR`, and `EQHO_LIVE_ONNX_WAV` are all set).
    #[test]
    fn live_sherpa_onnx_transcribe_if_enabled() {
        let (Ok(dll_dir), Ok(model_dir), Ok(wav_path)) = (
            std::env::var("EQHO_LIVE_ONNX_DLL_DIR"),
            std::env::var("EQHO_LIVE_ONNX_MODEL_DIR"),
            std::env::var("EQHO_LIVE_ONNX_WAV"),
        ) else {
            return;
        };
        let kind = match std::env::var("EQHO_LIVE_ONNX_KIND").as_deref() {
            Ok("parakeet") => ModelEngine::SherpaParakeetTdt,
            _ => ModelEngine::SherpaMoonshine,
        };
        let raw = std::fs::read(&wav_path).expect("read test wav");
        // Parse standard 16-bit PCM mono WAV header cleanly.
        let data_pos = raw
            .windows(4)
            .position(|w| w == b"data")
            .expect("wav data chunk");
        let pcm_bytes = &raw[data_pos + 8..];
        let samples: Vec<f32> = pcm_bytes
            .chunks_exact(2)
            .map(|b| f32::from(i16::from_le_bytes([b[0], b[1]])) / 32768.0)
            .collect();
        let t_load = std::time::Instant::now();
        let mut eng = SherpaEngine::load(
            Path::new(&dll_dir),
            Path::new(&model_dir),
            kind,
            eqho_core::modelpick::optimal_cpu_inference_threads(),
        )
        .expect("load SherpaEngine");
        let load_ms = t_load.elapsed().as_millis();
        let t_inf = std::time::Instant::now();
        let segs = eng.transcribe(&samples, "en").expect("transcribe audio");
        let inf_ms = t_inf.elapsed().as_millis();
        let text: String = segs.iter().map(|s| s.text.as_str()).collect::<Vec<_>>().join(" ");
        eprintln!(
            "[live sherpa-onnx {}] load={}ms infer={}ms audio={:.2}s text={:?}",
            eng.version(),
            load_ms,
            inf_ms,
            samples.len() as f64 / 16_000.0,
            text
        );
        assert!(!text.trim().is_empty(), "expected non-empty live transcript");
    }
}
