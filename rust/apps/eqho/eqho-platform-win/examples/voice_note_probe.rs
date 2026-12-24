//! Plays the only voice note visible in a chat window while the speakers are muted and saves what
//! was heard. Usage: voice_note_probe <part of the window title> <out.wav> [--look] [--quiet]
//!
//! With `--quiet` the app is also turned down, as Eqho does it, and the file has the raw `f32`
//! samples before they are amplified again.
//!
//! It presses nothing unless exactly one note is visible and it sits in the right half of the
//! window, where chats show your own messages.

/// The shape of a name, so that nobody's name is printed.
#[cfg(windows)]
fn masked(name: &str) -> String {
    name.chars()
        .map(|c| match c {
            c if c.is_numeric() => '0',
            c if c.is_uppercase() => 'X',
            c if c.is_alphabetic() => 'x',
            c => c,
        })
        .collect()
}

#[cfg(windows)]
fn main() {
    use std::sync::{Arc, Mutex};
    use std::time::{Duration, Instant};

    use eqho_platform::VolumeControl;
    use eqho_platform_win::{AppHush, VoiceNoteFinder, WinVolumeControl, capture_app_audio};
    use windows::Win32::Foundation::{HWND, LPARAM, RECT};
    use windows::Win32::UI::WindowsAndMessaging::{
        EnumWindows, GetWindowRect, GetWindowTextW, GetWindowThreadProcessId, IsIconic,
        IsWindowVisible,
    };
    use windows::core::BOOL;

    unsafe extern "system" fn collect(hwnd: HWND, list: LPARAM) -> BOOL {
        // SAFETY: `list` points to the vector passed to `EnumWindows` below.
        unsafe { (*(list.0 as *mut Vec<HWND>)).push(hwnd) };
        true.into()
    }

    let args: Vec<String> = std::env::args().collect();
    let (Some(title), Some(out)) = (args.get(1), args.get(2)) else {
        println!("usage: voice_note_probe <window title> <out.wav> [--look]");
        return;
    };
    let mut windows: Vec<HWND> = Vec::new();
    // SAFETY: `collect` only pushes to `windows`, which lives until the call returns.
    let _ = unsafe { EnumWindows(Some(collect), LPARAM(&raw mut windows as isize)) };
    let chat = windows.into_iter().find(|&w| {
        let mut text = [0_u16; 300];
        // SAFETY: `w` came from the list of windows, and the buffer is valid for the call.
        let shown = unsafe { IsWindowVisible(w).as_bool() && !IsIconic(w).as_bool() };
        let len = unsafe { GetWindowTextW(w, &mut text) };
        shown && String::from_utf16_lossy(&text[..len.max(0) as usize]).contains(title)
    });
    let Some(chat) = chat else {
        println!("no visible window with that title");
        return;
    };
    let finder = match VoiceNoteFinder::new() {
        Ok(f) => f,
        Err(e) => return println!("UI Automation: {e}"),
    };
    let mut notes = Vec::new();
    for _ in 0..12 {
        notes = finder.find(chat, Vec::new(), true).unwrap_or_default();
        if !notes.is_empty() {
            break;
        }
        std::thread::sleep(Duration::from_millis(500));
    }
    let started = Instant::now();
    let _ = finder.find(chat, Vec::new(), true);
    println!("{} voice notes visible, one search takes {:?}", notes.len(), started.elapsed());
    let mut area = RECT::default();
    // SAFETY: `chat` is a window and `area` is valid for the call.
    let _ = unsafe { GetWindowRect(chat, &mut area) };
    for n in &notes {
        println!("  at {:?}, message {:?}, row {:?}, in view {}, covered {}, window {area:?}", n.play_button, n.bubble, n.row, n.is_in_view(), finder.is_covered(n));
        println!("    beside it {:?}, website {:?}", n.others, n.host);
        println!("    known again by {:?}, tab in front {:?}", finder.key(n), finder.is_page_in_front(n));
        println!(
            "    title {:?}, first line of the chat {:?}",
            finder.page_title(n).map(|t| masked(&t)),
            finder.line_above_chat(n).map(|t| masked(&t)),
        );
    }
    let [note] = notes.as_slice() else {
        return println!("not exactly one, nothing pressed");
    };
    if note.play_button.left < i32::midpoint(area.left, area.right) {
        return println!("not on your own side of the chat, nothing pressed");
    }
    if args.iter().any(|a| a == "--look") {
        return;
    }

    let mut process_id = 0;
    // SAFETY: `chat` is a window and `process_id` is valid for the call.
    unsafe { GetWindowThreadProcessId(chat, Some(&mut process_id)) };
    let volume = WinVolumeControl;
    let before = volume.is_muted();
    volume.set_mute(true);
    std::thread::sleep(Duration::from_millis(200));
    if volume.is_muted() != Some(true) {
        return println!("the speakers could not be muted, nothing pressed");
    }
    let heard = Arc::new(Mutex::new(Vec::<f32>::new()));
    let sink = Arc::clone(&heard);
    let recording = capture_app_audio(
        process_id,
        Box::new(move |block: &[f32]| {
            if let Ok(mut all) = sink.lock() {
                all.extend_from_slice(block);
            }
        }),
    );
    let recording = match recording {
        Ok(r) => r,
        Err(e) => {
            volume.set_mute(before.unwrap_or(false));
            return println!("{e}");
        }
    };
    let quiet = args.iter().any(|a| a == "--quiet");
    let mut hush = quiet.then(|| AppHush::new(process_id).ok()).flatten();
    let pressed = note.press();
    println!("pressed play: {pressed:?}");
    let start = Instant::now();
    let mut playing = false;
    while pressed.is_ok() && start.elapsed() < Duration::from_secs(150) {
        std::thread::sleep(Duration::from_millis(100));
        if let Some(hush) = &mut hush
            && hush.update().unwrap_or(false)
        {
            println!("turned down after {:?}: {:?}", start.elapsed(), hush.volumes());
        }
        let idle = finder.find(chat, Vec::new(), true).is_ok_and(|n| !n.is_empty());
        if playing && idle {
            break;
        }
        playing |= !idle;
        if !playing && start.elapsed() > Duration::from_secs(8) {
            println!("it never started to play");
            break;
        }
    }
    println!("played for {:.1} s", start.elapsed().as_secs_f32());
    std::thread::sleep(Duration::from_millis(300));
    drop(recording);
    drop(hush);
    volume.set_mute(before.unwrap_or(false));
    println!("muted before: {before:?}, now: {:?}", volume.is_muted());
    let all = heard.lock().map(|a| a.clone()).unwrap_or_default();
    let peak = all.iter().fold(0.0_f32, |m, s| m.max(s.abs()));
    println!("heard {:.1} s, peak {peak:.3}", all.len() as f32 / 16_000.0);

    if quiet {
        let raw: Vec<u8> = all.iter().flat_map(|s| s.to_le_bytes()).collect();
        return println!("saved: {:?}", std::fs::write(out, raw));
    }
    let bytes = (all.len() * 2) as u32;
    let mut wav = Vec::with_capacity(all.len() * 2 + 44);
    wav.extend_from_slice(b"RIFF");
    wav.extend_from_slice(&(36 + bytes).to_le_bytes());
    wav.extend_from_slice(b"WAVEfmt ");
    wav.extend_from_slice(&16_u32.to_le_bytes());
    wav.extend_from_slice(&[1, 0, 1, 0]);
    wav.extend_from_slice(&16_000_u32.to_le_bytes());
    wav.extend_from_slice(&32_000_u32.to_le_bytes());
    wav.extend_from_slice(&[2, 0, 16, 0]);
    wav.extend_from_slice(b"data");
    wav.extend_from_slice(&bytes.to_le_bytes());
    for s in &all {
        wav.extend_from_slice(&((s.clamp(-1.0, 1.0) * 32_767.0) as i16).to_le_bytes());
    }
    println!("saved: {:?}", std::fs::write(out, wav));
}

#[cfg(not(windows))]
fn main() {}
