//! Dynamic `whisper.cpp v1.8.4` C ABI loader for Android / Unix via `libloading`.
//!
//! Struct layouts and function signatures match `whisper.cpp v1.8.4` (`whisper.h`)
//! and `rust/apps/eqho/eqho-host/src/whisper_ffi.rs` verbatim.

use std::ffi::{CStr, CString, c_char, c_int, c_void};
use std::fmt;
use std::path::{Path, PathBuf};
use std::sync::OnceLock;
use std::time::Instant;

use eqho_core::vad::Segment;
use libloading::{Library, Symbol};

const TARGET_SAMPLE_RATE: usize = 16_000;
const MOBILE_AUTO_MAX_THREADS: u32 = 4;
const MOBILE_EXPLICIT_MAX_THREADS: u32 = 16;

/// `ggml_backend_dev_type` C enum values from `ggml-backend.h`.
const GGML_BACKEND_DEV_CPU: c_int = 0;
const GGML_BACKEND_DEV_GPU: c_int = 1;
const GGML_BACKEND_DEV_IGPU: c_int = 2;

/// Highest-scoring-first Android ARMv8 dynamic CPU backend candidates
/// (`GGML_BACKEND_DL=ON` + `GGML_CPU_ALL_VARIANTS=ON` builds).
const ANDROID_CPU_BACKEND_CANDIDATES: &[(&str, &str)] = &[
    ("libggml-cpu-android_armv8.6_1.so", "ARMv8.6 (I8MM+DotProd+FP16)"),
    ("libggml-cpu-android_armv8.2_2.so", "ARMv8.2 (DotProd+FP16)"),
    ("libggml-cpu-android_armv8.2_1.so", "ARMv8.2 (DotProd)"),
    ("libggml-cpu-android_armv8.0_1.so", "ARMv8.0 (NEON)"),
    ("libggml-cpu.so", "CPU"),
];

/// Remembers the dynamic CPU variant registered by an earlier `WhisperApi::load`
/// in this process so engine re-initializations keep reporting the true variant.
static REGISTERED_CPU_VARIANT: OnceLock<String> = OnceLock::new();

type WhisperToken = i32;

#[repr(C)]
struct WhisperContext {
    _private: [u8; 0],
}

#[repr(C)]
struct WhisperState {
    _private: [u8; 0],
}

#[repr(C)]
struct WhisperGrammarElement {
    r#type: c_int,
    value: u32,
}

#[repr(C)]
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[allow(dead_code)]
enum WhisperAlignmentHeadsPreset {
    None = 0,
    NTopMost = 1,
    Custom = 2,
    TinyEn = 3,
    Tiny = 4,
    BaseEn = 5,
    Base = 6,
    SmallEn = 7,
    Small = 8,
    MediumEn = 9,
    Medium = 10,
    LargeV1 = 11,
    LargeV2 = 12,
    LargeV3 = 13,
    LargeV3Turbo = 14,
}

#[repr(C)]
#[derive(Debug, Clone, Copy)]
struct WhisperAhead {
    n_text_layer: c_int,
    n_head: c_int,
}

#[repr(C)]
#[derive(Debug, Clone, Copy)]
struct WhisperAheads {
    n_heads: usize,
    heads: *const WhisperAhead,
}

#[repr(C)]
#[derive(Debug, Clone, Copy)]
struct WhisperContextParams {
    use_gpu: bool,
    flash_attn: bool,
    gpu_device: c_int,
    dtw_token_timestamps: bool,
    dtw_aheads_preset: WhisperAlignmentHeadsPreset,
    dtw_n_top: c_int,
    dtw_aheads: WhisperAheads,
    dtw_mem_size: usize,
}

#[repr(C)]
#[derive(Debug, Clone, Copy)]
struct WhisperTokenData {
    id: WhisperToken,
    tid: WhisperToken,
    p: f32,
    plog: f32,
    pt: f32,
    ptsum: f32,
    t0: i64,
    t1: i64,
    t_dtw: i64,
    vlen: f32,
}

#[repr(C)]
#[derive(Debug, Clone, Copy)]
struct WhisperVadParams {
    threshold: f32,
    min_speech_duration_ms: c_int,
    min_silence_duration_ms: c_int,
    max_speech_duration_s: f32,
    speech_pad_ms: c_int,
    samples_overlap: f32,
}

#[repr(C)]
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[allow(dead_code)]
enum WhisperSamplingStrategy {
    Greedy = 0,
    BeamSearch = 1,
}

#[repr(C)]
#[derive(Debug, Clone, Copy)]
struct WhisperGreedyParams {
    best_of: c_int,
}

#[repr(C)]
#[derive(Debug, Clone, Copy)]
struct WhisperBeamSearchParams {
    beam_size: c_int,
    patience: f32,
}

type WhisperNewSegmentCallback = Option<
    unsafe extern "C" fn(
        ctx: *mut WhisperContext,
        state: *mut WhisperState,
        n_new: c_int,
        user_data: *mut c_void,
    ),
>;

type WhisperProgressCallback = Option<
    unsafe extern "C" fn(
        ctx: *mut WhisperContext,
        state: *mut WhisperState,
        progress: c_int,
        user_data: *mut c_void,
    ),
>;

type WhisperEncoderBeginCallback = Option<
    unsafe extern "C" fn(
        ctx: *mut WhisperContext,
        state: *mut WhisperState,
        user_data: *mut c_void,
    ) -> bool,
>;

type GgmlAbortCallback = Option<unsafe extern "C" fn(user_data: *mut c_void) -> bool>;

type WhisperLogitsFilterCallback = Option<
    unsafe extern "C" fn(
        ctx: *mut WhisperContext,
        state: *mut WhisperState,
        tokens: *const WhisperTokenData,
        n_tokens: c_int,
        logits: *mut f32,
        user_data: *mut c_void,
    ),
>;

