//! Where the button beside a voice note and its text card go. All sizes are for 100% scaling.

use crate::pure::{OverlayRect, WorkArea};
use crate::underbar::LocalRect;

/// Height of the button, and its width while the mouse is elsewhere.
pub const BADGE_SIZE: u32 = 30;
/// Width of the button with its label, while the mouse is on it.
pub const BADGE_OPEN_WIDTH: u32 = 74;
const BADGE_GAP: i32 = 8;

pub const CARD_WIDTH: u32 = 344;
pub const CARD_RADIUS: f32 = 16.0;
const CARD_PADDING: i32 = 16;
const CARD_GAP: i32 = 8;
const HEADER_HEIGHT: i32 = 20;
const TEXT_TOP: i32 = 44;
const TEXT_BOTTOM_GAP: i32 = 14;
const BUTTON_HEIGHT: u32 = 30;
/// Longer texts scroll.
pub const TEXT_MAX_HEIGHT: u32 = 240;

/// Multiply a 100% size with the scaling of the screen.
#[must_use]
pub fn scaled(value: i32, scale: f32) -> i32 {
    (value as f32 * scale).round() as i32
}

fn right(r: OverlayRect) -> i32 {
    r.x + r.width as i32
}

fn bottom(r: OverlayRect) -> i32 {
    r.y + r.height as i32
}

fn overlaps(a: OverlayRect, b: OverlayRect) -> bool {
    a.x < right(b) && b.x < right(a) && a.y < bottom(b) && b.y < bottom(a)
}

/// Where the button for one voice note goes and to which side it opens.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct BadgePlace {
    pub rect: OverlayRect,
    /// The button is left of the message and grows to the left.
    pub grows_left: bool,
}

/// Put the button beside the message `bubble`, on the side with more room in its `row`, and move
/// it outwards past `others` (the app's own buttons), so it never covers anything.
///
/// Some apps do not say where the message is. Then `bubble` is only the play button, and the free
/// side is the left one, as the sound bar follows on the right.
#[must_use]
pub fn place_badge(
    bubble: OverlayRect,
    row: OverlayRect,
    others: &[OverlayRect],
    scale: f32,
) -> BadgePlace {
    let size = scaled(BADGE_SIZE as i32, scale);
    let gap = scaled(BADGE_GAP, scale);
    let only_play_button = bubble.width < 2 * bubble.height;
    let grows_left = bubble.x - row.x > right(row) - right(bubble)
        || (only_play_button && bubble.x - gap - size >= row.x);
    let y = bubble.y + (bubble.height as i32 - size) / 2;
    let at = |x| OverlayRect { x, y, width: size as u32, height: size as u32 };
    let fits = |r: OverlayRect| r.x >= row.x && right(r) <= right(row);

    let first = at(if grows_left { bubble.x - gap - size } else { right(bubble) + gap });
    let mut rect = first;
    while let Some(hit) = others.iter().find(|&&o| overlaps(rect, o)) {
        let next = at(if grows_left { hit.x - gap - size } else { right(*hit) + gap });
        if !fits(next) {
            rect = first;
            break;
        }
        rect = next;
    }
    if !fits(rect) {
        // No room beside the message: sit on its outer top corner.
        let x = if grows_left { bubble.x } else { right(bubble) - size };
        rect = OverlayRect { y: bubble.y - size / 2, ..at(x) };
    }
    BadgePlace { rect, grows_left }
}

/// The button while the mouse is on it: wider, with the near edge staying where it is.
#[must_use]
pub fn open_badge(place: BadgePlace, scale: f32) -> OverlayRect {
    let width = scaled(BADGE_OPEN_WIDTH as i32, scale) as u32;
    let x = if place.grows_left { right(place.rect) - width as i32 } else { place.rect.x };
    OverlayRect { x, width, ..place.rect }
}

/// Controls of the text card.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum NoteCardButton {
    Copy,
    OpenEqho,
    HideHere,
    Stop,
    Close,
}

