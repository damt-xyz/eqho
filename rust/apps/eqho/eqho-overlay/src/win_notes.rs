//! The button beside voice notes in other apps and the card with their text, as small layered
//! windows that never take the keyboard focus.

use std::cell::RefCell;
use std::ffi::c_void;
use std::sync::{Arc, mpsc};
use std::thread::JoinHandle;
use std::time::Instant;

use windows::Win32::Foundation::{HINSTANCE, HWND, LPARAM, LRESULT, POINT, RECT, WPARAM};
use windows::Win32::Graphics::Gdi::{
    DRAW_TEXT_FORMAT, DT_CENTER, DT_LEFT, DT_NOPREFIX, DT_RIGHT, DT_RTLREADING, DT_WORDBREAK,
    DeleteObject, HFONT, HMONITOR, MONITOR_DEFAULTTONEAREST, MonitorFromPoint,
};
use windows::Win32::System::LibraryLoader::GetModuleHandleW;
use windows::Win32::UI::HiDpi::{GetDpiForMonitor, MDT_EFFECTIVE_DPI};
use windows::Win32::UI::Input::KeyboardAndMouse::{
    TME_LEAVE, TRACKMOUSEEVENT, TrackMouseEvent,
};
use windows::Win32::UI::WindowsAndMessaging::{
    CreateWindowExW, DefWindowProcW, DestroyWindow, DispatchMessageW, GetMessageW, HWND_NOTOPMOST, HWND_TOPMOST,
    IDC_ARROW, IDC_HAND, KillTimer, LoadCursorW, MA_NOACTIVATE, MSG, PostMessageW,
    PostQuitMessage, RegisterClassExW, SW_HIDE, SW_SHOWNOACTIVATE, SWP_NOACTIVATE, SWP_NOMOVE,
    SWP_NOSIZE, SetCursor, SetTimer, SetWindowPos, ShowWindow, TranslateMessage, UnregisterClassW,
    WM_APP, WM_LBUTTONDOWN, WM_MOUSEACTIVATE, WM_MOUSEMOVE, WM_MOUSEWHEEL, WM_SETCURSOR, WM_TIMER,
    WNDCLASSEXW, WS_EX_LAYERED, WS_EX_NOACTIVATE, WS_EX_TOOLWINDOW, WS_EX_TOPMOST, WS_POPUP,
};
use windows::core::{PCWSTR, w};

use crate::canvas::PremulCanvas;
use crate::note_layout::{
    BadgePlace, CARD_RADIUS, NoteCardButton, NoteCardKind, NoteCardLayout, open_badge, place_badge,
    place_card, scaled,
};
use crate::notes::{DEFAULT_FONT, NoteAction, NoteCard, NoteSpot, reads_right_to_left, windows_font_for};
use crate::pure::{OverlayRect, WorkArea};
use crate::underbar::{LocalRect, Rgba, UnderbarTheme};
use crate::win::{LayeredDib, create_pixel_font, create_pixel_font_named, monitor_work_area};

const WM_COMMANDS: u32 = WM_APP + 1;
const WM_MOUSELEAVE: u32 = 0x02A3;
const TIMER_ID: usize = 1;
const FRAME_MS: u32 = 80;
const CLASS_NAME: PCWSTR = w!("EqhoVoiceNotes");
/// More buttons than this at once would only clutter the chat.
const MAX_BADGES: usize = 12;

pub(crate) type NoteActionCallback = Arc<dyn Fn(NoteAction) + Send + Sync>;

pub(crate) enum NoteCmd {
    Spots(Vec<NoteSpot>),
    ShowCard { bubble: OverlayRect, app: String, card: NoteCard },
    HideCard,
    Dark(bool),
    Shutdown,
}

#[derive(Debug)]
pub(crate) struct WinNotesClient {
    tx: mpsc::Sender<NoteCmd>,
    card_hwnd: isize,
    thread: Option<JoinHandle<()>>,
}

