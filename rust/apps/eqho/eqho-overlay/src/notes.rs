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

#[cfg(test)]
mod tests {
    use super::*;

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