#[repr(C)]
#[derive(Debug, Clone, Copy)]
struct WhisperFullParams {
    strategy: WhisperSamplingStrategy,
    n_threads: c_int,
    n_max_text_ctx: c_int,
    offset_ms: c_int,
    duration_ms: c_int,
    translate: bool,
    no_context: bool,
    no_timestamps: bool,
    single_segment: bool,
    print_special: bool,
    print_progress: bool,
    print_realtime: bool,
    print_timestamps: bool,
    token_timestamps: bool,
    thold_pt: f32,
    thold_ptsum: f32,
    max_len: c_int,
    split_on_word: bool,
    max_tokens: c_int,
    debug_mode: bool,
    audio_ctx: c_int,
    tdrz_enable: bool,
    suppress_regex: *const c_char,
    initial_prompt: *const c_char,
    carry_initial_prompt: bool,
    prompt_tokens: *const WhisperToken,
    prompt_n_tokens: c_int,
    language: *const c_char,
    detect_language: bool,
    suppress_blank: bool,
    suppress_nst: bool,
    temperature: f32,
    max_initial_ts: f32,
    length_penalty: f32,
    temperature_inc: f32,
    entropy_thold: f32,
    logprob_thold: f32,
    no_speech_thold: f32,
    greedy: WhisperGreedyParams,
    beam_search: WhisperBeamSearchParams,
    new_segment_callback: WhisperNewSegmentCallback,
    new_segment_callback_user_data: *mut c_void,
    progress_callback: WhisperProgressCallback,
    progress_callback_user_data: *mut c_void,
    encoder_begin_callback: WhisperEncoderBeginCallback,
    encoder_begin_callback_user_data: *mut c_void,
    abort_callback: GgmlAbortCallback,
    abort_callback_user_data: *mut c_void,
    logits_filter_callback: WhisperLogitsFilterCallback,
    logits_filter_callback_user_data: *mut c_void,
    grammar_rules: *const *const WhisperGrammarElement,
    n_grammar_rules: usize,
    i_start_rule: usize,
    grammar_penalty: f32,
    vad: bool,
    vad_model_path: *const c_char,
    vad_params: WhisperVadParams,
}

