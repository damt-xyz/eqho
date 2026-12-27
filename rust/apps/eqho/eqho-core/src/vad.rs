//! Adaptive VAD, bounded phrase segmenter, block assembler, voice features,
//! waveform downsampling, and hallucination gating.

use std::collections::VecDeque;
use std::f32::consts::PI;

pub const SAMPLE_RATE: usize = 16_000;
pub const CHUNK_DURATION_S: f64 = 0.5;
pub const CHUNK_SAMPLES: usize = 8_000;
/// Finer 250 ms audio chunk size used by the coordinator so Live delivery reacts rapidly to
/// short natural pauses without waiting for multiple 500 ms chunks.
pub const FINE_CHUNK_SAMPLES: usize = 4_000;
pub const WAVE_BLOCK_SAMPLES: usize = 800;
pub const WAVE_POINTS: usize = 48;

pub const SILENCE_THRESHOLD: f32 = 0.003;
pub const VAD_THRESHOLD_MIN: f32 = 0.0004;
pub const VAD_NOISE_MULTIPLIER: f32 = 3.5;
/// The last 4 s (16 chunks of 250 ms) decide whether the sound is steady. Steady means the loudest
/// chunk is at most this many times the quietest. Measured: a fan or hiss stays near 1.1, and the
/// evenest 4 s in 416 recordings of real speech (32 languages) reach 1.52. A window of 2 s is too
/// short, because half of those recordings fall below 1.6 somewhere.
const VAD_STEADY_CHUNKS: usize = 16;
const VAD_STEADY_RATIO: f32 = 1.4;
/// How fast the noise floor rises per chunk. Steady noise is learned within seconds. Sound that
/// changes is probably speech, so it must hardly raise the floor: otherwise a quiet voice pushes
/// the gate above itself after a few seconds without a pause and the rest is lost.
const VAD_RISE_STEADY: f32 = 0.15;
const VAD_RISE_CHANGING: f32 = 0.002;
/// While somebody speaks, softer syllables count down to this share of the gate, but never closer
/// to the noise floor than the second factor, and never as low as a TV (`VAD_VOICE_SHARE`).
const VAD_HOLD_SHARE: f32 = 0.5;
const VAD_HOLD_NOISE_MULTIPLIER: f32 = 2.0;
/// Sound this far below the speaker's own voice (-26 dB) is somebody else or a TV across the room.
/// It scales with the microphone, so a quiet microphone is not affected.
const VAD_VOICE_SHARE: f32 = 0.05;
/// The remembered voice level fades by half in about 11 s.
const VAD_VOICE_DECAY: f32 = 0.985;
pub const SILENCE_TIMEOUT_S: f64 = 1.2;
/// Live delivery: pause that ends a short phrase. Fragments need context, so a brief breath must
/// not end them.
pub const LIVE_SILENCE_TIMEOUT_S: f64 = 0.75;
/// Live delivery: pause that ends a phrase with at least `LIVE_LONG_PHRASE_S` of speech. Waiting
/// longer mostly runs into `LIVE_MAX_PHRASE_S`, because fluent speakers rarely pause for longer.
pub const LIVE_LONG_PHRASE_SILENCE_TIMEOUT_S: f64 = 0.5;
pub const LIVE_LONG_PHRASE_S: f64 = 6.0;
/// Soft pause commit threshold in Live mode after continuous speech exceeds this duration.
pub const LIVE_SOFT_FLUSH_S: f64 = 7.5;
/// Maximum continuous speech duration before forcing a Live delivery flush.
pub const LIVE_MAX_PHRASE_S: f64 = 12.0;
/// How far back a forced Live flush looks for a quiet moment to cut at, instead of mid-word.
const LIVE_CUT_SEARCH_S: f64 = 3.0;
/// Length of the quiet moment (50 ms).
const LIVE_CUT_WINDOW_SAMPLES: usize = 800;
pub const MIN_PHRASE_DURATION_S: f64 = 0.4;
/// Shorter minimum duration accepted when flushing an active utterance on stop so a quick final
/// 1-2 word ending spoken right before pressing the hotkey is not discarded.
pub const STOP_MIN_PHRASE_DURATION_S: f64 = 0.20;
pub const PARTIAL_INTERVAL_S: f64 = 1.0;
pub const LIVE_PARTIAL_INTERVAL_S: f64 = 0.75;
pub const PARTIAL_TAIL_SECONDS: f64 = 10.0;
pub const PARTIAL_MAX_INFER_S: f64 = 1.5;

pub const NEAR_SILENCE_FACTOR: f32 = 1.5;
pub const NO_SPEECH_PROB_MAX: f32 = 0.6;
/// Unconditional no-speech ceiling: when Whisper itself is >80% certain a segment contains no
/// speech, drop it even if its token logprob is high (typical of YouTube outro hallucinations).
pub const NO_SPEECH_PROB_HARD_MAX: f32 = 0.80;
pub const AVG_LOGPROB_MIN: f32 = -1.0;

pub const HALLUCINATION_BLOCKLIST: &[&str] = &[
    "thank you",
    "thank you very much",
    "thank you so much",
    "thanks",
    "thanks for watching",
    "thank you for watching",
    "thanks for listening",
    "thank you for listening",
    "see you soon",
    "see you next time",
    "see you later",
    "see you in the next video",
    "please subscribe",
    "like and subscribe",
    "subscribe",
    "you",
    "bye",
    "bye-bye",
    "bye bye",
    "goodbye",
    "the end",
    "so",
    "subtitles by the amara.org community",
    "благодаря",
    "благодарам",
    "благодаря за гледането",
    "благодаря ви за вниманието",
    "спасибо",
    "спасибо за просмотр",
    "дякую",
    "дякую за перегляд",
    "субтитрувальниця оля шор",
    "оля шор",
    "продолжение следует",
    "[blank_audio]",
    "[music]",
    "(music)",
    "1",
    "2",
];

/// Phrases that are overwhelmingly YouTube-outro Whisper silence hallucinations when emitted on
/// low-speech-probability segments (even inside longer multi-segment clips).
const OUTRO_HALLUCINATIONS: &[&str] = &[
    "thank you",
    "thank you very much",
    "thank you so much",
    "thanks for watching",
    "thank you for watching",
    "thanks for listening",
    "thank you for listening",
    "see you soon",
    "see you next time",
    "see you in the next video",
    "please subscribe",
    "like and subscribe",
    "bye-bye",
    "bye bye",
    "the end",
    "subtitles by the amara.org community",
    "благодаря",
    "благодаря за гледането",
    "благодаря ви за вниманието",
    "спасибо за просмотр",
    "дякую за перегляд",
    "субтитрувальниця оля шор",
    "продолжение следует",
    "[blank_audio]",
    "[music]",
    "(music)",
];

/// Notorious Whisper training-data subtitle-credit artifacts (especially in Slavic & multilingual
/// models) that NEVER appear in normal dictation and should always be stripped from segments.
const SUBTITLE_CREDIT_SUBSTRINGS: &[&str] = &[
    "субтитрувальниця оля шор",
    "оля шор субтитрувальниця",
    "субтитрувальниця",
    "оля шор",
    "субтитры создавал",
    "субтитры сделал",
    "редактор субтитров",
    "subtitles by the amara.org community",
    "amara.org",
];

