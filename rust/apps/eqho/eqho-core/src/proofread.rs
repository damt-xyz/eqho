//! Local lightweight LLM proofreading catalog, prompt engineering, and safety guardrails.
//!
//! All models in [`PROOFREAD_MODELS`] are Apache-2.0 licensed GGUF quantizations hosted on
//! Hugging Face, executed strictly offline via `eqho-host`'s isolated `llama.cpp` worker.

use std::path::{Path, PathBuf};

/// Supported proofreading styles.
pub const PROOFREAD_MODES: [&str; 2] = ["light", "clear"];

/// Default local proofreading model key (ideal speed/quality fit alongside Whisper in VRAM).
pub const DEFAULT_PROOFREAD_MODEL: &str = "qwen3-1.7b";

/// Metadata for a downloadable local GGUF proofreading model.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ProofreadModelInfo {
    pub key: &'static str,
    pub name: &'static str,
    pub size_mb: u64,
    pub gguf_filename: &'static str,
    pub download_url: &'static str,
    pub browse_url: &'static str,
    pub quality_tier: &'static str,
    pub is_gpu_model: bool,
    pub hardware_tooltip: &'static str,
    pub tagline: &'static str,
    /// Qwen3 models support instant non-thinking output via empty `<think>\n\n</think>\n\n` prefill.
    pub supports_no_think: bool,
}

/// Curated 4-model Apache-2.0 local GGUF proofreading catalog (100+ languages).
pub const PROOFREAD_MODELS: &[ProofreadModelInfo] = &[
    ProofreadModelInfo {
        key: "qwen3-1.7b",
        name: "Smart Fix",
        size_mb: 1107,
        gguf_filename: "Qwen3-1.7B-Q4_K_M.gguf",
        download_url: "https://huggingface.co/unsloth/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q4_K_M.gguf",
        browse_url: "https://huggingface.co/unsloth/Qwen3-1.7B-GGUF/blob/main/Qwen3-1.7B-Q4_K_M.gguf",
        quality_tier: "Balanced",
        is_gpu_model: true,
        hardware_tooltip: "GPU model (Qwen3 1.7B): fast ~250ms cleanup alongside speech on 4 GB+ GPUs",
        tagline: "Best speed-to-quality balance · fixes self-corrections & typos across all 21 languages",
        supports_no_think: true,
    },
    ProofreadModelInfo {
        key: "qwen3-4b",
        name: "Deep Polish",
        size_mb: 2497,
        gguf_filename: "Qwen3-4B-Q4_K_M.gguf",
        download_url: "https://huggingface.co/Qwen/Qwen3-4B-GGUF/resolve/main/Qwen3-4B-Q4_K_M.gguf",
        browse_url: "https://huggingface.co/Qwen/Qwen3-4B-GGUF/blob/main/Qwen3-4B-Q4_K_M.gguf",
        quality_tier: "Best",
        is_gpu_model: true,
        hardware_tooltip: "GPU model (Qwen3 4B): highest proofreading nuance for 8 GB+ graphics cards",
        tagline: "Maximum accuracy & brain-dump clarity · preserves your natural voice",
        supports_no_think: true,
    },
    ProofreadModelInfo {
        key: "qwen2.5-1.5b",
        name: "Steady Fix",
        size_mb: 1117,
        gguf_filename: "qwen2.5-1.5b-instruct-q4_k_m.gguf",
        download_url: "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
        browse_url: "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/blob/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
        quality_tier: "High",
        is_gpu_model: false,
        hardware_tooltip: "CPU/GPU model (Qwen2.5 1.5B): classic direct-instruct model with predictable edits",
        tagline: "Rock-solid direct cleanup · reliable on fast CPUs and GPUs",
        supports_no_think: false,
    },
    ProofreadModelInfo {
        key: "qwen3-0.6b",
        name: "Quick Fix",
        size_mb: 397,
        gguf_filename: "Qwen3-0.6B-Q4_K_M.gguf",
        download_url: "https://huggingface.co/unsloth/Qwen3-0.6B-GGUF/resolve/main/Qwen3-0.6B-Q4_K_M.gguf",
        browse_url: "https://huggingface.co/unsloth/Qwen3-0.6B-GGUF/blob/main/Qwen3-0.6B-Q4_K_M.gguf",
        quality_tier: "Fast",
        is_gpu_model: false,
        hardware_tooltip: "CPU model (Qwen3 0.6B): ultra-light 397 MB download that runs on any processor",
        tagline: "Ultra-light & snappy on any CPU · works across all 21 languages",
        supports_no_think: true,
    },
];

