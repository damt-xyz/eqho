//! Pure-Rust RIFF/WAVE reader and `EQHO_TEST_AUDIO` stream feeder.

use std::fs::{self, File};
use std::io::{BufReader, Read, Seek, SeekFrom, Write};
use std::path::Path;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::thread::{self, JoinHandle};
use std::time::Duration;

use eqho_core::vad::{SAMPLE_RATE, WAVE_BLOCK_SAMPLES};
use eqho_platform::resample::BlockResampler;
use symphonia::core::formats::FormatReader;
use eqho_platform::{AudioBlockCallback, AudioStreamHandle, PlatformError};

/// File name endings Eqho offers in file pickers and accepts when files are dropped.
pub const AUDIO_EXTENSIONS: [&str; 10] = [
    "wav", "mp3", "m4a", "mp4", "ogg", "oga", "opus", "webm", "flac", "aac",
];
/// The same types in words, for messages.
pub const AUDIO_TYPES_LABEL: &str = "MP3, M4A, MP4, WAV, OGG, Opus, WebM, FLAC and AAC";

pub(crate) const DAMAGED_FILE: &str = "The file seems to be damaged, so Eqho can't read it.";
const NO_SOUND: &str = "There is no sound in this file.";

const WAVE_FORMAT_PCM: u16 = 1;
const WAVE_FORMAT_IEEE_FLOAT: u16 = 3;
const WAVE_FORMAT_EXTENSIBLE: u16 = 0xFFFE;

/// One piece of news while a recording is read from its start to its end.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum AudioPart<'a> {
    /// How many seconds the file says it has. Comes first, if at all.
    Length(f64),
    /// The next 16 kHz mono samples.
    Samples(&'a [f32]),
}

/// How reading ended when it did not fail right away.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AudioEnd {
    Whole,
    /// The file is damaged further on. Everything before that was handed over.
    CutOff,
}

/// Takes the parts of a recording. `false` means that no more are wanted.
pub type OnAudioPart<'a> = dyn FnMut(AudioPart<'_>) -> bool + 'a;

/// Turns what a decoder gives into 16 kHz and hands it on in blocks of about a second.
struct Output<'a, 'b> {
    on_part: &'a mut OnAudioPart<'b>,
    resampler: Option<(u32, BlockResampler)>,
    ready: Vec<f32>,
    any: bool,
    wanted: bool,
    /// Samples handed on so far.
    given: usize,
}

impl<'a, 'b> Output<'a, 'b> {
    fn new(on_part: &'a mut OnAudioPart<'b>) -> Self {
        Self { on_part, resampler: None, ready: Vec::new(), any: false, wanted: true, given: 0 }
    }

    fn length(&mut self, seconds: f64) {
        if seconds.is_finite() && seconds > 0.0 {
            self.wanted &= (self.on_part)(AudioPart::Length(seconds));
        }
    }

    fn push(&mut self, mono: &[f32], rate: u32) {
        if mono.is_empty() {
            return;
        }
        self.any = true;
        if self.resampler.as_ref().is_some_and(|(r, _)| *r != rate) {
            self.end_of_rate();
        }
        let (_, resampler) = self
            .resampler
            .get_or_insert_with(|| (rate, BlockResampler::new(rate, SAMPLE_RATE as u32)));
        resampler.push(mono, &mut self.ready);
        if self.ready.len() >= SAMPLE_RATE {
            self.hand_on();
        }
    }

    fn end_of_rate(&mut self) {
        if let Some((_, resampler)) = self.resampler.take() {
            resampler.finish(&mut self.ready);
        }
    }

    fn hand_on(&mut self) {
        if self.wanted && !self.ready.is_empty() {
            self.given += self.ready.len();
            self.wanted = (self.on_part)(AudioPart::Samples(&self.ready));
        }
        self.ready.clear();
    }

    fn finish(&mut self) {
        self.end_of_rate();
        self.hand_on();
    }

    /// Whether clearly less came out than the `seconds` the file promised.
    fn is_short_of(&self, seconds: Option<f64>) -> bool {
        let read = self.given as f64 / SAMPLE_RATE as f64;
        self.wanted && seconds.is_some_and(|promised| read < promised * 0.95 - 2.0)
    }
}

/// Read a recording of any length from start to end, without holding more than a moment of it.
pub fn stream_audio_16k_mono(path: &Path, on_part: &mut OnAudioPart<'_>) -> Result<AudioEnd, String> {
    if has_wav_name(path)
        && let Ok(wav) = open_wav(path)
    {
        return wav.stream(on_part);
    }
    stream_with_symphonia(path, on_part)
}

pub(crate) fn has_wav_name(path: &Path) -> bool {
    path.extension().is_some_and(|e| e.eq_ignore_ascii_case("wav"))
}

