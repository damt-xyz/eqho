//! Local activity counter behind the "Your activity" section of the Dictation tab.
//!
//! Stores numbers only (words, seconds, counts per day) in `activity.json` next to the settings,
//! never text or audio. Nothing in here is ever sent anywhere: the opt-in anonymous statistics
//! keep their own separate file. History keeps a limited number of entries, so the totals cannot
//! be taken from there; it only provides the starting numbers for people who update.

use std::collections::BTreeMap;
use std::fs;
use std::io;
use std::path::{Path, PathBuf};
use std::sync::Mutex;

use jiff::civil::Date;
use jiff::tz::TimeZone;
use jiff::{Timestamp, ToSpan};
use serde::{Deserialize, Serialize};

use crate::history::TranscriptEntry;

/// Average typing speed on a computer keyboard, used for the "time saved" estimate.
pub const TYPING_WORDS_PER_MINUTE: f64 = 40.0;
/// Days shown in the chart and counted as "7 days".
pub const ACTIVITY_DAYS: usize = 7;
/// Days kept in the file. The totals are stored separately and never expire.
const KEEP_DAYS: i64 = 35;
const FILE_VERSION: u32 = 1;

/// Numbers for one day, or for a longer period when added up.
#[derive(Debug, Clone, Copy, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct ActivityCounts {
    pub dictations: u64,
    pub dictated_words: u64,
    pub dictated_secs: f64,
    pub files: u64,
    pub file_words: u64,
    pub file_secs: f64,
}

impl ActivityCounts {
    #[must_use]
    pub fn words(&self) -> u64 {
        self.dictated_words + self.file_words
    }

    #[must_use]
    pub fn audio_secs(&self) -> f64 {
        self.dictated_secs + self.file_secs
    }

    /// Estimated time saved: typing the same words, minus the time spent speaking.
    #[must_use]
    pub fn saved_secs(&self) -> f64 {
        let typing = |words: u64| words as f64 / TYPING_WORDS_PER_MINUTE * 60.0;
        (typing(self.dictated_words) - self.dictated_secs).max(0.0) + typing(self.file_words)
    }

    #[must_use]
    pub fn is_empty(&self) -> bool {
        self.dictations == 0 && self.files == 0
    }

    fn add(&mut self, other: &Self) {
        self.dictations += other.dictations;
        self.dictated_words += other.dictated_words;
        self.dictated_secs += other.dictated_secs;
        self.files += other.files;
        self.file_words += other.file_words;
        self.file_secs += other.file_secs;
    }
}

/// What the dashboard shows: the last seven days (oldest first, today last) and all time.
#[derive(Debug, Clone, PartialEq)]
pub struct ActivitySummary {
    pub days: Vec<(Date, ActivityCounts)>,
    pub week: ActivityCounts,
    pub total: ActivityCounts,
}

#[derive(Debug, Default, Serialize, Deserialize)]
#[serde(default)]
struct ActivityFile {
    version: u32,
    total: ActivityCounts,
    days: BTreeMap<Date, ActivityCounts>,
}

#[derive(Debug)]
pub struct ActivityLog {
    path: PathBuf,
    data: Mutex<ActivityFile>,
}

impl ActivityLog {
    /// Open the counter. When there is no readable file yet, start from `history`.
    pub fn open(path: impl Into<PathBuf>, history: impl FnOnce() -> Vec<TranscriptEntry>) -> Self {
        let path = path.into();
        let saved = fs::read(&path)
            .ok()
            .and_then(|bytes| serde_json::from_slice::<ActivityFile>(&bytes).ok());
        let data = saved.unwrap_or_else(|| from_history(&history()));
        Self {
            path,
            data: Mutex::new(data),
        }
    }

    pub fn record_dictation(&self, text: &str, secs: f64, today: Date) {
        self.record(
            today,
            &ActivityCounts {
                dictations: 1,
                dictated_words: count_words(text),
                dictated_secs: secs.max(0.0),
                ..ActivityCounts::default()
            },
        );
    }

    pub fn record_file(&self, text: &str, secs: f64, today: Date) {
        self.record(
            today,
            &ActivityCounts {
                files: 1,
                file_words: count_words(text),
                file_secs: secs.max(0.0),
                ..ActivityCounts::default()
            },
        );
    }

