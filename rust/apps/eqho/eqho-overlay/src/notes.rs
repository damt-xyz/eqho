//! What the button beside a voice note and its card show, the same on every system.

use crate::note_layout::{NoteCardButton, NoteCardKind};
use crate::pure::OverlayRect;

/// A voice note that is visible in another app, in screen pixels.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct NoteSpot {
    /// Stays the same while the note stays visible.
    pub id: u64,
    pub bubble: OverlayRect,
    /// The part of the window the message can move in.
    pub row: OverlayRect,
    /// Other buttons nearby, which must stay reachable.
    pub others: Vec<OverlayRect>,
}

/// What the card shows.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum NoteCard {
    /// The note plays, but only Eqho hears it.
    Listening,
    Writing,
    Text { language: String, text: String },
    Problem(String),
}

impl NoteCard {
    #[must_use]
    pub fn kind(&self) -> NoteCardKind {
        match self {
            Self::Listening | Self::Writing => NoteCardKind::Working,
            Self::Text { .. } => NoteCardKind::Text,
            Self::Problem(_) => NoteCardKind::Problem,
        }
    }

    /// Heading, with the time spent listening so far.
    #[must_use]
    pub fn title(&self, seconds: u64) -> String {
        match self {
            Self::Listening => format!("Listening · {}:{:02}", seconds / 60, seconds % 60),
            Self::Writing => "Writing it down".to_owned(),
            Self::Text { language, .. } if !language.is_empty() => {
                format!("Voice note · {language}")
            }
            Self::Text { .. } => "Voice note".to_owned(),
            Self::Problem(_) => "That did not work".to_owned(),
        }
    }

    #[must_use]
    pub fn body(&self) -> &str {
        match self {
            Self::Listening => "Only Eqho hears it. You can keep working.",
            Self::Writing => "Just a moment.",
            Self::Text { text, .. } | Self::Problem(text) => text,
        }
    }
}

/// What the user did with the button or the card.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum NoteAction {
    /// Show the text of the note with this id.
    Read(u64),
    Card(NoteCardButton),
}

/// Whether the text starts in a script that is read from right to left.
#[must_use]
pub fn reads_right_to_left(text: &str) -> bool {
    text.chars().find(|c| c.is_alphabetic()).is_some_and(|c| {
        matches!(u32::from(c), 0x0590..=0x08FF | 0xFB1D..=0xFDFF | 0xFE70..=0xFEFF)
    })
}

/// The font of everything Eqho draws over other apps on Windows.
pub const DEFAULT_FONT: &str = "Segoe UI";

/// The Windows font that was made for the script of the text. Segoe UI has no letters for these,
/// and Windows then falls back to old fonts that look rough at this size.
#[must_use]
pub fn windows_font_for(text: &str) -> &'static str {
    let mut font = DEFAULT_FONT;
    for c in text.chars() {
        match u32::from(c) {
            // Japanese uses Chinese characters too, but always with some of its own.
            0x3040..=0x30FF => return "Yu Gothic UI",
            0x1100..=0x11FF | 0x3130..=0x318F | 0xAC00..=0xD7AF => return "Malgun Gothic",
            0x0900..=0x0DFF => return "Nirmala UI",
            0x0E00..=0x0EFF => return "Leelawadee UI",
            0x3400..=0x9FFF => font = "Microsoft YaHei UI",
            _ => {}
        }
    }
    font
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_script_has_a_font_made_for_it() {
        for (text, font) in [
            ("Dobar dan, čujemo se", "Segoe UI"),
            ("Сафарито е", "Segoe UI"),
            ("مرحبا", "Segoe UI"),
            ("興味をそそられる", "Yu Gothic UI"),
            ("你好,明天见", "Microsoft YaHei UI"),
            ("안녕하세요", "Malgun Gothic"),
            ("नमस्ते", "Nirmala UI"),
        ] {
            assert_eq!(windows_font_for(text), font, "{text}");
        }
    }

    #[test]
    fn titles_say_what_happens() {
        assert_eq!(NoteCard::Listening.title(0), "Listening · 0:00");
        assert_eq!(NoteCard::Listening.title(75), "Listening · 1:15");
        let card = NoteCard::Text { language: "Croatian".into(), text: "Bok".into() };
        assert_eq!(card.title(3), "Voice note · Croatian");
        assert_eq!(card.body(), "Bok");
        let card = NoteCard::Text { language: String::new(), text: "?".into() };
        assert_eq!(card.title(0), "Voice note");
    }

    #[test]
    fn text_direction_follows_the_first_letter() {
        assert!(reads_right_to_left("\u{0645}\u{0631}\u{062D}\u{0628}\u{0627}"));
        assert!(reads_right_to_left("12: \u{05E9}\u{05DC}\u{05D5}\u{05DD}"));
        for text in ["Hello", "\u{041F}\u{0440}\u{0438}\u{0432}\u{0435}\u{0442}", "", "123"] {
            assert!(!reads_right_to_left(text));
        }
    }
}
