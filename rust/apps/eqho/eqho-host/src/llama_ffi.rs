//! Dynamic `llama.cpp` (`b12894`) C ABI bindings via `libloading`.
//!
//! Struct layouts and function signatures match `rust/vendor/llama-b12894/llama.h` verbatim.
//! `llama.dll` / `libllama.so` / `libllama.dylib` and its matching `ggml` backends are loaded
//! from an isolated `llm/` directory so they never collide with `whisper.cpp`'s `ggml` runtime.

use std::ffi::{CStr, CString, c_char, c_int, c_void};
use std::fmt;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::ptr::{null, null_mut};
use std::sync::Mutex;

use libloading::{Library, Symbol};

use crate::error::HostError;
use crate::ggml_devices::{GgmlDevice, select_best_gpu};

type LlamaToken = i32;
type LlamaPos = i32;
type LlamaSeqId = i32;

const LLAMA_PROCESS_TYPE_DECODE: c_int = 1;

#[repr(C)]
struct LlamaModel {
    _private: [u8; 0],
}

#[repr(C)]
struct LlamaContext {
    _private: [u8; 0],
}

#[repr(C)]
struct LlamaVocab {
    _private: [u8; 0],
}

#[repr(C)]
struct LlamaMemory {
    _private: [u8; 0],
}

#[repr(C)]
struct LlamaBatchExt {
    _private: [u8; 0],
}

#[repr(C)]
struct LlamaSampler {
    _private: [u8; 0],
}

type GgmlLogCallback = Option<unsafe extern "C" fn(level: c_int, text: *const c_char, user_data: *mut c_void)>;
type LlamaProgressCallback = Option<unsafe extern "C" fn(progress: f32, user_data: *mut c_void) -> bool>;
type GgmlAbortCallback = Option<unsafe extern "C" fn(data: *mut c_void) -> bool>;
type GgmlBackendSchedEvalCallback =
    Option<unsafe extern "C" fn(t: *mut c_void, ask: bool, user_data: *mut c_void) -> bool>;

