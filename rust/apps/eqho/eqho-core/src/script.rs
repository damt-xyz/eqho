//! Deterministic writing-system / script conversion for multi-script languages.
//!
//! Supported languages with automatic UI `Script` toggle:
//! - Macedonian (`mk`): `Cyrillic` (default) | `Latin (sh, ch)` | `Latin (š, č)`
//! - Serbian (`sr`): `Latin (č, š)` (default) | `Cyrillic` | `Latin (c, s)`
//! - Russian (`ru`): `Cyrillic` (default) | `Latin (sh, ch)` | `Latin (š, č)`
//! - Ukrainian (`uk`): `Cyrillic` (default) | `Latin (sh, ch)` | `Latin (š, č)`
//! - Bulgarian (`bg`): `Cyrillic` (default) | `Latin (sh, ch)` | `Latin (š, č)`
//! - Greek (`el`): `Greek` (default) | `Greeklish` | `Latin (ELOT)`
//! - Mandarin (`zh`): `Simplified` (default) | `Traditional`

use std::collections::BTreeMap;

use crate::zh_script::{ZH_S2T, ZH_T2S};

/// One selectable writing-system option shown under the Language picker when applicable.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ScriptOption {
    pub id: &'static str,
    pub label: &'static str,
}

const MK_SCRIPTS: &[ScriptOption] = &[
    ScriptOption { id: "cyrillic", label: "Cyrillic" },
    ScriptOption { id: "latin-casual", label: "Latin (sh, ch)" },
    ScriptOption { id: "latin-official", label: "Latin (š, č)" },
];

const SR_SCRIPTS: &[ScriptOption] = &[
    ScriptOption { id: "latin", label: "Latin (č, š)" },
    ScriptOption { id: "cyrillic", label: "Cyrillic" },
    ScriptOption { id: "latin-ascii", label: "Latin (c, s)" },
];

const RU_SCRIPTS: &[ScriptOption] = &[
    ScriptOption { id: "cyrillic", label: "Cyrillic" },
    ScriptOption { id: "latin-casual", label: "Latin (sh, ch)" },
    ScriptOption { id: "latin-iso", label: "Latin (š, č)" },
];

const UK_SCRIPTS: &[ScriptOption] = &[
    ScriptOption { id: "cyrillic", label: "Cyrillic" },
    ScriptOption { id: "latin-casual", label: "Latin (sh, ch)" },
    ScriptOption { id: "latin-iso", label: "Latin (š, č)" },
];

const BG_SCRIPTS: &[ScriptOption] = &[
    ScriptOption { id: "cyrillic", label: "Cyrillic" },
    ScriptOption { id: "latin-casual", label: "Latin (sh, ch)" },
    ScriptOption { id: "latin-iso", label: "Latin (š, č)" },
];

const EL_SCRIPTS: &[ScriptOption] = &[
    ScriptOption { id: "greek", label: "Greek" },
    ScriptOption { id: "latin-casual", label: "Greeklish" },
    ScriptOption { id: "latin-iso", label: "Latin (ELOT)" },
];

const ZH_SCRIPTS: &[ScriptOption] = &[
    ScriptOption { id: "simplified", label: "Simplified" },
    ScriptOption { id: "traditional", label: "Traditional" },
];

/// Return the selectable writing-system options for `lang` (empty for single-script languages).
#[must_use]
pub fn script_options_for_language(lang: &str) -> &'static [ScriptOption] {
    match lang.trim().to_ascii_lowercase().as_str() {
        "mk" => MK_SCRIPTS,
        "sr" => SR_SCRIPTS,
        "ru" => RU_SCRIPTS,
        "uk" => UK_SCRIPTS,
        "bg" => BG_SCRIPTS,
        "el" => EL_SCRIPTS,
        "zh" => ZH_SCRIPTS,
        _ => &[],
    }
}

/// Default script ID for `lang` (empty string for single-script languages).
#[must_use]
pub fn default_script_for_language(lang: &str) -> &'static str {
    script_options_for_language(lang)
        .first()
        .map_or("", |opt| opt.id)
}

/// Resolve the active script ID for `lang` from user `preferences`, falling back to the
/// language's default when unset or invalid.
#[must_use]
pub fn resolve_script_for_language<'a>(
    lang: &str,
    preferences: &'a BTreeMap<String, String>,
) -> &'a str {
    let options = script_options_for_language(lang);
    if options.is_empty() {
        return "";
    }
    let code = lang.trim().to_ascii_lowercase();
    if let Some(stored) = preferences.get(&code)
        && let Some(matched) = options
            .iter()
            .find(|opt| opt.id.eq_ignore_ascii_case(stored.trim()))
    {
        return matched.id;
    }
    options[0].id
}

