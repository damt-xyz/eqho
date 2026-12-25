//! Dynamic `whisper.cpp 1.9.6` C ABI bindings via `libloading`.
//!
//! Struct layouts and function signatures match `rust/vendor/whisper-1.9.6/whisper.h`
//! verbatim.

use std::ffi::{CStr, CString, c_char, c_int, c_void};
use std::fmt;
use std::path::Path;

use libloading::{Library, Symbol};

use crate::error::HostError;
use crate::ggml_devices::select_best_gpu;
use crate::protocol::HostSegment;

const TARGET_SAMPLE_RATE: usize = 16_000;
/// Shortest audio (1.3 s) with enough speech for reliable acoustic language ID.
const MIN_LANGUAGE_DETECT_SAMPLES: usize = 20_800;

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

struct WhisperApi {
    _lib: Library,
    _ggml_lib: Option<Library>,
    _ggml_base_lib: Option<Library>,
    whisper_version: unsafe extern "C" fn() -> *const c_char,
    whisper_print_system_info: unsafe extern "C" fn() -> *const c_char,
    whisper_context_default_params_by_ref: unsafe extern "C" fn() -> *mut WhisperContextParams,
    whisper_free_context_params: unsafe extern "C" fn(params: *mut WhisperContextParams),
    whisper_init_from_file_with_params:
        unsafe extern "C" fn(path_model: *const c_char, params: WhisperContextParams) -> *mut WhisperContext,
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
    whisper_is_multilingual: Option<unsafe extern "C" fn(ctx: *mut WhisperContext) -> c_int>,
    whisper_model_n_audio_layer: Option<unsafe extern "C" fn(ctx: *mut WhisperContext) -> c_int>,
    whisper_lang_max_id: Option<unsafe extern "C" fn() -> c_int>,
    whisper_lang_str: Option<unsafe extern "C" fn(id: c_int) -> *const c_char>,
    whisper_pcm_to_mel: Option<
        unsafe extern "C" fn(
            ctx: *mut WhisperContext,
            samples: *const f32,
            n_samples: c_int,
            n_threads: c_int,
        ) -> c_int,
    >,
    whisper_lang_auto_detect: Option<
        unsafe extern "C" fn(
            ctx: *mut WhisperContext,
            offset_ms: c_int,
            n_threads: c_int,
            lang_probs: *mut f32,
        ) -> c_int,
    >,
    whisper_decode: Option<
        unsafe extern "C" fn(
            ctx: *mut WhisperContext,
            tokens: *const WhisperToken,
            n_tokens: c_int,
            n_past: c_int,
            n_threads: c_int,
        ) -> c_int,
    >,
    whisper_get_logits: Option<unsafe extern "C" fn(ctx: *mut WhisperContext) -> *mut f32>,
    whisper_n_vocab: Option<unsafe extern "C" fn(ctx: *mut WhisperContext) -> c_int>,
    whisper_token_sot: Option<unsafe extern "C" fn(ctx: *mut WhisperContext) -> WhisperToken>,
    whisper_token_lang:
        Option<unsafe extern "C" fn(ctx: *mut WhisperContext, lang_id: c_int) -> WhisperToken>,
}

/// `whisper_encoder_begin_callback` that counts encoder passes in the `u32` behind `user_data`.
unsafe extern "C" fn count_encoder_pass(
    _ctx: *mut WhisperContext,
    _state: *mut WhisperState,
    user_data: *mut c_void,
) -> bool {
    // SAFETY: `transcribe` passes a pointer to a live `u32` that nothing else uses meanwhile.
    unsafe { *user_data.cast::<u32>() += 1 };
    true
}

/// Index and softmax probability of the highest logit.
fn top_probability(logits: &[f32]) -> Option<(usize, f32)> {
    let (top, &max) = logits
        .iter()
        .enumerate()
        .max_by(|(_, a), (_, b)| a.total_cmp(b))?;
    let sum: f64 = logits.iter().map(|&l| f64::from(l - max).exp()).sum();
    let prob = (1.0 / sum) as f32;
    prob.is_finite().then_some((top, prob))
}

pub(crate) unsafe fn load_sym<T: Copy>(lib: &Library, name: &'static str) -> Result<T, HostError> {
    let mut bytes = Vec::with_capacity(name.len() + 1);
    bytes.extend_from_slice(name.as_bytes());
    bytes.push(0);
    // SAFETY: Caller guarantees `T` matches the exact C ABI signature of `name` in whisper.h.
    let sym: Symbol<'_, T> = unsafe { lib.get(&bytes) }.map_err(|source| HostError::MissingSymbol {
        symbol: name,
        source,
    })?;
    Ok(*sym)
}

