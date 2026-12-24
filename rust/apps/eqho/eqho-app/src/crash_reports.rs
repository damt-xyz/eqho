//! Local crash-report capture for Eqho: consent mirror, panic hook, Windows native-crash
//! raw capture, privacy scrubbing, storage caps, and PostHog `$exception` formatting.
//!
//! Nothing is sent from here; sending is owned by [`crate::crash_sender`]. A crash writes
//! a scrubbed local report into `<data_dir>/crashes/<report_id>.json` (atomic tmp + rename).
//! On the next start, when consent is `"ask"`, [`crate::crash_card`] shows a calm corner card
//! whose "See what's in it" preview is byte-identical to [`preview_text`].
//!
//! Consent is stored in `settings.json` (`crash_reports`) and applied via
//! [`apply_crash_consent_from_settings`]. It is completely independent from usage analytics.

use std::any::Any;
use std::fs;
use std::path::PathBuf;
use std::sync::atomic::{AtomicU8, Ordering};
use std::sync::{Arc, OnceLock, RwLock};
use std::time::{SystemTime, UNIX_EPOCH};

use eqho_core::settings::{CrashReportsConsent, Settings};
use serde::{Deserialize, Serialize};

use crate::posthog::{is_valid_uuid, uuid_v4};
use crate::usage_stats::{channel_tag, os_version, platform_tag};

/// JSON schema version of a local crash report file.
pub const SCHEMA_VERSION: i32 = 1;

/// Subdirectory under `<data_dir>` storing pending crash reports and `native-raw.log`.
pub const CRASHES_DIR_NAME: &str = "crashes";

/// Raw native-crash record file appended by the Windows exception filter.
pub const NATIVE_RAW_FILE_NAME: &str = "native-raw.log";

/// Maximum pending crash reports kept on disk (oldest dropped first).
pub const MAX_PENDING_REPORTS: usize = 5;

/// Maximum serialized size of one crash report file (32 KB).
pub const MAX_REPORT_BYTES: usize = 32 * 1024;

/// Pending reports older than 30 days are automatically deleted.
pub const MAX_AGE_SECS: i64 = 30 * 24 * 60 * 60;

/// Crash-loop guard window (10 minutes).
pub const LOOP_WINDOW_SECS: i64 = 10 * 60;

/// More than this many crashes inside [`LOOP_WINDOW_SECS`] triggers loop collapsing.
pub const LOOP_MAX_REPORTS: usize = 3;

/// Maximum native raw lines appended during a single run.
pub const MAX_NATIVE_RECORDS_PER_RUN: u32 = 4;

/// `$exception_list[0].type` for Rust panics.
pub const PANIC_EVENT_TYPE: &str = "panic";

// --- Consent mirror (completely separate from usage_stats) ---

const CONSENT_ASK: u8 = 0;
const CONSENT_ALWAYS: u8 = 1;
const CONSENT_NEVER: u8 = 2;

static CONSENT: AtomicU8 = AtomicU8::new(CONSENT_ASK);

const fn consent_to_u8(consent: CrashReportsConsent) -> u8 {
    match consent {
        CrashReportsConsent::Ask => CONSENT_ASK,
        CrashReportsConsent::Always => CONSENT_ALWAYS,
        CrashReportsConsent::Never => CONSENT_NEVER,
    }
}

/// Current in-memory crash-report consent mirror.
#[must_use]
pub fn consent() -> CrashReportsConsent {
    match CONSENT.load(Ordering::Acquire) {
        CONSENT_ALWAYS => CrashReportsConsent::Always,
        CONSENT_NEVER => CrashReportsConsent::Never,
        _ => CrashReportsConsent::Ask,
    }
}

/// Updates the in-memory consent mirror directly (primarily for unit/integration tests).
pub fn set_consent_mirror(consent: CrashReportsConsent) {
    CONSENT.store(consent_to_u8(consent), Ordering::Release);
}

fn consent_is_never() -> bool {
    CONSENT.load(Ordering::Acquire) == CONSENT_NEVER
}

// --- Privacy scrubbing ---

const PLACEHOLDER_USER: &str = "<user>";
const PLACEHOLDER_HOST: &str = "<host>";
const PLACEHOLDER_HOME: &str = "<home>";
const PLACEHOLDER_DATA: &str = "<data>";
const PLACEHOLDER_MODELS: &str = "<models>";
const PLACEHOLDER_REDACTED: &str = "<redacted>";
const PLACEHOLDER_PATH: &str = "<path>";

/// Extracts personal terms from Eqho [`Settings`] (custom vocabulary, replacement rules,
/// and per-app paste rules) so the crash scrubber redacts them before writing anything.
#[must_use]
pub fn personal_terms_from_settings(settings: &Settings) -> Vec<String> {
    let mut terms = Vec::new();
    for token in settings.initial_prompt.split([',', ';', '\n', '\r']) {
        let trimmed = token.trim();
        if trimmed.len() >= 2 {
            terms.push(trimmed.to_owned());
        }
    }
    for (k, v) in &settings.replacements {
        let kt = k.trim();
        if kt.len() >= 2 {
            terms.push(kt.to_owned());
        }
        let vt = v.trim();
        if vt.len() >= 2 {
            terms.push(vt.to_owned());
        }
    }
    for app_key in settings.paste_rules.keys() {
        let kt = app_key.trim();
        if kt.len() >= 2 {
            terms.push(kt.to_owned());
        }
    }
    terms
}

