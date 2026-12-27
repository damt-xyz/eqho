//! Full live desktop application controller (`run_desktop_app`).

use std::cell::RefCell;
use std::path::{Path, PathBuf};
use std::process::{Command, ExitCode};
use std::rc::Rc;
#[cfg(feature = "store")]
use std::rc::Weak as RcWeak;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::thread;
use std::time::{Instant, SystemTime, UNIX_EPOCH};

use damt_app::{Acquire, ErrorLog, SingleInstance, SingleInstanceGuard, install_panic_hook};
use damt_platform::{Clock, PlatformServices, SystemClock};
use eqho_core::activity::{ActivityLog, local_today};
use eqho_core::docx::{
    default_target_name_for_format, friendly_app_name_from_path, normalize_export_format,
    recommended_format_for_app, write_transcript_document,
};
use eqho_core::history::{TranscriptEntry, TranscriptHistory};
use eqho_core::modelpick::{HardwareClass, HardwareSpecs, recommend_model_for_specs};
use eqho_core::modelstore::{
    EARLIER_MODELS, MODELS, ModelEngine, is_speech_model_cached, model_info, model_engine, remove_speech_model_files,
};
use eqho_core::settings::{
    CrashReportsConsent, ExportTarget, MAX_EXPORT_TARGETS, Settings, is_english_only_model,
    supported_language_name,
};
use eqho_core::share::{CHATGPT_URL, ShareTarget, email_link, normalize_target_format};
use eqho_core::vad::MicWave;
#[cfg(feature = "store")]
use eqho_engine::coordinator::RECORDING_TOO_LONG;
use eqho_engine::coordinator::{FILE_STOPPED, clock_label};
use eqho_engine::wav_source::AUDIO_EXTENSIONS;
use eqho_engine::{DictationCoordinator, DictationSessionStats, FileTranscript, UiEventSink};
use eqho_host::downloader::download_ggml_model_cancellable;
use eqho_host::{HostError, ModelHost, ModelHostConfig};
use eqho_overlay::{
    OverlayAction, OverlayActionCallback, OverlayConfig, OverlayHandle,
};
use eqho_platform::{
    AudioBackend, AudioDeviceInfo, AudioStreamHandle, ClipboardService, GpuProbe, MemoryProbe,
    MicPrivacyProbe,
};
use eqho_ui::{
    ONBOARDING_DEMO_STILL_MS,
    DashboardWindow, DictationQuality, EqhoTray, HeaderStatusInput, ModelCardItem, ModelNoticeAction,
    SpeechLanguageTabInput, SpeechModelFilter, Theme, Tour,
    apply_settings_to_window_with_specs, blur_snapshot, blur_snapshot_strong,
    build_history_model_filter_options, build_history_rows, build_history_rows_with_trash_meta,
    build_language_options_with_favorites, build_language_sheet_rows_for_specs,
    build_model_cards_for_specs,
    build_onboarding_model_options_for_specs,
    build_transcribe_language_options, build_transcribe_model_options_for_language,
    build_transcribe_rows, check_models_after_update, chosen_speech_option,
    dashboard_window_title, update_rows,
    delivery_mode_index, delivery_mode_key,
    effective_uses_gpu, engine_backend_key, filter_history_entries_with_model,
    filter_speech_model_cards, format_active_driver_display, group_speech_model_cards,
    history_trash_days_value, keep_card_of_model_in_use, language_code_for_index_with_favorites,
    language_index_for_code_with_favorites, language_warning_text,
    EARLIER_MODEL_HINT, acknowledge_model_notice, audio_file_model_key, model_notice, model_size_label, onboarding_pill_frames, own_speech_card,
    overlay_font_family_key, overlay_font_style_key,
    overlay_monitor_key, overlay_position_key, overlay_subtitle_style_key, parse_paste_rules_text,
    parse_replacements_text,
    remove_speech_card, resolve_header_status,
    resolve_speech_language_tab, show_speech_quality_cards, split_model_cards,
    status_summary_title, switch_speech_language, switch_speech_quality, sync_activity_to_window,
    sync_export_targets_with_icons, sync_overlay_settings_to_window,
    theme_mode_key, transcribe_language_code_for_index, transcribe_language_hint_for_quality,
    transcribe_model_index_for_language, transcribe_model_key_for_language, ui_scale_value,
    ui_zoom_factor, volume_duck_key, wordmark_image,
};
use slint::{ComponentHandle, Model, ModelRc, SharedString, VecModel};

use crate::assets::{
    LOGO_64_DARK, LOGO_64_WHITE, build_tray_icon_rgba, decode_png_rgba, rgba_to_slint_image,
};
use crate::crash_card::{CrashCardDeps, DemoCrashCard};
use crate::file_queue::{self, FileQueue};
use crate::license::{DemoLicense, demo_license_is_honoured};
#[cfg(feature = "store")]
use crate::license::{
    DEMO_PRICE_LABEL, LICENSE_CACHE_FILE_NAME, LicenseState, STORE_FEATURE_ENABLED,
    StoreLicenseTexts, demo_license_state,
};
#[cfg(feature = "store")]
use eqho_core::quota::{QUOTA_FILE_NAME, WeeklyQuotaSnapshot, WeeklyQuotaStore};
use crate::open_requests;
use crate::paths::{
    RuntimePaths, available_disk_bytes, resolve_dll_dir, resolve_onnx_dll_dir,
    resolve_runtime_paths, resolve_theme_is_dark,
};

const SINGLE_INSTANCE_ID: &str = "xyz.damt.eqho";

/// Says whether the rows on the screen have to be shown anew.
type HistoryChange = Box<dyn FnOnce(&TranscriptHistory) -> bool + Send>;

/// Changes the history one after the other, away from the window. Writing it can take seconds
/// while the disk is busy.
struct HistoryWorker {
    changes: Option<std::sync::mpsc::Sender<HistoryChange>>,
    thread: Option<thread::JoinHandle<()>>,
}

impl HistoryWorker {
    /// `changed` is called after every change that shows.
    fn start(history: TranscriptHistory, changed: impl Fn() + Send + 'static) -> Self {
        let (changes, todo) = std::sync::mpsc::channel::<HistoryChange>();
        let thread = thread::Builder::new()
            .name("eqho-history".into())
            .spawn(move || {
                for change in todo {
                    if change(&history) {
                        changed();
                    }
                }
            })
            .ok();
        Self {
            changes: Some(changes),
            thread,
        }
    }

    fn change(&self, change: impl FnOnce(&TranscriptHistory) -> bool + Send + 'static) {
        if let Some(changes) = &self.changes {
            let _ = changes.send(Box::new(change));
        }
    }

    /// Wait until every change is on the disk.
    fn finish(&mut self) {
        self.changes = None;
        if let Some(thread) = self.thread.take() {
            let _ = thread.join();
        }
    }
}

fn read_speech_model_filter(dash: &DashboardWindow) -> SpeechModelFilter {
    SpeechModelFilter {
        lang_mode: dash.get_filter_lang_mode(),
        quality_compact: dash.get_filter_q_compact(),
        quality_fast: dash.get_filter_q_fast(),
        quality_balanced: dash.get_filter_q_balanced(),
        quality_best: dash.get_filter_q_best(),
        downloaded_only: dash.get_filter_downloaded_only(),
        compatible_only: dash.get_filter_compatible_only(),
    }
}

fn apply_grouped_speech_models(
    dash: &DashboardWindow,
    filtered: Vec<ModelCardItem>,
    prefer_cpu: bool,
) {
    let group_mode = dash.get_speech_group_mode();
    let grouped = group_speech_model_cards(filtered.clone(), group_mode, prefer_cpu);
    let (gpu_cards, cpu_cards) = split_model_cards(filtered);
    dash.set_prefer_cpu_models(prefer_cpu);
    dash.set_gpu_models(ModelRc::new(VecModel::from(gpu_cards)));
    dash.set_cpu_models(ModelRc::new(VecModel::from(cpu_cards)));

    let slot = |idx: usize| -> (SharedString, ModelRc<ModelCardItem>) {
        if let Some((title, items)) = grouped.get(idx) {
            (title.as_str().into(), ModelRc::new(VecModel::from(items.clone())))
        } else {
            ("".into(), ModelRc::new(VecModel::from(Vec::new())))
        }
    };
    let (t1, m1) = slot(0);
    let (t2, m2) = slot(1);
    let (t3, m3) = slot(2);
    let (t4, m4) = slot(3);
    dash.set_speech_g1_title(t1);
    dash.set_speech_g1_models(m1);
    dash.set_speech_g2_title(t2);
    dash.set_speech_g2_models(m2);
    dash.set_speech_g3_title(t3);
    dash.set_speech_g3_models(m3);
    dash.set_speech_g4_title(t4);
    dash.set_speech_g4_models(m4);
}

fn sync_history_model_filter_and_filter(
    dash: &DashboardWindow,
    entries: &[eqho_core::history::TranscriptEntry],
) -> Vec<eqho_core::history::TranscriptEntry> {
    let prev_opts = dash.get_history_model_options();
    let prev_idx = dash.get_history_model_index();
    let prev_label = usize::try_from(prev_idx)
        .ok()
        .and_then(|i| prev_opts.row_data(i))
        .map(|s| s.to_string())
        .unwrap_or_default();

    let options = build_history_model_filter_options(entries);
    let new_idx = if prev_label.is_empty() {
        0
    } else {
        options
            .iter()
            .position(|opt| opt.eq_ignore_ascii_case(&prev_label))
            .unwrap_or(0)
    };
    let selected_label = options.get(new_idx).cloned().unwrap_or_default();
    let slint_opts: Vec<SharedString> = options.into_iter().map(Into::into).collect();
    dash.set_history_model_options(ModelRc::new(VecModel::from(slint_opts)));
    dash.set_history_model_index(new_idx as i32);

    let query = dash.get_history_query().to_string();
    let period = dash.get_history_period_index();
    filter_history_entries_with_model(entries, &query, period, &selected_label, now_epoch_secs())
}

#[cfg(all(windows, feature = "store"))]
const STARTUP_TASK_ID: &str = "EqhoStartup";

#[cfg(windows)]
type EqhoPlatformImpl = eqho_platform_win::WinEqhoPlatform;
#[cfg(target_os = "linux")]
type EqhoPlatformImpl = eqho_platform_linux::LinuxEqhoPlatform;
#[cfg(target_os = "macos")]
type EqhoPlatformImpl = eqho_platform_macos::MacEqhoPlatform;
#[cfg(not(any(windows, target_os = "linux", target_os = "macos")))]
type EqhoPlatformImpl = eqho_platform::UnsupportedEqhoPlatform;

#[cfg(windows)]
type DamtPlatformImpl = damt_platform_win::WinPlatform;
#[cfg(target_os = "linux")]
type DamtPlatformImpl = damt_platform_linux::LinuxPlatform;
#[cfg(target_os = "macos")]
type DamtPlatformImpl = damt_platform_macos::MacPlatform;
#[cfg(not(any(windows, target_os = "linux", target_os = "macos")))]
type DamtPlatformImpl = damt_platform::Unsupported;

fn build_damt_platform(is_isolated: bool, error_log: &ErrorLog) -> DamtPlatformImpl {
    #[cfg(windows)]
    {
        let mut win_platform = damt_platform_win::WinPlatform::new("Eqho");
        #[cfg(feature = "store")]
        {
            win_platform = win_platform.with_startup_task_id(STARTUP_TASK_ID);
        }
        if !is_isolated {
            let notifier = damt_platform_win::WinNotifier::new(
                SINGLE_INSTANCE_ID,
                "Eqho",
                "Eqho",
                crate::assets::LOGO_32_WHITE,
            );
            win_platform = win_platform.with_notifier(notifier);
        }
        #[cfg(feature = "store")]
        if !is_isolated {
            use damt_platform::{SessionEvent, SessionEventSource};
            let dispatch_log = error_log.clone();
            win_platform.session().start(Box::new(move |event| {
                if event == SessionEvent::Resumed
                    && let Err(err) = slint::invoke_from_event_loop(store_license::refresh)
                {
                    dispatch_log.log_error("session_event_dispatch", &err);
                }
            }));
        }
        #[cfg(not(feature = "store"))]
        let _ = error_log;
        win_platform
    }
    #[cfg(target_os = "linux")]
    {
        let _ = error_log;
        let mut linux_platform = damt_platform_linux::LinuxPlatform::new("Eqho");
        if !is_isolated {
            linux_platform = linux_platform
                .with_notifier(damt_platform_linux::LinuxNotifier::new("Eqho", "eqho"));
        }
        linux_platform
    }
    #[cfg(target_os = "macos")]
    {
        let _ = error_log;
        let mut mac_platform = damt_platform_macos::MacPlatform::new(SINGLE_INSTANCE_ID);
        if !is_isolated {
            mac_platform = mac_platform.with_notifier(damt_platform_macos::MacNotifier);
        }
        mac_platform
    }
    #[cfg(not(any(windows, target_os = "linux", target_os = "macos")))]
    {
        let _ = (is_isolated, error_log);
        damt_platform::Unsupported
    }
}

#[cfg(feature = "store")]
fn raw_win32_hwnd(window: &slint::Window) -> Option<isize> {
    #[cfg(windows)]
    {
        use raw_window_handle::{HasWindowHandle, RawWindowHandle};
        use slint::winit_030::WinitWindowAccessor;
        window
            .with_winit_window(|winit_win| {
                let raw = winit_win.window_handle().ok()?;
                match raw.as_raw() {
                    RawWindowHandle::Win32(win32) => Some(win32.hwnd.get()),
                    _ => None,
                }
            })
            .flatten()
    }
    #[cfg(not(windows))]
    {
        let _ = window;
        None
    }
}

fn detect_hardware_specs(
    platform: &(impl GpuProbe + MemoryProbe),
) -> (HardwareSpecs, Option<String>) {
    const MIN_VRAM: u64 = 2 * 1024 * 1024 * 1024;
    let best_gpu = platform
        .list_adapters()
        .into_iter()
        .filter(|a| a.dedicated_video_memory_bytes >= MIN_VRAM)
        .max_by_key(|a| a.dedicated_video_memory_bytes);
    let (gpu_vram_mb, gpu_name) = match best_gpu {
        Some(adapter) => (
            adapter.dedicated_video_memory_bytes / (1024 * 1024),
            Some(adapter.name),
        ),
        None => (0, None),
    };
    let cpu_threads = default_cpu_threads();
    let cpu_fast_simd = platform.cpu_has_avx2() || cfg!(target_arch = "aarch64");
    let available_ram_mb = platform.free_memory_mb();
    let total_ram_mb = platform.total_memory_mb();
    let specs = HardwareSpecs {
        gpu_vram_mb,
        cpu_threads,
        cpu_fast_simd,
        available_ram_mb,
        total_ram_mb,
    };
    (specs, gpu_name)
}

fn default_cpu_threads() -> u32 {
    std::thread::available_parallelism()
        .map(|n| n.get() as u32)
        .unwrap_or(4)
        .clamp(1, 32)
}

fn format_trash_retention_label(days: i32) -> String {
    if days <= 0 {
        "Recently Deleted items stay until emptied".to_owned()
    } else {
        format!("Recently Deleted auto-clears after {days} days")
    }
}

fn cached_model_keys(model_dir: &Path) -> Vec<&'static str> {
    MODELS
        .iter()
        .map(|m| m.key)
        .chain(EARLIER_MODELS.iter().map(|m| m.0))
        .filter(|key| is_speech_model_cached(model_dir, key))
        .collect()
}

fn now_epoch_secs() -> f64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs_f64())
        .unwrap_or(0.0)
}

#[derive(Debug, Clone)]
struct UiSyncSnapshot {
    is_dictating: bool,
    dictation_allowed: bool,
    has_mic: bool,
    transcribing_file: bool,
    recovery_text: Option<String>,
    recovery_paste_target: Option<String>,
    downloading_key: Option<String>,
    loading_key: Option<String>,
    download_progress: f32,
    download_detail: String,
    download_done_key: Option<String>,
    download_error_key: Option<String>,
    ready_key: Option<String>,
    dismissed_speech_notice_key: Option<String>,
    hotkey: String,
    light_taskbar: bool,
}

/// Sync the Language tab (speech cards, contextual NoticeBox, grouped Downloaded list,
/// searchable LanguagePickerSheet, and General tab's summary row) onto `dash`.
fn sync_language_tab_to_dash(
    dash: &DashboardWindow,
    settings: &Settings,
    snap: &UiSyncSnapshot,
    cached: &[&str],
    specs: HardwareSpecs,
) {
    let model_dir = settings.resolve_model_dir();
    let free_storage_bytes = available_disk_bytes(&model_dir);

    let speech_state = resolve_speech_language_tab(&SpeechLanguageTabInput {
        language_code: &settings.language,
        language_scripts: &settings.language_scripts,
        stored_quality: &settings.dictation_quality,
        active_model_key: &settings.model_size,
        cached_keys: cached,
        downloading_key: snap.downloading_key.as_deref(),
        loading_key: snap.loading_key.as_deref(),
        download_progress: snap.download_progress,
        download_detail: &snap.download_detail,
        error_key: snap.download_error_key.as_deref(),
        ready_key: snap.ready_key.as_deref(),
        free_storage_bytes,
        specs,
        engine_backend: &settings.engine_backend,
        owned_cards: &settings.downloaded_cards,
        recent_languages: &settings.recent_languages,
        dismissed_notice_key: snap.dismissed_speech_notice_key.as_deref(),
    });
    dash.set_lang_own_name(speech_state.own_name.into());
    dash.set_lang_english_name(speech_state.english_name.into());
    update_rows(&dash.get_language_script_options(), speech_state.script_options, |rows| {
        dash.set_language_script_options(rows);
    });
    dash.set_general_quality_summary(speech_state.general_summary_quality.into());
    show_speech_quality_cards(dash, speech_state.cards);
    dash.set_speech_notice(speech_state.notice);
    update_rows(&dash.get_downloaded_speech_items(), speech_state.downloaded, |rows| {
        dash.set_downloaded_speech_items(rows);
    });

    let query = dash.get_language_sheet_query().to_string();
    let sheet_rows = build_language_sheet_rows_for_specs(
        &settings.language,
        &settings.favorite_languages,
        &query,
        specs,
        &settings.engine_backend,
    );
    update_rows(&dash.get_language_sheet_rows(), sheet_rows, |rows| dash.set_language_sheet_rows(rows));

    let header_status = resolve_header_status(&HeaderStatusInput {
        has_mic: snap.has_mic,
        any_model_installed: !cached.is_empty(),
        is_dictating: snap.is_dictating,
        transcribing_file: snap.transcribing_file,
        downloading_key: snap.downloading_key.as_deref(),
        download_progress: snap.download_progress,
        loading_key: snap.loading_key.as_deref(),
        active_model_key: &settings.model_size,
        chosen_model_key: &speech_state.chosen_model_key,
        download_error_key: snap.download_error_key.as_deref(),
    });
    dash.set_header_status(header_status);
}

/// Thread-safe bridge from `DictationCoordinator` (and background download threads)
/// to the Slint UI thread.
struct AppUiSink {
    overlay: Arc<OverlayHandle>,
    overlay_preview_shown: Arc<AtomicBool>,
    damt_platform: Arc<DamtPlatformImpl>,
    error_log: ErrorLog,
    tray_weak: slint::Weak<EqhoTray>,
    dash_weak: Arc<Mutex<Option<slint::Weak<DashboardWindow>>>>,
    snapshot: Arc<Mutex<UiSyncSnapshot>>,
    history: TranscriptHistory,
    activity: ActivityLog,
    settings: Arc<Mutex<Settings>>,
    hw_specs: HardwareSpecs,
    /// Audio files on their way to the user interface thread.
    file_inbox: Mutex<Vec<PathBuf>>,
    /// A refresh of the models is on its way to the window. Another one would only show the same,
    /// and on a busy computer they would pile up until the window stops answering.
    models_refresh_waiting: Arc<AtomicBool>,
}

impl AppUiSink {
    /// Run `f` with the main window on the user interface thread.
    fn with_dashboard(&self, f: impl FnOnce(DashboardWindow) + Send + 'static) {
        let weak = self
            .dash_weak
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone();
        if let Some(weak) = weak {
            let _ = slint::invoke_from_event_loop(move || {
                if let Some(dash) = weak.upgrade() {
                    f(dash);
                }
            });
        }
    }

    fn show_file_drag(&self, active: bool) {
        self.with_dashboard(move |d| d.set_file_drag_active(active && !d.get_onboarding_active()));
    }

    /// Files dropped on the window. During the first setup nothing happens with them.
    fn drop_files(self: &Arc<Self>, files: Vec<PathBuf>) {
        let ui = Arc::clone(self);
        self.with_dashboard(move |d| {
            d.set_file_drag_active(false);
            if !d.get_onboarding_active() {
                ui.deliver_files(files);
            }
        });
    }

    /// Hand audio files to the Audio tab, from any thread.
    fn deliver_files(&self, files: Vec<PathBuf>) {
        self.file_inbox
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .extend(files);
        self.with_dashboard(|d| d.invoke_audio_files_arrived());
    }

    /// Eqho was started again: show the window and take the files that start brought along.
    fn answer_second_start(self: &Arc<Self>, config_dir: &Path) {
        self.open_with_files(open_requests::collect(config_dir));
    }

    /// Bring the main window to the front, create it if needed, and transcribe `files`.
    fn open_with_files(self: &Arc<Self>, files: Vec<PathBuf>) {
        let ui = Arc::clone(self);
        let _ = slint::invoke_from_event_loop(move || {
            let open = ui
                .dash_weak
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .as_ref()
                .and_then(slint::Weak::upgrade);
            if let Some(dash) = open {
                present_dashboard(&dash);
            } else if let Some(tray) = ui.tray_weak.upgrade() {
                tray.invoke_open_dashboard();
            }
            if !files.is_empty() {
                ui.deliver_files(files);
            }
        });
    }

    /// Show the current numbers in the "Your activity" section.
    fn refresh_activity(&self) {
        let dash_weak_opt = self
            .dash_weak
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone();
        if let Some(dash_weak) = dash_weak_opt {
            let summary = self.activity.summary(local_today());
            let _ = slint::invoke_from_event_loop(move || {
                if let Some(dash) = dash_weak.upgrade() {
                    sync_activity_to_window(&dash, &summary);
                }
            });
        }
    }

    fn refresh_tray(&self) {
        let tray_weak = self.tray_weak.clone();
        let snap = self
            .snapshot
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone();
        let _ = slint::invoke_from_event_loop(move || {
            if let Some(tray) = tray_weak.upgrade() {
                tray.set_is_dictating(snap.is_dictating);
                tray.set_dictation_allowed(snap.dictation_allowed);
                tray.set_toggle_label(
                    if snap.is_dictating {
                        "Stop Dictation"
                    } else {
                        "Start Dictation"
                    }
                    .into(),
                );
                tray.set_has_recovery(snap.recovery_text.is_some());
                let tooltip = if snap.dictation_allowed {
                    status_summary_title(snap.is_dictating, &snap.hotkey)
                } else {
                    "Your trial has ended.".to_owned()
                };
                tray.set_tray_tooltip(tooltip.into());
                if let Ok((w, h, rgba)) = build_tray_icon_rgba(snap.light_taskbar, snap.is_dictating) {
                    tray.set_tray_icon(rgba_to_slint_image(w, h, &rgba));
                }
            }
        });
    }

    fn refresh_models_in_dash(&self) {
        let dash_weak_opt = self
            .dash_weak
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone();
        let Some(dash_weak) = dash_weak_opt else {
            return;
        };
        if self.models_refresh_waiting.swap(true, Ordering::AcqRel) {
            return;
        }
        let waiting = Arc::clone(&self.models_refresh_waiting);
        let snapshot = Arc::clone(&self.snapshot);
        let settings = Arc::clone(&self.settings);
        let specs = self.hw_specs;
        let _ = slint::invoke_from_event_loop(move || {
            // From here on a new change needs a new refresh, this one reads the state now.
            waiting.store(false, Ordering::Release);
            let snap = snapshot.lock().unwrap_or_else(|e| e.into_inner()).clone();
            let settings = settings.lock().unwrap_or_else(|e| e.into_inner()).clone();
            if let Some(dash) = dash_weak.upgrade() {
                let model_dir = settings.resolve_model_dir();
                let cached = cached_model_keys(&model_dir);
                let cards = build_model_cards_for_specs(
                    &settings.model_size,
                    &cached,
                    snap.downloading_key.as_deref(),
                    snap.loading_key.as_deref(),
                    snap.download_progress,
                    &snap.download_detail,
                    snap.download_error_key.as_deref(),
                    specs,
                    &settings.language,
                );
                let total_speech = cards.len() as i32;
                let filter = read_speech_model_filter(&dash);
                let filtered = filter_speech_model_cards(cards, filter, &settings.language);
                dash.set_current_language_name(
                    supported_language_name(&settings.language)
                        .unwrap_or("English")
                        .into(),
                );
                dash.set_total_speech_count(total_speech);
                let prefer_cpu = !eqho_ui::effective_uses_gpu(&settings.engine_backend, specs);
                apply_grouped_speech_models(&dash, filtered, prefer_cpu);
                sync_onboarding_downloads(&dash, &snap, &cached);
                eqho_ui::sync_quality_picker_to_window_for_engine(
                    &dash,
                    &settings.language,
                    &settings.model_size,
                    &cached,
                    snap.downloading_key.as_deref(),
                    snap.loading_key.as_deref(),
                    snap.download_progress,
                    &snap.download_detail,
                    snap.download_error_key.as_deref(),
                    specs,
                    &settings.engine_backend,
                );
                sync_language_tab_to_dash(&dash, &settings, &snap, &cached, specs);
                dash.set_language_warning(
                    language_warning_text(&settings.language, &settings.model_size)
                        .into(),
                );
                dash.set_window_title(
                    dashboard_window_title(snap.is_dictating).into(),
                );
            }
        });
    }
    fn clear_cancelled_download(&self, model_key: &str) {
        {
            let mut snap = self.snapshot.lock().unwrap_or_else(|e| e.into_inner());
            if snap.downloading_key.as_deref() == Some(model_key) {
                snap.downloading_key = None;
                snap.download_progress = 0.0;
                snap.download_detail.clear();
                snap.download_error_key = None;
            }
        }
        self.refresh_models_in_dash();
        let dash_weak_opt = self
            .dash_weak
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone();
        if let Some(dash_weak) = dash_weak_opt {
            let _ = slint::invoke_from_event_loop(move || {
                if let Some(dash) = dash_weak.upgrade() {
                    dash.set_bg_download_active(false);
                    dash.set_bg_download_error(false);
                    dash.set_bg_download_detail("".into());
                }
            });
        }
    }

    fn set_step6_hint(&self, text: &str) {
        let dash_weak_opt = self
            .dash_weak
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone();
        if let Some(dash_weak) = dash_weak_opt {
            let owned = text.to_owned();
            let _ = slint::invoke_from_event_loop(move || {
                if let Some(dash) = dash_weak.upgrade()
                    && dash.get_onboarding_active()
                    && dash.get_onboarding_step() == ONBOARDING_TRY_PAGE
                {
                    dash.set_onboarding_try_hint(owned.into());
                }
            });
        }
    }

    fn append_step6_text(&self, text: &str, hint: Option<&str>, skip_if_box_focused: bool) {
        if text.trim().is_empty() {
            return;
        }
        let dash_weak_opt = self
            .dash_weak
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone();
        if let Some(dash_weak) = dash_weak_opt {
            let owned = text.to_owned();
            let hint_owned = hint.map(str::to_owned);
            let _ = slint::invoke_from_event_loop(move || {
                if let Some(dash) = dash_weak.upgrade()
                    && dash.get_onboarding_active()
                    && dash.get_onboarding_step() == ONBOARDING_TRY_PAGE
                {
                    if !(skip_if_box_focused && dash.get_onboarding_try_focused()) {
                        let cur = dash.get_onboarding_try_text().to_string();
                        if let Some(next) = merge_step6_text(&cur, &owned) {
                            dash.set_onboarding_try_text(next.into());
                        }
                    }
                    if let Some(h) = hint_owned {
                        dash.set_onboarding_try_hint(h.into());
                    }
                }
            });
        }
    }
}

/// Merge a fallback dictation chunk into the Onboarding Step 6 try-box without introducing
/// double spaces or duplicating text already pasted into the box.
pub(crate) fn merge_step6_text(current: &str, chunk: &str) -> Option<String> {
    let clean_chunk = chunk.trim();
    if clean_chunk.is_empty() {
        return None;
    }
    let norm_cur = normalize_single_spaces(current);
    let norm_chunk = normalize_single_spaces(clean_chunk);
    if !norm_cur.is_empty() && (norm_cur.ends_with(&norm_chunk) || norm_cur.contains(&norm_chunk)) {
        return None;
    }
    let cur_trimmed = current.trim_end();
    let next = if cur_trimmed.is_empty() {
        clean_chunk.to_owned()
    } else {
        format!("{cur_trimmed} {clean_chunk}")
    };
    Some(next)
}

fn normalize_single_spaces(s: &str) -> String {
    s.split_whitespace().collect::<Vec<_>>().join(" ")
}

impl UiEventSink for AppUiSink {
    fn show_overlay(&self, text: &str) {
        self.overlay_preview_shown.store(false, Ordering::Release);
        self.overlay.set_finishing(false);
        self.overlay.set_warning(false);
        self.overlay.show(text);
        self.set_step6_hint(text);
    }

