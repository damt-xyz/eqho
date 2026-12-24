//! Stateful adaptive VAD & silence endpointing helper over UniFFI for mobile dictation.

use std::sync::{Arc, Mutex};

use eqho_core::vad::{AdaptiveVad, SAMPLE_RATE, level_meter};

/// Default sustained silence duration (milliseconds) after speech before triggering auto-stop.
pub const DEFAULT_SILENCE_TIMEOUT_MS: u64 = 1_500;

/// Per-frame adaptive VAD metrics and auto-stop endpointing state for mobile UI.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct VadFrameState {
    pub rms: f32,
    pub level: f32,
    pub threshold: f32,
    pub is_speech: bool,
    pub silence_ms: u64,
    pub speech_detected: bool,
    pub should_auto_stop: bool,
}

#[derive(Debug)]
struct VadInner {
    vad: AdaptiveVad,
    silence_timeout_ms: u64,
    speech_detected: bool,
    silence_ms: u64,
}

/// Thread-safe adaptive VAD monitor tracking speech onset, silence duration,
/// normalized waveform level, and configurable auto-stop endpointing.
#[derive(Debug, uniffi::Object)]
pub struct MobileVadMonitor {
    inner: Mutex<VadInner>,
}

fn pcm16_rms(samples: &[i16]) -> f32 {
    if samples.is_empty() {
        return 0.0;
    }
    let sum_sq: f64 = samples
        .iter()
        .map(|&s| {
            let v = (f32::from(s) / 32768.0).clamp(-1.0, 1.0);
            f64::from(v) * f64::from(v)
        })
        .sum();
    (sum_sq / samples.len() as f64).sqrt() as f32
}

#[uniffi::export]
impl MobileVadMonitor {
    /// Create a new adaptive VAD monitor. If `silence_timeout_ms` is `0`,
    /// defaults to `1500` ms (`DEFAULT_SILENCE_TIMEOUT_MS`).
    #[uniffi::constructor]
    pub fn new(sensitivity: f32, silence_timeout_ms: u64) -> Arc<Self> {
        let timeout_ms = if silence_timeout_ms == 0 {
            DEFAULT_SILENCE_TIMEOUT_MS
        } else {
            silence_timeout_ms
        };
        Arc::new(Self {
            inner: Mutex::new(VadInner {
                vad: AdaptiveVad::new(sensitivity),
                silence_timeout_ms: timeout_ms,
                speech_detected: false,
                silence_ms: 0,
            }),
        })
    }

    /// Clear accumulated speech/silence state and recalibrate the noise floor
    /// while preserving sensitivity and silence timeout settings.
    pub fn reset(&self) {
        let mut guard = self
            .inner
            .lock()
            .unwrap_or_else(std::sync::PoisonError::into_inner);
        let sens = guard.vad.sensitivity();
        guard.vad = AdaptiveVad::new(sens);
        guard.speech_detected = false;
        guard.silence_ms = 0;
    }

    /// Update VAD sensitivity (`0.5..=2.0`, clamped by `AdaptiveVad`).
    pub fn set_sensitivity(&self, sensitivity: f32) {
        let mut guard = self
            .inner
            .lock()
            .unwrap_or_else(std::sync::PoisonError::into_inner);
        guard.vad.set_sensitivity(sensitivity);
    }

    /// Process a 16 kHz mono PCM16 audio frame, updating the adaptive noise floor,
    /// speech onset latch, post-speech silence timer, and auto-stop flag.
    pub fn process_pcm16(&self, samples: Vec<i16>) -> VadFrameState {
        let mut guard = self
            .inner
            .lock()
            .unwrap_or_else(std::sync::PoisonError::into_inner);

        if samples.is_empty() {
            let threshold = guard.vad.threshold();
            let should_auto_stop =
                guard.speech_detected && guard.silence_ms >= guard.silence_timeout_ms;
            return VadFrameState {
                rms: 0.0,
                level: 0.0,
                threshold,
                is_speech: false,
                silence_ms: guard.silence_ms,
                speech_detected: guard.speech_detected,
                should_auto_stop,
            };
        }

        let rms = pcm16_rms(&samples);
        let level = level_meter(rms);
        let threshold = guard.vad.update(rms);
        let is_speech = rms > threshold;

        if is_speech {
            guard.speech_detected = true;
            guard.silence_ms = 0;
        } else if guard.speech_detected {
            let frame_ms = (samples.len() as u64).saturating_mul(1_000) / (SAMPLE_RATE as u64);
            guard.silence_ms = guard.silence_ms.saturating_add(frame_ms);
        }

        let should_auto_stop = !is_speech
            && guard.speech_detected
            && guard.silence_ms >= guard.silence_timeout_ms;

        VadFrameState {
            rms,
            level,
            threshold,
            is_speech,
            silence_ms: guard.silence_ms,
            speech_detected: guard.speech_detected,
            should_auto_stop,
        }
    }
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;
    use eqho_core::vad::WAVE_BLOCK_SAMPLES;
    use std::f32::consts::PI;