fn collect(read: impl FnOnce(&mut OnAudioPart<'_>) -> Result<AudioEnd, String>) -> Result<Vec<f32>, String> {
    let mut all = Vec::new();
    read(&mut |part| {
        if let AudioPart::Samples(samples) = part {
            all.extend_from_slice(samples);
        }
        true
    })?;
    Ok(all)
}

/// Decode a RIFF/WAVE file (PCM16, PCM24, or IEEE float32; mono or multi-channel)
/// into 16 kHz mono `f32` samples in `[-1.0, 1.0]`.
pub fn load_wav_16k_mono(path: &Path) -> Result<Vec<f32>, String> {
    let wav = open_wav(path)?;
    collect(|on_part| wav.stream(on_part))
}

pub(crate) fn open_wav(path: &Path) -> Result<WavReader<BufReader<File>>, String> {
    let failed = |e: std::io::Error| format!("failed to read WAV {}: {e}", path.display());
    WavReader::open(BufReader::new(File::open(path).map_err(failed)?))
}

type DecodeFrames = fn(&[u8], usize) -> Vec<f32>;

/// A WAV file whose header was understood.
pub(crate) struct WavReader<R> {
    from: R,
    decode: DecodeFrames,
    channels: usize,
    rate: u32,
    frame_bytes: usize,
    data_start: u64,
    data_bytes: u64,
}

impl<R: Read + Seek> WavReader<R> {
    fn open(mut from: R) -> Result<Self, String> {
        let io = |e: std::io::Error| format!("failed to read WAV: {e}");
        let size = from.seek(SeekFrom::End(0)).map_err(io)?;
        from.seek(SeekFrom::Start(0)).map_err(io)?;
        let mut riff = [0_u8; 12];
        if size < 12 || from.read_exact(&mut riff).is_err() || &riff[..4] != b"RIFF" || &riff[8..] != b"WAVE" {
            return Err("not a valid RIFF/WAVE file".into());
        }

        let mut format: Option<(u16, u16, u32, u16)> = None;
        let mut data: Option<(u64, u64)> = None;
        let mut pos = 12_u64;
        while pos + 8 <= size {
            let mut head = [0_u8; 8];
            from.seek(SeekFrom::Start(pos)).map_err(io)?;
            from.read_exact(&mut head).map_err(io)?;
            let chunk_size = u64::from(u32::from_le_bytes([head[4], head[5], head[6], head[7]]));
            pos += 8;
            let there = chunk_size.min(size - pos);
            if &head[..4] == b"fmt " {
                if there < 16 {
                    return Err("WAV fmt chunk too short".into());
                }
                let mut payload = [0_u8; 26];
                let known = there.min(26) as usize;
                from.read_exact(&mut payload[..known]).map_err(io)?;
                let word = |at: usize| u16::from_le_bytes([payload[at], payload[at + 1]]);
                let tag = if word(0) == WAVE_FORMAT_EXTENSIBLE && known >= 26 { word(24) } else { word(0) };
                let rate = u32::from_le_bytes([payload[4], payload[5], payload[6], payload[7]]);
                format = Some((tag, word(2), rate, word(14)));
            } else if &head[..4] == b"data" {
                data = Some((pos, there));
            }
            // RIFF chunks are padded to an even byte boundary.
            pos = pos + there + (chunk_size & 1);
        }

        let (tag, channels, rate, bits) = format.ok_or_else(|| "WAV missing fmt chunk".to_owned())?;
        let (data_start, data_bytes) = data.ok_or_else(|| "WAV missing data chunk".to_owned())?;
        if channels == 0 || rate == 0 {
            return Err("WAV has zero channels or sample rate".into());
        }
        let decode: DecodeFrames = match (tag, bits) {
            (WAVE_FORMAT_PCM, 16) => decode_pcm16_mono,
            (WAVE_FORMAT_PCM, 24) => decode_pcm24_mono,
            (WAVE_FORMAT_IEEE_FLOAT, 32) => decode_f32_mono,
            _ => return Err(format!("unsupported WAV format (tag={tag}, bits_per_sample={bits})")),
        };
        let channels = usize::from(channels);
        let frame_bytes = channels * usize::from(bits / 8);
        Ok(Self { from, decode, channels, rate, frame_bytes, data_start, data_bytes })
    }

    pub(crate) fn stream(mut self, on_part: &mut OnAudioPart<'_>) -> Result<AudioEnd, String> {
        const FRAMES: usize = 32 * 1024;
        let mut out = Output::new(on_part);
        let frames = self.data_bytes / self.frame_bytes as u64;
        out.length(frames as f64 / f64::from(self.rate));
        self.from
            .seek(SeekFrom::Start(self.data_start))
            .map_err(|e| format!("failed to read WAV: {e}"))?;
        let mut left = frames;
        let mut block = vec![0_u8; FRAMES * self.frame_bytes];
        while left > 0 && out.wanted {
            let now = left.min(FRAMES as u64) as usize;
            let bytes = &mut block[..now * self.frame_bytes];
            if self.from.read_exact(bytes).is_err() {
                break;
            }
            out.push(&(self.decode)(bytes, self.channels), self.rate);
            left -= now as u64;
        }
        out.finish();
        Ok(if left == 0 || !out.wanted { AudioEnd::Whole } else { AudioEnd::CutOff })
    }
}

fn decode_pcm16_mono(data: &[u8], channels: usize) -> Vec<f32> {
    let frame_bytes = channels * 2;
    let frame_count = data.len() / frame_bytes;
    let mut out = Vec::with_capacity(frame_count);
    let inv_ch = 1.0 / (channels as f32 * 32768.0);

    for frame in data.chunks_exact(frame_bytes) {
        let mut sum = 0.0_f32;
        for ch in frame.chunks_exact(2) {
            let sample = i16::from_le_bytes([ch[0], ch[1]]);
            sum += f32::from(sample);
        }
        out.push((sum * inv_ch).clamp(-1.0, 1.0));
    }
    out
}

fn decode_pcm24_mono(data: &[u8], channels: usize) -> Vec<f32> {
    let frame_bytes = channels * 3;
    let frame_count = data.len() / frame_bytes;
    let mut out = Vec::with_capacity(frame_count);
    let inv_ch = 1.0 / (channels as f32 * 8_388_608.0);

    for frame in data.chunks_exact(frame_bytes) {
        let mut sum = 0.0_f32;
        for ch in frame.chunks_exact(3) {
            let sign = if ch[2] & 0x80 != 0 { 0xFF } else { 0x00 };
            let sample = i32::from_le_bytes([ch[0], ch[1], ch[2], sign]);
            sum += sample as f32;
        }
        out.push((sum * inv_ch).clamp(-1.0, 1.0));
    }
    out
}

fn decode_f32_mono(data: &[u8], channels: usize) -> Vec<f32> {
    let frame_bytes = channels * 4;
    let frame_count = data.len() / frame_bytes;
    let mut out = Vec::with_capacity(frame_count);
    let inv_ch = 1.0 / channels as f32;

    for frame in data.chunks_exact(frame_bytes) {
        let mut sum = 0.0_f32;
        for ch in frame.chunks_exact(4) {
            let sample = f32::from_le_bytes([ch[0], ch[1], ch[2], ch[3]]);
            if sample.is_finite() {
                sum += sample;
            }
        }
        out.push((sum * inv_ch).clamp(-1.0, 1.0));
    }
    out
}

/// Write mono 16 kHz `f32` PCM samples in `[-1.0, 1.0]` as a standard 16-bit PCM RIFF/WAVE file.
pub fn write_wav_16k_mono(path: &Path, samples: &[f32]) -> Result<(), String> {
    if let Some(parent) = path.parent()
        && !parent.as_os_str().is_empty()
    {
        fs::create_dir_all(parent)
            .map_err(|e| format!("failed to create recordings dir {}: {e}", parent.display()))?;
    }
    let data_bytes = u32::try_from(samples.len().saturating_mul(2))
        .map_err(|_| "recording exceeds 4 GB WAV limit".to_owned())?;
    let riff_size = 36u32
        .checked_add(data_bytes)
        .ok_or_else(|| "recording exceeds WAV header limit".to_owned())?;
    let sample_rate = SAMPLE_RATE as u32;
    let byte_rate = sample_rate * 2;

    let mut out = Vec::with_capacity(44 + data_bytes as usize);
    out.extend_from_slice(b"RIFF");
    out.extend_from_slice(&riff_size.to_le_bytes());
    out.extend_from_slice(b"WAVE");
    out.extend_from_slice(b"fmt ");
    out.extend_from_slice(&16u32.to_le_bytes());
    out.extend_from_slice(&WAVE_FORMAT_PCM.to_le_bytes());
    out.extend_from_slice(&1u16.to_le_bytes()); // mono
    out.extend_from_slice(&sample_rate.to_le_bytes());
    out.extend_from_slice(&byte_rate.to_le_bytes());
    out.extend_from_slice(&2u16.to_le_bytes()); // block align
    out.extend_from_slice(&16u16.to_le_bytes()); // bits per sample
    out.extend_from_slice(b"data");
    out.extend_from_slice(&data_bytes.to_le_bytes());
    for &s in samples {
        let clamped = if s.is_finite() {
            s.clamp(-1.0, 1.0)
        } else {
            0.0
        };
        let pcm = (clamped * 32767.0).round() as i16;
        out.extend_from_slice(&pcm.to_le_bytes());
    }

    let tmp_path = path.with_extension("wav.tmp");
    let mut file =
        File::create(&tmp_path).map_err(|e| format!("failed to create WAV {}: {e}", tmp_path.display()))?;
    file.write_all(&out)
        .map_err(|e| format!("failed to write WAV {}: {e}", tmp_path.display()))?;
    file.flush()
        .map_err(|e| format!("failed to flush WAV {}: {e}", tmp_path.display()))?;
    drop(file);
    fs::rename(&tmp_path, path)
        .map_err(|e| format!("failed to finalize WAV {}: {e}", path.display()))?;
    Ok(())
}

/// Decode any supported audio recording (see [`AUDIO_EXTENSIONS`]) into 16 kHz mono `f32` PCM samples in `[-1.0, 1.0]`.
pub fn load_audio_16k_mono(path: &Path) -> Result<Vec<f32>, String> {
    collect(|on_part| stream_audio_16k_mono(path, on_part))
}

/// Open a file with the format it has, whatever its name says.
fn open_with_symphonia(path: &Path) -> Result<Box<dyn FormatReader>, String> {
    use symphonia::core::formats::FormatOptions;
    use symphonia::core::io::MediaSourceStream;
    use symphonia::core::meta::MetadataOptions;
    use symphonia::core::probe::Hint;

    let file = File::open(path)
        .map_err(|e| format!("The file could not be opened: {e}"))?;
    let mss = MediaSourceStream::new(Box::new(file), Default::default());
    let mut hint = Hint::new();
    if let Some(ext) = path.extension().and_then(|e| e.to_str()) {
        hint.with_extension(ext);
    }

    symphonia::default::get_probe()
        .format(
            &hint,
            mss,
            &FormatOptions::default(),
            &MetadataOptions::default(),
        )
        .map(|probed| probed.format)
        .map_err(|_| {
            let known = path
                .extension()
                .and_then(|e| e.to_str())
                .is_some_and(|e| AUDIO_EXTENSIONS.contains(&e.to_ascii_lowercase().as_str()));
            if known {
                DAMAGED_FILE.to_owned()
            } else {
                format!("Eqho can't read this file. It reads {AUDIO_TYPES_LABEL}.")
            }
        })
}

/// MP3 and plain AAC files do not say how long they are, and the reader only guesses from their
/// size. Adding up their packets is exact and takes a moment, because nothing is decoded.
fn has_no_length(path: &Path) -> bool {
    path.extension()
        .is_some_and(|e| e.eq_ignore_ascii_case("mp3") || e.eq_ignore_ascii_case("aac"))
}

fn count_frames(path: &Path, track_id: u32) -> Option<u64> {
    let mut format = open_with_symphonia(path).ok()?;
    let mut frames = 0;
    while let Ok(packet) = format.next_packet() {
        if packet.track_id() == track_id {
            frames += packet.dur();
        }
    }
    (frames > 0).then_some(frames)
}

fn stream_with_symphonia(path: &Path, on_part: &mut OnAudioPart<'_>) -> Result<AudioEnd, String> {
    use symphonia::core::audio::SampleBuffer;
    use symphonia::core::codecs::{CODEC_TYPE_NULL, CODEC_TYPE_OPUS, DecoderOptions};
    use symphonia::core::errors::Error as SymphoniaError;

    let mut format = open_with_symphonia(path)?;
    let track = format
        .tracks()
        .iter()
        .find(|t| t.codec_params.codec != CODEC_TYPE_NULL)
        .ok_or_else(|| NO_SOUND.to_owned())?;
    let track_id = track.id;
    let frames = if has_no_length(path) {
        count_frames(path, track_id)
    } else {
        track.codec_params.n_frames
    };
    let length = match (track.codec_params.time_base, frames) {
        (Some(base), Some(frames)) => {
            let time = base.calc_time(frames);
            Some(time.seconds as f64 + time.frac)
        }
        (None, Some(frames)) => {
            track.codec_params.sample_rate.map(|rate| frames as f64 / f64::from(rate.max(1)))
        }
        _ => None,
    };
    let mut out = Output::new(on_part);
    if let Some(seconds) = length {
        out.length(seconds);
    }
    if track.codec_params.codec == CODEC_TYPE_OPUS {
        let head = track.codec_params.extra_data.clone();
        let end = stream_opus_track(format.as_mut(), track_id, head.as_deref(), &mut out)?;
        return Ok(if out.is_short_of(length) { AudioEnd::CutOff } else { end });
    }
    let mut decoder = symphonia::default::get_codecs()
        .make(&track.codec_params, &DecoderOptions::default())
        .map_err(|_| "The sound in this file has a format Eqho can't read.".to_owned())?;

    let mut mono = Vec::<f32>::new();
    let mut sample_buf: Option<SampleBuffer<f32>> = None;
    let mut end = AudioEnd::Whole;

    while out.wanted {
        let packet = match format.next_packet() {
            Ok(p) => p,
            Err(SymphoniaError::IoError(err))
                if err.kind() == std::io::ErrorKind::UnexpectedEof =>
            {
                break;
            }
            Err(SymphoniaError::ResetRequired) => {
                decoder.reset();
                continue;
            }
            Err(_) => {
                if out.any {
                    end = AudioEnd::CutOff;
                    break;
                }
                return Err(DAMAGED_FILE.to_owned());
            }
        };
        if packet.track_id() != track_id {
            continue;
        }
        let decoded = match decoder.decode(&packet) {
            Ok(d) => d,
            Err(SymphoniaError::DecodeError(_)) => continue,
            Err(_) => {
                if out.any {
                    end = AudioEnd::CutOff;
                    break;
                }
                return Err(DAMAGED_FILE.to_owned());
            }
        };
        let spec = *decoded.spec();
        mono.clear();
        let channels = spec.channels.count().max(1);
        let duration = decoded.capacity() as u64;
        let buf = sample_buf.get_or_insert_with(|| SampleBuffer::<f32>::new(duration, spec));
        if buf.capacity() < decoded.capacity() * channels {
            *buf = SampleBuffer::<f32>::new(duration, spec);
        }
        buf.copy_interleaved_ref(decoded);
        let interleaved = buf.samples();
        let inv_ch = 1.0 / channels as f32;
        for frame in interleaved.chunks_exact(channels) {
            let mut sum = 0.0_f32;
            for &s in frame {
                if s.is_finite() {
                    sum += s;
                }
            }
            mono.push((sum * inv_ch).clamp(-1.0, 1.0));
        }
        out.push(&mono, spec.rate);
    }

    if !out.any {
        return Err(NO_SOUND.to_owned());
    }
    out.finish();
    // Some files just stop, without an error from the decoder.
    let is_short = out.is_short_of(length);
    Ok(if is_short { AudioEnd::CutOff } else { end })
}

/// Decode an Opus track, the format of voice notes in WhatsApp, Telegram and Signal, and of most
/// WebM recordings. Symphonia opens these files but has no decoder for the sound itself.
fn stream_opus_track(
    format: &mut dyn FormatReader,
    track_id: u32,
    head: Option<&[u8]>,
    out: &mut Output<'_, '_>,
) -> Result<AudioEnd, String> {
    const OPUS_RATE: usize = 48_000;
    /// 120 ms at 48 kHz, the longest packet Opus allows.
    const MAX_FRAME: usize = 5_760;

    // "OpusHead", version, channel count, samples to skip at the start (RFC 7845, section 5.1).
    let head = head.filter(|h| h.len() >= 12 && h.starts_with(b"OpusHead"));
    let channels = head.map_or(1, |h| usize::from(h[9]));
    let mut skip = head.map_or(0, |h| usize::from(u16::from_le_bytes([h[10], h[11]])));
    if !(1..=2).contains(&channels) {
        return Err("Eqho can't read Opus files with more than two channels.".to_owned());
    }

    let mut decoder = opus_pure::OpusDecoder::new(OPUS_RATE as i32, channels)
        .map_err(|_| DAMAGED_FILE.to_owned())?;
    let mut buf = vec![0.0_f32; MAX_FRAME * channels];
    let mut mono = Vec::<f32>::new();
    let mut end = AudioEnd::Whole;
    while out.wanted {
        let packet = match format.next_packet() {
            Ok(packet) => packet,
            Err(symphonia::core::errors::Error::IoError(e))
                if e.kind() == std::io::ErrorKind::UnexpectedEof =>
            {
                break;
            }
            // What was read before this is still useful.
            Err(_) => {
                end = AudioEnd::CutOff;
                break;
            }
        };
        if packet.track_id() != track_id {
            continue;
        }
        let Ok(frames) = decoder.decode(&packet.data, MAX_FRAME, &mut buf) else {
            continue;
        };
        let skipped = skip.min(frames);
        skip -= skipped;
        mono.clear();
        mono.extend(
            buf[skipped * channels..frames * channels]
                .chunks_exact(channels)
                .map(|f| {
                    let mean = f.iter().sum::<f32>() / channels as f32;
                    if mean.is_finite() { mean.clamp(-1.0, 1.0) } else { 0.0 }
                }),
        );
        out.push(&mono, OPUS_RATE as u32);
    }
    if !out.any {
        return Err(NO_SOUND.to_owned());
    }
    out.finish();
    Ok(end)
}

/// How long the chunks of a recording are.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum ChunkLength {
    /// 18 to 28 seconds: the more a model hears at once, the better it writes.
    #[default]
    Long,
    /// 4 to 8 seconds, for models that lose words when several people talk in one chunk.
    Short,
}

