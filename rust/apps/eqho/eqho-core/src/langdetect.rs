//! Lightweight wrong-language mismatch detection combining acoustic Whisper language
//! probabilities with a pure-Rust script and stopword heuristic fallback (for ONNX / CPU models).

use crate::settings::supported_language_name;

/// Minimum spoken audio duration (seconds) before acoustic language detection can trigger.
pub const MIN_ACOUSTIC_DETECT_SECONDS: f64 = 1.35;

/// Acoustic probability threshold for clearly distinct languages.
pub const ACOUSTIC_MISMATCH_THRESHOLD: f32 = 0.82;

/// Higher acoustic probability threshold for closely related language pairs (such as Slavic pairs).
pub const ACOUSTIC_CLOSE_PAIR_THRESHOLD: f32 = 0.88;

/// High-confidence wrong-language detection result.
#[derive(Debug, Clone, PartialEq)]
pub struct LanguageMismatch {
    pub detected_code: String,
    pub detected_name: String,
    pub confidence: f32,
}

/// Normalize a language code (trim, lowercase, map Whisper aliases like `"zh-cn"` -> `"zh"`).
fn normalize_code(code: &str) -> String {
    let c = code.trim().to_ascii_lowercase();
    let base = c.split(['-', '_']).next().unwrap_or(&c);
    match base {
        "cmn" | "yue" => "zh".to_owned(),
        "iw" => "he".to_owned(),
        other => other.to_owned(),
    }
}

/// Return `true` when two languages are mutually intelligible enough that acoustic detection
/// should never warn between them (Indonesian / Malay).
fn is_mutually_equivalent(a: &str, b: &str) -> bool {
    matches!((a, b), ("id", "ms") | ("ms", "id"))
}