/// Internal error type for dynamic `whisper.cpp` loading and inference.
#[derive(Debug, thiserror::Error)]
pub enum WhisperAbiError {
    #[error("invalid path: {0}")]
    InvalidPath(String),
    #[error("failed to load native library '{path}': {message}")]
    LoadLibrary { path: String, message: String },
    #[error("missing whisper.cpp symbol '{symbol}': {message}")]
    MissingSymbol { symbol: &'static str, message: String },
    #[error("whisper.cpp returned null default parameters")]
    NullDefaultParams,
    #[error("failed to initialize whisper model from '{0}'")]
    InitModelFailed(String),
    #[error("audio buffer too large ({0} samples)")]
    AudioTooLarge(usize),
    #[error("whisper_full failed with status code {0}")]
    InferenceFailed(c_int),
}

struct WhisperApi {
    // Drop order is top-to-bottom: close `libwhisper` before `libggml` / `libggml-cpu` / `libggml-base`.
    _whisper_lib: Library,
    _ggml_lib: Option<Library>,
    _ggml_cpu_lib: Option<Library>,
    _ggml_base_lib: Option<Library>,
    whisper_version: unsafe extern "C" fn() -> *const c_char,
    whisper_print_system_info: unsafe extern "C" fn() -> *const c_char,
    whisper_context_default_params_by_ref: unsafe extern "C" fn() -> *mut WhisperContextParams,
    whisper_free_context_params: unsafe extern "C" fn(params: *mut WhisperContextParams),
    whisper_init_from_file_with_params: unsafe extern "C" fn(
        path_model: *const c_char,
        params: WhisperContextParams,
    ) -> *mut WhisperContext,
    whisper_free: unsafe extern "C" fn(ctx: *mut WhisperContext),
    whisper_full_default_params_by_ref:
        unsafe extern "C" fn(strategy: WhisperSamplingStrategy) -> *mut WhisperFullParams,
    whisper_free_params: unsafe extern "C" fn(params: *mut WhisperFullParams),
    whisper_full: unsafe extern "C" fn(
        ctx: *mut WhisperContext,
        params: WhisperFullParams,
        samples: *const f32,
        n_samples: c_int,
    ) -> c_int,
    whisper_full_n_segments: unsafe extern "C" fn(ctx: *mut WhisperContext) -> c_int,
    whisper_full_get_segment_text:
        unsafe extern "C" fn(ctx: *mut WhisperContext, i_segment: c_int) -> *const c_char,
    whisper_full_get_segment_no_speech_prob:
        unsafe extern "C" fn(ctx: *mut WhisperContext, i_segment: c_int) -> f32,
    whisper_full_n_tokens:
        unsafe extern "C" fn(ctx: *mut WhisperContext, i_segment: c_int) -> c_int,
    whisper_full_get_token_data: unsafe extern "C" fn(
        ctx: *mut WhisperContext,
        i_segment: c_int,
        i_token: c_int,
    ) -> WhisperTokenData,
    whisper_token_eot: unsafe extern "C" fn(ctx: *mut WhisperContext) -> WhisperToken,
    cpu_variant: String,
    gpu_available: bool,
}

unsafe fn load_sym<T: Copy>(lib: &Library, name: &'static str) -> Result<T, WhisperAbiError> {
    let mut bytes = Vec::with_capacity(name.len() + 1);
    bytes.extend_from_slice(name.as_bytes());
    bytes.push(0);
    // SAFETY: Caller guarantees `T` matches the exact C ABI signature of `name` in whisper.h.
    let sym: Symbol<'_, T> =
        unsafe { lib.get(&bytes) }.map_err(|err| WhisperAbiError::MissingSymbol {
            symbol: name,
            message: err.to_string(),
        })?;
    Ok(*sym)
}

#[cfg(unix)]
fn open_shared_lib(target: &std::ffi::OsStr) -> Result<Library, libloading::Error> {
    use libloading::os::unix::{Library as UnixLibrary, RTLD_GLOBAL, RTLD_NOW};
    // SAFETY: Loading a native shared library (`libggml*.so` / `libwhisper.so`) with
    // `RTLD_NOW | RTLD_GLOBAL` so sibling libraries resolve symbols cleanly on Android/Unix.
    unsafe { UnixLibrary::open(Some(target), RTLD_NOW | RTLD_GLOBAL) }.map(Library::from)
}

#[cfg(not(unix))]
fn open_shared_lib(target: &std::ffi::OsStr) -> Result<Library, libloading::Error> {
    // SAFETY: Loading a native shared library on non-Unix host targets.
    unsafe { Library::new(target) }
}

fn find_candidate_in_dir(dir: &Path, candidates: &[&str]) -> Option<PathBuf> {
    candidates.iter().map(|name| dir.join(name)).find(|p| p.is_file())
}

fn load_optional_dep(
    lib_dir: Option<&Path>,
    apk_zip_dir: Option<&str>,
    candidates: &[&str],
) -> Option<Library> {
    if let Some(dir) = lib_dir
        && let Some(path) = find_candidate_in_dir(dir, candidates)
        && let Ok(lib) = open_shared_lib(path.as_os_str())
    {
        return Some(lib);
    }
    if let Some(zip_dir) = apk_zip_dir {
        let base = zip_dir.trim_end_matches('/');
        for name in candidates {
            let full = format!("{base}/{name}");
            if let Ok(lib) = open_shared_lib(std::ffi::OsStr::new(&full)) {
                return Some(lib);
            }
        }
    }
    // Fallback to bare library names so Android APK-mapped uncompressed `.so` files
    // (`useLegacyPackaging = false`, where `nativeLibraryDir` is empty) resolve cleanly
    // through the app's dynamic linker namespace.
    for name in candidates {
        if let Ok(lib) = open_shared_lib(std::ffi::OsStr::new(name)) {
            return Some(lib);
        }
    }
    None
}

/// Build ordered `dlopen` candidate strings for a dynamic GGML backend:
/// 1. Real filesystem path when the file exists on disk in `dir`.
/// 2. Android APK zip-entry path (`.../base.apk!/lib/<abi>/<name>`) when provided
///    by `BaseDexClassLoader.findLibrary()` under `useLegacyPackaging = false`.
/// 3. Bare library filename fallback for dynamic linker namespace lookup.
fn backend_dlopen_candidates(
    dir: Option<&Path>,
    apk_zip_dir: Option<&str>,
    name: &str,
) -> Vec<String> {
    let mut out = Vec::with_capacity(3);
    if let Some(d) = dir.filter(|d| d.join(name).is_file()) {
        out.push(d.join(name).display().to_string());
    }
    if let Some(zip_dir) = apk_zip_dir {
        let base = zip_dir.trim_end_matches('/');
        if !base.is_empty() {
            out.push(format!("{base}/{name}"));
        }
    }
    out.push(name.to_owned());
    out
}

/// Try registering one dynamic GGML backend via `ggml_backend_load`; returns `true`
/// on a non-null registered backend.
fn try_load_backend(
    load_fn: unsafe extern "C" fn(*const c_char) -> *mut c_void,
    dir: Option<&Path>,
    apk_zip_dir: Option<&str>,
    name: &str,
) -> bool {
    for arg in backend_dlopen_candidates(dir, apk_zip_dir, name) {
        let Ok(cstr) = CString::new(arg.as_bytes()) else {
            continue;
        };
        // SAFETY: `cstr` is a valid null-terminated library path / filename and
        // `ggml_backend_load` matches `ggml-backend.h`.
        if !(unsafe { load_fn(cstr.as_ptr()) }).is_null() {
            return true;
        }
    }
    false
}

#[cfg(target_os = "macos")]
const GGML_BASE_NAMES: &[&str] = &["libggml-base.dylib", "libggml-base.0.dylib"];
#[cfg(windows)]
const GGML_BASE_NAMES: &[&str] = &["ggml-base.dll"];
#[cfg(not(any(target_os = "macos", windows)))]
const GGML_BASE_NAMES: &[&str] = &["libggml-base.so", "libggml-base.so.0"];

#[cfg(target_os = "macos")]
const GGML_CPU_NAMES: &[&str] = &["libggml-cpu.dylib", "libggml-cpu.0.dylib"];
#[cfg(windows)]
const GGML_CPU_NAMES: &[&str] = &["ggml-cpu.dll"];
#[cfg(not(any(target_os = "macos", windows)))]
const GGML_CPU_NAMES: &[&str] = &["libggml-cpu.so", "libggml-cpu.so.0"];

#[cfg(target_os = "macos")]
const GGML_NAMES: &[&str] = &["libggml.dylib", "libggml.0.dylib"];
#[cfg(windows)]
const GGML_NAMES: &[&str] = &["ggml.dll"];
#[cfg(not(any(target_os = "macos", windows)))]
const GGML_NAMES: &[&str] = &["libggml.so", "libggml.so.0"];

#[cfg(target_os = "macos")]
const WHISPER_NAMES: &[&str] = &["libwhisper.dylib", "libwhisper.1.dylib"];
#[cfg(windows)]
const WHISPER_NAMES: &[&str] = &["whisper.dll"];
#[cfg(not(any(target_os = "macos", windows)))]
const WHISPER_NAMES: &[&str] = &["libwhisper.so", "libwhisper.so.1"];

impl WhisperApi {
    fn load(lib_dir: Option<&Path>, request_gpu: bool) -> Result<Self, WhisperAbiError> {
        // On Android 10+ with `useLegacyPackaging = false` (16 KB APK-mapped `.so` files),
        // `applicationInfo.nativeLibraryDir` may be empty on disk while Kotlin passes the
        // APK zip path `.../base.apk!/lib/<abi>` resolved via `BaseDexClassLoader.findLibrary()`.
        // Distinguish real filesystem directories containing `libwhisper*` from APK zip paths.
        let apk_zip_dir_owned: Option<String> = lib_dir.and_then(|dir| {
            let s = dir.to_string_lossy();
            if s.contains("!/") {
                Some(s.into_owned())
            } else {
                None
            }
        });
        let apk_zip_dir = apk_zip_dir_owned.as_deref();
        let resolved_dir: Option<PathBuf> = if apk_zip_dir.is_some() {
            None
        } else {
            lib_dir.and_then(|dir| {
                if dir.is_dir() && find_candidate_in_dir(dir, WHISPER_NAMES).is_some() {
                    Some(std::fs::canonicalize(dir).unwrap_or_else(|_| dir.to_path_buf()))
                } else {
                    None
                }
            })
        };
        let dir_ref = resolved_dir.as_deref();

        // Preload co-located GGML libraries in topological order (`ggml-base` -> `ggml-cpu` -> `ggml`)
        // before opening `libwhisper.so`. The static `libggml-cpu.so` (when present) acts as the
        // baseline CPU backend fallback for non-dynamic-dispatch builds.
        let ggml_base_lib = load_optional_dep(dir_ref, apk_zip_dir, GGML_BASE_NAMES);
        let ggml_cpu_lib = load_optional_dep(dir_ref, apk_zip_dir, GGML_CPU_NAMES);
        let ggml_lib = load_optional_dep(dir_ref, apk_zip_dir, GGML_NAMES);

        // Dynamic GGML backend discovery & dispatch (`GGML_BACKEND_DL=ON` builds).
        let ggml_backend_load: Option<unsafe extern "C" fn(*const c_char) -> *mut c_void> =
            ggml_lib
                .as_ref()
                .and_then(|lib| unsafe { load_sym(lib, "ggml_backend_load").ok() });
        let ggml_backend_dev_by_type: Option<unsafe extern "C" fn(c_int) -> *mut c_void> =
            ggml_lib
                .as_ref()
                .and_then(|lib| unsafe { load_sym(lib, "ggml_backend_dev_by_type").ok() });

        let mut cpu_variant = REGISTERED_CPU_VARIANT
            .get()
            .cloned()
            .unwrap_or_else(|| "CPU".to_owned());
        let mut gpu_available = false;
        if let (Some(load_fn), Some(dev_by_type)) = (ggml_backend_load, ggml_backend_dev_by_type) {
            // SAFETY: `ggml_backend_dev_by_type` matches `ggml-backend.h` and never fails.
            let cpu_registered = !unsafe { dev_by_type(GGML_BACKEND_DEV_CPU) }.is_null();
            if !cpu_registered {
                // Register the highest-scoring supported ARMv8 CPU backend once,
                // stopping on the first success (never register duplicate CPU backends).
                for (name, label) in ANDROID_CPU_BACKEND_CANDIDATES {
                    if try_load_backend(load_fn, dir_ref, apk_zip_dir, name) {
                        cpu_variant = (*label).to_owned();
                        let _ = REGISTERED_CPU_VARIANT.set(cpu_variant.clone());
                        break;
                    }
                }
            }
            // Hard safety guard: whisper.cpp dereferences `ggml_backend_dev_by_type(CPU)` in
            // `make_buft_list()` without a null check. Return a clean error rather than SIGSEGV.
            if unsafe { dev_by_type(GGML_BACKEND_DEV_CPU) }.is_null() {
                return Err(WhisperAbiError::LoadLibrary {
                    path: "libggml-cpu*.so".to_owned(),
                    message: format!(
                        "no GGML CPU backend registered (lib_dir={})",
                        lib_dir.map_or_else(|| "<none>".to_owned(), |p| p.display().to_string())
                    ),
                });
            }
            if request_gpu {
                // SAFETY: See above.
                let gpu_registered = !unsafe { dev_by_type(GGML_BACKEND_DEV_GPU) }.is_null()
                    || !unsafe { dev_by_type(GGML_BACKEND_DEV_IGPU) }.is_null();
                if !gpu_registered {
                    try_load_backend(load_fn, dir_ref, apk_zip_dir, "libggml-vulkan.so");
                }
                // SAFETY: See above.
                gpu_available = !unsafe { dev_by_type(GGML_BACKEND_DEV_GPU) }.is_null()
                    || !unsafe { dev_by_type(GGML_BACKEND_DEV_IGPU) }.is_null();
            }
        }

        let whisper_lib = if let Some(dir) = dir_ref {
            let so_path = find_candidate_in_dir(dir, WHISPER_NAMES)
                .unwrap_or_else(|| dir.join(WHISPER_NAMES[0]));
            open_shared_lib(so_path.as_os_str()).map_err(|err| WhisperAbiError::LoadLibrary {
                path: so_path.display().to_string(),
                message: err.to_string(),
            })?
        } else {
            let mut last_err = None;
            let mut loaded = None;
            if let Some(zip_dir) = apk_zip_dir {
                let base = zip_dir.trim_end_matches('/');
                for name in WHISPER_NAMES {
                    let full = format!("{base}/{name}");
                    match open_shared_lib(std::ffi::OsStr::new(&full)) {
                        Ok(lib) => {
                            loaded = Some(lib);
                            break;
                        }
                        Err(err) => last_err = Some((full, err)),
                    }
                }
            }
            if loaded.is_none() {
                for name in WHISPER_NAMES {
                    match open_shared_lib(std::ffi::OsStr::new(name)) {
                        Ok(lib) => {
                            loaded = Some(lib);
                            break;
                        }
                        Err(err) => last_err = Some(((*name).to_owned(), err)),
                    }
                }
            }
            match loaded {
                Some(lib) => lib,
                None => {
                    let (path, err) = last_err.unwrap_or_else(|| {
                        (
                            WHISPER_NAMES[0].to_owned(),
                            libloading::Error::DlOpenUnknown,
                        )
                    });
                    return Err(WhisperAbiError::LoadLibrary {
                        path,
                        message: err.to_string(),
                    });
                }
            }
        };

        // SAFETY: Every symbol name and function signature matches `whisper.cpp v1.8.4` (`whisper.h`).
        unsafe {
            Ok(Self {
                whisper_version: load_sym(&whisper_lib, "whisper_version")?,
                whisper_print_system_info: load_sym(&whisper_lib, "whisper_print_system_info")?,
                whisper_context_default_params_by_ref: load_sym(
                    &whisper_lib,
                    "whisper_context_default_params_by_ref",
                )?,
                whisper_free_context_params: load_sym(&whisper_lib, "whisper_free_context_params")?,
                whisper_init_from_file_with_params: load_sym(
                    &whisper_lib,
                    "whisper_init_from_file_with_params",
                )?,
                whisper_free: load_sym(&whisper_lib, "whisper_free")?,
                whisper_full_default_params_by_ref: load_sym(
                    &whisper_lib,
                    "whisper_full_default_params_by_ref",
                )?,
                whisper_free_params: load_sym(&whisper_lib, "whisper_free_params")?,
                whisper_full: load_sym(&whisper_lib, "whisper_full")?,
                whisper_full_n_segments: load_sym(&whisper_lib, "whisper_full_n_segments")?,
                whisper_full_get_segment_text: load_sym(
                    &whisper_lib,
                    "whisper_full_get_segment_text",
                )?,
                whisper_full_get_segment_no_speech_prob: load_sym(
                    &whisper_lib,
                    "whisper_full_get_segment_no_speech_prob",
                )?,
                whisper_full_n_tokens: load_sym(&whisper_lib, "whisper_full_n_tokens")?,
                whisper_full_get_token_data: load_sym(&whisper_lib, "whisper_full_get_token_data")?,
                whisper_token_eot: load_sym(&whisper_lib, "whisper_token_eot")?,
                cpu_variant,
                gpu_available,
                _whisper_lib: whisper_lib,
                _ggml_lib: ggml_lib,
                _ggml_cpu_lib: ggml_cpu_lib,
                _ggml_base_lib: ggml_base_lib,
            })
        }
    }
}

fn cstr_to_string(ptr: *const c_char) -> String {
    if ptr.is_null() {
        return String::new();
    }
    // SAFETY: `ptr` is a valid null-terminated C string returned by `whisper.cpp`.
    unsafe { CStr::from_ptr(ptr) }.to_string_lossy().into_owned()
}

/// Clamp mobile CPU threads sensibly: when `requested == 0`, auto-detects available
/// parallelism and clamps to `1..=4` (targeting mobile performance cores without
/// waking efficiency cores or thermal throttling). Explicit non-zero thread counts
/// are clamped to `1..=16`.
pub fn resolve_mobile_threads(requested: u32) -> u32 {
    if requested == 0 {
        let detected = std::thread::available_parallelism()
            .map(|n| u32::try_from(n.get()).unwrap_or(MOBILE_AUTO_MAX_THREADS))
            .unwrap_or(MOBILE_AUTO_MAX_THREADS);
        detected.clamp(1, MOBILE_AUTO_MAX_THREADS)
    } else {
        requested.clamp(1, MOBILE_EXPLICIT_MAX_THREADS)
    }
}

/// Compute a dynamic `whisper_full` `audio_ctx` frame budget for a clip of
/// `num_samples` 16 kHz samples, eliminating full 30-second encoder padding on
/// short clips.
///
/// Returns `0` (Whisper's full default `1500` frames) for empty or long clips
/// (>= 22 s). Otherwise derives the encoder frame count (50 frames/s,
/// 320 samples/frame), adds a 128-frame (~2.56 s) safety margin so EOT and
/// positional embeddings never clip, rounds up to a multiple of 64, and clamps
/// to `448..=1500` (448 is the empirically verified minimum floor that avoids
/// short-clip decoder repetition loops; 320 still looped on owner-device
/// `base-q5`/`small.en-q5` reports).
pub fn compute_dynamic_audio_ctx(num_samples: usize) -> c_int {
    if num_samples == 0 || num_samples >= 22 * TARGET_SAMPLE_RATE {
        return 0;
    }
    let speech_frames = num_samples.div_ceil(320);
    let padded = speech_frames.saturating_add(128);
    let rounded = padded.div_ceil(64).saturating_mul(64);
    rounded.clamp(448, 1500) as c_int
}

/// Compute a generous upper bound on decoded tokens for an utterance of
/// `num_samples` (~12 tokens/sec, ~3x normal speaking rate, clamped `32..=224`)
/// as a hard backstop against runaway repetition loops when temperature
/// fallback retries are disabled on mobile.
pub fn compute_safe_max_tokens(num_samples: usize) -> c_int {
    let seconds = num_samples as f64 / TARGET_SAMPLE_RATE as f64;
    let bound = (seconds * 12.0).ceil() as i64;
    bound.clamp(32, 224) as c_int
}

/// Returns `true` for Whisper models whose pruned decoder (e.g. 4-layer `large-v3-turbo`)
/// requires the full 30-second encoder window (`audio_ctx = 0` -> 1500 frames) for multilingual
/// cross-attention stability. Standard 6-layer and 12-layer models (`base.en-q5`, `small.en-q5`,
/// `small-q5`) safely use [`compute_dynamic_audio_ctx`] together with Whisper's default
/// `temperature_inc = 0.2` fallback for ~3x-4x faster mobile CPU latency.
pub fn model_requires_full_audio_ctx(model_path: &Path) -> bool {
    let lower = model_path
        .file_name()
        .and_then(|n| n.to_str())
        .unwrap_or_default()
        .to_ascii_lowercase();
    lower.contains("turbo") || lower.contains("large-v3")
}

/// Loaded `whisper.cpp v1.8.4` model context and dynamic library handles.
pub struct WhisperEngine {
    // Field order matters: `ctx` is freed in `Drop` before `api` unloads libraries.
    ctx: *mut WhisperContext,
    api: WhisperApi,
    version: String,
    system_info: String,
    threads: u32,
    use_gpu: bool,
    cpu_variant: String,
    load_ms: u64,
    requires_full_audio_ctx: bool,
}

// SAFETY: `WhisperContext` is exclusively accessed through `&mut self` (guarded by a `Mutex`
// at the FFI boundary); `whisper.cpp` contexts have no thread-affinity restriction when
// calls are serialized.
unsafe impl Send for WhisperEngine {}

impl fmt::Debug for WhisperEngine {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("WhisperEngine")
            .field("version", &self.version)
            .field("threads", &self.threads)
            .field("use_gpu", &self.use_gpu)
            .finish_non_exhaustive()
    }
}