/// Apply the chosen writing system (`script_id`) for `lang` to `text`.
/// Returns `text` unchanged for single-script languages or when no conversion is needed.
#[must_use]
pub fn convert_script(text: &str, lang: &str, script_id: &str) -> String {
    if text.is_empty() || script_id.trim().is_empty() {
        return text.to_owned();
    }
    let code = lang.trim().to_ascii_lowercase();
    let script = script_id.trim().to_ascii_lowercase();
    match (code.as_str(), script.as_str()) {
        ("mk", "latin-casual") => transliterate_by_char(text, mk_casual_map),
        ("mk", "latin-official") => transliterate_by_char(text, mk_official_map),
        ("sr", "latin") => transliterate_by_char(text, sr_latin_map),
        ("sr", "latin-ascii") => {
            let lat = transliterate_by_char(text, sr_latin_map);
            strip_sr_diacritics(&lat)
        }
        ("sr", "cyrillic") => sr_latin_to_cyrillic(text),
        ("ru", "latin-casual") => transliterate_by_char(text, ru_casual_map),
        ("ru", "latin-iso") => transliterate_by_char(text, ru_iso_map),
        ("uk", "latin-casual") => transliterate_uk_casual(text),
        ("uk", "latin-iso") => transliterate_by_char(text, uk_iso_map),
        ("bg", "latin-casual") => transliterate_by_char(text, bg_casual_map),
        ("bg", "latin-iso") => transliterate_by_char(text, bg_iso_map),
        ("el", "latin-casual") => transliterate_greek(text, false),
        ("el", "latin-iso") => transliterate_greek(text, true),
        ("zh", "traditional") => map_table(text, ZH_S2T),
        ("zh", "simplified") => map_table(text, ZH_T2S),
        _ => text.to_owned(),
    }
}

fn map_table(text: &str, table: &[(char, char)]) -> String {
    let mut out = String::with_capacity(text.len());
    for ch in text.chars() {
        if let Ok(idx) = table.binary_search_by_key(&ch, |&(k, _)| k) {
            out.push(table[idx].1);
        } else {
            out.push(ch);
        }
    }
    out
}

fn push_cased(out: &mut String, lower: &str, is_upper: bool, all_caps_word: bool) {
    if !is_upper {
        out.push_str(lower);
        return;
    }
    if all_caps_word {
        for c in lower.chars() {
            for uc in c.to_uppercase() {
                out.push(uc);
            }
        }
    } else {
        let mut chars = lower.chars();
        if let Some(first) = chars.next() {
            for uc in first.to_uppercase() {
                out.push(uc);
            }
            out.push_str(chars.as_str());
        }
    }
}

fn transliterate_by_char(text: &str, mapper: fn(char) -> Option<&'static str>) -> String {
    let chars: Vec<char> = text.chars().collect();
    let mut out = String::with_capacity(text.len() + text.len() / 4);
    for i in 0..chars.len() {
        let ch = chars[i];
        let is_upper = ch.is_uppercase();
        let lower_ch = ch.to_lowercase().next().unwrap_or(ch);
        if let Some(mapped) = mapper(lower_ch) {
            if mapped.is_empty() {
                continue;
            }
            let next_upper = chars
                .get(i + 1)
                .is_some_and(|n| n.is_alphabetic() && n.is_uppercase());
            let prev_upper = i > 0
                && chars
                    .get(i - 1)
                    .is_some_and(|p| p.is_alphabetic() && p.is_uppercase());
            let next_lower = chars
                .get(i + 1)
                .is_some_and(|n| n.is_alphabetic() && n.is_lowercase());
            let all_caps = is_upper && (next_upper || (prev_upper && !next_lower));
            push_cased(&mut out, mapped, is_upper, all_caps);
        } else {
            out.push(ch);
        }
    }
    out
}