    fn update_overlay_text(&self, text: &str) {
        if text == "Writing it down…" {
            self.overlay.set_finishing(true);
        }
        self.overlay.update_text(text);
        self.set_step6_hint(text);
    }

    fn set_overlay_level(&self, level: f32) {
        self.overlay.set_level(level);
    }

    fn set_overlay_waveform(&self, loud: f32, tone: f32) {
        self.overlay.set_waveform(loud, tone);
    }

    fn set_overlay_warning(&self, active: bool) {
        self.overlay.set_warning(active);
    }

    fn hide_overlay(&self) {
        self.overlay.set_finishing(false);
        self.overlay.set_warning(false);
        self.overlay.hide();
        let dash_weak_opt = self
            .dash_weak
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone();
        if let Some(dash_weak) = dash_weak_opt {
            let _ = slint::invoke_from_event_loop(move || {
                if let Some(dash) = dash_weak.upgrade()
                    && dash.get_onboarding_active()
                    && dash.get_onboarding_step() == ONBOARDING_TRY_PAGE
                {
                    let cur = dash.get_onboarding_try_hint().to_string();
                    if matches!(
                        cur.as_str(),
                        "Listening..." | "Loading model…" | "Writing it down…"
                    ) {
                        dash.set_onboarding_try_hint("".into());
                    }
                }
            });
        }
    }

    fn set_tray_active(&self, active: bool) {
        {
            let mut snap = self.snapshot.lock().unwrap_or_else(|e| e.into_inner());
            snap.is_dictating = active;
        }
        self.refresh_tray();
        self.refresh_models_in_dash();
        let dash_weak_opt = self
            .dash_weak
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone();
        if let Some(dash_weak) = dash_weak_opt {
            let _ = slint::invoke_from_event_loop(move || {
                if let Some(dash) = dash_weak.upgrade() {
                    dash.set_onboarding_is_dictating(active);
                    dash.set_window_title(dashboard_window_title(active).into());
                }
            });
        }
    }

    fn notify(&self, message: &str) {
        self.error_log.log(Some("notify"), message);
        let _ = self.damt_platform.notifier().notify("Eqho", message);
        self.set_step6_hint(message);
    }

    fn on_model_progress(&self, model_key: &str, message: &str, fraction: Option<f32>) {
        let lower = message.to_ascii_lowercase();
        let is_load_error = lower.starts_with("load failed");
        let is_error = !is_load_error && lower.contains("failed");
        let is_ready = message.eq_ignore_ascii_case("ready");
        let is_loading = !is_error
            && !is_load_error
            && !is_ready
            && lower.contains("loading")
            && !lower.contains("downloading");
        let is_downloading = !is_error
            && !is_load_error
            && !is_ready
            && !is_loading
            && (lower.contains("downloading") || fraction.is_some());
        let clamped_frac = fraction.map(|f| f.clamp(0.0, 1.0));

        let (progress_val, detail_text) = {
            let mut snap = self.snapshot.lock().unwrap_or_else(|e| e.into_inner());
            if is_load_error {
                if snap.loading_key.as_deref() == Some(model_key) {
                    snap.loading_key = None;
                }
                if snap.downloading_key.as_deref() == Some(model_key) {
                    snap.downloading_key = None;
                }
                (snap.download_progress, message.to_owned())
            } else if is_error {
                snap.downloading_key = None;
                snap.loading_key = None;
                snap.download_done_key = None;
                snap.download_error_key = Some(model_key.to_owned());
                snap.download_detail = message.to_owned();
                (0.0_f32, message.to_owned())
            } else if is_ready {
                if snap.downloading_key.as_deref() == Some(model_key) {
                    snap.downloading_key = None;
                }
                if snap.loading_key.as_deref() == Some(model_key) {
                    snap.loading_key = None;
                }
                snap.download_progress = 1.0;
                snap.download_error_key = None;
                snap.download_done_key = Some(model_key.to_owned());
                snap.download_detail = "Ready".to_owned();
                (1.0_f32, "Ready".to_owned())
            } else if is_loading {
                if snap.downloading_key.as_deref() == Some(model_key) {
                    snap.downloading_key = None;
                }
                snap.loading_key = Some(model_key.to_owned());
                (1.0_f32, message.to_owned())
            } else if is_downloading {
                snap.downloading_key = Some(model_key.to_owned());
                if snap.loading_key.as_deref() == Some(model_key) {
                    snap.loading_key = None;
                }
                if let Some(frac) = clamped_frac {
                    snap.download_progress = frac;
                }
                snap.download_error_key = None;
                snap.download_done_key = None;
                snap.download_detail = message.to_owned();
                (snap.download_progress, message.to_owned())
            } else {
                (snap.download_progress, message.to_owned())
            }
        };
        self.refresh_models_in_dash();

        let dash_weak_opt = self
            .dash_weak
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone();
        if let Some(dash_weak) = dash_weak_opt {
            let pct = (progress_val * 100.0).round().clamp(0.0, 100.0) as i32;
            let bg_active = is_downloading;
            let ready_key = model_key.to_owned();
            let _ = slint::invoke_from_event_loop(move || {
                if let Some(dash) = dash_weak.upgrade() {
                    if !is_loading {
                        dash.set_bg_download_active(bg_active);
                        dash.set_bg_download_done(is_ready);
                        dash.set_bg_download_error(is_error);
                        dash.set_bg_download_progress(progress_val);
                        dash.set_bg_download_pct(pct);
                        dash.set_bg_download_detail(detail_text.into());
                    }
                    if is_ready && dash.get_onboarding_selected_model() == ready_key.as_str() {
                        dash.set_onboarding_model_cached(true);
                        dash.set_onboarding_model_ready(true);
                        dash.set_onboarding_model_loading(false);
                    }
                }
            });
        }
    }

    fn on_recovery_available(&self, text: Option<&str>) {
        self.on_recovery_available_with_target(text, None);
    }

    fn on_recovery_available_with_target(&self, text: Option<&str>, previous_app: Option<&str>) {
        let target_owned = text.and_then(|_| {
            previous_app
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(str::to_owned)
        });
        {
            let mut snap = self.snapshot.lock().unwrap_or_else(|e| e.into_inner());
            snap.recovery_text = text.map(str::to_owned);
            snap.recovery_paste_target = target_owned.clone();
        }
        self.refresh_tray();

        let dash_weak_opt = self
            .dash_weak
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone();

        if let Some(t) = text {
            // Check whether Onboarding Step 6 ("Try dictating here") is active; if so, populate
            // the onboarding test box quietly without surfacing a floating recovery card over it.
            let overlay = Arc::clone(&self.overlay);
            if let Some(dash_weak) = dash_weak_opt {
                let txt_for_ui = t.to_owned();
                let target_for_ui = target_owned.unwrap_or_default();
                let _ = slint::invoke_from_event_loop(move || {
                    if let Some(dash) = dash_weak.upgrade() {
                        if dash.get_onboarding_active() && dash.get_onboarding_step() == ONBOARDING_TRY_PAGE {
                            let cur = dash.get_onboarding_try_text().to_string();
                            if let Some(next) = merge_step6_text(&cur, &txt_for_ui) {
                                dash.set_onboarding_try_text(next.into());
                            }
                            dash.set_onboarding_try_hint(
                                "It worked. Try another sentence, or continue.".into(),
                            );
                            overlay.hide_recovery();
                            return;
                        }
                        dash.set_recovery_text(txt_for_ui.clone().into());
                        dash.set_recovery_paste_target(target_for_ui.clone().into());
                    }
                    let tgt = (!target_for_ui.is_empty()).then_some(target_for_ui.as_str());
                    overlay.show_recovery_with_target(&txt_for_ui, tgt);
                });
            } else {
                self.overlay
                    .show_recovery_with_target(t, target_owned.as_deref());
            }
        } else {
            self.overlay.hide_recovery();
            if let Some(dash_weak) = dash_weak_opt {
                let _ = slint::invoke_from_event_loop(move || {
                    if let Some(dash) = dash_weak.upgrade() {
                        dash.set_recovery_text("".into());
                        dash.set_recovery_paste_target("".into());
                    }
                });
            }
        }
    }

    fn on_dictation_committed(&self, text: &str) {
        self.append_step6_text(
            text,
            Some("It worked. Try another sentence, or continue."),
            true,
        );
    }

    fn on_dictation_text(&self, text: &str, duration_secs: f64) {
        self.activity
            .record_dictation(text, duration_secs, local_today());
        self.refresh_activity();
    }

    fn on_dictation_finished(&self, stats: &DictationSessionStats) {
        crate::usage_stats::record_dictation(stats);
        #[cfg(feature = "store")]
        {
            let secs = stats.duration_secs;
            if secs > 0.0 {
                let _ = slint::invoke_from_event_loop(move || {
                    store_license::record_usage_secs(secs);
                });
            }
        }
    }

    fn on_history_changed(&self) {
        let dash_weak_opt = self
            .dash_weak
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone();
        let Some(dash_weak) = dash_weak_opt else {
            return;
        };
        let active_entries = self.history.read_all();
        let trash_entries = self.history.read_trash();
        let retention_days = self
            .settings
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .history_trash_days;
        let _ = slint::invoke_from_event_loop(move || {
            if let Some(dash) = dash_weak.upgrade() {
                show_history(&dash, &active_entries, &trash_entries, retention_days);
            }
        });
    }

    fn on_settings_changed(&self, updated: &Settings) {
        {
            *self.settings.lock().unwrap_or_else(|e| e.into_inner()) = updated.clone();
        }
        self.overlay.update_session_meta(
            &updated.language,
            &updated.delivery_mode,
            updated.overlay_controls_pinned,
            updated.recent_languages.clone(),
            updated.favorite_languages.clone(),
        );
        let dash_weak_opt = self
            .dash_weak
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone();
        if let Some(dash_weak) = dash_weak_opt {
            let lang = updated.language.clone();
            let favorites = updated.favorite_languages.clone();
            let model_size = updated.model_size.clone();
            let delivery = updated.delivery_mode.clone();
            let controls_enabled = updated.overlay_controls_enabled;
            let controls_pinned = updated.overlay_controls_pinned;
            let _ = slint::invoke_from_event_loop(move || {
                if let Some(dash) = dash_weak.upgrade() {
                    dash.set_language_options(ModelRc::new(VecModel::from(
                        build_language_options_with_favorites(&favorites),
                    )));
                    dash.set_language_index(language_index_for_code_with_favorites(
                        &lang, &favorites,
                    ));
                    dash.set_language_warning(
                        language_warning_text(&lang, &model_size).into(),
                    );
                    dash.set_delivery_mode_index(delivery_mode_index(&delivery));
                    dash.set_overlay_controls_enabled(controls_enabled);
                    dash.set_overlay_controls_pinned(controls_pinned);
                }
            });
        }
        self.refresh_models_in_dash();
    }
}

const OVERLAY_PREVIEW_TEXT: &str =
    "Live preview: drag any slider to tune pill size, transparency, and text.";

struct AppController {
    settings: Arc<Mutex<Settings>>,
    settings_path: PathBuf,
    config_dir: PathBuf,
    history: TranscriptHistory,
    history_worker: HistoryWorker,
    coordinator: DictationCoordinator,
    overlay: Arc<OverlayHandle>,
    overlay_preview_shown: Arc<AtomicBool>,
    overlay_preview_timer: slint::Timer,
    platform: Arc<EqhoPlatformImpl>,
    damt_platform: Arc<DamtPlatformImpl>,
    hw_specs: HardwareSpecs,
    hw_class: HardwareClass,
    gpu_name: Option<String>,
    dashboard: Option<DashboardWindow>,
    dash_weak: Arc<Mutex<Option<slint::Weak<DashboardWindow>>>>,
    snapshot: Arc<Mutex<UiSyncSnapshot>>,
    mic_devices: Vec<AudioDeviceInfo>,
    mic_test_stream: Option<Box<dyn AudioStreamHandle>>,
    hotkey_ok: bool,
    is_isolated: bool,
    hotkey_capture_cancel: Option<Arc<AtomicBool>>,
    download_cancel: Option<Arc<AtomicBool>>,
    error_log: ErrorLog,
    ui_sink: Arc<AppUiSink>,
    /// Audio files waiting for their turn in the Audio tab.
    file_queue: FileQueue,
    /// The model these files wait for while it downloads.
    file_queue_model: Option<String>,
    #[cfg(windows)]
    voice_notes: Option<crate::voice_notes::VoiceNotes>,
    #[cfg(target_os = "linux")]
    wayland_drops: Option<eqho_platform_linux::file_drop::FileDropListener>,
    #[cfg(target_os = "linux")]
    wayland_drops_tried: bool,
    dashboard_opened_at: Option<Instant>,
    #[cfg(feature = "store")]
    license_state: LicenseState,
    #[cfg(feature = "store")]
    license_now: jiff::Timestamp,
    #[cfg(feature = "store")]
    demo_license_active: bool,
    /// A recording over the free limit, while the window about Eqho Unlimited is open for it.
    #[cfg(feature = "store")]
    too_long_file: Option<PathBuf>,
    #[cfg(feature = "store")]
    quota_store: WeeklyQuotaStore,
    #[cfg(feature = "store")]
    price_label: String,
}

#[cfg(feature = "store")]
fn now_ms_from_ts(ts: jiff::Timestamp) -> u64 {
    u64::try_from(ts.as_millisecond()).unwrap_or(0)
}

impl AppController {
    #[cfg(feature = "store")]
    fn sync_license_to_dash(&self) {
        let Some(dash) = &self.dashboard else {
            return;
        };
        let resolved = self.license_state.resolve_at(self.license_now);
        let now_ms = now_ms_from_ts(self.license_now);
        dash.set_store_build(STORE_FEATURE_ENABLED);

        if resolved == LicenseState::Full {
            dash.set_license_state("full".into());
            dash.set_trial_days_left(-1);
            dash.set_trial_days_left_text("".into());
            dash.set_buy_label(crate::license::unlock_label(&self.price_label).into());
            dash.set_made_with_slint_label("Made with Slint".into());
            return;
        }

        let snap = if self.demo_license_active {
            match resolved {
                LicenseState::TrialExpired => WeeklyQuotaSnapshot {
                    cycle_active: true,
                    cycle_start_ms: now_ms.saturating_sub(2 * 86_400_000),
                    resets_at_ms: now_ms.saturating_add(5 * 86_400_000),
                    used_ms: eqho_core::quota::WEEKLY_FREE_LIMIT_MS,
                    limit_ms: eqho_core::quota::WEEKLY_FREE_LIMIT_MS,
                },
                _ => WeeklyQuotaSnapshot {
                    cycle_active: true,
                    cycle_start_ms: now_ms.saturating_sub(2 * 86_400_000),
                    resets_at_ms: now_ms.saturating_add(5 * 86_400_000),
                    used_ms: 22 * 60_000,
                    limit_ms: eqho_core::quota::WEEKLY_FREE_LIMIT_MS,
                },
            }
        } else {
            self.quota_store.snapshot(now_ms)
        };

        let texts = StoreLicenseTexts::for_weekly_quota(snap, now_ms, &self.price_label);
        let ui_tag = if snap.is_limit_reached() {
            "trial-expired"
        } else {
            "trial"
        };
        dash.set_license_state(ui_tag.into());
        dash.set_trial_days_left(if snap.is_limit_reached() { 0 } else { 1 });
        dash.set_trial_ended_title(texts.trial_ended_title.into());
        dash.set_trial_ended_body(texts.trial_ended_body.into());
        dash.set_buy_label(texts.buy_label.into());
        dash.set_trial_days_left_text(texts.trial_days_left_text.into());
        dash.set_made_with_slint_label(texts.made_with_slint_label.into());
    }

    #[cfg(feature = "store")]
    fn apply_license_state(&mut self, state: LicenseState, now: jiff::Timestamp) {
        let resolved = state.resolve_at(now);
        self.license_state = resolved;
        self.license_now = now;
        let allowed = if self.demo_license_active {
            resolved.allows_dictation()
        } else if resolved == LicenseState::Full {
            true
        } else {
            !self
                .quota_store
                .snapshot(now_ms_from_ts(now))
                .is_limit_reached()
        };
        self.coordinator.set_dictation_suspended(!allowed);
        {
            let mut snap = self.snapshot.lock().unwrap_or_else(|e| e.into_inner());
            snap.dictation_allowed = allowed;
            if !allowed {
                snap.is_dictating = false;
            }
        }
        self.ui_sink.refresh_tray();
        self.sync_license_to_dash();
    }

    #[cfg(feature = "store")]
    fn set_price_label(&mut self, price: String) {
        let trimmed = price.trim();
        if !trimmed.is_empty() && self.price_label != trimmed {
            self.price_label = trimmed.to_owned();
            self.sync_license_to_dash();
        }
    }

    #[cfg(feature = "store")]
    fn record_weekly_usage_secs(&mut self, secs: f64, now: jiff::Timestamp) {
        if self.demo_license_active || self.license_state == LicenseState::Full || secs <= 0.0 {
            return;
        }
        let add_ms = (secs * 1000.0).round().max(1.0) as u64;
        let _ = self.quota_store.record_ms(add_ms, now_ms_from_ts(now));
        let cur = self.license_state;
        self.apply_license_state(cur, now);
    }

    fn mark_tour_done(&self) {
        self.settings
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .tour_done = true;
        self.save_settings(false);
    }

    fn save_settings(&self, reload_model: bool) {
        let s = self.settings.lock().unwrap_or_else(|e| e.into_inner()).clone();
        if !self.is_isolated {
            crate::usage_stats::apply_consent_from_settings(&s);
            crate::crash_reports::apply_crash_consent_from_settings(&s);
        }
        self.coordinator.apply_settings(s, reload_model);
    }

    fn mark_dashboard_shown(&mut self) {
        if self.dashboard_opened_at.is_none() {
            self.dashboard_opened_at = Some(Instant::now());
        }
    }

    fn flush_dashboard_active_time(&mut self) {
        if let Some(opened_at) = self.dashboard_opened_at.take() {
            let secs = opened_at.elapsed().as_secs();
            if secs > 0 && !self.is_isolated {
                crate::usage_stats::record_active_seconds(secs);
            }
        }
    }

    fn resolved_is_dark(&self) -> bool {
        let theme = self
            .settings
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .theme
            .clone();
        let sys_light = self.damt_platform.app_theme().is_light_app_theme();
        resolve_theme_is_dark(&theme, sys_light)
    }

    fn apply_theme_and_overlay(&self) {
        let is_dark = self.resolved_is_dark();
        let s = self.settings.lock().unwrap_or_else(|e| e.into_inner()).clone();
        self.overlay
            .update_config(OverlayConfig::from_settings(&s, is_dark));
        #[cfg(windows)]
        if let Some(notes) = &self.voice_notes {
            notes.set_dark(is_dark);
        }
        if let Some(dash) = &self.dashboard {
            dash.global::<Theme>().set_dark(is_dark);
            dash.set_logo_image(wordmark_image(is_dark));
            let icon_bytes = if is_dark { LOGO_64_DARK } else { LOGO_64_WHITE };
            if let Ok((w, h, rgba)) = decode_png_rgba(icon_bytes) {
                dash.set_window_icon(rgba_to_slint_image(w, h, &rgba));
            }
        }
        self.sync_overlay_preview();
    }

    fn stop_overlay_preview(&self) {
        self.overlay_preview_timer.stop();
        if self.overlay_preview_shown.swap(false, Ordering::AcqRel) {
            let is_dictating = self
                .snapshot
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .is_dictating;
            if !is_dictating {
                self.overlay.set_finishing(false);
                self.overlay.hide();
            }
        }
    }

    fn sync_overlay_preview(&self) {
        let is_dictating = self
            .snapshot
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .is_dictating;
        let s = self.settings.lock().unwrap_or_else(|e| e.into_inner()).clone();
        let should_show = self.dashboard.as_ref().is_some_and(|d| {
            !d.get_onboarding_active()
                && d.get_settings_open()
                && d.get_settings_section().as_str() == "overlay"
                && d.get_overlay_preview_active()
        }) && s.overlay_enabled
            && !is_dictating;

        if !should_show {
            self.stop_overlay_preview();
            return;
        }

        let was_shown = self.overlay_preview_shown.swap(true, Ordering::AcqRel);
        self.overlay.update_session_meta(
            &s.language,
            &s.delivery_mode,
            s.overlay_controls_pinned,
            s.recent_languages.clone(),
            s.favorite_languages.clone(),
        );
        let preview_text = if s.overlay_show_text {
            OVERLAY_PREVIEW_TEXT
        } else {
            ""
        };
        if !was_shown {
            self.overlay.set_finishing(false);
            self.overlay.show(preview_text);
            let ov = Arc::clone(&self.overlay);
            let active_flag = Arc::clone(&self.overlay_preview_shown);
            let tick = Rc::new(RefCell::new(0u64));
            self.overlay_preview_timer.start(
                slint::TimerMode::Repeated,
                std::time::Duration::from_millis(60),
                move || {
                    if !active_flag.load(Ordering::Acquire) {
                        return;
                    }
                    let mut n = tick.borrow_mut();
                    *n = n.wrapping_add(1);
                    let t = (*n as f32) * 0.16;
                    let loud = 0.24 + 0.26 * (t.sin() * 0.65 + (t * 2.3).cos() * 0.35).abs();
                    let tone = 0.5 + 0.35 * (t * 0.7).sin();
                    ov.set_waveform(loud, tone);
                },
            );
        } else if s.overlay_show_text {
            self.overlay.update_text(OVERLAY_PREVIEW_TEXT);
        }
    }

    fn refresh_active_engine_display(&self) {
        let Some(dash) = &self.dashboard else {
            return;
        };
        let (backend, model_size) = {
            let s = self.settings.lock().unwrap_or_else(|e| e.into_inner());
            (s.engine_backend.clone(), s.model_size.clone())
        };
        let threads = eqho_core::modelpick::optimal_cpu_inference_threads();
        let (engine_label, driver) = match model_engine(&model_size) {
            ModelEngine::WhisperCpp => (
                "whisper.cpp 1.9.6".to_owned(),
                format_active_driver_display(
                    &backend,
                    self.hw_class,
                    self.gpu_name.as_deref(),
                    threads,
                ),
            ),
            ModelEngine::TinyAsr => ("TinyASR (CPU)".to_owned(), format!("CPU ({threads} threads)")),
            _ => (
                "sherpa-onnx 2.0.5-dev (ONNX CPU)".to_owned(),
                format!("ONNX CPU ({threads} threads)"),
            ),
        };
        dash.set_active_engine_display(engine_label.into());
        dash.set_active_driver_display(driver.into());
    }

    fn refresh_history(&self) {
        let Some(dash) = &self.dashboard else {
            return;
        };
        let retention_days = self
            .settings
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .history_trash_days;
        show_history(
            dash,
            &self.history.read_all(),
            &self.history.read_trash(),
            retention_days,
        );
    }

    fn refresh_models(&self) {
        let Some(dash) = &self.dashboard else {
            return;
        };
        let s = self.settings.lock().unwrap_or_else(|e| e.into_inner()).clone();
        let snap = self.snapshot.lock().unwrap_or_else(|e| e.into_inner()).clone();
        let model_dir = s.resolve_model_dir();
        let cached = cached_model_keys(&model_dir);
        let cards = build_model_cards_for_specs(
            &s.model_size,
            &cached,
            snap.downloading_key.as_deref(),
            snap.loading_key.as_deref(),
            snap.download_progress,
            &snap.download_detail,
            snap.download_error_key.as_deref(),
            self.hw_specs,
            &s.language,
        );
        let total_speech = cards.len() as i32;
        let filter = read_speech_model_filter(dash);
        let filtered = filter_speech_model_cards(cards, filter, &s.language);
        dash.set_current_language_name(
            supported_language_name(&s.language)
                .unwrap_or("English")
                .into(),
        );
        dash.set_language_index(language_index_for_code_with_favorites(
            &s.language,
            &s.favorite_languages,
        ));
        let use_gpu_audio = effective_uses_gpu(&s.engine_backend, self.hw_specs);
        dash.set_transcribe_language_options(ModelRc::new(VecModel::from(
            build_transcribe_language_options(&s.favorite_languages)
                .into_iter()
                .map(SharedString::from)
                .collect::<Vec<_>>(),
        )));
        let tr_lang_code = transcribe_language_code_for_index(
            dash.get_transcribe_language_index(),
            &s.favorite_languages,
        );
        let tr_opts =
            build_transcribe_model_options_for_language(tr_lang_code, use_gpu_audio, &cached);
        let cur_tr_idx = dash
            .get_transcribe_model_index()
            .clamp(0, tr_opts.len().saturating_sub(1) as i32);
        dash.set_transcribe_model_options(ModelRc::new(VecModel::from(
            tr_opts
                .into_iter()
                .map(SharedString::from)
                .collect::<Vec<_>>(),
        )));
        dash.set_transcribe_model_index(cur_tr_idx);
        let wanted = transcribe_model_key_for_language(tr_lang_code, use_gpu_audio, cur_tr_idx);
        let audio_hint = if snap.downloading_key.as_deref() == Some(wanted) {
            String::new()
        } else {
            transcribe_language_hint_for_quality(tr_lang_code, use_gpu_audio, cur_tr_idx, &cached)
        };
        set_audio_hint(dash, &audio_hint);
        dash.set_total_speech_count(total_speech);
        let prefer_cpu = !eqho_ui::effective_uses_gpu(&s.engine_backend, self.hw_specs);
        apply_grouped_speech_models(dash, filtered, prefer_cpu);
        sync_onboarding_downloads(dash, &snap, &cached);
        eqho_ui::sync_quality_picker_to_window_for_engine(
            dash,
            &s.language,
            &s.model_size,
            &cached,
            snap.downloading_key.as_deref(),
            snap.loading_key.as_deref(),
            snap.download_progress,
            &snap.download_detail,
            snap.download_error_key.as_deref(),
            self.hw_specs,
            &s.engine_backend,
        );
        sync_language_tab_to_dash(dash, &s, &snap, &cached, self.hw_specs);
        dash.set_window_title(dashboard_window_title(snap.is_dictating).into());
        self.refresh_onboarding_models(None);
    }

    fn refresh_onboarding_models(&self, selected_override: Option<&str>) {
        let Some(dash) = &self.dashboard else {
            return;
        };
        let s = self.settings.lock().unwrap_or_else(|e| e.into_inner()).clone();
        let model_dir = s.resolve_model_dir();
        let cached = cached_model_keys(&model_dir);
        let desired = selected_override
            .map(str::to_owned)
            .unwrap_or_else(|| {
                let cur = dash.get_onboarding_selected_model().to_string();
                if cur.is_empty() {
                    recommend_model_for_specs(self.hw_specs, &s.language).to_owned()
                } else {
                    cur
                }
            });
        let options =
            build_onboarding_model_options_for_specs(self.hw_specs, &s.language, &desired, &cached);
        let active_key = options
            .iter()
            .find(|o| o.is_selected)
            .map(|o| o.key.to_string())
            .unwrap_or(desired);
        let is_cached = cached.contains(&active_key.as_str());
        dash.set_onboarding_model_options(ModelRc::new(VecModel::from(options)));
        dash.set_onboarding_selected_model(active_key.clone().into());
        dash.set_onboarding_model_cached(is_cached);
        let downloading = {
            let snap = self.snapshot.lock().unwrap_or_else(|e| e.into_inner());
            snap.downloading_key.as_deref() == Some(active_key.as_str())
        };
        dash.set_onboarding_model_downloading(downloading);
    }

    /// Render the floating pill for the animated first onboarding page, off the UI thread.
    fn prepare_onboarding_demo(&self) {
        let Some(dash) = &self.dashboard else {
            return;
        };
        let dash_weak = dash.as_weak();
        let light_mix = if self.resolved_is_dark() { 0.0 } else { 1.0 };
        let platform = Arc::clone(&self.damt_platform);
        let _ = thread::Builder::new()
            .name("eqho-onboarding-demo".into())
            .spawn(move || {
                let still = platform.motion().prefers_reduced_motion();
                let frames = onboarding_pill_frames(light_mix);
                let _ = slint::invoke_from_event_loop(move || {
                    let Some(d) = dash_weak.upgrade().filter(|d| d.get_onboarding_active()) else {
                        return;
                    };
                    let images: Vec<_> = frames
                        .into_iter()
                        .map(slint::Image::from_rgba8_premultiplied)
                        .collect();
                    d.set_onboarding_demo_still_ms(if still { ONBOARDING_DEMO_STILL_MS } else { -1.0 });
                    d.set_onboarding_pill_frames(ModelRc::new(VecModel::from(images)));
                });
            });
    }

    fn ensure_hotkey_registered(&mut self) {
        if !self.is_isolated && !self.hotkey_ok {
            match self.coordinator.register_hotkey() {
                Ok(()) => self.hotkey_ok = true,
                Err(err) => self.error_log.log(Some("register_hotkey_retry"), &err),
            }
        }
        if let Some(dash) = &self.dashboard {
            dash.set_onboarding_hotkey_ok(self.hotkey_ok);
        }
    }