impl Drop for WhisperEngine {
    fn drop(&mut self) {
        if !self.ctx.is_null() {
            // SAFETY: `self.ctx` was returned by `whisper_init_from_file_with_params` and
            // `self.api._whisper_lib` remains loaded until after `Drop::drop` finishes.
            unsafe { (self.api.whisper_free)(self.ctx) };
            self.ctx = std::ptr::null_mut();
        }
    }
}

/// Initialize a `whisper.cpp` context from `model_cstr` with the requested GPU/CPU
/// flags. Returns the context pointer (null when initialization failed).
fn init_context(
    api: &WhisperApi,
    model_cstr: *const c_char,
    use_gpu: bool,
) -> Result<*mut WhisperContext, WhisperAbiError> {
    // SAFETY: `whisper_context_default_params_by_ref` allocates a `WhisperContextParams` freed immediately below.
    let mut ctx_params = unsafe {
        let ptr = (api.whisper_context_default_params_by_ref)();
        if ptr.is_null() {
            return Err(WhisperAbiError::NullDefaultParams);
        }
        let val = *ptr;
        (api.whisper_free_context_params)(ptr);
        val
    };
    ctx_params.use_gpu = use_gpu;
    // Flash attention cuts peak RAM by ~28-38% and speeds up CPU inference.
    // Keep it disabled on mobile Vulkan where several Adreno/Mali drivers trigger
    // subgroup GGML_ASSERT aborts inside `ggml_vk_flash_attn`.
    ctx_params.flash_attn = !use_gpu;
    // SAFETY: `model_cstr` is a valid null-terminated path and `ctx_params` was
    // initialized from defaults; returns the context or null on failure.
    Ok(unsafe { (api.whisper_init_from_file_with_params)(model_cstr, ctx_params) })
}

