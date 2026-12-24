//! Finds voice notes in the windows of other apps through UI Automation, the interface Windows
//! offers to screen readers.
//!
//! Only the names and positions of buttons and sliders are read, never the messages around them.

use std::cell::Cell;
use std::time::{Duration, Instant};

use eqho_platform::{FocusTracker, WindowHandle};
use windows::Win32::Foundation::{HWND, POINT, RECT};
use windows::Win32::System::Com::{CLSCTX_INPROC_SERVER, CoCreateInstance};
use windows::Win32::System::Variant::VARIANT;
use windows::Win32::UI::Accessibility::{
    CUIAutomation, IUIAutomation, IUIAutomationCacheRequest, IUIAutomationCondition,
    IUIAutomationElement, IUIAutomationInvokePattern, IUIAutomationTreeWalker,
    TreeScope_Descendants, UIA_BoundingRectanglePropertyId, UIA_ButtonControlTypeId,
    UIA_CONTROLTYPE_ID, UIA_ControlTypePropertyId,
    UIA_InvokePatternId, UIA_IsOffscreenPropertyId, UIA_NamePropertyId,
    UIA_NativeWindowHandlePropertyId, UIA_SliderControlTypeId,
};

use crate::com::ComGuard;
use crate::focus::WinFocusTracker;
use crate::voice_labels::{Label, is_beside, is_sound_bar, label, message_around};

/// A voice note that is visible in another app. All positions are screen pixels.
#[derive(Debug, Clone)]
pub struct VoiceNote {
    /// Stays the same while the note stays on the screen.
    pub id: u64,
    pub play_button: RECT,
    /// The message around the play button.
    pub bubble: RECT,
    /// The line of the chat the message can use.
    pub row: RECT,
    /// The part of the window that shows messages.
    pub view: RECT,
    /// The app's own buttons beside the message.
    pub others: Vec<RECT>,
    /// The name of the play button while nothing plays.
    name: String,
    /// The window it was found in.
    window: WindowHandle,
    element: IUIAutomationElement,
}

/// What a voice note does when looked at again.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum NoteState {
    /// It can be played.
    Idle,
    /// Its button does something else now, usually "Pause".
    Playing,
    /// The app has removed it, for example because another chat is open.
    Gone,
}

impl VoiceNote {
    /// Press the play button without moving the mouse or changing the active window. While the
    /// note plays, the same button pauses it.
    pub fn press(&self) -> windows::core::Result<()> {
        let front = WinFocusTracker.get_foreground_window();
        // SAFETY: `element` is a valid UI Automation element. If its app has removed it by now,
        // the calls return an error.
        unsafe {
            self.element
                .GetCurrentPatternAs::<IUIAutomationInvokePattern>(UIA_InvokePatternId)?
                .Invoke()?;
        }
        self.keep_in_front(front);
        Ok(())
    }

    /// Browsers come to the front when one of their buttons is pressed, even when the user works
    /// in another app by now. Bring that app back, or the next keys would go into the chat.
    fn keep_in_front(&self, front: WindowHandle) {
        if !front.is_valid() || front == self.window {
            return;
        }
        let end = Instant::now() + Duration::from_millis(500);
        while Instant::now() < end {
            let now = WinFocusTracker.get_foreground_window();
            // Only the chat is sent back, the user can go anywhere else.
            if now == self.window {
                WinFocusTracker.restore_foreground_window(front);
            }
            std::thread::sleep(Duration::from_millis(5));
        }
    }

    /// The process that shows the note and starts the processes that play it.
    #[must_use]
    pub fn process_id(&self) -> Option<u32> {
        // SAFETY: as in `press`.
        let id = unsafe { self.element.CurrentProcessId() }.ok()?;
        u32::try_from(id).ok().filter(|&id| id != 0)
    }

    /// Whether the play button can be seen, and not only a part of the message.
    #[must_use]
    pub fn is_in_view(&self) -> bool {
        let (b, v) = (self.play_button, self.view);
        b.left >= v.left && b.right <= v.right && b.top >= v.top && b.bottom <= v.bottom
    }