/// Replaces known runtime values (user, host, home, data dir, model dir, custom vocabulary,
/// replacement terms, per-app rules) and generic absolute paths before saving any crash report.
#[derive(Debug, Clone)]
pub struct Scrubber {
    known: Vec<(String, &'static str)>,
}

impl Scrubber {
    /// Builds a scrubber from OS environment values plus Eqho paths and user terms.
    #[must_use]
    pub fn new(home: &str, data_dir: &str, model_dir: &str, redacted_terms: &[String]) -> Self {
        let mut env_values: Vec<(String, &'static str)> = Vec::new();
        for (key, placeholder) in [
            ("USERNAME", PLACEHOLDER_USER),
            ("USER", PLACEHOLDER_USER),
            ("LOGNAME", PLACEHOLDER_USER),
            ("COMPUTERNAME", PLACEHOLDER_HOST),
            ("HOSTNAME", PLACEHOLDER_HOST),
        ] {
            if let Ok(value) = std::env::var(key) {
                env_values.push((value, placeholder));
            }
        }
        Self::build(home, data_dir, model_dir, redacted_terms, &env_values)
    }

    /// Deterministic constructor with injected user/host names for tests.
    #[must_use]
    pub fn with_values(
        home: &str,
        data_dir: &str,
        model_dir: &str,
        redacted_terms: &[String],
        user: &str,
        host: &str,
    ) -> Self {
        Self::build(
            home,
            data_dir,
            model_dir,
            redacted_terms,
            &[
                (user.to_owned(), PLACEHOLDER_USER),
                (host.to_owned(), PLACEHOLDER_HOST),
            ],
        )
    }

    fn build(
        home: &str,
        data_dir: &str,
        model_dir: &str,
        redacted_terms: &[String],
        env_values: &[(String, &'static str)],
    ) -> Self {
        let mut known: Vec<(String, &'static str)> = Vec::new();
        let mut push = |value: String, placeholder: &'static str| {
            let trimmed = value.trim();
            if trimmed.len() >= 2
                && !known
                    .iter()
                    .any(|(existing, _)| existing.eq_ignore_ascii_case(trimmed))
            {
                known.push((trimmed.to_owned(), placeholder));
            }
        };
        push(model_dir.to_owned(), PLACEHOLDER_MODELS);
        push(data_dir.to_owned(), PLACEHOLDER_DATA);
        push(home.to_owned(), PLACEHOLDER_HOME);
        for term in redacted_terms {
            push(term.clone(), PLACEHOLDER_REDACTED);
        }
        for (value, placeholder) in env_values {
            push(value.clone(), placeholder);
        }
        // Longest matches first so nested folders (e.g. data_dir inside home) scrub cleanly.
        known.sort_by_key(|(value, _)| std::cmp::Reverse(value.len()));
        Self { known }
    }

    /// Applies every scrub pass to `text`.
    #[must_use]
    pub fn scrub(&self, text: &str) -> String {
        let text = strip_extended_prefixes(text);
        let text = self.replace_known(&text);
        let text = rewrite_cargo_registry(&text);
        let text = rewrite_workspace_paths(&text);
        rewrite_absolute_paths(&text)
    }

    fn replace_known(&self, text: &str) -> String {
        let mut out = text.to_owned();
        for (value, placeholder) in &self.known {
            if out.eq_ignore_ascii_case(value) {
                return (*placeholder).to_owned();
            }
            out = replace_ignore_case(&out, value, placeholder);
        }
        out
    }
}

fn replace_ignore_case(text: &str, needle: &str, replacement: &str) -> String {
    if needle.is_empty() {
        return text.to_owned();
    }
    let hay: Vec<char> = text.chars().collect();
    let needle: Vec<char> = needle.chars().collect();
    if hay.len() < needle.len() {
        return text.to_owned();
    }
    let mut out = String::with_capacity(text.len());
    let mut i = 0usize;
    while i < hay.len() {
        if i + needle.len() <= hay.len()
            && hay[i..i + needle.len()]
                .iter()
                .zip(&needle)
                .all(|(a, b)| a.eq_ignore_ascii_case(b))
        {
            out.push_str(replacement);
            i += needle.len();
        } else {
            out.push(hay[i]);
            i += 1;
        }
    }
    out
}

fn strip_extended_prefixes(text: &str) -> String {
    text.replace(r"\\?\", "").replace(r"\\.\", "")
}

const fn is_sep(c: char) -> bool {
    c == '/' || c == '\\'
}

fn token_start(text: &str, from: usize) -> usize {
    let bytes = text.as_bytes();
    let mut start = from;
    while start > 0 {
        let prev = bytes[start - 1];
        if prev.is_ascii_whitespace() || prev == b'"' || prev == b'\'' {
            break;
        }
        start -= 1;
    }
    start
}

fn rewrite_cargo_registry(text: &str) -> String {
    let mut out = String::new();
    let mut rest = text;
    loop {
        let Some(found) = find_cargo_registry_marker(rest) else {
            out.push_str(rest);
            return out;
        };
        let cut_from = token_start(rest, found);
        let keep_from = found + found_registry_prefix_len(&rest[found..]);
        out.push_str(&rest[..cut_from]);
        let after = &rest[keep_from..];
        let end = after
            .char_indices()
            .find(|(i, c)| *i > 0 && (c.is_whitespace() || *c == '"' || *c == '\''))
            .map_or(after.len(), |(i, _)| i);
        out.push_str(&normalize_separators(&after[..end]));
        rest = &after[end..];
    }
}

fn find_cargo_registry_marker(text: &str) -> Option<usize> {
    let hay = text.to_ascii_lowercase();
    let mut from = 0usize;
    while let Some(pos) = hay[from..].find(".cargo") {
        let at = from + pos;
        if (at == 0
            || hay.as_bytes()[at - 1].is_ascii_whitespace()
            || is_sep(text[..at].chars().next_back().unwrap_or('/')))
            && found_registry_prefix_len(&text[at..]) > 0
        {
            return Some(at);
        }
        from = at + 1;
        if from >= hay.len() {
            return None;
        }
    }
    None
}

fn found_registry_prefix_len(s: &str) -> usize {
    let chars: Vec<char> = s.chars().collect();
    let mut i = 0usize;
    for component in [".cargo", "registry", "src"] {
        let lower: String = chars[i..]
            .iter()
            .take(component.len())
            .collect::<String>()
            .to_ascii_lowercase();
        if lower != component {
            return 0;
        }
        i += component.len();
        if i >= chars.len() || !is_sep(chars[i]) {
            return 0;
        }
        i += 1;
    }
    while i < chars.len() && !is_sep(chars[i]) {
        i += 1;
    }
    if i < chars.len() {
        i += 1;
    }
    i
}

fn rewrite_workspace_paths(text: &str) -> String {
    let hay = text.to_ascii_lowercase();
    let mut out = String::new();
    let mut cursor = 0usize;
    while let Some(at) = find_workspace_marker(text, &hay, cursor) {
        let keep_from = at + "rust/".len();
        let token_end = token_end_at(text, keep_from);
        out.push_str(&text[cursor..token_start(text, at)]);
        out.push_str(&normalize_separators(&text[keep_from..token_end]));
        cursor = token_end;
    }
    out.push_str(&text[cursor..]);
    out
}

fn token_end_at(text: &str, from: usize) -> usize {
    text[from..]
        .char_indices()
        .find(|(i, c)| *i > 0 && (c.is_whitespace() || *c == '"' || *c == '\''))
        .map_or(text.len(), |(i, _)| from + i)
}

fn find_workspace_marker(text: &str, hay_lower: &str, from: usize) -> Option<usize> {
    let mut search = from;
    loop {
        let rel = hay_lower[search..].find("rust")?;
        let at = search + rel;
        let boundary_ok = at == 0
            || hay_lower.as_bytes()[at - 1].is_ascii_whitespace()
            || is_sep(text[..at].chars().next_back().unwrap_or('/'))
            || hay_lower.as_bytes()[at - 1] == b'"'
            || hay_lower.as_bytes()[at - 1] == b'\'';
        if boundary_ok {
            let after: Vec<char> = text[at + 4..].chars().collect();
            if !after.is_empty() && is_sep(after[0]) {
                for project in ["apps", "crates"] {
                    let candidate: String = after[1..]
                        .iter()
                        .take(project.len())
                        .collect::<String>()
                        .to_ascii_lowercase();
                    if candidate == project
                        && after.get(1 + project.len()).is_some_and(|c| is_sep(*c))
                    {
                        return Some(at);
                    }
                }
            }
        }
        search = at + 1;
    }
}

fn normalize_separators(text: &str) -> String {
    text.replace('\\', "/")
}

fn rewrite_absolute_paths(text: &str) -> String {
    let chars: Vec<char> = text.chars().collect();
    let mut out = String::new();
    let mut i = 0usize;
    while i < chars.len() {
        if let Some(end) = absolute_path_end(&chars, i) {
            out.push_str(PLACEHOLDER_PATH);
            i = end;
        } else {
            out.push(chars[i]);
            i += 1;
        }
    }
    out
}

fn absolute_path_end(chars: &[char], start: usize) -> Option<usize> {
    let prev_is_boundary = start == 0
        || chars[start - 1].is_whitespace()
        || matches!(
            chars[start - 1],
            '"' | '\'' | '(' | '[' | '{' | ',' | ';' | '>' | '<' | '=' | '`'
        );
    if !prev_is_boundary {
        return None;
    }
    let c = chars[start];
    let windows_drive = chars.len() > start + 2
        && c.is_ascii_alphabetic()
        && chars[start + 1] == ':'
        && is_sep(chars[start + 2]);
    let unc = chars.len() > start + 2 && c == '\\' && chars[start + 1] == '\\';
    let unix_abs = c == '/' && chars.get(start + 1).is_some_and(|n| *n != '/');
    if !windows_drive && !unc && !unix_abs {
        return None;
    }
    let mut i = start;
    let mut last_was_sep = is_sep(c);
    while i < chars.len() {
        let ch = chars[i];
        if ch == '"' || ch == '\'' {
            break;
        }
        if ch.is_whitespace() {
            if !last_was_sep && !space_continues_path(chars, i) {
                break;
            }
            i += 1;
            continue;
        }
        last_was_sep = is_sep(ch);
        i += 1;
    }
    Some(i)
}

fn space_continues_path(chars: &[char], space_at: usize) -> bool {
    let mut i = space_at;
    while i < chars.len() && chars[i].is_whitespace() {
        i += 1;
    }
    while i < chars.len() && !chars[i].is_whitespace() {
        if is_sep(chars[i]) {
            return true;
        }
        i += 1;
    }
    false
}

// --- Report and PostHog `$exception` event format ---

/// Kind of captured crash.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum CrashKind {
    Panic,
    Native,
}

/// One scrubbed stack frame.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CrashFrame {
    pub function: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub filename: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub lineno: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub colno: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub module: Option<String>,
    pub in_app: bool,
}

impl CrashFrame {
    #[must_use]
    pub fn new(function: String, in_app: bool) -> Self {
        Self {
            function,
            filename: None,
            lineno: None,
            colno: None,
            module: None,
            in_app,
        }
    }
}

/// Local scrubbed crash report persisted under `<data_dir>/crashes/<report_id>.json`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CrashReport {
    pub schema_version: i32,
    /// Random UUID v4 report ID. Never linked to the usage-stats install ID.
    pub report_id: String,
    /// UTC unix timestamp in seconds.
    pub crashed_at: i64,
    pub kind: CrashKind,
    pub message: String,
    pub location: String,
    pub frames: Vec<CrashFrame>,
    pub app_version: String,
    pub platform: String,
    pub os_version: String,
    pub channel: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub build_id: Option<String>,
}

impl CrashReport {
    /// Creates a new report with a fresh random UUID v4 and current environment metadata.
    #[must_use]
    pub fn new(kind: CrashKind, crashed_at: i64) -> Self {
        Self {
            schema_version: SCHEMA_VERSION,
            report_id: uuid_v4(),
            crashed_at,
            kind,
            message: String::new(),
            location: String::new(),
            frames: Vec::new(),
            app_version: env!("EQHO_DISPLAY_VERSION").to_owned(),
            platform: platform_tag().to_owned(),
            os_version: os_version(),
            channel: channel_tag().to_owned(),
            build_id: crate::build_id::current_pdb_build_id(),
        }
    }