    fn record(&self, today: Date, counts: &ActivityCounts) {
        let mut data = self.data.lock().unwrap_or_else(|e| e.into_inner());
        data.total.add(counts);
        data.days.entry(today).or_default().add(counts);
        if let Ok(oldest) = today.checked_sub(KEEP_DAYS.days()) {
            data.days.retain(|day, _| *day > oldest);
        }
        // The numbers are a nice extra: a full disk must never get in the way of dictation.
        let _ = save(&self.path, &data);
    }

    /// Set every number back to zero.
    pub fn reset(&self) {
        let mut data = self.data.lock().unwrap_or_else(|e| e.into_inner());
        *data = ActivityFile::default();
        let _ = save(&self.path, &data);
    }

    #[must_use]
    pub fn summary(&self, today: Date) -> ActivitySummary {
        let data = self.data.lock().unwrap_or_else(|e| e.into_inner());
        let days: Vec<(Date, ActivityCounts)> = (0..ACTIVITY_DAYS as i64)
            .rev()
            .filter_map(|back| today.checked_sub(back.days()).ok())
            .map(|day| (day, data.days.get(&day).copied().unwrap_or_default()))
            .collect();
        let mut week = ActivityCounts::default();
        for (_, counts) in &days {
            week.add(counts);
        }
        ActivitySummary {
            days,
            week,
            total: data.total,
        }
    }
}

/// Today in the time zone of this PC.
#[must_use]
pub fn local_today() -> Date {
    TimeZone::system().to_datetime(Timestamp::now()).date()
}

fn save(path: &Path, data: &ActivityFile) -> io::Result<()> {
    let file = ActivityFile {
        version: FILE_VERSION,
        total: data.total,
        days: data.days.clone(),
    };
    if let Some(dir) = path.parent() {
        fs::create_dir_all(dir)?;
    }
    let tmp = path.with_extension("json.tmp");
    fs::write(&tmp, serde_json::to_vec(&file)?)?;
    fs::rename(&tmp, path)
}

fn from_history(entries: &[TranscriptEntry]) -> ActivityFile {
    let mut data = ActivityFile::default();
    for entry in entries {
        let words = count_words(&entry.text);
        let secs = entry.duration.max(0.0);
        let counts = if entry.source_file.is_some() {
            ActivityCounts {
                files: 1,
                file_words: words,
                file_secs: secs,
                ..ActivityCounts::default()
            }
        } else {
            ActivityCounts {
                dictations: 1,
                dictated_words: words,
                dictated_secs: secs,
                ..ActivityCounts::default()
            }
        };
        data.total.add(&counts);
        if let Ok(ts) = Timestamp::from_second(entry.ts as i64) {
            let day = TimeZone::system().to_datetime(ts).date();
            data.days.entry(day).or_default().add(&counts);
        }
    }
    data
}

/// Count words. Chinese, Japanese and Thai do not put spaces between words, so two of their
/// characters count as one word, which is close to the usual average.
#[must_use]
pub fn count_words(text: &str) -> u64 {
    let mut words = 0_u64;
    let mut unspaced = 0_u64;
    let mut in_word = false;
    for ch in text.chars() {
        if is_unspaced_script(ch) {
            unspaced += 1;
            in_word = false;
        } else if ch.is_alphanumeric() {
            words += u64::from(!in_word);
            in_word = true;
        } else if ch.is_whitespace() || matches!(ch, '/' | '\u{2013}' | '\u{2014}') {
            in_word = false;
        }
    }
    words + unspaced.div_ceil(2)
}

fn is_unspaced_script(ch: char) -> bool {
    matches!(ch,
        '\u{0E00}'..='\u{0E7F}'   // Thai
        | '\u{3040}'..='\u{30FF}' // Hiragana, Katakana
        | '\u{3400}'..='\u{4DBF}' // Han, extension A
        | '\u{4E00}'..='\u{9FFF}' // Han
    )
}

#[cfg(test)]
mod tests {
    #![allow(clippy::unwrap_used)]

    use super::*;
    use jiff::civil::date;

