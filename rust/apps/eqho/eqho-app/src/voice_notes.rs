//! The button beside voice notes in other apps: finds the notes, plays one without anybody hearing
//! it, and shows its text in a card on top of the chat.
//!
//! Only names and positions of buttons are read from other apps, and nothing is played or recorded
//! before the button is clicked. Then the name at the top of that chat is read too.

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

/// Listens for the start and the end of a note that does not show them, or cannot be seen any more.
#[derive(Debug, Default)]
struct Ear {
    /// The app played something else already, so its sound says nothing about the note.
    busy: bool,
    loudest: f32,
    checked: usize,
}

impl Ear {
    /// Anything louder than this is sound, even in a recording at a lowered volume.
    const SILENCE: f32 = 1e-9;

    /// Look at the samples that came since the last call.
    fn listen(&mut self, raw: &[f32]) {
        self.loudest = self.loudest.max(peak(raw.get(self.checked..).unwrap_or_default()));
        self.checked = raw.len();
    }

    /// The volume was changed, so what was loud before does not count any more.
    fn restart(&mut self, at: usize) {
        self.loudest = 0.0;
        self.checked = at;
    }

    fn hears_the_note(&self) -> bool {
        !self.busy && self.loudest > Self::SILENCE
    }

    /// Whether the last `seconds` were silent compared with the rest.
    fn is_quiet(&self, raw: &[f32], seconds: usize) -> bool {
        raw.len()
            .checked_sub(seconds * SAMPLES_PER_SECOND)
            .is_some_and(|start| peak(&raw[start..]) <= self.loudest * 0.01)
    }
}

#[cfg(windows)]
pub use watch::{Hooks, SavedNote, VoiceNotes};

#[cfg(windows)]
mod watch {
    use std::collections::{HashMap, HashSet};
    use std::path::{Path, PathBuf};
    use std::sync::{Arc, Mutex, MutexGuard, PoisonError, mpsc};
    use std::thread::JoinHandle;
    use std::time::{Duration, Instant};

    use eqho_core::settings::Settings;
    use eqho_overlay::note_layout::NoteCardButton;
    use eqho_overlay::notes::{NoteAction, NoteCard, NotePlace, NoteSource, NoteSpot};
    use eqho_overlay::{OverlayRect, VoiceNoteOverlay};
    use eqho_platform::{FocusTracker, VolumeControl, WindowHandle};
    use eqho_platform_win::{
        AppHush, AppVolume, HUSHED_VOLUME, NoteState, VoiceNote, VoiceNoteFinder, WinFocusTracker,
        WinVolumeControl, capture_app_audio, idle_time, restore_app_volume, window_title,
    };
    use windows::Win32::Foundation::{HWND, POINT, RECT};
    use windows::Win32::UI::HiDpi::GetDpiForWindow;
    use windows::Win32::UI::WindowsAndMessaging::GetCursorPos;

    use super::{Ear, Pace, app_name, is_browser, normalized, peak, restored};
    use crate::chats::{chat_on, clean_name, note_name, person_in_title, room_for_own_buttons};

    /// Remembers the volume of an app while it is turned down.
    const VOLUME_FILE: &str = "quiet-apps.json";
    /// How often to look whether the chat of an open card is still in front.
    const FOLLOW_CARD: Duration = Duration::from_millis(150);
    const LONGEST_NOTE: Duration = Duration::from_secs(60 * 60);

    /// What the button needs from the rest of Eqho.
    pub struct Hooks {
        pub settings: Arc<Mutex<Settings>>,
        pub config_dir: PathBuf,
        /// Why no note can be written down right now.
        pub blocked: Box<dyn Fn() -> Option<String> + Send + Sync>,
        /// Turn sound into text and save it under this name, together with what tells the note from
        /// others.
        #[allow(clippy::type_complexity)]
        pub transcribe: Box<dyn Fn(Vec<f32>, &str, &str) -> Result<SavedNote, String> + Send + Sync>,
        /// The texts of these notes that are still saved.
        #[allow(clippy::type_complexity)]
        pub saved: Box<dyn Fn(&[String]) -> Vec<Option<SavedNote>> + Send + Sync>,
        pub copy: Box<dyn Fn(&str) + Send + Sync>,
        /// Show the Audio tab.
        pub open: Box<dyn Fn() + Send + Sync>,
        /// Never show the button in this program or chat again.
        pub hide_in: Box<dyn Fn(&str) + Send + Sync>,
        /// Keep a problem in the log of this computer.
        pub log: Box<dyn Fn(&str) + Send + Sync>,
        /// Open a page where the user can report this problem.
        pub report: Box<dyn Fn(&str) + Send + Sync>,
    }