fn mk_casual_map(ch: char) -> Option<&'static str> {
    Some(match ch {
        'а' => "a", 'б' => "b", 'в' => "v", 'г' => "g", 'д' => "d",
        'ѓ' => "gj", 'е' => "e", 'ж' => "zh", 'з' => "z", 'ѕ' => "dz",
        'и' => "i", 'ј' => "j", 'к' => "k", 'л' => "l", 'љ' => "lj",
        'м' => "m", 'н' => "n", 'њ' => "nj", 'о' => "o", 'п' => "p",
        'р' => "r", 'с' => "s", 'т' => "t", 'ќ' => "kj", 'у' => "u",
        'ф' => "f", 'х' => "h", 'ц' => "c", 'ч' => "ch", 'џ' => "dzh",
        'ш' => "sh",
        _ => return None,
    })
}

fn mk_official_map(ch: char) -> Option<&'static str> {
    Some(match ch {
        'а' => "a", 'б' => "b", 'в' => "v", 'г' => "g", 'д' => "d",
        'ѓ' => "ǵ", 'е' => "e", 'ж' => "ž", 'з' => "z", 'ѕ' => "dz",
        'и' => "i", 'ј' => "j", 'к' => "k", 'л' => "l", 'љ' => "lj",
        'м' => "m", 'н' => "n", 'њ' => "nj", 'о' => "o", 'п' => "p",
        'р' => "r", 'с' => "s", 'т' => "t", 'ќ' => "ḱ", 'у' => "u",
        'ф' => "f", 'х' => "h", 'ц' => "c", 'ч' => "č", 'џ' => "dž",
        'ш' => "š",
        _ => return None,
    })
}

fn sr_latin_map(ch: char) -> Option<&'static str> {
    Some(match ch {
        'а' => "a", 'б' => "b", 'в' => "v", 'г' => "g", 'д' => "d",
        'ђ' => "đ", 'е' => "e", 'ж' => "ž", 'з' => "z", 'и' => "i",
        'ј' => "j", 'к' => "k", 'л' => "l", 'љ' => "lj", 'м' => "m",
        'н' => "n", 'њ' => "nj", 'о' => "o", 'п' => "p", 'р' => "r",
        'с' => "s", 'т' => "t", 'ћ' => "ć", 'у' => "u", 'ф' => "f",
        'х' => "h", 'ц' => "c", 'ч' => "č", 'џ' => "dž", 'ш' => "š",
        _ => return None,
    })
}

fn strip_sr_diacritics(text: &str) -> String {
    let chars: Vec<char> = text.chars().collect();
    let mut out = String::with_capacity(text.len());
    for i in 0..chars.len() {
        let ch = chars[i];
        let next_upper = chars
            .get(i + 1)
            .is_some_and(|n| n.is_alphabetic() && n.is_uppercase());
        match ch {
            'č' | 'ć' => out.push('c'),
            'Č' | 'Ć' => out.push('C'),
            'š' => out.push('s'),
            'Š' => out.push('S'),
            'ž' => out.push('z'),
            'Ž' => out.push('Z'),
            'đ' => out.push_str("dj"),
            'Đ' => out.push_str(if next_upper { "DJ" } else { "Dj" }),
            other => out.push(other),
        }
    }
    out
}

