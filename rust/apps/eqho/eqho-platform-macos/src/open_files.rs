//! Files opened with Eqho from Finder ("Open With", or dropped on the app icon).
//!
//! macOS does not pass them as arguments. It calls `application:openURLs:` on the application
//! delegate. winit owns that delegate and has no event for it, and it stops the app when the
//! delegate is replaced, so the method is added to the class winit registered.

use std::ffi::{CStr, c_char, c_void};
use std::path::PathBuf;
use std::sync::OnceLock;

type Id = *mut c_void;
type Handler = Box<dyn Fn(Vec<PathBuf>) + Send + Sync>;

static HANDLER: OnceLock<Handler> = OnceLock::new();

#[link(name = "AppKit", kind = "framework")]
unsafe extern "C" {}

#[link(name = "objc")]
unsafe extern "C" {
    fn objc_getClass(name: *const c_char) -> Id;
    fn sel_registerName(name: *const c_char) -> Id;
    fn object_getClass(object: Id) -> Id;
    fn class_addMethod(class: Id, name: Id, imp: *const c_void, types: *const c_char) -> u8;
    fn objc_msgSend();
}

/// Call `handler` for every set of files that is opened with Eqho.
///
/// Call it on the main thread, after the event loop exists and before it runs. Returns `false`
/// when macOS will not report opened files to this app.
pub fn install(handler: impl Fn(Vec<PathBuf>) + Send + Sync + 'static) -> bool {
    // SAFETY: plain message sends to the shared application on the main thread, as required above.
    unsafe {
        let class = objc_getClass(c"NSApplication".as_ptr());
        if class.is_null() {
            return false;
        }
        let app = send(class, c"sharedApplication");
        let delegate = if app.is_null() { app } else { send(app, c"delegate") };
        if delegate.is_null() || !add_method(delegate) || HANDLER.set(Box::new(handler)).is_err() {
            return false;
        }
        // AppKit looks up what a delegate can do when it is set, so set the same one again.
        send_with(app, c"setDelegate:", std::ptr::null_mut());
        send_with(app, c"setDelegate:", delegate);
        true
    }
}

/// Teach the class of `delegate` to answer `application:openURLs:`.
///
/// # Safety
/// `delegate` must be a valid Objective-C object.
unsafe fn add_method(delegate: Id) -> bool {
    // SAFETY: the type string describes `open_urls`: void, self, selector, and two objects.
    unsafe {
        class_addMethod(
            object_getClass(delegate),
            sel_registerName(c"application:openURLs:".as_ptr()),
            open_urls as *const c_void,
            c"v@:@@".as_ptr(),
        ) != 0
    }
}

extern "C" fn open_urls(_this: Id, _selector: Id, _app: Id, urls: Id) {
    // SAFETY: AppKit passes a valid array of URLs that lives for this call.
    let files = unsafe { file_paths(urls) };
    if let Some(handler) = HANDLER.get()
        && !files.is_empty()
    {
        handler(files);
    }
}

/// The paths of all file URLs in an `NSArray<NSURL *>`.
///
/// # Safety
/// `urls` must be null or a valid array of `NSURL`.
unsafe fn file_paths(urls: Id) -> Vec<PathBuf> {
    type Count = unsafe extern "C" fn(Id, Id) -> usize;
    type AtIndex = unsafe extern "C" fn(Id, Id, usize) -> Id;
    type Text = unsafe extern "C" fn(Id, Id) -> *const c_char;
    let message = objc_msgSend as *const ();
    if urls.is_null() {
        return Vec::new();
    }
    // SAFETY: each function type matches the documented signature of the message it sends, and
    // every string is copied before the next message.
    unsafe {
        let count: Count = std::mem::transmute(message);
        let at_index: AtIndex = std::mem::transmute(message);
        let text: Text = std::mem::transmute(message);
        (0..count(urls, sel_registerName(c"count".as_ptr())))
            .filter_map(|i| {
                let url = at_index(urls, sel_registerName(c"objectAtIndex:".as_ptr()), i);
                // Web links have a path too, but no file URL.
                let file_url = send(url, c"filePathURL");
                if file_url.is_null() {
                    return None;
                }
                let path = send(file_url, c"path");
                if path.is_null() {
                    return None;
                }
                let utf8 = text(path, sel_registerName(c"UTF8String".as_ptr()));
                (!utf8.is_null())
                    .then(|| PathBuf::from(CStr::from_ptr(utf8).to_string_lossy().into_owned()))
            })
            .collect()
    }
}