#[repr(C)]
#[derive(Clone, Copy)]
struct LlamaModelParams {
    devices: *mut *mut c_void,
    tensor_buft_overrides: *const c_void,
    n_gpu_layers: i32,
    split_mode: c_int,
    load_mode: c_int,
    lazy_mode: c_int,
    main_gpu: i32,
    tensor_split: *const f32,
    progress_callback: LlamaProgressCallback,
    progress_callback_user_data: *mut c_void,
    kv_overrides: *const c_void,
    vocab_only: bool,
    check_tensors: bool,
    use_extra_bufts: bool,
    no_host: bool,
    no_alloc: bool,
    load_mtp: bool,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct LlamaContextParams {
    n_ctx: u32,
    n_batch: u32,
    n_ubatch: u32,
    n_seq_max: u32,
    n_rs_seq: u32,
    n_outputs_max: u32,
    n_outputs_max_per_seq: u32,
    n_threads: i32,
    n_threads_batch: i32,
    ctx_type: c_int,
    rope_scaling_type: c_int,
    pooling_type: c_int,
    attention_type: c_int,
    flash_attn_type: c_int,
    rope_freq_base: f32,
    rope_freq_scale: f32,
    yarn_ext_factor: f32,
    yarn_attn_factor: f32,
    yarn_beta_fast: f32,
    yarn_beta_slow: f32,
    yarn_orig_ctx: u32,
    cb_eval: GgmlBackendSchedEvalCallback,
    cb_eval_user_data: *mut c_void,
    type_k: c_int,
    type_v: c_int,
    moe_cache_size: usize,
    moe_cache_cpu_share: f32,
    abort_callback: GgmlAbortCallback,
    abort_callback_data: *mut c_void,
    embeddings: bool,
    offload_kqv: bool,
    no_perf: bool,
    op_offload: bool,
    swa_full: bool,
    kv_unified: bool,
    samplers: *mut c_void,
    n_samplers: usize,
    ctx_other: *mut LlamaContext,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct LlamaSamplerChainParams {
    no_perf: bool,
}

const GGML_LOG_LEVEL_ERROR: c_int = 4;
const GGML_LOG_LEVEL_CONT: c_int = 5;
const LLAMA_SPLIT_MODE_NONE: c_int = 0;
const MAX_LOGGED_ERROR_BYTES: usize = 600;
/// Trailing prefix tokens decoded with each phrase instead of being cached.
const PREFIX_BOUNDARY_TOKENS: usize = 4;

/// Errors logged by llama.cpp / ggml since the last [`take_llama_errors`] call.
struct LlamaErrorLog {
    text: String,
    /// Whether the previous message was an error, so its `CONT` continuations are kept too.
    in_error: bool,
}

static LLAMA_ERRORS: Mutex<LlamaErrorLog> = Mutex::new(LlamaErrorLog {
    text: String::new(),
    in_error: false,
});

/// Keep errors (stderr + [`LLAMA_ERRORS`]) and drop info chatter. Never writes to stdout, which is
/// reserved for IPC JSON, and never panics, since unwinding out of a C callback aborts.
unsafe extern "C" fn llama_error_log(level: c_int, text: *const c_char, _user_data: *mut c_void) {
    if text.is_null() {
        return;
    }
    let mut log = LLAMA_ERRORS.lock().unwrap_or_else(|e| e.into_inner());
    if level != GGML_LOG_LEVEL_CONT {
        log.in_error = level == GGML_LOG_LEVEL_ERROR;
    }
    if !log.in_error {
        return;
    }
    // SAFETY: llama.cpp passes a NUL-terminated string valid for the duration of the callback.
    let msg = unsafe { CStr::from_ptr(text) }.to_string_lossy();
    let _ = std::io::stderr().write_all(msg.as_bytes());
    if log.text.len() < MAX_LOGGED_ERROR_BYTES {
        log.text.push_str(&msg);
    }
}

/// Drain captured llama.cpp errors as one line, or `fallback` when nothing was logged.
fn take_llama_errors(fallback: &str) -> String {
    let mut log = LLAMA_ERRORS.lock().unwrap_or_else(|e| e.into_inner());
    let text = std::mem::take(&mut log.text);
    let joined = text
        .lines()
        .map(str::trim)
        .filter(|l| !l.is_empty())
        .collect::<Vec<_>>()
        .join("; ");
    if joined.is_empty() {
        fallback.to_owned()
    } else {
        format!("{fallback}: {joined}")
    }
}

struct LlamaSymbols {
    _lib: Library,
    _ggml_lib: Option<Library>,
    _ggml_base_lib: Option<Library>,
    _omp_lib: Option<Library>,
    llama_version: unsafe extern "C" fn() -> *const c_char,
    llama_backend_init: unsafe extern "C" fn(),
    llama_log_set: unsafe extern "C" fn(GgmlLogCallback, *mut c_void),
    llama_model_default_params: unsafe extern "C" fn() -> LlamaModelParams,
    llama_context_default_params: unsafe extern "C" fn() -> LlamaContextParams,
    llama_model_load_from_file:
        unsafe extern "C" fn(*const c_char, LlamaModelParams) -> *mut LlamaModel,
    llama_model_free: unsafe extern "C" fn(*mut LlamaModel),
    llama_init_from_model:
        unsafe extern "C" fn(*mut LlamaModel, LlamaContextParams) -> *mut LlamaContext,
    llama_free: unsafe extern "C" fn(*mut LlamaContext),
    llama_model_get_vocab: unsafe extern "C" fn(*const LlamaModel) -> *const LlamaVocab,
    llama_vocab_is_eog: unsafe extern "C" fn(*const LlamaVocab, LlamaToken) -> bool,
    llama_tokenize: unsafe extern "C" fn(
        *const LlamaVocab,
        *const c_char,
        i32,
        *mut LlamaToken,
        i32,
        bool,
        bool,
    ) -> i32,
    llama_token_to_piece:
        unsafe extern "C" fn(*const LlamaVocab, LlamaToken, *mut c_char, i32, i32, bool) -> i32,
    llama_get_memory: unsafe extern "C" fn(*const LlamaContext) -> *mut LlamaMemory,
    llama_memory_clear: unsafe extern "C" fn(*mut LlamaMemory, bool),
    llama_memory_seq_rm:
        unsafe extern "C" fn(*mut LlamaMemory, LlamaSeqId, LlamaPos, LlamaPos) -> bool,
    llama_batch_ext_init: unsafe extern "C" fn(*mut LlamaContext) -> *mut LlamaBatchExt,
    llama_batch_ext_free: unsafe extern "C" fn(*mut LlamaBatchExt),
    llama_batch_ext_clear: unsafe extern "C" fn(*mut LlamaBatchExt),
    llama_batch_ext_add_token:
        unsafe extern "C" fn(*mut LlamaBatchExt, LlamaSeqId, LlamaToken) -> i32,
    llama_batch_ext_set_pos: unsafe extern "C" fn(*mut LlamaBatchExt, i32, *const LlamaPos) -> bool,
    llama_batch_ext_set_output_logits: unsafe extern "C" fn(*mut LlamaBatchExt, i32, bool) -> bool,
    llama_process: unsafe extern "C" fn(*mut LlamaContext, c_int, *mut LlamaBatchExt) -> i32,
    llama_sampler_chain_default_params: unsafe extern "C" fn() -> LlamaSamplerChainParams,
    llama_sampler_chain_init: unsafe extern "C" fn(LlamaSamplerChainParams) -> *mut LlamaSampler,
    llama_sampler_chain_add: unsafe extern "C" fn(*mut LlamaSampler, *mut LlamaSampler),
    llama_sampler_init_top_k: unsafe extern "C" fn(i32) -> *mut LlamaSampler,
    llama_sampler_init_top_p: unsafe extern "C" fn(f32, usize) -> *mut LlamaSampler,
    llama_sampler_init_temp: unsafe extern "C" fn(f32) -> *mut LlamaSampler,
    llama_sampler_init_greedy: unsafe extern "C" fn() -> *mut LlamaSampler,
    llama_sampler_sample: unsafe extern "C" fn(*mut LlamaSampler, *mut LlamaContext, i32) -> LlamaToken,
    llama_sampler_reset: unsafe extern "C" fn(*mut LlamaSampler),
    llama_sampler_free: unsafe extern "C" fn(*mut LlamaSampler),
}

unsafe fn load_sym<T: Copy>(lib: &Library, name: &'static str) -> Result<T, HostError> {
    let c_name = CString::new(name)?;
    // SAFETY: Caller ensures `T` matches the exact C ABI signature of `name` in `llama.h`.
    let sym: Symbol<'_, T> = unsafe { lib.get(c_name.as_bytes_with_nul()) }
        .map_err(|source| HostError::MissingSymbol { symbol: name, source })?;
    Ok(*sym)
}

fn strip_verbatim_prefix(s: &str) -> String {
    if let Some(stripped) = s.strip_prefix(r"\\?\UNC\") {
        format!(r"\\{stripped}")
    } else if let Some(stripped) = s.strip_prefix(r"\\?\") {
        stripped.to_owned()
    } else {
        s.to_owned()
    }
}

fn normalize_dir(dir: &Path) -> String {
    let abs = std::fs::canonicalize(dir).unwrap_or_else(|_| dir.to_path_buf());
    strip_verbatim_prefix(&abs.to_string_lossy())
}

#[cfg(unix)]
fn open_unix_global(path: &Path) -> Option<Library> {
    #[cfg(target_os = "macos")]
    const FLAGS: i32 = 0x2 | 0x8;
    #[cfg(not(target_os = "macos"))]
    const FLAGS: i32 = 0x2 | 0x100;
    // SAFETY: Loading co-located llama.cpp / ggml shared libraries from `llm_dll_dir`.
    unsafe { libloading::os::unix::Library::open(Some(path), FLAGS) }
        .ok()
        .map(Library::from)
}

#[cfg(unix)]
fn find_first_existing(dir: &Path, candidates: &[&str]) -> Option<std::path::PathBuf> {
    candidates.iter().map(|n| dir.join(n)).find(|p| p.is_file())
}

#[cfg(windows)]
fn normalize_win_path(path: &Path) -> std::path::PathBuf {
    let abs = std::fs::canonicalize(path).unwrap_or_else(|_| path.to_path_buf());
    std::path::PathBuf::from(strip_verbatim_prefix(&abs.to_string_lossy()))
}

#[cfg(windows)]
fn load_windows_dll_from_dir(path: &Path) -> Result<Library, libloading::Error> {
    // LOAD_LIBRARY_SEARCH_DLL_LOAD_DIR (0x0100) | LOAD_LIBRARY_SEARCH_DEFAULT_DIRS (0x1000).
    // Searching the DLL's own directory (`llm\`) FIRST guarantees `llm\ggml-base.dll` and
    // `llm\ggml.dll` take precedence over whisper.cpp's older `ggml*.dll` in Eqho's app dir.
    const FLAGS: u32 = 0x0000_0100 | 0x0000_1000;
    let abs_path = normalize_win_path(path);
    // SAFETY: Loading a verified co-located runtime DLL from `llm_dll_dir` with explicit search order.
    unsafe { libloading::os::windows::Library::load_with_flags(&abs_path, FLAGS) }
        .map(Library::from)
}

fn preload_omp_runtime(dll_dir: &Path) -> Option<Library> {
    #[cfg(windows)]
    {
        let omp_path = dll_dir.join("libomp.dll");
        if !omp_path.is_file() {
            return None;
        }
        load_windows_dll_from_dir(&omp_path).ok()
    }
    #[cfg(not(windows))]
    {
        let _ = dll_dir;
        None
    }
}

fn preload_ggml_base(dll_dir: &Path) -> Option<Library> {
    #[cfg(windows)]
    {
        let path = dll_dir.join("ggml-base.dll");
        if !path.is_file() {
            return None;
        }
        load_windows_dll_from_dir(&path).ok()
    }
    #[cfg(unix)]
    {
        let abs_dir = std::fs::canonicalize(dll_dir).unwrap_or_else(|_| dll_dir.to_path_buf());
        #[cfg(target_os = "macos")]
        let candidates: &[&str] = &[
            "libggml-base.dylib",
            "libggml-base.1.dylib",
            "libggml-base.0.dylib",
        ];
        #[cfg(not(target_os = "macos"))]
        let candidates: &[&str] = &["libggml-base.so", "libggml-base.so.1", "libggml-base.so.0"];
        let path = find_first_existing(&abs_dir, candidates)?;
        open_unix_global(&path)
    }
}

fn open_backend_library(path: &Path) -> Option<Library> {
    #[cfg(windows)]
    {
        load_windows_dll_from_dir(path).ok()
    }
    #[cfg(not(windows))]
    {
        // SAFETY: Loading a co-located ggml backend module from `llm_dll_dir`.
        unsafe { Library::new(path) }.ok()
    }
}

/// Find the `ggml-cpu*` variant with the highest `ggml_backend_score` for this CPU, exactly like
/// `ggml_backend_load_best("cpu")`, falling back to a single unscored `ggml-cpu` module.
fn find_best_cpu_backend(dll_dir: &Path) -> Option<PathBuf> {
    let mut best: Option<(c_int, PathBuf)> = None;
    let mut unscored: Option<PathBuf> = None;
    for path in std::fs::read_dir(dll_dir).ok()?.flatten().map(|e| e.path()) {
        let name = path.file_name()?.to_string_lossy().into_owned();
        let stem = name.strip_prefix("lib").unwrap_or(&name);
        if !stem.starts_with("ggml-cpu") || !(name.ends_with(".dll") || name.ends_with(".so")) {
            continue;
        }
        let Some(lib) = open_backend_library(&path) else {
            continue;
        };
        // SAFETY: `ggml_backend_score(void)` is exported by every CPU variant.
        match unsafe { lib.get::<unsafe extern "C" fn() -> c_int>(b"ggml_backend_score\0") } {
            Ok(score_fn) => {
                // SAFETY: Pure CPUID query without arguments.
                let score = unsafe { score_fn() };
                if score > 0 && best.as_ref().is_none_or(|(b, _)| score > *b) {
                    best = Some((score, path));
                }
            }
            Err(_) => unscored = Some(path),
        }
    }
    best.map(|(_, p)| p).or(unscored)
}

/// Register only the CPU backend, so CPU mode never loads or initializes a GPU driver.
/// Returns `false` when the caller must fall back to loading every backend.
fn load_cpu_backend_only(ggml_lib: &Library, dll_dir: &Path) -> bool {
    let Some(path) = find_best_cpu_backend(dll_dir) else {
        return false;
    };
    let path = strip_verbatim_prefix(&path.to_string_lossy());
    let Ok(c_path) = CString::new(path) else {
        return false;
    };
    // SAFETY: `ggml_backend_reg_t ggml_backend_load(const char *)` matches `ggml-backend.h`.
    let Ok(load) = (unsafe {
        ggml_lib.get::<unsafe extern "C" fn(*const c_char) -> *mut c_void>(b"ggml_backend_load\0")
    }) else {
        return false;
    };
    // SAFETY: `c_path` is a valid NUL-terminated path to a backend module.
    !unsafe { load(c_path.as_ptr()) }.is_null()
}

fn load_ggml_dynamic_backends(dll_dir: &Path, use_gpu: bool) -> Option<Library> {
    let abs_dir = std::fs::canonicalize(dll_dir).unwrap_or_else(|_| dll_dir.to_path_buf());
    #[cfg(windows)]
    let ggml_lib = {
        let ggml_path = abs_dir.join("ggml.dll");
        if !ggml_path.is_file() {
            return None;
        }
        load_windows_dll_from_dir(&ggml_path).ok()?
    };
    #[cfg(unix)]
    let ggml_lib = {
        #[cfg(target_os = "macos")]
        let candidates: &[&str] = &["libggml.dylib", "libggml.1.dylib", "libggml.0.dylib"];
        #[cfg(not(target_os = "macos"))]
        let candidates: &[&str] = &["libggml.so", "libggml.so.1", "libggml.so.0"];
        let ggml_path = find_first_existing(&abs_dir, candidates)?;
        open_unix_global(&ggml_path)?
    };

    if !use_gpu && load_cpu_backend_only(&ggml_lib, &abs_dir) {
        return Some(ggml_lib);
    }

    let dir_str = normalize_dir(dll_dir);
    if let Ok(dir_cstr) = CString::new(dir_str.as_bytes()) {
        // SAFETY: `ggml_backend_load_all_from_path(const char *)` loads sibling CPU/GPU backends.
        if let Ok(load_from_path) = unsafe {
            ggml_lib.get::<unsafe extern "C" fn(*const c_char)>(
                b"ggml_backend_load_all_from_path\0",
            )
        } {
            // SAFETY: `dir_cstr` is a valid null-terminated directory path.
            unsafe { (load_from_path)(dir_cstr.as_ptr()) };
            return Some(ggml_lib);
        }
    }

    if let Ok(load_all) =
        // SAFETY: `ggml_backend_load_all(void)` takes no arguments.
        unsafe { ggml_lib.get::<unsafe extern "C" fn()>(b"ggml_backend_load_all\0") }
    {
        // SAFETY: Takes no arguments.
        unsafe { (load_all)() };
    }
    Some(ggml_lib)
}

#[cfg(windows)]
fn add_windows_dll_dir(dll_dir: &Path) {
    use windows::Win32::System::LibraryLoader::{
        AddDllDirectory, LOAD_LIBRARY_SEARCH_DEFAULT_DIRS, SetDefaultDllDirectories,
        SetDllDirectoryW,
    };
    use windows::core::PCWSTR;

    let abs = std::fs::canonicalize(dll_dir).unwrap_or_else(|_| dll_dir.to_path_buf());
    let wide: Vec<u16> = strip_verbatim_prefix(&abs.to_string_lossy())
        .encode_utf16()
        .chain(std::iter::once(0))
        .collect();
    // SAFETY: Adding `llm_dll_dir` to Win32 DLL search path so `llama.dll` and dynamically loaded
    // `ggml-*` backends resolve sibling DLLs inside `llm_dll_dir`.
    unsafe {
        let _ = SetDllDirectoryW(PCWSTR(wide.as_ptr()));
        let _ = SetDefaultDllDirectories(LOAD_LIBRARY_SEARCH_DEFAULT_DIRS);
        let _ = AddDllDirectory(PCWSTR(wide.as_ptr()));
    }
}

impl LlamaSymbols {
    fn load(dll_dir: &Path, use_gpu: bool) -> Result<Self, HostError> {
        #[cfg(windows)]
        add_windows_dll_dir(dll_dir);

        let omp_lib = preload_omp_runtime(dll_dir);
        let ggml_base_lib = preload_ggml_base(dll_dir);
        let ggml_lib = load_ggml_dynamic_backends(dll_dir, use_gpu);

        #[cfg(windows)]
        let lib_path = dll_dir.join("llama.dll");
        #[cfg(target_os = "macos")]
        let lib_path = {
            let candidates = ["libllama.dylib", "libllama.1.dylib", "libllama.0.dylib"];
            find_first_existing(dll_dir, &candidates).unwrap_or_else(|| dll_dir.join("libllama.dylib"))
        };
        #[cfg(all(unix, not(target_os = "macos")))]
        let lib_path = {
            let candidates = ["libllama.so", "libllama.so.1", "libllama.so.0"];
            find_first_existing(dll_dir, &candidates).unwrap_or_else(|| dll_dir.join("libllama.so"))
        };

        if !lib_path.is_file() {
            return Err(HostError::LlamaFailed(format!(
                "runtime library not found at {}",
                lib_path.display()
            )));
        }

        #[cfg(windows)]
        let lib = load_windows_dll_from_dir(&lib_path).map_err(|source| HostError::LoadLibrary {
            path: lib_path.display().to_string(),
            source,
        })?;
        #[cfg(not(windows))]
        // SAFETY: Loading verified `llama.cpp` shared library from `dll_dir`.
        let lib = unsafe { Library::new(&lib_path) }.map_err(|source| HostError::LoadLibrary {
            path: lib_path.display().to_string(),
            source,
        })?;

        // SAFETY: All symbols match `rust/vendor/llama-b12894/llama.h` verbatim.
        unsafe {
            Ok(Self {
                llama_version: load_sym(&lib, "llama_version")?,
                llama_backend_init: load_sym(&lib, "llama_backend_init")?,
                llama_log_set: load_sym(&lib, "llama_log_set")?,
                llama_model_default_params: load_sym(&lib, "llama_model_default_params")?,
                llama_context_default_params: load_sym(&lib, "llama_context_default_params")?,
                llama_model_load_from_file: load_sym(&lib, "llama_model_load_from_file")?,
                llama_model_free: load_sym(&lib, "llama_model_free")?,
                llama_init_from_model: load_sym(&lib, "llama_init_from_model")?,
                llama_free: load_sym(&lib, "llama_free")?,
                llama_model_get_vocab: load_sym(&lib, "llama_model_get_vocab")?,
                llama_vocab_is_eog: load_sym(&lib, "llama_vocab_is_eog")?,
                llama_tokenize: load_sym(&lib, "llama_tokenize")?,
                llama_token_to_piece: load_sym(&lib, "llama_token_to_piece")?,
                llama_get_memory: load_sym(&lib, "llama_get_memory")?,
                llama_memory_clear: load_sym(&lib, "llama_memory_clear")?,
                llama_memory_seq_rm: load_sym(&lib, "llama_memory_seq_rm")?,
                llama_batch_ext_init: load_sym(&lib, "llama_batch_ext_init")?,
                llama_batch_ext_free: load_sym(&lib, "llama_batch_ext_free")?,
                llama_batch_ext_clear: load_sym(&lib, "llama_batch_ext_clear")?,
                llama_batch_ext_add_token: load_sym(&lib, "llama_batch_ext_add_token")?,
                llama_batch_ext_set_pos: load_sym(&lib, "llama_batch_ext_set_pos")?,
                llama_batch_ext_set_output_logits: load_sym(
                    &lib,
                    "llama_batch_ext_set_output_logits",
                )?,
                llama_process: load_sym(&lib, "llama_process")?,
                llama_sampler_chain_default_params: load_sym(
                    &lib,
                    "llama_sampler_chain_default_params",
                )?,
                llama_sampler_chain_init: load_sym(&lib, "llama_sampler_chain_init")?,
                llama_sampler_chain_add: load_sym(&lib, "llama_sampler_chain_add")?,
                llama_sampler_init_top_k: load_sym(&lib, "llama_sampler_init_top_k")?,
                llama_sampler_init_top_p: load_sym(&lib, "llama_sampler_init_top_p")?,
                llama_sampler_init_temp: load_sym(&lib, "llama_sampler_init_temp")?,
                llama_sampler_init_greedy: load_sym(&lib, "llama_sampler_init_greedy")?,
                llama_sampler_sample: load_sym(&lib, "llama_sampler_sample")?,
                llama_sampler_reset: load_sym(&lib, "llama_sampler_reset")?,
                llama_sampler_free: load_sym(&lib, "llama_sampler_free")?,
                _lib: lib,
                _ggml_lib: ggml_lib,
                _ggml_base_lib: ggml_base_lib,
                _omp_lib: omp_lib,
            })
        }
    }
}

impl LlamaSymbols {
    /// Install the error logger and initialize llama.cpp once per process.
    fn init_runtime(&self) {
        // SAFETY: Valid C callback with null user_data.
        unsafe {
            (self.llama_log_set)(Some(llama_error_log), null_mut());
            (self.llama_backend_init)();
        }
    }

    fn version(&self) -> String {
        // SAFETY: `llama_version` returns null or a static NUL-terminated string.
        unsafe {
            let ptr = (self.llama_version)();
            if ptr.is_null() {
                "llama.cpp".to_owned()
            } else {
                CStr::from_ptr(ptr).to_string_lossy().into_owned()
            }
        }
    }
}

/// Owned `llama.cpp` model + context + reusable batch & deterministic proofreading sampler.
pub struct LlamaEngine {
    syms: LlamaSymbols,
    model: *mut LlamaModel,
    ctx: *mut LlamaContext,
    vocab: *const LlamaVocab,
    batch: *mut LlamaBatchExt,
    sampler: *mut LlamaSampler,
    version: String,
    device_name: String,
    on_gpu: bool,
    n_ctx: u32,
    /// Fixed instruction tokens held at the start of KV memory, at positions `0..len`.
    cached_prefix: Vec<LlamaToken>,
}

/// Number of leading tokens `prefix` and `prompt` share. Always leaves at least one prompt token
/// to decode, since sampling needs fresh logits for the last one.
fn shared_prefix_len(prefix: &[LlamaToken], prompt: &[LlamaToken]) -> usize {
    prefix
        .iter()
        .zip(prompt)
        .take_while(|(a, b)| a == b)
        .count()
        .min(prompt.len().saturating_sub(1))
}

/// Smallest valid GGUF v3: no tensors, only `general.architecture = "llama"`.
fn header_only_gguf() -> Vec<u8> {
    const GGUF_TYPE_STRING: u32 = 8;
    let mut out = Vec::with_capacity(4096);
    out.extend_from_slice(b"GGUF");
    out.extend_from_slice(&3u32.to_le_bytes());
    out.extend_from_slice(&0u64.to_le_bytes()); // tensor count
    out.extend_from_slice(&1u64.to_le_bytes()); // metadata count
    for (i, text) in ["general.architecture", "llama"].into_iter().enumerate() {
        if i == 1 {
            out.extend_from_slice(&GGUF_TYPE_STRING.to_le_bytes());
        }
        out.extend_from_slice(&(text.len() as u64).to_le_bytes());
        out.extend_from_slice(text.as_bytes());
    }
    out.resize(4096, 0);
    out
}

impl fmt::Debug for LlamaEngine {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("LlamaEngine")
            .field("version", &self.version)
            .field("n_ctx", &self.n_ctx)
            .finish()
    }
}

impl Drop for LlamaEngine {
    fn drop(&mut self) {
        // SAFETY: Freeing owned `llama.cpp` resources in reverse creation order before unloading DLL.
        unsafe {
            if !self.sampler.is_null() {
                (self.syms.llama_sampler_free)(self.sampler);
                self.sampler = null_mut();
            }
            if !self.batch.is_null() {
                (self.syms.llama_batch_ext_free)(self.batch);
                self.batch = null_mut();
            }
            if !self.ctx.is_null() {
                (self.syms.llama_free)(self.ctx);
                self.ctx = null_mut();
            }
            if !self.model.is_null() {
                (self.syms.llama_model_free)(self.model);
                self.model = null_mut();
            }
        }
    }
}

impl LlamaEngine {
    /// Load a GGUF model using `llama.cpp` libraries located in `llm_dll_dir`.
    pub fn load(
        llm_dll_dir: &Path,
        model_path: &Path,
        use_gpu: bool,
        threads: u32,
        n_ctx: u32,
    ) -> Result<Self, HostError> {
        let syms = LlamaSymbols::load(llm_dll_dir, use_gpu)?;
        syms.init_runtime();
        let version = syms.version();

        // Pin one device: the best GPU, or none. Leaving `devices` null lets llama.cpp spread
        // layers over every GPU it finds.
        let gpu = if use_gpu {
            select_best_gpu(syms._ggml_lib.as_ref(), syms._ggml_base_lib.as_ref())
        } else {
            None
        };
        let device_name = gpu
            .as_ref()
            .map_or_else(|| "CPU".to_owned(), |g| g.description.clone());
        eprintln!("eqho-proofread: device = {device_name}");
        let on_gpu = gpu.is_some();
        // NULL-terminated `ggml_backend_dev_t` list; an empty list disables offload.
        let mut devices: [GgmlDevice; 2] = [
            gpu.as_ref().map_or(null_mut(), |g| g.device),
            null_mut(),
        ];

        let model_str = strip_verbatim_prefix(&model_path.to_string_lossy());
        let c_model = CString::new(model_str.as_bytes())?;

        // SAFETY: Obtaining default params from `libllama`, setting GPU offload layers, loading GGUF.
        let model = unsafe {
            let mut mparams = (syms.llama_model_default_params)();
            mparams.n_gpu_layers = if on_gpu { -1 } else { 0 };
            mparams.split_mode = LLAMA_SPLIT_MODE_NONE;
            mparams.main_gpu = 0;
            // `devices` outlives this call; llama.cpp copies the handles while loading.
            mparams.devices = devices.as_mut_ptr();
            (syms.llama_model_load_from_file)(c_model.as_ptr(), mparams)
        };
        if model.is_null() {
            return Err(HostError::LlamaFailed(take_llama_errors(
                "could not load the model file",
            )));
        }

        let ctx_size = n_ctx.clamp(512, 4096);
        let n_threads = (threads.clamp(1, 16)) as i32;
        // SAFETY: Creating context from loaded `model`.
        let ctx = unsafe {
            let mut cparams = (syms.llama_context_default_params)();
            cparams.n_ctx = ctx_size;
            cparams.n_batch = 512;
            cparams.n_ubatch = 512;
            cparams.n_threads = n_threads;
            cparams.n_threads_batch = n_threads;
            cparams.no_perf = true;
            cparams.offload_kqv = on_gpu;
            cparams.op_offload = on_gpu;
            (syms.llama_init_from_model)(model, cparams)
        };
        if ctx.is_null() {
            // SAFETY: Cleaning up `model` on context allocation failure.
            unsafe { (syms.llama_model_free)(model) };
            return Err(HostError::LlamaFailed(take_llama_errors(
                "could not create a context (out of memory)",
            )));
        }

        // SAFETY: Querying vocab, allocating reusable extended batch, and building deterministic
        // greedy sampler chain (`top_k(20) -> top_p(0.9) -> temp(0.0) -> greedy`).
        let (vocab, batch, sampler) = unsafe {
            let vocab = (syms.llama_model_get_vocab)(model);
            let batch = (syms.llama_batch_ext_init)(ctx);
            let sparams = (syms.llama_sampler_chain_default_params)();
            let sampler = (syms.llama_sampler_chain_init)(sparams);
            if !sampler.is_null() {
                (syms.llama_sampler_chain_add)(sampler, (syms.llama_sampler_init_top_k)(20));
                (syms.llama_sampler_chain_add)(sampler, (syms.llama_sampler_init_top_p)(0.9, 1));
                (syms.llama_sampler_chain_add)(sampler, (syms.llama_sampler_init_temp)(0.0));
                (syms.llama_sampler_chain_add)(sampler, (syms.llama_sampler_init_greedy)());
            }
            (vocab, batch, sampler)
        };

        if vocab.is_null() || batch.is_null() || sampler.is_null() {
            // SAFETY: Cleaning up partially allocated handles.
            unsafe {
                if !sampler.is_null() {
                    (syms.llama_sampler_free)(sampler);
                }
                if !batch.is_null() {
                    (syms.llama_batch_ext_free)(batch);
                }
                (syms.llama_free)(ctx);
                (syms.llama_model_free)(model);
            }
            return Err(HostError::LlamaFailed(take_llama_errors(
                "could not initialize vocab, batch or sampler",
            )));
        }

        Ok(Self {
            syms,
            model,
            ctx,
            vocab,
            batch,
            sampler,
            version,
            device_name,
            on_gpu,
            n_ctx: ctx_size,
            cached_prefix: Vec::new(),
        })
    }

