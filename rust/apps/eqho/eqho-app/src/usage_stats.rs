//! Anonymous, opt-in daily summary usage statistics for Eqho.
//!
//! Nothing is sent until the user explicitly opts in. The whole feature is inert in builds
//! compiled without `EQHO_POSTHOG_KEY` ([`build_key`] is `None`): no thread, no network,
//! no `usage-stats.json`, and [`is_available`] is `false` so Settings and Onboarding hide the
//! opt-in toggle.
//!
//! Only two event names are ever sent:
//! - `usage_stats_enabled` (once per opt-in, coarse environment properties only).
//! - `daily_summary` (at most once per full local calendar day strictly after opt-in and
//!   strictly before today, capped at the 14 most recent due days per batch).
//!
//! Consent lives in `settings.json` (`analytics_enabled`); the random install ID and pending
//! day buckets live only in `<data_dir>/usage-stats.json`. Turning analytics off immediately
//! deletes `usage-stats.json` (install ID and all pending days gone). Re-enabling starts fresh
//! with a brand-new random UUID v4 install ID.

use std::collections::BTreeMap;
use std::fs;
use std::io;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::thread::park_timeout;

use damt_platform::Clock;
use eqho_core::modelpick::HardwareTier;
use eqho_core::modelstore::MODELS;
use eqho_core::proofread::PROOFREAD_MODELS;
use eqho_core::settings::{LANGUAGE_TIERS, Settings, VOLUME_DUCK_OPTIONS};
use eqho_engine::DictationSessionStats;
use jiff::civil::Date;
use jiff::tz::TimeZone;
use serde::{Deserialize, Serialize};

use crate::license::{LICENSE_CACHE_FILE_NAME, LicenseCache, LicenseState};
use crate::posthog::{
    NAMESPACE_DNS, post_batch, uuid_v4, uuid_v5, uuid_v5_bytes,
};

pub use crate::posthog::{
    BUILD_HOST, BUILD_KEY, Batch, DEFAULT_ENDPOINT, INITIAL_DELAY, REQUEST_TIMEOUT, RETRY_DELAY,
    SenderConfig, SenderHandle, SubmitOutcome, build_endpoint, build_key, is_available,
};

/// Name of the daily summary event.
pub const DAILY_EVENT: &str = "daily_summary";

/// Name of the one-time opt-in event.
pub const ENABLED_EVENT: &str = "usage_stats_enabled";

/// Maximum number of full past days sent per batch; older due days are skipped, not sent.
pub const MAX_DUE_DAYS: usize = 14;

/// Maximum local retention window for unsent daily buckets (days).
const MAX_LOCAL_RETENTION_DAYS: i64 = 30;

/// File name of the install record and pending day counters (`usage-stats.json`).
pub const RECORD_FILE_NAME: &str = "usage-stats.json";

/// Non-Store builds report `"none"` for the `license` property.
const NON_STORE_LICENSE: &str = "none";

/// Eqho UI language tag (English-only today).
const UI_LANGUAGE_TAG: &str = "en";

/// One local day's anonymous, content-free activity counts.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct DailyCounters {
    pub dictations: u32,
    pub dictations_batch: u32,
    pub dictations_live: u32,
    pub dictations_gpu: u32,
    pub dictations_cpu: u32,
    pub dictations_proofread: u32,
    pub dictations_by_language: BTreeMap<String, u32>,
    pub dictations_by_model: BTreeMap<String, u32>,
    pub paste_failed: u32,
    pub recovered: u32,
    pub models_downloaded: u32,
    /// Accumulated active seconds inside Eqho (dictation sessions + open Dashboard).
    pub active_seconds: u64,
}

impl DailyCounters {
    /// Whole active minutes rounded to the nearest minute.
    #[must_use]
    pub const fn active_minutes(&self) -> u32 {
        let mins = self.active_seconds.saturating_add(30) / 60;
        if mins > u32::MAX as u64 {
            u32::MAX
        } else {
            mins as u32
        }
    }
}

/// Persisted install record and pending daily counters (`usage-stats.json`).
/// Deleted immediately when the user turns usage analytics off.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UsageStatsRecord {
    /// JSON schema version (currently `1`).
    pub schema_version: i32,
    /// Random UUID v4 install ID (no person or hardware data).
    pub install_id: String,
    /// Local calendar date the user opted in. Nothing on or before this date is ever sent.
    pub opted_in_date: Date,
    /// Last local date whose `daily_summary` was accepted by the server.
    #[serde(default)]
    pub last_sent_date: Option<Date>,
    /// Whether the one-time `usage_stats_enabled` event was accepted by the server.
    #[serde(default)]
    pub enabled_event_sent: bool,
    /// Pending local day buckets keyed by `YYYY-MM-DD` date.
    #[serde(default)]
    pub days: BTreeMap<Date, DailyCounters>,
}

impl UsageStatsRecord {
    const SCHEMA_VERSION: i32 = 1;

    fn new(today: Date) -> Self {
        Self {
            schema_version: Self::SCHEMA_VERSION,
            install_id: uuid_v4(),
            opted_in_date: today,
            last_sent_date: None,
            enabled_event_sent: false,
            days: BTreeMap::new(),
        }
    }

    fn prune(&mut self, today: Date) {
        let opted_in = self.opted_in_date;
        let last_sent = self.last_sent_date;
        self.days.retain(|day, _| {
            if *day <= opted_in {
                return false;
            }
            if let Some(last) = last_sent
                && *day <= last
            {
                return false;
            }
            if *day < today && days_since(today, *day) > MAX_LOCAL_RETENTION_DAYS {
                return false;
            }
            true
        });
    }
}

/// Selects which days are due for sending, oldest first.
///
/// A day qualifies when it is strictly after `opted_in_date`, strictly before `today`, and
/// (when present) strictly after `last_sent_date`. At most [`MAX_DUE_DAYS`] most recent
/// qualify; older ones are skipped, not sent.
#[must_use]
pub fn select_due_days(
    opted_in_date: Date,
    last_sent_date: Option<Date>,
    today: Date,
    candidate_days: &[Date],
) -> Vec<Date> {
    let mut due: Vec<Date> = candidate_days
        .iter()
        .copied()
        .filter(|day| *day > opted_in_date && *day < today)
        .filter(|day| last_sent_date.is_none_or(|last| *day > last))
        .collect();
    due.sort_unstable();
    due.dedup();
    if due.len() > MAX_DUE_DAYS {
        let excess = due.len() - MAX_DUE_DAYS;
        due.drain(..excess);
    }
    due
}

