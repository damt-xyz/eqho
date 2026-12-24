//! The button beside voice notes in other apps: finds the notes, plays one without anybody hearing
//! it, and shows its text in a card on top of the chat.
//!
//! Only names and positions of buttons are read from other apps, and nothing is played or recorded
//! before the button is clicked.

#![cfg_attr(not(windows), allow(dead_code))]

use std::time::{Duration, Instant};

/// A known app by the name people use, or the file name with a capital letter.
#[must_use]
pub fn app_name(program: &str) -> String {
    let lower = program.to_lowercase();
    let stem = lower.strip_suffix(".exe").unwrap_or(&lower);
    match stem {
        "msedge" => "Edge".to_owned(),
        "msedgewebview2" => "this app".to_owned(),
        "ms-teams" | "teams" => "Teams".to_owned(),
        "whatsapp" | "whatsapp.root" => "WhatsApp".to_owned(),
        _ => {
            let mut letters = stem.chars();
            letters.next().map_or_else(
                || "this app".to_owned(),
                |first| first.to_uppercase().chain(letters).collect(),
            )
        }
    }
}

/// Whether the pages in this program can be anything, not only a chat.
#[must_use]
pub fn is_browser(program: &str) -> bool {
    const BROWSERS: &[&str] = &[
        "chrome", "msedge", "firefox", "brave", "opera", "vivaldi", "arc", "zen", "chromium",
        "librewolf", "waterfox", "floorp", "thorium", "iexplore", "duckduckgo",
    ];
    let lower = program.to_lowercase();
    BROWSERS.contains(&lower.strip_suffix(".exe").unwrap_or(&lower))
}

/// How often a window is searched. A search costs the other app some time, so it slows down where
/// nothing was found, where nobody is active and where the search itself is slow.
#[derive(Debug)]
struct Pace {
    next: Instant,
    tries: u32,
}

impl Pace {
    /// Another window or page: search soon, but not while it is still opening.
    fn restart(now: Instant) -> Self {
        Self { next: now + Duration::from_millis(150), tries: 0 }
    }

    fn is_due(&self, now: Instant) -> bool {
        now >= self.next
    }

    fn searched(&mut self, now: Instant, took: Duration, found: bool, idle: Duration) {
        let pause = if found {
            800
        } else if self.tries < 4 {
            // A page can take a while until it describes itself.
            500 << self.tries
        } else if idle < Duration::from_secs(4) {
            2500
        } else {
            8000
        };
        self.tries += 1;
        // At most 4% of the time of the other app.
        self.next = now + Duration::from_millis(pause).max(took * 25);
    }
}

/// Bring recorded sound to a normal level. `None` when there is only silence.
fn normalized(mut samples: Vec<f32>) -> Option<Vec<f32>> {
    let peak = peak(&samples);
    if peak < 0.002 {
        return None;
    }
    if peak < 0.3 {
        let gain = 0.7 / peak;
        samples.iter_mut().for_each(|s| *s *= gain);
    }
    Some(samples)
}

const SAMPLES_PER_SECOND: usize = 16_000;

fn peak(samples: &[f32]) -> f32 {
    samples.iter().fold(0.0_f32, |max, s| max.max(s.abs()))
}

/// Undo the lowered `volume` of an app in a recording. It counts from the sample `lowered_at` on,
/// or a little later, as recorded sound arrives late.
///
/// Windows records some apps at the lowered volume and others at its square. The loudest sample
/// tells which one it is: at the square it can never be louder than the square.
fn restored(raw: &[f32], lowered_at: usize, volume: f32) -> Vec<f32> {
    const BLOCK: usize = SAMPLES_PER_SECOND / 50;
    let settled = (lowered_at + SAMPLES_PER_SECOND / 5).min(raw.len());
    let loudest = peak(&raw[settled..]);
    let gain = if loudest > 2.0 * volume * volume { 1.0 / volume } else { 1.0 / (volume * volume) };
    let mut sound = Vec::with_capacity(raw.len());
    for (i, block) in raw.chunks(BLOCK).enumerate() {
        let (start, peak) = (i * BLOCK, peak(block));
        let was_normal = start + block.len() <= lowered_at
            || (start < settled && peak > 2.0 * loudest)
            || peak * gain > 1.5;
        let gain = if was_normal { 1.0 } else { gain };
        sound.extend(block.iter().map(|s| (s * gain).clamp(-1.0, 1.0)));
    }
    sound
}

