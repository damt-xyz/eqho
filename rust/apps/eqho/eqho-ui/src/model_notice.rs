//! The one message after an update that put another model on a card the user has, or that removed
//! the language they dictate in.
//!
//! Nothing has to be listed by hand for an update: the settings keep the model every owned card
//! had, and [`model_notice`] compares it with the model the card has now. A removed language only
//! has to be moved to [`eqho_core::settings::RETIRED_LANGUAGES`].

use eqho_core::modelpick::HardwareSpecs;
use eqho_core::settings::{Settings, retired_language_name, supported_language_name};

use crate::language_tab::{
    DesktopQualityOption, DictationQuality, chosen_speech_option, join_language_names,
    quality_options_for_language_and_hardware, save_implied_speech_cards,
};
use crate::viewmodel::{effective_uses_gpu, model_size_label};

/// What the main button does.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ModelNoticeAction {
    /// Open the Language page and start this download there.
    Download(&'static str),
    /// Open the Language page.
    ShowLanguagePage,
    /// Only close the message.
    Close,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ModelNotice {
    pub heading: String,
    pub body: String,
    pub primary: String,
    /// Empty when one button is enough.
    pub secondary: String,
    pub action: ModelNoticeAction,
}

/// A card that has another model than the last time.
struct CardChange<'a> {
    lang: String,
    language_name: &'static str,
    quality: DictationQuality,
    old_model: &'a str,
    now: DesktopQualityOption,
}

/// The two kinds of hardware can have different models on the same card. Each gets its own entry,
/// so turning the graphics card off in the settings never looks like an update.
fn record_key(row_id: &str, use_gpu: bool) -> String {
    format!("{row_id}|{}", if use_gpu { "gpu" } else { "cpu" })
}

/// Keep in mind which model the card `row_id` has now.
pub(crate) fn remember_card_model(s: &mut Settings, row_id: &str, model_key: &str, use_gpu: bool) {
    s.card_models.insert(record_key(row_id, use_gpu), model_key.to_owned());
}

/// Save a card the user has now, together with its model.
pub fn own_speech_card(s: &mut Settings, row_id: String, model_key: &str, use_gpu: bool) {
    remember_card_model(s, &row_id, model_key, use_gpu);
    if !s.downloaded_cards.contains(&row_id) {
        s.downloaded_cards.push(row_id);
    }
}

pub(crate) fn forget_card_model(s: &mut Settings, row_id: &str) {
    for use_gpu in [true, false] {
        s.card_models.remove(&record_key(&row_id.to_ascii_lowercase(), use_gpu));
    }
}

fn parse_card(row_id: &str) -> Option<(String, &'static str, DictationQuality)> {
    let (lang, quality) = row_id.split_once('|')?;
    let lang = lang.trim().to_ascii_lowercase();
    let name = supported_language_name(&lang)?;
    Some((lang, name, DictationQuality::parse(quality)?))
}

fn changed_cards(s: &Settings, use_gpu: bool) -> Vec<CardChange<'_>> {
    let mut changes = Vec::new();
    for row_id in &s.downloaded_cards {
        let Some((lang, language_name, quality)) = parse_card(row_id) else {
            continue;
        };
        let Some(old_model) = s.card_models.get(&record_key(row_id, use_gpu)) else {
            continue;
        };
        let options = quality_options_for_language_and_hardware(&lang, use_gpu);
        // The same model, or it only moved to the language's other card: nothing is lost.
        if options.iter().any(|o| o.model_key == old_model) {
            continue;
        }
        let same_card = options.iter().find(|o| o.quality == quality);
        if let Some(now) = same_card.or_else(|| options.first()).copied() {
            changes.push(CardChange { lang, language_name, quality, old_model, now });
        }
    }
    changes
}

/// The changed card the user dictates with, if there is one.
fn change_in_use<'a, 'b>(
    s: &Settings,
    changes: &'b [CardChange<'a>],
    specs: HardwareSpecs,
    use_gpu: bool,
) -> Option<&'b CardChange<'a>> {
    let chosen =
        chosen_speech_option(&s.language, &s.dictation_quality, &s.model_size, specs, use_gpu);
    let mine = || changes.iter().filter(|c| c.lang == s.language);
    mine()
        .find(|c| c.old_model == s.model_size)
        .or_else(|| mine().find(|c| chosen.is_some_and(|o| o.quality == c.now.quality)))
}

