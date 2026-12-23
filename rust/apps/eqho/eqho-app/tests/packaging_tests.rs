//! The packages must offer Eqho for exactly the audio files it can read.
#![allow(clippy::unwrap_used)]

use std::path::Path;

use eqho_engine::wav_source::AUDIO_EXTENSIONS;

fn packaging(file: &str) -> String {
    let path = Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("../../../../packaging")
        .join(file);
    // Git may check the files out with Windows line ends.
    std::fs::read_to_string(path).unwrap().replace("\r\n", "\n")
}

/// Everything between `before` and `after`, for each time they appear.
fn all_between<'a>(text: &'a str, before: &str, after: &str) -> Vec<&'a str> {
    text.split(before)
        .skip(1)
        .map(|rest| rest.split(after).next().unwrap())
        .collect()
}

#[test]
fn windows_and_macos_packages_list_every_audio_type() {
    let store = packaging("windows/AppxManifest.xml");
    assert_eq!(
        all_between(&store, "<uap:FileType>.", "</uap:FileType>"),
        AUDIO_EXTENSIONS
    );

    let installer = packaging("windows/installer-rust.iss");
    let list = all_between(&installer, "#dim AudioTypes[10] {", "}");
    assert_eq!(all_between(list[0], "\"", "\"").into_iter().step_by(2).collect::<Vec<_>>(), AUDIO_EXTENSIONS);

    let mac = packaging("macos/build-rust.sh");
    let list = all_between(&mac, "<key>CFBundleTypeExtensions</key>", "</array>");
    assert_eq!(all_between(list[0], "<string>", "</string>"), AUDIO_EXTENSIONS);
}

#[test]
fn the_linux_menu_entry_accepts_audio_files() {
    let entry = packaging("linux/eqho.desktop");
    assert!(entry.contains("\nExec=Eqho --open-dashboard %F\n"));
    let types = all_between(&entry, "\nMimeType=", "\n")[0];
    for needed in [
        "audio/x-wav", "audio/mpeg", "audio/mp4", "audio/ogg", "audio/x-opus+ogg", "audio/flac",
        "audio/aac", "video/mp4", "video/webm",
    ] {
        assert!(types.split(';').any(|t| t == needed), "{needed} is missing");
    }
}
