//! Rules that clean up what only happens in speech.
//!
//! [`tidy_spoken_text`] removes "um" and "uh", repeated words and simple self-corrections. It only
//! ever removes, so it cannot invent a word, and it leaves everything it is not sure about.

use std::collections::HashSet;

/// Pure hesitation sounds. A sound is only listed for a language in which it is not also a word:
/// "um" means "around" in German and "a" in Portuguese, "eh" means "anyway" in German. Longer
/// spellings ("ummm") are shortened to two letters before the look-up.
fn hesitation_sounds(lang: &str) -> &'static [&'static str] {
    match lang {
        "en" => &["um", "umm", "uhm", "uh", "uhh", "erm", "er"],
        "de" => &["äh", "ähh", "ähm", "ähmm", "öh", "öhh", "öhm", "uh", "uhm", "ehm"],
        "nl" => &["uh", "uhh", "uhm", "eh", "ehh", "ehm", "euh", "euhm"],
        "fr" => &["euh", "euhh", "euhm", "heu", "heuu", "hum"],
        "es" => &["eh", "ehh", "ehm", "em", "emm", "uhm"],
        "pt" => &["hum", "ahn", "ãh", "ãhn", "ehm", "uhm"],
        "it" => &["ehm", "ehmm", "uhm", "ee"],
        "pl" => &["yy", "ee", "ehm", "em", "uhm"],
        "cs" | "sk" => &["ehm", "uhm", "ee", "éé"],
        "hr" | "sl" | "bs" => &["ehm", "uhm", "ee"],
        "sv" => &["eh", "ehh", "ehm", "öh", "öhh", "öhm"],
        "no" => &["eh", "ehh", "ehm", "øh", "øhh", "øhm"],
        "da" => &["øh", "øhh", "øhm", "øhmm"],
        "fi" => &["öö", "ööh", "öh", "öhm", "ööm", "ehm"],
        "ro" => &["ăă", "ăm", "ăăm", "îî", "ehm"],
        // A capital "I" becomes "i" in lower case here, so "Iıı" needs its own entry.
        "tr" => &["ıı", "iı", "iıı", "ıım", "eem"],
        "ru" => &["э", "ээ", "э-э", "э-э-э", "эм", "эмм", "э-эм", "гм", "хм"],
        "uk" => &["ее", "е-е", "е-е-е", "ем", "емм", "гм", "хм"],
        "bg" | "mk" => &["ъъ", "ъм", "ъъм", "хм"],
        "sr" => &["ehm", "uhm", "ъм", "хм"],
        "el" => &["εε", "εμ", "εμμ", "χμ", "χμμ"],
        "hi" => &["हम्म", "उम्म", "अं"],
        "ar" => &["امم", "إمم"],
        "vi" => &["ờm", "ờmm"],
        "ko" => &["음", "음음", "흠"],
        "lv" => &["ēē", "ēm", "ēmm", "ehm", "eem"],
        "lt" => &["ėė", "ėm", "ėmm", "ehm", "eem"],
        // "öö" is the night in Estonian.
        "et" => &["ee", "eem", "ehm", "õõ", "ääm"],
        "hu" => &["öö", "ööm", "őő", "őőm", "ehm"],
        "is" => &["ehm", "uhm", "öhm", "umm"],
        "af" => &["uh", "uhh", "uhm", "ehm", "euh"],
        "sq" => &["ëë", "ëm", "ëmm", "ehm"],
        "az" => &["ıı", "ıım", "əə", "əəm", "ehm"],
        "fa" | "ur" => &["امم", "اممم"],
        "he" => &["אממ", "אהמ"],
        "mr" => &["हम्म", "उम्म"],
        "th" => &["เอ่อ"],
        _ => &[],
    }
}

/// "ummmm" and "umm" are the same sound.
fn shortened(k: &str) -> String {
    let mut out: Vec<char> = Vec::new();
    for c in k.chars() {
        if out.len() < 2 || out[out.len() - 2..] != [c, c] {
            out.push(c);
        }
    }
    out.into_iter().collect()
}

/// Whether the word at `at` is only a hesitation.
fn is_hesitation(tokens: &[String], at: usize, lang: &str) -> bool {
    let (token, k) = (&tokens[at], key(&tokens[at]));
    // "mm" is a unit, "mmm" is not.
    let hums = matches!(shortened(&k).as_str(), "hm" | "hmm") || (k.len() > 2 && k.chars().all(|c| c == 'm'));
    if !hums && !hesitation_sounds(lang).contains(&shortened(&k).as_str()) {
        return false;
    }
    // "ER" is a place, "right, eh?" a question to the listener, "¡Eh!" means "hey", "fill 'er up".
    let one_letter = k.chars().count() == 1;
    let word = core(token);
    if (!one_letter && word.chars().all(char::is_uppercase) && word != word.to_lowercase())
        || token.contains(['?', '!', '¡', '¿', '"', '“', '”', '„', '«', '»', '\'', '’', '(', ')'])
    {
        return false;
    }
    // A single letter is only a sound when a pause follows: "622 года н. э." is a date.
    let tail = trailing(token);
    if one_letter && !tail.starts_with([',', '…']) && !tail.starts_with("..") {
        return false;
    }
    // "у, э, я" lists letters, "я, э, думаю" does not.
    let is_letter = |i: usize| tokens.get(i).is_some_and(|t| key(t).chars().count() == 1);
    if one_letter && at > 0 && is_letter(at - 1) && is_letter(at + 1) {
        return false;
    }
    // "5 hm" is a length, "uh oh" and the Polish "eee tam" are expressions.
    let next = tokens.get(at + 1).map(|t| key(t)).unwrap_or_default();
    // French puts a space in front of the mark: "Hm ! Tu as raison !"
    if tokens.get(at + 1).is_some_and(|t| t.starts_with(['?', '!'])) {
        return false;
    }
    let after_number = at > 0 && key(&tokens[at - 1]).chars().last().is_some_and(char::is_numeric);
    if after_number && tail.is_empty() {
        return false;
    }
    !matches!(next.as_str(), "oh" | "huh" | "tam")
}

