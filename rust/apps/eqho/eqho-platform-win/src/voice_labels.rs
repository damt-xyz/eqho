//! How chat apps name the play button of a voice note for screen readers.

/// Word stems per language: "play", "voice" and "audio". WhatsApp and Messenger say "Play voice
/// message", Telegram "Play audio" and Signal "Play audio attachment".
const STEMS: &[(&[&str], &[&str], &[&str])] = &[
    (&["play"], &["voice", "audio message"], &["audio"]),
    (&["abspielen", "wiedergeben"], &["sprachnachricht", "sprachmemo"], &["audio"]),
    (&["reproduc", "pusti", "pokreni", "sviraj"], &["glasovn", "govorn"], &["audio", "zvučn"]),
    (&["predvajaj"], &["glasovn"], &["zvočn"]),
    (&["reproducir", "reproduce"], &["voz"], &["audio", "de son"]),
    (&["reproduzir", "ouvir", "tocar"], &["voz"], &["áudio"]),
    (&["reprodueix"], &["veu"], &["àudio"]),
    (&["erreproduzitu"], &["ahots"], &["audio"]),
    (&["lire", "lecture", "écouter"], &["vocal"], &["audio"]),
    (&["riproduci", "ascolta"], &["vocal"], &["audio"]),
    (&["afspelen", "afspil", "speel"], &["spraak", "tale", "stem"], &["audio", "lydfil", "oudio"]),
    (&["odtwórz", "odtwarza"], &["głosow"], &["audio"]),
    (&["воспроизвести", "прослушать"], &["голосов"], &["аудио"]),
    (&["відтворити", "прослухати"], &["голосов"], &["аудіо"]),
    (&["възпроизв", "пусни", "пушти", "пусти", "пускане", "репродук"], &["гласов"], &["аудио"]),
    (&["přehrát", "prehrať"], &["hlasov"], &["zvukov"]),
    (&["redă", "redați", "ascult"], &["vocal"], &["audio"]),
    (&["lejátsz"], &["hang"], &["hang"]),
    (&["spela", "spill"], &["röst", "tale", "stemme"], &["ljud", "lyd"]),
    (&["toista"], &["ääni", "puhe"], &["ääni"]),
    (&["mängi", "esita"], &["hääl"], &["heli"]),
    (&["atkurti", "leisti"], &["balso"], &["garso"]),
    (&["atskaņot"], &["balss"], &["audio"]),
    (&["luaj"], &["zanor"], &["audio"]),
    (&["αναπαραγωγή"], &["φων"], &["ήχου"]),
    (&["تشغيل", "پخش", "چلائیں"], &["صوت"], &["صوت", "آڈیو"]),
    (&["נגן", "השמע"], &["קול"], &["שמע"]),
    (&["再生"], &["ボイス", "音声"], &["音声", "オーディオ"]),
    (&["播放"], &["语音", "語音"], &["音频", "音訊", "音效"]),
    (&["재생"], &["음성"], &["오디오"]),
    (&["phát"], &["thoại"], &["âm thanh"]),
    (&["เล่น"], &["เสียง"], &["เสียง"]),
    (&["putar", "main"], &["suara"], &["audio"]),
    (&["oynat", "oxut"], &["ses", "səs"], &["ses", "səs"]),
    (&["ойнату", "ойнотуу"], &["дауыс", "үн"], &["аудио"]),
    (&["cheza"], &["sauti"], &["sauti"]),
    (&["चलाएं", "चलाएँ", "प्ले"], &["वॉइस", "आवाज"], &["ऑडियो", "ऑडिओ"]),
    (&["seinn"], &["glór"], &["fuaim"]),
    (&["প্লে", "চালান"], &["ভয়েস", "ভয়েস"], &["অডিও"]),
    (&["ચલાવો", "પ્લે"], &["વૉઈસ", "વૉઇસ"], &["ઓડિયો", "ઑડિઓ"]),
    (&["გაშვება", "დაკვრა"], &["ხმოვან"], &["აუდიო"]),
    (&["ចាក់"], &["សារជាសំឡេង"], &["សំឡេង"]),
    (&["ಪ್ಲೇ"], &["ಧ್ವನಿ"], &["ಆಡಿಯೊ", "ಆಡಿಯೋ"]),
    (&["പ്ലേ"], &["ശബ്"], &["ഓഡിയോ"]),
    (&["ဖွင့်"], &["အသံ"], &["အော်ဒီယို"]),
    (&["ਪਲੇਅ", "ਚਲਾਓ"], &["ਵੌਇਸ", "ਅਵਾਜ਼"], &["ਆਡੀਓ"]),
    (&["இயக்கு"], &["குரல்"], &["கேட்பொலி", "ஆடியோ"]),
    (&["ప్లే"], &["వాయిస్"], &["ఆడియో"]),
    (&["قويۇش"], &["ئاۋازلىق ئۇچۇر"], &["ئاۋازلىق"]),
];

