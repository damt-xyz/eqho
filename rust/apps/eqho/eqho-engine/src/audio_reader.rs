//! Reads audio files in a helper process, a piece at a time.
//!
//! The decoders are plain Rust, but a damaged file can still make them panic or ask for gigabytes
//! of memory, and either one would close the whole app. In a helper (`Eqho --read-audio <file>`)
//! only the helper ends, and the person gets a message about that one file.
//!
//! The helper waits while nobody takes its samples, so a recording of many hours needs as little
//! memory as a short one.

use std::io::{BufReader, BufWriter, Read, Write};
use std::path::Path;
use std::process::{Child, Command, Stdio};
use std::sync::mpsc::{Receiver, RecvTimeoutError, SyncSender, sync_channel};
use std::time::{Duration, Instant};

use eqho_core::vad::SAMPLE_RATE;

use crate::wav_source::{
    AudioEnd, AudioPart, ChunkLength, Chunker, DAMAGED_FILE, has_wav_name, open_wav, take_chunk,
    stream_audio_16k_mono,
};

/// First argument of the helper, followed by the file.
pub const READ_AUDIO_ARG: &str = "--read-audio";

/// The answer is a row of these, each with its content: the length in seconds as `f64`, a block of
/// samples as a count (`u32`) and `f32` values, whether the file was whole, or a message as text.
/// All numbers are little-endian. After `END` and `MESSAGE` nothing more comes.
const LENGTH: u8 = 1;
const SAMPLES: u8 = 2;
const END: u8 = 3;
const MESSAGE: u8 = 4;

/// The largest block the app accepts, five minutes. The helper sends about a second at a time.
const MAX_BLOCK: usize = SAMPLE_RATE * 300;
/// Reading a second of audio takes about a millisecond. Without a limit, a file that sends a
/// decoder round in circles would keep the Audio tab busy for ever.
const STALLED: Duration = Duration::from_secs(60);
/// Blocks read ahead of the speech model.
const READ_AHEAD: usize = 64;

/// The helper: decode `path` and write the answer to standard output. Returns the exit code.
pub fn run_reader(path: &Path) -> u8 {
    // A panic is one of the expected ends here, and the app has its own message for it.
    std::panic::set_hook(Box::new(|_| {}));
    let mut out = BufWriter::new(std::io::stdout().lock());
    u8::from(write_answer(path, &mut out).and_then(|()| out.flush()).is_err())
}

fn write_answer(path: &Path, out: &mut impl Write) -> std::io::Result<()> {
    let mut written = Ok(());
    let end = stream_audio_16k_mono(path, &mut |part| {
        written = write_part(out, part);
        written.is_ok()
    });
    written?;
    match end {
        Ok(end) => out.write_all(&[END, u8::from(end == AudioEnd::Whole)]),
        Err(message) => {
            out.write_all(&[MESSAGE])?;
            out.write_all(message.as_bytes())
        }
    }
}

fn write_part(out: &mut impl Write, part: AudioPart<'_>) -> std::io::Result<()> {
    match part {
        AudioPart::Length(seconds) => {
            out.write_all(&[LENGTH])?;
            out.write_all(&seconds.to_le_bytes())
        }
        AudioPart::Samples(samples) => {
            for block in samples.chunks(MAX_BLOCK) {
                out.write_all(&[SAMPLES])?;
                out.write_all(&(block.len() as u32).to_le_bytes())?;
                for s in block {
                    out.write_all(&s.to_le_bytes())?;
                }
            }
            Ok(())
        }
    }
}

/// What the reading thread hands to [`AudioFile`].
#[derive(Debug, PartialEq)]
enum News {
    Length(f64),
    Samples(Vec<f32>),
    End(AudioEnd),
    Problem(String),
}

/// `None` when the helper ended before it gave a whole answer.
fn read_news(from: &mut impl Read) -> Option<News> {
    let mut kind = [0_u8];
    from.read_exact(&mut kind).ok()?;
    match kind[0] {
        LENGTH => {
            let mut seconds = [0_u8; 8];
            from.read_exact(&mut seconds).ok()?;
            Some(News::Length(f64::from_le_bytes(seconds)))
        }
        SAMPLES => {
            let mut count = [0_u8; 4];
            from.read_exact(&mut count).ok()?;
            let count = usize::try_from(u32::from_le_bytes(count)).ok()?;
            if count > MAX_BLOCK {
                return None;
            }
            let mut bytes = vec![0_u8; count * 4];
            from.read_exact(&mut bytes).ok()?;
            let samples = bytes
                .chunks_exact(4)
                .map(|b| f32::from_le_bytes([b[0], b[1], b[2], b[3]]))
                .collect();
            Some(News::Samples(samples))
        }
        END => {
            let mut whole = [0_u8];
            from.read_exact(&mut whole).ok()?;
            Some(News::End(if whole[0] == 1 { AudioEnd::Whole } else { AudioEnd::CutOff }))
        }
        MESSAGE => {
            let mut message = String::new();
            from.read_to_string(&mut message).ok()?;
            Some(News::Problem(message))
        }
        _ => None,
    }
}