/// Coarse, anonymous environment slice included on both `usage_stats_enabled` and `daily_summary`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Environment {
    pub platform: &'static str,
    /// Coarse OS version: Windows `10.0.26100`, macOS `15.2`, Linux kernel `major.minor`.
    pub os_version: String,
    pub app_version: &'static str,
    pub channel: &'static str,
    pub license: &'static str,
    pub ui_language: &'static str,
    /// OS locale tag, e.g. `en-US` or `bg-BG`.
    pub locale: String,
}

impl Environment {
    /// Gathers the coarse environment slice from the OS and current license tag.
    #[must_use]
    pub fn gather(license: &'static str) -> Self {
        Self {
            platform: platform_tag(),
            os_version: os_version(),
            app_version: env!("EQHO_DISPLAY_VERSION"),
            channel: channel_tag(),
            license,
            ui_language: UI_LANGUAGE_TAG,
            locale: os_locale(),
        }
    }
}

/// Coarse platform tag (`"windows"`, `"linux"`, `"macos"`, or `"other"`).
#[must_use]
pub const fn platform_tag() -> &'static str {
    if cfg!(target_os = "windows") {
        "windows"
    } else if cfg!(target_os = "linux") {
        "linux"
    } else if cfg!(target_os = "macos") {
        "macos"
    } else {
        "other"
    }
}

/// Coarse distribution channel tag:
/// - Windows: `"store"` (Microsoft Store build) or `"direct"`
/// - Linux: `"flatpak"`, `"appimage"`, or `"linux"`
/// - macOS: `"macos"`
#[must_use]
pub fn channel_tag() -> &'static str {
    if cfg!(target_os = "windows") {
        if cfg!(feature = "store") {
            "store"
        } else {
            "direct"
        }
    } else if cfg!(target_os = "linux") {
        static LINUX_CHANNEL: OnceLock<&'static str> = OnceLock::new();
        LINUX_CHANNEL.get_or_init(|| {
            let is_flatpak = std::env::var_os("FLATPAK_ID").is_some_and(|v| !v.is_empty())
                || Path::new("/.flatpak-info").exists();
            if is_flatpak {
                "flatpak"
            } else if std::env::var_os("APPIMAGE").is_some_and(|v| !v.is_empty()) {
                "appimage"
            } else {
                "linux"
            }
        })
    } else if cfg!(target_os = "macos") {
        "macos"
    } else {
        "other"
    }
}

/// Coarse OS version, never containing host or user names.
#[must_use]
pub fn os_version() -> String {
    if cfg!(target_os = "windows") {
        windows_version().unwrap_or_else(|| "unknown".to_owned())
    } else if cfg!(target_os = "linux") {
        linux_version()
    } else if cfg!(target_os = "macos") {
        macos_version().unwrap_or_else(|| "unknown".to_owned())
    } else {
        "unknown".to_owned()
    }
}

#[cfg(target_os = "windows")]
fn windows_version() -> Option<String> {
    use windows::Wdk::System::SystemServices::RtlGetVersion;
    use windows::Win32::System::SystemInformation::OSVERSIONINFOW;

    let mut info = OSVERSIONINFOW {
        dwOSVersionInfoSize: u32::try_from(size_of::<OSVERSIONINFOW>()).ok()?,
        ..Default::default()
    };
    // SAFETY: `info` is a valid, properly sized OSVERSIONINFOW struct for the duration of the call.
    let status = unsafe { RtlGetVersion(&mut info) };
    if status.is_ok() {
        Some(format!(
            "{}.{}.{}",
            info.dwMajorVersion, info.dwMinorVersion, info.dwBuildNumber
        ))
    } else {
        None
    }
}

#[cfg(not(target_os = "windows"))]
fn windows_version() -> Option<String> {
    None
}

/// Linux kernel `major.minor` only.
fn linux_version() -> String {
    let release = fs::read_to_string("/proc/sys/kernel/osrelease").unwrap_or_default();
    parse_major_minor(&release).unwrap_or_else(|| "unknown".to_owned())
}

#[cfg(target_os = "macos")]
fn macos_version() -> Option<String> {
    static MACOS_VER: OnceLock<Option<String>> = OnceLock::new();
    MACOS_VER
        .get_or_init(|| {
            let output = std::process::Command::new("sw_vers")
                .arg("-productVersion")
                .output()
                .ok()?;
            if !output.status.success() {
                return None;
            }
            let text = String::from_utf8_lossy(&output.stdout);
            parse_major_minor(&text)
        })
        .clone()
}

#[cfg(not(target_os = "macos"))]
fn macos_version() -> Option<String> {
    None
}

fn parse_major_minor(raw: &str) -> Option<String> {
    let mut parts = raw.trim().split('.');
    let major = parts.next()?.trim();
    let minor = parts.next()?.trim();
    if major.is_empty()
        || minor.is_empty()
        || !major.chars().all(|c| c.is_ascii_digit())
        || !minor.chars().all(|c| c.is_ascii_digit())
    {
        return None;
    }
    Some(format!("{major}.{minor}"))
}

/// OS locale tag (e.g. `en-US`, `bg-BG`).
fn os_locale() -> String {
    if cfg!(target_os = "windows")
        && let Some(tag) = windows_locale()
    {
        return tag;
    }
    if cfg!(target_os = "macos")
        && let Some(tag) = macos_locale()
    {
        return tag;
    }
    for key in ["LC_ALL", "LC_MESSAGES", "LANG"] {
        if let Some(tag) = std::env::var(key).ok().and_then(|v| normalize_locale(&v)) {
            return tag;
        }
    }
    "unknown".to_owned()
}

