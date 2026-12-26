//! The "ready" dot of someone who has Eqho Unlimited: a small ball of flowing blues that melts
//! into the infinity sign from time to time. Everyone else has the plain dot of `components.slint`.

use std::time::{Duration, Instant};

use eqho_core::signfx::render_unlimited_sign;
use slint::{Rgba8Pixel, SharedPixelBuffer};

/// One unit of `signfx` in the top bar at 100%. It makes the dot 9 pixels wide, like the plain one,
/// and the sign 24. `UnlimitedPicture` in `components.slint` places the picture with the same number.
const UNIT: f32 = 11.8;
/// The open sign with room for its glow.
const WIDTH: f32 = 34.0;
const HEIGHT: f32 = 22.0;
/// How bright it is. This is the calm value.
const LEVEL: f32 = 0.3;

const FIRST_PAUSE_S: f32 = 0.9;
const PAUSE_S: f32 = 15.0;
const MELT_S: f32 = 1.0;
const STAY_S: f32 = 1.8;
const ROUND_S: f32 = MELT_S + STAY_S + MELT_S;

/// After a longer break than this nobody saw the last picture, so the dot starts again as a dot.
const AWAY_S: f32 = 0.5;
/// Later than this the colours would no longer move evenly. They start again during a break.
const CLOCK_END_S: f32 = 100_000.0;

/// The colours in the resting dot move less than half a pixel in this time.
const REST_PAUSE: Duration = Duration::from_millis(65);
const SIGN_PAUSE: Duration = Duration::from_millis(50);
/// Only the melting needs every picture.
const MELT_PAUSE: Duration = Duration::from_millis(16);
/// Without motion there is one still picture. It is drawn again when the colours or the size change.
const STILL_PAUSE: Duration = Duration::from_secs(1);

pub type DotPicture = SharedPixelBuffer<Rgba8Pixel>;

/// How the dot has to look right now.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct DotLook {
    /// Physical pixels per pixel at 100%.
    pub scale: f32,
    pub dark: bool,
    /// False when the system asks for less motion. Then the sign stays open and stands still.
    pub moves: bool,
    /// False when there is no room for the sign. Then it stays a dot.
    pub opens: bool,
}

/// What to show, and when to ask again.
#[derive(Debug)]
pub struct DotFrame {
    /// `None` when the last picture is still right.
    pub dot: Option<DotPicture>,
    /// The sign that stays open, for the popup of the dot.
    pub sign: Option<DotPicture>,
    /// False while the dot is on its way to the sign or back.
    pub at_rest: bool,
    pub pause: Duration,
}

/// Knows what the dot does next.
#[derive(Debug)]
pub struct UnlimitedDot {
    clock_s: f32,
    until_sign_s: f32,
    /// How long the dot has been away from its resting shape.
    round_s: Option<f32>,
    last: Option<Instant>,
    still: Option<DotLook>,
}

impl UnlimitedDot {
    /// `seed` is any number. It picks the colours the dot starts with.
    #[must_use]
    pub fn new(seed: u32) -> Self {
        Self {
            clock_s: (seed % 3_600_000) as f32 / 1000.0,
            until_sign_s: FIRST_PAUSE_S,
            round_s: None,
            last: None,
            still: None,
        }
    }

    pub fn frame(&mut self, now: Instant, look: DotLook, with_sign: bool) -> DotFrame {
        if !look.moves {
            let changed = self.still != Some(look);
            self.still = Some(look);
            return DotFrame {
                dot: changed.then(|| self.draw(if look.opens { 1.0 } else { 0.0 }, look)),
                sign: with_sign.then(|| self.draw(1.0, look)),
                at_rest: true,
                pause: STILL_PAUSE,
            };
        }
        self.still = None;
        let open = self.step(now, look.opens);
        DotFrame {
            dot: Some(self.draw(open, look)),
            sign: with_sign.then(|| self.draw(1.0, look)),
            at_rest: self.round_s.is_none(),
            pause: match open {
                0.0 if self.round_s.is_none() => REST_PAUSE,
                1.0 => SIGN_PAUSE,
                _ => MELT_PAUSE,
            },
        }
    }