    /// Serializes this report bounded to [`MAX_REPORT_BYTES`] by trimming bottom frames first,
    /// then truncating an oversized message on a valid UTF-8 boundary.
    #[must_use]
    pub fn to_bounded_json(&self) -> String {
        let mut candidate = self.clone();
        loop {
            let json = serde_json::to_string(&candidate).unwrap_or_default();
            if json.len() <= MAX_REPORT_BYTES || candidate.frames.is_empty() {
                if json.len() <= MAX_REPORT_BYTES {
                    return json;
                }
                break;
            }
            candidate.frames.pop();
        }
        loop {
            let json = serde_json::to_string(&candidate).unwrap_or_default();
            if json.len() <= MAX_REPORT_BYTES || candidate.message.is_empty() {
                return json;
            }
            let mut boundary = candidate.message.len() / 2;
            while boundary > 0 && !candidate.message.is_char_boundary(boundary) {
                boundary -= 1;
            }
            candidate.message.truncate(boundary);
        }
    }
}

/// Human-readable names for common Windows native exception codes.
#[must_use]
pub fn exception_code_name(code: u32) -> String {
    let name = match code {
        0x8000_0001 => "EXCEPTION_GUARD_PAGE",
        0x8000_0002 => "EXCEPTION_DATATYPE_MISALIGNMENT",
        0x8000_0003 => "EXCEPTION_BREAKPOINT",
        0x8000_0004 => "EXCEPTION_SINGLE_STEP",
        0xC000_0005 => "EXCEPTION_ACCESS_VIOLATION",
        0xC000_0006 => "EXCEPTION_IN_PAGE_ERROR",
        0xC000_001D => "EXCEPTION_ILLEGAL_INSTRUCTION",
        0xC000_0025 => "EXCEPTION_NONCONTINUABLE_EXCEPTION",
        0xC000_0026 => "EXCEPTION_INVALID_DISPOSITION",
        0xC000_008C => "EXCEPTION_ARRAY_BOUNDS_EXCEEDED",
        0xC000_008D => "EXCEPTION_FLT_DENORMAL_OPERAND",
        0xC000_008E => "EXCEPTION_FLT_DIVIDE_BY_ZERO",
        0xC000_0090 => "EXCEPTION_FLT_INVALID_OPERATION",
        0xC000_0091 => "EXCEPTION_FLT_OVERFLOW",
        0xC000_0093 => "EXCEPTION_FLT_UNDERFLOW",
        0xC000_0094 => "EXCEPTION_INT_DIVIDE_BY_ZERO",
        0xC000_0095 => "EXCEPTION_INT_OVERFLOW",
        0xC000_0096 => "EXCEPTION_PRIVILEGED_INSTRUCTION",
        0xC000_00FD => "EXCEPTION_STACK_OVERFLOW",
        0xC000_0374 => "STATUS_HEAP_CORRUPTION",
        0xC000_0409 => "STATUS_STACK_BUFFER_OVERRUN",
        _ => return format!("EXCEPTION_code_0x{code:08x}"),
    };
    name.to_owned()
}

/// Returns `$exception_list[0].type`: `"panic"`, the native exception name, or `"native"`.
#[must_use]
pub fn exception_type(report: &CrashReport) -> String {
    match report.kind {
        CrashKind::Panic => PANIC_EVENT_TYPE.to_owned(),
        CrashKind::Native => {
            if report.message.starts_with("EXCEPTION_") || report.message.starts_with("STATUS_") {
                report
                    .message
                    .split_whitespace()
                    .next()
                    .unwrap_or("native")
                    .to_owned()
            } else {
                "native".to_owned()
            }
        }
    }
}

/// Builds the exact PostHog `$exception` event JSON.
///
/// Byte-for-byte identical to what [`crate::crash_sender`] posts (inside the outer `api_key`
/// batch wrapper) and what [`preview_text`] shows in "See what's in it".
#[must_use]
pub fn exception_event_json(report: &CrashReport) -> serde_json::Value {
    let frames: Vec<serde_json::Value> = report
        .frames
        .iter()
        .map(|frame| {
            let mut value = serde_json::Map::new();
            value.insert("platform".into(), "custom".into());
            value.insert("lang".into(), "rust".into());
            value.insert(
                "function".into(),
                serde_json::Value::String(frame.function.clone()),
            );
            if let Some(filename) = &frame.filename {
                value.insert(
                    "filename".into(),
                    serde_json::Value::String(filename.clone()),
                );
            }
            if let Some(lineno) = frame.lineno {
                value.insert("lineno".into(), serde_json::Value::from(lineno));
            }
            if let Some(colno) = frame.colno {
                value.insert("colno".into(), serde_json::Value::from(colno));
            }
            if let Some(module) = &frame.module {
                value.insert("module".into(), serde_json::Value::String(module.clone()));
            }
            value.insert("in_app".into(), serde_json::Value::Bool(frame.in_app));
            serde_json::Value::Object(value)
        })
        .collect();

    let mut event = serde_json::json!({
        "event": "$exception",
        "distinct_id": report.report_id,
        "timestamp": event_timestamp(report.crashed_at),
        "properties": {
            "$process_person_profile": false,
            "$geoip_disable": true,
            "$ip": null,
            "$lib": "eqho",
            "platform": report.platform,
            "os_version": report.os_version,
            "app_version": report.app_version,
            "channel": report.channel,
            "$exception_list": [{
                "type": exception_type(report),
                "value": report.message,
                "mechanism": {
                    "handled": false,
                    "synthetic": false,
                },
                "stacktrace": {
                    "type": "raw",
                    "frames": frames,
                },
            }],
        },
    });

    if let Some(build_id) = &report.build_id
        && let Some(properties) = event["properties"].as_object_mut()
    {
        properties.insert(
            "build_id".into(),
            serde_json::Value::String(build_id.clone()),
        );
    }
    event
}

/// Pretty-printed JSON shown in the corner card's "See what's in it" preview.
#[must_use]
pub fn preview_text(report: &CrashReport) -> String {
    serde_json::to_string_pretty(&exception_event_json(report)).unwrap_or_default()
}

/// Formats UTC unix seconds as PostHog ISO-8601 timestamp.
#[must_use]
pub fn event_timestamp(crashed_at: i64) -> String {
    jiff::Timestamp::from_second(crashed_at)
        .map(|ts| ts.to_string())
        .unwrap_or_else(|_| "1970-01-01T00:00:00Z".to_owned())
}

// --- Storage under `<data_dir>/crashes/` ---

/// Report storage under `<data_dir>/crashes/`.
#[derive(Debug, Clone)]
pub struct CrashStore {
    data_dir: PathBuf,
}

impl CrashStore {
    #[must_use]
    pub fn new(data_dir: impl Into<PathBuf>) -> Self {
        Self {
            data_dir: data_dir.into(),
        }
    }

