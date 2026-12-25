//! The speech detector alone, for an engine that writes down words when nobody speaks.

use std::ops::Range;
use std::path::Path;

use crate::{SAMPLE_RATE, TinyError, unpack};

/// The detector looks at 32 ms at a time.
const CHUNK: usize = 512;
/// From this chance on a chunk counts as speech. Lower than usual, because a lost word is worse than
/// a second of quiet.
const SPEECH: f32 = 0.3;
/// A part needs this many chunks with speech (about 0.1 s): a click is not a word.
const MIN_CHUNKS: usize = 3;
/// Sound that stays on both sides of speech. So a pause below one second stays as it is, and a longer
/// one becomes one second.
const AROUND: usize = SAMPLE_RATE / 2;
/// Quiet recordings are made this loud for the detector only (loudest 0.1 s), at most `MAX_GAIN` times.
const LOUD: f32 = 0.1;
const MAX_GAIN: f32 = 30.0;

/// Finds the parts of a recording where somebody speaks.
pub struct SpeechDetector {
    vad: tinyasr::Vad,
}

impl std::fmt::Debug for SpeechDetector {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("SpeechDetector")
    }
}

impl SpeechDetector {
    /// Open the detector from its file ([`crate::VAD_FILE`], as it was downloaded).
    pub fn load(file: &Path) -> Result<Self, TinyError> {
        let vad = tinyasr::Vad::from_onnx(&unpack(file)?)
            .map_err(|e| TinyError::Load(e.to_owned()))?;
        Ok(Self { vad })
    }

    /// `samples` with long pauses cut down to one second. Empty when nobody speaks.
    #[must_use]
    pub fn without_long_pauses(&self, samples: &[f32]) -> Vec<f32> {
        let gain = detector_gain(samples);
        let mut state = tinyasr::VadState::new();
        let mut chunk = [0.0_f32; CHUNK];
        let chances: Vec<f32> = samples
            .chunks(CHUNK)
            .map(|part| {
                chunk.fill(0.0);
                for (to, from) in chunk.iter_mut().zip(part) {
                    *to = (from * gain).clamp(-1.0, 1.0);
                }
                self.vad.chunk(&mut state, &chunk)
            })
            .collect();
        parts_with_speech(&chances, samples.len())
            .into_iter()
            .flat_map(|part| samples[part].iter().copied())
            .collect()
    }
}

/// How much louder the detector should hear `samples`.
fn detector_gain(samples: &[f32]) -> f32 {
    let loudest = samples
        .chunks(SAMPLE_RATE / 10)
        .map(|c| (c.iter().map(|s| s * s).sum::<f32>() / c.len() as f32).sqrt())
        .fold(0.0, f32::max);
    if loudest > 0.0 {
        (LOUD / loudest).clamp(1.0, MAX_GAIN)
    } else {
        1.0
    }
}

/// The parts to keep, from the chance of speech in every chunk.
fn parts_with_speech(chances: &[f32], len: usize) -> Vec<Range<usize>> {
    let mut parts: Vec<(Range<usize>, usize)> = Vec::new();
    for (i, _) in chances.iter().enumerate().filter(|(_, c)| **c >= SPEECH) {
        let from = (i * CHUNK).saturating_sub(AROUND);
        let to = ((i + 1) * CHUNK + AROUND).min(len);
        match parts.last_mut() {
            Some((part, chunks)) if from <= part.end => {
                part.end = to;
                *chunks += 1;
            }
            _ => parts.push((from..to, 1)),
        }
    }
    parts.retain(|(_, chunks)| *chunks >= MIN_CHUNKS);
    parts.into_iter().map(|(part, _)| part).collect()
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used, clippy::single_range_in_vec_init)]
mod tests {
    use super::*;

    /// Chances for `(seconds, chance)` in a row.
    fn chances(parts: &[(f32, f32)]) -> (Vec<f32>, usize) {
        let mut all = Vec::new();
        for (seconds, chance) in parts {
            let chunks = (seconds * SAMPLE_RATE as f32 / CHUNK as f32).round() as usize;
            all.extend(std::iter::repeat_n(*chance, chunks));
        }
        let len = all.len() * CHUNK;
        (all, len)
    }

    fn seconds(parts: &[Range<usize>]) -> f32 {
        parts.iter().map(ExactSizeIterator::len).sum::<usize>() as f32 / SAMPLE_RATE as f32
    }

    #[test]
    fn quiet_around_speech_goes_and_short_pauses_stay() {
        let (c, len) = chances(&[(8.0, 0.0), (2.0, 0.9), (0.9, 0.0), (2.0, 0.9), (20.0, 0.0)]);
        let parts = parts_with_speech(&c, len);
        assert_eq!(parts.len(), 1);
        assert!((seconds(&parts) - 5.9).abs() < 0.1, "{}", seconds(&parts));

        // A long pause becomes one second.
        let (c, len) = chances(&[(2.0, 0.9), (30.0, 0.0), (2.0, 0.9)]);
        let parts = parts_with_speech(&c, len);
        assert_eq!(parts.len(), 2);
        assert!((seconds(&parts) - 5.0).abs() < 0.1, "{}", seconds(&parts));
        assert_eq!((parts[0].start, parts[1].end), (0, len));
    }

    #[test]
    fn nothing_is_left_when_nobody_speaks() {
        let (c, len) = chances(&[(10.0, 0.1)]);
        assert!(parts_with_speech(&c, len).is_empty());
        // One click in ten seconds.
        let (c, len) = chances(&[(5.0, 0.0), (0.032, 0.9), (5.0, 0.0)]);
        assert!(parts_with_speech(&c, len).is_empty());
        assert!(parts_with_speech(&[], 0).is_empty());
    }

    #[test]
    fn a_quiet_voice_is_made_louder_only_for_the_detector() {
        assert_eq!(detector_gain(&[0.0; 3200]), 1.0);
        assert_eq!(detector_gain(&[0.3; 3200]), 1.0);
        assert!((detector_gain(&[0.01; 3200]) - 10.0).abs() < 0.01);
        assert_eq!(detector_gain(&[0.0001; 3200]), MAX_GAIN);
    }

    /// Real sound: `EQHO_VAD=<silero_vad.onnx.gz> cargo test -p eqho-tiny -- --ignored detector`.
    #[test]
    #[ignore = "needs the downloaded detector"]
    fn real_detector_hears_nothing_in_silence_and_hum() {
        let file = std::env::var("EQHO_VAD").unwrap();
        let detector = SpeechDetector::load(Path::new(&file)).unwrap();
        let hum: Vec<f32> = (0..160_000)
            .map(|i| (i as f32 * 50.0 * std::f32::consts::TAU / 16_000.0).sin() * 0.05)
            .collect();
        assert!(detector.without_long_pauses(&vec![0.0; 16_000]).is_empty());
        assert!(detector.without_long_pauses(&hum).is_empty());
    }
}
