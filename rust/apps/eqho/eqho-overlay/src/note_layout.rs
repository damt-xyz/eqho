//! Where the button beside a voice note and its text card go. All sizes are for 100% scaling.

use crate::pure::{OverlayRect, WorkArea};
use crate::underbar::LocalRect;

/// Height of the button, and its width while the mouse is elsewhere.
pub const BADGE_SIZE: u32 = 40;
/// Width of the button with its label, while the mouse is on it.
pub const BADGE_OPEN_WIDTH: u32 = 112;
/// Close enough to look like the last button of the chat.
const BADGE_GAP: i32 = 4;

pub const CARD_WIDTH: u32 = 372;
/// Width of the card while only its heading is shown.
pub const CARD_FOLDED_WIDTH: u32 = 272;
const CARD_FOLDED_HEIGHT: i32 = 52;
pub const CARD_RADIUS: f32 = 18.0;
const CARD_PADDING: i32 = 18;
const CARD_GAP: i32 = 8;
/// The heading starts to the right of Eqho's sound wave.
const TITLE_LEFT: i32 = 30;
const TITLE_TOP: i32 = 15;
const TITLE_HEIGHT: i32 = 22;
const SUBTITLE_HEIGHT: i32 = 18;
const TEXT_TOP: i32 = 68;
const TEXT_BOTTOM_GAP: i32 = 16;
const BUTTON_HEIGHT: u32 = 34;
/// The two round buttons in the top right corner.
const CORNER_BUTTON: i32 = 28;
const CORNER_MARGIN: i32 = 12;
/// Longer texts scroll.
pub const TEXT_MAX_HEIGHT: u32 = 264;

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
/// it outwards past `others` (the app's own buttons), so it never covers anything. `own_buttons` is
/// the room for buttons the app only shows while the mouse is on the message.
///
/// Some apps do not say where the message is. Then `bubble` is only the play button, and the free
/// side is the left one, as the sound bar follows on the right.
#[must_use]
pub fn place_badge(
    bubble: OverlayRect,
    row: OverlayRect,
    others: &[OverlayRect],
    own_buttons: i32,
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

    let beside = |room: i32| {
        at(if grows_left { bubble.x - room - gap - size } else { right(bubble) + room + gap })
    };
    let first = beside(0);
    let mut rect = Some(beside(own_buttons)).filter(|&r| fits(r)).unwrap_or(first);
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
    /// Show only the heading, or everything again.
    Fold,
    /// Listen to the same note again.
    Retry,
    Report,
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
    /// The text was there before.
    Saved,
    /// It did not work.
    Problem,
    /// It cannot start now.
    Blocked,
}

