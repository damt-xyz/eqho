//! Keeps the dot of Eqho Unlimited moving. `eqho_ui::unlimited_dot` knows how it looks, and
//! the window asks for the next picture only while someone can see it.

use std::cell::{Cell, RefCell};
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::thread;
use std::time::{Duration, Instant, SystemTime};

use damt_platform::PlatformServices;
use eqho_ui::{DashboardWindow, DotLook, Theme, UnlimitedDot, UnlimitedSign};
use slint::ComponentHandle;

/// After a break this long the window was away, and the system may have other settings now.
const AWAY: Duration = Duration::from_secs(5);

pub fn start<P>(dash: &DashboardWindow, platform: Arc<P>)
where
    P: PlatformServices + Send + Sync + 'static,
{
    let seed = SystemTime::now().duration_since(SystemTime::UNIX_EPOCH).map_or(0, |d| d.subsec_nanos());
    let dot = RefCell::new(UnlimitedDot::new(seed));
    let still = Arc::new(AtomicBool::new(false));
    let last = Cell::new(None::<Instant>);
    start_sign(dash, seed, &platform);
    let weak = dash.as_weak();
    dash.on_draw_unlimited_dot(move |with_sign| {
        let Some(dash) = weak.upgrade() else {
            return 1000;
        };
        let now = Instant::now();
        if last.replace(Some(now)).is_none_or(|last| now - last > AWAY) {
            ask_for_motion(&platform, &still);
        }
        let theme = dash.global::<Theme>();
        let look = DotLook {
            scale: theme.get_scale() * dash.window().scale_factor(),
            dark: theme.get_dark(),
            moves: !still.load(Ordering::Relaxed),
            opens: dash.get_unlimited_sign_fits(),
        };
        let frame = dot.borrow_mut().frame(now, look, with_sign);
        if let Some(picture) = frame.dot {
            dash.set_unlimited_picture(slint::Image::from_rgba8_premultiplied(picture));
        }
        if let Some(picture) = frame.sign {
            dash.set_unlimited_sign(slint::Image::from_rgba8_premultiplied(picture));
        }
        dash.set_unlimited_dot_at_rest(frame.at_rest);
        frame.pause.as_millis() as i64
    });
}

/// The large sign in the window about Eqho Unlimited.
fn start_sign<P>(dash: &DashboardWindow, seed: u32, platform: &Arc<P>)
where
    P: PlatformServices + Send + Sync + 'static,
{
    let sign = RefCell::new(UnlimitedSign::new(seed));
    let still = Arc::new(AtomicBool::new(false));
    ask_for_motion(platform, &still);
    let weak = dash.as_weak();
    dash.on_draw_unlimited_hero(move |unlocked| {
        let Some(dash) = weak.upgrade() else {
            return 1000;
        };
        let theme = dash.global::<Theme>();
        let look = DotLook {
            scale: theme.get_scale() * dash.window().scale_factor(),
            dark: theme.get_dark(),
            moves: !still.load(Ordering::Relaxed),
            opens: true,
        };
        let frame = sign.borrow_mut().frame(Instant::now(), look, unlocked);
        dash.set_unlimited_hero(slint::Image::from_rgba8_premultiplied(frame.picture));
        dash.set_unlimited_since(frame.since_s);
        frame.pause.as_millis() as i64
    });
}

/// On Linux the answer comes from another program, so the window does not wait for it.
fn ask_for_motion<P>(platform: &Arc<P>, still: &Arc<AtomicBool>)
where
    P: PlatformServices + Send + Sync + 'static,
{
    let (platform, still) = (Arc::clone(platform), Arc::clone(still));
    let _ = thread::Builder::new()
        .name("eqho-motion".into())
        .spawn(move || still.store(platform.motion().prefers_reduced_motion(), Ordering::Relaxed));
}