/// A name with one of these is the button of something that plays already.
const PAUSE: &[&str] = &[
    "paus", "pauz", "pūz", "stop", "wstrzym", "pozast", "zaustav", "pristabd", "interromp",
    "seiska", "geldit", "pysäyt", "megáll", "пауз", "приостан", "кідірт", "тынды", "παύση",
    "إيقاف", "توقف", "روکیں", "השהה", "一時停止", "暂停", "暫停", "일시", "tạm", "ngưng", "หยุด",
    "tunda", "jeda", "durdur", "fasilə", "sitisha", "रोकें", "विराम", "ar sos", "থামান", "বিরতি",
    "પોઝ", "થોભાવો", "პაუზ", "ផ្អាក", "ಪಾಸ್", "ವಿರಾಮ", "നിർത്തുക", "ဆိုင်းင", "ਰੋਕੋ", "நிறுத்து", "పాజ్",
    "توختىتىش",
];

/// Beginnings of the word "voice" in the names of buttons that record or call. A page with such a
/// button is a chat.
const VOICE: &[&str] = &[
    "voice", "sprachnachricht", "sprachmemo", "glasovn", "govorn", "voz", "vocal", "spraak", "stemb",
    "talebesked", "talemeld", "röstm", "głosow", "голосов", "гласов", "hlasov", "hangüzenet", "ääni",
    "φων", "صوت", "קול", "ボイス", "音声", "语音", "語音", "음성", "thoại", "เสียง", "suara", "sesli",
    "वॉइस", "आवाज", "glórphoist", "ভয়েস", "ভয়েস", "વૉઈસ", "વૉઇસ", "ხმოვან", "សារជាសំឡេង", "ಧ್ವನಿ", "ശബ്",
    "အသံ", "ਵੌਇਸ", "ਅਵਾਜ਼", "குரல்", "వాయిస్", "ئاۋازلىق ئۇچۇر",
];

/// Many pages can be searched by voice. That does not make them a chat.
const SEARCH: &[&str] = &[
    "search", "suche", "busca", "búsqueda", "pesquis", "recherch", "cerca", "ricerca", "zoek", "søg",
    "søk", "sök", "szuk", "hled", "hľad", "pretraž", "traži", "iskanj", "caută", "căuta", "keres",
    "haku", "hae ", "otsi", "ieško", "paieš", "meklē", "kërko", "поиск", "искать", "пошук", "търс",
    "пребар", "претра", "αναζήτ", "بحث", "جستجو", "تلاش", "חיפוש", "חפש", "検索", "搜", "검색", "tìm",
    "ค้นหา", "cari", "telusur", "arama", "axtar", "іздеу", "издөө", "tafuta", "खोज", "शोध",
];

/// A longer name is a whole message or a list entry, not a button.
const MAX_CHARS: usize = 60;
/// "Play" and nothing else, with room for its shortcut.
const MAX_PLAY_CHARS: usize = 16;

/// What a button does, judging by its name.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Label {
    /// Plays a voice note.
    PlayVoice,
    /// Plays some sound: a voice note in a chat, but anything on other pages.
    PlayAudio,
    /// Plays something. What it is shows the bar beside it.
    Play,
    /// Records a voice note or calls somebody.
    Voice,
    Other,
}

