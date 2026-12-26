//! What every small card in the bottom right corner has in common: it waits for the end of a
//! dictation, never takes the focus, and stays off the taskbar.

use std::time::Duration;

use damt_app::ErrorLog;
use damt_platform::ScreenRect;
use slint::ComponentHandle;

pub(crate) const POLL_INTERVAL: Duration = Duration::from_secs(2);
pub(crate) const FIRST_LOOK_DELAY: Duration = Duration::from_secs(3);
const CARD_WIDTH: f32 = 368.0;
const CORNER_MARGIN_PX: i32 = 16;
/// Only Windows shows the see-through edge that a shadow needs. The software renderer has no such
/// windows on Linux, where the edge would be a black frame, and macOS draws its own shadow.
pub(crate) const HAS_SHADOW: bool = cfg!(windows);

/// Lifecycle phase of the once-per-start card.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CardPhase {
    Waiting,
    Shown,
    HiddenForDictation,
    Done,
}

/// Next UI action for the startup check timer.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CardAction {
    Wait,
    Show,
    Hide,
    ReShow,
    Stop,
    Close,
}

/// Pure state transition ensuring a card never overlaps active dictation.
#[must_use]
pub const fn next_card_action(
    phase: CardPhase,
    dictation_active: bool,
    card_open: bool,
) -> (CardPhase, CardAction) {
    match phase {
        CardPhase::Waiting if dictation_active => (CardPhase::Waiting, CardAction::Wait),
        CardPhase::Waiting => (CardPhase::Shown, CardAction::Show),
        CardPhase::Shown | CardPhase::HiddenForDictation if !card_open => {
            (CardPhase::Done, CardAction::Stop)
        }
        CardPhase::Shown if dictation_active => (CardPhase::HiddenForDictation, CardAction::Hide),
        CardPhase::HiddenForDictation if !dictation_active => {
            (CardPhase::Shown, CardAction::ReShow)
        }
        CardPhase::Shown | CardPhase::HiddenForDictation => (phase, CardAction::Wait),
        CardPhase::Done => (CardPhase::Done, CardAction::Stop),
    }
}

/// Combines [`next_card_action`] with live offer eligibility (closing immediately if there is nothing to tell any more).
#[must_use]
pub const fn card_step(
    phase: CardPhase,
    dictation_active: bool,
    card_open: bool,
    offered: bool,
) -> (CardPhase, CardAction) {
    if !offered && !matches!(phase, CardPhase::Done) {
        let action = if card_open {
            CardAction::Close
        } else {
            CardAction::Stop
        };
        return (CardPhase::Done, action);
    }
    next_card_action(phase, dictation_active, card_open)
}

/// Logical size of a card's window, without its fixed width.
#[derive(Debug, Clone, Copy)]
pub(crate) struct CardSize {
    /// Room for the shadow around the card.
    pub inset: f32,
    pub content_height: f32,
}

/// Show `card` in the corner. `size` is asked again once the window exists, which is when the
/// height of wrapped text is final.
pub(crate) fn present_card<C: ComponentHandle>(
    card: &C,
    size: impl Fn(&C) -> CardSize,
    screen: Option<ScreenRect>,
    error_log: &ErrorLog,
) {
    place_card(card, size(card), screen);
    if let Err(err) = card.show() {
        error_log.log_error("corner_card_show", &err);
        return;
    }
    keep_out_of_the_way(card.window());
    place_card(card, size(card), screen);
}

pub(crate) fn place_card<C: ComponentHandle>(card: &C, size: CardSize, screen: Option<ScreenRect>) {
    let logical_w = CARD_WIDTH + 2.0 * size.inset;
    let logical_h = size.content_height;
    card.window()
        .set_size(slint::LogicalSize::new(logical_w, logical_h));

    if let Some(rect) = screen {
        let scale = card.window().scale_factor().max(1.0);
        let phys_w = (logical_w * scale).round() as i32;
        let phys_h = (logical_h * scale).round() as i32;
        let margin = (CORNER_MARGIN_PX as f32 * scale).round() as i32;
        let x = rect.x + rect.width - phys_w - margin;
        let y = rect.y + rect.height - phys_h - margin;
        card.window()
            .set_position(slint::PhysicalPosition::new(x, y));
    }
}

#[cfg(windows)]
fn keep_out_of_the_way(window: &slint::Window) {
    use std::ffi::c_void;
    use raw_window_handle::{HasWindowHandle, RawWindowHandle};
    use slint::winit_030::WinitWindowAccessor;
    use windows::Win32::Foundation::HWND;
    use windows::Win32::UI::WindowsAndMessaging::{
        GWL_EXSTYLE, GetWindowLongPtrW, HWND_TOPMOST, SWP_FRAMECHANGED, SWP_NOACTIVATE,
        SWP_NOMOVE, SWP_NOSIZE, SetWindowLongPtrW, SetWindowPos, WS_EX_APPWINDOW,
        WS_EX_NOACTIVATE, WS_EX_TOOLWINDOW,
    };

    let hwnd = window
        .with_winit_window(|winit_win| {
            let raw = winit_win.window_handle().ok()?;
            match raw.as_raw() {
                RawWindowHandle::Win32(win32) => Some(HWND(win32.hwnd.get() as *mut c_void)),
                _ => None,
            }
        })
        .flatten();
    let Some(hwnd) = hwnd else {
        return;
    };
    // SAFETY: Updating extended style and topmost Z-order on our live Slint HWND with
    // `SWP_NOACTIVATE` keeps the corner card off the taskbar and prevents focus stealing.
    unsafe {
        let current = GetWindowLongPtrW(hwnd, GWL_EXSTYLE) as usize;
        let desired = (current & !(WS_EX_APPWINDOW.0 as usize))
            | (WS_EX_TOOLWINDOW.0 as usize)
            | (WS_EX_NOACTIVATE.0 as usize);
        if desired != current {
            SetWindowLongPtrW(hwnd, GWL_EXSTYLE, desired as isize);
        }
        let _ = SetWindowPos(
            hwnd,
            Some(HWND_TOPMOST),
            0,
            0,
            0,
            0,
            SWP_NOACTIVATE | SWP_NOMOVE | SWP_NOSIZE | SWP_FRAMECHANGED,
        );
    }
}

#[cfg(not(windows))]
fn keep_out_of_the_way(_window: &slint::Window) {}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn state_machine_waits_and_hides_during_active_dictation() {
        assert_eq!(
            card_step(CardPhase::Waiting, true, false, true),
            (CardPhase::Waiting, CardAction::Wait)
        );
        assert_eq!(
            card_step(CardPhase::Waiting, false, false, true),
            (CardPhase::Shown, CardAction::Show)
        );
        assert_eq!(
            card_step(CardPhase::Shown, true, true, true),
            (CardPhase::HiddenForDictation, CardAction::Hide)
        );
        assert_eq!(
            card_step(CardPhase::HiddenForDictation, false, true, true),
            (CardPhase::Shown, CardAction::ReShow)
        );
        // Consent changed while card open -> close immediately.
        assert_eq!(
            card_step(CardPhase::Shown, false, true, false),
            (CardPhase::Done, CardAction::Close)
        );
    }
}
