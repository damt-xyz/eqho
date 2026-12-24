//! Files dropped on the Eqho window under Wayland.
//!
//! winit reports file drops on Windows, macOS and X11, but not on Wayland. This module listens on
//! the app's own Wayland connection with a separate event queue, the same way the clipboard does.
//!
//! GNOME sends a drop to only one listener per app, and the clipboard has one too. Which of them is
//! first in line flips each time the window gains or loses the keyboard. So this module signs up
//! again after each change, which always puts it first.
//!
//! The previous sign-up must not simply be closed. If the clipboard changes at that moment, the
//! desktop still announces it there, and an announcement nobody can take breaks the connection of
//! the whole app. So it stays open until the desktop has confirmed the end of it.

use std::collections::VecDeque;
use std::ffi::c_void;
use std::io::Read;
use std::path::PathBuf;
use std::ptr::NonNull;
use std::time::{Duration, Instant};

use smithay_client_toolkit as sctk;

use sctk::data_device_manager::data_device::{DataDevice, DataDeviceHandler};
use sctk::data_device_manager::data_offer::{DataOfferHandler, DragOffer};
use sctk::data_device_manager::data_source::DataSourceHandler;
use sctk::data_device_manager::{DataDeviceManagerState, WritePipe};
use sctk::reexports::calloop;
use sctk::reexports::calloop_wayland_source::WaylandSource;
use sctk::reexports::client::backend::Backend;
use sctk::reexports::client::globals::registry_queue_init;
use sctk::reexports::client::protocol::wl_callback::{self, WlCallback};
use sctk::reexports::client::protocol::wl_data_device::WlDataDevice;
use sctk::reexports::client::protocol::wl_data_device_manager::DndAction;
use sctk::reexports::client::protocol::wl_data_source::WlDataSource;
use sctk::reexports::client::protocol::wl_keyboard::{self, WlKeyboard};
use sctk::reexports::client::protocol::wl_seat::WlSeat;
use sctk::reexports::client::protocol::wl_surface::WlSurface;
use sctk::reexports::client::{Connection, Dispatch, Proxy, QueueHandle};
use sctk::registry::{ProvidesRegistryState, RegistryState};
use sctk::seat::{Capability, SeatHandler, SeatState};
use wayland_sys::client::wayland_client_handle;

const URI_LIST: &str = "text/uri-list";
/// A list of file names is short. Anything larger is not a normal drop.
const MAX_LIST_BYTES: u64 = 1024 * 1024;
/// Number of the `release` request in the `wl_data_device` protocol, and the version that added it.
const RELEASE: u32 = 2;
const RELEASE_SINCE: u32 = 2;
/// How long quitting may wait for the desktop to confirm.
const CLOSE_TIME_LIMIT: Duration = Duration::from_millis(300);

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum DropEvent {
    /// Files are held over the window.
    Hover,
    /// The files left the window, or the drop was cancelled.
    Leave,
    Dropped(Vec<PathBuf>),
}

/// Listens for drops until it is dropped itself. That must happen before the app's Wayland
/// connection closes, because the background thread uses the same connection.
#[derive(Debug)]
pub struct FileDropListener {
    stop: calloop::channel::Sender<()>,
    thread: Option<std::thread::JoinHandle<()>>,
}

impl FileDropListener {
    /// Listen for file drops on every window of this app. `on_event` runs on a background thread.
    ///
    /// # Safety
    ///
    /// `display` must be the app's `wl_display` and stay valid until the listener is dropped.
    pub unsafe fn start(
        display: NonNull<c_void>,
        on_event: impl Fn(DropEvent) + Send + 'static,
    ) -> Option<Self> {
        // SAFETY: the caller guarantees a valid display that outlives this connection.
        let backend = unsafe { Backend::from_foreign_display(display.as_ptr().cast()) };
        let connection = Connection::from_backend(backend);
        let (stop, stopped) = calloop::channel::channel();
        let thread = std::thread::Builder::new()
            .name("eqho-file-drop".into())
            .spawn(move || run(connection, stopped, Box::new(on_event)))
            .ok()?;
        Some(Self {
            stop,
            thread: Some(thread),
        })
    }
}