    /// A path in a new empty folder, so tests that run at the same time never share a file.
    fn temp_file() -> PathBuf {
        use std::sync::atomic::{AtomicU32, Ordering};
        static NEXT: AtomicU32 = AtomicU32::new(0);
        let n = NEXT.fetch_add(1, Ordering::Relaxed);
        let nanos = Timestamp::now().as_nanosecond();
        let dir = std::env::temp_dir().join(format!("eqho_core_activity_{nanos}_{n}"));
        fs::create_dir_all(&dir).unwrap();
        dir.join("activity.json")
    }

    fn entry(ts: f64, text: &str, duration: f64, file: Option<&str>) -> TranscriptEntry {
        let mut json = serde_json::json!({
            "ts": ts, "text": text, "duration": duration, "model": "m", "lang": "en"
        });
        if let Some(name) = file {
            json["source_file"] = name.into();
        }
        serde_json::from_value(json).unwrap()
    }

    #[test]
    fn counts_words_in_spaced_and_unspaced_scripts() {
        assert_eq!(count_words(""), 0);
        assert_eq!(count_words("  I'll be there at 9:30, don't wait. "), 7);
        assert_eq!(count_words("well-known"), 1);
        assert_eq!(count_words("Ќе се видиме утре."), 4);
        assert_eq!(count_words("今天天气很好"), 3);
        assert_eq!(count_words("... , !"), 0);
    }

    #[test]
    fn time_saved_compares_typing_with_speaking() {
        let counts = ActivityCounts {
            dictated_words: 400,
            dictated_secs: 180.0,
            file_words: 80,
            file_secs: 40.0,
            ..ActivityCounts::default()
        };
        // 400 words are 10 minutes of typing minus 3 of speaking, 80 more words are 2 minutes.
        assert!((counts.saved_secs() - 540.0).abs() < 1e-6);
        let slow = ActivityCounts {
            dictated_words: 2,
            dictated_secs: 60.0,
            ..ActivityCounts::default()
        };
        assert_eq!(slow.saved_secs(), 0.0);
    }

    #[test]
    fn keeps_totals_after_days_expire_and_survives_a_restart() {
        let path = temp_file();
        let start = date(2026, 1, 1);
        {
            let log = ActivityLog::open(&path, Vec::new);
            log.record_dictation("one two three", 2.0, start);
            log.record_file("four five", 60.0, date(2026, 3, 9));
            log.record_dictation("six", 1.0, date(2026, 3, 10));
        }
        let log = ActivityLog::open(&path, || panic!("history is only read the first time"));
        let s = log.summary(date(2026, 3, 10));
        assert_eq!(s.total.words(), 6);
        assert_eq!((s.total.dictations, s.total.files), (2, 1));
        assert_eq!(s.week.words(), 3);
        assert_eq!(s.days.len(), ACTIVITY_DAYS);
        assert_eq!(s.days[6].1.words(), 1);
        assert_eq!(s.days[5].1.file_words, 2);
        assert!(!log.data.lock().unwrap().days.contains_key(&start));

        log.reset();
        assert!(log.summary(date(2026, 3, 10)).total.is_empty());
        let again = ActivityLog::open(&path, || panic!("a reset must not bring history back"));
        assert!(again.summary(date(2026, 3, 10)).total.is_empty());
    }

    #[test]
    fn starts_from_existing_history_and_never_stores_text() {
        let path = temp_file();
        let now = Timestamp::now().as_second() as f64;
        let log = ActivityLog::open(&path, || {
            vec![
                entry(now, "secretword one", 5.0, None),
                entry(now - 400.0 * 86_400.0, "older words here", 9.0, Some("call.mp3")),
            ]
        });
        let s = log.summary(local_today());
        assert_eq!((s.total.dictated_words, s.total.file_words), (2, 3));
        assert_eq!(s.week.words(), 2);
        log.record_dictation("secretword again", 1.0, local_today());
        assert!(!fs::read_to_string(&path).unwrap().contains("secretword"));
    }

    #[test]
    fn a_damaged_file_does_not_break_the_app() {
        let path = temp_file();
        fs::write(&path, b"{ not json").unwrap();
        let log = ActivityLog::open(&path, Vec::new);
        assert!(log.summary(local_today()).total.is_empty());
        log.record_dictation("works again", 1.0, local_today());
        let again = ActivityLog::open(&path, Vec::new);
        assert_eq!(again.summary(local_today()).total.words(), 2);
    }
}