#[must_use]
pub fn label(name: &str) -> Label {
    let chars = name.chars().count();
    if chars == 0 || chars > MAX_CHARS {
        return Label::Other;
    }
    let name = name.to_lowercase();
    let has = |stems: &[&str]| stems.iter().any(|s| name.contains(s));
    if !has(PAUSE) {
        if STEMS.iter().any(|(play, voice, _)| has(play) && has(voice)) {
            return Label::PlayVoice;
        }
        if STEMS.iter().any(|(play, _, audio)| has(play) && has(audio)) {
            return Label::PlayAudio;
        }
        if chars <= MAX_PLAY_CHARS && STEMS.iter().any(|(play, ..)| has(play)) {
            return Label::Play;
        }
    }
    let starts_a_word = |stem: &&str| {
        name.match_indices(*stem)
            .any(|(at, _)| !name[..at].ends_with(|c: char| c.is_alphabetic() && c.is_ascii()))
    };
    if !has(SEARCH) && VOICE.iter().any(starts_a_word) { Label::Voice } else { Label::Other }
}

/// Whether a bar with this name shows how far some sound has played, such as "Audio progress bar".
#[must_use]
pub fn is_sound_bar(name: &str) -> bool {
    if name.is_empty() || name.chars().count() > MAX_CHARS {
        return false;
    }
    let name = name.to_lowercase();
    let has = |stems: &[&str]| stems.iter().any(|s| name.contains(s));
    STEMS.iter().any(|(_, voice, audio)| has(audio) || has(voice))
}

/// Whether `bar` is the sound bar that starts right beside the play `button`.
#[must_use]
pub fn is_beside(button: Box4, bar: Box4) -> bool {
    let size = button[2] - button[0];
    let middle = i32::midpoint(button[1], button[3]);
    let gap = (bar[0] - button[2]).max(button[0] - bar[2]);
    (bar[1]..=bar[3]).contains(&middle) && (-size / 2..=2 * size).contains(&gap)
}

/// The times in a text, such as `14:32` in "At 14:32, Ana sent a voice message" or `0:07`. Some
/// languages write `14.32`, and some have their own digits. Nothing else of the text is kept.
#[must_use]
pub fn times_in(text: &str) -> Vec<String> {
    let chars: Vec<char> = text.chars().collect();
    let digits = |from: usize| chars[from..].iter().take_while(|c| c.is_numeric()).count();
    let mut times = Vec::new();
    let mut at = 0;
    while at < chars.len() {
        let start = at;
        at += digits(at);
        if !(1..=2).contains(&(at - start)) {
            at = at.max(start + 1);
            continue;
        }
        let mut parts = 0;
        while matches!(chars.get(at), Some(':' | '.')) && digits(at + 1) == 2 {
            at += 3;
            parts += 1;
        }
        // 24.12.26 is a date.
        let is_date = parts == 2 && chars[start..at].contains(&'.');
        if parts > 0 && !is_date {
            times.push(chars[start..at].iter().collect());
        }
    }
    times
}

/// Tells one voice note of a chat from the others, even after the chat was closed: by when it came
/// and how long it is. `beside` are the names of the boxes around the message, `inside` the texts in
/// it and `length` the end of its sound bar. `None` when that is not enough to be sure.
#[must_use]
pub fn note_key(beside: &[String], inside: &[String], length: Option<f64>) -> Option<String> {
    /// A longer text is something people wrote.
    const MAX_TIME_CHARS: usize = 16;
    let unique = |mut times: Vec<String>| {
        times.sort();
        times.dedup();
        times
    };
    let came = unique(beside.iter().flat_map(|name| times_in(name)).collect());
    let shown = unique(
        inside
            .iter()
            .filter(|text| text.chars().count() <= MAX_TIME_CHARS)
            .flat_map(|text| times_in(text))
            .collect(),
    );
    // Some bars count from 0 to 1 or to 100, whatever the length.
    let seconds = length.filter(|&l| l.is_finite() && l > 1.0 && l != 100.0).map(|l| l.floor());
    match (came.is_empty(), seconds) {
        (false, Some(seconds)) => Some(format!("{} {seconds}s", came.join(" "))),
        (false, None) if !shown.is_empty() => {
            Some(format!("{} {}", came.join(" "), shown.join(" ")))
        }
        // One of them is when it came, the other how long it is.
        (true, _) if shown.len() >= 2 => Some(shown.join(" ")),
        _ => None,
    }
}