/// Whether the last `seconds` were silent compared with the rest.
fn is_quiet(raw: &[f32], seconds: usize) -> bool {
    raw.len()
        .checked_sub(seconds * SAMPLES_PER_SECOND)
        .is_some_and(|start| peak(&raw[start..]) <= peak(raw) * 0.01)
}

#[cfg(windows)]
pub use watch::{Hooks, VoiceNotes};

#[cfg(windows)]
mod watch {
    use std::collections::HashSet;
    use std::path::{Path, PathBuf};
    use std::sync::{Arc, Mutex, MutexGuard, PoisonError, mpsc};
    use std::thread::JoinHandle;
    use std::time::{Duration, Instant};

    use eqho_core::settings::Settings;
    use eqho_overlay::note_layout::NoteCardButton;
    use eqho_overlay::notes::{NoteAction, NoteCard, NoteSpot};
    use eqho_overlay::{OverlayRect, VoiceNoteOverlay};
    use eqho_platform::{FocusTracker, VolumeControl};
    use eqho_platform_win::{
        AppHush, AppVolume, HUSHED_VOLUME, NoteState, VoiceNote, VoiceNoteFinder, WinFocusTracker,
        WinVolumeControl, capture_app_audio, idle_time, restore_app_volume, window_title,
    };
    use windows::Win32::Foundation::{HWND, RECT};

    use super::{Pace, app_name, is_browser, is_quiet, normalized, restored};

    /// Remembers the volume of an app while it is turned down.
    const VOLUME_FILE: &str = "quiet-apps.json";
    const LONGEST_NOTE: Duration = Duration::from_secs(60 * 60);

    /// What the button needs from the rest of Eqho.
    pub struct Hooks {
        pub settings: Arc<Mutex<Settings>>,
        pub config_dir: PathBuf,
        /// Why no note can be written down right now.
        pub blocked: Box<dyn Fn() -> Option<String> + Send + Sync>,
        /// Turn sound from the named app into `(language, text)` and save it.
        #[allow(clippy::type_complexity)]
        pub transcribe: Box<dyn Fn(Vec<f32>, &str) -> Result<(String, String), String> + Send + Sync>,
        pub copy: Box<dyn Fn(&str) + Send + Sync>,
        /// Show the Audio tab.
        pub open: Box<dyn Fn() + Send + Sync>,
        /// Never show the button in this program again.
        pub hide_in: Box<dyn Fn(&str) + Send + Sync>,
    }

