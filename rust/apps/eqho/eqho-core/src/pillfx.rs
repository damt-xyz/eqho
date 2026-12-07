//! Pure-Rust iridescent pill renderer (1:1 port of `src/pillfx.py`), plus
//! premultiplied BGRA8 output for Win32 `UpdateLayeredWindow`.

use std::f32::consts::PI;

pub fn hex_rgb01(hex_color: &str) -> Option<(f32, f32, f32)> {
    let hex = hex_color.strip_prefix('#').unwrap_or(hex_color);
    if hex.len() != 6 {
        return None;
    }
    let r = u8::from_str_radix(&hex[0..2], 16).ok()?;
    let g = u8::from_str_radix(&hex[2..4], 16).ok()?;
    let b = u8::from_str_radix(&hex[4..6], 16).ok()?;
    Some((
        f32::from(r) / 255.0,
        f32::from(g) / 255.0,
        f32::from(b) / 255.0,
    ))
}

pub fn pill_size(scale: f64) -> (u32, u32) {
    let s = if scale.is_finite() {
        scale.clamp(0.6, 1.4)
    } else {
        0.8
    };
    let w = (280.0 * s).round().max(1.0) as u32;
    let h = (51.0 * s).round().max(1.0) as u32;
    (w, h)
}

#[derive(Debug, Clone)]
pub struct VoiceFollower {
    pub attack: f32,
    pub release: f32,
    pub stale: f32,
    target: (f32, f32),
    age: f32,
    pub loud: f32,
    pub tone: f32,
    pub phase: f32,
    activity: f32,
}

impl Default for VoiceFollower {
    fn default() -> Self {
        // Snappy syllable-tracking envelope: fast 65 ms attack, crisp 240 ms release.
        Self::new(0.065, 0.24, 0.28)
    }
}

impl VoiceFollower {
    pub fn new(attack: f32, release: f32, stale: f32) -> Self {
        Self {
            attack,
            release,
            stale,
            target: (0.0, 0.5),
            age: 1e9,
            loud: 0.0,
            tone: 0.5,
            phase: 0.0,
            activity: 0.0,
        }
    }

    pub fn feed(&mut self, loud: f32, tone: f32) {
        self.target = (loud, tone);
        self.age = 0.0;
    }

    pub fn reset(&mut self) {
        self.target = (0.0, 0.5);
        self.age = 1e9;
        self.loud = 0.0;
        self.tone = 0.5;
        self.activity = 0.0;
    }

    pub fn step(&mut self, dt: f32) -> (f32, f32, f32) {
        let dt = dt.clamp(0.0, 0.1);
        self.age += dt;
        let (loud, tone) = if self.age <= self.stale {
            self.target
        } else {
            (0.0, self.tone)
        };
        let prev_loud = self.loud;
        let tau = if loud > self.loud {
            self.attack
        } else {
            self.release
        };
        if tau > 0.0 {
            self.loud += (loud - self.loud) * (1.0 - (-dt / tau).exp());
        } else {
            self.loud = loud;
        }
        if loud > 0.06 {
            self.tone += (tone - self.tone) * (1.0 - (-dt / 0.18).exp());
        }
        // Track syllabic modulation & sustained speaking cadence so talking faster drives faster
        // wave travel while pauses settle smoothly into a calm idle glide.
        let syllable_flux = ((self.loud - prev_loud).abs() / dt.max(0.016)).clamp(0.0, 2.5) * 0.45;
        let target_activity = (syllable_flux + self.loud * 0.65).clamp(0.0, 1.0);
        let act_tau = if target_activity > self.activity {
            0.12
        } else {
            0.45
        };
        self.activity += (target_activity - self.activity) * (1.0 - (-dt / act_tau).exp());
        self.phase += dt * (0.55 + 3.8 * self.loud + 2.6 * self.activity);
        (self.loud, self.tone, self.phase)
    }
}

pub fn voice_curves(w: usize, loud: f32, tone: f32, phase: f32) -> (Vec<f32>, Vec<f32>) {
    let (c1, c2, _) = voice_curves3(w, loud, tone, phase);
    (c1, c2)
}

