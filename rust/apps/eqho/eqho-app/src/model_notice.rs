//! Shows [`eqho_ui::ModelNotice`] in the corner after an update changed a model or a language the
//! user has. It waits for the crash report card, which uses the same corner.

use std::cell::{Cell, RefCell};
use std::rc::Rc;
use std::sync::Arc;

use damt_app::ErrorLog;
use damt_platform::PlatformServices;
use eqho_ui::{ModelNotice, ModelNoticeAction, NoticeCard, Theme};
use slint::{ComponentHandle, Timer, TimerMode};

use crate::corner_card::{
    CardAction, CardPhase, CardSize, FIRST_LOOK_DELAY, HAS_SHADOW, POLL_INTERVAL, card_step,
    present_card,
};

pub(crate) struct ModelNoticeDeps {
    pub damt_platform: Arc<dyn PlatformServices>,
    pub error_log: ErrorLog,
    /// Dictating, or another card is in the corner.
    pub is_busy: Rc<dyn Fn() -> bool>,
    pub is_dark: Rc<dyn Fn() -> bool>,
    pub ui_scale: Rc<dyn Fn() -> f32>,
    /// What there is to tell right now. It ends when the user already downloaded the new model.
    pub notice: Rc<dyn Fn() -> Option<ModelNotice>>,
    /// The user answered or closed the message.
    pub answered: Rc<dyn Fn(ModelNoticeAction)>,
}

/// Keeps the check and the open card alive.
pub(crate) struct ModelNoticeScheduler {
    _timer: Rc<Timer>,
    _card: CardSlot,
}

type CardSlot = Rc<RefCell<Option<NoticeCard>>>;

/// Only called when there is something to tell, so usually no timer runs at all.
pub(crate) fn start(deps: ModelNoticeDeps) -> ModelNoticeScheduler {
    let timer = Rc::new(Timer::default());
    let slot: CardSlot = Rc::new(RefCell::new(None));
    let first = Cell::new(true);
    let phase = Cell::new(CardPhase::Waiting);
    let weak_timer = Rc::downgrade(&timer);
    let card_slot = Rc::clone(&slot);

    timer.start(TimerMode::Repeated, FIRST_LOOK_DELAY, move || {
        let Some(timer) = weak_timer.upgrade() else {
            return;
        };
        if first.replace(false) {
            timer.set_interval(POLL_INTERVAL);
        }
        let notice = (deps.notice)();
        let is_open = card_slot.borrow().is_some();
        let (next, action) = card_step(phase.get(), (deps.is_busy)(), is_open, notice.is_some());
        phase.set(next);
        match action {
            CardAction::Wait => {}
            CardAction::Stop => timer.stop(),
            CardAction::Close => {
                close(&card_slot);
                timer.stop();
            }
            CardAction::Show => match NoticeCard::new() {
                Ok(card) => {
                    if !HAS_SHADOW {
                        card.set_card_inset(0.0);
                    }
                    connect(&card, &card_slot, &deps);
                    show(&card, notice, &deps);
                    *card_slot.borrow_mut() = Some(card);
                }
                Err(err) => {
                    deps.error_log.log_error("model_notice_show", &err);
                    phase.set(CardPhase::Done);
                    timer.stop();
                }
            },
            CardAction::Hide => {
                if let Some(card) = card_slot.borrow().as_ref() {
                    let _ = card.hide();
                }
            }
            CardAction::ReShow => {
                if let Some(card) = card_slot.borrow().as_ref() {
                    show(card, notice, &deps);
                }
            }
        }
    });

    ModelNoticeScheduler {
        _timer: timer,
        _card: slot,
    }
}

fn show(card: &NoticeCard, notice: Option<ModelNotice>, deps: &ModelNoticeDeps) {
    let Some(notice) = notice else {
        return;
    };
    card.global::<Theme>().set_dark((deps.is_dark)());
    card.global::<Theme>().set_scale((deps.ui_scale)());
    card.set_heading(notice.heading.into());
    card.set_body(notice.body.into());
    card.set_primary_label(notice.primary.into());
    card.set_secondary_label(notice.secondary.into());
    let screen = deps.damt_platform.active_screen().active_screen_bounds();
    let size = |c: &NoticeCard| CardSize {
        inset: c.get_card_inset(),
        content_height: c.get_content_height(),
    };
    present_card(card, size, screen, &deps.error_log);
}

fn connect(card: &NoticeCard, slot: &CardSlot, deps: &ModelNoticeDeps) {
    {
        let (slot, notice, answered) =
            (Rc::clone(slot), Rc::clone(&deps.notice), Rc::clone(&deps.answered));
        card.on_primary(move || {
            let action = (notice)().map_or(ModelNoticeAction::Close, |n| n.action);
            close(&slot);
            (answered)(action);
        });
    }
    let (slot, answered) = (Rc::clone(slot), Rc::clone(&deps.answered));
    card.on_closed(move || {
        close(&slot);
        (answered)(ModelNoticeAction::Close);
    });
}

/// The window is dropped after its own callback has returned.
fn close(slot: &CardSlot) {
    if let Some(card) = slot.borrow().as_ref() {
        let _ = card.hide();
    }
    let slot = Rc::clone(slot);
    Timer::single_shot(std::time::Duration::ZERO, move || {
        slot.borrow_mut().take();
    });
}
