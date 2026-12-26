//! TinyASR for Eqho, the same code on the desktop and on Android.
//!
//! A language pack is one folder with two files as they were downloaded: the model (`*.tzf.gz`) and the
//! speech detector ([`VAD_FILE`]). Everything runs on the processor, without extra libraries.
//!
//! The desktop app uses it only inside its separate speech process (`Eqho --model-host`).

use std::fs::File;
use std::io::Read;
use std::path::{Path, PathBuf};

use flate2::read::GzDecoder;

mod detector;

pub use detector::SpeechDetector;

/// The speech detector that comes with every language pack.
pub const VAD_FILE: &str = "silero_vad.onnx.gz";
/// All audio is mono, 16,000 samples per second.
pub const SAMPLE_RATE: usize = tinyasr::SAMPLE_RATE as usize;

/// No file of a pack is bigger than this once it is unpacked (the biggest one today is 45 MB).
const MAX_UNPACKED_BYTES: u64 = 256 * 1024 * 1024;
/// More threads than this do not make it faster.
const MAX_THREADS: usize = 8;
/// A recording with less speech than this may come back empty: a cough is not a sentence.
const MIN_SPEECH_SECS: f32 = 0.6;
/// Silence added around a recording for the second try.
const PAD_FRONT: usize = SAMPLE_RATE / 2;
const PAD_BACK: usize = SAMPLE_RATE;
/// The user's own words, at most this many: more would make common words worse.
const MAX_OWN_WORDS: usize = 200;

#[derive(Debug, thiserror::Error)]
pub enum TinyError {
    #[error("the language pack is not complete: {0} is missing")]
    Missing(String),
    #[error("{file} could not be read: {source}")]
    Read {
        file: String,
        source: std::io::Error,
    },
    #[error("{0} is too big to be a language pack")]
    TooBig(String),
    #[error("the language pack could not be opened: {0}")]
    Load(String),
    #[error("this language pack does not know \"{0}\"")]
    Language(String),
}

/// One sentence or part of it, with its place in the recording.
#[derive(Debug, Clone, PartialEq)]
pub struct TinySegment {
    pub text: String,
    pub start_ms: u64,
    pub end_ms: u64,
}

/// A loaded language pack.
pub struct TinyEngine {
    models: tinyasr::Models,
    /// Tells whether an empty result is right: see [`Self::hears_speech`].
    vad: tinyasr::Vad,
}

impl std::fmt::Debug for TinyEngine {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("TinyEngine")
            .field("languages", &self.models.langs())
            .finish_non_exhaustive()
    }
}

impl TinyEngine {
    /// Open the language pack in `dir`.
    pub fn load(dir: &Path, threads: usize) -> Result<Self, TinyError> {
        let model = unpack(&find_model(dir)?)?;
        let vad = unpack(&dir.join(VAD_FILE))?;
        let mut models = tinyasr::Models::load(tinyasr::Files {
            asr: &model,
            vad: &vad,
        })
        .map_err(|e| TinyError::Load(e.to_owned()))?;
        models.set_threads(threads.clamp(1, MAX_THREADS));
        let vad = tinyasr::Vad::from_onnx(&vad).map_err(|e| TinyError::Load(e.to_owned()))?;
        Ok(Self { models, vad })
    }

    /// The language codes of this pack, as the model names them.
    #[must_use]
    pub fn languages(&self) -> Vec<&str> {
        self.models.langs()
    }

    /// Write down `samples` in `language` (`"mk"`, `"sr"`, ...).
    ///
    /// `own_words` are names and special words of the user, separated by commas or line breaks. The
    /// engine then prefers them where they fit what it heard.
    pub fn transcribe(
        &self,
        samples: &[f32],
        language: &str,
        own_words: &str,
    ) -> Result<Vec<TinySegment>, TinyError> {
        self.transcribe_while(samples, language, own_words, |_| true)
    }

    /// Like [`Self::transcribe`], but `on_piece` gets every finished piece at once and stops the
    /// work by returning `false`. A piece is at most 20 seconds of speech. What was written down
    /// until then is returned.
    pub fn transcribe_while(
        &self,
        samples: &[f32],
        language: &str,
        own_words: &str,
        mut on_piece: impl FnMut(&TinySegment) -> bool,
    ) -> Result<Vec<TinySegment>, TinyError> {
        let words = split_own_words(own_words);
        let pieces = self.run(samples, language, &words, tinyasr::DEFAULT_BEAM, &mut on_piece)?;
        if !pieces.is_empty() || !self.hears_speech(samples) {
            return Ok(pieces);
        }

        // About 4 of 1,000 clear recordings come back empty. A little silence around them helps, and
        // if not, the simplest search does (tested on 34 of them: 28 were written down after this).
        let mut padded = vec![0.0; PAD_FRONT + samples.len() + PAD_BACK];
        padded[PAD_FRONT..PAD_FRONT + samples.len()].copy_from_slice(samples);
        let mut on_padded = |piece: &TinySegment| on_piece(&without_padding(piece));
        for beam in [tinyasr::DEFAULT_BEAM, 1] {
            let pieces = self.run(&padded, language, &words, beam, &mut on_padded)?;
            if !pieces.is_empty() {
                return Ok(pieces.iter().map(without_padding).collect());
            }
        }
        Ok(Vec::new())
    }