/// Whether the tab with the page called `page` is the one in front, judging by the title of the
/// browser window. Browsers do not say it in any other way.
#[must_use]
pub fn shows_page(window_title: &str, page: &str) -> bool {
    /// Enough to tell pages apart, as very long titles are cut off.
    const COMPARED_CHARS: usize = 60;
    let plain = |text: &str| -> String {
        text.split_whitespace()
            .collect::<Vec<_>>()
            .join(" ")
            .chars()
            .filter(|c| !matches!(c, '\u{200B}'..='\u{200F}' | '\u{202A}'..='\u{202E}'))
            .take(COMPARED_CHARS)
            .collect()
    };
    plain(window_title).starts_with(&plain(page))
}

/// `[left, top, right, bottom]` in screen pixels.
type Box4 = [i32; 4];

/// The host in a web address: `https://web.whatsapp.com/` is `web.whatsapp.com`.
#[must_use]
pub fn host_of(address: &str) -> Option<String> {
    let rest = address.strip_prefix("https://").or_else(|| address.strip_prefix("http://"))?;
    let host = rest.split(['/', '?', '#', ':']).next()?.to_lowercase();
    (!host.is_empty() && !host.contains('@')).then_some(host)
}

/// The message, its row and the visible part of the chat, from the boxes around a play button,
/// inside first.
///
/// The innermost tall box is the list of messages. The first box about as wide as that list is the
/// row, and the last box inside the row is the message. Some chats keep their rows in a narrow
/// column of the list. There the row is the first box that is as high as the message, but wider.
#[must_use]
pub fn message_around(button: Box4, boxes: &[Box4]) -> [Box4; 3] {
    let width = |b: &Box4| b[2] - b[0];
    let height = |b: &Box4| b[3] - b[1];
    let is_tall = |b: &Box4| height(b) > 10 * height(&button).max(20);
    let Some(list) = boxes.iter().find(|b| is_tall(b)).or(boxes.last()) else {
        return [button; 3];
    };
    let only_wider = |inner: &Box4, outer: &Box4| {
        width(inner) >= 4 * width(&button)
            && width(outer) * 4 >= width(inner) * 5
            && height(outer) - height(inner) <= height(&button) / 5
    };
    let row_at = (0..boxes.len()).find(|&i| {
        width(&boxes[i]) * 10 >= width(list) * 9
            || (i > 0 && only_wider(&boxes[i - 1], &boxes[i]))
    });
    let bubble = row_at
        .and_then(|i| i.checked_sub(1))
        .map_or(button, |i| boxes[i]);
    let row = row_at.map_or(*list, |i| boxes[i]);
    // Every tall box can cut off a part, for example under the header of the chat.
    let view = boxes.iter().filter(|b| is_tall(b)).fold(
        [i32::MIN, i32::MIN, i32::MAX, i32::MAX],
        |v, b| [v[0].max(b[0]), v[1].max(b[1]), v[2].min(b[2]), v[3].min(b[3])],
    );
    [bubble, [row[0].max(view[0]), bubble[1], row[2].min(view[2]), bubble[3]], view]
}

/// Which of the `boxes` around a play button holds one message, with `bubble` from `message_around`.
/// Some pages only have a box for the line the message is in.
#[must_use]
pub fn message_box(button: Box4, bubble: Box4, boxes: &[Box4]) -> Option<usize> {
    // Play buttons often have a box of the same size around them.
    let is_wide = |b: &Box4| b[2] - b[0] >= 3 * (button[2] - button[0]);
    let is_low = |b: &Box4| b[3] - b[1] <= 3 * (button[3] - button[1]);
    let whole = boxes.iter().rposition(|b| *b == bubble && is_wide(b));
    whole.or_else(|| boxes.iter().position(is_wide).filter(|&i| is_low(&boxes[i])))
}

/// Whether something is scrolled out of sight: one of the boxes around it starts below it.
#[must_use]
pub fn is_scrolled_away(item: Box4, boxes_around: &[Box4]) -> bool {
    boxes_around.iter().any(|b| b[3] > b[1] && (b[1] >= item[3] || b[3] <= item[1]))
}

