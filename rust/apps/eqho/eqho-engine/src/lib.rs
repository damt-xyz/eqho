//! Eqho dictation coordinator, WAV test source, and headless smoke runner.
#![forbid(unsafe_code)]
#![deny(clippy::unwrap_used, clippy::expect_used)]
#![warn(missing_debug_implementations)]

pub mod coordinator;
pub mod smoke;
pub mod traits;
pub mod wav_source;

pub use coordinator::{DictationCoordinator, ProofreadEntryOutcome};
pub use smoke::{SmokeCheck, SmokeReport, run_smoke};
pub use traits::{
    DictationSessionStats, EqhoPlatform, NoopProofreadBackend, NoopUiSink, ProofreadBackend,
    SpeechBackend, UiEventSink,
};
pub use wav_source::{
    TestAudioStream, load_audio_16k_mono, load_wav_16k_mono, split_audio_into_chunks,
    write_wav_16k_mono,
};
