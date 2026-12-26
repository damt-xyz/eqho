//! Anti-aliased Blackman-windowed sinc FIR resampler for mono `f32` PCM audio.
//!
//! Replaces naive point-decimation / linear interpolation when converting standard
//! 44.1 kHz / 48 kHz / 96 kHz OS microphone streams and audio files down to 16 kHz,
//! preventing high-frequency sibilant aliasing (> 8 kHz folding into speech bands) and
//! packet-boundary phase discontinuities.

use std::f64::consts::PI;

/// Number of output-domain zero-crossings per side of the sinc kernel.
/// At 48 kHz -> 16 kHz (`ratio = 3.0`), `half_len = 24` (49 taps), yielding > 55 dB
/// stopband attenuation above Nyquist.
const KERNEL_LOBES: f64 = 8.0;

/// Fractional cutoff relative to `min(src_rate, dst_rate) / 2` (0.90 = 7.2 kHz at 16 kHz).
const CUTOFF_FRAC: f64 = 0.90;

/// The filter for one pair of rates. `src_rate / dst_rate` is a fraction, so the filter only has
/// as many different positions as its denominator (1 for 48 kHz, 160 for 44.1 kHz). Calculating
/// them once instead of for every sample makes reading an hour of audio take a second.
#[derive(Debug, Clone)]
struct Kernel {
    /// The rates in lowest terms: one step in the output is `num / den` samples of the input.
    num: usize,
    den: usize,
    half_len: usize,
    /// `2 * half_len` weights for every position. Each group adds up to 1.
    weights: Vec<f32>,
}

impl Kernel {
    fn new(src_rate: u32, dst_rate: u32) -> Self {
        let divisor = gcd(src_rate, dst_rate).max(1);
        let (num, den) = ((src_rate / divisor) as usize, (dst_rate / divisor) as usize);
        let ratio = f64::from(src_rate) / f64::from(dst_rate);
        let cutoff_norm = if dst_rate < src_rate { CUTOFF_FRAC / ratio } else { 1.0 };
        let half_len = ((KERNEL_LOBES * ratio.max(1.0)).ceil() as usize).clamp(8, 64);
        let mut weights = Vec::with_capacity(den * half_len * 2);
        for phase in 0..den {
            let offset = phase as f64 / den as f64;
            let group: Vec<f64> = (0..half_len * 2)
                .map(|k| {
                    let distance = offset + half_len as f64 - 1.0 - k as f64;
                    blackman_sinc(distance, half_len as f64, cutoff_norm)
                })
                .collect();
            let sum: f64 = group.iter().sum();
            let scale = if sum.abs() > 1e-12 { 1.0 / sum } else { 0.0 };
            weights.extend(group.iter().map(|w| (w * scale) as f32));
        }
        Self { num, den, half_len, weights }
    }

    /// One output sample at `center + phase / den`. Needs `half_len - 1` samples before `center`
    /// and `half_len` after it.
    #[inline]
    fn sample(&self, buf: &[f32], center: usize, phase: usize) -> f32 {
        const LANES: usize = 8;
        let taps = self.half_len * 2;
        let weights = &self.weights[phase * taps..(phase + 1) * taps];
        let first = center + 1 - self.half_len;
        let input = &buf[first..first + taps];
        // Eight sums side by side, which the compiler turns into vector instructions.
        let mut sums = [0.0_f32; LANES];
        let mut input_groups = input.chunks_exact(LANES);
        let mut weight_groups = weights.chunks_exact(LANES);
        for (xs, ws) in input_groups.by_ref().zip(weight_groups.by_ref()) {
            for lane in 0..LANES {
                sums[lane] += xs[lane] * ws[lane];
            }
        }
        let rest: f32 = input_groups
            .remainder()
            .iter()
            .zip(weight_groups.remainder())
            .map(|(x, w)| x * w)
            .sum();
        sums.iter().sum::<f32>() + rest
    }

    /// The position after `(center, phase)`.
    #[inline]
    fn advance(&self, center: usize, phase: usize) -> (usize, usize) {
        let next = phase + self.num;
        (center + next / self.den, next % self.den)
    }
}

fn gcd(a: u32, b: u32) -> u32 {
    if b == 0 { a } else { gcd(b, a % b) }
}

/// Resamples a recording that arrives in blocks. The result is the same as [`resample_mono`] of
/// the whole recording, without ever holding more than a block of it.
#[derive(Debug, Clone)]
pub struct BlockResampler {
    /// `None` when both rates are the same.
    kernel: Option<Kernel>,
    ratio: f64,
    buf: Vec<f32>,
    center: usize,
    phase: usize,
    taken: usize,
    given: usize,
}