/// Small words that people say twice by accident, per language: first the ones that can go on their
/// own ("the the"), then the ones that only count inside a repeated phrase ("can you can you"),
/// because a correct sentence may double them: "das ist die, die die Tür öffnet", "nous nous
/// voyons", "ne ha vista una una volta", "that that". Checked against up to 400,000 correct sentences per language, so test new
/// words the same way. Languages without spaces have no list.
fn stutter_words(lang: &str) -> (&'static str, &'static str) {
    match lang {
        "en" => (
            "i the a an and of to we they he she my your our their or if because but i'm it's i'll we're let's",
            "in on at for with is are was it you can do that this not so will would could should have want think need am don't be go",
        ),
        "de" => (
            "ich und wir ist dass für im oder wenn aber mein meine",
            "ein eine der die das in den dem mit auf zu es sie er du bin habe hat kann wie was war von nicht",
        ),
        "fr" => (
            "je le les de et à il ils on tu du des mon ma pour dans mais c'est j'ai que",
            "un une la est ce en ne pas nous vous se qui elle sur avec au suis ai a",
        ),
        "es" => (
            "el los las y yo en con mi por lo al su pero de",
            "un una la que es a no te si le se me está para como",
        ),
        "it" => (
            "il lo gli i e di un io che non per con ho del della mio nel ma",
            "una la le in è si a da sono mi ti ci se al",
        ),
        "pt" => (
            "o os e de eu com em por mas na meu minha",
            "um uma a que é não se no para você te me ao do da está as",
        ),
        "nl" => (
            "ik de en te hij we wij of naar maar",
            "het een je is in dat van op zijn om aan voor met was niet heb ben",
        ),
        "sv" => ("jag och att vi hon han ett min", "det är i på en du som den inte kan har av för med till om"),
        "no" => ("jeg og at vi hun han et min", "det er i på en du som den ikke kan har av for med til om"),
        "da" => ("jeg og at vi hun han et min", "det er i på en du som den ikke kan har af for med til om"),
        "fi" => ("ja että minä mä mutta kun jos hän me tai", "on ei se ole oli niin sen olen sinä"),
        "pl" => ("i w z na do się ja że o po za ale od", "to nie jest jak co czy mi go jestem mam ten ta dla tak"),
        "cs" => ("a v na do že já ale pro z s o k za po když jsem", "se si to je by jak co mi"),
        "sk" => ("a v na do že ja ale pre z s o k za po keď aby som", "sa si to je nie by ako mi"),
        "hr" | "bs" => ("i u na se ja za od ali smo s o ako", "da sam je to ne si mi ti bi"),
        "sl" => ("in v na jaz ali ker z s", "je se da sem to ne bi si"),
        "sr" => (
            "и у на ја се али од за ако смо i u na ja se ali od za ako smo",
            "да сам је то не си ми ти би da sam je to ne si mi ti bi",
        ),
        "mk" => ("во на со јас за од по но тој таа дека", "да се не е ќе ми си ти му го и тоа"),
        "bg" => ("и в на с аз за от по но той тя че", "да се не е ще ми си ти му го това"),
        "ru" => ("я и в на с мы он у к по но для из от", "не что это ты вы она то так как мне за"),
        "uk" => ("я і в у на з ми він до по але для від та", "не що це ти ви вона то так як мені за"),
        "ro" => ("și în de că cu eu am un o pe pentru dar din să", "a nu este e se mai la ce sunt ca"),
        "el" => ("το ο η και να θα δεν από για στο στη στην ότι", "του την τον τη της μου σου είναι με σε που τι"),
        "tr" => ("ben ama çünkü eğer benim", "bir bu o ve da de"),
        "id" | "ms" => ("saya aku yang untuk dengan akan", "di itu ini tidak ke dan adalah dia"),
        "vi" => ("tôi và những đã đang là", "anh cô có không của cho"),
        "ar" => ("في على إلى هذا هذه أنا", "من ما لا كان هو هي و"),
        "hi" => ("मैं में के की का को से ने और कि", "है हैं यह वह हम आप नहीं"),
        "ko" => ("나는 저는 제가 내가 우리는 그리고", ""),
        "lv" => ("un es ka ar uz par no bet mēs man viņš viņa", "tas ir to tā jā kas lai vai nav"),
        "lt" => ("ir aš kad į su iš ant bet mes jis ji man", "tai yra ne kaip kas ar to"),
        "et" => ("ja ma et mina see aga kui me", "on ei ta kas siis mis oli"),
        "hu" => ("a és én mi egy de ha mert", "az hogy nem is van meg ez azt"),
        "is" => ("og ég að við hann hún en um með", "er það þetta ekki var sem til á í"),
        "af" => ("ek en in 'n van op hy sy maar", "ons die is dit nie vir het jy wat te om met"),
        "sq" => ("dhe unë në një me për por ne ai ajo", "se është të e i u do ka nuk që"),
        "az" => ("və mən ki biz amma üçün", "bir bu o da də"),
        "fa" => ("و من که ما", "در به از را است یک با برای این"),
        "ur" => ("کو سے نے کہ", "میں اور کے کی کا ہے ہیں یہ وہ"),
        "he" => ("אני את של על עם אנחנו", "הוא היא זה לא כי מה"),
        "mr" => ("मी आणि की आम्ही", ""),
        _ => ("", ""),
    }
}

/// Words after which a comma only marked the pause: "the, uh, invoice" becomes "the invoice".
const ENGLISH_JOINERS: &[&str] = &[
    "a", "an", "the", "and", "but", "or", "because", "so", "to", "of", "in", "on", "at", "for",
    "from", "with", "by", "about", "is", "are", "was", "were", "be", "been", "it's", "that's",
    "i", "you", "he", "she", "it", "we", "they", "that", "this", "my", "your", "our", "his",
    "her", "their", "will", "can", "could", "should", "would", "might", "must", "have", "has",
    "had", "do", "does", "if", "when", "as", "than", "said", "i'm", "we're", "you're", "they're",
    "not", "very", "really", "just", "please",
];

/// Words that keep the comma in front of them in languages that need one before a new clause.
const CLAUSE_OPENERS: &[&str] = &[
    "dass", "weil", "wenn", "ob", "aber", "sondern", "denn", "obwohl", "damit", "maar", "omdat",
    "pero", "mais", "ma", "mas", "że", "bo", "ale", "który", "która", "które", "že", "protože",
    "pretože", "ali", "jer", "что", "но", "потому", "который", "що", "але", "бо", "дека",
    "бидејќи", "кој", "која", "че", "защото", "който", "али", "јер", "hogy", "mert", "αλλά",
];

/// Hesitations in scripts without spaces, removed only when a pause mark follows.
fn unspaced_hesitations(lang: &str) -> &'static [&'static str] {
    match lang {
        "zh" | "yue" => &["嗯，", "嗯,", "呃，", "呃,", "嗯嗯，"],
        "ja" => &["えーと、", "ええと、", "えっと、", "えー、", "うーん、", "あの、", "あのー、"],
        _ => &[],
    }
}

const SENTENCE_END: [char; 3] = ['.', '!', '?'];

fn core(token: &str) -> &str {
    token.trim_matches(|c: char| !c.is_alphanumeric())
}

fn key(token: &str) -> String {
    core(token).to_lowercase().replace('’', "'")
}

fn trailing(token: &str) -> &str {
    let end = token
        .char_indices()
        .rev()
        .find(|(_, c)| c.is_alphanumeric())
        .map_or(0, |(i, c)| i + c.len_utf8());
    &token[end..]
}

fn ends_sentence(token: &str) -> bool {
    let tail = trailing(token);
    // "So..." is a pause, not the end of a sentence.
    tail.contains(SENTENCE_END) && !tail.contains("..") && !is_day_half(&key(token))
}

fn without_trailing_comma(token: &str) -> String {
    token.trim_end_matches(',').to_owned()
}

fn capitalized(token: &str) -> String {
    // "iPhone" keeps its own spelling.
    let first = token.split_whitespace().next().unwrap_or_default();
    if first.chars().any(char::is_uppercase) {
        return token.to_owned();
    }
    let mut out = String::with_capacity(token.len());
    let mut done = false;
    for c in token.chars() {
        if !done && c.is_alphabetic() {
            out.extend(c.to_uppercase());
            done = true;
        } else {
            done |= c.is_numeric();
            out.push(c);
        }
    }
    out
}

