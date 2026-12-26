//! The mark of Eqho Unlimited: a dot of flowing blues that melts into an infinity sign.
//!
//! The same drawing as `eqho-mobile-ffi/src/sign_ffi.rs`, so that both apps show the same sign.
//!
//! The sign is one round band that crosses over itself. `open` pulls the closed curve apart and makes
//! the band thinner, so the dot swells into a drop, two holes open and the sign is there.

use std::f32::consts::PI;

const MAX_WIDTH: u32 = 720;
const MAX_HEIGHT: u32 = 400;
/// Pictures with fewer pixels are drawn by one worker.
const SMALL: usize = 5000;
/// Points per strand. The sign is two strands, from one outer end to the other and back.
const STEPS: usize = 39;
const POINTS: usize = STEPS + 1;
/// The loops over all points work on this many at once.
const LANES: usize = 8;
const _: () = assert!(POINTS % LANES == 0);

/// The colours of the dot, from deep blue to a very bright one.
const DOT_BLUES: [[f32; 3]; 5] =
    [[0.01, 0.15, 0.78], [0.02, 0.36, 0.96], [0.03, 0.60, 1.00], [0.14, 0.82, 1.00], [0.55, 0.96, 1.00]];
/// The blobs of colour in the dot. They are wide and weak, so the colours blend without a harsh step.
const DOT_BLOBS: [BlobKind; 9] = [
    BlobKind { size: 0.80, power: -0.56, life: 6.5 },
    BlobKind { size: 0.76, power: -0.52, life: 8.1 },
    BlobKind { size: 0.70, power: 0.42, life: 7.3 },
    BlobKind { size: 0.58, power: 0.40, life: 5.3 },
    BlobKind { size: 0.56, power: -0.42, life: 6.1 },
    BlobKind { size: 0.54, power: 0.38, life: 5.7 },
    BlobKind { size: 0.45, power: 0.38, life: 4.3 },
    BlobKind { size: 0.43, power: 0.40, life: 4.7 },
    BlobKind { size: 0.47, power: 0.36, life: 5.1 },
];
/// Half the width of the curve of the open sign. The band around it adds its radius.
const SIGN_HALF: f32 = 0.86;
const SIGN_HEIGHT: f32 = 0.375;
const BAND: f32 = 0.150;
/// Where the dot rests in the picture of the whole sign. Its left side is the left side of the sign.
const DOT_REST: f32 = -0.63;
/// How far the glow reaches outside the shape.
const GLOW_REACH: f32 = 0.42;

/// `size` is counted in radii of the dot, a `power` below 0 makes it darker, `life` is in seconds.
struct BlobKind {
    size: f32,
    power: f32,
    life: f32,
}

/// `e^x` for x up to 0, exact to about 0.0002. Light needs no more, and it is several times faster.
#[inline]
fn fade(x: f32) -> f32 {
    let t = (x * std::f32::consts::LOG2_E).clamp(-120.0, 0.0);
    let whole = t as i32 - 1;
    let f = t - whole as f32;
    let part = 1.0 + f * (0.693_147 + f * (0.240_227 + f * (0.055_504 + f * 0.011_122)));
    f32::from_bits(((whole + 127) << 23) as u32) * part
}

#[inline]
fn mix(a: f32, b: f32, t: f32) -> f32 {
    a + (b - a) * t
}

#[inline]
fn mix3(a: [f32; 3], b: [f32; 3], t: f32) -> [f32; 3] {
    [mix(a[0], b[0], t), mix(a[1], b[1], t), mix(a[2], b[2], t)]
}

/// A random number from 0 to 1, always the same one for the same input.
fn chance(a: u32, b: u32) -> f32 {
    let mut hash = a.wrapping_mul(0x9E37_79B1) ^ b.wrapping_mul(0x85EB_CA77);
    hash = (hash ^ (hash >> 15)).wrapping_mul(0x2C1B_3C6D);
    hash = (hash ^ (hash >> 12)).wrapping_mul(0x297A_2D39);
    ((hash ^ (hash >> 15)) >> 8) as f32 / 16_777_216.0
}