    /// Check that the llama.cpp runtime loads and can open a model file, without real weights.
    /// Returns `(version, device_name)`.
    ///
    /// Opening even a header-only GGUF exercises `ggml_fopen` in `ggml-base` followed by file
    /// access in `llama`. When those DLLs carry separate static C runtimes, Windows kills the
    /// process there (`0xC0000409`), so run this in the isolated child process.
    pub fn probe(llm_dll_dir: &Path, scratch_file: &Path) -> Result<(String, String), HostError> {
        let syms = LlamaSymbols::load(llm_dll_dir, true)?;
        syms.init_runtime();
        let device = select_best_gpu(syms._ggml_lib.as_ref(), syms._ggml_base_lib.as_ref())
            .map_or_else(|| "CPU".to_owned(), |g| g.description);

        std::fs::write(scratch_file, header_only_gguf())?;
        let c_path = CString::new(strip_verbatim_prefix(&scratch_file.to_string_lossy()))?;
        // SAFETY: Default params with a valid path. Loading fails cleanly on missing metadata.
        let model = unsafe {
            let mut mparams = (syms.llama_model_default_params)();
            mparams.n_gpu_layers = 0;
            (syms.llama_model_load_from_file)(c_path.as_ptr(), mparams)
        };
        let _ = std::fs::remove_file(scratch_file);
        if !model.is_null() {
            // SAFETY: Freeing the model returned above.
            unsafe { (syms.llama_model_free)(model) };
        }
        let outcome = take_llama_errors("");
        // The file was opened and parsed once llama.cpp complains about hyperparameters.
        if model.is_null() && !outcome.contains("hyperparameters") {
            return Err(HostError::LlamaFailed(format!(
                "runtime could not open a model file{outcome}"
            )));
        }
        Ok((syms.version(), device))
    }