/// Clean up what only happens in speech. Works line by line and never adds a word.
#[must_use]
pub fn tidy_spoken_text(text: &str, language: &str) -> String {
    let lang = language.trim().to_ascii_lowercase();
    let lang = if lang.is_empty() { "en" } else { lang.as_str() };
    let text = without_fillers(text, lang);
    text.split('\n')
        .map(|line| {
            let mut tokens: Vec<String> = line.split_whitespace().map(str::to_owned).collect();
            tokens = drop_repeats(tokens, lang);
            tokens = resolve_corrections(tokens, lang);
            tokens.join(" ")
        })
        .collect::<Vec<_>>()
        .join("\n")
}

/// Removes the sound where a phrase starts, so that "へえー、" ("oh, really") stays whole.
fn without_unspaced(text: &str, sound: &str) -> String {
    let mut out = String::with_capacity(text.len());
    let mut rest = text;
    while let Some(at) = rest.find(sound) {
        out.push_str(&rest[..at]);
        if out.chars().last().is_some_and(char::is_alphanumeric) {
            out.push_str(sound);
        }
        rest = &rest[at + sound.len()..];
    }
    out.push_str(rest);
    out
}

/// Removes only the hesitation sounds, line by line.
#[must_use]
pub fn without_fillers(text: &str, language: &str) -> String {
    let lang = language.trim().to_ascii_lowercase();
    let lang = if lang.is_empty() { "en" } else { lang.as_str() };
    let mut text = text.to_owned();
    for sound in unspaced_hesitations(lang) {
        text = without_unspaced(&text, sound);
    }
    text.split('\n')
        .map(|line| {
            let tokens = line.split_whitespace().map(str::to_owned).collect();
            drop_hesitations(tokens, lang).join(" ")
        })
        .collect::<Vec<_>>()
        .join("\n")
}

fn drop_hesitations(tokens: Vec<String>, lang: &str) -> Vec<String> {
    let mut out: Vec<String> = Vec::with_capacity(tokens.len());
    let mut i = 0;
    let mut capitalize_next = false;
    while i < tokens.len() {
        let k = key(&tokens[i]);
        let is_sound = is_hesitation(&tokens, i, lang);
        // ", you know," and ", like," are pauses too, but only between commas.
        let aside = if lang == "en" && out.last().is_some_and(|p| p.ends_with(',')) {
            match k.as_str() {
                "like" if tokens[i].ends_with(',') => 1,
                "you" if !tokens[i].ends_with(',')
                    && tokens.get(i + 1).is_some_and(|n| key(n) == "know" && n.ends_with(',')) => 2,
                _ => 0,
            }
        } else {
            0
        };
        let skip = if is_sound { 1 } else { aside };
        if skip == 0 {
            let token = &tokens[i];
            out.push(if std::mem::take(&mut capitalize_next) {
                match token.strip_prefix('i') {
                    Some(rest) if lang == "tr" => format!("İ{rest}"),
                    _ => capitalized(token),
                }
            } else {
                token.clone()
            });
            i += 1;
            continue;
        }

        let tail = trailing(&tokens[i + skip - 1]).to_owned();
        i += skip;
        match out.last_mut() {
            Some(prev) if !ends_sentence(prev) => {
                if tail.contains(SENTENCE_END) && !tail.contains("..") {
                    // "It's fine, uh." ends the sentence at "fine".
                    let base = without_trailing_comma(prev);
                    *prev = base + &tail;
                } else {
                    let had_comma = prev.ends_with(',');
                    let joins = if lang == "en" {
                        ENGLISH_JOINERS.contains(&key(prev).as_str())
                    } else {
                        // "Die, äh, Rechnung" is one piece, "Ich liebe Tom, äh, ich meine" is not.
                        let next = tokens.get(i).map(|t| key(t)).unwrap_or_default();
                        !CLAUSE_OPENERS.contains(&next.as_str()) && is_small_word(&key(prev), lang)
                    };
                    if had_comma && joins && (tail.contains(',') || aside > 0) {
                        *prev = without_trailing_comma(prev);
                    } else if !had_comma && tail.contains(',') && !joins {
                        prev.push(',');
                    }
                }
            }
            // At the start of a sentence the next word takes the capital letter.
            _ => capitalize_next = true,
        }
    }
    // Nothing but hesitation: leave the text alone.
    if out.is_empty() { tokens } else { out }
}

fn is_small_word(k: &str, lang: &str) -> bool {
    let (alone, in_phrase) = stutter_words(lang);
    alone.split(' ').chain(in_phrase.split(' ')).any(|w| w == k)
}

/// Listed words that may follow themselves after a comma: "hier stehe ich, ich kann nicht anders".
fn fine_after_comma(lang: &str) -> &'static [&'static str] {
    match lang {
        "en" => &["but", "he", "she", "or"],
        "de" => &["ich", "wir", "aber", "ist"],
        "sv" => &["jag", "vi", "hon", "han"],
        "no" | "da" => &["jeg", "vi", "hun", "han"],
        "fi" => &["minä", "mä", "hän", "me", "mutta"],
        "pl" | "hr" => &["ja", "ale", "ali"],
        "cs" | "sk" => &["já", "ja", "ale"],
        "sl" => &["jaz", "ali"],
        "sr" => &["ја", "ja", "али", "ali"],
        "mk" => &["јас", "тој", "таа", "но"],
        "bg" => &["аз", "той", "тя", "но"],
        "ro" => &["eu", "dar"],
        "tr" => &["ben", "ama"],
        "id" | "ms" => &["saya", "aku"],
        "vi" => &["tôi"],
        "ar" => &["أنا"],
        "hi" => &["मैं"],
        "ko" => &["나는", "저는", "제가", "내가", "우리는"],
        "fr" => &["il", "ils", "on", "tu", "que"],
        "es" => &["yo", "pero", "mi"],
        "it" => &["io", "che", "ma"],
        "pt" => &["eu", "mas"],
        "nl" => &["ik", "hij", "we", "wij", "maar"],
        "ru" => &["я", "он", "мы"],
        "uk" => &["я", "він", "ми"],
        _ => &[],
    }
}

/// "The the invoice", "Can you can you call me" and "I want to, I want to change it".
fn drop_repeats(tokens: Vec<String>, lang: &str) -> Vec<String> {
    let (alone, in_phrase) = stutter_words(lang);
    if alone.is_empty() {
        return tokens;
    }
    let alone: HashSet<&str> = alone.split(' ').collect();
    let small: HashSet<&str> = in_phrase.split(' ').chain(alone.iter().copied()).collect();
    let keys: Vec<String> = tokens.iter().map(|t| key(t)).collect();
    let mut out: Vec<String> = Vec::with_capacity(tokens.len());
    let mut i = 0;
    'next: while i < tokens.len() {
        for n in (1..=3).rev() {
            let known = if n == 1 { &alone } else { &small };
            let mut end = i + n;
            while end + n <= tokens.len()
                && keys[i..i + n] == keys[end..end + n]
                && is_pause(&tokens[end - n..end], &keys[i..i + n], lang)
            {
                end += n;
            }
            // A stutter goes on afterwards. "Very good, very good." is meant that way.
            if end == i + n || end == tokens.len() || !trailing(&tokens[end - 1]).is_empty() {
                continue;
            }
            // "and (and also)" starts something new.
            if tokens[i + 1..end].iter().any(|t| t.starts_with(['(', '['])) {
                continue;
            }
            let varied = keys[i..i + n].iter().collect::<HashSet<_>>().len() == n;
            if !varied
                || !keys[i..i + n].iter().all(|k| known.contains(k.as_str()))
                || (n > 1 && !can_be_restarted(&keys[i..i + n], out.last(), lang))
                || is_meant_twice(&tokens, i, n, end, lang, out.last())
            {
                continue;
            }
            // The first time has the capital letter, the last time the right mark at its end.
            out.push(if n == 1 {
                without_trailing_comma(&tokens[i])
            } else {
                tokens[i].clone()
            });
            out.extend(tokens[end - n + 1..end].iter().cloned());
            i = end;
            continue 'next;
        }
        out.push(tokens[i].clone());
        i += 1;
    }
    out
}