    impl std::fmt::Debug for Hooks {
        fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
            f.debug_struct("Hooks").field("config_dir", &self.config_dir).finish_non_exhaustive()
        }
    }

    enum Event {
        Action(NoteAction),
        /// The text of the note with this number, or why there is none.
        Written(u64, Result<(String, String), String>),
        Dark(bool),
        Quit,
    }

    /// Runs as long as it is kept.
    #[derive(Debug)]
    pub struct VoiceNotes {
        events: mpsc::Sender<Event>,
        thread: Option<JoinHandle<()>>,
    }

    impl VoiceNotes {
        pub fn start(dark: bool, hooks: Hooks) -> Option<Self> {
            let (events, inbox) = mpsc::channel();
            let to_self = events.clone();
            let thread = std::thread::Builder::new()
                .name("eqho-voice-note-watch".to_owned())
                .spawn(move || {
                    let clicks = to_self.clone();
                    let overlay = VoiceNoteOverlay::start(
                        dark,
                        Arc::new(move |action| {
                            let _ = clicks.send(Event::Action(action));
                        }),
                    );
                    if let (Some(overlay), Ok(finder)) = (overlay, VoiceNoteFinder::new()) {
                        Watch::new(overlay, finder, hooks, to_self, inbox).run();
                    }
                })
                .ok()?;
            Some(Self { events, thread: Some(thread) })
        }

        pub fn set_dark(&self, dark: bool) {
            let _ = self.events.send(Event::Dark(dark));
        }
    }

    impl Drop for VoiceNotes {
        fn drop(&mut self) {
            // Wait for the end, as it can still have to turn an app up again.
            let _ = self.events.send(Event::Quit);
            if let Some(thread) = self.thread.take() {
                let _ = thread.join();
            }
        }
    }

    struct Watch {
        overlay: VoiceNoteOverlay,
        finder: VoiceNoteFinder,
        hooks: Arc<Hooks>,
        events: mpsc::Sender<Event>,
        inbox: mpsc::Receiver<Event>,
        /// The window that is searched, its title and its program.
        window: (usize, String),
        program: String,
        pace: Pace,
        notes: Vec<VoiceNote>,
        /// Notes with something on top of them, by id.
        covered: HashSet<u64>,
        shown: Vec<NoteSpot>,
        card: OverlayRect,
        card_app: String,
        card_program: String,
        text: String,
        /// Number of the note whose text the card waits for.
        job: u64,
        /// Apps that a crash left turned down.
        left_quiet: Vec<AppVolume>,
    }

    impl Watch {
        fn new(
            overlay: VoiceNoteOverlay,
            finder: VoiceNoteFinder,
            hooks: Hooks,
            events: mpsc::Sender<Event>,
            inbox: mpsc::Receiver<Event>,
        ) -> Self {
            Self {
                overlay,
                finder,
                left_quiet: read_volumes(&hooks.config_dir),
                hooks: Arc::new(hooks),
                events,
                inbox,
                window: (0, String::new()),
                program: String::new(),
                pace: Pace::restart(Instant::now()),
                notes: Vec::new(),
                covered: HashSet::new(),
                shown: Vec::new(),
                card: OverlayRect { x: 0, y: 0, width: 1, height: 1 },
                card_app: String::new(),
                card_program: String::new(),
                text: String::new(),
                job: 0,
            }
        }

        fn run(&mut self) {
            loop {
                let pause = self.look();
                match self.inbox.recv_timeout(pause) {
                    Ok(Event::Quit) | Err(mpsc::RecvTimeoutError::Disconnected) => return,
                    Ok(Event::Dark(dark)) => self.overlay.set_dark(dark),
                    Ok(Event::Written(job, result)) => self.written(job, result),
                    Ok(Event::Action(NoteAction::Read(id))) => {
                        if !self.read(id) {
                            return;
                        }
                    }
                    Ok(Event::Action(NoteAction::Card(button))) => self.card_button(button),
                    Err(mpsc::RecvTimeoutError::Timeout) => {}
                }
            }
        }

        /// Keep the buttons up to date. Returns how long to wait before looking again.
        fn look(&mut self) -> Duration {
            const RARELY: Duration = Duration::from_millis(700);
            const FOLLOW: Duration = Duration::from_millis(90);
            let (enabled, hidden) = {
                let s = self.hooks.settings.lock().unwrap_or_else(PoisonError::into_inner);
                (s.voice_note_button && s.onboarding_done, s.voice_note_hidden_apps.clone())
            };
            let front = WinFocusTracker.get_foreground_window();
            if !enabled || !front.is_valid() || WinFocusTracker.is_non_paste_target(front) {
                self.forget();
                return RARELY;
            }
            let now = Instant::now();
            let title = window_title(front);
            if self.window.0 != front.0 {
                self.forget();
                self.program = WinFocusTracker.get_window_process_name(front).unwrap_or_default();
            }
            if (self.window.0, &self.window.1) != (front.0, &title) {
                self.window = (front.0, title);
                self.pace = Pace::restart(now);
            }
            if hidden.iter().any(|h| h.eq_ignore_ascii_case(&self.program)) {
                self.restore_left_quiet();
                self.show(Vec::new());
                self.notes.clear();
                return RARELY;
            }

            let mut moved = false;
            if self.pace.is_due(now) {
                self.restore_left_quiet();
                let known = std::mem::take(&mut self.notes);
                self.notes = self
                    .finder
                    .find(HWND(front.0 as *mut _), known, is_browser(&self.program))
                    .unwrap_or_default();
                self.covered = self
                    .notes
                    .iter()
                    .filter(|n| n.is_in_view() && self.finder.is_covered(n))
                    .map(|n| n.id)
                    .collect();
                self.pace.searched(
                    Instant::now(),
                    now.elapsed(),
                    !self.notes.is_empty(),
                    idle_time(),
                );
            } else {
                let (finder, pace) = (&self.finder, &mut self.pace);
                self.notes.retain_mut(|note| {
                    let before = note.play_button;
                    let state = finder.refresh(note);
                    moved |= before != note.play_button;
                    if state != NoteState::Idle {
                        // It plays, or the app has drawn the chat again.
                        pace.next = pace.next.min(now + Duration::from_millis(250));
                    }
                    state == NoteState::Idle
                });
            }
            let spots = if moved {
                // The buttons come back when the chat stands still.
                Vec::new()
            } else {
                self.notes
                    .iter()
                    .filter(|n| n.is_in_view() && !self.covered.contains(&n.id))
                    .map(spot)
                    .collect()
            };
            self.show(spots);
            if self.notes.is_empty() {
                self.pace.next.saturating_duration_since(Instant::now()).clamp(FOLLOW, RARELY)
            } else if idle_time() < Duration::from_millis(1500) {
                FOLLOW
            } else {
                Duration::from_millis(400)
            }
        }

        fn show(&mut self, spots: Vec<NoteSpot>) {
            if spots != self.shown {
                self.overlay.set_spots(spots.clone());
                self.shown = spots;
            }
        }

        fn forget(&mut self) {
            self.show(Vec::new());
            self.notes.clear();
            self.window = (0, String::new());
        }

        fn show_card(&self, card: NoteCard) {
            self.overlay.show_card(self.card, &self.card_app, card);
        }

        fn card_button(&mut self, button: NoteCardButton) {
            match button {
                // The card says "Copied" and stays, so the text can still be read.
                NoteCardButton::Copy => (self.hooks.copy)(&self.text),
                NoteCardButton::OpenEqho => {
                    (self.hooks.open)();
                    self.overlay.hide_card();
                }
                NoteCardButton::HideHere => {
                    (self.hooks.hide_in)(&self.card_program);
                    self.overlay.hide_card();
                }
                NoteCardButton::Stop | NoteCardButton::Close => {
                    // A text that is still being written goes to the Audio tab only.
                    self.job += 1;
                    self.overlay.hide_card();
                }
            }
        }

        fn written(&mut self, job: u64, result: Result<(String, String), String>) {
            if job != self.job {
                return;
            }
            match result {
                Ok((language, text)) => {
                    self.text.clone_from(&text);
                    self.show_card(NoteCard::Text { language, text });
                }
                Err(problem) => self.show_card(NoteCard::Problem(problem)),
            }
        }

        /// Play a note silently and have it written down. Returns false when Eqho is closing.
        fn read(&mut self, id: u64) -> bool {
            let Some(mut note) = self.notes.iter().find(|n| n.id == id).cloned() else {
                return true;
            };
            self.job += 1;
            self.card = to_rect(note.bubble);
            self.card_app = app_name(&self.program);
            self.card_program.clone_from(&self.program);
            if let Some(reason) = (self.hooks.blocked)() {
                self.show_card(NoteCard::Problem(reason));
                return true;
            }
            self.show(Vec::new());
            self.show_card(NoteCard::Listening);
            let heard = match self.listen(&mut note) {
                Heard::Sound(samples) => samples,
                Heard::Stopped => {
                    self.overlay.hide_card();
                    return true;
                }
                Heard::Quit => return false,
                Heard::Problem(problem) => {
                    self.show_card(NoteCard::Problem(problem));
                    return true;
                }
            };
            let Some(samples) = normalized(heard) else {
                self.show_card(NoteCard::Problem(
                    "Eqho did not hear anything. Please try again.".to_owned(),
                ));
                return true;
            };
            self.show_card(NoteCard::Writing);
            let (hooks, events, job) = (Arc::clone(&self.hooks), self.events.clone(), self.job);
            let app = self.card_app.clone();
            let _ = std::thread::Builder::new()
                .name("eqho-voice-note-text".to_owned())
                .spawn(move || {
                    let _ = events.send(Event::Written(job, (hooks.transcribe)(samples, &app)));
                });
            true
        }

        fn listen(&mut self, note: &mut VoiceNote) -> Heard {
            let problem = |e: &dyn std::fmt::Display| Heard::Problem(format!("Eqho cannot listen here: {e}"));
            let Some(process) = note.process_id() else {
                return Heard::Problem("The note is gone. Please try again.".to_owned());
            };
            let sound = Arc::new(Mutex::new(Vec::<f32>::new()));
            let sink = Arc::clone(&sound);
            let recording = match capture_app_audio(
                process,
                Box::new(move |block: &[f32]| {
                    sink.lock().unwrap_or_else(PoisonError::into_inner).extend_from_slice(block);
                }),
            ) {
                Ok(recording) => recording,
                Err(e) => return problem(&e),
            };
            let mut hush = match AppHush::new(process) {
                Ok(hush) => hush,
                Err(e) => return problem(&e),
            };
            self.note_volumes(&hush.volumes());
            // An app that has not played anything yet cannot be turned down. Then the speakers are
            // muted for the moment until its sound appears.
            let mut speakers = hush.volumes().is_empty().then(MutedSpeakers::new);
            if let Err(e) = note.press() {
                return problem(&e);
            }

            let start = Instant::now();
            // When the app was turned down, and how much was recorded by then.
            let mut hushed_at = (!hush.volumes().is_empty()).then(|| (Instant::now(), 0));
            let mut started = false;
            let mut end = End::Finished;
            loop {
                match self.inbox.recv_timeout(Duration::from_millis(50)) {
                    Ok(Event::Quit) | Err(mpsc::RecvTimeoutError::Disconnected) => {
                        end = End::Quit;
                        break;
                    }
                    Ok(Event::Action(NoteAction::Card(_))) => {
                        end = End::Stopped;
                        break;
                    }
                    Ok(Event::Dark(dark)) => self.overlay.set_dark(dark),
                    _ => {}
                }
                if hush.update().unwrap_or(false) {
                    self.note_volumes(&hush.volumes());
                }
                if !hush.volumes().is_empty() {
                    hushed_at.get_or_insert_with(|| (Instant::now(), lock(&sound).len()));
                }
                if hushed_at.is_some_and(|(t, _)| t.elapsed() > Duration::from_millis(150))
                    || start.elapsed() > Duration::from_secs(4)
                {
                    speakers = None;
                }
                match self.finder.refresh(note) {
                    NoteState::Playing => started = true,
                    NoteState::Idle if started => break,
                    NoteState::Idle if start.elapsed() > Duration::from_secs(6) => {
                        end = End::NeverStarted;
                        break;
                    }
                    NoteState::Idle => {}
                    // Another chat was opened, but the note can go on. It ends when it is quiet.
                    NoteState::Gone if is_quiet(&lock(&sound)[from(hushed_at)..], 3) => break,
                    NoteState::Gone => {}
                }
                if start.elapsed() > LONGEST_NOTE {
                    break;
                }
            }
            match end {
                End::Stopped | End::Quit if self.finder.refresh(note) == NoteState::Playing => {
                    let _ = note.press();
                    std::thread::sleep(Duration::from_millis(150));
                }
                End::Finished => self.stop_next_note(note.id),
                _ => {}
            }
            drop(recording);
            drop(speakers);
            drop(hush);
            self.note_volumes(&[]);
            match end {
                End::Quit => Heard::Quit,
                End::Stopped => Heard::Stopped,
                End::NeverStarted => {
                    Heard::Problem("The note did not start to play. Please try again.".to_owned())
                }
                End::Finished => {
                    Heard::Sound(restored(&lock(&sound), from(hushed_at), HUSHED_VOLUME))
                }
            }
        }

        /// Chats like to go on with the next note. Nobody asked for that one, so pause it.
        fn stop_next_note(&mut self, played: u64) {
            let end = Instant::now() + Duration::from_millis(900);
            while Instant::now() < end {
                for note in self.notes.iter_mut().filter(|n| n.id != played) {
                    if self.finder.refresh(note) == NoteState::Playing {
                        let _ = note.press();
                        std::thread::sleep(Duration::from_millis(150));
                        return;
                    }
                }
                std::thread::sleep(Duration::from_millis(60));
            }
        }

        /// Turn up apps that a crash left turned down. An app that is not open keeps waiting.
        fn restore_left_quiet(&mut self) {
            if self.left_quiet.is_empty() {
                return;
            }
            let before = self.left_quiet.len();
            self.left_quiet.retain(|v| !restore_app_volume(v).unwrap_or(false));
            if self.left_quiet.len() != before {
                self.note_volumes(&[]);
            }
        }

        /// Keep the volumes of apps that are turned down now or since a crash in the file.
        fn note_volumes(&self, now: &[AppVolume]) {
            // After a crash the lowered volume looks like the normal one, so the older note counts.
            let new = now.iter().filter(|n| self.left_quiet.iter().all(|v| v.app != n.app));
            write_volumes(&self.hooks.config_dir, self.left_quiet.iter().chain(new));
        }
    }

    enum Heard {
        Sound(Vec<f32>),
        Stopped,
        Quit,
        Problem(String),
    }

    #[derive(Clone, Copy)]
    enum End {
        Finished,
        Stopped,
        Quit,
        NeverStarted,
    }

    /// Mutes the speakers until it is dropped, unless they were muted before.
    struct MutedSpeakers {
        unmute: bool,
    }

    impl MutedSpeakers {
        fn new() -> Self {
            Self { unmute: WinVolumeControl.is_muted() == Some(false) && WinVolumeControl.set_mute(true) }
        }
    }

    impl Drop for MutedSpeakers {
        fn drop(&mut self) {
            if self.unmute {
                WinVolumeControl.set_mute(false);
            }
        }
    }

    fn lock(sound: &Mutex<Vec<f32>>) -> MutexGuard<'_, Vec<f32>> {
        sound.lock().unwrap_or_else(PoisonError::into_inner)
    }

    /// The first recorded sample with the lowered volume.
    fn from(hushed_at: Option<(Instant, usize)>) -> usize {
        hushed_at.map_or(0, |(_, samples)| samples)
    }

    fn to_rect(r: RECT) -> OverlayRect {
        OverlayRect {
            x: r.left,
            y: r.top,
            width: u32::try_from(r.right - r.left).unwrap_or(1),
            height: u32::try_from(r.bottom - r.top).unwrap_or(1),
        }
    }

    fn spot(note: &VoiceNote) -> NoteSpot {
        NoteSpot {
            id: note.id,
            bubble: to_rect(note.bubble),
            row: to_rect(note.row),
            others: note.others.iter().copied().map(to_rect).collect(),
        }
    }

    fn read_volumes(config_dir: &Path) -> Vec<AppVolume> {
        let Ok(bytes) = std::fs::read(config_dir.join(VOLUME_FILE)) else { return Vec::new() };
        let Ok(list) = serde_json::from_slice::<Vec<(String, f32, bool)>>(&bytes) else {
            return Vec::new();
        };
        list.into_iter()
            .filter(|(_, volume, _)| (0.0..=1.0).contains(volume))
            .map(|(app, volume, muted)| AppVolume { app, volume, muted })
            .collect()
    }

    /// Note the volumes to restore in a file that outlives a crash. No volumes remove the file.
    fn write_volumes<'a>(config_dir: &Path, volumes: impl Iterator<Item = &'a AppVolume>) {
        let path = config_dir.join(VOLUME_FILE);
        let list: Vec<_> = volumes.map(|v| (&v.app, v.volume, v.muted)).collect();
        if list.is_empty() {
            let _ = std::fs::remove_file(path);
            return;
        }
        if let Ok(bytes) = serde_json::to_vec(&list) {
            let _ = std::fs::write(path, bytes);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn apps_have_the_names_people_use() {
        for (program, name) in [
            ("chrome.exe", "Chrome"),
            ("msedge.exe", "Edge"),
            ("WhatsApp.Root.exe", "WhatsApp"),
            ("Telegram.exe", "Telegram"),
            ("", "this app"),
        ] {
            assert_eq!(app_name(program), name);
        }
    }

    #[test]
    fn browsers_are_told_from_chat_apps() {
        assert!(["chrome.exe", "Firefox.exe", "msedge"].iter().all(|p| is_browser(p)));
        assert!(!["Signal.exe", "Telegram.exe", "WhatsApp.Root.exe", ""].iter().any(|p| is_browser(p)));
    }

    #[test]
    fn searching_slows_down_where_nothing_is_found() {
        let now = Instant::now();
        let quick = Duration::from_millis(5);
        let (active, away) = (Duration::ZERO, Duration::from_secs(60));
        let mut pace = Pace::restart(now);
        assert!(!pace.is_due(now) && pace.is_due(now + Duration::from_millis(150)));
        let mut pauses = Vec::new();
        for _ in 0..5 {
            pace.searched(now, quick, false, active);
            pauses.push((pace.next - now).as_millis());
        }
        assert_eq!(pauses, [500, 1000, 2000, 4000, 2500]);
        pace.searched(now, quick, false, away);
        assert_eq!(pace.next - now, Duration::from_secs(8));
        pace.searched(now, quick, true, away);
        assert_eq!(pace.next - now, Duration::from_millis(800));
        // A page that takes half a second to search is left alone for much longer.
        pace.searched(now, Duration::from_millis(500), true, active);
        assert_eq!(pace.next - now, Duration::from_millis(12_500));
    }

    #[test]
    fn lowered_sound_comes_back_as_it_was() {
        // Two seconds with quiet and loud words, as in real speech.
        let spoken: Vec<f32> = (0..32_000)
            .map(|i| {
                let loud = [0.2, 0.0004, 0.05, 0.002][i / 1600 % 4];
                (i as f32 * 0.17).sin() * loud
            })
            .collect();
        let volume = 1.0 / 4096.0;
        for lowered in [volume, volume * volume] {
            // Turned down before it plays, or a moment after it started. The sound arrives late.
            for (called_at, arrived_at) in [(0, 0), (4_000, 5_600)] {
                let raw: Vec<f32> = spoken
                    .iter()
                    .enumerate()
                    .map(|(i, s)| if i < arrived_at { *s } else { s * lowered })
                    .collect();
                let back = restored(&raw, called_at, volume);
                assert_eq!(back.len(), spoken.len());
                for (i, (a, b)) in back.iter().zip(&spoken).enumerate() {
                    // Only the moment in between may be wrong, to the end of its 20 ms block.
                    if !(called_at..arrived_at.next_multiple_of(320)).contains(&i) {
                        assert!((a - b).abs() < 1e-4, "{lowered} {called_at} {i}: {a} {b}");
                    }
                }
            }
        }
        assert!(restored(&[], 0, volume).is_empty());
        assert!(restored(&[0.1; 100], 5_000, volume).iter().all(|s| *s == 0.1));
    }

    #[test]
    fn a_note_that_went_out_of_sight_ends_with_silence() {
        let mut raw = vec![1e-5; 20_000];
        assert!(!is_quiet(&raw, 3));
        raw.extend(vec![1e-9; 47_000]);
        assert!(!is_quiet(&raw, 3), "not three seconds yet");
        raw.extend(vec![1e-9; 1_000]);
        assert!(is_quiet(&raw, 3));
    }

    #[test]
    fn silence_is_reported_and_quiet_notes_get_louder() {
        assert_eq!(normalized(vec![0.0, 0.001, -0.001]), None);
        assert_eq!(normalized(Vec::new()), None);
        let louder = normalized(vec![0.1, -0.05]).unwrap_or_default();
        assert!((louder[0] - 0.7).abs() < 1e-6 && (louder[1] + 0.35).abs() < 1e-6);
        assert_eq!(normalized(vec![0.9, -0.4]), Some(vec![0.9, -0.4]));
    }
}
