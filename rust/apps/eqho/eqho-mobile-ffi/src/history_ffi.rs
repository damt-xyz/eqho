//! UniFFI bindings for `eqho_core::history::TranscriptHistory` (CRUD, search,
//! soft-delete Trash, restore, retention auto-purge, and `.txt` export).

use std::path::Path;
use std::sync::{LazyLock, Mutex, MutexGuard};
use std::time::{SystemTime, UNIX_EPOCH};

use eqho_core::history::{
    HistoryError, TranscriptEntry, TranscriptHistory, format_timestamp_local,
};

use crate::MobileFfiError;

/// Serializes concurrent mobile FFI file operations across threads/coroutines
/// targeting local JSONL history files.
static HISTORY_IO_LOCK: LazyLock<Mutex<()>> = LazyLock::new(|| Mutex::new(()));

fn lock_history_io() -> MutexGuard<'static, ()> {
    HISTORY_IO_LOCK
        .lock()
        .unwrap_or_else(std::sync::PoisonError::into_inner)
}

fn validate_path<'a>(raw: &'a str, name: &str) -> Result<&'a Path, MobileFfiError> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Err(MobileFfiError::InvalidPath {
            detail: format!("{name} must not be empty"),
        });
    }
    if trimmed.contains('\0') {
        return Err(MobileFfiError::InvalidPath {
            detail: format!("{name} contains interior NUL"),
        });
    }
    Ok(Path::new(trimmed))
}

fn map_storage_error(err: HistoryError) -> MobileFfiError {
    MobileFfiError::StorageError {
        detail: err.to_string(),
    }
}

/// Transcript history entry projected across UniFFI for Android / mobile UI.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct MobileHistoryEntry {
    pub ts: f64,
    pub text: String,
    pub duration: f64,
    pub model: String,
    pub lang: String,
    pub paste_failed: bool,
    pub deleted_at: Option<f64>,
    pub formatted_time: String,
}

impl From<TranscriptEntry> for MobileHistoryEntry {
    fn from(entry: TranscriptEntry) -> Self {
        let formatted_time = format_timestamp_local(entry.ts);
        Self {
            ts: entry.ts,
            text: entry.text,
            duration: entry.duration,
            model: entry.model,
            lang: entry.lang,
            paste_failed: entry.paste_failed,
            deleted_at: entry.deleted_at,
            formatted_time,
        }
    }
}

/// Append a completed transcript entry to `history_path` (`history.jsonl`),
/// recording whether automatic text insertion into the target editor failed.
#[uniffi::export]
pub fn history_append(
    history_path: String,
    text: String,
    duration: f64,
    model: String,
    lang: String,
    paste_failed: bool,
) -> Result<(), MobileFfiError> {
    let path = validate_path(&history_path, "history_path")?;
    let clean_duration = if duration.is_finite() && duration >= 0.0 {
        duration
    } else {
        0.0
    };
    let _guard = lock_history_io();
    TranscriptHistory::with_default_cap(path)
        .append_with_status(&text, clean_duration, &model, &lang, paste_failed)
        .map_err(map_storage_error)
}

/// Return all active (non-trashed) transcript entries from `history_path`, newest first.
#[uniffi::export]
pub fn history_read_all(history_path: String) -> Vec<MobileHistoryEntry> {
    let Ok(path) = validate_path(&history_path, "history_path") else {
        return Vec::new();
    };
    let _guard = lock_history_io();
    TranscriptHistory::with_default_cap(path)
        .read_all()
        .into_iter()
        .map(MobileHistoryEntry::from)
        .collect()
}

/// Return all soft-deleted Trash entries from `history_path`, most recently trashed first.
#[uniffi::export]
pub fn history_read_trash(history_path: String) -> Vec<MobileHistoryEntry> {
    let Ok(path) = validate_path(&history_path, "history_path") else {
        return Vec::new();
    };
    let _guard = lock_history_io();
    TranscriptHistory::with_default_cap(path)
        .read_trash()
        .into_iter()
        .map(MobileHistoryEntry::from)
        .collect()
}