/// Look up proofreading model metadata by key.
#[must_use]
pub fn proofread_model_info(key: &str) -> Option<&'static ProofreadModelInfo> {
    let trimmed = key.trim();
    PROOFREAD_MODELS.iter().find(|m| m.key == trimmed)
}

/// Normalize a proofread model key, defaulting to [`DEFAULT_PROOFREAD_MODEL`].
#[must_use]
pub fn normalize_proofread_model(raw: &str) -> &'static str {
    proofread_model_info(raw)
        .map(|m| m.key)
        .unwrap_or(DEFAULT_PROOFREAD_MODEL)
}

/// Normalize a proofread mode string (`"clear"` vs `"light"`).
#[must_use]
pub fn normalize_proofread_mode(raw: &str) -> &'static str {
    if raw.trim().eq_ignore_ascii_case("clear") {
        "clear"
    } else {
        "light"
    }
}

/// Directory holding downloaded local proofreading GGUF files (`<model_dir>/proofread`).
#[must_use]
pub fn proofread_models_dir(model_dir: &Path) -> PathBuf {
    model_dir.join("proofread")
}

/// Exact GGUF file path for `model_key` under `model_dir`.
#[must_use]
pub fn proofread_model_path(model_dir: &Path, model_key: &str) -> PathBuf {
    let info = proofread_model_info(model_key).unwrap_or(&PROOFREAD_MODELS[0]);
    proofread_models_dir(model_dir).join(info.gguf_filename)
}

/// Granular user-configurable proofreading rules wired from the dedicated Proofread tab.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ProofreadOptions {
    pub keep_tone: bool,
    pub trim_fillers: bool,
    pub fix_corrections: bool,
    pub custom_instructions: String,
}

impl Default for ProofreadOptions {
    fn default() -> Self {
        Self {
            keep_tone: true,
            trim_fillers: true,
            fix_corrections: true,
            custom_instructions: String::new(),
        }
    }
}

/// Build the ChatML prompt for local proofreading using default granular rules.
///
/// Uses explicit `<transcript>...</transcript>` delimiters and compact few-shot examples so small
/// 0.6B-4B models consistently resolve spoken self-corrections and ASR homophones without adding
/// conversational chatter or answering dictated questions.
#[must_use]
pub fn build_proofread_prompt(
    raw_text: &str,
    mode: &str,
    lang: &str,
    custom_vocab: &str,
    model_key: &str,
) -> String {
    build_proofread_prompt_with_options(
        raw_text,
        mode,
        lang,
        custom_vocab,
        model_key,
        &ProofreadOptions::default(),
    )
}

/// Byte length of the part of a proofread prompt that is identical for every phrase: everything
/// up to and including the last `<transcript>` tag.
#[must_use]
pub fn fixed_prompt_prefix_len(prompt: &str) -> usize {
    const TAG: &str = "<transcript>";
    prompt.rfind(TAG).map_or(0, |at| at + TAG.len())
}

/// Deterministically collapse accidental immediate word stutters like `"Let's Let's"`,
/// `"the the"`, or `"I I"` while preserving intentional repeated words (`"had had"`, `"that that"`,
/// `"very very"`, `"bye bye"`, `"ha ha"`) and preserving punctuation on the second token.
#[must_use]
pub fn collapse_immediate_word_repeats(text: &str) -> String {
    const ALLOWED_REPEATS: &[&str] = &[
        "had", "that", "is", "can", "very", "so", "no", "yes", "bye", "ha", "oh", "blah",
    ];
    let mut lines_out = Vec::new();
    for line in text.split('\n') {
        let tokens: Vec<&str> = line.split_whitespace().collect();
        let mut kept: Vec<String> = Vec::with_capacity(tokens.len());
        for tok in tokens {
            if let Some(prev) = kept.last() {
                let prev_ends_sentence = prev.ends_with(['.', '!', '?', ',', ';', ':']);
                let prev_clean = prev.trim_matches(|c: char| !c.is_alphanumeric() && c != '\'');
                let tok_clean = tok.trim_matches(|c: char| !c.is_alphanumeric() && c != '\'');
                if !prev_ends_sentence
                    && !prev_clean.is_empty()
                    && prev_clean.eq_ignore_ascii_case(tok_clean)
                    && !ALLOWED_REPEATS
                        .iter()
                        .any(|w| prev_clean.eq_ignore_ascii_case(w))
                {
                    // Keep the first token's casing (e.g. sentence-initial "Let's") plus any
                    // trailing punctuation from the second token.
                    let trailing: String = tok
                        .chars()
                        .rev()
                        .take_while(|c| !c.is_alphanumeric() && *c != '\'')
                        .collect::<Vec<_>>()
                        .into_iter()
                        .rev()
                        .collect();
                    if !trailing.is_empty()
                        && !prev.ends_with(&trailing)
                        && let Some(last) = kept.last_mut()
                    {
                        last.push_str(&trailing);
                    }
                    continue;
                }
            }
            kept.push(tok.to_owned());
        }
        lines_out.push(kept.join(" "));
    }
    lines_out.join("\n")
}

