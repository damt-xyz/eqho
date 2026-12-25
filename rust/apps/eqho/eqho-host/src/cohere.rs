//! Cohere Transcribe 2.0 through `transcribe.cpp 0.6.0` (C ABI via `libloading`), on the graphics card.
//!
//! The model writes down words when it hears only a hum or one second of silence, and it can come back
//! empty when a long silence follows the speech. So the speech detector cuts the quiet parts off first.
//!
//! The library has its own `ggml` files with the same names as those of `whisper.cpp`, so they stay in
//! a folder of their own (`<dlls>/transcribe`). They never meet: every model load starts a new process.

use std::ffi::{CString, c_char, c_int, c_void};
use std::path::{Path, PathBuf};

use eqho_core::modelstore::{COHERE_GGUF_FILE, is_cohere_language};
use eqho_tiny::SpeechDetector;
use libloading::Library;

use crate::error::HostError;
use crate::protocol::HostSegment;
use crate::whisper_ffi::{cstr_to_string, load_sym};

/// How the engine is called in `Ready` and in the diagnostics.
pub const BACKEND_NAME: &str = "transcribe.cpp";
/// Folder of the library inside Eqho's folder with libraries.
const LIBRARY_DIR: &str = "transcribe";

const OK: c_int = 0;
/// The text is there, but the model stopped early (too long, or it began to repeat itself).
const OUTPUT_TRUNCATED: c_int = 18;
const OUTPUT_REPETITION: c_int = 19;

const BACKEND_AUTO: c_int = 0;
const BACKEND_CPU: c_int = 1;
const BACKEND_METAL: c_int = 2;
const BACKEND_VULKAN: c_int = 3;
const TIMESTAMPS_NONE: c_int = 0;

#[repr(C)]
struct Model {
    _private: [u8; 0],
}

#[repr(C)]
struct Session {
    _private: [u8; 0],
}

/// `transcribe_model_load_params`
#[repr(C)]
struct LoadParams {
    struct_size: u64,
    backend: c_int,
    device: *const c_void,
    no_mmap: bool,
    metadata_only: bool,
}

/// `transcribe_session_params`
#[repr(C)]
struct SessionParams {
    struct_size: u64,
    n_threads: c_int,
    kv_type: c_int,
    n_ctx: i32,
}

/// `transcribe_run_params`
#[repr(C)]
struct RunParams {
    struct_size: u64,
    task: c_int,
    timestamps: c_int,
    pnc: c_int,
    itn: c_int,
    diarize: c_int,
    language: *const c_char,
    target_language: *const c_char,
    keep_special_tags: bool,
    family: *const c_void,
    spec_k_drafts: i32,
    vocabulary: *const *const c_char,
    n_vocabulary: i32,
    prompt: *const c_char,
    prefix: *const c_char,
    transcript_style: c_int,
}

/// The library's numbers for the three structs above, to compare their sizes.
const ABI_STRUCTS: [(c_int, usize); 3] = [
    (0, size_of::<LoadParams>()),
    (1, size_of::<SessionParams>()),
    (2, size_of::<RunParams>()),
];

struct Api {
    version: unsafe extern "C" fn() -> *const c_char,
    status_string: unsafe extern "C" fn(c_int) -> *const c_char,
    model_load_params_init: unsafe extern "C" fn(*mut LoadParams),
    session_params_init: unsafe extern "C" fn(*mut SessionParams),
    run_params_init: unsafe extern "C" fn(*mut RunParams),
    model_load_file:
        unsafe extern "C" fn(*const c_char, *const LoadParams, *mut *mut Model) -> c_int,
    model_free: unsafe extern "C" fn(*mut Model),
    model_backend: unsafe extern "C" fn(*const Model) -> *const c_char,
    session_init:
        unsafe extern "C" fn(*mut Model, *const SessionParams, *mut *mut Session) -> c_int,
    session_free: unsafe extern "C" fn(*mut Session),
    run: unsafe extern "C" fn(*mut Session, *const f32, c_int, *const RunParams) -> c_int,
    full_text: unsafe extern "C" fn(*const Session) -> *const c_char,
    _lib: Library,
}

