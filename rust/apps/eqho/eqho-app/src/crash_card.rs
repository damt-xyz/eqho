//! Crash-report ask card: on the next start after a crash, while crash consent is
//! "Ask each time" and pending reports exist, a calm corner card (never steals focus,
//! never interrupts active dictation) asks once whether to send them.
//!
//! - **Send** approves the pending report IDs via [`crate::crash_sender::send_now`].
//! - **Don't send** deletes them immediately via [`crate::crash_sender::discard`].
//! - **Don't ask again** turns the pressed button into `Always` or `Never` consent, saved
//!   through the host's normal settings save callback.
//! - Closing without a choice keeps pending reports for the next start.
//! - Keyless builds never show the card (except in `--demo-crash-card` demo mode).

use std::cell::{Cell, RefCell};
use std::rc::Rc;
use std::sync::Arc;
use std::time::Duration;

use damt_app::ErrorLog;
use damt_platform::{PlatformServices, ScreenRect};
use eqho_core::settings::CrashReportsConsent;
use eqho_ui::{CrashPreviewItem, CrashReportCard, Theme};
use slint::{ComponentHandle, ModelRc, SharedString, Timer, TimerMode, VecModel};

use crate::corner_card::{
    CardAction, CardPhase, CardSize, FIRST_LOOK_DELAY, HAS_SHADOW, POLL_INTERVAL, card_step,
    place_card, present_card,
};
use crate::crash_reports::{CrashFrame, CrashKind, CrashReport};


/// `--demo-crash-card[=card|preview]` demo mode.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DemoCrashCard {
    Card,
    Preview,
}

impl DemoCrashCard {
    #[must_use]
    pub fn parse(value: &str) -> Option<Self> {
        match value.trim().to_ascii_lowercase().as_str() {
            "card" | "" => Some(Self::Card),
            "preview" => Some(Self::Preview),
            _ => None,
        }
    }
}

/// Whether the startup card should be offered right now.
#[must_use]
pub const fn should_offer(available: bool, consent: CrashReportsConsent, pending: usize) -> bool {
    available && matches!(consent, CrashReportsConsent::Ask) && pending > 0
}

/// Consent left behind after a card decision:
/// - With "Don't ask again" ticked: Send -> `Always`, Don't send -> `Never`.
/// - Without the tick: `None` (consent stays `Ask`).
#[must_use]
pub const fn consent_after_choice(send: bool, dont_ask_again: bool) -> Option<CrashReportsConsent> {
    match (dont_ask_again, send) {
        (false, _) => None,
        (true, true) => Some(CrashReportsConsent::Always),
        (true, false) => Some(CrashReportsConsent::Never),
    }
}

/// Returns `Some(pending)` when the card should be shown or stay open.
#[must_use]
pub fn fresh_offer(
    available: bool,
    consent: CrashReportsConsent,
    pending: Vec<CrashReport>,
) -> Option<Vec<CrashReport>> {
    should_offer(available, consent, pending.len()).then_some(pending)
}

/// Filters `ids` to only those still present in `pending`.
#[must_use]
pub fn still_pending_ids(ids: &[String], pending: &[CrashReport]) -> Vec<String> {
    ids.iter()
        .filter(|id| pending.iter().any(|r| &r.report_id == *id))
        .cloned()
        .collect()
}

/// Pure result of clicking Send or Don't send on the card.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ClickOutcome {
    pub send: Vec<String>,
    pub discard: Vec<String>,
    pub save: Option<CrashReportsConsent>,
}

/// Decides what a Send / Don't send click does from the live consent and still-pending IDs.
#[must_use]
pub fn click_outcome(
    send: bool,
    dont_ask: bool,
    live: CrashReportsConsent,
    still_pending: Vec<String>,
) -> ClickOutcome {
    let none = ClickOutcome {
        send: Vec::new(),
        discard: Vec::new(),
        save: None,
    };
    if live == CrashReportsConsent::Ask {
        let save = consent_after_choice(send, dont_ask);
        if send {
            ClickOutcome {
                send: still_pending,
                save,
                ..none
            }
        } else {
            ClickOutcome {
                discard: still_pending,
                save,
                ..none
            }
        }
    } else if send {
        none
    } else {
        ClickOutcome {
            discard: still_pending,
            ..none
        }
    }
}