    #[must_use]
    pub fn crashes_dir(&self) -> PathBuf {
        self.data_dir.join(CRASHES_DIR_NAME)
    }

    fn report_path(&self, report_id: &str) -> PathBuf {
        self.crashes_dir().join(format!("{report_id}.json"))
    }

    /// Writes `report` atomically and enforces the 5-report cap and crash-loop guard.
    /// Returns `false` when consent is `Never` (nothing written) or on I/O failure.
    pub fn save_report(&self, report: &CrashReport) -> bool {
        if consent_is_never() {
            return false;
        }
        let dir = self.crashes_dir();
        if fs::create_dir_all(&dir).is_err() {
            return false;
        }
        let json = report.to_bounded_json();
        let path = self.report_path(&report.report_id);
        let mut tmp = path.clone().into_os_string();
        tmp.push(".tmp");
        let tmp_path = PathBuf::from(tmp);
        if fs::write(&tmp_path, json.as_bytes()).is_err() {
            return false;
        }
        if fs::rename(&tmp_path, &path).is_err() {
            let _ = fs::remove_file(&tmp_path);
            return false;
        }
        self.enforce_limits();
        true
    }

    fn enforce_limits(&self) {
        let mut entries: Vec<(String, i64)> = self
            .ids_with_times()
            .into_iter()
            .map(|(id, _, at)| (id, at))
            .collect();
        entries.sort_unstable_by_key(|(_, at)| *at);
        let mut to_delete = drop_beyond_pending_cap(&entries);
        to_delete.extend(drop_loop_guard(&entries));
        for id in to_delete {
            let _ = fs::remove_file(self.report_path(&id));
        }
    }

