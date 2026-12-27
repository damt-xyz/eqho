#![allow(clippy::unwrap_used, clippy::expect_used)]

use std::cell::RefCell;
use std::collections::BTreeMap;
use std::rc::Rc;

use eqho_core::history::TranscriptEntry;
use eqho_core::modelpick::HardwareClass;
use eqho_core::settings::Settings;
use eqho_ui::{
    DashboardWindow, EqhoTray, HistoryRowItem, Theme, Tour, apply_settings_to_window,
    build_history_rows, build_history_rows_with_trash_meta, build_model_cards,
    dashboard_window_title, engine_backend_index, engine_backend_key, filter_history_entries,
    format_active_driver_display, format_active_engine_display, format_hotkey_display,
    format_paste_rules_text,
    format_replacements_text, history_trash_days_index, history_trash_days_value,
    language_warning_text, parse_paste_rules_text, parse_replacements_text, split_model_cards,
    status_summary_title, wordmark_image,
};
use slint::{ComponentHandle, Model, ModelRc, VecModel};

fn init_testing() {
    i_slint_backend_testing::init_no_event_loop();
}

#[test]
fn tabs_and_theme_switching_work_without_panic() {
    init_testing();
    let win = DashboardWindow::new().unwrap();
    apply_settings_to_window(&win, &Settings::default(), HardwareClass::Gpu, true);

    for tab in ["general", "models", "history", "general"] {
        win.set_active_tab(tab.into());
        assert_eq!(win.get_active_tab().as_str(), tab);
    }

    // Settings modal & interactive tour properties + callbacks
    assert!(!win.get_settings_open());
    win.set_settings_open(true);
    win.set_settings_section("overlay".into());
    assert!(win.get_settings_open());
    assert_eq!(win.get_settings_section().as_str(), "overlay");
    win.set_settings_open(false);

    win.set_tour_active(true);
    win.set_tour_step(2);
    assert!(win.get_tour_active());
    assert_eq!(win.get_tour_step(), 2);
    let tour = win.global::<Tour>();
    assert_eq!(tour.get_target().as_str(), "behavior");
    win.set_tour_active(false);
    assert_eq!(tour.get_target().as_str(), "", "nothing is highlighted without the guide");

    // The guide covers every tab, and each step has a section, an icon and a text.
    let steps: Vec<_> = tour.get_steps().iter().collect();
    for tab in ["general", "models", "transcribe", "history"] {
        assert!(steps.iter().any(|s| s.tab == tab), "the guide has no step for {tab}");
    }
    for step in &steps {
        assert!(!step.target.is_empty() && !step.glyph.is_empty());
        assert!(!step.title.is_empty() && !step.body.is_empty());
        assert!(["left", "right", "top-right"].contains(&step.place.as_str()));
    }

    win.global::<Theme>().set_dark(false);
    assert!(!win.global::<Theme>().get_dark());
    win.global::<Theme>().set_dark(true);
    assert!(win.global::<Theme>().get_dark());

    // Pure-vector 4x HiDPI wordmarks render cleanly for both themes
    let dark_wm = wordmark_image(true);
    let light_wm = wordmark_image(false);
    assert_eq!(dark_wm.size().width, 288);
    assert_eq!(dark_wm.size().height, 124);
    assert_eq!(light_wm.size().width, 288);
    assert_eq!(light_wm.size().height, 124);
}

#[test]
fn onboarding_steps_and_callbacks_work() {
    init_testing();
    let win = DashboardWindow::new().unwrap();
    win.set_onboarding_active(true);
    win.set_onboarding_step(0);

    let skipped = Rc::new(RefCell::new(false));
    let skipped_c = Rc::clone(&skipped);
    win.on_onboarding_skip(move || {
        *skipped_c.borrow_mut() = true;
    });

    let finished = Rc::new(RefCell::new(false));
    let finished_c = Rc::clone(&finished);
    win.on_onboarding_finish(move || {
        *finished_c.borrow_mut() = true;
    });

    for step in 0..=4 {
        win.set_onboarding_step(step);
        assert_eq!(win.get_onboarding_step(), step);
    }

    win.invoke_onboarding_finish();
    assert!(*finished.borrow());

    win.invoke_onboarding_skip();
    assert!(*skipped.borrow());
}