    fn sine_pcm16(freq_hz: f32, amplitude: f32, num_samples: usize) -> Vec<i16> {
        (0..num_samples)
            .map(|i| {
                let v = amplitude * (2.0 * PI * freq_hz * i as f32 / SAMPLE_RATE as f32).sin();
                (v.clamp(-1.0, 1.0) * 32767.0).round() as i16
            })
            .collect()
    }

    #[test]
    fn silence_stays_idle_speech_latches_and_post_speech_silence_triggers_auto_stop() {
        // 800 samples @ 16 kHz = 50 ms per frame; default timeout (0 -> 1500 ms = 30 frames)
        let monitor = MobileVadMonitor::new(1.0, 0);
        let silence_50ms = vec![0_i16; WAVE_BLOCK_SAMPLES];
        let speech_50ms = sine_pcm16(300.0, 0.1, WAVE_BLOCK_SAMPLES);

        // 1. Sustained initial silence never triggers speech_detected or auto_stop
        for _ in 0..40 {
            let state = monitor.process_pcm16(silence_50ms.clone());
            assert_eq!(state.rms, 0.0);
            assert_eq!(state.level, 0.0);
            assert!(!state.is_speech);
            assert!(!state.speech_detected);
            assert_eq!(state.silence_ms, 0);
            assert!(!state.should_auto_stop);
        }

        // 2. Loud voice frame triggers is_speech & latches speech_detected
        let active = monitor.process_pcm16(speech_50ms.clone());
        assert!(active.rms > 0.05);
        assert!(active.level > 0.5);
        assert!(active.is_speech);
        assert!(active.speech_detected);
        assert_eq!(active.silence_ms, 0);
        assert!(!active.should_auto_stop);

        // 3. Brief pause (10 frames = 500 ms) accumulates silence_ms without stopping,
        //    and resuming speech resets silence_ms back to 0.
        for i in 1..=10 {
            let pause = monitor.process_pcm16(silence_50ms.clone());
            assert!(!pause.is_speech);
            assert!(pause.speech_detected);
            assert_eq!(pause.silence_ms, i * 50);
            assert!(!pause.should_auto_stop);
        }
        let resumed = monitor.process_pcm16(speech_50ms);
        assert!(resumed.is_speech);
        assert_eq!(resumed.silence_ms, 0);
        assert!(!resumed.should_auto_stop);

        // 4. Sustained silence reaches 1500 ms (30 frames of 50 ms) -> should_auto_stop = true
        for i in 1..30 {
            let st = monitor.process_pcm16(silence_50ms.clone());
            assert!(!st.is_speech);
            assert!(st.speech_detected);
            assert_eq!(st.silence_ms, i * 50);
            assert!(!st.should_auto_stop);
        }
        let stopped = monitor.process_pcm16(silence_50ms.clone());
        assert_eq!(stopped.silence_ms, 1_500);
        assert!(stopped.speech_detected);
        assert!(stopped.should_auto_stop);

        // 5. reset() clears all session state cleanly
        monitor.reset();
        let after_reset = monitor.process_pcm16(silence_50ms);
        assert!(!after_reset.is_speech);
        assert!(!after_reset.speech_detected);
        assert_eq!(after_reset.silence_ms, 0);
        assert!(!after_reset.should_auto_stop);
    }

    #[test]
    fn custom_timeout_empty_frames_and_sensitivity_updates() {
        let monitor = MobileVadMonitor::new(0.5, 200);
        let quiet_frame = vec![0_i16; 1_600]; // 100 ms

        // Calibrate quiet floor at sensitivity 0.5 -> threshold = 0.0009 / 0.5 = 0.0018
        let s0 = monitor.process_pcm16(quiet_frame.clone());
        assert!((s0.threshold - 0.0018).abs() < 1e-5);

        // Raise sensitivity to 2.0 -> threshold = 0.0009 / 2.0 = 0.00045
        monitor.set_sensitivity(2.0);
        let s1 = monitor.process_pcm16(quiet_frame.clone());
        assert!((s1.threshold - 0.00045).abs() < 1e-5);

        // Empty sample buffer preserves state without corrupting threshold or advancing timer
        let empty = monitor.process_pcm16(Vec::new());
        assert_eq!(empty.rms, 0.0);
        assert!(!empty.speech_detected);
        assert!((empty.threshold - s1.threshold).abs() < 1e-6);

        // Soft voice (~0.001 RMS) exceeds 0.00045 threshold at high sensitivity
        let soft_voice = sine_pcm16(300.0, 0.0015, 1_600);
        let sp = monitor.process_pcm16(soft_voice);
        assert!(sp.is_speech);
        assert!(sp.speech_detected);

        // Two 100 ms silent frames hit custom 200 ms timeout
        let p1 = monitor.process_pcm16(quiet_frame.clone());
        assert_eq!(p1.silence_ms, 100);
        assert!(!p1.should_auto_stop);

        let p2 = monitor.process_pcm16(quiet_frame);
        assert_eq!(p2.silence_ms, 200);
        assert!(p2.should_auto_stop);
    }
}
