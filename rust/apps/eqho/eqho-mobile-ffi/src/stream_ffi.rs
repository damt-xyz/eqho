//! Thread-safe real-time streaming audio segmenter over UniFFI, backed by
//! `eqho_core::vad` (`BlockAssembler`, `PhraseSegmenter`, `AdaptiveVad`) to
//! enable concurrent clause transcription while speaking.

use std::sync::{Arc, Mutex};

use eqho_core::vad::{
    AdaptiveVad, BlockAssembler, FINE_CHUNK_SAMPLES, PhraseSegmenter, SAMPLE_RATE, VadEvent,
    level_meter, voice_features,
};

/// Default sustained silence duration (milliseconds) after speech before
/// triggering auto-stop.
pub const DEFAULT_AUTO_STOP_SILENCE_MS: u64 = 950;

/// 120-second safety cap on batch-mode buffered samples.
const MAX_BATCH_SAMPLES: usize = SAMPLE_RATE * 120;
/// Maximum batch buffer size in packed little-endian PCM16 bytes.
const MAX_BATCH_BYTES: usize = MAX_BATCH_SAMPLES * 2;

/// Per-frame streaming metrics, auto-stop endpointing state, and (when live
/// clause streaming is enabled) packed little-endian 16 kHz mono PCM16 bytes
/// for a natural clause ready for immediate background transcription.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct StreamChunkUpdate {
    pub rms: f32,
    pub level: f32,
    /// Desktop 0.9.6.13 dB-calibrated voice loudness (`0.0..=1.0`) from `eqho_core::vad::voice_features`.
    pub loud: f32,
    /// Desktop 0.9.6.13 FFT spectral-centroid vocal pitch/tone (`0.0..=1.0`) from `voice_features`.
    pub tone: f32,
    pub is_speech: bool,
    pub speech_detected: bool,
    pub silence_ms: u64,
    pub should_auto_stop: bool,
    /// Non-empty when live clause streaming is enabled and VAD detects a natural
    /// clause pause (~450 ms) or max continuous speech (~6 s): packed little-endian
    /// 16 kHz mono PCM16 bytes ready for immediate background transcription.
    pub ready_clause_pcm16_le: Vec<u8>,
}

#[derive(Debug)]
struct StreamInner {
    live_clauses: bool,
    sensitivity: f32,
    silence_timeout_ms: u64,
    vad: AdaptiveVad,
    speech_detected: bool,
    silence_ms: u64,
    assembler: BlockAssembler,
    segmenter: PhraseSegmenter,
    batch: Vec<u8>,
}

/// Thread-safe real-time streaming segmenter combining a responsive per-frame
/// adaptive VAD (50 ms frames drive smooth 20 Hz UI waveforms and auto-stop
/// endpointing) with either live clause emission (`BlockAssembler` +
/// live `PhraseSegmenter`, emitting packed PCM16 clause bytes on ~450 ms
/// natural pauses or the ~6 s continuous-speech cap) or batch capture that
/// holds all audio until [`MobileStreamingSegmenter::flush_final_pcm16_le`].
#[derive(Debug, uniffi::Object)]
pub struct MobileStreamingSegmenter {
    inner: Mutex<StreamInner>,
}

fn chunk_rms(samples: &[f32]) -> f32 {
    if samples.is_empty() {
        return 0.0;
    }
    let sum_sq: f64 = samples.iter().map(|&x| f64::from(x) * f64::from(x)).sum();
    (sum_sq / samples.len() as f64).sqrt() as f32
}

fn pcm16_le_to_f32(bytes: &[u8]) -> Vec<f32> {
    bytes
        .chunks_exact(2)
        .map(|b| (i16::from_le_bytes([b[0], b[1]]) as f32 / 32768.0).clamp(-1.0, 1.0))
        .collect()
}

fn f32_to_pcm16_le(samples: &[f32], out: &mut Vec<u8>) {
    out.reserve(samples.len() * 2);
    for &s in samples {
        let v = (s.clamp(-1.0, 1.0) * 32767.0).round() as i16;
        out.extend_from_slice(&v.to_le_bytes());
    }
}

fn collect_phrase_bytes(events: Vec<VadEvent>, out: &mut Vec<u8>) {
    for event in events {
        if let VadEvent::PhraseReady { audio, .. } = event {
            f32_to_pcm16_le(&audio, out);
        }
    }
}