#[cfg(target_os = "windows")]
fn windows_locale() -> Option<String> {
    use windows::Win32::Globalization::GetUserDefaultLocaleName;

    let mut buffer = [0u16; 85];
    // SAFETY: `buffer` is a valid 85-element UTF-16 buffer per the Win32 API contract.
    let copied = unsafe { GetUserDefaultLocaleName(&mut buffer) };
    if copied <= 0 {
        return None;
    }
    let end = buffer.iter().position(|&c| c == 0).unwrap_or(buffer.len());
    let raw = String::from_utf16(&buffer[..end]).ok()?;
    normalize_locale(&raw)
}

#[cfg(not(target_os = "windows"))]
fn windows_locale() -> Option<String> {
    None
}

#[cfg(target_os = "macos")]
fn macos_locale() -> Option<String> {
    static MACOS_LOCALE: OnceLock<Option<String>> = OnceLock::new();
    MACOS_LOCALE
        .get_or_init(|| {
            for key in ["LC_ALL", "LC_MESSAGES", "LANG"] {
                if let Some(tag) = std::env::var(key).ok().and_then(|v| normalize_locale(&v)) {
                    return Some(tag);
                }
            }
            let output = std::process::Command::new("defaults")
                .args(["read", "-g", "AppleLocale"])
                .output()
                .ok()?;
            if !output.status.success() {
                return None;
            }
            let raw = String::from_utf8_lossy(&output.stdout);
            normalize_locale(&raw)
        })
        .clone()
}

#[cfg(not(target_os = "macos"))]
fn macos_locale() -> Option<String> {
    None
}

/// Normalizes a POSIX or OS locale (`bg_BG.UTF-8`, `sr_RS@latin`) into a BCP-47-like tag.
#[must_use]
pub fn normalize_locale(raw: &str) -> Option<String> {
    let core = raw.split(['.', '@']).next()?.trim().replace('_', "-");
    if core.is_empty() || core == "C" || core == "POSIX" {
        return None;
    }
    Some(core)
}

/// Maps Store [`LicenseState`] to the coarse payload-safe tag.
#[must_use]
pub const fn license_tag(state: LicenseState) -> &'static str {
    match state {
        LicenseState::Full => "full",
        LicenseState::Trial { .. } => "trial",
        LicenseState::TrialExpired => "trial_ended",
        LicenseState::Unknown => "unknown",
    }
}

/// Maps coarse [`HardwareTier`] to a payload-safe tag (zero hardware model names or RAM/VRAM numbers).
#[must_use]
pub const fn hardware_tier_tag(tier: HardwareTier) -> &'static str {
    match tier {
        HardwareTier::GpuHigh => "gpu_high",
        HardwareTier::GpuMid => "gpu_mid",
        HardwareTier::GpuEntry => "gpu_entry",
        HardwareTier::CpuFast => "cpu_fast",
        HardwareTier::CpuLight => "cpu_light",
    }
}

/// Allow-lists a Whisper language code against Eqho's catalog (`"other"` fallback).
#[must_use]
pub fn sanitize_language_code(raw: &str) -> &'static str {
    let norm = raw.trim().to_ascii_lowercase();
    LANGUAGE_TIERS
        .iter()
        .find(|entry| entry.code == norm)
        .map_or("other", |entry| entry.code)
}

/// Allow-lists a speech model key against Eqho's catalog (`"other"` fallback).
#[must_use]
pub fn sanitize_speech_model(raw: &str) -> &'static str {
    let norm = raw.trim();
    MODELS
        .iter()
        .find(|m| m.key == norm)
        .map_or("other", |m| m.key)
}

/// Allow-lists a local proofreading model key (`"none"` when proofreading is disabled).
#[must_use]
pub fn sanitize_proofread_model(enabled: bool, raw: &str) -> &'static str {
    if !enabled {
        return "none";
    }
    let norm = raw.trim();
    PROOFREAD_MODELS
        .iter()
        .find(|m| m.key == norm)
        .map_or("other", |m| m.key)
}

#[must_use]
fn sanitize_delivery_mode(raw: &str) -> &'static str {
    if raw.trim().eq_ignore_ascii_case("live") {
        "live"
    } else {
        "batch"
    }
}

#[must_use]
fn sanitize_hotkey_mode(raw: &str) -> &'static str {
    if raw.trim().eq_ignore_ascii_case("hold") {
        "hold"
    } else {
        "toggle"
    }
}

#[must_use]
fn sanitize_volume_duck(raw: &str) -> &'static str {
    let norm = raw.trim().to_ascii_lowercase();
    VOLUME_DUCK_OPTIONS
        .iter()
        .find(|(k, _)| *k == norm)
        .map_or("off", |(k, _)| *k)
}

#[must_use]
fn sanitize_theme(raw: &str) -> &'static str {
    match raw.trim().to_ascii_lowercase().as_str() {
        "light" => "light",
        "dark" => "dark",
        _ => "system",
    }
}

#[must_use]
fn ui_zoom_percent(ui_scale: f64) -> i32 {
    if ui_scale.is_finite() {
        (ui_scale.clamp(1.0, 2.0) * 100.0).round() as i32
    } else {
        125
    }
}

/// Usage-stats manager owning `usage-stats.json` and the in-memory consent mirror.
#[derive(Clone)]
pub struct UsageStats {
    data_dir: PathBuf,
    clock: Arc<dyn Clock>,
    config: SenderConfig,
    hardware_tier: &'static str,
    record_lock: Arc<Mutex<()>>,
    /// In-memory mirror of `Settings::analytics_enabled`. Sender reads only this, never disk.
    consent_mirror: Arc<AtomicBool>,
}

impl std::fmt::Debug for UsageStats {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("UsageStats")
            .field("data_dir", &self.data_dir)
            .field("hardware_tier", &self.hardware_tier)
            .field("config", &self.config)
            .finish_non_exhaustive()
    }
}

impl UsageStats {
    /// Creates the manager for `data_dir` using the build-time key and endpoint.
    /// Returns `None` in builds without `EQHO_POSTHOG_KEY` (feature completely inert).
    #[must_use]
    pub fn from_build(
        data_dir: impl Into<PathBuf>,
        clock: Arc<dyn Clock>,
        hardware_tier: HardwareTier,
    ) -> Option<Self> {
        let config = SenderConfig::default();
        config.api_key.as_ref()?;
        Some(Self::with_config(data_dir, clock, hardware_tier, config))
    }