    fn move_by(&mut self, dx: i32, dy: i32) {
        for r in [&mut self.play_button, &mut self.bubble, &mut self.row]
            .into_iter()
            .chain(&mut self.others)
        {
            r.left += dx;
            r.right += dx;
            r.top += dy;
            r.bottom += dy;
        }
    }
}

/// Looks for voice notes. Use it on the thread that created it.
#[derive(Debug)]
pub struct VoiceNoteFinder {
    automation: IUIAutomation,
    controls: IUIAutomationCondition,
    /// Asks for name and position along with the search, instead of once per button.
    details: IUIAutomationCacheRequest,
    parents: IUIAutomationTreeWalker,
    last_id: Cell<u64>,
    _com: ComGuard,
}

impl VoiceNoteFinder {
    pub fn new() -> windows::core::Result<Self> {
        let com = ComGuard::init()?;
        // SAFETY: COM is initialized on this thread and stays so as long as `_com` lives, which is
        // dropped last.
        unsafe {
            let automation: IUIAutomation =
                CoCreateInstance(&CUIAutomation, None, CLSCTX_INPROC_SERVER)?;
            let of_type = |id: UIA_CONTROLTYPE_ID| {
                automation.CreatePropertyCondition(UIA_ControlTypePropertyId, &VARIANT::from(id.0))
            };
            let controls = automation.CreateOrCondition(
                &of_type(UIA_ButtonControlTypeId)?,
                &of_type(UIA_SliderControlTypeId)?,
            )?;
            let details = automation.CreateCacheRequest()?;
            for property in [
                UIA_ControlTypePropertyId,
                UIA_NamePropertyId,
                UIA_BoundingRectanglePropertyId,
                UIA_IsOffscreenPropertyId,
                UIA_NativeWindowHandlePropertyId,
            ] {
                details.AddProperty(property)?;
            }
            let parents = automation.RawViewWalker()?;
            Ok(Self { automation, controls, details, parents, last_id: Cell::new(0), _com: com })
        }
    }

    /// The voice notes visible in `window`, in the order the app lists them. `known` are the notes
    /// from the last search: the ones that are still there are taken over without looking for
    /// their message again.
    ///
    /// In a browser, "Play audio" can be on any page. There it only counts where a button for
    /// voice messages shows that the page is a chat.
    ///
    /// Browsers only start to describe their pages after the first question, so the first search
    /// in a window can come back empty.
    pub fn find(
        &self,
        window: HWND,
        known: Vec<VoiceNote>,
        in_browser: bool,
    ) -> windows::core::Result<Vec<VoiceNote>> {
        let mut rects = Vec::new();
        let mut bars = Vec::new();
        let mut candidates = Vec::new();
        let mut is_chat = !in_browser;
        // SAFETY: all interfaces were created on this thread, and an invalid `window` is an error.
        unsafe {
            let root = self.automation.ElementFromHandle(window)?;
            let found =
                root.FindAllBuildCache(TreeScope_Descendants, &self.controls, &self.details)?;
            for i in 0..found.Length()? {
                let element = found.GetElement(i)?;
                let Ok(rect) = element.CachedBoundingRectangle() else { continue };
                if rect.right <= rect.left
                    || rect.bottom <= rect.top
                    || element.CachedIsOffscreen().is_ok_and(|off| off.as_bool())
                {
                    continue;
                }
                let name = element.CachedName().map(|n| n.to_string()).unwrap_or_default();
                if element.CachedControlType().is_ok_and(|t| t == UIA_SliderControlTypeId) {
                    if is_sound_bar(&name) {
                        bars.push(to_box(rect));
                    }
                    continue;
                }
                let label = label(&name);
                if matches!(label, Label::Voice | Label::Other) {
                    is_chat |= label == Label::Voice;
                    rects.push(rect);
                    continue;
                }
                let before = known.iter().find(|k| {
                    self.automation
                        .CompareElements(&k.element, &element)
                        .is_ok_and(|same| same.as_bool())
                });
                // The button for voice messages can turn into "Send" while the user types.
                is_chat |= before.is_some();
                candidates.push((label, name, element, rect, before));
            }
        }
        let mut notes = Vec::new();
        for (label, name, element, rect, before) in candidates {
            let is_note = match label {
                Label::PlayVoice => true,
                Label::PlayAudio => is_chat,
                _ => is_chat && bars.iter().any(|&bar| is_beside(to_box(rect), bar)),
            };
            if !is_note {
                rects.push(rect);
                continue;
            }
            notes.push(match before {
                Some(k) => {
                    let mut note = k.clone();
                    note.move_by(rect.left - k.play_button.left, rect.top - k.play_button.top);
                    note.name = name;
                    note
                }
                None => self.around(window, element, rect, name),
            });
        }
        for note in &mut notes {
            let (b, row) = (note.bubble, note.row);
            note.others = rects
                .iter()
                .filter(|r| r.top < b.bottom && r.bottom > b.top)
                .filter(|r| r.left >= row.left && r.right <= row.right)
                .filter(|r| r.right <= b.left || r.left >= b.right)
                .copied()
                .collect();
        }
        Ok(notes)
    }