impl Api {
    fn load(dir: &Path) -> Result<Self, HostError> {
        let dir = std::fs::canonicalize(dir).unwrap_or_else(|_| dir.to_path_buf());
        let path = dir.join(LIBRARY_FILE);
        let lib = open_library(&path).map_err(|source| HostError::LoadLibrary {
            path: path.display().to_string(),
            source,
        })?;

        // SAFETY: names and signatures are those of `transcribe.h` 0.6.0. The struct sizes are compared
        // before any struct is passed.
        let api = unsafe {
            let struct_size: unsafe extern "C" fn(c_int) -> usize =
                load_sym(&lib, "transcribe_abi_struct_size")?;
            if let Some((id, ours)) = ABI_STRUCTS.iter().find(|(id, n)| struct_size(*id) != *n) {
                return Err(HostError::InitModelFailed(format!(
                    "this transcribe.cpp does not fit to Eqho (struct {id}: {ours} bytes expected)"
                )));
            }
            Self {
                version: load_sym(&lib, "transcribe_version")?,
                status_string: load_sym(&lib, "transcribe_status_string")?,
                model_load_params_init: load_sym(&lib, "transcribe_model_load_params_init")?,
                session_params_init: load_sym(&lib, "transcribe_session_params_init")?,
                run_params_init: load_sym(&lib, "transcribe_run_params_init")?,
                model_load_file: load_sym(&lib, "transcribe_model_load_file")?,
                model_free: load_sym(&lib, "transcribe_model_free")?,
                model_backend: load_sym(&lib, "transcribe_model_backend")?,
                session_init: load_sym(&lib, "transcribe_session_init")?,
                session_free: load_sym(&lib, "transcribe_session_free")?,
                run: load_sym(&lib, "transcribe_run")?,
                full_text: load_sym(&lib, "transcribe_full_text")?,
                _lib: lib,
            }
        };
        // SAFETY: as above. No log callback means: write nothing to stderr. The folder is scanned once
        // for the processor and graphics card modules; without any the model load reports it.
        unsafe {
            let log_set: unsafe extern "C" fn(*const c_void, *mut c_void) =
                load_sym(&api._lib, "transcribe_log_set")?;
            let init_backends: unsafe extern "C" fn(*const c_char) -> c_int =
                load_sym(&api._lib, "transcribe_init_backends")?;
            log_set(std::ptr::null(), std::ptr::null_mut());
            let status = init_backends(c_path(&dir)?.as_ptr());
            api.check(status)?;
        }
        Ok(api)
    }

    fn check(&self, status: c_int) -> Result<(), HostError> {
        if status == OK {
            return Ok(());
        }
        // SAFETY: returns a static text for every number.
        let text = cstr_to_string(unsafe { (self.status_string)(status) });
        Err(HostError::TranscribeFailed(format!("{text} ({status})")))
    }
}

#[cfg(windows)]
const LIBRARY_FILE: &str = "transcribe.dll";
#[cfg(target_os = "macos")]
const LIBRARY_FILE: &str = "libtranscribe.dylib";
#[cfg(all(unix, not(target_os = "macos")))]
const LIBRARY_FILE: &str = "libtranscribe.so";

/// The folder with the library: next to the other libraries, or `EQHO_TRANSCRIBE_DLL_DIR`.
pub fn library_dir(dll_dir: &Path, onnx_dll_dir: &Path) -> PathBuf {
    if let Some(dir) = std::env::var_os("EQHO_TRANSCRIBE_DLL_DIR").filter(|d| !d.is_empty()) {
        return PathBuf::from(dir);
    }
    let first = dll_dir.join(LIBRARY_DIR);
    let next_to_onnx = onnx_dll_dir.parent().map(|p| p.join(LIBRARY_DIR));
    match next_to_onnx {
        Some(dir) if !first.join(LIBRARY_FILE).is_file() && dir.join(LIBRARY_FILE).is_file() => dir,
        _ => first,
    }
}