/// Builds a scrubbed sample report for `--demo-crash-card`.
#[must_use]
pub fn demo_report() -> CrashReport {
    let mut report = CrashReport::new(CrashKind::Panic, 1_764_230_400);
    report.report_id = "0f1e2d3c-4b5a-4978-8796-a5b4c3d2e1f0".to_owned();
    report.message = "called `Option::unwrap()` on a `None` value".to_owned();
    report.location = "apps/eqho/eqho-app/src/app.rs:412:18".to_owned();
    let mut top = CrashFrame::new("eqho_app::app::on_dictation_finished".to_owned(), true);
    top.filename = Some("apps/eqho/eqho-app/src/app.rs".to_owned());
    top.lineno = Some(412);
    top.colno = Some(18);
    report.frames = vec![
        top,
        CrashFrame::new(
            "slint::timer::Timer::start at slint-1.19.0/src/timer.rs".to_owned(),
            false,
        ),
        CrashFrame::new("std::rt::lang_start_internal".to_owned(), false),
    ];
    report
}

const fn mono_font_family() -> &'static str {
    if cfg!(target_os = "macos") {
        "Menlo"
    } else if cfg!(target_os = "windows") {
        "Consolas"
    } else {
        "monospace"
    }
}

/// Formats the plural count line when more than one report is waiting.
#[must_use]
pub fn count_text(count: usize) -> String {
    if count <= 1 {
        String::new()
    } else {
        format!("Reports waiting: {count}. Send or Don't send applies to all of them.")
    }
}

/// Populates the Slint [`CrashReportCard`] with report entries and theme state.
pub fn fill_card(card: &CrashReportCard, reports: &[CrashReport], is_dark: bool, ui_scale: f32) {
    card.global::<Theme>().set_dark(is_dark);
    card.global::<Theme>().set_scale(ui_scale);
    card.set_mono_font_family(mono_font_family().into());
    card.set_count_text(count_text(reports.len()).into());
    let items: Vec<CrashPreviewItem> = reports
        .iter()
        .map(|report| CrashPreviewItem {
            report_id: SharedString::from(report.report_id.as_str()),
            id_line: SharedString::from(format!("Report ID: {}", report.report_id)),
            text: SharedString::from(crate::crash_reports::preview_text(report)),
        })
        .collect();
    card.set_reports(ModelRc::new(VecModel::from(items)));
}

/// Host callbacks required by [`start`].
#[derive(Clone)]
pub struct CrashCardDeps {
    pub damt_platform: Arc<dyn PlatformServices>,
    pub error_log: ErrorLog,
    pub is_dictating: Rc<dyn Fn() -> bool>,
    pub is_dark: Rc<dyn Fn() -> bool>,
    pub ui_scale: Rc<dyn Fn() -> f32>,
    pub consent: Rc<dyn Fn() -> CrashReportsConsent>,
    pub save_consent: Rc<dyn Fn(CrashReportsConsent)>,
    pub copy_to_clipboard: Rc<dyn Fn(&str)>,
}

impl std::fmt::Debug for CrashCardDeps {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("CrashCardDeps").finish_non_exhaustive()
    }
}

/// Keeps the startup check timer and active card alive for the app's lifetime.
pub struct CrashCardScheduler {
    _timer: Rc<Timer>,
    _card: Rc<RefCell<Option<CrashReportCard>>>,
    phase: Rc<Cell<CardPhase>>,
}

impl CrashCardScheduler {
    /// Whether the card can no longer appear, so its corner is free.
    #[must_use]
    pub fn is_done(&self) -> bool {
        self.phase.get() == CardPhase::Done
    }
}

impl std::fmt::Debug for CrashCardScheduler {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("CrashCardScheduler").finish_non_exhaustive()
    }
}

