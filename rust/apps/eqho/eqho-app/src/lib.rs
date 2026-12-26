//! Eqho desktop application library crate.
#![deny(clippy::unwrap_used, clippy::expect_used)]
#![warn(missing_debug_implementations)]

pub mod app;
pub mod assets;
pub mod build_id;
pub mod cli;
mod corner_card;
pub mod crash_card;
pub mod crash_reports;
pub mod crash_sender;
mod file_queue;
pub mod headless;
pub mod license;
mod model_notice;
mod open_requests;
pub mod paths;
pub mod posthog;
mod unlimited_dot;
pub mod usage_stats;
mod chats;
mod voice_notes;

pub use license::STORE_FEATURE_ENABLED;