    /// Work out which message a play button belongs to from the boxes around it.
    fn around(
        &self,
        window: HWND,
        element: IUIAutomationElement,
        play_button: RECT,
        name: String,
    ) -> VoiceNote {
        let mut boxes = Vec::new();
        let mut current = element.clone();
        // SAFETY: walks up from a valid element on the thread that created the interfaces.
        unsafe {
            while boxes.len() < 40
                && let Ok(parent) = self.parents.GetParentElementBuildCache(&current, &self.details)
            {
                // Some boxes have no size of their own.
                boxes.extend(
                    parent
                        .CachedBoundingRectangle()
                        .ok()
                        .filter(|r| r.right > r.left && r.bottom > r.top),
                );
                // Above the window is the desktop, which is only as large as the main screen. It
                // would cut off everything on the other screens.
                if parent.CachedNativeWindowHandle().is_ok_and(|handle| handle == window) {
                    break;
                }
                current = parent;
            }
        }
        let sizes: Vec<[i32; 4]> = boxes.into_iter().map(to_box).collect();
        let [bubble, row, view] = message_around(to_box(play_button), &sizes)
            .map(|[left, top, right, bottom]| RECT { left, top, right, bottom });
        self.last_id.set(self.last_id.get() + 1);
        VoiceNote {
            id: self.last_id.get(),
            play_button,
            bubble,
            row,
            view,
            others: Vec::new(),
            name,
            window: WindowHandle(window.0 as usize),
            element,
        }
    }

    /// Whether something else is on top of the play button, such as a picture opened in the chat.
    #[must_use]
    pub fn is_covered(&self, note: &VoiceNote) -> bool {
        let b = note.play_button;
        let middle = POINT { x: i32::midpoint(b.left, b.right), y: i32::midpoint(b.top, b.bottom) };
        // SAFETY: valid elements on the thread that created the interfaces.
        unsafe {
            let Ok(mut top) = self.automation.ElementFromPoint(middle) else { return false };
            // The top element can be the icon inside the button.
            for _ in 0..4 {
                if self
                    .automation
                    .CompareElements(&top, &note.element)
                    .is_ok_and(|same| same.as_bool())
                {
                    return false;
                }
                let Ok(parent) = self.parents.GetParentElement(&top) else { break };
                top = parent;
            }
        }
        true
    }

    /// Look at one note again, which is much cheaper than a search. Moves it when it was scrolled.
    pub fn refresh(&self, note: &mut VoiceNote) -> NoteState {
        // SAFETY: a valid element on the thread that created the interfaces.
        unsafe {
            let Ok(now) = note.element.BuildUpdatedCache(&self.details) else {
                return NoteState::Gone;
            };
            let Ok(rect) = now.CachedBoundingRectangle() else { return NoteState::Gone };
            if rect.right <= rect.left || rect.bottom <= rect.top {
                return NoteState::Gone;
            }
            note.move_by(rect.left - note.play_button.left, rect.top - note.play_button.top);
            let name = now.CachedName().map(|n| n.to_string()).unwrap_or_default();
            if name == note.name { NoteState::Idle } else { NoteState::Playing }
        }
    }
}

fn to_box(r: RECT) -> [i32; 4] {
    [r.left, r.top, r.right, r.bottom]
}
