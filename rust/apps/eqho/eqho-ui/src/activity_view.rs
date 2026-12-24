//! Text and bar heights for the "Your activity" section of the Dictation tab.

use eqho_core::activity::{ActivityCounts, ActivitySummary};
use slint::{ModelRc, VecModel};

use crate::{ActivityDayItem, ActivityFigures, DashboardWindow};

/// `12480` as "12,480".
fn grouped(n: u64) -> String {
    let digits = n.to_string();
    let mut out = String::with_capacity(digits.len() + digits.len() / 3);
    for (i, ch) in digits.chars().enumerate() {
        if i > 0 && (digits.len() - i).is_multiple_of(3) {
            out.push(',');
        }
        out.push(ch);
    }
    out
}

/// "42 s", "12 min" or "1 h 05 min".
fn duration_label(secs: f64) -> String {
    let secs = secs.max(0.0).round() as u64;
    if secs < 60 {
        return format!("{secs} s");
    }
    let mins = (secs + 30) / 60;
    if mins < 60 {
        format!("{mins} min")
    } else {
        format!("{} h {:02} min", grouped(mins / 60), mins % 60)
    }
}

fn counted(n: u64, one: &str, many: &str) -> String {
    format!("{} {}", grouped(n), if n == 1 { one } else { many })
}

fn sources(c: &ActivityCounts) -> String {
    let dictations = counted(c.dictations, "dictation", "dictations");
    let files = counted(c.files, "file", "files");
    match (c.dictations, c.files) {
        (_, 0) => format!("in {dictations}"),
        (0, _) => format!("in {files}"),
        _ => format!("in {dictations} and {files}"),
    }
}

/// Below this the interactive guide shows example numbers. The sentence from the setup alone would
/// say "0 s" saved.
const ENOUGH_WORDS: u64 = 200;

#[must_use]
pub fn activity_figures(c: &ActivityCounts) -> ActivityFigures {
    let audio_note = match (c.dictations, c.files) {
        (0, 0) => "nothing yet".to_owned(),
        (_, 0) => "all spoken by you".to_owned(),
        (0, _) => "all from files".to_owned(),
        _ => format!("{} from files", duration_label(c.file_secs)),
    };
    ActivityFigures {
        has_data: !c.is_empty(),
        enough: c.words() >= ENOUGH_WORDS,
        saved: duration_label(c.saved_secs()).into(),
        words: grouped(c.words()).into(),
        words_note: sources(c).into(),
        audio: duration_label(c.audio_secs()).into(),
        audio_note: audio_note.into(),
    }
}

#[must_use]
pub fn activity_day_items(summary: &ActivitySummary) -> Vec<ActivityDayItem> {
    use jiff::civil::Weekday;
    let most = summary
        .days
        .iter()
        .map(|(_, c)| c.words())
        .max()
        .unwrap_or(0)
        .max(1);
    let last = summary.days.len().saturating_sub(1);
    summary
        .days
        .iter()
        .enumerate()
        .map(|(i, (day, c))| {
            let (letter, name) = match day.weekday() {
                Weekday::Monday => ("M", "Monday"),
                Weekday::Tuesday => ("T", "Tuesday"),
                Weekday::Wednesday => ("W", "Wednesday"),
                Weekday::Thursday => ("T", "Thursday"),
                Weekday::Friday => ("F", "Friday"),
                Weekday::Saturday => ("S", "Saturday"),
                Weekday::Sunday => ("S", "Sunday"),
            };
            let name = if i == last { "Today" } else { name };
            let tooltip = if c.is_empty() {
                format!("{name}: nothing yet")
            } else {
                format!(
                    "{name}: {}, {} of audio",
                    counted(c.words(), "word", "words"),
                    duration_label(c.audio_secs())
                )
            };
            ActivityDayItem {
                label: letter.into(),
                fraction: c.words() as f32 / most as f32,
                is_today: i == last,
                tooltip: tooltip.into(),
            }
        })
        .collect()
}

/// Show `summary` in the "Your activity" section.
pub fn sync_activity_to_window(win: &DashboardWindow, summary: &ActivitySummary) {
    win.set_activity_week(activity_figures(&summary.week));
    win.set_activity_total(activity_figures(&summary.total));
    win.set_activity_days(ModelRc::new(VecModel::from(activity_day_items(summary))));
}

#[cfg(test)]
mod tests {
    use super::*;
    use jiff::civil::date;

    #[test]
    fn formats_figures_for_people() {
        assert_eq!(grouped(0), "0");
        assert_eq!(grouped(999), "999");
        assert_eq!(grouped(12_480), "12,480");
        assert_eq!(grouped(1_234_567), "1,234,567");
        assert_eq!(duration_label(41.6), "42 s");
        assert_eq!(duration_label(59.6), "1 min");
        assert_eq!(duration_label(90.0), "2 min");
        assert_eq!(duration_label(3_599.0), "1 h 00 min");
        assert_eq!(duration_label(5_040.0), "1 h 24 min");

        let f = activity_figures(&ActivityCounts {
            dictations: 1,
            dictated_words: 400,
            dictated_secs: 180.0,
            files: 2,
            file_words: 80,
            file_secs: 600.0,
        });
        assert!(f.has_data);
        assert_eq!(f.saved.as_str(), "9 min");
        assert_eq!(f.words.as_str(), "480");
        assert_eq!(f.words_note.as_str(), "in 1 dictation and 2 files");
        assert_eq!(f.audio.as_str(), "13 min");
        assert_eq!(f.audio_note.as_str(), "10 min from files");
        assert!(f.enough);
        // One try in the setup is real, but too little for the guide.
        let one = activity_figures(&ActivityCounts {
            dictations: 1,
            dictated_words: 9,
            dictated_secs: 4.0,
            ..Default::default()
        });
        assert!(one.has_data && !one.enough);
        assert!(!activity_figures(&ActivityCounts::default()).has_data);
    }

    #[test]
    fn bars_are_relative_to_the_busiest_day() {
        let day = |words| ActivityCounts {
            dictations: u64::from(words > 0),
            dictated_words: words,
            ..ActivityCounts::default()
        };
        let summary = ActivitySummary {
            days: vec![
                (date(2026, 12, 21), day(200)),
                (date(2026, 12, 22), day(0)),
                (date(2026, 12, 23), day(50)),
            ],
            week: day(250),
            total: day(250),
        };
        let items = activity_day_items(&summary);
        let labels: Vec<&str> = items.iter().map(|d| d.label.as_str()).collect();
        assert_eq!(labels, ["M", "T", "W"]);
        assert_eq!(items[0].fraction, 1.0);
        assert_eq!(items[2].fraction, 0.25);
        assert!(items[2].is_today && !items[0].is_today);
        assert_eq!(items[1].tooltip.as_str(), "Tuesday: nothing yet");
        assert_eq!(items[2].tooltip.as_str(), "Today: 50 words, 0 s of audio");
    }
}