impl Drop for FileDropListener {
    fn drop(&mut self) {
        let _ = self.stop.send(());
        if let Some(thread) = self.thread.take() {
            let _ = thread.join();
        }
    }
}

/// Handle drop events until a message arrives on `stopped`. Desktops without drops end it early.
fn run(
    connection: Connection,
    stopped: calloop::channel::Channel<()>,
    on_event: Box<dyn Fn(DropEvent) + Send>,
) {
    let Ok((globals, queue)) = registry_queue_init::<Listener>(&connection) else {
        return;
    };
    let qh = queue.handle();
    let Ok(manager) = DataDeviceManagerState::bind(&globals, &qh) else {
        return;
    };
    let mut listener = Listener {
        registry: RegistryState::new(&globals),
        seats: SeatState::new(&globals, &qh),
        manager,
        devices: Vec::new(),
        closing: VecDeque::new(),
        keyboards: Vec::new(),
        hovering: false,
        stopped: false,
        on_event,
    };
    for seat in listener.seats.seats().collect::<Vec<_>>() {
        listener.watch_seat(&connection, &qh, &seat);
    }
    let Ok(mut events) = calloop::EventLoop::<Listener>::try_new() else {
        return;
    };
    let handle = events.handle();
    let stop_added = handle.insert_source(stopped, |_, (), l: &mut Listener| l.stopped = true);
    if stop_added.is_err() || WaylandSource::new(connection.clone(), queue).insert(handle).is_err() {
        return;
    }
    while !listener.stopped && events.dispatch(None, &mut listener).is_ok() {}

    listener.close_devices(&connection, &qh, |_| true);
    let end = Instant::now() + CLOSE_TIME_LIMIT;
    while !listener.closing.is_empty() {
        let left = end.saturating_duration_since(Instant::now());
        if left.is_zero() || events.dispatch(left, &mut listener).is_err() {
            break;
        }
    }
    // Without an answer they stay as they are until the connection ends.
    listener.closing.drain(..).for_each(std::mem::forget);
}

struct Listener {
    registry: RegistryState,
    seats: SeatState,
    manager: DataDeviceManagerState,
    devices: Vec<(WlSeat, DataDevice)>,
    /// Released, but the desktop has not confirmed it yet. Oldest first.
    closing: VecDeque<DataDevice>,
    /// Only used to notice when the window gains or loses the keyboard. Keys are never read.
    keyboards: Vec<(WlSeat, WlKeyboard)>,
    /// Whether files (not text or pictures) are over the window right now.
    hovering: bool,
    stopped: bool,
    on_event: Box<dyn Fn(DropEvent) + Send>,
}

impl Listener {
    /// Sign up for drops on this seat, first in line.
    fn watch_seat(&mut self, connection: &Connection, qh: &QueueHandle<Self>, seat: &WlSeat) {
        self.close_devices(connection, qh, |s| s == seat);
        if self.devices.iter().any(|(s, _)| s == seat) {
            return;
        }
        let device = self.manager.get_data_device(qh, seat);
        self.devices.push((seat.clone(), device));
    }

    /// Tell the desktop that these are no longer needed, and keep them until it has answered.
    fn close_devices(
        &mut self,
        connection: &Connection,
        qh: &QueueHandle<Self>,
        which: impl Fn(&WlSeat) -> bool,
    ) {
        let can_close = |(seat, device): &mut (WlSeat, DataDevice)| {
            which(seat) && device.inner().version() >= RELEASE_SINCE
        };
        for (_, device) in self.devices.extract_if(.., can_close) {
            // `release()` would send the same request, but forget the object at once.
            // SAFETY: the object is alive, because only `DataDevice` and `closed` end it, and this
            // is the only place that releases it. The request has no arguments.
            unsafe {
                wayland_sys::ffi_dispatch!(
                    wayland_client_handle(),
                    wl_proxy_marshal_array,
                    device.inner().id().as_ptr().cast(),
                    RELEASE,
                    std::ptr::null_mut()
                );
            }
            connection.display().sync(qh, Closing);
            self.closing.push_back(device);
        }
    }

    /// The desktop has confirmed the oldest release, so nothing more can arrive for it.
    fn closed(&mut self, connection: &Connection) {
        let Some(device) = self.closing.pop_front() else {
            return;
        };
        if let Some(offer) = device.data().selection_offer() {
            offer.inner().destroy();
        }
        if let Some(offer) = device.data().drag_offer() {
            offer.destroy();
        }
        // After this, dropping `device` sends nothing.
        let _ = connection.backend().destroy_object(&device.inner().id());
    }

