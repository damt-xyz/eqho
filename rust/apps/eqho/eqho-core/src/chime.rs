//! Start/stop and alert feedback chimes with smooth Hann envelopes.

use std::f32::consts::PI;

pub const CHIME_SAMPLE_RATE: u32 = 44_100;
/// Peak amplitude for start/stop feedback chimes (raised from 0.06 so both tones stay clear and
/// audible on headphones and Bluetooth earbuds without ever sounding harsh).
pub const CHIME_VOLUME: f32 = 0.18;
/// Peak amplitude for the exponential-decay wrong-language alert chime (elevated so the soft
/// liquid-glass sonar echo stays unmistakably audible even while actively dictating).
pub const WRONG_LANGUAGE_CHIME_VOLUME: f32 = 0.22;

pub fn synthesize_tone(freq_hz: f32, duration_s: f32) -> Vec<f32> {
    let n = (CHIME_SAMPLE_RATE as f32 * duration_s) as usize;
    if n == 0 {
        return Vec::new();
    }
    let mut out = Vec::with_capacity(n);
    let denom = if n > 1 { (n - 1) as f32 } else { 1.0 };
    for i in 0..n {
        let t = i as f32 / CHIME_SAMPLE_RATE as f32;
        let wave = (2.0 * PI * freq_hz * t).sin();
        let env = if n == 1 {
            1.0
        } else {
            0.5 * (1.0 - (2.0 * PI * i as f32 / denom).cos())
        };
        out.push(wave * env * CHIME_VOLUME);
    }
    out
}

pub fn start_chime() -> Vec<f32> {
    let mut out = synthesize_tone(392.0, 0.12);
    out.extend_from_slice(&synthesize_tone(494.0, 0.16));
    out
}

pub fn stop_chime() -> Vec<f32> {
    let mut out = synthesize_tone(494.0, 0.12);
    out.extend_from_slice(&synthesize_tone(392.0, 0.16));
    out
}

/// Prepends `lead_ms` of silence (at [`CHIME_SAMPLE_RATE`]) before `samples` so Bluetooth or USB
/// audio endpoints finish unmuting / waking up before the first chime note starts.
#[must_use]
pub fn with_lead_silence(samples: Vec<f32>, lead_ms: u32) -> Vec<f32> {
    if lead_ms == 0 || samples.is_empty() {
        return samples;
    }
    let lead_len = ((u64::from(CHIME_SAMPLE_RATE) * u64::from(lead_ms)) / 1000) as usize;
    let mut out = Vec::with_capacity(lead_len + samples.len());
    out.resize(lead_len, 0.0);
    out.extend_from_slice(&samples);
    out
}

/// Soft liquid-glass sonar echo triple-blip (F5 with 2.5 Hz airy chorus detune and decaying echo
/// repeats) played periodically when Eqho detects high-confidence speech in a different language
/// than selected.
pub fn wrong_language_chime() -> Vec<f32> {
    const FREQ_HZ: f32 = 698.46;
    const DETUNE_HZ: f32 = 2.5;
    const PIPS: [(f32, f32, f32); 3] = [
        (0.000, 0.150, 0.95),
        (0.125, 0.150, 0.72),
        (0.250, 0.190, 0.48),
    ];

    let sr = CHIME_SAMPLE_RATE as f32;
    let total_len = PIPS
        .iter()
        .map(|&(start_s, dur_s, _)| (sr * start_s) as usize + (sr * dur_s) as usize)
        .max()
        .unwrap_or(0);
    let mut out = vec![0.0_f32; total_len];

    for &(start_s, dur_s, gain) in &PIPS {
        let offset = (sr * start_s) as usize;
        let n = (sr * dur_s) as usize;
        for i in 0..n {
            let t = i as f32 / sr;
            let atk = 1.0 - (-t / 0.005).exp();
            let env = atk * (-22.0 * t).exp();
            let sig = 0.50 * (2.0 * PI * FREQ_HZ * t).sin()
                + 0.50 * (2.0 * PI * (FREQ_HZ + DETUNE_HZ) * t).sin();
            out[offset + i] += sig * env * gain;
        }
    }

    // 3 ms linear tail taper so the final sample lands cleanly on zero without any click.
    let fade_n = ((sr * 0.003) as usize).min(out.len());
    if fade_n > 1 {
        let start = out.len() - fade_n;
        let denom = (fade_n - 1) as f32;
        for i in 0..fade_n {
            out[start + i] *= 1.0 - (i as f32 / denom);
        }
    }

    let peak = out.iter().copied().map(f32::abs).fold(0.0_f32, f32::max);
    if peak > 0.0 {
        let scale = WRONG_LANGUAGE_CHIME_VOLUME / peak;
        for sample in &mut out {
            *sample *= scale;
        }
    }
    out
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    #[test]
    fn chime_lengths_and_bounds() {
        let start = start_chime();
        let stop = stop_chime();
        let expected_len = (44_100.0 * 0.12_f32) as usize + (44_100.0 * 0.16_f32) as usize;
        assert_eq!(start.len(), expected_len);
        assert_eq!(stop.len(), expected_len);
        assert!(start.iter().all(|&s| s.abs() <= CHIME_VOLUME + 1e-6));
        assert!(start[0].abs() < 1e-6);
        assert!(start[start.len() - 1].abs() < 1e-4);

        let padded = with_lead_silence(stop.clone(), 140);
        let expected_lead = (44_100_u64 * 140 / 1000) as usize;
        assert_eq!(padded.len(), expected_lead + stop.len());
        assert!(padded[..expected_lead].iter().all(|&s| s == 0.0));
        assert_eq!(&padded[expected_lead..], stop.as_slice());

        let warn = wrong_language_chime();
        assert!(!warn.is_empty());
        assert!(
            warn.iter()
                .all(|&s| s.abs() <= WRONG_LANGUAGE_CHIME_VOLUME + 1e-6)
        );
        let warn_peak = warn.iter().copied().map(f32::abs).fold(0.0_f32, f32::max);
        assert!((warn_peak - WRONG_LANGUAGE_CHIME_VOLUME).abs() < 1e-5);
        assert!(warn[0].abs() < 1e-6);
        assert!(warn[warn.len() - 1].abs() < 1e-6);
    }
}