/// A recording that is given to the speech model one chunk at a time.
pub trait Recording {
    /// How long the chunks are from now on. The coordinator asks for what suits the model.
    fn set_chunk_length(&mut self, length: ChunkLength);
    /// The next chunk, or `None` at the end. `is_stopped` is asked while
    /// waiting, and ends the recording early.
    fn next_chunk(&mut self, is_stopped: &dyn Fn() -> bool) -> Result<Option<Vec<f32>>, String>;
    /// The length in seconds, once it is known.
    fn seconds(&self) -> Option<f64>;
    /// Whether the file ended before its time.
    fn is_cut_off(&self) -> bool {
        false
    }
}

/// Sound that is in memory already.
#[derive(Debug)]
pub struct LoadedRecording<'a> {
    rest: &'a [f32],
    length: ChunkLength,
    seconds: f64,
}

impl<'a> LoadedRecording<'a> {
    #[must_use]
    pub fn new(samples: &'a [f32]) -> Self {
        Self {
            rest: samples,
            length: ChunkLength::default(),
            seconds: samples.len() as f64 / SAMPLE_RATE as f64,
        }
    }
}

impl Recording for LoadedRecording<'_> {
    fn set_chunk_length(&mut self, length: ChunkLength) {
        self.length = length;
    }

    fn next_chunk(&mut self, _is_stopped: &dyn Fn() -> bool) -> Result<Option<Vec<f32>>, String> {
        Ok(take_chunk(&mut self.rest, self.length).map(<[f32]>::to_vec))
    }

    fn seconds(&self) -> Option<f64> {
        Some(self.seconds)
    }
}

/// An audio file that is being read.
#[derive(Debug)]
pub struct AudioFile {
    news: Receiver<News>,
    helper: Option<Child>,
    chunker: Chunker,
    seconds: Option<f64>,
    end: Option<AudioEnd>,
}

impl AudioFile {
    /// Start reading a file, with `helper` (the Eqho program itself) doing the decoding.
    ///
    /// Plain WAV files are read directly, and so is everything when there is no helper.
    pub fn open(helper: Option<&Path>, path: &Path) -> Result<Self, String> {
        let is_plain_wav = || has_wav_name(path) && open_wav(path).is_ok();
        let mut child = match helper {
            Some(helper) if !is_plain_wav() => Some(start_helper(helper, path)?),
            _ => None,
        };
        let answer = child.as_mut().and_then(|c| c.stdout.take());
        let (tell, news) = sync_channel(READ_AHEAD);
        let path = path.to_path_buf();
        let reader = std::thread::Builder::new()
            .name("eqho-read-audio".into())
            .spawn(move || match answer {
                Some(answer) => pass_on(BufReader::new(answer), &tell),
                None => read_here(&path, &tell),
            });
        let mut file = Self { news, helper: child, chunker: Chunker::default(), seconds: None, end: None };
        if let Err(e) = reader {
            file.end_helper();
            return Err(format!("Eqho could not start reading the file: {e}"));
        }
        Ok(file)
    }

    fn end_helper(&mut self) {
        if let Some(mut helper) = self.helper.take() {
            let _ = helper.kill();
            let _ = helper.wait();
        }
    }
}

impl Drop for AudioFile {
    fn drop(&mut self) {
        self.end_helper();
    }
}

impl Recording for AudioFile {
    fn set_chunk_length(&mut self, length: ChunkLength) {
        self.chunker.set_length(length);
    }