    /// The text of a voice note, as it is saved in Eqho.
    #[derive(Debug, Clone, PartialEq, Eq)]
    pub struct SavedNote {
        /// Who sent it and where.
        pub name: String,
        pub language: String,
        pub text: String,
    }

    /// Whether the text of a note is there already.
    #[derive(Debug, Default)]
    struct Mark {
        /// What tells the note from others, once the chat shows enough of it.
        key: Option<String>,
        /// How often the chat was asked for the key.
        looks: u32,
        /// The key was the same twice, so the chat has finished loading.
        settled: bool,
        done: bool,
    }

    /// The card on the screen.
    #[derive(Debug)]
    struct OpenCard {
        note: VoiceNote,
        /// Whether the tab of its chat is in front.
        in_front: bool,
        /// When the title of the window stopped to name the page.
        elsewhere_since: Option<Instant>,
        /// The page is closed.
        gone: bool,
        /// The title of the window at the last look, and when that was.
        title: String,
        looked: Instant,
    }

    impl std::fmt::Debug for Hooks {
        fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
            f.debug_struct("Hooks").field("config_dir", &self.config_dir).finish_non_exhaustive()
        }
    }

    enum Event {
        Action(NoteAction),
        /// The text of the note with this number and id, or why there is none.
        Written(u64, u64, Result<SavedNote, String>),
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
        /// The note the mouse is at.
        under_mouse: Option<u64>,
        /// How far the own buttons of each chat reach, once they were seen.
        own_buttons: HashMap<String, i32>,
        /// The notes on the screen whose text may be there already, by id.
        marks: HashMap<u64, Mark>,
        /// Transcribed notes that only the program itself can tell from others, until Eqho closes.
        only_now: Vec<(VoiceNote, String)>,
        card: NotePlace,
        open: Option<OpenCard>,
        source: NoteSource,
        /// What "Hide in ..." on the card hides: a chat, or a program.
        hide: String,
        /// The note on the card.
        last: Option<u64>,
        text: String,
        /// The problem on the card, without anything private.
        problem: String,
        /// What happened while listening, for the log.
        steps: Vec<String>,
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
                marks: HashMap::new(),
                only_now: Vec::new(),
                card: NotePlace {
                    id: 0,
                    window: 0,
                    bubble: OverlayRect { x: 0, y: 0, width: 1, height: 1 },
                },
                open: None,
                under_mouse: None,
                own_buttons: HashMap::new(),
                source: NoteSource::default(),
                hide: String::new(),
                last: None,
                text: String::new(),
                problem: String::new(),
                steps: Vec::new(),
                job: 0,
            }
        }

        fn run(&mut self) {
            loop {
                let mut pause = self.look();
                self.follow_card();
                if self.open.as_ref().is_some_and(|card| card.gone && !card.in_front) {
                    // Nobody can come back to it. A text on its way is saved in Eqho.
                    self.job += 1;
                    self.hide_card();
                }
                if self.open.is_some() {
                    pause = pause.min(FOLLOW_CARD);
                }
                match self.inbox.recv_timeout(pause) {
                    Ok(Event::Quit) | Err(mpsc::RecvTimeoutError::Disconnected) => return,
                    Ok(Event::Dark(dark)) => self.overlay.set_dark(dark),
                    Ok(Event::Written(job, id, result)) => self.written(job, id, result),
                    Ok(Event::Action(NoteAction::Read(id))) => {
                        if !self.show_saved(id) && !self.read(id) {
                            return;
                        }
                    }
                    Ok(Event::Action(NoteAction::Card(NoteCardButton::Retry))) => {
                        if !self.read(self.last.unwrap_or_default()) {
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
                self.marks.clear();
                return RARELY;
            }

            let mut moved = false;
            if self.pace.is_due(now) {
                self.restore_left_quiet();
                let mut known = std::mem::take(&mut self.notes);
                known.extend(self.only_now.iter().map(|(note, _)| note.clone()));
                self.notes = self
                    .finder
                    .find(HWND(front.0 as *mut _), known, is_browser(&self.program))
                    .unwrap_or_default();
                let program = self.program.clone();
                self.notes.retain(|note| {
                    let key = hide_key(note, &program);
                    !hidden.iter().any(|h| h.eq_ignore_ascii_case(&key))
                });
                self.learn_own_buttons();
                self.learn_marks();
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
                // Some chats show more buttons beside a message once the mouse is on it. Look
                // again soon, so that Eqho's button makes room for them.
                let under_mouse = mouse().and_then(|m| {
                    self.notes.iter().find(|n| {
                        (n.row.left..n.row.right).contains(&m.x)
                            && (n.bubble.top..n.bubble.bottom).contains(&m.y)
                    })
                });
                let under_mouse = under_mouse.map(|n| n.id);
                if under_mouse.is_some() && under_mouse != self.under_mouse {
                    self.pace.next = self.pace.next.min(now + Duration::from_millis(120));
                }
                self.under_mouse = under_mouse;
            }
            let spots = if moved {
                // The buttons come back when the chat stands still.
                Vec::new()
            } else {
                self.notes
                    .iter()
                    .filter(|n| n.is_in_view() && !self.covered.contains(&n.id))
                    .map(|note| self.spot(note))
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
            // The user may delete a text in the meantime.
            self.marks.clear();
            self.window = (0, String::new());
        }

        fn show_card(&self, card: NoteCard) {
            self.overlay.show_card(&self.card, &self.source, card);
        }

        fn hide_card(&mut self) {
            self.open = None;
            self.overlay.hide_card();
            // It may have covered other notes.
            self.pace = Pace::restart(Instant::now());
        }

        /// The card is only visible while the tab with its chat is in front. The overlay itself
        /// takes care of windows that cover the chat.
        fn follow_card(&mut self) {
            const LOOK_AGAIN: Duration = Duration::from_secs(1);
            /// Page and window do not always change their titles at the same moment.
            const TITLES_DIFFER: Duration = Duration::from_millis(150);
            let Some(card) = &mut self.open else { return };
            // Every change of the tab changes the title, so there is nothing to ask before that.
            let title = window_title(WindowHandle(self.card.window));
            let is_sure = card.in_front == card.elsewhere_since.is_none();
            if title == card.title && is_sure && (card.in_front || card.looked.elapsed() < LOOK_AGAIN) {
                return;
            }
            card.title = title;
            card.looked = Instant::now();
            let front = self.finder.is_page_in_front(&card.note);
            card.gone = front.is_none();
            let in_front = if front == Some(true) {
                card.elsewhere_since = None;
                true
            } else {
                card.elsewhere_since.get_or_insert_with(Instant::now).elapsed() < TITLES_DIFFER
            };
            if in_front != card.in_front {
                card.in_front = in_front;
                self.overlay.set_card_in_front(in_front);
            }
        }

        /// Find out which of the notes on the screen are transcribed already.
        fn learn_marks(&mut self) {
            /// Some chats never show enough to tell notes apart.
            const MOST_LOOKS: u32 = 4;
            let mut asked = Vec::new();
            for note in self.notes.iter().filter(|n| n.is_in_view()) {
                let mark = self.marks.entry(note.id).or_default();
                if mark.settled || mark.looks >= MOST_LOOKS {
                    continue;
                }
                mark.looks += 1;
                let only_now = self.only_now.iter().find(|(n, _)| n.id == note.id);
                let key = only_now
                    .map(|(_, key)| key.clone())
                    .or_else(|| self.finder.key(note).map(|key| full_key(note, &self.program, &key)));
                if key.is_some() && key == mark.key {
                    mark.settled = true;
                } else if let Some(key) = key {
                    mark.key = Some(key.clone());
                    asked.push((note.id, key));
                }
            }
            if asked.is_empty() {
                return;
            }
            let (ids, keys): (Vec<_>, Vec<_>) = asked.into_iter().unzip();
            for (id, saved) in ids.into_iter().zip((self.hooks.saved)(&keys)) {
                if let Some(mark) = self.marks.get_mut(&id) {
                    mark.done = saved.is_some();
                }
            }
        }

        /// Show the text of a note that was transcribed before. Returns false when there is none.
        fn show_saved(&mut self, id: u64) -> bool {
            let Some(key) = self.marks.get(&id).filter(|m| m.done).and_then(|m| m.key.clone()) else {
                return false;
            };
            let Some(note) = self.notes.iter().find(|n| n.id == id).cloned() else { return false };
            let saved = (self.hooks.saved)(&[key]).into_iter().next().flatten();
            let person = self.person(&note).unwrap_or_default();
            // Two chats can have a note of the same minute and length. Never show the wrong text.
            let Some(saved) = saved.filter(|s| person.is_empty() || s.name.starts_with(&person)) else {
                if let Some(mark) = self.marks.get_mut(&id) {
                    mark.done = false;
                }
                return false;
            };
            self.open_card(&note);
            self.source.person = person;
            self.job += 1;
            self.text.clone_from(&saved.text);
            self.show_card(NoteCard::Text { language: saved.language, text: saved.text, saved: true });
            true
        }

        /// Everything the card needs to know about its note.
        fn open_card(&mut self, note: &VoiceNote) {
            self.last = Some(note.id);
            self.card = NotePlace { id: note.id, window: self.window.0, bubble: to_rect(note.bubble) };
            self.source = NoteSource { person: String::new(), place: place(note, &self.program) };
            self.hide = hide_key(note, &self.program);
            self.open = Some(OpenCard {
                note: note.clone(),
                in_front: true,
                elsewhere_since: None,
                gone: false,
                title: window_title(WindowHandle(self.window.0)),
                looked: Instant::now(),
            });
        }

        fn show_problem(&mut self, problem: String) {
            self.problem = format!(
                "{problem}\nWhere: {}\nSteps: {}",
                self.place_for_reports(),
                self.steps.join(", ")
            );
            (self.hooks.log)(&self.problem.replace('\n', " | "));
            self.show_card(NoteCard::Problem(problem));
        }

        /// The chat and the program, but no address of a private website.
        fn place_for_reports(&self) -> String {
            let app = app_name(&self.program);
            if self.source.place == app {
                app
            } else if self.source.place.contains('.') {
                format!("another website in {app}")
            } else {
                format!("{} in {app}", self.source.place)
            }
        }

        /// How far the chat's own buttons reach: as seen, or as usual in this chat.
        fn room_beside(&self, note: &VoiceNote) -> i32 {
            self.own_buttons.get(&note.host).copied().unwrap_or_else(|| {
                // SAFETY: only reads the scaling of a window, 0 when it is gone.
                let dpi = unsafe { GetDpiForWindow(HWND(self.window.0 as *mut _)) }.max(96);
                chat_on(&note.host).map_or(0, |c| c.own_buttons * dpi as i32 / 96)
            })
        }

        fn spot(&self, note: &VoiceNote) -> NoteSpot {
            NoteSpot {
                id: note.id,
                bubble: to_rect(note.bubble),
                row: to_rect(note.row),
                others: note.others.iter().copied().map(to_rect).collect(),
                own_buttons: self.room_beside(note),
                done: self.marks.get(&note.id).is_some_and(|m| m.done),
            }
        }

        /// Remember how far the chat's own buttons reach beside a message, so that Eqho's button
        /// stands right behind the last one and does not have to move when the mouse comes near.
        fn learn_own_buttons(&mut self) {
            for note in &self.notes {
                let others: Vec<_> = note.others.iter().copied().map(to_box).collect();
                let room = room_for_own_buttons(to_box(note.bubble), to_box(note.row), &others);
                if room > 0 {
                    let seen = self.own_buttons.entry(note.host.clone()).or_default();
                    *seen = room.max(*seen);
                }
            }
        }

        fn card_button(&mut self, button: NoteCardButton) {
            match button {
                // The card says "Copied" and closes itself a moment later.
                NoteCardButton::Copy => (self.hooks.copy)(&self.text),
                NoteCardButton::OpenEqho => {
                    (self.hooks.open)();
                    self.hide_card();
                }
                NoteCardButton::HideHere => {
                    (self.hooks.hide_in)(&self.hide);
                    self.hide_card();
                }
                NoteCardButton::Report => {
                    (self.hooks.report)(&self.problem);
                    self.hide_card();
                }
                // Handled in `run` and by the overlay itself.
                NoteCardButton::Retry | NoteCardButton::Fold => {}
                NoteCardButton::Stop | NoteCardButton::Close => {
                    // A text that is still being written goes to the Audio tab only.
                    self.job += 1;
                    self.hide_card();
                }
            }
        }

        fn written(&mut self, job: u64, id: u64, result: Result<SavedNote, String>) {
            if result.is_ok()
                && let Some(mark) = self.marks.get_mut(&id)
            {
                mark.done = true;
            }
            if job != self.job {
                return;
            }
            match result {
                Ok(SavedNote { language, text, .. }) => {
                    self.text.clone_from(&text);
                    self.show_card(NoteCard::Text { language, text, saved: false });
                }
                Err(problem) => {
                    self.steps.push("could not be written down".to_owned());
                    self.show_problem(problem);
                }
            }
        }

        /// Play a note silently and have it written down. Returns false when Eqho is closing.
        fn read(&mut self, id: u64) -> bool {
            self.steps.clear();
            let Some(mut note) = self.notes.iter().find(|n| n.id == id).cloned() else {
                if self.last == Some(id) {
                    // "Try again" for a note that has left the screen.
                    self.show_problem("The note is gone. Scroll to it and click its button.".to_owned());
                }
                return true;
            };
            self.job += 1;
            self.open_card(&note);
            if let Some(reason) = (self.hooks.blocked)() {
                self.show_card(NoteCard::Blocked(reason));
                return true;
            }
            self.show(Vec::new());
            self.show_card(NoteCard::Listening);
            let key = self.key_for(&note);
            self.source.person = self.person(&note).unwrap_or_default();
            let heard = match self.listen(&mut note) {
                Heard::Sound(samples) => samples,
                Heard::Stopped => {
                    self.hide_card();
                    return true;
                }
                Heard::Quit => return false,
                Heard::Problem(problem) => {
                    self.show_problem(problem);
                    return true;
                }
            };
            let Some(samples) = normalized(heard) else {
                self.show_problem("Eqho did not hear anything.".to_owned());
                return true;
            };
            self.show_card(NoteCard::Writing);
            let (hooks, events, job) = (Arc::clone(&self.hooks), self.events.clone(), self.job);
            let person = Some(self.source.person.as_str()).filter(|p| !p.is_empty());
            let name = note_name(person, Some(&self.source.place), &app_name(&self.program));
            let _ = std::thread::Builder::new()
                .name("eqho-voice-note-text".to_owned())
                .spawn(move || {
                    let result = (hooks.transcribe)(samples, &name, &key);
                    let _ = events.send(Event::Written(job, id, result));
                });
            true
        }

        /// What this note is saved with, so that it is known again.
        fn key_for(&mut self, note: &VoiceNote) -> String {
            let known = self.finder.key(note).map(|key| full_key(note, &self.program, &key));
            let key = known.unwrap_or_else(|| {
                // Until Eqho closes, the program knows its own note.
                let earlier = self.only_now.iter().position(|(n, _)| n.id == note.id);
                if let Some(at) = earlier {
                    return self.only_now[at].1.clone();
                }
                let now = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH);
                let number = now.map_or(0, |t| t.as_millis());
                let key = full_key(note, &self.program, &format!("#{number}"));
                self.only_now.push((note.clone(), key.clone()));
                if self.only_now.len() > 20 {
                    self.only_now.remove(0);
                }
                key
            });
            self.marks.insert(
                note.id,
                Mark { key: Some(key.clone()), looks: 0, settled: true, done: false },
            );
            key
        }

        /// Who the chat with this note is with.
        fn person(&self, note: &VoiceNote) -> Option<String> {
            let chat = chat_on(&note.host)?;
            if chat.name_in_title {
                return person_in_title(&self.finder.page_title(note)?, chat);
            }
            clean_name(&self.finder.line_above_chat(note)?)
        }

        /// Press the play button, which also pauses a note that plays. Returns whether the mouse
        /// was used, which only works while nothing covers the button.
        fn press(&self, note: &mut VoiceNote, by_mouse: bool) -> windows::core::Result<bool> {
            if by_mouse {
                self.finder.refresh(note);
                if note.is_in_view() && !self.finder.is_covered(note) {
                    return note.click().map(|()| true);
                }
            }
            note.press().map(|()| false)
        }

        fn step(&mut self, start: Instant, what: &str) {
            self.steps.push(format!("{:.1} s {what}", start.elapsed().as_secs_f32()));
        }

        fn listen(&mut self, note: &mut VoiceNote) -> Heard {
            /// A note that has to be loaded first can take a moment.
            const TRY_THE_OTHER_WAY: Duration = Duration::from_secs(4);
            const GIVE_UP: Duration = Duration::from_secs(10);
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
            let mut ear = Ear::default();
            if !hush.volumes().is_empty() {
                std::thread::sleep(Duration::from_millis(150));
                ear.busy = peak(&lock(&sound)) > Ear::SILENCE;
            }
            let mut by_mouse = chat_on(&note.host).is_some_and(|c| c.needs_mouse);
            let start = Instant::now();
            if ear.busy {
                self.step(start, "the app plays something else");
            }
            by_mouse = match self.press(note, by_mouse) {
                Ok(by_mouse) => by_mouse,
                Err(e) => return problem(&e),
            };
            self.step(start, if by_mouse { "clicked" } else { "pressed" });

            // When the app was turned down, and how much was recorded by then.
            let mut hushed_at =
                (!hush.volumes().is_empty()).then(|| (Instant::now(), lock(&sound).len()));
            ear.restart(from(hushed_at));
            let mut started = false;
            let mut heard = false;
            let mut tried_both = false;
            let mut end = End::Finished;
            let mut note_ends_at = usize::MAX;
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
                    // The text of the note before this one.
                    Ok(Event::Written(job, id, result)) => self.written(job, id, result),
                    _ => {}
                }
                self.follow_card();
                if hush.update().unwrap_or(false) {
                    self.note_volumes(&hush.volumes());
                }
                if !hush.volumes().is_empty() && hushed_at.is_none() {
                    let recorded = lock(&sound).len();
                    hushed_at = Some((Instant::now(), recorded));
                    ear.restart(recorded);
                }
                if hushed_at.is_some_and(|(t, _)| t.elapsed() > Duration::from_millis(150))
                    || start.elapsed() > Duration::from_secs(4)
                {
                    speakers = None;
                }
                ear.listen(&lock(&sound));
                if !heard && ear.hears_the_note() {
                    heard = true;
                    self.step(start, "sound");
                }
                match self.finder.refresh(note) {
                    NoteState::Playing => {
                        if !started {
                            self.step(start, "plays");
                        }
                        started = true;
                    }
                    NoteState::Idle if started => break,
                    // The button never changes, but the note can be heard.
                    NoteState::Idle if heard => {
                        if ear.is_quiet(&lock(&sound), 3) {
                            break;
                        }
                    }
                    NoteState::Idle if !tried_both && start.elapsed() > TRY_THE_OTHER_WAY => {
                        tried_both = true;
                        match self.press(note, !by_mouse) {
                            Ok(way) => {
                                by_mouse = way;
                                self.step(start, if way { "clicked" } else { "pressed" });
                            }
                            Err(e) => self.step(start, &e.to_string()),
                        }
                    }
                    NoteState::Idle if start.elapsed() > GIVE_UP => {
                        self.step(start, "gave up");
                        end = End::NeverStarted;
                        break;
                    }
                    NoteState::Idle => {}
                    // Another chat was opened, but the note can go on. It ends when it is quiet.
                    NoteState::Gone if ear.is_quiet(&lock(&sound), 3) => {
                        self.step(start, "out of sight and quiet");
                        break;
                    }
                    NoteState::Gone => {}
                }
                if start.elapsed() > LONGEST_NOTE {
                    break;
                }
            }
            match end {
                End::Stopped | End::Quit
                    if self.finder.refresh(note) == NoteState::Playing || (heard && !started) =>
                {
                    let _ = self.press(note, by_mouse);
                    std::thread::sleep(Duration::from_millis(150));
                }
                End::Finished => {
                    self.step(start, "the button says it is over");
                    note_ends_at = self.wait_for_quiet(note.id, by_mouse, &mut hush, &mut ear, &sound);
                }
                _ => {}
            }
            self.step(start, "ended");
            drop(recording);
            drop(speakers);
            drop(hush);
            self.note_volumes(&[]);
            match end {
                End::Quit => Heard::Quit,
                End::Stopped => Heard::Stopped,
                End::NeverStarted => {
                    Heard::Problem("The note did not start to play.".to_owned())
                }
                End::Finished => {
                    let mut sound = lock(&sound);
                    sound.truncate(note_ends_at);
                    Heard::Sound(restored(&sound, from(hushed_at), HUSHED_VOLUME))
                }
            }
        }

        /// Keep the app turned down until it is really quiet. A chat can show that a note is over
        /// while its last words still play. Chats also like to go on with the next note: nobody
        /// asked for that one, so pause it. Returns where the asked note ends in the recording.
        fn wait_for_quiet(
            &mut self,
            played: u64,
            by_mouse: bool,
            hush: &mut AppHush,
            ear: &mut Ear,
            sound: &Mutex<Vec<f32>>,
        ) -> usize {
            /// The next note can take a moment to start.
            const AT_LEAST: Duration = Duration::from_millis(900);
            // Something else in the app that goes on must not stay silent for long.
            let at_most = Duration::from_secs(if ear.busy { 2 } else { 8 });
            let start = Instant::now();
            let mut note_ends_at = usize::MAX;
            while start.elapsed() < at_most {
                if hush.update().unwrap_or(false) {
                    self.note_volumes(&hush.volumes());
                }
                for i in 0..self.notes.len() {
                    let mut note = self.notes[i].clone();
                    if note_ends_at == usize::MAX
                        && note.id != played
                        && self.finder.refresh(&mut note) == NoteState::Playing
                    {
                        note_ends_at = lock(sound).len();
                        let _ = self.press(&mut note, by_mouse);
                    }
                }
                self.follow_card();
                ear.listen(&lock(sound));
                if start.elapsed() >= AT_LEAST && !ear.busy && ear.is_quiet(&lock(sound), 1) {
                    break;
                }
                std::thread::sleep(Duration::from_millis(50));
            }
            note_ends_at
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

    fn to_box(r: RECT) -> [i32; 4] {
        [r.left, r.top, r.right, r.bottom]
    }

    fn mouse() -> Option<POINT> {
        let mut at = POINT::default();
        // SAFETY: the out-pointer is valid for the call.
        unsafe { GetCursorPos(&mut at) }.is_ok().then_some(at)
    }

    /// The chat a note is in: a known name, the address of its website, or the program.
    fn place(note: &VoiceNote, program: &str) -> String {
        match chat_on(&note.host) {
            Some(chat) => chat.name.to_owned(),
            None if note.host.is_empty() => app_name(program),
            None => note.host.trim_start_matches("www.").to_owned(),
        }
    }

    /// What is saved to hide the button there. In a browser that is only the chat.
    fn hide_key(note: &VoiceNote, program: &str) -> String {
        if note.host.is_empty() { program.to_owned() } else { place(note, program).to_lowercase() }
    }

    /// Tells a note from all others: `Messenger 14:32 7s`.
    fn full_key(note: &VoiceNote, program: &str, key: &str) -> String {
        format!("{} {key}", place(note, program))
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
        let mut ear = Ear::default();
        let mut raw = vec![1e-5; 20_000];
        ear.listen(&raw);
        assert!(ear.hears_the_note() && !ear.is_quiet(&raw, 3));
        raw.extend(vec![1e-9; 47_000]);
        ear.listen(&raw);
        assert!(!ear.is_quiet(&raw, 3), "not three seconds yet");
        raw.extend(vec![1e-9; 1_000]);
        ear.listen(&raw);
        assert!(ear.is_quiet(&raw, 3));
    }

    #[test]
    fn a_note_is_heard_when_its_button_does_not_change() {
        let mut ear = Ear::default();
        ear.listen(&[0.0; 16_000]);
        assert!(!ear.hears_the_note());
        // Speech at the square of the lowered volume.
        ear.listen(&[[0.0; 16_000], [1.5e-8; 16_000]].concat());
        assert!(ear.hears_the_note());
        // What was loud before the app was turned down does not make the rest quiet.
        let raw = [vec![0.5; 1_000], vec![1.5e-8; 64_000]].concat();
        let mut ear = Ear::default();
        ear.listen(&raw[..1_000]);
        ear.restart(1_000);
        ear.listen(&raw);
        assert!(!ear.is_quiet(&raw, 3));
        // Music in another tab of the same browser is not the note.
        let mut ear = Ear { busy: true, ..Ear::default() };
        ear.listen(&raw);
        assert!(!ear.hears_the_note());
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
