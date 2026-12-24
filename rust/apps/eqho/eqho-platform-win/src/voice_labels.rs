//! How chat apps name the play button of a voice note for screen readers.

/// Word stems per language: "play" on the left, "voice" on the right. A button needs one of each,
/// because "Voice message" alone is the record button and "Play" alone can be any video.
const STEMS: &[(&[&str], &[&str])] = &[
    (&["play"], &["voice", "audio message"]),
    (&["abspielen", "wiedergeben"], &["sprachnachricht", "sprachmemo"]),
    (&["reproduc", "pusti", "pokreni"], &["glasovn", "govorn"]),
    (&["predvajaj"], &["glasovn"]),
    (&["reproducir", "reproduce"], &["voz"]),
    (&["reproduzir", "ouvir", "tocar"], &["voz"]),
    (&["lire", "lecture", "écouter"], &["vocal"]),
    (&["riproduci", "ascolta"], &["vocal"]),
    (&["afspelen", "afspil"], &["spraak", "tale", "stem"]),
    (&["odtwórz", "odtwarza"], &["głosow"]),
    (&["воспроизвести", "прослушать"], &["голосов"]),
    (&["відтворити", "прослухати"], &["голосов"]),
    (&["възпроизв", "пусни", "пушти", "пусти", "репродук"], &["гласов"]),
    (&["přehrát", "prehrať"], &["hlasov"]),
    (&["redă", "redați", "ascult"], &["vocal"]),
    (&["spela", "spill"], &["röst", "tale", "stemme"]),
    (&["toista"], &["ääni", "puhe"]),
    (&["αναπαραγωγή"], &["φων"]),
    (&["تشغيل"], &["صوت"]),
    (&["再生"], &["ボイス", "音声"]),
    (&["播放"], &["语音", "語音"]),
    (&["재생"], &["음성"]),
    (&["phát"], &["thoại"]),
    (&["putar", "main"], &["suara"]),
    (&["oynat"], &["ses"]),
    (&["चलाएं", "चलाएँ", "प्ले"], &["वॉइस", "आवाज"]),
];
/// A longer name is a whole message or a list entry, not a button.
const MAX_CHARS: usize = 60;

/// Whether a button with this name plays a voice note.
#[must_use]
pub fn is_play_voice_note(name: &str) -> bool {
    if name.is_empty() || name.chars().count() > MAX_CHARS {
        return false;
    }
    let name = name.to_lowercase();
    let has = |stems: &[&str]| stems.iter().any(|s| name.contains(s));
    STEMS.iter().any(|(play, voice)| has(play) && has(voice))
}

#[cfg(test)]
mod tests {
    use super::is_play_voice_note;

    #[test]
    fn only_play_buttons_of_voice_notes_count() {
        for name in [
            "Play voice message",
            "Sprachnachricht abspielen",
            "Pokreni glasovnu poruku",
            "Reproducir mensaje de voz",
            "Lire le message vocal",
            "Воспроизвести голосовое сообщение",
            "ボイスメッセージを再生",
            "Sesli mesajı oynat",
        ] {
            assert!(is_play_voice_note(name), "{name}");
        }
        let chat = format!("Anna: play me that voice message again {}", "please ".repeat(5));
        for name in ["", "Voice message", "Play", "Play video", "Pause voice message", &chat] {
            assert!(!is_play_voice_note(name), "{name}");
        }
    }
}
