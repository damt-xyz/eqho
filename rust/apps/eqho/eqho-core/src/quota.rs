//! Rolling 7-day free transcription quota (`60 min / 7 days`), matching Eqho Android's
//! `WeeklyQuotaStore.kt`.
//!
//! Semantics:
//! - Free Microsoft Store users get [`WEEKLY_FREE_LIMIT_MS`] (60 minutes = 3,600,000 ms) of
//!   offline dictation and audio-file transcription per 7-day cycle.
//! - A user's 7-day cycle starts on their first dictation (`cycle_start_ms`) and resets 7 days
//!   later (`resets_at_ms = cycle_start_ms + 7 days`).
//! - Dictations in progress are never cut off mid-sentence: if `remaining_ms() > 0` when starting,
//!   the dictation finishes cleanly and the cap applies on the next start.
//! - Includes a lightweight backwards-clock guard (`effective_now = now.max(last_recorded_at_ms)`)
//!   so turning the system clock back cannot reset usage.

use std::ffi::OsString;
use std::fs;
use std::path::{Path, PathBuf};

use serde::{Deserialize, Serialize};

/// 60 minutes per 7-day rolling cycle (3,600,000 ms).
pub const WEEKLY_FREE_LIMIT_MS: u64 = 60 * 60 * 1000;

/// The longest audio file without Eqho Unlimited, the same as in Eqho for Android: an hour, and a
/// little more so that a recording of "60 minutes" always fits.
pub const FREE_FILE_SECONDS: f64 = 60.0 * 60.0 + 30.0;

/// 7 days in milliseconds (604,800,000 ms).
pub const CYCLE_DURATION_MS: u64 = 7 * 24 * 60 * 60 * 1000;

/// File name inside `%APPDATA%\Eqho\` storing the local weekly minute counter.
pub const QUOTA_FILE_NAME: &str = "quota.json";

/// Persisted weekly quota state (`<config_dir>/quota.json`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WeeklyQuotaState {
    pub cycle_start_ms: u64,
    pub used_ms: u64,
    pub last_recorded_at_ms: u64,
}

/// Evaluated snapshot of the user's current 7-day free transcription allowance.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct WeeklyQuotaSnapshot {
    pub cycle_active: bool,
    pub cycle_start_ms: u64,
    pub resets_at_ms: u64,
    pub used_ms: u64,
    pub limit_ms: u64,
}

impl WeeklyQuotaSnapshot {
    #[must_use]
    pub const fn remaining_ms(self) -> u64 {
        self.limit_ms.saturating_sub(self.used_ms)
    }

    #[must_use]
    pub const fn is_limit_reached(self) -> bool {
        self.used_ms >= self.limit_ms
    }

    #[must_use]
    pub fn used_fraction(self) -> f32 {
        if self.limit_ms == 0 {
            1.0
        } else {
            (self.used_ms as f32 / self.limit_ms as f32).clamp(0.0, 1.0)
        }
    }

    #[must_use]
    pub fn limit_minutes(self) -> u32 {
        (self.limit_ms / 60_000) as u32
    }

    #[must_use]
    pub fn used_minutes_rounded(self) -> u32 {
        if self.used_ms == 0 {
            0
        } else {
            ((self.used_ms + 30_000) / 60_000)
                .min(self.limit_ms / 60_000) as u32
        }
    }

    #[must_use]
    pub fn remaining_minutes_ceil(self) -> u32 {
        let rem = self.remaining_ms();
        if rem == 0 {
            0
        } else {
            rem.div_ceil(60_000).min(self.limit_ms / 60_000) as u32
        }
    }

    /// Format `"X / 60 min used"`.
    #[must_use]
    pub fn format_usage_summary(self) -> String {
        let shown = if self.used_ms == 0 {
            0
        } else {
            self.used_minutes_rounded().max(1)
        };
        format!("{shown} / {} min used", self.limit_minutes())
    }

    /// Format `"60 min free / 7 days"`, `"X min left"`, or `"Weekly limit reached"`.
    #[must_use]
    pub fn format_remaining_label(self) -> String {
        if self.is_limit_reached() {
            "Weekly limit reached".to_owned()
        } else if !self.cycle_active {
            format!("{} min free / 7 days", self.limit_minutes())
        } else {
            format!("{} min left", self.remaining_minutes_ceil())
        }
    }