    /// Pending reports, oldest first. Expired and corrupt files are automatically removed.
    #[must_use]
    pub fn pending_reports(&self) -> Vec<CrashReport> {
        self.pending_reports_at(now_unix())
    }

    /// Injectable clock version of [`CrashStore::pending_reports`] for deterministic tests.
    #[must_use]
    pub fn pending_reports_at(&self, now: i64) -> Vec<CrashReport> {
        let mut reports = Vec::new();
        for (id, report, at) in self.ids_with_times() {
            if now - at > MAX_AGE_SECS {
                let _ = fs::remove_file(self.report_path(&id));
                continue;
            }
            reports.push(report);
        }
        reports.sort_unstable_by_key(|report| report.crashed_at);
        reports
    }

    /// Deletes one pending report by UUID (rejects non-UUID input to prevent traversal).
    pub fn delete(&self, report_id: &str) -> bool {
        if !is_valid_uuid(report_id) {
            return false;
        }
        fs::remove_file(self.report_path(report_id)).is_ok()
    }

    /// Deletes every pending `.json` report and `native-raw.log`.
    pub fn delete_all(&self) -> usize {
        let mut deleted = 0usize;
        if let Ok(entries) = fs::read_dir(self.crashes_dir()) {
            for entry in entries.flatten() {
                let path = entry.path();
                let is_report = path.extension().is_some_and(|ext| ext == "json");
                let is_raw = path
                    .file_name()
                    .and_then(|n| n.to_str())
                    .is_some_and(|n| n == NATIVE_RAW_FILE_NAME);
                if is_report {
                    if fs::remove_file(&path).is_ok() {
                        deleted += 1;
                    }
                } else if is_raw {
                    let _ = fs::remove_file(&path);
                }
            }
        }
        deleted
    }