/// Build the ChatML prompt for local proofreading with explicit granular rules and user instructions.
#[must_use]
pub fn build_proofread_prompt_with_options(
    raw_text: &str,
    mode: &str,
    lang: &str,
    custom_vocab: &str,
    model_key: &str,
    options: &ProofreadOptions,
) -> String {
    let norm_mode = normalize_proofread_mode(mode);
    let pre_cleaned = collapse_immediate_word_repeats(raw_text.trim());
    let vocab_hint = custom_vocab
        .split([',', '\n', ';'])
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .take(24)
        .collect::<Vec<_>>()
        .join(", ");

    let supports_no_think = proofread_model_info(model_key)
        .map(|m| m.supports_no_think)
        .unwrap_or(true);
    let think_prefill = if supports_no_think {
        "<think>\n\n</think>\n\n"
    } else {
        ""
    };

    let (mode_rule, ex1_in, ex1_out, ex2_in, ex2_out, ex3_in, ex3_out) = if norm_mode == "clear" {
        (
            "Clean up messy spoken dictation into clear, natural, grammatically complete sentences:\n\
1. Remove stuttered or duplicated consecutive words (e.g. 'Let's Let's' -> 'Let's', 'I I' -> 'I').\n\
2. Stitch broken pause fragments and fix stray mid-sentence capitals (e.g. 'work On both' -> 'work on both').\n\
3. Fix speech-to-text mishearings from context, trim spoken fillers, and resolve self-corrections.\n\
4. Tighten repetitive phrasing into smooth sentences, but NEVER delete words in a way that leaves an incomplete or broken sentence (every sentence must remain grammatically complete with ending punctuation).",
            "So basically the button that is In the settings panel. Of the app which basically Is... A bit grenish. Greenish Like I don't like that the whole main tap is green. What do you think? What is the... A better approach here.",
            "I don't like that the button in the settings panel is greenish or that the whole main tab is green. What do you think is a better approach here?",
            "The textbook blur is working good, wait not textbook, text box, and also did we discuss the... Auto safing option and what does it mean? I'm just... Curious.",
            "The text box blur is working well. Also, did we discuss the autosaving option and what it means? I'm just curious.",
            "I like option two. Let's Let's have both those ideas. Let's work On both those ideas. Okay?",
            "I like option two. Let's work on both of those ideas. Okay?",
        )
    } else {
        (
            "Proofread raw speech-to-text dictation while keeping the speaker's wording and tone:\n\
1. Remove stuttered or duplicated consecutive words (e.g. 'Let's Let's' -> 'Let's', 'the the' -> 'the').\n\
2. Stitch broken mid-sentence pauses and fix stray capitals (e.g. 'work On both' -> 'work on both', 'menu. Of the app' -> 'menu of the app').\n\
3. Fix obvious speech-to-text mishearings from context and resolve spoken self-corrections.\n\
4. Keep every sentence grammatically complete with clean punctuation. NEVER drop words that leave a sentence unfinished or broken.",
            "Also the button that is In the settings menu. Of the app is... A bit grenish. Greenish And I don't think the textbook, wait not textbook, text box works on the main tap.",
            "Also, the button in the settings menu of the app is a bit greenish, and I don't think the text box works on the main tab.",
            "Let's meet on Monday, wait actually Tuesday at 3pm? Why do we have the popap... What does sync mean here? Does that work?",
            "Let's meet on Tuesday at 3pm. Why do we have the popup? What does sync mean here? Does that work?",
            "I like option two. Let's Let's keep both those ideas. Let's work On both those ideas. Okay?",
            "I like option two. Let's keep both those ideas. Let's work on both those ideas. Okay?",
        )
    };

    let lang_norm = lang.trim().to_ascii_lowercase();
    let is_english = lang_norm.is_empty() || lang_norm == "en";
    let lang_label = crate::settings::supported_language_name(&lang_norm).unwrap_or(lang);

    let mut sys = if is_english {
        format!(
            "Offline dictation editor.\n{mode_rule}\n\
Output ONLY the cleaned text inside <out>...</out>. Keep the exact input language ({lang_label}): NEVER translate, NEVER answer questions, NEVER add commentary."
        )
    } else {
        format!(
            "Offline dictation editor for {lang_label}.\n{mode_rule}\n\
Output ONLY the cleaned {lang_label} text inside <out>...</out>. Preserve the exact language and alphabet ({lang_label}): NEVER translate to English, NEVER answer questions, NEVER add commentary."
        )
    };
    if !options.keep_tone {
        sys.push_str("\nTone: polish phrasing into crisp, professional prose.");
    }
    if !options.trim_fillers {
        sys.push_str("\nKeep spoken filler words unless clearly accidental.");
    }
    if !options.fix_corrections {
        sys.push_str("\nDo not drop restarted phrases; fix spelling and punctuation only.");
    }
    let extra = options.custom_instructions.trim();
    if !extra.is_empty() {
        let clipped: String = extra.chars().take(400).collect();
        sys.push_str("\nAdditional user instructions: ");
        sys.push_str(&clipped);
    }
    if !vocab_hint.is_empty() {
        sys.push_str("\nPreferred spellings: ");
        sys.push_str(&vocab_hint);
    }

    if is_english {
        format!(
            "<|im_start|>system\n{sys}<|im_end|>\n\
<|im_start|>user\n<transcript>{ex1_in}</transcript><|im_end|>\n\
<|im_start|>assistant\n{think_prefill}<out>{ex1_out}</out><|im_end|>\n\
<|im_start|>user\n<transcript>{ex2_in}</transcript><|im_end|>\n\
<|im_start|>assistant\n{think_prefill}<out>{ex2_out}</out><|im_end|>\n\
<|im_start|>user\n<transcript>{ex3_in}</transcript><|im_end|>\n\
<|im_start|>assistant\n{think_prefill}<out>{ex3_out}</out><|im_end|>\n\
<|im_start|>user\n<transcript>{pre_cleaned}</transcript><|im_end|>\n\
<|im_start|>assistant\n{think_prefill}<out>"
        )
    } else {
        // Avoid English-only few-shots for non-English dictation so compact 1.5B-1.7B models
        // never drift into translating the speaker's language into English.
        format!(
            "<|im_start|>system\n{sys}<|im_end|>\n\
<|im_start|>user\n<transcript>{pre_cleaned}</transcript><|im_end|>\n\
<|im_start|>assistant\n{think_prefill}<out>"
        )
    }
}