/// Positions inside the card.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct NoteCardLayout {
    pub width: u32,
    pub height: u32,
    pub title: LocalRect,
    pub subtitle: LocalRect,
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
        // Without a text, the buttons follow the heading.
        let buttons_y =
            s(TEXT_TOP) + if text_height > 0 { text_height + s(TEXT_BOTTOM_GAP) } else { 0 };
        let button_height = s(BUTTON_HEIGHT as i32) as u32;
        let button = |x: i32, w: i32| LocalRect::new(x, buttons_y, s(w) as u32, button_height);

        let mut buttons = corner_buttons(width, scale);
        let line = |y, height| {
            let left = pad + s(TITLE_LEFT);
            LocalRect::new(left, s(y), (buttons[1].1.x - s(4) - left) as u32, s(height) as u32)
        };
        let (title, subtitle) =
            (line(TITLE_TOP, TITLE_HEIGHT), line(TITLE_TOP + TITLE_HEIGHT, SUBTITLE_HEIGHT));
        match kind {
            NoteCardKind::Working => {
                buttons.push((NoteCardButton::Stop, button(pad, 76)));
            }
            NoteCardKind::Text | NoteCardKind::Saved => {
                let quiet = if kind == NoteCardKind::Saved {
                    NoteCardButton::Retry
                } else {
                    NoteCardButton::HideHere
                };
                buttons.push((NoteCardButton::Copy, button(pad, 76)));
                buttons.push((NoteCardButton::OpenEqho, button(pad + s(76 + 8), 116)));
                buttons.push((quiet, button(width - pad - s(126), 126)));
            }
            NoteCardKind::Problem => {
                buttons.push((NoteCardButton::Retry, button(pad, 96)));
                buttons.push((NoteCardButton::Report, button(pad + s(96 + 8), 116)));
            }
            NoteCardKind::Blocked => {
                buttons.push((NoteCardButton::OpenEqho, button(pad, 116)));
            }
        }
        Self {
            width: width as u32,
            height: (buttons_y + button_height as i32 + pad) as u32,
            title,
            subtitle,
            text: LocalRect::new(pad, s(TEXT_TOP), Self::text_width(scale), text_height as u32),
            buttons,
        }
    }

    /// Only the heading. Its top right corner is the same as that of the whole card, so a second
    /// click at the same place opens it again.
    #[must_use]
    pub fn folded(scale: f32) -> Self {
        let s = |v| scaled(v, scale);
        let (width, height) = (s(CARD_FOLDED_WIDTH as i32), s(CARD_FOLDED_HEIGHT));
        let left = s(CARD_PADDING) + s(TITLE_LEFT);
        let buttons = corner_buttons(width, scale);
        let line = |y, height| {
            LocalRect::new(left, y, (buttons[1].1.x - s(4) - left) as u32, height)
        };
        let title_height = s(TITLE_HEIGHT);
        let title_y = (height - title_height) / 2;
        Self {
            width: width as u32,
            height: height as u32,
            title: line(title_y, title_height as u32),
            subtitle: line(title_y + title_height, 0),
            text: LocalRect::new(s(CARD_PADDING), height, 0, 0),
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

/// "Close" and "fold", in this order.
fn corner_buttons(width: i32, scale: f32) -> Vec<(NoteCardButton, LocalRect)> {
    let s = |v| scaled(v, scale);
    let size = s(CORNER_BUTTON);
    let at = |x| LocalRect::new(x, s(CORNER_MARGIN), size as u32, size as u32);
    let close = width - s(CORNER_MARGIN) - size;
    vec![(NoteCardButton::Close, at(close)), (NoteCardButton::Fold, at(close - s(2) - size))]
}

/// Put the card with its top right corner where the user has left it, but fully on the screen.
#[must_use]
pub fn place_card_at(corner: (i32, i32), area: WorkArea, width: u32, height: u32) -> OverlayRect {
    let clamp = |v: i32, low: i32, high: i32| v.min(high).max(low);
    OverlayRect {
        x: clamp(corner.0 - width as i32, area.left, area.right - width as i32),
        y: clamp(corner.1, area.top, area.bottom - height as i32),
        width,
        height,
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
        let own = place_badge(OWN, ROW, &[], 0, 1.0);
        assert_eq!(own, BadgePlace { rect: rect(1473, 894, 40, 40), grows_left: true });
        assert_eq!(open_badge(own, 1.0), rect(1401, 894, 112, 40));

        let received = place_badge(RECEIVED, rect(640, 500, 1270, 80), &[], 0, 1.0);
        assert_eq!(received, BadgePlace { rect: rect(1040, 514, 40, 40), grows_left: false });
        assert_eq!(open_badge(received, 1.0), rect(1040, 514, 112, 40));
    }

    #[test]
    fn room_stays_free_for_buttons_that_come_with_the_mouse() {
        // Three buttons of 24 pixels, as in Instagram.
        let hidden = rect(1437, 902, 72, 24);
        let place = place_badge(OWN, ROW, &[], 80, 1.0);
        assert!(!overlaps(place.rect, hidden) && right(place.rect) <= hidden.x);
        // It stays where it is when they show up.
        assert_eq!(place_badge(OWN, ROW, &[hidden], 80, 1.0), place);
        let received = place_badge(RECEIVED, rect(640, 500, 1270, 80), &[], 80, 1.0);
        assert_eq!(received.rect.x, right(RECEIVED) + 84);
        // No room for that in a narrow window, but beside the message.
        let narrow = rect(1440, 880, 470, 80);
        assert_eq!(place_badge(OWN, narrow, &[], 80, 1.0).rect.x, 1473);
    }

    #[test]
    fn a_play_button_alone_gets_the_button_on_its_left() {
        let play = rect(700, 500, 34, 34);
        assert_eq!(place_badge(play, ROW, &[], 0, 1.0).rect, rect(656, 497, 40, 40));
        // No room on the left.
        let place = place_badge(rect(650, 500, 34, 34), ROW, &[], 0, 1.0);
        assert_eq!(place.rect.x, 688);
    }

    #[test]
    fn the_button_moves_past_the_buttons_of_the_app() {
        let react = rect(1480, 901, 26, 26);
        let place = place_badge(OWN, ROW, &[react], 0, 1.0);
        assert_eq!(place.rect.x, react.x - 4 - 40);
        // A button that fills the whole row must not push it out of the chat.
        let place = place_badge(OWN, ROW, &[rect(640, 880, 870, 80)], 0, 1.0);
        assert_eq!(place.rect.x, 1473);
    }

    #[test]
    fn a_narrow_window_gets_the_button_on_the_corner() {
        let narrow = rect(1500, 880, 370, 80);
        let place = place_badge(OWN, narrow, &[], 0, 1.0);
        assert!(place.rect.x >= narrow.x && right(place.rect) <= right(narrow));
        assert_eq!(place.rect.y, 860);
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
    fn a_folded_card_opens_again_at_the_same_place() {
        for scale in [1.0, 1.25, 1.5, 2.0] {
            let open = NoteCardLayout::compute(NoteCardKind::Text, 90, scale);
            let folded = NoteCardLayout::folded(scale);
            let corner = (1500, 300);
            let place = |l: &NoteCardLayout| place_card_at(corner, AREA, l.width, l.height);
            let button = |l: &NoteCardLayout| (place(l).x + l.buttons[1].1.x, place(l).y + l.buttons[1].1.y);
            assert_eq!(folded.buttons[1].0, NoteCardButton::Fold);
            assert_eq!(button(&open), button(&folded));
            // Dragged beyond an edge, it stays on the screen.
            for corner in [(-500, -90), (5000, 5000)] {
                let c = place_card_at(corner, AREA, open.width, open.height);
                assert!(c.x >= 0 && right(c) <= 1920 && c.y >= 0 && bottom(c) <= 1032, "{c:?}");
            }
        }
    }

    #[test]
    fn card_buttons_do_not_overlap_and_can_be_hit() {
        use NoteCardKind::{Blocked, Problem, Saved, Text, Working};
        let whole = |(kind, height)| (NoteCardLayout::compute(kind, height, 1.25), height);
        let cards = [(Working, 0), (Text, 60), (Saved, 60), (Problem, 40), (Blocked, 20)].map(whole);
        for (l, height) in cards.into_iter().chain([(NoteCardLayout::folded(1.25), 0)]) {
            for (i, (b, r)) in l.buttons.iter().enumerate() {
                assert_eq!(l.hit_test(r.x + 2, r.y + 2), Some(*b));
                assert!(r.x >= 0 && r.right() <= l.width as i32 && r.bottom() <= l.height as i32);
                for (_, o) in &l.buttons[i + 1..] {
                    assert!(r.right() <= o.x || o.right() <= r.x || r.bottom() <= o.y || o.bottom() <= r.y);
                }
            }
            assert!(l.buttons.iter().take(2).all(|(_, b)| l.title.right() <= b.x), "the heading stays off the buttons");
            assert!(height == 0 || l.hit_test(l.text.x + 5, l.text.y + 5).is_none());
        }
    }
}