const FFT_N: usize = 1024;

/// Reassembles small mic blocks (e.g. 50 ms / 800 samples) into exact
/// `chunk_samples` (default 8000 / 0.5 s) chunks without losing residual samples.
#[derive(Debug, Clone)]
pub struct BlockAssembler {
    chunk_samples: usize,
    buf: Vec<f32>,
}

impl Default for BlockAssembler {
    fn default() -> Self {
        Self::new(CHUNK_SAMPLES)
    }
}

impl BlockAssembler {
    pub fn new(chunk_samples: usize) -> Self {
        let cap = chunk_samples.max(1);
        Self {
            chunk_samples: cap,
            buf: Vec::with_capacity(cap * 2),
        }
    }

    pub fn push(&mut self, block: &[f32]) -> Vec<Vec<f32>> {
        self.buf.extend_from_slice(block);
        let mut chunks = Vec::new();
        while self.buf.len() >= self.chunk_samples {
            let chunk: Vec<f32> = self.buf.drain(..self.chunk_samples).collect();
            chunks.push(chunk);
        }
        chunks
    }

    pub fn flush(&mut self) -> Vec<f32> {
        std::mem::take(&mut self.buf)
    }

    pub fn buffered_len(&self) -> usize {
        self.buf.len()
    }
}

/// Adaptive energy-based VAD threshold tracker.
#[derive(Debug, Clone)]
pub struct AdaptiveVad {
    noise_floor: Option<f32>,
    sensitivity: f32,
    threshold: f32,
    recent: VecDeque<f32>,
    voice_level: f32,
}

impl Default for AdaptiveVad {
    fn default() -> Self {
        Self::new(1.0)
    }
}

impl AdaptiveVad {
    pub fn new(sensitivity: f32) -> Self {
        let sens = sanitize_sensitivity(sensitivity);
        Self {
            noise_floor: None,
            sensitivity: sens,
            threshold: SILENCE_THRESHOLD / sens,
            recent: VecDeque::with_capacity(VAD_STEADY_CHUNKS + 1),
            voice_level: 0.0,
        }
    }

    pub fn set_sensitivity(&mut self, sensitivity: f32) {
        self.sensitivity = sanitize_sensitivity(sensitivity);
    }

    pub fn sensitivity(&self) -> f32 {
        self.sensitivity
    }

    pub fn noise_floor(&self) -> Option<f32> {
        self.noise_floor
    }

    pub fn threshold(&self) -> f32 {
        self.threshold
    }

    pub fn update(&mut self, rms: f32) -> f32 {
        let rms = if rms.is_finite() { rms.max(0.0) } else { 0.0 };
        // Only a level held for two chunks can be a voice. One bump on the table is over sooner.
        let held = rms.min(self.recent.back().copied().unwrap_or(0.0));
        self.voice_level = held.max(self.voice_level * VAD_VOICE_DECAY);
        self.recent.push_back(rms);
        if self.recent.len() > VAD_STEADY_CHUNKS {
            self.recent.pop_front();
        }
        let rise = if self.is_steady() {
            VAD_RISE_STEADY
        } else {
            VAD_RISE_CHANGING
        };
        let nf = match self.noise_floor {
            None => rms,
            Some(prev) if rms < prev => rms,
            Some(prev) => prev + (rms - prev) * rise,
        };
        self.noise_floor = Some(nf);
        let raw_gate = (nf * VAD_NOISE_MULTIPLIER)
            .max(self.voice_level * VAD_VOICE_SHARE)
            .clamp(VAD_THRESHOLD_MIN, SILENCE_THRESHOLD);
        self.threshold = raw_gate / self.sensitivity;
        self.threshold
    }

    /// Level that keeps a phrase going once it has started.
    pub fn hold_threshold(&self) -> f32 {
        let above_noise = self.noise_floor.unwrap_or(0.0) * VAD_HOLD_NOISE_MULTIPLIER;
        (self.threshold * VAD_HOLD_SHARE)
            .max(above_noise)
            .max(self.voice_level * VAD_VOICE_SHARE)
            .min(self.threshold)
    }

    fn is_steady(&self) -> bool {
        let quietest = self.recent.iter().copied().fold(f32::INFINITY, f32::min);
        let loudest = self.recent.iter().copied().fold(0.0, f32::max);
        self.recent.len() == VAD_STEADY_CHUNKS && loudest <= quietest * VAD_STEADY_RATIO
    }
}

fn sanitize_sensitivity(sensitivity: f32) -> f32 {
    if sensitivity.is_finite() {
        sensitivity.clamp(0.5, 2.0)
    } else {
        1.0
    }
}

#[derive(Debug, Clone, PartialEq)]
pub enum VadEvent {
    PartialReady(Vec<f32>),
    PhraseReady {
        audio: Vec<f32>,
        peak_rms: f32,
        threshold: f32,
    },
}

/// Bounded speech/silence phrase segmenter with pre-roll ring buffer and max
/// phrase duration cap.
#[derive(Debug, Clone)]
pub struct PhraseSegmenter {
    vad: AdaptiveVad,
    max_preroll_chunks: usize,
    max_phrase_samples: usize,
    live_mode: bool,
    preroll: VecDeque<Vec<f32>>,
    chunks: Vec<Vec<f32>>,
    total_samples: usize,
    utterance_peak: f32,
    is_speaking: bool,
    speech_s: f64,
    silence_s: f64,
    since_partial_s: f64,
}

impl Default for PhraseSegmenter {
    fn default() -> Self {
        Self::new(1.0, 2, 30.0)
    }
}

impl PhraseSegmenter {
    pub fn new(sensitivity: f32, max_preroll_chunks: usize, max_phrase_s: f64) -> Self {
        let max_phrase_samples = ((max_phrase_s.max(1.0)) * SAMPLE_RATE as f64).round() as usize;
        Self {
            vad: AdaptiveVad::new(sensitivity),
            max_preroll_chunks,
            max_phrase_samples,
            live_mode: false,
            preroll: VecDeque::with_capacity(max_preroll_chunks + 1),
            chunks: Vec::new(),
            total_samples: 0,
            utterance_peak: 0.0,
            is_speaking: false,
            speech_s: 0.0,
            silence_s: 0.0,
            since_partial_s: 0.0,
        }
    }

    /// Enable or disable snappy Live delivery segmentation (shorter pause timeout & continuous
    /// flush cap so dictated words stream into the target app without multi-second lag).
    pub fn set_live_mode(&mut self, live: bool) {
        self.live_mode = live;
    }

    pub fn is_live_mode(&self) -> bool {
        self.live_mode
    }

    pub fn set_sensitivity(&mut self, sensitivity: f32) {
        self.vad.set_sensitivity(sensitivity);
    }

    pub fn noise_floor(&self) -> Option<f32> {
        self.vad.noise_floor()
    }

    pub fn threshold(&self) -> f32 {
        self.vad.threshold()
    }

    pub fn is_speaking(&self) -> bool {
        self.is_speaking
    }

    pub fn buffered_samples(&self) -> usize {
        if self.is_speaking {
            self.total_samples
        } else {
            self.preroll.iter().map(Vec::len).sum()
        }
    }