impl WhisperApi {
    fn load(dll_dir: &Path) -> Result<Self, HostError> {
        set_windows_dll_directory(dll_dir)?;
        let ggml_base_lib = preload_ggml_base(dll_dir);
        let ggml_lib = load_ggml_dynamic_backends(dll_dir);
        let lib = load_whisper_library(dll_dir)?;
        // SAFETY: Every symbol name and signature matches `rust/vendor/whisper-1.9.6/whisper.h`.
        unsafe {
            Ok(Self {
                whisper_version: load_sym(&lib, "whisper_version")?,
                whisper_print_system_info: load_sym(&lib, "whisper_print_system_info")?,
                whisper_context_default_params_by_ref: load_sym(
                    &lib,
                    "whisper_context_default_params_by_ref",
                )?,
                whisper_free_context_params: load_sym(&lib, "whisper_free_context_params")?,
                whisper_init_from_file_with_params: load_sym(
                    &lib,
                    "whisper_init_from_file_with_params",
                )?,
                whisper_free: load_sym(&lib, "whisper_free")?,
                whisper_full_default_params_by_ref: load_sym(
                    &lib,
                    "whisper_full_default_params_by_ref",
                )?,
                whisper_free_params: load_sym(&lib, "whisper_free_params")?,
                whisper_full: load_sym(&lib, "whisper_full")?,
                whisper_full_n_segments: load_sym(&lib, "whisper_full_n_segments")?,
                whisper_full_get_segment_text: load_sym(&lib, "whisper_full_get_segment_text")?,
                whisper_full_get_segment_no_speech_prob: load_sym(
                    &lib,
                    "whisper_full_get_segment_no_speech_prob",
                )?,
                whisper_full_n_tokens: load_sym(&lib, "whisper_full_n_tokens")?,
                whisper_full_get_token_data: load_sym(&lib, "whisper_full_get_token_data")?,
                whisper_token_eot: load_sym(&lib, "whisper_token_eot")?,
                whisper_is_multilingual: load_sym(&lib, "whisper_is_multilingual").ok(),
                whisper_model_n_audio_layer: load_sym(&lib, "whisper_model_n_audio_layer").ok(),
                whisper_lang_max_id: load_sym(&lib, "whisper_lang_max_id").ok(),
                whisper_lang_str: load_sym(&lib, "whisper_lang_str").ok(),
                whisper_pcm_to_mel: load_sym(&lib, "whisper_pcm_to_mel").ok(),
                whisper_lang_auto_detect: load_sym(&lib, "whisper_lang_auto_detect").ok(),
                whisper_decode: load_sym(&lib, "whisper_decode").ok(),
                whisper_get_logits: load_sym(&lib, "whisper_get_logits").ok(),
                whisper_n_vocab: load_sym(&lib, "whisper_n_vocab").ok(),
                whisper_token_sot: load_sym(&lib, "whisper_token_sot").ok(),
                whisper_token_lang: load_sym(&lib, "whisper_token_lang").ok(),
                _lib: lib,
                _ggml_lib: ggml_lib,
                _ggml_base_lib: ggml_base_lib,
            })
        }
    }
}

/// Strip Windows verbatim `\\?\` prefix returned by `fs::canonicalize` so narrow C APIs
/// (`ggml_backend_load_all_from_path`) can enumerate backend DLLs cleanly.
fn strip_verbatim_prefix(s: &str) -> String {
    if let Some(stripped) = s.strip_prefix(r"\\?\UNC\") {
        format!(r"\\{stripped}")
    } else if let Some(stripped) = s.strip_prefix(r"\\?\") {
        stripped.to_owned()
    } else {
        s.to_owned()
    }
}

fn normalize_backend_search_dir(dir: &Path) -> String {
    let abs = std::fs::canonicalize(dir).unwrap_or_else(|_| dir.to_path_buf());
    strip_verbatim_prefix(&abs.to_string_lossy())
}

#[cfg(unix)]
fn open_unix_global(path: &Path) -> Option<Library> {
    // RTLD_NOW | RTLD_GLOBAL so sibling `libwhisper` / `libggml-*` resolve symbols cleanly
    // without requiring `LD_LIBRARY_PATH` / `DYLD_LIBRARY_PATH`.
    #[cfg(target_os = "macos")]
    const FLAGS: i32 = 0x2 | 0x8; // RTLD_NOW | RTLD_GLOBAL on Darwin
    #[cfg(not(target_os = "macos"))]
    const FLAGS: i32 = 0x2 | 0x100; // RTLD_NOW | RTLD_GLOBAL on Linux/glibc/musl
    // SAFETY: Loading co-located whisper.cpp / ggml shared libraries from `dll_dir`.
    unsafe { libloading::os::unix::Library::open(Some(path), FLAGS) }
        .ok()
        .map(Library::from)
}

#[cfg(unix)]
fn find_first_existing(dir: &Path, candidates: &[&str]) -> Option<std::path::PathBuf> {
    candidates.iter().map(|n| dir.join(n)).find(|p| p.is_file())
}