/// Open the library so that Windows takes its `ggml` files from its own folder. The normal search looks
/// next to `Eqho.exe` first, and there it finds the files of `whisper.cpp` with the same names.
#[cfg(windows)]
fn open_library(path: &Path) -> Result<Library, libloading::Error> {
    use libloading::os::windows::{
        LOAD_LIBRARY_SEARCH_DLL_LOAD_DIR, LOAD_LIBRARY_SEARCH_SYSTEM32, Library as WindowsLibrary,
    };
    // SAFETY: the library from Eqho's own folder.
    unsafe {
        WindowsLibrary::load_with_flags(
            plain_path(path),
            LOAD_LIBRARY_SEARCH_DLL_LOAD_DIR | LOAD_LIBRARY_SEARCH_SYSTEM32,
        )
    }
    .map(Library::from)
}

/// Open the library. It finds its neighbors through its own `RUNPATH`.
#[cfg(not(windows))]
fn open_library(path: &Path) -> Result<Library, libloading::Error> {
    // SAFETY: the library from Eqho's own folder.
    unsafe { Library::new(path) }
}

/// Windows writes `\\?\C:\...` after `canonicalize`, which neither the loader nor the library needs.
fn plain_path(path: &Path) -> String {
    let text = path.to_string_lossy();
    text.strip_prefix(r"\\?\").unwrap_or(&text).to_owned()
}

fn c_path(path: &Path) -> Result<CString, HostError> {
    Ok(CString::new(plain_path(path))?)
}

/// For the speech process with this engine. NVIDIA's driver needs very long to prepare programs that use
/// cooperative matrices of the second kind: with them, the first start took 39 s and the first sentence
/// 13 s more (RTX 3060 Laptop). Without them it is 15 s and 0.3 s, and every later sentence is as fast as
/// before. It has to be in the environment before the process starts, because on Windows the library has
/// its own copy of it.
pub const CHILD_ENV: [(&str, &str); 1] = [("GGML_VK_DISABLE_COOPMAT2", "1")];

/// Lengths of the runs that prepare the graphics card.
const WARM_UP_SECONDS: [u32; 3] = [2, 9, 28];

/// Quiet noise.
fn hiss(seconds: u32) -> Vec<f32> {
    (0..seconds * 16_000)
        .map(|i| (i.wrapping_mul(2_654_435_761) >> 16) as f32 / 65_536.0 * 0.02 - 0.01)
        .collect()
}

/// Start option of the process that tries the library: `Eqho --probe-transcribe <folder>`.
pub const PROBE_ARG: &str = "--probe-transcribe";

/// Whether the library in `dir` works here, for the self-test (`--smoke`). `Ok` says what it found.
///
/// Only for a process of its own ([`PROBE_ARG`]): Windows would mix up its `ggml` files with those of
/// `whisper.cpp`, which have the same names.
pub fn probe(dir: &Path) -> Result<String, HostError> {
    let api = Api::load(dir)?;
    // SAFETY: names and signatures of `transcribe.h` 0.6.0.
    let (version, available) = unsafe {
        let available: unsafe extern "C" fn(c_int) -> bool =
            load_sym(&api._lib, "transcribe_backend_available")?;
        (cstr_to_string((api.version)()), available)
    };
    // SAFETY: as above; the library is still loaded.
    let has = |kind| unsafe { available(kind) };
    if !has(BACKEND_CPU) {
        return Err(HostError::InitModelFailed("no processor module found".to_owned()));
    }
    let card = if has(BACKEND_METAL) || has(BACKEND_VULKAN) { "usable" } else { "none" };
    Ok(format!("library ok: transcribe.cpp {version}, graphics card: {card}"))
}

/// The loaded model.
pub(crate) struct CohereEngine {
    // Dropped in `Drop`: session, model, and only then the library.
    session: *mut Session,
    model: *mut Model,
    api: Api,
    detector: SpeechDetector,
    on_graphics_card: bool,
}

impl Drop for CohereEngine {
    fn drop(&mut self) {
        // SAFETY: both were created by this library, are freed once, and the library is still loaded.
        unsafe {
            (self.api.session_free)(self.session);
            (self.api.model_free)(self.model);
        }
    }
}

impl CohereEngine {
    pub fn load(
        library_dir: &Path,
        model_dir: &Path,
        use_gpu: bool,
        threads: u32,
    ) -> Result<Self, HostError> {
        let failed = |e: HostError| HostError::InitModelFailed(e.to_string());
        let detector = SpeechDetector::load(&model_dir.join(eqho_tiny::VAD_FILE))
            .map_err(|e| HostError::InitModelFailed(e.to_string()))?;
        let api = Api::load(library_dir)?;
        let path = c_path(&model_dir.join(COHERE_GGUF_FILE))?;

        // SAFETY: the structs are filled by the library's own init functions (sizes compared in
        // `Api::load`), the path lives until the call returns, and the model outlives the session.
        let (model, session) = unsafe {
            let mut load = std::mem::zeroed::<LoadParams>();
            (api.model_load_params_init)(&raw mut load);
            load.backend = if use_gpu { BACKEND_AUTO } else { BACKEND_CPU };
            let mut model = std::ptr::null_mut();
            api.check((api.model_load_file)(path.as_ptr(), &raw const load, &raw mut model))
                .map_err(failed)?;

            let mut params = std::mem::zeroed::<SessionParams>();
            (api.session_params_init)(&raw mut params);
            params.n_threads = threads.min(64) as c_int;
            let mut session = std::ptr::null_mut();
            if let Err(e) =
                api.check((api.session_init)(model, &raw const params, &raw mut session))
            {
                (api.model_free)(model);
                return Err(failed(e));
            }
            (model, session)
        };
        // SAFETY: `model` is loaded; the text belongs to it.
        let backend = cstr_to_string(unsafe { (api.model_backend)(model) }).to_ascii_lowercase();
        Ok(Self {
            session,
            model,
            api,
            detector,
            on_graphics_card: !backend.is_empty() && !backend.starts_with("cpu"),
        })
    }

    pub fn version(&self) -> String {
        // SAFETY: returns a static text.
        cstr_to_string(unsafe { (self.api.version)() })
    }

    /// Where the model really runs: without a usable graphics card it falls back to the processor.
    pub fn device(&self) -> &'static str {
        if self.on_graphics_card { "gpu" } else { "cpu" }
    }

    /// The graphics card prepares its programs at the first use. The driver keeps them, so this takes
    /// about 12 seconds once and then below one second. Better now than after the first dictation.
    /// `on_step` runs before every step, as a sign of life. Failures show up in the first dictation as
    /// well, so they are ignored here.
    pub fn warm_up(&mut self, mut on_step: impl FnMut()) {
        if !self.on_graphics_card {
            return;
        }
        for seconds in WARM_UP_SECONDS {
            on_step();
            let _ = self.run(&hiss(seconds), "en");
        }
    }

    pub fn transcribe(
        &mut self,
        audio: &[f32],
        language: &str,
    ) -> Result<Vec<HostSegment>, HostError> {
        let speech = self.detector.without_long_pauses(audio);
        if speech.is_empty() {
            return Ok(Vec::new());
        }
        let text = self.run(&speech, language)?;
        if text.is_empty() {
            return Ok(Vec::new());
        }
        Ok(vec![HostSegment {
            text,
            no_speech_prob: 0.0,
            avg_logprob: 0.0,
        }])
    }

    fn run(&mut self, audio: &[f32], language: &str) -> Result<String, HostError> {
        let code = language.trim().to_ascii_lowercase();
        let known = is_cohere_language(&code);
        if !known && !matches!(code.as_str(), "" | "auto") {
            return Err(HostError::TranscribeFailed(format!(
                "this model does not know \"{code}\""
            )));
        }
        let samples =
            c_int::try_from(audio.len()).map_err(|_| HostError::AudioTooLarge(audio.len()))?;
        let code = CString::new(code)?;
        // SAFETY: the params are filled by the library, `audio` and `code` live until the call returns,
        // and the text is copied before the next run replaces it.
        unsafe {
            let mut params = std::mem::zeroed::<RunParams>();
            (self.api.run_params_init)(&raw mut params);
            params.timestamps = TIMESTAMPS_NONE;
            if known {
                params.language = code.as_ptr();
            }
            let status = (self.api.run)(self.session, audio.as_ptr(), samples, &raw const params);
            if !matches!(status, OUTPUT_TRUNCATED | OUTPUT_REPETITION) {
                self.api.check(status)?;
            }
            Ok(cstr_to_string((self.api.full_text)(self.session)).trim().to_owned())
        }
    }
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    #[test]
    fn structs_have_the_sizes_of_transcribe_h() {
        assert_eq!(ABI_STRUCTS, [(0, 32), (1, 24), (2, 112)]);
    }

    /// Real recordings with the real model: `EQHO_TRANSCRIBE_DLL_DIR=<folder> EQHO_COHERE=<model folder>
    /// EQHO_WAVS=<folder with en-*.wav, de-*.wav, ...> cargo test -p eqho-host -- --ignored cohere
    /// --nocapture`. With `EQHO_COHERE_CPU=1` on the processor.
    #[test]
    #[ignore = "needs the model, the library and recordings"]
    fn real_recordings() {
        let folder = |name: &str| PathBuf::from(std::env::var(name).unwrap());
        let gpu = std::env::var_os("EQHO_COHERE_CPU").is_none();
        let start = std::time::Instant::now();
        let mut engine =
            CohereEngine::load(&library_dir(Path::new(""), Path::new("")), &folder("EQHO_COHERE"), gpu, 4)
                .unwrap();
        let loaded = start.elapsed();
        // `EQHO_HISS=2,9,28`: what every single run costs, instead of the warm-up.
        if let Ok(list) = std::env::var("EQHO_HISS") {
            for seconds in list.split(',').filter_map(|s| s.parse().ok()) {
                let start = std::time::Instant::now();
                let text = engine.run(&hiss(seconds), "en").unwrap();
                println!("hiss {seconds} s: {:.2?} {text:?}", start.elapsed());
            }
        } else {
            engine.warm_up(|| {});
        }
        println!(
            "{} {} loaded in {loaded:.1?}, ready after {:.1?}",
            engine.version(),
            engine.device(),
            start.elapsed()
        );
        let mut files: Vec<PathBuf> = std::fs::read_dir(folder("EQHO_WAVS"))
            .unwrap()
            .map(|e| e.unwrap().path())
            .filter(|p| p.extension().is_some_and(|e| e == "wav"))
            .collect();
        files.sort();
        for file in files {
            let name = file.file_stem().unwrap().to_string_lossy().into_owned();
            let bytes = std::fs::read(&file).unwrap();
            let audio: Vec<f32> = bytes[44..]
                .as_chunks::<2>()
                .0
                .iter()
                .map(|b| f32::from(i16::from_le_bytes(*b)) / 32768.0)
                .collect();
            let start = std::time::Instant::now();
            let kept = engine.detector.without_long_pauses(&audio).len() as f32 / 16_000.0;
            let text = engine.transcribe(&audio, &name[..2]).unwrap();
            let text = text.first().map_or("", |s| s.text.as_str());
            let all = audio.len() as f32 / 16_000.0;
            println!("{name}\t{all:.1}\t{kept:.1}\t{:.2}\t{text}", start.elapsed().as_secs_f32());
        }
    }

    #[test]
    fn a_missing_library_is_an_error() {
        let dir = std::env::temp_dir().join("eqho-no-transcribe-here");
        assert!(matches!(Api::load(&dir), Err(HostError::LoadLibrary { .. })));
        assert!(library_dir(&dir, &dir.join("onnx")).ends_with(LIBRARY_DIR));
    }
}