    /// Creates the manager with an explicit [`SenderConfig`] (tests and local probes).
    #[must_use]
    pub fn with_config(
        data_dir: impl Into<PathBuf>,
        clock: Arc<dyn Clock>,
        hardware_tier: HardwareTier,
        config: SenderConfig,
    ) -> Self {
        Self {
            data_dir: data_dir.into(),
            clock,
            config,
            hardware_tier: hardware_tier_tag(hardware_tier),
            record_lock: Arc::new(Mutex::new(())),
            consent_mirror: Arc::new(AtomicBool::new(false)),
        }
    }

    /// Returns `true` when this manager has a build-time API key.
    #[must_use]
    pub fn is_available(&self) -> bool {
        self.config.api_key.is_some()
    }

    /// Current in-memory consent mirror.
    #[must_use]
    pub fn is_enabled(&self) -> bool {
        self.consent_mirror.load(Ordering::Acquire)
    }

    /// Applies consent from the host's in-memory [`Settings`]:
    /// - `true`: ensures `usage-stats.json` exists (with a random install ID and `opted_in_date`)
    ///   and wakes the sender on a `false -> true` transition.
    /// - `false`: immediately deletes `usage-stats.json` (install ID and all pending days gone).
    pub fn apply_consent(&self, enabled: bool) {
        let was = self.consent_mirror.swap(enabled, Ordering::Release);
        {
            let _guard = self
                .record_lock
                .lock()
                .unwrap_or_else(|poisoned| poisoned.into_inner());
            if enabled {
                let _ = self.ensure_record(self.today());
            } else {
                let _ = fs::remove_file(self.record_path());
            }
        }
        if enabled && !was {
            wake_sender();
        }
    }

    /// Records one completed dictation session into today's bucket (no-op when disabled or on opt-in day).
    pub fn record_dictation(&self, stats: &DictationSessionStats) {
        let delivery = sanitize_delivery_mode(&stats.delivery_mode);
        let lang = sanitize_language_code(&stats.language);
        let mdl = sanitize_speech_model(&stats.model);
        let secs = if stats.duration_secs.is_finite() && stats.duration_secs > 0.0 {
            stats.duration_secs.round().clamp(0.0, 86_400.0) as u64
        } else {
            0
        };
        let used_gpu = stats.used_gpu;
        let proofread = stats.proofread;
        let paste_failed = stats.paste_failed;
        self.update_today(|day| {
            day.dictations = day.dictations.saturating_add(1);
            if delivery == "live" {
                day.dictations_live = day.dictations_live.saturating_add(1);
            } else {
                day.dictations_batch = day.dictations_batch.saturating_add(1);
            }
            if used_gpu {
                day.dictations_gpu = day.dictations_gpu.saturating_add(1);
            } else {
                day.dictations_cpu = day.dictations_cpu.saturating_add(1);
            }
            if proofread {
                day.dictations_proofread = day.dictations_proofread.saturating_add(1);
            }
            let lang_slot = day.dictations_by_language.entry(lang.to_owned()).or_insert(0);
            *lang_slot = lang_slot.saturating_add(1);
            let model_slot = day.dictations_by_model.entry(mdl.to_owned()).or_insert(0);
            *model_slot = model_slot.saturating_add(1);
            if paste_failed {
                day.paste_failed = day.paste_failed.saturating_add(1);
            }
            day.active_seconds = day.active_seconds.saturating_add(secs);
        });
    }

    /// Records one user recovery action (Paste-to-Previous or Copy Last Dictation).
    pub fn record_recovered(&self) {
        self.update_today(|day| {
            day.recovered = day.recovered.saturating_add(1);
        });
    }

    /// Records one completed speech or proofread model download.
    pub fn record_model_downloaded(&self) {
        self.update_today(|day| {
            day.models_downloaded = day.models_downloaded.saturating_add(1);
        });
    }

    /// Records Eqho-only active seconds (for example open Dashboard time).
    pub fn record_active_seconds(&self, seconds: u64) {
        if seconds == 0 {
            return;
        }
        let clamped = seconds.min(86_400);
        self.update_today(|day| {
            day.active_seconds = day.active_seconds.saturating_add(clamped);
        });
    }

    fn update_today(&self, mutate: impl FnOnce(&mut DailyCounters)) {
        if !self.is_available() || !self.is_enabled() {
            return;
        }
        let _guard = self
            .record_lock
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        if !self.is_enabled() {
            return;
        }
        let today = self.today();
        let Some(mut record) = self.load_record() else {
            return;
        };
        // Never store or send counts for the opt-in day itself (not a full day yet).
        if today <= record.opted_in_date {
            return;
        }
        mutate(record.days.entry(today).or_default());
        record.prune(today);
        let _ = self.save_record(&record);
    }