    /// Adapter running the model, or `"CPU"`.
    #[must_use]
    pub fn device_name(&self) -> &str {
        &self.device_name
    }

    /// `false` when GPU was requested but no usable GPU backend was found.
    #[must_use]
    pub fn on_gpu(&self) -> bool {
        self.on_gpu
    }

    #[must_use]
    pub fn version(&self) -> &str {
        &self.version
    }

    /// Tokenize `text`, parsing special tokens.
    fn tokenize(&self, text: &str) -> Result<Vec<LlamaToken>, HostError> {
        let bytes = text.as_bytes();
        let len = i32::try_from(bytes.len())
            .map_err(|_| HostError::InvalidFrame("prompt exceeds i32 length".into()))?;
        let call = |out: *mut LlamaToken, capacity: i32| {
            // SAFETY: Valid `vocab` and `bytes`; `out` holds `capacity` tokens (or is null for 0).
            unsafe {
                (self.syms.llama_tokenize)(
                    self.vocab,
                    bytes.as_ptr().cast::<c_char>(),
                    len,
                    out,
                    capacity,
                    true,
                    true,
                )
            }
        };
        // The first call reports the needed size as a negative count.
        let needed = call(null_mut(), 0).unsigned_abs() as usize;
        if needed == 0 || needed + 16 >= self.n_ctx as usize {
            return Err(HostError::InvalidFrame(format!(
                "prompt token count ({needed}) exceeds context limit ({})",
                self.n_ctx
            )));
        }
        let mut tokens = vec![0 as LlamaToken; needed];
        let written = call(tokens.as_mut_ptr(), needed as i32);
        if written <= 0 {
            return Err(HostError::InferenceFailed(written));
        }
        tokens.truncate(written as usize);
        Ok(tokens)
    }