/// Send a message without arguments that returns an object.
///
/// # Safety
/// `target` must be null or valid, and the message must have that signature.
unsafe fn send(target: Id, message: &CStr) -> Id {
    type Send = unsafe extern "C" fn(Id, Id) -> Id;
    // SAFETY: the caller promises the signature.
    unsafe {
        let call: Send = std::mem::transmute(objc_msgSend as *const ());
        call(target, sel_registerName(message.as_ptr()))
    }
}

/// Send a message with one object argument.
///
/// # Safety
/// `target` must be null or valid, and the message must have that signature.
unsafe fn send_with(target: Id, message: &CStr, argument: Id) -> Id {
    type Send = unsafe extern "C" fn(Id, Id, Id) -> Id;
    // SAFETY: the caller promises the signature.
    unsafe {
        let call: Send = std::mem::transmute(objc_msgSend as *const ());
        call(target, sel_registerName(message.as_ptr()), argument)
    }
}

#[cfg(test)]
#[allow(clippy::unwrap_used)]
mod tests {
    use super::*;
    use std::sync::Mutex;

    #[link(name = "objc")]
    unsafe extern "C" {
        fn objc_allocateClassPair(superclass: Id, name: *const c_char, extra: usize) -> Id;
        fn objc_registerClassPair(class: Id);
    }

    static SEEN: Mutex<Vec<PathBuf>> = Mutex::new(Vec::new());

    #[test]
    fn opened_files_reach_the_handler() {
        type Two = unsafe extern "C" fn(Id, Id, Id, Id) -> Id;
        // SAFETY: a throwaway class based on NSObject, and messages with their documented types.
        unsafe {
            let class =
                objc_allocateClassPair(objc_getClass(c"NSObject".as_ptr()), c"EqhoTestDelegate".as_ptr(), 0);
            objc_registerClassPair(class);
            let delegate = send(send(class, c"alloc"), c"init");
            assert!(add_method(delegate));
            assert!(!add_method(delegate), "the method is only added once");
            assert!(HANDLER.set(Box::new(|files| SEEN.lock().unwrap().extend(files))).is_ok());

            let string = |text: &CStr| {
                type FromUtf8 = unsafe extern "C" fn(Id, Id, *const c_char) -> Id;
                let call: FromUtf8 = std::mem::transmute(objc_msgSend as *const ());
                call(
                    objc_getClass(c"NSString".as_ptr()),
                    sel_registerName(c"stringWithUTF8String:".as_ptr()),
                    text.as_ptr(),
                )
            };
            let url = objc_getClass(c"NSURL".as_ptr());
            let urls = send(objc_getClass(c"NSMutableArray".as_ptr()), c"array");
            for file in [c"/tmp/voice note 1.opus", c"/tmp/call.m4a"] {
                send_with(urls, c"addObject:", send_with(url, c"fileURLWithPath:", string(file)));
            }
            let web = send_with(url, c"URLWithString:", string(c"https://example.com/a.mp3"));
            send_with(urls, c"addObject:", web);

            let call: Two = std::mem::transmute(objc_msgSend as *const ());
            let selector = sel_registerName(c"application:openURLs:".as_ptr());
            call(delegate, selector, std::ptr::null_mut(), urls);
        }
        assert_eq!(
            *SEEN.lock().unwrap(),
            [PathBuf::from("/tmp/voice note 1.opus"), PathBuf::from("/tmp/call.m4a")]
        );
    }
}