    /// Runs one send attempt. Releases `record_lock` during the HTTP POST so UI consent
    /// changes never block on network I/O, then re-checks consent and install ID before advancing.
    #[must_use]
    pub fn attempt(&self) -> AttemptOutcome {
        if self.config.api_key.is_none() || !self.is_enabled() {
            return AttemptOutcome::NothingDue;
        }
        let (record, due, include_enabled, events) = {
            let _guard = self
                .record_lock
                .lock()
                .unwrap_or_else(|poisoned| poisoned.into_inner());
            let today = self.today();
            let Some(record) = self.load_record() else {
                return AttemptOutcome::NothingDue;
            };
            let settings = Settings::load_from_path(&self.data_dir.join("settings.json"));
            let candidates: Vec<Date> = record.days.keys().copied().collect();
            let due = select_due_days(record.opted_in_date, record.last_sent_date, today, &candidates);
            let environment = Environment::gather(self.license_tag_now());
            let include_enabled = !record.enabled_event_sent;
            let mut events = Vec::new();
            if include_enabled {
                events.push(enabled_event_json(&record, &environment));
            }
            for date in &due {
                if let Some(day) = record.days.get(date) {
                    events.push(daily_event_json(
                        &record,
                        *date,
                        day,
                        &settings,
                        self.hardware_tier,
                        &environment,
                    ));
                }
            }
            if events.is_empty() {
                return AttemptOutcome::NothingDue;
            }
            (record, due, include_enabled, events)
        };

        let batch = Batch {
            api_key: self.config.api_key.as_deref().unwrap_or_default(),
            batch: &events,
        };
        match post_batch(&self.config, &batch) {
            SubmitOutcome::Accepted => (),
            SubmitOutcome::RejectedClient => return AttemptOutcome::RejectedClient,
            SubmitOutcome::RetryLater => return AttemptOutcome::RetryLater,
        }

        // Re-acquire lock and advance only if consent is still on and install ID is unchanged.
        {
            let _guard = self
                .record_lock
                .lock()
                .unwrap_or_else(|poisoned| poisoned.into_inner());
            if !self.is_enabled() {
                return AttemptOutcome::Sent;
            }
            let Some(mut advanced) = self.load_record() else {
                return AttemptOutcome::Sent;
            };
            if advanced.install_id != record.install_id {
                return AttemptOutcome::Sent;
            }
            advanced.last_sent_date = due.last().copied().or(advanced.last_sent_date);
            if include_enabled {
                advanced.enabled_event_sent = true;
            }
            advanced.prune(self.today());
            if let Err(err) = self.save_record(&advanced) {
                return AttemptOutcome::PersistFailed(err);
            }
        }
        AttemptOutcome::Sent
    }

    fn license_tag_now(&self) -> &'static str {
        if crate::license::STORE_FEATURE_ENABLED {
            let cache = LicenseCache::new(self.data_dir.join(LICENSE_CACHE_FILE_NAME));
            let now = self.clock.now().timestamp();
            cache
                .load()
                .map(|cached| license_tag(cached.state.resolve_at(now)))
                .unwrap_or("unknown")
        } else {
            NON_STORE_LICENSE
        }
    }

    /// Starts the background sender thread (~60s after start, then hourly).
    /// No thread is spawned when the build has no API key.
    #[must_use]
    pub fn start_sender(self: &Arc<Self>, error_log: damt_app::ErrorLog) -> SenderHandle {
        if self.config.api_key.is_none() {
            return SenderHandle::new(Arc::new(AtomicBool::new(false)), None);
        }
        let stop = Arc::new(AtomicBool::new(false));
        let manager = Arc::clone(self);
        let thread_stop = Arc::clone(&stop);
        let thread = std::thread::Builder::new()
            .name("eqho-usage-stats".to_owned())
            .spawn(move || sender_loop(manager, error_log, thread_stop))
            .ok();
        SenderHandle::new(stop, thread)
    }

    /// Path to `<data_dir>/usage-stats.json`.
    #[must_use]
    pub fn record_path(&self) -> PathBuf {
        self.data_dir.join(RECORD_FILE_NAME)
    }

    fn today(&self) -> Date {
        self.clock
            .now()
            .timestamp()
            .to_zoned_datetime(TimeZone::system())
            .date()
    }

    /// Loads `usage-stats.json`, returning `None` when missing, unreadable, or corrupt.
    #[must_use]
    pub fn load_record(&self) -> Option<UsageStatsRecord> {
        let raw = fs::read_to_string(self.record_path()).ok()?;
        serde_json::from_str::<UsageStatsRecord>(&raw).ok()
    }

    fn ensure_record(&self, today: Date) -> UsageStatsRecord {
        match self.load_record() {
            Some(record) => record,
            None => {
                let record = UsageStatsRecord::new(today);
                let _ = self.save_record(&record);
                record
            }
        }
    }

    /// Saves `record` atomically (`usage-stats.json.tmp` then rename).
    pub fn save_record(&self, record: &UsageStatsRecord) -> Result<(), io::Error> {
        let path = self.record_path();
        if let Some(parent) = path.parent()
            && !parent.as_os_str().is_empty()
        {
            fs::create_dir_all(parent)?;
        }
        let json = serde_json::to_string_pretty(record)
            .map_err(|err| io::Error::new(io::ErrorKind::InvalidData, err))?;
        let mut tmp = path.clone().into_os_string();
        tmp.push(".tmp");
        let tmp_path = PathBuf::from(tmp);
        fs::write(&tmp_path, json.as_bytes())?;
        fs::rename(&tmp_path, &path)?;
        Ok(())
    }
}

/// Outcome of one send attempt, deciding the sender thread's next cadence.
#[derive(Debug)]
pub enum AttemptOutcome {
    /// Batch accepted and local record advanced.
    Sent,
    /// Nothing was due (or no consent / no key); no network request was made.
    NothingDue,
    /// Network error, timeout, or HTTP 5xx: retry next hour.
    RetryLater,
    /// HTTP 4xx: server rejected the batch; log once and stop for this run.
    RejectedClient,
    /// Batch accepted, but local record failed to save; retry next hour.
    PersistFailed(io::Error),
}

impl PartialEq for AttemptOutcome {
    fn eq(&self, other: &Self) -> bool {
        matches!(
            (self, other),
            (Self::Sent, Self::Sent)
                | (Self::NothingDue, Self::NothingDue)
                | (Self::RetryLater, Self::RetryLater)
                | (Self::RejectedClient, Self::RejectedClient)
                | (Self::PersistFailed(_), Self::PersistFailed(_))
        )
    }
}

impl Eq for AttemptOutcome {}

fn sender_loop(manager: Arc<UsageStats>, error_log: damt_app::ErrorLog, stop: Arc<AtomicBool>) {
    let mut delay = manager.config.initial_delay;
    loop {
        park_timeout(delay);
        if stop.load(Ordering::Relaxed) {
            return;
        }
        match manager.attempt() {
            AttemptOutcome::Sent
            | AttemptOutcome::NothingDue
            | AttemptOutcome::RetryLater
            | AttemptOutcome::PersistFailed(_) => {
                delay = manager.config.retry_delay;
            }
            AttemptOutcome::RejectedClient => {
                // Log once for this run without any key or payload contents.
                error_log.log(
                    Some("usage_stats"),
                    "server rejected the usage-stats batch (HTTP 4xx); sending disabled for this run",
                );
                return;
            }
        }
    }
}

