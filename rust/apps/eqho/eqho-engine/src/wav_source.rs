//! Pure-Rust RIFF/WAVE reader and `EQHO_TEST_AUDIO` stream feeder.

use std::fs::{self, File};
use std::io::Write;
use std::path::Path;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::thread::{self, JoinHandle};
use std::time::Duration;

use eqho_core::vad::{SAMPLE_RATE, WAVE_BLOCK_SAMPLES};
use eqho_platform::resample::resample_mono;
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

/// Decode a RIFF/WAVE file (PCM16, PCM24, or IEEE float32; mono or multi-channel)
/// into 16 kHz mono `f32` samples in `[-1.0, 1.0]`.
pub fn load_wav_16k_mono(path: &Path) -> Result<Vec<f32>, String> {
    let bytes = fs::read(path).map_err(|e| format!("failed to read WAV {}: {e}", path.display()))?;
    decode_wav_bytes(&bytes)
}

fn decode_wav_bytes(bytes: &[u8]) -> Result<Vec<f32>, String> {
    if bytes.len() < 12 || &bytes[0..4] != b"RIFF" || &bytes[8..12] != b"WAVE" {
        return Err("not a valid RIFF/WAVE file".into());
    }

    let mut fmt_tag: Option<u16> = None;
    let mut channels: u16 = 0;
    let mut sample_rate: u32 = 0;
    let mut bits_per_sample: u16 = 0;
    let mut data_slice: Option<&[u8]> = None;

    let mut pos = 12_usize;
    while pos + 8 <= bytes.len() {
        let chunk_id = &bytes[pos..pos + 4];
        let chunk_size = u32::from_le_bytes([
            bytes[pos + 4],
            bytes[pos + 5],
            bytes[pos + 6],
            bytes[pos + 7],
        ]) as usize;
        pos += 8;

        let end = pos.saturating_add(chunk_size).min(bytes.len());
        let payload = &bytes[pos..end];

        if chunk_id == b"fmt " {
            if payload.len() < 16 {
                return Err("WAV fmt chunk too short".into());
            }
            let raw_tag = u16::from_le_bytes([payload[0], payload[1]]);
            channels = u16::from_le_bytes([payload[2], payload[3]]);
            sample_rate = u32::from_le_bytes([payload[4], payload[5], payload[6], payload[7]]);
            bits_per_sample = u16::from_le_bytes([payload[14], payload[15]]);

            let resolved_tag = if raw_tag == WAVE_FORMAT_EXTENSIBLE && payload.len() >= 26 {
                u16::from_le_bytes([payload[24], payload[25]])
            } else {
                raw_tag
            };
            fmt_tag = Some(resolved_tag);
        } else if chunk_id == b"data" {
            data_slice = Some(payload);
        }

        // RIFF chunks are padded to an even byte boundary.
        pos = end + (chunk_size & 1);
    }

    let tag = fmt_tag.ok_or_else(|| "WAV missing fmt chunk".to_owned())?;
    let data = data_slice.ok_or_else(|| "WAV missing data chunk".to_owned())?;
    if channels == 0 || sample_rate == 0 {
        return Err("WAV has zero channels or sample rate".into());
    }

    let mono = match (tag, bits_per_sample) {
        (WAVE_FORMAT_PCM, 16) => decode_pcm16_mono(data, channels as usize),
        (WAVE_FORMAT_PCM, 24) => decode_pcm24_mono(data, channels as usize),
        (WAVE_FORMAT_IEEE_FLOAT, 32) => decode_f32_mono(data, channels as usize),
        (other_tag, other_bits) => {
            return Err(format!(
                "unsupported WAV format (tag={other_tag}, bits_per_sample={other_bits})"
            ));
        }
    };

    Ok(resample_mono(&mono, sample_rate, SAMPLE_RATE as u32))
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
    if path
        .extension()
        .and_then(|e| e.to_str())
        .is_some_and(|e| e.eq_ignore_ascii_case("wav"))
        && let Ok(samples) = load_wav_16k_mono(path)
    {
        return Ok(samples);
    }
    decode_audio_with_symphonia(path)
}