/// Perform case-insensitive substring search across active entries, newest first.
#[uniffi::export]
pub fn history_search(history_path: String, query: String) -> Vec<MobileHistoryEntry> {
    let Ok(path) = validate_path(&history_path, "history_path") else {
        return Vec::new();
    };
    let _guard = lock_history_io();
    TranscriptHistory::with_default_cap(path)
        .search(&query)
        .into_iter()
        .map(MobileHistoryEntry::from)
        .collect()
}

/// Soft-delete a single active entry matching `ts` into Trash.
#[uniffi::export]
pub fn history_move_to_trash(history_path: String, ts: f64) -> Result<(), MobileFfiError> {
    let path = validate_path(&history_path, "history_path")?;
    let _guard = lock_history_io();
    TranscriptHistory::with_default_cap(path)
        .move_to_trash(ts)
        .map_err(map_storage_error)
}

/// Soft-delete all currently active entries into Trash.
#[uniffi::export]
pub fn history_move_all_to_trash(history_path: String) -> Result<(), MobileFfiError> {
    let path = validate_path(&history_path, "history_path")?;
    let _guard = lock_history_io();
    TranscriptHistory::with_default_cap(path)
        .move_all_to_trash()
        .map_err(map_storage_error)
}

/// Restore a soft-deleted Trash entry matching `ts` back into active History.
#[uniffi::export]
pub fn history_restore_from_trash(history_path: String, ts: f64) -> Result<(), MobileFfiError> {
    let path = validate_path(&history_path, "history_path")?;
    let _guard = lock_history_io();
    TranscriptHistory::with_default_cap(path)
        .restore_from_trash(ts)
        .map_err(map_storage_error)
}

/// Permanently remove all trashed entries while preserving active History.
#[uniffi::export]
pub fn history_empty_trash(history_path: String) -> Result<(), MobileFfiError> {
    let path = validate_path(&history_path, "history_path")?;
    let _guard = lock_history_io();
    TranscriptHistory::with_default_cap(path)
        .empty_trash()
        .map_err(map_storage_error)
}

/// Permanently purge Trash entries older than `retention_days` (`<= 0` disables auto-purge),
/// returning the number of purged entries.
#[uniffi::export]
pub fn history_purge_expired_trash(
    history_path: String,
    retention_days: i32,
) -> Result<u32, MobileFfiError> {
    let path = validate_path(&history_path, "history_path")?;
    let now_epoch_s = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs_f64())
        .unwrap_or(0.0);
    let _guard = lock_history_io();
    let purged = TranscriptHistory::with_default_cap(path)
        .purge_expired_trash(retention_days, now_epoch_s)
        .map_err(map_storage_error)?;
    Ok(u32::try_from(purged).unwrap_or(u32::MAX))
}

/// Permanently delete a single entry matching `ts` regardless of active/trashed state.
#[uniffi::export]
pub fn history_delete_permanently(history_path: String, ts: f64) -> Result<(), MobileFfiError> {
    let path = validate_path(&history_path, "history_path")?;
    let _guard = lock_history_io();
    TranscriptHistory::with_default_cap(path)
        .delete(ts)
        .map_err(map_storage_error)
}