    fn next_chunk(&mut self, is_stopped: &dyn Fn() -> bool) -> Result<Option<Vec<f32>>, String> {
        let mut waiting_since = Instant::now();
        loop {
            if let Some(chunk) = self.chunker.next(self.end.is_some()) {
                return Ok(Some(chunk));
            }
            if self.end.is_some() || is_stopped() {
                return Ok(None);
            }
            match self.news.recv_timeout(Duration::from_millis(200)) {
                Ok(News::Samples(samples)) => {
                    waiting_since = Instant::now();
                    self.chunker.push(&samples);
                }
                Ok(News::Length(seconds)) => self.seconds = Some(seconds),
                Ok(News::End(end)) => self.end = Some(end),
                Ok(News::Problem(message)) => return Err(message),
                Err(RecvTimeoutError::Timeout) if waiting_since.elapsed() < STALLED => {}
                Err(_) => {
                    self.end_helper();
                    return Err(DAMAGED_FILE.to_owned());
                }
            }
        }
    }

    fn seconds(&self) -> Option<f64> {
        self.seconds
    }

    fn is_cut_off(&self) -> bool {
        self.end == Some(AudioEnd::CutOff)
    }
}

fn start_helper(helper: &Path, path: &Path) -> Result<Child, String> {
    let mut command = Command::new(helper);
    command
        .arg(READ_AUDIO_ARG)
        .arg(path)
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::null());
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        command.creation_flags(CREATE_NO_WINDOW);
    }
    command
        .spawn()
        .map_err(|e| format!("Eqho could not start reading the file: {e}"))
}

/// Pass on what the helper writes, until it is done or nobody listens any more.
fn pass_on(mut answer: impl Read, tell: &SyncSender<News>) {
    while let Some(news) = read_news(&mut answer) {
        let is_last = matches!(news, News::End(_) | News::Problem(_));
        if tell.send(news).is_err() || is_last {
            return;
        }
    }
}

fn read_here(path: &Path, tell: &SyncSender<News>) {
    let end = stream_audio_16k_mono(path, &mut |part| {
        let news = match part {
            AudioPart::Length(seconds) => News::Length(seconds),
            AudioPart::Samples(samples) => News::Samples(samples.to_vec()),
        };
        tell.send(news).is_ok()
    });
    let _ = tell.send(match end {
        Ok(end) => News::End(end),
        Err(message) => News::Problem(message),
    });
}

/// Read a whole audio file as 16 kHz mono, the way [`AudioFile`] does. For short files and tests.
pub fn read_audio_file(helper: Option<&Path>, path: &Path) -> Result<Vec<f32>, String> {
    let mut file = AudioFile::open(helper, path)?;
    let mut samples = Vec::new();
    while let Some(chunk) = file.next_chunk(&|| false)? {
        samples.extend(chunk);
    }
    Ok(samples)
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    fn all_news(mut bytes: &[u8]) -> Vec<News> {
        std::iter::from_fn(|| read_news(&mut bytes)).collect()
    }

    #[test]
    fn a_part_arrives_whole_or_not_at_all() {
        let samples: Vec<f32> = (0..100_000).map(|i| i as f32 / 100_000.0).collect();
        let mut bytes = Vec::new();
        write_part(&mut bytes, AudioPart::Length(6.25)).unwrap();
        write_part(&mut bytes, AudioPart::Samples(&samples)).unwrap();
        let sound = || vec![News::Length(6.25), News::Samples(samples.clone())];
        assert_eq!(all_news(&bytes), sound());
        assert_eq!(all_news(&bytes[..bytes.len() - 1]), vec![News::Length(6.25)]);
        assert_eq!(all_news(&bytes[..5]), vec![]);

        let mut whole = bytes.clone();
        whole.extend([END, 1]);
        assert_eq!(all_news(&whole).last(), Some(&News::End(AudioEnd::Whole)));
        whole.pop();
        whole.push(0);
        assert_eq!(all_news(&whole).last(), Some(&News::End(AudioEnd::CutOff)));

        assert_eq!(all_news(b"\x04no sound"), vec![News::Problem("no sound".into())]);
        // A block that claims to be far too large.
        assert_eq!(all_news(&[SAMPLES, 0xFF, 0xFF, 0xFF, 0xFF, 1, 2]), vec![]);
    }

    #[test]
    fn a_helper_that_ends_early_gives_a_message() {
        let (tell, news) = sync_channel(4);
        let mut file =
            AudioFile { news, helper: None, chunker: Chunker::default(), seconds: None, end: None };
        tell.send(News::Samples(vec![0.1; SAMPLE_RATE * 30])).unwrap();
        drop(tell);
        assert!(file.next_chunk(&|| false).unwrap().is_some());
        assert_eq!(file.next_chunk(&|| false), Err(DAMAGED_FILE.to_owned()));
    }
}