    /// Format `"Starts on first use"`, `"Resets in Xd Yh"`, or `"Resets now"`.
    #[must_use]
    pub fn format_reset_label(self, now_ms: u64) -> String {
        if !self.cycle_active || self.resets_at_ms == 0 {
            return "Starts on first use".to_owned();
        }
        let diff_ms = self.resets_at_ms.saturating_sub(now_ms);
        if diff_ms == 0 {
            return "Resets now".to_owned();
        }
        let total_minutes = diff_ms.div_ceil(60_000);
        let days = total_minutes / (24 * 60);
        let hours = (total_minutes % (24 * 60)) / 60;
        let mins = total_minutes % 60;
        if days > 0 && hours > 0 {
            format!("Resets in {days}d {hours}h")
        } else if days > 0 {
            format!("Resets in {days}d")
        } else if hours > 0 && mins > 0 {
            format!("Resets in {hours}h {mins}m")
        } else if hours > 0 {
            format!("Resets in {hours}h")
        } else {
            format!("Resets in {}m", mins.max(1))
        }
    }
}

/// Evaluate `state` at `now_ms`, automatically clearing an expired 7-day cycle.
#[must_use]
pub fn evaluate_weekly_quota(
    state: WeeklyQuotaState,
    now_ms: u64,
    limit_ms: u64,
    cycle_duration_ms: u64,
) -> WeeklyQuotaSnapshot {
    let effective_now = now_ms.max(state.last_recorded_at_ms);
    if state.cycle_start_ms == 0 {
        return WeeklyQuotaSnapshot {
            cycle_active: false,
            cycle_start_ms: 0,
            resets_at_ms: 0,
            used_ms: 0,
            limit_ms,
        };
    }
    let resets_at = state.cycle_start_ms.saturating_add(cycle_duration_ms);
    if effective_now >= resets_at {
        return WeeklyQuotaSnapshot {
            cycle_active: false,
            cycle_start_ms: 0,
            resets_at_ms: 0,
            used_ms: 0,
            limit_ms,
        };
    }
    WeeklyQuotaSnapshot {
        cycle_active: true,
        cycle_start_ms: state.cycle_start_ms,
        resets_at_ms: resets_at,
        used_ms: state.used_ms.min(limit_ms),
        limit_ms,
    }
}

/// Record `duration_ms` of completed dictation or audio-file transcription at `now_ms`.
#[must_use]
pub fn record_weekly_usage(
    state: WeeklyQuotaState,
    duration_ms: u64,
    now_ms: u64,
    limit_ms: u64,
    cycle_duration_ms: u64,
) -> WeeklyQuotaState {
    if duration_ms == 0 {
        return state;
    }
    let effective_now = now_ms.max(state.last_recorded_at_ms);
    let snap = evaluate_weekly_quota(state, effective_now, limit_ms, cycle_duration_ms);
    if !snap.cycle_active {
        WeeklyQuotaState {
            cycle_start_ms: effective_now,
            used_ms: duration_ms.min(limit_ms),
            last_recorded_at_ms: effective_now,
        }
    } else {
        WeeklyQuotaState {
            cycle_start_ms: snap.cycle_start_ms,
            used_ms: snap.used_ms.saturating_add(duration_ms).min(limit_ms),
            last_recorded_at_ms: effective_now,
        }
    }
}

/// Atomic file-backed persistence for [`WeeklyQuotaState`].
#[derive(Debug, Clone)]
pub struct WeeklyQuotaStore {
    path: PathBuf,
}

impl WeeklyQuotaStore {
    #[must_use]
    pub fn new(path: impl Into<PathBuf>) -> Self {
        Self { path: path.into() }
    }

    #[must_use]
    pub fn path(&self) -> &Path {
        &self.path
    }

    #[must_use]
    pub fn load(&self) -> WeeklyQuotaState {
        let Ok(raw) = fs::read_to_string(&self.path) else {
            return WeeklyQuotaState::default();
        };
        serde_json::from_str::<WeeklyQuotaState>(&raw).unwrap_or_default()
    }