impl BlobKind {
    /// It grows softly at a random place, flows through the dot and melts away. Then it comes back elsewhere.
    fn now(&self, time: f32, seed: u32) -> (f32, f32, f32) {
        let age = time / self.life + chance(seed, 0);
        let (round, age) = (age.floor() as i32 as u32, age.fract());
        let pick = |n: u32| chance(round, 16 * seed + n);
        // A dark blob in the middle looks like an eye, so these stay near the rim.
        let from_middle = if self.power < 0.0 { 0.62 + 0.30 * pick(1) } else { 0.78 * pick(1).sqrt() };
        let (sy, sx) = (2.0 * PI * pick(2)).sin_cos();
        let (dy, dx) = (2.0 * PI * pick(3)).sin_cos();
        let drift = 1.10 * (age - 0.5);
        let grown = (PI * age).sin();
        (from_middle * sx + drift * dx, from_middle * sy + drift * dy, self.power * grown * grown)
    }
}

#[inline]
fn smooth(from: f32, to: f32, x: f32) -> f32 {
    let t = ((x - from) / (to - from)).clamp(0.0, 1.0);
    t * t * (3.0 - 2.0 * t)
}

/// Everything of one frame that is the same for all its pixels.
struct Scene {
    light: f32,
    level: f32,
    /// How far the sign is one drop, on its way from or to the dot. 0 is a band that crosses over itself.
    melt: f32,
    radius: f32,
    half_width: f32,
    height: f32,
    /// How far the shape is moved, so that its left side stays in place while it opens.
    x: f32,
    /// Half a pixel's worth of edge smoothing.
    edge: f32,
    /// The colour between the blobs, from 0 (deep blue) to 1 (the brightest).
    base: f32,
    /// Where each of the `DOT_BLOBS` is right now, and how strong.
    blobs: [(f32, f32, f32); DOT_BLOBS.len()],
    strands: [Strand; 2],
}

struct Strand {
    x: [f32; POINTS],
    y: [f32; POINTS],
}

/// Where a pixel lies relative to the middle line of the band.
struct Near {
    distance: f32,
    dx: f32,
    dy: f32,
}

fn curve(at: f32, half_width: f32, height: f32) -> (f32, f32) {
    let (s, c) = at.sin_cos();
    let k = 1.0 + 0.62 * s * s;
    (half_width * c / k, -height * 2.42 * s * c / k)
}

impl Strand {
    fn new(from: f32, half_width: f32, height: f32) -> Self {
        let points: [_; POINTS] =
            std::array::from_fn(|i| curve(from + PI * i as f32 / STEPS as f32, half_width, height));
        Self { x: points.map(|p| p.0), y: points.map(|p| p.1) }
    }

    /// Squared distance to every point, and the smallest one.
    #[inline]
    fn squares(&self, x: f32, y: f32, out: &mut [f32; POINTS]) -> f32 {
        for ((q, px), py) in out.iter_mut().zip(&self.x).zip(&self.y) {
            let (dx, dy) = (x - px, y - py);
            *q = dx * dx + dy * dy;
        }
        let mut best = [f32::MAX; LANES];
        for chunk in out.chunks_exact(LANES) {
            for (b, q) in best.iter_mut().zip(chunk) {
                *b = if *q < *b { *q } else { *b };
            }
        }
        best.iter().copied().fold(f32::MAX, f32::min)
    }

    /// The nearest place on the smooth line through the points.
    fn near(&self, x: f32, y: f32, squares: &[f32; POINTS], smallest: f32) -> Near {
        let index = squares.iter().position(|q| *q <= smallest).unwrap_or(0).clamp(1, STEPS - 1);
        let (before, here, after) = (squares[index - 1], squares[index], squares[index + 1]);
        let bend = (before - 2.0 * here + after).max(1e-9);
        let f = (0.5 * (before - after) / bend).clamp(-1.0, 1.0);
        let at = |line: &[f32; POINTS]| {
            let (a, b, c) = (line[index - 1], line[index], line[index + 1]);
            b + f * ((c - a) * 0.5 + f * (a - 2.0 * b + c) * 0.5)
        };
        let (dx, dy) = (x - at(&self.x), y - at(&self.y));
        Near { distance: (dx * dx + dy * dy).sqrt(), dx, dy }
    }
}

