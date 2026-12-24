//! The real program decodes audio files as a helper process, and survives damaged ones.
#![allow(clippy::unwrap_used, clippy::expect_used)]

use std::path::{Path, PathBuf};

use eqho_engine::audio_reader::read_audio_file;
use eqho_engine::wav_source::load_audio_16k_mono;

fn testdata(name: &str) -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("../eqho-engine/testdata")
        .join(name)
}

fn eqho() -> Option<&'static Path> {
    Some(Path::new(env!("CARGO_BIN_EXE_Eqho")))
}

#[test]
fn the_helper_reads_the_same_sound() {
    for name in ["tone_voice_note.opus", "tone_stereo.webm"] {
        let file = testdata(name);
        let direct = load_audio_16k_mono(&file).unwrap();
        assert_eq!(read_audio_file(eqho(), &file), Ok(direct), "{name}");
    }
}

#[test]
fn damaged_files_only_give_a_message() {
    let dir = std::env::temp_dir().join(format!("eqho_damaged_{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();

    // This one makes the WebM reader panic, which would close the app without the helper.
    let webm = std::fs::read(testdata("tone_stereo.webm")).unwrap();
    let cut = dir.join("cut off \u{17e}.webm");
    std::fs::write(&cut, &webm[..20]).unwrap();
    let message = read_audio_file(eqho(), &cut).unwrap_err();
    assert_eq!(message, "The file seems to be damaged, so Eqho can't read it.");

    // This one is not audio at all.
    for (name, expected) in [
        ("letter.mp3", "The file seems to be damaged"),
        ("letter", "Eqho can't read this file. It reads MP3"),
    ] {
        let text = dir.join(name);
        std::fs::write(&text, "Dear Maria, this is not a song.").unwrap();
        let message = read_audio_file(eqho(), &text).unwrap_err();
        assert!(message.starts_with(expected), "{name}: {message}");
    }

    let message = read_audio_file(eqho(), &dir.join("gone.mp3")).unwrap_err();
    assert!(message.contains("could not be opened"), "{message}");
    let _ = std::fs::remove_dir_all(&dir);
}
