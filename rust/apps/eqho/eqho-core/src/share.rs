//! Ready-made places to send a transcript to, next to the document formats.
//!
//! Eqho sends nothing itself. It opens a new message in the mail app, or copies the text and opens
//! the ChatGPT website, where the user pastes it.

use crate::docx::normalize_export_format;

pub const CHATGPT_URL: &str = "https://chatgpt.com/";

/// Windows passes on at most about 2,000 characters of a link.
const MAX_LINK_LEN: usize = 1_900;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ShareTarget {
    Email,
    ChatGpt,
}

impl ShareTarget {
    /// The target saved as `format` in the settings, or `None` for a document format.
    #[must_use]
    pub fn from_format(format: &str) -> Option<Self> {
        match format.trim().to_ascii_lowercase().as_str() {
            "email" => Some(Self::Email),
            "chatgpt" => Some(Self::ChatGpt),
            _ => None,
        }
    }

    #[must_use]
    pub fn format(self) -> &'static str {
        match self {
            Self::Email => "email",
            Self::ChatGpt => "chatgpt",
        }
    }

    #[must_use]
    pub fn name(self) -> &'static str {
        match self {
            Self::Email => "Email",
            Self::ChatGpt => "ChatGPT",
        }
    }

    #[must_use]
    pub fn tooltip(self) -> &'static str {
        match self {
            Self::Email => "Start an email with this text",
            Self::ChatGpt => "Copy the text and open ChatGPT",
        }
    }
}

/// The value to save for an export button: a document format or a [`ShareTarget`].
#[must_use]
pub fn normalize_target_format(raw: &str) -> &'static str {
    ShareTarget::from_format(raw).map_or_else(|| normalize_export_format(raw), ShareTarget::format)
}

/// A link that opens a new email with `text` in it, or `None` when the text is too long for one.
#[must_use]
pub fn email_link(text: &str) -> Option<String> {
    let text = text.trim().replace("\r\n", "\n").replace('\n', "\r\n");
    if text.len() > MAX_LINK_LEN {
        return None;
    }
    let link = format!("mailto:?body={}", encoded(&text));
    (link.len() <= MAX_LINK_LEN).then_some(link)
}

/// A link that opens a new public issue for Eqho with this title and text. Nothing is sent before
/// the user presses the button there.
#[must_use]
pub fn issue_link(title: &str, text: &str) -> String {
    let (title, text) = (encoded(title), encoded(text));
    format!("https://github.com/damt-xyz/eqho/issues/new?title={title}&body={text}")
}

/// Text as it can stand in a link.
fn encoded(text: &str) -> String {
    text.bytes().fold(String::with_capacity(text.len()), |mut link, byte| {
        if byte.is_ascii_alphanumeric() || b"-_.~".contains(&byte) {
            link.push(char::from(byte));
        } else {
            link.push_str(&format!("%{byte:02X}"));
        }
        link
    })
}

#[cfg(test)]
#[allow(clippy::unwrap_used)]
mod tests {
    use super::*;

    #[test]
    fn an_email_link_keeps_every_character() {
        assert_eq!(
            email_link(" Hi & bye?\nŽurka 100% ").unwrap(),
            "mailto:?body=Hi%20%26%20bye%3F%0D%0A%C5%BDurka%20100%25"
        );
        let link = email_link("ありがとう, спасибо, شكرا, धन्यवाद \"quoted\" <tag> #1 +1").unwrap();
        assert!(link.bytes().all(|b| b.is_ascii_graphic()));
        for special in ["\"", "<", ">", "#", "+", " ", "&"] {
            assert!(!link.contains(special), "{special} must be encoded");
        }
    }

    #[test]
    fn an_issue_link_has_title_and_text() {
        assert_eq!(
            issue_link("No text", "Where: Instagram & more\nEqho 1"),
            "https://github.com/damt-xyz/eqho/issues/new?title=No%20text&body=Where%3A%20Instagram%20%26%20more%0AEqho%201"
        );
    }

    #[test]
    fn a_long_text_does_not_become_a_link() {
        assert!(email_link(&"a".repeat(1_800)).is_some());
        assert!(email_link(&"a".repeat(1_900)).is_none());
        assert!(email_link(&"あ".repeat(400)).is_none());
    }

    #[test]
    fn saved_names_are_recognised() {
        assert_eq!(normalize_target_format("Email"), "email");
        assert_eq!(normalize_target_format("chatgpt"), "chatgpt");
        assert_eq!(normalize_target_format(".markdown"), "md");
        assert_eq!(normalize_target_format("unknown"), "docx");
    }
}