impl Scene {
    fn new(unit: f32, time: f32, open: f32, level: f32, light: f32) -> Self {
        let open = if open.is_finite() { open.clamp(0.0, 1.0) } else { 0.0 };
        let level = level.clamp(0.0, 1.0);
        let dot = 0.36 + 0.010 * (time * 1.4).sin() + 0.042 * level;
        let (half_width, height) = (mix(0.01, SIGN_HALF, open), SIGN_HEIGHT * open);
        Self {
            light: light.clamp(0.0, 1.0),
            level,
            melt: smooth(0.0, 0.42, 1.0 - open),
            radius: mix(dot, BAND, open),
            half_width,
            height,
            x: if open > 0.0 { DOT_REST * (1.0 - open) } else { 0.0 },
            edge: 0.75 / unit,
            // With energy in it, after the purchase, the sign gets brighter.
            base: 0.47 + 0.16 * (level - 0.3) * open,
            blobs: std::array::from_fn(|i| DOT_BLOBS[i].now(time, i as u32)),
            strands: [Strand::new(0.0, half_width, height), Strand::new(PI, half_width, height)],
        }
    }

    fn is_flat(&self) -> bool {
        self.height <= 0.002
    }

    /// Distance to the line as if it was a liquid: where the two loops come close, the gap between them fills.
    fn liquid(&self, squares: &[[f32; POINTS]; 2]) -> f32 {
        let nearest = |points: &[f32]| points.iter().copied().fold(f32::MAX, f32::min);
        let [first, second] = squares.each_ref().map(|s| s.split_at(POINTS / 2));
        let right = nearest(first.0).min(nearest(second.1)).sqrt();
        let left = nearest(first.1).min(nearest(second.0)).sqrt();
        let reach = 0.32 * self.melt * smooth(0.0, 0.30, self.half_width) + 1e-4;
        let gap = (1.0 - (left - right).abs() / reach).max(0.0);
        left.min(right) - 0.25 * reach * gap * gap
    }

    /// The drop: both strands as one surface. It bends softly, so there is no seam where they meet.
    fn drop(&self, x: f32, y: f32, squares: &[[f32; POINTS]; 2], distance: f32) -> ([f32; 3], f32) {
        let smallest = squares.iter().flatten().copied().fold(f32::MAX, f32::min);
        let soft = 0.03 + 0.17 * self.melt * smooth(0.0, 0.30, self.half_width);
        let spread = 1.0 / (6.0 * soft * soft);
        let (mut sum, mut sx, mut sy) = (0.0, 0.0, 0.0);
        for (strand, squares) in self.strands.iter().zip(squares) {
            for i in 0..POINTS {
                let near = (1.0 - (squares[i] - smallest) * spread).max(0.0);
                let weight = near * near * near * near;
                sum += weight;
                sx += weight * strand.x[i];
                sy += weight * strand.y[i];
            }
        }
        let (dx, dy) = (x - sx / sum, y - sy / sum);
        // Upright exactly at the outline, as on the dot. Else the rim gets wide and flat.
        let steep = (distance / (dx * dx + dy * dy).sqrt().max(1e-4)).min(1.0);
        self.surface(&Near { distance, dx: dx * steep, dy: dy * steep }, x, y)
    }

    /// The finished sign: the first strand runs over the second one and throws a soft shadow on it.
    fn band(&self, x: f32, y: f32, squares: &[[f32; POINTS]; 2], smallest: [f32; 2]) -> ([f32; 3], f32) {
        let [over, under] = [0, 1].map(|i| self.strands[i].near(x, y, &squares[i], smallest[i]));
        let outside = over.distance - self.radius;
        // At the outer ends the strands go over into each other, there the nearest one counts.
        let crossing = 1.0 - smooth(0.45, 0.70, x.abs());
        let nearest = if over.distance < under.distance { 1.0 } else { 0.0 };
        let on_top = mix(nearest, 1.0 - smooth(-self.edge, self.edge, outside), crossing);
        let near = Near {
            distance: over.distance.min(under.distance),
            dx: mix(under.dx, over.dx, on_top),
            dy: mix(under.dy, over.dy, on_top),
        };
        let (color, cover) = self.surface(&near, x, y);
        if outside <= -self.edge || under.distance >= self.radius {
            return (color, cover);
        }
        let shadow = 0.50
            * fade(-outside.max(0.0) * 13.0)
            * smooth(-self.edge, self.edge, outside)
            * (1.0 - smooth(0.22, 0.42, x.abs()));
        (mix3(color, mix3([0.0, 0.03, 0.22], [0.01, 0.10, 0.50], self.light), shadow), cover)
    }