fn make_segmenter(sensitivity: f32, live_clauses: bool) -> PhraseSegmenter {
    let mut segmenter = PhraseSegmenter::new(sensitivity, 2, 30.0);
    if live_clauses {
        segmenter.set_live_mode(true);
    }
    segmenter
}

#[uniffi::export]
impl MobileStreamingSegmenter {
    /// Create a new streaming segmenter. If `auto_stop_silence_ms` is `0`, defaults
    /// to `950` ms (`DEFAULT_AUTO_STOP_SILENCE_MS`). When `live_clauses` is `true`,
    /// natural clause pauses (~450 ms) and the ~6 s continuous-speech cap emit packed
    /// little-endian PCM16 clause bytes; otherwise all audio is held until the final
    /// flush (batch dictation capture).
    #[uniffi::constructor]
    pub fn new(sensitivity: f32, auto_stop_silence_ms: u64, live_clauses: bool) -> Arc<Self> {
        let timeout_ms = if auto_stop_silence_ms == 0 {
            DEFAULT_AUTO_STOP_SILENCE_MS
        } else {
            auto_stop_silence_ms
        };
        Arc::new(Self {
            inner: Mutex::new(StreamInner {
                live_clauses,
                sensitivity,
                silence_timeout_ms: timeout_ms,
                vad: AdaptiveVad::new(sensitivity),
                speech_detected: false,
                silence_ms: 0,
                assembler: BlockAssembler::new(FINE_CHUNK_SAMPLES),
                segmenter: make_segmenter(sensitivity, live_clauses),
                batch: Vec::new(),
            }),
        })
    }

    /// Process a 16 kHz mono little-endian PCM16 frame (any 50 ms-ish block size),
    /// updating the adaptive noise floor, speech onset latch, post-speech silence
    /// timer, auto-stop flag, and live clause emission. Any trailing odd byte is
    /// gracefully ignored.
    pub fn push_pcm16_le(&self, pcm16_le_bytes: Vec<u8>) -> StreamChunkUpdate {
        let mut guard = self
            .inner
            .lock()
            .unwrap_or_else(std::sync::PoisonError::into_inner);

        let n_samples = pcm16_le_bytes.len() / 2;
        if n_samples == 0 {
            let should_auto_stop =
                guard.speech_detected && guard.silence_ms >= guard.silence_timeout_ms;
            return StreamChunkUpdate {
                rms: 0.0,
                level: 0.0,
                loud: 0.0,
                tone: 0.5,
                is_speech: false,
                speech_detected: guard.speech_detected,
                silence_ms: guard.silence_ms,
                should_auto_stop,
                ready_clause_pcm16_le: Vec::new(),
            };
        }

        let float_samples = pcm16_le_to_f32(&pcm16_le_bytes);
        let rms = chunk_rms(&float_samples);
        let level = level_meter(rms);
        let (loud, tone) = voice_features(&float_samples);
        let threshold = guard.vad.update(rms);
        let is_speech = rms > threshold;

        if is_speech {
            guard.speech_detected = true;
            guard.silence_ms = 0;
        } else if guard.speech_detected {
            let frame_ms = (n_samples as u64).saturating_mul(1_000) / (SAMPLE_RATE as u64);
            guard.silence_ms = guard.silence_ms.saturating_add(frame_ms);
        }
        let should_auto_stop =
            !is_speech && guard.speech_detected && guard.silence_ms >= guard.silence_timeout_ms;

        let mut ready_clause_pcm16_le = Vec::new();
        if guard.live_clauses {
            for chunk in guard.assembler.push(&float_samples) {
                collect_phrase_bytes(guard.segmenter.push_chunk(&chunk), &mut ready_clause_pcm16_le);
            }
        } else {
            // Hold all (even-length) audio in the batch buffer, capped at 120 s.
            let usable_len = pcm16_le_bytes.len() - pcm16_le_bytes.len() % 2;
            let take = usable_len.min(MAX_BATCH_BYTES.saturating_sub(guard.batch.len()));
            guard.batch.extend_from_slice(&pcm16_le_bytes[..take]);
        }

        StreamChunkUpdate {
            rms,
            level,
            loud,
            tone,
            is_speech,
            speech_detected: guard.speech_detected,
            silence_ms: guard.silence_ms,
            should_auto_stop,
            ready_clause_pcm16_le,
        }
    }

