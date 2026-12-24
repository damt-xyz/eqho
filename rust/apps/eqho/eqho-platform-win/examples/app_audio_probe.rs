//! Checks that Eqho can record one app while the speakers are muted. Nothing is audible: it mutes
//! the speakers first, plays a tone itself, and puts the mute back as it was.

#[cfg(windows)]
fn main() {
    use std::sync::{Arc, Mutex};
    use std::time::Duration;

    use eqho_platform::{AudioBackend, VolumeControl};
    use eqho_platform_win::{WinAudioBackend, WinVolumeControl, capture_app_audio};

    let volume = WinVolumeControl;
    let before = volume.is_muted();
    volume.set_mute(true);
    std::thread::sleep(Duration::from_millis(200));
    if volume.is_muted() != Some(true) {
        println!("The speakers could not be muted, so nothing was played.");
        return;
    }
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
    match recording {
        Ok(handle) => {
            let tone: Vec<f32> = (0..72_000)
                .map(|i| 0.05 * (i as f32 * 440.0 * std::f32::consts::TAU / 48_000.0).sin())
                .collect();
            let _ = WinAudioBackend.play_pcm(&tone, 48_000, true);
            std::thread::sleep(Duration::from_millis(300));
            drop(handle);
            let all = heard.lock().map(|a| a.clone()).unwrap_or_default();
            let peak = all.iter().fold(0.0_f32, |m, s| m.max(s.abs()));
            let loud = all.iter().filter(|s| s.abs() > 0.01).count();
            println!("{} samples, peak {peak:.4} (played 0.0500), {loud} loud samples", all.len());
        }
        Err(e) => println!("{e}"),
    }
    if let Some(before) = before {
        volume.set_mute(before);
    }
    println!("muted before: {before:?}, now: {:?}", volume.is_muted());
}

#[cfg(not(windows))]
fn main() {}
