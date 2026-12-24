//! Reads compressed audio files in a helper process.
//!
//! The decoders are plain Rust, but a damaged file can still make them panic or ask for gigabytes
//! of memory, and either one would close the whole app. In a helper (`Eqho --read-audio <file>`)
//! only the helper ends, and the person gets a message about that one file.

use std::io::{BufWriter, Read, Write};
use std::path::Path;
use std::process::{Command, Stdio};
use std::sync::mpsc;
use std::time::Duration;

use crate::wav_source::{DAMAGED_FILE, load_audio_16k_mono, load_wav_16k_mono};

/// First argument of the helper, followed by the file.
pub const READ_AUDIO_ARG: &str = "--read-audio";

/// The answer starts with one of these. Samples follow as a count and little-endian `f32`,
/// a message as text up to the end.
const SAMPLES: u8 = 1;
const MESSAGE: u8 = 2;

/// The helper: decode `path` and write the answer to standard output. Returns the exit code.
pub fn run_reader(path: &Path) -> u8 {
    // A panic is one of the expected ends here, and the app has its own message for it.
    std::panic::set_hook(Box::new(|_| {}));
    let mut out = BufWriter::new(std::io::stdout().lock());
    let written = match load_audio_16k_mono(path) {
        Ok(samples) => write_samples(&mut out, &samples),
        Err(message) => out
            .write_all(&[MESSAGE])
            .and_then(|()| out.write_all(message.as_bytes())),
    };
    u8::from(written.and_then(|()| out.flush()).is_err())
}

fn write_samples(out: &mut impl Write, samples: &[f32]) -> std::io::Result<()> {
    out.write_all(&[SAMPLES])?;
    out.write_all(&(samples.len() as u64).to_le_bytes())?;
    for s in samples {
        out.write_all(&s.to_le_bytes())?;
    }
    Ok(())
}

/// Read an audio file as 16 kHz mono, with `helper` (the Eqho program itself) doing the decoding.
///
/// Plain WAV files are read directly, and so is everything when there is no helper.
pub fn read_audio_file(helper: Option<&Path>, path: &Path) -> Result<Vec<f32>, String> {
    let Some(helper) = helper else {
        return load_audio_16k_mono(path);
    };
    if path.extension().is_some_and(|e| e.eq_ignore_ascii_case("wav"))
        && let Ok(samples) = load_wav_16k_mono(path)
    {
        return Ok(samples);
    }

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
    let mut child = command
        .spawn()
        .map_err(|e| format!("Eqho could not start reading the file: {e}"))?;
    let Some(answer) = child.stdout.take() else {
        let _ = child.kill();
        let _ = child.wait();
        return Err(DAMAGED_FILE.to_owned());
    };

    let (tx, rx) = mpsc::channel();
    let reader = std::thread::Builder::new()
        .name("eqho-read-audio".into())
        .spawn(move || {
            let _ = tx.send(parse_answer(answer));
        });
    // Reading takes seconds even for hours of audio. Without a limit, a file that sends a decoder
    // round in circles would keep the Audio tab busy for ever.
    let megabytes = path.metadata().map_or(0, |m| m.len() / 1_000_000);
    let limit = Duration::from_secs(60 + 2 * megabytes);
    let result = rx.recv_timeout(limit).ok().flatten();
    if result.is_none() {
        let _ = child.kill();
    }
    let _ = child.wait();
    if let Ok(reader) = reader {
        let _ = reader.join();
    }
    result.unwrap_or_else(|| Err(DAMAGED_FILE.to_owned()))
}

/// `None` when the helper ended before it gave a whole answer.
fn parse_answer(mut from: impl Read) -> Option<Result<Vec<f32>, String>> {
    let mut kind = [0_u8];
    from.read_exact(&mut kind).ok()?;
    if kind[0] == MESSAGE {
        let mut message = String::new();
        from.read_to_string(&mut message).ok()?;
        return Some(Err(message));
    }
    if kind[0] != SAMPLES {
        return None;
    }
    let mut count = [0_u8; 8];
    from.read_exact(&mut count).ok()?;
    let count = usize::try_from(u64::from_le_bytes(count)).ok()?;
    let mut samples = Vec::new();
    let mut block = vec![0_u8; 256 * 1024];
    while samples.len() < count {
        let bytes = ((count - samples.len()) * 4).min(block.len());
        from.read_exact(&mut block[..bytes]).ok()?;
        samples.extend(
            block[..bytes]
                .chunks_exact(4)
                .map(|b| f32::from_le_bytes([b[0], b[1], b[2], b[3]])),
        );
    }
    Some(Ok(samples))
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    #[test]
    fn an_answer_arrives_whole_or_not_at_all() {
        let samples: Vec<f32> = (0..100_000).map(|i| i as f32 / 100_000.0).collect();
        let mut bytes = Vec::new();
        write_samples(&mut bytes, &samples).unwrap();
        assert_eq!(parse_answer(&bytes[..]), Some(Ok(samples)));
        assert_eq!(parse_answer(&bytes[..bytes.len() - 1]), None);
        assert_eq!(parse_answer(&bytes[..5]), None);
        assert_eq!(parse_answer(&[][..]), None);
        assert_eq!(parse_answer(&b"\x02no sound"[..]), Some(Err("no sound".into())));
    }
}