/// Core `whisper_full` invocation shared by [`WhisperEngine::transcribe`] and the
/// tiny GPU validation probe, with optional `audio_ctx` / `max_tokens` overrides.
#[allow(clippy::too_many_arguments)]
fn transcribe_raw(
    api: &WhisperApi,
    ctx: *mut WhisperContext,
    threads: u32,
    audio: &[f32],
    language: &str,
    initial_prompt: &str,
    audio_ctx_override: Option<c_int>,
    max_tokens_override: Option<c_int>,
) -> Result<Vec<Segment>, WhisperAbiError> {
    if audio.is_empty() {
        return Ok(Vec::new());
    }
    let n_samples = c_int::try_from(audio.len())
        .map_err(|_| WhisperAbiError::AudioTooLarge(audio.len()))?;

    // SAFETY: `whisper_full_default_params_by_ref` allocates a `WhisperFullParams` freed immediately below.
    let mut full_params = unsafe {
        let ptr =
            (api.whisper_full_default_params_by_ref)(WhisperSamplingStrategy::Greedy);
        if ptr.is_null() {
            return Err(WhisperAbiError::NullDefaultParams);
        }
        let val = *ptr;
        (api.whisper_free_params)(ptr);
        val
    };

    let trimmed_lang = language.trim();
    let lang_arg = if trimmed_lang.is_empty() {
        "auto"
    } else {
        trimmed_lang
    };
    let lang_cstr = CString::new(lang_arg.as_bytes()).map_err(|_| {
        WhisperAbiError::InvalidPath("language parameter contains interior NUL".into())
    })?;
    let prompt_cstr = if initial_prompt.is_empty() {
        None
    } else {
        Some(CString::new(initial_prompt.as_bytes()).map_err(|_| {
            WhisperAbiError::InvalidPath("initial_prompt contains interior NUL".into())
        })?)
    };

    full_params.n_threads = threads.min(i32::MAX as u32) as c_int;
    full_params.language = lang_cstr.as_ptr();
    full_params.initial_prompt = prompt_cstr
        .as_ref()
        .map_or(std::ptr::null(), |s| s.as_ptr());
    full_params.print_progress = false;
    full_params.print_realtime = false;
    full_params.print_special = false;
    full_params.print_timestamps = false;
    full_params.no_timestamps = true;
    full_params.no_context = true;
    // Match Desktop `whisper_ffi.rs` 1-to-1: keep full Whisper encoder context
    // (`audio_ctx = 0` -> 1500 frames), default multi-segment decoding (`single_segment = false`),
    // default anti-repetition temperature fallback (`temperature_inc = 0.2`), and default token
    // limit (`max_tokens = 0`). Real OnePlus 8T 21-language benchmarks proved that truncating
    // `audio_ctx` or setting `temperature_inc = 0.0` triggers severe repetition loops on
    // `large-v3-turbo-q5` and multilingual `small-q5` (e.g. bg, ms, id, ar, sk, fi).
    full_params.single_segment = false;
    full_params.audio_ctx = audio_ctx_override.unwrap_or(0);
    full_params.max_tokens = max_tokens_override.unwrap_or(0);
    full_params.suppress_blank = true;
    full_params.suppress_nst = true;
    full_params.greedy.best_of = 1;

    // SAFETY: `ctx` is valid, `lang_cstr` and `prompt_cstr` outlive this call,
    // and `audio` points to `n_samples` contiguous `f32` values.
    let rc = unsafe { (api.whisper_full)(ctx, full_params, audio.as_ptr(), n_samples) };
    if rc != 0 {
        return Err(WhisperAbiError::InferenceFailed(rc));
    }

    // SAFETY: `ctx` is valid following `whisper_full`.
    let n_segments = unsafe { (api.whisper_full_n_segments)(ctx) };
    // SAFETY: `ctx` is valid.
    let eot_id = unsafe { (api.whisper_token_eot)(ctx) };

    let mut segments = Vec::with_capacity(n_segments.max(0) as usize);
    for i_seg in 0..n_segments {
        // SAFETY: `i_seg` is in `0..n_segments`.
        let text = unsafe { cstr_to_string((api.whisper_full_get_segment_text)(ctx, i_seg)) };
        // SAFETY: `i_seg` is in `0..n_segments`.
        let no_speech_prob =
            unsafe { (api.whisper_full_get_segment_no_speech_prob)(ctx, i_seg) };
        // SAFETY: `i_seg` is in `0..n_segments`.
        let n_tokens = unsafe { (api.whisper_full_n_tokens)(ctx, i_seg) };

        let mut logprob_sum = 0.0_f64;
        let mut logprob_count = 0_usize;
        for i_tok in 0..n_tokens {
            // SAFETY: `i_seg` and `i_tok` are within bounds.
            let tok = unsafe { (api.whisper_full_get_token_data)(ctx, i_seg, i_tok) };
            if tok.id < eot_id && tok.plog.is_finite() {
                logprob_sum += f64::from(tok.plog);
                logprob_count += 1;
            }
        }
        let avg_logprob = if logprob_count > 0 {
            (logprob_sum / logprob_count as f64) as f32
        } else {
            0.0
        };

        segments.push(Segment {
            text,
            no_speech_prob,
            avg_logprob,
        });
    }

    Ok(segments)
}