impl ChunkLength {
    /// With long chunks, Parakeet's English models leave out sentences when speakers change, and
    /// Japanese loses or repeats some (measured, see `docs/ai/DECISIONS.md`, 2026-12-27).
    #[must_use]
    pub fn for_model(model: &str, language: &str) -> Self {
        match (model, language) {
            ("parakeet-110m-en" | "parakeet-tdt-v2" | "reazonspeech-ja", _)
            | ("cohere-transcribe-2.0-nano", "ja") => Self::Short,
            _ => Self::Long,
        }
    }

    const fn min(self) -> usize {
        SAMPLE_RATE * if matches!(self, Self::Long) { 18 } else { 4 }
    }

    const fn max(self) -> usize {
        SAMPLE_RATE * if matches!(self, Self::Long) { 28 } else { 8 }
    }
}

/// Where to cut the next chunk from more than `length.max()` samples: in the quietest moment of
/// the allowed stretch, so words are not cut mid-syllable.
fn cut_point(samples: &[f32], length: ChunkLength) -> usize {
    const WINDOW: usize = SAMPLE_RATE / 5; // 200 ms RMS window

    let mut best_pos = length.min();
    let mut best_energy = f32::INFINITY;
    let mut pos = length.min();
    while pos + WINDOW <= length.max() - WINDOW {
        let energy: f32 = samples[pos..pos + WINDOW].iter().map(|s| s * s).sum();
        if energy < best_energy {
            best_energy = energy;
            best_pos = pos + WINDOW / 2;
        }
        pos += WINDOW / 2;
    }
    best_pos
}