    fn ids_with_times(&self) -> Vec<(String, CrashReport, i64)> {
        let mut out = Vec::new();
        let Ok(entries) = fs::read_dir(self.crashes_dir()) else {
            return out;
        };
        for entry in entries.flatten() {
            let path = entry.path();
            if path.extension().is_none_or(|ext| ext != "json") {
                continue;
            }
            let Some(id) = path
                .file_stem()
                .and_then(|stem| stem.to_str())
                .map(str::to_owned)
            else {
                continue;
            };
            match fs::read_to_string(&path)
                .ok()
                .and_then(|raw| serde_json::from_str::<CrashReport>(&raw).ok())
            {
                Some(report) => {
                    let crashed_at = report.crashed_at;
                    out.push((id, report, crashed_at));
                }
                None => {
                    let _ = fs::remove_file(&path);
                }
            }
        }
        out
    }
}

fn drop_beyond_pending_cap(entries: &[(String, i64)]) -> Vec<String> {
    if entries.len() > MAX_PENDING_REPORTS {
        entries[..entries.len() - MAX_PENDING_REPORTS]
            .iter()
            .map(|(id, _)| id.clone())
            .collect()
    } else {
        Vec::new()
    }
}

fn drop_loop_guard(entries: &[(String, i64)]) -> Vec<String> {
    let mut dropped = Vec::new();
    let mut i = 0usize;
    while i < entries.len() {
        let burst_at = entries[i].1;
        let mut j = i + 1;
        while j < entries.len() && entries[j].1 - burst_at <= LOOP_WINDOW_SECS {
            j += 1;
        }
        let burst_len = j - i;
        let keep = if burst_len > LOOP_MAX_REPORTS {
            1
        } else {
            burst_len
        };
        dropped.extend(entries[i + keep..j].iter().map(|(id, _)| id.clone()));
        i = j;
    }
    dropped
}

// --- Backtrace parsing ---

/// Parses the `Debug` output of `std::backtrace::Backtrace` into structured [`CrashFrame`]s.
#[must_use]
pub fn parse_backtrace_text(
    text: &str,
    module_for_address: impl Fn(u64) -> Option<(String, u64)>,
) -> Vec<CrashFrame> {
    let lines: Vec<&str> = text.lines().collect();
    let mut frames = Vec::new();
    let mut i = 0usize;
    while i < lines.len() {
        let Some(function) = split_frame_line(lines[i]) else {
            i += 1;
            continue;
        };
        let mut filename = None;
        let mut lineno = None;
        let mut colno = None;
        if let Some(next) = lines.get(i + 1)
            && let Some(at) = next.trim_start().strip_prefix("at ")
            && let Some((file, line, col)) = split_file_line_col(at.trim())
        {
            filename = Some(file);
            lineno = Some(line);
            colno = Some(col);
            i += 1;
        }
        let is_address = function
            .strip_prefix("0x")
            .is_some_and(|rest| !rest.is_empty() && rest.chars().all(|c| c.is_ascii_hexdigit()));
        let frame = if is_address {
            let address = u64::from_str_radix(&function[2..], 16).unwrap_or(0);
            match module_for_address(address) {
                Some((module, base)) => {
                    let mut frame =
                        CrashFrame::new(format!("{module}+0x{:x}", address - base), false);
                    frame.module = Some(module);
                    frame
                }
                None => CrashFrame::new(function, false),
            }
        } else {
            let in_app = filename.as_deref().is_some_and(looks_in_app);
            let mut frame = CrashFrame::new(function, in_app);
            frame.filename = filename;
            frame.lineno = lineno;
            frame.colno = colno;
            frame
        };
        frames.push(frame);
        i += 1;
    }
    frames
}

fn split_frame_line(line: &str) -> Option<String> {
    let trimmed = line.trim_start();
    let colon = trimmed.find(':')?;
    let number = &trimmed[..colon];
    if number.is_empty() || !number.chars().all(|c| c.is_ascii_digit()) {
        return None;
    }
    Some(trimmed[colon + 1..].trim().to_owned())
}

fn looks_in_app(file: &str) -> bool {
    file.to_ascii_lowercase()
        .split(['/', '\\'])
        .any(|segment| segment == "apps" || segment == "crates")
}

fn split_file_line_col(text: &str) -> Option<(String, u32, u32)> {
    let mut parts = text.rsplit(':');
    let col: u32 = parts.next()?.parse().ok()?;
    let line: u32 = parts.next()?.parse().ok()?;
    let mut rest: Vec<&str> = parts.collect();
    rest.reverse();
    let file = rest.join(":");
    if file.is_empty() {
        return None;
    }
    Some((file, line, col))
}

// --- Panic hook ---

fn panic_payload_text(payload: &(dyn Any + Send)) -> String {
    if let Some(text) = payload.downcast_ref::<&str>() {
        (*text).to_string()
    } else if let Some(text) = payload.downcast_ref::<String>() {
        text.clone()
    } else {
        String::from("non-string panic payload")
    }
}

#[must_use]
fn panic_report(
    info: &std::panic::PanicHookInfo<'_>,
    scrubber: &Scrubber,
    now: i64,
) -> CrashReport {
    let mut report = CrashReport::new(CrashKind::Panic, now);
    report.message = scrubber.scrub(&panic_payload_text(info.payload()));
    report.location = match info.location() {
        Some(location) => scrubber.scrub(&format!(
            "{}:{}:{}",
            location.file(),
            location.line(),
            location.column()
        )),
        None => "unknown".to_owned(),
    };
    let backtrace = std::backtrace::Backtrace::force_capture();
    let raw = format!("{backtrace:?}");
    let frames = parse_backtrace_text(&raw, module_for_address);
    report.frames = frames
        .into_iter()
        .map(|mut frame| {
            frame.function = scrubber.scrub(&frame.function);
            if let Some(filename) = &frame.filename {
                frame.filename = Some(scrubber.scrub(filename));
            }
            if let Some(module) = &frame.module {
                frame.module = Some(scrubber.scrub(module));
            }
            frame
        })
        .collect();
    report
}

/// Installs the panic hook chained before the previous hook (`damt-app` error log).
pub fn install_panic_hook(store: CrashStore) {
    let previous = std::panic::take_hook();
    std::panic::set_hook(Box::new(move |info| {
        let scrubber = global_scrubber();
        let now = now_unix();
        let report = panic_report(info, &scrubber, now);
        store.save_report(&report);
        previous(info);
    }));
}

// --- Native raw records ---

/// Formats one native crash raw line (`C:0x<code> A:0x<addr> F:<frame>;...`).
#[must_use]
pub fn native_record_line(code: u32, address: u64, frames: &[String]) -> String {
    let mut line = format!("C:0x{code:x} A:0x{address:x} F:");
    for (i, frame) in frames.iter().enumerate() {
        if i > 0 {
            line.push(';');
        }
        line.push_str(frame);
    }
    line
}

/// Converts pending `native-raw.log` lines into scrubbed JSON crash reports and deletes the raw file.
#[must_use]
pub fn convert_native_raw(store: &CrashStore, scrubber: &Scrubber, now: i64) -> usize {
    let path = store.crashes_dir().join(NATIVE_RAW_FILE_NAME);
    let Ok(raw) = fs::read_to_string(&path) else {
        return 0;
    };
    let _ = fs::remove_file(&path);
    let mut stored = 0usize;
    for line in raw.lines().filter(|line| !line.trim().is_empty()) {
        let Some((code, address, frames)) = parse_native_record(line) else {
            continue;
        };
        let mut report = CrashReport::new(CrashKind::Native, now);
        report.message = scrubber.scrub(&format!(
            "{} (0x{code:x}) at address 0x{address:x}",
            exception_code_name(code)
        ));
        report.location = "unknown".to_owned();
        report.frames = frames
            .iter()
            .map(|frame| {
                let module = frame
                    .split_once("+0x")
                    .map_or(frame.as_str(), |(module, _)| module);
                let mut parsed = CrashFrame::new(scrubber.scrub(frame), false);
                parsed.module = Some(scrubber.scrub(module));
                parsed
            })
            .collect();
        if store.save_report(&report) {
            stored += 1;
        }
    }
    stored
}

fn parse_native_record(line: &str) -> Option<(u32, u64, Vec<String>)> {
    let code = parse_field(line, "C:")?;
    let address = parse_field(line, "A:")?;
    let frames_start = line.find("F:")?;
    let frames: Vec<String> = line[frames_start + 2..]
        .split(';')
        .filter(|frame| !frame.is_empty())
        .map(str::to_owned)
        .collect();
    Some((
        u32::from_str_radix(&code, 16).ok()?,
        u64::from_str_radix(&address, 16).ok()?,
        frames,
    ))
}

fn parse_field(line: &str, prefix: &str) -> Option<String> {
    let at = line.find(prefix)? + prefix.len();
    let rest = line[at..].trim_start_matches("0x");
    let end = rest
        .char_indices()
        .find(|(_, c)| c.is_whitespace())
        .map_or(rest.len(), |(i, _)| i);
    Some(rest[..end].to_owned())
}

// --- Process-wide wiring ---

static STORE: OnceLock<CrashStore> = OnceLock::new();
static SCRUBBER: RwLock<Option<Arc<Scrubber>>> = RwLock::new(None);

fn now_unix() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|since| since.as_secs() as i64)
        .unwrap_or(0)
}