    pub fn push_chunk(&mut self, chunk: &[f32]) -> Vec<VadEvent> {
        let mut events = Vec::new();
        if chunk.is_empty() {
            return events;
        }

        let rms = chunk_rms(chunk);
        let threshold = self.vad.update(rms);
        let chunk_dur = chunk.len() as f64 / SAMPLE_RATE as f64;
        let gate = if self.is_speaking {
            self.vad.hold_threshold()
        } else {
            threshold
        };

        if rms > gate {
            self.silence_s = 0.0;
            if !self.is_speaking {
                self.is_speaking = true;
                self.speech_s = 0.0;
                self.since_partial_s = 0.0;
                while let Some(pre) = self.preroll.pop_front() {
                    let pre_rms = chunk_rms(&pre);
                    self.utterance_peak = self.utterance_peak.max(pre_rms);
                    self.total_samples += pre.len();
                    self.chunks.push(pre);
                }
            }

            self.chunks.push(chunk.to_vec());
            self.total_samples += chunk.len();
            self.utterance_peak = self.utterance_peak.max(rms);
            self.speech_s += chunk_dur;
            self.since_partial_s += chunk_dur;

            let effective_max_samples = if self.live_mode {
                self.max_phrase_samples
                    .min((LIVE_MAX_PHRASE_S * SAMPLE_RATE as f64).round() as usize)
            } else {
                self.max_phrase_samples
            };
            let buf_duration = self.total_samples as f64 / SAMPLE_RATE as f64;
            let live_soft_dip = self.live_mode
                && buf_duration >= LIVE_SOFT_FLUSH_S
                && rms < threshold * 1.15;
            if self.total_samples >= effective_max_samples || live_soft_dip {
                let rest = if self.live_mode && !live_soft_dip {
                    self.split_off_at_quietest()
                } else {
                    Vec::new()
                };
                if let Some(ev) = self.emit_phrase(threshold) {
                    events.push(ev);
                }
                self.resume_with(&rest);
                return events;
            }

            let partial_interval = if self.live_mode {
                LIVE_PARTIAL_INTERVAL_S
            } else {
                PARTIAL_INTERVAL_S
            };
            if self.speech_s > 1.0 && self.since_partial_s >= partial_interval {
                self.since_partial_s = 0.0;
                let tail_chunks = ((PARTIAL_TAIL_SECONDS / chunk_dur.max(0.1)).round() as usize).max(1);
                let start = self.chunks.len().saturating_sub(tail_chunks);
                let partial_audio = concat_chunks(&self.chunks[start..]);
                events.push(VadEvent::PartialReady(partial_audio));
            }
        } else if self.is_speaking {
            self.chunks.push(chunk.to_vec());
            self.total_samples += chunk.len();
            self.utterance_peak = self.utterance_peak.max(rms);
            self.silence_s += chunk_dur;

            let spoken_s = self.total_samples as f64 / SAMPLE_RATE as f64 - self.silence_s;
            let silence_timeout = if self.live_mode && spoken_s >= LIVE_LONG_PHRASE_S {
                LIVE_LONG_PHRASE_SILENCE_TIMEOUT_S
            } else if self.live_mode {
                LIVE_SILENCE_TIMEOUT_S
            } else {
                SILENCE_TIMEOUT_S
            };
            let effective_max_samples = if self.live_mode {
                self.max_phrase_samples
                    .min((LIVE_MAX_PHRASE_S * SAMPLE_RATE as f64).round() as usize)
            } else {
                self.max_phrase_samples
            };
            if self.total_samples >= effective_max_samples || self.silence_s >= silence_timeout {
                let buf_duration = self.total_samples as f64 / SAMPLE_RATE as f64;
                if buf_duration >= MIN_PHRASE_DURATION_S {
                    if let Some(ev) = self.emit_phrase(threshold) {
                        events.push(ev);
                    }
                } else {
                    self.reset_phrase();
                }
            }
        } else {
            if self.max_preroll_chunks > 0 {
                if self.preroll.len() == self.max_preroll_chunks {
                    self.preroll.pop_front();
                }
                self.preroll.push_back(chunk.to_vec());
            }
        }

        events
    }

    pub fn flush_on_stop(&mut self) -> Option<VadEvent> {
        let threshold = self.vad.threshold();
        if self.is_speaking {
            let buf_duration = self.total_samples as f64 / SAMPLE_RATE as f64;
            if buf_duration >= STOP_MIN_PHRASE_DURATION_S
                && self.utterance_peak >= threshold * NEAR_SILENCE_FACTOR
            {
                return self.emit_phrase(threshold);
            }
            self.reset_phrase();
            return None;
        }

        if self.preroll.is_empty() {
            return None;
        }
        let pre_chunks: Vec<Vec<f32>> = self.preroll.drain(..).collect();
        let peak_rms = pre_chunks.iter().map(|c| chunk_rms(c)).fold(0.0_f32, f32::max);
        // Never flush pure-silence preroll to Whisper on stop — that is a primary trigger for
        // phantom "Thank you." / "See you soon." hallucinations.
        if peak_rms < threshold * NEAR_SILENCE_FACTOR {
            return None;
        }
        let audio = concat_chunks(&pre_chunks);
        let buf_duration = audio.len() as f64 / SAMPLE_RATE as f64;
        if buf_duration < MIN_PHRASE_DURATION_S {
            return None;
        }
        Some(VadEvent::PhraseReady {
            audio,
            peak_rms,
            threshold,
        })
    }

    fn emit_phrase(&mut self, threshold: f32) -> Option<VadEvent> {
        if self.chunks.is_empty() {
            self.reset_phrase();
            return None;
        }
        // Trim excess leading/trailing dead silence while keeping generous tail padding (~500 ms)
        // so soft final consonants and sentence endings are never clipped before ASR decode.
        let active_gate = threshold * 0.85;
        let first_active = self.chunks.iter().position(|c| chunk_rms(c) > active_gate);
        let last_active = self.chunks.iter().rposition(|c| chunk_rms(c) > active_gate);
        let tail_pad_chunks = if self.chunks.first().is_some_and(|c| c.len() <= FINE_CHUNK_SAMPLES) {
            2
        } else {
            1
        };
        let slice = match (first_active, last_active) {
            (Some(lo), Some(hi)) => {
                let start = lo.saturating_sub(1);
                let end = (hi + 1 + tail_pad_chunks).min(self.chunks.len());
                &self.chunks[start..end]
            }
            _ => &self.chunks[..],
        };
        let audio = concat_chunks(slice);
        let peak_rms = self.utterance_peak;
        self.reset_phrase();
        Some(VadEvent::PhraseReady {
            audio,
            peak_rms,
            threshold,
        })
    }