/// One answer on the last page covers the daily stats and the crash reports.
#[test]
fn the_last_page_asks_once_for_stats_and_crash_reports() {
    init_testing();
    let win = DashboardWindow::new().unwrap();
    win.set_onboarding_active(true);
    win.set_telemetry_available(true);
    win.set_onboarding_step(4);
    win.show().unwrap();
    win.window().set_size(slint::LogicalSize::new(940.0, 600.0));
    let saved = Rc::new(RefCell::new((None, None)));
    let (stats, crashes) = (Rc::clone(&saved), Rc::clone(&saved));
    win.on_analytics_enabled_toggled(move |on| stats.borrow_mut().0 = Some(on));
    win.on_crash_reports_changed(move |index| crashes.borrow_mut().1 = Some(index));
    let press = |label: &str| {
        let button: Vec<_> =
            i_slint_backend_testing::ElementHandle::find_by_accessible_label(&win, label).collect();
        assert!(!button.is_empty(), "no button {label}");
        button[0].invoke_accessible_default_action();
        saved.replace((None, None))
    };
    // 0 = ask first, 1 = always, 2 = never
    assert_eq!(press("No thanks"), (None, None), "nothing was on, so nothing changes");
    assert_eq!(press("Yes, share"), (Some(true), Some(1)));
    assert_eq!(press("Yes, share"), (None, None));
    assert_eq!(press("No thanks"), (Some(false), Some(0)));
    // Someone who chose "Never" in Settings and says no again is not asked after a crash.
    win.set_crash_reports_index(2);
    assert_eq!(press("No thanks"), (None, None));
    assert_eq!(win.get_crash_reports_index(), 2);
}

/// The title and the first choice stay in one place, so nothing jumps when moving on.
#[test]
fn onboarding_titles_stay_in_the_same_place() {
    init_testing();
    let win = DashboardWindow::new().unwrap();
    win.set_onboarding_active(true);
    win.set_telemetry_available(true);
    win.show().unwrap();
    let titles = [
        "Turn your voice into text",
        "Check your microphone",
        "Choose your language",
        "Try it",
        "Help improve Eqho?",
    ];
    for (width, height) in [(940.0, 600.0), (600.0, 420.0)] {
        win.window().set_size(slint::LogicalSize::new(width, height));
        let places: Vec<_> = titles
            .iter()
            .zip(0..)
            .map(|(title, step)| {
                win.set_onboarding_step(step);
                let found: Vec<_> =
                    i_slint_backend_testing::ElementHandle::find_by_accessible_label(&win, title)
                        .map(|e| e.absolute_position())
                        .collect();
                assert_eq!(found.len(), 1, "one title on page {step}: {title}");
                (found[0].x, found[0].y)
            })
            .collect();
        assert!(places.iter().all(|p| *p == places[0]), "{width}x{height}: {places:?}");
    }
}

