//! Out-of-process `whisper.cpp 1.8.4` speech host & `llama.cpp` proofreading host.
#![deny(clippy::unwrap_used, clippy::expect_used)]

pub mod client;
pub mod downloader;
pub mod error;
mod ggml_devices;
pub mod llama_ffi;
pub mod proofread_client;
pub mod proofread_protocol;
pub mod proofread_worker;
pub mod protocol;
pub mod sherpa_ffi;
pub mod whisper_ffi;
pub mod worker;

pub use client::{ModelHost, ModelHostConfig, ModelInfo};
pub use error::{HostError, ModelHostError};
pub use proofread_client::{ProofreadHost, ProofreadHostConfig, ProofreadHostInfo};
pub use proofread_protocol::{ProofreadRequest, ProofreadResponse};
pub use proofread_worker::run_proofread_child_stdio_loop;
pub use protocol::{HostRequest, HostResponse, HostSegment};
pub use worker::run_child_stdio_loop;

/// Lower scheduling priority of isolated ML child workers so heavy CPU inference never starves
/// the OS compositor, audio capture thread, or Eqho's 60fps overlay animation.
pub(crate) fn lower_worker_priority() {
    #[cfg(unix)]
    {
        const PRIO_PROCESS: std::ffi::c_int = 0;
        unsafe extern "C" {
            fn setpriority(which: std::ffi::c_int, who: u32, prio: std::ffi::c_int)
            -> std::ffi::c_int;
        }
        // SAFETY: `setpriority(PRIO_PROCESS, 0, 5)` is a thread-safe POSIX syscall affecting
        // only this isolated child process; failures (e.g. restricted sandbox) are harmlessly ignored.
        let _ = unsafe { setpriority(PRIO_PROCESS, 0, 5) };
    }
    #[cfg(windows)]
    {
        use windows::Win32::System::Threading::{
            BELOW_NORMAL_PRIORITY_CLASS, GetCurrentProcess, SetPriorityClass,
        };
        // SAFETY: `GetCurrentProcess()` returns a valid pseudo-handle for this child process.
        unsafe {
            let _ = SetPriorityClass(GetCurrentProcess(), BELOW_NORMAL_PRIORITY_CLASS);
        }
    }
}