// --- Process-wide wiring for desktop app ---

static MANAGER: OnceLock<Arc<UsageStats>> = OnceLock::new();
static SENDER: OnceLock<SenderHandle> = OnceLock::new();

/// Installs the process-wide manager and sender handle (call once from desktop app startup).
pub fn install(manager: Arc<UsageStats>, sender: SenderHandle) {
    let _ = MANAGER.set(manager);
    let _ = SENDER.set(sender);
}

/// Returns the process-wide manager if installed (keyed build).
#[must_use]
pub fn global() -> Option<Arc<UsageStats>> {
    MANAGER.get().cloned()
}

/// Applies `settings.analytics_enabled` to the process-wide manager (no-op in keyless/isolated runs).
pub fn apply_consent_from_settings(settings: &Settings) {
    if let Some(manager) = global() {
        manager.apply_consent(settings.analytics_enabled);
    }
}

/// Wakes the background sender thread early.
pub fn wake_sender() {
    if let Some(sender) = SENDER.get() {
        sender.wake();
    }
}

/// Desktop app startup helper: creates manager + starts sender thread when a build-time key exists.
#[must_use]
pub fn start_from_build(
    data_dir: PathBuf,
    clock: Arc<dyn Clock>,
    hardware_tier: HardwareTier,
    error_log: damt_app::ErrorLog,
) -> Option<Arc<UsageStats>> {
    let manager = Arc::new(UsageStats::from_build(data_dir, clock, hardware_tier)?);
    let sender = manager.start_sender(error_log);
    let stored = Arc::clone(&manager);
    install(manager, sender);
    Some(stored)
}

/// Convenience hook: record one completed dictation session (no-op when disabled/keyless).
pub fn record_dictation(stats: &DictationSessionStats) {
    if let Some(manager) = global() {
        manager.record_dictation(stats);
    }
}

/// Convenience hook: record one recovery action (no-op when disabled/keyless).
pub fn record_recovered() {
    if let Some(manager) = global() {
        manager.record_recovered();
    }
}

/// Convenience hook: record one model download completion (no-op when disabled/keyless).
pub fn record_model_downloaded() {
    if let Some(manager) = global() {
        manager.record_model_downloaded();
    }
}

/// Convenience hook: record Eqho active seconds (no-op when disabled/keyless).
pub fn record_active_seconds(seconds: u64) {
    if let Some(manager) = global() {
        manager.record_active_seconds(seconds);
    }
}

// --- Event payload serialization (strict allow-listed fields only) ---

#[derive(Debug, Serialize)]
struct CaptureEvent {
    event: &'static str,
    distinct_id: String,
    uuid: String,
    timestamp: String,
    properties: serde_json::Value,
}

/// Namespace UUID v5 for Eqho usage-stats event deduplication.
#[must_use]
pub fn event_namespace() -> [u8; 16] {
    uuid_v5_bytes(&NAMESPACE_DNS, b"eqho-usage-stats")
}

/// Deterministic UUID v5 for one `daily_summary` event so retries deduplicate server-side.
#[must_use]
pub fn daily_event_uuid(install_id: &str, date: Date) -> String {
    let name = format!("{install_id}:daily_summary:{date}");
    uuid_v5(&event_namespace(), name.as_bytes())
}

/// Deterministic UUID v5 for the one-time `usage_stats_enabled` event.
#[must_use]
pub fn enabled_event_uuid(install_id: &str) -> String {
    let name = format!("{install_id}:usage_stats_enabled");
    uuid_v5(&event_namespace(), name.as_bytes())
}

/// Noon UTC timestamp (`YYYY-MM-DDT12:00:00Z`) so no exact usage time of day is ever sent.
#[must_use]
pub fn event_timestamp(date: Date) -> String {
    date.to_datetime(jiff::civil::time(12, 0, 0, 0))
        .to_zoned_datetime(TimeZone::UTC)
        .map(|zoned| zoned.timestamp().to_string())
        .unwrap_or_else(|_| "1970-01-01T12:00:00Z".to_owned())
}

fn base_properties(environment: &Environment) -> serde_json::Value {
    serde_json::json!({
        "$process_person_profile": false,
        "$geoip_disable": true,
        "$lib": "eqho",
        "platform": environment.platform,
        "os_version": environment.os_version,
        "app_version": environment.app_version,
        "channel": environment.channel,
        "license": environment.license,
        "ui_language": environment.ui_language,
        "locale": environment.locale,
    })
}

fn merge_properties(base: serde_json::Value, extra: serde_json::Value) -> serde_json::Value {
    let mut properties = base;
    if let (Some(target), Some(extensions)) = (properties.as_object_mut(), extra.as_object()) {
        for (key, value) in extensions {
            target.insert(key.clone(), value.clone());
        }
    }
    properties
}