#[cfg(test)]
mod tests {
    use super::{
        Label, host_of, is_beside, is_scrolled_away, is_sound_bar, label, message_around,
        message_box, note_key, shows_page, times_in,
    };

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

    /// Older messages lie behind the name of the chat. Eqho once took one of them for the name.
    #[test]
    fn the_box_of_a_message_is_wider_than_its_play_button() {
        let (button, list) = ([626, 561, 660, 595], [12, 147, 1012, 704]);
        let bubble = message_around(button, &[button, [12, 540, 1012, 616], list])[0];
        // Only the line of the message has a box.
        assert_eq!(message_box(button, bubble, &[button, [12, 540, 1012, 616], list]), Some(1));
        // Nothing around it but the whole chat.
        assert_eq!(message_box(button, button, &[button, list]), None);
        assert_eq!(message_box(button, button, &[]), None);
        let play = [1593, 894, 1627, 929];
        let bubble = message_around(play, &WHATSAPP)[0];
        let found = message_box(play, bubble, &WHATSAPP);
        assert_eq!(found.map(|i| WHATSAPP[i]), Some(bubble));
    }

    #[test]
    fn only_times_are_taken_from_a_text() {
        for (text, times) in [
            ("At 14:32, Ana: You sent a voice message", vec!["14:32"]),
            ("2:32 PM", vec!["2:32"]),
            ("klo 14.32", vec!["14.32"]),
            ("오후 2:32", vec!["2:32"]),
            ("٢:٣٢ م", vec!["٢:٣٢"]),
            ("0:07 / 1:02:15", vec!["0:07", "1:02:15"]),
            ("December 24, 2026 at 9:05", vec!["9:05"]),
            ("24.12.26, 14:32", vec!["14:32"]),
            ("Room 12:345, 7 people, 100:20, 5:1", vec![]),
            ("", vec![]),
            ("12:", vec![]),
        ] {
            assert_eq!(times_in(text), times, "{text}");
        }
    }

    #[test]
    fn a_note_is_known_by_its_time_and_length() {
        let key = |beside: &[&str], inside: &[&str], length| {
            let own = |list: &[&str]| list.iter().map(|&s| s.to_owned()).collect::<Vec<_>>();
            note_key(&own(beside), &own(inside), length)
        };
        // Messenger: the time is in the name of the row, also when that names the day later on.
        let today = key(&["At 14:32, Ana: You sent a voice message"], &["0:07"], Some(7.0));
        assert_eq!(today.as_deref(), Some("14:32 7s"));
        let later = "December 24, 2026 at 14:32, Ana: You sent a voice message";
        // Halfway through, the text shows another time.
        assert_eq!(key(&[later], &["0:03"], Some(7.0)), today);
        // WhatsApp and Telegram: both are texts in the message.
        assert_eq!(key(&[], &["0:07", "14:32"], None).as_deref(), Some("0:07 14:32"));
        assert_eq!(key(&[], &["14:32", "0:07"], Some(100.0)).as_deref(), Some("0:07 14:32"));
        assert_eq!(key(&["", "14:32"], &["0:07"], Some(1.0)).as_deref(), Some("14:32 0:07"));
        // The length alone does not tell two notes apart.
        assert_eq!(key(&[], &["0:07"], Some(7.0)), None);
        assert_eq!(key(&["14:32"], &[], None), None);
        // A message somebody wrote is not looked at.
        assert_eq!(key(&[], &["0:07", "See you at 14:32 at the station"], None), None);
    }

    #[test]
    fn the_title_tells_which_tab_is_in_front() {
        let page = "Ana Horvat | Messenger";
        for title in [
            "Ana Horvat | Messenger \u{2014} Mozilla Firefox",
            "Ana Horvat | Messenger - Google Chrome",
            "Ana Horvat | Messenger and 1 more page - Personal - Microsoft\u{200B} Edge",
            "Ana  Horvat |\u{200E} Messenger - Google Chrome",
        ] {
            assert!(shows_page(title, page), "{title}");
        }
        assert!(!shows_page("News - Google Chrome", page));
        assert!(!shows_page("", page));
        // A page without a title cannot be told apart.
        assert!(shows_page("News - Google Chrome", ""));
        assert!(shows_page(&"x".repeat(80), &"x".repeat(200)));
    }