impl WhisperEngine {
    /// Load `libwhisper.so` (from `lib_dir` if `Some`, else from APK `nativeLibraryDir`/system),
    /// register the best dynamic GGML CPU variant (and Vulkan GPU when `use_gpu`), and
    /// initialize the model at `model_path`.
    ///
    /// When a GPU is requested and available, a tiny fast smoke probe (0.2 s silence,
    /// `audio_ctx = 64`, `max_tokens = 1`) validates that the mobile Vulkan driver compiles
    /// and submits compute shaders; on null init or probe failure the GPU context is freed
    /// and the engine falls back seamlessly to CPU. The CPU path performs no warm-up
    /// inference pass (`whisper_init_from_file_with_params` mmaps the model and is
    /// immediately ready for real audio).
    pub fn load(
        lib_dir: Option<&Path>,
        model_path: &Path,
        threads: u32,
        use_gpu: bool,
    ) -> Result<Self, WhisperAbiError> {
        let started = Instant::now();
        if !model_path.is_file() {
            return Err(WhisperAbiError::InvalidPath(format!(
                "model file does not exist: {}",
                model_path.display()
            )));
        }
        let model_cstr = CString::new(model_path.to_string_lossy().as_bytes())
            .map_err(|_| WhisperAbiError::InvalidPath("model path contains interior NUL".into()))?;

        let api = WhisperApi::load(lib_dir, use_gpu)?;

        // SAFETY: `whisper_version` and `whisper_print_system_info` take no arguments and return static C strings.
        let version = unsafe { cstr_to_string((api.whisper_version)()) };
        // SAFETY: See above.
        let system_info = unsafe { cstr_to_string((api.whisper_print_system_info)()) };
        let effective_threads = resolve_mobile_threads(threads);
        let cpu_variant = api.cpu_variant.clone();

        let mut use_gpu_active = false;
        let mut ctx_ptr: *mut WhisperContext = std::ptr::null_mut();
        if use_gpu && api.gpu_available {
            let gpu_ctx = init_context(&api, model_cstr.as_ptr(), true)?;
            if !gpu_ctx.is_null() {
                let probe = vec![0.0_f32; 3_200]; // 0.2 s silence
                let probe_ok = transcribe_raw(
                    &api,
                    gpu_ctx,
                    effective_threads,
                    &probe,
                    "en",
                    "",
                    Some(320),
                    Some(1),
                )
                .is_ok();
                if probe_ok {
                    ctx_ptr = gpu_ctx;
                    use_gpu_active = true;
                } else {
                    // Free the broken GPU context immediately and fall back to CPU below.
                    // SAFETY: `gpu_ctx` was returned by `whisper_init_from_file_with_params`.
                    unsafe { (api.whisper_free)(gpu_ctx) };
                }
            }
        }
        if ctx_ptr.is_null() {
            let cpu_ctx = init_context(&api, model_cstr.as_ptr(), false)?;
            if cpu_ctx.is_null() {
                return Err(WhisperAbiError::InitModelFailed(
                    model_path.display().to_string(),
                ));
            }
            ctx_ptr = cpu_ctx;
            use_gpu_active = false;
        }

        let load_ms = u64::try_from(started.elapsed().as_millis()).unwrap_or(u64::MAX);
        // Standard 6/12-layer Whisper models (`base.en-q5`, `small.en-q5`, `small-q5`) run ~3x-4x
        // faster on mobile CPU with dynamic `audio_ctx` plus Whisper's default `temperature_inc = 0.2`
        // anti-repetition fallback. Pruned 4-layer `large-v3-turbo` / `large-v3` models keep full
        // `audio_ctx = 0` (1500 frames) to avoid cross-attention repetition loops.
        let requires_full_audio_ctx = model_requires_full_audio_ctx(model_path);
        Ok(Self {
            ctx: ctx_ptr,
            api,
            version,
            system_info,
            threads: effective_threads,
            use_gpu: use_gpu_active,
            cpu_variant,
            load_ms,
            requires_full_audio_ctx,
        })
    }