impl BlockResampler {
    #[must_use]
    pub fn new(src_rate: u32, dst_rate: u32) -> Self {
        let same = src_rate == dst_rate || src_rate == 0 || dst_rate == 0;
        Self {
            kernel: (!same).then(|| Kernel::new(src_rate, dst_rate)),
            ratio: if same { 1.0 } else { f64::from(src_rate) / f64::from(dst_rate) },
            buf: Vec::new(),
            center: 0,
            phase: 0,
            taken: 0,
            given: 0,
        }
    }

    /// Add the next block to the recording and what is ready of the result to `out`.
    pub fn push(&mut self, input: &[f32], out: &mut Vec<f32>) {
        let Some(kernel) = &self.kernel else {
            out.extend_from_slice(input);
            return;
        };
        let Some(&first) = input.first() else {
            return;
        };
        if self.taken == 0 {
            // The recording goes on with its first sample before the start.
            self.buf.resize(kernel.half_len, first);
            self.center = kernel.half_len;
        }
        self.taken += input.len();
        self.buf.extend_from_slice(input);
        while self.center + kernel.half_len < self.buf.len() {
            out.push(kernel.sample(&self.buf, self.center, self.phase));
            self.given += 1;
            (self.center, self.phase) = kernel.advance(self.center, self.phase);
        }
        let used = (self.center + 1).saturating_sub(kernel.half_len).min(self.buf.len());
        if used >= 4_096 {
            self.buf.drain(..used);
            self.center -= used;
        }
    }

    /// The recording is over: add the rest of the result to `out`.
    pub fn finish(mut self, out: &mut Vec<f32>) {
        let (Some(kernel), Some(&last)) = (&self.kernel, self.buf.last()) else {
            return;
        };
        let whole = ((self.taken as f64 / self.ratio).round() as usize).max(usize::from(self.taken == 1));
        while self.given < whole {
            // And it goes on with its last sample after the end.
            let needed = self.center + kernel.half_len + 1;
            if self.buf.len() < needed {
                self.buf.resize(needed, last);
            }
            out.push(kernel.sample(&self.buf, self.center, self.phase));
            self.given += 1;
            (self.center, self.phase) = kernel.advance(self.center, self.phase);
        }
        let extra = self.given - whole;
        out.truncate(out.len().saturating_sub(extra));
    }
}

/// Stateful streaming anti-aliased mono resampler that maintains continuous filter history
/// and exact fractional phase across arbitrary-sized OS capture packets.
#[derive(Debug, Clone)]
pub struct StreamingResampler {
    /// `None` when both rates are the same.
    kernel: Option<Kernel>,
    buf: Vec<f32>,
    center: usize,
    phase: usize,
}

impl StreamingResampler {
    /// Creates a new streaming resampler from `src_rate` Hz to `dst_rate` Hz.
    #[must_use]
    pub fn new(src_rate: u32, dst_rate: u32) -> Self {
        if src_rate == 0 || dst_rate == 0 || src_rate == dst_rate {
            return Self { kernel: None, buf: Vec::new(), center: 0, phase: 0 };
        }
        let kernel = Kernel::new(src_rate, dst_rate);
        // Pre-pad with `half_len` silent samples so the very first captured sample is centered
        // cleanly at `center = half_len` with ~0.5 ms causal group delay at 48 kHz.
        let half_len = kernel.half_len;
        let mut buf = Vec::with_capacity(half_len * 4 + 1024);
        buf.resize(half_len, 0.0);
        Self { kernel: Some(kernel), buf, center: half_len, phase: 0 }
    }

    /// Feeds the next mono capture packet and returns all newly ready output samples.
    pub fn process(&mut self, input: &[f32]) -> Vec<f32> {
        if input.is_empty() {
            return Vec::new();
        }
        let Some(kernel) = &self.kernel else {
            return input.to_vec();
        };
        self.buf.extend_from_slice(input);
        let est = input.len() * kernel.den / kernel.num + 2;
        let mut out = Vec::with_capacity(est);
        self.drain_available(&mut out);
        out
    }

    /// Flushes remaining buffered tail samples at end-of-stream.
    pub fn flush(&mut self) -> Vec<f32> {
        let Some(half_len) = self.kernel.as_ref().map(|k| k.half_len) else {
            return Vec::new();
        };
        self.buf.resize(self.buf.len() + half_len + 2, 0.0);
        let mut out = Vec::with_capacity(half_len + 4);
        self.drain_available(&mut out);
        out
    }

