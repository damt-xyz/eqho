//! The chats people open in a browser: what they are called, where they show who a chat is with,
//! and how their voice notes behave.

#![cfg_attr(not(windows), allow(dead_code))]

/// What Eqho knows about a chat.
#[derive(Debug, PartialEq, Eq)]
pub struct Chat {
    pub name: &'static str,
    /// The end of its web addresses.
    hosts: &'static [&'static str],
    /// The title of the page says who the chat is with. The others show it above the messages.
    pub name_in_title: bool,
    /// Its play button only listens to the mouse.
    pub needs_mouse: bool,
    /// Room for the buttons it shows beside a message while the mouse is on it, at 100% scaling.
    pub own_buttons: i32,
}

const CHATS: &[Chat] = &[
    Chat {
        name: "WhatsApp",
        hosts: &["whatsapp.com"],
        name_in_title: false,
        needs_mouse: false,
        own_buttons: 30,
    },
    Chat {
        name: "Messenger",
        hosts: &["messenger.com", "facebook.com"],
        name_in_title: true,
        needs_mouse: false,
        own_buttons: 96,
    },
    Chat {
        name: "Instagram",
        hosts: &["instagram.com"],
        name_in_title: false,
        needs_mouse: true,
        own_buttons: 80,
    },
    Chat {
        name: "Telegram",
        hosts: &["telegram.org"],
        name_in_title: true,
        needs_mouse: false,
        own_buttons: 0,
    },
    Chat {
        name: "Discord",
        hosts: &["discord.com"],
        name_in_title: false,
        needs_mouse: false,
        own_buttons: 0,
    },
    Chat {
        name: "Slack",
        hosts: &["slack.com"],
        name_in_title: false,
        needs_mouse: false,
        own_buttons: 0,
    },
    Chat {
        name: "Teams",
        hosts: &["teams.microsoft.com", "teams.live.com", "teams.cloud.microsoft"],
        name_in_title: false,
        needs_mouse: false,
        own_buttons: 0,
    },
];

/// The chat with this web address, such as `web.whatsapp.com`.
#[must_use]
pub fn chat_on(host: &str) -> Option<&'static Chat> {
    CHATS.iter().find(|chat| {
        chat.hosts.iter().any(|h| {
            host.strip_suffix(h).is_some_and(|rest| rest.is_empty() || rest.ends_with('.'))
        })
    })
}

/// A name as it can be shown: one line, not too long, without invisible characters.
#[must_use]
pub fn clean_name(raw: &str) -> Option<String> {
    const MAX_CHARS: usize = 40;
    let visible: String = raw
        .chars()
        .filter(|c| !matches!(u32::from(*c), 0x200B..=0x200F | 0x202A..=0x202E | 0x2066..=0x2069 | 0xFEFF))
        .map(|c| if c.is_control() { ' ' } else { c })
        .collect();
    let name = visible.split_whitespace().collect::<Vec<_>>().join(" ");
    if !name.chars().any(char::is_alphanumeric) {
        return None;
    }
    if name.chars().count() <= MAX_CHARS {
        return Some(name);
    }
    let start: String = name.chars().take(MAX_CHARS - 1).collect();
    Some(format!("{}…", start.trim_end()))
}

/// Who a chat is with, from the title of its page: "(2) Ana Horvat | Messenger" is Ana Horvat.
#[must_use]
pub fn person_in_title(title: &str, chat: &Chat) -> Option<String> {
    if !chat.name_in_title {
        return None;
    }
    let mut title = title.trim();
    // The number of new messages.
    if let Some((count, rest)) = title.strip_prefix('(').and_then(|t| t.split_once(')'))
        && count.chars().all(|c| c.is_ascii_digit() || c == '+')
    {
        title = rest.trim();
    }
    let is_app = |part: &str| {
        let part = part.to_lowercase();
        part.starts_with(&chat.name.to_lowercase()) || part == "facebook"
    };
    let name = title.split(" | ").find(|part| !is_app(part.trim()))?;
    // "3 unread messages", while the title blinks.
    let is_count = name.split_whitespace().next().is_some_and(|w| w.parse::<u32>().is_ok());
    if is_count { None } else { clean_name(name) }
}

/// The name of a voice note in lists: "Ana Horvat · Messenger · Firefox".
#[must_use]
pub fn note_name(person: Option<&str>, chat: Option<&str>, app: &str) -> String {
    let mut parts = vec![person.unwrap_or("Voice note")];
    parts.extend(chat);
    if chat != Some(app) {
        parts.push(app);
    }
    parts.join(" · ")
}

/// `[left, top, right, bottom]` in screen pixels.
type Box4 = [i32; 4];