/// Maximum character budget per LLM proofreading call (~150-200 words / ~220 tokens).
/// Keeps long Batch dictations and multi-minute audio transcriptions well inside `n_ctx = 2048`
/// and avoids hitting per-call output token caps or timeouts.
pub const PROOFREAD_CHUNK_MAX_CHARS: usize = 900;

/// Stop sequences passed to `llama.cpp` during proofreading generation.
pub const PROOFREAD_STOP_SEQUENCES: &[&str] = &[
    "</out>",
    "<|im_end|>",
    "<|endoftext|>",
    "</transcript>",
];

/// Split a long transcript into sentence-aligned chunks of at most `max_chars` Unicode characters
/// so multi-minute audio files and long Batch dictations stay safely inside the local LLM context.
#[must_use]
pub fn split_text_for_proofread(text: &str, max_chars: usize) -> Vec<String> {
    let trimmed = text.trim();
    if trimmed.is_empty() {
        return Vec::new();
    }
    let limit = max_chars.max(64);
    if trimmed.chars().count() <= limit {
        return vec![trimmed.to_owned()];
    }

    let mut chunks = Vec::new();
    let mut rest = trimmed;
    while !rest.is_empty() {
        rest = rest.trim_start();
        if rest.is_empty() {
            break;
        }
        let char_indices: Vec<(usize, char)> = rest.char_indices().collect();
        if char_indices.len() <= limit {
            chunks.push(rest.trim_end().to_owned());
            break;
        }

        let hard_byte = char_indices[limit].0;
        let min_preferred_char = limit / 2;
        let mut split_byte: Option<usize> = None;

        // 1. Prefer a newline break in the second half of the window.
        for &(byte_idx, ch) in char_indices[min_preferred_char..limit].iter().rev() {
            if ch == '\n' {
                split_byte = Some(byte_idx + ch.len_utf8());
                break;
            }
        }
        // 2. Otherwise prefer a sentence boundary (., !, ?, or CJK sentence marks).
        if split_byte.is_none() {
            for idx in (min_preferred_char..limit).rev() {
                let (byte_idx, ch) = char_indices[idx];
                let end_byte = byte_idx + ch.len_utf8();
                let is_cjk_end = matches!(ch, '。' | '！' | '？');
                let is_punct_end = matches!(ch, '.' | '!' | '?')
                    && char_indices
                        .get(idx + 1)
                        .is_none_or(|&(_, next)| next.is_whitespace());
                if is_cjk_end || is_punct_end {
                    split_byte = Some(end_byte);
                    break;
                }
            }
        }
        // 3. Otherwise fall back to the last whitespace inside the window.
        if split_byte.is_none() {
            for &(byte_idx, ch) in char_indices[1..limit].iter().rev() {
                if ch.is_whitespace() {
                    split_byte = Some(byte_idx + ch.len_utf8());
                    break;
                }
            }
        }

        let cut = split_byte.unwrap_or(hard_byte);
        let piece = rest[..cut].trim();
        if !piece.is_empty() {
            chunks.push(piece.to_owned());
        }
        rest = &rest[cut..];
    }
    chunks
}