    fn drain_available(&mut self, out: &mut Vec<f32>) {
        let Some(kernel) = &self.kernel else {
            return;
        };
        while self.center + kernel.half_len + usize::from(self.phase > 0) < self.buf.len() {
            out.push(kernel.sample(&self.buf, self.center, self.phase));
            (self.center, self.phase) = kernel.advance(self.center, self.phase);
        }

        let consumed = self.center.saturating_sub(kernel.half_len + 1).min(self.buf.len());
        if consumed >= 256 {
            self.buf.drain(..consumed);
            self.center -= consumed;
        }
    }
}

/// One-shot anti-aliased mono resampler for complete audio buffers (WAV/MP3/M4A files and chimes).
#[must_use]
pub fn resample_mono(input: &[f32], src_rate: u32, dst_rate: u32) -> Vec<f32> {
    if input.is_empty() || src_rate == 0 || dst_rate == 0 {
        return Vec::new();
    }
    if src_rate == dst_rate {
        return input.to_vec();
    }
    let estimate = input.len() as f64 * f64::from(dst_rate) / f64::from(src_rate);
    let mut out = Vec::with_capacity(estimate as usize + 256);
    let mut resampler = BlockResampler::new(src_rate, dst_rate);
    resampler.push(input, &mut out);
    resampler.finish(&mut out);
    out
}

#[inline]
fn blackman_sinc(d: f64, half_f: f64, cutoff_norm: f64) -> f64 {
    if d.abs() >= half_f {
        return 0.0;
    }
    let x = d * cutoff_norm;
    let sinc = if x.abs() < 1e-9 {
        1.0
    } else {
        let px = PI * x;
        px.sin() / px
    };
    let u = (d + half_f) / (2.0 * half_f);
    let win = 0.42 - 0.50 * (2.0 * PI * u).cos() + 0.08 * (4.0 * PI * u).cos();
    sinc * win
}

#[cfg(test)]
mod tests {
    use super::*;

    fn rms(xs: &[f32]) -> f64 {
        if xs.is_empty() {
            return 0.0;
        }
        let sum: f64 = xs.iter().map(|&x| f64::from(x) * f64::from(x)).sum();
        (sum / xs.len() as f64).sqrt()
    }

    /// The filter written out for one sample at a time, slow but easy to check.
    fn by_the_book(input: &[f32], src_rate: u32, dst_rate: u32) -> Vec<f32> {
        let ratio = f64::from(src_rate) / f64::from(dst_rate);
        let cutoff = if dst_rate < src_rate { CUTOFF_FRAC / ratio } else { 1.0 };
        let half = ((KERNEL_LOBES * ratio.max(1.0)).ceil() as isize).clamp(8, 64);
        (0..(input.len() as f64 / ratio).round() as usize)
            .map(|i| {
                let pos = i as f64 * ratio;
                let center = pos.floor() as isize;
                let (mut acc, mut sum) = (0.0, 0.0);
                for k in center - half + 1..=center + half {
                    let w = blackman_sinc(pos - k as f64, half as f64, cutoff);
                    acc += f64::from(input[k.clamp(0, input.len() as isize - 1) as usize]) * w;
                    sum += w;
                }
                (acc / sum) as f32
            })
            .collect()
    }

    fn noise(len: usize) -> Vec<f32> {
        let mut state = 0x1234_5678_u32;
        (0..len)
            .map(|_| {
                state = state.wrapping_mul(1_664_525).wrapping_add(1_013_904_223);
                (state >> 8) as f32 / 8_388_608.0 - 1.0
            })
            .collect()
    }

    #[test]
    fn the_table_gives_the_same_sound_as_the_formula() {
        for rate in [8_000, 11_025, 22_050, 32_000, 44_100, 48_000, 96_000] {
            for len in [2, 7, 1_000, 5_003] {
                let input = noise(len);
                let expected = by_the_book(&input, rate, 16_000);
                let got = resample_mono(&input, rate, 16_000);
                assert_eq!(got.len(), expected.len(), "{rate} Hz, {len} samples");
                for (i, (a, b)) in got.iter().zip(&expected).enumerate() {
                    assert!((a - b).abs() < 2e-5, "{rate} Hz, {len} samples, at {i}: {a} and {b}");
                }
            }
        }
    }