    /// Colour of the surface, and how much of the pixel it covers.
    fn surface(&self, near: &Near, x: f32, y: f32) -> ([f32; 3], f32) {
        let cover = 1.0 - ((near.distance - self.radius + self.edge) / (2.0 * self.edge)).clamp(0.0, 1.0);
        if cover <= 0.0 {
            return ([0.0; 3], 0.0);
        }
        let (light, level) = (self.light, self.level);
        let mut col = self.blues(x, y);

        // A thin rim and a soft shine from the top left.
        let (nx, ny) = (near.dx / self.radius, near.dy / self.radius);
        let nz = (1.0 - (nx * nx + ny * ny)).max(0.0).sqrt().max(1e-3);
        let length = (nx * nx + ny * ny + nz * nz).sqrt();
        let (nx, ny, nz) = (nx / length, ny / length, nz / length);
        let rim = (1.0 - nz) * (1.0 - nz) * (1.0 - nz).max(0.0).sqrt().sqrt();
        let rim_dark = rim * (1.0 - light) * 0.65 * (0.7 + 0.5 * level);
        for (c, rim) in col.iter_mut().zip([0.30, 0.55, 1.00]) {
            *c += rim * rim_dark;
        }
        col = mix3(col, [0.44, 0.60, 0.86], (rim * light * 0.36).clamp(0.0, 0.7));
        let facing = (nx * -0.4504 + ny * -0.6005 + nz * 0.6608).max(0.0);
        let shine = (facing.powi(64) * 0.42 + facing.powi(6) * 0.12) * mix(1.0, 0.85, light);
        (col.map(|c| mix(1.0 - fade(-(c + shine) * 1.25), (c + shine).clamp(0.0, 1.0), light)), cover * 0.97)
    }

    /// Soft blobs in many blues that come and go at random and melt into each other.
    /// Patches with an edge look like oil in water, something that goes around in a circle like a wheel.
    fn blues(&self, x: f32, y: f32) -> [f32; 3] {
        let (x, y) = (x / (self.half_width + self.radius), y / (self.height + self.radius));
        let mut place = self.base;
        for (kind, (at_x, at_y, power)) in DOT_BLOBS.iter().zip(self.blobs) {
            let (dx, dy) = (x - at_x, y - at_y);
            place += power * fade(-(dx * dx + dy * dy) / (2.0 * kind.size * kind.size));
        }
        // From the first to the last colour, slower towards both ends.
        let off = 2.0 * place - 1.0;
        let place = (0.5 + 0.5 * off / (1.0 + off * off * off * off).sqrt().sqrt()) * (DOT_BLUES.len() - 1) as f32;

        // A smooth curve through all colours. Straight lines between them would show as faint rings.
        let last = DOT_BLUES.len() - 1;
        let index = (place as usize).min(last - 1);
        let f = place - index as f32;
        let [a, b, c, d] = [index.saturating_sub(1), index, index + 1, (index + 2).min(last)].map(|i| DOT_BLUES[i]);
        std::array::from_fn(|i| {
            let (slope, bend) = (c[i] - a[i], 2.0 * a[i] - 5.0 * b[i] + 4.0 * c[i] - d[i]);
            let curl = 3.0 * (b[i] - c[i]) + d[i] - a[i];
            let color = (b[i] + 0.5 * f * (slope + f * (bend + f * curl))).clamp(0.0, 0.98);
            // On the dark theme `surface` turns light into colour with 1 - e^(-1.25 x). This is the way back.
            mix(-(1.0 - color).ln() / 1.25, color, self.light)
        })
    }

