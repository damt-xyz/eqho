//! Deterministic text post-processing between transcription and injection.

use std::collections::BTreeMap;
use std::sync::LazyLock;

use regex::{NoExpand, Regex, RegexBuilder};

pub const VOICE_COMMANDS: [(&str, &str); 10] = [
    ("new line", "\n"),
    ("new paragraph", "\n\n"),
    ("period", "."),
    ("full stop", "."),
    ("comma", ","),
    ("question mark", "?"),
    ("exclamation mark", "!"),
    ("exclamation point", "!"),
    ("colon", ":"),
    ("semicolon", ";"),
];

pub const DELETE_COMMANDS: [&str; 2] = ["delete that", "scratch that"];

const NO_LEADING_SPACE: [&str; 6] = [".", ",", "?", "!", ":", ";"];

pub fn normalize(text: &str) -> String {
    text.trim()
        .to_lowercase()
        .trim_matches(|c: char| matches!(c, '.' | ',' | '!' | '?' | ';' | ':' | ' '))
        .to_owned()
}

pub fn match_command(text: &str) -> Option<&'static str> {
    let norm = normalize(text);
    VOICE_COMMANDS
        .iter()
        .find(|(cmd, _)| *cmd == norm)
        .map(|(_, repl)| *repl)
}

pub fn is_delete_command(text: &str) -> bool {
    let norm = normalize(text);
    DELETE_COMMANDS.contains(&norm.as_str())
}

/// Case-insensitive user-defined substitutions using literal replacement text
/// (never interpreting `$1`/`\1`) and smart word-boundary matching so
/// punctuation-bearing terms like `"C++"` or `".NET"` still match.
pub fn apply_replacements(text: &str, replacements: &BTreeMap<String, String>) -> String {
    let mut out = text.to_owned();
    for (src, dst) in replacements {
        if src.is_empty() {
            continue;
        }
        let first_is_word = src
            .chars()
            .next()
            .is_some_and(|c| c.is_alphanumeric() || c == '_');
        let last_is_word = src
            .chars()
            .next_back()
            .is_some_and(|c| c.is_alphanumeric() || c == '_');

        let mut pattern = String::with_capacity(src.len() + 8);
        if first_is_word {
            pattern.push_str(r"\b");
        }
        pattern.push_str(&regex::escape(src));
        if last_is_word {
            pattern.push_str(r"\b");
        }

        if let Ok(re) = RegexBuilder::new(&pattern).case_insensitive(true).build() {
            out = re.replace_all(&out, NoExpand(dst.as_str())).into_owned();
        }
    }
    out
}

/// Chinese and Japanese are written without spaces between words and sentences. Korean has them.
fn is_written_without_spaces(ch: char) -> bool {
    matches!(ch,
        '\u{3000}'..='\u{30FF}'     // punctuation, Hiragana, Katakana
        | '\u{31F0}'..='\u{31FF}'   // small Katakana
        | '\u{3400}'..='\u{4DBF}'   // Han, extension A
        | '\u{4E00}'..='\u{9FFF}'   // Han
        | '\u{F900}'..='\u{FAFF}'   // Han, compatibility forms
        | '\u{FF00}'..='\u{FFEF}'   // full-width forms and punctuation
        | '\u{20000}'..='\u{3FFFF}' // Han, later extensions
    )
}

/// Whether a space has to go between two pieces of text, one after the other. Android follows the
/// same rule (`TextJoin.kt`).
#[must_use]
pub fn needs_space_between(before: &str, after: &str) -> bool {
    let (Some(last), Some(first)) = (before.chars().next_back(), after.chars().next()) else {
        return false;
    };
    let no_space = |c: char| c.is_whitespace() || is_written_without_spaces(c);
    !no_space(last) && !no_space(first)
}

pub fn smart_join(parts: &[&str]) -> String {
    let mut out = String::new();
    for &raw_part in parts {
        let part = if raw_part == "\n" || raw_part == "\n\n" {
            raw_part
        } else {
            raw_part.trim()
        };
        if part.is_empty() {
            continue;
        }
        if out.is_empty()
            || NO_LEADING_SPACE.contains(&part)
            || !needs_space_between(&out, part)
        {
            out.push_str(part);
        } else {
            out.push(' ');
            out.push_str(part);
        }
    }
    out
}

static SPACES_RE: LazyLock<Option<Regex>> = LazyLock::new(|| Regex::new(r"[ \t]+").ok());
static SPACE_BEFORE_NL_RE: LazyLock<Option<Regex>> = LazyLock::new(|| Regex::new(r"[ \t]+\n").ok());
static SPACE_AFTER_NL_RE: LazyLock<Option<Regex>> = LazyLock::new(|| Regex::new(r"\n[ \t]+").ok());
static SPACE_BEFORE_PUNCT_RE: LazyLock<Option<Regex>> =
    LazyLock::new(|| Regex::new(r"[ \t]+([,.!?;:])").ok());
static LEADING_PUNCT_RE: LazyLock<Option<Regex>> =
    LazyLock::new(|| Regex::new(r"^[\s,;:]+").ok());
static LONE_I_RE: LazyLock<Option<Regex>> = LazyLock::new(|| Regex::new(r"\bi\b").ok());
static I_CONTRACTIONS_RE: LazyLock<Option<Regex>> =
    LazyLock::new(|| Regex::new(r"\bi('m|'ll|'ve|'d)\b").ok());