/// Generate 3 distinct voice-reactive wave strands:
/// - `c1`: broad primary Eqho wave
/// - `c2`: medium counter-phase cyan wave
/// - `c3`: slim higher-harmonic indigo-violet accent ribbon
pub fn voice_curves3(
    w: usize,
    loud: f32,
    tone: f32,
    phase: f32,
) -> (Vec<f32>, Vec<f32>, Vec<f32>) {
    if w == 0 {
        return (Vec::new(), Vec::new(), Vec::new());
    }
    let loud = loud.clamp(0.0, 1.0);
    let tone = tone.clamp(0.0, 1.0);
    // Boost perceived responsiveness for normal conversational loudness (0.15..0.65) while
    // keeping silent idle calm and tight.
    let boosted = loud.powf(0.75);
    let e = boosted * boosted * (3.0 - 2.0 * boosted);
    let amp = 0.04 + 0.64 * e;
    let k = 1.0 + 0.60 * tone + 0.25 * e;
    let p = phase;

    let mut c1 = Vec::with_capacity(w);
    let mut c2 = Vec::with_capacity(w);
    let mut c3 = Vec::with_capacity(w);

    for i in 0..w {
        let xn = if w == 1 {
            -1.0_f32
        } else {
            -1.0 + 2.0 * (i as f32 / (w - 1) as f32)
        };
        let taper = ((xn + 1.0) * (PI / 2.0)).sin().clamp(0.0, 1.0).powf(0.75);
        let main = ((xn * (PI * 1.12 * k) + p).sin()
            + 0.48 * (xn * (PI * 1.90 * k) - p * 1.35 + 0.8).sin()
            + 0.22 * (xn * (PI * 2.85 * k) + p * 0.78 + 2.1).sin())
            / 1.70;
        let second = ((xn * (PI * 1.35 * k) - p * 1.05 + 1.9).sin()
            + 0.44 * (xn * (PI * 2.15 * k) + p * 1.25 + 3.0).sin())
            / 1.44;
        let third = ((xn * (PI * 1.75 * k) + p * 1.55 + 3.7).sin()
            + 0.40 * (xn * (PI * 2.95 * k) - p * 1.45 + 0.5).sin())
            / 1.40;
        c1.push(main * taper * amp);
        c2.push(second * taper * (amp * 0.72));
        c3.push(third * taper * (amp * 0.54));
    }

    (c1, c2, c3)
}

#[inline]
fn gs(x: f32, s: f32) -> f32 {
    (-(x * x) / (2.0 * s * s)).exp()
}

#[inline]
fn mix(a: f32, b: f32, t: f32) -> f32 {
    a + (b - a) * t
}

#[inline]
fn mix3(a: [f32; 3], b: [f32; 3], t: f32) -> [f32; 3] {
    [mix(a[0], b[0], t), mix(a[1], b[1], t), mix(a[2], b[2], t)]
}

#[inline]
fn paint3(col: [f32; 3], target: [f32; 3], factor: [f32; 3]) -> [f32; 3] {
    [
        col[0] + (target[0] - col[0]) * factor[0],
        col[1] + (target[1] - col[1]) * factor[1],
        col[2] + (target[2] - col[2]) * factor[2],
    ]
}