fn preload_ggml_base(dll_dir: &Path) -> Option<Library> {
    #[cfg(windows)]
    {
        // Holding `ggml-base.dll` lets `select_best_gpu` query device type and memory, which it
        // exports instead of `ggml.dll`.
        let abs_dir = std::fs::canonicalize(dll_dir).unwrap_or_else(|_| dll_dir.to_path_buf());
        // SAFETY: Loading the co-located `ggml-base.dll` matching `whisper.dll` in `dll_dir`.
        unsafe { Library::new(abs_dir.join("ggml-base.dll")) }.ok()
    }
    #[cfg(unix)]
    {
        let abs_dir = std::fs::canonicalize(dll_dir).unwrap_or_else(|_| dll_dir.to_path_buf());
        #[cfg(target_os = "macos")]
        let candidates: &[&str] = &["libggml-base.dylib", "libggml-base.0.dylib"];
        #[cfg(not(target_os = "macos"))]
        let candidates: &[&str] = &["libggml-base.so", "libggml-base.so.0"];
        let path = find_first_existing(&abs_dir, candidates)?;
        open_unix_global(&path)
    }
}

/// Register dynamically-loaded GGML backends (`ggml-cpu-*`, `ggml-vulkan`, `ggml-metal`) when
/// `whisper.cpp` was built with `-DGGML_BACKEND_DL=ON`.
///
/// Safe no-op on non-DL builds where `ggml_backend_load_all_from_path` is absent or empty.
fn load_ggml_dynamic_backends(dll_dir: &Path) -> Option<Library> {
    let abs_dir = std::fs::canonicalize(dll_dir).unwrap_or_else(|_| dll_dir.to_path_buf());
    #[cfg(windows)]
    let ggml_lib = {
        let ggml_path = abs_dir.join("ggml.dll");
        if !ggml_path.is_file() {
            return None;
        }
        // SAFETY: Loading the co-located `ggml.dll` matching `whisper.dll` in `dll_dir`.
        unsafe { Library::new(&ggml_path) }.ok()?
    };
    #[cfg(unix)]
    let ggml_lib = {
        #[cfg(target_os = "macos")]
        let candidates: &[&str] = &["libggml.dylib", "libggml.0.dylib"];
        #[cfg(not(target_os = "macos"))]
        let candidates: &[&str] = &["libggml.so", "libggml.so.0"];
        let ggml_path = find_first_existing(&abs_dir, candidates)?;
        open_unix_global(&ggml_path)?
    };

    let dir_str = normalize_backend_search_dir(dll_dir);
    if let Ok(dir_cstr) = CString::new(dir_str.as_bytes()) {
        // SAFETY: `ggml_backend_load_all_from_path(const char *)` matches `ggml-backend.h:247`.
        if let Ok(load_from_path) = unsafe {
            ggml_lib.get::<unsafe extern "C" fn(*const c_char)>(
                b"ggml_backend_load_all_from_path\0",
            )
        } {
            // SAFETY: `dir_cstr` is a valid null-terminated UTF-8/ASCII directory path.
            unsafe { (load_from_path)(dir_cstr.as_ptr()) };
            return Some(ggml_lib);
        }
    }

    // SAFETY: Fallback `ggml_backend_load_all(void)` matches `ggml-backend.h:246`.
    if let Ok(load_all) =
        unsafe { ggml_lib.get::<unsafe extern "C" fn()>(b"ggml_backend_load_all\0") }
    {
        // SAFETY: Takes no arguments.
        unsafe { (load_all)() };
    }
    Some(ggml_lib)
}

#[cfg(windows)]
fn set_windows_dll_directory(dll_dir: &Path) -> Result<(), HostError> {
    use std::os::windows::ffi::OsStrExt;
    use windows::Win32::System::LibraryLoader::SetDllDirectoryW;
    use windows::core::PCWSTR;

    let abs_dir = std::fs::canonicalize(dll_dir).unwrap_or_else(|_| dll_dir.to_path_buf());
    let wide_dir: Vec<u16> = abs_dir
        .as_os_str()
        .encode_wide()
        .chain(std::iter::once(0))
        .collect();

    // SAFETY: `wide_dir` is a valid null-terminated UTF-16 path. Calling this before
    // `load_ggml_dynamic_backends` ensures `ggml.dll` and `ggml-vulkan.dll` resolve sibling
    // `ggml-base.dll` even when the process working directory differs from `dll_dir`.
    unsafe {
        SetDllDirectoryW(PCWSTR(wide_dir.as_ptr()))
            .map_err(|e| HostError::DllDirSetup(e.to_string()))?;
    }
    Ok(())
}

#[cfg(not(windows))]
fn set_windows_dll_directory(_dll_dir: &Path) -> Result<(), HostError> {
    Ok(())
}

#[cfg(windows)]
fn load_whisper_library(dll_dir: &Path) -> Result<Library, HostError> {
    let abs_dir = std::fs::canonicalize(dll_dir).unwrap_or_else(|_| dll_dir.to_path_buf());
    let dll_path = abs_dir.join("whisper.dll");
    let path_str = dll_path.display().to_string();
    // SAFETY: Loading `whisper.dll` from the validated `dll_dir` directory.
    unsafe { Library::new(&dll_path) }.map_err(|source| HostError::LoadLibrary {
        path: path_str,
        source,
    })
}