fn capitalize_sentences_unicode(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    let mut cap_next = true;
    let mut saw_sentence_end = false;

    for ch in text.chars() {
        if cap_next {
            if ch.is_alphabetic() {
                for up in ch.to_uppercase() {
                    out.push(up);
                }
                cap_next = false;
                saw_sentence_end = false;
                continue;
            }
            if !ch.is_whitespace() {
                // Non-letter, non-whitespace (e.g., digit or quote) cancels
                // the pending sentence-start capitalization.
                cap_next = false;
            }
        }

        out.push(ch);

        if ch == '\n' {
            cap_next = true;
            saw_sentence_end = false;
        } else if matches!(ch, '.' | '!' | '?') {
            saw_sentence_end = true;
        } else if saw_sentence_end && matches!(ch, ' ' | '\t') {
            cap_next = true;
            saw_sentence_end = false;
        } else {
            saw_sentence_end = false;
        }
    }

    out
}

/// Language-aware light-touch deterministic formatting cleanup.
///
/// Fillers go in every language, each with its own list. Lone `i` / `i'm` / `i'll` / `i've` /
/// `i'd` capitalization runs ONLY when `language.eq_ignore_ascii_case("en")`.
/// Strictly idempotent.
pub fn clean_text(text: &str, language: &str, remove_fillers: bool) -> String {
    if text.is_empty() {
        return String::new();
    }

    let is_en = language.eq_ignore_ascii_case("en");
    let mut out = text.to_owned();

    if remove_fillers {
        out = crate::spoken::without_fillers(&out, language);
    }
    if let Some(re) = &*SPACES_RE {
        out = re.replace_all(&out, " ").into_owned();
    }
    if let Some(re) = &*SPACE_BEFORE_NL_RE {
        out = re.replace_all(&out, "\n").into_owned();
    }
    if let Some(re) = &*SPACE_AFTER_NL_RE {
        out = re.replace_all(&out, "\n").into_owned();
    }
    if let Some(re) = &*SPACE_BEFORE_PUNCT_RE {
        out = re.replace_all(&out, "$1").into_owned();
    }
    if let Some(re) = &*LEADING_PUNCT_RE {
        out = re.replace(&out, "").into_owned();
    }

    out = capitalize_sentences_unicode(&out);

    if is_en {
        if let Some(re) = &*LONE_I_RE {
            out = re.replace_all(&out, "I").into_owned();
        }
        if let Some(re) = &*I_CONTRACTIONS_RE {
            out = re.replace_all(&out, "I$1").into_owned();
        }
    }

    out.trim().to_owned()
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;
    use proptest::prelude::*;

    #[test]
    fn smoke_invariants() {
        assert_eq!(match_command("Period."), Some("."));
        assert_eq!(match_command("New line"), Some("\n"));
        assert_eq!(match_command("hello world"), None);
        assert!(is_delete_command("Delete that"));
        assert!(is_delete_command("scratch that!"));

        let mut map = BTreeMap::new();
        map.insert("eqho".to_owned(), "Eqho".to_owned());
        assert_eq!(apply_replacements("hello eqho app", &map), "hello Eqho app");

        assert_eq!(smart_join(&["hello", ".", "world"]), "hello. world");
        assert_eq!(smart_join(&["one", "\n", "two"]), "one\ntwo");
        assert_eq!(smart_join(&["你好。", "我们走吧。"]), "你好。我们走吧。");
        assert_eq!(smart_join(&["今日は", "いい天気です"]), "今日はいい天気です");
        assert_eq!(smart_join(&["안녕하세요.", "반갑습니다."]), "안녕하세요. 반갑습니다.");

        assert_eq!(clean_text("hello world", "en", false), "Hello world");
        assert_eq!(
            clean_text("i think i'm right . yes", "en", false),
            "I think I'm right. Yes"
        );
        assert_eq!(clean_text("hello  ,  world", "en", false), "Hello, world");
        assert_eq!(clean_text("um so uh hi", "en", true), "So hi");
        assert_eq!(clean_text("um so uh hi", "en", false), "Um so uh hi");
        // Words that only look like hesitation.
        for kept in [
            "The screw is 5 mm long.",
            "She works in the ER, not in the office.",
            "Uh-huh, that works.",
        ] {
            assert_eq!(clean_text(kept, "en", true), kept);
        }
        assert_eq!(clean_text("one\ntwo", "en", false), "One\nTwo");
        assert_eq!(
            clean_text(&clean_text("i said hi", "en", false), "en", false),
            clean_text("i said hi", "en", false)
        );
    }

    #[test]
    fn literal_and_punctuation_replacements() {
        let mut map = BTreeMap::new();
        map.insert("C++".to_owned(), "Rust $1 \\1".to_owned());
        map.insert(".NET".to_owned(), "dotnet".to_owned());
        assert_eq!(
            apply_replacements("I write c++ and .net code.", &map),
            "I write Rust $1 \\1 and dotnet code."
        );
    }

    #[test]
    fn non_english_clean_text_preserves_fillers_and_i_and_unicode_caps() {
        // Spanish "i" / "um" or French/German/Cyrillic should not be mangled by English rules
        assert_eq!(clean_text("um i test. äpfel! жёлтый\nмёд", "de", true), "Um i test. Äpfel! Жёлтый\nМёд");
        assert_eq!(clean_text("écrire bien", "fr", true), "Écrire bien");
    }

    proptest! {
        #[test]
        fn clean_text_is_idempotent(
            s in ".*",
            lang in prop_oneof![Just("en"), Just("de"), Just("fr"), Just("ru")],
            fillers in any::<bool>()
        ) {
            let once = clean_text(&s, lang, fillers);
            let twice = clean_text(&once, lang, fillers);
            prop_assert_eq!(twice, once);
        }
    }
}