/// People restart at the beginning ("Can you can you call"). In the middle of a sentence the same
/// words can follow each other: "Wist je dat je dat kon?", "eu acho que o que o Tom disse".
fn can_be_restarted(phrase: &[String], previous: Option<&String>, lang: &str) -> bool {
    if phrase.iter().any(|k| matches!(k.as_str(), "and" | "or")) {
        return false;
    }
    previous.is_none_or(|t| ends_sentence(t) || t.ends_with([',', ';', ':']))
        || (lang == "en" && phrase.last().is_some_and(|k| matches!(k.as_str(), "the" | "a" | "an" | "my" | "your" | "our")))
}

/// Whether nothing but a pause can follow these words, so that saying them again is a stutter.
fn is_pause(said: &[String], keys: &[String], lang: &str) -> bool {
    let (Some((last, before)), Some(last_key)) = (said.split_last(), keys.last()) else {
        return false;
    };
    if before.iter().any(|t| !trailing(t).is_empty()) {
        return false;
    }
    match trailing(last) {
        "" | "-" | "..." | "…" => true,
        // "Rich as he is, he is not happy" says two things, "I want to, I want to" does not.
        "," if before.is_empty() => !fine_after_comma(lang).contains(&last_key.as_str()),
        "," => lang == "en" && matches!(last_key.as_str(), "to" | "the" | "a" | "of" | "my" | "your" | "think" | "want"),
        _ => false,
    }
}

/// "van Van Gogh", "from A a B" and "œuvre de de Saussure" are not stutters.
fn is_meant_twice(
    tokens: &[String],
    at: usize,
    n: usize,
    end: usize,
    lang: &str,
    previous: Option<&String>,
) -> bool {
    let named = |t: &String| {
        starts_uppercase(t) && !(lang == "en" && matches!(key(t).as_str(), "i" | "i'm" | "i'll"))
    };
    let starts_sentence = previous.is_none_or(|t| ends_sentence(t));
    // "Harder than he used to to make ends meet."
    let two_verbs = n == 1
        && key(&tokens[at]) == "to"
        && previous.is_some_and(|t| matches!(key(t).as_str(), "used" | "had" | "gone"));
    if two_verbs {
        return true;
    }
    tokens[at + 1..end].iter().any(named)
        || (!starts_sentence && named(&tokens[at]))
        || (n == 1 && matches!(key(&tokens[at]).as_str(), "de" | "di") && named(&tokens[end]))
}

fn starts_uppercase(token: &str) -> bool {
    core(token).chars().next().is_some_and(char::is_uppercase)
}

fn is_day_half(k: &str) -> bool {
    matches!(k, "a.m" | "p.m" | "am" | "pm")
}

/// Kinds of words that replace each other in a self-correction.
#[derive(Clone, Copy, PartialEq, Eq)]
enum Kind {
    Weekday,
    Month,
    Day,
    Number,
    Side,
    Name,
}

fn kind_of(token: &str, lang: &str) -> Option<Kind> {
    let k = key(token);
    let has = |list: &[&str]| list.contains(&k.as_str());
    let (weekdays, days): (&[&str], &[&str]) = match lang {
        "en" => (
            &["monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"],
            &["today", "tomorrow", "yesterday", "tonight"],
        ),
        "de" => (
            &["montag", "dienstag", "mittwoch", "donnerstag", "freitag", "samstag", "sonntag"],
            &["heute", "morgen", "übermorgen", "gestern"],
        ),
        "es" => (
            &["lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo"],
            &["hoy", "ayer"],
        ),
        "fr" => (
            &["lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi", "dimanche"],
            &["aujourd'hui", "demain", "hier"],
        ),
        "it" => (
            &["lunedì", "martedì", "mercoledì", "giovedì", "venerdì", "sabato", "domenica"],
            &["oggi", "domani", "ieri"],
        ),
        "nl" => (
            &["maandag", "dinsdag", "woensdag", "donderdag", "vrijdag", "zaterdag", "zondag"],
            &["vandaag", "morgen", "overmorgen", "gisteren"],
        ),
        _ => (&[], &[]),
    };
    if has(weekdays) {
        return Some(Kind::Weekday);
    }
    if has(days) {
        return Some(Kind::Day);
    }
    if k.chars().next().is_some_and(char::is_numeric) {
        return Some(Kind::Number);
    }
    if lang != "en" {
        return None;
    }
    if number_word(&k).is_some() {
        Some(Kind::Number)
    } else if has(&[
        "january", "february", "march", "april", "may", "june", "july", "august", "september",
        "october", "november", "december",
    ]) && starts_uppercase(token)
    {
        Some(Kind::Month)
    } else if has(&["left", "right"]) {
        Some(Kind::Side)
    } else if starts_uppercase(token) && k != "i" && !k.starts_with("i'") {
        Some(Kind::Name)
    } else {
        None
    }
}

const CLAUSE_VERBS: &[&str] = &[
    "is", "isn't", "are", "was", "will", "won't", "would", "can", "can't", "works", "doesn't",
    "has", "looks", "sounds", "seems", "ist", "geht", "passt", "es", "est", "è", "va", "gaat",
];

/// Words that announce a correction, longest first, and whether they are clear on their own.
/// A plain "no" can also start a new thought, so it needs a pause on both sides.
fn correction_cues(lang: &str) -> &'static [(&'static [&'static str], bool)] {
    match lang {
        "en" => &[
            (&["actually", "no", "make", "that"], true),
            (&["no", "actually", "make", "that"], true),
            (&["actually", "make", "that"], true),
            (&["no", "make", "that"], true),
            (&["sorry", "i", "mean"], true),
            (&["no", "i", "mean"], true),
            (&["no", "wait", "no"], true),
            (&["make", "that"], true),
            (&["no", "wait"], true),
            (&["wait", "no"], true),
            (&["no", "sorry"], true),
            (&["sorry", "no"], true),
            (&["oh", "no"], false),
            (&["i", "mean"], true),
            (&["i", "meant"], true),
            (&["or", "rather"], true),
            (&["sorry"], false),
            (&["no"], false),
        ],
        "de" => &[
            (&["nein", "warte"], true),
            (&["ach", "nein"], true),
            (&["nein", "doch"], true),
            (&["ich", "meine"], true),
            (&["nein"], false),
            (&["sorry"], false),
        ],
        "es" => &[(&["no", "espera"], true), (&["perdón"], false), (&["digo"], false), (&["no"], false)],
        "fr" => &[(&["non", "attends"], true), (&["pardon"], false), (&["non"], false)],
        "it" => &[(&["no", "aspetta"], true), (&["scusa"], false), (&["no"], false)],
        "nl" => &[(&["nee", "wacht"], true), (&["sorry"], false), (&["nee"], false)],
        _ => &[],
    }
}