#[cfg(not(windows))]
fn load_whisper_library(dll_dir: &Path) -> Result<Library, HostError> {
    let abs_dir = std::fs::canonicalize(dll_dir).unwrap_or_else(|_| dll_dir.to_path_buf());
    #[cfg(target_os = "macos")]
    let candidates: &[&str] = &["libwhisper.dylib", "libwhisper.1.dylib"];
    #[cfg(not(target_os = "macos"))]
    let candidates: &[&str] = &["libwhisper.so", "libwhisper.so.1"];

    let so_path = find_first_existing(&abs_dir, candidates)
        .unwrap_or_else(|| abs_dir.join(candidates[0]));
    let path_str = so_path.display().to_string();
    // SAFETY: Loading `libwhisper` from the configured `dll_dir` directory.
    unsafe { Library::new(&so_path) }.map_err(|source| HostError::LoadLibrary {
        path: path_str,
        source,
    })
}

pub(crate) fn cstr_to_string(ptr: *const c_char) -> String {
    if ptr.is_null() {
        return String::new();
    }
    // SAFETY: `ptr` is a valid null-terminated C string returned by whisper.cpp.
    unsafe { CStr::from_ptr(ptr) }.to_string_lossy().into_owned()
}

/// Encoder window (`audio_ctx`) for a clip of `num_samples` 16 kHz samples.
///
/// Whisper always encodes 30 seconds, padding short clips with silence. Dictated phrases last a
/// few seconds, so most of that work is wasted. Returns 0 (the full 1500 frames) for empty clips
/// and clips of 22 s or more, otherwise the clip length (50 frames per second) plus 128 frames
/// of margin, rounded up to a multiple of 64 and never below 448.
///
/// The numbers match Eqho for Android, where a floor of 320 still caused repetition loops.
fn short_clip_audio_ctx(num_samples: usize) -> c_int {
    if num_samples == 0 || num_samples >= 22 * TARGET_SAMPLE_RATE {
        return 0;
    }
    let frames = num_samples.div_ceil(320) + 128;
    (frames.div_ceil(64) * 64).clamp(448, 1500) as c_int
}

/// Whether the decoder repeated itself: eight or more tokens that already appeared earlier (it
/// started the sentence again), four or more tokens twice in a row, or a shorter run at least
/// four times in a row. People do repeat themselves, so treat this as a hint to decode again.
fn has_repetition(tokens: &[c_int]) -> bool {
    const RESTART: usize = 8;
    let restarted = tokens.windows(RESTART).enumerate().any(|(i, run)| {
        tokens[i + RESTART..].windows(RESTART).any(|later| later == run)
    });
    restarted || (1..RESTART).any(|n| {
        if tokens.len() < 2 * n {
            return false;
        }
        let needed = if n >= 4 { n } else { n * 3 };
        // `matching` counts consecutive positions equal to the one `n` tokens later.
        let mut matching = 0;
        tokens.iter().zip(&tokens[n..]).any(|(a, b)| {
            matching = if a == b { matching + 1 } else { 0 };
            matching >= needed
        })
    })
}

/// Loaded `whisper.cpp 1.9.6` model context and dynamic library handle.
pub struct WhisperEngine {
    // Field order matters: `ctx` is freed in `Drop` before `api` (`Library`) is dropped.
    ctx: *mut WhisperContext,
    api: WhisperApi,
    version: String,
    system_info: String,
    use_gpu: bool,
    /// Only tiny, base and small models (up to 12 encoder layers) stay accurate with a shortened
    /// window. `medium.en` went from 2.8% to 10.6% word errors in our test, and large models are
    /// unstable on Eqho for Android.
    needs_full_window: bool,
    last_detected_language: Option<(String, f32)>,
}

impl fmt::Debug for WhisperEngine {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("WhisperEngine")
            .field("version", &self.version)
            .field("use_gpu", &self.use_gpu)
            .finish_non_exhaustive()
    }
}

impl Drop for WhisperEngine {
    fn drop(&mut self) {
        if !self.ctx.is_null() {
            // SAFETY: `self.ctx` was created by `whisper_init_from_file_with_params` and `self.api._lib` is still loaded.
            unsafe { (self.api.whisper_free)(self.ctx) };
            self.ctx = std::ptr::null_mut();
        }
    }
}

