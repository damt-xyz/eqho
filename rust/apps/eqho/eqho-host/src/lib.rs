//! Out-of-process `whisper.cpp 1.8.4` speech host & `llama.cpp` proofreading host.
#![deny(clippy::unwrap_used, clippy::expect_used)]

pub mod client;
pub mod downloader;
pub mod error;
pub mod llama_ffi;
pub mod proofread_client;
pub mod proofread_protocol;
pub mod proofread_worker;
pub mod protocol;
pub mod whisper_ffi;
pub mod worker;

pub use client::{ModelHost, ModelHostConfig, ModelInfo};
pub use error::{HostError, ModelHostError};
pub use proofread_client::{ProofreadHost, ProofreadHostConfig, ProofreadHostInfo};
pub use proofread_protocol::{ProofreadRequest, ProofreadResponse};
pub use proofread_worker::run_proofread_child_stdio_loop;
pub use protocol::{HostRequest, HostResponse, HostSegment};
pub use worker::run_child_stdio_loop;
