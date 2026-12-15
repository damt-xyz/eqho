//! Pure-Rust iridescent pill renderer (Desktop 0.9.6.13 classic 2-strand vocal-cord
//! waves, syllable-flux cadence follower, borderless Soft Ice Pebble light theme, plus
//! Android real-time SDF capsule-to-circle morphing) and premultiplied BGRA8/RGBA8 output.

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
        // Desktop 0.9.6.13 vocal-cord envelope: responsive 90 ms attack, liquid 320 ms release.
        Self::new(0.09, 0.32, 0.30)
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
        self.phase += dt * (0.78 + 2.55 * self.loud + 1.35 * self.activity);
        (self.loud, self.tone, self.phase)
    }
}

/// Generate 2 distinct, smooth vocal-cord wave strands (Desktop 0.9.6.13):
/// - `c1`: broad primary Eqho sapphire wave
/// - `c2`: secondary counter-phase cerulean wave
pub fn voice_curves(w: usize, loud: f32, tone: f32, phase: f32) -> (Vec<f32>, Vec<f32>) {
    if w == 0 {
        return (Vec::new(), Vec::new());
    }
    let loud = loud.clamp(0.0, 1.0);
    let tone = tone.clamp(0.0, 1.0);
    // Gentle living idle undulation (never a flat straight line) with responsive, musical
    // frequency and amplitude variation when speaking.
    let boosted = loud.powf(0.68);
    let e = boosted * boosted * (3.0 - 2.0 * boosted);
    let amp = 0.135 + 0.50 * e;
    let k = 0.98 + 0.52 * tone + 0.24 * e;
    let p = phase;

    let mut c1 = Vec::with_capacity(w);
    let mut c2 = Vec::with_capacity(w);

    for i in 0..w {
        let xn = if w == 1 {
            -1.0_f32
        } else {
            -1.0 + 2.0 * (i as f32 / (w - 1) as f32)
        };
        let taper = ((xn + 1.0) * (PI / 2.0)).sin().clamp(0.0, 1.0).powf(0.85);
        let main = ((xn * (PI * 0.95 * k) + p).sin()
            + 0.36 * (xn * (PI * 1.48 * k) - p * 1.15 + 0.8).sin()
            + 0.14 * (xn * (PI * 2.05 * k) + p * 0.65 + 2.1).sin())
            / 1.50;
        let second = ((xn * (PI * 1.12 * k) - p * 0.85 + 1.9).sin()
            + 0.32 * (xn * (PI * 1.68 * k) + p * 1.00 + 3.0).sin())
            / 1.32;
        c1.push(main * taper * amp);
        c2.push(second * taper * (amp * 0.72));
    }

    (c1, c2)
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
    morph: f32,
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
    let morph = morph.clamp(0.0, 1.0);
    let expected_bg = (w as usize).saturating_mul(h as usize).saturating_mul(4);
    let backdrop = backdrop_bgra.filter(|buf| buf.len() >= expected_bg);

    let voice_loud = voice.map_or(lvl, |(loud, _, _)| loud.clamp(0.0, 1.0));
    let voice_energy = lvl.max(voice_loud).clamp(0.0, 1.0);
    let voice_phase = voice.map_or(t, |(_, _, vph)| vph);

    let r = 0.36 + 0.010 * (t * 1.4).sin() + 0.042 * voice_energy;
    let hw_full = (aspect * 0.5 - r - 0.05).max(0.0);
    let hw = hw_full * (1.0 - morph);

    // Rich 100%-fill capsule base: deep obsidian-navy in Dark mode, Soft Ice Pebble in Light mode.
    let body = mix3([0.035, 0.060, 0.140], [0.840, 0.878, 0.935], light);
    let tint = mix3([0.080, 0.170, 0.420], [0.745, 0.818, 0.922], light);

    let amp = r * (0.18 + 0.22 * voice_energy);
    let fr = r * (0.050 + 0.042 * voice_energy);

    let (curves, th) = if let Some((loud, tone, vph)) = voice {
        (
            Some(voice_curves(w as usize, loud, tone, vph)),
            r * (0.17 + 0.08 * loud.clamp(0.0, 1.0)),
        )
    } else {
        (None, r * (0.17 + 0.10 * lvl))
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

            let wx = uvx + 0.24 * (1.7 * uvy + t * 0.42).sin();
            let wy = uvy + 0.24 * (1.9 * uvx + t * 0.34).sin();
            let drift = 0.5 + 0.5 * (2.1 * wx + 2.6 * wy + t * 0.36).sin();
            let hue_wave = 0.5 + 0.5 * (uvx * 0.85 - t * 0.55).sin();
            let mut col = mix3(body, tint, drift * 0.62);
            if let Some(bg) = backdrop {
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

            let (c1, c2) = if let Some((ref m1, ref m2)) = curves {
                let xi = x as usize;
                (m1[xi] * r, m2[xi] * r - r * 0.16)
            } else {
                (
                    amp * (uvx * 2.2 - t * 1.05).sin() + amp * 0.36 * (uvx * 3.8 + t * 0.65).sin(),
                    amp * 0.72 * (uvx * 2.8 + t * 0.80 + 1.7).sin() - r * 0.16,
                )
            };

            // Strand 1: Primary sleek Eqho sapphire ribbon with subtle ambient hue drift & edge dispersion.
            let y1 = uvy - c1;
            let th1 = th * mix(1.0, 0.88, light);
            let b1 = [gs(y1 - fr, th1), gs(y1, th1), gs(y1 + fr, th1)];
            let dark_scale1 = (1.0 - light) * (0.80 + 0.12 * voice_energy);
            col[0] += b1[0] * mix(0.22, 0.34, hue_wave) * dark_scale1;
            col[1] += b1[1] * mix(0.50, 0.64, 1.0 - hue_wave) * dark_scale1;
            col[2] += b1[2] * 1.000 * dark_scale1;
            if light > 0.0 {
                let ls1 = light * 0.64 * (0.90 + 0.10 * voice_energy);
                let s1_rgb = mix3([0.085, 0.280, 0.660], [0.155, 0.345, 0.715], hue_wave);
                col = paint3(
                    col,
                    s1_rgb,
                    [b1[1] * ls1, b1[1] * ls1, b1[1] * ls1],
                );
                let fringe_hi = (b1[0] - b1[1]).max(0.0) * light * 0.72;
                let fringe_lo = (b1[2] - b1[1]).max(0.0) * light * 0.72;
                col = mix3(col, [0.280, 0.340, 0.720], fringe_hi.clamp(0.0, 0.50));
                col = mix3(col, [0.110, 0.560, 0.820], fringe_lo.clamp(0.0, 0.50));
            }

            // Strand 2: Secondary cyan-cerulean wave suspended cleanly inside the capsule.
            let y2 = uvy - c2;
            let th2 = th * mix(0.55, 0.50, light);
            let b2 = [gs(y2 + fr, th2), gs(y2, th2), gs(y2 - fr, th2)];
            let dark_scale2 = (1.0 - light) * (0.35 + 0.10 * voice_energy);
            col[0] += b2[0] * 0.450 * dark_scale2;
            col[1] += b2[1] * 0.850 * dark_scale2;
            col[2] += b2[2] * 1.000 * dark_scale2;
            if light > 0.0 {
                let ls2 = light * 0.48 * (0.88 + 0.12 * voice_energy);
                col = paint3(
                    col,
                    [0.145, 0.520, 0.800],
                    [b2[0] * ls2, b2[1] * ls2, b2[2] * ls2],
                );
            }

            // Reactive moving glow travelling smoothly along the bottom outside rim of the pill.
            let ad = d + r * mix(0.22, 0.18, light);
            let aw = r * (mix(0.085, 0.072, light) + 0.018 * voice_energy);
            let lower_raw = ((qy - 0.06) / (0.60 - 0.06)).clamp(0.0, 1.0);
            let lower = lower_raw * lower_raw * (3.0 - 2.0 * lower_raw);
            let pulse = 0.52 + 0.48 * (t * 0.90 + voice_phase * 0.40 + uvx * 1.75).sin();
            let energy_boost = 0.62 + 0.52 * voice_energy;
            let lp = lower * pulse * energy_boost;
            let arc = [gs(ad - fr, aw), gs(ad, aw), gs(ad + fr, aw)];
            let arc_dark = lp * (1.0 - light) * 0.85;
            col[0] += arc[0] * 0.250 * arc_dark;
            col[1] += arc[1] * 0.450 * arc_dark;
            col[2] += arc[2] * 1.000 * arc_dark;
            if light > 0.0 {
                let arc_light = (lp * light * 0.54).clamp(0.0, 0.72);
                col = paint3(
                    col,
                    [0.115, 0.365, 0.760],
                    [arc[0] * arc_light, arc[1] * arc_light, arc[2] * arc_light],
                );
            }

            let fres = (1.0 - n_z.clamp(0.0, 1.0)).powf(2.3);
            let fres_dark = fres * (1.0 - light) * 0.65 * (0.7 + 0.50 * voice_energy);
            col[0] += 0.300 * fres_dark;
            col[1] += 0.550 * fres_dark;
            col[2] += 1.000 * fres_dark;
            // Borderless Soft Ice Pebble Fresnel glass rim in Light mode (no hard outer outline)
            col = mix3(
                col,
                [0.440, 0.600, 0.860],
                (fres * light * 0.36 * (0.80 + 0.30 * voice_energy)).clamp(0.0, 0.55),
            );

            let ndl_l = (n_x * ld[0] + n_y * ld[1] + n_z * ld[2]).max(0.0);
            let ndl_r = (n_x * ld_right[0] + n_y * ld_right[1] + n_z * ld_right[2]).max(0.0);
            let dark_sheen = (ndl_l.powf(64.0) * 0.42 + ndl_l.powf(6.0) * 0.12) * (1.0 - light);
            // In Light mode, softly illuminate both upper shoulders symmetrically (no hard outline).
            let ndl_dual = ndl_l.max(ndl_r);
            let light_sheen =
                (ndl_dual.powf(48.0) * 0.34 + ndl_dual.powf(6.0) * 0.11) * light * sheen_tint * 0.78;
            let sheen = dark_sheen + light_sheen;
            col[0] += sheen * 1.00;
            col[1] += sheen * mix(0.97, 0.98, light);
            col[2] += sheen * mix(0.98, 0.99, light);

            // Soft top-edge specular arc wrapping across the upper rim and both top corners.
            if light > 0.0 && uvy < -0.10 {
                let top_fade = ((-uvy - 0.10) / 0.28).clamp(0.0, 1.0);
                let corner_boost = 1.0 + 0.45 * n_x.abs();
                let top_arc =
                    (gs(d + r * 0.10, r * 0.09) * top_fade * 0.20 * corner_boost * light * 0.78)
                        .clamp(0.0, 0.45);
                col = mix3(col, [0.98, 0.99, 1.0], top_arc);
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
    render_pixels(w, h, t, level, light, 0.0, voice, None, |col, mask| {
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
    render_pixels(w, h, t, level, light, 0.0, voice, backdrop_bgra, |col, mask| {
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

/// Render true per-pixel alpha premultiplied RGBA8 for Android `Bitmap.Config.ARGB_8888`
/// (`copyPixelsFromBuffer`) and other RGBA surfaces, sharing `render_pixels` verbatim with Desktop.
pub fn render_premul_rgba(
    w: u32,
    h: u32,
    t: f32,
    level: f32,
    light: f32,
    opacity: f32,
    voice: Option<(f32, f32, f32)>,
) -> Vec<u8> {
    render_premul_rgba_morphed(w, h, t, level, light, opacity, 0.0, voice)
}

/// Render premultiplied RGBA8 with real-time SDF capsule-to-circle morphing (`morph` in `0.0..=1.0`):
/// `0.0` = full sleek pill capsule, `1.0` = centered mathematically exact 3D glass sphere/circle
/// inside the same canvas with zero bitmap reallocation or squished corners.
#[allow(clippy::too_many_arguments)]
pub fn render_premul_rgba_morphed(
    w: u32,
    h: u32,
    t: f32,
    level: f32,
    light: f32,
    opacity: f32,
    morph: f32,
    voice: Option<(f32, f32, f32)>,
) -> Vec<u8> {
    let op = opacity.clamp(0.0, 1.0);
    let mut out = Vec::with_capacity((w as usize) * (h as usize) * 4);
    render_pixels(w, h, t, level, light, morph, voice, None, |col, mask| {
        let alpha = (mask * op).clamp(0.0, 1.0);
        let a_u8 = (alpha * 255.0) as u8;
        let r_u8 = ((col[0].clamp(0.0, 1.0) * alpha * 255.0) as u8).min(a_u8);
        let g_u8 = ((col[1].clamp(0.0, 1.0) * alpha * 255.0) as u8).min(a_u8);
        let b_u8 = ((col[2].clamp(0.0, 1.0) * alpha * 255.0) as u8).min(a_u8);
        out.push(r_u8);
        out.push(g_u8);
        out.push(b_u8);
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

    #[test]
    fn morphed_pill_collapses_ends_into_centered_circle() {
        let (w, h) = (132_u32, 68_u32);
        let full = render_premul_rgba_morphed(w, h, 1.0, 0.35, 0.0, 0.96, 0.0, None);
        let circle = render_premul_rgba_morphed(w, h, 1.0, 0.35, 0.0, 0.96, 1.0, None);

        // Near-left pill interior (x=18, y=mid) is opaque at morph=0, transparent at morph=1
        let left_idx = ((h / 2) * w + 18) as usize * 4;
        assert!(full[left_idx + 3] > 200, "full pill left cap should be opaque");
        assert_eq!(circle[left_idx + 3], 0, "morphed circle left edge should be transparent");

        // Exact center stays opaque in both
        let center_idx = ((h / 2) * w + (w / 2)) as usize * 4;
        assert!(full[center_idx + 3] > 200);
        assert!(circle[center_idx + 3] > 200);
    }
}
