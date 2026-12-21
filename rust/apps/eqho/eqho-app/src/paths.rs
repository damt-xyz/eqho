//! Runtime DLL directory, isolated config paths, and theme polarity resolution.

use std::path::{Path, PathBuf};

use eqho_core::settings::resolve_config_dir;

/// Runtime file paths anchored at `eqho_core::settings::resolve_config_dir()`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RuntimePaths {
    pub config_dir: PathBuf,
    pub settings_path: PathBuf,
    pub history_path: PathBuf,
    pub log_dir: PathBuf,
}

/// Resolve runtime config, settings, history, and log paths.
#[must_use]
pub fn resolve_runtime_paths() -> RuntimePaths {
    let config_dir = resolve_config_dir();
    let settings_path = config_dir.join("settings.json");
    let history_path = config_dir.join("history.jsonl");
    let log_dir = config_dir.clone();
    RuntimePaths {
        config_dir,
        settings_path,
        history_path,
        log_dir,
    }
}

/// Resolve the whisper.cpp DLL directory in priority order:
/// 1. Explicit CLI `--dll-dir` override
/// 2. `EQHO_WHISPER_DLL_DIR` environment variable
/// 3. `<exe_dir>/dlls` if `whisper.dll` exists there
/// 4. `<exe_dir>` (co-located DLLs next to `Eqho.exe`)
#[must_use]
pub fn resolve_dll_dir(cli_override: Option<&Path>, exe_path: &Path) -> PathBuf {
    let env_override = std::env::var("EQHO_WHISPER_DLL_DIR").ok();
    resolve_dll_dir_with_env(cli_override, env_override.as_deref(), exe_path)
}

fn dir_has_whisper_lib(dir: &Path) -> bool {
    #[cfg(windows)]
    const NAMES: &[&str] = &["whisper.dll"];
    #[cfg(target_os = "macos")]
    const NAMES: &[&str] = &["libwhisper.dylib", "libwhisper.1.dylib"];
    #[cfg(all(unix, not(target_os = "macos")))]
    const NAMES: &[&str] = &["libwhisper.so", "libwhisper.so.1"];
    NAMES.iter().any(|n| dir.join(n).is_file())
}

#[must_use]
pub(crate) fn resolve_dll_dir_with_env(
    cli_override: Option<&Path>,
    env_override: Option<&str>,
    exe_path: &Path,
) -> PathBuf {
    if let Some(dir) = cli_override
        && !dir.as_os_str().is_empty()
    {
        return dir.to_path_buf();
    }

    if let Some(env_dir) = env_override
        && !env_dir.trim().is_empty()
    {
        return PathBuf::from(env_dir.trim());
    }

    let exe_dir = exe_path
        .parent()
        .filter(|p| !p.as_os_str().is_empty())
        .unwrap_or_else(|| Path::new("."));

    // Check standard bundle layouts across Windows, macOS (.app/Contents/Frameworks), and Linux
    // (AppImage/FHS ../lib and co-located dlls/).
    let candidates = [
        exe_dir.join("dlls"),
        exe_dir.join("lib"),
        exe_dir.join("..").join("Frameworks"),
        exe_dir.join("..").join("lib"),
    ];
    for cand in candidates {
        if dir_has_whisper_lib(&cand) {
            return cand;
        }
    }

    exe_dir.to_path_buf()
}

fn dir_has_llama_lib(dir: &Path) -> bool {
    #[cfg(windows)]
    const NAMES: &[&str] = &["llama.dll"];
    #[cfg(target_os = "macos")]
    const NAMES: &[&str] = &["libllama.dylib", "libllama.0.dylib"];
    #[cfg(all(unix, not(target_os = "macos")))]
    const NAMES: &[&str] = &["libllama.so", "libllama.so.0"];
    NAMES.iter().any(|n| dir.join(n).is_file())
}

/// Resolve the isolated `llama.cpp` shared-library directory (`<dll_dir>/llm`, `<exe_dir>/llm`,
/// or `EQHO_LLAMA_DLL_DIR`) so `llama.dll`'s `ggml*.dll` never collides with `whisper.dll`.
#[must_use]
pub fn resolve_llm_dll_dir(whisper_dll_dir: &Path, exe_path: &Path) -> PathBuf {
    let env_override = std::env::var("EQHO_LLAMA_DLL_DIR").ok();
    resolve_llm_dll_dir_with_env(whisper_dll_dir, env_override.as_deref(), exe_path)
}