/// Validate and sanitize raw LLM proofreading output.
///
/// Returns `None` if the model produced empty output, chatty refusals, runaway expansions, or
/// destructive truncations — allowing the coordinator to fall back seamlessly to the verbatim
/// cleaned Whisper transcript.
#[must_use]
pub fn sanitize_proofread_output(raw_input: &str, llm_output: &str) -> Option<String> {
    let src = raw_input.trim();
    if src.is_empty() {
        return None;
    }

    // 1. Strip any accidental `<think>...</think>` block if emitted.
    let mut s = llm_output.to_owned();
    while let Some(start) = s.find("<think>") {
        if let Some(end_rel) = s[start..].find("</think>") {
            let end = start + end_rel + "</think>".len();
            s.replace_range(start..end, "");
        } else {
            s.truncate(start);
            break;
        }
    }

    // 2. Cut at closing `</out>` or ChatML stop tokens if present.
    for stop in PROOFREAD_STOP_SEQUENCES {
        if let Some(pos) = s.find(stop) {
            s.truncate(pos);
        }
    }
    let mut cleaned = s.trim();

    // 3. Strip leading `<out>` or `<transcript>` wrapper tags if repeated by the model.
    for tag in ["<out>", "<transcript>"] {
        if let Some(rest) = cleaned.strip_prefix(tag) {
            cleaned = rest.trim();
        }
    }

    // 4. Strip common small-LLM preambles if they ever leak outside tags.
    let lower_probe = cleaned.to_ascii_lowercase();
    for prefix in [
        "here is the corrected text:",
        "here is the cleaned text:",
        "here's the corrected text:",
        "here's the cleaned text:",
        "corrected text:",
        "cleaned text:",
        "proofread:",
        "output:",
    ] {
        if lower_probe.starts_with(prefix) {
            cleaned = cleaned[prefix.len()..].trim();
            break;
        }
    }

    // 5. Strip accidental outer matching double quotes if original didn't start with quotes.
    if !src.starts_with('"')
        && cleaned.len() >= 2
        && cleaned.starts_with('"')
        && cleaned.ends_with('"')
    {
        cleaned = cleaned[1..cleaned.len() - 1].trim();
    }

    // Collapse stray newlines into single spaces unless original had newlines.
    let normalized = if !src.contains('\n') && cleaned.contains('\n') {
        cleaned
            .lines()
            .map(str::trim)
            .filter(|l| !l.is_empty())
            .collect::<Vec<_>>()
            .join(" ")
    } else {
        cleaned.to_owned()
    };
    let final_str = normalized.trim();
    if final_str.is_empty() {
        return None;
    }

    // 6. Reject AI refusal / meta-assistant leakage.
    let low = final_str.to_ascii_lowercase();
    const REFUSAL_MARKERS: &[&str] = &[
        "as an ai",
        "i cannot fulfill",
        "i'm sorry, i cannot",
        "i am sorry, i cannot",
        "i can't assist with",
        "here is the revised",
        "sure, here",
    ];
    if REFUSAL_MARKERS.iter().any(|m| low.contains(m)) {
        return None;
    }

    // 7. Length-ratio guardrails: proofreading must never explode into an answer or erase the text.
    let in_chars = src.chars().count();
    let out_chars = final_str.chars().count();
    let max_allowed = ((in_chars * 145) / 100).max(in_chars + 40);
    if out_chars > max_allowed {
        return None;
    }
    let in_words = src.split_whitespace().count();
    let out_words = final_str.split_whitespace().count();
    if in_words >= 8 && out_words * 4 < in_words {
        return None;
    }

    // 8. Script-preservation guardrail: if input is predominantly non-ASCII alphabetic (e.g.
    // Cyrillic, Greek, Arabic, CJK), reject outputs that accidentally transliterate or switch
    // scripts (a known failure mode of sub-1B LLMs on non-English languages).
    let in_non_ascii_alpha = src
        .chars()
        .filter(|c| c.is_alphabetic() && !c.is_ascii())
        .count();
    if in_non_ascii_alpha >= 6 {
        let out_non_ascii_alpha = final_str
            .chars()
            .filter(|c| c.is_alphabetic() && !c.is_ascii())
            .count();
        if out_non_ascii_alpha * 10 < in_non_ascii_alpha * 5 {
            return None;
        }
    }

    // 9. Deterministically collapse any surviving immediate stutter repeats ("Let's Let's" -> "Let's").
    let deduped = collapse_immediate_word_repeats(final_str);
    Some(deduped)
}