fn global_scrubber() -> Arc<Scrubber> {
    if let Some(existing) = SCRUBBER.read().ok().and_then(|guard| guard.clone()) {
        return existing;
    }
    let home = std::env::var("USERPROFILE")
        .or_else(|_| std::env::var("HOME"))
        .unwrap_or_default();
    let data_dir = STORE
        .get()
        .map(|store| store.data_dir.to_string_lossy().into_owned())
        .unwrap_or_default();
    let fresh = Arc::new(Scrubber::new(&home, &data_dir, "", &[]));
    let mut guard = SCRUBBER
        .write()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
    guard.get_or_insert_with(|| Arc::clone(&fresh)).clone()
}

fn refresh_scrubber_from_settings(settings: &Settings) {
    let home = std::env::var("USERPROFILE")
        .or_else(|_| std::env::var("HOME"))
        .unwrap_or_default();
    let data_dir = STORE
        .get()
        .map(|store| store.data_dir.to_string_lossy().into_owned())
        .unwrap_or_default();
    let model_dir = settings.resolve_model_dir().to_string_lossy().into_owned();
    let terms = personal_terms_from_settings(settings);
    let fresh = Arc::new(Scrubber::new(&home, &data_dir, &model_dir, &terms));
    let mut guard = SCRUBBER
        .write()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
    *guard = Some(fresh);
}

/// Installs the process-wide crash store, panic hook, and (on Windows) native exception filter.
///
/// Call right after `damt_app::install_panic_hook` so `eqho.log` and crash reports both run.
/// Always converts any existing `native-raw.log` before opening a fresh raw log handle.
pub fn install(data_dir: impl Into<PathBuf>, initial_settings: &Settings) {
    let store = CrashStore::new(data_dir);
    let _ = STORE.set(store.clone());
    apply_crash_consent_from_settings(initial_settings);
    let _ = convert_native_pending();
    install_panic_hook(store.clone());
    native::install(store);
}

/// Applies `settings.crash_reports` and refreshes the scrubber with current vocabulary/rules.
///
/// On `Never`, deletes all waiting reports immediately. On `Always`, wakes the crash sender.
pub fn apply_crash_consent_from_settings(settings: &Settings) {
    CONSENT.store(consent_to_u8(settings.crash_reports), Ordering::Release);
    refresh_scrubber_from_settings(settings);
    if settings.crash_reports == CrashReportsConsent::Never
        && let Some(store) = STORE.get()
    {
        store.delete_all();
    }
    if settings.crash_reports == CrashReportsConsent::Always {
        crate::crash_sender::wake();
    }
}

/// Lists pending reports oldest first (deleting expired/corrupt files).
#[must_use]
pub fn pending_reports() -> Vec<CrashReport> {
    match STORE.get() {
        Some(store) => store.pending_reports(),
        None => Vec::new(),
    }
}

/// Deletes one pending report by ID.
pub fn delete(report_id: &str) -> bool {
    STORE.get().is_some_and(|store| store.delete(report_id))
}

/// Deletes all pending reports.
pub fn delete_all() -> usize {
    STORE.get().map_or(0, CrashStore::delete_all)
}

/// Converts any pending `native-raw.log` entries into scrubbed reports.
#[must_use]
pub fn convert_native_pending() -> usize {
    match STORE.get() {
        Some(store) => {
            let scrubber = global_scrubber();
            convert_native_raw(store, &scrubber, now_unix())
        }
        None => 0,
    }
}

#[cfg(target_os = "windows")]
pub mod native;

#[cfg(not(target_os = "windows"))]
pub mod native {
    use super::CrashStore;

    pub fn install(_store: CrashStore) {}

    #[must_use]
    pub fn module_for_address(_address: u64) -> Option<(String, u64)> {
        None
    }
}

#[cfg(target_os = "windows")]
#[must_use]
pub fn module_for_address(address: u64) -> Option<(String, u64)> {
    native::module_for_address(address)
}

#[cfg(not(target_os = "windows"))]
#[must_use]
pub fn module_for_address(_address: u64) -> Option<(String, u64)> {
    None
}

// --- Optional test trigger (Cargo feature `crash-test`, never enabled in release builds) ---

#[cfg(feature = "crash-test")]
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CrashTestKind {
    Panic,
    Native,
}

