//! Eqho Slint 1.19 software-rendered UI crate.
#![deny(clippy::unwrap_used, clippy::expect_used)]

#[allow(
    clippy::all,
    clippy::unwrap_used,
    clippy::expect_used,
    missing_debug_implementations
)]
pub mod slint_generated {
    slint::include_modules!();
}

pub mod activity_view;
pub mod blur;
pub mod language_tab;
pub mod model_notice;
pub mod logo;
pub mod unlimited_dot;
pub mod viewmodel;

pub use activity_view::*;
pub use blur::*;
pub use language_tab::*;
pub use model_notice::*;
pub use logo::*;
pub use slint_generated::*;
pub use unlimited_dot::*;
pub use viewmodel::*;