    /// Decode `tokens` starting at KV position `start`, computing logits for the last one only
    /// when `want_logits` is set.
    fn decode(
        &mut self,
        tokens: &[LlamaToken],
        start: usize,
        want_logits: bool,
    ) -> Result<(), HostError> {
        let end = start + tokens.len();
        let mut next = start;
        for chunk in tokens.chunks(512) {
            // SAFETY: Valid `batch` and `ctx`.
            unsafe {
                (self.syms.llama_batch_ext_clear)(self.batch);
                for &tok in chunk {
                    let idx = (self.syms.llama_batch_ext_add_token)(self.batch, 0, tok);
                    if idx < 0 {
                        return Err(HostError::InferenceFailed(idx));
                    }
                    let pos = next as LlamaPos;
                    (self.syms.llama_batch_ext_set_pos)(self.batch, idx, &pos);
                    next += 1;
                    let output = want_logits && next == end;
                    (self.syms.llama_batch_ext_set_output_logits)(self.batch, idx, output);
                }
                let rc = (self.syms.llama_process)(self.ctx, LLAMA_PROCESS_TYPE_DECODE, self.batch);
                if rc != 0 {
                    return Err(HostError::InferenceFailed(rc));
                }
            }
        }
        Ok(())
    }

    /// Bring KV memory to exactly `prefix`, reusing it when it is already there.
    fn load_prefix(&mut self, prefix: &[LlamaToken]) -> Result<(), HostError> {
        // Trust the cache again only once everything below has succeeded.
        let cached = std::mem::take(&mut self.cached_prefix);
        // SAFETY: Valid `ctx`; removes positions `prefix.len()..` of sequence 0, or everything.
        let kept = unsafe {
            let mem = (self.syms.llama_get_memory)(self.ctx);
            if mem.is_null() {
                false
            } else if cached == prefix
                && !prefix.is_empty()
                && (self.syms.llama_memory_seq_rm)(mem, 0, prefix.len() as LlamaPos, -1)
            {
                true
            } else {
                (self.syms.llama_memory_clear)(mem, true);
                false
            }
        };
        if !kept {
            self.decode(prefix, 0, false)?;
        }
        self.cached_prefix = prefix.to_vec();
        Ok(())
    }