impl WinNotesClient {
    pub(crate) fn start(dark: bool, on_action: NoteActionCallback) -> Option<Self> {
        let (tx, rx) = mpsc::channel();
        let (ready_tx, ready_rx) = mpsc::sync_channel(1);
        let thread = std::thread::Builder::new()
            .name("eqho-voice-notes".to_owned())
            .spawn(move || run(dark, on_action, rx, &ready_tx))
            .ok()?;
        let card_hwnd = ready_rx.recv().ok()?;
        Some(Self { tx, card_hwnd, thread: Some(thread) })
    }

    pub(crate) fn send(&self, cmd: NoteCmd) {
        if self.tx.send(cmd).is_ok() {
            let hwnd = HWND(self.card_hwnd as *mut c_void);
            // SAFETY: posting is allowed from any thread and `hwnd` lives until `Shutdown`.
            let _ = unsafe { PostMessageW(Some(hwnd), WM_COMMANDS, WPARAM(0), LPARAM(0)) };
        }
    }
}

impl Drop for WinNotesClient {
    fn drop(&mut self) {
        self.send(NoteCmd::Shutdown);
        if let Some(thread) = self.thread.take() {
            let _ = thread.join();
        }
    }
}

/// Fonts for one screen scaling.
struct Fonts {
    scale: f32,
    small: HFONT,
    /// For the text of a note, and the name of this font.
    text: HFONT,
    text_name: &'static str,
}

impl Fonts {
    fn new(scale: f32, text_name: &'static str) -> Self {
        Self {
            scale,
            small: create_pixel_font(scaled(12, scale), 400),
            text: create_pixel_font_named(text_name, scaled(14, scale), 400),
            text_name,
        }
    }
}

impl Drop for Fonts {
    fn drop(&mut self) {
        // SAFETY: both fonts are owned and selected nowhere.
        unsafe {
            let _ = DeleteObject(self.small.into());
            let _ = DeleteObject(self.text.into());
        }
    }
}

struct Badge {
    hwnd: HWND,
    id: u64,
    bubble: OverlayRect,
    place: BadgePlace,
    scale: f32,
    hovered: bool,
    dib: LayeredDib,
}

struct Card {
    bubble: OverlayRect,
    app: String,
    content: NoteCard,
    layout: NoteCardLayout,
    rect: OverlayRect,
    scale: f32,
    /// The whole text, drawn once. The card shows the part from `scroll` on.
    text: PremulCanvas,
    scroll: i32,
    hovered: Option<NoteCardButton>,
    copied: bool,
    since: Instant,
}

struct State {
    rx: mpsc::Receiver<NoteCmd>,
    on_action: NoteActionCallback,
    instance: HINSTANCE,
    dark: bool,
    badges: Vec<Badge>,
    card_hwnd: HWND,
    card: Option<Card>,
    card_dib: LayeredDib,
    canvas: PremulCanvas,
    text_mask: LayeredDib,
    fonts: Fonts,
    mouse_inside: Option<HWND>,
}

thread_local! {
    static STATE: RefCell<Option<State>> = const { RefCell::new(None) };
}

/// Run `f` on the state. Does nothing for messages Windows sends while it is already in use.
fn with_state<R>(f: impl FnOnce(&mut State) -> R) -> Option<R> {
    STATE.with(|s| s.try_borrow_mut().ok()?.as_mut().map(f))
}

fn create_window(instance: HINSTANCE) -> Option<HWND> {
    // SAFETY: the class is registered for `instance` before the first window is created.
    unsafe {
        CreateWindowExW(
            WS_EX_LAYERED | WS_EX_TOPMOST | WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE,
            CLASS_NAME,
            w!("Eqho voice note"),
            WS_POPUP,
            0,
            0,
            1,
            1,
            None,
            None,
            Some(instance),
            None,
        )
    }
    .ok()
}