/// Builds the JSON for one day's `daily_summary` event.
///
/// Pure function. Only allow-listed counts, coarse hardware tier, and coarse settings reach
/// the payload; audio, dictated text, lengths, history, custom vocabulary, replacements,
/// clipboard, window titles, paths, and hotkey strings are never included.
#[must_use]
pub fn daily_event_json(
    record: &UsageStatsRecord,
    date: Date,
    day: &DailyCounters,
    settings: &Settings,
    hardware_tier: &'static str,
    environment: &Environment,
) -> serde_json::Value {
    let mut sanitized_langs: BTreeMap<&'static str, u32> = BTreeMap::new();
    for (lang, count) in &day.dictations_by_language {
        if *count > 0 {
            let key = sanitize_language_code(lang);
            let slot = sanitized_langs.entry(key).or_insert(0);
            *slot = slot.saturating_add(*count);
        }
    }

    let mut sanitized_models: BTreeMap<&'static str, u32> = BTreeMap::new();
    for (model, count) in &day.dictations_by_model {
        if *count > 0 {
            let key = sanitize_speech_model(model);
            let slot = sanitized_models.entry(key).or_insert(0);
            *slot = slot.saturating_add(*count);
        }
    }

    let properties = merge_properties(
        base_properties(environment),
        serde_json::json!({
            "dictations": day.dictations,
            "dictations_batch": day.dictations_batch,
            "dictations_live": day.dictations_live,
            "dictations_gpu": day.dictations_gpu,
            "dictations_cpu": day.dictations_cpu,
            "dictations_proofread": day.dictations_proofread,
            "dictations_by_language": sanitized_langs,
            "dictations_by_model": sanitized_models,
            "paste_failed": day.paste_failed,
            "recovered": day.recovered,
            "models_downloaded": day.models_downloaded,
            "active_minutes": day.active_minutes(),
            "hardware_tier": hardware_tier,
            "model": sanitize_speech_model(&settings.model_size),
            "delivery_mode": sanitize_delivery_mode(&settings.delivery_mode),
            "hotkey_mode": sanitize_hotkey_mode(&settings.hotkey_mode),
            "auto_format": settings.format_cleanup,
            "voice_commands": settings.voice_commands,
            "live_text_preview": settings.overlay_show_text,
            "volume_duck": sanitize_volume_duck(&settings.volume_duck),
            "paste_mode": if settings.auto_paste { "auto" } else { "clipboard" },
            "start_at_login": settings.start_with_windows,
            "ui_zoom": ui_zoom_percent(settings.ui_scale),
            "theme": sanitize_theme(&settings.theme),
            "proofread_enabled": settings.proofread_enabled,
            "proofread_model": sanitize_proofread_model(settings.proofread_enabled, &settings.proofread_model),
            "days_since_opt_in": days_since(date, record.opted_in_date),
        }),
    );

    serde_json::to_value(CaptureEvent {
        event: DAILY_EVENT,
        distinct_id: record.install_id.clone(),
        uuid: daily_event_uuid(&record.install_id, date),
        timestamp: event_timestamp(date),
        properties,
    })
    .unwrap_or_default()
}

/// Builds the JSON for the one-time `usage_stats_enabled` event (base properties only).
#[must_use]
pub fn enabled_event_json(
    record: &UsageStatsRecord,
    environment: &Environment,
) -> serde_json::Value {
    let properties = base_properties(environment);
    serde_json::to_value(CaptureEvent {
        event: ENABLED_EVENT,
        distinct_id: record.install_id.clone(),
        uuid: enabled_event_uuid(&record.install_id),
        timestamp: event_timestamp(record.opted_in_date),
        properties,
    })
    .unwrap_or_default()
}