    /// Moves on to `now`. 0 is the dot, 1 the open sign.
    fn step(&mut self, now: Instant, opens: bool) -> f32 {
        let gone = self.last.map_or(0.0, |last| now.saturating_duration_since(last).as_secs_f32());
        self.last = Some(now);
        if gone > AWAY_S {
            self.round_s = None;
            self.until_sign_s = (self.until_sign_s - gone).max(FIRST_PAUSE_S);
            if self.clock_s > CLOCK_END_S {
                self.clock_s = 0.0;
            }
            return 0.0;
        }
        // One late picture must not make the shape jump.
        let passed = gone.min(0.1);
        self.clock_s += passed;
        if !opens {
            self.round_s = None;
            self.until_sign_s = FIRST_PAUSE_S;
            return 0.0;
        }
        match self.round_s.map(|round| round + passed) {
            Some(round) if round < ROUND_S => self.round_s = Some(round),
            Some(_) => {
                self.round_s = None;
                self.until_sign_s = PAUSE_S;
            }
            None => {
                self.until_sign_s -= gone;
                if self.until_sign_s <= 0.0 {
                    self.round_s = Some(0.0);
                }
            }
        }
        self.round_s.map_or(0.0, opening)
    }

    fn draw(&self, open: f32, look: DotLook) -> DotPicture {
        let scale = if look.scale.is_finite() { look.scale.clamp(0.5, 6.0) } else { 1.0 };
        // Even numbers, so that the middle is in the same place at every size.
        let even = |size: f32| (size * scale / 2.0).ceil() as u32 * 2;
        let (width, height) = (even(WIDTH), even(HEIGHT));
        // Just above 0 it is the dot, but already in its place in the picture of the sign.
        let open = open.max(1e-4);
        let light = if look.dark { 0.0 } else { 1.0 };
        let pixels =
            render_unlimited_sign(width, height, UNIT * scale, self.clock_s, open, LEVEL, light);
        SharedPixelBuffer::clone_from_slice(&pixels, width, height)
    }
}