    pub fn save(&self, state: WeeklyQuotaState) -> Result<(), std::io::Error> {
        if let Some(parent) = self.path.parent()
            && !parent.as_os_str().is_empty()
        {
            fs::create_dir_all(parent)?;
        }
        let json = serde_json::to_string_pretty(&state)
            .map_err(|err| std::io::Error::new(std::io::ErrorKind::InvalidData, err))?;
        let mut tmp_os = OsString::from(self.path.as_os_str());
        tmp_os.push(".tmp");
        let tmp_path = PathBuf::from(tmp_os);
        fs::write(&tmp_path, json.as_bytes())?;
        fs::rename(&tmp_path, &self.path)?;
        Ok(())
    }

    /// Evaluate the persisted state at `now_ms` using the default 60 min / 7-day policy.
    #[must_use]
    pub fn snapshot(&self, now_ms: u64) -> WeeklyQuotaSnapshot {
        evaluate_weekly_quota(
            self.load(),
            now_ms,
            WEEKLY_FREE_LIMIT_MS,
            CYCLE_DURATION_MS,
        )
    }

    /// Record `duration_ms` at `now_ms`, persist atomically, and return the updated snapshot.
    pub fn record_ms(&self, duration_ms: u64, now_ms: u64) -> WeeklyQuotaSnapshot {
        let updated = record_weekly_usage(
            self.load(),
            duration_ms,
            now_ms,
            WEEKLY_FREE_LIMIT_MS,
            CYCLE_DURATION_MS,
        );
        let _ = self.save(updated);
        evaluate_weekly_quota(updated, now_ms, WEEKLY_FREE_LIMIT_MS, CYCLE_DURATION_MS)
    }
}

#[cfg(test)]
#[allow(clippy::unwrap_used)]
mod tests {
    use super::*;

    #[test]
    fn fresh_cycle_and_usage_accumulate_and_reset_after_7_days() {
        let t0 = 1_700_000_000_000_u64;
        let fresh = evaluate_weekly_quota(
            WeeklyQuotaState::default(),
            t0,
            WEEKLY_FREE_LIMIT_MS,
            CYCLE_DURATION_MS,
        );
        assert!(!fresh.cycle_active);
        assert_eq!(fresh.remaining_minutes_ceil(), 60);
        assert_eq!(fresh.format_remaining_label(), "60 min free / 7 days");
        assert_eq!(fresh.format_reset_label(t0), "Starts on first use");

        // Record 15 minutes of dictation.
        let s1 = record_weekly_usage(
            WeeklyQuotaState::default(),
            15 * 60_000,
            t0,
            WEEKLY_FREE_LIMIT_MS,
            CYCLE_DURATION_MS,
        );
        let snap1 = evaluate_weekly_quota(s1, t0 + 60_000, WEEKLY_FREE_LIMIT_MS, CYCLE_DURATION_MS);
        assert!(snap1.cycle_active);
        assert!(!snap1.is_limit_reached());
        assert_eq!(snap1.remaining_minutes_ceil(), 45);
        assert_eq!(snap1.format_usage_summary(), "15 / 60 min used");
        assert_eq!(snap1.format_remaining_label(), "45 min left");

        // Backwards clock guard: going back in time does NOT clear usage.
        let snap_back = evaluate_weekly_quota(
            s1,
            t0.saturating_sub(10 * 86_400_000),
            WEEKLY_FREE_LIMIT_MS,
            CYCLE_DURATION_MS,
        );
        assert!(snap_back.cycle_active);
        assert_eq!(snap_back.used_ms, 15 * 60_000);

        // Hit 60 minute cap.
        let s2 = record_weekly_usage(
            s1,
            50 * 60_000,
            t0 + 3_600_000,
            WEEKLY_FREE_LIMIT_MS,
            CYCLE_DURATION_MS,
        );
        let snap2 = evaluate_weekly_quota(
            s2,
            t0 + 3_600_000,
            WEEKLY_FREE_LIMIT_MS,
            CYCLE_DURATION_MS,
        );
        assert!(snap2.is_limit_reached());
        assert_eq!(snap2.format_remaining_label(), "Weekly limit reached");

        // After 7 days, cycle resets cleanly.
        let snap_reset = evaluate_weekly_quota(
            s2,
            t0 + CYCLE_DURATION_MS,
            WEEKLY_FREE_LIMIT_MS,
            CYCLE_DURATION_MS,
        );
        assert!(!snap_reset.cycle_active);
        assert!(!snap_reset.is_limit_reached());
        assert_eq!(snap_reset.remaining_minutes_ceil(), 60);
    }
}