/// Convert Serbian Latin text to Serbian Cyrillic (already-Cyrillic text passes through unchanged).
fn sr_latin_to_cyrillic(text: &str) -> String {
    let has_latin = text.chars().any(|c| c.is_ascii_alphabetic() || matches!(c, 'č' | 'Č' | 'ć' | 'Ć' | 'đ' | 'Đ' | 'š' | 'Š' | 'ž' | 'Ž'));
    if !has_latin {
        return text.to_owned();
    }
    let chars: Vec<char> = text.chars().collect();
    let mut out = String::with_capacity(text.len() * 2);
    let mut i = 0;
    while i < chars.len() {
        let c0 = chars[i];
        let l0 = c0.to_lowercase().next().unwrap_or(c0);
        if i + 1 < chars.len() {
            let c1 = chars[i + 1];
            let l1 = c1.to_lowercase().next().unwrap_or(c1);
            let digraph = match (l0, l1) {
                ('l', 'j') => Some(('љ', 'Љ')),
                ('n', 'j') => Some(('њ', 'Њ')),
                ('d', 'ž') => Some(('џ', 'Џ')),
                _ => None,
            };
            if let Some((lo, up)) = digraph {
                // Skip digraph merge in common compound exceptions (injekcija, konjugacija, nadživeti, podžanr).
                let start = i.saturating_sub(3);
                let end = (i + 5).min(chars.len());
                let ctx: String = chars[start..end].iter().collect::<String>().to_lowercase();
                let is_exception = ctx.contains("injek")
                    || ctx.contains("konjug")
                    || ctx.contains("nadživ")
                    || ctx.contains("podžan")
                    || ctx.contains("tanjug");
                if !is_exception {
                    out.push(if c0.is_uppercase() { up } else { lo });
                    i += 2;
                    continue;
                }
            }
        }
        let mapped = match c0 {
            'A' => 'А', 'a' => 'а', 'B' => 'Б', 'b' => 'б', 'V' => 'В', 'v' => 'в',
            'G' => 'Г', 'g' => 'г', 'D' => 'Д', 'd' => 'д', 'Đ' => 'Ђ', 'đ' => 'ђ',
            'E' => 'Е', 'e' => 'е', 'Ž' => 'Ж', 'ž' => 'ж', 'Z' => 'З', 'z' => 'з',
            'I' => 'И', 'i' => 'и', 'J' => 'Ј', 'j' => 'ј', 'K' => 'К', 'k' => 'к',
            'L' => 'Л', 'l' => 'л', 'M' => 'М', 'm' => 'м', 'N' => 'Н', 'n' => 'н',
            'O' => 'О', 'o' => 'о', 'P' => 'П', 'p' => 'п', 'R' => 'Р', 'r' => 'р',
            'S' => 'С', 's' => 'с', 'T' => 'Т', 't' => 'т', 'Ć' => 'Ћ', 'ć' => 'ћ',
            'U' => 'У', 'u' => 'у', 'F' => 'Ф', 'f' => 'ф', 'H' => 'Х', 'h' => 'х',
            'C' => 'Ц', 'c' => 'ц', 'Č' => 'Ч', 'č' => 'ч', 'Š' => 'Ш', 'š' => 'ш',
            other => other,
        };
        out.push(mapped);
        i += 1;
    }
    out
}

fn ru_casual_map(ch: char) -> Option<&'static str> {
    Some(match ch {
        'а' => "a", 'б' => "b", 'в' => "v", 'г' => "g", 'д' => "d",
        'е' => "e", 'ё' => "yo", 'ж' => "zh", 'з' => "z", 'и' => "i",
        'й' => "y", 'к' => "k", 'л' => "l", 'м' => "m", 'н' => "n",
        'о' => "o", 'п' => "p", 'р' => "r", 'с' => "s", 'т' => "t",
        'у' => "u", 'ф' => "f", 'х' => "kh", 'ц' => "ts", 'ч' => "ch",
        'ш' => "sh", 'щ' => "shch", 'ъ' => "", 'ы' => "y", 'ь' => "",
        'э' => "e", 'ю' => "yu", 'я' => "ya",
        _ => return None,
    })
}

fn ru_iso_map(ch: char) -> Option<&'static str> {
    Some(match ch {
        'а' => "a", 'б' => "b", 'в' => "v", 'г' => "g", 'д' => "d",
        'е' => "e", 'ё' => "ë", 'ж' => "ž", 'з' => "z", 'и' => "i",
        'й' => "j", 'к' => "k", 'л' => "l", 'м' => "m", 'н' => "n",
        'о' => "o", 'п' => "p", 'р' => "r", 'с' => "s", 'т' => "t",
        'у' => "u", 'ф' => "f", 'х' => "h", 'ц' => "c", 'ч' => "č",
        'ш' => "š", 'щ' => "ŝ", 'ъ' => "ʺ", 'ы' => "y", 'ь' => "ʹ",
        'э' => "è", 'ю' => "û", 'я' => "â",
        _ => return None,
    })
}

fn transliterate_uk_casual(text: &str) -> String {
    let chars: Vec<char> = text.chars().collect();
    let mut out = String::with_capacity(text.len() + text.len() / 4);
    for i in 0..chars.len() {
        let ch = chars[i];
        let is_upper = ch.is_uppercase();
        let lower_ch = ch.to_lowercase().next().unwrap_or(ch);
        let prev_alpha = i > 0 && chars[i - 1].is_alphabetic();
        let mapped = if lower_ch == 'ї' {
            Some(if prev_alpha { "i" } else { "yi" })
        } else {
            uk_casual_map(lower_ch)
        };
        if let Some(m) = mapped {
            if m.is_empty() {
                continue;
            }
            let next_upper = chars
                .get(i + 1)
                .is_some_and(|n| n.is_alphabetic() && n.is_uppercase());
            let prev_upper = i > 0
                && chars
                    .get(i - 1)
                    .is_some_and(|p| p.is_alphabetic() && p.is_uppercase());
            let next_lower = chars
                .get(i + 1)
                .is_some_and(|n| n.is_alphabetic() && n.is_lowercase());
            let all_caps = is_upper && (next_upper || (prev_upper && !next_lower));
            push_cased(&mut out, m, is_upper, all_caps);
        } else {
            out.push(ch);
        }
    }
    out
}