/// Returns `true` when `proofread` differs meaningfully from `original`.
#[must_use]
pub fn has_meaningful_change(original: &str, proofread: &str) -> bool {
    let a = original.trim();
    let b = proofread.trim();
    !b.is_empty() && a != b
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    #[test]
    fn proofread_catalog_urls_and_paths_are_valid() {
        assert_eq!(PROOFREAD_MODELS.len(), 4);
        for m in PROOFREAD_MODELS {
            assert!(m.download_url.starts_with("https://huggingface.co/"));
            assert!(m.browse_url.starts_with("https://huggingface.co/"));
            assert!(m.gguf_filename.ends_with(".gguf"));
            assert!(m.size_mb >= 300);
        }
        assert_eq!(normalize_proofread_model("unknown"), DEFAULT_PROOFREAD_MODEL);
        assert_eq!(normalize_proofread_model("qwen3-0.6b"), "qwen3-0.6b");
        assert_eq!(normalize_proofread_mode("CLEAR"), "clear");
        assert_eq!(normalize_proofread_mode("other"), "light");

        let p = proofread_model_path(Path::new("/tmp/models"), "qwen3-1.7b");
        assert_eq!(
            p,
            PathBuf::from("/tmp/models/proofread/Qwen3-1.7B-Q4_K_M.gguf")
        );
    }

    #[test]
    fn prompt_builder_includes_no_think_for_qwen3_and_vocab_hints() {
        let p3 = build_proofread_prompt(
            "the textbook not textbook text box works",
            "light",
            "en",
            "Eqho, Slint, Phosphor",
            "qwen3-1.7b",
        );
        assert!(p3.contains("<think>\n\n</think>\n\n<out>"));
        assert!(p3.contains("Preferred spellings: Eqho, Slint, Phosphor"));
        assert!(p3.ends_with("<out>"));

        let p25 = build_proofread_prompt("hello world", "clear", "bg", "", "qwen2.5-1.5b");
        assert!(!p25.contains("<think>"));
        assert!(p25.contains("Bulgarian"));
        assert!(!p25.contains("textbook blur"));
        assert!(p25.ends_with("<out>"));
    }

    #[test]
    fn sanitizer_strips_tags_and_rejects_hallucinations_or_refusals() {
        let input = "I think the textbook not textbook text box blur works well.";
        assert_eq!(
            sanitize_proofread_output(
                input,
                "I think the text box blur works well.</out><|im_end|>"
            )
            .as_deref(),
            Some("I think the text box blur works well.")
        );

        // Non-Latin script mangling / transliteration rejected cleanly
        let bg_in = "Утре ще се видим в пет часа пред офиса.";
        assert_eq!(
            sanitize_proofread_output(bg_in, "Utre shte se vidim v pet chasa pred ofisa."),
            None
        );
        assert_eq!(
            sanitize_proofread_output(bg_in, "Утре ще се видим в шест часа пред офиса.").as_deref(),
            Some("Утре ще се видим в шест часа пред офиса.")
        );

        assert_eq!(
            sanitize_proofread_output(
                input,
                "<think>reasoning here</think>\n<out>\"I think the text box blur works well.\"</out>"
            )
            .as_deref(),
            Some("I think the text box blur works well.")
        );

        // Refusal rejected
        assert_eq!(
            sanitize_proofread_output(input, "I'm sorry, I cannot fulfill this request."),
            None
        );

        // Runaway expansion (answering instead of proofreading) rejected
        let q = "What time is the team meeting tomorrow?";
        let long_answer = "The team meeting tomorrow is scheduled for 10:00 AM in Conference Room B. Please bring your quarterly slides and make sure everyone from the engineering team has reviewed the latest deployment checklist before joining.";
        assert_eq!(sanitize_proofread_output(q, long_answer), None);

        // Severe truncation rejected
        let long_in = "First we need to check the audio input settings, then verify the overlay blur slider, and finally test the history copy action.";
        assert_eq!(sanitize_proofread_output(long_in, "Check settings."), None);

        // Immediate stutter repeats ("Let's Let's", "the the") are deterministically collapsed
        assert_eq!(
            collapse_immediate_word_repeats(
                "I like option two. Let's Let's have both those ideas. I had had lunch."
            ),
            "I like option two. Let's have both those ideas. I had had lunch."
        );
        assert_eq!(
            sanitize_proofread_output(
                "Let's Let's work on both ideas.",
                "Let's Let's work on both ideas."
            )
            .as_deref(),
            Some("Let's work on both ideas.")
        );
    }

    #[test]
    fn split_text_for_proofread_respects_sentence_boundaries_and_limits() {
        assert!(split_text_for_proofread("   ", 900).is_empty());
        assert_eq!(
            split_text_for_proofread("Short dictation.", 900),
            vec!["Short dictation.".to_owned()]
        );

        let sentence = "This is a complete spoken sentence with enough words to fill a chunk. ";
        let long_text = sentence.repeat(40);
        let chunks = split_text_for_proofread(&long_text, 900);
        assert!(chunks.len() >= 3 && chunks.len() <= 5, "got {} chunks", chunks.len());
        for c in &chunks {
            assert!(c.chars().count() <= 900);
            assert!(c.ends_with('.'), "expected sentence boundary split, got: {c}");
        }
        assert_eq!(chunks.join(" "), long_text.trim());

        // Punctuation-free wall of text still splits cleanly on spaces without losing words.
        let unpunctuated = "hello ".repeat(300);
        let uchunks = split_text_for_proofread(&unpunctuated, 200);
        assert!(uchunks.len() >= 9);
        assert!(uchunks.iter().all(|c| c.chars().count() <= 200));
        assert_eq!(uchunks.join(" "), unpunctuated.trim());
    }

    #[test]
    fn fixed_prompt_prefix_is_shared_by_every_phrase() {
        let build = |text| build_proofread_prompt(text, "light", "en", "Eqho", "qwen3-1.7b");
        let (a, b) = (build("first phrase"), build("something else entirely"));
        let len = fixed_prompt_prefix_len(&a);
        assert!(len > 500, "instructions and examples belong to the prefix, got {len}");
        assert_eq!(a[..len], b[..len]);
        assert!(a[len..].starts_with("first phrase"));
        assert_eq!(fixed_prompt_prefix_len("no tag"), 0);
    }
}