    pub fn version(&self) -> &str {
        &self.version
    }

    pub fn system_info(&self) -> &str {
        &self.system_info
    }

    pub fn threads(&self) -> u32 {
        self.threads
    }

    /// Human-readable active backend label (`"Vulkan GPU"` or the CPU variant).
    pub fn active_backend(&self) -> String {
        if self.use_gpu {
            "Vulkan GPU".to_owned()
        } else if self.cpu_variant == "CPU" {
            "CPU".to_owned()
        } else {
            format!("CPU ({})", self.cpu_variant)
        }
    }

    /// Registered dynamic GGML CPU variant label (e.g. `"ARMv8.2 (DotProd+FP16)"`).
    pub fn cpu_variant(&self) -> &str {
        &self.cpu_variant
    }

    /// `true` when inference runs on the (probe-validated) Vulkan GPU backend.
    pub fn gpu_active(&self) -> bool {
        self.use_gpu
    }

    /// Total wall-clock model load duration in milliseconds.
    pub fn load_ms(&self) -> u64 {
        self.load_ms
    }

    /// Transcribe mono 16 kHz `f32` PCM samples into [`Segment`]s with `no_speech_prob`
    /// and mean non-special-token `avg_logprob`.
    pub fn transcribe(
        &mut self,
        audio: &[f32],
        language: &str,
        initial_prompt: &str,
    ) -> Result<Vec<Segment>, WhisperAbiError> {
        let ctx_override = if self.requires_full_audio_ctx {
            None
        } else {
            Some(compute_dynamic_audio_ctx(audio.len()))
        };
        self.transcribe_with_overrides(audio, language, initial_prompt, ctx_override, None)
    }

