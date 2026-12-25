//! TinyASR for Kotlin: one loaded language pack at a time. The engine itself is the crate
//! `eqho-tiny`, which the desktop app uses too.

use std::path::Path;
use std::sync::{LazyLock, Mutex, MutexGuard, PoisonError};

use eqho_tiny::{TinyEngine, TinySegment, samples_from_i16};

use crate::MobileFfiError;

static TINY: LazyLock<Mutex<Option<TinyEngine>>> = LazyLock::new(|| Mutex::new(None));

fn lock_tiny() -> MutexGuard<'static, Option<TinyEngine>> {
    TINY.lock().unwrap_or_else(PoisonError::into_inner)
}

/// One sentence or part of it, with its place in the recording.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct TinyPiece {
    pub text: String,
    pub start_ms: u64,
    pub end_ms: u64,
}

impl From<TinySegment> for TinyPiece {
    fn from(segment: TinySegment) -> Self {
        Self {
            text: segment.text,
            start_ms: segment.start_ms,
            end_ms: segment.end_ms,
        }
    }
}

/// Open the language pack in the folder `pack_dir` and let go of the one before.
#[uniffi::export]
pub fn tiny_load(pack_dir: String, threads: u32) -> Result<(), MobileFfiError> {
    let mut engine = lock_tiny();
    *engine = None;
    let threads = usize::try_from(threads).unwrap_or(1);
    let loaded = TinyEngine::load(Path::new(&pack_dir), threads).map_err(|e| {
        MobileFfiError::LoadFailed {
            detail: e.to_string(),
        }
    })?;
    *engine = Some(loaded);
    Ok(())
}

/// Free the memory of the loaded language pack.
#[uniffi::export]
pub fn tiny_unload() {
    *lock_tiny() = None;
}

/// Write down 16 kHz mono PCM16 (little endian) in `language`. A leftover odd byte is ignored.
#[uniffi::export]
pub fn tiny_transcribe(
    pcm16_le_bytes: Vec<u8>,
    language: String,
) -> Result<Vec<TinyPiece>, MobileFfiError> {
    let pcm: Vec<i16> = pcm16_le_bytes
        .chunks_exact(2)
        .map(|b| i16::from_le_bytes([b[0], b[1]]))
        .collect();
    let guard = lock_tiny();
    let engine = guard.as_ref().ok_or(MobileFfiError::EngineNotInitialized)?;
    engine
        .transcribe(&samples_from_i16(&pcm), &language, "")
        .map(|pieces| pieces.into_iter().map(TinyPiece::from).collect())
        .map_err(|e| MobileFfiError::TranscribeFailed {
            detail: e.to_string(),
        })
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    /// One test, because there is only one engine for the whole process.
    #[test]
    fn a_missing_pack_is_an_error_and_nothing_stays_loaded() {
        let missing = tiny_load("/no/such/folder".to_owned(), 4);
        assert!(matches!(missing, Err(MobileFfiError::LoadFailed { .. })));
        let result = tiny_transcribe(vec![0; 3200], "hr".to_owned());
        assert_eq!(result, Err(MobileFfiError::EngineNotInitialized));
        tiny_unload();
    }
}