fn decode_audio_with_symphonia(path: &Path) -> Result<Vec<f32>, String> {
    use symphonia::core::audio::SampleBuffer;
    use symphonia::core::codecs::{CODEC_TYPE_NULL, CODEC_TYPE_OPUS, DecoderOptions};
    use symphonia::core::errors::Error as SymphoniaError;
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

    let probed = symphonia::default::get_probe()
        .format(
            &hint,
            mss,
            &FormatOptions::default(),
            &MetadataOptions::default(),
        )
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
        })?;

    let mut format = probed.format;
    let track = format
        .tracks()
        .iter()
        .find(|t| t.codec_params.codec != CODEC_TYPE_NULL)
        .ok_or_else(|| NO_SOUND.to_owned())?;
    let track_id = track.id;
    if track.codec_params.codec == CODEC_TYPE_OPUS {
        let head = track.codec_params.extra_data.clone();
        return decode_opus_track(format.as_mut(), track_id, head.as_deref());
    }
    let mut src_rate = track.codec_params.sample_rate.unwrap_or(SAMPLE_RATE as u32);
    let mut decoder = symphonia::default::get_codecs()
        .make(&track.codec_params, &DecoderOptions::default())
        .map_err(|_| "The sound in this file has a format Eqho can't read.".to_owned())?;

    let mut mono = Vec::<f32>::new();
    let mut sample_buf: Option<SampleBuffer<f32>> = None;

    loop {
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
                if !mono.is_empty() {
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
                if !mono.is_empty() {
                    break;
                }
                return Err(DAMAGED_FILE.to_owned());
            }
        };
        let spec = *decoded.spec();
        src_rate = spec.rate;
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
    }

    if mono.is_empty() {
        return Err(NO_SOUND.to_owned());
    }
    Ok(resample_mono(&mono, src_rate, SAMPLE_RATE as u32))
}

/// Decode an Opus track, the format of voice notes in WhatsApp, Telegram and Signal, and of most
/// WebM recordings. Symphonia opens these files but has no decoder for the sound itself.
fn decode_opus_track(
    format: &mut dyn symphonia::core::formats::FormatReader,
    track_id: u32,
    head: Option<&[u8]>,
) -> Result<Vec<f32>, String> {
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
    // A cut-off file ends with an error here. What was read before it is still useful.
    while let Ok(packet) = format.next_packet() {
        if packet.track_id() != track_id {
            continue;
        }
        let Ok(frames) = decoder.decode(&packet.data, MAX_FRAME, &mut buf) else {
            continue;
        };
        let skipped = skip.min(frames);
        skip -= skipped;
        mono.extend(
            buf[skipped * channels..frames * channels]
                .chunks_exact(channels)
                .map(|f| {
                    let mean = f.iter().sum::<f32>() / channels as f32;
                    if mean.is_finite() { mean.clamp(-1.0, 1.0) } else { 0.0 }
                }),
        );
    }
    if mono.is_empty() {
        return Err(NO_SOUND.to_owned());
    }
    Ok(resample_mono(&mono, OPUS_RATE as u32, SAMPLE_RATE as u32))
}

/// Split a long 16 kHz mono recording into ~25-second chunks, preferring quiet local RMS valleys
/// between 18 s and 28 s so words are not cut mid-syllable.
pub fn split_audio_into_chunks(samples: &[f32]) -> Vec<&[f32]> {
    const MAX_CHUNK: usize = SAMPLE_RATE * 28;
    const MIN_SPLIT: usize = SAMPLE_RATE * 18;
    const TARGET_CHUNK: usize = SAMPLE_RATE * 25;
    const WINDOW: usize = SAMPLE_RATE / 5; // 200 ms RMS window

    if samples.is_empty() {
        return Vec::new();
    }
    let mut chunks = Vec::new();
    let mut start = 0usize;
    while start < samples.len() {
        let remaining = samples.len() - start;
        if remaining <= MAX_CHUNK {
            chunks.push(&samples[start..]);
            break;
        }
        let search_lo = start + MIN_SPLIT;
        let search_hi = (start + MAX_CHUNK).min(samples.len()).saturating_sub(WINDOW);
        let mut best_pos = (start + TARGET_CHUNK).min(samples.len());
        let mut best_energy = f32::INFINITY;

        let mut pos = search_lo;
        while pos + WINDOW <= search_hi {
            let slice = &samples[pos..pos + WINDOW];
            let energy: f32 = slice.iter().map(|s| s * s).sum();
            if energy < best_energy {
                best_energy = energy;
                best_pos = pos + WINDOW / 2;
            }
            pos += WINDOW / 2;
        }
        chunks.push(&samples[start..best_pos]);
        start = best_pos;
    }
    chunks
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

        // Long 60-second recording splits into clean ~25s chunks covering all samples.
        let long = vec![0.1_f32; SAMPLE_RATE * 60];
        let chunks = split_audio_into_chunks(&long);
        assert!(chunks.len() >= 2 && chunks.len() <= 4);
        let total: usize = chunks.iter().map(|c| c.len()).sum();
        assert_eq!(total, long.len());

        let _ = fs::remove_dir_all(&dir);
    }
}