    fn preload_for_onboarding_try(&self) {
        let Some(dash) = &self.dashboard else {
            return;
        };
        let is_downloading = self
            .snapshot
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .downloading_key
            .is_some();
        if is_downloading {
            return;
        }
        let selected_key = dash.get_onboarding_selected_model().to_string();
        let (model_key, model_dir) = {
            let mut s = self.settings.lock().unwrap_or_else(|e| e.into_inner());
            if !selected_key.is_empty() && s.model_size != selected_key {
                s.model_size = selected_key;
            }
            (s.model_size.clone(), s.resolve_model_dir())
        };
        let cached = is_speech_model_cached(&model_dir, &model_key);
        if !cached {
            dash.set_onboarding_model_ready(false);
            dash.set_onboarding_model_loading(false);
            return;
        }
        self.save_settings(false);
        dash.set_onboarding_model_loading(true);
        let coord = self.coordinator.clone();
        let dash_weak = dash.as_weak();
        let _ = thread::Builder::new()
            .name("eqho-onboarding-preload".into())
            .spawn(move || {
                let ok = coord.preload_model().is_ok();
                let _ = slint::invoke_from_event_loop(move || {
                    if let Some(d) = dash_weak.upgrade() {
                        d.set_onboarding_model_loading(false);
                        d.set_onboarding_model_ready(ok);
                    }
                });
            });
    }

    fn start_mic_test(&mut self) {
        self.stop_mic_test();
        let dev_idx = self
            .settings
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .audio_device
            .and_then(|d| usize::try_from(d).ok());

        let dash_weak_opt = self
            .dash_weak
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone();
        let blocked = self.platform.mic_access_blocked() == Some(true);

        if blocked {
            if let Some(dash) = &self.dashboard {
                dash.set_onboarding_mic_error(
                    "Windows is blocking the microphone. Turn on microphone access for desktop apps."
                        .into(),
                );
            }
            return;
        }

        let wave = Mutex::new(MicWave::default());
        let res = self.platform.start_capture(
            dev_idx,
            Box::new(move |block| {
                let height = wave.lock().unwrap_or_else(|e| e.into_inner()).next(block);
                if let Some(ref dash_weak) = dash_weak_opt {
                    let weak = dash_weak.clone();
                    let _ = slint::invoke_from_event_loop(move || {
                        if let Some(dash) = weak.upgrade() {
                            dash.set_onboarding_mic_wave(height);
                        }
                    });
                }
            }),
        );

        match res {
            Ok(stream) => {
                self.mic_test_stream = Some(stream);
                if let Some(dash) = &self.dashboard {
                    dash.set_onboarding_mic_error("".into());
                }
            }
            Err(err) => {
                if let Some(dash) = &self.dashboard {
                    dash.set_onboarding_mic_error(err.to_string().into());
                }
            }
        }
    }

    fn stop_mic_test(&mut self) {
        self.mic_test_stream = None;
    }

    fn refresh_mics(&mut self, user_triggered: bool) {
        self.mic_devices = self.platform.list_input_devices();
        let mut mic_names: Vec<SharedString> = vec!["System default".into()];
        let mut mic_idx = 0_i32;
        let cur_dev = self
            .settings
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .audio_device;
        for (i, d) in self.mic_devices.iter().enumerate() {
            mic_names.push(d.name.clone().into());
            if cur_dev == Some(d.index as i32) {
                mic_idx = (i + 1) as i32;
            }
        }
        let count = self.mic_devices.len();
        {
            let mut snap = self.snapshot.lock().unwrap_or_else(|e| e.into_inner());
            snap.has_mic = count > 0;
        }
        let mut restart_test = false;
        if let Some(dash) = &self.dashboard {
            dash.set_mic_names(ModelRc::new(VecModel::from(mic_names)));
            dash.set_mic_index(mic_idx);
            let status = match count {
                0 if user_triggered => "Still no microphone. Check the cable or Bluetooth.".to_owned(),
                0 => "No microphone found. Plug one in.".to_owned(),
                1 => "1 microphone found".to_owned(),
                n => format!("{n} microphones found"),
            };
            dash.set_onboarding_mic_status(status.into());
            restart_test =
                user_triggered && dash.get_onboarding_active() && dash.get_onboarding_step() == ONBOARDING_MIC_PAGE;
        }
        if restart_test {
            self.start_mic_test();
        }
        self.refresh_models();
    }

    fn start_download(&mut self, model_key: String) {
        let already_downloading = {
            let mut snap = self.snapshot.lock().unwrap_or_else(|e| e.into_inner());
            if snap.downloading_key.as_deref() == Some(model_key.as_str()) {
                true
            } else {
                snap.downloading_key = Some(model_key.clone());
                snap.download_progress = 0.0;
                snap.download_detail = "Downloading 0% · Connecting…".to_owned();
                snap.download_done_key = None;
                snap.download_error_key = None;
                false
            }
        };
        if already_downloading {
            return;
        }
        if let Some(prev) = self.download_cancel.take() {
            prev.store(true, Ordering::Release);
        }
        let cancel_flag = Arc::new(AtomicBool::new(false));
        self.download_cancel = Some(Arc::clone(&cancel_flag));

        let model_dir = self
            .settings
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .resolve_model_dir();
        if let Some(dash) = &self.dashboard {
            dash.set_bg_download_active(true);
            dash.set_bg_download_done(false);
            dash.set_bg_download_error(false);
            dash.set_bg_download_progress(0.0);
            dash.set_bg_download_pct(0);
            dash.set_bg_download_detail("Downloading 0% · Connecting…".into());
        }
        self.refresh_models();

        let ui = Arc::clone(&self.ui_sink);
        let settings_arc = Arc::clone(&self.settings);
        let settings_path = self.settings_path.clone();
        let coordinator = self.coordinator.clone();

        let _ = thread::Builder::new()
            .name("eqho-model-download".into())
            .spawn(move || {
                let res = download_ggml_model_cancellable(
                    &model_key,
                    &model_dir,
                    &cancel_flag,
                    &mut |msg, frac| {
                        if !cancel_flag.load(Ordering::Acquire) {
                            ui.on_model_progress(&model_key, msg, frac);
                        }
                    },
                );
                match res {
                    Ok(_) if cancel_flag.load(Ordering::Acquire) => {
                        ui.clear_cancelled_download(&model_key);
                    }
                    Ok(_) => {
                        crate::usage_stats::record_model_downloaded();
                        // CRITICAL: Drop `settings_arc` lock BEFORE calling into `coordinator`
                        // or `ui` so `on_model_progress -> refresh_models_in_dash` can never
                        // re-entrantly deadlock on `settings_arc`!
                        let (updated_settings, should_activate) = {
                            let mut s = settings_arc.lock().unwrap_or_else(|e| e.into_inner());
                            let use_gpu = effective_uses_gpu(&s.engine_backend, ui.hw_specs);
                            let eff_specs = if use_gpu {
                                ui.hw_specs
                            } else {
                                HardwareSpecs {
                                    gpu_vram_mb: 0,
                                    ..ui.hw_specs
                                }
                            };
                            let chosen_opt = chosen_speech_option(
                                &s.language,
                                &s.dictation_quality,
                                &s.model_size,
                                eff_specs,
                                use_gpu,
                            );
                            // Record ownership for the current language card if it matches this model.
                            if let Some(opt) = chosen_opt
                                && opt.model_key.eq_ignore_ascii_case(&model_key)
                            {
                                let card_id = format!("{}|{}", s.language, opt.quality.id());
                                own_speech_card(&mut s, card_id, opt.model_key, use_gpu);
                            }
                            let matches_choice = chosen_opt
                                .map(|o| o.model_key.eq_ignore_ascii_case(&model_key))
                                .unwrap_or(true);
                            let prev_missing = !is_speech_model_cached(&model_dir, &s.model_size);
                            let activate = matches_choice || prev_missing;
                            if activate {
                                s.model_size = model_key.clone();
                                if is_english_only_model(&model_key) && s.language != "en" {
                                    s.language = "en".to_owned();
                                    s.record_recent_language("en");
                                }
                            }
                            s.save_soon(&settings_path);
                            (s.clone(), activate)
                        };
                        if should_activate {
                            {
                                let mut snap = ui.snapshot.lock().unwrap_or_else(|e| e.into_inner());
                                snap.ready_key = Some(model_key.clone());
                                snap.dismissed_speech_notice_key = None;
                            }
                            ui.on_model_progress(&model_key, "Loading model into memory…", Some(1.0));
                            coordinator.apply_settings(updated_settings, false);
                            let _ = coordinator.preload_model();
                            ui.on_model_progress(&model_key, "Ready", None);
                        } else {
                            ui.on_model_progress(&model_key, "Ready", None);
                        }
                        ui.refresh_models_in_dash();
                    }
                    Err(HostError::DownloadCancelled) => {
                        ui.clear_cancelled_download(&model_key);
                    }
                    Err(err) => {
                        if cancel_flag.load(Ordering::Acquire) {
                            ui.clear_cancelled_download(&model_key);
                        } else {
                            let msg = format!("Download failed: {err}");
                            ui.on_model_progress(&model_key, &msg, None);
                            ui.refresh_models_in_dash();
                        }
                    }
                }
                ui.with_dashboard(move |d| d.invoke_audio_model_settled(model_key.into()));
            });
    }

    fn cancel_download(&mut self, model_key: &str) {
        if let Some(flag) = self.download_cancel.take() {
            flag.store(true, Ordering::Release);
        }
        {
            let mut snap = self.snapshot.lock().unwrap_or_else(|e| e.into_inner());
            if snap.downloading_key.as_deref() == Some(model_key) || model_key.is_empty() {
                snap.downloading_key = None;
                snap.download_progress = 0.0;
                snap.download_detail.clear();
                snap.download_error_key = None;
            }
        }
        if let Some(dash) = &self.dashboard {
            dash.set_bg_download_active(false);
            dash.set_bg_download_error(false);
            dash.set_bg_download_detail("".into());
        }
        self.refresh_models();
    }

}

#[cfg(feature = "store")]
const WEEKLY_LIMIT_FOR_FILES: &str =
    "Weekly free limit reached · unlock Unlimited to transcribe more audio";

/// What the window about Eqho Unlimited says about a file over
/// [`eqho_core::quota::FREE_FILE_SECONDS`]. `is_started`: its length only showed on the way, so there
/// is text already.
#[cfg(feature = "store")]
fn file_limit_text(name: &str, is_started: bool) -> String {
    let so_far = if is_started { " The text of the first hour is in History." } else { "" };
    format!("\"{name}\" is longer than your 60 free minutes.{so_far}")
}

/// Eqho Unlimited was just bought. Say so, and go on with the recording that was too long.
#[cfg(feature = "store")]
fn unlimited_unlocked(ctrl: &Rc<RefCell<AppController>>) {
    let waiting = {
        let mut c = ctrl.borrow_mut();
        let waiting = c.too_long_file.take();
        if let Some(d) = &c.dashboard {
            d.set_unlimited_buying(false);
            d.set_unlimited_body(waiting.as_deref().map_or_else(String::new, |path| {
                format!("Eqho is transcribing \"{}\" now.", file_queue::display_name(path))
            }).into());
            d.set_unlimited_dialog("unlocked".into());
        }
        waiting
    };
    if let Some(path) = waiting {
        queue_audio_files(ctrl, vec![path]);
    }
}

/// The Store closed its window without a purchase. `problem` is empty when the person closed it.
#[cfg(feature = "store")]
fn unlimited_not_bought(ctrl: &Rc<RefCell<AppController>>, problem: &str) {
    if let Some(d) = &ctrl.borrow().dashboard {
        d.set_unlimited_buying(false);
        d.set_unlimited_problem(problem.into());
    }
}

// Pages of `onboarding.slint` that need work from the controller.
const ONBOARDING_MIC_PAGE: i32 = 1;
const ONBOARDING_MODEL_PAGE: i32 = 2;
const ONBOARDING_TRY_PAGE: i32 = 3;

fn is_wayland_window(window: &slint::Window) -> bool {
    #[cfg(all(unix, not(target_os = "macos")))]
    {
        use raw_window_handle::{HasWindowHandle, RawWindowHandle};
        use slint::winit_030::WinitWindowAccessor;
        window
            .with_winit_window(|winit_win| {
                winit_win
                    .window_handle()
                    .ok()
                    .is_some_and(|h| matches!(h.as_raw(), RawWindowHandle::Wayland(..)))
            })
            .unwrap_or(false)
    }
    #[cfg(not(all(unix, not(target_os = "macos"))))]
    {
        let _ = window;
        false
    }
}

/// Show the dashboard window and reliably bring it to the front across Windows, macOS, X11,
/// and Wayland.
///
/// On Wayland, `winit`'s `set_visible(true)`, `set_minimized(false)`, and `focus_window()` are
/// no-ops, so an already-mapped window that is minimized, occluded, or on another workspace
/// ignores `dash.show()`. Toggling `hide()` -> `show()` suspends the old `xdg_toplevel` and
/// maps a fresh one on the active workspace while preserving all Slint UI state.
///
/// On Windows, macOS, and X11, calling `show()` alone does not unminimize or focus an already
/// visible window, so we explicitly unminimize and focus the underlying `winit` window.
/// Name the apps without the voice note button in Settings.
fn show_voice_note_apps(dash: &DashboardWindow, settings: &Mutex<Settings>) {
    dash.set_voice_note_button_available(cfg!(windows));
    let apps: Vec<String> = settings
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .voice_note_hidden_apps
        .iter()
        .map(|program| crate::voice_notes::app_name(program))
        .collect();
    dash.set_voice_note_hidden_apps(apps.join(", ").into());
}

/// Connect the button beside voice notes with the rest of the app.
#[cfg(windows)]
fn start_voice_notes(
    dark: bool,
    coord: &DictationCoordinator,
    ui: &Arc<AppUiSink>,
    platform: Arc<EqhoPlatformImpl>,
    config_dir: PathBuf,
) -> Option<crate::voice_notes::VoiceNotes> {
    let (coord_blocked, coord_text, coord_hide) = (coord.clone(), coord.clone(), coord.clone());
    let coord_saved = coord.clone();
    let (ui_text, ui_open, ui_hide) = (Arc::clone(ui), Arc::clone(ui), Arc::clone(ui));
    let log = ui.error_log.clone();
    crate::voice_notes::VoiceNotes::start(
        dark,
        crate::voice_notes::Hooks {
            settings: Arc::clone(&ui.settings),
            config_dir,
            blocked: Box::new(move || {
                #[cfg(feature = "store")]
                if coord_blocked.is_dictation_suspended() {
                    return Some(WEEKLY_LIMIT_FOR_FILES.to_owned());
                }
                (coord_blocked.is_running() || coord_blocked.is_finishing())
                    .then(|| "Finish your dictation first, then try again.".to_owned())
            }),
            transcribe: Box::new(move |samples, name, note| {
                write_down_voice_note(&coord_text, &ui_text, &samples, name, note)
            }),
            saved: Box::new(move |notes| {
                let found = coord_saved.history().find_voice_notes(notes);
                found.into_iter().map(|entry| entry.map(saved_voice_note)).collect()
            }),
            copy: Box::new(move |text| {
                let _ = platform.clipboard().set_text(text, false);
            }),
            open: Box::new(move || {
                ui_open.open_with_files(Vec::new());
                let dash = ui_open.dash_weak.lock().unwrap_or_else(|e| e.into_inner()).clone();
                let _ = slint::invoke_from_event_loop(move || {
                    if let Some(d) = dash.and_then(|w| w.upgrade()) {
                        d.set_settings_open(false);
                        d.set_active_tab("transcribe".into());
                    }
                });
            }),
            log: Box::new(move |problem| log.log(Some("voice_note"), problem)),
            report: Box::new(|problem| {
                open_link(&eqho_core::share::issue_link(
                    "Voice note could not be transcribed",
                    &format!(
                        "What went wrong: {problem}\nEqho {}, Windows {}\n\nAnything to add? This page is public, so please leave out names and messages.\n",
                        env!("EQHO_DISPLAY_VERSION"),
                        crate::usage_stats::os_version()
                    ),
                ));
            }),
            hide_in: Box::new(move |program| {
                let settings = {
                    let mut s = ui_hide.settings.lock().unwrap_or_else(|e| e.into_inner());
                    s.hide_voice_note_button_in(program);
                    s.clone()
                };
                coord_hide.apply_settings(settings, false);
                let dash = ui_hide.dash_weak.lock().unwrap_or_else(|e| e.into_inner()).clone();
                let settings = Arc::clone(&ui_hide.settings);
                let _ = slint::invoke_from_event_loop(move || {
                    if let Some(d) = dash.and_then(|w| w.upgrade()) {
                        show_voice_note_apps(&d, &settings);
                    }
                });
            }),
        },
    )
}

#[cfg(windows)]
fn saved_voice_note(entry: TranscriptEntry) -> crate::voice_notes::SavedNote {
    crate::voice_notes::SavedNote {
        name: entry.source_file.unwrap_or_default(),
        language: supported_language_name(&entry.lang).unwrap_or_default().to_owned(),
        text: entry.text,
    }
}

/// Turn a voice note into text and keep it in the Audio tab under `name`. `note` tells it from
/// other voice notes, so that its chat can show that the text is there.
#[cfg(windows)]
fn write_down_voice_note(
    coord: &DictationCoordinator,
    ui: &AppUiSink,
    samples: &[f32],
    name: &str,
    note: &str,
) -> Result<crate::voice_notes::SavedNote, String> {
    let s = ui.settings.lock().unwrap_or_else(|e| e.into_inner()).clone();
    let use_gpu = effective_uses_gpu(&s.engine_backend, ui.hw_specs);
    let models = s.resolve_model_dir();
    // A note can be in any language, so prefer a downloaded model that knows them all.
    let (language, model) = [0, 1]
        .map(|quality| transcribe_model_key_for_language("auto", use_gpu, quality))
        .into_iter()
        .find(|model| is_speech_model_cached(&models, model))
        .map_or((s.language.as_str(), s.model_size.as_str()), |model| ("auto", model));
    let entry =
        coord.transcribe_samples(samples, Some(name), Some(language), Some(model))?;
    #[cfg(feature = "store")]
    {
        let seconds = entry.duration;
        let _ = slint::invoke_from_event_loop(move || store_license::record_usage_secs(seconds));
    }
    ui.activity.record_file(&entry.text, entry.duration, local_today());
    ui.refresh_activity();
    if let Err(err) = coord.history().set_voice_note(entry.ts, note) {
        ui.error_log.log_error("voice_note_mark", &err);
    }
    Ok(saved_voice_note(entry))
}

fn present_dashboard(dash: &DashboardWindow) {
    use slint::winit_030::WinitWindowAccessor;

    if is_wayland_window(dash.window()) {
        let _ = dash.hide();
    }
    let _ = dash.show();
    dash.set_window_in_front(true);
    dash.window().set_minimized(false);
    dash.window().with_winit_window(|winit_win| {
        winit_win.set_minimized(false);
        winit_win.focus_window();
    });
}

/// Tell the user when the last update changed one of their models or removed their language.
/// `None` when there is nothing to tell.
fn start_model_notice(
    ctrl: &Rc<RefCell<AppController>>,
    crash_card: Option<Rc<crate::crash_card::CrashCardScheduler>>,
    error_log: &ErrorLog,
) -> Option<crate::model_notice::ModelNoticeScheduler> {
    let now = {
        let ctrl = Rc::clone(ctrl);
        move || {
            let c = ctrl.borrow();
            let s = c.settings.lock().unwrap_or_else(|e| e.into_inner()).clone();
            let cached = cached_model_keys(&s.resolve_model_dir());
            model_notice(&s, &cached, c.hw_specs)
        }
    };
    now()?;

    let damt_platform: Arc<dyn PlatformServices> =
        Arc::clone(&ctrl.borrow().damt_platform) as Arc<dyn PlatformServices>;
    let snapshot = Arc::clone(&ctrl.borrow().snapshot);
    let (ctrl_dark, ctrl_scale, ctrl_answer) = (Rc::clone(ctrl), Rc::clone(ctrl), Rc::clone(ctrl));
    Some(crate::model_notice::start(crate::model_notice::ModelNoticeDeps {
        damt_platform,
        error_log: error_log.clone(),
        is_busy: Rc::new(move || {
            crash_card.as_ref().is_some_and(|card| !card.is_done())
                || snapshot.lock().unwrap_or_else(|e| e.into_inner()).is_dictating
        }),
        is_dark: Rc::new(move || ctrl_dark.borrow().resolved_is_dark()),
        ui_scale: Rc::new(move || {
            let c = ctrl_scale.borrow();
            let scale = c.settings.lock().unwrap_or_else(|e| e.into_inner()).ui_scale;
            ui_zoom_factor(scale)
        }),
        notice: Rc::new(now),
        answered: Rc::new(move |action| {
            {
                let c = ctrl_answer.borrow();
                {
                    let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                    let cached = cached_model_keys(&s.resolve_model_dir());
                    acknowledge_model_notice(&mut s, &cached, c.hw_specs);
                }
                c.save_settings(false);
            }
            match action {
                ModelNoticeAction::Download(key) => {
                    ensure_dashboard(&ctrl_answer, Some("models"));
                    ctrl_answer.borrow_mut().start_download(key.to_owned());
                }
                ModelNoticeAction::ShowLanguagePage => {
                    ensure_dashboard(&ctrl_answer, Some("models"));
                }
                ModelNoticeAction::Close => {}
            }
        }),
    }))
}

fn ensure_dashboard(ctrl: &Rc<RefCell<AppController>>, tab: Option<&str>) {
    let needs_create = ctrl.borrow().dashboard.is_none();
    if needs_create {
        let win = match DashboardWindow::new() {
            Ok(w) => w,
            Err(err) => {
                ctrl.borrow().error_log.log_error("DashboardWindow::new", &err);
                return;
            }
        };

        let weak = win.as_weak();
        {
            let mut c = ctrl.borrow_mut();
            *c.dash_weak.lock().unwrap_or_else(|e| e.into_inner()) = Some(weak.clone());
            c.dashboard = Some(win);
        }

        // Populate initial state
        {
            let mut c = ctrl.borrow_mut();
            if let Some(dash) = &c.dashboard {
                crate::unlimited_dot::start(dash, Arc::clone(&c.damt_platform));
            }
            c.refresh_mics(false);
            let is_dark = c.resolved_is_dark();
            let s = c.settings.lock().unwrap_or_else(|e| e.into_inner()).clone();
            let snap = c.snapshot.lock().unwrap_or_else(|e| e.into_inner()).clone();
            let specs = c.hw_specs;
            let gpu_name = c.gpu_name.clone();
            let model_dir = s.resolve_model_dir();
            let rec_key = recommend_model_for_specs(specs, &s.language);
            let s_cached = is_speech_model_cached(&model_dir, &s.model_size);
            let initial_model_key = if s_cached {
                s.model_size.clone()
            } else {
                rec_key.to_owned()
            };
            let initial_cached = is_speech_model_cached(&model_dir, &initial_model_key);
            if let Some(dash) = &c.dashboard {
                dash.set_app_version(env!("EQHO_DISPLAY_VERSION").into());
                apply_settings_to_window_with_specs(
                    dash,
                    &s,
                    specs,
                    gpu_name.as_deref(),
                    is_dark,
                );
                show_voice_note_apps(dash, &c.settings);
                sync_dashboard_export_targets(dash, &s);
                dash.set_onboarding_model_cached(initial_cached);
                dash.set_onboarding_hotkey_ok(c.hotkey_ok);
                dash.set_onboarding_is_dictating(snap.is_dictating);

                let icon_bytes = if is_dark { LOGO_64_DARK } else { LOGO_64_WHITE };
                if let Ok((w, h, rgba)) = decode_png_rgba(icon_bytes) {
                    dash.set_window_icon(rgba_to_slint_image(w, h, &rgba));
                }

                dash.set_logo_image(wordmark_image(is_dark));
                dash.set_telemetry_available(crate::posthog::is_available());

                if snap.downloading_key.is_some() {
                    dash.set_bg_download_active(true);
                    dash.set_bg_download_progress(snap.download_progress);
                    dash.set_bg_download_pct((snap.download_progress * 100.0).round() as i32);
                    dash.set_bg_download_detail(snap.download_detail.clone().into());
                } else if snap.download_done_key.is_some() {
                    dash.set_bg_download_done(true);
                    dash.set_bg_download_progress(1.0);
                    dash.set_bg_download_pct(100);
                    dash.set_bg_download_detail("Ready".into());
                } else if snap.download_error_key.is_some() {
                    dash.set_bg_download_error(true);
                    dash.set_bg_download_detail(snap.download_detail.clone().into());
                }

                let recovery = snap.recovery_text.unwrap_or_default();
                let recovery_target = snap.recovery_paste_target.unwrap_or_default();
                dash.set_recovery_text(recovery.into());
                dash.set_recovery_paste_target(recovery_target.into());

                // Keep default 940x600 dashboard window box (only clamping down if the active
                // monitor work area is smaller), so UI Zoom scales the UI inside the window rather
                // than changing the window frame size.
                if let Some(work) = c.damt_platform.active_screen().active_screen_bounds() {
                    let scale = dash.window().scale_factor().max(1.0);
                    let max_w = ((work.width as f32 / scale) - 32.0).max(600.0);
                    let max_h = ((work.height as f32 / scale) - 48.0).max(420.0);
                    if max_w < 940.0 || max_h < 600.0 {
                        dash.window()
                            .set_size(slint::LogicalSize::new(940.0_f32.min(max_w), 600.0_f32.min(max_h)));
                    }
                }
            }
            c.refresh_models();
            c.refresh_onboarding_models(Some(&initial_model_key));
            if !s.onboarding_done {
                c.prepare_onboarding_demo();
            }
            c.refresh_history();
            c.refresh_active_engine_display();
            #[cfg(feature = "store")]
            c.sync_license_to_dash();
        }

        wire_dashboard_callbacks(ctrl);
        watch_window_events(ctrl);
    }

    // The seven days move on while the app stays open in the tray.
    ctrl.borrow().ui_sink.refresh_activity();

    let mut c = ctrl.borrow_mut();
    if let Some(dash) = &c.dashboard {
        if let Some(t) = tab {
            if t == "settings" {
                dash.set_active_tab("general".into());
                dash.set_tour_active(false);
                dash.set_settings_open(true);
            } else {
                dash.set_settings_open(false);
                dash.set_active_tab(t.into());
            }
        }
        present_dashboard(dash);
        c.mark_dashboard_shown();
    }
}

/// Fill the lists of the History tab and the Audio tab.
fn show_history(
    dash: &DashboardWindow,
    active: &[TranscriptEntry],
    trash: &[TranscriptEntry],
    retention_days: i32,
) {
    dash.set_trash_count(trash.len() as i32);
    dash.set_trash_retention_label(format_trash_retention_label(retention_days).into());
    let rows = if dash.get_showing_trash() {
        build_history_rows_with_trash_meta(trash, retention_days, now_epoch_secs())
    } else {
        build_history_rows(&sync_history_model_filter_and_filter(dash, active))
    };
    dash.set_history_rows(ModelRc::new(VecModel::from(rows)));

    let query = dash.get_transcribe_query().to_string();
    let rows = build_transcribe_rows(active, &query, dash.get_transcribe_oldest_first());
    dash.set_transcribe_rows(ModelRc::new(VecModel::from(rows)));
}

fn set_audio_hint(dash: &DashboardWindow, text: &str) {
    dash.set_transcribe_hint_is_calm(text.starts_with(EARLIER_MODEL_HINT));
    dash.set_transcribe_language_hint(text.into());
}

/// Show the same line about audio files in the Audio and History tabs.
fn set_audio_status(dash: &DashboardWindow, text: &str) {
    dash.set_history_status(text.into());
    dash.set_transcribe_status(text.into());
}

/// Put files in line for the Audio tab, show that tab and start the first one.
fn queue_audio_files(ctrl: &Rc<RefCell<AppController>>, paths: Vec<PathBuf>) {
    if !paths.is_empty() {
        let mut c = ctrl.borrow_mut();
        c.file_queue.add(paths);
        if let Some(d) = &c.dashboard
            && !d.get_onboarding_active()
        {
            d.set_settings_open(false);
            d.set_tour_active(false);
            d.set_active_tab("transcribe".into());
        }
    }
    start_next_audio_file(ctrl);
}

