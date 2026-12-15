//! Opt-in crash-report sender for Eqho.
//!
//! Uses the shared PostHog `/batch/` transport ([`crate::posthog`]) and enforces a single
//! send gate: a report leaves the PC only when BOTH:
//! 1. The build has a PostHog API key (`EQHO_POSTHOG_KEY`), AND
//! 2. Either crash consent is `Always` (capped at 5/UTC day in `crash-send-state.json`),
//!    OR the user clicked **Send** on the crash card for that specific report ID.
//!
//! Usage analytics consent (`analytics_enabled`) is NEVER consulted here.

use std::collections::HashSet;
use std::fs;
use std::io;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::thread::park_timeout;
use std::time::SystemTime;

use eqho_core::settings::CrashReportsConsent;
use jiff::tz::TimeZone;
use serde::{Deserialize, Serialize};

use crate::crash_reports::{CrashReport, CrashStore, exception_event_json};
use crate::posthog::{Batch, SenderConfig, SenderHandle, SubmitOutcome, post_batch};
use crate::usage_stats::AttemptOutcome;

/// Maximum reports automatically sent per UTC day while consent is `Always`.
pub const MAX_REPORTS_PER_DAY: u32 = 5;

/// File storing the `Always`-mode daily send count (`<data_dir>/crash-send-state.json`).
pub const STATE_FILE_NAME: &str = "crash-send-state.json";

/// Single send gate: key present AND (`Always` OR explicit per-report user approval).
/// Usage analytics consent is intentionally absent as a parameter.
#[must_use]
pub const fn report_may_send(
    has_key: bool,
    consent: CrashReportsConsent,
    user_approved: bool,
) -> bool {
    has_key
        && match consent {
            CrashReportsConsent::Always => true,
            CrashReportsConsent::Ask => user_approved,
            CrashReportsConsent::Never => false,
        }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct SendState {
    schema_version: i32,
    day: String,
    sent_count: u32,
}

impl SendState {
    const SCHEMA_VERSION: i32 = 1;

    fn fresh(day: &str) -> Self {
        Self {
            schema_version: Self::SCHEMA_VERSION,
            day: day.to_owned(),
            sent_count: 0,
        }
    }
}

/// Thread-safe opt-in crash-report sender.
#[derive(Clone)]
pub struct CrashSender {
    store: CrashStore,
    data_dir: PathBuf,
    config: SenderConfig,
    approved: Arc<Mutex<HashSet<String>>>,
    state_lock: Arc<Mutex<()>>,
}

impl std::fmt::Debug for CrashSender {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("CrashSender")
            .field("data_dir", &self.data_dir)
            .field("config", &self.config)
            .finish_non_exhaustive()
    }
}

impl CrashSender {
    #[must_use]
    pub fn with_config(data_dir: impl Into<PathBuf>, config: SenderConfig) -> Self {
        let data_dir = data_dir.into();
        Self {
            store: CrashStore::new(data_dir.clone()),
            data_dir,
            config,
            approved: Arc::new(Mutex::new(HashSet::new())),
            state_lock: Arc::new(Mutex::new(())),
        }
    }

    #[must_use]
    pub fn from_build(data_dir: impl Into<PathBuf>) -> Option<Self> {
        let config = SenderConfig::default();
        config.api_key.as_ref()?;
        Some(Self::with_config(data_dir, config))
    }

    #[must_use]
    pub fn is_available(&self) -> bool {
        self.config.api_key.is_some()
    }

    /// Marks specific pending report IDs as explicitly approved by the user ("Send").
    pub fn approve(&self, report_ids: &[&str]) -> usize {
        let pending: HashSet<String> = self
            .store
            .pending_reports()
            .into_iter()
            .map(|r| r.report_id)
            .collect();
        let mut approved = self.locked_approved();
        let mut accepted = 0usize;
        for id in report_ids {
            if pending.contains(*id) {
                approved.insert((*id).to_owned());
                accepted += 1;
            }
        }
        accepted
    }

    /// Deletes specific report files without sending anything ("Don't send").
    pub fn discard(&self, report_ids: &[&str]) -> usize {
        let mut approved = self.locked_approved();
        let mut deleted = 0usize;
        for id in report_ids {
            approved.remove(*id);
            if self.store.delete(id) {
                deleted += 1;
            }
        }
        deleted
    }