/// Take the next chunk off a 16 kHz mono recording that is in memory. `None` when it is over.
pub fn take_chunk<'a>(rest: &mut &'a [f32], length: ChunkLength) -> Option<&'a [f32]> {
    let end = if rest.len() > length.max() { cut_point(rest, length) } else { rest.len() };
    let (chunk, after) = rest.split_at(end);
    *rest = after;
    (!chunk.is_empty()).then_some(chunk)
}

/// [`take_chunk`] for a recording that is still being read.
#[derive(Debug, Default)]
pub struct Chunker {
    waiting: Vec<f32>,
    length: ChunkLength,
}

impl Chunker {
    pub fn set_length(&mut self, length: ChunkLength) {
        self.length = length;
    }

    pub fn push(&mut self, samples: &[f32]) {
        self.waiting.extend_from_slice(samples);
    }

    /// The next chunk, or `None` when it needs more samples first. `is_over` means that there are
    /// none left to come.
    pub fn next(&mut self, is_over: bool) -> Option<Vec<f32>> {
        if self.waiting.len() > self.length.max() {
            let after = self.waiting.split_off(cut_point(&self.waiting, self.length));
            return Some(std::mem::replace(&mut self.waiting, after));
        }
        (is_over && !self.waiting.is_empty()).then(|| std::mem::take(&mut self.waiting))
    }
}