#[allow(clippy::too_many_arguments)]
fn render_pixels<F>(
    w: u32,
    h: u32,
    t: f32,
    level: f32,
    light: f32,
    voice: Option<(f32, f32, f32)>,
    backdrop_bgra: Option<&[u8]>,
    mut emit: F,
) where
    F: FnMut([f32; 3], f32),
{
    if w == 0 || h == 0 {
        return;
    }
    let wf = w as f32;
    let hf = h as f32;
    let aspect = wf / hf;
    let lvl = level.clamp(0.0, 1.0);
    let light = light.clamp(0.0, 1.0);
    let expected_bg = (w as usize).saturating_mul(h as usize).saturating_mul(4);
    let backdrop = backdrop_bgra.filter(|buf| buf.len() >= expected_bg);

    let voice_loud = voice.map_or(lvl, |(loud, _, _)| loud.clamp(0.0, 1.0));
    let voice_energy = lvl.max(voice_loud).clamp(0.0, 1.0);
    let voice_phase = voice.map_or(t, |(_, _, vph)| vph);

    let r = 0.355 + 0.014 * (t * 1.6).sin() + 0.055 * voice_energy;
    let hw = (aspect * 0.5 - r - 0.05).max(0.0);

    // Rich 100%-fill capsule base in both Dark obsidian and Light luminous porcelain.
    let body = mix3([0.035, 0.060, 0.140], [0.955, 0.972, 1.000], light);
    let tint = mix3([0.080, 0.170, 0.420], [0.835, 0.905, 0.995], light);

    let amp = r * (0.20 + 0.28 * voice_energy);
    let fr = r * (0.058 + 0.052 * voice_energy);

    let (curves, th) = if let Some((loud, tone, vph)) = voice {
        (
            Some(voice_curves3(w as usize, loud, tone, vph)),
            r * (0.155 + 0.11 * loud.clamp(0.0, 1.0)),
        )
    } else {
        (None, r * (0.155 + 0.11 * lvl))
    };

    let ld_len = (0.45_f32 * 0.45 + 0.60 * 0.60 + 0.66 * 0.66).sqrt();
    let ld = [-0.45 / ld_len, -0.60 / ld_len, 0.66 / ld_len];
    let ld_right = [0.45 / ld_len, -0.60 / ld_len, 0.66 / ld_len];
    let sheen_tint = mix(1.0, 0.95, light);

    let aa = 1.5 / hf;

    for y in 0..h {
        let uvy = y as f32 / hf - 0.5;
        for x in 0..w {
            let uvx = (x as f32 / wf - 0.5) * aspect;
            let px = uvx - uvx.clamp(-hw, hw);
            let py = uvy;
            let d = (px * px + py * py).sqrt() - r;

            let qx = px / r;
            let qy = py / r;
            let nz = (1.0 - (qx * qx + qy * qy)).max(0.0).sqrt();
            let nz_clamped = nz.max(1e-3);
            let nlen = (qx * qx + qy * qy + nz_clamped * nz_clamped).sqrt();
            let n_x = qx / nlen;
            let n_y = qy / nlen;
            let n_z = nz_clamped / nlen;

            let wx = uvx + 0.22 * (1.7 * uvy + t * 0.33).sin();
            let wy = uvy + 0.22 * (1.9 * uvx + t * 0.27).sin();
            let drift = 0.5 + 0.5 * (2.1 * wx + 2.6 * wy + t * 0.21).sin();
            let mut col = mix3(body, tint, drift * 0.55);
            if let Some(bg) = backdrop {
                // Keep Light pill 100% solid fill (matching Dark pill's rich opaque presence)
                // so desktop clutter never washes out the vibrant voice curves.
                let glass_tint_mix = mix(0.68, 1.00, light);
                if glass_tint_mix < 0.999 {
                    let refract_px = 2.0 * (hf / 62.0);
                    let sx = ((x as f32 + n_x * refract_px).round() as i32)
                        .clamp(0, w as i32 - 1) as usize;
                    let sy = ((y as f32 + n_y * refract_px).round() as i32)
                        .clamp(0, h as i32 - 1) as usize;
                    let bi = (sy * (w as usize) + sx) * 4;
                    let bg_rgb = [
                        f32::from(bg[bi + 2]) / 255.0,
                        f32::from(bg[bi + 1]) / 255.0,
                        f32::from(bg[bi]) / 255.0,
                    ];
                    col = mix3(bg_rgb, col, glass_tint_mix);
                }
            }

            let (c1, c2, c3) = if let Some((ref m1, ref m2, ref m3)) = curves {
                let xi = x as usize;
                (
                    m1[xi] * r,
                    m2[xi] * r - r * 0.20,
                    m3[xi] * r + r * 0.20,
                )
            } else {
                (
                    amp * (uvx * 2.6 - t * 1.25).sin() + amp * 0.45 * (uvx * 4.9 + t * 0.78).sin(),
                    amp * 0.78 * (uvx * 3.4 + t * 0.95 + 1.7).sin() - r * 0.20,
                    amp * 0.56 * (uvx * 4.6 - t * 1.45 + 3.2).sin() + r * 0.20,
                )
            };

            // Strand 1: Primary broad royal-blue wave with chromatic cyan/indigo dispersion fringe.
            let y1 = uvy - c1;
            let th1 = th * mix(1.0, 0.82, light);
            let b1 = [gs(y1 - fr, th1), gs(y1, th1), gs(y1 + fr, th1)];
            let dark_scale1 = (1.0 - light) * (0.78 + 0.18 * voice_energy);
            col[0] += b1[0] * 0.250 * dark_scale1;
            col[1] += b1[1] * 0.550 * dark_scale1;
            col[2] += b1[2] * 1.000 * dark_scale1;
            if light > 0.0 {
                let ls1 = light * (0.88 + 0.10 * voice_energy);
                // Deep Eqho cobalt core ribbon
                col = paint3(
                    col,
                    [0.020, 0.210, 0.800],
                    [b1[1] * ls1, b1[1] * ls1, b1[1] * ls1],
                );
                // Chromatic spectral edges (indigo-violet upper fringe + electric cyan lower fringe)
                let fringe_hi = (b1[0] - b1[1]).max(0.0) * light * 1.45;
                let fringe_lo = (b1[2] - b1[1]).max(0.0) * light * 1.45;
                col = mix3(col, [0.400, 0.150, 0.940], fringe_hi.clamp(0.0, 0.82));
                col = mix3(col, [0.000, 0.740, 0.980], fringe_lo.clamp(0.0, 0.82));
            }

            // Strand 2: Medium secondary electric-cyan / aqua wave (clearly distinct hue & width).
            let y2 = uvy - c2;
            let th2 = th * mix(0.56, 0.48, light);
            let b2 = [gs(y2 + fr, th2), gs(y2, th2), gs(y2 - fr, th2)];
            let dark_scale2 = (1.0 - light) * (0.36 + 0.16 * voice_energy);
            col[0] += b2[0] * 0.340 * dark_scale2;
            col[1] += b2[1] * 0.880 * dark_scale2;
            col[2] += b2[2] * 1.000 * dark_scale2;
            if light > 0.0 {
                let ls2 = light * (0.80 + 0.14 * voice_energy);
                col = paint3(
                    col,
                    [0.000, 0.670, 0.850],
                    [b2[0] * ls2, b2[1] * ls2, b2[2] * ls2],
                );
            }

            // Strand 3: Fine kinetic indigo-violet accent ribbon (distinct slim width & high frequency).
            let y3 = uvy - c3;
            let th3 = th * mix(0.34, 0.30, light);
            let b3 = [gs(y3 - fr * 0.85, th3), gs(y3, th3), gs(y3 + fr * 0.85, th3)];
            let dark_scale3 = (1.0 - light) * (0.28 + 0.18 * voice_energy);
            col[0] += b3[0] * 0.620 * dark_scale3;
            col[1] += b3[1] * 0.420 * dark_scale3;
            col[2] += b3[2] * 1.000 * dark_scale3;
            if light > 0.0 {
                let ls3 = light * (0.78 + 0.16 * voice_energy);
                col = paint3(
                    col,
                    [0.340, 0.160, 0.900],
                    [b3[0] * ls3, b3[1] * ls3, b3[2] * ls3],
                );
            }

            // Reactive moving chromatic glow travelling along the bottom outside rim of the pill.
            let ad = d + r * mix(0.22, 0.17, light);
            let aw = r * (mix(0.085, 0.068, light) + 0.022 * voice_energy);
            let lower_raw = ((qy - 0.06) / (0.60 - 0.06)).clamp(0.0, 1.0);
            let lower = lower_raw * lower_raw * (3.0 - 2.0 * lower_raw);
            let pulse = 0.50 + 0.50 * (t * 1.05 + voice_phase * 0.50 + uvx * 1.85).sin();
            let energy_boost = 0.60 + 0.65 * voice_energy;
            let lp = lower * pulse * energy_boost;
            let arc = [gs(ad - fr, aw), gs(ad, aw), gs(ad + fr, aw)];
            let arc_dark = lp * (1.0 - light) * 0.88;
            col[0] += arc[0] * 0.250 * arc_dark;
            col[1] += arc[1] * 0.450 * arc_dark;
            col[2] += arc[2] * 1.000 * arc_dark;
            if light > 0.0 {
                let arc_light = (lp * light * 0.88).clamp(0.0, 0.94);
                col = paint3(
                    col,
                    [0.030, 0.300, 0.920],
                    [
                        (arc[0] * arc_light).clamp(0.0, 0.94),
                        (arc[1] * arc_light).clamp(0.0, 0.94),
                        (arc[2] * arc_light).clamp(0.0, 0.94),
                    ],
                );
                let arc_cyan = (arc[2] - arc[1]).max(0.0) * lp * light * 0.95;
                col = mix3(col, [0.000, 0.760, 0.980], arc_cyan.clamp(0.0, 0.62));
            }

            let fres = (1.0 - n_z.clamp(0.0, 1.0)).powf(2.3);
            let fres_dark = fres * (1.0 - light) * 0.65 * (0.7 + 0.55 * voice_energy);
            col[0] += 0.300 * fres_dark;
            col[1] += 0.550 * fres_dark;
            col[2] += 1.000 * fres_dark;
            col = mix3(
                col,
                [0.240, 0.500, 0.950],
                (fres * light * (0.44 + 0.34 * voice_energy)).clamp(0.0, 0.82),
            );

            let ndl_l = (n_x * ld[0] + n_y * ld[1] + n_z * ld[2]).max(0.0);
            let ndl_r = (n_x * ld_right[0] + n_y * ld_right[1] + n_z * ld_right[2]).max(0.0);
            let dark_sheen = (ndl_l.powf(64.0) * 0.42 + ndl_l.powf(6.0) * 0.12) * (1.0 - light);
            // In Light mode, illuminate both top-left and top-right curved edges symmetrically
            // so both upper shoulders carry a matching glossy highlight (frameless, no hard outline).
            let ndl_dual = ndl_l.max(ndl_r);
            let light_sheen =
                (ndl_dual.powf(48.0) * 0.42 + ndl_dual.powf(6.0) * 0.14) * light * sheen_tint;
            let sheen = dark_sheen + light_sheen;
            col[0] += sheen * 1.00;
            col[1] += sheen * mix(0.97, 0.98, light);
            col[2] += sheen * mix(0.98, 0.99, light);

            // Soft top-edge specular arc wrapping across the upper rim and both top corners.
            if light > 0.0 && uvy < -0.10 {
                let top_fade = ((-uvy - 0.10) / 0.28).clamp(0.0, 1.0);
                let corner_boost = 1.0 + 0.55 * n_x.abs();
                let top_arc = (gs(d + r * 0.10, r * 0.09) * top_fade * 0.26 * corner_boost * light)
                    .clamp(0.0, 0.62);
                col = mix3(col, [1.0, 1.0, 1.0], top_arc);
            }

            let mapped = [
                1.0 - (-col[0] * 1.25).exp(),
                1.0 - (-col[1] * 1.25).exp(),
                1.0 - (-col[2] * 1.25).exp(),
            ];
            let clipped = [
                col[0].clamp(0.0, 1.0),
                col[1].clamp(0.0, 1.0),
                col[2].clamp(0.0, 1.0),
            ];
            col = [
                mix(mapped[0], clipped[0], light),
                mix(mapped[1], clipped[1], light),
                mix(mapped[2], clipped[2], light),
            ];

            let mask = (1.0 - ((d + aa) / (2.0 * aa)).clamp(0.0, 1.0)).clamp(0.0, 1.0);
            emit(col, mask);
        }
    }
}

