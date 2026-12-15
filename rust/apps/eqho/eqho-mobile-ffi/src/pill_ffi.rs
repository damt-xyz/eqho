//! UniFFI bridge exposing Desktop's exact pure-Rust `eqho_core::pillfx` renderer
//! and `VoiceFollower` directly to Android (zero visual drift from Desktop).

use std::sync::{Arc, Mutex};

use eqho_core::pillfx::{VoiceFollower, render_premul_rgba, render_premul_rgba_morphed};

const MAX_PILL_WIDTH: u32 = 640;
const MAX_PILL_HEIGHT: u32 = 256;

/// Stateful pill frame renderer backed directly by `eqho_core::pillfx::VoiceFollower`
/// and `eqho_core::pillfx::render_premul_rgba`.
#[derive(Debug, uniffi::Object)]
pub struct MobilePillRenderer {
    follower: Mutex<VoiceFollower>,
}

#[uniffi::export]
impl MobilePillRenderer {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        Arc::new(Self {
            follower: Mutex::new(VoiceFollower::default()),
        })
    }

    /// Feed instantaneous voice loudness (`0.0..=1.0`) and spectral tone (`0.0..=1.0`)
    /// into Desktop's `VoiceFollower` attack/release smoother.
    pub fn feed_voice(&self, loud: f32, tone: f32) {
        let mut vf = self
            .follower
            .lock()
            .unwrap_or_else(std::sync::PoisonError::into_inner);
        vf.feed(loud.clamp(0.0, 1.0), tone.clamp(0.0, 1.0));
    }

    /// Reset `VoiceFollower` state between dictation sessions.
    pub fn reset(&self) {
        let mut vf = self
            .follower
            .lock()
            .unwrap_or_else(std::sync::PoisonError::into_inner);
        vf.reset();
    }

    /// Advance `VoiceFollower` by `dt_s` seconds and render one premultiplied RGBA8 frame
    /// (`width * height * 4` bytes) ready for Android `Bitmap.copyPixelsFromBuffer`.
    #[allow(clippy::too_many_arguments)]
    pub fn render_rgba(
        &self,
        width: u32,
        height: u32,
        time_s: f32,
        dt_s: f32,
        level: f32,
        light: f32,
        opacity: f32,
        use_voice_curves: bool,
    ) -> Vec<u8> {
        self.render_rgba_morphed(
            width,
            height,
            time_s,
            dt_s,
            level,
            light,
            opacity,
            0.0,
            use_voice_curves,
        )
    }

    /// Advance `VoiceFollower` by `dt_s` seconds and render one premultiplied RGBA8 frame
    /// with continuous SDF capsule-to-circle morphing (`morph` in `0.0..=1.0`).
    #[allow(clippy::too_many_arguments)]
    pub fn render_rgba_morphed(
        &self,
        width: u32,
        height: u32,
        time_s: f32,
        dt_s: f32,
        level: f32,
        light: f32,
        opacity: f32,
        morph: f32,
        use_voice_curves: bool,
    ) -> Vec<u8> {
        let w = width.clamp(1, MAX_PILL_WIDTH);
        let h = height.clamp(1, MAX_PILL_HEIGHT);
        let voice = if use_voice_curves {
            let mut vf = self
                .follower
                .lock()
                .unwrap_or_else(std::sync::PoisonError::into_inner);
            Some(vf.step(dt_s))
        } else {
            None
        };
        render_premul_rgba_morphed(w, h, time_s, level, light, opacity, morph, voice)
    }
}

/// Stateless single-frame premultiplied RGBA8 pill render directly from `eqho_core::pillfx`.
#[uniffi::export]
pub fn render_pill_rgba_frame(
    width: u32,
    height: u32,
    time_s: f32,
    level: f32,
    light: f32,
    opacity: f32,
) -> Vec<u8> {
    let w = width.clamp(1, MAX_PILL_WIDTH);
    let h = height.clamp(1, MAX_PILL_HEIGHT);
    render_premul_rgba(w, h, time_s, level, light, opacity, None)
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    #[test]
    fn mobile_pill_renderer_produces_valid_premul_rgba8_frames() {
        let renderer = MobilePillRenderer::new();
        renderer.feed_voice(0.75, 0.55);
        let (w, h) = (160_u32, 32_u32);
        let frame = renderer.render_rgba(w, h, 1.25, 0.016, 0.6, 0.0, 0.96, true);
        assert_eq!(frame.len(), (w * h * 4) as usize);
        // Outer corner is transparent
        assert_eq!(frame[3], 0);
        // Center pixel is opaque blue-dominant in dark mode
        let center = ((h / 2) * w + (w / 2)) as usize * 4;
        assert!(frame[center + 3] > 200);
        assert!(frame[center + 2] >= frame[center], "Blue channel should exceed Red in dark Eqho pill");

        // Stateless preview frame also matches dimensions and premul invariant
        let preview = render_pill_rgba_frame(w, h, 2.0, 0.35, 1.0, 1.0);
        assert_eq!(preview.len(), (w * h * 4) as usize);
        for px in preview.chunks_exact(4) {
            assert!(px[0] <= px[3] && px[1] <= px[3] && px[2] <= px[3]);
        }
    }
}
