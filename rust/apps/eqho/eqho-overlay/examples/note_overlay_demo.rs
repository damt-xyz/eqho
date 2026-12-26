//! Shows the voice note button and its card over a made-up chat and saves pictures of that chat.
//! Usage: note_overlay_demo <folder> [light]
//!
//! The pictures only contain the window this program opens itself, which covers that part of the
//! screen completely.

#[cfg(windows)]
fn main() {
    use std::sync::Arc;
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::time::{Duration, Instant};

    use eqho_overlay::notes::{NoteCard, NotePlace, NoteSource, NoteSpot};
    use eqho_overlay::{OverlayRect, VoiceNoteOverlay};
    use windows::Win32::Foundation::{COLORREF, HWND, LPARAM, LRESULT, POINT, RECT, WPARAM};
    use windows::Win32::Graphics::Gdi::*;
    use windows::Win32::System::LibraryLoader::GetModuleHandleW;
    use windows::Win32::UI::HiDpi::{
        DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2, SetProcessDpiAwarenessContext,
    };
    use windows::Win32::UI::WindowsAndMessaging::*;
    use windows::core::w;

    static DARK: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(true);
    const X: i32 = 200;
    const Y: i32 = 80;
    const W: i32 = 900;
    const H: i32 = 620;
    const OWN: RECT = RECT { left: 530, top: 60, right: 866, bottom: 128 };
    const RECEIVED: RECT = RECT { left: 34, top: 180, right: 370, bottom: 248 };

    unsafe extern "system" fn chat(h: HWND, m: u32, w: WPARAM, l: LPARAM) -> LRESULT {
        if m != WM_PAINT {
            // SAFETY: default handling.
            return unsafe { DefWindowProcW(h, m, w, l) };
        }
        let dark = DARK.load(Ordering::Relaxed);
        let colors = if dark {
            [0x001A_140B, 0x004D_5C00, 0x0033_2C20]
        } else {
            [0x00DD_E5EF, 0x00D3_FDD9, 0x00FF_FFFF]
        };
        // SAFETY: plain painting between `BeginPaint` and `EndPaint`.
        unsafe {
            let mut ps = PAINTSTRUCT::default();
            let dc = BeginPaint(h, &mut ps);
            for (color, area) in
                colors.into_iter().zip([RECT { left: 0, top: 0, right: W, bottom: H }, OWN, RECEIVED])
            {
                let brush = CreateSolidBrush(COLORREF(color));
                FillRect(dc, &area, brush);
                let _ = DeleteObject(brush.into());
            }
            let _ = EndPaint(h, &ps);
        }
        LRESULT(0)
    }

    let args: Vec<String> = std::env::args().collect();
    let Some(folder) = args.get(1) else { return println!("usage: note_overlay_demo <folder>") };
    let dark = !args.iter().any(|a| a == "light");
    DARK.store(dark, Ordering::Relaxed);
    let name = if dark { "dark" } else { "light" };

    // SAFETY: standard window creation; everything stays on this thread.
    let window = unsafe {
        let _ = SetProcessDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2);
        let class = WNDCLASSW {
            lpfnWndProc: Some(chat),
            lpszClassName: w!("EqhoFakeChat"),
            ..Default::default()
        };
        RegisterClassW(&class);
        let module = GetModuleHandleW(None).unwrap_or_default();
        CreateWindowExW(
            WS_EX_TOPMOST | WS_EX_NOACTIVATE | WS_EX_TOOLWINDOW,
            w!("EqhoFakeChat"),
            w!("Fake chat"),
            WS_POPUP,
            X,
            Y,
            W,
            H,
            None,
            None,
            Some(module.into()),
            None,
        )
    };
    let Ok(window) = window else { return println!("no window") };
    // SAFETY: `window` was just created.
    let _ = unsafe { ShowWindow(window, SW_SHOWNOACTIVATE) };

    let wait = |ms: u64| {
        let end = Instant::now() + Duration::from_millis(ms);
        let mut msg = MSG::default();
        while Instant::now() < end {
            // SAFETY: message loop of this thread.
            unsafe {
                while PeekMessageW(&mut msg, None, 0, 0, PM_REMOVE).as_bool() {
                    DispatchMessageW(&msg);
                }
            }
            std::thread::sleep(Duration::from_millis(5));
        }
    };
    let picture = |step: &str| {
        // SAFETY: copies the screen area covered by `window` into a bitmap and reads it.
        let pixels = unsafe {
            let screen = GetDC(None);
            let dc = CreateCompatibleDC(Some(screen));
            let bitmap = CreateCompatibleBitmap(screen, W, H);
            let old = SelectObject(dc, bitmap.into());
            let _ = BitBlt(dc, 0, 0, W, H, Some(screen), X, Y, SRCCOPY | CAPTUREBLT);
            SelectObject(dc, old);
            let mut info = BITMAPINFO {
                bmiHeader: BITMAPINFOHEADER {
                    biSize: size_of::<BITMAPINFOHEADER>() as u32,
                    biWidth: W,
                    biHeight: -H,
                    biPlanes: 1,
                    biBitCount: 32,
                    ..Default::default()
                },
                ..Default::default()
            };
            let mut pixels = vec![0_u8; (W * H * 4) as usize];
            let out = pixels.as_mut_ptr().cast();
            GetDIBits(dc, bitmap, 0, H as u32, Some(out), &mut info, DIB_RGB_COLORS);
            let _ = DeleteObject(bitmap.into());
            let _ = DeleteDC(dc);
            ReleaseDC(None, screen);
            pixels
        };
        let mut ppm = format!("P6\n{W} {H}\n255\n").into_bytes();
        ppm.extend(pixels.chunks_exact(4).flat_map(|p| [p[2], p[1], p[0]]));
        println!("{step}: {:?}", std::fs::write(format!("{folder}/{name}-{step}.ppm"), ppm));
    };

    let clicks = Arc::new(AtomicUsize::new(0));
    let seen = Arc::clone(&clicks);
    let overlay = VoiceNoteOverlay::start(
        dark,
        Arc::new(move |action| {
            println!("{action:?}");
            seen.fetch_add(1, Ordering::Relaxed);
        }),
    );
    let Some(overlay) = overlay else { return println!("no overlay") };
    let on_screen = |r: RECT| OverlayRect {
        x: X + r.left,
        y: Y + r.top,
        width: (r.right - r.left) as u32,
        height: (r.bottom - r.top) as u32,
    };
    let spot = |id, r: RECT| NoteSpot {
        id,
        bubble: on_screen(r),
        row: OverlayRect { x: X, y: Y + r.top, width: W as u32, height: 80 },
        others: Vec::new(),
        own_buttons: 0,
        done: id == 2,
    };
    let place = |r: RECT| NotePlace {
        id: r.top as u64,
        window: window.0 as usize,
        bubble: on_screen(r),
    };
    let from = |person: &str, place: &str| NoteSource {
        person: person.to_owned(),
        place: place.to_owned(),
    };
    overlay.set_spots(vec![spot(1, OWN), spot(2, RECEIVED)]);
    wait(400);
    picture("1-buttons");

    // Put the mouse on the first button for a moment, unless somebody is using the laptop.
    let mut mouse = POINT::default();
    // SAFETY: only reads and moves the mouse pointer.
    unsafe {
        let _ = GetCursorPos(&mut mouse);
        wait(1000);
        let mut now = POINT::default();
        let _ = GetCursorPos(&mut now);
        if (mouse.x, mouse.y) == (now.x, now.y) {
            let _ = SetCursorPos(X + OWN.left - 20, Y + OWN.top + 34);
            wait(250);
            picture("2-mouse-on-button");
            let _ = SetCursorPos(mouse.x, mouse.y);
        } else {
            println!("somebody moves the mouse, skipped the hover picture");
        }
    }
    overlay.show_card(&place(OWN), &from("Ana Horvat", "Messenger"), NoteCard::Listening);
    wait(1300);
    picture("3-listening");
    let short = "Hey, can you bring the charger tomorrow? I left mine at the office. Thanks!";
    let card = |language: &str, text: &str| NoteCard::Text {
        language: language.to_owned(),
        text: text.to_owned(),
        saved: language == "Croatian",
    };
    overlay.show_card(&place(OWN), &from("Ana Horvat", "Messenger"), card("English", short));
    wait(300);
    picture("4-text");
    let long = "Dobar dan, samo da javim da sastanak kreće u devet, a ne u deset. ".repeat(14);
    overlay.show_card(&place(RECEIVED), &from("", "WhatsApp"), card("Croatian", &long));
    wait(300);
    picture("5-long-text");
    let arabic = "\u{0645}\u{0631}\u{062D}\u{0628}\u{0627}\u{060C} \u{0647}\u{0644} \u{064A}\u{0645}\u{0643}\u{0646}\u{0643} \u{0627}\u{0644}\u{0627}\u{062A}\u{0635}\u{0627}\u{0644} \u{0628}\u{064A} \u{063A}\u{062F}\u{0627}\u{061F}";
    overlay.show_card(&place(RECEIVED), &from("\u{7530}\u{4E2D}\u{3055}\u{3093}", "WhatsApp"), card("Arabic", arabic));
    wait(300);
    picture("6-arabic");
    let problem = NoteCard::Problem("The note did not start to play.".into());
    overlay.show_card(&place(RECEIVED), &from("Ana Horvat", "Instagram"), problem);
    wait(300);
    picture("7-problem");
    overlay.hide_card();
    overlay.set_spots(Vec::new());
    wait(200);
    picture("8-gone");
    println!("clicks: {}", clicks.load(Ordering::Relaxed));
}

#[cfg(not(windows))]
fn main() {}