#[test]
fn model_cards_and_history_rows_populate_and_fire_callbacks() {
    init_testing();
    let win = DashboardWindow::new().unwrap();

    // Regression test: if the selected model is currently downloading or not yet cached,
    // it must NEVER be flagged `is_selected` simultaneously.
    let dl_selected = build_model_cards(
        "large-v3-turbo-q5",
        &["small-q5"],
        Some("large-v3-turbo-q5"),
        None,
        0.25,
        "Downloading 25%",
        None,
        HardwareClass::Gpu,
        "en",
    );
    let dl_v3 = dl_selected
        .iter()
        .find(|c| c.key == "large-v3-turbo-q5")
        .unwrap();
    assert!(dl_v3.is_downloading);
    assert!(!dl_v3.is_selected);

    // Regression test: an already-downloaded model that is loading into GPU/CPU memory
    // must NEVER say "Downloading…"; it stays selected with `is_loading = true` and `is_downloading = false`.
    let loading_cached = build_model_cards(
        "large-v3-turbo-q5",
        &["large-v3-turbo-q5", "small-q5"],
        None,
        Some("large-v3-turbo-q5"),
        1.0,
        "loading whisper.cpp model (gpu)",
        None,
        HardwareClass::Gpu,
        "en",
    );
    let load_v3 = loading_cached
        .iter()
        .find(|c| c.key == "large-v3-turbo-q5")
        .unwrap();
    assert!(load_v3.is_selected);
    assert!(load_v3.is_cached);
    assert!(load_v3.is_loading);
    assert!(!load_v3.is_downloading);
    assert_eq!(load_v3.status_text.as_str(), "Loading…");

    let cards = build_model_cards(
        "large-v3-turbo-q5",
        &["large-v3-turbo-q5", "small-q5"],
        Some("small.en-q5"),
        None,
        0.42,
        "Downloading 42% · 12.4 MB/s",
        Some("parakeet-tdt-v2"),
        HardwareClass::Gpu,
        "en",
    );
    assert_eq!(cards.len(), eqho_core::modelstore::MODELS.len());
    let active_card = cards.iter().find(|c| c.key == "large-v3-turbo-q5").unwrap();
    assert!(active_card.is_selected);
    assert!(active_card.is_cached);
    let dl_card = cards.iter().find(|c| c.key == "small.en-q5").unwrap();
    assert_eq!(dl_card.download_detail.as_str(), "Downloading 42% · 12.4 MB/s");
    let (gpu_cards, cpu_cards) = split_model_cards(cards);
    assert_eq!(gpu_cards.len(), 8);
    let cpu_count = eqho_core::modelstore::MODELS.len() - 8;
    assert_eq!(cpu_cards.len(), cpu_count);

    win.set_prefer_cpu_models(false);
    win.set_gpu_models(ModelRc::new(VecModel::from(gpu_cards)));
    win.set_cpu_models(ModelRc::new(VecModel::from(cpu_cards)));
    assert_eq!(win.get_gpu_models().row_count(), 8);
    assert_eq!(win.get_cpu_models().row_count(), cpu_count);

    let selected_model = Rc::new(RefCell::new(String::new()));
    let selected_c = Rc::clone(&selected_model);
    win.on_select_model(move |k| {
        *selected_c.borrow_mut() = k.to_string();
    });
    win.invoke_select_model("small-q5".into());
    assert_eq!(selected_model.borrow().as_str(), "small-q5");

    let entries = vec![
        TranscriptEntry {
            ts: 1_700_000_100.0,
            text: "Hello world".into(),
            original_text: Some("hello, wait no, hello world".into()),
            duration: 1.5,
            model: "distil-large-v3".into(),
            lang: "en".into(),
            paste_failed: true,
            deleted_at: None,
            audio_path: None,
            source_file: None,
            voice_note: None,
        },
        TranscriptEntry {
            ts: 1_700_000_000.0,
            text: "Second entry".into(),
            original_text: None,
            duration: 2.0,
            model: "tiny".into(),
            lang: "en".into(),
            paste_failed: false,
            deleted_at: None,
            audio_path: None,
            source_file: None,
            voice_note: None,
        },
    ];
    let rows: Vec<HistoryRowItem> = build_history_rows(&entries);
    assert!(rows[0].paste_failed);
    assert_eq!(rows[0].original_text.as_str(), "hello, wait no, hello world");
    assert!(!rows[1].paste_failed);
    assert!(rows[1].original_text.is_empty());
    win.set_history_rows(ModelRc::new(VecModel::from(rows)));
    assert_eq!(win.get_history_rows().row_count(), 2);

    let copied = Rc::new(RefCell::new((String::new(), String::new())));
    let copied_c = Rc::clone(&copied);
    win.on_copy_history_entry(move |ts, t| {
        *copied_c.borrow_mut() = (ts.to_string(), t.to_string());
    });
    win.invoke_copy_history_entry("1700000100.000000".into(), "Hello world".into());
    assert_eq!(
        *copied.borrow(),
        ("1700000100.000000".to_owned(), "Hello world".to_owned())
    );

    let deleted_ts = Rc::new(RefCell::new(String::new()));
    let deleted_c = Rc::clone(&deleted_ts);
    win.on_delete_history_entry(move |ts| {
        *deleted_c.borrow_mut() = ts.to_string();
    });
    win.invoke_delete_history_entry("1700000100.000000".into());
    assert_eq!(deleted_ts.borrow().as_str(), "1700000100.000000");

    // Trash callbacks & expiry labels
    let trashed = vec![TranscriptEntry {
        ts: 1_700_000_000.0,
        text: "Trashed entry".into(),
        original_text: None,
        duration: 1.0,
        model: "tiny".into(),
        lang: "en".into(),
        paste_failed: false,
        deleted_at: Some(1_700_000_000.0),
        audio_path: None,
        source_file: None,
        voice_note: None,
    }];
    let trash_rows = build_history_rows_with_trash_meta(&trashed, 30, 1_700_000_000.0 + 5.0 * 86_400.0);
    assert_eq!(trash_rows[0].trash_expiry_text.as_str(), "Auto-deletes in 25 days");

    let trash_toggled = Rc::new(RefCell::new(false));
    let tt_c = Rc::clone(&trash_toggled);
    win.on_toggle_trash_view(move |v| {
        *tt_c.borrow_mut() = v;
    });
    win.invoke_toggle_trash_view(true);
    assert!(*trash_toggled.borrow());

    let cancelled_model = Rc::new(RefCell::new(String::new()));
    let cm_c = Rc::clone(&cancelled_model);
    win.on_cancel_download_model(move |k| {
        *cm_c.borrow_mut() = k.to_string();
    });
    win.invoke_cancel_download_model("small.en-q5".into());
    assert_eq!(cancelled_model.borrow().as_str(), "small.en-q5");

    let opened_trash = Rc::new(RefCell::new(false));
    let ot_c = Rc::clone(&opened_trash);
    win.on_open_trash(move || {
        *ot_c.borrow_mut() = true;
    });
    win.invoke_open_trash();
    assert!(*opened_trash.borrow());
}