    fn run(
        &self,
        samples: &[f32],
        language: &str,
        own_words: &[&str],
        beam: usize,
        on_piece: &mut dyn FnMut(&TinySegment) -> bool,
    ) -> Result<Vec<TinySegment>, TinyError> {
        let code = self.model_language(language);
        let mut run = tinyasr::Transcription::new(&self.models, code, beam)
            .map_err(|_| TinyError::Language(language.to_owned()))?;
        if !own_words.is_empty() {
            run.set_context_phrases(own_words, tinyasr::DEFAULT_CONTEXT_SCORE);
        }
        run.push(samples);
        run.finish();
        let mut pieces = Vec::new();
        for words in run {
            let Some(piece) = join_words(&words) else {
                continue;
            };
            let go_on = on_piece(&piece);
            pieces.push(piece);
            if !go_on {
                break;
            }
        }
        Ok(pieces)
    }

    /// Whether there is enough speech in `samples` that something should have been written down.
    fn hears_speech(&self, samples: &[f32]) -> bool {
        const CHUNK: usize = 512;
        let mut state = tinyasr::VadState::new();
        let mut speech = 0;
        for chunk in samples.chunks_exact(CHUNK) {
            if self.vad.chunk(&mut state, chunk) > 0.5 {
                speech += CHUNK;
            }
            if speech as f32 >= MIN_SPEECH_SECS * SAMPLE_RATE as f32 {
                return true;
            }
        }
        false
    }

    /// The model's own name for `language`: Serbian and Norwegian have two written forms in it.
    fn model_language<'a>(&'a self, language: &'a str) -> &'a str {
        let code = language.trim();
        let preferred: &[&str] = match code.to_ascii_lowercase().as_str() {
            "sr" => &["sr-Cyrl", "sr"],
            "no" => &["nb", "no-Bokmål", "no"],
            "zh" => &["zh-Hans", "zh"],
            _ => &[],
        };
        let have = self.models.langs();
        preferred
            .iter()
            .find_map(|want| have.iter().find(|h| h.eq_ignore_ascii_case(want)))
            .copied()
            .unwrap_or(code)
    }
}

/// Phone and sound card samples (16 bit) as the engine needs them.
#[must_use]
pub fn samples_from_i16(pcm: &[i16]) -> Vec<f32> {
    pcm.iter().map(|&s| f32::from(s) / 32768.0).collect()
}

/// All pieces as one text. Chinese, Japanese, Thai and Lao do not put spaces between sentences.
#[must_use]
pub fn plain_text(pieces: &[TinySegment], language: &str) -> String {
    let gap = match language.trim().to_ascii_lowercase().as_str() {
        "zh" | "ja" | "th" | "lo" => "",
        _ => " ",
    };
    let texts: Vec<&str> = pieces.iter().map(|p| p.text.as_str()).collect();
    texts.join(gap)
}

fn find_model(dir: &Path) -> Result<PathBuf, TinyError> {
    let missing = || TinyError::Missing("the model (*.tzf.gz)".to_owned());
    std::fs::read_dir(dir)
        .map_err(|_| missing())?
        .flatten()
        .map(|entry| entry.path())
        .find(|path| path.to_string_lossy().ends_with(".tzf.gz"))
        .ok_or_else(missing)
}

fn unpack(path: &Path) -> Result<Vec<u8>, TinyError> {
    let name = path
        .file_name()
        .map_or_else(String::new, |n| n.to_string_lossy().into_owned());
    let file = File::open(path).map_err(|_| TinyError::Missing(name.clone()))?;
    let packed = file.metadata().map_or(0, |m| m.len());
    // The packs shrink only a little when packed, so this is close to the final size.
    let mut out = Vec::with_capacity(usize::try_from(packed + packed / 7).unwrap_or(0));
    GzDecoder::new(file)
        .take(MAX_UNPACKED_BYTES + 1)
        .read_to_end(&mut out)
        .map_err(|source| TinyError::Read {
            file: name.clone(),
            source,
        })?;
    if out.len() as u64 > MAX_UNPACKED_BYTES {
        return Err(TinyError::TooBig(name));
    }
    Ok(out)
}