    fn is_approved(&self, report_id: &str) -> bool {
        self.locked_approved().contains(report_id)
    }

    fn locked_approved(&self) -> std::sync::MutexGuard<'_, HashSet<String>> {
        self.approved
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    /// Runs one send attempt using the live crash-report consent mirror.
    pub fn attempt(&self, now: i64) -> AttemptOutcome {
        self.attempt_with_consent(now, crate::crash_reports::consent())
    }

    /// Runs one send attempt with an explicit consent value (helpful for isolated tests).
    pub fn attempt_with_consent(&self, now: i64, consent: CrashReportsConsent) -> AttemptOutcome {
        if self.config.api_key.is_none() {
            return AttemptOutcome::NothingDue;
        }
        let day = utc_day(now);
        let mut eligible: Vec<CrashReport> = self
            .store
            .pending_reports_at(now)
            .into_iter()
            .filter(|report| report_may_send(true, consent, self.is_approved(&report.report_id)))
            .collect();
        if eligible.is_empty() {
            return AttemptOutcome::NothingDue;
        }
        if consent == CrashReportsConsent::Always {
            let sent_today = self.sent_count(&day);
            let room = MAX_REPORTS_PER_DAY.saturating_sub(sent_today);
            eligible.truncate(room as usize);
            if eligible.is_empty() {
                return AttemptOutcome::NothingDue;
            }
        }

        let events: Vec<serde_json::Value> = eligible.iter().map(exception_event_json).collect();
        let batch = Batch {
            api_key: self.config.api_key.as_deref().unwrap_or_default(),
            batch: &events,
        };
        match post_batch(&self.config, &batch) {
            SubmitOutcome::Accepted => (),
            SubmitOutcome::RejectedClient => return AttemptOutcome::RejectedClient,
            SubmitOutcome::RetryLater => return AttemptOutcome::RetryLater,
        }

        let mut delete_failed = false;
        let mut approved = self.locked_approved();
        for report in &eligible {
            approved.remove(&report.report_id);
            if !self.store.delete(&report.report_id) {
                delete_failed = true;
            }
        }
        drop(approved);

        if consent == CrashReportsConsent::Always {
            self.record_sent(&day, eligible.len() as u32);
        }
        if delete_failed {
            return AttemptOutcome::PersistFailed(io::Error::other(
                "a sent crash report file could not be deleted",
            ));
        }
        AttemptOutcome::Sent
    }

    /// Starts the background crash-report sender thread (~60s initial delay, then hourly).
    #[must_use]
    pub fn start_sender(self: &Arc<Self>, error_log: damt_app::ErrorLog) -> SenderHandle {
        if self.config.api_key.is_none() {
            return SenderHandle::new(Arc::new(AtomicBool::new(false)), None);
        }
        let stop = Arc::new(AtomicBool::new(false));
        let sender = Arc::clone(self);
        let thread_stop = Arc::clone(&stop);
        let thread = std::thread::Builder::new()
            .name("eqho-crash-reports".to_owned())
            .spawn(move || crash_sender_loop(sender, error_log, thread_stop))
            .ok();
        SenderHandle::new(stop, thread)
    }

    fn state_path(&self) -> PathBuf {
        self.data_dir.join(STATE_FILE_NAME)
    }

    fn sent_count(&self, day: &str) -> u32 {
        let _guard = self
            .state_lock
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        match load_state(&self.state_path()) {
            Some(state) if state.day == day => state.sent_count,
            _ => 0,
        }
    }

    fn record_sent(&self, day: &str, count: u32) {
        let _guard = self
            .state_lock
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        let path = self.state_path();
        let mut state = match load_state(&path) {
            Some(state) if state.day == day => state,
            _ => SendState::fresh(day),
        };
        state.sent_count = state.sent_count.saturating_add(count);
        save_state(&path, &state);
    }
}

fn load_state(path: &Path) -> Option<SendState> {
    let raw = fs::read_to_string(path).ok()?;
    serde_json::from_str::<SendState>(&raw).ok()
}