/// What the card shows, as far as its size and buttons depend on it.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum NoteCardKind {
    /// The note is being played silently or written down.
    Working,
    /// The text is there.
    Text,
    /// It did not work.
    Problem,
}

/// Positions inside the card.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct NoteCardLayout {
    pub width: u32,
    pub height: u32,
    pub title: LocalRect,
    pub text: LocalRect,
    pub buttons: Vec<(NoteCardButton, LocalRect)>,
}

impl NoteCardLayout {
    /// Lay out a card whose text needs `text_height` pixels at the width of [`Self::text_width`].
    #[must_use]
    pub fn compute(kind: NoteCardKind, text_height: u32, scale: f32) -> Self {
        let s = |v| scaled(v, scale);
        let width = s(CARD_WIDTH as i32);
        let pad = s(CARD_PADDING);
        let text_height = (text_height as i32).min(s(TEXT_MAX_HEIGHT as i32));
        let buttons_y = s(TEXT_TOP) + text_height + s(TEXT_BOTTOM_GAP);
        let button_height = s(BUTTON_HEIGHT as i32) as u32;
        let button = |x: i32, w: i32| LocalRect::new(x, buttons_y, s(w) as u32, button_height);

        let close = s(24);
        let mut buttons = vec![(
            NoteCardButton::Close,
            LocalRect::new(width - s(12) - close, s(12), close as u32, close as u32),
        )];
        match kind {
            NoteCardKind::Working => {
                buttons.push((NoteCardButton::Stop, button(pad, 72)));
            }
            NoteCardKind::Text => {
                buttons.push((NoteCardButton::Copy, button(pad, 72)));
                buttons.push((NoteCardButton::OpenEqho, button(pad + s(72 + 8), 104)));
                buttons.push((NoteCardButton::HideHere, button(width - pad - s(96), 96)));
            }
            NoteCardKind::Problem => {
                buttons.push((NoteCardButton::OpenEqho, button(pad, 104)));
                buttons.push((NoteCardButton::HideHere, button(width - pad - s(96), 96)));
            }
        }
        Self {
            width: width as u32,
            height: (buttons_y + button_height as i32 + pad) as u32,
            title: LocalRect::new(
                pad + s(26),
                s(14),
                (width - 2 * pad - s(26) - close) as u32,
                s(HEADER_HEIGHT) as u32,
            ),
            text: LocalRect::new(pad, s(TEXT_TOP), Self::text_width(scale), text_height as u32),
            buttons,
        }
    }

    /// Room for one line of text.
    #[must_use]
    pub fn text_width(scale: f32) -> u32 {
        scaled(CARD_WIDTH as i32 - 2 * CARD_PADDING, scale) as u32
    }

    #[must_use]
    pub fn hit_test(&self, x: i32, y: i32) -> Option<NoteCardButton> {
        self.buttons
            .iter()
            .find(|(_, r)| x >= r.x && x < r.right() && y >= r.y && y < r.bottom())
            .map(|(b, _)| *b)
    }
}