fn show(hwnd: HWND) {
    // SAFETY: `hwnd` is a window of this thread. It is shown on top without taking the focus.
    unsafe {
        let _ = ShowWindow(hwnd, SW_SHOWNOACTIVATE);
        // A window that is "topmost" already keeps its place among such windows. Taking that away
        // first puts it above a chat that is always on top as well.
        for place in [HWND_NOTOPMOST, HWND_TOPMOST] {
            let flags = SWP_NOACTIVATE | SWP_NOMOVE | SWP_NOSIZE;
            let _ = SetWindowPos(hwnd, Some(place), 0, 0, 0, 0, flags);
        }
    }
}

/// The screen a message is on: its scaling and the area without the taskbar.
fn screen_of(bubble: OverlayRect) -> (f32, WorkArea) {
    let middle = POINT {
        x: bubble.x + bubble.width as i32 / 2,
        y: bubble.y + bubble.height as i32 / 2,
    };
    // SAFETY: always returns the nearest screen.
    let monitor: HMONITOR = unsafe { MonitorFromPoint(middle, MONITOR_DEFAULTTONEAREST) };
    let (mut dpi, mut dpi_y) = (96, 96);
    // SAFETY: both out-pointers are valid for the call.
    let _ = unsafe { GetDpiForMonitor(monitor, MDT_EFFECTIVE_DPI, &mut dpi, &mut dpi_y) };
    let area = monitor_work_area(monitor).unwrap_or(WorkArea {
        left: 0,
        top: 0,
        right: 1280,
        bottom: 720,
    });
    ((dpi as f32 / 96.0).clamp(1.0, 4.0), area)
}

impl State {
    fn use_fonts(&mut self, scale: f32, text_name: &'static str) {
        if self.fonts.scale != scale || self.fonts.text_name != text_name {
            self.fonts = Fonts::new(scale, text_name);
        }
    }

    fn use_scale(&mut self, scale: f32) {
        self.use_fonts(scale, self.fonts.text_name);
    }

    fn set_spots(&mut self, mut spots: Vec<NoteSpot>) {
        spots.truncate(MAX_BADGES);
        // Keep the windows of notes that are still there, so nothing flickers.
        let mut old = std::mem::take(&mut self.badges);
        for spot in spots {
            let (scale, _) = screen_of(spot.bubble);
            let place = place_badge(spot.bubble, spot.row, &spot.others, scale);
            let badge = match old.iter().position(|b| b.id == spot.id) {
                Some(i) => {
                    let mut badge = old.swap_remove(i);
                    let same = badge.place == place && badge.scale == scale;
                    // While the mouse is on it, only a moving message may move the button.
                    let hold = badge.hovered && badge.bubble == spot.bubble;
                    badge.bubble = spot.bubble;
                    if !same && !hold {
                        badge.place = place;
                        badge.scale = scale;
                        self.draw_badge(&mut badge);
                    }
                    badge
                }
                None => {
                    let Some(hwnd) = create_window(self.instance) else { continue };
                    let mut badge = Badge {
                        hwnd,
                        id: spot.id,
                        bubble: spot.bubble,
                        place,
                        scale,
                        hovered: false,
                        dib: LayeredDib::new(),
                    };
                    self.draw_badge(&mut badge);
                    show(hwnd);
                    badge
                }
            };
            self.badges.push(badge);
        }
        for gone in old {
            // SAFETY: a window of this thread that nothing refers to any more.
            let _ = unsafe { DestroyWindow(gone.hwnd) };
        }
    }