/// Once at start: compare with the last time, before the message is shown.
///
/// A new model that is already on disk is used right away. Without any change every card's model is
/// saved for the next update.
pub fn check_models_after_update(s: &mut Settings, cached_keys: &[&str], specs: HardwareSpecs) {
    let use_gpu = effective_uses_gpu(&s.engine_backend, specs);
    let changes = changed_cards(s, use_gpu);
    let new_model = change_in_use(s, &changes, specs, use_gpu).map(|c| c.now.model_key);
    let nothing_changed = changes.is_empty();
    if let Some(key) = new_model
        && cached_keys.contains(&key)
    {
        s.model_size = key.to_owned();
    }
    if nothing_changed {
        remember_all(s, cached_keys, use_gpu);
    }
}

fn remember_all(s: &mut Settings, cached_keys: &[&str], use_gpu: bool) {
    save_implied_speech_cards(s, cached_keys, use_gpu);
    for row_id in s.downloaded_cards.clone() {
        let Some((lang, _, quality)) = parse_card(&row_id) else {
            continue;
        };
        let now = quality_options_for_language_and_hardware(&lang, use_gpu)
            .into_iter()
            .find(|o| o.quality == quality);
        match now {
            Some(opt) => remember_card_model(s, &row_id, opt.model_key, use_gpu),
            None => forget_card_model(s, &row_id),
        }
    }
}

/// The user has seen the message, so it does not come back.
pub fn acknowledge_model_notice(s: &mut Settings, cached_keys: &[&str], specs: HardwareSpecs) {
    if s.removed_language.is_empty() {
        remember_all(s, cached_keys, effective_uses_gpu(&s.engine_backend, specs));
    } else {
        // Changed models are a message of their own, on the next start.
        s.removed_language.clear();
    }
}