    /// [`Self::transcribe`] with optional `audio_ctx` / `max_tokens` overrides
    /// (used by the fast GPU validation probe during load).
    pub fn transcribe_with_overrides(
        &mut self,
        audio: &[f32],
        language: &str,
        initial_prompt: &str,
        audio_ctx_override: Option<c_int>,
        max_tokens_override: Option<c_int>,
    ) -> Result<Vec<Segment>, WhisperAbiError> {
        transcribe_raw(
            &self.api,
            self.ctx,
            self.threads,
            audio,
            language,
            initial_prompt,
            audio_ctx_override,
            max_tokens_override,
        )
    }
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;
    use std::mem::{align_of, offset_of, size_of};

    #[test]
    fn abi_struct_layouts_match_whisper_h() {
        assert_eq!(size_of::<WhisperAlignmentHeadsPreset>(), size_of::<c_int>());
        assert_eq!(size_of::<WhisperSamplingStrategy>(), size_of::<c_int>());
        assert_eq!(size_of::<WhisperAhead>(), 8);
        assert_eq!(size_of::<WhisperAheads>(), 2 * size_of::<usize>());
        assert!(size_of::<WhisperContextParams>() >= 24);
        assert!(size_of::<WhisperTokenData>() >= 48);
        assert_eq!(size_of::<WhisperVadParams>(), 24);
        assert!(size_of::<WhisperFullParams>() > 128);
        assert_eq!(align_of::<WhisperFullParams>(), align_of::<*const c_void>());

        assert_eq!(offset_of!(WhisperContextParams, use_gpu), 0);
        assert_eq!(offset_of!(WhisperContextParams, flash_attn), 1);
        assert_eq!(offset_of!(WhisperContextParams, gpu_device), 4);
        assert_eq!(offset_of!(WhisperFullParams, strategy), 0);
        assert_eq!(offset_of!(WhisperFullParams, n_threads), 4);
        assert_eq!(offset_of!(WhisperFullParams, vad), offset_of!(WhisperFullParams, grammar_penalty) + 4);
        assert_eq!(offset_of!(WhisperTokenData, id), 0);
        assert_eq!(offset_of!(WhisperTokenData, tid), 4);
        assert_eq!(offset_of!(WhisperTokenData, p), 8);
        assert_eq!(offset_of!(WhisperTokenData, plog), 12);
    }

    #[test]
    fn thread_clamping_respects_mobile_bounds() {
        let auto_threads = resolve_mobile_threads(0);
        assert!((1..=4).contains(&auto_threads));
        assert_eq!(resolve_mobile_threads(1), 1);
        assert_eq!(resolve_mobile_threads(4), 4);
        assert_eq!(resolve_mobile_threads(8), 8);
        assert_eq!(resolve_mobile_threads(64), 16);
    }

    #[test]
    fn dynamic_audio_ctx_sizing_matches_expected_frame_budgets() {
        // Empty and >= 22 s clips use Whisper's full default 1500 frames.
        assert_eq!(compute_dynamic_audio_ctx(0), 0);
        assert_eq!(compute_dynamic_audio_ctx(22 * TARGET_SAMPLE_RATE), 0);
        assert_eq!(compute_dynamic_audio_ctx(30 * TARGET_SAMPLE_RATE), 0);

        // 1 s (50 frames + 128 padding = 178 -> 192 -> clamped up to safe floor 448)
        assert_eq!(compute_dynamic_audio_ctx(TARGET_SAMPLE_RATE), 448);
        // 2.5 s (125 + 128 = 253 -> 256 -> clamped up to safe floor 448)
        assert_eq!(compute_dynamic_audio_ctx(TARGET_SAMPLE_RATE * 5 / 2), 448);
        // 5 s (250 + 128 = 378 -> 384 -> clamped up to safe floor 448)
        assert_eq!(compute_dynamic_audio_ctx(5 * TARGET_SAMPLE_RATE), 448);
        // 11 s (550 + 128 = 678 -> 704)
        assert_eq!(compute_dynamic_audio_ctx(11 * TARGET_SAMPLE_RATE), 704);
        // 21.9 s (1095 + 128 = 1223 -> 1280, still < 22 s threshold)
        assert_eq!(compute_dynamic_audio_ctx(219 * TARGET_SAMPLE_RATE / 10), 1280);

        // Budget always lands on 64-frame multiples within 448..=1500.
        for secs in [1_usize, 2, 3, 5, 7, 11, 15, 21] {
            let ctx = compute_dynamic_audio_ctx(secs * TARGET_SAMPLE_RATE);
            assert!((448..=1500).contains(&ctx));
            assert_eq!(ctx % 64, 0);
        }

        // Safe max_tokens backstop scales sensibly with clip duration.
        assert_eq!(compute_safe_max_tokens(TARGET_SAMPLE_RATE), 32);
        assert_eq!(compute_safe_max_tokens(5 * TARGET_SAMPLE_RATE), 60);
        assert_eq!(compute_safe_max_tokens(11 * TARGET_SAMPLE_RATE), 132);
        assert_eq!(compute_safe_max_tokens(30 * TARGET_SAMPLE_RATE), 224);
    }

    #[test]
    fn full_audio_ctx_restricted_to_turbo_and_large_v3_models() {
        assert!(!model_requires_full_audio_ctx(Path::new("/models/ggml-base.en-q5_1.bin")));
        assert!(!model_requires_full_audio_ctx(Path::new("/models/ggml-small.en-q5_1.bin")));
        assert!(!model_requires_full_audio_ctx(Path::new("/models/ggml-small-q5_1.bin")));
        assert!(model_requires_full_audio_ctx(Path::new("/models/ggml-large-v3-turbo-q5_0.bin")));
        assert!(model_requires_full_audio_ctx(Path::new("/models/ggml-large-v3-q5_0.bin")));
    }

    #[test]
    fn apk_zip_backend_candidates_include_zip_path_and_bare_fallback() {
        let cands = backend_dlopen_candidates(
            None,
            Some("/data/app/xyz.damt.eqho/base.apk!/lib/arm64-v8a"),
            "libggml-cpu-android_armv8.2_2.so",
        );
        assert_eq!(
            cands,
            vec![
                "/data/app/xyz.damt.eqho/base.apk!/lib/arm64-v8a/libggml-cpu-android_armv8.2_2.so",
                "libggml-cpu-android_armv8.2_2.so",
            ]
        );
    }
}