/// "On Thursday, no wait, Friday" becomes "On Friday". Only when both sides are the same kind of
/// word, so everything less obvious is left to the AI.
fn resolve_corrections(mut tokens: Vec<String>, lang: &str) -> Vec<String> {
    let cues = correction_cues(lang);
    let mut i = 1;
    while i < tokens.len() {
        match corrected_range(&tokens, i, cues, lang) {
            Some((wrong_start, right_start, right_end)) => {
                let first_capital = starts_uppercase(&tokens[wrong_start]);
                // The comma after the new word only closed the correction.
                let next = tokens.get(right_end).map(|t| key(t)).unwrap_or_default();
                let starts_clause = matches!(
                    next.as_str(),
                    "and" | "but" | "so" | "because" | "or" | "which" | "und" | "aber" | "y" | "et"
                );
                if !starts_clause && let Some(last) = tokens.get_mut(right_end - 1) {
                    *last = without_trailing_comma(last);
                }
                if wrong_start == 0 && first_capital {
                    tokens[right_start] = capitalized(&tokens[right_start]);
                }
                tokens.drain(wrong_start..right_start);
                i = wrong_start.max(1);
            }
            None => i += 1,
        }
    }
    tokens
}

/// If a correction is announced at `cue_at`: where the wrong part starts, and the range of the
/// part that replaces it.
fn corrected_range(
    tokens: &[String],
    cue_at: usize,
    cues: &[(&[&str], bool)],
    lang: &str,
) -> Option<(usize, usize, usize)> {
    let before = &tokens[cue_at - 1];
    if !before.ends_with([',', '…', '-']) {
        return None;
    }
    let (len, clear) = cues.iter().find_map(|(words, clear)| {
        let fits = words
            .iter()
            .enumerate()
            .all(|(n, w)| tokens.get(cue_at + n).is_some_and(|t| key(t) == *w));
        fits.then_some((words.len(), *clear))
    })?;
    if !clear && !tokens[cue_at + len - 1].ends_with([',', '…', '-']) {
        return None;
    }

    // The wrong part is one word, or a number with "p.m.".
    let mut wrong = cue_at - 1;
    let wrong_has_half = is_day_half(&key(&tokens[wrong])) && wrong > 0;
    if wrong_has_half {
        wrong -= 1;
    }
    let kind = kind_of(&tokens[wrong], lang)?;
    let previous = wrong.checked_sub(1).map(|n| &tokens[n]);
    let safe = match kind {
        // "Anna Smith, I mean Maria Jones" is more than one word on each side.
        Kind::Name => clear && previous.is_some_and(|p| !starts_uppercase(p)),
        // "He left, sorry, right after lunch" is not about directions.
        Kind::Side => previous.is_some_and(|p| {
            matches!(key(p).as_str(), "turn" | "the" | "go" | "to" | "on" | "keep")
        }),
        _ => true,
    };
    if !safe {
        return None;
    }
    // "Not on Monday, no, Tuesday" says two things.
    let negated = tokens[wrong.saturating_sub(4)..wrong]
        .iter()
        .rev()
        .take_while(|t| !ends_sentence(t))
        .any(|t| {
            let k = key(t);
            matches!(k.as_str(), "not" | "nicht" | "pas" | "niet") || k.ends_with("n't")
        });
    if negated {
        return None;
    }

    // The new part may repeat the words before it: "on Thursday, no, on Friday".
    let start = cue_at + len;
    for repeated in (0..=wrong.min(3)).rev() {
        let same = (0..repeated)
            .all(|n| tokens.get(start + n).is_some_and(|t| key(t) == key(&tokens[wrong - repeated + n])));
        let at = start + repeated;
        if !same || tokens.get(at).and_then(|t| kind_of(t, lang)) != Some(kind) {
            continue;
        }
        let has_half = tokens.get(at + 1).is_some_and(|t| is_day_half(&key(t)))
            && !tokens[at].ends_with(',');
        if key(&tokens[at]) == key(&tokens[wrong]) || (wrong_has_half && !has_half) {
            return None;
        }
        let end = at + 1 + usize::from(has_half);
        if !tokens[end - 1].ends_with(',') && let Some(next) = tokens.get(end) {
            // "Monday, sorry, Tuesday is full" starts a new sentence, and "twenty six" or
            // "Maria Jones" is longer than the one word that would be replaced.
            let next_kind = kind_of(next, lang);
            if CLAUSE_VERBS.contains(&key(next).as_str())
                || (matches!(kind, Kind::Number | Kind::Name) && next_kind == Some(kind))
            {
                return None;
            }
        }
        if kind == Kind::Number
            && repeated == 0
            && previous.is_some_and(|p| kind_of(p, lang) == Some(Kind::Number))
        {
            return None;
        }
        return Some((wrong, at, end));
    }
    None
}