    fn draw_badge(&mut self, badge: &mut Badge) {
        self.use_scale(badge.scale);
        let theme = UnderbarTheme::for_theme(self.dark);
        let rect = if badge.hovered {
            open_badge(badge.place, badge.scale)
        } else {
            badge.place.rect
        };
        let size = rect.height;
        self.canvas.reset(rect.width, size);
        self.canvas.fill_rounded_rect(
            LocalRect::new(0, 0, rect.width, size),
            size as f32 / 2.0,
            if badge.hovered { theme.popup_bg } else { theme.bar_bg },
            Some(theme.bar_border),
        );
        let label_width = rect.width - size;
        // The icon stays next to the message, the label opens away from it.
        let (icon_x, label_x) =
            if badge.place.grows_left { (label_width as i32, scaled(12, badge.scale)) } else { (0, size as i32) };
        let color = if badge.hovered { theme.accent_text } else { theme.text_primary };
        let half = size as f32 / 2.0;
        draw_wave(&mut self.canvas, icon_x as f32 + half, half, badge.scale, None, color);
        if badge.hovered {
            self.text_mask.draw_text_into_canvas(
                &mut self.canvas,
                "Read",
                LocalRect::new(label_x, 0, label_width.saturating_sub(scaled(10, badge.scale) as u32), size),
                self.fonts.small,
                theme.text_primary,
                DT_LEFT,
            );
        }
        badge.dib.present(badge.hwnd, rect, &self.canvas.pixels, 255);
    }

    fn show_card(&mut self, bubble: OverlayRect, app: String, content: NoteCard) {
        let (scale, area) = screen_of(bubble);
        let body = content.body();
        self.use_fonts(scale, windows_font_for(body));
        let theme = UnderbarTheme::for_theme(self.dark);
        let width = NoteCardLayout::text_width(scale);
        let direction = if reads_right_to_left(body) { DT_RIGHT | DT_RTLREADING } else { DT_LEFT };
        let flags = DT_WORDBREAK | DT_NOPREFIX | direction;
        let height = self.text_mask.text_height(body, width, self.fonts.text, flags);
        let mut text = PremulCanvas::new(width, height);
        self.text_mask.draw_text_with_flags(
            &mut text,
            body,
            LocalRect::new(0, 0, width, height),
            self.fonts.text,
            if content.kind() == NoteCardKind::Working { theme.text_muted } else { theme.text_primary },
            flags,
        );
        let layout = NoteCardLayout::compute(content.kind(), height, scale);
        let rect = place_card(bubble, area, layout.width, layout.height, scale);
        // Listening and writing belong together, a new note starts from zero.
        let since = match (&self.card, &content) {
            (Some(old), NoteCard::Writing) => old.since,
            _ => Instant::now(),
        };
        let was_shown = self.card.is_some();
        let animated = content.kind() == NoteCardKind::Working;
        self.card = Some(Card {
            bubble,
            app,
            content,
            layout,
            rect,
            scale,
            text,
            scroll: 0,
            hovered: None,
            copied: false,
            since,
        });
        self.draw_card();
        if !was_shown {
            show(self.card_hwnd);
        }
        // SAFETY: the timer belongs to the card window, which lives as long as this thread.
        unsafe {
            if animated {
                SetTimer(Some(self.card_hwnd), TIMER_ID, FRAME_MS, None);
            } else {
                let _ = KillTimer(Some(self.card_hwnd), TIMER_ID);
            }
        }
    }

    fn hide_card(&mut self) {
        if self.card.take().is_some() {
            // SAFETY: the timer and window belong to this thread.
            unsafe {
                let _ = KillTimer(Some(self.card_hwnd), TIMER_ID);
                let _ = ShowWindow(self.card_hwnd, SW_HIDE);
            }
        }
    }