#[test]
fn recovery_banner_and_tray_callbacks_fire() {
    init_testing();
    let win = DashboardWindow::new().unwrap();
    win.set_recovery_text("Dictated text that failed to paste".into());
    assert_eq!(
        win.get_recovery_text().as_str(),
        "Dictated text that failed to paste"
    );

    let copied = Rc::new(RefCell::new(false));
    let copied_c = Rc::clone(&copied);
    win.on_copy_recovery(move || {
        *copied_c.borrow_mut() = true;
    });

    let viewed_history = Rc::new(RefCell::new(false));
    let vh_c = Rc::clone(&viewed_history);
    win.on_view_recovery_in_history(move || {
        *vh_c.borrow_mut() = true;
    });

    let dismissed = Rc::new(RefCell::new(false));
    let dismissed_c = Rc::clone(&dismissed);
    win.on_dismiss_recovery(move || {
        *dismissed_c.borrow_mut() = true;
    });

    win.invoke_copy_recovery();
    win.invoke_view_recovery_in_history();
    win.invoke_dismiss_recovery();
    assert!(*copied.borrow());
    assert!(*viewed_history.borrow());
    assert!(*dismissed.borrow());

    let tray = EqhoTray::new().unwrap();
    tray.set_has_recovery(true);
    tray.set_is_dictating(true);
    tray.set_dictation_allowed(false);
    tray.set_toggle_label("Stop Dictation".into());
    assert!(tray.get_has_recovery());
    assert!(tray.get_is_dictating());
    assert!(!tray.get_dictation_allowed());

    // Store UI properties default off (direct-download build has no Buy UI).
    assert!(!win.get_store_build());
    let bought = Rc::new(RefCell::new(false));
    let bought_c = Rc::clone(&bought);
    win.on_buy_clicked(move || {
        *bought_c.borrow_mut() = true;
    });
    win.set_store_build(true);
    win.set_license_state("trial-expired".into());
    win.invoke_buy_clicked();
    assert!(*bought.borrow());
}