/// Schedules the once-per-start crash card check.
#[must_use]
pub fn start(deps: CrashCardDeps, demo: Option<DemoCrashCard>) -> CrashCardScheduler {
    let timer = Rc::new(Timer::default());
    let card_slot: Rc<RefCell<Option<CrashReportCard>>> = Rc::new(RefCell::new(None));
    let first = Rc::new(Cell::new(true));
    let phase = Rc::new(Cell::new(CardPhase::Waiting));
    let screen: Rc<Cell<Option<ScreenRect>>> = Rc::new(Cell::new(None));
    let weak_timer = Rc::downgrade(&timer);
    let slot = Rc::clone(&card_slot);
    let phase_out = Rc::clone(&phase);

    let delay = if demo.is_some() {
        Duration::from_millis(200)
    } else {
        FIRST_LOOK_DELAY
    };

    let stop = move |weak: &std::rc::Weak<Timer>| {
        if let Some(t) = weak.upgrade() {
            t.stop();
        }
    };

    timer.start(TimerMode::Repeated, delay, move || {
        if first.replace(false)
            && let Some(t) = weak_timer.upgrade()
        {
            t.set_interval(POLL_INTERVAL);
        }

        let live = if demo.is_some() {
            Some(vec![demo_report()])
        } else {
            fresh_offer(
                crate::posthog::is_available(),
                (deps.consent)(),
                crate::crash_reports::pending_reports(),
            )
        };

        let card_open = slot.borrow().is_some();
        let (next, action) = card_step(
            phase.get(),
            (deps.is_dictating)(),
            card_open,
            live.is_some(),
        );
        phase.set(next);

        match action {
            CardAction::Wait => {}
            CardAction::Stop => stop(&weak_timer),
            CardAction::Close => {
                close_card(&slot);
                stop(&weak_timer);
            }
            CardAction::Show => {
                let Some(pending) = live else {
                    stop(&weak_timer);
                    return;
                };
                screen.set(deps.damt_platform.active_screen().active_screen_bounds());
                let open_preview = demo == Some(DemoCrashCard::Preview);
                match show_card(&deps, pending, &slot, &screen, open_preview, demo.is_some()) {
                    Ok(card) => *slot.borrow_mut() = Some(card),
                    Err(err) => {
                        deps.error_log.log_error("crash_card_show", &err);
                        phase.set(CardPhase::Done);
                        stop(&weak_timer);
                    }
                }
            }
            CardAction::Hide => {
                if let Some(card) = slot.borrow().as_ref() {
                    let _ = card.hide();
                }
            }
            CardAction::ReShow => {
                screen.set(deps.damt_platform.active_screen().active_screen_bounds());
                if let (Some(card), Some(pending)) = (slot.borrow().as_ref(), live) {
                    fill_card(card, &pending, (deps.is_dark)(), (deps.ui_scale)());
                    present_card(card, card_size, screen.get(), &deps.error_log);
                }
            }
        }
    });

    CrashCardScheduler {
        _timer: timer,
        _card: card_slot,
        phase: phase_out,
    }
}

fn close_card(slot: &Rc<RefCell<Option<CrashReportCard>>>) {
    if let Some(card) = slot.borrow().as_ref() {
        let _ = card.hide();
    }
    let slot = Rc::clone(slot);
    Timer::single_shot(Duration::ZERO, move || {
        slot.borrow_mut().take();
    });
}

