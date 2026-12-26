//! Pure-Rust Eqho core logic: settings, transcript history, deterministic text
//! processing, adaptive VAD, voice features, iridescent pill renderer, chime
//! synthesis, model selection, and last-dictation recovery.
#![forbid(unsafe_code)]
#![deny(clippy::unwrap_used, clippy::expect_used)]
#![warn(missing_debug_implementations)]

pub mod activity;
pub mod chime;
pub mod docx;
pub mod history;
pub mod langdetect;
pub mod modelpick;
pub mod modelstore;
pub mod pillfx;
pub mod quota;
pub mod recovery;
pub mod script;
pub mod settings;
pub mod share;
// The drawing stays the same as in the Android app, so these remarks about style are not followed there.
#[allow(clippy::approx_constant, clippy::manual_is_multiple_of, clippy::needless_range_loop)]
pub mod signfx;
pub mod spoken;
pub mod textproc;
pub mod tinypacks;
pub mod vad;
mod zh_script;

pub const VERSION: &str = env!("CARGO_PKG_VERSION");

/// Internal iteration number within the current `MAJOR.MINOR.PATCH` release cycle.
/// Set `rust/apps/eqho/INTERNAL_REVISION` to `0` for public releases (`0.9.6`) or
/// `1`, `2`, `3`, ... during internal development (`0.9.6.1`, `0.9.6.2`, ...).
pub const INTERNAL_REVISION: &str = include_str!("../../INTERNAL_REVISION");

/// Full display version (`"0.9.6"` for public release, `"0.9.6.x"` for internal builds).
#[must_use]
pub fn display_version() -> String {
    format_display_version(VERSION, INTERNAL_REVISION)
}

fn format_display_version(base: &str, rev: &str) -> String {
    let trimmed = rev.trim();
    if trimmed.is_empty() || trimmed == "0" {
        base.to_owned()
    } else {
        format!("{base}.{trimmed}")
    }
}

#[cfg(test)]
mod version_tests {
    use super::{VERSION, display_version, format_display_version};

    #[test]
    fn internal_revision_formats_cleanly() {
        assert_eq!(format_display_version("0.9.6", "0"), "0.9.6");
        assert_eq!(format_display_version("0.9.6", ""), "0.9.6");
        assert_eq!(format_display_version("0.9.6", "1\n"), "0.9.6.1");
        assert_eq!(format_display_version("0.9.6", "12"), "0.9.6.12");
        assert!(display_version().starts_with(VERSION));
    }
}
