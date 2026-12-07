//! Dynamic `llama.cpp` (`b12894`) C ABI bindings via `libloading`.
//!
//! Struct layouts and function signatures match `rust/vendor/llama-b12894/llama.h` verbatim.
//! `llama.dll` / `libllama.so` / `libllama.dylib` and its matching `ggml` backends are loaded
//! from an isolated `llm/` directory so they never collide with `whisper.cpp`'s `ggml` runtime.

use std::ffi::{CStr, CString, c_char, c_int, c_void};
use std::fmt;
use std::path::Path;
use std::ptr::{null, null_mut};

use libloading::{Library, Symbol};

use crate::error::HostError;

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

unsafe extern "C" fn silent_llama_log(_level: c_int, _text: *const c_char, _user_data: *mut c_void) {}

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

fn load_ggml_dynamic_backends(dll_dir: &Path) -> Option<Library> {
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
    fn load(dll_dir: &Path) -> Result<Self, HostError> {
        #[cfg(windows)]
        add_windows_dll_dir(dll_dir);

        let omp_lib = preload_omp_runtime(dll_dir);
        let ggml_base_lib = preload_ggml_base(dll_dir);
        let ggml_lib = load_ggml_dynamic_backends(dll_dir);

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
            return Err(HostError::InitModelFailed(format!(
                "llama runtime library not found at {}",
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

/// Owned `llama.cpp` model + context + reusable batch & deterministic proofreading sampler.
pub struct LlamaEngine {
    syms: LlamaSymbols,
    model: *mut LlamaModel,
    ctx: *mut LlamaContext,
    vocab: *const LlamaVocab,
    batch: *mut LlamaBatchExt,
    sampler: *mut LlamaSampler,
    version: String,
    n_ctx: u32,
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
        let syms = LlamaSymbols::load(llm_dll_dir)?;

        // Silence all llama.cpp stdout/stderr logging so IPC stdout stays 100% pure JSON.
        // SAFETY: Valid C callback with null user_data.
        unsafe {
            (syms.llama_log_set)(Some(silent_llama_log), null_mut());
            (syms.llama_backend_init)();
        }

        let version = {
            // SAFETY: `llama_version` returns a static null-terminated UTF-8 string.
            let ptr = unsafe { (syms.llama_version)() };
            if ptr.is_null() {
                "llama.cpp".to_owned()
            } else {
                // SAFETY: Valid static C string.
                unsafe { CStr::from_ptr(ptr) }.to_string_lossy().into_owned()
            }
        };

        let model_str = strip_verbatim_prefix(&model_path.to_string_lossy());
        let c_model = CString::new(model_str.as_bytes())?;

        // SAFETY: Obtaining default params from `libllama`, setting GPU offload layers, loading GGUF.
        let model = unsafe {
            let mut mparams = (syms.llama_model_default_params)();
            mparams.n_gpu_layers = if use_gpu { -1 } else { 0 };
            (syms.llama_model_load_from_file)(c_model.as_ptr(), mparams)
        };
        if model.is_null() {
            return Err(HostError::InitModelFailed(format!(
                "llama_model_load_from_file failed for {}",
                model_path.display()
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
            cparams.offload_kqv = use_gpu;
            (syms.llama_init_from_model)(model, cparams)
        };
        if ctx.is_null() {
            // SAFETY: Cleaning up `model` on context allocation failure.
            unsafe { (syms.llama_model_free)(model) };
            return Err(HostError::InitModelFailed(
                "llama_init_from_model failed (out of memory)".into(),
            ));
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
            return Err(HostError::InitModelFailed(
                "failed to initialize llama.cpp vocab/batch/sampler".into(),
            ));
        }

        Ok(Self {
            syms,
            model,
            ctx,
            vocab,
            batch,
            sampler,
            version,
            n_ctx: ctx_size,
        })
    }

    #[must_use]
    pub fn version(&self) -> &str {
        &self.version
    }

    /// Generate a deterministic completion for `prompt`, stopping early on EOG tokens or any
    /// string in `stop_sequences`.
    pub fn complete(
        &mut self,
        prompt: &str,
        max_tokens: u32,
        stop_sequences: &[&str],
    ) -> Result<String, HostError> {
        let prompt_bytes = prompt.as_bytes();
        let prompt_len_i32 = i32::try_from(prompt_bytes.len())
            .map_err(|_| HostError::InvalidFrame("prompt exceeds i32 length".into()))?;

        // 1. Tokenize prompt (two-pass sizing via negative return value).
        // SAFETY: Passing valid `vocab` and `prompt_bytes`.
        let needed = unsafe {
            (self.syms.llama_tokenize)(
                self.vocab,
                prompt_bytes.as_ptr().cast::<c_char>(),
                prompt_len_i32,
                null_mut(),
                0,
                true,
                true,
            )
        };
        let n_prompt = if needed < 0 {
            (-needed) as usize
        } else {
            needed as usize
        };
        if n_prompt == 0 || n_prompt + 16 >= self.n_ctx as usize {
            return Err(HostError::InvalidFrame(format!(
                "prompt token count ({n_prompt}) exceeds context limit ({})",
                self.n_ctx
            )));
        }

        let mut tokens = vec![0 as LlamaToken; n_prompt];
        // SAFETY: `tokens` has exact capacity `n_prompt`.
        let written = unsafe {
            (self.syms.llama_tokenize)(
                self.vocab,
                prompt_bytes.as_ptr().cast::<c_char>(),
                prompt_len_i32,
                tokens.as_mut_ptr(),
                n_prompt as i32,
                true,
                true,
            )
        };
        if written <= 0 {
            return Err(HostError::InferenceFailed(written));
        }
        tokens.truncate(written as usize);

        // 2. Clear KV memory & reset sampler for a fresh stateless dictation cleanup.
        // SAFETY: Valid `ctx` and `sampler`.
        unsafe {
            let mem = (self.syms.llama_get_memory)(self.ctx);
            if !mem.is_null() {
                (self.syms.llama_memory_clear)(mem, true);
            }
            (self.syms.llama_sampler_reset)(self.sampler);
        }

        // 3. Prefill prompt tokens in chunks <= 512.
        let mut cur_pos: LlamaPos = 0;
        let total_prompt = tokens.len();
        for chunk in tokens.chunks(512) {
            // SAFETY: Valid `batch` and `ctx`.
            unsafe {
                (self.syms.llama_batch_ext_clear)(self.batch);
                for &tok in chunk {
                    let idx = (self.syms.llama_batch_ext_add_token)(self.batch, 0, tok);
                    if idx < 0 {
                        return Err(HostError::InferenceFailed(idx));
                    }
                    let pos = cur_pos;
                    (self.syms.llama_batch_ext_set_pos)(self.batch, idx, &pos);
                    let is_last = (cur_pos as usize + 1) == total_prompt;
                    (self.syms.llama_batch_ext_set_output_logits)(self.batch, idx, is_last);
                    cur_pos += 1;
                }
                let rc = (self.syms.llama_process)(self.ctx, LLAMA_PROCESS_TYPE_DECODE, self.batch);
                if rc != 0 {
                    return Err(HostError::InferenceFailed(rc));
                }
            }
        }

        // 4. Autoregressive decode loop until EOG, stop sequence, or `max_tokens`.
        let budget = max_tokens
            .min(self.n_ctx.saturating_sub(cur_pos as u32 + 4))
            .max(1);
        let mut out_bytes: Vec<u8> = Vec::with_capacity((budget as usize) * 5);
        let mut piece_buf = [0u8; 256];

        for _ in 0..budget {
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
                cur_pos += 1;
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
    fn abi_struct_layouts_are_non_zero_and_aligned() {
        assert!(size_of::<LlamaModelParams>() >= 64);
        assert!(size_of::<LlamaContextParams>() >= 128);
        assert_eq!(size_of::<LlamaSamplerChainParams>(), 1);
        assert_eq!(align_of::<LlamaModelParams>(), align_of::<*const c_void>());
        assert_eq!(
            align_of::<LlamaContextParams>(),
            align_of::<*const c_void>()
        );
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
                    .complete(&prompt, 192, eqho_core::proofread::PROOFREAD_STOP_SEQUENCES)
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