    /// Drain and return the remaining audio: the whole batch buffer in batch mode,
    /// or the leftover assembler samples plus any final `PhraseSegmenter` flush in
    /// live clause mode (packed little-endian PCM16 bytes).
    pub fn flush_final_pcm16_le(&self) -> Vec<u8> {
        let mut guard = self
            .inner
            .lock()
            .unwrap_or_else(std::sync::PoisonError::into_inner);

        if !guard.live_clauses {
            return std::mem::take(&mut guard.batch);
        }

        let mut out = Vec::new();
        let leftover = guard.assembler.flush();
        if !leftover.is_empty() {
            collect_phrase_bytes(guard.segmenter.push_chunk(&leftover), &mut out);
        }
        if let Some(VadEvent::PhraseReady { audio, .. }) = guard.segmenter.flush_on_stop() {
            f32_to_pcm16_le(&audio, &mut out);
        }
        out
    }

    /// Clear accumulated speech/silence state, clause segmentation, and the batch
    /// buffer cleanly while preserving sensitivity and silence timeout settings.
    pub fn reset(&self) {
        let mut guard = self
            .inner
            .lock()
            .unwrap_or_else(std::sync::PoisonError::into_inner);
        guard.vad = AdaptiveVad::new(guard.sensitivity);
        guard.speech_detected = false;
        guard.silence_ms = 0;
        guard.assembler = BlockAssembler::new(FINE_CHUNK_SAMPLES);
        guard.segmenter = make_segmenter(guard.sensitivity, guard.live_clauses);
        guard.batch.clear();
    }
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;
    use std::f32::consts::PI;

    /// 50 ms frame @ 16 kHz, matching the mobile mic callback block size.
    const FRAME_SAMPLES: usize = 800;

    fn sine_pcm16_le(freq_hz: f32, amplitude: f32, num_samples: usize) -> Vec<u8> {
        (0..num_samples)
            .flat_map(|i| {
                let v = amplitude * (2.0 * PI * freq_hz * i as f32 / SAMPLE_RATE as f32).sin();
                let s = (v.clamp(-1.0, 1.0) * 32767.0).round() as i16;
                s.to_le_bytes()
            })
            .collect()
    }

    fn speech_frame() -> Vec<u8> {
        sine_pcm16_le(300.0, 0.08, FRAME_SAMPLES)
    }

    fn silence_frame() -> Vec<u8> {
        vec![0_u8; FRAME_SAMPLES * 2]
    }

    #[test]
    fn live_clause_emitted_after_natural_pause() {
        let segmenter = MobileStreamingSegmenter::new(1.0, 950, true);

        // 1 s of continuous speech (20 x 50 ms frames).
        let mut clause = Vec::new();
        for _ in 0..20 {
            let update = segmenter.push_pcm16_le(speech_frame());
            assert!(update.is_speech);
            assert!(!update.should_auto_stop);
            clause.extend_from_slice(&update.ready_clause_pcm16_le);
        }
        assert!(clause.is_empty(), "no clause before a natural pause");

        // ~600 ms natural pause: live mode commits at >= 450 ms of silence.
        for _ in 0..12 {
            let update = segmenter.push_pcm16_le(silence_frame());
            clause.extend_from_slice(&update.ready_clause_pcm16_le);
            if !clause.is_empty() {
                break;
            }
        }
        assert!(!clause.is_empty(), "live clause should commit after ~500 ms pause");
        assert_eq!(clause.len() % 2, 0);
        // Phrase must cover at least the 1 s of speech (>= 0.4 s minimum phrase).
        assert!(clause.len() >= 2 * SAMPLE_RATE);
    }

    #[test]
    fn live_continuous_speech_flushes_by_six_seconds() {
        let segmenter = MobileStreamingSegmenter::new(1.0, 950, true);

        // Push up to 7 s of continuous speech; the LIVE_MAX_PHRASE_S (6.0 s) cap
        // must force a clause emission without any silence pause.
        let mut clause = Vec::new();
        for _ in 0..(7 * 20) {
            let update = segmenter.push_pcm16_le(speech_frame());
            clause.extend_from_slice(&update.ready_clause_pcm16_le);
            if !clause.is_empty() {
                break;
            }
        }
        assert!(!clause.is_empty(), "6 s continuous speech should flush a clause");
        // The cap triggers at exactly 6.0 s = 96000 samples of buffered audio.
        assert!(clause.len() >= 2 * 6 * SAMPLE_RATE);
    }

