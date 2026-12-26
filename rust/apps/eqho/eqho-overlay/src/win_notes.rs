//! The button beside voice notes in other apps and the card with their text, as small layered
//! windows that never take the keyboard focus.

use std::cell::RefCell;
use std::ffi::c_void;
use std::sync::{Arc, mpsc};
use std::thread::JoinHandle;
use std::time::Instant;

use windows::Win32::Foundation::{HINSTANCE, HWND, LPARAM, LRESULT, POINT, RECT, WPARAM};
use windows::Win32::Graphics::Gdi::{
    DRAW_TEXT_FORMAT, DT_END_ELLIPSIS, DT_LEFT, DT_NOPREFIX, DT_RIGHT, DT_RTLREADING,
    DT_SINGLELINE, DT_VCENTER, DT_WORDBREAK, DeleteObject, HFONT, HMONITOR, MONITOR_DEFAULTTONEAREST, MonitorFromPoint,
};
use windows::Win32::System::LibraryLoader::GetModuleHandleW;
use windows::Win32::UI::Accessibility::{HWINEVENTHOOK, SetWinEventHook, UnhookWinEvent};
use windows::Win32::UI::HiDpi::{GetDpiForMonitor, MDT_EFFECTIVE_DPI};
use windows::Win32::UI::Input::KeyboardAndMouse::{
    ReleaseCapture, SetCapture, TME_LEAVE, TRACKMOUSEEVENT, TrackMouseEvent,
};
use windows::Win32::UI::WindowsAndMessaging::{
    CreateWindowExW, DefWindowProcW, DestroyWindow, DispatchMessageW, EVENT_OBJECT_LOCATIONCHANGE,
    EVENT_SYSTEM_FOREGROUND, GW_HWNDPREV, GWL_EXSTYLE, GetForegroundWindow, GetMessageW, GetWindow,
    GetWindowLongPtrW, GetWindowRect, GetWindowThreadProcessId, HWND_TOPMOST, IDC_ARROW, IDC_HAND,
    IDC_SIZEALL, IsIconic, IsWindowVisible, KillTimer, LoadCursorW, MA_NOACTIVATE, MSG, PostMessageW,
    OBJID_WINDOW, PostQuitMessage, RegisterClassExW, SW_HIDE, SW_SHOWNOACTIVATE, SWP_NOACTIVATE, SWP_NOMOVE,
    SWP_NOSIZE, SWP_NOZORDER, SetCursor, SetTimer, SetWindowPos, ShowWindow, TranslateMessage, UnregisterClassW,
    WINEVENT_OUTOFCONTEXT, WM_APP, WM_CAPTURECHANGED, WM_LBUTTONDOWN, WM_LBUTTONUP, WM_MOUSEACTIVATE, WM_MOUSEMOVE, WM_MOUSEWHEEL, WM_SETCURSOR, WM_TIMER,
    WNDCLASSEXW, WS_EX_LAYERED, WS_EX_NOACTIVATE, WS_EX_TOOLWINDOW, WS_EX_TOPMOST, WS_POPUP,
};
use windows::core::{PCWSTR, w};

use crate::canvas::PremulCanvas;
use crate::note_layout::{
    BadgePlace, CARD_RADIUS, NoteCardButton, NoteCardKind, NoteCardLayout, open_badge, place_badge,
    place_card, place_card_at, scaled,
};
use crate::notes::{
    DEFAULT_FONT, NoteAction, NoteCard, NotePlace, NoteSource, NoteSpot, reads_right_to_left,
    windows_font_for,
};
use crate::pure::{OverlayRect, WorkArea};
use crate::underbar::{LocalRect, Rgba, UnderbarTheme};
use crate::win::{LabelSide, LayeredDib, TEXT_DETAIL, create_pixel_font_named, monitor_work_area};

const WM_COMMANDS: u32 = WM_APP + 1;
const WM_MOUSELEAVE: u32 = 0x02A3;
const TIMER_ID: usize = 1;
const FRAME_MS: u32 = 80;
/// How often a card that does not move looks where its chat is. Windows also tells about changes,
/// but not always in the final order.
const FOLLOW_MS: u32 = 150;
/// A press that moves less than this is a click.
const DRAG_STARTS_AT: f32 = 4.0;
/// Closes the card a moment after "Copied".
const COPIED_TIMER_ID: usize = 2;
const COPIED_MS: u32 = 700;
const CLASS_NAME: PCWSTR = w!("EqhoVoiceNotes");
/// Flags for headings and buttons.
const ONE_LINE: DRAW_TEXT_FORMAT =
    DRAW_TEXT_FORMAT(DT_SINGLELINE.0 | DT_VCENTER.0 | DT_NOPREFIX.0 | DT_END_ELLIPSIS.0);