    /// Generate a deterministic completion for `prompt`, stopping early on EOG tokens or any
    /// string in `stop_sequences`.
    ///
    /// The first `fixed_prefix_bytes` bytes of `prompt` (instructions and examples) stay in KV
    /// memory between calls, because re-reading them is most of the work for a short phrase. The
    /// prompt is always decoded in the same two parts, so the output depends only on `prompt` and
    /// never on earlier calls.
    pub fn complete(
        &mut self,
        prompt: &str,
        fixed_prefix_bytes: usize,
        max_tokens: u32,
        stop_sequences: &[&str],
    ) -> Result<String, HostError> {
        let tokens = self.tokenize(prompt)?;
        let n_prefix = match prompt.get(..fixed_prefix_bytes) {
            Some(prefix) if !prefix.is_empty() => {
                // The last prefix token can merge with the text after it (`>` + `i` = `>i`), which
                // would move the boundary from phrase to phrase, so stop a few tokens earlier.
                let mut fixed = self.tokenize(prefix)?;
                fixed.truncate(fixed.len().saturating_sub(PREFIX_BOUNDARY_TOKENS));
                shared_prefix_len(&fixed, &tokens)
            }
            _ => 0,
        };
        let (prefix, rest) = tokens.split_at(n_prefix);

        // SAFETY: Valid `sampler`.
        unsafe { (self.syms.llama_sampler_reset)(self.sampler) };
        self.load_prefix(prefix)?;
        self.decode(rest, n_prefix, true)?;
        let first_pos = tokens.len() as LlamaPos;

        // Autoregressive decode loop until EOG, stop sequence, or `max_tokens`.
        let budget = max_tokens
            .min(self.n_ctx.saturating_sub(first_pos as u32 + 4))
            .max(1);
        let mut out_bytes: Vec<u8> = Vec::with_capacity((budget as usize) * 5);
        let mut piece_buf = [0u8; 256];

        for cur_pos in (first_pos..).take(budget as usize) {
            // SAFETY: Sampling from last computed logits in `ctx`.
            let next_tok = unsafe { (self.syms.llama_sampler_sample)(self.sampler, self.ctx, -1) };
            // SAFETY: Checking end-of-generation marker (`EOS`, `EOT`, `<|im_end|>`).
            if unsafe { (self.syms.llama_vocab_is_eog)(self.vocab, next_tok) } {
                break;
            }

            // SAFETY: Converting token ID into raw UTF-8 piece bytes.
            let n = unsafe {
                (self.syms.llama_token_to_piece)(
                    self.vocab,
                    next_tok,
                    piece_buf.as_mut_ptr().cast::<c_char>(),
                    piece_buf.len() as i32,
                    0,
                    false,
                )
            };
            if n > 0 {
                let slice_len = (n as usize).min(piece_buf.len());
                out_bytes.extend_from_slice(&piece_buf[..slice_len]);
                // Check stop sequences cleanly on UTF-8 text.
                let cur_str = String::from_utf8_lossy(&out_bytes);
                if let Some(cut_at) = stop_sequences
                    .iter()
                    .filter_map(|stop| cur_str.find(stop))
                    .min()
                {
                    return Ok(cur_str[..cut_at].to_owned());
                }
            }

            // Feed next token into KV cache.
            // SAFETY: Valid `batch` and `ctx`.
            unsafe {
                (self.syms.llama_batch_ext_clear)(self.batch);
                let idx = (self.syms.llama_batch_ext_add_token)(self.batch, 0, next_tok);
                let pos = cur_pos;
                (self.syms.llama_batch_ext_set_pos)(self.batch, idx, &pos);
                (self.syms.llama_batch_ext_set_output_logits)(self.batch, idx, true);
                let rc = (self.syms.llama_process)(self.ctx, LLAMA_PROCESS_TYPE_DECODE, self.batch);
                if rc != 0 {
                    return Err(HostError::InferenceFailed(rc));
                }
            }
        }

        // Prevent unused `null` import warning on strict lints.
        let _ = null::<u8>();
        Ok(String::from_utf8_lossy(&out_bytes).into_owned())
    }
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;
    use std::mem::{align_of, size_of};