/// Test-only microphone stand-in used when `EQHO_TEST_AUDIO` is set.
/// Feeds `WAVE_BLOCK_SAMPLES` (50 ms) blocks from a WAV file, then silence until dropped.
#[derive(Debug)]
pub struct TestAudioStream {
    stop: Arc<AtomicBool>,
    thread: Option<JoinHandle<()>>,
}

impl AudioStreamHandle for TestAudioStream {}

impl Drop for TestAudioStream {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Release);
        if let Some(handle) = self.thread.take() {
            let _ = handle.join();
        }
    }
}

impl TestAudioStream {
    /// Read `path` (16 kHz mono WAV via [`load_wav_16k_mono`]) and start feeding
    /// `WAVE_BLOCK_SAMPLES` blocks into `on_block`.
    pub fn start(path: &Path, on_block: AudioBlockCallback) -> Result<Self, PlatformError> {
        let samples = load_wav_16k_mono(path).map_err(PlatformError)?;
        let fast = std::env::var("EQHO_TEST_AUDIO_FAST")
            .map(|v| v == "1" || v.eq_ignore_ascii_case("true"))
            .unwrap_or(false);
        let block_delay = if fast {
            Duration::from_millis(2)
        } else {
            Duration::from_millis(50)
        };

        let stop = Arc::new(AtomicBool::new(false));
        let stop_thread = Arc::clone(&stop);

        let thread = thread::Builder::new()
            .name("eqho-test-audio".into())
            .spawn(move || {
                for chunk in samples.chunks(WAVE_BLOCK_SAMPLES) {
                    if stop_thread.load(Ordering::Acquire) {
                        return;
                    }
                    if chunk.len() == WAVE_BLOCK_SAMPLES {
                        on_block(chunk);
                    } else {
                        let mut padded = vec![0.0_f32; WAVE_BLOCK_SAMPLES];
                        padded[..chunk.len()].copy_from_slice(chunk);
                        on_block(&padded);
                    }
                    thread::sleep(block_delay);
                }

                let silence = vec![0.0_f32; WAVE_BLOCK_SAMPLES];
                while !stop_thread.load(Ordering::Acquire) {
                    on_block(&silence);
                    thread::sleep(block_delay);
                }
            })
            .map_err(|e| PlatformError(format!("failed to spawn test-audio thread: {e}")))?;

        Ok(Self {
            stop,
            thread: Some(thread),
        })
    }
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    fn build_wav(format_tag: u16, channels: u16, sample_rate: u32, bits: u16, data: &[u8]) -> Vec<u8> {
        let block_align = channels * (bits / 8);
        let byte_rate = sample_rate * u32::from(block_align);
        let data_len = data.len() as u32;
        let riff_len = 36 + data_len;

        let mut out = Vec::with_capacity(44 + data.len());
        out.extend_from_slice(b"RIFF");
        out.extend_from_slice(&riff_len.to_le_bytes());
        out.extend_from_slice(b"WAVE");
        out.extend_from_slice(b"fmt ");
        out.extend_from_slice(&16u32.to_le_bytes());
        out.extend_from_slice(&format_tag.to_le_bytes());
        out.extend_from_slice(&channels.to_le_bytes());
        out.extend_from_slice(&sample_rate.to_le_bytes());
        out.extend_from_slice(&byte_rate.to_le_bytes());
        out.extend_from_slice(&block_align.to_le_bytes());
        out.extend_from_slice(&bits.to_le_bytes());
        out.extend_from_slice(b"data");
        out.extend_from_slice(&data_len.to_le_bytes());
        out.extend_from_slice(data);
        out
    }