/// How far the sign is open, `round` seconds after the dot began to melt.
fn opening(round: f32) -> f32 {
    let x = (round.min(ROUND_S - round) / MELT_S).clamp(0.0, 1.0);
    x * x * (3.0 - 2.0 * x)
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    const LOOK: DotLook = DotLook { scale: 1.0, dark: true, moves: true, opens: true };

    /// First and last column with something else than glow in it.
    fn sides(picture: &DotPicture) -> (usize, usize) {
        let width = picture.width() as usize;
        let filled: Vec<usize> =
            (0..width).filter(|x| picture.as_slice().iter().skip(*x).step_by(width).any(|p| p.a > 200)).collect();
        (*filled.first().unwrap(), *filled.last().unwrap())
    }

    /// Runs the dot as the app does. Returns for each picture: seconds since the start, open.
    fn watch(dot: &mut UnlimitedDot, start: Instant, seconds: f32) -> Vec<(f32, f32)> {
        let (mut at, mut seen) = (Duration::ZERO, Vec::new());
        while at.as_secs_f32() < seconds {
            let frame = dot.frame(start + at, LOOK, false);
            seen.push((at.as_secs_f32(), dot.round_s.map_or(0.0, opening)));
            at += frame.pause;
        }
        seen
    }

    #[test]
    fn the_sign_opens_after_a_second_and_then_every_15_seconds() {
        let seen = watch(&mut UnlimitedDot::new(7), Instant::now(), 45.0);
        let mut opened = Vec::new();
        for pair in seen.windows(2) {
            assert!((pair[1].1 - pair[0].1).abs() < 0.12, "a jump at {}", pair[1].0);
            if pair[0].1 == 0.0 && pair[1].1 > 0.0 {
                opened.push(pair[1].0);
            }
        }
        assert_eq!(opened.len(), 3, "{opened:?}");
        assert!((0.8..1.3).contains(&opened[0]), "{opened:?}");
        assert!(opened.windows(2).all(|two| (18.0..20.0).contains(&(two[1] - two[0]))), "{opened:?}");
        assert!(seen.iter().any(|(_, open)| *open == 1.0));
    }

    #[test]
    fn it_draws_few_pictures_while_nothing_melts() {
        let seen = watch(&mut UnlimitedDot::new(7), Instant::now(), 60.0);
        let a_second = seen.len() as f32 / 60.0;
        assert!((13.0..26.0).contains(&a_second), "{a_second} pictures a second");
    }

    #[test]
    fn after_a_break_it_is_a_dot_again() {
        let (mut dot, start) = (UnlimitedDot::new(7), Instant::now());
        assert!(watch(&mut dot, start, 2.5).last().unwrap().1 > 0.9, "the sign is open");
        let back = start + Duration::from_secs(5);
        assert!(dot.frame(back, LOOK, false).at_rest);
        // The window was away for a short time only. The next sign still waits.
        let mut dot = UnlimitedDot::new(7);
        watch(&mut dot, start, 6.0);
        dot.frame(start + Duration::from_secs(8), LOOK, false);
        assert!(dot.until_sign_s > 10.0);
    }

    #[test]
    fn the_left_side_stays_in_place() {
        for scale in [1.0, 1.25, 1.5, 2.0, 3.0] {
            let dot = UnlimitedDot::new(7);
            let look = DotLook { scale, ..LOOK };
            let (small, open) = (dot.draw(0.0, look), dot.draw(1.0, look));
            assert_eq!((small.width(), small.height()), (open.width(), open.height()));
            let (small, open) = (sides(&small), sides(&open));
            assert!(small.0.abs_diff(open.0) <= 1, "{small:?} and {open:?} at {scale}");
            let wide = |side: (usize, usize)| (side.1 - side.0 + 1) as f32 / scale;
            assert!((8.0..10.1).contains(&wide(small)), "dot {} at {scale}", wide(small));
            assert!((22.0..25.0).contains(&wide(open)), "sign {} at {scale}", wide(open));
        }
    }

    #[test]
    fn without_motion_the_open_sign_stands_still() {
        let (mut dot, now) = (UnlimitedDot::new(7), Instant::now());
        let look = DotLook { moves: false, ..LOOK };
        let first = dot.frame(now, look, false);
        let (left, right) = sides(&first.dot.unwrap());
        assert!(right - left > 20, "the sign is open");
        assert!(first.at_rest);
        assert!(dot.frame(now + STILL_PAUSE, look, false).dot.is_none(), "nothing changed");
        let light = DotLook { dark: false, ..look };
        assert!(dot.frame(now + STILL_PAUSE * 2, light, false).dot.is_some());
    }

    #[test]
    fn without_room_it_stays_a_dot() {
        let start = Instant::now();
        for moves in [true, false] {
            let mut dot = UnlimitedDot::new(7);
            let look = DotLook { opens: false, moves, ..LOOK };
            for i in 0..60 {
                let frame = dot.frame(start + Duration::from_millis(i * 65), look, false);
                assert!(frame.at_rest);
                if let Some(picture) = frame.dot {
                    let (left, right) = sides(&picture);
                    assert!(right - left < 11, "it opened");
                }
            }
        }
    }

    #[test]
    fn odd_sizes_do_not_break_it() {
        for scale in [f32::NAN, 0.0, -3.0, 1000.0] {
            let picture = UnlimitedDot::new(u32::MAX).draw(0.5, DotLook { scale, ..LOOK });
            assert!(picture.width() > 0 && picture.height() > 0);
        }
    }
}