fn uk_casual_map(ch: char) -> Option<&'static str> {
    Some(match ch {
        'а' => "a", 'б' => "b", 'в' => "v", 'г' => "h", 'ґ' => "g",
        'д' => "d", 'е' => "e", 'є' => "ye", 'ж' => "zh", 'з' => "z",
        'и' => "y", 'і' => "i", 'ї' => "yi", 'й' => "y", 'к' => "k",
        'л' => "l", 'м' => "m", 'н' => "n", 'о' => "o", 'п' => "p",
        'р' => "r", 'с' => "s", 'т' => "t", 'у' => "u", 'ф' => "f",
        'х' => "kh", 'ц' => "ts", 'ч' => "ch", 'ш' => "sh", 'щ' => "shch",
        'ь' => "", 'ю' => "yu", 'я' => "ya",
        _ => return None,
    })
}

fn uk_iso_map(ch: char) -> Option<&'static str> {
    Some(match ch {
        'а' => "a", 'б' => "b", 'в' => "v", 'г' => "h", 'ґ' => "g",
        'д' => "d", 'е' => "e", 'є' => "je", 'ж' => "ž", 'з' => "z",
        'и' => "y", 'і' => "i", 'ї' => "ji", 'й' => "j", 'к' => "k",
        'л' => "l", 'м' => "m", 'н' => "n", 'о' => "o", 'п' => "p",
        'р' => "r", 'с' => "s", 'т' => "t", 'у' => "u", 'ф' => "f",
        'х' => "ch", 'ц' => "c", 'ч' => "č", 'ш' => "š", 'щ' => "šč",
        'ь' => "ʹ", 'ю' => "ju", 'я' => "ja",
        _ => return None,
    })
}

fn bg_casual_map(ch: char) -> Option<&'static str> {
    Some(match ch {
        'а' => "a", 'б' => "b", 'в' => "v", 'г' => "g", 'д' => "d",
        'е' => "e", 'ж' => "zh", 'з' => "z", 'и' => "i", 'й' => "y",
        'к' => "k", 'л' => "l", 'м' => "m", 'н' => "n", 'о' => "o",
        'п' => "p", 'р' => "r", 'с' => "s", 'т' => "t", 'у' => "u",
        'ф' => "f", 'х' => "h", 'ц' => "ts", 'ч' => "ch", 'ш' => "sh",
        'щ' => "sht", 'ъ' => "a", 'ь' => "y", 'ю' => "yu", 'я' => "ya",
        _ => return None,
    })
}

fn bg_iso_map(ch: char) -> Option<&'static str> {
    Some(match ch {
        'а' => "a", 'б' => "b", 'в' => "v", 'г' => "g", 'д' => "d",
        'е' => "e", 'ж' => "ž", 'з' => "z", 'и' => "i", 'й' => "j",
        'к' => "k", 'л' => "l", 'м' => "m", 'н' => "n", 'о' => "o",
        'п' => "p", 'р' => "r", 'с' => "s", 'т' => "t", 'у' => "u",
        'ф' => "f", 'х' => "h", 'ц' => "c", 'ч' => "č", 'ш' => "š",
        'щ' => "št", 'ъ' => "ă", 'ь' => "j", 'ю' => "ju", 'я' => "ja",
        _ => return None,
    })
}

fn strip_greek_accent(ch: char) -> char {
    match ch {
        'ά' | 'ἀ' | 'ἁ' => 'α',
        'έ' => 'ε',
        'ή' => 'η',
        'ί' | 'ϊ' | 'ΐ' => 'ι',
        'ό' => 'ο',
        'ύ' | 'ϋ' | 'ΰ' => 'υ',
        'ώ' => 'ω',
        'ς' => 'σ',
        other => other,
    }
}