    fn forget_keyboard(&mut self, seat: &WlSeat) {
        self.keyboards.retain(|(s, keyboard)| {
            if s == seat && keyboard.version() >= 3 {
                keyboard.release();
            }
            s != seat
        });
    }

    /// The drag that is over the window, if it carries files.
    fn file_offer(&self, device: &WlDataDevice) -> Option<DragOffer> {
        self.devices
            .iter()
            .find(|(_, d)| d.inner() == device)
            .and_then(|(_, d)| d.data().drag_offer())
            .filter(|o| o.with_mime_types(|types| types.iter().any(|t| t == URI_LIST)))
    }
}

impl DataDeviceHandler for Listener {
    fn enter(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        device: &WlDataDevice,
        _: f64,
        _: f64,
        _: &WlSurface,
    ) {
        if let Some(offer) = self.file_offer(device) {
            offer.accept_mime_type(offer.serial, Some(URI_LIST.to_owned()));
            offer.set_actions(DndAction::Copy, DndAction::Copy);
            self.hovering = true;
            (self.on_event)(DropEvent::Hover);
        }
    }

    fn leave(&mut self, _: &Connection, _: &QueueHandle<Self>, _: &WlDataDevice) {
        if std::mem::take(&mut self.hovering) {
            (self.on_event)(DropEvent::Leave);
        }
    }

    fn motion(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &WlDataDevice,
        _: f64,
        _: f64,
    ) {
    }

    fn selection(&mut self, _: &Connection, _: &QueueHandle<Self>, _: &WlDataDevice) {}

    fn drop_performed(
        &mut self,
        connection: &Connection,
        _: &QueueHandle<Self>,
        device: &WlDataDevice,
    ) {
        self.hovering = false;
        let mut files = Vec::new();
        if let Some(offer) = self.file_offer(device) {
            if let Ok(pipe) = offer.receive(URI_LIST.to_owned()) {
                // The other app only sends the list after it got the request.
                let _ = connection.flush();
                files = parse_uri_list(&read_list(pipe));
            }
            offer.finish();
            offer.destroy();
            let _ = connection.flush();
        }
        (self.on_event)(DropEvent::Dropped(files));
    }
}

/// Read the list on a helper thread, so an app that never answers cannot block later drops.
fn read_list(pipe: impl Read + Send + 'static) -> String {
    let (tx, rx) = std::sync::mpsc::channel();
    let _ = std::thread::Builder::new()
        .name("eqho-file-drop-read".into())
        .spawn(move || {
            let mut bytes = Vec::new();
            let _ = pipe.take(MAX_LIST_BYTES).read_to_end(&mut bytes);
            let _ = tx.send(bytes);
        });
    let bytes = rx.recv_timeout(Duration::from_secs(5)).unwrap_or_default();
    String::from_utf8_lossy(&bytes).into_owned()
}

/// Local files in a `text/uri-list`. Web addresses and comment lines are left out.
#[must_use]
pub fn parse_uri_list(list: &str) -> Vec<PathBuf> {
    list.lines().filter_map(path_from_uri).collect()
}

/// `file:///home/me/My%20note.mp3` or `file://localhost/...` as a path.
#[must_use]
pub fn path_from_uri(uri: &str) -> Option<PathBuf> {
    use std::os::unix::ffi::OsStringExt;
    let rest = uri.trim().strip_prefix("file://")?;
    let encoded = rest.strip_prefix("localhost").unwrap_or(rest).as_bytes();
    if encoded.first() != Some(&b'/') {
        return None;
    }
    let mut bytes = Vec::with_capacity(encoded.len());
    let mut i = 0;
    while i < encoded.len() {
        let escaped = (encoded[i] == b'%')
            .then(|| encoded.get(i + 1..i + 3))
            .flatten()
            .and_then(|hex| std::str::from_utf8(hex).ok())
            .and_then(|hex| u8::from_str_radix(hex, 16).ok());
        bytes.push(escaped.unwrap_or(encoded[i]));
        i += if escaped.is_some() { 3 } else { 1 };
    }
    (!bytes.contains(&0)).then(|| std::ffi::OsString::from_vec(bytes).into())
}