/// The times of `piece` in the recording without the silence that was added in front.
fn without_padding(piece: &TinySegment) -> TinySegment {
    let front_ms = (PAD_FRONT * 1000 / SAMPLE_RATE) as u64;
    TinySegment {
        text: piece.text.clone(),
        start_ms: piece.start_ms.saturating_sub(front_ms),
        end_ms: piece.end_ms.saturating_sub(front_ms),
    }
}

fn split_own_words(raw: &str) -> Vec<&str> {
    raw.split([',', ';', '\n', '\r'])
        .map(str::trim)
        .filter(|w| !w.is_empty())
        .take(MAX_OWN_WORDS)
        .collect()
}

fn join_words(words: &[tinyasr::Word]) -> Option<TinySegment> {
    let mut text = String::new();
    for word in words {
        let part = word.text.trim();
        if part.is_empty() {
            continue;
        }
        if !text.is_empty() && !word.join {
            text.push(' ');
        }
        text.push_str(part);
    }
    if text.is_empty() {
        return None;
    }
    let ms = |seconds: f32| (f64::from(seconds.max(0.0)) * 1000.0).round() as u64;
    Some(TinySegment {
        text: with_whole_am(&text),
        start_ms: words.first().map_or(0, |w| ms(w.start)),
        end_ms: words.last().map_or(0, |w| ms(w.end)),
    })
}