fn save_state(path: &Path, state: &SendState) {
    let Ok(json) = serde_json::to_string(state) else {
        return;
    };
    let Some(parent) = path.parent() else {
        return;
    };
    if fs::create_dir_all(parent).is_err() {
        return;
    }
    let mut tmp = path.to_path_buf().into_os_string();
    tmp.push(".tmp");
    let tmp_path = PathBuf::from(tmp);
    if fs::write(&tmp_path, json.as_bytes()).is_ok() {
        let _ = fs::rename(&tmp_path, path);
    }
}

fn utc_day(now: i64) -> String {
    jiff::Timestamp::from_second(now)
        .map(|ts| ts.to_zoned_datetime(TimeZone::UTC).date().to_string())
        .unwrap_or_else(|_| "1970-01-01".to_owned())
}

fn now_unix() -> i64 {
    SystemTime::now()
        .duration_since(SystemTime::UNIX_EPOCH)
        .map(|since| since.as_secs() as i64)
        .unwrap_or(0)
}

fn crash_sender_loop(
    sender: Arc<CrashSender>,
    error_log: damt_app::ErrorLog,
    stop: Arc<AtomicBool>,
) {
    let mut delay = sender.config.initial_delay;
    loop {
        park_timeout(delay);
        if stop.load(Ordering::Relaxed) {
            return;
        }
        match sender.attempt(now_unix()) {
            AttemptOutcome::Sent
            | AttemptOutcome::NothingDue
            | AttemptOutcome::RetryLater
            | AttemptOutcome::PersistFailed(_) => {
                delay = sender.config.retry_delay;
            }
            AttemptOutcome::RejectedClient => {
                error_log.log(
                    Some("crash_reports"),
                    "server rejected the crash-report batch (HTTP 4xx); sending disabled for this run",
                );
                return;
            }
        }
    }
}

// --- Process-wide wiring ---

static SENDER: OnceLock<Arc<CrashSender>> = OnceLock::new();
static HANDLE: OnceLock<SenderHandle> = OnceLock::new();

pub fn install(sender: Arc<CrashSender>, handle: SenderHandle) {
    let _ = SENDER.set(sender);
    let _ = HANDLE.set(handle);
}

#[must_use]
pub fn global() -> Option<Arc<CrashSender>> {
    SENDER.get().cloned()
}

/// Approves specific pending reports (card "Send") and wakes the background sender thread.
pub fn send_now(report_ids: &[&str]) -> usize {
    let Some(sender) = global() else {
        return 0;
    };
    let accepted = sender.approve(report_ids);
    wake();
    accepted
}

/// Deletes specific pending reports without sending (card "Don't send").
pub fn discard(report_ids: &[&str]) -> usize {
    let Some(sender) = global() else {
        return 0;
    };
    sender.discard(report_ids)
}

/// Wakes the background crash sender thread immediately.
pub fn wake() {
    if let Some(handle) = HANDLE.get() {
        handle.wake();
    }
}

/// Desktop app startup helper: creates and starts the crash sender when a build key exists.
#[must_use]
pub fn start_from_build(
    data_dir: impl Into<PathBuf>,
    error_log: damt_app::ErrorLog,
) -> Option<Arc<CrashSender>> {
    let sender = Arc::new(CrashSender::from_build(data_dir)?);
    let handle = sender.start_sender(error_log);
    let stored = Arc::clone(&sender);
    install(sender, handle);
    Some(stored)
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    #[test]
    fn gate_requires_key_and_always_or_explicit_approval() {
        use CrashReportsConsent::{Always, Ask, Never};
        assert!(!report_may_send(false, Always, true));
        assert!(!report_may_send(false, Always, false));
        assert!(report_may_send(true, Always, false));
        assert!(report_may_send(true, Always, true));
        assert!(!report_may_send(true, Ask, false));
        assert!(report_may_send(true, Ask, true));
        assert!(!report_may_send(true, Never, false));
        assert!(!report_may_send(true, Never, true));
    }

    #[test]
    fn utc_day_formats_boundaries_cleanly() {
        assert_eq!(utc_day(0), "1970-01-01");
        let late = jiff::civil::datetime(2026, 11, 30, 23, 30, 0, 0)
            .to_zoned_datetime(TimeZone::UTC)
            .unwrap()
            .timestamp()
            .as_second();
        assert_eq!(utc_day(late), "2026-11-30");
        assert_eq!(utc_day(late + 1800), "2026-12-01");
    }
}