fn days_since(date: Date, opted_in_date: Date) -> i64 {
    date.since((jiff::Unit::Day, opted_in_date))
        .map(|span| i64::from(span.get_days()))
        .unwrap_or(0)
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use jiff::civil::{Date, date};

    use super::*;

    #[test]
    fn day_selection_sends_only_full_days_after_opt_in() {
        let opted_in = date(2026, 11, 10);
        let today = date(2026, 11, 14);
        let candidates = vec![
            date(2026, 11, 8),
            date(2026, 11, 10),
            date(2026, 11, 11),
            date(2026, 11, 12),
            date(2026, 11, 13),
            date(2026, 11, 14),
        ];
        assert_eq!(
            select_due_days(opted_in, None, today, &candidates),
            vec![date(2026, 11, 11), date(2026, 11, 12), date(2026, 11, 13)]
        );
    }

    #[test]
    fn day_selection_respects_last_sent_and_caps_at_14() {
        let opted_in = date(2026, 10, 1);
        let today = date(2026, 11, 16);
        let candidates: Vec<Date> = (1..=15)
            .map(|d| date(2026, 11, d))
            .chain([date(2026, 11, 16)])
            .collect();
        let expected: Vec<Date> = (2..=15).map(|d| date(2026, 11, d)).collect();
        assert_eq!(select_due_days(opted_in, None, today, &candidates), expected);

        let after_last: Vec<Date> = (11..=15).map(|d| date(2026, 11, d)).collect();
        assert_eq!(
            select_due_days(opted_in, Some(date(2026, 11, 10)), today, &candidates),
            after_last
        );
    }

    #[test]
    fn fresh_opt_in_sends_nothing_on_day_zero() {
        let today = date(2026, 11, 10);
        assert!(select_due_days(today, None, today, &[today]).is_empty());
    }

    #[test]
    fn daily_events_use_golden_deterministic_uuids_and_noon_utc() {
        let id = "11111111-1111-4111-8111-111111111111";
        assert_eq!(
            daily_event_uuid(id, date(2026, 11, 20)),
            "192ddb35-988a-5909-9864-c52980fcf97f"
        );
        assert_eq!(
            enabled_event_uuid(id),
            "447fbcea-ffd8-514a-8c23-5d48378991cf"
        );
        assert_eq!(event_timestamp(date(2026, 11, 20)), "2026-11-20T12:00:00Z");
        assert_ne!(
            daily_event_uuid(id, date(2026, 11, 20)),
            daily_event_uuid(id, date(2026, 11, 21))
        );
    }

    #[test]
    fn golden_daily_event_has_exact_fields_and_blocks_all_sensitive_sentinels() {
        let install_id = "11111111-1111-4111-8111-111111111111";
        let record = UsageStatsRecord {
            schema_version: 1,
            install_id: install_id.to_owned(),
            opted_in_date: date(2026, 11, 19),
            last_sent_date: None,
            enabled_event_sent: true,
            days: BTreeMap::new(),
        };

        let mut by_lang = BTreeMap::new();
        by_lang.insert("en".to_owned(), 7);
        by_lang.insert("bg".to_owned(), 2);
        // Arbitrary rogue key must collapse to "other":
        by_lang.insert("SecretSpokenWord".to_owned(), 1);

        let mut by_model = BTreeMap::new();
        by_model.insert("large-v3-turbo-q5".to_owned(), 9);
        // Rogue custom path must collapse to "other":
        by_model.insert(r"C:\Users\alice\secret.bin".to_owned(), 1);

        let day = DailyCounters {
            dictations: 10,
            dictations_batch: 8,
            dictations_live: 2,
            dictations_gpu: 9,
            dictations_cpu: 1,
            dictations_proofread: 6,
            dictations_by_language: by_lang,
            dictations_by_model: by_model,
            paste_failed: 1,
            recovered: 1,
            models_downloaded: 2,
            active_seconds: 515, // rounds to 9 minutes
        };

        let mut settings = Settings {
            model_size: "large-v3-turbo-q5".to_owned(),
            delivery_mode: "batch".to_owned(),
            hotkey: "ctrl+alt+f9".to_owned(),
            hotkey_mode: "hold".to_owned(),
            format_cleanup: true,
            voice_commands: true,
            overlay_show_text: true,
            volume_duck: "25%".to_owned(),
            auto_paste: true,
            start_with_windows: true,
            ui_scale: 1.25,
            theme: "dark".to_owned(),
            proofread_enabled: true,
            proofread_model: "qwen3-1.7b".to_owned(),
            initial_prompt: "TopSecretVocabToken, PrivateProjectName".to_owned(),
            model_dir: r"C:\Users\alice\PrivateModels".to_owned(),
            ..Settings::default()
        };
        settings
            .replacements
            .insert("SecretShortcut".to_owned(), "SecretExpansion".to_owned());
        settings
            .paste_rules
            .insert("PrivateBankApp.exe".to_owned(), "typing".to_owned());

        let environment = Environment {
            platform: "windows",
            os_version: "10.0.26100".to_owned(),
            app_version: "0.9.6",
            channel: "direct",
            license: "none",
            ui_language: "en",
            locale: "en-US".to_owned(),
        };

        let event = daily_event_json(
            &record,
            date(2026, 11, 20),
            &day,
            &settings,
            "gpu_high",
            &environment,
        );

        let expected: serde_json::Value = serde_json::from_str(
            r#"{
              "event": "daily_summary",
              "distinct_id": "11111111-1111-4111-8111-111111111111",
              "uuid": "192ddb35-988a-5909-9864-c52980fcf97f",
              "timestamp": "2026-11-20T12:00:00Z",
              "properties": {
                "$process_person_profile": false,
                "$geoip_disable": true,
                "$lib": "eqho",
                "platform": "windows",
                "os_version": "10.0.26100",
                "app_version": "0.9.6",
                "channel": "direct",
                "license": "none",
                "ui_language": "en",
                "locale": "en-US",
                "dictations": 10,
                "dictations_batch": 8,
                "dictations_live": 2,
                "dictations_gpu": 9,
                "dictations_cpu": 1,
                "dictations_proofread": 6,
                "dictations_by_language": {
                  "bg": 2,
                  "en": 7,
                  "other": 1
                },
                "dictations_by_model": {
                  "large-v3-turbo-q5": 9,
                  "other": 1
                },
                "paste_failed": 1,
                "recovered": 1,
                "models_downloaded": 2,
                "active_minutes": 9,
                "hardware_tier": "gpu_high",
                "model": "large-v3-turbo-q5",
                "delivery_mode": "batch",
                "hotkey_mode": "hold",
                "auto_format": true,
                "voice_commands": true,
                "live_text_preview": true,
                "volume_duck": "25%",
                "paste_mode": "auto",
                "start_at_login": true,
                "ui_zoom": 125,
                "theme": "dark",
                "proofread_enabled": true,
                "proofread_model": "qwen3-1.7b",
                "days_since_opt_in": 1
              }
            }"#,
        )
        .unwrap();
        assert_eq!(event, expected);

        let serialized = event.to_string().to_ascii_lowercase();
        for forbidden in [
            "topsecretvocabtoken",
            "privateprojectname",
            "secretshortcut",
            "secretexpansion",
            "privatebankapp",
            "secretspokenword",
            "alice",
            "privatemodels",
            "ctrl+alt+f9",
            "initial_prompt",
            "replacements",
            "paste_rules",
        ] {
            assert!(
                !serialized.contains(forbidden),
                "forbidden token {forbidden:?} leaked into daily_summary payload"
            );
        }
    }

    #[test]
    fn golden_enabled_event_has_base_properties_only() {
        let record = UsageStatsRecord {
            schema_version: 1,
            install_id: "11111111-1111-4111-8111-111111111111".to_owned(),
            opted_in_date: date(2026, 11, 19),
            last_sent_date: None,
            enabled_event_sent: false,
            days: BTreeMap::new(),
        };
        let environment = Environment {
            platform: "linux",
            os_version: "6.8".to_owned(),
            app_version: "0.9.6",
            channel: "appimage",
            license: "none",
            ui_language: "en",
            locale: "en-GB".to_owned(),
        };

        let event = enabled_event_json(&record, &environment);
        let expected: serde_json::Value = serde_json::from_str(
            r#"{
              "event": "usage_stats_enabled",
              "distinct_id": "11111111-1111-4111-8111-111111111111",
              "uuid": "447fbcea-ffd8-514a-8c23-5d48378991cf",
              "timestamp": "2026-11-19T12:00:00Z",
              "properties": {
                "$process_person_profile": false,
                "$geoip_disable": true,
                "$lib": "eqho",
                "platform": "linux",
                "os_version": "6.8",
                "app_version": "0.9.6",
                "channel": "appimage",
                "license": "none",
                "ui_language": "en",
                "locale": "en-GB"
              }
            }"#,
        )
        .unwrap();
        assert_eq!(event, expected);
    }

    #[test]
    fn normalize_locale_strips_encoding_and_modifier() {
        assert_eq!(normalize_locale("bg_BG.UTF-8").as_deref(), Some("bg-BG"));
        assert_eq!(normalize_locale("sr_RS@latin").as_deref(), Some("sr-RS"));
        assert_eq!(normalize_locale("en-US").as_deref(), Some("en-US"));
        assert_eq!(normalize_locale("C.UTF-8"), None);
        assert_eq!(normalize_locale("POSIX"), None);
        assert_eq!(normalize_locale(""), None);
    }

    #[test]
    fn proofread_model_reports_none_when_disabled() {
        assert_eq!(sanitize_proofread_model(false, "qwen3-1.7b"), "none");
        assert_eq!(sanitize_proofread_model(true, "qwen3-1.7b"), "qwen3-1.7b");
        assert_eq!(sanitize_proofread_model(true, "custom.gguf"), "other");
    }
}