/// Export active History entries (newest first) as human-readable `.txt` to `dest_path`,
/// returning the number of exported entries.
#[uniffi::export]
pub fn history_export_txt(history_path: String, dest_path: String) -> Result<u32, MobileFfiError> {
    let h_path = validate_path(&history_path, "history_path")?;
    let d_path = validate_path(&dest_path, "dest_path")?;
    let _guard = lock_history_io();
    let count = TranscriptHistory::with_default_cap(h_path)
        .export_txt(d_path)
        .map_err(map_storage_error)?;
    Ok(u32::try_from(count).unwrap_or(u32::MAX))
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;
    use std::fs;
    use std::path::PathBuf;
    use std::sync::atomic::{AtomicU64, Ordering};
    use std::thread;
    use std::time::Duration;

    static TEST_SEQ: AtomicU64 = AtomicU64::new(0);

    fn temp_dir(label: &str) -> PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let seq = TEST_SEQ.fetch_add(1, Ordering::Relaxed);
        let dir = std::env::temp_dir().join(format!(
            "eqho_mobile_ffi_hist_{label}_{}_{nanos}_{seq}",
            std::process::id()
        ));
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn append_failed_paste_search_and_export_txt() {
        let dir = temp_dir("crud_export");
        let hist_path = dir.join("history.jsonl").to_string_lossy().into_owned();
        let export_path = dir.join("exported/notes.txt").to_string_lossy().into_owned();

        // Empty text is a clean no-op in eqho-core
        history_append(
            hist_path.clone(),
            String::new(),
            1.0,
            "small-q5".to_owned(),
            "en".to_owned(),
            false,
        )
        .unwrap();
        assert!(history_read_all(hist_path.clone()).is_empty());

        history_append(
            hist_path.clone(),
            "First offline note".to_owned(),
            1.456,
            "base-q5".to_owned(),
            "en".to_owned(),
            false,
        )
        .unwrap();
        // Ensure strictly distinct wall-clock timestamp for ordering
        thread::sleep(Duration::from_millis(5));
        history_append(
            hist_path.clone(),
            "Second fallback clipboard note".to_owned(),
            2.75,
            "small-q5".to_owned(),
            "bg".to_owned(),
            true,
        )
        .unwrap();

        let all = history_read_all(hist_path.clone());
        assert_eq!(all.len(), 2);
        // Newest first
        assert_eq!(all[0].text, "Second fallback clipboard note");
        assert!(all[0].paste_failed);
        assert_eq!(all[0].model, "small-q5");
        assert_eq!(all[0].lang, "bg");
        assert_eq!(all[0].deleted_at, None);
        assert_eq!(all[0].formatted_time.len(), 16);

        assert_eq!(all[1].text, "First offline note");
        assert!(!all[1].paste_failed);
        assert!((all[1].duration - 1.46).abs() < 1e-6);

        // Case-insensitive search
        let matches = history_search(hist_path.clone(), "CLIPBOARD".to_owned());
        assert_eq!(matches.len(), 1);
        assert_eq!(matches[0].text, "Second fallback clipboard note");

        let all_search = history_search(hist_path.clone(), "   ".to_owned());
        assert_eq!(all_search.len(), 2);

        // Export to .txt
        let exported = history_export_txt(hist_path, export_path.clone()).unwrap();
        assert_eq!(exported, 2);
        let txt = fs::read_to_string(&export_path).unwrap();
        let lines: Vec<&str> = txt.lines().collect();
        assert_eq!(lines.len(), 2);
        assert!(lines[0].contains("Second fallback clipboard note"));
        assert!(lines[1].contains("First offline note"));

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn trash_restore_empty_permanent_delete_and_retention_purge() {
        let dir = temp_dir("trash_purge");
        let path_buf = dir.join("history.jsonl");
        let hist_path = path_buf.to_string_lossy().into_owned();

        // Seed deterministic entries and deletion ages relative to real SystemTime::now()
        let now_s = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_secs_f64();
        let day_s = 86_400.0;

        {
            let core = TranscriptHistory::with_default_cap(&path_buf);
            core.append_with_ts_and_status(1000.0, "Active alpha", 1.0, "base-q5", "en", false)
                .unwrap();
            core.append_with_ts_and_status(2000.0, "Active beta", 1.2, "base-q5", "en", false)
                .unwrap();
            core.append_with_ts_and_status(3000.0, "Expired trash item", 0.8, "tiny-q5", "en", false)
                .unwrap();
            core.append_with_ts_and_status(4000.0, "Fresh trash item", 0.9, "tiny-q5", "en", true)
                .unwrap();
            core.move_to_trash_at(3000.0, now_s - 45.0 * day_s).unwrap();
            core.move_to_trash_at(4000.0, now_s - 3.0 * day_s).unwrap();
        }

        assert_eq!(history_read_all(hist_path.clone()).len(), 2);
        let trash = history_read_trash(hist_path.clone());
        assert_eq!(trash.len(), 2);
        // Most recently trashed first
        assert_eq!(trash[0].text, "Fresh trash item");
        assert!(trash[0].deleted_at.is_some());
        assert_eq!(trash[1].text, "Expired trash item");

        // Retention <= 0 disables auto-purge
        assert_eq!(history_purge_expired_trash(hist_path.clone(), 0).unwrap(), 0);
        assert_eq!(history_read_trash(hist_path.clone()).len(), 2);

        // 30-day retention purges the 45-day-old trashed entry and keeps the 3-day-old one
        assert_eq!(
            history_purge_expired_trash(hist_path.clone(), 30).unwrap(),
            1
        );
        let trash_after_purge = history_read_trash(hist_path.clone());
        assert_eq!(trash_after_purge.len(), 1);
        assert_eq!(trash_after_purge[0].ts, 4000.0);

        // Soft-delete single active entry (2000.0) to trash, then restore it
        history_move_to_trash(hist_path.clone(), 2000.0).unwrap();
        assert_eq!(history_read_all(hist_path.clone()).len(), 1);
        assert_eq!(history_read_trash(hist_path.clone()).len(), 2);

        history_restore_from_trash(hist_path.clone(), 2000.0).unwrap();
        assert_eq!(history_read_all(hist_path.clone()).len(), 2);
        assert_eq!(history_read_trash(hist_path.clone()).len(), 1);

        // Permanent delete works on both active and trashed entries
        history_delete_permanently(hist_path.clone(), 1000.0).unwrap();
        assert_eq!(history_read_all(hist_path.clone()).len(), 1);
        history_delete_permanently(hist_path.clone(), 4000.0).unwrap();
        assert!(history_read_trash(hist_path.clone()).is_empty());

        // Move all remaining active entries to trash, then empty trash
        history_move_all_to_trash(hist_path.clone()).unwrap();
        assert!(history_read_all(hist_path.clone()).is_empty());
        assert_eq!(history_read_trash(hist_path.clone()).len(), 1);

        history_empty_trash(hist_path.clone()).unwrap();
        assert!(history_read_trash(hist_path).is_empty());

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn invalid_paths_and_storage_errors_map_cleanly() {
        assert!(matches!(
            history_append(
                "   ".to_owned(),
                "hello".to_owned(),
                1.0,
                "base-q5".to_owned(),
                "en".to_owned(),
                false
            ),
            Err(MobileFfiError::InvalidPath { .. })
        ));
        assert!(matches!(
            history_export_txt("/tmp/valid.jsonl".to_owned(), "\0bad".to_owned()),
            Err(MobileFfiError::InvalidPath { .. })
        ));
        assert!(history_read_all(String::new()).is_empty());
        assert!(history_read_trash(String::new()).is_empty());
        assert!(history_search(String::new(), "q".to_owned()).is_empty());

        // Passing an existing directory path as the JSONL file path triggers StorageError (EISDIR)
        let dir = temp_dir("eisdir");
        let dir_str = dir.to_string_lossy().into_owned();
        let err = history_append(
            dir_str,
            "cannot write to directory".to_owned(),
            1.0,
            "base-q5".to_owned(),
            "en".to_owned(),
            false,
        )
        .unwrap_err();
        assert!(matches!(err, MobileFfiError::StorageError { .. }));

        let _ = fs::remove_dir_all(&dir);
    }
}