    /// Remove and return the audio after the quietest moment of the last few seconds.
    fn split_off_at_quietest(&mut self) -> Vec<f32> {
        let mut audio = concat_chunks(&self.chunks);
        let search = (LIVE_CUT_SEARCH_S * SAMPLE_RATE as f64) as usize;
        let start = audio.len().saturating_sub(search);
        let Some((window, _)) = audio[start..]
            .chunks_exact(LIVE_CUT_WINDOW_SAMPLES)
            .map(chunk_rms)
            .enumerate()
            .min_by(|(_, a), (_, b)| a.total_cmp(b))
        else {
            return Vec::new();
        };
        let cut = start + window * LIVE_CUT_WINDOW_SAMPLES + LIVE_CUT_WINDOW_SAMPLES / 2;
        let rest = audio.split_off(cut);
        self.chunks = audio.chunks(FINE_CHUNK_SAMPLES).map(<[f32]>::to_vec).collect();
        self.total_samples = audio.len();
        rest
    }

    /// Start the next phrase with speech left over from a forced cut.
    fn resume_with(&mut self, rest: &[f32]) {
        if rest.is_empty() {
            return;
        }
        self.chunks = rest.chunks(FINE_CHUNK_SAMPLES).map(<[f32]>::to_vec).collect();
        self.total_samples = rest.len();
        self.utterance_peak = self.chunks.iter().map(|c| chunk_rms(c)).fold(0.0, f32::max);
        self.is_speaking = true;
        self.speech_s = rest.len() as f64 / SAMPLE_RATE as f64;
    }

    fn reset_phrase(&mut self) {
        self.chunks.clear();
        self.total_samples = 0;
        self.utterance_peak = 0.0;
        self.is_speaking = false;
        self.speech_s = 0.0;
        self.silence_s = 0.0;
        self.since_partial_s = 0.0;
    }
}

fn concat_chunks(chunks: &[Vec<f32>]) -> Vec<f32> {
    let total: usize = chunks.iter().map(Vec::len).sum();
    let mut out = Vec::with_capacity(total);
    for c in chunks {
        out.extend_from_slice(c);
    }
    out
}

fn chunk_rms(samples: &[f32]) -> f32 {
    if samples.is_empty() {
        return 0.0;
    }
    let sum_sq: f64 = samples.iter().map(|&x| f64::from(x) * f64::from(x)).sum();
    (sum_sq / samples.len() as f64).sqrt() as f32
}

#[derive(Debug, Clone, PartialEq)]
pub struct Segment {
    pub text: String,
    pub no_speech_prob: f32,
    pub avg_logprob: f32,
}

fn normalize_hallucination_probe(text: &str) -> String {
    text.to_lowercase()
        .trim_matches(|c: char| matches!(c, ' ' | '.' | '!' | '?' | ',' | '"' | '\'' | '…'))
        .to_owned()
}

/// Keep one copy of up to 12 characters that a model writes over and over without a space, as
/// happens in Japanese. Nobody says something five times in a row that is 24 characters long.
fn collapse_unspaced_loops(text: &str) -> String {
    const LONGEST: usize = 12;
    const MIN_REPEATS: usize = 5;
    const MIN_CHARS: usize = 24;

    let chars: Vec<char> = text.chars().collect();
    let mut out = String::with_capacity(text.len());
    let mut i = 0;
    while i < chars.len() {
        let found = (1..=LONGEST).find_map(|n| {
            let unit = chars.get(i..i + n)?;
            if unit.iter().any(|c| c.is_whitespace()) || !unit.iter().any(|c| c.is_alphabetic()) {
                return None;
            }
            let repeats = chars[i..].chunks(n).take_while(|next| *next == unit).count();
            (repeats >= MIN_REPEATS && repeats * n >= MIN_CHARS).then_some((n, repeats))
        });
        let (unit, skip) = found.map_or((1, 1), |(n, repeats)| (n, n * repeats));
        out.extend(&chars[i..i + unit]);
        i += skip;
    }
    out
}

/// Remove known Whisper subtitle-credit artifacts (e.g. `"Субтитрувальниця Оля Шор"`) case-
/// insensitively (Unicode-aware) and collapse runaway 3+-consecutive phrase repetition loops.
fn scrub_segment_hallucinations(raw: &str) -> String {
    // 1. Strip exact Unicode-lowercased subtitle-credit markers (loop in case repeated).
    let mut text = raw.trim().to_owned();
    loop {
        let low = text.to_lowercase();
        // Safe byte-offset mapping only when lowercased byte lengths match; otherwise filter by words.
        let mut matched_any = false;
        for &credit in SUBTITLE_CREDIT_SUBSTRINGS {
            if let Some(pos) = low.find(credit) {
                // Verify byte boundaries exist on `text` (valid for Cyrillic/Latin 1:1 case maps).
                if text.is_char_boundary(pos) && text.is_char_boundary(pos + credit.len()) {
                    text.replace_range(pos..pos + credit.len(), " ");
                    matched_any = true;
                    break;
                }
            }
        }
        if !matched_any {
            break;
        }
    }

    // 2. Collapse consecutive 1..=24 word Whisper decoder loops when repeated >= 3 times in a row.
    let text = collapse_unspaced_loops(&text);
    let words: Vec<&str> = text.split_whitespace().collect();
    if words.is_empty() {
        return String::new();
    }
    let norm_words: Vec<String> = words
        .iter()
        .map(|w| normalize_hallucination_probe(w))
        .collect();

    let mut out: Vec<&str> = Vec::with_capacity(words.len());
    let mut i = 0usize;
    while i < words.len() {
        let mut collapsed = false;
        for n in 1..=24 {
            if i + n * 3 <= words.len() {
                let pat = &norm_words[i..i + n];
                if pat.iter().all(|w| w.is_empty()) {
                    continue;
                }
                let mut reps = 1usize;
                while i + (reps + 1) * n <= words.len()
                    && norm_words[i + reps * n..i + (reps + 1) * n] == *pat
                {
                    reps += 1;
                }
                if reps >= 3 {
                    // A 3+ consecutive repetition is always a decoder loop, but the first copy
                    // may be real speech: keep exactly one copy of the phrase (single word or
                    // multi-word sentence alike) and drop the runaway repetitions.
                    out.extend_from_slice(&words[i..i + n]);
                    i += reps * n;
                    collapsed = true;
                    break;
                }
            }
        }
        if !collapsed {
            out.push(words[i]);
            i += 1;
        }
    }

    out.join(" ")
        .trim_matches(|c: char| matches!(c, ' ' | '\'' | '"'))
        .trim()
        .to_owned()
}