    #[test]
    fn abi_struct_layouts_match_llama_h() {
        assert_eq!(size_of::<LlamaModelParams>(), 80);
        assert_eq!(size_of::<LlamaContextParams>(), 176);
        assert_eq!(size_of::<LlamaSamplerChainParams>(), 1);
        assert_eq!(align_of::<LlamaModelParams>(), align_of::<*const c_void>());
        assert_eq!(
            align_of::<LlamaContextParams>(),
            align_of::<*const c_void>()
        );
    }

    #[test]
    fn error_log_keeps_errors_and_their_continuations_only() {
        let send = |level: c_int, text: &str| {
            let c = CString::new(text).unwrap();
            // SAFETY: Valid NUL-terminated string.
            unsafe { llama_error_log(level, c.as_ptr(), null_mut()) };
        };
        send(2, "info chatter\n");
        send(GGML_LOG_LEVEL_CONT, "more chatter\n");
        send(GGML_LOG_LEVEL_ERROR, "bad ");
        send(GGML_LOG_LEVEL_CONT, "tensor\n");
        assert_eq!(take_llama_errors("load failed"), "load failed: bad tensor");
        assert_eq!(take_llama_errors("load failed"), "load failed");
    }

    #[test]
    fn shared_prefix_always_leaves_a_token_to_decode() {
        assert_eq!(shared_prefix_len(&[], &[1, 2, 3]), 0);
        assert_eq!(shared_prefix_len(&[1, 2, 9], &[1, 2, 3]), 2);
        assert_eq!(shared_prefix_len(&[1, 2, 3], &[1, 2, 3]), 2);
        assert_eq!(shared_prefix_len(&[7], &[1]), 0);
    }