    fn decode_wav_bytes(bytes: &[u8]) -> Result<Vec<f32>, String> {
        let wav = WavReader::open(std::io::Cursor::new(bytes))?;
        collect(|on_part| wav.stream(on_part))
    }

    fn all_chunks(mut samples: &[f32], length: ChunkLength) -> Vec<&[f32]> {
        std::iter::from_fn(|| take_chunk(&mut samples, length)).collect()
    }

    #[test]
    fn a_recording_that_is_still_being_read_is_cut_in_the_same_places() {
        // Ninety seconds that get quiet for a moment now and then.
        let samples: Vec<f32> = (0..SAMPLE_RATE * 90)
            .map(|i| {
                let t = i as f32 / SAMPLE_RATE as f32;
                (t * 900.0).sin() * (0.05 + (t * 0.71).sin().abs())
            })
            .collect();
        let max = ChunkLength::Long.max();
        for (len, length) in [0, 100, max, max + 1, samples.len()]
            .into_iter()
            .flat_map(|len| [(len, ChunkLength::Long), (len, ChunkLength::Short)])
        {
            let expected: Vec<Vec<f32>> =
                all_chunks(&samples[..len], length).into_iter().map(<[f32]>::to_vec).collect();
            let mut chunker = Chunker::default();
            chunker.set_length(length);
            let mut got = Vec::new();
            for block in samples[..len].chunks(16_384) {
                chunker.push(block);
                while let Some(chunk) = chunker.next(false) {
                    got.push(chunk);
                }
            }
            while let Some(chunk) = chunker.next(true) {
                got.push(chunk);
            }
            assert!(got == expected, "{len} samples, {length:?}");
        }
    }

