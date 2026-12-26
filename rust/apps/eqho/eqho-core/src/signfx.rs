//! Eqho Unlimited as blue glass: the infinity sign, and the small dot next to the logo that melts into it.
//!
//! The same drawing as `eqho-mobile-ffi/src/sign_ffi.rs`, so that both apps show the same sign.
//!
//! An infinity sign pressed flat is a pill: the same closed curve, with no height and a thick
//! tube around it. `morph` pulls the curve apart and makes the tube thinner, so two holes open.
//! At `morph = 0` the light is that of `pillfx`; towards 1 its two waves run
//! along the curve instead, with the same rainbow edge.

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
/// Half the length of the closed shape between its round ends, in pill heights.
const PILL: f32 = 0.55;
const DOT: f32 = 0.01;
const DOT_PRISM: f32 = 1.5;
/// The dot's glass on the light theme.
const DOT_BODY: [f32; 3] = [0.040, 0.215, 0.520];
const DOT_TINT: [f32; 3] = [0.050, 0.320, 0.800];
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
/// Where the dot rests in the picture of the whole sign. Its left side is the left side of the sign.
const DOT_REST: f32 = -0.63;
/// How far the glow reaches outside the shape, in pill heights.
const GLOW_REACH: f32 = 0.42;

const _: () = assert!(POINTS % LANES == 0);

/// The two blue waves of the pill, running along the curve. Turns have to be whole, so they close.
const RIBBONS: [Ribbon; 2] = [
    Ribbon {
        turns: 2.0,
        speed: 1.10,
        start: 0.0,
        swing: 0.50,
        width: 0.36,
        fringe: 0.27,
        color: [0.42, 0.53, 1.00],
        ink: [0.130, 0.330, 0.800],
        strength: 0.92,
    },
    Ribbon {
        turns: 3.0,
        speed: -0.85,
        start: 1.9,
        swing: 0.52,
        width: 0.22,
        fringe: -0.19,
        color: [0.50, 0.95, 1.00],
        ink: [0.110, 0.540, 0.900],
        strength: 0.74,
    },
];

/// `size` is counted in radii of the dot, a `power` below 0 makes it darker, `life` is in seconds.
struct BlobKind {
    size: f32,
    power: f32,
    life: f32,
}