    fn draw_card(&mut self) {
        let Some(card) = &self.card else { return };
        let theme = UnderbarTheme::for_theme(self.dark);
        let (layout, scale) = (&card.layout, card.scale);
        let canvas = &mut self.canvas;
        canvas.reset(layout.width, layout.height);
        canvas.fill_rounded_rect(
            LocalRect::new(0, 0, layout.width, layout.height),
            CARD_RADIUS * scale,
            theme.popup_bg,
            Some(theme.popup_border),
        );
        let working = card.content.kind() == NoteCardKind::Working;
        let time = card.since.elapsed();
        draw_wave(
            canvas,
            (layout.title.x - scaled(17, scale)) as f32,
            layout.title.y as f32 + layout.title.height as f32 / 2.0,
            scale,
            working.then_some(time.as_secs_f32()),
            theme.accent_text,
        );
        self.text_mask.draw_text_into_canvas(
            canvas,
            &card.content.title(time.as_secs()),
            layout.title,
            self.fonts.small,
            theme.text_muted,
            DT_LEFT,
        );
        draw_part(canvas, &card.text, layout.text, card.scroll);
        let hidden = card.text.height as i32 - layout.text.height as i32;
        if hidden > 0 {
            let track = layout.text.height as f32;
            let thumb = (track * track / card.text.height as f32).max(24.0 * scale);
            let y = layout.text.y as f32 + (track - thumb) * card.scroll as f32 / hidden as f32;
            canvas.fill_rounded_rect(
                LocalRect::new(
                    layout.width as i32 - scaled(9, scale),
                    y as i32,
                    scaled(3, scale) as u32,
                    thumb as u32,
                ),
                1.5 * scale,
                theme.scrollbar_thumb,
                None,
            );
        }
        for &(button, rect) in &layout.buttons {
            let hovered = card.hovered == Some(button);
            if button == NoteCardButton::Close {
                if hovered {
                    canvas.fill_rounded_rect(rect, rect.height as f32 / 2.0, theme.hover_bg, None);
                }
                canvas.draw_icon_x(
                    rect.x as f32 + rect.width as f32 / 2.0,
                    rect.y as f32 + rect.height as f32 / 2.0,
                    4.0 * scale,
                    1.4 * scale,
                    if hovered { theme.text_primary } else { theme.text_muted },
                );
                continue;
            }
            let hide_label;
            let label = match button {
                NoteCardButton::Copy if card.copied => "Copied",
                NoteCardButton::Copy => "Copy",
                NoteCardButton::OpenEqho => "Open in Eqho",
                NoteCardButton::Stop => "Stop",
                _ => {
                    hide_label = format!("Not in {}", card.app);
                    &hide_label
                }
            };
            let (align, color) = if button == NoteCardButton::HideHere {
                // Only text, as it is rarely needed.
                (DT_RIGHT, if hovered { theme.text_primary } else { theme.text_muted })
            } else {
                canvas.fill_rounded_rect(
                    rect,
                    9.0 * scale,
                    if hovered { theme.chip_hover_bg } else { theme.chip_bg },
                    Some(theme.bar_border),
                );
                (DT_CENTER, theme.text_primary)
            };
            self.text_mask.draw_text_into_canvas(canvas, label, rect, self.fonts.small, color, align);
        }
        self.card_dib.present(self.card_hwnd, card.rect, &canvas.pixels, 255);
    }

    fn mouse_move(&mut self, hwnd: HWND, x: i32, y: i32) {
        if self.mouse_inside != Some(hwnd) {
            self.mouse_inside = Some(hwnd);
            let mut track = TRACKMOUSEEVENT {
                cbSize: size_of::<TRACKMOUSEEVENT>() as u32,
                dwFlags: TME_LEAVE,
                hwndTrack: hwnd,
                dwHoverTime: 0,
            };
            // SAFETY: `track` is valid for the call.
            let _ = unsafe { TrackMouseEvent(&mut track) };
        }
        if hwnd == self.card_hwnd {
            let Some(card) = &mut self.card else { return };
            let hovered = card.layout.hit_test(x, y);
            if hovered != card.hovered {
                card.hovered = hovered;
                self.draw_card();
            }
        } else {
            self.hover_badge(hwnd, true);
        }
    }

    fn mouse_leave(&mut self, hwnd: HWND) {
        if self.mouse_inside == Some(hwnd) {
            self.mouse_inside = None;
        }
        if hwnd == self.card_hwnd {
            if let Some(card) = &mut self.card
                && card.hovered.take().is_some()
            {
                self.draw_card();
            }
        } else {
            self.hover_badge(hwnd, false);
        }
    }