#[must_use]
pub(crate) fn resolve_llm_dll_dir_with_env(
    whisper_dll_dir: &Path,
    env_override: Option<&str>,
    exe_path: &Path,
) -> PathBuf {
    if let Some(env_dir) = env_override
        && !env_dir.trim().is_empty()
    {
        return PathBuf::from(env_dir.trim());
    }

    let exe_dir = exe_path
        .parent()
        .filter(|p| !p.as_os_str().is_empty())
        .unwrap_or_else(|| Path::new("."));

    let candidates = [
        whisper_dll_dir.join("llm"),
        exe_dir.join("llm"),
        exe_dir.join("dlls").join("llm"),
        exe_dir.join("lib").join("llm"),
        exe_dir.join("..").join("Frameworks").join("llm"),
        exe_dir.join("..").join("lib").join("llm"),
        whisper_dll_dir.to_path_buf(),
    ];
    for cand in candidates {
        if dir_has_llama_lib(&cand) {
            return cand;
        }
    }

    whisper_dll_dir.join("llm")
}

fn dir_has_onnx_lib(dir: &Path) -> bool {
    #[cfg(windows)]
    const NAMES: &[&str] = &["sherpa-onnx-c-api.dll"];
    #[cfg(target_os = "macos")]
    const NAMES: &[&str] = &["libsherpa-onnx-c-api.dylib", "libsherpa-onnx-c-api.1.dylib"];
    #[cfg(all(unix, not(target_os = "macos")))]
    const NAMES: &[&str] = &["libsherpa-onnx-c-api.so", "libsherpa-onnx-c-api.1.so"];
    NAMES.iter().any(|n| dir.join(n).is_file())
}

/// Resolve the isolated `sherpa-onnx` shared-library directory (`<dll_dir>/onnx`, `<exe_dir>/onnx`,
/// or `EQHO_ONNX_DLL_DIR`) for fast CPU Parakeet TDT and Moonshine models.
#[must_use]
pub fn resolve_onnx_dll_dir(whisper_dll_dir: &Path, exe_path: &Path) -> PathBuf {
    let env_override = std::env::var("EQHO_ONNX_DLL_DIR").ok();
    resolve_onnx_dll_dir_with_env(whisper_dll_dir, env_override.as_deref(), exe_path)
}

#[must_use]
pub(crate) fn resolve_onnx_dll_dir_with_env(
    whisper_dll_dir: &Path,
    env_override: Option<&str>,
    exe_path: &Path,
) -> PathBuf {
    if let Some(env_dir) = env_override
        && !env_dir.trim().is_empty()
    {
        return PathBuf::from(env_dir.trim());
    }

    let exe_dir = exe_path
        .parent()
        .filter(|p| !p.as_os_str().is_empty())
        .unwrap_or_else(|| Path::new("."));

    let candidates = [
        whisper_dll_dir.join("onnx"),
        exe_dir.join("onnx"),
        exe_dir.join("dlls").join("onnx"),
        exe_dir.join("lib").join("onnx"),
        exe_dir.join("..").join("Frameworks").join("onnx"),
        exe_dir.join("..").join("lib").join("onnx"),
        whisper_dll_dir.to_path_buf(),
    ];
    for cand in candidates {
        if dir_has_onnx_lib(&cand) {
            return cand;
        }
    }

    whisper_dll_dir.join("onnx")
}

/// Return available free storage bytes on the volume hosting `path` (`None` if unavailable).
#[must_use]
pub fn available_disk_bytes(path: &Path) -> Option<u64> {
    #[cfg(windows)]
    {
        use std::os::windows::ffi::OsStrExt;
        use windows::Win32::Storage::FileSystem::GetDiskFreeSpaceExW;
        use windows::core::PCWSTR;

        let mut target = path.to_path_buf();
        while !target.exists() {
            if !target.pop() {
                return None;
            }
        }
        let wide: Vec<u16> = target
            .as_os_str()
            .encode_wide()
            .chain(std::iter::once(0))
            .collect();
        let mut free_avail: u64 = 0;
        // SAFETY: `wide` is a valid NUL-terminated UTF-16 path and `free_avail` is a valid out-pointer.
        let ok = unsafe {
            GetDiskFreeSpaceExW(
                PCWSTR(wide.as_ptr()),
                Some(&mut free_avail),
                None,
                None,
            )
        };
        if ok.is_ok() { Some(free_avail) } else { None }
    }
    #[cfg(not(windows))]
    {
        let _ = path;
        None
    }
}