fn show_card(
    deps: &CrashCardDeps,
    reports: Vec<CrashReport>,
    slot: &Rc<RefCell<Option<CrashReportCard>>>,
    screen: &Rc<Cell<Option<ScreenRect>>>,
    open_preview: bool,
    demo: bool,
) -> Result<CrashReportCard, slint::PlatformError> {
    let card = CrashReportCard::new()?;
    if !HAS_SHADOW {
        card.set_card_inset(0.0);
    }

    fill_card(&card, &reports, (deps.is_dark)(), (deps.ui_scale)());
    card.set_show_preview(open_preview);

    let ids: Vec<String> = reports.iter().map(|r| r.report_id.clone()).collect();
    {
        let slot = Rc::clone(slot);
        let save_consent = Rc::clone(&deps.save_consent);
        let consent_now = Rc::clone(&deps.consent);
        let weak = card.as_weak();
        card.on_decided(move |send| {
            let dont_ask = weak.upgrade().is_some_and(|c| c.get_dont_ask_again());
            let outcome = if demo {
                ClickOutcome {
                    send: Vec::new(),
                    discard: Vec::new(),
                    save: None,
                }
            } else {
                let pending = still_pending_ids(&ids, &crate::crash_reports::pending_reports());
                click_outcome(send, dont_ask, (consent_now)(), pending)
            };
            if !outcome.send.is_empty() {
                let refs: Vec<&str> = outcome.send.iter().map(String::as_str).collect();
                let _ = crate::crash_sender::send_now(&refs);
            }
            if !outcome.discard.is_empty() {
                let refs: Vec<&str> = outcome.discard.iter().map(String::as_str).collect();
                let _ = crate::crash_sender::discard(&refs);
            }
            if let Some(consent) = outcome.save {
                save_consent(consent);
            }
            close_card(&slot);
            if demo {
                let _ = slint::quit_event_loop();
            }
        });
    }
    {
        let slot = Rc::clone(slot);
        card.on_closed(move || {
            close_card(&slot);
            if demo {
                let _ = slint::quit_event_loop();
            }
        });
    }
    {
        let copy_fn = Rc::clone(&deps.copy_to_clipboard);
        card.on_copy_id_requested(move |id| {
            copy_fn(id.as_str());
        });
    }
    {
        let weak = card.as_weak();
        let screen = Rc::clone(screen);
        card.on_layout_changed(move || {
            let weak = weak.clone();
            let screen = Rc::clone(&screen);
            Timer::single_shot(Duration::ZERO, move || {
                if let Some(c) = weak.upgrade() {
                    place_card(&c, card_size(&c), screen.get());
                }
            });
        });
    }

    present_card(&card, card_size, screen.get(), &deps.error_log);
    Ok(card)
}

fn card_size(card: &CrashReportCard) -> CardSize {
    CardSize {
        inset: card.get_card_inset(),
        content_height: card.get_content_height().max(160.0),
    }
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    #[test]
    fn offer_gate_requires_key_ask_consent_and_pending_reports() {
        assert!(should_offer(true, CrashReportsConsent::Ask, 1));
        assert!(!should_offer(false, CrashReportsConsent::Ask, 1));
        assert!(!should_offer(true, CrashReportsConsent::Ask, 0));
        assert!(!should_offer(true, CrashReportsConsent::Always, 2));
        assert!(!should_offer(true, CrashReportsConsent::Never, 2));
    }

    #[test]
    fn dont_ask_again_transitions_consent_cleanly() {
        assert_eq!(consent_after_choice(true, false), None);
        assert_eq!(consent_after_choice(false, false), None);
        assert_eq!(
            consent_after_choice(true, true),
            Some(CrashReportsConsent::Always)
        );
        assert_eq!(
            consent_after_choice(false, true),
            Some(CrashReportsConsent::Never)
        );
    }

    #[test]
    fn click_outcome_respects_live_consent_and_stale_card_safety() {
        let ids = vec!["id-1".to_owned()];
        let send_ask = click_outcome(true, true, CrashReportsConsent::Ask, ids.clone());
        assert_eq!(send_ask.send, ids);
        assert!(send_ask.discard.is_empty());
        assert_eq!(send_ask.save, Some(CrashReportsConsent::Always));

        let decline_ask = click_outcome(false, true, CrashReportsConsent::Ask, ids.clone());
        assert!(decline_ask.send.is_empty());
        assert_eq!(decline_ask.discard, ids);
        assert_eq!(decline_ask.save, Some(CrashReportsConsent::Never));

        // Stale card after user already changed Settings to Never: Send does nothing!
        let stale_send = click_outcome(true, true, CrashReportsConsent::Never, ids.clone());
        assert!(stale_send.send.is_empty());
        assert!(stale_send.discard.is_empty());
        assert_eq!(stale_send.save, None);

        // Stale card Don't send still discards reports (privacy first) without touching consent.
        let stale_decline = click_outcome(false, true, CrashReportsConsent::Always, ids.clone());
        assert!(stale_decline.send.is_empty());
        assert_eq!(stale_decline.discard, ids);
        assert_eq!(stale_decline.save, None);
    }
}