/// How much room the app's own buttons take beside a message, on its emptier side. They follow
/// the message closely, so anything further away does not count.
#[must_use]
pub fn room_for_own_buttons(bubble: Box4, row: Box4, buttons: &[Box4]) -> i32 {
    let nearest = (bubble[3] - bubble[1]).clamp(24, 48);
    let on_the_left = bubble[0] - row[0] > row[2] - bubble[2];
    let mut spans: Vec<(i32, i32)> = buttons
        .iter()
        .map(|b| {
            if on_the_left {
                (bubble[0] - b[2], bubble[0] - b[0])
            } else {
                (b[0] - bubble[2], b[2] - bubble[2])
            }
        })
        .filter(|&(start, end)| start >= 0 && end > start)
        .collect();
    spans.sort_unstable();
    let room = spans.into_iter().fold(0, |room, (start, end)| {
        if start - room <= nearest { room.max(end) } else { room }
    });
    // More than this is not a few buttons any more.
    if room <= 6 * nearest { room } else { 0 }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn chat(name: &str) -> &'static Chat {
        CHATS.iter().find(|c| c.name == name).unwrap_or(&CHATS[0])
    }

    #[test]
    fn chats_are_known_by_their_address() {
        for (host, name) in [
            ("web.whatsapp.com", "WhatsApp"),
            ("www.facebook.com", "Messenger"),
            ("messenger.com", "Messenger"),
            ("www.instagram.com", "Instagram"),
            ("web.telegram.org", "Telegram"),
            ("teams.live.com", "Teams"),
        ] {
            assert_eq!(chat_on(host).map(|c| c.name), Some(name), "{host}");
        }
        for host in ["", "example.com", "notwhatsapp.com", "whatsapp.com.example.com"] {
            assert_eq!(chat_on(host), None, "{host}");
        }
    }

    #[test]
    fn the_title_says_who_the_chat_is_with() {
        let messenger = chat("Messenger");
        for title in ["Ana Horvat | Messenger", "(2) Ana Horvat | Messenger", "Messenger | Ana Horvat"] {
            assert_eq!(person_in_title(title, messenger).as_deref(), Some("Ana Horvat"), "{title}");
        }
        for title in ["Messenger", "(1) Messenger | Facebook", "Facebook", ""] {
            assert_eq!(person_in_title(title, messenger), None, "{title}");
        }
        let telegram = chat("Telegram");
        assert_eq!(person_in_title("Марко 🎉", telegram).as_deref(), Some("Марко 🎉"));
        assert_eq!(person_in_title("Telegram Web", telegram), None);
        assert_eq!(person_in_title("3 unread messages", telegram), None);
        // Its title only has a translated word for "Messages".
        assert_eq!(person_in_title("Instagram • Poruke", chat("Instagram")), None);
    }

    #[test]
    fn names_fit_on_one_line() {
        assert_eq!(clean_name("  Ana\n Horvat\u{200E} ").as_deref(), Some("Ana Horvat"));
        assert_eq!(clean_name("+385 91 000 0000").as_deref(), Some("+385 91 000 0000"));
        assert_eq!(clean_name(" · "), None);
        let long = clean_name(&"Family ".repeat(20)).unwrap_or_default();
        assert!(long.chars().count() <= 40 && long.ends_with('…'));
    }

    #[test]
    fn a_note_is_named_after_person_chat_and_app() {
        assert_eq!(
            note_name(Some("Ana Horvat"), Some("Messenger"), "Firefox"),
            "Ana Horvat · Messenger · Firefox"
        );
        assert_eq!(note_name(None, Some("Discord"), "Chrome"), "Voice note · Discord · Chrome");
        assert_eq!(note_name(Some("Ana"), Some("WhatsApp"), "WhatsApp"), "Ana · WhatsApp");
        assert_eq!(note_name(None, None, "Signal"), "Voice note · Signal");
    }

    #[test]
    fn room_is_kept_for_the_buttons_of_the_app() {
        // Measured in Instagram and WhatsApp with the mouse on an own message.
        let (bubble, row) = ([-300, 972, -16, 1069], [-1432, 972, 0, 1069]);
        let buttons = [[-332, 1009, -308, 1033], [-356, 1009, -332, 1033], [-380, 1009, -356, 1033]];
        assert_eq!(room_for_own_buttons(bubble, row, &buttons), 80);
        assert_eq!(room_for_own_buttons(bubble, row, &[]), 0);
        let (bubble, row) = ([-352, 1017, -51, 1077], [-1287, 1017, 0, 1077]);
        assert_eq!(room_for_own_buttons(bubble, row, &[[-381, 1035, -357, 1058]]), 29);
        // A message from somebody else, with the buttons on its right.
        let (bubble, row) = ([40, 100, 340, 160], [0, 100, 1200, 160]);
        assert_eq!(room_for_own_buttons(bubble, row, &[[348, 120, 372, 144]]), 32);
        // Something far away, or a button as wide as the row.
        assert_eq!(room_for_own_buttons(bubble, row, &[[900, 120, 924, 144]]), 0);
        assert_eq!(room_for_own_buttons(bubble, row, &[[345, 100, 1190, 160]]), 0);
    }
}
