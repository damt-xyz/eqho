//! Framed JSONL stdin/stdout IPC protocol for `Eqho.exe --proofread-host`.

use std::io::{BufRead, Write};

use serde::{Deserialize, Serialize};

use crate::error::HostError;

fn default_true() -> bool {
    true
}

/// Request sent from the parent Eqho process to the isolated proofreading LLM child process.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum ProofreadRequest {
    Load {
        model_key: String,
        model_dir: String,
        llm_dll_dir: String,
        use_gpu: bool,
        threads: u32,
    },
    /// Check that the llama.cpp runtime loads and opens files, without real model weights.
    Probe {
        llm_dll_dir: String,
    },
    Proofread {
        text: String,
        mode: String,
        language: String,
        custom_vocab: String,
        #[serde(default = "default_true")]
        keep_tone: bool,
        #[serde(default = "default_true")]
        trim_fillers: bool,
        #[serde(default = "default_true")]
        fix_corrections: bool,
        #[serde(default)]
        custom_instructions: String,
    },
    Shutdown,
}

/// Response sent from the proofreading child process back to the parent.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum ProofreadResponse {
    Progress {
        message: String,
        fraction: Option<f32>,
    },
    Ready {
        model: String,
        device: String,
        llama_version: String,
        /// Adapter name such as `NVIDIA GeForce RTX 3060 Laptop GPU`, or `CPU`.
        #[serde(default)]
        device_name: String,
    },
    Result {
        text: String,
    },
    Error {
        message: String,
        is_oom: bool,
    },
}

pub fn write_request<W: Write>(writer: &mut W, req: &ProofreadRequest) -> Result<(), HostError> {
    serde_json::to_writer(&mut *writer, req)?;
    writer.write_all(b"\n")?;
    writer.flush()?;
    Ok(())
}

pub fn read_request<R: BufRead>(reader: &mut R) -> Result<Option<ProofreadRequest>, HostError> {
    let mut line = String::new();
    let n = reader.read_line(&mut line)?;
    if n == 0 {
        return Ok(None);
    }
    let req: ProofreadRequest = serde_json::from_str(line.trim())?;
    Ok(Some(req))
}

pub fn write_response<W: Write>(writer: &mut W, resp: &ProofreadResponse) -> Result<(), HostError> {
    serde_json::to_writer(&mut *writer, resp)?;
    writer.write_all(b"\n")?;
    writer.flush()?;
    Ok(())
}

pub fn read_response<R: BufRead>(reader: &mut R) -> Result<Option<ProofreadResponse>, HostError> {
    let mut line = String::new();
    let n = reader.read_line(&mut line)?;
    if n == 0 {
        return Ok(None);
    }
    let resp: ProofreadResponse = serde_json::from_str(line.trim())?;
    Ok(Some(resp))
}
