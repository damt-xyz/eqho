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

/// `[left, top, right, bottom]` in screen pixels.
type Box4 = [i32; 4];

/// The message, its row and the visible part of the chat, from the boxes around a play button,
/// inside first.
///
/// The innermost tall box is the list of messages. The first box about as wide as that list is the
/// row, and the last box inside the row is the message.
#[must_use]
pub fn message_around(button: Box4, boxes: &[Box4]) -> [Box4; 3] {
    let width = |b: &Box4| b[2] - b[0];
    let height = |b: &Box4| b[3] - b[1];
    let is_tall = |b: &Box4| height(b) > 10 * height(&button).max(20);
    let Some(list) = boxes.iter().find(|b| is_tall(b)).or(boxes.last()) else {
        return [button; 3];
    };
    let is_row = |b: &Box4| width(b) * 10 >= width(list) * 9;
    let bubble = boxes.iter().take_while(|b| !is_row(b)).last().copied().unwrap_or(button);
    // Every tall box can cut off a part, for example under the header of the chat.
    let view = boxes.iter().filter(|b| is_tall(b)).fold(
        [i32::MIN, i32::MIN, i32::MAX, i32::MAX],
        |v, b| [v[0].max(b[0]), v[1].max(b[1]), v[2].min(b[2]), v[3].min(b[3])],
    );
    let row = boxes.iter().find(|b| is_row(b)).unwrap_or(list);
    [bubble, [row[0].max(view[0]), bubble[1], row[2].min(view[2]), bubble[3]], view]
}

#[cfg(test)]
mod tests {
    use super::{is_play_voice_note, message_around};

    /// The boxes around a voice note in WhatsApp Web, measured in Chrome.
    const WHATSAPP: [[i32; 4]; 12] = [
        [1593, 894, 1627, 929],
        [1593, 895, 1839, 933],
        [1517, 880, 1853, 948],
        [1517, 880, 1853, 948],
        [640, 880, 1910, 960],
        [640, 880, 1910, 960],
        [640, -2019, 1910, 968],
        [640, 185, 1920, 968],
        [640, 121, 1920, 1032],
        [0, 121, 1920, 1032],
        [0, 121, 1920, 1032],
        [0, 121, 1920, 1032],
    ];

    #[test]
    fn the_message_is_the_box_before_the_jump() {
        let [bubble, row, view] = message_around([1593, 894, 1627, 929], &WHATSAPP);
        assert_eq!(bubble, [1517, 880, 1853, 948]);
        assert_eq!(row, [640, 880, 1910, 948]);
        assert_eq!(view, [640, 185, 1910, 968]);
    }

    #[test]
    fn a_narrow_window_still_finds_the_message() {
        let boxes: Vec<[i32; 4]> = WHATSAPP
            .iter()
            .map(|b| if b[0] < 1000 { [1420, b[1], 1870, b[3]] } else { *b })
            .collect();
        let [bubble, row, _] = message_around([1593, 894, 1627, 929], &boxes);
        assert_eq!(bubble, [1517, 880, 1853, 948]);
        assert_eq!([row[0], row[2]], [1420, 1870]);
    }

    #[test]
    fn without_boxes_the_button_is_the_message() {
        let button = [10, 10, 40, 40];
        assert_eq!(message_around(button, &[])[0], button);
    }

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