#[cfg(feature = "crash-test")]
pub fn run_crash_test(kind: CrashTestKind) -> ! {
    match kind {
        CrashTestKind::Panic => panic!("crash-test: deliberate panic for Eqho crash reporting"),
        CrashTestKind::Native => {
            // SAFETY: Deliberate null dereference strictly gated behind `crash-test` feature
            // to exercise the Windows unhandled-exception filter.
            unsafe {
                let ptr: *const u32 = std::ptr::null();
                let _ = std::ptr::read_volatile(ptr);
            }
            std::process::abort()
        }
    }
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    fn temp_dir(tag: &str) -> PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let dir = std::env::temp_dir().join(format!(
            "eqho_crash_reports_{tag}_{}_{nanos}",
            std::process::id()
        ));
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn scrubber_redacts_user_host_paths_vocab_replacements_and_keeps_repo_relative_paths() {
        let mut settings = Settings {
            initial_prompt: "DrKowalski, SecretProjectX".to_owned(),
            ..Settings::default()
        };
        settings
            .replacements
            .insert("acctnum".to_owned(), "9988-PRIVATE-7766".to_owned());
        settings
            .paste_rules
            .insert("ConfidentialCRM.exe".to_owned(), "typing".to_owned());
        let terms = personal_terms_from_settings(&settings);
        let scrubber = Scrubber::with_values(
            r"C:\Users\alice",
            r"C:\Users\alice\AppData\Roaming\Eqho",
            r"D:\PrivateModels\Eqho",
            &terms,
            "alice",
            "ALICE-WORKSTATION",
        );

        let raw = r#"panic at C:\Users\alice\AppData\Roaming\Eqho\settings.json on ALICE-WORKSTATION: failed for DrKowalski and 9988-PRIVATE-7766 in ConfidentialCRM.exe loading D:\PrivateModels\Eqho\ggml.bin from C:\Users\alice\.cargo\registry\src\index.crates.io-abc\slint-1.19.0\src\lib.rs and D:\dev\eqho\rust\apps\eqho\eqho-app\src\app.rs and /home/bob/notes.txt"#;
        let scrubbed = scrubber.scrub(raw);

        for forbidden in [
            "alice",
            "ALICE-WORKSTATION",
            "DrKowalski",
            "SecretProjectX",
            "9988-PRIVATE-7766",
            "ConfidentialCRM.exe",
            "PrivateModels",
            "/home/bob/notes.txt",
        ] {
            assert!(
                !scrubbed
                    .to_ascii_lowercase()
                    .contains(&forbidden.to_ascii_lowercase()),
                "forbidden token {forbidden:?} survived scrubbing: {scrubbed}"
            );
        }
        assert!(scrubbed.contains("<data>"));
        assert!(scrubbed.contains("<models>"));
        assert!(scrubbed.contains("<host>"));
        assert!(scrubbed.contains("<redacted>"));
        assert!(scrubbed.contains("slint-1.19.0/src/lib.rs"));
        assert!(scrubbed.contains("apps/eqho/eqho-app/src/app.rs"));
        assert!(scrubbed.contains("<path>"));
    }

    #[test]
    fn storage_enforces_5_report_cap_32kb_limit_30day_expiry_and_loop_guard() {
        set_consent_mirror(CrashReportsConsent::Ask);
        let dir = temp_dir("limits");
        let store = CrashStore::new(&dir);

        // 1. 32 KB size bound truncates huge stack/message cleanly.
        let mut huge = CrashReport::new(CrashKind::Panic, 10_000);
        huge.message = "X".repeat(64 * 1024);
        huge.frames = (0..500)
            .map(|i| CrashFrame::new(format!("eqho_app::fn_{i}"), true))
            .collect();
        let bounded = huge.to_bounded_json();
        assert!(bounded.len() <= MAX_REPORT_BYTES);
        assert!(serde_json::from_str::<CrashReport>(&bounded).is_ok());

        // 2. Max 5 pending reports (spaced 20 min apart so loop guard does not fire).
        let base_ts = 1_760_000_000_i64;
        for i in 0..7_i64 {
            let mut r = CrashReport::new(CrashKind::Panic, base_ts + i * 1200);
            r.message = format!("crash {i}");
            assert!(store.save_report(&r));
        }
        let pending = store.pending_reports_at(base_ts + 7 * 1200);
        assert_eq!(pending.len(), MAX_PENDING_REPORTS);
        assert_eq!(pending[0].message, "crash 2");
        assert_eq!(pending[4].message, "crash 6");

        // 3. 30-day TTL deletes expired reports.
        let expired = store.pending_reports_at(base_ts + 7 * 1200 + MAX_AGE_SECS + 10);
        assert!(expired.is_empty());

        // 4. Crash-loop guard: 3 crashes inside 10 min stay; the 4th collapses to only the first.
        for i in 0..3_i64 {
            let mut r = CrashReport::new(CrashKind::Panic, base_ts + 50_000 + i * 10);
            r.message = format!("burst {i}");
            assert!(store.save_report(&r));
        }
        assert_eq!(store.pending_reports_at(base_ts + 50_100).len(), 3);
        let mut r4 = CrashReport::new(CrashKind::Panic, base_ts + 50_030);
        r4.message = "burst 3".to_owned();
        assert!(store.save_report(&r4));
        let after_burst = store.pending_reports_at(base_ts + 50_500);
        assert_eq!(after_burst.len(), 1);
        assert_eq!(after_burst[0].message, "burst 0");

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn exception_event_matches_preview_and_never_uses_analytics_id() {
        let mut r = CrashReport::new(CrashKind::Panic, 1_764_230_400);
        r.report_id = "0f1e2d3c-4b5a-4978-8796-a5b4c3d2e1f0".to_owned();
        r.message = "index out of bounds".to_owned();
        r.location = "apps/eqho/eqho-app/src/app.rs:42:5".to_owned();
        r.build_id = Some("12345678-90AB-CDEF-1122-334455667788-1".to_owned());
        let mut frame = CrashFrame::new("eqho_app::app::tick".to_owned(), true);
        frame.filename = Some("apps/eqho/eqho-app/src/app.rs".to_owned());
        frame.lineno = Some(42);
        frame.colno = Some(5);
        r.frames = vec![frame];

        let event = exception_event_json(&r);
        let preview = preview_text(&r);
        let reparsed: serde_json::Value = serde_json::from_str(&preview).unwrap();
        assert_eq!(event, reparsed);
        assert_eq!(event["event"], "$exception");
        assert_eq!(event["distinct_id"], r.report_id);
        assert_eq!(event["properties"]["$lib"], "eqho");
        assert_eq!(event["properties"]["$process_person_profile"], false);
        assert_eq!(event["properties"]["$geoip_disable"], true);
        assert_eq!(event["properties"]["$ip"], serde_json::Value::Null);
        assert_eq!(
            event["properties"]["build_id"],
            "12345678-90AB-CDEF-1122-334455667788-1"
        );
    }

    #[test]
    fn converts_native_raw_records_and_deletes_raw_file() {
        set_consent_mirror(CrashReportsConsent::Ask);
        let dir = temp_dir("native_raw");
        let store = CrashStore::new(&dir);
        fs::create_dir_all(store.crashes_dir()).unwrap();
        let line = native_record_line(
            0xC000_0005,
            0x7ff6_1234,
            &["Eqho.exe+0x1234".to_owned(), "ntdll.dll+0x99".to_owned()],
        );
        fs::write(
            store.crashes_dir().join(NATIVE_RAW_FILE_NAME),
            format!("{line}\nmalformed line\n"),
        )
        .unwrap();

        let scrubber = Scrubber::with_values("", "", "", &[], "", "");
        let converted = convert_native_raw(&store, &scrubber, 1_764_230_400);
        assert_eq!(converted, 1);
        assert!(!store.crashes_dir().join(NATIVE_RAW_FILE_NAME).exists());

        let pending = store.pending_reports_at(1_764_230_410);
        assert_eq!(pending.len(), 1);
        assert_eq!(pending[0].kind, CrashKind::Native);
        assert!(pending[0].message.contains("EXCEPTION_ACCESS_VIOLATION"));
        assert_eq!(exception_type(&pending[0]), "EXCEPTION_ACCESS_VIOLATION");
        assert_eq!(pending[0].frames.len(), 2);
        assert_eq!(pending[0].frames[0].module.as_deref(), Some("Eqho.exe"));

        let _ = fs::remove_dir_all(&dir);
    }
}