pub fn render_rgb(
    w: u32,
    h: u32,
    t: f32,
    level: f32,
    light: f32,
    bg: [f32; 3],
    voice: Option<(f32, f32, f32)>,
) -> Vec<u8> {
    let mut out = Vec::with_capacity((w as usize) * (h as usize) * 3);
    render_pixels(w, h, t, level, light, voice, None, |col, mask| {
        for i in 0..3 {
            let v = bg[i] * (1.0 - mask) + col[i] * mask;
            out.push((v.clamp(0.0, 1.0) * 255.0) as u8);
        }
    });
    out
}

/// Render true per-pixel alpha premultiplied BGRA8 for Win32 `UpdateLayeredWindow`.
pub fn render_premul_bgra(
    w: u32,
    h: u32,
    t: f32,
    level: f32,
    light: f32,
    opacity: f32,
    voice: Option<(f32, f32, f32)>,
) -> Vec<u8> {
    render_premul_bgra_with_backdrop(w, h, t, level, light, opacity, voice, None)
}

/// Render premultiplied BGRA8 for Win32 `UpdateLayeredWindow`, optionally blending a live
/// Gaussian-blurred & refracted BGRA8 desktop backdrop inside the pill's frosted glass body
/// in both Dark and Light themes.
#[allow(clippy::too_many_arguments)]
pub fn render_premul_bgra_with_backdrop(
    w: u32,
    h: u32,
    t: f32,
    level: f32,
    light: f32,
    opacity: f32,
    voice: Option<(f32, f32, f32)>,
    backdrop_bgra: Option<&[u8]>,
) -> Vec<u8> {
    let op = opacity.clamp(0.0, 1.0);
    let mut out = Vec::with_capacity((w as usize) * (h as usize) * 4);
    render_pixels(w, h, t, level, light, voice, backdrop_bgra, |col, mask| {
        let alpha = (mask * op).clamp(0.0, 1.0);
        let a_u8 = (alpha * 255.0) as u8;
        let b_u8 = ((col[2].clamp(0.0, 1.0) * alpha * 255.0) as u8).min(a_u8);
        let g_u8 = ((col[1].clamp(0.0, 1.0) * alpha * 255.0) as u8).min(a_u8);
        let r_u8 = ((col[0].clamp(0.0, 1.0) * alpha * 255.0) as u8).min(a_u8);
        out.push(b_u8);
        out.push(g_u8);
        out.push(r_u8);
        out.push(a_u8);
    });
    out
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    #[test]
    fn pill_size_clamps_scale() {
        assert_eq!(pill_size(1.0), (280, 51));
        assert_eq!(pill_size(0.8), (224, 41));
        assert_eq!(pill_size(0.1), pill_size(0.6));
        assert_eq!(pill_size(5.0), pill_size(1.4));
    }

    #[test]
    fn hex_rgb01_parses_colors() {
        let (r, g, b) = hex_rgb01("#58a6ff").unwrap();
        assert!((r - 88.0 / 255.0).abs() < 1e-6);
        assert!((g - 166.0 / 255.0).abs() < 1e-6);
        assert!((b - 1.0).abs() < 1e-6);
        assert!(hex_rgb01("bad").is_none());
    }

    #[test]
    fn premul_bgra_invariant_and_transparent_corners() {
        let (w, h) = (112, 21);
        let buf = render_premul_bgra(w, h, 0.5, 0.4, 0.0, 0.85, Some((0.5, 0.6, 1.2)));
        assert_eq!(buf.len(), (w as usize) * (h as usize) * 4);

        for px in buf.chunks_exact(4) {
            let (b, g, r, a) = (px[0], px[1], px[2], px[3]);
            assert!(b <= a, "B={b} > A={a}");
            assert!(g <= a, "G={g} > A={a}");
            assert!(r <= a, "R={r} > A={a}");
        }

        // Top-left corner (0, 0) is outside capsule -> alpha == 0
        assert_eq!(buf[3], 0);
        // Center pixel is inside capsule -> alpha > 0
        let center_idx = ((h / 2) * w + (w / 2)) as usize * 4;
        assert!(buf[center_idx + 3] > 180);
    }

    #[test]
    fn light_mode_pill_illuminates_both_top_edges_symmetrically() {
        let (w, h) = (280, 51);
        let buf = render_premul_bgra(w, h, 0.0, 0.0, 1.0, 1.0, None);
        // Sample symmetric upper-shoulder pixels along the top-left and top-right rounded caps.
        let y = (h as f32 * 0.22).round() as usize;
        let x_left = 18usize;
        let x_right = (w as usize) - 1 - x_left;
        let luma = |x: usize| -> f32 {
            let i = (y * (w as usize) + x) * 4;
            0.114 * f32::from(buf[i]) + 0.587 * f32::from(buf[i + 1]) + 0.299 * f32::from(buf[i + 2])
        };
        let l_left = luma(x_left);
        let l_right = luma(x_right);
        assert!(l_left > 210.0, "expected bright top-left edge glow, got {l_left}");
        assert!(l_right > 210.0, "expected bright top-right edge glow, got {l_right}");
        assert!(
            (l_left - l_right).abs() < 18.0,
            "top-left ({l_left:.1}) and top-right ({l_right:.1}) glows should stay balanced"
        );
    }

    #[test]
    fn voice_follower_settles_after_stale() {
        let mut vf = VoiceFollower::default();
        vf.feed(0.9, 0.8);
        let (l1, _, _) = vf.step(0.05);
        assert!(l1 > 0.1);
        for _ in 0..20 {
            vf.step(0.1);
        }
        assert!(vf.loud < 0.1);
    }
}