    #[test]
    fn blocks_give_exactly_the_same_as_the_whole_recording() {
        let input = noise(60_000);
        for rate in [8_000, 16_000, 44_100, 48_000] {
            let whole = resample_mono(&input, rate, 16_000);
            for sizes in [[1, 2, 3], [1_024, 1_024, 1_024], [5_760, 17, 40_000]] {
                let mut resampler = BlockResampler::new(rate, 16_000);
                let (mut out, mut at, mut turn) = (Vec::new(), 0, 0);
                while at < input.len() {
                    let end = (at + sizes[turn % 3]).min(input.len());
                    resampler.push(&input[at..end], &mut out);
                    (at, turn) = (end, turn + 1);
                }
                resampler.finish(&mut out);
                assert!(out == whole, "{rate} Hz in blocks of {sizes:?}");
            }
        }
    }

    #[test]
    fn preserves_dc_and_passband_speech_tone() {
        let dc = vec![0.42_f32; 4800];
        let out_dc = resample_mono(&dc, 48_000, 16_000);
        assert_eq!(out_dc.len(), 1600);
        for &s in &out_dc {
            assert!((s - 0.42).abs() < 1e-5, "DC drift: {s}");
        }

        // 1 kHz voice-band tone at 48 kHz -> 16 kHz must retain > 99% amplitude.
        let src: Vec<f32> = (0..48_000)
            .map(|i| (2.0 * PI * 1000.0 * (i as f64) / 48_000.0).sin() as f32)
            .collect();
        let out = resample_mono(&src, 48_000, 16_000);
        assert_eq!(out.len(), 16_000);
        let mid_rms = rms(&out[200..15_800]);
        let expected_rms = (0.5_f64).sqrt();
        assert!(
            (mid_rms - expected_rms).abs() < 0.01,
            "1 kHz passband attenuated: got {mid_rms}, expected ~{expected_rms}"
        );
    }

    #[test]
    fn suppresses_ultrasonic_aliasing_above_nyquist() {
        // 14 kHz tone at 48 kHz would fold directly to a full-amplitude 2 kHz ghost tone under
        // naive 3:1 point-decimation. Blackman-sinc must attenuate it by > 45 dB (< 0.004 RMS).
        let src: Vec<f32> = (0..48_000)
            .map(|i| (2.0 * PI * 14_000.0 * (i as f64) / 48_000.0).sin() as f32)
            .collect();
        let out = resample_mono(&src, 48_000, 16_000);
        let alias_rms = rms(&out[200..15_800]);
        assert!(
            alias_rms < 0.004,
            "14 kHz alias energy leaked into 16 kHz speech band: RMS={alias_rms}"
        );
    }

    #[test]
    fn streaming_matches_exact_rate_across_irregular_packets() {
        // Feed 1.0 s of 44.1 kHz audio in irregular 441- and 448-frame WASAPI-style packets
        // plus a 14 kHz alias tone mixed with a 1 kHz voice tone.
        let src: Vec<f32> = (0..44_100)
            .map(|i| {
                let t = (i as f64) / 44_100.0;
                ((2.0 * PI * 1000.0 * t).sin() * 0.5 + (2.0 * PI * 14_000.0 * t).sin() * 0.5) as f32
            })
            .collect();

        let mut rs = StreamingResampler::new(44_100, 16_000);
        let mut streamed = Vec::new();
        let mut pos = 0;
        let mut toggle = false;
        while pos < src.len() {
            let step = if toggle { 448 } else { 441 };
            toggle = !toggle;
            let end = (pos + step).min(src.len());
            streamed.extend(rs.process(&src[pos..end]));
            pos = end;
        }
        streamed.extend(rs.flush());

        // Total length must be right around 16,000 samples (within a handful of samples).
        assert!(
            (streamed.len() as isize - 16_000).abs() <= 4,
            "unexpected streamed length: {}",
            streamed.len()
        );
        // Only the 0.5-amplitude 1 kHz sine should survive (RMS ~ 0.5 / sqrt(2) = 0.3535).
        let mid_rms = rms(&streamed[200..15_600]);
        let expected = 0.5 / 2.0_f64.sqrt();
        assert!(
            (mid_rms - expected).abs() < 0.015,
            "streaming anti-alias mismatch: got {mid_rms}, expected ~{expected}"
        );
    }

    #[test]
    fn passthrough_and_edge_cases_are_safe() {
        assert!(resample_mono(&[], 48_000, 16_000).is_empty());
        assert_eq!(resample_mono(&[0.25, -0.5], 16_000, 16_000), vec![0.25, -0.5]);
        assert_eq!(resample_mono(&[0.75], 48_000, 16_000), vec![0.75]);

        let mut rs = StreamingResampler::new(16_000, 16_000);
        assert_eq!(rs.process(&[0.1, 0.2]), vec![0.1, 0.2]);
        assert!(rs.flush().is_empty());
    }
}