/// Put the card below the message, above it or beside it, wherever it fits, always fully on the
/// screen.
#[must_use]
pub fn place_card(
    bubble: OverlayRect,
    area: WorkArea,
    width: u32,
    height: u32,
    scale: f32,
) -> OverlayRect {
    let gap = scaled(CARD_GAP, scale);
    let (w, h) = (width as i32, height as i32);
    let below = bottom(bubble) + gap;
    let above = bubble.y - gap - h;
    // Line up with the side of the screen the message is on.
    let on_the_right = bubble.x + right(bubble) > area.left + area.right;
    let aligned = if on_the_right { right(bubble) - w } else { bubble.x };
    let (x, y) = if below + h + gap <= area.bottom {
        (aligned, below)
    } else if above >= area.top + gap {
        (aligned, above)
    } else {
        // Too tall for both: beside the message, towards the middle of the screen.
        (if on_the_right { bubble.x - gap - w } else { right(bubble) + gap }, below)
    };
    let clamp = |v: i32, low: i32, high: i32| v.min(high - gap).max(low + gap);
    OverlayRect {
        x: clamp(x, area.left, area.right - w),
        y: clamp(y, area.top, area.bottom - h),
        width,
        height,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const fn rect(x: i32, y: i32, width: u32, height: u32) -> OverlayRect {
        OverlayRect { x, y, width, height }
    }

    const AREA: WorkArea = WorkArea { left: 0, top: 0, right: 1920, bottom: 1032 };
    /// Measured in a real chat.
    const ROW: OverlayRect = rect(640, 880, 1270, 80);
    const OWN: OverlayRect = rect(1517, 880, 336, 68);
    const RECEIVED: OverlayRect = rect(700, 500, 336, 68);

    #[test]
    fn the_button_sits_beside_the_message_on_the_free_side() {
        let own = place_badge(OWN, ROW, &[], 1.0);
        assert_eq!(own, BadgePlace { rect: rect(1479, 899, 30, 30), grows_left: true });
        assert_eq!(open_badge(own, 1.0), rect(1435, 899, 74, 30));

        let received = place_badge(RECEIVED, rect(640, 500, 1270, 80), &[], 1.0);
        assert_eq!(received, BadgePlace { rect: rect(1044, 519, 30, 30), grows_left: false });
        assert_eq!(open_badge(received, 1.0), rect(1044, 519, 74, 30));
    }

    #[test]
    fn a_play_button_alone_gets_the_button_on_its_left() {
        let play = rect(700, 500, 34, 34);
        assert_eq!(place_badge(play, ROW, &[], 1.0).rect, rect(662, 502, 30, 30));
        // No room on the left.
        let place = place_badge(rect(650, 500, 34, 34), ROW, &[], 1.0);
        assert_eq!(place.rect.x, 692);
    }

    #[test]
    fn the_button_moves_past_the_buttons_of_the_app() {
        let react = rect(1480, 901, 26, 26);
        let place = place_badge(OWN, ROW, &[react], 1.0);
        assert_eq!(place.rect.x, react.x - 8 - 30);
        // A button that fills the whole row must not push it out of the chat.
        let place = place_badge(OWN, ROW, &[rect(640, 880, 870, 80)], 1.0);
        assert_eq!(place.rect.x, 1479);
    }

    #[test]
    fn a_narrow_window_gets_the_button_on_the_corner() {
        let narrow = rect(1500, 880, 370, 80);
        let place = place_badge(OWN, narrow, &[], 1.0);
        assert!(place.rect.x >= narrow.x && right(place.rect) <= right(narrow));
        assert_eq!(place.rect.y, 865);
    }

    #[test]
    fn the_card_stays_on_the_screen_and_off_the_message() {
        for scale in [1.0, 1.25, 1.5, 2.0] {
            for text_height in [20, 300, 5000] {
                let l = NoteCardLayout::compute(NoteCardKind::Text, text_height, scale);
                for bubble in [OWN, RECEIVED, rect(0, 0, 336, 68), rect(1600, 960, 320, 68)] {
                    let c = place_card(bubble, AREA, l.width, l.height, scale);
                    assert!(c.x >= 0 && right(c) <= 1920 && c.y >= 0 && bottom(c) <= 1032, "{c:?}");
                    assert!(!overlaps(c, bubble), "{c:?} covers {bubble:?}");
                }
            }
        }
    }

    #[test]
    fn card_buttons_do_not_overlap_and_can_be_hit() {
        for kind in [NoteCardKind::Working, NoteCardKind::Text, NoteCardKind::Problem] {
            let l = NoteCardLayout::compute(kind, 60, 1.25);
            for (i, (b, r)) in l.buttons.iter().enumerate() {
                assert_eq!(l.hit_test(r.x + 2, r.y + 2), Some(*b));
                assert!(r.x >= 0 && r.right() <= l.width as i32 && r.bottom() <= l.height as i32);
                for (_, o) in &l.buttons[i + 1..] {
                    assert!(r.right() <= o.x || o.right() <= r.x || r.bottom() <= o.y || o.bottom() <= r.y);
                }
            }
            assert_eq!(l.hit_test(l.text.x + 5, l.text.y + 5), None);
        }
    }
}