/// More buttons than this at once would only clutter the chat.
const MAX_BADGES: usize = 12;

pub(crate) type NoteActionCallback = Arc<dyn Fn(NoteAction) + Send + Sync>;

pub(crate) enum NoteCmd {
    Spots(Vec<NoteSpot>),
    ShowCard { note: NotePlace, source: NoteSource, card: NoteCard },
    /// Whether the tab with the chat is in front in its window.
    CardInFront(bool),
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
    /// For buttons.
    label: HFONT,
    subtitle: HFONT,
    /// For the heading, which can be a name in any script.
    title: HFONT,
    title_name: &'static str,
    /// For the text of a note.
    text: HFONT,
    text_name: &'static str,
}

impl Fonts {
    fn new(scale: f32, title_name: &'static str, text_name: &'static str) -> Self {
        let font = |name, size: f32, weight| {
            create_pixel_font_named(name, (size * scale * TEXT_DETAIL as f32).round() as i32, weight)
        };
        Self {
            scale,
            label: font(DEFAULT_FONT, 14.0, 400),
            subtitle: font(DEFAULT_FONT, 13.0, 400),
            title: font(title_name, 15.0, 600),
            title_name,
            text: font(text_name, 16.0, 400),
            text_name,
        }
    }
}

impl Drop for Fonts {
    fn drop(&mut self) {
        for font in [self.label, self.subtitle, self.title, self.text] {
            // SAFETY: the font is owned and selected nowhere.
            let _ = unsafe { DeleteObject(font.into()) };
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
    done: bool,
    dib: LayeredDib,
}

struct Card {
    note: NotePlace,
    /// Where the window with the chat was last.
    chat_at: Option<(i32, i32)>,
    source: NoteSource,
    content: NoteCard,
    layout: NoteCardLayout,
    rect: OverlayRect,
    scale: f32,
    /// Only the heading is shown.
    folded: bool,
    /// The top right corner, once the user has moved or folded the card.
    corner: Option<(i32, i32)>,
    /// Where that corner belongs beside the chat, even when the edge of the screen is in the way.
    belongs: (i32, i32),
    /// The whole text, drawn once. The card shows the part from `scroll` on.
    text: PremulCanvas,
    text_height: u32,
    scroll: i32,
    hovered: Option<NoteCardButton>,
    copied: bool,
    since: Instant,
}

impl Card {
    fn chat(&self) -> HWND {
        HWND(self.note.window as *mut c_void)
    }

    /// Work out size and place again.
    fn arrange(&mut self) {
        let (scale, area) = screen_of(self.note.bubble);
        self.scale = scale;
        self.layout = if self.folded {
            NoteCardLayout::folded(scale)
        } else {
            NoteCardLayout::compute(self.content.kind(), self.text_height, scale)
        };
        let (width, height) = (self.layout.width, self.layout.height);
        if let Some(corner) = self.corner {
            (self.rect.width, self.rect.height) = (width, height);
            self.go_to(corner);
        } else {
            self.rect = place_card(self.note.bubble, area, width, height, scale);
            self.belongs = self.top_right();
        }
    }

    fn top_right(&self) -> (i32, i32) {
        (self.rect.x + self.rect.width as i32, self.rect.y)
    }

    /// Move everything along with the window of the chat.
    fn move_by(&mut self, (dx, dy): (i32, i32)) {
        self.note.bubble.x += dx;
        self.note.bubble.y += dy;
        self.go_to((self.belongs.0 + dx, self.belongs.1 + dy));
        self.corner = self.corner.map(|_| self.belongs);
    }

    /// Go to this top right corner, as far as the screen allows.
    fn go_to(&mut self, corner: (i32, i32)) {
        self.belongs = corner;
        let at = OverlayRect { x: corner.0 - 1, y: corner.1, width: 1, height: 1 };
        self.rect = place_card_at(corner, screen_of(at).1, self.rect.width, self.rect.height);
    }
}

/// The user holds the card with the mouse.
struct Drag {
    /// Where the mouse went down, on the screen.
    from: (i32, i32),
    corner: (i32, i32),
    moved: bool,
}

/// Tells when the window with the chat moves or another one comes to the front, until dropped.
struct ChatHooks([HWINEVENTHOOK; 2]);

impl ChatHooks {
    fn new(chat: HWND) -> Self {
        // SAFETY: `chat_event` has the right signature and runs on this thread, in its message loop.
        // A window that is gone has no thread, which would mean all threads, so it is skipped.
        unsafe {
            let mut process = 0;
            let thread = GetWindowThreadProcessId(chat, Some(&mut process));
            let hook = |event, process, thread| {
                SetWinEventHook(event, event, None, Some(chat_event), process, thread, WINEVENT_OUTOFCONTEXT)
            };
            let moves = if thread == 0 {
                HWINEVENTHOOK::default()
            } else {
                hook(EVENT_OBJECT_LOCATIONCHANGE, process, thread)
            };
            Self([hook(EVENT_SYSTEM_FOREGROUND, 0, 0), moves])
        }
    }
}

impl Drop for ChatHooks {
    fn drop(&mut self) {
        for hook in self.0 {
            if !hook.is_invalid() {
                // SAFETY: set on this thread and not removed before.
                let _ = unsafe { UnhookWinEvent(hook) };
            }
        }
    }
}

unsafe extern "system" fn chat_event(
    _: HWINEVENTHOOK,
    event: u32,
    window: HWND,
    object: i32,
    _: i32,
    _: u32,
    _: u32,
) {
    if object == OBJID_WINDOW.0 {
        with_state(|s| {
            let is_chat = s.card.as_ref().is_some_and(|c| c.chat() == window);
            if event == EVENT_SYSTEM_FOREGROUND || is_chat {
                s.follow_chat();
            }
        });
    }
}

struct State {
    rx: mpsc::Receiver<NoteCmd>,
    on_action: NoteActionCallback,
    instance: HINSTANCE,
    dark: bool,
    badges: Vec<Badge>,
    card_hwnd: HWND,
    card: Option<Card>,
    /// The tab with the chat is in front in its window.
    card_in_front: bool,
    card_visible: bool,
    drag: Option<Drag>,
    chat_hooks: Option<ChatHooks>,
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
        let flags = SWP_NOACTIVATE | SWP_NOMOVE | SWP_NOSIZE;
        let _ = SetWindowPos(hwnd, Some(HWND_TOPMOST), 0, 0, 0, 0, flags);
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
    fn use_fonts(&mut self, scale: f32, title_name: &'static str, text_name: &'static str) {
        let f = &self.fonts;
        if f.scale != scale || f.title_name != title_name || f.text_name != text_name {
            self.fonts = Fonts::new(scale, title_name, text_name);
        }
    }

    fn use_scale(&mut self, scale: f32) {
        self.use_fonts(scale, self.fonts.title_name, self.fonts.text_name);
    }

    fn set_spots(&mut self, mut spots: Vec<NoteSpot>) {
        spots.truncate(MAX_BADGES);
        // Keep the windows of notes that are still there, so nothing flickers.
        let mut old = std::mem::take(&mut self.badges);
        for spot in spots {
            let (scale, _) = screen_of(spot.bubble);
            let place = place_badge(spot.bubble, spot.row, &spot.others, spot.own_buttons, scale);
            let badge = match old.iter().position(|b| b.id == spot.id) {
                Some(i) => {
                    let mut badge = old.swap_remove(i);
                    let same = badge.place == place && badge.scale == scale && badge.done == spot.done;
                    // While the mouse is on it, only a moving message may move the button.
                    let hold = badge.hovered && badge.bubble == spot.bubble;
                    badge.bubble = spot.bubble;
                    badge.done = spot.done;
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
                        done: spot.done,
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
        paint_badge(
            &mut self.canvas,
            &mut self.text_mask,
            self.fonts.label,
            &theme,
            (rect.width, rect.height, badge.scale),
            BadgeLook { hovered: badge.hovered, grows_left: badge.place.grows_left, done: badge.done },
        );
        badge.dib.present(badge.hwnd, rect, &self.canvas.pixels, 255);
    }

    fn show_card(&mut self, note: NotePlace, source: NoteSource, content: NoteCard) {
        let (scale, _) = screen_of(note.bubble);
        let body = content.body();
        let title_font = windows_font_for(&content.title(&source, 0));
        self.use_fonts(scale, title_font, windows_font_for(body));
        let theme = UnderbarTheme::for_theme(self.dark);
        let width = NoteCardLayout::text_width(scale);
        let direction = if reads_right_to_left(body) { DT_RIGHT | DT_RTLREADING } else { DT_LEFT };
        let flags = DT_WORDBREAK | DT_NOPREFIX | direction;
        let height = self.text_mask.text_height(body, width, self.fonts.text, flags);
        let mut text = PremulCanvas::new(width, height.max(1));
        self.text_mask.draw_text_smooth(
            &mut text,
            body,
            LocalRect::new(0, 0, width, height),
            self.fonts.text,
            theme.text_primary,
            flags,
        );
        // The card of the same note stays where the user has put it, and as small.
        let old = self.card.take().filter(|old| old.note.id == note.id);
        // Listening and writing belong together, a new note starts from zero.
        let working = |c: &NoteCard| c.kind() == NoteCardKind::Working;
        let since = match &old {
            Some(old) if working(&old.content) && working(&content) => old.since,
            _ => Instant::now(),
        };
        if old.as_ref().is_none_or(|old| old.note.window != note.window) {
            self.card_in_front = true;
            self.chat_hooks = Some(ChatHooks::new(HWND(note.window as *mut c_void)));
        }
        let (folded, corner, chat_at) =
            old.map_or((false, None, None), |old| (old.folded, old.corner, old.chat_at));
        let animated = content.kind() == NoteCardKind::Working;
        let mut card = Card {
            chat_at,
            source,
            content,
            layout: NoteCardLayout::folded(scale),
            rect: note.bubble,
            note,
            scale,
            folded,
            corner,
            belongs: (0, 0),
            text,
            text_height: height,
            scroll: 0,
            hovered: None,
            copied: false,
            since,
        };
        card.arrange();
        self.card = Some(card);
        self.draw_card();
        self.follow_chat();
        // SAFETY: the timer belongs to the card window, which lives as long as this thread.
        unsafe {
            let _ = KillTimer(Some(self.card_hwnd), COPIED_TIMER_ID);
            let pause = if animated { FRAME_MS } else { FOLLOW_MS };
            SetTimer(Some(self.card_hwnd), TIMER_ID, pause, None);
        }
    }

    fn hide_card(&mut self) {
        if self.card.take().is_some() {
            self.chat_hooks = None;
            self.card_visible = false;
            // SAFETY: the timer and window belong to this thread.
            unsafe {
                if self.drag.take().is_some() {
                    let _ = ReleaseCapture();
                }
                let _ = KillTimer(Some(self.card_hwnd), TIMER_ID);
                let _ = KillTimer(Some(self.card_hwnd), COPIED_TIMER_ID);
                let _ = ShowWindow(self.card_hwnd, SW_HIDE);
            }
        }
    }

    /// Keep the card with the window of its chat: it goes where that window goes, is hidden with it
    /// and stays right above it, below everything that covers the chat.
    fn follow_chat(&mut self) {
        /// Windows moves a minimized window to -32000, before and after it says that it is one.
        const PARKED: i32 = -30_000;
        let Some(card) = &mut self.card else { return };
        let (chat, own) = (card.chat(), self.card_hwnd);
        // SAFETY: only asks about a window, which can be gone by now.
        let is_there = unsafe { IsWindowVisible(chat).as_bool() && !IsIconic(chat).as_bool() };
        let visible = is_there && self.card_in_front;
        let mut area = RECT::default();
        // SAFETY: the out-pointer is valid for the call.
        if is_there && unsafe { GetWindowRect(chat, &mut area) }.is_ok() && area.left > PARKED {
            let now = (area.left, area.top);
            let before = card.chat_at.replace(now).unwrap_or(now);
            if now != before {
                card.move_by((now.0 - before.0, now.1 - before.1));
                move_window(own, card.rect);
            }
        }
        if visible != self.card_visible {
            self.card_visible = visible;
            // SAFETY: a window of this thread.
            let _ = unsafe { ShowWindow(own, if visible { SW_SHOWNOACTIVATE } else { SW_HIDE }) };
        }
        if !visible {
            return;
        }
        // SAFETY: only asks for the order of windows and changes the one of this thread.
        unsafe {
            let always_on_top =
                |w| GetWindowLongPtrW(w, GWL_EXSTYLE) & WS_EX_TOPMOST.0 as isize != 0;
            let next_above = |w| GetWindow(w, GW_HWNDPREV).ok().filter(|w| !w.is_invalid());
            let after = if GetForegroundWindow() == chat {
                // On top of everything, so that a click on the chat does not cover the card.
                let mut above = next_above(chat);
                for _ in 0..200 {
                    match above {
                        Some(w) if w != own => above = next_above(w),
                        _ => break,
                    }
                }
                if above == Some(own) && always_on_top(own) {
                    return;
                }
                HWND_TOPMOST
            } else {
                match next_above(chat) {
                    Some(w) if w != own => w,
                    _ => return,
                }
            };
            let flags = SWP_NOACTIVATE | SWP_NOMOVE | SWP_NOSIZE;
            let _ = SetWindowPos(own, Some(after), 0, 0, 0, 0, flags);
        }
    }

    fn fold(&mut self) {
        let Some(card) = &mut self.card else { return };
        card.corner = Some(card.top_right());
        card.folded = !card.folded;
        card.hovered = None;
        card.arrange();
        self.draw_card();
    }

    fn start_drag(&mut self, x: i32, y: i32) {
        let Some(card) = &self.card else { return };
        let from = (card.rect.x + x, card.rect.y + y);
        self.drag = Some(Drag { from, corner: card.top_right(), moved: false });
        // SAFETY: a window of this thread, which gets the mouse until the button is released.
        unsafe { SetCapture(self.card_hwnd) };
    }

    /// Returns false when nothing is dragged.
    fn drag_to(&mut self, x: i32, y: i32) -> bool {
        let (Some(card), Some(drag)) = (&mut self.card, &mut self.drag) else { return false };
        let (dx, dy) = (card.rect.x + x - drag.from.0, card.rect.y + y - drag.from.1);
        drag.moved |= dx.abs().max(dy.abs()) as f32 >= DRAG_STARTS_AT * card.scale;
        if drag.moved {
            card.go_to((drag.corner.0 + dx, drag.corner.1 + dy));
            card.belongs = card.top_right();
            card.corner = Some(card.belongs);
            move_window(self.card_hwnd, card.rect);
        }
        true
    }

    fn end_drag(&mut self) {
        let Some(drag) = self.drag.take() else { return };
        // SAFETY: gives back the mouse this thread has.
        let _ = unsafe { ReleaseCapture() };
        // A click on the small card opens it.
        if !drag.moved && self.card.as_ref().is_some_and(|c| c.folded) {
            self.fold();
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
        let icon_x = (layout.title.x - scaled(20, scale)) as f32;
        let icon_y = (layout.title.y + layout.subtitle.bottom()) as f32 / 2.0;
        if working {
            draw_wave(canvas, icon_x, icon_y, 1.3 * scale, time.as_secs_f32(), theme.accent_text);
        } else {
            draw_text_icon(canvas, icon_x, icon_y, 22.0 * scale, theme.accent_text);
        }
        let fonts = &self.fonts;
        for (line, rect, font, color) in [
            (card.content.title(&card.source, time.as_secs()), layout.title, fonts.title, theme.text_primary),
            (card.content.subtitle(&card.source), layout.subtitle, fonts.subtitle, theme.text_muted),
        ] {
            if rect.height > 0 {
                self.text_mask.draw_text_smooth(canvas, &line, rect, font, color, ONE_LINE | DT_LEFT);
            }
        }
        draw_part(canvas, &card.text, layout.text, card.scroll);
        let hidden = card.text.height as i32 - layout.text.height as i32;
        if hidden > 0 && layout.text.height > 0 {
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
        let is_saved = card.content.kind() == NoteCardKind::Saved;
        for &(button, rect) in &layout.buttons {
            let hovered = card.hovered == Some(button);
            if matches!(button, NoteCardButton::Close | NoteCardButton::Fold) {
                if hovered {
                    canvas.fill_rounded_rect(rect, rect.height as f32 / 2.0, theme.hover_bg, None);
                }
                let ink = if hovered { theme.text_primary } else { theme.text_muted };
                let (cx, cy) = (
                    rect.x as f32 + rect.width as f32 / 2.0,
                    rect.y as f32 + rect.height as f32 / 2.0,
                );
                let (half, line) = (4.5 * scale, 1.4 * scale);
                if button == NoteCardButton::Close {
                    canvas.draw_icon_x(cx, cy, half, line, ink);
                } else {
                    // A line folds the card, an arrow opens it again.
                    let dip = if card.folded { 2.4 * scale } else { 0.0 };
                    canvas.stroke_segment(cx - half, cy - dip, cx, cy + dip, line, ink);
                    canvas.stroke_segment(cx, cy + dip, cx + half, cy - dip, line, ink);
                }
                continue;
            }
            let hide_label;
            let label = match button {
                NoteCardButton::Copy if card.copied => "Copied",
                NoteCardButton::Copy => "Copy",
                NoteCardButton::OpenEqho => "Open in Eqho",
                NoteCardButton::Stop => "Stop",
                NoteCardButton::Retry if is_saved => "Transcribe again",
                NoteCardButton::Retry => "Try again",
                NoteCardButton::Report => "Report issue",
                _ => {
                    hide_label = card.source.hide_label();
                    &hide_label
                }
            };
            let quiet = button == NoteCardButton::HideHere || (button == NoteCardButton::Retry && is_saved);
            let (font, side, color) = if quiet {
                // Only text, as it is rarely needed.
                let color = if hovered { theme.text_primary } else { theme.text_muted };
                (fonts.subtitle, LabelSide::Right, color)
            } else {
                canvas.fill_rounded_rect(
                    rect,
                    10.0 * scale,
                    if hovered { theme.chip_hover_bg } else { theme.chip_bg },
                    Some(theme.bar_border),
                );
                (fonts.label, LabelSide::Center, theme.text_primary)
            };
            self.text_mask.draw_label(canvas, label, rect, font, color, side);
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
            if self.drag_to(x, y) {
                return;
            }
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
            let Some(button) = card.layout.hit_test(x, y) else {
                self.start_drag(x, y);
                return None;
            };
            // Only the card changes, so the note it belongs to goes on.
            if button == NoteCardButton::Fold {
                self.fold();
                return None;
            }
            if button == NoteCardButton::Copy {
                card.copied = true;
                self.draw_card();
                // SAFETY: the timer belongs to the card window, which lives as long as this thread.
                unsafe { SetTimer(Some(self.card_hwnd), COPIED_TIMER_ID, COPIED_MS, None) };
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
                NoteCmd::ShowCard { note, source, card } => self.show_card(note, source, card),
                NoteCmd::CardInFront(in_front) => {
                    self.card_in_front = in_front;
                    self.follow_chat();
                }
                NoteCmd::HideCard => self.hide_card(),
                NoteCmd::Dark(dark) if dark != self.dark => {
                    self.dark = dark;
                    let mut badges = std::mem::take(&mut self.badges);
                    for badge in &mut badges {
                        self.draw_badge(badge);
                    }
                    self.badges = badges;
                    // The text is drawn in the old color, so build the card again.
                    let card = self.card.as_ref();
                    let card = card.map(|c| (c.note.clone(), c.source.clone(), c.content.clone()));
                    if let Some((note, source, content)) = card {
                        self.show_card(note, source, content);
                    }
                }
                NoteCmd::Dark(_) => {}
                NoteCmd::Shutdown => return false,
            }
        }
        true
    }
}

fn move_window(hwnd: HWND, to: OverlayRect) {
    // SAFETY: a window of this thread.
    unsafe {
        let flags = SWP_NOACTIVATE | SWP_NOSIZE | SWP_NOZORDER;
        let _ = SetWindowPos(hwnd, None, to.x, to.y, 0, 0, flags);
    }
}

/// How the button beside a voice note looks.
#[derive(Clone, Copy, Default)]
struct BadgeLook {
    hovered: bool,
    /// The message is on the right, so the button opens to the left.
    grows_left: bool,
    /// The text is there already.
    done: bool,
}

/// The button beside a voice note, with its label while the mouse is on it. Its icon is only blue
/// then, so that a chat full of voice notes stays calm. It is grey with a small check when the text
/// is there already, the same as on Android.
fn paint_badge(
    canvas: &mut PremulCanvas,
    mask: &mut LayeredDib,
    font: HFONT,
    theme: &UnderbarTheme,
    (width, size, scale): (u32, u32, f32),
    BadgeLook { hovered, grows_left, done }: BadgeLook,
) {
    let half = size as f32 / 2.0;
    let background = if hovered { theme.popup_bg } else { theme.bar_bg };
    canvas.reset(width, size);
    let all = LocalRect::new(0, 0, width, size);
    canvas.fill_rounded_rect(all, half, background, Some(theme.bar_border));
    // The icon stays next to the message, the label opens away from it.
    let label_width = width - size;
    let icon_x = if grows_left { label_width } else { 0 };
    let ink = match (hovered, done) {
        (true, _) => theme.accent_text,
        (false, true) => theme.text_muted,
        (false, false) => theme.text_primary,
    };
    draw_text_icon(canvas, icon_x as f32 + half, half, 23.0 * scale, ink);
    // With the label open, the label says it.
    if done && !hovered {
        let (x, y) = (icon_x as f32 + half + 12.0 * scale, half + 12.0 * scale);
        // The ring in the color of the button keeps the check apart from the icon.
        canvas.stroke_segment(x, y, x, y, 15.0 * scale, background);
        canvas.stroke_segment(x, y, x, y, 12.0 * scale, theme.done_bg);
        for [x0, y0, x1, y1] in [[-2.6, 0.2, -0.7, 2.1], [-0.7, 2.1, 2.7, -1.8]] {
            canvas.stroke_segment(
                x + x0 * scale,
                y + y0 * scale,
                x + x1 * scale,
                y + y1 * scale,
                1.6 * scale,
                theme.done_fg,
            );
        }
    }
    if hovered {
        // The icon has enough empty room around it already.
        let overlap = scaled(4, scale) as u32;
        let (x, side) = if grows_left {
            (0, LabelSide::Right)
        } else {
            ((size - overlap) as i32, LabelSide::Left)
        };
        let area = LocalRect::new(x, 0, label_width + overlap, size);
        let label = if done { "Show text" } else { "Transcribe" };
        mask.draw_label(canvas, label, area, font, theme.text_primary, side);
    }
}

/// Phosphor's "article-ny-times" in bold (MIT), a large T with lines of text: the same icon as on
/// Android. It only has straight strokes with round ends, so it is sharp in every size.
fn draw_text_icon(canvas: &mut PremulCanvas, cx: f32, cy: f32, size: f32, color: Rgba) {
    const STROKES: [[f32; 4]; 9] = [
        [168.0, 92.0, 232.0, 92.0],
        [168.0, 132.0, 232.0, 132.0],
        [80.0, 172.0, 232.0, 172.0],
        [80.0, 212.0, 232.0, 212.0],
        [32.0, 56.0, 128.0, 56.0],
        [32.0, 56.0, 32.0, 72.0],
        [128.0, 56.0, 128.0, 72.0],
        [80.0, 56.0, 80.0, 132.0],
        [64.0, 132.0, 96.0, 132.0],
    ];
    let unit = size / 256.0;
    // The middle of the drawing, which is not quite the middle of its 256 x 256 box.
    let (mx, my) = (132.0, 134.0);
    for [x0, y0, x1, y1] in STROKES {
        canvas.stroke_segment(
            cx + (x0 - mx) * unit,
            cy + (y0 - my) * unit,
            cx + (x1 - mx) * unit,
            cy + (y1 - my) * unit,
            24.0 * unit,
            color,
        );
    }
}

/// Eqho's sound wave: five moving bars.
fn draw_wave(canvas: &mut PremulCanvas, cx: f32, cy: f32, scale: f32, time: f32, color: Rgba) {
    for i in 0..5 {
        let level = 0.25 + 0.75 * (time * 5.0 + i as f32 * 1.1).sin().abs();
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
                card_in_front: true,
                card_visible: false,
                drag: None,
                chat_hooks: None,
                card_dib: LayeredDib::new(),
                canvas: PremulCanvas::new(1, 1),
                text_mask: LayeredDib::new(),
                fonts: Fonts::new(1.0, DEFAULT_FONT, DEFAULT_FONT),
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
            state.hide_card();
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
            let shape = with_state(|s| {
                let card = s.card.as_ref().filter(|_| hwnd == s.card_hwnd);
                if s.drag.as_ref().is_some_and(|d| d.moved) {
                    IDC_SIZEALL
                } else if card.is_none_or(|c| c.hovered.is_some() || c.folded) {
                    IDC_HAND
                } else {
                    IDC_ARROW
                }
            });
            let shape = shape.unwrap_or(IDC_ARROW);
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
        WM_TIMER if wparam.0 == COPIED_TIMER_ID => {
            // The text is copied, so the card has done its job.
            if let Some(report) = with_state(|s| {
                s.hide_card();
                Arc::clone(&s.on_action)
            }) {
                report(NoteAction::Card(NoteCardButton::Close));
            }
        }
        WM_TIMER => {
            with_state(|s| {
                s.follow_chat();
                let working = |c: &Card| c.content.kind() == NoteCardKind::Working;
                if s.card_visible && s.card.as_ref().is_some_and(working) {
                    s.draw_card();
                }
            });
        }
        WM_LBUTTONDOWN => {
            // Report it after the state is free, as the answer can be the next command.
            let action = with_state(|s| s.click(hwnd, x, y).map(|a| (a, Arc::clone(&s.on_action))));
            if let Some(Some((action, report))) = action {
                report(action);
            }
        }
        WM_LBUTTONUP => {
            with_state(State::end_drag);
        }
        // Something else took the mouse.
        WM_CAPTURECHANGED => {
            with_state(|s| s.drag = None);
        }
        // SAFETY: everything else gets the default handling.
        _ => return unsafe { DefWindowProcW(hwnd, msg, wparam, lparam) },
    }
    LRESULT(0)
}

impl LayeredDib {
    /// How high `text` gets when [`draw_text_smooth`](Self::draw_text_smooth) breaks it into lines
    /// of `width`.
    fn text_height(&mut self, text: &str, width: u32, font: HFONT, flags: DRAW_TEXT_FORMAT) -> u32 {
        if text.is_empty() {
            return 0;
        }
        let mut rect = RECT { left: 0, top: 0, right: width as i32 * TEXT_DETAIL, bottom: 0 };
        self.measure(text, &mut rect, font, flags);
        (rect.bottom + TEXT_DETAIL - 1) as u32 / TEXT_DETAIL as u32
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::note_layout::{BADGE_OPEN_WIDTH, BADGE_SIZE};

    /// The box around everything in this color between the columns `from` and `to`.
    fn drawn(canvas: &PremulCanvas, from: u32, to: u32, color: impl Fn(&[u8]) -> bool) -> [u32; 4] {
        let mut found = [u32::MAX, u32::MAX, 0, 0];
        for y in 0..canvas.height {
            for x in from..to {
                let i = ((y * canvas.width + x) * 4) as usize;
                if color(&canvas.pixels[i..i + 4]) {
                    let [l, t, r, b] = found;
                    found = [l.min(x), t.min(y), r.max(x + 1), b.max(y + 1)];
                }
            }
        }
        found
    }

    #[test]
    fn the_label_stands_close_to_the_icon_and_in_the_middle() {
        let dump = std::env::var_os("EQHO_DUMP_SCREENSHOTS").map(std::path::PathBuf::from);
        let looks = [(1.0, true, true), (1.0, false, false), (1.25, true, false), (1.5, true, true), (2.0, false, true)];
        for (scale, grows_left, dark, done) in
            looks.into_iter().flat_map(|(s, left, dark)| [(s, left, dark, false), (s, left, dark, true)])
        {
            let theme = UnderbarTheme::for_theme(dark);
            let size = scaled(BADGE_SIZE as i32, scale) as u32;
            let width = scaled(BADGE_OPEN_WIDTH as i32, scale) as u32;
            let look = BadgeLook { hovered: true, grows_left, done };
            let fonts = Fonts::new(scale, DEFAULT_FONT, DEFAULT_FONT);
            let mut mask = LayeredDib::new();
            let mut canvas = PremulCanvas::new(width, size);
            paint_badge(&mut canvas, &mut mask, fonts.label, &theme, (width, size, scale), look);
            if let Some(dir) = &dump {
                let name = format!("badge-{scale}-{}-{}.raw", if dark { "dark" } else { "light" }, width);
                let _ = std::fs::write(dir.join(name), &canvas.pixels);
            }
            // Under the mouse the icon is blue, the label has the text color. Pixels are blue, green,
            // red, alpha.
            let blue = |p: &[u8]| i32::from(p[0]) - i32::from(p[2]) > 90;
            let ink = |p: &[u8]| if dark { p.iter().all(|&v| v > 150) } else { p[3] > 200 && p[..3].iter().all(|&v| v < 110) };
            let mut resting = PremulCanvas::new(size, size);
            paint_badge(&mut resting, &mut mask, fonts.label, &theme, (size, size, scale), BadgeLook { hovered: false, ..look });
            if let Some(dir) = &dump {
                let state = if done { "-done" } else { "" };
                let name = format!("badge-{scale}-{}-{}{state}.raw", if dark { "dark" } else { "light" }, size);
                let _ = std::fs::write(dir.join(name), &resting.pixels);
            }
            let mark = drawn(&resting, 0, size, blue);
            let resting_icon = if done {
                // The check sits in the bottom right corner and stays inside the button.
                let middle = (scale * 32.0) as u32;
                assert!(mark[0] > size / 2 && mark[1] > size / 2 && mark[2] <= size && mark[3] <= size, "{mark:?}");
                assert!((mark[0]..mark[2]).contains(&middle) && mark[2] - mark[0] >= (11.0 * scale) as u32, "{mark:?}");
                let strong = |p: &[u8]| if dark { p.iter().all(|&v| v > 200) } else { p[3] > 200 && p[..3].iter().all(|&v| v < 60) };
                assert_eq!(drawn(&resting, 0, size / 2, strong)[2], 0, "the icon is grey");
                drawn(&canvas, 0, width, blue)
            } else {
                assert_eq!(mark[2], 0, "blue without the mouse at {scale}");
                drawn(&resting, 0, size, ink)
            };
            let edge = scaled(4, scale) as u32;
            let icon = drawn(&canvas, 0, width, blue);
            let (from, to) = if grows_left { (edge, icon[0]) } else { (icon[2], width - edge) };
            let label = drawn(&canvas, from, to, ink);
            let gap = if grows_left { icon[0] - label[2] } else { label[0] - icon[2] } as f32 / scale;
            let outside = if grows_left { label[0] } else { width - label[2] } as f32 / scale;
            println!("scale {scale}, done {done}: icon {icon:?}, label {label:?}, gap {gap}, outside {outside}");
            assert!((4.0..=7.5).contains(&gap), "gap to the icon {gap}");
            assert!((11.0..=17.0).contains(&outside), "room outside {outside}");
            for drawn in [icon, label, resting_icon] {
                let off = (drawn[1] + drawn[3]) as f32 / 2.0 - size as f32 / 2.0;
                assert!(off.abs() <= scale, "{off} pixels off the middle at {scale}");
            }
        }
    }
}