    /// The first second of this MP3 is dense and the rest nearly silent, so its size says little.
    #[test]
    fn the_length_of_an_mp3_is_counted_and_not_guessed() {
        let file = Path::new(env!("CARGO_MANIFEST_DIR")).join("testdata/tone_then_silence.mp3");
        let (mut seconds, mut samples) = (0.0, 0);
        let end = stream_audio_16k_mono(&file, &mut |part| {
            match part {
                AudioPart::Length(s) => seconds = s,
                AudioPart::Samples(s) => samples += s.len(),
            }
            true
        });
        assert_eq!(end, Ok(AudioEnd::Whole));
        let read = samples as f64 / SAMPLE_RATE as f64;
        assert!((19.9..20.3).contains(&read), "{read} seconds of sound");
        assert!((seconds - read).abs() < 0.1, "it said {seconds} and had {read}");
    }

    #[test]
    fn a_wav_file_that_ends_too_early_is_read_up_to_there() {
        let data: Vec<u8> = (0..32_000_i32).flat_map(|i| ((i % 200) as i16 * 50).to_le_bytes()).collect();
        let whole = build_wav(1, 1, 16_000, 16, &data);
        assert_eq!(decode_wav_bytes(&whole).unwrap().len(), 32_000);
        assert_eq!(decode_wav_bytes(&whole[..whole.len() - 20_000]).unwrap().len(), 22_000);

        let mut seconds = None;
        let mut samples = 0;
        let wav = WavReader::open(std::io::Cursor::new(&whole[..])).unwrap();
        let end = wav.stream(&mut |part| {
            match part {
                AudioPart::Length(s) => seconds = Some(s),
                AudioPart::Samples(s) => samples += s.len(),
            }
            true
        });
        assert_eq!((end, seconds, samples), (Ok(AudioEnd::Whole), Some(2.0), 32_000));
        assert!(decode_wav_bytes(b"RIFF").is_err());
        assert!(decode_wav_bytes(&whole[..30]).is_err());
    }