/// The message to show, or `None` when the last update changed nothing the user has.
#[must_use]
pub fn model_notice(
    s: &Settings,
    cached_keys: &[&str],
    specs: HardwareSpecs,
) -> Option<ModelNotice> {
    if let Some(name) = retired_language_name(&s.removed_language) {
        let current = supported_language_name(&s.language).unwrap_or("English");
        return Some(ModelNotice {
            heading: format!("{name} is no longer available"),
            body: format!(
                "It does not reach Eqho's accuracy standard yet. Dictation is set to {current} now."
            ),
            primary: "Choose a language".to_owned(),
            secondary: format!("Keep {current}"),
            action: ModelNoticeAction::ShowLanguagePage,
        });
    }

    let use_gpu = effective_uses_gpu(&s.engine_backend, specs);
    let changes = changed_cards(s, use_gpu);
    let in_use = change_in_use(s, &changes, specs, use_gpu);
    let mut others: Vec<&str> = Vec::new();
    for change in &changes {
        if in_use.is_none_or(|c| c.lang != change.lang) && !others.contains(&change.language_name) {
            others.push(change.language_name);
        }
    }

    let Some(change) = in_use else {
        if others.is_empty() {
            return None;
        }
        let missing = changes.iter().any(|c| !cached_keys.contains(&c.now.model_key));
        let one = others.len() == 1;
        let names = join_language_names(&others);
        return Some(ModelNotice {
            heading: format!("Different {} for {names}", if one { "model" } else { "models" }),
            body: if missing {
                "This update replaced what you had. The Language page shows what to download."
            } else {
                "This update replaced what you had. There is nothing to download."
            }
            .to_owned(),
            primary: if missing { "Show me" } else { "OK" }.to_owned(),
            secondary: if missing { "Later" } else { "" }.to_owned(),
            action: if missing {
                ModelNoticeAction::ShowLanguagePage
            } else {
                ModelNoticeAction::Close
            },
        });
    };

    let language = change.language_name;
    let title = change.now.title();
    let ready = cached_keys.contains(&change.now.model_key);
    let old_works = s.model_size == change.old_model && cached_keys.contains(&change.old_model);
    let heading = if change.now.quality == change.quality {
        format!("Different {title} model for {language}")
    } else {
        format!("{language} only has a {title} model now")
    };
    let mut body = if ready {
        "This update replaced your old one. The new one is already on this PC."
    } else if old_works {
        "This update replaced your old one. It keeps working until you download the new one."
    } else {
        "This update replaced your old one. Download the new one to keep dictating."
    }
    .to_owned();
    if !others.is_empty() {
        body.push_str(&format!(" {} changed too.", join_language_names(&others)));
    }
    Some(if ready {
        ModelNotice {
            heading,
            body,
            primary: "OK".to_owned(),
            secondary: String::new(),
            action: ModelNoticeAction::Close,
        }
    } else {
        ModelNotice {
            heading,
            body,
            primary: format!("Download ({})", model_size_label(change.now.size_mb)),
            secondary: "Later".to_owned(),
            action: ModelNoticeAction::Download(change.now.model_key),
        }
    })
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;
    use crate::language_tab::{switch_speech_language, switch_speech_quality};

    const SPECS: HardwareSpecs = HardwareSpecs {
        gpu_vram_mb: 0,
        cpu_threads: 8,
        cpu_fast_simd: true,
        available_ram_mb: Some(8_000),
        total_ram_mb: Some(16_000),
    };

    fn light(lang: &str) -> &'static str {
        quality_options_for_language_and_hardware(lang, false)[0].model_key
    }

    /// Someone who dictates German with Light, on a version that had `old` on that card.
    fn german_with(old: &str) -> Settings {
        let mut s = Settings {
            language: "de".to_owned(),
            dictation_quality: "light".to_owned(),
            model_size: old.to_owned(),
            ..Settings::default()
        };
        own_speech_card(&mut s, "de|light".to_owned(), old, false);
        s
    }

    #[test]
    fn a_replaced_model_is_announced_once_with_its_download() {
        let mut s = german_with("small-q5");
        let cached = ["small-q5"];
        check_models_after_update(&mut s, &cached, SPECS);
        assert_eq!(s.model_size, "small-q5", "the old model stays in use until the new one is there");
        let n = model_notice(&s, &cached, SPECS).unwrap();
        assert_eq!(n.heading, "Different Light model for German");
        assert!(n.body.contains("keeps working until"), "{}", n.body);
        assert_eq!(n.action, ModelNoticeAction::Download(light("de")));
        let size = quality_options_for_language_and_hardware("de", false)[0].size_mb;
        assert_eq!(n.primary, format!("Download ({})", model_size_label(size)));
        assert_eq!(n.secondary, "Later");

        acknowledge_model_notice(&mut s, &cached, SPECS);
        assert_eq!(model_notice(&s, &cached, SPECS), None);
        // The next start does not bring it back, and the old model still dictates.
        check_models_after_update(&mut s, &cached, SPECS);
        assert_eq!(model_notice(&s, &cached, SPECS), None);
        assert_eq!(s.model_size, "small-q5");
    }

    #[test]
    fn it_does_not_promise_that_a_missing_model_works() {
        // The old model left the catalog, so the settings already point to another one.
        let mut s = german_with("gone-model");
        s.model_size = "large-v3-turbo-q5".to_owned();
        let n = model_notice(&s, &[], SPECS).unwrap();
        assert!(n.body.contains("to keep dictating"), "{}", n.body);
        assert_eq!(n.action, ModelNoticeAction::Download(light("de")));
    }

    #[test]
    fn a_new_model_that_is_already_there_is_used_right_away() {
        let mut s = german_with("small-q5");
        let cached = ["small-q5", light("de")];
        check_models_after_update(&mut s, &cached, SPECS);
        assert_eq!(s.model_size, light("de"));
        let n = model_notice(&s, &cached, SPECS).unwrap();
        assert_eq!(n.action, ModelNoticeAction::Close);
        assert_eq!((n.primary.as_str(), n.secondary.as_str()), ("OK", ""));
    }

    #[test]
    fn a_graphics_card_gets_the_message_about_the_big_new_model() {
        let gpu = HardwareSpecs { gpu_vram_mb: 6_000, ..SPECS };
        let mut s = Settings {
            language: "de".to_owned(),
            dictation_quality: "high".to_owned(),
            model_size: "large-v3".to_owned(),
            ..Settings::default()
        };
        own_speech_card(&mut s, "de|high".to_owned(), "large-v3", true);
        check_models_after_update(&mut s, &["large-v3"], gpu);
        assert_eq!(s.model_size, "large-v3");
        let n = model_notice(&s, &["large-v3"], gpu).unwrap();
        assert_eq!(n.heading, "Different High quality model for German");
        assert!(n.body.contains("keeps working until"), "{}", n.body);
        assert_eq!(n.action, ModelNoticeAction::Download(eqho_core::modelstore::COHERE_KEY));
        // Without the graphics card that person has another set of models, and nothing changed there.
        s.engine_backend = "cpu".to_owned();
        assert_eq!(model_notice(&s, &["large-v3"], gpu), None);
    }

    #[test]
    fn other_languages_are_named_without_hiding_the_one_in_use() {
        let mut s = german_with("small-q5");
        for card in ["tr|light", "pl|light"] {
            own_speech_card(&mut s, card.to_owned(), "small-q5", false);
        }
        let n = model_notice(&s, &["small-q5"], SPECS).unwrap();
        assert!(n.heading.ends_with("German"), "{}", n.heading);
        assert!(n.body.ends_with(" Turkish and Polish changed too."), "{}", n.body);

        // The language in use kept its model.
        own_speech_card(&mut s, "de|light".to_owned(), light("de"), false);
        s.model_size = light("de").to_owned();
        let n = model_notice(&s, &["small-q5", light("de")], SPECS).unwrap();
        assert_eq!(n.heading, "Different models for Turkish and Polish");
        assert_eq!(n.action, ModelNoticeAction::ShowLanguagePage);
    }

    #[test]
    fn a_card_that_is_gone_says_what_is_left() {
        let mut s = german_with("small-q5");
        s.language = "th".to_owned();
        s.dictation_quality = "high".to_owned();
        s.downloaded_cards.clear();
        own_speech_card(&mut s, "th|high".to_owned(), "small-q5", false);
        let n = model_notice(&s, &["small-q5"], SPECS).unwrap();
        assert_eq!(n.heading, "Thai only has a Light model now");
        acknowledge_model_notice(&mut s, &["small-q5"], SPECS);
        assert_eq!(model_notice(&s, &["small-q5"], SPECS), None);
    }

    #[test]
    fn only_an_update_is_a_change() {
        // Everything the user can do in the app keeps the record up to date.
        let mut s = Settings { language: "de".to_owned(), ..Settings::default() };
        let all: Vec<&str> = eqho_core::modelstore::MODELS.iter().map(|m| m.key).collect();
        for lang in ["de", "hr", "en", "th", "ja"] {
            switch_speech_language(&mut s, lang, &all, SPECS);
            for quality in [DictationQuality::Light, DictationQuality::High] {
                switch_speech_quality(&mut s, quality, &all, SPECS);
                assert_eq!(model_notice(&s, &all, SPECS), None, "{lang}");
            }
        }
        // Using the graphics card can mean another model, which is not an update either.
        for backend in ["gpu", "cpu", "auto"] {
            s.engine_backend = backend.to_owned();
            check_models_after_update(&mut s, &all, SPECS);
            assert_eq!(model_notice(&s, &all, SPECS), None, "{backend}");
        }
        // Settings of a version that did not save the models yet: no message, only a first record.
        s.card_models.clear();
        assert_eq!(model_notice(&s, &all, SPECS), None);
        check_models_after_update(&mut s, &all, SPECS);
        assert!(!s.card_models.is_empty());
    }

    #[test]
    fn a_model_that_moved_to_the_other_card_is_no_loss() {
        let high = quality_options_for_language_and_hardware("de", false)[1].model_key;
        let s = german_with(high);
        assert_eq!(model_notice(&s, &[high], SPECS), None);
    }

    #[test]
    fn a_removed_language_comes_first_and_ends_with_a_new_choice() {
        let mut s = german_with("small-q5");
        s.language = "en".to_owned();
        s.removed_language = "cy".to_owned();
        let n = model_notice(&s, &["small-q5"], SPECS).unwrap();
        assert_eq!(n.heading, "Welsh is no longer available");
        assert_eq!((n.primary.as_str(), n.secondary.as_str()), ("Choose a language", "Keep English"));
        let mut chose = s.clone();
        switch_speech_language(&mut chose, "fr", &["small-q5"], SPECS);
        assert!(chose.removed_language.is_empty());
        // The German change is still told, as its own message.
        acknowledge_model_notice(&mut s, &["small-q5"], SPECS);
        assert_eq!(model_notice(&s, &["small-q5"], SPECS).unwrap().heading, "Different model for German");
    }
}