/// Return `true` when two languages share phonology closely enough to require extra acoustic margin.
fn is_close_acoustic_pair(a: &str, b: &str) -> bool {
    matches!(
        (a, b),
        ("ru", "uk")
            | ("uk", "ru")
            | ("ru", "bg")
            | ("bg", "ru")
            | ("uk", "bg")
            | ("bg", "uk")
            | ("es", "pt")
            | ("pt", "es")
            | ("es", "it")
            | ("it", "es")
            | ("pl", "sk")
            | ("sk", "pl")
            | ("cs", "sk")
            | ("sk", "cs")
            | ("de", "nl")
            | ("nl", "de")
    )
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum ScriptFamily {
    Latin,
    Cyrillic,
    Arabic,
    Cjk,
    Kana,
    Hangul,
}

fn expected_script_for_lang(code: &str) -> Option<ScriptFamily> {
    match code {
        "ru" | "uk" | "bg" => Some(ScriptFamily::Cyrillic),
        "ar" => Some(ScriptFamily::Arabic),
        "zh" => Some(ScriptFamily::Cjk),
        "ja" => Some(ScriptFamily::Kana),
        "ko" => Some(ScriptFamily::Hangul),
        "en" | "es" | "de" | "it" | "pt" | "fr" | "nl" | "pl" | "sk" | "cs" | "hr" | "ro"
        | "vi" | "id" | "tr" | "ms" | "fi" => Some(ScriptFamily::Latin),
        _ => None,
    }
}

fn char_script(c: char) -> Option<ScriptFamily> {
    let cp = c as u32;
    if c.is_ascii_alphabetic()
        || (0x00C0..=0x024F).contains(&cp)
        || (0x1E00..=0x1EFF).contains(&cp)
    {
        Some(ScriptFamily::Latin)
    } else if (0x0400..=0x052F).contains(&cp) {
        Some(ScriptFamily::Cyrillic)
    } else if (0x0600..=0x06FF).contains(&cp) || (0x0750..=0x077F).contains(&cp) {
        Some(ScriptFamily::Arabic)
    } else if (0x3040..=0x30FF).contains(&cp) {
        Some(ScriptFamily::Kana)
    } else if (0xAC00..=0xD7AF).contains(&cp) || (0x1100..=0x11FF).contains(&cp) {
        Some(ScriptFamily::Hangul)
    } else if (0x4E00..=0x9FFF).contains(&cp) || (0x3400..=0x4DBF).contains(&cp) {
        Some(ScriptFamily::Cjk)
    } else {
        None
    }
}

/// Curated high-frequency function-word sets for Latin-script languages in Eqho's 21-language catalog.
/// Chosen to minimize cross-language overlap while remaining distinctive on short 5+ word dictations.
const LATIN_STOPWORDS: &[(&str, &[&str])] = &[
    (
        "en",
        &[
            "the", "and", "that", "this", "with", "for", "you", "have", "are", "was", "not",
            "what", "just", "from", "they", "would", "there", "their", "about", "which", "when",
            "your", "think", "going", "should", "because", "really", "actually", "something",
            "working", "want",
        ],
    ),
    (
        "es",
        &[
            "que", "los", "las", "para", "con", "una", "por", "como", "pero", "estoy", "esta",
            "esto", "porque", "todo", "tengo", "quiero", "hacer", "puede", "puedo", "hola",
            "gracias", "tambien", "también", "cuando", "donde", "dónde", "ahora", "aqui", "aquí",
        ],
    ),
    (
        "de",
        &[
            "und", "der", "die", "das", "nicht", "ich", "ist", "mit", "für", "auf", "eine",
            "einen", "aber", "auch", "noch", "wenn", "oder", "sind", "haben", "wird", "kann",
            "wir", "diese", "dieser", "schon", "jetzt", "hallo", "danke", "weil",
        ],
    ),
    (
        "fr",
        &[
            "les", "des", "est", "que", "pour", "dans", "une", "pas", "avec", "sur", "mais",
            "vous", "nous", "tout", "fait", "comme", "cette", "sont", "plus", "bien", "très",
            "aussi", "être", "avoir", "bonjour", "merci", "alors", "donc",
        ],
    ),
    (
        "it",
        &[
            "che", "non", "per", "una", "sono", "con", "della", "delle", "questo", "questa",
            "come", "anche", "tutto", "fatto", "quindi", "perché", "perche", "ciao", "grazie",
            "quando", "molto", "essere", "posso", "voglio", "allora",
        ],
    ),
    (
        "pt",
        &[
            "que", "não", "nao", "para", "com", "uma", "por", "mais", "como", "mas", "está",
            "esta", "isso", "porque", "muito", "também", "tambem", "você", "voce", "quando",
            "fazer", "pode", "posso", "obrigado", "agora", "aqui", "tudo",
        ],
    ),
    (
        "nl",
        &[
            "het", "een", "van", "dat", "niet", "voor", "met", "zijn", "maar", "ook", "naar",
            "deze", "hebben", "wordt", "nog", "wel", "waar", "wat", "ik", "wij", "jij", "hallo",
            "bedankt", "omdat", "alleen",
        ],
    ),
    (
        "pl",
        &[
            "nie", "jest", "się", "sie", "ale", "tylko", "może", "moze", "bardzo", "tego",
            "wszystko", "jako", "przez", "gdzie", "kiedy", "teraz", "tutaj", "jeszcze", "chcę",
            "chce", "cześć", "dziękuję", "ponieważ", "który",
        ],
    ),
    (
        "sk",
        &[
            "nie", "som", "ale", "ako", "pre", "ešte", "este", "teraz", "toto", "veľmi", "velmi",
            "všetko", "vsetko", "keď", "ked", "pretože", "ktory", "ktorý", "ahoj", "ďakujem",
            "dakujem", "môžem", "mozem", "chcem", "bude", "sme",
        ],
    ),
    (
        "cs",
        &[
            "jsem", "jsme", "jsou", "není", "neni", "ale", "jako", "pro", "ještě", "jeste",
            "teď", "ted", "tohle", "velmi", "všechno", "vsechno", "když", "kdyz", "protože",
            "protoze", "který", "ktery", "ahoj", "děkuji", "dekuji", "můžu", "muzu", "chci",
        ],
    ),
    (
        "hr",
        &[
            "nije", "sam", "smo", "ali", "kao", "za", "još", "jos", "sada", "ovo", "vrlo",
            "sve", "kada", "zato", "koji", "koja", "bok", "hvala", "mogu", "želim", "zelim",
            "ovdje", "uvijek", "možda", "mozda",
        ],
    ),
    (
        "ro",
        &[
            "este", "sunt", "dar", "pentru", "care", "încă", "inca", "acum", "acest", "foarte",
            "tot", "când", "cand", "pentru", "bună", "buna", "mulțumesc", "multumesc", "vreau",
            "poate", "aici", "acolo", "bine", "așa", "asa",
        ],
    ),
    (
        "tr",
        &[
            "bir", "ve", "bu", "için", "icin", "ama", "çok", "cok", "daha", "gibi", "olan",
            "var", "yok", "değil", "degil", "şimdi", "simdi", "nasıl", "nasil", "neden",
            "merhaba", "teşekkür", "tesekkur", "benim", "bizim", "olarak",
        ],
    ),
    (
        "fi",
        &[
            "että", "etta", "mutta", "koska", "tämä", "tama", "myös", "myos", "vielä", "viela",
            "olen", "ovat", "siitä", "siita", "kanssa", "kuin", "mitä", "mita", "kiitos",
            "hei", "nyt", "tässä", "tassa", "joka", "niin",
        ],
    ),
    (
        "vi",
        &[
            "không", "khong", "của", "cua", "những", "nhung", "được", "duoc", "trong", "này",
            "với", "cho", "một", "người", "nguoi", "như", "rất", "đang", "dang", "cũng", "cung",
            "chào", "cảm", "bạn", "tôi",
        ],
    ),
    (
        "id",
        &[
            "yang", "dan", "ini", "itu", "dengan", "untuk", "tidak", "dari", "pada", "juga",
            "saya", "kamu", "sudah", "bisa", "akan", "karena", "atau", "kalau", "terima",
            "kasih", "sekarang", "semua",
        ],
    ),
];

fn display_lang_name(code: &str) -> String {
    if let Some(name) = supported_language_name(code) {
        return name.to_owned();
    }
    match code {
        "cs" => "Czech".to_owned(),
        "ro" => "Romanian".to_owned(),
        "hu" => "Hungarian".to_owned(),
        "el" => "Greek".to_owned(),
        "hr" => "Croatian".to_owned(),
        "sr" => "Serbian".to_owned(),
        "sv" => "Swedish".to_owned(),
        "da" => "Danish".to_owned(),
        "no" => "Norwegian".to_owned(),
        "hi" => "Hindi".to_owned(),
        "th" => "Thai".to_owned(),
        "he" => "Hebrew".to_owned(),
        other => other.to_ascii_uppercase(),
    }
}

fn detect_text_mismatch(selected: &str, text: &str) -> Option<LanguageMismatch> {
    let expected_script = expected_script_for_lang(selected)?;

    let mut latin = 0usize;
    let mut cyrillic = 0usize;
    let mut arabic = 0usize;
    let mut cjk = 0usize;
    let mut kana = 0usize;
    let mut hangul = 0usize;

    for ch in text.chars() {
        match char_script(ch) {
            Some(ScriptFamily::Latin) => latin += 1,
            Some(ScriptFamily::Cyrillic) => cyrillic += 1,
            Some(ScriptFamily::Arabic) => arabic += 1,
            Some(ScriptFamily::Cjk) => cjk += 1,
            Some(ScriptFamily::Kana) => kana += 1,
            Some(ScriptFamily::Hangul) => hangul += 1,
            None => {}
        }
    }

    let total_alpha = latin + cyrillic + arabic + cjk + kana + hangul;
    if total_alpha < 8 {
        return None;
    }

    // 1. High-confidence non-Latin script mismatch (e.g., Cyrillic output while English is selected,
    //    or Latin output while Arabic/Bulgarian/Russian/Japanese/Korean is selected).
    let expected_count = match expected_script {
        ScriptFamily::Latin => latin,
        ScriptFamily::Cyrillic => cyrillic,
        ScriptFamily::Arabic => arabic,
        ScriptFamily::Cjk => cjk,
        ScriptFamily::Kana => kana + cjk,
        ScriptFamily::Hangul => hangul,
    };

    if expected_script == ScriptFamily::Latin && expected_count * 4 < total_alpha {
        let (code, name) = if cyrillic >= 6 {
            ("ru", "a Cyrillic language")
        } else if arabic >= 6 {
            ("ar", "Arabic")
        } else if kana >= 4 {
            ("ja", "Japanese")
        } else if hangul >= 4 {
            ("ko", "Korean")
        } else if cjk >= 4 {
            ("zh", "Mandarin")
        } else {
            return None;
        };
        return Some(LanguageMismatch {
            detected_code: code.to_owned(),
            detected_name: name.to_owned(),
            confidence: 0.95,
        });
    }

    if expected_script != ScriptFamily::Latin && expected_count == 0 && latin >= 12 {
        // Output is purely Latin while a non-Latin language is selected: identify the Latin language
        // if possible, otherwise report generic Latin-script mismatch.
        if let Some((best_code, _)) = best_latin_stopword_match(text) {
            return Some(LanguageMismatch {
                detected_code: best_code.to_owned(),
                detected_name: display_lang_name(best_code),
                confidence: 0.94,
            });
        }
        return Some(LanguageMismatch {
            detected_code: "en".to_owned(),
            detected_name: "another language".to_owned(),
            confidence: 0.90,
        });
    }

    // 2. Latin-vs-Latin stopword scoring (catches e.g. English output on Parakeet v3 while
    //    Spanish/German/French is selected).
    if expected_script == ScriptFamily::Latin {
        let words: Vec<String> = text
            .split(|c: char| !c.is_alphabetic() && c != '\'')
            .filter(|w| w.chars().count() >= 2)
            .map(|w| w.to_lowercase())
            .collect();
        if words.len() < 5 {
            return None;
        }
        let mut best_code = "";
        let mut best_hits = 0usize;
        let mut selected_hits = 0usize;

        for (code, stop_list) in LATIN_STOPWORDS {
            let hits = words
                .iter()
                .filter(|w| stop_list.contains(&w.as_str()))
                .count();
            if *code == selected {
                selected_hits = hits;
            }
            if hits > best_hits {
                best_hits = hits;
                best_code = code;
            }
        }

        if !best_code.is_empty()
            && best_code != selected
            && !is_mutually_equivalent(best_code, selected)
            && best_hits >= 3
            && best_hits >= selected_hits + 3
            && (best_hits as f32 / words.len() as f32) >= 0.30
        {
            return Some(LanguageMismatch {
                detected_code: best_code.to_owned(),
                detected_name: display_lang_name(best_code),
                confidence: 0.87,
            });
        }
    }

    None
}

fn best_latin_stopword_match(text: &str) -> Option<(&'static str, usize)> {
    let words: Vec<String> = text
        .split(|c: char| !c.is_alphabetic() && c != '\'')
        .filter(|w| w.chars().count() >= 2)
        .map(|w| w.to_lowercase())
        .collect();
    if words.len() < 3 {
        return None;
    }
    let mut best: Option<(&'static str, usize)> = None;
    for (code, stop_list) in LATIN_STOPWORDS {
        let hits = words
            .iter()
            .filter(|w| stop_list.contains(&w.as_str()))
            .count();
        if hits >= 2 && best.is_none_or(|(_, b)| hits > b) {
            best = Some((code, hits));
        }
    }
    best
}

/// Evaluate acoustic language detection (from Whisper) and/or transcribed text against the user's
/// selected dictation language. Returns `Some(LanguageMismatch)` only when confidence is high.
#[must_use]
pub fn detect_language_mismatch(
    selected_lang: &str,
    acoustic: Option<(&str, f32)>,
    text: &str,
    audio_duration_s: f64,
) -> Option<LanguageMismatch> {
    let selected = normalize_code(selected_lang);
    if selected.is_empty() || selected == "auto" {
        return None;
    }

    // 1. Acoustic signal from Whisper (strongest signal: sees raw speech independent of forced decode lang).
    if audio_duration_s >= MIN_ACOUSTIC_DETECT_SECONDS
        && let Some((raw_det, prob)) = acoustic
    {
        let det = normalize_code(raw_det);
        if !det.is_empty() && det != selected && !is_mutually_equivalent(&det, &selected) {
            let threshold = if is_close_acoustic_pair(&det, &selected) {
                ACOUSTIC_CLOSE_PAIR_THRESHOLD
            } else {
                ACOUSTIC_MISMATCH_THRESHOLD
            };
            if prob >= threshold {
                return Some(LanguageMismatch {
                    detected_name: display_lang_name(&det),
                    detected_code: det,
                    confidence: prob,
                });
            }
        }
    }

    // 2. Fallback pure-Rust script & Latin stopword check (covers ONNX models & clear script mismatches).
    if audio_duration_s >= 1.0 {
        return detect_text_mismatch(&selected, text);
    }

    None
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    #[test]
    fn acoustic_mismatch_triggers_only_on_high_confidence_and_enough_audio() {
        // Short 0.6s blip never false-alarms even with high acoustic score.
        assert!(detect_language_mismatch("es", Some(("en", 0.96)), "hello", 0.6).is_none());

        // Speaking English while Spanish is selected -> clear mismatch.
        let m = detect_language_mismatch("es", Some(("en", 0.94)), "Hola", 2.2).unwrap();
        assert_eq!(m.detected_code, "en");
        assert_eq!(m.detected_name, "English");

        // Matching language -> no mismatch.
        assert!(detect_language_mismatch("es", Some(("es", 0.95)), "Hola mundo", 2.2).is_none());

        // Indonesian / Malay mutually equivalent -> no false alarm.
        assert!(detect_language_mismatch("id", Some(("ms", 0.95)), "terima kasih", 2.5).is_none());

        // Close pair (Russian vs Bulgarian) requires >= 0.88.
        assert!(detect_language_mismatch("bg", Some(("ru", 0.84)), "Добре", 2.0).is_none());
        assert!(detect_language_mismatch("bg", Some(("ru", 0.92)), "Добре", 2.0).is_some());
    }

    #[test]
    fn text_heuristics_catch_script_and_latin_mismatches_without_loanword_false_alarms() {
        // Speaking English on Parakeet v3 while Spanish is selected.
        let m = detect_language_mismatch(
            "es",
            None,
            "I think that this is going to work really well for the app",
            3.0,
        )
        .unwrap();
        assert_eq!(m.detected_code, "en");
        assert_eq!(m.detected_name, "English");

        // Single borrowed English word inside a Spanish sentence -> NO false alarm.
        assert!(
            detect_language_mismatch(
                "es",
                None,
                "Necesito enviar este email ahora mismo porque es importante",
                3.0,
            )
            .is_none()
        );

        // Cyrillic output when English is selected -> script mismatch.
        let cyr = detect_language_mismatch("en", None, "Здравей, как си днес?", 2.5).unwrap();
        assert!(cyr.confidence >= 0.90);

        // Pure English output when Bulgarian is selected -> script mismatch identifying English.
        let en_in_bg = detect_language_mismatch(
            "bg",
            None,
            "This is a quick test of the application",
            2.5,
        )
        .unwrap();
        assert_eq!(en_in_bg.detected_code, "en");
        assert_eq!(en_in_bg.detected_name, "English");
    }
}