impl WhisperEngine {
    /// Probe the co-located `whisper.cpp` shared library and GGML dynamic backends without
    /// loading a `.bin` model file, returning `(whisper_version, system_info, selected_gpu)`.
    pub fn probe_library(
        dll_dir: &Path,
    ) -> Result<(String, String, Option<String>), HostError> {
        let api = WhisperApi::load(dll_dir)?;
        // SAFETY: `whisper_version` and `whisper_print_system_info` take no arguments and return static C strings.
        let version = unsafe { cstr_to_string((api.whisper_version)()) };
        // SAFETY: See above.
        let system_info = unsafe { cstr_to_string((api.whisper_print_system_info)()) };
        let gpu = select_best_gpu(api._ggml_lib.as_ref(), api._ggml_base_lib.as_ref())
            .map(|g| g.description);
        Ok((version, system_info, gpu))
    }

    /// Load `whisper.dll` / `libwhisper.so`, initialize the model from `model_path`,
    /// and run a 0.5 s silence warm-up inference.
    pub fn load(dll_dir: &Path, model_path: &Path, use_gpu: bool) -> Result<Self, HostError> {
        let api = WhisperApi::load(dll_dir)?;

        // SAFETY: `whisper_version` and `whisper_print_system_info` take no arguments and return static C strings.
        let version = unsafe { cstr_to_string((api.whisper_version)()) };
        // SAFETY: See above.
        let system_info = unsafe { cstr_to_string((api.whisper_print_system_info)()) };

        // SAFETY: `whisper_context_default_params_by_ref` allocates a `WhisperContextParams` freed immediately below.
        let mut ctx_params = unsafe {
            let ptr = (api.whisper_context_default_params_by_ref)();
            if ptr.is_null() {
                return Err(HostError::NullDefaultParams);
            }
            let val = *ptr;
            (api.whisper_free_context_params)(ptr);
            val
        };
        ctx_params.use_gpu = use_gpu;
        ctx_params.flash_attn = use_gpu;
        if use_gpu {
            // `gpu_device` defaults to 0, which is the slow integrated GPU on hybrid laptops.
            if let Some(gpu) =
                select_best_gpu(api._ggml_lib.as_ref(), api._ggml_base_lib.as_ref())
            {
                eprintln!(
                    "eqho-host: whisper GPU {} = {}",
                    gpu.gpu_ordinal, gpu.description
                );
                ctx_params.gpu_device = gpu.gpu_ordinal;
            }
        }

        let model_cstr = CString::new(model_path.to_string_lossy().as_bytes())?;
        // SAFETY: `model_cstr` is a valid null-terminated path and `ctx_params` is initialized from defaults.
        let ctx_ptr =
            unsafe { (api.whisper_init_from_file_with_params)(model_cstr.as_ptr(), ctx_params) };
        if ctx_ptr.is_null() {
            return Err(HostError::InitModelFailed(model_path.display().to_string()));
        }

        let needs_full_window = api
            .whisper_model_n_audio_layer
            // SAFETY: `ctx_ptr` is the valid context created above.
            .is_none_or(|n_audio_layer| unsafe { n_audio_layer(ctx_ptr) } > 12);

        let mut engine = Self {
            ctx: ctx_ptr,
            api,
            version,
            system_info,
            use_gpu,
            needs_full_window,
            last_detected_language: None,
        };

        // 0.5 s silence warm-up (verifies GPU/CPU backend and warms shaders/buffers).
        let silence = vec![0.0f32; TARGET_SAMPLE_RATE / 2];
        let warmup_threads = engine.effective_threads(4);
        let _ = engine.transcribe(&silence, "en", 1, "", warmup_threads, false)?;

        Ok(engine)
    }

    /// Safeguard for prebuilt Windows `ggml-cpu.dll` compiled with MSVC OpenMP (`vcomp140.dll`),
    /// which faults (`0xC0000005`) when `n_threads > 1` on CPU-only inference. GPU Vulkan runs
    /// multi-threaded cleanly; once R4 CI builds `ggml-cpu` with `-DGGML_OPENMP=OFF`, `OPENMP = 1`
    /// disappears from `system_info` and multi-threaded CPU unlocks automatically.
    fn effective_threads(&self, requested: u32) -> u32 {
        let clamped = requested.max(1);
        #[cfg(windows)]
        if !self.use_gpu
            && self.system_info.contains("OPENMP = 1")
            && std::env::var_os("EQHO_ALLOW_CPU_OPENMP_MT").is_none()
        {
            return 1;
        }
        clamped
    }

    pub fn version(&self) -> &str {
        &self.version
    }

    pub fn system_info(&self) -> &str {
        &self.system_info
    }

    pub fn use_gpu(&self) -> bool {
        self.use_gpu
    }

    pub fn last_detected_language(&self) -> Option<(&str, f32)> {
        self.last_detected_language
            .as_ref()
            .map(|(c, p)| (c.as_str(), *p))
    }