fn transliterate_greek(text: &str, elot: bool) -> String {
    let chars: Vec<char> = text.chars().collect();
    let mut out = String::with_capacity(text.len() + text.len() / 4);
    let mut i = 0;
    while i < chars.len() {
        let ch = chars[i];
        let is_upper = ch.is_uppercase();
        let l0 = strip_greek_accent(ch.to_lowercase().next().unwrap_or(ch));
        let next_upper = chars
            .get(i + 1)
            .is_some_and(|n| n.is_alphabetic() && n.is_uppercase());
        let prev_upper = i > 0
            && chars
                .get(i - 1)
                .is_some_and(|p| p.is_alphabetic() && p.is_uppercase());
        let all_caps = is_upper && (next_upper || prev_upper);

        if i + 1 < chars.len() {
            let l1 = strip_greek_accent(chars[i + 1].to_lowercase().next().unwrap_or(chars[i + 1]));
            let digraph = match (l0, l1) {
                ('ο', 'υ') => Some("ou"),
                ('α', 'ι') => Some("ai"),
                ('ε', 'ι') => Some("ei"),
                ('ο', 'ι') => Some("oi"),
                ('μ', 'π') => Some("mp"),
                ('ν', 'τ') => Some("nt"),
                ('γ', 'κ') | ('γ', 'γ') => Some("gk"),
                _ => None,
            };
            if let Some(d) = digraph {
                push_cased(&mut out, d, is_upper, all_caps);
                i += 2;
                continue;
            }
        }

        let mapped = match l0 {
            'α' => Some("a"),
            'β' => Some("v"),
            'γ' => Some("g"),
            'δ' => Some("d"),
            'ε' => Some("e"),
            'ζ' => Some("z"),
            'η' => Some("i"),
            'θ' => Some("th"),
            'ι' => Some("i"),
            'κ' => Some("k"),
            'λ' => Some("l"),
            'μ' => Some("m"),
            'ν' => Some("n"),
            'ξ' => Some(if elot { "x" } else { "ks" }),
            'ο' => Some("o"),
            'π' => Some("p"),
            'ρ' => Some("r"),
            'σ' => Some("s"),
            'τ' => Some("t"),
            'υ' => Some(if elot { "y" } else { "u" }),
            'φ' => Some("f"),
            'χ' => Some("ch"),
            'ψ' => Some("ps"),
            'ω' => Some("o"),
            _ => None,
        };
        if let Some(m) = mapped {
            push_cased(&mut out, m, is_upper, all_caps);
        } else {
            out.push(ch);
        }
        i += 1;
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn macedonian_casual_and_official_latin_preserve_case() {
        assert_eq!(
            convert_script("Што правиш, ќерко? ШТО!", "mk", "latin-casual"),
            "Shto pravish, kjerko? SHTO!"
        );
        assert_eq!(
            convert_script("Што правиш, ќерко?", "mk", "latin-official"),
            "Što praviš, ḱerko?"
        );
        assert_eq!(
            convert_script("Што правиш?", "mk", "cyrillic"),
            "Што правиш?"
        );
    }

    #[test]
    fn serbian_latin_cyrillic_and_ascii_all_work() {
        let cyrl = "У њему се наводи да је најупечатљивије ђак.";
        assert_eq!(
            convert_script(cyrl, "sr", "latin"),
            "U njemu se navodi da je najupečatljivije đak."
        );
        assert_eq!(
            convert_script(cyrl, "sr", "latin-ascii"),
            "U njemu se navodi da je najupecatljivije djak."
        );
        assert_eq!(
            convert_script("Ljubav i injekcija.", "sr", "cyrillic"),
            "Љубав и инјекција."
        );
    }

    #[test]
    fn russian_ukrainian_bulgarian_greek_and_mandarin_convert_cleanly() {
        assert_eq!(convert_script("Привет, хорошо!", "ru", "latin-casual"), "Privet, khorosho!");
        assert_eq!(convert_script("Привіт, Київ!", "uk", "latin-casual"), "Pryvit, Kyiv!");
        assert_eq!(convert_script("Щастие, България", "bg", "latin-casual"), "Shtastie, Balgariya");
        assert_eq!(convert_script("Καλημέρα, ευχαριστώ", "el", "latin-casual"), "Kalimera, eucharisto");
        assert_eq!(convert_script("中国语言", "zh", "traditional"), "中國語言");
        assert_eq!(convert_script("中國語言", "zh", "simplified"), "中国语言");
    }

    #[test]
    fn single_script_languages_return_empty_options() {
        assert!(script_options_for_language("en").is_empty());
        assert!(script_options_for_language("de").is_empty());
        assert_eq!(script_options_for_language("mk").len(), 3);
        assert_eq!(script_options_for_language("sr").len(), 3);
        assert_eq!(script_options_for_language("ru").len(), 3);
        assert_eq!(script_options_for_language("el").len(), 3);
    }
}