    #[test]
    fn decodes_pcm16_pcm24_and_f32_with_downmix_and_resample() {
        // Stereo 8 kHz PCM16 -> 16 kHz mono
        let mut pcm16 = Vec::new();
        for s in [16384i16, -16384i16, 8192i16, 8192i16] {
            pcm16.extend_from_slice(&s.to_le_bytes());
        }
        let wav16 = build_wav(1, 2, 8_000, 16, &pcm16);
        let out16 = decode_wav_bytes(&wav16).unwrap();
        assert_eq!(out16.len(), 4);
        assert!(out16[0].abs() < 1e-4);

        // Mono 16 kHz PCM24
        let mut pcm24 = Vec::new();
        // +0.5 = 4_194_304 = 0x400000
        pcm24.extend_from_slice(&[0x00, 0x00, 0x40]);
        let wav24 = build_wav(1, 1, 16_000, 24, &pcm24);
        let out24 = decode_wav_bytes(&wav24).unwrap();
        assert_eq!(out24.len(), 1);
        assert!((out24[0] - 0.5).abs() < 1e-4);

        // Mono 16 kHz IEEE float32
        let mut f32_bytes = Vec::new();
        f32_bytes.extend_from_slice(&(-0.25_f32).to_le_bytes());
        let wav32 = build_wav(3, 1, 16_000, 32, &f32_bytes);
        let out32 = decode_wav_bytes(&wav32).unwrap();
        assert_eq!(out32.len(), 1);
        assert!((out32[0] + 0.25).abs() < 1e-6);
    }

    /// Both files hold one second of a 440 Hz tone.
    #[test]
    fn opus_voice_notes_and_webm_recordings_are_read() {
        let data = Path::new(env!("CARGO_MANIFEST_DIR")).join("testdata");
        for name in ["tone_voice_note.opus", "tone_stereo.webm"] {
            let samples = load_audio_16k_mono(&data.join(name)).unwrap();
            let seconds = samples.len() as f32 / SAMPLE_RATE as f32;
            assert!((0.99..1.07).contains(&seconds), "{name}: {seconds} s");
            // Leave out the edges, where the encoder fades in and out.
            let middle = &samples[SAMPLE_RATE / 4..SAMPLE_RATE * 3 / 4];
            let rising = middle.windows(2).filter(|w| w[0] < 0.0 && w[1] >= 0.0).count();
            assert!((218..=222).contains(&rising), "{name}: {} Hz", rising * 2);
            let loudest = middle.iter().fold(0.0_f32, |m, s| m.max(s.abs()));
            assert!((0.08..0.2).contains(&loudest), "{name}: {loudest}");
        }
    }

    #[test]
    fn a_cut_off_opus_file_keeps_what_is_there() {
        let data = Path::new(env!("CARGO_MANIFEST_DIR")).join("testdata");
        let whole = fs::read(data.join("tone_voice_note.opus")).unwrap();
        let dir = std::env::temp_dir().join(format!("eqho_opus_cut_{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        let cut = dir.join("cut.opus");
        fs::write(&cut, &whole[..whole.len() * 2 / 3]).unwrap();
        let samples = load_audio_16k_mono(&cut).unwrap();
        assert!(samples.len() > SAMPLE_RATE / 3, "{}", samples.len());
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn write_wav_and_load_audio_roundtrip_and_chunk_split() {
        let dir = std::env::temp_dir().join(format!("eqho_wav_rt_{}", std::process::id()));
        let wav_path = dir.join("rec_test.wav");
        let input: Vec<f32> = (0..16_000)
            .map(|i| (i as f32 * 0.05).sin() * 0.5)
            .collect();
        write_wav_16k_mono(&wav_path, &input).unwrap();
        let decoded = load_audio_16k_mono(&wav_path).unwrap();
        assert_eq!(decoded.len(), input.len());
        assert!((decoded[100] - input[100]).abs() < 1e-3);

        // A recording of a minute is cut into chunks that cover all samples.
        let long = vec![0.1_f32; SAMPLE_RATE * 60];
        for (length, count) in [(ChunkLength::Long, 2..=4), (ChunkLength::Short, 8..=15)] {
            let chunks = all_chunks(&long, length);
            assert!(count.contains(&chunks.len()), "{length:?}: {}", chunks.len());
            assert!(chunks.iter().all(|c| c.len() <= length.max()));
            let total: usize = chunks.iter().map(|c| c.len()).sum();
            assert_eq!(total, long.len());
        }

        let _ = fs::remove_dir_all(&dir);
    }
}