/// Start the next waiting file, unless one is running, a model is downloading for it, or the first
/// setup is still open. At the end of the line, say which files did not work.
fn start_next_audio_file(ctrl: &Rc<RefCell<AppController>>) {
    let mut c = ctrl.borrow_mut();
    let Some(dash) = c.dashboard.as_ref().map(ComponentHandle::as_weak).and_then(|w| w.upgrade()) else {
        return;
    };
    dash.set_files_waiting(i32::try_from(c.file_queue.len()).unwrap_or(i32::MAX));
    if dash.get_onboarding_active() || dash.get_transcribing_file() || c.file_queue_model.is_some() {
        return;
    }
    let Some(name) = c.file_queue.peek().map(file_queue::display_name) else {
        // Someone who looks at Eqho sees it anyway.
        if let Some((title, text)) = c.file_queue.take_news()
            && !dash.get_window_in_front()
        {
            let platform = Arc::clone(&c.damt_platform);
            let ui = Arc::clone(&c.ui_sink);
            let show_it = move || {
                ui.open_with_files(Vec::new());
                ui.with_dashboard(|d| {
                    d.set_settings_open(false);
                    d.set_active_tab("transcribe".into());
                });
            };
            let _ = thread::Builder::new().name("eqho-notify".into()).spawn(move || {
                platform.notifier().notify_with_click(title, &text, Box::new(show_it))
            });
        }
        if let Some(problems) = c.file_queue.take_problems() {
            let done = dash.get_transcribe_status();
            let text = if done.is_empty() { problems } else { format!("{done}\n{problems}") };
            set_audio_status(&dash, &text);
        }
        return;
    };
    #[cfg(feature = "store")]
    if c.coordinator.is_dictation_suspended() {
        c.file_queue.clear();
        dash.set_files_waiting(0);
        set_audio_status(&dash, WEEKLY_LIMIT_FOR_FILES);
        return;
    }
    let (language, model, is_cached) = {
        let s = c.settings.lock().unwrap_or_else(|e| e.into_inner()).clone();
        let use_gpu = effective_uses_gpu(&s.engine_backend, c.hw_specs);
        let language = transcribe_language_code_for_index(
            dash.get_transcribe_language_index(),
            &s.favorite_languages,
        )
        .to_owned();
        let dir = s.resolve_model_dir();
        let model = audio_file_model_key(
            &language,
            use_gpu,
            dash.get_transcribe_model_index(),
            &cached_model_keys(&dir),
        )
        .to_owned();
        let is_cached = is_speech_model_cached(&dir, &model);
        (language, model, is_cached)
    };
    if !is_cached {
        let size = model_info(&model).map_or_else(String::new, |m| format!(" ({})", model_size_label(m.size_mb)));
        set_audio_status(
            &dash,
            &format!("Downloading the speech model{size}. \"{name}\" starts on its own when it is ready."),
        );
        // The hint would ask for the download that has just started.
        set_audio_hint(&dash, "");
        c.file_queue_model = Some(model.clone());
        c.start_download(model);
        return;
    }
    let Some(path) = c.file_queue.next() else {
        return;
    };
    dash.set_files_waiting(i32::try_from(c.file_queue.len()).unwrap_or(i32::MAX));
    dash.set_transcribing_file(true);
    set_audio_status(&dash, &format!("Opening \"{name}\"…"));
    #[cfg(feature = "store")]
    let max_seconds = (c.license_state.resolve_at(c.license_now) != LicenseState::Full)
        .then_some(eqho_core::quota::FREE_FILE_SECONDS);
    #[cfg(not(feature = "store"))]
    let max_seconds = None;
    let coord = c.coordinator.clone();
    let ui_sink = Arc::clone(&c.ui_sink);
    let dash_w = dash.as_weak();
    let _ = thread::Builder::new()
        .name("eqho-transcribe-file".into())
        .spawn(move || {
            run_audio_file_transcription(
                coord,
                ui_sink,
                dash_w,
                path,
                None,
                Some(language),
                Some(model),
                max_seconds,
            );
        });
}

/// A model download ended. When files were waiting for that model, start them or say why not.
fn audio_model_settled(ctrl: &Rc<RefCell<AppController>>, model: &str) {
    {
        let mut c = ctrl.borrow_mut();
        if c.file_queue_model.as_deref() != Some(model) {
            return;
        }
        c.file_queue_model = None;
        let dir = c
            .settings
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .resolve_model_dir();
        if !is_speech_model_cached(&dir, model) {
            c.file_queue.clear();
            if let Some(d) = &c.dashboard {
                d.set_files_waiting(0);
                set_audio_status(
                    d,
                    "The speech model was not downloaded, so nothing was transcribed. Add the file again to retry.",
                );
            }
            return;
        }
        if let Some(d) = &c.dashboard {
            set_audio_status(d, "");
        }
    }
    start_next_audio_file(ctrl);
}

/// Accept audio files that are dropped on the window, and notice when it is in front.
fn watch_window_events(ctrl: &Rc<RefCell<AppController>>) {
    use slint::winit_030::winit::event::WindowEvent;
    use slint::winit_030::{EventResult, WinitWindowAccessor};

    let c = ctrl.borrow();
    let Some(dash) = &c.dashboard else {
        return;
    };
    let ui = Arc::clone(&c.ui_sink);
    let dash_w = dash.as_weak();
    #[cfg(target_os = "linux")]
    let ctrl_w = Rc::downgrade(ctrl);
    dash.window().on_winit_window_event(move |_window, event| {
        match event {
            WindowEvent::Focused(in_front) => {
                if let Some(dash) = dash_w.upgrade() {
                    dash.set_window_in_front(*in_front);
                }
            }
            WindowEvent::HoveredFile(_) => ui.show_file_drag(true),
            WindowEvent::HoveredFileCancelled => ui.show_file_drag(false),
            WindowEvent::DroppedFile(path) => ui.drop_files(vec![path.clone()]),
            _ => {}
        }
        // winit has no file drops on Wayland. The connection only exists once the window is open,
        // so this starts with its first event.
        #[cfg(target_os = "linux")]
        if let Some(ctrl) = ctrl_w.upgrade()
            && let Ok(mut c) = ctrl.try_borrow_mut()
            && !c.wayland_drops_tried
        {
            c.wayland_drops_tried = true;
            c.wayland_drops = listen_for_wayland_drops(_window, &ui);
        }
        EventResult::Propagate
    });
}

#[cfg(target_os = "linux")]
fn listen_for_wayland_drops(
    window: &slint::Window,
    ui: &Arc<AppUiSink>,
) -> Option<eqho_platform_linux::file_drop::FileDropListener> {
    use eqho_platform_linux::file_drop::{DropEvent, FileDropListener};
    use raw_window_handle::{HasDisplayHandle, RawDisplayHandle};
    use slint::winit_030::WinitWindowAccessor;

    let display = window
        .with_winit_window(|w| match w.display_handle().ok()?.as_raw() {
            RawDisplayHandle::Wayland(d) => Some(d.display),
            _ => None,
        })
        .flatten()?;
    let ui = Arc::clone(ui);
    // SAFETY: the display belongs to the event loop. `run_desktop_app` drops the listener right
    // after the loop returns, while the loop still owns the connection.
    unsafe {
        FileDropListener::start(display, move |event| match event {
            DropEvent::Hover => ui.show_file_drag(true),
            DropEvent::Leave => ui.show_file_drag(false),
            DropEvent::Dropped(files) => ui.drop_files(files),
        })
    }
}

fn capture_settings_backdrop(dash: &DashboardWindow) {
    if let Ok(snap) = dash.window().take_snapshot() {
        dash.set_settings_backdrop(blur_snapshot(&snap));
    } else {
        dash.set_settings_backdrop(slint::Image::default());
    }
}

/// Keep the first setup in step with the models on disk and the running downloads.
fn sync_onboarding_downloads(dash: &DashboardWindow, snap: &UiSyncSnapshot, cached: &[&str]) {
    if !dash.get_onboarding_active() {
        return;
    }
    let selected = dash.get_onboarding_selected_model();
    dash.set_onboarding_model_cached(cached.contains(&selected.as_str()));
    dash.set_onboarding_model_downloading(snap.downloading_key.as_deref() == Some(selected.as_str()));
}

fn capture_tour_backdrop(dash: &DashboardWindow) {
    let was_tour = dash.get_tour_active();
    dash.set_tour_active(false);
    if let Ok(snap) = dash.window().take_snapshot() {
        dash.set_tour_backdrop(blur_snapshot_strong(&snap));
    } else {
        dash.set_tour_backdrop(slint::Image::default());
    }
    dash.set_tour_active(was_tour);
}

/// Open a step of the interactive guide together with the tab it talks about.
fn show_tour_step(dash: &DashboardWindow, step: usize) {
    let steps = dash.global::<Tour>().get_steps();
    let step = step.min(steps.row_count().saturating_sub(1));
    dash.set_tour_step(step as i32);
    if let Some(info) = steps.row_data(step).filter(|info| !info.tab.is_empty()) {
        dash.set_active_tab(info.tab);
    }
    dash.set_tour_active(true);
    capture_tour_backdrop(dash);
    // The tab may scroll to the highlighted section after its first layout, so look again then.
    let dash_w = dash.as_weak();
    slint::Timer::single_shot(std::time::Duration::from_millis(80), move || {
        if let Some(d) = dash_w.upgrade().filter(|d| d.get_tour_active()) {
            capture_tour_backdrop(&d);
        }
    });
}

fn hide_tour(dash: &DashboardWindow) {
    dash.set_tour_active(false);
    dash.set_tour_backdrop(slint::Image::default());
}