#[test]
fn viewmodel_parsers_formatters_and_history_filter() {
    let reps = parse_replacements_text("C++ => C Plus Plus\n\nbadline\n eqho => Eqho ");
    assert_eq!(reps.get("C++").map(String::as_str), Some("C Plus Plus"));
    assert_eq!(reps.get("eqho").map(String::as_str), Some("Eqho"));
    assert_eq!(reps.len(), 2);
    assert_eq!(
        format_replacements_text(&reps),
        "C++ => C Plus Plus\neqho => Eqho"
    );

    let rules = parse_paste_rules_text("Notepad.EXE = TYPING\ncode.exe = clipboard\nbad = nope");
    let mut expected = BTreeMap::new();
    expected.insert("code.exe".to_owned(), "clipboard".to_owned());
    expected.insert("notepad.exe".to_owned(), "typing".to_owned());
    assert_eq!(rules, expected);
    assert_eq!(
        format_paste_rules_text(&rules),
        "code.exe = clipboard\nnotepad.exe = typing"
    );

    assert_eq!(engine_backend_index("auto"), 0);
    assert_eq!(engine_backend_index("vulkan"), 1);
    assert_eq!(engine_backend_index("gpu"), 1);
    assert_eq!(engine_backend_index("cpu"), 2);
    assert_eq!(engine_backend_key(0), "auto");
    assert_eq!(engine_backend_key(1), "vulkan");
    assert_eq!(engine_backend_key(2), "cpu");

    #[cfg(target_os = "macos")]
    let expected_gpu_api = "Metal";
    #[cfg(not(target_os = "macos"))]
    let expected_gpu_api = "Vulkan";

    assert_eq!(
        format_active_engine_display("auto", HardwareClass::Gpu, Some("NVIDIA RTX 4070"), 12),
        format!("GPU ({expected_gpu_api}: NVIDIA RTX 4070) · whisper.cpp 1.9.6")
    );
    assert_eq!(
        format_active_engine_display("cpu", HardwareClass::Gpu, Some("NVIDIA RTX 4070"), 8),
        "CPU (8 threads) · whisper.cpp 1.9.6"
    );
    assert_eq!(
        format_active_engine_display("auto", HardwareClass::Cpu, None, 6),
        "CPU (6 threads) · whisper.cpp 1.9.6"
    );
    assert_eq!(
        format_active_driver_display("auto", HardwareClass::Gpu, Some("NVIDIA RTX 4070"), 12),
        format!("{expected_gpu_api} · NVIDIA RTX 4070")
    );
    assert_eq!(
        format_active_driver_display("cpu", HardwareClass::Gpu, Some("NVIDIA RTX 4070"), 8),
        "CPU · 8 threads"
    );

    assert_eq!(history_trash_days_index(7), 0);
    assert_eq!(history_trash_days_index(30), 2);
    assert_eq!(history_trash_days_index(0), 4);
    assert_eq!(history_trash_days_value(0), 7);
    assert_eq!(history_trash_days_value(2), 30);
    assert_eq!(history_trash_days_value(4), 0);

    assert_eq!(
        dashboard_window_title(false),
        "Eqho"
    );
    assert_eq!(
        dashboard_window_title(true),
        "Eqho · Listening…"
    );

    assert_eq!(format_hotkey_display("alt+q"), "Alt + Q");
    assert_eq!(
        format_hotkey_display("ctrl+shift+space"),
        "Ctrl + Shift + Space"
    );

    let warn = language_warning_text("de", "parakeet-tdt-v2");
    assert!(warn.contains("German"));
    assert!(warn.contains("Language tab"));
    assert!(language_warning_text("en", "parakeet-tdt-v2").is_empty());
    assert!(language_warning_text("de", "large-v3-turbo-q5").is_empty());
    assert!(language_warning_text("ja", "parakeet-tdt-v3").contains("Japanese"));
    assert!(language_warning_text("ar", "small-q5").contains("Arabic"));

    assert_eq!(
        status_summary_title(false, "alt+q"),
        "Ready · press Alt + Q to dictate"
    );
    assert_eq!(
        status_summary_title(true, "alt+q"),
        "Listening… (press Alt + Q to stop)"
    );

    // History period filtering (UTC day boundaries)
    let now = 100.0 * 86_400.0 + 3600.0; // day 100, 01:00 UTC
    let entries = vec![
        TranscriptEntry {
            ts: 100.0 * 86_400.0 + 60.0, // today
            text: "Today dictation".into(),
            original_text: None,
            duration: 1.0,
            model: "tiny".into(),
            lang: "en".into(),
            paste_failed: false,
            deleted_at: None,
            audio_path: None,
            source_file: None,
            voice_note: None,
        },
        TranscriptEntry {
            ts: 99.0 * 86_400.0 + 60.0, // yesterday
            text: "Yesterday dictation".into(),
            original_text: None,
            duration: 1.0,
            model: "tiny".into(),
            lang: "en".into(),
            paste_failed: false,
            deleted_at: None,
            audio_path: None,
            source_file: None,
            voice_note: None,
        },
        TranscriptEntry {
            ts: 95.0 * 86_400.0 + 60.0, // 5 days ago
            text: "Week dictation".into(),
            original_text: None,
            duration: 1.0,
            model: "tiny".into(),
            lang: "en".into(),
            paste_failed: false,
            deleted_at: None,
            audio_path: None,
            source_file: None,
            voice_note: None,
        },
        TranscriptEntry {
            ts: 60.0 * 86_400.0 + 60.0, // 40 days ago
            text: "Old dictation".into(),
            original_text: None,
            duration: 1.0,
            model: "tiny".into(),
            lang: "en".into(),
            paste_failed: false,
            deleted_at: None,
            audio_path: None,
            source_file: None,
            voice_note: None,
        },
    ];

    assert_eq!(filter_history_entries(&entries, "", 0, now).len(), 4);
    assert_eq!(filter_history_entries(&entries, "", 1, now).len(), 1);
    assert_eq!(filter_history_entries(&entries, "", 2, now).len(), 1);
    assert_eq!(filter_history_entries(&entries, "", 3, now).len(), 3);
    assert_eq!(filter_history_entries(&entries, "", 4, now).len(), 3);
    assert_eq!(
        filter_history_entries(&entries, "yesterday", 0, now).len(),
        1
    );
}