    fn hover_badge(&mut self, hwnd: HWND, hovered: bool) {
        let Some(i) = self.badges.iter().position(|b| b.hwnd == hwnd && b.hovered != hovered) else {
            return;
        };
        let mut badge = self.badges.swap_remove(i);
        badge.hovered = hovered;
        self.draw_badge(&mut badge);
        self.badges.push(badge);
    }

    fn scroll(&mut self, notches: f32) {
        let Some(card) = &mut self.card else { return };
        let hidden = (card.text.height as i32 - card.layout.text.height as i32).max(0);
        let to = (card.scroll - (notches * 48.0 * card.scale) as i32).clamp(0, hidden);
        if to != card.scroll {
            card.scroll = to;
            self.draw_card();
        }
    }

    /// What a click means. The caller reports it once the state is free again.
    fn click(&mut self, hwnd: HWND, x: i32, y: i32) -> Option<NoteAction> {
        if hwnd == self.card_hwnd {
            let card = self.card.as_mut()?;
            let button = card.layout.hit_test(x, y)?;
            if button == NoteCardButton::Copy {
                card.copied = true;
                self.draw_card();
            }
            return Some(NoteAction::Card(button));
        }
        self.badges.iter().find(|b| b.hwnd == hwnd).map(|b| NoteAction::Read(b.id))
    }

    /// Returns false when the thread should end.
    fn run_commands(&mut self) -> bool {
        while let Ok(cmd) = self.rx.try_recv() {
            match cmd {
                NoteCmd::Spots(spots) => self.set_spots(spots),
                NoteCmd::ShowCard { bubble, app, card } => self.show_card(bubble, app, card),
                NoteCmd::HideCard => self.hide_card(),
                NoteCmd::Dark(dark) if dark != self.dark => {
                    self.dark = dark;
                    let mut badges = std::mem::take(&mut self.badges);
                    for badge in &mut badges {
                        self.draw_badge(badge);
                    }
                    self.badges = badges;
                    // The text is drawn in the old color, so build the card again.
                    if let Some(card) = self.card.take() {
                        self.show_card(card.bubble, card.app, card.content);
                        show(self.card_hwnd);
                    }
                }
                NoteCmd::Dark(_) => {}
                NoteCmd::Shutdown => return false,
            }
        }
        true
    }
}

/// Eqho's sound wave: five bars, moving while `time` is given.
fn draw_wave(canvas: &mut PremulCanvas, cx: f32, cy: f32, scale: f32, time: Option<f32>, color: Rgba) {
    for (i, rest) in [0.35_f32, 0.7, 1.0, 0.6, 0.3].into_iter().enumerate() {
        let level = time.map_or(rest, |t| 0.25 + 0.75 * ((t * 5.0 + i as f32 * 1.1).sin().abs()));
        let half = 5.5 * scale * level;
        let x = cx + (i as f32 - 2.0) * 3.2 * scale;
        canvas.stroke_segment(x, cy - half, x, cy + half, 1.7 * scale, color);
    }
}

/// Copy the part of `text` that starts at row `from` into `to`.
fn draw_part(canvas: &mut PremulCanvas, text: &PremulCanvas, to: LocalRect, from: i32) {
    for y in 0..to.height as i32 {
        for x in 0..to.width.min(text.width) as i32 {
            let i = ((y + from) as usize * text.width as usize + x as usize) * 4;
            if let Some(p) = text.pixels.get(i..i + 4)
                && p[3] > 0
            {
                canvas.blend_premul_pixel(to.x + x, to.y + y, [p[0], p[1], p[2], p[3]], 1.0);
            }
        }
    }
}