    #[test]
    fn live_tail_flush_returns_remaining_speech() {
        let segmenter = MobileStreamingSegmenter::new(1.0, 950, true);

        // 600 ms of speech with no pause (never commits during pushes).
        for _ in 0..12 {
            let update = segmenter.push_pcm16_le(speech_frame());
            assert!(update.ready_clause_pcm16_le.is_empty());
        }

        let tail = segmenter.flush_final_pcm16_le();
        assert!(!tail.is_empty(), "flush should emit the trailing clause");
        assert_eq!(tail.len() % 2, 0);
        // >= MIN_PHRASE_DURATION_S (0.4 s) of audio must survive the flush.
        assert!(tail.len() >= 2 * SAMPLE_RATE * 2 / 5);
    }

    #[test]
    fn auto_stop_triggers_at_950ms_and_resets_when_speech_resumes() {
        let segmenter = MobileStreamingSegmenter::new(1.0, 0, true);

        let active = segmenter.push_pcm16_le(speech_frame());
        assert!(active.is_speech);
        assert!(active.speech_detected);
        assert_eq!(active.silence_ms, 0);
        assert!(!active.should_auto_stop);

        // 900 ms of post-speech silence accumulates without triggering.
        for i in 1..=18 {
            let update = segmenter.push_pcm16_le(silence_frame());
            assert!(!update.is_speech);
            assert!(update.speech_detected);
            assert_eq!(update.silence_ms, i * 50);
            assert!(!update.should_auto_stop);
        }

        // The 19th silent frame reaches the 950 ms default timeout.
        let stopped = segmenter.push_pcm16_le(silence_frame());
        assert_eq!(stopped.silence_ms, 950);
        assert!(stopped.should_auto_stop);

        // Resuming speech resets the silence timer cleanly.
        let resumed = segmenter.push_pcm16_le(speech_frame());
        assert!(resumed.is_speech);
        assert_eq!(resumed.silence_ms, 0);
        assert!(!resumed.should_auto_stop);

        // reset() clears all session state.
        segmenter.reset();
        let after_reset = segmenter.push_pcm16_le(silence_frame());
        assert!(!after_reset.speech_detected);
        assert_eq!(after_reset.silence_ms, 0);
        assert!(!after_reset.should_auto_stop);
    }

    #[test]
    fn batch_mode_holds_all_audio_until_flush() {
        let segmenter = MobileStreamingSegmenter::new(1.0, 0, false);

        // Push 3 s of speech in 50 ms frames; nothing may be emitted early.
        let total_bytes = 2 * SAMPLE_RATE * 3;
        for _ in 0..60 {
            let update = segmenter.push_pcm16_le(speech_frame());
            assert!(update.ready_clause_pcm16_le.is_empty());
        }

        let flushed = segmenter.flush_final_pcm16_le();
        assert_eq!(flushed.len(), total_bytes);
        // Second flush drains nothing.
        assert!(segmenter.flush_final_pcm16_le().is_empty());

        // The batch buffer caps at 120 s (MAX_BATCH_BYTES) even when over-fed.
        let over = MobileStreamingSegmenter::new(1.0, 0, false);
        let ten_s = vec![0_u8; 2 * SAMPLE_RATE * 10];
        for _ in 0..13 {
            over.push_pcm16_le(ten_s.clone());
        }
        assert_eq!(over.flush_final_pcm16_le().len(), MAX_BATCH_BYTES);
    }

    #[test]
    fn empty_and_odd_byte_input_never_panics() {
        let live = MobileStreamingSegmenter::new(1.0, 0, true);
        let empty = live.push_pcm16_le(Vec::new());
        assert_eq!(empty.rms, 0.0);
        assert!(!empty.speech_detected);
        assert!(empty.ready_clause_pcm16_le.is_empty());

        let odd = live.push_pcm16_le(vec![0x11]);
        assert_eq!(odd.rms, 0.0);
        assert!(!odd.is_speech);

        let single = live.push_pcm16_le(vec![0x34, 0x12]);
        assert!(single.rms > 0.0);
        live.reset();
        assert!(live.flush_final_pcm16_le().is_empty());

        let batch = MobileStreamingSegmenter::new(1.0, 0, false);
        let odd3 = batch.push_pcm16_le(vec![0x00, 0x01, 0x02]);
        assert!(odd3.ready_clause_pcm16_le.is_empty());
        assert_eq!(batch.flush_final_pcm16_le(), vec![0x00, 0x01]);
    }
}