    /// Run Whisper's built-in acoustic language ID on the mel spectrogram already stored in `ctx`.
    /// Returns `Some((lang_code, probability))` on multilingual models.
    ///
    /// Costs one extra encoder pass, so only call it when the result is actually used.
    fn detect_mel_language(&self, n_threads: c_int) -> Option<(String, f32)> {
        let is_multi_fn = self.api.whisper_is_multilingual?;
        let max_id_fn = self.api.whisper_lang_max_id?;
        let lang_str_fn = self.api.whisper_lang_str?;
        let detect_fn = self.api.whisper_lang_auto_detect?;
        // SAFETY: `self.ctx` is a valid context for the lifetime of `self`.
        if unsafe { is_multi_fn(self.ctx) } == 0 {
            return None;
        }
        // SAFETY: Pure query returning the maximum language index in whisper.cpp.
        let max_id = unsafe { max_id_fn() };
        if !(0..=512).contains(&max_id) {
            return None;
        }
        let mut probs = vec![0.0_f32; (max_id as usize) + 1];
        // SAFETY: `self.ctx` holds a mel spectrogram and `probs` has
        // length `whisper_lang_max_id() + 1` as required by `whisper.h`.
        let top_id = unsafe { detect_fn(self.ctx, 0, n_threads.max(1), probs.as_mut_ptr()) };
        if top_id < 0 {
            return None;
        }
        let prob = *probs.get(top_id as usize)?;
        if !prob.is_finite() {
            return None;
        }
        // SAFETY: `top_id` is a valid language index returned by `whisper_lang_auto_detect`.
        let code = unsafe { cstr_to_string(lang_str_fn(top_id)) };
        if code.is_empty() {
            None
        } else {
            Some((code, prob))
        }
    }

    /// Same result as `detect_mel_language`, but reads the encoder output `whisper_full` left
    /// behind, so it costs one decoder step instead of an encoder pass. Only valid when
    /// `whisper_full` encoded once: later passes overwrite the start of the audio.
    fn detect_encoded_language(&self, n_threads: c_int) -> Option<(String, f32)> {
        let api = &self.api;
        let lang_str_fn = api.whisper_lang_str?;
        let token_lang_fn = api.whisper_token_lang?;
        // SAFETY: `self.ctx` is valid and holds the encoder output of the last `whisper_full`.
        // `whisper_decode` leaves one row of `n_vocab` logits, valid until the next decode, and
        // the segments of the last result are stored separately.
        let logits = unsafe {
            if api.whisper_is_multilingual?(self.ctx) == 0 {
                return None;
            }
            let sot = api.whisper_token_sot?(self.ctx);
            if api.whisper_decode?(self.ctx, &sot, 1, 0, n_threads.max(1)) != 0 {
                return None;
            }
            let row = api.whisper_get_logits?(self.ctx);
            let n_vocab = usize::try_from(api.whisper_n_vocab?(self.ctx)).ok()?;
            if row.is_null() {
                return None;
            }
            std::slice::from_raw_parts(row, n_vocab)
        };
        // SAFETY: Pure query returning the maximum language index in whisper.cpp.
        let max_id = unsafe { api.whisper_lang_max_id?() };
        let lang_logits = (0..=max_id)
            .map(|id| {
                // SAFETY: `id` is a valid language index.
                let token = unsafe { token_lang_fn(self.ctx, id) };
                logits.get(usize::try_from(token).ok()?).copied()
            })
            .collect::<Option<Vec<f32>>>()?;
        let (top_id, prob) = top_probability(&lang_logits)?;
        // SAFETY: `top_id` is a valid language index.
        let code = unsafe { cstr_to_string(lang_str_fn(top_id as c_int)) };
        (!code.is_empty()).then_some((code, prob))
    }

    /// Detect the spoken language before decoding, for `language == "auto"`.
    ///
    /// `whisper_full` runs this same detection internally but discards the probability, so doing
    /// it here and passing the result on keeps the confidence without a third encoder pass.
    fn detect_language_up_front(
        &self,
        audio: &[f32],
        n_samples: c_int,
        n_threads: c_int,
    ) -> Option<(String, f32)> {
        let is_multi_fn = self.api.whisper_is_multilingual?;
        let pcm_to_mel_fn = self.api.whisper_pcm_to_mel?;
        // SAFETY: `self.ctx` is a valid context for the lifetime of `self`.
        if unsafe { is_multi_fn(self.ctx) } == 0 {
            return None;
        }
        // SAFETY: `audio` holds `n_samples` contiguous `f32` samples.
        if unsafe { pcm_to_mel_fn(self.ctx, audio.as_ptr(), n_samples, n_threads.max(1)) } != 0 {
            return None;
        }
        self.detect_mel_language(n_threads)
    }

    /// Run `whisper_full` on `audio`, replacing the results held in the context.
    ///
    /// # Safety
    /// Every pointer in `params` must stay valid for the duration of the call.
    unsafe fn run_full(
        &mut self,
        params: WhisperFullParams,
        audio: &[f32],
        n_samples: c_int,
    ) -> Result<(), HostError> {
        // SAFETY: `self.ctx` is valid and `audio` has `n_samples` contiguous `f32` elements; the
        // caller guarantees the pointers in `params`.
        match unsafe { (self.api.whisper_full)(self.ctx, params, audio.as_ptr(), n_samples) } {
            0 => Ok(()),
            rc => Err(HostError::InferenceFailed(rc)),
        }
    }

