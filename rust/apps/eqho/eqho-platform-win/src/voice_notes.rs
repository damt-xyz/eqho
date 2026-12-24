//! Finds voice notes in the windows of other apps through UI Automation, the interface Windows
//! offers to screen readers.
//!
//! Only the names and positions of buttons are read, never the messages around them.

use windows::Win32::Foundation::{HWND, RECT};
use windows::Win32::System::Com::{CLSCTX_INPROC_SERVER, CoCreateInstance};
use windows::Win32::System::Variant::VARIANT;
use windows::Win32::UI::Accessibility::{
    CUIAutomation, IUIAutomation, IUIAutomationCacheRequest, IUIAutomationCondition,
    IUIAutomationElement, IUIAutomationInvokePattern, TreeScope_Descendants,
    UIA_BoundingRectanglePropertyId, UIA_ButtonControlTypeId, UIA_ControlTypePropertyId,
    UIA_InvokePatternId, UIA_IsOffscreenPropertyId, UIA_NamePropertyId,
};

use crate::com::ComGuard;
use crate::voice_labels::is_play_voice_note;

/// A voice note that is visible in another app right now.
#[derive(Debug, Clone)]
pub struct VoiceNote {
    /// Position of its play button in screen pixels.
    pub play_button: RECT,
    element: IUIAutomationElement,
}

impl VoiceNote {
    /// Press the play button without moving the mouse or changing the active window.
    pub fn play(&self) -> windows::core::Result<()> {
        // SAFETY: `element` is a valid UI Automation element. If its app has removed it by now,
        // the calls return an error.
        unsafe {
            self.element
                .GetCurrentPatternAs::<IUIAutomationInvokePattern>(UIA_InvokePatternId)?
                .Invoke()
        }
    }
}

/// Looks for voice notes. Use it on the thread that created it.
#[derive(Debug)]
pub struct VoiceNoteFinder {
    automation: IUIAutomation,
    buttons: IUIAutomationCondition,
    /// Asks for name and position along with the search, instead of once per button.
    details: IUIAutomationCacheRequest,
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
            let buttons = automation.CreatePropertyCondition(
                UIA_ControlTypePropertyId,
                &VARIANT::from(UIA_ButtonControlTypeId.0),
            )?;
            let details = automation.CreateCacheRequest()?;
            for property in [
                UIA_NamePropertyId,
                UIA_BoundingRectanglePropertyId,
                UIA_IsOffscreenPropertyId,
            ] {
                details.AddProperty(property)?;
            }
            Ok(Self { automation, buttons, details, _com: com })
        }
    }

    /// The voice notes visible in `window`, from top to bottom as the app lists them.
    ///
    /// Browsers only start to describe their pages after the first question, so the first search
    /// in a window can come back empty.
    pub fn find(&self, window: HWND) -> windows::core::Result<Vec<VoiceNote>> {
        let mut notes = Vec::new();
        // SAFETY: all interfaces were created on this thread, and an invalid `window` is an error.
        unsafe {
            let root = self.automation.ElementFromHandle(window)?;
            let found =
                root.FindAllBuildCache(TreeScope_Descendants, &self.buttons, &self.details)?;
            for i in 0..found.Length()? {
                let element = found.GetElement(i)?;
                let name = element.CachedName().map(|n| n.to_string()).unwrap_or_default();
                if !is_play_voice_note(&name)
                    || element.CachedIsOffscreen().is_ok_and(|off| off.as_bool())
                {
                    continue;
                }
                let play_button = element.CachedBoundingRectangle()?;
                if play_button.right > play_button.left && play_button.bottom > play_button.top {
                    notes.push(VoiceNote { play_button, element });
                }
            }
        }
        Ok(notes)
    }
}