/// Resolve whether the UI and overlay should use dark mode.
///
/// - `"light"` => `false`
/// - `"dark"` => `true`
/// - `"system"` (or unknown) => `!system_is_light.unwrap_or(false)` (defaults to dark)
#[must_use]
pub fn resolve_theme_is_dark(setting: &str, system_is_light: Option<bool>) -> bool {
    match setting.trim().to_ascii_lowercase().as_str() {
        "light" => false,
        "dark" => true,
        _ => !system_is_light.unwrap_or(false),
    }
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;
    use std::fs;
    use std::time::{SystemTime, UNIX_EPOCH};

    fn make_temp_dir(tag: &str) -> PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let dir = std::env::temp_dir().join(format!("eqho_app_paths_{tag}_{}_{nanos}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn dll_dir_priority_order() {
        #[cfg(windows)]
        const LIB_NAME: &str = "whisper.dll";
        #[cfg(target_os = "macos")]
        const LIB_NAME: &str = "libwhisper.dylib";
        #[cfg(all(unix, not(target_os = "macos")))]
        const LIB_NAME: &str = "libwhisper.so";

        let root = make_temp_dir("dll");
        let exe_path = root.join("Eqho");
        let cli_dir = root.join("cli_dlls");
        let env_dir = root.join("env_dlls");
        let sub_dlls = root.join("dlls");
        fs::create_dir_all(&sub_dlls).unwrap();
        fs::write(sub_dlls.join(LIB_NAME), b"stub").unwrap();

        // 1. CLI override wins over everything.
        assert_eq!(
            resolve_dll_dir_with_env(
                Some(&cli_dir),
                Some(env_dir.to_str().unwrap()),
                &exe_path,
            ),
            cli_dir
        );

        // 2. Env var wins over <exe_dir>/dlls and <exe_dir>.
        assert_eq!(
            resolve_dll_dir_with_env(None, Some(env_dir.to_str().unwrap()), &exe_path),
            env_dir
        );

        // 3. <exe_dir>/dlls wins when the platform whisper shared library exists there.
        assert_eq!(
            resolve_dll_dir_with_env(None, Some("   "), &exe_path),
            sub_dlls
        );

        // 4. <exe_dir> fallback when <exe_dir>/dlls/<lib> is absent.
        fs::remove_file(sub_dlls.join(LIB_NAME)).unwrap();
        assert_eq!(resolve_dll_dir_with_env(None, None, &exe_path), root);

        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn theme_resolution_handles_light_dark_and_system() {
        assert!(!resolve_theme_is_dark("light", Some(false)));
        assert!(resolve_theme_is_dark("dark", Some(true)));
        assert!(!resolve_theme_is_dark("system", Some(true)));
        assert!(resolve_theme_is_dark("system", Some(false)));
        assert!(resolve_theme_is_dark("system", None));
    }

    #[test]
    fn llm_dll_dir_prefers_env_then_isolated_llm_subdir() {
        #[cfg(windows)]
        const LIB_NAME: &str = "llama.dll";
        #[cfg(target_os = "macos")]
        const LIB_NAME: &str = "libllama.dylib";
        #[cfg(all(unix, not(target_os = "macos")))]
        const LIB_NAME: &str = "libllama.so";

        let root = make_temp_dir("llm_dll");
        let exe_path = root.join("Eqho");
        let whisper_dir = root.join("dlls");
        let llm_sub = whisper_dir.join("llm");
        fs::create_dir_all(&llm_sub).unwrap();
        fs::write(llm_sub.join(LIB_NAME), b"stub").unwrap();

        let env_dir = root.join("custom_llm");
        assert_eq!(
            resolve_llm_dll_dir_with_env(&whisper_dir, Some(env_dir.to_str().unwrap()), &exe_path),
            env_dir
        );
        assert_eq!(
            resolve_llm_dll_dir_with_env(&whisper_dir, None, &exe_path),
            llm_sub
        );

        let _ = fs::remove_dir_all(&root);
    }
}