    /// Optional live real-weight smoke test using local `libllama.so` + Qwen3 GGUF models
    /// when `EQHO_LIVE_LLM_BENCH=1` is set in the environment.
    #[test]
    fn live_qwen3_proofread_bench_if_enabled() {
        if std::env::var("EQHO_LIVE_LLM_BENCH").as_deref() != Ok("1") {
            return;
        }
        let lib_dir = Path::new("/home/devmvt39/.cache/eqho-llm-bench/lib");
        let models = [
            ("qwen3-1.7b", "/home/devmvt39/.cache/eqho-llm-bench/models/Qwen3-1.7B-Q4_K_M.gguf"),
            ("qwen2.5-1.5b", "/home/devmvt39/.cache/eqho-llm-bench/models/qwen2.5-1.5b-instruct-q4_k_m.gguf"),
        ];
        let cases = [
            (
                "en",
                "light",
                "I'm trying to figure out the textbook blur is working good, not textbook, text box, and the AI mates piece is weird.",
            ),
            (
                "en",
                "light",
                "Let's ship the release on Wednesday, wait no actually Thursday morning at ten.",
            ),
            (
                "en",
                "light",
                "What time is the design review tomorrow?",
            ),
            (
                "en",
                "clear",
                "So basically I was thinking like maybe we should um add a local model that kind of cleans up when I ramble and say the wrong word and fix it right after without making me sound like a robot.",
            ),
            (
                "bg",
                "light",
                "Утре ще се видим в пет часа, всъщност не, в шест часа пред офиса.",
            ),
        ];

        for (model_key, model_file) in models {
            let model_path = Path::new(model_file);
            if !model_path.is_file() {
                continue;
            }
            let t0 = std::time::Instant::now();
            let mut eng = LlamaEngine::load(lib_dir, model_path, false, 6, 1536)
                .expect("load llama engine");
            eprintln!(
                "\n=== LOADED {model_key} (llama {}) in {:.2}s ===",
                eng.version(),
                t0.elapsed().as_secs_f32()
            );
            for (lang, mode, raw) in cases {
                let prompt = eqho_core::proofread::build_proofread_prompt(
                    raw,
                    mode,
                    lang,
                    "Eqho, Slint, Phosphor",
                    model_key,
                );
                let ts = std::time::Instant::now();
                let out = eng
                    .complete(
                        &prompt,
                        eqho_core::proofread::fixed_prompt_prefix_len(&prompt),
                        192,
                        eqho_core::proofread::PROOFREAD_STOP_SEQUENCES,
                    )
                    .expect("complete");
                let ms = ts.elapsed().as_millis();
                let sanitized = eqho_core::proofread::sanitize_proofread_output(raw, &out);
                eprintln!("[{model_key} | {lang} | {mode} | {ms}ms]\n  IN : {raw}\n  RAW: {out}\n  OUT: {sanitized:?}");
                if model_key == "qwen3-1.7b" {
                    assert!(
                        sanitized.is_some(),
                        "qwen3-1.7b sanitizer should accept clean proofread output for {lang}/{mode}"
                    );
                } else if lang == "en" {
                    assert!(
                        sanitized.is_some(),
                        "{model_key} sanitizer should accept English proofread output for {mode}"
                    );
                }
            }
        }
    }
}
