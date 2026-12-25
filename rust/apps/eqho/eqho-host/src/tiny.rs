//! TinyASR inside the speech process: the shared crate `eqho-tiny` with the host's types.

use std::path::Path;

use eqho_tiny::TinyEngine;

use crate::HostError;
use crate::protocol::HostSegment;

/// How the engine is called in `Ready` and in the diagnostics.
pub const BACKEND_NAME: &str = "tinyasr";
/// The version in `rust/vendor/tinyasr` (see `EQHO.md` there).
pub const VERSION: &str = "39021c5";

pub fn load(dir: &Path, threads: u32) -> Result<TinyEngine, HostError> {
    TinyEngine::load(dir, threads as usize).map_err(|e| HostError::InitModelFailed(e.to_string()))
}

pub fn transcribe(
    engine: &TinyEngine,
    audio: &[f32],
    language: &str,
    own_words: &str,
) -> Result<Vec<HostSegment>, HostError> {
    let pieces = engine
        .transcribe(audio, language, own_words)
        .map_err(|e| HostError::TranscribeFailed(e.to_string()))?;
    // One text, so that Chinese and Japanese get no spaces between sentences later.
    let text = eqho_tiny::plain_text(&pieces, language);
    if text.is_empty() {
        return Ok(Vec::new());
    }
    Ok(vec![HostSegment {
        text,
        no_speech_prob: 0.0,
        avg_logprob: 0.0,
    }])
}