fn wire_dashboard_callbacks(ctrl: &Rc<RefCell<AppController>>) {
    let Some(dash) = ctrl.borrow().dashboard.as_ref().map(|d| d.as_weak()) else {
        return;
    };
    let Some(dash) = dash.upgrade() else {
        return;
    };

    // Window close hides rather than quitting the tray app.
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.window().on_close_requested(move || {
            let mut c = ctrl_w.borrow_mut();
            c.flush_dashboard_active_time();
            c.stop_mic_test();
            c.stop_overlay_preview();
            if let Some(cancel) = c.hotkey_capture_cancel.take() {
                cancel.store(true, Ordering::Release);
                let _ = c.coordinator.register_hotkey();
            }
            if let Some(d) = dash_w.upgrade() {
                d.set_hotkey_capturing(false);
                d.set_window_in_front(false);
            }
            slint::CloseRequestResponse::HideWindow
        });
    }

    // Recovery banner
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_paste_recovery_to_previous(move || {
            let (coord, overlay, ui_sink) = {
                let c = ctrl_w.borrow();
                (
                    c.coordinator.clone(),
                    Arc::clone(&c.overlay),
                    Arc::clone(&c.ui_sink),
                )
            };
            overlay.hide_recovery();
            let dash_w2 = dash_w.clone();
            let _ = thread::Builder::new()
                .name("eqho-paste-recovery".into())
                .spawn(move || match coord.paste_recovery_to_previous_window() {
                    Ok(_) => {
                        crate::usage_stats::record_recovered();
                        let _ = slint::invoke_from_event_loop(move || {
                            if let Some(d) = dash_w2.upgrade() {
                                d.set_recovery_text("".into());
                                d.set_recovery_paste_target("".into());
                            }
                        });
                    }
                    Err(msg) => {
                        ui_sink.notify(&msg);
                    }
                });
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_copy_recovery(move || {
            let c = ctrl_w.borrow();
            if c.coordinator.copy_last_dictation().is_ok() {
                crate::usage_stats::record_recovered();
            }
            c.overlay.hide_recovery();
            {
                let mut snap = c.snapshot.lock().unwrap_or_else(|e| e.into_inner());
                snap.recovery_text = None;
                snap.recovery_paste_target = None;
            }
            c.ui_sink.refresh_tray();
            if let Some(d) = dash_w.upgrade() {
                d.set_recovery_text("".into());
                d.set_recovery_paste_target("".into());
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_view_recovery_in_history(move || {
            let c = ctrl_w.borrow();
            c.overlay.hide_recovery();
            if let Some(d) = dash_w.upgrade() {
                d.set_showing_trash(false);
                d.set_active_tab("history".into());
            }
            c.refresh_history();
        });
    }
    #[cfg(feature = "store")]
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_buy_clicked(move || {
            let (is_demo, error_log) = {
                let c = ctrl_w.borrow();
                (c.demo_license_active, c.error_log.clone())
            };
            if is_demo {
                // Shows what happens after buying. Nothing is bought.
                error_log.log(Some("demo_purchase"), "demo: purchase shown");
                let ctrl = Rc::downgrade(&ctrl_w);
                slint::Timer::single_shot(std::time::Duration::from_millis(1500), move || {
                    if let Some(ctrl) = ctrl.upgrade() {
                        {
                            let mut c = ctrl.borrow_mut();
                            let now = c.license_now;
                            c.apply_license_state(LicenseState::Full, now);
                        }
                        unlimited_unlocked(&ctrl);
                    }
                });
                return;
            }
            let hwnd = dash_w
                .upgrade()
                .and_then(|d| raw_win32_hwnd(d.window()));
            store_license::trigger_purchase(hwnd);
        });
    }
    #[cfg(feature = "store")]
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_close_unlimited(move || {
            ctrl_w.borrow_mut().too_long_file = None;
            if let Some(d) = dash_w.upgrade() {
                d.set_unlimited_dialog("".into());
                d.set_unlimited_buying(false);
            }
        });
    }
    #[cfg(feature = "store")]
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_audio_file_too_long(move |path, is_started| {
            let path = PathBuf::from(path.as_str());
            let mut c = ctrl_w.borrow_mut();
            if let Some(d) = &c.dashboard {
                d.set_unlimited_body(
                    file_limit_text(&file_queue::display_name(&path), is_started).into(),
                );
                d.set_unlimited_problem("".into());
                d.set_unlimited_dialog("file".into());
            }
            c.too_long_file = Some(path);
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_dismiss_recovery(move || {
            let c = ctrl_w.borrow();
            c.overlay.hide_recovery();
            {
                let mut snap = c.snapshot.lock().unwrap_or_else(|e| e.into_inner());
                snap.recovery_text = None;
                snap.recovery_paste_target = None;
            }
            c.ui_sink.refresh_tray();
            if let Some(d) = dash_w.upgrade() {
                d.set_recovery_text("".into());
                d.set_recovery_paste_target("".into());
            }
        });
    }

    // TopBar, Settings modal & Interactive Guide tour
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_tab_selected(move |t| {
            let tab_s = t.to_string();
            if tab_s != "models" {
                let c = ctrl_w.borrow();
                let cleared = {
                    let mut snap = c.snapshot.lock().unwrap_or_else(|e| e.into_inner());
                    snap.ready_key.take().is_some()
                };
                if cleared {
                    c.refresh_models();
                }
            }
            if let Some(d) = dash_w.upgrade() {
                d.set_active_tab(t.clone());
                if d.get_tour_active() {
                    // The guide follows along when another tab is opened by hand.
                    let step = d.global::<Tour>().get_steps().iter().position(|s| s.tab == t);
                    show_tour_step(&d, step.unwrap_or(0));
                }
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_header_status_action_clicked(move |action_kind| match action_kind.as_str() {
            "setup" => {
                let has_model = {
                    let c = ctrl_w.borrow();
                    let dir = c
                        .settings
                        .lock()
                        .unwrap_or_else(|e| e.into_inner())
                        .resolve_model_dir();
                    !cached_model_keys(&dir).is_empty()
                };
                if has_model {
                    if let Some(d) = dash_w.upgrade() {
                        d.set_active_tab("general".into());
                    }
                    ctrl_w.borrow_mut().refresh_mics(true);
                } else if let Some(d) = dash_w.upgrade() {
                    d.set_active_tab("models".into());
                    d.set_model_category_index(0);
                }
            }
            "retry" => {
                let retry_key = {
                    let c = ctrl_w.borrow();
                    let s = c.settings.lock().unwrap_or_else(|e| e.into_inner()).clone();
                    let snap = c.snapshot.lock().unwrap_or_else(|e| e.into_inner()).clone();
                    snap.download_error_key.unwrap_or_else(|| {
                        let use_gpu = effective_uses_gpu(&s.engine_backend, c.hw_specs);
                        let eff_specs = if use_gpu {
                            c.hw_specs
                        } else {
                            HardwareSpecs {
                                gpu_vram_mb: 0,
                                ..c.hw_specs
                            }
                        };
                        chosen_speech_option(
                            &s.language,
                            &s.dictation_quality,
                            &s.model_size,
                            eff_specs,
                            use_gpu,
                        )
                        .map(|o| o.model_key.to_owned())
                        .unwrap_or(s.model_size)
                    })
                };
                if !retry_key.is_empty() {
                    if let Some(d) = dash_w.upgrade() {
                        d.set_active_tab("models".into());
                        d.set_model_category_index(0);
                    }
                    {
                        let c = ctrl_w.borrow();
                        let mut snap = c.snapshot.lock().unwrap_or_else(|e| e.into_inner());
                        snap.dismissed_speech_notice_key = None;
                    }
                    ctrl_w.borrow_mut().start_download(retry_key);
                }
            }
            _ => {}
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_open_settings(move || {
            if let Some(d) = dash_w.upgrade() {
                // Opening Settings is what the last step of the guide suggests, so that ends it.
                let last = d.global::<Tour>().get_steps().row_count() as i32 - 1;
                if d.get_tour_active() && d.get_tour_step() == last {
                    ctrl_w.borrow().mark_tour_done();
                }
                hide_tour(&d);
                d.set_settings_open(false);
                capture_settings_backdrop(&d);
                d.set_settings_open(true);
            }
            ctrl_w.borrow().sync_overlay_preview();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_close_settings(move || {
            if let Some(d) = dash_w.upgrade() {
                d.set_settings_open(false);
                d.set_settings_backdrop(slint::Image::default());
            }
            ctrl_w.borrow().stop_overlay_preview();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_settings_section_changed(move |_section| {
            ctrl_w.borrow().sync_overlay_preview();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_overlay_preview_toggled(move |_active| {
            ctrl_w.borrow().sync_overlay_preview();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_start_tour(move || {
            ctrl_w.borrow().stop_overlay_preview();
            if let Some(d) = dash_w.upgrade() {
                d.set_settings_open(false);
                d.set_settings_backdrop(slint::Image::default());
                show_tour_step(&d, 0);
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_tour_next(move || {
            if let Some(d) = dash_w.upgrade() {
                let next = d.get_tour_step().max(0) as usize + 1;
                if next >= d.global::<Tour>().get_steps().row_count() {
                    hide_tour(&d);
                    d.set_tour_step(0);
                    d.set_active_tab("general".into());
                    ctrl_w.borrow().mark_tour_done();
                } else {
                    show_tour_step(&d, next);
                }
            }
        });
    }
    {
        let dash_w = dash.as_weak();
        dash.on_tour_back(move || {
            if let Some(d) = dash_w.upgrade() {
                show_tour_step(&d, (d.get_tour_step() - 1).max(0) as usize);
            }
        });
    }
    {
        let dash_w = dash.as_weak();
        dash.on_tour_go(move |step| {
            if let Some(d) = dash_w.upgrade() {
                show_tour_step(&d, step.max(0) as usize);
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_dismiss_tour(move || {
            if let Some(d) = dash_w.upgrade() {
                hide_tour(&d);
            }
            ctrl_w.borrow().mark_tour_done();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_theme_toggled(move || {
            let c = ctrl_w.borrow();
            let currently_dark = c.resolved_is_dark();
            let next_mode = if currently_dark { "light" } else { "dark" };
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .theme = next_mode.to_owned();
            c.save_settings(false);
            c.apply_theme_and_overlay();
            if let Some(d) = dash_w.upgrade() {
                d.set_theme_mode_index(if currently_dark { 0 } else { 1 });
                if d.get_tour_active() {
                    capture_tour_backdrop(&d);
                }
            }
        });
    }

    // General tab
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_mic_selected(move |idx| {
            let mut c = ctrl_w.borrow_mut();
            let dev = if idx <= 0 {
                None
            } else {
                c.mic_devices
                    .get((idx - 1) as usize)
                    .map(|d| d.index as i32)
            };
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .audio_device = dev;
            c.save_settings(false);
            if c.mic_test_stream.is_some() {
                c.start_mic_test();
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_refresh_mics(move || {
            ctrl_w.borrow_mut().refresh_mics(true);
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_vad_sensitivity_changed(move |pct| {
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .vad_sensitivity = f64::from(pct) / 100.0;
            c.save_settings(false);
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_start_hotkey_capture(move || {
            let mut c = ctrl_w.borrow_mut();
            if let Some(prev) = c.hotkey_capture_cancel.take() {
                prev.store(true, Ordering::Release);
            }
            // Pause the live global hotkey while capturing so pressing the current hotkey
            // (e.g. Alt+Q) never activates dictation during capture.
            c.coordinator.unregister_hotkey();
            if let Some(d) = dash_w.upgrade() {
                d.set_hotkey_capturing(true);
            }
            let cancel = Arc::new(AtomicBool::new(false));
            c.hotkey_capture_cancel = Some(Arc::clone(&cancel));
            spawn_hotkey_capture(
                cancel,
                dash_w.clone(),
                Arc::clone(&c.settings),
                c.settings_path.clone(),
                c.coordinator.clone(),
                Arc::clone(&c.snapshot),
                c.ui_sink.tray_weak.clone(),
            );
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_cancel_hotkey_capture(move || {
            let mut c = ctrl_w.borrow_mut();
            if let Some(cancel) = c.hotkey_capture_cancel.take() {
                cancel.store(true, Ordering::Release);
                c.hotkey_ok = c.coordinator.register_hotkey().is_ok();
            }
            if let Some(d) = dash_w.upgrade() {
                d.set_hotkey_capturing(false);
                d.set_onboarding_hotkey_ok(c.hotkey_ok);
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_hotkey_capture_key(move |ctrl_k, alt_k, shift_k, meta_k, text| {
            let Some(combo) = slint_key_to_hotkey_combo(ctrl_k, alt_k, shift_k, meta_k, text.as_str())
            else {
                return false;
            };
            let mut c = ctrl_w.borrow_mut();
            if let Some(cancel) = c.hotkey_capture_cancel.take() {
                cancel.store(true, Ordering::Release);
            }
            let new_settings = {
                let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                s.hotkey = combo.clone();
                s.save_soon(&c.settings_path);
                s.clone()
            };
            c.coordinator.apply_settings(new_settings, false);
            c.hotkey_ok = c.coordinator.register_hotkey().is_ok();
            let dictation_allowed = {
                let mut snap = c.snapshot.lock().unwrap_or_else(|e| e.into_inner());
                snap.hotkey = combo.clone();
                snap.dictation_allowed
            };
            let display = eqho_ui::format_hotkey_display(&combo);
            let tooltip = if dictation_allowed {
                status_summary_title(false, &combo)
            } else {
                "Your trial has ended.".to_owned()
            };
            if let Some(d) = dash_w.upgrade() {
                d.set_hotkey_capturing(false);
                d.set_hotkey_display(display.into());
                d.set_onboarding_hotkey_ok(c.hotkey_ok);
            }
            if let Some(t) = c.ui_sink.tray_weak.upgrade() {
                t.set_tray_tooltip(tooltip.into());
            }
            true
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_hotkey_mode_changed(move |idx| {
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .hotkey_mode = if idx == 1 {
                "hold".to_owned()
            } else {
                "toggle".to_owned()
            };
            c.save_settings(false);
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_language_selected(move |idx| {
            let (switch, effective_model, effective_lang) = {
                let c = ctrl_w.borrow();
                let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                let code = language_code_for_index_with_favorites(idx, &s.favorite_languages);
                let cached = cached_model_keys(&s.resolve_model_dir());
                let switch = switch_speech_language(&mut s, code, &cached, c.hw_specs);
                (switch, s.model_size.clone(), s.language.clone())
            };
            {
                let c = ctrl_w.borrow();
                {
                    let mut snap = c.snapshot.lock().unwrap_or_else(|e| e.into_inner());
                    snap.dismissed_speech_notice_key = None;
                    snap.ready_key = switch.reuses_model.then(|| effective_model.clone());
                    if switch.loads_model {
                        snap.loading_key = Some(effective_model.clone());
                    }
                }
                c.save_settings(false);
                c.apply_theme_and_overlay();
                if let Some(d) = dash_w.upgrade() {
                    d.set_language_warning(
                        language_warning_text(&effective_lang, &effective_model)
                        .into(),
                    );
                }
                c.refresh_models();
                let rec_key = recommend_model_for_specs(c.hw_specs, &effective_lang);
                c.refresh_onboarding_models(Some(rec_key));
                if switch.loads_model {
                    let coord = c.coordinator.clone();
                    let _ = thread::Builder::new()
                        .name("eqho-lang-dropdown-reload".into())
                        .spawn(move || {
                            let _ = coord.preload_model();
                        });
                }
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_language_favorite_toggled(move |code| {
            let c = ctrl_w.borrow();
            let (lang, favorites, engine_backend) = {
                let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                let _ = s.toggle_favorite_language(code.as_str());
                (
                    s.language.clone(),
                    s.favorite_languages.clone(),
                    s.engine_backend.clone(),
                )
            };
            c.save_settings(false);
            c.apply_theme_and_overlay();
            if let Some(d) = dash_w.upgrade() {
                d.set_language_options(ModelRc::new(VecModel::from(
                    build_language_options_with_favorites(&favorites),
                )));
                d.set_language_index(language_index_for_code_with_favorites(&lang, &favorites));
                let q = d.get_language_sheet_query().to_string();
                d.set_language_sheet_rows(ModelRc::new(VecModel::from(
                    build_language_sheet_rows_for_specs(
                        &lang,
                        &favorites,
                        &q,
                        c.hw_specs,
                        &engine_backend,
                    ),
                )));
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_quality_selected(move |tier_idx| {
            let (model_key, is_cached) = {
                let c = ctrl_w.borrow();
                let s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                let lang = s.language.clone();
                let use_gpu = eqho_ui::effective_uses_gpu(&s.engine_backend, c.hw_specs);
                let key =
                    eqho_ui::quality_tier_model_key_for_hardware(&lang, tier_idx, use_gpu).to_owned();
                let model_dir = s.resolve_model_dir();
                let cached = is_speech_model_cached(&model_dir, &key);
                (key, cached)
            };
            if is_cached {
                // If another model was downloading, cancel it immediately so switching Quality
                // never requires hunting down Cancel first.
                {
                    let has_active_dl = ctrl_w
                        .borrow()
                        .snapshot
                        .lock()
                        .unwrap_or_else(|e| e.into_inner())
                        .downloading_key
                        .is_some();
                    if has_active_dl {
                        ctrl_w.borrow_mut().cancel_download("");
                    }
                }
                let c = ctrl_w.borrow();
                let (effective_lang, lang_changed, was_en_only) = {
                    let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                    let prev_en = is_english_only_model(&s.model_size);
                    s.model_size = model_key.clone();
                    let changed = is_english_only_model(&model_key) && s.language != "en";
                    if changed {
                        s.language = "en".to_owned();
                        s.record_recent_language("en");
                    }
                    (s.language.clone(), changed, prev_en)
                };
                {
                    let mut snap = c.snapshot.lock().unwrap_or_else(|e| e.into_inner());
                    snap.downloading_key = None;
                    snap.loading_key = Some(model_key.clone());
                }
                c.save_settings(false);
                if lang_changed {
                    c.apply_theme_and_overlay();
                }
                if was_en_only
                    && !is_english_only_model(&model_key)
                    && let Some(d) = dash_w.upgrade()
                {
                    d.set_transcribe_language_index(0);
                }
                c.refresh_models();
                if let Some(d) = dash_w.upgrade() {
                    d.set_language_warning(
                        language_warning_text(&effective_lang, &model_key)
                            .into(),
                    );
                }
                let coord = c.coordinator.clone();
                let _ = thread::Builder::new()
                    .name("eqho-model-reload".into())
                    .spawn(move || {
                        let _ = coord.preload_model();
                    });
            } else {
                // Not downloaded yet: auto-start downloading in background with inline progress + Cancel.
                ctrl_w.borrow_mut().start_download(model_key);
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_cancel_quality_download(move || {
            let key = {
                let c = ctrl_w.borrow();
                let snap = c.snapshot.lock().unwrap_or_else(|e| e.into_inner());
                snap.downloading_key.clone().unwrap_or_default()
            };
            ctrl_w.borrow_mut().cancel_download(&key);
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_initial_prompt_changed(move |txt| {
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .initial_prompt = txt.to_string();
            c.save_settings(false);
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_format_cleanup_toggled(move |v| {
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .format_cleanup = v;
            c.save_settings(false);
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_clean_up_speech_toggled(move |v| {
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .clean_up_speech = v;
            c.save_settings(false);
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_sound_feedback_toggled(move |v| {
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .sound_feedback = v;
            c.save_settings(false);
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_voice_note_button_toggled(move |v| {
            let c = ctrl_w.borrow();
            {
                let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                s.voice_note_button = v;
                if v {
                    // Turned on again: everywhere, as the row says.
                    s.voice_note_hidden_apps.clear();
                }
            }
            c.save_settings(false);
            if let Some(d) = &c.dashboard {
                show_voice_note_apps(d, &c.settings);
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_wrong_language_alert_toggled(move |v| {
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .wrong_language_alert = v;
            c.save_settings(false);
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_history_enabled_toggled(move |v| {
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .history_enabled = v;
            c.save_settings(false);
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_save_voice_recordings_toggled(move |v| {
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .save_voice_recordings = v;
            c.save_settings(false);
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_delivery_mode_changed(move |idx| {
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .delivery_mode = delivery_mode_key(idx).to_owned();
            c.save_settings(false);
            c.apply_theme_and_overlay();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_paste_mode_changed(move |idx| {
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .auto_paste = idx == 0;
            c.save_settings(false);
        });
    }

    // Language tab callbacks (Dictation Language, Quality cards, NoticeBox, grouped Downloaded list)
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_language_sheet_query_changed(move |query| {
            let (lang, favorites, hw_specs, engine_backend) = {
                let c = ctrl_w.borrow();
                let s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                (
                    s.language.clone(),
                    s.favorite_languages.clone(),
                    c.hw_specs,
                    s.engine_backend.clone(),
                )
            };
            if let Some(d) = dash_w.upgrade() {
                d.set_language_sheet_rows(ModelRc::new(VecModel::from(
                    build_language_sheet_rows_for_specs(
                        &lang,
                        &favorites,
                        query.as_str(),
                        hw_specs,
                        &engine_backend,
                    ),
                )));
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_select_language_code(move |code| {
            let code_s = code.trim().to_ascii_lowercase();
            let (switch, effective_model, effective_lang) = {
                let c = ctrl_w.borrow();
                let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                let cached = cached_model_keys(&s.resolve_model_dir());
                let switch = switch_speech_language(&mut s, &code_s, &cached, c.hw_specs);
                (switch, s.model_size.clone(), s.language.clone())
            };
            {
                let c = ctrl_w.borrow();
                {
                    let mut snap = c.snapshot.lock().unwrap_or_else(|e| e.into_inner());
                    snap.dismissed_speech_notice_key = None;
                    snap.ready_key = switch.reuses_model.then(|| effective_model.clone());
                    if switch.loads_model {
                        snap.loading_key = Some(effective_model.clone());
                    }
                }
                c.save_settings(false);
                c.apply_theme_and_overlay();
                if let Some(d) = dash_w.upgrade() {
                    d.set_language_warning(
                        language_warning_text(&effective_lang, &effective_model)
                        .into(),
                    );
                }
                c.refresh_models();
                let rec_key = recommend_model_for_specs(c.hw_specs, &effective_lang);
                c.refresh_onboarding_models(Some(rec_key));
                if switch.loads_model {
                    let coord = c.coordinator.clone();
                    let _ = thread::Builder::new()
                        .name("eqho-lang-model-reload".into())
                        .spawn(move || {
                            let _ = coord.preload_model();
                        });
                }
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_select_language_script(move |script_id| {
            let sid = script_id.trim().to_ascii_lowercase();
            if sid.is_empty() {
                return;
            }
            {
                let c = ctrl_w.borrow();
                let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                let lang = s.language.trim().to_ascii_lowercase();
                s.language_scripts.insert(lang, sid);
            }
            let c = ctrl_w.borrow();
            c.save_settings(false);
            c.refresh_models();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_choose_speech_quality(move |quality_id| {
            let Some(q) = DictationQuality::parse(quality_id.as_str()) else {
                return;
            };
            let (switch, effective_model, effective_lang) = {
                let c = ctrl_w.borrow();
                let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                let cached = cached_model_keys(&s.resolve_model_dir());
                let switch = switch_speech_quality(&mut s, q, &cached, c.hw_specs);
                (switch, s.model_size.clone(), s.language.clone())
            };
            let c = ctrl_w.borrow();
            {
                let mut snap = c.snapshot.lock().unwrap_or_else(|e| e.into_inner());
                snap.dismissed_speech_notice_key = None;
                snap.ready_key = switch.reuses_model.then(|| effective_model.clone());
                if switch.loads_model {
                    snap.loading_key = Some(effective_model.clone());
                }
            }
            c.save_settings(false);
            c.refresh_models();
            if let Some(d) = dash_w.upgrade() {
                d.set_language_warning(
                    language_warning_text(&effective_lang, &effective_model)
                    .into(),
                );
            }
            if switch.loads_model {
                let coord = c.coordinator.clone();
                let _ = thread::Builder::new()
                    .name("eqho-quality-model-reload".into())
                    .spawn(move || {
                        let _ = coord.preload_model();
                    });
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        // "Open folder" is the only button a message has. Downloads start on the cards.
        dash.on_speech_notice_action(move |action_kind| {
            if action_kind.as_str() == "open_folder" {
                let model_dir = ctrl_w
                    .borrow()
                    .settings
                    .lock()
                    .unwrap_or_else(|e| e.into_inner())
                    .resolve_model_dir();
                let _ = std::fs::create_dir_all(&model_dir);
                open_folder(&model_dir);
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_dismiss_speech_notice(move || {
            let c = ctrl_w.borrow();
            let s = c.settings.lock().unwrap_or_else(|e| e.into_inner()).clone();
            let model_dir = s.resolve_model_dir();
            let cached = cached_model_keys(&model_dir);
            let free_storage_bytes = available_disk_bytes(&model_dir);
            {
                let mut snap = c.snapshot.lock().unwrap_or_else(|e| e.into_inner());
                let state = resolve_speech_language_tab(&SpeechLanguageTabInput {
                    language_code: &s.language,
                    language_scripts: &s.language_scripts,
                    stored_quality: &s.dictation_quality,
                    active_model_key: &s.model_size,
                    cached_keys: &cached,
                    downloading_key: snap.downloading_key.as_deref(),
                    loading_key: snap.loading_key.as_deref(),
                    download_progress: snap.download_progress,
                    download_detail: &snap.download_detail,
                    error_key: snap.download_error_key.as_deref(),
                    ready_key: snap.ready_key.as_deref(),
                    free_storage_bytes,
                    specs: c.hw_specs,
                    engine_backend: &s.engine_backend,
                    owned_cards: &s.downloaded_cards,
                    recent_languages: &s.recent_languages,
                    dismissed_notice_key: None,
                });
                if !state.notice_key.is_empty() {
                    snap.dismissed_speech_notice_key = Some(state.notice_key);
                }
                if state.notice.kind == "ready" {
                    snap.ready_key = None;
                }
            }
            c.refresh_models();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_remove_downloaded_speech(move |row_id, model_key| {
            let c = ctrl_w.borrow();
            let (model_dir, delete_files) = {
                let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                let dir = s.resolve_model_dir();
                let cached = cached_model_keys(&dir);
                let delete =
                    remove_speech_card(&mut s, &row_id, &model_key, &cached, c.hw_specs);
                (dir, delete)
            };
            if delete_files {
                let _ = remove_speech_model_files(&model_dir, &model_key);
            }
            {
                let mut snap = c.snapshot.lock().unwrap_or_else(|e| e.into_inner());
                if snap.ready_key.as_deref() == Some(model_key.as_str()) {
                    snap.ready_key = None;
                }
                snap.dismissed_speech_notice_key = None;
            }
            c.save_settings(false);
            c.refresh_models();
        });
    }

    // Models tab (legacy / shared actions)
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_engine_backend_changed(move |idx| {
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .engine_backend = engine_backend_key(idx).to_owned();
            c.save_settings(false);
            c.refresh_models();
            c.refresh_active_engine_display();
            let coord = c.coordinator.clone();
            let _ = thread::Builder::new()
                .name("eqho-engine-reload".into())
                .spawn(move || {
                    let _ = coord.preload_model();
                });
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_speech_filter_changed(move || {
            ctrl_w.borrow().refresh_models();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_select_model(move |key| {
            let c = ctrl_w.borrow();
            let (lang, lang_changed, was_en_only) = {
                let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                let prev_en = is_english_only_model(&s.model_size);
                s.model_size = key.to_string();
                let changed = is_english_only_model(&key) && s.language != "en";
                if changed {
                    s.language = "en".to_owned();
                    s.record_recent_language("en");
                }
                (s.language.clone(), changed, prev_en)
            };
            {
                let mut snap = c.snapshot.lock().unwrap_or_else(|e| e.into_inner());
                if snap.downloading_key.as_deref() == Some(key.as_str()) {
                    snap.downloading_key = None;
                }
                snap.loading_key = Some(key.to_string());
            }
            // Never reload model synchronously on the UI thread; the background thread below handles preload.
            c.save_settings(false);
            if lang_changed {
                c.apply_theme_and_overlay();
            }
            if was_en_only
                && !is_english_only_model(&key)
                && let Some(d) = dash_w.upgrade()
            {
                d.set_transcribe_language_index(0);
            }
            c.refresh_models();
            if let Some(d) = dash_w.upgrade() {
                d.set_language_warning(
                    language_warning_text(&lang, &key).into(),
                );
            }
            let coord = c.coordinator.clone();
            let _ = thread::Builder::new()
                .name("eqho-model-reload".into())
                .spawn(move || {
                    let _ = coord.preload_model();
                });
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_download_model(move |key| {
            {
                // Trying again shows the message again, also when the last one was closed.
                let c = ctrl_w.borrow();
                let mut snap = c.snapshot.lock().unwrap_or_else(|e| e.into_inner());
                snap.dismissed_speech_notice_key = None;
            }
            ctrl_w.borrow_mut().start_download(key.to_string());
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_cancel_download_model(move |key| {
            ctrl_w.borrow_mut().cancel_download(&key);
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_delete_model(move |key| {
            let c = ctrl_w.borrow();
            let (selected, model_dir) = {
                let s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                (s.model_size.clone(), s.resolve_model_dir())
            };
            if selected == key.as_str() {
                return;
            }
            let _ = remove_speech_model_files(&model_dir, &key);
            c.refresh_models();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_open_model_folder(move || {
            let model_dir = ctrl_w
                .borrow()
                .settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .resolve_model_dir();
            let _ = std::fs::create_dir_all(&model_dir);
            open_folder(&model_dir);
        });
    }

    // History tab (with Trash bin & Copy feedback state)
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_history_filter_changed(move || {
            if let Some(d) = dash_w.upgrade() {
                d.set_history_status("".into());
            }
            ctrl_w.borrow().refresh_history();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_copy_history_entry(move |ts_key, txt| {
            {
                let c = ctrl_w.borrow();
                let _ = c.platform.set_text(&txt, false);
                let base_key = ts_key.strip_suffix(":orig").unwrap_or(ts_key.as_str());
                let key = base_key.to_owned();
                c.history_worker
                    .change(move |h| matches!(h.clear_paste_failed_by_key(&key), Ok(true)));
            }
            if let Some(d) = dash_w.upgrade() {
                d.set_copied_ts_key(ts_key.clone());
                d.set_history_status("Copied to clipboard".into());
                let dash_clear = dash_w.clone();
                let key_clear = ts_key;
                slint::Timer::single_shot(std::time::Duration::from_millis(1500), move || {
                    if let Some(d2) = dash_clear.upgrade()
                        && d2.get_copied_ts_key() == key_clear
                    {
                        d2.set_copied_ts_key("".into());
                    }
                });
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_mark_history_copied(move |ts_key| {
            // Defer slightly so the read-only TextInput finishes its native Ctrl+C selection copy
            // before refreshing history rows clears the yellow "Not pasted" highlight.
            let ctrl_defer = Rc::clone(&ctrl_w);
            let key_owned = ts_key.to_string();
            slint::Timer::single_shot(std::time::Duration::from_millis(50), move || {
                let c = ctrl_defer.borrow();
                c.history_worker
                    .change(move |h| matches!(h.clear_paste_failed_by_key(&key_owned), Ok(true)));
            });
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_delete_history_entry(move |ts_key| {
            if let Ok(ts) = ts_key.parse::<f64>() {
                let c = ctrl_w.borrow();
                c.history_worker.change(move |h| {
                    let _ = h.move_to_trash(ts);
                    true
                });
                if let Some(d) = dash_w.upgrade() {
                    d.set_history_status("Moved to Trash".into());
                }
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_clear_history(move || {
            let c = ctrl_w.borrow();
            c.history_worker.change(|h| {
                let _ = h.move_all_to_trash();
                true
            });
            if let Some(d) = dash_w.upgrade() {
                d.set_history_status("Moved all to Trash".into());
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_toggle_trash_view(move |show_trash| {
            if let Some(d) = dash_w.upgrade() {
                d.set_showing_trash(show_trash);
                d.set_history_status("".into());
            }
            ctrl_w.borrow().refresh_history();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_restore_trash_entry(move |ts_key| {
            if let Ok(ts) = ts_key.parse::<f64>() {
                let c = ctrl_w.borrow();
                c.history_worker.change(move |h| {
                    let _ = h.restore_from_trash(ts);
                    true
                });
                if let Some(d) = dash_w.upgrade() {
                    d.set_history_status("Restored to History".into());
                }
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_delete_trash_permanently(move |ts_key| {
            if let Ok(ts) = ts_key.parse::<f64>() {
                let c = ctrl_w.borrow();
                c.history_worker.change(move |h| {
                    let _ = h.delete(ts);
                    true
                });
                if let Some(d) = dash_w.upgrade() {
                    d.set_history_status("Deleted permanently".into());
                }
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_empty_trash(move || {
            let c = ctrl_w.borrow();
            c.history_worker.change(|h| {
                let _ = h.empty_trash();
                true
            });
            if let Some(d) = dash_w.upgrade() {
                d.set_history_status("Trash emptied".into());
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_transcribe_model_selected(move |idx| {
            let (tr_lang_code, use_gpu, key, is_cached, cached, opt_title) = {
                let c = ctrl_w.borrow();
                let s = c.settings.lock().unwrap_or_else(|e| e.into_inner()).clone();
                let dir = s.resolve_model_dir();
                let use_gpu = effective_uses_gpu(&s.engine_backend, c.hw_specs);
                let tr_lang_idx = dash_w
                    .upgrade()
                    .map(|d| d.get_transcribe_language_index())
                    .unwrap_or(0);
                let lang_code =
                    transcribe_language_code_for_index(tr_lang_idx, &s.favorite_languages);
                let key = transcribe_model_key_for_language(lang_code, use_gpu, idx).to_owned();
                let cached = cached_model_keys(&dir);
                let is_cached = cached.contains(&key.as_str());
                let title = eqho_ui::transcribe_quality_options(lang_code, use_gpu)
                    .get(idx.max(0) as usize)
                    .map(|o| o.title())
                    .unwrap_or("High quality");
                (lang_code, use_gpu, key, is_cached, cached, title)
            };
            if is_cached {
                let c = ctrl_w.borrow();
                if let Some(d) = dash_w.upgrade() {
                    set_audio_hint(
                        &d,
                        &transcribe_language_hint_for_quality(tr_lang_code, use_gpu, idx, &cached),
                    );
                    d.set_transcribe_status("".into());
                }
                // Keep live dictation model synced when Audio is set to the same language.
                let same_lang = {
                    let s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                    s.language.eq_ignore_ascii_case(tr_lang_code)
                };
                if same_lang {
                    {
                        let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                        s.model_size = key.clone();
                        s.dictation_quality = if opt_title.eq_ignore_ascii_case("light") {
                            "light".to_owned()
                        } else {
                            "high".to_owned()
                        };
                    }
                    c.save_settings(false);
                    c.refresh_models();
                    let coord = c.coordinator.clone();
                    let _ = thread::Builder::new()
                        .name("eqho-transcribe-model-reload".into())
                        .spawn(move || {
                            let _ = coord.preload_model();
                        });
                }
            } else {
                if let Some(d) = dash_w.upgrade() {
                    d.set_transcribe_status(format!("Downloading {opt_title}…").into());
                }
                ctrl_w.borrow_mut().start_download(key);
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_transcribe_language_selected(move |idx| {
            let c = ctrl_w.borrow();
            let s = c.settings.lock().unwrap_or_else(|e| e.into_inner()).clone();
            let dir = s.resolve_model_dir();
            let cached = cached_model_keys(&dir);
            let use_gpu = effective_uses_gpu(&s.engine_backend, c.hw_specs);
            let code = transcribe_language_code_for_index(idx, &s.favorite_languages);
            let opts = build_transcribe_model_options_for_language(code, use_gpu, &cached);
            let model_idx = transcribe_model_index_for_language(
                code,
                use_gpu,
                &s.dictation_quality,
                &s.model_size,
            );
            if let Some(d) = dash_w.upgrade() {
                d.set_transcribe_model_options(ModelRc::new(VecModel::from(
                    opts.into_iter().map(SharedString::from).collect::<Vec<_>>(),
                )));
                d.set_transcribe_model_index(model_idx);
                set_audio_hint(
                    &d,
                    &transcribe_language_hint_for_quality(code, use_gpu, model_idx, &cached),
                );
                d.set_transcribe_status("".into());
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_transcribe_filter_changed(move || {
            ctrl_w.borrow().refresh_history();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_transcribe_audio_file(move || {
            let Some(d) = dash_w.upgrade() else {
                return;
            };
            if d.get_transcribing_file() {
                return;
            }
            let c = ctrl_w.borrow();
            #[cfg(feature = "store")]
            if c.coordinator.is_dictation_suspended() {
                set_audio_status(&d, WEEKLY_LIMIT_FOR_FILES);
                return;
            }
            d.set_transcribing_file(true);
            set_audio_status(&d, "Choose an audio file…");
            let ui = Arc::clone(&c.ui_sink);
            let _ = thread::Builder::new()
                .name("eqho-pick-file".into())
                .spawn(move || {
                    let chosen = pick_audio_file();
                    ui.with_dashboard(|d| {
                        d.set_transcribing_file(false);
                        set_audio_status(&d, "");
                    });
                    ui.deliver_files(chosen.into_iter().collect());
                });
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_audio_files_arrived(move || {
            let files = {
                let c = ctrl_w.borrow();
                let mut inbox = c.ui_sink.file_inbox.lock().unwrap_or_else(|e| e.into_inner());
                std::mem::take(&mut *inbox)
            };
            queue_audio_files(&ctrl_w, files);
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_audio_file_finished(move |name, error, is_ready| {
            {
                let mut c = ctrl_w.borrow_mut();
                if is_ready {
                    c.file_queue.note_ready(&name);
                }
                if !error.is_empty() {
                    c.file_queue.note_problem(Path::new(name.as_str()), &error);
                }
            }
            start_next_audio_file(&ctrl_w);
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_audio_model_settled(move |model| audio_model_settled(&ctrl_w, &model));
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_clear_waiting_files(move || {
            let mut c = ctrl_w.borrow_mut();
            c.file_queue.clear();
            let waited_for_model = c.file_queue_model.take().is_some();
            if let Some(d) = dash_w.upgrade() {
                d.set_files_waiting(0);
                if waited_for_model {
                    set_audio_status(&d, "");
                }
            }
        });
    }
    {
        let coord = ctrl.borrow().coordinator.clone();
        let dash_w = dash.as_weak();
        dash.on_stop_audio_file(move || {
            coord.stop_file();
            if let Some(d) = dash_w.upgrade() {
                d.set_can_stop_file(false);
                set_audio_status(&d, "Stopping…");
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_retranscribe_history_audio(move |audio_rel| {
            let (tr_lang_idx, tr_model_idx) = if let Some(d) = dash_w.upgrade() {
                if d.get_transcribing_file() {
                    return;
                }
                d.set_transcribing_file(true);
                d.set_history_status("Preparing saved recording…".into());
                d.set_transcribe_status("Preparing saved recording…".into());
                (d.get_transcribe_language_index(), d.get_transcribe_model_index())
            } else {
                (0, 0)
            };
            let c = ctrl_w.borrow();
            let rel_str = audio_rel.to_string();
            let Some(full_path) = c.history.resolve_recording_path(&rel_str) else {
                if let Some(d) = dash_w.upgrade() {
                    d.set_transcribing_file(false);
                    d.set_history_status("Saved recording not found".into());
                    d.set_transcribe_status("Saved recording not found".into());
                }
                return;
            };
            if !full_path.is_file() {
                if let Some(d) = dash_w.upgrade() {
                    d.set_transcribing_file(false);
                    d.set_history_status("Saved recording file is missing".into());
                    d.set_transcribe_status("Saved recording file is missing".into());
                }
                return;
            }
            let s = c.settings.lock().unwrap_or_else(|e| e.into_inner()).clone();
            let use_gpu = effective_uses_gpu(&s.engine_backend, c.hw_specs);
            let lang_override =
                transcribe_language_code_for_index(tr_lang_idx, &s.favorite_languages).to_owned();
            let model_override =
                audio_file_model_key(
                    &lang_override,
                    use_gpu,
                    tr_model_idx,
                    &cached_model_keys(&s.resolve_model_dir()),
                )
                .to_owned();
            let coord = c.coordinator.clone();
            let ui_sink = Arc::clone(&c.ui_sink);
            let dash_w2 = dash_w.clone();
            let _ = thread::Builder::new()
                .name("eqho-retranscribe".into())
                .spawn(move || {
                    run_audio_file_transcription(
                        coord,
                        ui_sink,
                        dash_w2,
                        full_path,
                        Some(rel_str),
                        Some(lang_override),
                        Some(model_override),
                        // Saved dictations are short.
                        None,
                    );
                });
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_open_history_audio(move |audio_rel| {
            let c = ctrl_w.borrow();
            if let Some(full_path) = c.history.resolve_recording_path(audio_rel.as_str())
                && full_path.is_file()
            {
                open_folder(&full_path);
            } else if let Some(d) = dash_w.upgrade() {
                d.set_history_status("Saved recording file not found".into());
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_open_history_in_target(move |target_id, ts_key, meta_text, text| {
            let c = ctrl_w.borrow();
            let id = target_id.to_string();
            let (target_name, format, app_path) = if id == "word" {
                ("Word".to_owned(), "docx".to_owned(), String::new())
            } else {
                let s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                let Some(found) = s.export_targets.iter().find(|t| t.id == id) else {
                    if let Some(d) = dash_w.upgrade() {
                        d.set_history_status("Export target not found".into());
                    }
                    return;
                };
                (
                    found.name.clone(),
                    found.format.clone(),
                    found.app_path.clone(),
                )
            };
            if let Some(share) = ShareTarget::from_format(&format) {
                let status = share_transcript(share, &text, &c.platform);
                if c.history
                    .clear_paste_failed_by_key(ts_key.as_str())
                    .unwrap_or(false)
                {
                    c.refresh_history();
                }
                if let Some(d) = dash_w.upgrade() {
                    set_audio_status(&d, status);
                }
                return;
            }
            let export_dir = resolve_transcript_export_dir(&c.config_dir);
            match write_transcript_document(
                &export_dir,
                &format,
                "Eqho Transcript",
                meta_text.as_str(),
                text.as_str(),
            ) {
                Ok(dest) => {
                    open_file_in_app(&dest, &app_path);
                    let cleared = c
                        .history
                        .clear_paste_failed_by_key(ts_key.as_str())
                        .unwrap_or(false);
                    if cleared {
                        c.refresh_history();
                    }
                    let fname = dest
                        .file_name()
                        .and_then(|n| n.to_str())
                        .unwrap_or("transcript");
                    if let Some(d) = dash_w.upgrade() {
                        let msg = format!("Opened in {target_name} ({fname})");
                        d.set_history_status(msg.clone().into());
                        d.set_transcribe_status(msg.into());
                    }
                }
                Err(err) => {
                    if let Some(d) = dash_w.upgrade() {
                        let msg = format!("Export failed: {err}");
                        d.set_history_status(msg.clone().into());
                        d.set_transcribe_status(msg.into());
                    }
                }
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_add_export_format(move |fmt_raw| {
            let fmt = normalize_target_format(fmt_raw.as_str()).to_owned();
            let id = format!("fmt-{fmt}");
            let name = ShareTarget::from_format(&fmt)
                .map_or_else(|| default_target_name_for_format(&fmt), ShareTarget::name)
                .to_owned();
            let c = ctrl_w.borrow();
            // The panel lists what was added. A message above it would move the buttons away from
            // the mouse, so there is one only when nothing was added.
            let status = {
                let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                if s.export_targets.iter().any(|t| t.id == id) {
                    format!("{name} is already added")
                } else if s.export_targets.len() >= MAX_EXPORT_TARGETS {
                    format!("Maximum of {MAX_EXPORT_TARGETS} custom export buttons reached")
                } else {
                    s.export_targets.push(ExportTarget {
                        id,
                        name,
                        format: fmt,
                        app_path: String::new(),
                    });
                    String::new()
                }
            };
            c.save_settings(false);
            if let Some(d) = dash_w.upgrade() {
                let s = c.settings.lock().unwrap_or_else(|e| e.into_inner()).clone();
                sync_dashboard_export_targets(&d, &s);
                d.set_history_status(status.clone().into());
                d.set_transcribe_status(status.into());
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_pick_custom_export_app(move |fmt_raw| {
            let requested_fmt = normalize_export_format(fmt_raw.as_str()).to_owned();
            let c = ctrl_w.borrow();
            let settings_arc = Arc::clone(&c.settings);
            let settings_path = c.settings_path.clone();
            let coord = c.coordinator.clone();
            let dash_w2 = dash_w.clone();
            if let Some(d) = dash_w.upgrade() {
                d.set_history_status("Choose a writer or reader application…".into());
                d.set_transcribe_status("Choose a writer or reader application…".into());
            }
            let _ = thread::Builder::new()
                .name("eqho-pick-export-app".into())
                .spawn(move || {
                    let Some(chosen) = pick_writer_app_file() else {
                        let _ = slint::invoke_from_event_loop(move || {
                            if let Some(d) = dash_w2.upgrade() {
                                d.set_history_status("".into());
                                d.set_transcribe_status("".into());
                            }
                        });
                        return;
                    };
                    let fmt = recommended_format_for_app(&chosen, &requested_fmt).to_owned();
                    let name = friendly_app_name_from_path(&chosen);
                    let app_path_str = chosen.to_string_lossy().into_owned();
                    let ts_id = SystemTime::now()
                        .duration_since(UNIX_EPOCH)
                        .map(|d| d.as_millis())
                        .unwrap_or(0);
                    let id = format!("app-{fmt}-{ts_id}");
                    let (updated, status) = {
                        let mut s = settings_arc.lock().unwrap_or_else(|e| e.into_inner());
                        let msg = if s.export_targets.iter().any(|t| {
                            t.format == fmt && t.app_path.eq_ignore_ascii_case(&app_path_str)
                        }) {
                            format!("{name} (.{fmt}) is already added")
                        } else if s.export_targets.len() >= MAX_EXPORT_TARGETS {
                            format!("Maximum of {MAX_EXPORT_TARGETS} custom export buttons reached")
                        } else {
                            s.export_targets.push(ExportTarget {
                                id,
                                name: name.clone(),
                                format: fmt.clone(),
                                app_path: app_path_str,
                            });
                            format!("Added {name} (.{fmt}) button")
                        };
                        (s.clone(), msg)
                    };
                    updated.save_soon(&settings_path);
                    coord.apply_settings(updated.clone(), false);
                    let _ = slint::invoke_from_event_loop(move || {
                        if let Some(d) = dash_w2.upgrade() {
                            sync_dashboard_export_targets(&d, &updated);
                            d.set_history_status(status.clone().into());
                            d.set_transcribe_status(status.into());
                        }
                    });
                });
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_remove_export_target(move |target_id| {
            let id = target_id.to_string();
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .export_targets
                .retain(|t| t.id != id);
            c.save_settings(false);
            if let Some(d) = dash_w.upgrade() {
                let s = c.settings.lock().unwrap_or_else(|e| e.into_inner()).clone();
                sync_dashboard_export_targets(&d, &s);
                set_audio_status(&d, "");
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_export_history(move || {
            let c = ctrl_w.borrow();
            let dest = c.config_dir.join("eqho-history.txt");
            if let Ok(count) = c.history.export_txt(&dest) {
                let msg = format!("Exported {count} entries to {}", dest.display());
                c.ui_sink.notify(&msg);
                if let Some(d) = dash_w.upgrade() {
                    d.set_history_status(format!("Exported {count} entries").into());
                }
            }
        });
    }

    // Settings tab
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_theme_mode_changed(move |idx| {
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .theme = theme_mode_key(idx).to_owned();
            c.save_settings(false);
            c.apply_theme_and_overlay();
            if let Some(d) = dash_w.upgrade()
                && d.get_settings_open()
            {
                d.set_settings_open(false);
                capture_settings_backdrop(&d);
                d.set_settings_open(true);
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_ui_scale_changed(move |idx| {
            let new_scale = ui_scale_value(idx);
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .ui_scale = new_scale;
            c.save_settings(false);
            if let Some(d) = dash_w.upgrade() {
                // Scale UI elements inside the user's current window without resizing the window frame.
                d.global::<Theme>().set_scale(ui_zoom_factor(new_scale));
                if d.get_settings_open() {
                    d.set_settings_open(false);
                    capture_settings_backdrop(&d);
                    d.set_settings_open(true);
                }
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_voice_commands_toggled(move |v| {
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .voice_commands = v;
            c.save_settings(false);
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_save_replacements(move |txt| {
            let parsed = parse_replacements_text(&txt);
            let count = parsed.len();
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .replacements = parsed;
            c.save_settings(false);
            if let Some(d) = dash_w.upgrade() {
                d.set_replacements_status(format!("Saved ({count})").into());
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_save_paste_rules(move |txt| {
            let parsed = parse_paste_rules_text(&txt);
            let count = parsed.len();
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .paste_rules = parsed;
            c.save_settings(false);
            if let Some(d) = dash_w.upgrade() {
                d.set_paste_rules_status(format!("Saved ({count})").into());
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_volume_duck_selected(move |idx| {
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .volume_duck = volume_duck_key(idx).to_owned();
            c.save_settings(false);
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_reset_activity(move || {
            let c = ctrl_w.borrow();
            c.ui_sink.activity.reset();
            c.ui_sink.refresh_activity();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_history_trash_days_selected(move |idx| {
            let days = history_trash_days_value(idx);
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .history_trash_days = days;
            c.save_settings(false);
            c.history_worker.change(move |h| {
                let _ = h.purge_expired_trash(days, now_epoch_secs());
                true
            });
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_open_trash(move || {
            if let Some(d) = dash_w.upgrade() {
                d.set_settings_open(false);
                d.set_settings_backdrop(slint::Image::default());
                d.set_showing_trash(true);
                d.set_history_status("".into());
                d.set_active_tab("history".into());
            }
            ctrl_w.borrow().refresh_history();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_start_with_windows_toggled(move |enabled| {
            let c = ctrl_w.borrow();
            if let Err(err) = c.damt_platform.autostart().set_enabled(enabled) {
                c.error_log.log_error("autostart", &err);
            }
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .start_with_windows = enabled;
            c.save_settings(false);
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_analytics_enabled_toggled(move |enabled| {
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .analytics_enabled = enabled;
            c.save_settings(false);
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_crash_reports_changed(move |idx| {
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .crash_reports = CrashReportsConsent::from_ui_index(idx);
            c.save_settings(false);
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_overlay_enabled_toggled(move |v| {
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .overlay_enabled = v;
            c.save_settings(false);
            c.apply_theme_and_overlay();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_overlay_show_text_toggled(move |v| {
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .overlay_show_text = v;
            c.save_settings(false);
            c.apply_theme_and_overlay();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_overlay_show_level_toggled(move |v| {
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .overlay_show_level = v;
            c.save_settings(false);
            c.apply_theme_and_overlay();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_overlay_controls_enabled_toggled(move |v| {
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .overlay_controls_enabled = v;
            c.save_settings(false);
            c.apply_theme_and_overlay();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_overlay_controls_pinned_toggled(move |v| {
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .overlay_controls_pinned = v;
            c.save_settings(false);
            c.apply_theme_and_overlay();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_overlay_monitor_selected(move |idx| {
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .overlay_monitor = overlay_monitor_key(idx).to_owned();
            c.save_settings(false);
            c.apply_theme_and_overlay();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_overlay_position_selected(move |idx| {
            let c = ctrl_w.borrow();
            c.settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .overlay_position = overlay_position_key(idx).to_owned();
            c.save_settings(false);
            c.apply_theme_and_overlay();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_overlay_pill_scale_changed(move |pct| {
            let c = ctrl_w.borrow();
            let active = {
                let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                s.overlay_pill_scale = f64::from(pct) / 100.0;
                eqho_ui::detect_active_overlay_preset(&s)
            };
            if let Some(d) = dash_w.upgrade() {
                d.set_overlay_active_preset(active.into());
                d.set_overlay_preset_status("".into());
            }
            c.save_settings(false);
            c.apply_theme_and_overlay();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_overlay_see_through_changed(move |pct| {
            let c = ctrl_w.borrow();
            let active = {
                let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                s.overlay_opacity = 1.0 - (f64::from(pct) / 100.0);
                eqho_ui::detect_active_overlay_preset(&s)
            };
            if let Some(d) = dash_w.upgrade() {
                d.set_overlay_active_preset(active.into());
                d.set_overlay_preset_status("".into());
            }
            c.save_settings(false);
            c.apply_theme_and_overlay();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_overlay_panel_see_through_changed(move |pct| {
            let c = ctrl_w.borrow();
            let active = {
                let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                s.overlay_panel_opacity = 1.0 - (f64::from(pct) / 100.0);
                eqho_ui::detect_active_overlay_preset(&s)
            };
            if let Some(d) = dash_w.upgrade() {
                d.set_overlay_active_preset(active.into());
                d.set_overlay_preset_status("".into());
            }
            c.save_settings(false);
            c.apply_theme_and_overlay();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_overlay_panel_blur_changed(move |pct| {
            let c = ctrl_w.borrow();
            let active = {
                let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                s.overlay_panel_blur = pct.clamp(0, 100);
                eqho_ui::detect_active_overlay_preset(&s)
            };
            if let Some(d) = dash_w.upgrade() {
                d.set_overlay_active_preset(active.into());
                d.set_overlay_preset_status("".into());
            }
            c.save_settings(false);
            c.apply_theme_and_overlay();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_overlay_font_size_changed(move |sz| {
            let c = ctrl_w.borrow();
            let active = {
                let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                s.overlay_font_size = sz;
                eqho_ui::detect_active_overlay_preset(&s)
            };
            if let Some(d) = dash_w.upgrade() {
                d.set_overlay_active_preset(active.into());
                d.set_overlay_preset_status("".into());
            }
            c.save_settings(false);
            c.apply_theme_and_overlay();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_overlay_font_family_selected(move |idx| {
            let c = ctrl_w.borrow();
            let active = {
                let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                s.overlay_font_family = overlay_font_family_key(idx).to_owned();
                eqho_ui::detect_active_overlay_preset(&s)
            };
            if let Some(d) = dash_w.upgrade() {
                d.set_overlay_active_preset(active.into());
                d.set_overlay_preset_status("".into());
            }
            c.save_settings(false);
            c.apply_theme_and_overlay();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_overlay_font_style_changed(move |idx| {
            let c = ctrl_w.borrow();
            let active = {
                let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                s.overlay_font_style = overlay_font_style_key(idx).to_owned();
                eqho_ui::detect_active_overlay_preset(&s)
            };
            if let Some(d) = dash_w.upgrade() {
                d.set_overlay_active_preset(active.into());
                d.set_overlay_preset_status("".into());
            }
            c.save_settings(false);
            c.apply_theme_and_overlay();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_overlay_subtitle_style_changed(move |idx| {
            let c = ctrl_w.borrow();
            let active = {
                let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                s.overlay_subtitle_style = overlay_subtitle_style_key(idx).to_owned();
                eqho_ui::detect_active_overlay_preset(&s)
            };
            if let Some(d) = dash_w.upgrade() {
                d.set_overlay_active_preset(active.into());
                d.set_overlay_preset_status("".into());
            }
            c.save_settings(false);
            c.apply_theme_and_overlay();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_overlay_apply_preset(move |key| {
            let c = ctrl_w.borrow();
            let (applied, active_key, status_msg, updated) = {
                let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                let key_str = key.as_str();
                if key_str == "custom" {
                    if let Some(custom) = s.overlay_custom_preset.clone() {
                        s.apply_overlay_preset(&custom);
                        (true, "custom", "Applied My Preset", s.clone())
                    } else {
                        (false, "", "", s.clone())
                    }
                } else if s.apply_builtin_overlay_preset(key_str) {
                    let (act, msg) = match key_str {
                        "default" => ("default", "Applied Default"),
                        "glass" => ("glass", "Applied Glass"),
                        "subtitles" => ("subtitles", "Applied Subtitles"),
                        "compact" => ("compact", "Applied Compact"),
                        _ => ("", "Preset applied"),
                    };
                    (true, act, msg, s.clone())
                } else {
                    (false, "", "", s.clone())
                }
            };
            if applied {
                if let Some(d) = dash_w.upgrade() {
                    sync_overlay_settings_to_window(&d, &updated);
                    d.set_overlay_active_preset(active_key.into());
                    d.set_overlay_preset_status(status_msg.into());
                }
                c.save_settings(false);
                c.apply_theme_and_overlay();
            }
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_overlay_save_custom_preset(move || {
            let c = ctrl_w.borrow();
            let updated = {
                let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                s.save_custom_overlay_preset();
                s.clone()
            };
            if let Some(d) = dash_w.upgrade() {
                sync_overlay_settings_to_window(&d, &updated);
                d.set_overlay_active_preset("custom".into());
                d.set_overlay_preset_status("Preset saved".into());
            }
            c.save_settings(false);
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_overlay_reset_defaults(move || {
            let c = ctrl_w.borrow();
            let updated = {
                let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                s.reset_overlay_defaults();
                s.clone()
            };
            if let Some(d) = dash_w.upgrade() {
                sync_overlay_settings_to_window(&d, &updated);
                d.set_overlay_active_preset("default".into());
                d.set_overlay_preset_status("Reset to default".into());
            }
            c.save_settings(false);
            c.apply_theme_and_overlay();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_start_onboarding(move || {
            let c = ctrl_w.borrow();
            c.stop_overlay_preview();
            let s = c.settings.lock().unwrap_or_else(|e| e.into_inner()).clone();
            let model_dir = s.resolve_model_dir();
            let s_cached = is_speech_model_cached(&model_dir, &s.model_size);
            let initial_key = if s_cached {
                s.model_size.clone()
            } else {
                recommend_model_for_specs(c.hw_specs, &s.language).to_owned()
            };
            c.refresh_onboarding_models(Some(&initial_key));
            if let Some(d) = dash_w.upgrade() {
                d.set_settings_open(false);
                d.set_settings_backdrop(slint::Image::default());
                d.set_tour_active(false);
                d.set_onboarding_hotkey_ok(c.hotkey_ok);
                d.set_onboarding_is_dictating(false);
                d.set_onboarding_try_hint("".into());
                d.set_onboarding_try_text("".into());
                d.set_onboarding_step(0);
                d.set_onboarding_active(true);
            }
            c.prepare_onboarding_demo();
        });
    }

    // Onboarding callbacks
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_onboarding_open_mic_settings(move || {
            let _ = ctrl_w.borrow().platform.open_mic_privacy_settings();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_onboarding_retry_mic(move || {
            ctrl_w.borrow_mut().start_mic_test();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_onboarding_select_model(move |key| {
            let c = ctrl_w.borrow();
            {
                let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                s.model_size = key.to_string();
            }
            c.save_settings(false);
            c.refresh_onboarding_models(Some(&key));
            c.refresh_models();
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        dash.on_onboarding_download_model(move || {
            let key = dash_w
                .upgrade()
                .map(|d| d.get_onboarding_selected_model().to_string())
                .filter(|k| !k.is_empty())
                .unwrap_or_else(|| {
                    let c = ctrl_w.borrow();
                    let lang = c
                        .settings
                        .lock()
                        .unwrap_or_else(|e| e.into_inner())
                        .language
                        .clone();
                    recommend_model_for_specs(c.hw_specs, &lang).to_owned()
                });
            ctrl_w.borrow_mut().start_download(key);
        });
    }
    {
        let coord = ctrl.borrow().coordinator.clone();
        dash.on_onboarding_toggle_test(move || {
            let c = coord.clone();
            let _ = thread::Builder::new()
                .name("eqho-onboarding-test".into())
                .spawn(move || c.toggle());
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        let coord = ctrl.borrow().coordinator.clone();
        dash.on_onboarding_try_hotkey(move |ctrl_k, alt_k, shift_k, meta_k, text, repeat| {
            let raw_hotkey = ctrl_w
                .borrow()
                .settings
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .hotkey
                .clone();
            if matches_slint_hotkey(&raw_hotkey, ctrl_k, alt_k, shift_k, meta_k, text.as_str()) {
                // In hold mode the global hotkey also sees the release, so leave it to that one.
                let hold = ctrl_w
                    .borrow()
                    .settings
                    .lock()
                    .unwrap_or_else(|e| e.into_inner())
                    .hotkey_mode
                    .eq_ignore_ascii_case("hold");
                if !hold && !repeat {
                    let c = coord.clone();
                    let _ = thread::Builder::new()
                        .name("eqho-onboarding-hotkey-test".into())
                        .spawn(move || c.toggle_from_hotkey());
                }
                true
            } else {
                false
            }
        });
    }
    {
        dash.on_open_url(move |url| {
            open_https_url(&url);
        });
    }
    {
        let ctrl_w = Rc::clone(ctrl);
        dash.on_onboarding_step_changed(move |step| {
            let mut c = ctrl_w.borrow_mut();
            if step == ONBOARDING_MIC_PAGE {
                c.refresh_mics(false);
                c.start_mic_test();
                return;
            }
            c.stop_mic_test();
            if step == ONBOARDING_MODEL_PAGE {
                c.refresh_onboarding_models(None);
            } else if step == ONBOARDING_TRY_PAGE {
                c.ensure_hotkey_registered();
                c.refresh_onboarding_models(None);
                c.preload_for_onboarding_try();
            }
        });
    }
    let finish_onboarding = {
        let ctrl_w = Rc::clone(ctrl);
        let dash_w = dash.as_weak();
        move |_skipped: bool| {
            let mut c = ctrl_w.borrow_mut();
            c.stop_mic_test();
            let (model_size, model_dir, show_tour) = {
                let mut s = c.settings.lock().unwrap_or_else(|e| e.into_inner());
                s.onboarding_done = true;
                (
                    s.model_size.clone(),
                    s.resolve_model_dir(),
                    !s.tour_done,
                )
            };
            c.save_settings(false);
            if let Some(d) = dash_w.upgrade() {
                d.set_onboarding_active(false);
                d.set_onboarding_pill_frames(ModelRc::default());
                d.set_active_tab("general".into());
                if show_tour {
                    show_tour_step(&d, 0);
                }
            }
            if is_speech_model_cached(&model_dir, &model_size) {
                let coord = c.coordinator.clone();
                let _ = thread::Builder::new()
                    .name("eqho-model-preload".into())
                    .spawn(move || {
                        let _ = coord.preload_model();
                    });
            }
        }
    };
    {
        let finish_a = finish_onboarding.clone();
        let ctrl_w = Rc::clone(ctrl);
        dash.on_onboarding_skip(move || {
            finish_a(true);
            start_next_audio_file(&ctrl_w);
        });
    }
    {
        let finish_b = finish_onboarding;
        let ctrl_w = Rc::clone(ctrl);
        dash.on_onboarding_finish(move || {
            finish_b(false);
            start_next_audio_file(&ctrl_w);
        });
    }
}

/// Match a Slint `KeyEvent` (modifiers + text) against a stored hotkey combo such as
/// `"alt+q"`, `"ctrl+shift+space"`, or `"win+f2"`.
///
/// Used as a belt-and-suspenders guard on Onboarding Step 6's test text box so pressing the
/// dictation hotkey while typing in the box always toggles dictation and never types the
/// trigger character (e.g. `'q'`) even if another app prevented `RegisterHotKey`.
fn matches_slint_hotkey(
    raw: &str,
    ctrl: bool,
    alt: bool,
    shift: bool,
    meta: bool,
    text: &str,
) -> bool {
    let trimmed = raw.trim();
    if trimmed.is_empty() || text.is_empty() {
        return false;
    }

    let mut req_ctrl = false;
    let mut req_alt = false;
    let mut req_shift = false;
    let mut req_meta = false;
    let mut trigger: Option<String> = None;

    for part in trimmed.split('+') {
        let token = part
            .trim()
            .trim_start_matches('<')
            .trim_end_matches('>')
            .to_ascii_lowercase();
        if token.is_empty() {
            return false;
        }
        match token.as_str() {
            "ctrl" | "control" | "ctrl_l" | "ctrl_r" | "lctrl" | "rctrl" => req_ctrl = true,
            "alt" | "alt_l" | "alt_r" | "alt_gr" | "lalt" | "ralt" | "menu" | "option" => {
                req_alt = true;
            }
            "shift" | "shift_l" | "shift_r" | "lshift" | "rshift" => req_shift = true,
            "win" | "windows" | "super" | "cmd" | "cmd_l" | "cmd_r" | "meta" | "lwin"
            | "rwin" => req_meta = true,
            other => {
                if trigger.is_some() {
                    return false;
                }
                trigger = Some(other.to_owned());
            }
        }
    }

    let Some(trigger) = trigger else {
        return false;
    };

    if req_ctrl != ctrl || req_alt != alt || req_shift != shift || req_meta != meta {
        return false;
    }

    if trigger.len() == 1 {
        let target = trigger.as_bytes()[0];
        if target.is_ascii_alphanumeric() {
            let mut chars = text.chars();
            if let (Some(ch), None) = (chars.next(), chars.next()) {
                let b = ch as u32;
                // Handle ASCII control characters produced by Ctrl+A..Z (0x01..=0x1A).
                if ctrl && (1..=26).contains(&b) {
                    let mapped = (b as u8 - 1) + b'a';
                    return mapped == target;
                }
                return ch.is_ascii() && (ch as u8).to_ascii_lowercase() == target;
            }
            return false;
        }
    }

    if let Some(num) = trigger.strip_prefix('f')
        && let Ok(n) = num.parse::<u32>()
        && (1..=24).contains(&n)
    {
        // Slint encodes F1..F24 as U+F704..U+F71B.
        let expected = char::from_u32(0xF704 + (n - 1));
        return expected.is_some_and(|c| {
            let mut chars = text.chars();
            chars.next() == Some(c) && chars.next().is_none()
        });
    }

    match trigger.as_str() {
        "space" | "spacebar" => text == " ",
        "enter" | "return" => text == "\n" || text == "\r",
        "tab" => text == "\t",
        "esc" | "escape" => text == "\u{001b}",
        "backspace" | "back" => text == "\u{0008}",
        "delete" | "del" => text == "\u{007f}",
        _ => false,
    }
}

/// Convert a Slint `KeyEvent` into a stored hotkey combo such as `"alt+q"` or `"ctrl+shift+f9"`.
fn slint_key_to_hotkey_combo(
    ctrl: bool,
    alt: bool,
    shift: bool,
    meta: bool,
    text: &str,
) -> Option<String> {
    let mut chars = text.chars();
    let ch = chars.next()?;
    if chars.next().is_some() {
        return None;
    }
    let key_name: String = match ch {
        ' ' => "space".to_owned(),
        '\n' | '\r' => "enter".to_owned(),
        '\t' => "tab".to_owned(),
        '\u{0008}' => "backspace".to_owned(),
        '\u{007f}' => "delete".to_owned(),
        c if ctrl && (1..=26).contains(&(c as u32)) => {
            (((c as u8) - 1 + b'a') as char).to_string()
        }
        c if c.is_ascii_alphanumeric() => c.to_ascii_lowercase().to_string(),
        c if ('\u{F704}'..='\u{F71B}').contains(&c) => {
            let n = (c as u32) - 0xF704 + 1;
            format!("f{n}")
        }
        _ => return None,
    };

    let mut parts: Vec<String> = Vec::new();
    if ctrl {
        parts.push("ctrl".to_owned());
    }
    if alt {
        parts.push("alt".to_owned());
    }
    if shift {
        parts.push("shift".to_owned());
    }
    if meta {
        parts.push("win".to_owned());
    }
    parts.push(key_name);
    Some(parts.join("+"))
}

#[allow(clippy::too_many_arguments)]
fn run_audio_file_transcription(
    coord: DictationCoordinator,
    ui_sink: Arc<AppUiSink>,
    dash_w: slint::Weak<DashboardWindow>,
    path: PathBuf,
    existing_recording_rel: Option<String>,
    language_override: Option<String>,
    model_override: Option<String>,
    max_seconds: Option<f64>,
) {
    {
        let mut snap = ui_sink.snapshot.lock().unwrap_or_else(|e| e.into_inner());
        snap.transcribing_file = true;
    }
    ui_sink.refresh_models_in_dash();
    let file_name = file_queue::display_name(&path);

    let dash_prog = dash_w.clone();
    // A saved dictation has a technical file name that says nothing.
    let shown_name = if existing_recording_rel.is_none() {
        format!("{file_name} · ")
    } else {
        String::new()
    };
    let res = coord.transcribe_audio_file_with_options(
        &path,
        existing_recording_rel.as_deref(),
        language_override.as_deref(),
        model_override.as_deref(),
        max_seconds,
        move |at| {
            let msg = format!("{shown_name}{}", at.text);
            let fraction = at.fraction.unwrap_or(-1.0);
            let dw = dash_prog.clone();
            let _ = slint::invoke_from_event_loop(move || {
                if let Some(d) = dw.upgrade() {
                    d.set_can_stop_file(true);
                    d.set_transcribe_progress(fraction);
                    set_audio_status(&d, &msg);
                }
            });
        },
    );
    let dash_end = dash_w.clone();
    let _ = slint::invoke_from_event_loop(move || {
        if let Some(d) = dash_end.upgrade() {
            d.set_can_stop_file(false);
            d.set_transcribe_progress(-1.0);
        }
    });
    {
        let mut snap = ui_sink.snapshot.lock().unwrap_or_else(|e| e.into_inner());
        snap.transcribing_file = false;
    }
    ui_sink.refresh_models_in_dash();
    // The window about Eqho Unlimited says it better than a line in the list of problems.
    #[cfg(feature = "store")]
    let res = {
        let show = |is_started| {
            let (dw, path) = (dash_w.clone(), path.to_string_lossy().into_owned());
            let _ = slint::invoke_from_event_loop(move || {
                if let Some(d) = dw.upgrade() {
                    d.invoke_audio_file_too_long(path.into(), is_started);
                }
            });
        };
        match res {
            Err(err) if err == RECORDING_TOO_LONG => {
                show(false);
                Err(FILE_STOPPED.to_owned())
            }
            Ok(mut done) if done.note.as_deref().is_some_and(|n| n.starts_with(RECORDING_TOO_LONG)) => {
                show(true);
                done.note = None;
                Ok(done)
            }
            other => other,
        }
    };
    match res {
        Ok(FileTranscript { entry, stopped, note }) => {
            #[cfg(feature = "store")]
            {
                let used_secs = entry.duration;
                if used_secs > 0.0 {
                    let _ = slint::invoke_from_event_loop(move || {
                        store_license::record_usage_secs(used_secs);
                    });
                }
            }
            // Transcribing a saved recording again is not new audio.
            if existing_recording_rel.is_none() {
                ui_sink
                    .activity
                    .record_file(&entry.text, entry.duration, local_today());
                ui_sink.refresh_activity();
            }
            let secs = entry.duration.round() as u64;
            let dur_label = match secs {
                0..60 => format!("{secs}s"),
                60..3600 => format!("{}m {:02}s", secs / 60, secs % 60),
                _ => format!("{}h {:02}m", secs / 3600, secs / 60 % 60),
            };
            let verb = if existing_recording_rel.is_some() {
                "Re-transcribed"
            } else {
                "Transcribed"
            };
            let lang_label = supported_language_name(&entry.lang).unwrap_or(&entry.lang);
            let label = entry
                .source_file
                .as_deref()
                .map(|f| format!("{f} ({dur_label} · {lang_label})"))
                .unwrap_or_else(|| format!("{dur_label} audio · {lang_label}"));
            let status_msg = if stopped {
                format!("Stopped. The text of the first {} is in History.", clock_label(entry.duration))
            } else {
                format!("{verb} {label}")
            };
            let note = note.unwrap_or_default();
            let _ = slint::invoke_from_event_loop(move || {
                if let Some(d) = dash_w.upgrade() {
                    d.set_transcribing_file(false);
                    set_audio_status(&d, &status_msg);
                    d.invoke_audio_file_finished(file_name.into(), note.into(), !stopped);
                    let dash_clear = dash_w.clone();
                    let expected = SharedString::from(status_msg);
                    slint::Timer::single_shot(std::time::Duration::from_secs(5), move || {
                        if let Some(d2) = dash_clear.upgrade() {
                            if d2.get_transcribe_status() == expected {
                                d2.set_transcribe_status("".into());
                            }
                            if d2.get_history_status() == expected {
                                d2.set_history_status("".into());
                            }
                        }
                    });
                }
            });
        }
        Err(err) => {
            // Someone who stops a file knows that it did not work.
            let err = if err == FILE_STOPPED { String::new() } else { err };
            let _ = slint::invoke_from_event_loop(move || {
                if let Some(d) = dash_w.upgrade() {
                    d.set_transcribing_file(false);
                    set_audio_status(&d, "");
                    d.invoke_audio_file_finished(file_name.into(), err.into(), false);
                }
            });
        }
    }
}

fn pick_audio_file() -> Option<PathBuf> {
    #[cfg(windows)]
    {
        use windows::Win32::System::Com::{
            CLSCTX_INPROC_SERVER, COINIT_APARTMENTTHREADED, CoCreateInstance, CoInitializeEx,
            CoTaskMemFree, CoUninitialize,
        };
        use windows::Win32::UI::Shell::Common::COMDLG_FILTERSPEC;
        use windows::Win32::UI::Shell::{FileOpenDialog, IFileOpenDialog, SIGDN_FILESYSPATH};
        use windows::core::PCWSTR;

        let wide = |s: &str| -> Vec<u16> { s.encode_utf16().chain(std::iter::once(0)).collect() };
        // SAFETY: Runs on a dedicated background worker thread; initializes COM STA, opens the
        // standard Win32 File Open Dialog, frees the shell string with `CoTaskMemFree`, and
        // balances `CoUninitialize` before exiting.
        unsafe {
            let com_ok = CoInitializeEx(None, COINIT_APARTMENTTHREADED).is_ok();
            let result = (|| -> Option<PathBuf> {
                let dialog: IFileOpenDialog =
                    CoCreateInstance(&FileOpenDialog, None, CLSCTX_INPROC_SERVER).ok()?;
                let title = wide("Choose an audio recording to transcribe");
                let _ = dialog.SetTitle(PCWSTR(title.as_ptr()));
                let f1_name = wide("Audio files");
                let f1_spec = wide(&AUDIO_EXTENSIONS.map(|e| format!("*.{e}")).join(";"));
                let f2_name = wide("All files (*.*)");
                let f2_spec = wide("*.*");
                let filters = [
                    COMDLG_FILTERSPEC {
                        pszName: PCWSTR(f1_name.as_ptr()),
                        pszSpec: PCWSTR(f1_spec.as_ptr()),
                    },
                    COMDLG_FILTERSPEC {
                        pszName: PCWSTR(f2_name.as_ptr()),
                        pszSpec: PCWSTR(f2_spec.as_ptr()),
                    },
                ];
                let _ = dialog.SetFileTypes(&filters);
                dialog.Show(None).ok()?;
                let item = dialog.GetResult().ok()?;
                let pwstr = item.GetDisplayName(SIGDN_FILESYSPATH).ok()?;
                let path_str = pwstr.to_string().ok();
                CoTaskMemFree(Some(pwstr.0.cast()));
                path_str.filter(|s| !s.is_empty()).map(PathBuf::from)
            })();
            if com_ok {
                CoUninitialize();
            }
            result
        }
    }
    #[cfg(target_os = "macos")]
    {
        let types = AUDIO_EXTENSIONS.map(|e| format!("\"{e}\"")).join(",");
        let script = format!(
            "POSIX path of (choose file with prompt \"Choose an audio recording to transcribe\" of type {{{types}}})"
        );
        let out = Command::new("osascript")
            .args(["-e", &script])
            .output()
            .ok()?;
        if !out.status.success() {
            return None;
        }
        let s = String::from_utf8_lossy(&out.stdout).trim().to_owned();
        (!s.is_empty()).then(|| PathBuf::from(s))
    }
    #[cfg(not(any(windows, target_os = "macos")))]
    {
        let types = AUDIO_EXTENSIONS.map(|e| format!("*.{e}")).join(" ");
        let zenity = Command::new("zenity")
            .args([
                "--file-selection",
                "--title=Choose an audio recording to transcribe",
                &format!("--file-filter=Audio files | {types}"),
                "--file-filter=All files | *",
            ])
            .output();
        if let Ok(out) = zenity
            && out.status.success()
        {
            let s = String::from_utf8_lossy(&out.stdout).trim().to_owned();
            if !s.is_empty() {
                return Some(PathBuf::from(s));
            }
        }
        let kdialog = Command::new("kdialog")
            .args([
                "--getopenfilename",
                ".",
                &format!("{types}|Audio files"),
            ])
            .output()
            .ok()?;
        if !kdialog.status.success() {
            return None;
        }
        let s = String::from_utf8_lossy(&kdialog.stdout).trim().to_owned();
        (!s.is_empty()).then(|| PathBuf::from(s))
    }
}

fn resolve_transcript_export_dir(config_dir: &Path) -> PathBuf {
    #[cfg(windows)]
    let home = std::env::var_os("USERPROFILE").map(PathBuf::from);
    #[cfg(not(windows))]
    let home = std::env::var_os("HOME").map(PathBuf::from);
    if let Some(home_dir) = home {
        let docs = home_dir.join("Documents");
        if docs.is_dir() {
            return docs.join("Eqho");
        }
    }
    config_dir.join("exports")
}

fn sync_dashboard_export_targets(dash: &DashboardWindow, settings: &Settings) {
    #[cfg(windows)]
    {
        let word_icon = extract_word_app_icon();
        sync_export_targets_with_icons(dash, settings, word_icon, extract_shell_app_icon);
    }
    #[cfg(not(windows))]
    {
        sync_export_targets_with_icons(dash, settings, None, |_| None);
    }
}

#[cfg(windows)]
fn extract_word_app_icon() -> Option<slint::Image> {
    use windows::Win32::UI::Shell::{ASSOCF_NONE, ASSOCSTR_EXECUTABLE, AssocQueryStringW};
    use windows::core::{PCWSTR, PWSTR};

    let ext: Vec<u16> = ".docx".encode_utf16().chain(std::iter::once(0)).collect();
    let mut buf = vec![0u16; 1024];
    let mut len = buf.len() as u32;
    // SAFETY: `AssocQueryStringW` queries the registered `.docx` executable path into `buf`.
    let hr = unsafe {
        AssocQueryStringW(
            ASSOCF_NONE,
            ASSOCSTR_EXECUTABLE,
            PCWSTR(ext.as_ptr()),
            PCWSTR::null(),
            Some(PWSTR(buf.as_mut_ptr())),
            &mut len,
        )
    };
    if hr.is_ok() && len > 1 {
        let exe_path = String::from_utf16_lossy(&buf[..(len as usize - 1)])
            .trim()
            .to_owned();
        if !exe_path.is_empty()
            && let Some(img) = extract_shell_app_icon(&exe_path)
        {
            return Some(img);
        }
    }
    None
}

#[cfg(windows)]
fn extract_shell_app_icon(app_path: &str) -> Option<slint::Image> {
    use std::collections::HashMap;
    use std::mem::size_of;

    use windows::Win32::Graphics::Gdi::{
        BI_RGB, BITMAP, BITMAPINFO, BITMAPINFOHEADER, DIB_RGB_COLORS, DeleteObject, GetDC,
        GetDIBits, GetObjectW, HGDIOBJ, ReleaseDC,
    };
    use windows::Win32::Storage::FileSystem::FILE_ATTRIBUTE_NORMAL;
    use windows::Win32::UI::Shell::{
        SHFILEINFOW, SHGFI_ICON, SHGFI_LARGEICON, SHGetFileInfoW,
    };
    use windows::Win32::UI::WindowsAndMessaging::{DestroyIcon, GetIconInfo, ICONINFO};
    use windows::core::PCWSTR;

    type CachedIcon = Option<(u32, u32, Vec<u8>)>;
    static CACHE: OnceLock<Mutex<HashMap<String, CachedIcon>>> = OnceLock::new();

    let key = app_path.trim().to_ascii_lowercase();
    if key.is_empty() {
        return None;
    }
    let cache = CACHE.get_or_init(|| Mutex::new(HashMap::new()));
    if let Some(hit) = cache.lock().unwrap_or_else(|e| e.into_inner()).get(&key) {
        return hit
            .as_ref()
            .map(|(w, h, rgba)| rgba_to_slint_image(*w, *h, rgba));
    }

    let wide: Vec<u16> = app_path
        .trim()
        .encode_utf16()
        .chain(std::iter::once(0))
        .collect();
    let mut shfi = SHFILEINFOW::default();
    // SAFETY: Queries the Win32 shell large icon for `app_path` and cleans up every HICON/HBITMAP/HDC.
    let extracted: CachedIcon = unsafe {
        let res = SHGetFileInfoW(
            PCWSTR(wide.as_ptr()),
            FILE_ATTRIBUTE_NORMAL,
            Some(&mut shfi),
            size_of::<SHFILEINFOW>() as u32,
            SHGFI_ICON | SHGFI_LARGEICON,
        );
        if res == 0 || shfi.hIcon.is_invalid() {
            None
        } else {
            let mut info = ICONINFO::default();
            let got_info = GetIconInfo(shfi.hIcon, &mut info).is_ok();
            let out = if got_info && !info.hbmColor.is_invalid() {
                let mut bmp = BITMAP::default();
                let obj_ok = GetObjectW(
                    HGDIOBJ(info.hbmColor.0),
                    size_of::<BITMAP>() as i32,
                    Some((&mut bmp as *mut BITMAP).cast()),
                ) > 0;
                let w = bmp.bmWidth.max(0) as u32;
                let h = bmp.bmHeight.unsigned_abs();
                if obj_ok && w > 0 && h > 0 && w <= 256 && h <= 256 {
                    let hdc = GetDC(None);
                    let mut bmi = BITMAPINFO {
                        bmiHeader: BITMAPINFOHEADER {
                            biSize: size_of::<BITMAPINFOHEADER>() as u32,
                            biWidth: w as i32,
                            biHeight: -(h as i32),
                            biPlanes: 1,
                            biBitCount: 32,
                            biCompression: BI_RGB.0,
                            ..Default::default()
                        },
                        ..Default::default()
                    };
                    let mut bgra = vec![0u8; (w * h * 4) as usize];
                    let lines = GetDIBits(
                        hdc,
                        info.hbmColor,
                        0,
                        h,
                        Some(bgra.as_mut_ptr().cast()),
                        &mut bmi,
                        DIB_RGB_COLORS,
                    );
                    if lines > 0 {
                        let has_alpha = bgra.chunks_exact(4).any(|px| px[3] != 0);
                        if !has_alpha && !info.hbmMask.is_invalid() {
                            let mut mask = vec![0u8; (w * h * 4) as usize];
                            let mut mask_bmi = bmi;
                            if GetDIBits(
                                hdc,
                                info.hbmMask,
                                0,
                                h,
                                Some(mask.as_mut_ptr().cast()),
                                &mut mask_bmi,
                                DIB_RGB_COLORS,
                            ) > 0
                            {
                                for (px, m) in bgra.chunks_exact_mut(4).zip(mask.chunks_exact(4)) {
                                    px[3] = if m[0] == 0 { 255 } else { 0 };
                                }
                            } else {
                                for px in bgra.chunks_exact_mut(4) {
                                    px[3] = 255;
                                }
                            }
                        }
                        let mut rgba = vec![0u8; bgra.len()];
                        for (dst, src) in rgba.chunks_exact_mut(4).zip(bgra.chunks_exact(4)) {
                            dst[0] = src[2];
                            dst[1] = src[1];
                            dst[2] = src[0];
                            dst[3] = src[3];
                        }
                        let _ = ReleaseDC(None, hdc);
                        Some((w, h, rgba))
                    } else {
                        let _ = ReleaseDC(None, hdc);
                        None
                    }
                } else {
                    None
                }
            } else {
                None
            };
            if !info.hbmColor.is_invalid() {
                let _ = DeleteObject(HGDIOBJ(info.hbmColor.0));
            }
            if !info.hbmMask.is_invalid() {
                let _ = DeleteObject(HGDIOBJ(info.hbmMask.0));
            }
            let _ = DestroyIcon(shfi.hIcon);
            out
        }
    };

    cache
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .insert(key, extracted.clone());
    extracted.map(|(w, h, rgba)| rgba_to_slint_image(w, h, &rgba))
}

fn open_file_in_app(path: &Path, app_path: &str) {
    let custom = app_path.trim();
    if custom.is_empty() {
        open_folder(path);
        return;
    }
    #[cfg(target_os = "macos")]
    let launched = if custom.ends_with(".app") {
        Command::new("open").args(["-a", custom]).arg(path).spawn().is_ok()
    } else {
        Command::new(custom).arg(path).spawn().is_ok()
    };
    #[cfg(not(target_os = "macos"))]
    let launched = Command::new(custom).arg(path).spawn().is_ok();
    if !launched {
        open_folder(path);
    }
}

fn pick_writer_app_file() -> Option<PathBuf> {
    #[cfg(windows)]
    {
        use windows::Win32::System::Com::{
            CLSCTX_INPROC_SERVER, COINIT_APARTMENTTHREADED, CoCreateInstance, CoInitializeEx,
            CoTaskMemFree, CoUninitialize,
        };
        use windows::Win32::UI::Shell::Common::COMDLG_FILTERSPEC;
        use windows::Win32::UI::Shell::{FileOpenDialog, IFileOpenDialog, SIGDN_FILESYSPATH};
        use windows::core::PCWSTR;

        let wide = |s: &str| -> Vec<u16> { s.encode_utf16().chain(std::iter::once(0)).collect() };
        // SAFETY: Runs on a dedicated background worker thread; initializes COM STA, opens the
        // standard Win32 File Open Dialog, frees the shell string with `CoTaskMemFree`, and
        // balances `CoUninitialize` before exiting.
        unsafe {
            let com_ok = CoInitializeEx(None, COINIT_APARTMENTTHREADED).is_ok();
            let result = (|| -> Option<PathBuf> {
                let dialog: IFileOpenDialog =
                    CoCreateInstance(&FileOpenDialog, None, CLSCTX_INPROC_SERVER).ok()?;
                let title = wide("Choose a writer or reader application");
                let _ = dialog.SetTitle(PCWSTR(title.as_ptr()));
                let f1_name = wide("Applications (*.exe;*.lnk;*.bat;*.cmd)");
                let f1_spec = wide("*.exe;*.lnk;*.bat;*.cmd");
                let f2_name = wide("All files (*.*)");
                let f2_spec = wide("*.*");
                let filters = [
                    COMDLG_FILTERSPEC {
                        pszName: PCWSTR(f1_name.as_ptr()),
                        pszSpec: PCWSTR(f1_spec.as_ptr()),
                    },
                    COMDLG_FILTERSPEC {
                        pszName: PCWSTR(f2_name.as_ptr()),
                        pszSpec: PCWSTR(f2_spec.as_ptr()),
                    },
                ];
                let _ = dialog.SetFileTypes(&filters);
                dialog.Show(None).ok()?;
                let item = dialog.GetResult().ok()?;
                let pwstr = item.GetDisplayName(SIGDN_FILESYSPATH).ok()?;
                let path_str = pwstr.to_string().ok();
                CoTaskMemFree(Some(pwstr.0.cast()));
                path_str.filter(|s| !s.is_empty()).map(PathBuf::from)
            })();
            if com_ok {
                CoUninitialize();
            }
            result
        }
    }
    #[cfg(target_os = "macos")]
    {
        let out = Command::new("osascript")
            .args([
                "-e",
                "POSIX path of (choose application with prompt \"Choose a writer or reader application\" as alias)",
            ])
            .output()
            .ok()?;
        if !out.status.success() {
            return None;
        }
        let s = String::from_utf8_lossy(&out.stdout).trim().to_owned();
        (!s.is_empty()).then(|| PathBuf::from(s))
    }
    #[cfg(not(any(windows, target_os = "macos")))]
    {
        let zenity = Command::new("zenity")
            .args([
                "--file-selection",
                "--title=Choose a writer or reader application",
            ])
            .output();
        if let Ok(out) = zenity
            && out.status.success()
        {
            let s = String::from_utf8_lossy(&out.stdout).trim().to_owned();
            if !s.is_empty() {
                return Some(PathBuf::from(s));
            }
        }
        let kdialog = Command::new("kdialog")
            .args(["--getopenfilename", "/usr/bin", "*|Applications"])
            .output()
            .ok()?;
        if !kdialog.status.success() {
            return None;
        }
        let s = String::from_utf8_lossy(&kdialog.stdout).trim().to_owned();
        (!s.is_empty()).then(|| PathBuf::from(s))
    }
}

fn open_folder(path: &Path) {
    #[cfg(windows)]
    {
        let _ = Command::new("explorer.exe").arg(path).spawn();
    }
    #[cfg(target_os = "macos")]
    {
        let _ = Command::new("open").arg(path).spawn();
    }
    #[cfg(not(any(windows, target_os = "macos")))]
    {
        let _ = Command::new("xdg-open").arg(path).spawn();
    }
}

fn open_https_url(url: &str) {
    let trimmed = url.trim();
    if trimmed.starts_with("https://") {
        open_link(trimmed);
    }
}

/// Start an email or open ChatGPT, and say in one line what happened.
fn share_transcript(
    target: ShareTarget,
    text: &str,
    platform: &EqhoPlatformImpl,
) -> &'static str {
    if target == ShareTarget::Email
        && let Some(link) = email_link(text)
    {
        open_link(&link);
        return "Opened a new email with this text";
    }
    if platform.set_text(text, false).is_err() {
        return "The text could not be copied, so nothing was opened. Please try again.";
    }
    match target {
        ShareTarget::Email => {
            open_link("mailto:");
            "This text is too long to put into an email for you. It is copied, so paste it there."
        }
        ShareTarget::ChatGpt => {
            open_https_url(CHATGPT_URL);
            "Text copied. Paste it into ChatGPT."
        }
    }
}

/// Open a complete `https:` or `mailto:` link with the default app.
fn open_link(link: &str) {
    if link.chars().any(|c| c.is_whitespace() || c.is_control()) {
        return;
    }
    #[cfg(windows)]
    {
        let _ = Command::new("rundll32.exe")
            .args(["url.dll,FileProtocolHandler", link])
            .spawn();
    }
    #[cfg(target_os = "macos")]
    {
        let _ = Command::new("open").arg(link).spawn();
    }
    #[cfg(not(any(windows, target_os = "macos")))]
    {
        let _ = Command::new("xdg-open").arg(link).spawn();
    }
}

#[cfg(windows)]
fn spawn_hotkey_capture(
    cancel: Arc<AtomicBool>,
    dash_weak: slint::Weak<DashboardWindow>,
    settings: Arc<Mutex<Settings>>,
    settings_path: PathBuf,
    coordinator: DictationCoordinator,
    snapshot: Arc<Mutex<UiSyncSnapshot>>,
    tray_weak: slint::Weak<EqhoTray>,
) {
    use std::time::Duration;
    use eqho_ui::format_hotkey_display;
    use windows::Win32::UI::Input::KeyboardAndMouse::{
        GetAsyncKeyState, VK_CONTROL, VK_ESCAPE, VK_LWIN, VK_MENU, VK_RWIN, VK_SHIFT,
    };

    let _ = thread::Builder::new()
        .name("eqho-hotkey-capture".into())
        .spawn(move || {
            let is_down = |vk: i32| -> bool {
                // SAFETY: `GetAsyncKeyState` is a stateless Win32 key-state query.
                unsafe { (GetAsyncKeyState(vk) as u16 & 0x8000) != 0 }
            };

            // Wait for any currently held keys to settle briefly.
            thread::sleep(Duration::from_millis(120));
            while !cancel.load(Ordering::Acquire) {
                if is_down(i32::from(VK_ESCAPE.0)) {
                    let ok = coordinator.register_hotkey().is_ok();
                    let weak = dash_weak.clone();
                    let _ = slint::invoke_from_event_loop(move || {
                        if let Some(d) = weak.upgrade() {
                            d.set_hotkey_capturing(false);
                            d.set_onboarding_hotkey_ok(ok);
                        }
                    });
                    return;
                }

                for vk in 0x08_i32..=0xFE_i32 {
                    if matches!(vk, 0x10..=0x12 | 0xA0..=0xA5 | 0x5B | 0x5C | 0x1B) {
                        continue;
                    }
                    if !is_down(vk) {
                        continue;
                    }
                    let Some(key_name) = vk_to_hotkey_name(vk) else {
                        continue;
                    };

                    let mut parts = Vec::new();
                    if is_down(i32::from(VK_CONTROL.0)) {
                        parts.push("ctrl");
                    }
                    if is_down(i32::from(VK_MENU.0)) {
                        parts.push("alt");
                    }
                    if is_down(i32::from(VK_SHIFT.0)) {
                        parts.push("shift");
                    }
                    if is_down(i32::from(VK_LWIN.0)) || is_down(i32::from(VK_RWIN.0)) {
                        parts.push("win");
                    }
                    parts.push(key_name);
                    let combo = parts.join("+");

                    // Wait briefly for the captured key to be released before re-installing the
                    // global hook so the capture keypress itself never triggers dictation.
                    let mut waited = 0_u32;
                    while is_down(vk) && waited < 75 {
                        thread::sleep(Duration::from_millis(20));
                        waited += 1;
                    }

                    let new_settings = {
                        let mut s = settings.lock().unwrap_or_else(|e| e.into_inner());
                        s.hotkey = combo.clone();
                        s.save_soon(&settings_path);
                        s.clone()
                    };
                    coordinator.apply_settings(new_settings, false);
                    let ok = coordinator.register_hotkey().is_ok();

                    let dictation_allowed = {
                        let mut snap = snapshot.lock().unwrap_or_else(|e| e.into_inner());
                        snap.hotkey = combo.clone();
                        snap.dictation_allowed
                    };

                    let weak = dash_weak.clone();
                    let tray_w = tray_weak.clone();
                    let display = format_hotkey_display(&combo);
                    let tooltip = if dictation_allowed {
                        status_summary_title(false, &combo)
                    } else {
                        "Your trial has ended.".to_owned()
                    };
                    let _ = slint::invoke_from_event_loop(move || {
                        if let Some(d) = weak.upgrade() {
                            d.set_hotkey_capturing(false);
                            d.set_hotkey_display(display.into());
                            d.set_onboarding_hotkey_ok(ok);
                        }
                        if let Some(t) = tray_w.upgrade() {
                            t.set_tray_tooltip(tooltip.into());
                        }
                    });
                    return;
                }
                thread::sleep(Duration::from_millis(20));
            }
        });
}

#[cfg(not(windows))]
fn spawn_hotkey_capture(
    _cancel: Arc<AtomicBool>,
    _dash_weak: slint::Weak<DashboardWindow>,
    _settings: Arc<Mutex<Settings>>,
    _settings_path: PathBuf,
    _coordinator: DictationCoordinator,
    _snapshot: Arc<Mutex<UiSyncSnapshot>>,
    _tray_weak: slint::Weak<EqhoTray>,
) {
    // On Linux & macOS, `GeneralTab`'s `FocusScope` captures the pressed shortcut natively
    // (works across X11, Wayland, and macOS without extra OS polling permissions).
}

#[cfg(windows)]
fn vk_to_hotkey_name(vk: i32) -> Option<&'static str> {
    match vk {
        0x20 => Some("space"),
        0x0D => Some("enter"),
        0x09 => Some("tab"),
        0x30 => Some("0"),
        0x31 => Some("1"),
        0x32 => Some("2"),
        0x33 => Some("3"),
        0x34 => Some("4"),
        0x35 => Some("5"),
        0x36 => Some("6"),
        0x37 => Some("7"),
        0x38 => Some("8"),
        0x39 => Some("9"),
        0x41 => Some("a"),
        0x42 => Some("b"),
        0x43 => Some("c"),
        0x44 => Some("d"),
        0x45 => Some("e"),
        0x46 => Some("f"),
        0x47 => Some("g"),
        0x48 => Some("h"),
        0x49 => Some("i"),
        0x4A => Some("j"),
        0x4B => Some("k"),
        0x4C => Some("l"),
        0x4D => Some("m"),
        0x4E => Some("n"),
        0x4F => Some("o"),
        0x50 => Some("p"),
        0x51 => Some("q"),
        0x52 => Some("r"),
        0x53 => Some("s"),
        0x54 => Some("t"),
        0x55 => Some("u"),
        0x56 => Some("v"),
        0x57 => Some("w"),
        0x58 => Some("x"),
        0x59 => Some("y"),
        0x5A => Some("z"),
        0x70 => Some("f1"),
        0x71 => Some("f2"),
        0x72 => Some("f3"),
        0x73 => Some("f4"),
        0x74 => Some("f5"),
        0x75 => Some("f6"),
        0x76 => Some("f7"),
        0x77 => Some("f8"),
        0x78 => Some("f9"),
        0x79 => Some("f10"),
        0x7A => Some("f11"),
        0x7B => Some("f12"),
        _ => None,
    }
}

/// Send a toggle-dictation IPC command to an already-running Eqho instance (Linux/macOS
/// desktop-shortcut helper for Wayland compositors where `XGrabKey` cannot intercept native
/// Wayland windows).
pub fn send_toggle_ipc() -> ExitCode {
    #[cfg(unix)]
    {
        let paths = resolve_runtime_paths();
        match unix_ipc::send_command(&paths.config_dir, "toggle") {
            Ok(()) => ExitCode::SUCCESS,
            Err(err) => {
                eprintln!("Eqho is not running ({err}). Start Eqho first.");
                ExitCode::from(1)
            }
        }
    }
    #[cfg(not(unix))]
    {
        eprintln!("--toggle is supported on Linux and macOS.");
        ExitCode::from(1)
    }
}

#[cfg(unix)]
mod unix_ipc {
    use std::io::{BufRead, BufReader, Write};
    use std::os::unix::net::{UnixListener, UnixStream};
    use std::path::{Path, PathBuf};
    use std::sync::Arc;
    use std::sync::atomic::{AtomicBool, Ordering};
    use std::thread::{self, JoinHandle};
    use std::time::Duration;

    fn fnv1a_64(bytes: &[u8]) -> u64 {
        let mut h: u64 = 0xcbf2_9ce4_8422_2325;
        for &b in bytes {
            h ^= u64::from(b);
            h = h.wrapping_mul(0x0100_0000_01b3);
        }
        h
    }

    pub fn socket_path(config_dir: &Path) -> PathBuf {
        let hash = fnv1a_64(config_dir.to_string_lossy().as_bytes());
        let base = std::env::var_os("XDG_RUNTIME_DIR")
            .filter(|v| !v.is_empty())
            .map(PathBuf::from)
            .filter(|p| p.is_dir())
            .unwrap_or_else(std::env::temp_dir);
        base.join(format!("eqho-{hash:016x}.sock"))
    }

    pub fn send_command(config_dir: &Path, command: &str) -> Result<(), String> {
        let path = socket_path(config_dir);
        let mut stream = UnixStream::connect(&path).map_err(|e| e.to_string())?;
        let _ = stream.set_write_timeout(Some(Duration::from_secs(2)));
        let _ = stream.set_read_timeout(Some(Duration::from_secs(2)));
        writeln!(stream, "{command}").map_err(|e| e.to_string())?;
        stream.flush().map_err(|e| e.to_string())
    }

    pub struct UnixIpcServer {
        path: PathBuf,
        stop: Arc<AtomicBool>,
        thread: Option<JoinHandle<()>>,
    }

    impl UnixIpcServer {
        pub fn start<F>(config_dir: &Path, on_command: F) -> Option<Self>
        where
            F: Fn(&str) + Send + 'static,
        {
            let path = socket_path(config_dir);
            if path.exists() {
                let _ = std::fs::remove_file(&path);
            }
            let listener = UnixListener::bind(&path).ok()?;
            listener.set_nonblocking(true).ok()?;

            let stop = Arc::new(AtomicBool::new(false));
            let stop_bg = Arc::clone(&stop);
            let handle = thread::Builder::new()
                .name("eqho-unix-ipc".to_owned())
                .spawn(move || {
                    while !stop_bg.load(Ordering::Acquire) {
                        match listener.accept() {
                            Ok((stream, _)) => {
                                let _ = stream.set_read_timeout(Some(Duration::from_millis(500)));
                                let mut reader = BufReader::new(stream);
                                let mut line = String::new();
                                if reader.read_line(&mut line).is_ok() {
                                    let cmd = line.trim();
                                    if !cmd.is_empty() {
                                        on_command(cmd);
                                    }
                                }
                            }
                            Err(err) if err.kind() == std::io::ErrorKind::WouldBlock => {
                                thread::sleep(Duration::from_millis(40));
                            }
                            Err(_) => break,
                        }
                    }
                })
                .ok()?;

            Some(Self {
                path,
                stop,
                thread: Some(handle),
            })
        }
    }

    impl Drop for UnixIpcServer {
        fn drop(&mut self) {
            self.stop.store(true, Ordering::Release);
            if let Some(handle) = self.thread.take() {
                let _ = handle.join();
            }
            let _ = std::fs::remove_file(&self.path);
        }
    }
}

/// Start the full Eqho desktop tray application.
pub fn run_desktop_app(
    open_dashboard: bool,
    initial_tab: Option<String>,
    dll_dir_override: Option<PathBuf>,
    demo_dashboard: bool,
    demo_license: Option<DemoLicense>,
    demo_crash_card: Option<DemoCrashCard>,
    files: Vec<PathBuf>,
) -> ExitCode {
    let is_isolated = demo_dashboard || demo_crash_card.is_some();
    let honoured_demo_license = if let Some(demo) = demo_license {
        if demo_license_is_honoured(demo_dashboard) {
            Some(demo)
        } else {
            eprintln!(
                "--demo-license needs an isolated demo run of the Store build (pass --demo-dashboard); ignoring."
            );
            None
        }
    } else {
        None
    };
    #[cfg(not(feature = "store"))]
    let _ = honoured_demo_license;

    let (paths, temp_demo_dir) = if is_isolated {
        let dir = std::env::temp_dir().join(format!("eqho-demo-{}", std::process::id()));
        let _ = std::fs::create_dir_all(&dir);
        let demo_paths = RuntimePaths {
            settings_path: dir.join("settings.json"),
            history_path: dir.join("history.jsonl"),
            log_dir: dir.clone(),
            config_dir: dir.clone(),
        };
        (demo_paths, Some(dir))
    } else {
        (resolve_runtime_paths(), None)
    };
    let cleanup_demo_dir = |dir: &Option<PathBuf>| {
        if let Some(d) = dir {
            let _ = std::fs::remove_dir_all(d);
        }
    };

    // Before looking for a running Eqho: on Windows that already wakes it up.
    let files = match open_requests::leave(&paths.config_dir, &files) {
        Ok(()) => Vec::new(),
        Err(_) => files,
    };

    let instance_id = if is_isolated {
        format!("{SINGLE_INSTANCE_ID}.demo.{}", std::process::id())
    } else {
        SINGLE_INSTANCE_ID.to_owned()
    };
    let acquire_res = {
        #[cfg(unix)]
        {
            if !is_isolated && std::env::var_os("EQHO_CONFIG_DIR").is_some() {
                SingleInstance::acquire_in_dir(&paths.config_dir, &instance_id)
            } else {
                SingleInstance::acquire(&instance_id)
            }
        }
        #[cfg(not(unix))]
        {
            SingleInstance::acquire(&instance_id)
        }
    };
    let mut guard: SingleInstanceGuard = match acquire_res {
        Acquire::First(g) => g,
        Acquire::AlreadyRunning => {
            #[cfg(unix)]
            if !is_isolated {
                let _ = unix_ipc::send_command(&paths.config_dir, "show");
            }
            cleanup_demo_dir(&temp_demo_dir);
            println!("Eqho is already running.");
            return ExitCode::SUCCESS;
        }
    };

    let error_log = ErrorLog::new(&paths.log_dir, "eqho");
    install_panic_hook(error_log.clone());

    if let Err(err) = slint::BackendSelector::new()
        .renderer_name("software".into())
        .select()
    {
        error_log.log_error("slint_backend_select", &err);
        eprintln!("failed to select Slint software renderer: {err}");
        cleanup_demo_dir(&temp_demo_dir);
        return ExitCode::from(1);
    }

    {
        let error_log = error_log.clone();
        eqho_core::settings::on_save_error(move |err| error_log.log_error("save_settings", err));
    }
    let is_first_run = !paths.settings_path.exists();
    let mut settings = Settings::load_from_path(&paths.settings_path);
    if is_isolated {
        settings.onboarding_done = true;
    }
    let history = TranscriptHistory::with_default_cap(&paths.history_path);
    if !is_isolated {
        let _ = history.purge_expired_trash(settings.history_trash_days, now_epoch_secs());
    }

    let platform = Arc::new(EqhoPlatformImpl::default());
    let damt_platform = Arc::new(build_damt_platform(is_isolated, &error_log));
    let (hw_specs, gpu_name) = detect_hardware_specs(platform.as_ref());
    let hw_class = hw_specs.hardware_class();
    if is_first_run {
        settings.apply_first_run_hardware_defaults(hw_specs);
    } else {
        let cached = cached_model_keys(&settings.resolve_model_dir());
        keep_card_of_model_in_use(&mut settings, &cached, hw_specs);
        if settings.onboarding_done && !is_isolated {
            let before = settings.clone();
            check_models_after_update(&mut settings, &cached, hw_specs);
            if settings != before {
                settings.save_soon(&paths.settings_path);
            }
        }
    }

    let app_clock: Arc<dyn Clock> = Arc::new(SystemClock);
    if !is_isolated {
        crate::crash_reports::install(paths.config_dir.clone(), &settings);
        let _ = crate::crash_sender::start_from_build(paths.config_dir.clone(), error_log.clone());
        if crate::usage_stats::start_from_build(
            paths.config_dir.clone(),
            Arc::clone(&app_clock),
            hw_specs.tier(),
            error_log.clone(),
        )
        .is_some()
        {
            crate::usage_stats::apply_consent_from_settings(&settings);
        }
    }

    let is_dark = resolve_theme_is_dark(
        &settings.theme,
        damt_platform.app_theme().is_light_app_theme(),
    );
    let light_taskbar = damt_platform
        .taskbar_theme()
        .is_light_taskbar()
        .unwrap_or(false);

    let dash_weak: Arc<Mutex<Option<slint::Weak<DashboardWindow>>>> = Arc::new(Mutex::new(None));
    let settings_arc = Arc::new(Mutex::new(settings.clone()));
    let coord_slot: Arc<OnceLock<DictationCoordinator>> = Arc::new(OnceLock::new());
    let overlay_slot: Arc<OnceLock<Arc<OverlayHandle>>> = Arc::new(OnceLock::new());
    let tray_slot: Arc<OnceLock<slint::Weak<EqhoTray>>> = Arc::new(OnceLock::new());
    let snapshot_slot: Arc<OnceLock<Arc<Mutex<UiSyncSnapshot>>>> = Arc::new(OnceLock::new());
    let open_history_requested = Arc::new(AtomicBool::new(false));
    let overlay_preview_shown = Arc::new(AtomicBool::new(false));

    let on_action: OverlayActionCallback = {
        let coord_slot = Arc::clone(&coord_slot);
        let overlay_slot = Arc::clone(&overlay_slot);
        let tray_slot = Arc::clone(&tray_slot);
        let snapshot_slot = Arc::clone(&snapshot_slot);
        let open_history_requested = Arc::clone(&open_history_requested);
        let overlay_preview_shown = Arc::clone(&overlay_preview_shown);
        let settings_arc = Arc::clone(&settings_arc);
        let dash_weak = Arc::clone(&dash_weak);
        Arc::new(move |action| {
            let coord_slot = Arc::clone(&coord_slot);
            let overlay_slot = Arc::clone(&overlay_slot);
            let tray_slot = Arc::clone(&tray_slot);
            let snapshot_slot = Arc::clone(&snapshot_slot);
            let open_history_requested = Arc::clone(&open_history_requested);
            let overlay_preview_shown = Arc::clone(&overlay_preview_shown);
            let settings_arc = Arc::clone(&settings_arc);
            let dash_weak = Arc::clone(&dash_weak);
            let _ = thread::Builder::new()
                .name("eqho-overlay-action".into())
                .spawn(move || {
                    let Some(coord) = coord_slot.get().cloned() else {
                        return;
                    };
                    match action {
                        OverlayAction::Cancel | OverlayAction::Done
                            if overlay_preview_shown.swap(false, Ordering::AcqRel) =>
                        {
                            if let Some(ov) = overlay_slot.get() {
                                ov.set_finishing(false);
                                ov.hide();
                            }
                            let dash_weak_opt = dash_weak
                                .lock()
                                .unwrap_or_else(|e| e.into_inner())
                                .clone();
                            if let Some(dw) = dash_weak_opt {
                                let _ = slint::invoke_from_event_loop(move || {
                                    if let Some(d) = dw.upgrade() {
                                        d.set_overlay_preview_active(false);
                                    }
                                });
                            }
                        }
                        OverlayAction::Cancel => coord.cancel(),
                        OverlayAction::Done => coord.deactivate(),
                        OverlayAction::ToggleDeliveryMode(mode) => coord.set_delivery_mode(&mode),
                        OverlayAction::SelectLanguage(code) => {
                            let _ = coord.set_language_live(&code);
                        }
                        OverlayAction::ToggleFavoriteLanguage(code) => {
                            let _ = coord.toggle_favorite_language(&code);
                        }
                        OverlayAction::TogglePin(pinned) => {
                            let updated = {
                                let mut s = settings_arc.lock().unwrap_or_else(|e| e.into_inner());
                                s.overlay_controls_pinned = pinned;
                                s.clone()
                            };
                            coord.apply_settings(updated.clone(), false);
                            if let Some(ov) = overlay_slot.get() {
                                ov.update_session_meta(
                                    &updated.language,
                                    &updated.delivery_mode,
                                    updated.overlay_controls_pinned,
                                    updated.recent_languages.clone(),
                                    updated.favorite_languages.clone(),
                                );
                            }
                            let dash_weak_opt = dash_weak
                                .lock()
                                .unwrap_or_else(|e| e.into_inner())
                                .clone();
                            if let Some(weak) = dash_weak_opt {
                                let _ = slint::invoke_from_event_loop(move || {
                                    if let Some(dash) = weak.upgrade() {
                                        dash.set_overlay_controls_pinned(pinned);
                                    }
                                });
                            }
                        }
                        OverlayAction::RecoveryPastePrevious => {
                            if let Some(ov) = overlay_slot.get() {
                                ov.hide_recovery();
                            }
                            let coord_c = coord.clone();
                            let _ = thread::Builder::new()
                                .name("eqho-paste-recovery".into())
                                .spawn(move || {
                                    if coord_c.paste_recovery_to_previous_window().is_ok() {
                                        crate::usage_stats::record_recovered();
                                    }
                                });
                        }
                        OverlayAction::RecoveryShowText => {
                            if let Some(ov) = overlay_slot.get() {
                                ov.hide_recovery();
                            }
                            open_history_requested.store(true, Ordering::Release);
                            let dash_weak_opt = dash_weak
                                .lock()
                                .unwrap_or_else(|e| e.into_inner())
                                .clone();
                            let tray_w = tray_slot.get().cloned();
                            let open_hist = Arc::clone(&open_history_requested);
                            let _ = slint::invoke_from_event_loop(move || {
                                if let Some(weak) = dash_weak_opt
                                    && let Some(dash) = weak.upgrade()
                                {
                                    open_hist.store(false, Ordering::Release);
                                    dash.set_showing_trash(false);
                                    dash.set_active_tab("history".into());
                                    present_dashboard(&dash);
                                    return;
                                }
                                if let Some(tw) = tray_w
                                    && let Some(t) = tw.upgrade()
                                {
                                    t.invoke_open_dashboard();
                                }
                            });
                        }
                        OverlayAction::RecoveryCopy | OverlayAction::RecoveryDiscard => {
                            if matches!(action, OverlayAction::RecoveryCopy)
                                && coord.copy_last_dictation().is_ok()
                            {
                                crate::usage_stats::record_recovered();
                            }
                            if let Some(ov) = overlay_slot.get() {
                                ov.hide_recovery();
                            }
                            if let Some(snap) = snapshot_slot.get() {
                                let mut sg = snap.lock().unwrap_or_else(|e| e.into_inner());
                                sg.recovery_text = None;
                                sg.recovery_paste_target = None;
                            }
                            let dash_weak_opt = dash_weak
                                .lock()
                                .unwrap_or_else(|e| e.into_inner())
                                .clone();
                            let tray_w = tray_slot.get().cloned();
                            let _ = slint::invoke_from_event_loop(move || {
                                if let Some(weak) = dash_weak_opt
                                    && let Some(dash) = weak.upgrade()
                                {
                                    dash.set_recovery_text("".into());
                                    dash.set_recovery_paste_target("".into());
                                }
                                if let Some(tw) = tray_w
                                    && let Some(t) = tw.upgrade()
                                {
                                    t.set_has_recovery(false);
                                }
                            });
                        }
                    }
                });
        })
    };
    let overlay = Arc::new(OverlayHandle::start_with_callbacks(
        OverlayConfig::from_settings(&settings, is_dark),
        Some(on_action),
    ));
    let _ = overlay_slot.set(Arc::clone(&overlay));

    let exe_path = std::env::current_exe().unwrap_or_else(|_| PathBuf::from("Eqho"));
    let dll_dir = resolve_dll_dir(dll_dir_override.as_deref(), &exe_path);
    let onnx_dll_dir = resolve_onnx_dll_dir(&dll_dir, &exe_path);
    let model_host = ModelHost::new(
        ModelHostConfig::new(exe_path.clone(), dll_dir).with_onnx_dll_dir(onnx_dll_dir),
    );

    let tray = match EqhoTray::new() {
        Ok(t) => t,
        Err(err) => {
            error_log.log_error("EqhoTray::new", &err);
            overlay.shutdown();
            cleanup_demo_dir(&temp_demo_dir);
            return ExitCode::from(1);
        }
    };
    let _ = tray_slot.set(tray.as_weak());

    if let Ok((w, h, rgba)) = build_tray_icon_rgba(light_taskbar, false) {
        tray.set_tray_icon(rgba_to_slint_image(w, h, &rgba));
    }
    tray.set_tray_tooltip(status_summary_title(false, &settings.hotkey).into());
    tray.set_toggle_label("Start Dictation".into());
    tray.set_dictation_allowed(true);
    tray.set_has_recovery(false);

    let snapshot = Arc::new(Mutex::new(UiSyncSnapshot {
        is_dictating: false,
        dictation_allowed: true,
        has_mic: true,
        transcribing_file: false,
        recovery_text: None,
        recovery_paste_target: None,
        downloading_key: None,
        loading_key: None,
        download_progress: 0.0,
        download_detail: String::new(),
        download_done_key: None,
        download_error_key: None,
        ready_key: None,
        dismissed_speech_notice_key: None,
        hotkey: settings.hotkey.clone(),
        light_taskbar,
    }));
    let _ = snapshot_slot.set(Arc::clone(&snapshot));

    let ui_sink = Arc::new(AppUiSink {
        overlay: Arc::clone(&overlay),
        overlay_preview_shown: Arc::clone(&overlay_preview_shown),
        damt_platform: Arc::clone(&damt_platform),
        error_log: error_log.clone(),
        tray_weak: tray.as_weak(),
        dash_weak: Arc::clone(&dash_weak),
        snapshot: Arc::clone(&snapshot),
        activity: ActivityLog::open(paths.config_dir.join("activity.json"), || history.read_all()),
        history: history.clone(),
        settings: Arc::clone(&settings_arc),
        hw_specs,
        file_inbox: Mutex::new(Vec::new()),
        models_refresh_waiting: Arc::new(AtomicBool::new(false)),
    });

    let coordinator = DictationCoordinator::new(
        settings.clone(),
        paths.settings_path.clone(),
        history.clone(),
        platform.clone(),
        Box::new(model_host),
        ui_sink.clone(),
    );
    coordinator.set_audio_reader(exe_path.clone());
    let _ = coord_slot.set(coordinator.clone());

    // Start the Unix IPC listener BEFORE registering global hotkeys so GNOME Wayland custom
    // shortcuts (`<exe> --toggle`) can reach the socket the instant registration finishes.
    #[cfg(unix)]
    let _unix_ipc = if !is_isolated {
        let ui = Arc::clone(&ui_sink);
        let config_dir = paths.config_dir.clone();
        let coord = coordinator.clone();
        unix_ipc::UnixIpcServer::start(&paths.config_dir, move |cmd| match cmd {
            "toggle" => {
                let c = coord.clone();
                let _ = thread::Builder::new()
                    .name("eqho-ipc-toggle".into())
                    .spawn(move || c.toggle());
            }
            "show" => ui.answer_second_start(&config_dir),
            _ => {}
        })
    } else {
        None
    };

    let hotkey_ok = if is_isolated {
        true
    } else {
        match coordinator.register_hotkey() {
            Ok(()) => true,
            Err(err) => {
                error_log.log(Some("register_hotkey"), &err);
                false
            }
        }
    };

    #[cfg(feature = "store")]
    let startup_now = app_clock.now().timestamp();

    #[cfg(windows)]
    let voice_notes = start_voice_notes(
        is_dark,
        &coordinator,
        &ui_sink,
        Arc::clone(&platform),
        paths.config_dir.clone(),
    );

    let ctrl = Rc::new(RefCell::new(AppController {
        settings: settings_arc,
        settings_path: paths.settings_path,
        config_dir: paths.config_dir.clone(),
        history_worker: HistoryWorker::start(history.clone(), {
            let ui = Arc::clone(&ui_sink);
            move || ui.on_history_changed()
        }),
        history,
        coordinator: coordinator.clone(),
        overlay: Arc::clone(&overlay),
        overlay_preview_shown,
        overlay_preview_timer: slint::Timer::default(),
        platform,
        damt_platform,
        hw_specs,
        hw_class,
        gpu_name,
        dashboard: None,
        dash_weak,
        snapshot,
        mic_devices: Vec::new(),
        mic_test_stream: None,
        hotkey_ok,
        is_isolated,
        hotkey_capture_cancel: None,
        download_cancel: None,
        error_log: error_log.clone(),
        ui_sink,
        file_queue: FileQueue::default(),
        file_queue_model: None,
        #[cfg(windows)]
        voice_notes,
        #[cfg(target_os = "linux")]
        wayland_drops: None,
        #[cfg(target_os = "linux")]
        wayland_drops_tried: false,
        dashboard_opened_at: None,
        #[cfg(feature = "store")]
        license_state: LicenseState::Unknown,
        #[cfg(feature = "store")]
        license_now: startup_now,
        #[cfg(feature = "store")]
        demo_license_active: honoured_demo_license.is_some(),
        #[cfg(feature = "store")]
        too_long_file: None,
        #[cfg(feature = "store")]
        quota_store: WeeklyQuotaStore::new(paths.config_dir.join(QUOTA_FILE_NAME)),
        #[cfg(feature = "store")]
        price_label: honoured_demo_license
            .map_or_else(String::new, |_| DEMO_PRICE_LABEL.to_owned()),
    }));

    #[cfg(feature = "store")]
    let _store_recheck_timer: Option<slint::Timer> = if !is_isolated {
        let cache_path = paths.config_dir.join(LICENSE_CACHE_FILE_NAME);
        let initial_license = store_license::init(
            Rc::downgrade(&ctrl),
            cache_path,
            Arc::clone(&app_clock),
            error_log.clone(),
        );
        ctrl.borrow_mut()
            .apply_license_state(initial_license, app_clock.now().timestamp());
        store_license::refresh();
        let timer = slint::Timer::default();
        timer.start(
            slint::TimerMode::Repeated,
            std::time::Duration::from_secs(15 * 60),
            store_license::maybe_periodic_recheck,
        );
        Some(timer)
    } else if let Some(demo) = honoured_demo_license {
        // Honoured `--demo-license` run: set the state directly before the dashboard paints.
        // Isolated runs never call `store_license::init` / `refresh`, so no Store API call runs
        // and `license.json` is never written.
        let now = app_clock.now().timestamp();
        let state = demo_license_state(demo, now);
        ctrl.borrow_mut().apply_license_state(state, now);
        None
    } else {
        None
    };

    // Wire tray callbacks
    {
        let ctrl_w = Rc::clone(&ctrl);
        tray.on_tray_clicked(move || {
            ensure_dashboard(&ctrl_w, None);
        });
    }
    {
        let ctrl_w = Rc::clone(&ctrl);
        let open_hist = Arc::clone(&open_history_requested);
        tray.on_open_dashboard(move || {
            let tab = if open_hist.swap(false, Ordering::AcqRel) {
                Some("history")
            } else {
                None
            };
            ensure_dashboard(&ctrl_w, tab);
            if tab == Some("history") {
                let c = ctrl_w.borrow();
                if let Some(d) = &c.dashboard {
                    d.set_showing_trash(false);
                }
                c.refresh_history();
            }
        });
    }
    {
        let coord = coordinator.clone();
        tray.on_toggle_dictation(move || {
            let c = coord.clone();
            let _ = thread::Builder::new()
                .name("eqho-tray-toggle".into())
                .spawn(move || c.toggle());
        });
    }
    {
        let coord = coordinator.clone();
        tray.on_copy_last_dictation(move || {
            if coord.copy_last_dictation().is_ok() {
                crate::usage_stats::record_recovered();
            }
        });
    }
    {
        let ctrl_w = Rc::clone(&ctrl);
        tray.on_quit_clicked(move || {
            // The window goes first. Everything else is saved and stopped after the event loop,
            // where a busy disk can not leave a window behind that does not answer.
            let mut c = ctrl_w.borrow_mut();
            c.stop_mic_test();
            if let Some(dash) = &c.dashboard {
                let _ = dash.hide();
            }
            let _ = slint::quit_event_loop();
        });
    }

    // A later start wakes this one instead of opening a second Eqho.
    {
        let ui = Arc::clone(&ctrl.borrow().ui_sink);
        let config_dir = paths.config_dir.clone();
        guard.listen(move || ui.answer_second_start(&config_dir));
    }
    // macOS reports files opened from Finder to the running app instead of starting it again.
    #[cfg(target_os = "macos")]
    {
        let ui = Arc::clone(&ctrl.borrow().ui_sink);
        if !eqho_platform_macos::open_files::install(move |files| ui.open_with_files(files)) {
            error_log.log_error("open_files", &"macOS will not report opened files");
        }
    }

    // Lazy dashboard: only create at startup if onboarding is incomplete, --open-dashboard was
    // passed, or this is a --demo-dashboard run (skip for standalone --demo-crash-card).
    let files: Vec<PathBuf> = open_requests::collect(&paths.config_dir)
        .into_iter()
        .chain(files)
        .collect();
    if !settings.onboarding_done || open_dashboard || demo_dashboard || !files.is_empty() {
        ensure_dashboard(&ctrl, initial_tab.as_deref());
    }
    if !files.is_empty() {
        ctrl.borrow().ui_sink.deliver_files(files);
    }

    // Schedule the calm once-per-start crash report ask card (only when keyed + Ask + pending,
    // or in --demo-crash-card mode).
    let crash_card_scheduler = if !is_isolated || demo_crash_card.is_some() {
        let damt_services: Arc<dyn PlatformServices> =
            Arc::clone(&ctrl.borrow().damt_platform) as Arc<dyn PlatformServices>;
        let snap_for_card = Arc::clone(&ctrl.borrow().snapshot);
        let ctrl_dark = Rc::clone(&ctrl);
        let ctrl_scale = Rc::clone(&ctrl);
        let ctrl_consent = Rc::clone(&ctrl);
        let ctrl_save = Rc::clone(&ctrl);
        let plat_copy = Arc::clone(&ctrl.borrow().platform);
        Some(Rc::new(crate::crash_card::start(
            CrashCardDeps {
                damt_platform: damt_services,
                error_log: error_log.clone(),
                is_dictating: Rc::new(move || {
                    snap_for_card
                        .lock()
                        .unwrap_or_else(|e| e.into_inner())
                        .is_dictating
                }),
                is_dark: Rc::new(move || ctrl_dark.borrow().resolved_is_dark()),
                ui_scale: Rc::new(move || {
                    let s = ctrl_scale
                        .borrow()
                        .settings
                        .lock()
                        .unwrap_or_else(|e| e.into_inner())
                        .ui_scale;
                    ui_zoom_factor(s)
                }),
                consent: Rc::new(move || {
                    ctrl_consent
                        .borrow()
                        .settings
                        .lock()
                        .unwrap_or_else(|e| e.into_inner())
                        .crash_reports
                }),
                save_consent: Rc::new(move |new_consent| {
                    let c = ctrl_save.borrow();
                    c.settings
                        .lock()
                        .unwrap_or_else(|e| e.into_inner())
                        .crash_reports = new_consent;
                    c.save_settings(false);
                    if let Some(d) = &c.dashboard {
                        d.set_crash_reports_index(new_consent.ui_index());
                    }
                }),
                copy_to_clipboard: Rc::new(move |text| {
                    let _ = plat_copy.set_text(text, false);
                }),
            },
            demo_crash_card,
        )))
    } else {
        None
    };

    let model_notice_scheduler = if settings.onboarding_done && !is_isolated {
        start_model_notice(&ctrl, crash_card_scheduler.clone(), &error_log)
    } else {
        None
    };

    // Preload model in background if onboarding is done (non-demo runs) and the model is cached.
    if settings.onboarding_done && !is_isolated {
        let model_dir = settings.resolve_model_dir();
        if is_speech_model_cached(&model_dir, &settings.model_size) {
            let coord = coordinator.clone();
            let _ = thread::Builder::new()
                .name("eqho-model-preload".into())
                .spawn(move || {
                    let _ = coord.preload_model();
                });
        }
    }

    if !is_isolated {
        let model_dir = settings.resolve_model_dir();
        let _ = thread::Builder::new()
            .name("eqho-model-tidy".into())
            .spawn(move || eqho_host::downloader::remove_unfinished_downloads(&model_dir));
    }

    let run_result = slint::run_event_loop_until_quit();
    // It uses the window's own connection, so it has to stop first.
    #[cfg(target_os = "linux")]
    drop(ctrl.borrow_mut().wayland_drops.take());
    // It can still have to turn up the app it listens to.
    #[cfg(windows)]
    drop(ctrl.borrow_mut().voice_notes.take());
    if let Err(err) = &run_result {
        error_log.log_error("run_event_loop_until_quit", err);
    }

    ctrl.borrow_mut().flush_dashboard_active_time();
    ctrl.borrow_mut().history_worker.finish();
    drop(model_notice_scheduler);
    drop(crash_card_scheduler);
    #[cfg(feature = "store")]
    store_license::clear();
    coordinator.shutdown();
    overlay.shutdown();
    drop(ctrl);
    drop(guard);
    cleanup_demo_dir(&temp_demo_dir);

    if run_result.is_ok() {
        ExitCode::SUCCESS
    } else {
        ExitCode::from(1)
    }
}

#[cfg(feature = "store")]
mod store_license {
    use std::cell::RefCell;
    use std::path::PathBuf;
    use std::sync::Arc;

    use damt_app::ErrorLog;
    use damt_platform::Clock;
    use damt_platform_win::{RawStoreAddonLicense, StorePurchaseOutcome};

    use crate::license::{LicenseManager, LicenseState};
    #[cfg(windows)]
    use crate::license::{UNLIMITED_ADDON_ID, UNLIMITED_OFFER_TOKEN};

    use super::{AppController, RcWeak};

    struct StoreLicenseRuntime {
        ctrl: RcWeak<RefCell<AppController>>,
        manager: LicenseManager,
        last_applied: LicenseState,
        in_flight: bool,
        error_logged: bool,
        error_log: ErrorLog,
        clock: Arc<dyn Clock>,
    }

    thread_local! {
        static RUNTIME: RefCell<Option<StoreLicenseRuntime>> = const { RefCell::new(None) };
    }

    pub fn init(
        ctrl: RcWeak<RefCell<AppController>>,
        cache_path: PathBuf,
        clock: Arc<dyn Clock>,
        error_log: ErrorLog,
    ) -> LicenseState {
        let manager = LicenseManager::new(Some(cache_path), Arc::clone(&clock));
        let initial = manager.state();
        RUNTIME.with(|slot| {
            *slot.borrow_mut() = Some(StoreLicenseRuntime {
                ctrl,
                manager,
                last_applied: initial,
                in_flight: false,
                error_logged: false,
                error_log,
                clock,
            });
        });
        initial
    }

    pub fn clear() {
        RUNTIME.with(|slot| {
            *slot.borrow_mut() = None;
        });
    }

    fn push_state(ctrl: &RcWeak<RefCell<AppController>>, state: LicenseState, now: jiff::Timestamp) {
        if let Some(rc) = ctrl.upgrade()
            && let Ok(mut c) = rc.try_borrow_mut()
        {
            c.apply_license_state(state, now);
        }
    }

    pub fn maybe_periodic_recheck() {
        let (local_update, should_refresh) = RUNTIME.with(|slot| {
            let mut borrow = slot.borrow_mut();
            let Some(rt) = borrow.as_mut() else {
                return (None, false);
            };
            let current = rt.manager.state();
            let now = rt.clock.now().timestamp();
            let update = if current != rt.last_applied {
                rt.last_applied = current;
                Some((rt.ctrl.clone(), current, now))
            } else {
                None
            };
            let due = !rt.in_flight && rt.manager.is_recheck_due();
            (update, due)
        });
        if let Some((ctrl, state, now)) = local_update {
            push_state(&ctrl, state, now);
        }
        if should_refresh {
            refresh();
        }
    }

    pub fn record_usage_secs(secs: f64) {
        let target = RUNTIME.with(|slot| {
            let borrow = slot.borrow();
            let rt = borrow.as_ref()?;
            Some((rt.ctrl.clone(), rt.clock.now().timestamp()))
        });
        if let Some((ctrl, now)) = target
            && let Some(rc) = ctrl.upgrade()
            && let Ok(mut c) = rc.try_borrow_mut()
        {
            c.record_weekly_usage_secs(secs, now);
        }
    }

    pub fn refresh() {
        let can_start = RUNTIME.with(|slot| {
            let mut borrow = slot.borrow_mut();
            let Some(rt) = borrow.as_mut() else {
                return false;
            };
            if rt.in_flight {
                return false;
            }
            rt.in_flight = true;
            rt.manager.mark_check_started();
            true
        });
        if !can_start {
            return;
        }

        #[cfg(windows)]
        {
            damt_platform_win::query_unlimited_addon_license_async(
                UNLIMITED_ADDON_ID.to_owned(),
                UNLIMITED_OFFER_TOKEN.to_owned(),
                |res| {
                    let mapped = res.map_err(|err| err.to_string());
                    let _ = slint::invoke_from_event_loop(move || {
                        on_query_completed(mapped);
                    });
                },
            );
        }
        #[cfg(not(windows))]
        {
            on_query_completed(Err(
                "Microsoft Store licensing is only available on Windows".to_owned(),
            ));
        }
    }

    fn on_query_completed(res: Result<RawStoreAddonLicense, String>) {
        let price = res
            .as_ref()
            .ok()
            .and_then(|raw| raw.localized_price.clone());
        let update = RUNTIME.with(|slot| {
            let mut borrow = slot.borrow_mut();
            let rt = borrow.as_mut()?;
            rt.in_flight = false;
            let state = rt.manager.on_addon_query_result(res);
            rt.last_applied = state;
            if let Some(err) = rt.manager.last_error() {
                if !rt.error_logged {
                    rt.error_logged = true;
                    rt.error_log.log(Some("store_license"), err);
                }
            } else {
                rt.error_logged = false;
            }
            Some((rt.ctrl.clone(), state, rt.clock.now().timestamp()))
        });

        if let Some((ctrl, state, now)) = update {
            if let Some(price_str) = price
                && let Some(rc) = ctrl.upgrade()
                && let Ok(mut c) = rc.try_borrow_mut()
            {
                c.set_price_label(price_str);
            }
            push_state(&ctrl, state, now);
        }
    }

    pub fn trigger_purchase(owner_hwnd: Option<isize>) {
        let Some(hwnd) = owner_hwnd else {
            RUNTIME.with(|slot| {
                if let Some(rt) = slot.borrow().as_ref() {
                    rt.error_log.log(
                        Some("store_purchase"),
                        "Dashboard window HWND unavailable for Store purchase",
                    );
                }
            });
            not_bought("The Microsoft Store could not be opened. Please try again.");
            return;
        };

        #[cfg(windows)]
        {
            if let Err(err) =
                damt_platform_win::request_purchase_async(UNLIMITED_ADDON_ID, hwnd, |res| {
                    let mapped = res.map_err(|err| err.to_string());
                    let _ = slint::invoke_from_event_loop(move || {
                        on_purchase_completed(mapped);
                    });
                })
            {
                RUNTIME.with(|slot| {
                    if let Some(rt) = slot.borrow().as_ref() {
                        rt.error_log.log_error("store_purchase_start", &err);
                    }
                });
                not_bought("The Microsoft Store could not be opened. Please try again.");
            }
        }
        #[cfg(not(windows))]
        {
            let _ = hwnd;
            on_purchase_completed(Err(
                "Microsoft Store purchase is only available on Windows".to_owned(),
            ));
        }
    }

    fn not_bought(problem: &str) {
        let ctrl = RUNTIME.with(|slot| slot.borrow().as_ref().and_then(|rt| rt.ctrl.upgrade()));
        if let Some(ctrl) = ctrl {
            super::unlimited_not_bought(&ctrl, problem);
        }
    }

    fn on_purchase_completed(res: Result<StorePurchaseOutcome, String>) {
        match res {
            Ok(outcome) if outcome.is_owned() => {
                let update = RUNTIME.with(|slot| {
                    let mut borrow = slot.borrow_mut();
                    let rt = borrow.as_mut()?;
                    let state = rt.manager.on_purchase_succeeded();
                    rt.last_applied = state;
                    Some((rt.ctrl.clone(), state, rt.clock.now().timestamp()))
                });
                if let Some((ctrl, state, now)) = update {
                    push_state(&ctrl, state, now);
                    if let Some(ctrl) = ctrl.upgrade() {
                        super::unlimited_unlocked(&ctrl);
                    }
                }
                refresh();
            }
            Ok(StorePurchaseOutcome::NotPurchased) => not_bought(""),
            Ok(other) => {
                not_bought("The Microsoft Store did not answer. Check your connection and try again.");
                RUNTIME.with(|slot| {
                    if let Some(rt) = slot.borrow().as_ref() {
                        rt.error_log.log(
                            Some("store_purchase"),
                            &format!("Store purchase did not complete: {other:?}"),
                        );
                    }
                });
            }
            Err(err) => {
                not_bought("The Microsoft Store could not be opened. Please try again.");
                RUNTIME.with(|slot| {
                    if let Some(rt) = slot.borrow().as_ref() {
                        rt.error_log.log(Some("store_purchase"), &err);
                    }
                });
            }
        }
    }
}

#[cfg(test)]
mod hotkey_match_tests {
    use super::{matches_slint_hotkey, slint_key_to_hotkey_combo};

    #[test]
    fn converts_slint_keys_to_hotkey_combo() {
        assert_eq!(
            slint_key_to_hotkey_combo(false, true, false, false, "Q").as_deref(),
            Some("alt+q")
        );
        assert_eq!(
            slint_key_to_hotkey_combo(true, false, true, false, " ").as_deref(),
            Some("ctrl+shift+space")
        );
        assert_eq!(
            slint_key_to_hotkey_combo(false, false, false, true, "\u{F70B}").as_deref(),
            Some("win+f8")
        );
        assert_eq!(
            slint_key_to_hotkey_combo(false, false, false, false, ""),
            None
        );
    }

    #[test]
    fn matches_default_alt_q_and_rejects_plain_q() {
        assert!(matches_slint_hotkey("alt+q", false, true, false, false, "q"));
        assert!(matches_slint_hotkey("alt+q", false, true, false, false, "Q"));
        assert!(matches_slint_hotkey("<alt>+q", false, true, false, false, "q"));
        assert!(!matches_slint_hotkey("alt+q", false, false, false, false, "q"));
        assert!(!matches_slint_hotkey("alt+q", true, true, false, false, "q"));
        assert!(!matches_slint_hotkey("alt+q", false, true, false, false, "w"));
    }

    #[test]
    fn matches_ctrl_shift_space_and_function_keys() {
        assert!(matches_slint_hotkey(
            "ctrl+shift+space",
            true,
            false,
            true,
            false,
            " "
        ));
        assert!(matches_slint_hotkey(
            "ctrl+q",
            true,
            false,
            false,
            false,
            "\u{0011}"
        ));
        assert!(matches_slint_hotkey(
            "win+f2",
            false,
            false,
            false,
            true,
            "\u{F705}"
        ));
        assert!(!matches_slint_hotkey(
            "win+f2",
            false,
            false,
            false,
            true,
            "\u{F704}"
        ));
    }

    #[test]
    fn merge_step6_text_avoids_double_spaces_and_duplicates() {
        assert_eq!(
            super::merge_step6_text("", "Hello world."),
            Some("Hello world.".to_owned())
        );
        // Live continuation chunks start with a leading space; joining must NEVER double-space.
        assert_eq!(
            super::merge_step6_text("Hello world.", " Boarding page."),
            Some("Hello world. Boarding page.".to_owned())
        );
        // Re-delivering the same phrase with extra spaces must be ignored (no duplicate).
        assert_eq!(
            super::merge_step6_text("Hello world. Boarding page.", "  Boarding   page. "),
            None
        );
        assert_eq!(super::merge_step6_text("Hello world.", "   "), None);
    }
}