fn number_word(k: &str) -> Option<u32> {
    const WORDS: [&str; 21] = [
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
        "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen",
        "nineteen", "twenty",
    ];
    const TENS: [&str; 7] = ["thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"];
    let find = |list: &[&str]| list.iter().position(|w| *w == k).map(|n| n as u32);
    find(&WORDS).or_else(|| find(&TENS).map(|n| (n + 3) * 10))
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    fn tidy(text: &str, lang: &str) -> String {
        tidy_spoken_text(text, lang)
    }

    #[test]
    fn hesitations_go_and_the_sentence_stays_whole() {
        for (said, expected) in [
            ("Um, can you send it?", "Can you send it?"),
            ("The, uh, invoice is open.", "The invoice is open."),
            ("The... um... invoice is open.", "The... invoice is open."),
            ("It's fine, uh.", "It's fine."),
            ("We could, you know, move it.", "We could move it."),
            ("Is it nice, eh?", "Is it nice, eh?"),
            ("Uh oh, it is gone.", "Uh oh, it is gone."),
            ("The screw is 5 mm long, ummmm, I think.", "The screw is 5 mm long, I think."),
            ("Fill 'er up.", "Fill 'er up."),
            ("To err is human.", "To err is human."),
            ("She works in the ER now.", "She works in the ER now."),
            ("Um.", "Um."),
        ] {
            assert_eq!(tidy(said, "en"), expected);
        }
        // The same letters are real words elsewhere.
        assert_eq!(tidy("Wir sehen uns um acht, er kommt.", "de"), "Wir sehen uns um acht, er kommt.");
        assert_eq!(tidy("Preciso de um carro.", "pt"), "Preciso de um carro.");
        assert_eq!(tidy("Ich glaube, äh, dass er kommt.", "de"), "Ich glaube, dass er kommt.");
        assert_eq!(tidy("Ich liebe Tom, ähh, ich meine Mary.", "de"), "Ich liebe Tom, ich meine Mary.");
        assert_eq!(tidy("Die, äh, Rechnung ist offen.", "de"), "Die Rechnung ist offen.");
        assert_eq!(tidy("嗯，我明天不能来。", "zh"), "我明天不能来。");
        assert_eq!(tidy("へえー、そうですか。", "ja"), "へえー、そうですか。");
        assert_eq!(tidy("¡Eh, mira!", "es"), "¡Eh, mira!");
        assert_eq!(tidy("Iıı, istersen gelirim.", "tr"), "İstersen gelirim.");
        assert_eq!(tidy("Это было в 622 году н. э.", "ru"), "Это было в 622 году н. э.");
    }

    #[test]
    fn stutters_go_and_emphasis_stays() {
        assert_eq!(tidy("Can you can you call me later?", "en"), "Can you call me later?");
        assert_eq!(tidy("I want to, I want to change it.", "en"), "I want to change it.");
        for kept in [
            "Very good, very good.",
            "We tried again and again and again.",
            "New York, New York is a song.",
            "She had had enough of it.",
            "Rich as he is, he is not happy.",
            "Maybe they will come, maybe they will not.",
            "Every person who is alone is alone.",
            "The road from A a B is long.",
            "Take a boda boda to the station.",
            "He works harder than he used to to make ends meet.",
        ] {
            assert_eq!(tidy(kept, "en"), kept);
        }
        assert_eq!(tidy("I, I think the the the plan is fine.", "en"), "I think the plan is fine.");
        // Doubled in correct sentences, so they stay.
        for (kept, lang) in [
            ("Die Gebäude, die die Skyline ausmachen.", "de"),
            ("Nous nous voyons demain.", "fr"),
            ("Hm ! Tu as raison !", "fr"),
            ("Was das ist, ist mir egal.", "de"),
            ("L'œuvre de de Saussure est connue.", "fr"),
            ("Weet je of je je sleutels hebt?", "nl"),
            ("Wist je dat je dat kon doen?", "nl"),
            ("Eu acho que o que o Tom disse foi estúpido.", "pt"),
            ("Ne ha vista una una volta.", "it"),
            ("Det tror jeg, jeg ville nyde.", "da"),
            ("Η μητέρα μου μου έστειλε δώρο.", "el"),
            ("Sık sık buraya gelirim.", "tr"),
            ("El tren para para que suban.", "es"),
        ] {
            assert_eq!(tidy(kept, lang), kept);
        }
        for (said, lang, expected) in [
            ("Ich ich habe es gesehen.", "de", "Ich habe es gesehen."),
            ("Je je ne sais pas.", "fr", "Je ne sais pas."),
            ("Я я думаю, что да.", "ru", "Я думаю, что да."),
            ("मैं मैं कल आऊँगा।", "hi", "मैं कल आऊँगा।"),
        ] {
            assert_eq!(tidy(said, lang), expected);
        }
    }

    /// Hesitation, a doubled word and an interrupted sentence in every language of the app.
    #[test]
    fn spoken_text_is_tidied_in_every_language() {
        for (lang, said, expected) in [
            ("en", "Um, I think we should move the meeting.", "I think we should move the meeting."),
            ("en", "I I need the the report by Friday.", "I need the report by Friday."),
            ("en", "The, uh, invoice is still open.", "The invoice is still open."),
            ("de", "Ähm, ich glaube, wir sollten den Termin verschieben.", "Ich glaube, wir sollten den Termin verschieben."),
            ("de", "Ich ich brauche den Bericht bis Freitag.", "Ich brauche den Bericht bis Freitag."),
            ("de", "Die, äh, Rechnung ist noch offen.", "Die Rechnung ist noch offen."),
            ("fr", "Euh, je pense qu'on devrait déplacer la réunion.", "Je pense qu'on devrait déplacer la réunion."),
            ("fr", "Je je dois finir le le rapport avant vendredi.", "Je dois finir le rapport avant vendredi."),
            ("fr", "La, euh, facture est encore ouverte.", "La facture est encore ouverte."),
            ("es", "Eh, creo que deberíamos mover la reunión.", "Creo que deberíamos mover la reunión."),
            ("es", "Necesito el el informe para el viernes.", "Necesito el informe para el viernes."),
            ("es", "La, eh, factura sigue abierta.", "La factura sigue abierta."),
            ("it", "Ehm, penso che dovremmo spostare la riunione.", "Penso che dovremmo spostare la riunione."),
            ("it", "Io io devo finire il il rapporto entro venerdì.", "Io devo finire il rapporto entro venerdì."),
            ("it", "La, ehm, fattura è ancora aperta.", "La fattura è ancora aperta."),
            ("pt", "Hum, acho que devíamos mudar a reunião.", "Acho que devíamos mudar a reunião."),
            ("pt", "Eu eu preciso do relatório até sexta.", "Eu preciso do relatório até sexta."),
            ("pt", "A, hum, fatura ainda está aberta.", "A fatura ainda está aberta."),
            ("nl", "Uh, ik denk dat we de vergadering moeten verplaatsen.", "Ik denk dat we de vergadering moeten verplaatsen."),
            ("nl", "Ik ik heb het rapport vrijdag nodig.", "Ik heb het rapport vrijdag nodig."),
            ("nl", "De, eh, factuur staat nog open.", "De factuur staat nog open."),
            ("sv", "Eh, jag tror att vi borde flytta mötet.", "Jag tror att vi borde flytta mötet."),
            ("sv", "Jag jag behöver rapporten på fredag.", "Jag behöver rapporten på fredag."),
            ("sv", "Den, öh, fakturan är fortfarande öppen.", "Den fakturan är fortfarande öppen."),
            ("no", "Eh, jeg tror vi bør flytte møtet.", "Jeg tror vi bør flytte møtet."),
            ("no", "Jeg jeg trenger rapporten på fredag.", "Jeg trenger rapporten på fredag."),
            ("no", "Den, øh, fakturaen er fortsatt åpen.", "Den fakturaen er fortsatt åpen."),
            ("da", "Øh, jeg tror, vi bør flytte mødet.", "Jeg tror, vi bør flytte mødet."),
            ("da", "Jeg jeg skal bruge rapporten på fredag.", "Jeg skal bruge rapporten på fredag."),
            ("da", "Den, øhm, faktura er stadig åben.", "Den faktura er stadig åben."),
            ("fi", "Öö, minusta meidän pitäisi siirtää kokous.", "Minusta meidän pitäisi siirtää kokous."),
            ("fi", "Minä minä tarvitsen raportin perjantaiksi.", "Minä tarvitsen raportin perjantaiksi."),
            ("fi", "Se, öö, lasku on vielä auki.", "Se lasku on vielä auki."),
            ("pl", "Yyy, myślę, że powinniśmy przesunąć spotkanie.", "Myślę, że powinniśmy przesunąć spotkanie."),
            ("pl", "Potrzebuję raportu do do piątku.", "Potrzebuję raportu do piątku."),
            ("pl", "Ta, eee, faktura jest nadal otwarta.", "Ta faktura jest nadal otwarta."),
            ("cs", "Ehm, myslím, že bychom měli posunout schůzku.", "Myslím, že bychom měli posunout schůzku."),
            ("cs", "Já já potřebuji zprávu do do pátku.", "Já potřebuji zprávu do pátku."),
            ("cs", "To, ehm, je pořád otevřené.", "To je pořád otevřené."),
            ("sk", "Ehm, myslím, že by sme mali posunúť stretnutie.", "Myslím, že by sme mali posunúť stretnutie."),
            ("sk", "Ja ja potrebujem správu do do piatku.", "Ja potrebujem správu do piatku."),
            ("sk", "To, eee, je stále otvorené.", "To je stále otvorené."),
            ("hr", "Ehm, mislim da bismo trebali pomaknuti sastanak.", "Mislim da bismo trebali pomaknuti sastanak."),
            ("hr", "Ja ja trebam izvještaj do petka.", "Ja trebam izvještaj do petka."),
            ("hr", "To, ehm, je još uvijek otvoreno.", "To je još uvijek otvoreno."),
            ("sl", "Ehm, mislim, da bi morali prestaviti sestanek.", "Mislim, da bi morali prestaviti sestanek."),
            ("sl", "Jaz jaz potrebujem poročilo do petka.", "Jaz potrebujem poročilo do petka."),
            ("sl", "To, ehm, je še vedno odprto.", "To je še vedno odprto."),
            ("sr", "Ehm, mislim da treba da pomerimo sastanak.", "Mislim da treba da pomerimo sastanak."),
            ("sr", "Ja ja trebam izveštaj do petka.", "Ja trebam izveštaj do petka."),
            ("sr", "То, ъм, је још увек отворено.", "То је још увек отворено."),
            ("mk", "Ъм, мислам дека треба да го поместиме состанокот.", "Мислам дека треба да го поместиме состанокот."),
            ("mk", "Јас јас го барам извештајот до петок.", "Јас го барам извештајот до петок."),
            ("mk", "Тоа, ъм, е сè уште отворено.", "Тоа е сè уште отворено."),
            ("bg", "Ъъъ, мисля, че трябва да преместим срещата.", "Мисля, че трябва да преместим срещата."),
            ("bg", "Аз аз имам нужда от отчета до петък.", "Аз имам нужда от отчета до петък."),
            ("bg", "Това, ъм, още е отворено.", "Това още е отворено."),
            ("ru", "Эм, я думаю, нам стоит перенести встречу.", "Я думаю, нам стоит перенести встречу."),
            ("ru", "Я я пришлю отчёт в в пятницу.", "Я пришлю отчёт в пятницу."),
            ("ru", "Это, э-э, ещё не оплачено.", "Это ещё не оплачено."),
            ("uk", "Ем, я думаю, нам варто перенести зустріч.", "Я думаю, нам варто перенести зустріч."),
            ("uk", "Я я надішлю звіт у у п'ятницю.", "Я надішлю звіт у п'ятницю."),
            ("uk", "Це, е-е, ще не оплачено.", "Це ще не оплачено."),
            ("ro", "Ăăă, cred că ar trebui să mutăm ședința.", "Cred că ar trebui să mutăm ședința."),
            ("ro", "Eu eu am nevoie de de raport vineri.", "Eu am nevoie de raport vineri."),
            ("ro", "Este, ăă, încă deschisă.", "Este încă deschisă."),
            ("el", "Εεε, νομίζω ότι πρέπει να μεταφέρουμε τη συνάντηση.", "Νομίζω ότι πρέπει να μεταφέρουμε τη συνάντηση."),
            ("el", "Θέλω το το έγγραφο την Παρασκευή.", "Θέλω το έγγραφο την Παρασκευή."),
            ("el", "Είναι, εεε, ακόμα ανοιχτό.", "Είναι ακόμα ανοιχτό."),
            ("tr", "Iıı, bence toplantıyı ertelemeliyiz.", "Bence toplantıyı ertelemeliyiz."),
            ("tr", "Ben ben raporu cumaya kadar istiyorum.", "Ben raporu cumaya kadar istiyorum."),
            ("tr", "Bu, ııı, fatura hâlâ açık.", "Bu fatura hâlâ açık."),
            ("id", "Hmm, saya pikir kita harus memindahkan rapat.", "Saya pikir kita harus memindahkan rapat."),
            ("id", "Saya saya butuh laporan untuk untuk hari Jumat.", "Saya butuh laporan untuk hari Jumat."),
            ("ms", "Hmm, saya rasa kita perlu ubah mesyuarat.", "Saya rasa kita perlu ubah mesyuarat."),
            ("ms", "Saya saya perlu laporan itu pada hari Jumaat.", "Saya perlu laporan itu pada hari Jumaat."),
            ("vi", "Ờm, tôi nghĩ chúng ta nên dời cuộc họp.", "Tôi nghĩ chúng ta nên dời cuộc họp."),
            ("vi", "Tôi tôi cần báo cáo trước thứ Sáu.", "Tôi cần báo cáo trước thứ Sáu."),
            ("ar", "اممم، أعتقد أننا يجب أن نؤجل الاجتماع.", "أعتقد أننا يجب أن نؤجل الاجتماع."),
            ("ar", "أنا أنا أحتاج التقرير يوم الجمعة.", "أنا أحتاج التقرير يوم الجمعة."),
            ("hi", "हम्म, मुझे लगता है कि हमें बैठक बदलनी चाहिए।", "मुझे लगता है कि हमें बैठक बदलनी चाहिए।"),
            ("hi", "मैं मैं रिपोर्ट शुक्रवार को भेजूँगा।", "मैं रिपोर्ट शुक्रवार को भेजूँगा।"),
            ("ko", "음, 회의를 옮겨야 할 것 같아요.", "회의를 옮겨야 할 것 같아요."),
            ("ko", "저는 저는 금요일까지 보고서가 필요해요.", "저는 금요일까지 보고서가 필요해요."),
            ("lv", "Ēēē, manuprāt, mums jāpārceļ sapulce.", "Manuprāt, mums jāpārceļ sapulce."),
            ("lv", "Es es gribu atskaiti līdz piektdienai.", "Es gribu atskaiti līdz piektdienai."),
            ("lt", "Ėėė, manau, kad turėtume perkelti susitikimą.", "Manau, kad turėtume perkelti susitikimą."),
            ("lt", "Aš aš noriu ataskaitos iki penktadienio.", "Aš noriu ataskaitos iki penktadienio."),
            ("et", "Eee, ma arvan, et peaksime koosoleku edasi lükkama.", "Ma arvan, et peaksime koosoleku edasi lükkama."),
            ("et", "Ma ma vajan aruannet reedeks.", "Ma vajan aruannet reedeks."),
            ("hu", "Ööö, szerintem el kellene halasztanunk a megbeszélést.", "Szerintem el kellene halasztanunk a megbeszélést."),
            ("hu", "A a jelentés péntekre kell.", "A jelentés péntekre kell."),
            ("is", "Uhm, ég held að við ættum að færa fundinn.", "Ég held að við ættum að færa fundinn."),
            ("is", "Ég ég þarf skýrsluna á föstudaginn.", "Ég þarf skýrsluna á föstudaginn."),
            ("af", "Uhm, ek dink ons moet die vergadering skuif.", "Ek dink ons moet die vergadering skuif."),
            ("af", "Ek ek het die verslag Vrydag nodig.", "Ek het die verslag Vrydag nodig."),
            ("sq", "Ëëë, mendoj se duhet ta shtyjmë takimin.", "Mendoj se duhet ta shtyjmë takimin."),
            ("sq", "Unë unë e dua raportin të premten.", "Unë e dua raportin të premten."),
            ("bs", "Ehm, mislim da trebamo pomjeriti sastanak.", "Mislim da trebamo pomjeriti sastanak."),
            ("bs", "Ja ja trebam izvještaj do petka.", "Ja trebam izvještaj do petka."),
            ("az", "Əəə, məncə görüşü təxirə salmalıyıq.", "Məncə görüşü təxirə salmalıyıq."),
            ("az", "Mən mən hesabatı cüməyə kimi istəyirəm.", "Mən hesabatı cüməyə kimi istəyirəm."),
            ("fa", "اممم، فکر می‌کنم باید جلسه را عقب بیندازیم.", "فکر می‌کنم باید جلسه را عقب بیندازیم."),
            ("fa", "من من گزارش را تا جمعه لازم دارم.", "من گزارش را تا جمعه لازم دارم."),
            ("ur", "اممم، میرا خیال ہے کہ ہمیں انتظار کرنا چاہیے۔", "میرا خیال ہے کہ ہمیں انتظار کرنا چاہیے۔"),
            ("ur", "اس نے نے رپورٹ بھیجی۔", "اس نے رپورٹ بھیجی۔"),
            ("he", "אממ, אני חושב שכדאי לדחות את הפגישה.", "אני חושב שכדאי לדחות את הפגישה."),
            ("he", "אני אני צריך את הדוח עד יום שישי.", "אני צריך את הדוח עד יום שישי."),
            ("mr", "हम्म, मला वाटते आपण बैठक पुढे ढकलावी.", "मला वाटते आपण बैठक पुढे ढकलावी."),
            ("mr", "मी मी अहवाल शुक्रवारी पाठवीन.", "मी अहवाल शुक्रवारी पाठवीन."),
            ("th", "เอ่อ ผมคิดว่าเราควรเลื่อนประชุม", "ผมคิดว่าเราควรเลื่อนประชุม"),
            ("ja", "えーと、会議を移動した方がいいと思います。", "会議を移動した方がいいと思います。"),
            ("ja", "あの、報告書は金曜日までに必要です。", "報告書は金曜日までに必要です。"),
            ("zh", "嗯，我觉得我们应该改一下会议时间。", "我觉得我们应该改一下会议时间。"),
            ("zh", "呃，报告星期五之前要。", "报告星期五之前要。"),
        ] {
            assert_eq!(tidy(said, lang), expected, "{lang}");
        }
    }

    /// The same sentences as in Android's `SpokenCleanupTest`, so both apps protect them.
    #[test]
    fn correct_sentences_stay_as_they_are() {
        let sentences = [
            ("pt", "Um amigo tem um carro."),
            ("nl", "Er is er nog een."),
            ("de", "Er kommt wie eh und je."),
            ("pt", "Moro em Lisboa."),
            ("bg", "Това е добре."),
            ("fi", "Harrastan mm. tähtitiedettä."),
            ("en", "The screw is 5 mm long."),
            ("ru", "Давление 702 мм."),
            ("en", "They took him to the ER."),
            ("en", "Uh-huh, that works."),
            ("ru", "Он родился в 100 году до н.э. в Риме."),
            ("ru", "Гласные: у, э, я."),
            ("ru", "Это буква э в слове."),
            ("de", "Die Leute, die die Regeln kennen."),
            ("de", "Hier stehe ich, ich kann nicht anders."),
            ("fr", "Nous nous levons, vous vous levez."),
            ("nl", "Als je je best doet."),
            ("nl", "Een schilderij van Van Gogh."),
            ("cs", "Pojď se se mnou projít."),
            ("cs", "Jaký je rozdíl mezi A a B?"),
            ("hr", "Sretan sam kad sam sam."),
            ("en", "That was it was very very good."),
            ("it", "Ne ha vista una una volta."),
            ("pt", "Você tem um um pouco maior?"),
            ("fr", "J'en ai vu une une fois."),
            ("de", "Ein ein Jahr altes Kind."),
            ("pl", "Eee tam! To nieważne."),
            ("es", "El tren para para que suban."),
            ("pt", "Li a obra de de Saussure."),
            ("en", "Hmm?"),
            ("af", "Alles wat ons, ons kan indink is werklik."),
            ("he", "הוא הוא זה שהציע זאת."),
            ("fa", "پس از از دست دادن همسرش غمگین بود."),
            ("ur", "اصل میں میں استاد ہوں۔"),
            ("az", "O, qəbzləri və (və ya) sənədləri göndərdi."),
            ("et", "Öö on pikk."),
        ];
        let changed: Vec<_> = sentences
            .into_iter()
            .map(|(lang, text)| (lang, text, tidy_spoken_text(text, lang)))
            .filter(|(_, text, tidied)| text != tidied)
            .collect();
        assert!(changed.is_empty(), "{changed:#?}");
        assert_eq!(tidy_spoken_text("Мы, э, думаем.", "ru"), "Мы думаем.");
    }

    #[test]
    fn only_obvious_self_corrections_are_resolved() {
        for (said, expected) in [
            ("On Thursday, no wait, Friday at ten.", "On Friday at ten."),
            ("On Thursday, no, on Friday at ten.", "On Friday at ten."),
            ("Twenty five, no, twenty six chairs.", "Twenty six chairs."),
            ("Book it for 2 p.m., actually make that 3 p.m.?", "Book it for 3 p.m.?"),
            ("Give it to Anna, I mean Maria, please.", "Give it to Maria please."),
            // The example shown in the first setup (`onboarding_demo.slint`) must stay true.
            (
                "Um, I think we should, uh, move the the meeting to Monday, no, Friday.",
                "I think we should move the meeting to Friday.",
            ),
        ] {
            assert_eq!(tidy(said, "en"), expected);
        }
        for kept in [
            "I can do Monday, sorry, Tuesday is full.",
            "Ask Anna Smith, I mean Maria Jones.",
            "He left, sorry, right after lunch.",
            "Twenty five, no, thirty chairs.",
            "I said no, Friday is fine.",
            "There was no, and I repeat no, reason to wait.",
            "Not on Monday, no, Tuesday.",
        ] {
            assert_eq!(tidy(kept, "en"), kept);
        }
        assert_eq!(tidy("Morgen, nein, übermorgen.", "de"), "Übermorgen.");
    }

    /// Correct sentences must come out as they went in. Not part of the normal run: put one text file
    /// per language (`hu.txt`, one sentence per line, for example from Tatoeba) into a folder and name
    /// it in `EQHO_SENTENCES`. Read what is printed before new words go into the lists above.
    #[test]
    #[ignore = "needs a folder with sentences"]
    fn correct_sentences_from_files_stay_as_they_are() {
        let dir = std::env::var("EQHO_SENTENCES").expect("EQHO_SENTENCES names the folder");
        for file in std::fs::read_dir(dir).unwrap().flatten() {
            let lang = file.path().file_stem().unwrap().to_string_lossy().into_owned();
            let text = std::fs::read_to_string(file.path()).unwrap();
            let changed: Vec<_> = text
                .lines()
                .map(|l| l.split_whitespace().collect::<Vec<_>>().join(" "))
                .filter_map(|l| Some((tidy_spoken_text(&l, &lang), l)).filter(|(t, l)| t != l))
                .collect();
            println!("{lang}: {} of {} changed", changed.len(), text.lines().count());
            for (tidied, line) in changed.iter().take(12) {
                println!("    {line}\n -> {tidied}");
            }
        }
    }
}