    /// Premultiplied colour and coverage of one pixel.
    fn pixel(&self, x: f32, y: f32) -> [f32; 4] {
        let x = x - self.x;
        let reach = self.radius + GLOW_REACH;
        if x.abs() > self.half_width + reach || y.abs() > self.height + reach {
            return [0.0; 4];
        }
        let (mut color, mut cover) = ([0.0; 3], 0.0);
        let far;
        if self.is_flat() {
            // Both strands are the same short line. The dot is drawn all the time and must be cheap.
            let (dx, dy) = (x - x.clamp(-self.half_width, self.half_width), y);
            let distance = (dx * dx + dy * dy).sqrt();
            far = distance - self.radius;
            if far <= self.edge {
                (color, cover) = self.surface(&Near { distance, dx, dy }, x, y);
            }
        } else {
            let mut squares = [[0.0_f32; POINTS]; 2];
            let smallest = [0, 1].map(|i| self.strands[i].squares(x, y, &mut squares[i]));
            let distance =
                if self.melt > 0.0 { self.liquid(&squares) } else { smallest[0].min(smallest[1]).sqrt() };
            far = distance - self.radius;
            if far <= self.edge + 0.02 {
                let none = ([0.0; 3], 0.0);
                let band = if self.melt < 1.0 { self.band(x, y, &squares, smallest) } else { none };
                let drop = if self.melt > 0.0 { self.drop(x, y, &squares, distance) } else { none };
                cover = mix(band.1, drop.1, self.melt);
                for i in 0..3 {
                    color[i] = mix(band.0[i] * band.1, drop.0[i] * drop.1, self.melt) / cover.max(1e-4);
                }
            }
        }
        if far > GLOW_REACH {
            return [0.0; 4];
        }

        let far = far.max(0.0);
        let glow = fade(-far * 8.9) * mix(0.34, 0.16, self.light) * (1.0 - smooth(0.0, GLOW_REACH, far));
        let halo = mix3([0.16, 0.46, 1.00], [0.10, 0.45, 0.95], self.light);
        let around = glow * (1.0 - cover);
        [
            color[0] * cover + halo[0] * around,
            color[1] * cover + halo[1] * around,
            color[2] * cover + halo[2] * around,
            cover + around,
        ]
    }
}