    /// Text token ids of the last `whisper_full` result, without timestamps and special tokens.
    fn decoded_tokens(&self) -> Vec<c_int> {
        // SAFETY: `self.ctx` is valid, and segment and token indices stay within the reported counts.
        unsafe {
            let eot = (self.api.whisper_token_eot)(self.ctx);
            (0..(self.api.whisper_full_n_segments)(self.ctx))
                .flat_map(|seg| {
                    (0..(self.api.whisper_full_n_tokens)(self.ctx, seg))
                        .map(move |tok| (self.api.whisper_full_get_token_data)(self.ctx, seg, tok).id)
                })
                .filter(|&id| id < eot)
                .collect()
        }
    }

    /// Transcribe mono 16 kHz `f32` PCM samples and return segments with real
    /// `no_speech_prob` and mean non-special-token `avg_logprob`.
    ///
    /// `detect_language` requests acoustic language ID for a fixed `language` (wrong-language
    /// alert). It is almost free for phrases that fit one encoder pass and costs an extra pass
    /// otherwise. `"auto"` always reports its detection.
    pub fn transcribe(
        &mut self,
        audio: &[f32],
        language: &str,
        beam_size: u32,
        initial_prompt: &str,
        threads: u32,
        detect_language: bool,
    ) -> Result<Vec<HostSegment>, HostError> {
        self.last_detected_language = None;
        if audio.is_empty() {
            return Ok(Vec::new());
        }
        let n_samples = c_int::try_from(audio.len())
            .map_err(|_| HostError::AudioTooLarge(audio.len()))?;

        let strategy = if beam_size > 1 {
            WhisperSamplingStrategy::BeamSearch
        } else {
            WhisperSamplingStrategy::Greedy
        };

        // SAFETY: `whisper_full_default_params_by_ref` allocates a `WhisperFullParams` freed immediately below.
        let mut full_params = unsafe {
            let ptr = (self.api.whisper_full_default_params_by_ref)(strategy);
            if ptr.is_null() {
                return Err(HostError::NullDefaultParams);
            }
            let val = *ptr;
            (self.api.whisper_free_params)(ptr);
            val
        };

        let n_threads = self.effective_threads(threads).min(i32::MAX as u32) as c_int;
        let long_enough = audio.len() >= MIN_LANGUAGE_DETECT_SAMPLES;
        let auto_language = language.is_empty() || language == "auto";
        if auto_language && long_enough {
            self.last_detected_language =
                self.detect_language_up_front(audio, n_samples, n_threads);
        }
        let lang_arg = match &self.last_detected_language {
            Some((code, _)) => code.as_str(),
            None if auto_language => "auto",
            None => language,
        };
        let lang_cstr = CString::new(lang_arg.as_bytes())?;
        let prompt_cstr = if initial_prompt.is_empty() {
            None
        } else {
            Some(CString::new(initial_prompt.as_bytes())?)
        };

        full_params.n_threads = n_threads;
        full_params.language = lang_cstr.as_ptr();
        full_params.initial_prompt = prompt_cstr
            .as_ref()
            .map_or(std::ptr::null(), |s| s.as_ptr());
        full_params.print_progress = false;
        full_params.print_realtime = false;
        full_params.print_special = false;
        full_params.print_timestamps = false;
        // Keep internal timestamp token decoding enabled (`no_timestamps = false`) so Whisper
        // properly anchors speech vs silence boundaries and assigns accurate per-segment
        // `no_speech_prob` instead of smearing pauses into Slavic/YouTube hallucination loops.
        full_params.no_timestamps = false;
        full_params.no_context = true;
        full_params.single_segment = false;
        full_params.suppress_blank = true;
        full_params.suppress_nst = true;
        full_params.no_speech_thold = 0.55;
        full_params.entropy_thold = 2.2;
        // Disable temperature-fallback retries (default 0.2 runs up to 5 full re-decodes on
        // noisy/quiet dictation clips, causing multi-second latency spikes on laptops).
        full_params.temperature = 0.0;
        full_params.temperature_inc = 0.0;
        if beam_size > 1 {
            full_params.beam_search.beam_size = beam_size.min(i32::MAX as u32) as c_int;
        } else {
            // `whisper_full_default_params_by_ref(Greedy)` defaults `best_of` to 5, which multiplies
            // decode latency on distilled/turbo models without improving live dictation accuracy.
            full_params.greedy.best_of = 1;
        }

        if !self.needs_full_window {
            full_params.audio_ctx = short_clip_audio_ctx(audio.len());
        }

        let mut encoder_passes = 0_u32;
        full_params.encoder_begin_callback = Some(count_encoder_pass);
        full_params.encoder_begin_callback_user_data = (&raw mut encoder_passes).cast();

        // SAFETY: `lang_cstr`, `prompt_cstr` and `encoder_passes`, which `full_params` points to,
        // outlive these calls.
        unsafe { self.run_full(full_params, audio, n_samples) }?;
        if full_params.audio_ctx != 0 && has_repetition(&self.decoded_tokens()) {
            // Rare. With temperature fallback off, the full window is the only second chance.
            full_params.audio_ctx = 0;
            encoder_passes = 0;
            // SAFETY: See above.
            unsafe { self.run_full(full_params, audio, n_samples) }?;
        }

        if detect_language && !auto_language && long_enough {
            self.last_detected_language = (encoder_passes == 1)
                .then(|| self.detect_encoded_language(n_threads))
                .flatten()
                .or_else(|| self.detect_mel_language(n_threads));
        }

        // SAFETY: `self.ctx` is valid after a successful `whisper_full` call.
        let n_segments = unsafe { (self.api.whisper_full_n_segments)(self.ctx) };
        // SAFETY: `self.ctx` is valid.
        let eot_id = unsafe { (self.api.whisper_token_eot)(self.ctx) };

        let mut segments = Vec::with_capacity(n_segments.max(0) as usize);
        for i_seg in 0..n_segments {
            // SAFETY: `i_seg` is in `0..n_segments`.
            let text =
                unsafe { cstr_to_string((self.api.whisper_full_get_segment_text)(self.ctx, i_seg)) };
            // SAFETY: `i_seg` is in `0..n_segments`.
            let no_speech_prob =
                unsafe { (self.api.whisper_full_get_segment_no_speech_prob)(self.ctx, i_seg) };
            // SAFETY: `i_seg` is in `0..n_segments`.
            let n_tokens = unsafe { (self.api.whisper_full_n_tokens)(self.ctx, i_seg) };

            let mut logprob_sum = 0.0f64;
            let mut logprob_count = 0usize;
            for i_tok in 0..n_tokens {
                // SAFETY: `i_seg` and `i_tok` are within bounds.
                let tok = unsafe { (self.api.whisper_full_get_token_data)(self.ctx, i_seg, i_tok) };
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

            segments.push(HostSegment {
                text,
                no_speech_prob,
                avg_logprob,
            });
        }

        Ok(segments)
    }
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;
    use std::mem::{align_of, offset_of, size_of};

    #[test]
    fn strip_verbatim_prefix_handles_drive_unc_and_plain_paths() {
        assert_eq!(strip_verbatim_prefix(r"\\?\D:\Eqho\dlls"), r"D:\Eqho\dlls");
        assert_eq!(
            strip_verbatim_prefix(r"\\?\UNC\server\share\dlls"),
            r"\\server\share\dlls"
        );
        assert_eq!(strip_verbatim_prefix("/usr/lib/eqho"), "/usr/lib/eqho");
    }

    #[test]
    fn encoder_window_follows_clip_length() {
        let secs = |s: usize| short_clip_audio_ctx(s * TARGET_SAMPLE_RATE);
        assert_eq!(short_clip_audio_ctx(0), 0);
        assert_eq!([secs(1), secs(5), secs(11)], [448, 448, 704]);
        assert_eq!([secs(22), secs(30), secs(90)], [0, 0, 0]);
        for s in 1..22 {
            let ctx = secs(s) as usize;
            assert!(ctx >= s * 50 + 128 && ctx <= 1500, "{s} s got {ctx} frames");
        }
    }

    #[test]
    fn top_probability_is_a_softmax() {
        let (top, prob) = top_probability(&[1.0, 3.0, 2.0]).unwrap();
        assert_eq!(top, 1);
        assert!((prob - 0.665_24).abs() < 1e-4, "{prob}");
        assert_eq!(top_probability(&[]), None);
        assert_eq!(top_probability(&[f32::NEG_INFINITY]), None);
    }

    #[test]
    fn repetition_is_detected() {
        let sentence: Vec<c_int> = (1..=12).collect();
        let restarted = [&sentence[..], &[50, 51, 52], &sentence[..9]].concat();
        assert!(has_repetition(&restarted));
        assert!(!has_repetition(&sentence));
        assert!(has_repetition(&[9, 1, 2, 3, 4, 5, 1, 2, 3, 4, 5]));
        assert!(has_repetition(&[7, 7, 7, 7]));
        assert!(has_repetition(&[1, 2, 1, 2, 1, 2, 1, 2]));
        assert!(!has_repetition(&[]));
        assert!(!has_repetition(&[7, 7, 7]));
        assert!(!has_repetition(&[1, 2, 3, 1, 2, 3, 4]));
        assert!(!has_repetition(&[1, 2, 3, 4, 5, 1, 2, 3, 9, 5]));
    }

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
        assert_eq!(offset_of!(WhisperTokenData, id), 0);
        assert_eq!(offset_of!(WhisperTokenData, tid), 4);
        assert_eq!(offset_of!(WhisperTokenData, p), 8);
        assert_eq!(offset_of!(WhisperTokenData, plog), 12);
    }
}