/// Apply near-silence gate, segment confidence gate, per-segment outro & subtitle-credit filter,
/// repetition-loop scrubber, and short-clip hallucination blocklist.
pub fn filter_segments(
    segments: &[Segment],
    audio_duration_s: f64,
    peak_rms: Option<f32>,
    threshold: f32,
) -> Option<String> {
    if let Some(peak) = peak_rms
        && peak < threshold * NEAR_SILENCE_FACTOR
    {
        return None;
    }

    let mut kept: Vec<String> = Vec::new();
    for s in segments {
        let t = s.text.trim();
        if t.is_empty() {
            continue;
        }
        // Unconditional high no-speech probability gate: Whisper itself says no speech was present.
        if s.no_speech_prob > NO_SPEECH_PROB_HARD_MAX {
            continue;
        }
        if s.no_speech_prob > NO_SPEECH_PROB_MAX && s.avg_logprob < AVG_LOGPROB_MIN {
            continue;
        }
        let scrubbed = scrub_segment_hallucinations(t);
        if scrubbed.is_empty() {
            continue;
        }
        // Drop known Whisper YouTube-outro hallucinations on any segment with elevated no-speech
        // probability or weak acoustic logprob (even inside longer multi-segment clips).
        let norm_seg = normalize_hallucination_probe(&scrubbed);
        if OUTRO_HALLUCINATIONS.contains(&norm_seg.as_str())
            && (s.no_speech_prob > 0.25 || s.avg_logprob < -0.55)
        {
            continue;
        }
        kept.push(scrubbed);
    }

    let spaced = kept.join(" ");
    let mut text = scrub_segment_hallucinations(&spaced);
    if text == spaced {
        // Nothing repeated: Chinese and Japanese get no spaces between their sentences.
        let parts: Vec<&str> = kept.iter().map(String::as_str).collect();
        text = crate::textproc::smart_join(&parts);
    }
    if text.is_empty() {
        return None;
    }

    if audio_duration_s < 2.5 {
        let norm = normalize_hallucination_probe(&text);
        if HALLUCINATION_BLOCKLIST.contains(&norm.as_str()) {
            return None;
        }
    }

    Some(text)
}

/// Normalized mic level for the overlay's audio indicator (calibrated so normal
/// speaking volume lands around mid-bar).
pub fn level_meter(rms: f32) -> f32 {
    if !rms.is_finite() || rms <= 0.0 {
        return 0.0;
    }
    (rms / 0.012).powf(0.6).min(1.0)
}

/// Heights for a picture of the voice. `level_meter` is at its end for any normal voice, which
/// would draw a solid block, so this one shows how far a sound is above the quietest moment of
/// the last 2 seconds. Speech always has short gaps, a fan has none and stays flat.
#[derive(Debug)]
pub struct MicWave {
    recent_db: VecDeque<f32>,
    loudest_db: f32,
}

impl Default for MicWave {
    fn default() -> Self {
        Self {
            recent_db: VecDeque::with_capacity(Self::BLOCKS),
            loudest_db: Self::MIN_LOUD_DB,
        }
    }
}

impl MicWave {
    /// 2 seconds of 50 ms blocks.
    const BLOCKS: usize = 40;
    /// Quieter sounds than this never fill the picture.
    const MIN_LOUD_DB: f32 = -32.0;

    /// The height, 0 to 1, of the next 50 ms of sound.
    pub fn next(&mut self, block: &[f32]) -> f32 {
        let len = block.len().max(1) as f32;
        let mean = block.iter().sum::<f32>() / len;
        // Some microphones sit at the end of the scale for seconds after they are opened.
        if block.is_empty() || !mean.is_finite() || mean.abs() >= 0.25 {
            return 0.0;
        }
        let power = block.iter().map(|s| (s - mean) * (s - mean)).sum::<f32>() / len;
        let db = 20.0 * power.sqrt().clamp(0.0003, 1.0).log10();
        if self.recent_db.len() == Self::BLOCKS {
            self.recent_db.pop_front();
        }
        self.recent_db.push_back(db);
        let floor = self.recent_db.iter().copied().fold(f32::INFINITY, f32::min);
        self.loudest_db = (self.loudest_db - 0.15).max(db).max(Self::MIN_LOUD_DB);
        let top = self.loudest_db.max(floor + 24.0);
        ((db - floor - 3.5) / (top - floor - 3.5)).clamp(0.0, 1.0).powf(1.5)
    }
}

/// Signed peak-preserving downsample: per bin, the sample with the largest
/// magnitude.
pub fn downsample_wave(block: &[f32], points: usize) -> Vec<f32> {
    if points == 0 {
        return Vec::new();
    }
    let n = (block.len() / points) * points;
    if n == 0 {
        return vec![0.0; points];
    }
    let bin_len = n / points;
    let mut out = Vec::with_capacity(points);
    for i in 0..points {
        let bin = &block[i * bin_len..(i + 1) * bin_len];
        let mut best = 0.0_f32;
        let mut best_abs = -1.0_f32;
        for &s in bin {
            let a = s.abs();
            if a > best_abs {
                best_abs = a;
                best = s;
            }
        }
        out.push(best);
    }
    out
}

/// Compute `(loud, tone)` voice features for one mic block.
/// - `loud`: RMS on a dB scale, -60 dB -> 0.0 .. -24 dB -> 1.0
/// - `tone`: Hann-windowed 1024-pt FFT spectral centroid (80..=5000 Hz) log-mapped
///   250 Hz -> 0.0 .. 3000 Hz -> 1.0; `0.5` when the block is too quiet (`rms <= 1e-3`).
pub fn voice_features(block: &[f32]) -> (f32, f32) {
    if block.is_empty() {
        return (0.0, 0.5);
    }
    let rms = chunk_rms(block);
    let loud = ((20.0 * (rms + 1e-9).log10() + 60.0) / 36.0).clamp(0.0, 1.0);
    if rms <= 1e-3 {
        return (loud, 0.5);
    }

    let m = block.len().min(FFT_N);
    let mut re = [0.0_f32; FFT_N];
    let mut im = [0.0_f32; FFT_N];

    if m == 1 {
        re[0] = block[0];
    } else {
        let denom = (m - 1) as f32;
        for (i, &sample) in block[..m].iter().enumerate() {
            let win = 0.5 * (1.0 - (2.0 * PI * i as f32 / denom).cos());
            re[i] = sample * win;
        }
    }

    fft_1024(&mut re, &mut im);

    let bin_hz = SAMPLE_RATE as f32 / FFT_N as f32;
    let mut weighted_sum = 0.0_f32;
    let mut mag_sum = 0.0_f32;

    for k in 0..=(FFT_N / 2) {
        let hz = k as f32 * bin_hz;
        if (80.0..=5000.0).contains(&hz) {
            let mag = (re[k] * re[k] + im[k] * im[k]).sqrt();
            weighted_sum += mag * hz;
            mag_sum += mag;
        }
    }

    let tone = if mag_sum > 0.0 {
        let centroid = weighted_sum / mag_sum;
        ((centroid / 250.0).log2() / 12.0_f32.log2()).clamp(0.0, 1.0)
    } else {
        0.5
    };

    (loud, tone)
}

/// Adaptive noise-floor-relative voice envelope tracker for responsive pill animations across
/// both quiet studio mics and high-gain laptop mics (PipeWire/PulseAudio/WASAPI AGC).
///
/// Subtracts the continuously tracked ambient room noise floor in dB so background fan hum or
/// mic boost settles cleanly to `0.0` during silence while spoken syllables jump to `0.6..1.0`.
#[derive(Debug, Clone)]
pub struct AdaptiveVoiceEnvelope {
    noise_floor_db: Option<f32>,
}

impl Default for AdaptiveVoiceEnvelope {
    fn default() -> Self {
        Self::new()
    }
}

impl AdaptiveVoiceEnvelope {
    #[must_use]
    pub const fn new() -> Self {
        Self {
            noise_floor_db: None,
        }
    }