fn run(
    dark: bool,
    on_action: NoteActionCallback,
    rx: mpsc::Receiver<NoteCmd>,
    ready: &mpsc::SyncSender<isize>,
) {
    // SAFETY: returns the handle of the running program.
    let Ok(module) = (unsafe { GetModuleHandleW(None) }) else { return };
    let instance: HINSTANCE = module.into();
    let class = WNDCLASSEXW {
        cbSize: size_of::<WNDCLASSEXW>() as u32,
        lpfnWndProc: Some(window_proc),
        hInstance: instance,
        lpszClassName: CLASS_NAME,
        ..Default::default()
    };
    // SAFETY: `class` is complete and only used by this thread.
    if unsafe { RegisterClassExW(&class) } == 0 {
        return;
    }
    if let Some(card_hwnd) = create_window(instance) {
        STATE.with(|s| {
            *s.borrow_mut() = Some(State {
                rx,
                on_action,
                instance,
                dark,
                badges: Vec::new(),
                card_hwnd,
                card: None,
                card_dib: LayeredDib::new(),
                canvas: PremulCanvas::new(1, 1),
                text_mask: LayeredDib::new(),
                fonts: Fonts::new(1.0, DEFAULT_FONT),
                mouse_inside: None,
            });
        });
        let _ = ready.send(card_hwnd.0 as isize);
        let mut msg = MSG::default();
        // SAFETY: a plain message loop for the windows of this thread.
        unsafe {
            while GetMessageW(&mut msg, None, 0, 0).0 > 0 {
                let _ = TranslateMessage(&msg);
                DispatchMessageW(&msg);
            }
        }
        if let Some(mut state) = STATE.with(|s| s.borrow_mut().take()) {
            state.set_spots(Vec::new());
            // SAFETY: the last window of this thread.
            let _ = unsafe { DestroyWindow(state.card_hwnd) };
        }
    }
    // SAFETY: no window of this class is left.
    let _ = unsafe { UnregisterClassW(CLASS_NAME, Some(instance)) };
}

unsafe extern "system" fn window_proc(
    hwnd: HWND,
    msg: u32,
    wparam: WPARAM,
    lparam: LPARAM,
) -> LRESULT {
    let x = i32::from(lparam.0 as i16);
    let y = i32::from((lparam.0 >> 16) as i16);
    match msg {
        WM_COMMANDS => {
            if with_state(State::run_commands) == Some(false) {
                // SAFETY: ends the message loop of this thread.
                unsafe { PostQuitMessage(0) };
            }
        }
        WM_MOUSEACTIVATE => return LRESULT(MA_NOACTIVATE as isize),
        WM_SETCURSOR => {
            let on_button = with_state(|s| {
                hwnd != s.card_hwnd || s.card.as_ref().is_some_and(|c| c.hovered.is_some())
            });
            let shape = if on_button == Some(true) { IDC_HAND } else { IDC_ARROW };
            // SAFETY: loads and shows a cursor that comes with Windows.
            unsafe {
                if let Ok(cursor) = LoadCursorW(None, shape) {
                    SetCursor(Some(cursor));
                }
            }
            return LRESULT(1);
        }
        WM_MOUSEMOVE => {
            with_state(|s| s.mouse_move(hwnd, x, y));
        }
        WM_MOUSELEAVE => {
            with_state(|s| s.mouse_leave(hwnd));
        }
        WM_MOUSEWHEEL => {
            with_state(|s| s.scroll(f32::from((wparam.0 >> 16) as i16) / 120.0));
        }
        WM_TIMER => {
            with_state(State::draw_card);
        }
        WM_LBUTTONDOWN => {
            // Report it after the state is free, as the answer can be the next command.
            let action = with_state(|s| s.click(hwnd, x, y).map(|a| (a, Arc::clone(&s.on_action))));
            if let Some(Some((action, report))) = action {
                report(action);
            }
        }
        // SAFETY: everything else gets the default handling.
        _ => return unsafe { DefWindowProcW(hwnd, msg, wparam, lparam) },
    }
    LRESULT(0)
}

impl LayeredDib {
    /// How high `text` gets when it is broken into lines of `width`.
    fn text_height(&mut self, text: &str, width: u32, font: HFONT, flags: DRAW_TEXT_FORMAT) -> u32 {
        let mut rect = RECT { left: 0, top: 0, right: width as i32, bottom: 0 };
        self.measure(text, &mut rect, font, flags);
        rect.bottom.max(1) as u32
    }
}