/// One premultiplied RGBA8 frame (`width * height * 4` bytes).
///
/// With `open` 0 it is the resting dot in the middle of the picture. Above that it is the picture of the
/// sign, and the dot melts into it until 1. `unit` is the size in pixels of 1.0 in this file: the dot is
/// about 0.75 wide, the sign 2.02. `level` is the energy of the light, 0.3 is calm, and `light` is 0 on
/// the dark and 1 on the light theme.
pub fn render_unlimited_sign(
    width: u32,
    height: u32,
    unit: f32,
    time_s: f32,
    open: f32,
    level: f32,
    light: f32,
) -> Vec<u8> {
    let w = width.clamp(1, MAX_WIDTH) as usize;
    let h = height.clamp(1, MAX_HEIGHT) as usize;
    let unit = if unit.is_finite() { unit.max(8.0) } else { h as f32 };
    let scene = Scene::new(unit, time_s, open, level, light);
    let mut out = vec![0_u8; w * h * 4];
    // Rows in the middle cost the most, so three workers take turns row by row. For a small picture it
    // takes longer to start them than to draw.
    let workers = if w * h < SMALL { 1 } else { 3 };
    let mut lanes: [Vec<(usize, &mut [u8])>; 3] = [Vec::new(), Vec::new(), Vec::new()];
    for (y, row) in out.chunks_exact_mut(w * 4).enumerate() {
        lanes[y % workers].push((y, row));
    }
    let draw = |lane: Vec<(usize, &mut [u8])>| {
        for (yi, row) in lane {
            let y = (yi as f32 + 0.5 - h as f32 / 2.0) / unit;
            for (xi, pixel) in row.chunks_exact_mut(4).enumerate() {
                let color = scene.pixel((xi as f32 + 0.5 - w as f32 / 2.0) / unit, y);
                let alpha = (color[3].clamp(0.0, 1.0) * 255.0) as u8;
                for (to, from) in pixel.iter_mut().zip(color) {
                    *to = ((from.clamp(0.0, 1.0) * 255.0) as u8).min(alpha);
                }
            }
        }
    };
    let [first, second, third] = lanes;
    if workers == 1 {
        draw(first);
        return out;
    }
    std::thread::scope(|scope| {
        scope.spawn(|| draw(second));
        scope.spawn(|| draw(third));
        draw(first);
    });
    out
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    const W: u32 = 300;
    const H: u32 = 165;
    const UNIT: f32 = 114.0;

    fn alpha(frame: &[u8], x: f32, y: f32) -> u8 {
        let px = (W as f32 / 2.0 + x * UNIT) as usize;
        let py = (H as f32 / 2.0 + y * UNIT) as usize;
        frame[(py * W as usize + px) * 4 + 3]
    }

    #[test]
    fn the_dot_is_round_and_opens_into_the_same_sign() {
        for light in [0.0, 1.0] {
            let dot = render_unlimited_sign(W, H, UNIT, 1.2, 0.0, 0.3, light);
            let sign = render_unlimited_sign(W, H, UNIT, 1.2, 1.0, 0.3, light);
            assert!(alpha(&dot, 0.0, 0.0) > 230);
            for (x, y) in [(0.30, 0.0), (-0.30, 0.0), (0.0, 0.30), (0.0, -0.30)] {
                assert!(alpha(&dot, x, y) > 230, "the dot is filled at {x} {y}");
            }
            for (x, y) in [(0.50, 0.0), (-0.50, 0.0), (0.0, 0.50), (0.0, -0.50)] {
                assert!(alpha(&dot, x, y) < 120, "the dot ends before {x} {y}");
            }
            assert!(alpha(&sign, 0.55, 0.0) < 120, "the sign has a hole");
            assert!(alpha(&sign, 0.92, 0.0) > 230, "the sign has its full width");
        }
    }

    /// Colours from left to right and from top to bottom through the dot, without its rim.
    fn dot_colors(time: f32, light: f32) -> [[[i32; 3]; 29]; 2] {
        let dot = render_unlimited_sign(60, 60, 60.0, time, 0.0, 0.3, light);
        let at = |x: usize, y: usize| std::array::from_fn(|i| i32::from(dot[(y * 60 + x) * 4 + i]));
        [std::array::from_fn(|k| at(16 + k, 30)), std::array::from_fn(|k| at(30, 16 + k))]
    }

    fn far(a: [i32; 3], b: [i32; 3]) -> i32 {
        a.iter().zip(b).map(|(a, b)| (a - b).abs()).max().unwrap()
    }

    #[test]
    fn the_dot_melts_into_the_sign_as_one_drop() {
        const HOLES: [f32; 2] = [-0.5, 0.5];
        for light in [0.0, 1.0] {
            let sign = render_unlimited_sign(W, H, UNIT, 1.2, 1.0, 0.3, light);
            assert!(HOLES.iter().all(|x| alpha(&sign, *x, 0.0) < 120), "two holes in the finished sign");
            let drop = render_unlimited_sign(W, H, UNIT, 1.2, 0.45, 0.3, light);
            for x in -8..=1 {
                assert!(alpha(&drop, x as f32 * 0.1, 0.0) > 230, "a hole in the drop at {x}");
            }
            let dot = render_unlimited_sign(W, H, UNIT, 1.2, 0.0001, 0.3, light);
            assert!(alpha(&dot, DOT_REST, 0.0) > 230, "the dot is in its place");
            assert!(alpha(&dot, 0.2, 0.0) < 20, "only the dot");

            // Without jumps, at 60 pictures a second.
            let mut before = dot;
            for i in 1..=60 {
                let open = smooth(0.0, 1.0, i as f32 / 60.0);
                let frame = render_unlimited_sign(W, H, UNIT, 1.2, open, 0.3, light);
                assert!(frame.chunks_exact(4).all(|p| p[0] <= p[3] && p[1] <= p[3] && p[2] <= p[3]));
                let sum: u64 = frame.iter().zip(&before).map(|(a, b)| u64::from(a.abs_diff(*b))).sum();
                let mean = sum as f32 / frame.len() as f32;
                assert!(mean < 9.0, "a jump of {mean} at {open}, light {light}");
                before = frame;
            }
        }
    }

    #[test]
    fn the_sign_is_one_calm_band_in_the_blues_of_the_dot() {
        let color = |frame: &[u8], x: f32, y: f32| -> [i32; 3] {
            let px = (W as f32 / 2.0 + x * UNIT) as usize;
            let py = (H as f32 / 2.0 + y * UNIT) as usize;
            std::array::from_fn(|i| i32::from(frame[(py * W as usize + px) * 4 + i]))
        };
        for light in [0.0, 1.0] {
            for step in 0..60 {
                let sign = render_unlimited_sign(W, H, UNIT, step as f32 * 3.1, 1.0, 0.3, light);
                for p in sign.chunks_exact(4).filter(|p| p[3] > 245) {
                    let [r, g, b] = [0, 1, 2].map(|i| i32::from(p[i]));
                    assert!(r <= g + 5 && g <= b + 5, "not blue at step {step}, light {light}: {r} {g} {b}");
                }
                // Along the lower strand it is darker right beside the upper one than before and after it.
                let sum = |x, y| color(&sign, x, y).iter().sum::<i32>();
                for side in [-1.0, 1.0] {
                    let shadow = sum(side * 0.127, side * 0.133);
                    let around = (sum(0.0, 0.0) + sum(side * 0.255, side * 0.25)) / 2;
                    assert!(shadow + 40 < around, "no crossing at step {step}, light {light}: {shadow} {around}");
                }
            }
        }
    }

    #[test]
    fn the_colors_in_the_dot_melt_into_each_other() {
        for light in [0.0, 1.0] {
            let (mut plain, mut deep, mut bright, mut eyes) = (0, 0, 0, 0);
            for step in 0..600 {
                let lines = dot_colors(step as f32 * 0.7, light);
                for line in &lines {
                    for pair in line.windows(2) {
                        let edge = far(pair[0], pair[1]);
                        assert!(edge < 35, "an edge of {edge} at step {step}, light {light}");
                    }
                }
                for [r, g, b] in lines.iter().flatten().copied() {
                    assert!(r <= g + 5 && g <= b + 5, "not blue at step {step}, light {light}: {r} {g} {b}");
                    deep += i32::from(g < 110);
                    bright += i32::from(g > 215);
                }
                plain += i32::from(lines.iter().all(|line| line.iter().all(|c| far(*c, line[14]) < 30)));
                let [across, down] = &lines;
                let ring = [across[2], across[26], down[2], down[26]];
                eyes += i32::from(ring.iter().all(|c| c[1] > across[14][1] + 35));
            }
            let all = 600 * 58;
            assert!(plain < 30, "only one colour in {plain} of 600 pictures, light {light}");
            assert!(eyes < 12, "a dark middle in {eyes} of 600 pictures, light {light}");
            assert!(deep > all / 10, "deep blue, light {light}: {deep} of {all}");
            assert!(bright > all / 10, "bright blue, light {light}: {bright} of {all}");
        }
    }

    #[test]
    fn the_dot_never_runs_in_a_loop_and_never_jumps() {
        type Lines = [[[i32; 3]; 29]; 2];
        let differ = |a: &Lines, b: &Lines| {
            a.iter().flatten().zip(b.iter().flatten()).map(|(a, b)| far(*a, *b)).max().unwrap()
        };
        // Three quarters of an hour, and a phone that has shown the dot for two days.
        for start in [0.0, 172_800.0] {
            let pictures: Vec<_> = (0..400).map(|i| dot_colors(start + i as f32 * 6.7, 0.0)).collect();
            // One picture can look like an earlier one, but what follows must be different.
            let parts: Vec<_> = pictures.windows(3).collect();
            for (i, a) in parts.iter().enumerate() {
                let again = parts[..i].iter().any(|b| a.iter().zip(*b).all(|(a, b)| differ(a, b) < 25));
                assert!(!again, "part {i} after {start} seconds was there before");
            }
            // The app shows 20 pictures a second.
            for i in 0..1200 {
                let t = start + i as f32 * 0.05;
                let jump = differ(&dot_colors(t, 0.0), &dot_colors(t + 0.05, 0.0));
                assert!(jump < 20, "a jump of {jump} at {t}");
            }
        }
    }

    #[test]
    fn quick_maths_is_close_enough() {
        for i in 0..4000 {
            let down = -(i as f32) * 0.005;
            assert!((fade(down) - down.exp()).abs() < 0.0005, "exp at {down}");
        }
    }

    #[test]
    fn odd_input_does_not_panic() {
        assert_eq!(render_unlimited_sign(0, 0, 0.0, 0.0, 0.0, 0.0, 0.0).len(), 4);
        let frame = render_unlimited_sign(9_000, 9_000, f32::NAN, f32::NAN, f32::NAN, 9.0, -4.0);
        assert_eq!(frame.len(), (MAX_WIDTH * MAX_HEIGHT * 4) as usize);
    }
}