impl DataOfferHandler for Listener {
    fn source_actions(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        offer: &mut DragOffer,
        _: DndAction,
    ) {
        offer.set_actions(DndAction::Copy, DndAction::Copy);
    }

    fn selected_action(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &mut DragOffer,
        _: DndAction,
    ) {
    }
}

impl SeatHandler for Listener {
    fn seat_state(&mut self) -> &mut SeatState {
        &mut self.seats
    }

    fn new_seat(&mut self, connection: &Connection, qh: &QueueHandle<Self>, seat: WlSeat) {
        self.watch_seat(connection, qh, &seat);
    }

    fn new_capability(
        &mut self,
        _: &Connection,
        qh: &QueueHandle<Self>,
        seat: WlSeat,
        capability: Capability,
    ) {
        if capability == Capability::Keyboard {
            self.forget_keyboard(&seat);
            let keyboard = seat.get_keyboard(qh, seat.clone());
            self.keyboards.push((seat, keyboard));
        }
    }

    fn remove_capability(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        seat: WlSeat,
        capability: Capability,
    ) {
        if capability == Capability::Keyboard {
            self.forget_keyboard(&seat);
        }
    }

    fn remove_seat(&mut self, connection: &Connection, qh: &QueueHandle<Self>, seat: WlSeat) {
        self.close_devices(connection, qh, |s| *s == seat);
        self.forget_keyboard(&seat);
    }
}

impl Dispatch<WlKeyboard, WlSeat> for Listener {
    fn event(
        listener: &mut Self,
        _: &WlKeyboard,
        event: wl_keyboard::Event,
        seat: &WlSeat,
        connection: &Connection,
        qh: &QueueHandle<Self>,
    ) {
        use wl_keyboard::Event::{Enter, Leave};
        // Not in the middle of a drag: that would cancel it.
        if matches!(event, Enter { .. } | Leave { .. }) && !listener.hovering {
            listener.watch_seat(connection, qh, seat);
        }
    }
}

/// Marks the answer to one release in `closing`.
struct Closing;

impl Dispatch<WlCallback, Closing> for Listener {
    fn event(
        listener: &mut Self,
        _: &WlCallback,
        event: wl_callback::Event,
        _: &Closing,
        connection: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let wl_callback::Event::Done { .. } = event {
            listener.closed(connection);
        }
    }
}

// Eqho never starts a drag on this connection, so nothing arrives here.
impl DataSourceHandler for Listener {
    fn accept_mime(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &WlDataSource,
        _: Option<String>,
    ) {
    }
    fn send_request(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &WlDataSource,
        _: String,
        _: WritePipe,
    ) {
    }
    fn cancelled(&mut self, _: &Connection, _: &QueueHandle<Self>, _: &WlDataSource) {}
    fn dnd_dropped(&mut self, _: &Connection, _: &QueueHandle<Self>, _: &WlDataSource) {}
    fn dnd_finished(&mut self, _: &Connection, _: &QueueHandle<Self>, _: &WlDataSource) {}
    fn action(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &WlDataSource,
        _: DndAction,
    ) {
    }
}

impl ProvidesRegistryState for Listener {
    fn registry(&mut self) -> &mut RegistryState {
        &mut self.registry
    }
    sctk::registry_handlers![SeatState];
}

sctk::delegate_data_device!(Listener);
sctk::delegate_seat!(Listener);
sctk::delegate_registry!(Listener);

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    #[test]
    fn dropped_lists_become_local_paths() {
        let list = "# from Files\r\nfile:///home/me/My%20voice%20note.mp3\r\n\
                    file://localhost/tmp/%C5%BEivot.ogg\r\nhttps://example.com/a.mp3\r\n\
                    file://server/share/b.mp3\r\nfile:///tmp/100%.wav\r\n";
        assert_eq!(
            parse_uri_list(list),
            [
                "/home/me/My voice note.mp3",
                "/tmp/\u{17e}ivot.ogg",
                "/tmp/100%.wav"
            ]
            .map(PathBuf::from)
        );
        assert_eq!(path_from_uri("file:///tmp/a%00b.wav"), None);
    }
}