struct Ribbon {
    turns: f32,
    speed: f32,
    start: f32,
    swing: f32,
    width: f32,
    /// How far red lies on one side and blue on the other, as in glass. Gives the rainbow edge.
    fringe: f32,
    /// On the dark theme light is added, on the light theme it is painted.
    color: [f32; 3],
    ink: [f32; 3],
    strength: f32,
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

/// `sin(x)`, exact to about 0.001.
#[inline]
fn wave(x: f32) -> f32 {
    let turns = x * (0.5 / PI);
    let t = turns - (turns + 0.5 * turns.signum()) as i32 as f32;
    let rough = 8.0 * t - 16.0 * t * t.abs();
    rough + 0.225 * (rough * rough.abs() - rough)
}

#[inline]
fn gauss(x: f32, width: f32) -> f32 {
    fade(-(x * x) / (2.0 * width * width))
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
    time: f32,
    level: f32,
    light: f32,
    morph: f32,
    prism: f32,
    /// 0 = light of the pill, 1 = ribbons along the sign.
    ribbons: f32,
    glow: f32,
    /// How far the sign is one drop, on its way from or to the dot. 0 is glass over glass.
    melt: f32,
    is_dot: bool,
    /// Light is painted on the pale glass of the light theme. The dot has strong blue glass there too, and
    /// light is added as on the dark theme: painted, the rainbow edge would turn violet at that size.
    on_pale: bool,
    /// 0 = colours of the pill, 1 = colours of the sign.
    sign: f32,
    pill_radius: f32,
    radius: f32,
    half_width: f32,
    height: f32,
    /// Width over which nearby points share one direction, against creases in the thick shape.
    soft: f32,
    /// Half a pixel's worth of edge smoothing.
    edge: f32,
    body: [f32; 3],
    tint: [f32; 3],
    /// Where each of the `DOT_BLOBS` is right now, and how strong.
    blobs: [(f32, f32, f32); DOT_BLOBS.len()],
    strands: [Strand; 2],
}

/// The pill's two waves depend only on how far left or right a pixel is.
struct Column {
    x: f32,
    first: f32,
    second: f32,
    hue: f32,
}

struct Strand {
    from: f32,
    x: [f32; POINTS],
    y: [f32; POINTS],
    /// Where each ribbon is across the tube, and how bright, at every point.
    ribbons: [[(f32, f32); POINTS]; RIBBONS.len()],
}

/// Where a pixel lies relative to one strand.
struct Near {
    distance: f32,
    /// Position along the strand, counted in points.
    along: f32,
    /// Direction from the curve to the pixel.
    dx: f32,
    dy: f32,
    /// Signed distance to the side of the curve.
    side: f32,
    /// Above 0 when the nearest point is an end of the strand, where the other one takes over.
    end: f32,
}

impl Near {
    const NONE: Self = Self { distance: f32::MAX, along: 0.0, dx: 0.0, dy: 0.0, side: 0.0, end: 0.0 };
}

fn curve(at: f32, half_width: f32, height: f32) -> (f32, f32) {
    let (s, c) = at.sin_cos();
    let k = 1.0 + 0.62 * s * s;
    (half_width * c / k, -height * 2.42 * s * c / k)
}

impl Strand {
    fn new(from: f32, half_width: f32, height: f32, time: f32) -> Self {
        let mut strand =
            Self { from, x: [0.0; POINTS], y: [0.0; POINTS], ribbons: [[(0.0, 0.0); POINTS]; RIBBONS.len()] };
        for i in 0..POINTS {
            let at = from + PI * i as f32 / STEPS as f32;
            (strand.x[i], strand.y[i]) = curve(at, half_width, height);
            for (line, ribbon) in strand.ribbons.iter_mut().zip(&RIBBONS) {
                let middle = ribbon.swing * (ribbon.turns * at + ribbon.speed * time + ribbon.start).sin();
                let pulse = 0.62 + 0.38 * (at - 1.5 * time + ribbon.start).sin();
                line[i] = (middle, pulse * ribbon.strength);
            }
        }
        strand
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
}

impl Scene {
    /// `rest` is half the length of the closed shape: `PILL` or `DOT`. `prism` widens the rainbow edge,
    /// which would drown in a very small picture.
    fn new(unit: f32, time: f32, morph: f32, level: f32, light: f32, rest: f32, prism: f32) -> Self {
        let morph = if morph.is_finite() { morph.clamp(0.0, 1.2) } else { 0.0 };
        let level = level.clamp(0.0, 1.0);
        let light = light.clamp(0.0, 1.0);
        let pill_radius = 0.36 + 0.010 * (time * 1.4).sin() + 0.042 * level;
        let radius = mix(pill_radius, 0.150, morph.min(1.06));
        let half_width = mix(rest, 0.86, morph);
        let height = 0.375 * morph;
        let sign = smooth(0.35, 1.0, morph);
        let ribbons = smooth(0.12, 0.72, morph);
        // The dot also says "ready", so it has the strong blue and the glow of the sign from the start.
        let is_dot = rest < PILL;
        let blue = if is_dot { 1.0 } else { sign };
        let pill_body = mix3([0.035, 0.060, 0.140], [0.840, 0.878, 0.935], light);
        let pill_tint = mix3([0.080, 0.170, 0.420], [0.745, 0.818, 0.922], light);
        let sign_body = mix3([0.050, 0.130, 0.440], [0.700, 0.810, 0.955], light);
        let sign_tint = mix3([0.090, 0.270, 0.860], [0.520, 0.710, 0.950], light);
        let (sign_body, sign_tint) = if is_dot {
            (mix3([0.050, 0.130, 0.440], DOT_BODY, light), mix3([0.090, 0.270, 0.860], DOT_TINT, light))
        } else {
            (sign_body, sign_tint)
        };
        Self {
            time,
            level,
            light,
            morph,
            prism,
            ribbons,
            glow: if is_dot { 1.0 } else { ribbons * 0.85 + 0.15 * level },
            melt: 0.0,
            is_dot,
            on_pale: light >= 0.5 && !is_dot,
            sign,
            pill_radius,
            radius,
            half_width,
            height,
            soft: 0.13 * (1.0 - smooth(0.35, 0.95, morph)),
            edge: 0.75 / unit,
            body: mix3(pill_body, sign_body, blue),
            tint: mix3(pill_tint, sign_tint, blue),
            blobs: std::array::from_fn(|i| DOT_BLOBS[i].now(time, i as u32)),
            strands: [
                Strand::new(0.0, half_width, height, time),
                Strand::new(PI, half_width, height, time),
            ],
        }
    }