    #[test]
    fn a_message_behind_the_header_is_not_the_header() {
        let old_message = [660, 130, 900, 170];
        assert!(is_scrolled_away(old_message, &WHATSAPP[4..]));
        let name = [700, 140, 860, 165];
        assert!(!is_scrolled_away(name, &WHATSAPP[8..]));
        // A box without a size says nothing.
        assert!(!is_scrolled_away(name, &[[0, 400, 0, 400]]));
    }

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

    /// Measured in Firefox: a box is `[left, top, width, height]` here.
    fn boxes<const N: usize>(list: [[i32; 4]; N]) -> [[i32; 4]; N] {
        list.map(|[x, y, w, h]| [x, y, x + w, y + h])
    }

    #[test]
    fn telegram_keeps_its_messages_in_a_narrow_column() {
        let around = boxes([
            [-674, 936, 317, 49],
            [-682, 928, 333, 70],
            [-1074, 928, 726, 70],
            [-1074, 928, 726, 146],
            [-1424, 85, 1424, 1067],
            [-1920, 85, 1920, 1067],
        ]);
        let [button] = boxes([[-674, 936, 48, 48]]);
        let [bubble, row, view] = message_around(button, &around);
        assert_eq!(bubble, around[1]);
        assert_eq!(row, around[2]);
        assert_eq!(view, around[4]);
        // Many messages in a row by the same person make their group the tall box.
        let mut long = around;
        long[3] = [-1074, 300, -348, 1074];
        assert_eq!(message_around(button, &long)[..2], [around[1], around[2]]);
    }

    #[test]
    fn messenger_and_instagram_messages_are_found() {
        let messenger = boxes([
            [-244, 917, 218, 70],
            [-1346, 915, 1328, 72],
            [-1346, 165, 1328, 911],
            [-1348, 165, 1332, 971],
            [-1920, 85, 1920, 1067],
        ]);
        let [button] = boxes([[-232, 940, 24, 24]]);
        let [bubble, row, _] = message_around(button, &messenger);
        assert_eq!(bubble, messenger[0]);
        assert_eq!([row[0], row[2]], [-1346, -18]);

        let instagram = boxes([
            [-300, 972, 284, 97],
            [-300, 972, 284, 97],
            [-1432, 968, 1432, 105],
            [-1448, 162, 1448, 912],
            [-1920, 85, 1920, 1067],
        ]);
        let [button, bar, unrelated] =
            boxes([[-288, 999, 24, 24], [-258, 986, 186, 50], [-258, 1086, 186, 50]]);
        assert_eq!(message_around(button, &instagram)[0], instagram[0]);
        assert!(is_beside(button, bar) && !is_beside(button, unrelated));
        // Languages that are written from right to left.
        let [mirrored] = boxes([[-484, 986, 186, 50]]);
        assert!(is_beside(button, mirrored));
    }

    #[test]
    fn only_the_host_of_an_address_is_kept() {
        let host = |address| host_of(address).unwrap_or_default();
        assert_eq!(host("https://web.whatsapp.com/"), "web.whatsapp.com");
        assert_eq!(host("https://www.Facebook.com/messages/t/123?x=1"), "www.facebook.com");
        assert_eq!(host("http://localhost:8000/chat.html"), "localhost");
        for address in ["", "about:blank", "file:///C:/chat.html", "https://me@example.com/"] {
            assert_eq!(host(address), "", "{address}");
        }
    }