    /// Process one 50 ms mic block and return noise-relative `(loud, tone)` in `0.0..=1.0`.
    pub fn process(&mut self, block: &[f32]) -> (f32, f32) {
        if block.is_empty() {
            return (0.0, 0.5);
        }
        let rms = chunk_rms(block);
        if !rms.is_finite() || rms <= 0.0003 {
            return (0.0, 0.5);
        }
        let db = 20.0 * (rms + 1e-9).log10();
        let floor = match self.noise_floor_db {
            None => db,
            Some(prev) if db < prev => prev + (db - prev) * 0.35,
            Some(prev) if db < prev + 8.0 => prev + (db - prev) * 0.015,
            Some(prev) => prev,
        };
        self.noise_floor_db = Some(floor);

        let snr_db = (db - floor).max(0.0);
        // Require at least +3.5 dB above ambient floor before driving the pill, reaching full
        // amplitude at +24 dB above the room floor.
        let loud = ((snr_db - 3.5) / 20.5).clamp(0.0, 1.0);
        if loud <= 0.02 {
            return (0.0, 0.5);
        }
        let (_, tone) = voice_features(block);
        (loud, tone)
    }
}

/// Pure-Rust in-place radix-2 Cooley-Tukey FFT for `FFT_N = 1024`.
fn fft_1024(re: &mut [f32; FFT_N], im: &mut [f32; FFT_N]) {
    let mut j = 0_usize;
    for i in 1..FFT_N {
        let mut bit = FFT_N >> 1;
        while j & bit != 0 {
            j ^= bit;
            bit >>= 1;
        }
        j ^= bit;
        if i < j {
            re.swap(i, j);
            im.swap(i, j);
        }
    }

    let mut len = 2_usize;
    while len <= FFT_N {
        let half = len / 2;
        let angle = -2.0 * PI / len as f32;
        let wlen_re = angle.cos();
        let wlen_im = angle.sin();

        let mut start = 0_usize;
        while start < FFT_N {
            let mut w_re = 1.0_f32;
            let mut w_im = 0.0_f32;
            for k in 0..half {
                let even = start + k;
                let odd = even + half;
                let t_re = w_re * re[odd] - w_im * im[odd];
                let t_im = w_re * im[odd] + w_im * re[odd];

                re[odd] = re[even] - t_re;
                im[odd] = im[even] - t_im;
                re[even] += t_re;
                im[even] += t_im;

                let next_w_re = w_re * wlen_re - w_im * wlen_im;
                w_im = w_re * wlen_im + w_im * wlen_re;
                w_re = next_w_re;
            }
            start += len;
        }
        len <<= 1;
    }
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;
    use proptest::prelude::*;

    fn sine_wave(freq_hz: f32, amp: f32, len: usize) -> Vec<f32> {
        (0..len)
            .map(|i| amp * (2.0 * PI * freq_hz * i as f32 / SAMPLE_RATE as f32).sin())
            .collect()
    }

    #[test]
    fn voice_features_440hz_vs_2000hz_centroid_sanity() {
        let low = sine_wave(440.0, 0.05, WAVE_BLOCK_SAMPLES);
        let high = sine_wave(2000.0, 0.05, WAVE_BLOCK_SAMPLES);

        let (loud_low, tone_low) = voice_features(&low);
        let (loud_high, tone_high) = voice_features(&high);

        assert!(loud_low > 0.5);
        assert!(loud_high > 0.5);
        // log2(440/250)/log2(12) ≈ 0.227; log2(2000/250)/log2(12) ≈ 0.837
        assert!(tone_low < 0.35, "440 Hz tone was {tone_low}");
        assert!(tone_high > 0.75, "2000 Hz tone was {tone_high}");
        assert!(tone_high > tone_low + 0.4);
    }

    #[test]
    fn quiet_block_returns_neutral_tone() {
        let silence = vec![0.0001_f32; WAVE_BLOCK_SAMPLES];
        let (loud, tone) = voice_features(&silence);
        assert!(loud < 0.05);
        assert!((tone - 0.5).abs() < 1e-6);
    }

    #[test]
    fn bounded_preroll_and_max_phrase_cap() {
        let mut seg = PhraseSegmenter::new(1.0, 2, 2.0);
        let quiet = vec![0.0002_f32; CHUNK_SAMPLES];
        for _ in 0..20 {
            let evs = seg.push_chunk(&quiet);
            assert!(evs.is_empty());
        }
        assert!(!seg.is_speaking());
        assert_eq!(seg.buffered_samples(), 2 * CHUNK_SAMPLES);

        // Now feed 5 chunks of loud speech (2.5 s) -> should hit 2.0 s max_phrase_s cap at chunk 4 (2 chunks preroll + 2 chunks speech = 2.0s)
        let speech = sine_wave(300.0, 0.05, CHUNK_SAMPLES);
        let mut emitted = Vec::new();
        for _ in 0..5 {
            emitted.extend(seg.push_chunk(&speech));
        }
        assert!(
            emitted
                .iter()
                .any(|e| matches!(e, VadEvent::PhraseReady { .. }))
        );
    }

    #[test]
    fn chinese_segments_get_no_space_between_them() {
        let seg = |text: &str| Segment {
            text: text.to_owned(),
            no_speech_prob: 0.02,
            avg_logprob: -0.1,
        };
        let text = |a: &str, b: &str| filter_segments(&[seg(a), seg(b)], 5.0, None, 0.0).unwrap();
        assert_eq!(text("你好。", "我们走吧。"), "你好。我们走吧。");
        assert_eq!(text("Guten Tag.", "Wir gehen."), "Guten Tag. Wir gehen.");
    }

    #[test]
    fn hallucination_gating_rules() {
        let segs = vec![Segment {
            text: "Thank you.".to_owned(),
            no_speech_prob: 0.1,
            avg_logprob: -0.2,
        }];
        // Near-silence gate
        assert_eq!(filter_segments(&segs, 1.5, Some(0.001), 0.003), None);
        // Short clip blocklist
        assert_eq!(filter_segments(&segs, 1.5, Some(0.05), 0.003), None);
        // Long clip keeps it
        assert_eq!(
            filter_segments(&segs, 3.0, Some(0.05), 0.003),
            Some("Thank you.".to_owned())
        );

        // Low confidence dropped
        let low_conf = vec![Segment {
            text: "real words".to_owned(),
            no_speech_prob: 0.8,
            avg_logprob: -1.5,
        }];
        assert_eq!(filter_segments(&low_conf, 3.0, Some(0.05), 0.003), None);

        // High no_speech_prob (> 0.80) dropped even when token logprob looks confident
        let high_nsp_outro = vec![Segment {
            text: "Thank you.".to_owned(),
            no_speech_prob: 0.85,
            avg_logprob: -0.25,
        }];
        assert_eq!(filter_segments(&high_nsp_outro, 4.0, Some(0.05), 0.003), None);

        // Multi-segment real speech strips phantom "See you soon." outro segment cleanly
        let mixed = vec![
            Segment {
                text: "That needs to change.".to_owned(),
                no_speech_prob: 0.05,
                avg_logprob: -0.18,
            },
            Segment {
                text: "See you soon.".to_owned(),
                no_speech_prob: 0.42,
                avg_logprob: -0.40,
            },
        ];
        assert_eq!(
            filter_segments(&mixed, 4.5, Some(0.05), 0.003).as_deref(),
            Some("That needs to change.")
        );

        // Slavic Whisper subtitle-credit & repetition-loop artifacts stripped cleanly
        let slavic_loop = vec![
            Segment {
                text: "Тестирам дали функционира. Субтитрувальниця Оля Шор Субтитрувальниця Оля Шор Субтитрувальниця Оля Шор".to_owned(),
                no_speech_prob: 0.10,
                avg_logprob: -0.35,
            },
            Segment {
                text: "Благодаря.".to_owned(),
                no_speech_prob: 0.45,
                avg_logprob: -0.40,
            },
        ];
        assert_eq!(
            filter_segments(&slavic_loop, 5.0, Some(0.05), 0.003).as_deref(),
            Some("Тестирам дали функционира.")
        );

        // Generic 3x multi-word decoder loop collapses to one copy
        let generic_loop = vec![Segment {
            text: "Hello world. test loop test loop test loop".to_owned(),
            no_speech_prob: 0.05,
            avg_logprob: -0.25,
        }];
        assert_eq!(
            filter_segments(&generic_loop, 4.0, Some(0.05), 0.003).as_deref(),
            Some("Hello world. test loop")
        );
    }

    #[test]
    fn eight_word_sentence_repeated_five_times_collapses_to_once() {
        let sentence = "the quick brown fox jumps over the lazy dog";
        let raw = format!("{} {} {} {} {}.", sentence, sentence, sentence, sentence, sentence);
        assert_eq!(
            scrub_segment_hallucinations(&raw),
            sentence.to_owned()
        );
    }

    #[test]
    fn loops_without_spaces_collapse_to_once() {
        // Seen in a Japanese recording: one character 240 times, in the middle of the text.
        let raw = format!("覚えておいてください。{}提言のうち、最初の点。", "至".repeat(240));
        assert_eq!(scrub_segment_hallucinations(&raw), "覚えておいてください。至提言のうち、最初の点。");
        assert_eq!(scrub_segment_hallucinations(&"ありがとう。".repeat(9)), "ありがとう。");
        // Things people do say or write stay as they are.
        for fine in
            ["はい、はい、はい、はい。", "ああああああ", "hahahahaha", "1000000000000000000000000000000", "Bananarama"]
        {
            assert_eq!(scrub_segment_hallucinations(fine), fine);
        }
    }

    #[test]
    fn long_phrase_repetition_up_to_24_words_collapses_to_once() {
        // A 12-word phrase repeated 4 times: 3 <= reps -> collapses to one copy.
        let phrase = "one two three four five six seven eight nine ten eleven twelve";
        let raw = format!("{phrase} {phrase} {phrase} {phrase}");
        assert_eq!(scrub_segment_hallucinations(&raw), phrase.to_owned());

        // A 25-word phrase is beyond the 24-word collapse window: kept as-is.
        let long_words = (1..=25).map(|i| i.to_string()).collect::<Vec<_>>().join(" ");
        let raw_long = format!("{long_words} {long_words} {long_words}");
        assert_eq!(scrub_segment_hallucinations(&raw_long), raw_long);
    }

    #[test]
    fn downsample_wave_preserves_peaks() {
        let mut block = vec![0.0_f32; 800];
        block[5] = -0.9;
        let ds = downsample_wave(&block, WAVE_POINTS);
        assert_eq!(ds.len(), WAVE_POINTS);
        assert!((ds[0] - (-0.9)).abs() < 1e-6);
    }

    #[test]
    fn live_mode_commits_on_short_pause_and_continuous_cap() {
        let speech = sine_wave(300.0, 0.05, FINE_CHUNK_SAMPLES);
        let silence = vec![0.0_f32; FINE_CHUNK_SAMPLES];

        // Batch mode: 1.0 s of silence (4 x 250 ms < 1.2 s) must NOT commit yet
        let mut batch = PhraseSegmenter::new(1.0, 2, 30.0);
        for _ in 0..3 {
            batch.push_chunk(&speech);
        }
        for _ in 0..4 {
            assert!(batch.push_chunk(&silence).is_empty());
        }

        // Live mode: a short fragment survives a 0.5 s breath and commits after 0.75 s.
        let mut live = PhraseSegmenter::new(1.0, 2, 30.0);
        live.set_live_mode(true);
        for _ in 0..3 {
            live.push_chunk(&speech);
        }
        assert!(live.push_chunk(&silence).is_empty());
        assert!(live.push_chunk(&silence).is_empty());
        let is_phrase = |e: &VadEvent| matches!(e, VadEvent::PhraseReady { .. });
        assert!(live.push_chunk(&silence).iter().any(is_phrase));

        // After 6 s of speech a 0.5 s pause is enough, but a single quiet chunk is not.
        for _ in 0..25 {
            live.push_chunk(&speech);
        }
        assert!(live.push_chunk(&silence).is_empty());
        assert!(live.push_chunk(&silence).iter().any(is_phrase));

        // Live mode continuous speech flushes by LIVE_MAX_PHRASE_S (12.0 s = 48 x 250 ms)
        let mut live_cont = PhraseSegmenter::new(1.0, 0, 30.0);
        live_cont.set_live_mode(true);
        let mut committed = false;
        for _ in 0..48 {
            if live_cont
                .push_chunk(&speech)
                .iter()
                .any(|e| matches!(e, VadEvent::PhraseReady { .. }))
            {
                committed = true;
                break;
            }
        }
        assert!(committed, "Live mode should cap continuous phrase at 12s");
    }

    #[test]
    fn live_cap_cuts_at_the_quietest_moment_without_losing_audio() {
        let speech = sine_wave(300.0, 0.05, FINE_CHUNK_SAMPLES);
        let mut with_gap = speech.clone();
        with_gap[1600..2400].fill(0.0); // 50 ms between two words
        let mut seg = PhraseSegmenter::new(1.0, 0, 30.0);
        seg.set_live_mode(true);
        let mut phrases = Vec::new();
        for i in 0..48 {
            let chunk = if i == 42 { &with_gap } else { &speech };
            for ev in seg.push_chunk(chunk) {
                if let VadEvent::PhraseReady { audio, .. } = ev {
                    phrases.push(audio);
                }
            }
        }
        assert_eq!(phrases.len(), 1);
        // Cut inside the gap, and everything after it opens the next phrase.
        assert_eq!(phrases[0].len(), 42 * FINE_CHUNK_SAMPLES + 2000);
        assert!(seg.is_speaking());
        assert_eq!(
            phrases[0].len() + seg.buffered_samples(),
            48 * FINE_CHUNK_SAMPLES
        );
    }

    /// Feed chunks of the given levels and return the seconds of speech and the number of phrases.
    fn heard(levels: impl IntoIterator<Item = f32>) -> (f64, usize) {
        let mut seg = PhraseSegmenter::new(1.0, 2, 30.0);
        let (mut samples, mut phrases) = (0, 0);
        let mut take = |ev| {
            if let VadEvent::PhraseReady { audio, peak_rms, threshold } = ev
                && peak_rms >= threshold * NEAR_SILENCE_FACTOR
            {
                samples += audio.len();
                phrases += 1;
            }
        };
        for level in levels {
            let chunk = sine_wave(300.0, level * std::f32::consts::SQRT_2, FINE_CHUNK_SAMPLES);
            seg.push_chunk(&chunk).into_iter().for_each(&mut take);
        }
        seg.flush_on_stop().into_iter().for_each(&mut take);
        (samples as f64 / SAMPLE_RATE as f64, phrases)
    }

    /// Speech levels go up and down around `level`, as measured with a microphone 1 m away.
    fn talking(level: f32, chunks: usize) -> impl Iterator<Item = f32> {
        [1.3, 0.7, 1.6, 0.9, 0.45, 1.2, 0.8].into_iter().cycle().map(move |x| x * level).take(chunks)
    }

    #[test]
    fn quiet_microphone_is_heard_to_the_end_without_a_pause() {
        let room = 0.00004; // -88 dB, a quiet room
        for level in [0.0016, 0.0009, 0.03] {
            // 20 s without a pause. The gate used to climb above a quiet voice after a few seconds.
            let (seconds, phrases) = heard([room; 4].into_iter().chain(talking(level, 80)));
            assert!(seconds >= 20.0, "level {level}: only {seconds} s heard");
            assert_eq!(phrases, 1, "level {level}");
        }
        // Someone who speaks very evenly, as measured in a real recording that used to be lost.
        let even = [176, 191, 198, 120, 131, 118, 96, 95, 139, 104, 134, 127, 126, 138, 102, 123, 90, 97, 92, 143];
        let (seconds, _) = heard([room; 4].into_iter().chain(even.into_iter().cycle().take(80).map(|x| x as f32 * 1e-5)));
        assert!(seconds >= 20.0, "even voice: only {seconds} s heard");
    }

    #[test]
    fn a_fan_is_learned_as_background_and_speech_over_it_is_heard() {
        // Fan starts after 2 s: at most a short false start, then silence for the rest of a minute.
        let fan = 0.0014;
        let (seconds, _) = heard([0.00005; 8].into_iter().chain([fan; 240]));
        assert!(seconds <= 4.0, "fan counted as {seconds} s of speech");
        let (seconds, phrases) = heard([fan; 40].into_iter().chain(talking(0.03, 40)).chain([fan; 20]));
        assert!(seconds >= 10.0, "only {seconds} s heard over the fan");
        assert_eq!(phrases, 1, "the phrase must end when only the fan is left");
        // Digital silence and plain hiss never count.
        for level in [0.0, 0.00003, 0.0002, 0.002] {
            assert_eq!(heard([level; 120]).1, 0, "steady {level} was taken for speech");
        }
    }

    #[test]
    fn a_tv_between_own_sentences_is_ignored_and_a_bump_does_not_deafen() {
        let (room, tv) = (0.00005, 0.001);
        // Own voice, 8 s with only a TV across the room, own voice again.
        let own = || talking(0.04, 24);
        let (seconds, phrases) = heard([room; 4].into_iter().chain(own()).chain(talking(tv, 32)).chain(own()));
        assert_eq!(phrases, 2, "the TV joined the two sentences");
        assert!((12.0..=14.0).contains(&seconds), "{seconds} s heard, 12 s spoken");
        // A bump on the table right before a quiet voice.
        let (seconds, _) = heard([room, room, 0.1, room, room].into_iter().chain(talking(0.0016, 40)));
        assert!(seconds >= 10.0, "only {seconds} s heard after the bump");
    }

    proptest! {
        #[test]
        fn block_assembler_conserves_sample_count(
            blocks in prop::collection::vec(prop::collection::vec(-1.0_f32..1.0, 0..1500), 0..30)
        ) {
            let mut asm = BlockAssembler::default();
            let mut input_total = 0_usize;
            let mut output_total = 0_usize;
            for b in &blocks {
                input_total += b.len();
                for chunk in asm.push(b) {
                    prop_assert_eq!(chunk.len(), CHUNK_SAMPLES);
                    output_total += chunk.len();
                }
            }
            let tail = asm.flush();
            output_total += tail.len();
            prop_assert_eq!(output_total, input_total);
            prop_assert_eq!(asm.buffered_len(), 0);
        }

        #[test]
        fn adaptive_vad_threshold_stays_within_bounds(
            sens in 0.1_f32..5.0,
            rms_seq in prop::collection::vec(0.0_f32..0.5, 1..50)
        ) {
            let mut vad = AdaptiveVad::new(sens);
            let clamped_sens = sens.clamp(0.5, 2.0);
            let min_t = VAD_THRESHOLD_MIN / clamped_sens;
            let max_t = SILENCE_THRESHOLD / clamped_sens;
            for rms in rms_seq {
                let t = vad.update(rms);
                prop_assert!(t >= min_t - 1e-7);
                prop_assert!(t <= max_t + 1e-7);
            }
        }
    }

    #[test]
    fn adaptive_voice_envelope_zeros_loud_room_noise_and_spikes_on_speech() {
        let mut env = AdaptiveVoiceEnvelope::new();
        // Simulated noisy laptop mic floor (~-30 dB, rms ~0.03) must settle cleanly to 0.0.
        let room_noise = sine_wave(120.0, 0.04, WAVE_BLOCK_SAMPLES);
        for _ in 0..8 {
            let (loud, _) = env.process(&room_noise);
            assert!(loud < 0.05, "room noise should stay calm, got {loud}");
        }
        // Spoken syllable (+18 dB over room floor) must spike strongly, then settle back to 0.
        let speech = sine_wave(800.0, 0.35, WAVE_BLOCK_SAMPLES);
        let (speech_loud, _) = env.process(&speech);
        assert!(speech_loud > 0.65, "speech should spike pill, got {speech_loud}");
        let (after_loud, _) = env.process(&room_noise);
        assert!(after_loud < 0.05, "pause after speech should drop back to 0, got {after_loud}");
    }

    #[test]
    fn mic_wave_shows_words_and_ignores_steady_noise() {
        let tone = |amp: f32| sine_wave(300.0, amp, WAVE_BLOCK_SAMPLES);
        // A loud fan alone stays flat, however loud it is.
        let mut wave = MicWave::default();
        assert!((0..100).all(|_| wave.next(&tone(0.3)) < 0.01));

        // Words in a quiet room stand out, loud ones more than soft ones, gaps are flat.
        let mut wave = MicWave::default();
        for _ in 0..10 {
            wave.next(&tone(0.001));
        }
        let loud = wave.next(&tone(0.2));
        let soft = wave.next(&tone(0.03));
        let gap = wave.next(&tone(0.001));
        assert!(loud > 0.95 && soft > 0.25 && soft < 0.8 && gap < 0.01, "{loud} {soft} {gap}");
        // A quiet voice on its own is easy to see too.
        let mut wave = MicWave::default();
        wave.next(&tone(0.001));
        assert!(wave.next(&tone(0.015)) > 0.5);

        // The hum at the end of the scale after opening is no sound and changes nothing.
        let mut wave = MicWave::default();
        assert!((0..50).all(|_| wave.next(&[1.0; WAVE_BLOCK_SAMPLES]) == 0.0));
        assert!((0..50).all(|_| wave.next(&tone(0.3)) < 0.01));
        assert_eq!(wave.next(&[]), 0.0);
        assert_eq!(wave.next(&[f32::NAN; WAVE_BLOCK_SAMPLES]), 0.0);
    }
}