    fn is_flat(&self) -> bool {
        self.height <= 0.002
    }

    fn near(&self, strand: &Strand, x: f32, y: f32, squares: &[f32; POINTS], smallest: f32) -> Near {
        // Position between the points, counted in points, and the curve and its direction there.
        let mut at;
        let (px, py, ex, ey);
        if self.is_flat() {
            let c = (x / self.half_width).clamp(-1.0, 1.0);
            let share = if strand.from < 1.0 { (1.0 - c) / 2.0 } else { (1.0 + c) / 2.0 };
            at = share * STEPS as f32;
            (px, py) = (x.clamp(-self.half_width, self.half_width), 0.0);
            (ex, ey) = (if strand.from < 1.0 { -1.0 } else { 1.0 }, 0.0);
        } else {
            let index = squares.iter().position(|q| *q <= smallest).unwrap_or(0).clamp(1, STEPS - 1);
            let (before, here, after) = (squares[index - 1], squares[index], squares[index + 1]);
            let bend = (before - 2.0 * here + after).max(1e-9);
            at = index as f32 + (0.5 * (before - after) / bend).clamp(-1.0, 1.0);
            let f = at - index as f32;
            let along = |line: &[f32; POINTS]| {
                let (a, b, c) = (line[index - 1], line[index], line[index + 1]);
                let (slope, curl) = ((c - a) * 0.5, (a - 2.0 * b + c) * 0.5);
                (b + f * (slope + f * curl), slope + 2.0 * f * curl)
            };
            (px, ex) = along(&strand.x);
            (py, ey) = along(&strand.y);
        }
        let (mut dx, mut dy) = (x - px, y - py);
        let distance = (dx * dx + dy * dy).sqrt();
        let at_end = !self.is_flat()
            && (at <= 1e-3 || at >= STEPS as f32 - 1e-3);
        let end = if at_end { smooth(0.0, 0.010 + self.soft * 1.1, y.abs()) } else { 0.0 };
        let length = (ex * ex + ey * ey).sqrt().max(1e-6);
        let mut side = (dx * ey - dy * ex) / length;

        if self.soft > 0.004 && !self.is_flat() {
            let spread = 1.0 / (6.0 * self.soft * self.soft);
            let mut lanes = [[0.0_f32; LANES]; 4];
            for start in (0..POINTS).step_by(LANES) {
                for lane in 0..LANES {
                    let i = start + lane;
                    let near = (1.0 - (squares[i] - smallest) * spread).max(0.0);
                    let weight = near * near * near * near;
                    lanes[0][lane] += weight;
                    lanes[1][lane] += weight * strand.x[i];
                    lanes[2][lane] += weight * strand.y[i];
                    lanes[3][lane] += weight * i as f32;
                }
            }
            let [sum, sx, sy, sat] = lanes.map(|lane| lane.iter().sum::<f32>());
            let k = (self.soft / 0.03).min(1.0);
            dx = mix(dx, x - sx / sum, k);
            dy = mix(dy, y - sy / sum, k);
            at = mix(at, sat / sum, k);
            side = (dx * ey - dy * ex) / length;
        }
        Near { distance, along: at, dx, dy, side, end }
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

    /// Both strands as one surface. It bends softly, so there is no seam where they meet.
    fn melted(&self, x: f32, y: f32, squares: &[[f32; POINTS]; 2], distance: f32) -> Near {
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
        Near { distance, along: 0.0, dx: dx * steep, dy: dy * steep, side: 0.0, end: 0.0 }
    }

    /// Colour of the glass and the light in it, and how much of the pixel it covers.
    fn layer(&self, strand: &Strand, near: &Near, column: &Column, y: f32, ribbons: f32) -> ([f32; 3], f32) {
        let (t, light, level, x) = (self.time, self.light, self.level, column.x);
        let outside = near.distance - self.radius;
        let cover = 1.0 - ((outside + self.edge) / (2.0 * self.edge)).clamp(0.0, 1.0);
        let mask = cover * (1.0 - near.end * smooth(0.0, 0.25, self.morph));
        if mask <= 0.0 {
            return ([0.0; 3], 0.0);
        }

        let wx = x + 0.24 * wave(1.7 * y + t * 0.42);
        let wy = y + 0.24 * wave(1.9 * x + t * 0.34);
        let drift = 0.5 + 0.5 * wave(2.1 * wx + 2.6 * wy + t * 0.36);
        let mut col = mix3(self.body, self.tint, drift * 0.62);

        if ribbons < 1.0 {
            if self.is_dot {
                self.add_blobs(&mut col, x, y, 1.0 - ribbons);
            } else {
                self.add_pill_waves(&mut col, column, y, 1.0 - ribbons);
            }
        }
        if ribbons > 0.0 {
            self.add_ribbons(&mut col, strand, near);
        }

        // The rim of the tube and a soft shine from the top left, as on the pill.
        let (nx, ny) = (near.dx / self.radius, near.dy / self.radius);
        let nz = (1.0 - (nx * nx + ny * ny)).max(0.0).sqrt().max(1e-3);
        let length = (nx * nx + ny * ny + nz * nz).sqrt();
        let (nx, ny, nz) = (nx / length, ny / length, nz / length);
        let rim = (1.0 - nz) * (1.0 - nz) * (1.0 - nz).max(0.0).sqrt().sqrt();
        let rim_dark = rim * (1.0 - light) * 0.65 * (0.7 + 0.5 * level) * mix(1.0, 1.25, self.sign);
        col[0] += mix(0.30, 0.42, self.sign) * rim_dark;
        col[1] += mix(0.55, 0.66, self.sign) * rim_dark;
        col[2] += rim_dark;
        let rim_light = mix3([0.44, 0.60, 0.86], [0.20, 0.46, 0.86], self.sign);
        col = mix3(col, rim_light, (rim * light * mix(0.36, 0.62, self.sign)).clamp(0.0, 0.7));
        let facing = (nx * -0.4504 + ny * -0.6005 + nz * 0.6608).max(0.0);
        let shine = (facing.powi(64) * 0.42 * mix(1.0, 0.20, self.sign) + facing.powi(6) * 0.12)
            * mix(1.0, 0.85, light);
        for c in &mut col {
            *c += shine;
            *c = mix(1.0 - fade(-*c * 1.25), c.clamp(0.0, 1.0), light);
        }
        // The middle, where the sign crosses itself, is a little brighter.
        let middle = fade(-(x * x + y * y) / (2.0 * 0.17 * 0.17)) * self.sign * mix(0.10, 0.22, light);
        (mix3(col, mix3([0.74, 0.93, 1.00], [0.93, 0.98, 1.00], light), middle), mask)
    }

    fn column(&self, x: f32) -> Column {
        let (t, r) = (self.time, self.pill_radius);
        let amp = r * (0.18 + 0.22 * self.level);
        Column {
            x,
            first: amp * (x * 2.2 - t * 1.05).sin() + amp * 0.36 * (x * 3.8 + t * 0.65).sin(),
            second: amp * 0.72 * (x * 2.8 + t * 0.80 + 1.7).sin() - r * 0.16,
            hue: 0.5 + 0.5 * (x * 0.85 - t * 0.55).sin(),
        }
    }

    fn add_pill_waves(&self, col: &mut [f32; 3], column: &Column, y: f32, strength: f32) {
        let (light, level, r, hue) = (self.light, self.level, self.pill_radius, column.hue);
        let fringe = r * (0.050 + 0.042 * level);
        let width = r * (0.17 + 0.10 * level);

        let first = y - column.first;
        let w = width * mix(1.0, 0.88, light);
        let band = [gauss(first - fringe, w), gauss(first, w), gauss(first + fringe, w)];
        let dark = (1.0 - light) * (0.80 + 0.12 * level) * strength;
        col[0] += band[0] * mix(0.22, 0.34, hue) * dark;
        col[1] += band[1] * mix(0.50, 0.64, 1.0 - hue) * dark;
        col[2] += band[2] * dark;
        let ink = mix3([0.085, 0.280, 0.660], [0.155, 0.345, 0.715], hue);
        *col = mix3(*col, ink, band[1] * light * 0.64 * strength);

        let second = y - column.second;
        let w = width * mix(0.55, 0.50, light);
        let band = [gauss(second + fringe, w), gauss(second, w), gauss(second - fringe, w)];
        let dark = (1.0 - light) * (0.35 + 0.10 * level) * strength;
        col[0] += band[0] * 0.45 * dark;
        col[1] += band[1] * 0.85 * dark;
        col[2] += band[2] * dark;
        *col = mix3(*col, [0.145, 0.520, 0.800], band[1] * light * 0.48 * strength);
    }

    fn add_ribbons(&self, col: &mut [f32; 3], strand: &Strand, near: &Near) {
        let side = near.side / self.radius;
        let index = (near.along as usize).min(STEPS - 1);
        let f = near.along - index as f32;
        let power = self.ribbons * (0.85 + 0.55 * self.level);
        for (line, ribbon) in strand.ribbons.iter().zip(&RIBBONS) {
            let (from, to) = (line[index], line[index + 1]);
            self.paint(col, ribbon, side - mix(from.0, to.0, f), mix(from.1, to.1, f) * power);
        }
    }

    /// The colours in the dot: soft blobs in many blues that come and go at random and melt into each other.
    /// Patches with an edge look like oil in water, something that goes around in a circle like a wheel.
    fn add_blobs(&self, col: &mut [f32; 3], x: f32, y: f32, strength: f32) {
        let (x, y) = (x / (self.half_width + self.radius), y / (self.height + self.radius));
        let mut place = 0.47;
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
        for (i, to) in col.iter_mut().enumerate() {
            let (slope, bend) = (c[i] - a[i], 2.0 * a[i] - 5.0 * b[i] + 4.0 * c[i] - d[i]);
            let curl = 3.0 * (b[i] - c[i]) + d[i] - a[i];
            let color = (b[i] + 0.5 * f * (slope + f * (bend + f * curl))).clamp(0.0, 0.98);
            // On the dark theme `layer` turns light into colour with 1 - e^(-1.25 x). This is the way back.
            let light = -(1.0 - color).ln() / 1.25;
            *to = mix(*to, mix(light, color, self.light), strength);
        }
    }

    /// Adds one band of light with its rainbow edge. `off` is the distance to its middle in tube radii.
    #[inline]
    fn paint(&self, col: &mut [f32; 3], ribbon: &Ribbon, off: f32, bright: f32) {
        let fringe = ribbon.fringe * self.prism;
        let bands = [off - fringe, off, off + fringe].map(|at| gauss(at, ribbon.width) * bright);
        for i in 0..3 {
            if self.on_pale {
                col[i] = mix(col[i], ribbon.ink[i], (bands[i] * 0.86).clamp(0.0, 0.85));
            } else {
                col[i] += ribbon.color[i] * bands[i];
            }
        }
    }

    /// Premultiplied colour and coverage of one pixel.
    fn pixel(&self, column: &Column, y: f32) -> [f32; 4] {
        let x = column.x;
        let reach = self.radius + GLOW_REACH;
        if x.abs() > self.half_width + reach || y.abs() > self.height + reach {
            return [0.0; 4];
        }
        let mut squares = [[0.0_f32; POINTS]; 2];
        let (near_a, near_b) = if self.is_flat() {
            // Both strands are the same straight line. The dot is drawn all the time and must be cheap.
            let past = (x.abs() - self.half_width).max(0.0);
            (past * past + y * y, past * past + y * y)
        } else {
            (self.strands[0].squares(x, y, &mut squares[0]), self.strands[1].squares(x, y, &mut squares[1]))
        };
        let melts = self.melt > 0.0 && !self.is_flat();
        let distance = if melts { self.liquid(&squares) } else { near_a.min(near_b).sqrt() };
        let closest = distance - self.radius;
        if closest > GLOW_REACH {
            return [0.0; 4];
        }

        let mut color = [0.0_f32; 3];
        let mut cover = 0.0;
        let touch = self.radius + self.edge + 0.02;
        if closest <= self.edge + 0.02 {
            let [first, second] = &self.strands;
            // Far strands cannot reach this pixel. On the flat pill both are the same, one is enough.
            let has_b = near_b <= touch * touch && self.morph > 0.0;
            let mut a = if near_a <= touch * touch { self.near(first, x, y, &squares[0], near_a) } else { Near::NONE };
            let mut b = if has_b { self.near(second, x, y, &squares[1], near_b) } else { Near::NONE };
            (a.end, b.end) = (a.end * (1.0 - b.end), b.end * (1.0 - a.end));
            let (col_a, mask_a) = self.layer(first, &a, column, y, self.ribbons);
            let (col_b, mask_b) = self.layer(second, &b, column, y, self.ribbons);
            // Glass over glass where the sign crosses itself.
            let top = mask_a * mix(1.0, 0.55, self.ribbons * mask_b);
            let below = mask_b * (1.0 - top);
            cover = (1.0 - (1.0 - mask_a) * (1.0 - mask_b)) * 0.97;
            if cover > 0.0 {
                let sum = (top + below).max(1e-4);
                for (i, c) in color.iter_mut().enumerate() {
                    *c = ((col_a[i] * top + col_b[i] * below) / sum).clamp(0.0, 1.0);
                }
            }
            if melts {
                let near = self.melted(x, y, &squares, distance);
                let (one, mask) = self.layer(first, &near, column, y, 0.0);
                let whole = mix(cover, mask * 0.97, self.melt);
                for (c, one) in color.iter_mut().zip(one) {
                    *c = mix(*c * cover, one.clamp(0.0, 1.0) * mask * 0.97, self.melt) / whole.max(1e-4);
                }
                cover = whole;
            }
        }

        let far = closest.max(0.0);
        let glow = fade(-far * 8.9)
            * mix(0.34, 0.16, self.light)
            * self.glow
            * (1.0 - smooth(0.0, GLOW_REACH, far));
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

/// The dot on its way to the sign or back, as one drop. Its left side stays in place.
struct Melting {
    scene: Scene,
    x: f32,
}

impl Melting {
    fn new(unit: f32, time: f32, open: f32, level: f32, light: f32) -> Self {
        let mut scene = Scene::new(unit, time, open, level, light, DOT, DOT_PRISM);
        scene.melt = smooth(0.0, 0.42, 1.0 - open);
        Self { scene, x: DOT_REST * (1.0 - open) }
    }
}

trait Picture: Sync {
    fn column(&self, x: f32) -> Column;
    /// Premultiplied colour and coverage of one pixel.
    fn pixel(&self, column: &Column, y: f32) -> [f32; 4];
}

impl Picture for Scene {
    fn column(&self, x: f32) -> Column {
        Scene::column(self, x)
    }

    fn pixel(&self, column: &Column, y: f32) -> [f32; 4] {
        Scene::pixel(self, column, y)
    }
}

impl Picture for Melting {
    fn column(&self, x: f32) -> Column {
        self.scene.column(x - self.x)
    }

    fn pixel(&self, column: &Column, y: f32) -> [f32; 4] {
        self.scene.pixel(column, y)
    }
}

/// One premultiplied RGBA8 frame (`width * height * 4` bytes).
///
/// `unit` is the height in pixels of the canvas the dictation pill would have at this size, `morph`
/// goes from 0 (pill) to 1 (infinity sign; a little more swings over), `level` is the energy of the
/// light and `light` is 0 on the dark and 1 on the light theme.
pub fn render_unlimited_sign(
    width: u32,
    height: u32,
    unit: f32,
    time_s: f32,
    morph: f32,
    level: f32,
    light: f32,
) -> Vec<u8> {
    render(width, height, unit, |unit| Scene::new(unit, time_s, morph, level, light, PILL, 1.0))
}

/// The same glass, very small, for the dot next to the logo.
///
/// With `open` 0 it is the resting dot in the middle of the picture. Above that it is the picture of the
/// sign, and the dot melts into it until 1.
pub fn render_unlimited_dot(
    width: u32,
    height: u32,
    unit: f32,
    time_s: f32,
    open: f32,
    level: f32,
    light: f32,
) -> Vec<u8> {
    if open > 0.0 {
        render(width, height, unit, |unit| Melting::new(unit, time_s, open.min(1.0), level, light))
    } else {
        render(width, height, unit, |unit| Scene::new(unit, time_s, 0.0, level, light, DOT, DOT_PRISM))
    }
}

fn render<P: Picture>(width: u32, height: u32, unit: f32, scene: impl Fn(f32) -> P) -> Vec<u8> {
    let w = width.clamp(1, MAX_WIDTH) as usize;
    let h = height.clamp(1, MAX_HEIGHT) as usize;
    let unit = if unit.is_finite() { unit.max(8.0) } else { h as f32 };
    let scene = scene(unit);
    let columns: Vec<Column> =
        (0..w).map(|xi| scene.column((xi as f32 + 0.5 - w as f32 / 2.0) / unit)).collect();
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
            for (column, pixel) in columns.iter().zip(row.chunks_exact_mut(4)) {
                let color = scene.pixel(column, y);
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
    fn starts_as_a_closed_pill_and_ends_with_two_holes() {
        for light in [0.0, 1.0] {
            let pill = render_unlimited_sign(W, H, UNIT, 1.2, 0.0, 0.3, light);
            let sign = render_unlimited_sign(W, H, UNIT, 1.2, 1.0, 0.3, light);
            assert_eq!(pill.len(), (W * H * 4) as usize);
            for x in [-0.52, 0.0, 0.52] {
                assert!(alpha(&pill, x, 0.0) > 230, "the pill is closed at {x}");
            }
            assert!(alpha(&sign, 0.0, 0.0) > 230, "the sign crosses itself in the middle");
            for x in [-0.55, 0.55] {
                assert!(alpha(&sign, x, 0.0) < 120, "the sign has a hole at {x}");
            }
            assert_eq!(pill[3], 0, "the corner is empty");
            assert_eq!(sign[3], 0, "the corner is empty");
        }
    }

    #[test]
    fn every_step_is_a_valid_picture_without_jumps() {
        let mut before: Option<Vec<u8>> = None;
        for i in 0..=55 {
            let morph = i as f32 / 50.0;
            let frame = render_unlimited_sign(W, H, UNIT, 1.2, morph, 0.5, 0.0);
            for p in frame.chunks_exact(4) {
                assert!(p[0] <= p[3] && p[1] <= p[3] && p[2] <= p[3]);
            }
            if let Some(last) = &before {
                let sum: u64 = frame.iter().zip(last).map(|(a, b)| u64::from(a.abs_diff(*b))).sum();
                let mean = sum as f32 / frame.len() as f32;
                assert!(mean < 9.0, "a jump of {mean} at {morph}");
            }
            before = Some(frame);
        }
    }

    #[test]
    fn the_dot_is_round_and_opens_into_the_same_sign() {
        for light in [0.0, 1.0] {
            let dot = render_unlimited_dot(W, H, UNIT, 1.2, 0.0, 0.3, light);
            let sign = render_unlimited_dot(W, H, UNIT, 1.2, 1.0, 0.3, light);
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
        let dot = render_unlimited_dot(60, 60, 60.0, time, 0.0, 0.3, light);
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
            let sign = render_unlimited_dot(W, H, UNIT, 1.2, 1.0, 0.3, light);
            assert!(HOLES.iter().all(|x| alpha(&sign, *x, 0.0) < 120), "two holes in the finished sign");
            let drop = render_unlimited_dot(W, H, UNIT, 1.2, 0.45, 0.3, light);
            for x in -8..=1 {
                assert!(alpha(&drop, x as f32 * 0.1, 0.0) > 230, "a hole in the drop at {x}");
            }
            let dot = render_unlimited_dot(W, H, UNIT, 1.2, 0.0001, 0.3, light);
            assert!(alpha(&dot, DOT_REST, 0.0) > 230, "the dot is in its place");
            assert!(alpha(&dot, 0.2, 0.0) < 20, "only the dot");

            // Without jumps, at 60 pictures a second.
            let mut before = dot;
            for i in 1..=60 {
                let open = smooth(0.0, 1.0, i as f32 / 60.0);
                let frame = render_unlimited_dot(W, H, UNIT, 1.2, open, 0.3, light);
                assert!(frame.chunks_exact(4).all(|p| p[0] <= p[3] && p[1] <= p[3] && p[2] <= p[3]));
                let sum: u64 = frame.iter().zip(&before).map(|(a, b)| u64::from(a.abs_diff(*b))).sum();
                let mean = sum as f32 / frame.len() as f32;
                assert!(mean < 9.0, "a jump of {mean} at {open}, light {light}");
                before = frame;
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
            let x = i as f32 * 0.01 - 20.0;
            assert!((wave(x) - x.sin()).abs() < 0.002, "sin at {x}");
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