    #[test]
    fn play_buttons_of_voice_notes_are_known() {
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
            assert_eq!(label(name), Label::PlayVoice, "{name}");
        }
    }

    /// Signal's play and pause button in the languages it is translated to.
    const SIGNAL: &[(&str, &str)] = &[
        ("Speel oudio-aanhegsel", "Laat oudio-aanhegsel wag"),
        ("تشغيل الملف المُرفَق الصوتي", "إيقاف الملف المُرفَق الصوتي مؤقتًا"),
        ("Səs qoşmasını oxut", "Səs qoşmasına fasilə ver"),
        ("Пускане на прикачено аудио", "Пауза на прикачено аудио"),
        ("অডিও সংযুক্তি প্লে করুন", "অডিও সংযুক্তি থামান"),
        ("Reproduciranje zvučnog priloga", "Pauziranje zvučnog priloga"),
        ("Reprodueix l'àudio adjunt", "Interromp l'àudio adjunt"),
        ("Přehrát zvukovou přílohu", "Pozastavit zvukovou přílohu"),
        ("Afspil vedhæftet lydfil", "Pause vedhæftet lydfil"),
        ("Audioanhang wiedergeben", "Audioanhang pausieren"),
        ("Αναπαραγωγή συνημμένου ήχου", "Παύση συνημμένου ήχου"),
        ("Play audio attachment", "Pause audio attachment"),
        ("Reproducir archivo de audio", "Pausar archivo de audio"),
        ("Mängi helimanust", "Seiska helimanus"),
        ("Erreproduzitu audio eranskina", "Gelditu audio eranskina"),
        ("پخش پیوست صوتی", "توقف پیوست صوتی"),
        ("Toista äänitiedosto", "Pysäytä äänitiedosto"),
        ("Lire le fichier audio en pièce jointe", "Mettre en pause la lecture du fichier audio"),
        ("Seinn ceangaltán fuaime", "Cuir an ceangaltán fuaime ar sos"),
        ("Reproducir mensaxe de son anexa", "Pausar mensaxe de son anexa"),
        ("ઓડિયો અટેચમેન્ટ ચલાવો", "ઓડિયો અટેચમેન્ટ પોઝ કરો"),
        ("נגן צרופת שמע", "השהה צרופת שמע"),
        ("ऑडियो अटैचमेंट चलाएं", "ऑडियो अटैचमेंट रोकें"),
        ("Sviraj zvučni privitak", "Pauziraj zvučni privitak"),
        ("Hangcsatolmány lejátszása", "Hangcsatolmány megállítása"),
        ("Mainkan lampiran audio", "Tunda lampiran audio"),
        ("Riproduci allegato audio", "Metti in pausa allegato audio"),
        ("添付の音声を再生", "添付の音声を一時停止"),
        ("აუდიო დანართის გაშვება", "აუდიო დანართის დაპაუზება"),
        ("Аудио тіркемені ойнату", "Аудио тіркемені кідірту"),
        ("ចាក់ឯកសារភ្ជាប់ជាសំឡេង", "ផ្អាកឯកសារភ្ជាប់ជាសំឡេង"),
        ("ಆಡಿಯೊ ಅಟ್ಯಾಚ್‌ಮೆಂಟ್ ಪ್ಲೇ ಮಾಡಿ", "ಆಡಿಯೊ ಅಟ್ಯಾಚ್‌ಮೆಂಟ್ ಪಾಸ್ ಮಾಡಿ"),
        ("오디오 첨부 파일 재생", "오디오 첨부 파일 일시정지"),
        ("Аудио тиркемени ойнотуу", "Аудио тиркемени тындыруу"),
        ("Atkurti garso įrašo priedą", "Pristabdyti garso įrašo priedą"),
        ("Atskaņot audio pielikumu", "Pauzēt audio pielikumu"),
        ("Пушти аудио прилог", "Паузирај аудио прилогот"),
        ("ഓഡിയോ അറ്റാച്ച്മെന്റ് പ്ലേ ചെയ്യുക", "ഓഡിയോ അറ്റാച്ച്മെന്റ് താൽക്കാലികമായി നിർത്തുക"),
        ("ऑडिओ संलग्न प्ले करा", "ऑडिओ संलग्नला विराम द्या"),
        ("Mainkan lampiran audio", "Jeda lampiran audio"),
        ("ပူးတွဲပါ အော်ဒီယိုဖိုင်ကို ဖွင့်ရန်", "ပူးတွဲပါ အော်ဒီယိုကို ဆိုင်းငံ့ရန်"),
        ("Spill lydvedlegg", "Pause lydvedlegg"),
        ("Audiobestand afspelen", "Audiobestand pauzeren"),
        ("ਆਡੀਓ ਅਟੈਚਮੈਂਟ ਨੂੰ ਪਲੇਅ ਕਰੋ", "ਆਡੀਓ ਅਟੈਚਮੈਂਟ ਨੂੰ ਰੋਕੋ"),
        ("Odtwórz załącznik audio", "Wstrzymaj odtwarzanie załącznika audio"),
        ("Reproduzir o anexo de áudio", "Pausar o anexo de áudio"),
        ("Reproduzir anexo de áudio", "Pausar anexo de áudio"),
        ("Redă atașamentul audio", "Pune pauză atașamentului audio"),
        ("Воспроизвести аудиовложение", "Приостановить воспроизведение аудиовложения"),
        ("Prehrať zvukovú prílohu", "Pauza zvukovej prílohy"),
        ("Predvajaj zvočno prilogo", "Zaustavi predvajanje"),
        ("Luaje bashkëngjitjen audio", "Luaje bashkëngjitjen video"),
        ("Пусти аудио прилог", "Паузирај аудио прилог"),
        ("Spela ljudbilaga", "Pausa ljudbilaga"),
        ("Cheza kiambatisho cha sauti", "Sitisha kiambatisho cha sauti"),
        ("கேட்பொலி இணைப்பை இயக்கு", "கேட்பொலி இணைப்பைச் சற்று நிறுத்து"),
        ("ఆడియో జోడింపును ప్లే చేయండి", "ఆడియో జోడింపును పాజ్ చేయండి"),
        ("เล่นแฟ้มแนบเสียง", "หยุดเล่นแฟ้มแนบเสียงชั่วคราว"),
        ("I-play ang audio attachment", "I-pause ang audio attachment"),
        ("Ses eklentisini oynat", "Ses eklentisini durdur"),
        ("ئاۋازلىق يۈكلەنمىنى قويۇش", "ئاۋازلىق يۈكلەنمىنى توختىتىش"),
        ("Відтворити аудіовкладення", "Поставити аудіовкладення на паузу"),
        ("منسلک آڈیو چلائیں", "منسلک آڈیو کو روکیں"),
        ("Phát đính kèm âm thanh", "Ngưng phát đính kèm âm thanh"),
        ("播放語音附件", "暫停語音附件"),
        ("播放音频附件", "暂停音频附件"),
        ("播放音效附檔", "暫停音效附檔"),
    ];

    #[test]
    fn signal_is_understood_in_every_language() {
        for (play, pause) in SIGNAL {
            assert!(
                matches!(label(play), Label::PlayAudio | Label::PlayVoice),
                "{play}: {:?}",
                label(play)
            );
            assert!(
                matches!(label(pause), Label::Voice | Label::Other),
                "{pause}: {:?}",
                label(pause)
            );
        }
    }

    #[test]
    fn other_buttons_are_told_apart() {
        for name in ["Play audio", "Pusti audio", "Reproduzir áudio"] {
            assert_eq!(label(name), Label::PlayAudio, "{name}");
        }
        for name in ["Play", "Abspielen", "Reproducir", "Reproduciraj", "再生", "Play (k)"] {
            assert_eq!(label(name), Label::Play, "{name}");
        }
        for name in [
            "Voice message",
            "Record voice message",
            "Send a voice clip",
            "Voice Clip",
            "Pause voice message",
            "Glasovna poruka",
            "语音消息",
        ] {
            assert_eq!(label(name), Label::Voice, "{name}");
        }
        let chat = format!("Anna: play me that voice message again {}", "please ".repeat(5));
        for name in [
            "",
            "Pause",
            "Pause audio",
            "Play video of the day",
            "System sessions",
            "Search with your voice",
            "Buscar por voz",
            "音声で検索",
            &chat,
        ] {
            assert_eq!(label(name), Label::Other, "{name}");
        }
        for name in ["Audio progress bar", "Audio scrubber", "Voice note progress slider"] {
            assert!(is_sound_bar(name), "{name}");
        }
        for name in ["Seek slider", "Volume", ""] {
            assert!(!is_sound_bar(name), "{name}");
        }
    }
}
