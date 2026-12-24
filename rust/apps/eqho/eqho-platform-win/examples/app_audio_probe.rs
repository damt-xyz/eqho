//! Checks that Eqho can record one app while the speakers are muted, and how clean the
//! sound is when only the app is turned down. Nothing is audible: it mutes the speakers first, plays a tone itself, and puts the
//! mute back as it was.

#[cfg(windows)]
fn main() {
    use std::sync::{Arc, Mutex};
    use std::time::Duration;

    use eqho_platform::{AudioBackend, VolumeControl};
    use eqho_platform_win::{AppHush, HUSHED_VOLUME, WinAudioBackend, WinVolumeControl, capture_app_audio};

    let volume = WinVolumeControl;
    let before = volume.is_muted();
    volume.set_mute(true);
    std::thread::sleep(Duration::from_millis(200));
    if volume.is_muted() != Some(true) {
        println!("The speakers could not be muted, so nothing was played.");
        return;
    }
    // The app's own sound stream only exists while it plays, so it is muted a moment later.
    for hush in [false, true] {
        let heard = Arc::new(Mutex::new(Vec::<f32>::new()));
        let sink = Arc::clone(&heard);
        let recording = capture_app_audio(
            std::process::id(),
            Box::new(move |block: &[f32]| {
                if let Ok(mut all) = sink.lock() {
                    all.extend_from_slice(block);
                }
            }),
        );
        let recording = match recording {
            Ok(r) => r,
            Err(e) => {
                println!("{e}");
                continue;
            }
        };
        let tone: Vec<f32> = (0..96_000)
            .map(|i| 0.05 * (i as f32 * 440.0 * std::f32::consts::TAU / 48_000.0).sin())
            .collect();
        let _ = WinAudioBackend.play_pcm(&tone, 48_000, false);
        std::thread::sleep(Duration::from_millis(500));
        let quiet = hush.then(|| AppHush::new(std::process::id()));
        if let Ok(mut all) = heard.lock() {
            all.clear();
        }
        std::thread::sleep(Duration::from_millis(800));
        let all = heard.lock().map(|a| a.clone()).unwrap_or_default();
        drop(quiet);
        drop(recording);
        let raw = all.iter().skip(3200).fold(0.0_f32, |m, s| m.max(s.abs()));
        let volume = f64::from(HUSHED_VOLUME);
        let gain = match (hush, raw > HUSHED_VOLUME * HUSHED_VOLUME) {
            (false, _) => 1.0,
            (true, true) => 1.0 / volume,
            (true, false) => 1.0 / (volume * volume),
        };
        // Compare with the pure tone: what does not fit it is noise.
        let part: Vec<f64> = all.iter().skip(3200).take(8000).map(|s| f64::from(*s) * gain).collect();
        let (mut s, mut c, mut power) = (0.0_f64, 0.0_f64, 0.0_f64);
        for (i, v) in part.iter().enumerate() {
            let angle = i as f64 * 440.0 * std::f64::consts::TAU / 16_000.0;
            s += v * angle.sin();
            c += v * angle.cos();
            power += v * v;
        }
        let n = part.len().max(1) as f64;
        let tone_power = 2.0 * (s * s + c * c) / n;
        let noise = ((power - tone_power).max(0.0) / n).sqrt();
        let tone = (2.0 * tone_power / n).sqrt();
        println!(
            "turned down: {hush}, loudest sample {raw:.2e}, gain {gain}, tone after gain {tone:.4} (played \
             0.0500), noise {:.0} dB below it",
            20.0 * (tone / noise.max(1e-12)).log10()
        );
        std::thread::sleep(Duration::from_millis(900));
    }
    if let Some(before) = before {
        volume.set_mute(before);
    }
    println!("muted before: {before:?}, now: {:?}", volume.is_muted());
}

#[cfg(not(windows))]
fn main() {}
