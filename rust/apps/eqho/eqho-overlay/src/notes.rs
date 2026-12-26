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
    /// Room beside the message for buttons the app only shows while the mouse is on it.
    pub own_buttons: i32,
    /// Its text is there already.
    pub done: bool,
}

/// The note a card belongs to.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct NotePlace {
    /// The same as in its [`NoteSpot`].
    pub id: u64,
    /// The handle of the window with the chat.
    pub window: usize,
    pub bubble: OverlayRect,
}

/// Where the note on the card comes from.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct NoteSource {
    /// Who the chat is with, or empty.
    pub person: String,
    /// The chat, such as "Messenger".
    pub place: String,
}

impl NoteSource {
    /// Label of the button that turns Eqho's button off in this chat.
    #[must_use]
    pub fn hide_label(&self) -> String {
        if self.place.is_empty() || self.place.chars().count() > 10 {
            "Hide here".to_owned()
        } else {
            format!("Hide in {}", self.place)
        }
    }
}

/// What the card shows.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum NoteCard {
    /// The note plays, but only Eqho hears it.
    Listening,
    Writing,
    /// `saved` when the text was there before and nothing had to be played.
    Text { language: String, text: String, saved: bool },
    /// It went wrong.
    Problem(String),
    /// It cannot start now, for a reason the user can change.
    Blocked(String),
}

impl NoteCard {
    #[must_use]
    pub fn kind(&self) -> NoteCardKind {
        match self {
            Self::Listening | Self::Writing => NoteCardKind::Working,
            Self::Text { saved: false, .. } => NoteCardKind::Text,
            Self::Text { saved: true, .. } => NoteCardKind::Saved,
            Self::Problem(_) => NoteCardKind::Problem,
            Self::Blocked(_) => NoteCardKind::Blocked,
        }
    }

    /// Heading, with the time spent listening so far.
    #[must_use]
    pub fn title(&self, source: &NoteSource, seconds: u64) -> String {
        match self {
            Self::Listening => format!("Listening · {}:{:02}", seconds / 60, seconds % 60),
            Self::Writing => "Writing it down".to_owned(),
            Self::Text { .. } if !source.person.is_empty() => source.person.clone(),
            Self::Text { .. } => "Voice note".to_owned(),
            Self::Problem(_) => "That did not work".to_owned(),
            Self::Blocked(_) => "Not right now".to_owned(),
        }
    }

    /// The quiet line below the heading.
    #[must_use]
    pub fn subtitle(&self, source: &NoteSource) -> String {
        match self {
            Self::Listening => "Only Eqho hears it. You can keep working.".to_owned(),
            Self::Writing => "Just a moment.".to_owned(),
            Self::Text { language, .. } => [source.place.as_str(), language]
                .into_iter()
                .filter(|part| !part.is_empty())
                .collect::<Vec<_>>()
                .join(" · "),
            Self::Problem(_) | Self::Blocked(_) => source.place.clone(),
        }
    }

    #[must_use]
    pub fn body(&self) -> &str {
        match self {
            Self::Listening | Self::Writing => "",
            Self::Text { text, .. } | Self::Problem(text) | Self::Blocked(text) => text,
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
    fn titles_say_what_happens_and_who_sent_it() {
        let ana = NoteSource { person: "Ana Horvat".into(), place: "Messenger".into() };
        let nobody = NoteSource { person: String::new(), place: "WhatsApp".into() };
        assert_eq!(NoteCard::Listening.title(&ana, 0), "Listening · 0:00");
        assert_eq!(NoteCard::Listening.title(&ana, 75), "Listening · 1:15");
        let card = NoteCard::Text { language: "Croatian".into(), text: "Bok".into(), saved: false };
        assert_eq!(card.title(&ana, 3), "Ana Horvat");
        assert_eq!(card.subtitle(&ana), "Messenger · Croatian");
        assert_eq!(card.title(&nobody, 0), "Voice note");
        assert_eq!(card.body(), "Bok");
        let card = NoteCard::Text { language: String::new(), text: "?".into(), saved: true };
        assert_eq!(card.subtitle(&nobody), "WhatsApp");
        assert_eq!(card.subtitle(&NoteSource::default()), "");
        assert_eq!(NoteCard::Problem("No sound".into()).subtitle(&ana), "Messenger");
    }

    #[test]
    fn the_hide_button_names_the_chat_when_there_is_room() {
        let label = |place: &str| {
            NoteSource { person: String::new(), place: place.into() }.hide_label()
        };
        assert_eq!(label("Messenger"), "Hide in Messenger");
        assert_eq!(label("a-long-address.example.com"), "Hide here");
        assert_eq!(label(""), "Hide here");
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