/// The model writes the Thai and Lao vowel "am" as two signs, a ring and a long "a". Everybody types
/// it as one, and a search for the word for water would not find the other spelling. A tone mark can
/// stand before or after the ring; in front of the joined vowel is its normal place.
fn with_whole_am(text: &str) -> String {
    let is_tone = |c: char| matches!(c, '\u{0E48}'..='\u{0E4B}' | '\u{0EC8}'..='\u{0ECB}');
    let whole = |ring: char, a: Option<char>| match (ring, a) {
        ('\u{0E4D}', Some('\u{0E32}')) => Some('\u{0E33}'),
        ('\u{0ECD}', Some('\u{0EB2}')) => Some('\u{0EB3}'),
        _ => None,
    };
    let mut out = String::with_capacity(text.len());
    let mut rest = text.chars();
    while let Some(c) = rest.next() {
        let mut ahead = rest.clone();
        let next = ahead.next();
        if let Some(am) = whole(c, next) {
            out.push(am);
            rest = ahead;
        } else if let (Some(tone), Some(am)) = (next.filter(|&n| is_tone(n)), whole(c, ahead.next())) {
            out.extend([tone, am]);
            rest = ahead;
        } else {
            out.push(c);
        }
    }
    out
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    fn word(text: &str, start: f32, end: f32, join: bool) -> tinyasr::Word {
        tinyasr::Word {
            text: text.to_owned(),
            start,
            end,
            join,
        }
    }

    #[test]
    fn words_become_one_line_with_its_time() {
        let words = [
            word("Добар", 0.5, 0.8, false),
            word(" ден,", 0.9, 1.25, false),
            word("", 1.3, 1.3, false),
        ];
        let line = join_words(&words[..2]).unwrap();
        assert_eq!(
            (line.text.as_str(), line.start_ms, line.end_ms),
            ("Добар ден,", 500, 1250)
        );
        assert_eq!(join_words(&words[2..]), None);
        // Chinese and Japanese have no spaces between the parts.
        let line = join_words(&[word("你", 0.0, 0.2, false), word("好", 0.2, 0.4, true)]).unwrap();
        assert_eq!(line.text, "你好");
    }

    #[test]
    fn the_thai_and_lao_am_is_one_sign() {
        for (heard, written) in [
            ("\u{0E17}\u{0E4D}\u{0E32}", "\u{0E17}\u{0E33}"),
            // The tone mark before and after the ring: "water".
            ("\u{0E19}\u{0E49}\u{0E4D}\u{0E32}", "\u{0E19}\u{0E49}\u{0E33}"),
            ("\u{0E19}\u{0E4D}\u{0E49}\u{0E32}", "\u{0E19}\u{0E49}\u{0E33}"),
            ("\u{0E99}\u{0EC9}\u{0ECD}\u{0EB2}", "\u{0E99}\u{0EC9}\u{0EB3}"),
            // Already one sign, a ring without the "a", and other languages stay as they are.
            ("\u{0E17}\u{0E33}", "\u{0E17}\u{0E33}"),
            ("\u{0E9A}\u{0ECD}\u{0EC8}", "\u{0E9A}\u{0ECD}\u{0EC8}"),
            ("Dobar dan.", "Dobar dan."),
        ] {
            assert_eq!(with_whole_am(heard), written, "{heard}");
            // The two signs can also come in two parts.
            let parts: Vec<_> = heard.chars().map(|c| word(&c.to_string(), 0.0, 0.1, true)).collect();
            if !heard.contains(' ') {
                assert_eq!(join_words(&parts).unwrap().text, written);
            }
        }
    }

    #[test]
    fn pieces_become_one_text() {
        let piece = |text: &str| TinySegment {
            text: text.to_owned(),
            start_ms: 0,
            end_ms: 1,
        };
        let two = [piece("Dobar dan."), piece("Kako ste?")];
        assert_eq!(plain_text(&two, "hr"), "Dobar dan. Kako ste?");
        assert_eq!(
            plain_text(&[piece("你好。"), piece("谢谢。")], "zh"),
            "你好。谢谢。"
        );
        assert_eq!(plain_text(&[], "hr"), "");
        assert_eq!(samples_from_i16(&[0, 16384, i16::MIN]), [0.0, 0.5, -1.0]);
    }

    #[test]
    fn times_do_not_count_the_added_silence() {
        let piece = |start_ms, end_ms| TinySegment {
            text: "Dobar dan.".to_owned(),
            start_ms,
            end_ms,
        };
        assert_eq!(without_padding(&piece(700, 1900)), piece(200, 1400));
        assert_eq!(without_padding(&piece(300, 1900)), piece(0, 1400));
    }

    #[test]
    fn own_words_come_from_the_settings_text() {
        assert_eq!(
            split_own_words(" Ana Horvat, Eqho;\n\n Skopje ,"),
            ["Ana Horvat", "Eqho", "Skopje"]
        );
        assert!(split_own_words(" ,\n").is_empty());
        assert_eq!(split_own_words(&"word,".repeat(500)).len(), MAX_OWN_WORDS);
    }

    #[test]
    fn a_missing_or_broken_pack_is_an_error_and_not_a_crash() {
        let dir = std::env::temp_dir().join(format!("eqho-tiny-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        assert!(matches!(
            TinyEngine::load(&dir, 2),
            Err(TinyError::Missing(_))
        ));
        std::fs::write(dir.join("xx.tzf.gz"), b"not a packed file").unwrap();
        assert!(matches!(
            TinyEngine::load(&dir, 2),
            Err(TinyError::Read { .. })
        ));
        std::fs::remove_dir_all(&dir).unwrap();
    }

    /// Real speech with a real pack: `EQHO_TINY_PACK=<folder> EQHO_TINY_WAV=<16 kHz mono wav>
    /// EQHO_TINY_LANG=mk cargo test -p eqho-tiny -- --ignored --nocapture`.
    #[test]
    #[ignore = "needs a downloaded language pack"]
    fn real_pack_writes_down_real_speech() {
        let var = |name: &str| std::env::var(name).unwrap();
        let start = std::time::Instant::now();
        let engine = TinyEngine::load(Path::new(&var("EQHO_TINY_PACK")), 4).unwrap();
        println!("{engine:?} loaded in {:.2?}", start.elapsed());
        let wav = std::fs::read(var("EQHO_TINY_WAV")).unwrap();
        let pcm: Vec<i16> = wav[44..]
            .chunks_exact(2)
            .map(|b| i16::from_le_bytes([b[0], b[1]]))
            .collect();
        let samples = samples_from_i16(&pcm);
        let start = std::time::Instant::now();
        let lines = engine
            .transcribe(&samples, &var("EQHO_TINY_LANG"), "")
            .unwrap();
        println!(
            "{:.1} s of speech in {:.2?}\n{lines:#?}",
            samples.len() as f64 / SAMPLE_RATE as f64,
            start.elapsed()
        );
        assert!(!plain_text(&lines, "mk").is_empty());
        // Five times the same recording, stopped after the first piece.
        let long = samples.repeat(5);
        let whole = engine
            .transcribe(&long, &var("EQHO_TINY_LANG"), "")
            .unwrap();
        let first = engine
            .transcribe_while(&long, &var("EQHO_TINY_LANG"), "", |_| false)
            .unwrap();
        assert!(whole.len() > 1 && first.len() == 1 && first[0] == whole[0]);
        assert!(engine.transcribe(&samples, "xx", "").is_err());
        assert!(
            engine
                .transcribe(&[0.0; 16_000], &var("EQHO_TINY_LANG"), "")
                .unwrap()
                .is_empty()
        );
        assert!(
            engine
                .transcribe(&[], &var("EQHO_TINY_LANG"), "")
                .unwrap()
                .is_empty()
        );
    }
}
