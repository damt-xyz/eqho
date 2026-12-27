#![allow(clippy::unwrap_used, clippy::expect_used)]

use std::cell::{Cell, RefCell};
use std::collections::BTreeMap;
use std::fs;
use std::path::PathBuf;
use std::rc::Rc;
use std::time::{Duration, Instant};

use eqho_core::history::TranscriptEntry;
use eqho_core::modelpick::{HardwareClass, HardwareSpecs};
use eqho_core::settings::{ExportTarget, Settings};
use eqho_ui::{
    DashboardWindow, DotLook, HeaderStatusInput, HoverTooltip, ONBOARDING_DEMO_STILL_MS,
    SpeechLanguageTabInput, Theme, Tour, UnlimitedDot, UnlimitedSign, apply_settings_to_window, blur_snapshot, blur_snapshot_strong,
    build_history_rows, build_language_sheet_rows, build_model_cards,
    build_onboarding_model_options_for_specs, build_transcribe_rows,
    format_active_driver_display, onboarding_pill_frames,
    quality_options_for_language_and_hardware, resolve_header_status,
    resolve_speech_language_tab, show_speech_quality_cards, split_model_cards,
    sync_export_targets_with_icons,
    ui_window_size_for_scale, ui_zoom_factor, wordmark_image,
};
use slint::platform::software_renderer::{
    MinimalSoftwareWindow, PremultipliedRgbaColor, RepaintBufferType,
};
use slint::platform::{Platform, WindowAdapter};
use slint::{ComponentHandle, Model, ModelRc, PhysicalSize, Rgba8Pixel, SharedPixelBuffer, VecModel};

fn maybe_save_png(dump_dir: Option<&PathBuf>, name: &str, rgba: &[u8], width: u32, height: u32) {
    if let Some(dir) = dump_dir {
        fs::create_dir_all(dir).unwrap();
        let bytes = encode_png(rgba, width, height);
        fs::write(dir.join(format!("{name}.png")), bytes).unwrap();
    }
}

struct HeadlessSoftwarePlatform {
    window: Rc<MinimalSoftwareWindow>,
}

impl Platform for HeadlessSoftwarePlatform {
    fn create_window_adapter(&self) -> Result<Rc<dyn WindowAdapter>, slint::PlatformError> {
        Ok(self.window.clone())
    }
}

fn render_dashboard_rgba(
    window_adapter: &Rc<MinimalSoftwareWindow>,
    win: &DashboardWindow,
    width: u32,
    height: u32,
    dark: bool,
) -> Vec<u8> {
    win.global::<Theme>().set_dark(dark);
    window_adapter.set_size(PhysicalSize::new(width, height));
    window_adapter.request_redraw();

    let mut buffer = vec![PremultipliedRgbaColor::default(); (width * height) as usize];
    window_adapter.draw_if_needed(|renderer| {
        renderer.render(&mut buffer, width as usize);
    });

    let mut rgba = Vec::with_capacity((width * height * 4) as usize);
    for px in buffer {
        rgba.push(px.red);
        rgba.push(px.green);
        rgba.push(px.blue);
        rgba.push(px.alpha);
    }
    rgba
}

fn encode_png(rgba: &[u8], width: u32, height: u32) -> Vec<u8> {
    let mut out = Vec::new();
    let mut encoder = png::Encoder::new(&mut out, width, height);
    encoder.set_color(png::ColorType::Rgba);
    encoder.set_depth(png::BitDepth::Eight);
    let mut writer = encoder.write_header().unwrap();
    writer.write_image_data(rgba).unwrap();
    drop(writer);
    out
}

fn assert_non_uniform_and_valid_png(rgba: &[u8], width: u32, height: u32) {
    assert_eq!(rgba.len(), (width * height * 4) as usize);
    let first = &rgba[0..4];
    let has_variation = rgba.chunks_exact(4).any(|px| px != first);
    assert!(
        has_variation,
        "rendered frame at {width}x{height} was completely uniform"
    );

    let png_bytes = encode_png(rgba, width, height);
    assert!(png_bytes.starts_with(&[0x89, b'P', b'N', b'G']));
}

#[test]
fn software_renders_dark_and_light_frames_at_wide_and_narrow_sizes() {
    let dump_dir = std::env::var_os("EQHO_DUMP_SCREENSHOTS").map(PathBuf::from);
    let window_adapter = MinimalSoftwareWindow::new(RepaintBufferType::NewBuffer);
    let platform = HeadlessSoftwarePlatform {
        window: window_adapter.clone(),
    };
    slint::platform::set_platform(Box::new(platform)).unwrap();

    let win = DashboardWindow::new().unwrap();
    let settings = Settings {
        onboarding_done: true,
        ..Settings::default()
    };
    apply_settings_to_window(&win, &settings, HardwareClass::Gpu, true);
    win.set_active_engine_display("whisper.cpp 1.9.6".into());
    win.set_active_driver_display(
        format_active_driver_display("auto", HardwareClass::Gpu, Some("NVIDIA GeForce RTX 3060"), 12)
            .into(),
    );
    win.set_mic_names(ModelRc::new(VecModel::from(vec![
        "System default".into(),
        "Microphone Array (Realtek(R) High Definition Audio)".into(),
    ])));
    eqho_ui::sync_quality_picker_to_window(
        &win,
        "en",
        "large-v3-turbo-q5",
        &["large-v3-turbo-q5", "parakeet-tdt-v2", "large-v3-turbo", "small-q5"],
        None,
        None,
        0.0,
        "",
        None,
        eqho_core::modelpick::HardwareSpecs::from_class(HardwareClass::Gpu),
    );
    // Exercise all model card states simultaneously across the pruned 7-model grid:
    // Active (large-v3-turbo-q5), Cached/Ready (parakeet-tdt-v2), Not downloaded (moonshine-base.en),
    // and Downloading (small.en-q5).
    let (gpu_cards, cpu_cards) = split_model_cards(build_model_cards(
        "large-v3-turbo-q5",
        &["large-v3-turbo-q5", "parakeet-tdt-v2", "large-v3-turbo", "small-q5"],
        Some("small.en-q5"),
        None,
        0.42,
        "Downloading 42% · 76 MB / 181 MB · 14.2 MB/s",
        None,
        HardwareClass::Gpu,
        "en",
    ));
    win.set_prefer_cpu_models(false);
    win.set_gpu_models(ModelRc::new(VecModel::from(gpu_cards)));
    win.set_cpu_models(ModelRc::new(VecModel::from(cpu_cards)));
    // Populate the Language tab (Speech 2 cards: Light + High quality, plus grouped Downloaded list)
    // for Dark & Light visual verification.
    let gpu_specs = HardwareSpecs::from_class(HardwareClass::Gpu);
    let no_scripts = BTreeMap::new();
    let speech_ready = resolve_speech_language_tab(&SpeechLanguageTabInput {
        language_code: "en",
        language_scripts: &no_scripts,
        stored_quality: "high",
        active_model_key: "parakeet-tdt-v2",
        cached_keys: &["parakeet-110m-en", "parakeet-tdt-v2"],
        downloading_key: None,
        loading_key: None,
        download_progress: 0.0,
        download_detail: "",
        error_key: None,
        ready_key: None,
        free_storage_bytes: Some(50 * 1024 * 1024 * 1024),
        specs: gpu_specs,
        engine_backend: "auto",
        owned_cards: &["en|light".to_owned(), "en|high".to_owned()],
        recent_languages: &[],
        dismissed_notice_key: None,
    });
    win.set_lang_own_name(speech_ready.own_name.into());
    win.set_lang_english_name(speech_ready.english_name.into());
    win.set_language_script_options(ModelRc::new(VecModel::from(speech_ready.script_options)));
    win.set_general_quality_summary(speech_ready.general_summary_quality.into());
    win.set_speech_quality_cards(ModelRc::new(VecModel::from(speech_ready.cards)));
    win.set_speech_notice(speech_ready.notice);
    win.set_downloaded_speech_items(ModelRc::new(VecModel::from(speech_ready.downloaded)));
    win.set_language_sheet_rows(ModelRc::new(VecModel::from(build_language_sheet_rows(
        "en",
        &["de".to_owned()],
        "",
    ))));

    let sample_entries = vec![
        TranscriptEntry {
            ts: 1_763_816_500.0,
            text: "Dictation couldn't find an active text box so Eqho kept the full transcript right here in History for one-click copy.".into(),
            original_text: None,
            lang: "en".into(),
            model: "distil-large-v3".into(),
            duration: 5.2,
            paste_failed: true,
            deleted_at: None,
            audio_path: None,
            source_file: None,
            voice_note: None,
        },
        TranscriptEntry {
            ts: 1_763_816_400.0,
            text: "I'm trying to figure out if the blur works in the text box.".into(),
            original_text: Some(
                "Um, I'm trying to, I'm trying to figure out if the blur works in the the text box.".into(),
            ),
            lang: "en".into(),
            model: "distil-large-v3".into(),
            duration: 4.6,
            paste_failed: false,
            deleted_at: None,
            audio_path: Some("rec_demo.wav".into()),
            source_file: Some("voice_note.m4a".into()),
            voice_note: None,
        },
        TranscriptEntry {
            ts: 1_763_816_100.0,
            text: "Remember to double check disk space on drive E before the final release packaging.".into(),
            original_text: None,
            lang: "en".into(),
            model: "large-v3-turbo".into(),
            duration: 4.1,
            paste_failed: false,
            deleted_at: None,
            audio_path: None,
            source_file: None,
            voice_note: None,
        },
    ];
    win.set_history_rows(ModelRc::new(VecModel::from(build_history_rows(
        &sample_entries,
    ))));
    win.set_trash_count(2);

    let dark_logo = wordmark_image(true);
    let light_logo = wordmark_image(false);
    win.show().unwrap();

    // 1. General tab (dark & light, wide 940x560 + frosted inverted tour card + top-right hover tooltip)
    win.set_active_tab("general".into());
    win.set_tour_step(0);
    win.set_tour_active(false);
    win.set_logo_image(dark_logo.clone());
    let dark_base = render_dashboard_rgba(&window_adapter, &win, 940, 560, true);
    assert_non_uniform_and_valid_png(&dark_base, 940, 560);
    maybe_save_png(
        dump_dir.as_ref(),
        "01b_general_clean_dark_940x560",
        &dark_base,
        940,
        560,
    );
    win.set_tour_backdrop(blur_snapshot_strong(
        &SharedPixelBuffer::<Rgba8Pixel>::clone_from_slice(&dark_base, 940, 560),
    ));
    win.set_tour_active(true);
    let dark_wide = render_dashboard_rgba(&window_adapter, &win, 940, 560, true);
    assert_non_uniform_and_valid_png(&dark_wide, 940, 560);
    maybe_save_png(dump_dir.as_ref(), "01_general_dark_940x560", &dark_wide, 940, 560);

    // Light mode with floating "Dark mode" hover tooltip pill under top-right theme icon + frosted obsidian tour card
    win.set_tour_active(false);
    win.set_logo_image(light_logo.clone());
    let light_base = render_dashboard_rgba(&window_adapter, &win, 940, 560, false);
    assert_non_uniform_and_valid_png(&light_base, 940, 560);
    maybe_save_png(
        dump_dir.as_ref(),
        "02b_general_clean_light_940x560",
        &light_base,
        940,
        560,
    );
    win.set_tour_backdrop(blur_snapshot_strong(
        &SharedPixelBuffer::<Rgba8Pixel>::clone_from_slice(&light_base, 940, 560),
    ));
    win.set_tour_active(true);
    let tip = win.global::<HoverTooltip>();
    tip.set_text("Dark mode".into());
    tip.set_anchor_x(864.0);
    tip.set_anchor_y(20.0);
    tip.set_anchor_w(28.0);
    tip.set_anchor_h(28.0);
    tip.set_visible(true);
    let light_wide = render_dashboard_rgba(&window_adapter, &win, 940, 560, false);
    assert_non_uniform_and_valid_png(&light_wide, 940, 560);
    assert_ne!(dark_wide, light_wide, "dark and light renders must differ");
    maybe_save_png(dump_dir.as_ref(), "02_general_light_940x560", &light_wide, 940, 560);
    tip.set_visible(false);
    win.set_tour_active(false);
    win.set_tour_backdrop(slint::Image::default());

    // 2. Language tab (ready dark & light, downloading, narrow)
    win.set_active_tab("models".into());
    win.set_logo_image(dark_logo.clone());
    let models_dark = render_dashboard_rgba(&window_adapter, &win, 940, 560, true);
    assert_non_uniform_and_valid_png(&models_dark, 940, 560);
    maybe_save_png(dump_dir.as_ref(), "03_language_ready_dark_940x560", &models_dark, 940, 560);

    win.set_logo_image(light_logo.clone());
    let models_light = render_dashboard_rgba(&window_adapter, &win, 940, 560, false);
    assert_non_uniform_and_valid_png(&models_light, 940, 560);
    maybe_save_png(dump_dir.as_ref(), "03b_language_ready_light_940x560", &models_light, 940, 560);

    // Downloading state (German High quality at 42%, progress and Cancel on its card)
    let speech_dl = resolve_speech_language_tab(&SpeechLanguageTabInput {
        language_code: "de",
        language_scripts: &no_scripts,
        stored_quality: "high",
        active_model_key: "parakeet-110m-en",
        cached_keys: &["parakeet-110m-en"],
        downloading_key: Some("large-v3"),
        loading_key: None,
        download_progress: 0.42,
        download_detail: "1.24 GB of 2.9 GB · 24.5 MB/s · ~1m 08s left",
        error_key: None,
        ready_key: None,
        free_storage_bytes: Some(50 * 1024 * 1024 * 1024),
        specs: gpu_specs,
        engine_backend: "auto",
        owned_cards: &["en|light".to_owned()],
        recent_languages: &[],
        dismissed_notice_key: None,
    });
    win.set_lang_own_name(speech_dl.own_name.into());
    win.set_lang_english_name(speech_dl.english_name.into());
    win.set_language_sheet_rows(ModelRc::new(VecModel::from(build_language_sheet_rows(
        "de",
        &["de".to_owned()],
        "",
    ))));
    win.set_language_script_options(ModelRc::new(VecModel::from(speech_dl.script_options)));
    win.set_speech_quality_cards(ModelRc::new(VecModel::from(speech_dl.cards)));
    win.set_speech_notice(speech_dl.notice);
    win.set_downloaded_speech_items(ModelRc::new(VecModel::from(speech_dl.downloaded)));
    win.set_header_status(resolve_header_status(&HeaderStatusInput {
        has_mic: true,
        any_model_installed: true,
        is_dictating: false,
        transcribing_file: false,
        downloading_key: Some("large-v3"),
        download_progress: 0.42,
        loading_key: None,
        active_model_key: "parakeet-110m-en",
        chosen_model_key: "large-v3",
        download_error_key: None,
    }));
    win.set_logo_image(dark_logo.clone());
    let lang_dl_dark = render_dashboard_rgba(&window_adapter, &win, 940, 620, true);
    assert_non_uniform_and_valid_png(&lang_dl_dark, 940, 620);
    maybe_save_png(dump_dir.as_ref(), "03c_language_downloading_dark_940x620", &lang_dl_dark, 940, 620);

    // Header status popup renders: Setup needed (1 of 2) dark + Problem light
    win.set_header_status(resolve_header_status(&HeaderStatusInput {
        has_mic: true,
        any_model_installed: false,
        is_dictating: false,
        transcribing_file: false,
        downloading_key: None,
        download_progress: 0.0,
        loading_key: None,
        active_model_key: "parakeet-tdt-v2",
        chosen_model_key: "parakeet-tdt-v2",
        download_error_key: None,
    }));
    win.set_status_popup_open(true);
    win.set_logo_image(dark_logo.clone());
    let header_setup_dark = render_dashboard_rgba(&window_adapter, &win, 940, 560, true);
    assert_non_uniform_and_valid_png(&header_setup_dark, 940, 560);
    maybe_save_png(
        dump_dir.as_ref(),
        "03f_header_setup_popup_dark_940x560",
        &header_setup_dark,
        940,
        560,
    );

    win.set_header_status(resolve_header_status(&HeaderStatusInput {
        has_mic: true,
        any_model_installed: true,
        is_dictating: false,
        transcribing_file: false,
        downloading_key: None,
        download_progress: 0.0,
        loading_key: None,
        active_model_key: "parakeet-tdt-v2",
        chosen_model_key: "parakeet-tdt-v2",
        download_error_key: Some("parakeet-tdt-v2"),
    }));
    win.set_logo_image(light_logo.clone());
    let header_problem_light = render_dashboard_rgba(&window_adapter, &win, 940, 560, false);
    assert_non_uniform_and_valid_png(&header_problem_light, 940, 560);
    maybe_save_png(
        dump_dir.as_ref(),
        "03g_header_problem_popup_light_940x560",
        &header_problem_light,
        940,
        560,
    );

    // Restore Ready header status before clean Macedonian 3-option Script toggle preview
    win.set_status_popup_open(false);
    win.set_header_status(resolve_header_status(&HeaderStatusInput {
        has_mic: true,
        any_model_installed: true,
        is_dictating: false,
        transcribing_file: false,
        downloading_key: None,
        download_progress: 0.0,
        loading_key: None,
        active_model_key: "buzzasr-macedonian-q5",
        chosen_model_key: "buzzasr-macedonian-q5",
        download_error_key: None,
    }));

    // Multi-script language preview: Macedonian with 3-option Script toggle (`Cyrillic | Latin (sh, ch) | Latin (š, č)`)
    let mut mk_scripts = BTreeMap::new();
    mk_scripts.insert("mk".to_owned(), "latin-casual".to_owned());
    let speech_mk = resolve_speech_language_tab(&SpeechLanguageTabInput {
        language_code: "mk",
        language_scripts: &mk_scripts,
        stored_quality: "high",
        active_model_key: "buzzasr-macedonian-q5",
        cached_keys: &["buzzasr-macedonian-q5", "cminja-serbian-q5"],
        downloading_key: None,
        loading_key: None,
        download_progress: 0.0,
        download_detail: "",
        error_key: None,
        ready_key: None,
        free_storage_bytes: Some(50 * 1024 * 1024 * 1024),
        specs: gpu_specs,
        engine_backend: "auto",
        owned_cards: &["mk|high".to_owned(), "sr|high".to_owned()],
        recent_languages: &[],
        dismissed_notice_key: None,
    });
    win.set_lang_own_name(speech_mk.own_name.into());
    win.set_lang_english_name(speech_mk.english_name.into());
    win.set_language_sheet_rows(ModelRc::new(VecModel::from(build_language_sheet_rows(
        "mk",
        &["mk".to_owned(), "en".to_owned()],
        "",
    ))));
    win.set_language_script_options(ModelRc::new(VecModel::from(speech_mk.script_options)));
    win.set_speech_quality_cards(ModelRc::new(VecModel::from(speech_mk.cards)));
    win.set_speech_notice(speech_mk.notice);
    win.set_downloaded_speech_items(ModelRc::new(VecModel::from(speech_mk.downloaded)));
    win.set_logo_image(dark_logo.clone());
    let lang_mk_dark = render_dashboard_rgba(&window_adapter, &win, 940, 560, true);
    assert_non_uniform_and_valid_png(&lang_mk_dark, 940, 560);
    maybe_save_png(dump_dir.as_ref(), "03h_language_mk_script_dark_940x560", &lang_mk_dark, 940, 560);
    win.set_logo_image(light_logo.clone());
    let lang_mk_light = render_dashboard_rgba(&window_adapter, &win, 940, 560, false);
    assert_non_uniform_and_valid_png(&lang_mk_light, 940, 560);
    maybe_save_png(dump_dir.as_ref(), "03i_language_mk_script_light_940x560", &lang_mk_light, 940, 560);

    // Restore clean English ready state + Ready header status
    win.set_status_popup_open(false);
    win.set_language_sheet_rows(ModelRc::new(VecModel::from(build_language_sheet_rows(
        "en",
        &["en".to_owned(), "es".to_owned()],
        "",
    ))));
    win.set_header_status(resolve_header_status(&HeaderStatusInput {
        has_mic: true,
        any_model_installed: true,
        is_dictating: false,
        transcribing_file: false,
        downloading_key: None,
        download_progress: 0.0,
        loading_key: None,
        active_model_key: "parakeet-tdt-v2",
        chosen_model_key: "parakeet-tdt-v2",
        download_error_key: None,
    }));
    let speech_ready_restore = resolve_speech_language_tab(&SpeechLanguageTabInput {
        language_code: "en",
        language_scripts: &no_scripts,
        stored_quality: "high",
        active_model_key: "parakeet-tdt-v2",
        cached_keys: &["parakeet-110m-en", "parakeet-tdt-v2"],
        downloading_key: None,
        loading_key: None,
        download_progress: 0.0,
        download_detail: "",
        error_key: None,
        ready_key: None,
        free_storage_bytes: Some(50 * 1024 * 1024 * 1024),
        specs: gpu_specs,
        engine_backend: "auto",
        owned_cards: &["en|light".to_owned(), "en|high".to_owned()],
        recent_languages: &[],
        dismissed_notice_key: None,
    });
    win.set_lang_own_name(speech_ready_restore.own_name.into());
    win.set_lang_english_name(speech_ready_restore.english_name.into());
    win.set_language_script_options(ModelRc::new(VecModel::from(speech_ready_restore.script_options)));
    win.set_speech_quality_cards(ModelRc::new(VecModel::from(speech_ready_restore.cards)));
    win.set_speech_notice(speech_ready_restore.notice);
    win.set_downloaded_speech_items(ModelRc::new(VecModel::from(speech_ready_restore.downloaded)));

    win.set_logo_image(dark_logo.clone());
    let dark_narrow = render_dashboard_rgba(&window_adapter, &win, 620, 460, true);
    assert_non_uniform_and_valid_png(&dark_narrow, 620, 460);
    maybe_save_png(dump_dir.as_ref(), "04_models_dark_620x460", &dark_narrow, 620, 460);

    win.set_logo_image(light_logo.clone());
    let light_narrow = render_dashboard_rgba(&window_adapter, &win, 620, 460, false);
    assert_non_uniform_and_valid_png(&light_narrow, 620, 460);

    // 3. History tab (dark & light wide + 3-line clamped recovery banner + yellow failed-paste row + Trash view)
    win.set_active_tab("history".into());
    win.set_logo_image(dark_logo.clone());
    win.set_recovery_text(
        "This is a longer sample dictation that couldn't be pasted automatically because no text input field had focus when you stopped speaking. It spans more than three lines inside the compact notification banner so we can verify the three-line clamp, trailing ellipsis cue, scrollable hover area, and fixed-height bottom actions cleanly across wide desktop layouts without stretching any button vertically.".into(),
    );
    let history_dark = render_dashboard_rgba(&window_adapter, &win, 940, 560, true);
    assert_non_uniform_and_valid_png(&history_dark, 940, 560);
    maybe_save_png(
        dump_dir.as_ref(),
        "05_history_recovery_dark_940x560",
        &history_dark,
        940,
        560,
    );

    win.set_logo_image(light_logo.clone());
    let history_light = render_dashboard_rgba(&window_adapter, &win, 940, 560, false);
    assert_non_uniform_and_valid_png(&history_light, 940, 560);
    maybe_save_png(
        dump_dir.as_ref(),
        "05b_history_recovery_light_940x560",
        &history_light,
        940,
        560,
    );
    win.set_recovery_text("".into());

    // History with side-by-side Original vs cleaned-up Compare view open (dark & light)
    win.set_compare_ts_key("1763816400.000000".into());
    win.set_logo_image(dark_logo.clone());
    let history_pr_dark = render_dashboard_rgba(&window_adapter, &win, 940, 560, true);
    assert_non_uniform_and_valid_png(&history_pr_dark, 940, 560);
    maybe_save_png(
        dump_dir.as_ref(),
        "05d_history_compare_dark_940x560",
        &history_pr_dark,
        940,
        560,
    );
    win.set_logo_image(light_logo.clone());
    let history_pr_light = render_dashboard_rgba(&window_adapter, &win, 940, 560, false);
    assert_non_uniform_and_valid_png(&history_pr_light, 940, 560);
    maybe_save_png(
        dump_dir.as_ref(),
        "05e_history_compare_light_940x560",
        &history_pr_light,
        940,
        560,
    );
    win.set_compare_ts_key("".into());
    win.set_expanded_original_ts("".into());

    // Trash view dark
    win.set_showing_trash(true);
    win.set_logo_image(dark_logo.clone());
    let trash_entries = vec![TranscriptEntry {
        ts: 1_763_816_000.0,
        text: "Soft-deleted transcript kept safely in Trash until auto-clear.".into(),
        original_text: None,
        lang: "en".into(),
        model: "distil-large-v3".into(),
        duration: 2.8,
        paste_failed: false,
        deleted_at: Some(1_763_816_100.0),
        audio_path: None,
        source_file: None,
        voice_note: None,
    }];
    win.set_history_rows(ModelRc::new(VecModel::from(
        eqho_ui::build_history_rows_with_trash_meta(&trash_entries, 30, 1_763_816_100.0 + 3.0 * 86_400.0),
    )));
    let history_trash_dark = render_dashboard_rgba(&window_adapter, &win, 940, 560, true);
    assert_non_uniform_and_valid_png(&history_trash_dark, 940, 560);
    maybe_save_png(
        dump_dir.as_ref(),
        "05c_history_trash_dark_940x560",
        &history_trash_dark,
        940,
        560,
    );
    win.set_showing_trash(false);
    win.set_history_rows(ModelRc::new(VecModel::from(build_history_rows(
        &sample_entries,
    ))));

    // 4. Settings Modal popup with real Gaussian-blurred dashboard backdrop (dark & light)
    win.set_active_tab("general".into());
    win.set_logo_image(dark_logo.clone());
    let bg_dark_rgba = render_dashboard_rgba(&window_adapter, &win, 940, 560, true);
    let bg_dark_blur = blur_snapshot(&SharedPixelBuffer::<Rgba8Pixel>::clone_from_slice(
        &bg_dark_rgba,
        940,
        560,
    ));
    win.set_logo_image(light_logo.clone());
    let bg_light_rgba = render_dashboard_rgba(&window_adapter, &win, 940, 560, false);
    let bg_light_blur = blur_snapshot(&SharedPixelBuffer::<Rgba8Pixel>::clone_from_slice(
        &bg_light_rgba,
        940,
        560,
    ));

    win.set_settings_open(true);
    win.set_settings_section("dictation".into());
    win.set_settings_backdrop(bg_dark_blur.clone());
    win.set_logo_image(dark_logo.clone());
    let settings_dictation_dark = render_dashboard_rgba(&window_adapter, &win, 940, 560, true);
    assert_non_uniform_and_valid_png(&settings_dictation_dark, 940, 560);
    maybe_save_png(
        dump_dir.as_ref(),
        "06a_settings_modal_dictation_dark",
        &settings_dictation_dark,
        940,
        560,
    );

    win.set_settings_section("appearance".into());
    win.set_settings_backdrop(bg_dark_blur.clone());
    win.set_logo_image(dark_logo.clone());
    let settings_dark = render_dashboard_rgba(&window_adapter, &win, 940, 560, true);
    assert_non_uniform_and_valid_png(&settings_dark, 940, 560);
    maybe_save_png(
        dump_dir.as_ref(),
        "06_settings_modal_appearance_dark",
        &settings_dark,
        940,
        560,
    );

    win.set_settings_section("overlay".into());
    win.set_settings_backdrop(bg_light_blur.clone());
    win.set_logo_image(light_logo.clone());
    let settings_light = render_dashboard_rgba(&window_adapter, &win, 940, 560, false);
    assert_non_uniform_and_valid_png(&settings_light, 940, 560);
    maybe_save_png(
        dump_dir.as_ref(),
        "06b_settings_modal_overlay_light",
        &settings_light,
        940,
        560,
    );

    // Tall Overlay modal snapshot with Subtitles preset active so Presets + Subtitle Style pop-out are visible
    win.set_overlay_active_preset("subtitles".into());
    win.set_overlay_subtitle_style_index(0);
    win.set_overlay_preset_status("Applied Subtitles".into());
    win.set_settings_backdrop(bg_dark_blur.clone());
    win.set_logo_image(dark_logo.clone());
    let settings_subtitles = render_dashboard_rgba(&window_adapter, &win, 940, 900, true);
    assert_non_uniform_and_valid_png(&settings_subtitles, 940, 900);
    maybe_save_png(
        dump_dir.as_ref(),
        "06b2_settings_modal_overlay_subtitles_dark",
        &settings_subtitles,
        940,
        900,
    );
    win.set_overlay_active_preset("default".into());
    win.set_overlay_subtitle_style_index(-1);
    win.set_overlay_preset_status("".into());

    win.set_settings_section("system".into());
    win.set_settings_backdrop(bg_dark_blur.clone());
    win.set_logo_image(dark_logo.clone());
    let settings_system_dark = render_dashboard_rgba(&window_adapter, &win, 940, 560, true);
    assert_non_uniform_and_valid_png(&settings_system_dark, 940, 560);
    maybe_save_png(
        dump_dir.as_ref(),
        "06f_settings_modal_system_dark",
        &settings_system_dark,
        940,
        560,
    );

    win.set_settings_section("data".into());
    win.set_settings_backdrop(bg_dark_blur.clone());
    win.set_logo_image(dark_logo.clone());
    let settings_data_dark = render_dashboard_rgba(&window_adapter, &win, 940, 560, true);
    assert_non_uniform_and_valid_png(&settings_data_dark, 940, 560);
    maybe_save_png(
        dump_dir.as_ref(),
        "06c_settings_modal_data_dark",
        &settings_data_dark,
        940,
        560,
    );

    win.set_store_build(true);
    win.set_license_state("trial".into());
    win.set_trial_days_left(1);
    win.set_trial_days_left_text("38 min left · Resets in 5d".into());
    win.set_settings_section("license".into());
    win.set_settings_backdrop(bg_light_blur);
    win.set_logo_image(light_logo.clone());
    let settings_license_light = render_dashboard_rgba(&window_adapter, &win, 940, 560, false);
    assert_non_uniform_and_valid_png(&settings_license_light, 940, 560);
    maybe_save_png(
        dump_dir.as_ref(),
        "06d_settings_modal_license_light",
        &settings_license_light,
        940,
        560,
    );

    win.set_store_build(false);
    win.set_settings_section("about".into());
    win.set_settings_backdrop(bg_dark_blur);
    win.set_logo_image(dark_logo.clone());
    let settings_about_dark = render_dashboard_rgba(&window_adapter, &win, 940, 560, true);
    assert_non_uniform_and_valid_png(&settings_about_dark, 940, 560);
    maybe_save_png(
        dump_dir.as_ref(),
        "06e_settings_modal_about_dark",
        &settings_about_dark,
        940,
        560,
    );
    win.set_settings_backdrop(slint::Image::default());
    win.set_settings_open(false);

    // 6. Microsoft Store trial states
    win.set_onboarding_active(false);
    win.set_active_tab("general".into());
    win.set_logo_image(dark_logo.clone());
    win.set_store_build(true);
    win.set_license_state("trial".into());
    win.set_trial_days_left(1);
    win.set_trial_days_left_text("38 min left · Resets in 5d".into());
    let store_trial_dark = render_dashboard_rgba(&window_adapter, &win, 940, 560, true);
    assert_non_uniform_and_valid_png(&store_trial_dark, 940, 560);
    maybe_save_png(
        dump_dir.as_ref(),
        "12_store_trial_footer_dark",
        &store_trial_dark,
        940,
        560,
    );

    win.set_logo_image(light_logo);
    win.set_trial_days_left(1);
    win.set_trial_days_left_text("5 min left · Resets in 2d".into());
    let store_trial_last_light = render_dashboard_rgba(&window_adapter, &win, 940, 560, false);
    assert_non_uniform_and_valid_png(&store_trial_last_light, 940, 560);
    maybe_save_png(
        dump_dir.as_ref(),
        "13_store_trial_last_day_light",
        &store_trial_last_light,
        940,
        560,
    );

    win.set_logo_image(dark_logo);
    win.set_license_state("trial-expired".into());
    win.set_trial_days_left(0);
    let store_expired_dark = render_dashboard_rgba(&window_adapter, &win, 940, 560, true);
    assert_non_uniform_and_valid_png(&store_expired_dark, 940, 560);
    assert_ne!(
        store_trial_dark, store_expired_dark,
        "trial-expired banner render must differ from active trial footer render"
    );
    maybe_save_png(
        dump_dir.as_ref(),
        "14_store_trial_ended_banner_dark",
        &store_expired_dark,
        940,
        560,
    );

    // 6b. Fixed-window (940x560) UI Zoom matrix (100%, 125%, 150%, 175%, 200%) proving UI scales
    // cleanly inside the user's existing window box without resizing the window frame.
    win.set_store_build(false);
    win.set_onboarding_active(false);
    win.set_active_tab("general".into());
    win.set_mic_index(1);
    win.set_logo_image(wordmark_image(true));
    for (tag, ui_scale) in [
        ("100", 1.0_f64),
        ("125", 1.25_f64),
        ("150", 1.5_f64),
        ("175", 1.75_f64),
        ("200", 2.0_f64),
    ] {
        let (wu, hu) = (940u32, 560u32);
        win.global::<Theme>().set_scale(ui_zoom_factor(ui_scale));
        win.set_settings_open(false);
        let frame = render_dashboard_rgba(&window_adapter, &win, wu, hu, true);
        assert_non_uniform_and_valid_png(&frame, wu, hu);
        maybe_save_png(
            dump_dir.as_ref(),
            &format!("15_zoom_{tag}_general_dark_{wu}x{hu}"),
            &frame,
            wu,
            hu,
        );
        if tag == "150" || tag == "200" {
            win.set_active_tab("models".into());
            let tab_frame = render_dashboard_rgba(&window_adapter, &win, wu, hu, true);
            assert_non_uniform_and_valid_png(&tab_frame, wu, hu);
            maybe_save_png(
                dump_dir.as_ref(),
                &format!("17_zoom_{tag}_language_dark_{wu}x{hu}"),
                &tab_frame,
                wu,
                hu,
            );
            win.set_active_tab("general".into());
        }
        if tag == "175" || tag == "200" {
            win.set_settings_open(true);
            win.set_settings_section("overlay".into());
            win.set_overlay_has_custom_preset(true);
            win.set_overlay_active_preset("glass".into());
            win.set_overlay_preset_status("Applied Glass".into());
            let overlay_frame = render_dashboard_rgba(&window_adapter, &win, wu, hu, true);
            assert_non_uniform_and_valid_png(&overlay_frame, wu, hu);
            maybe_save_png(
                dump_dir.as_ref(),
                &format!("16_zoom_{tag}_settings_overlay_dark_{wu}x{hu}"),
                &overlay_frame,
                wu,
                hu,
            );
            win.set_settings_open(false);
        }
    }
    let _ = ui_window_size_for_scale(1.25);
    win.global::<Theme>().set_scale(1.0);

    // 7. Real high-resolution iridescent floating pills straight from `eqho_core::pillfx`
    //    (used in Microsoft Store listing slides & Poster Art so the real shader is showcased).
    let pill_w = 720u32;
    let pill_h = 132u32;
    for (name, light_mix) in [("pill_dark_real", 0.0_f32), ("pill_light_real", 1.0_f32)] {
        let premul = eqho_core::pillfx::render_premul_bgra(
            pill_w,
            pill_h,
            2.35,
            0.72,
            light_mix,
            1.0,
            Some((0.76, 0.56, 2.15)),
        );
        let mut rgba = Vec::with_capacity(premul.len());
        for px in premul.chunks_exact(4) {
            let (b, g, r, a) = (px[0], px[1], px[2], px[3]);
            if a == 0 {
                rgba.extend_from_slice(&[0, 0, 0, 0]);
            } else if a == 255 {
                rgba.extend_from_slice(&[r, g, b, 255]);
            } else {
                let af = u16::from(a);
                let un = |c: u8| -> u8 { ((u16::from(c) * 255 + af / 2) / af).min(255) as u8 };
                rgba.extend_from_slice(&[un(r), un(g), un(b), a]);
            }
        }
        assert_non_uniform_and_valid_png(&rgba, pill_w, pill_h);
        maybe_save_png(dump_dir.as_ref(), name, &rgba, pill_w, pill_h);
    }

    // 8. Dedicated Audio tab check + 2x HiDPI Store presentation captures (when EQHO_DUMP_SCREENSHOTS is set).
    let store_entries = vec![
        TranscriptEntry {
            ts: 1_765_780_400.0,
            text: "Action items from today's product review: finalize the 32 offline languages, test the quiet microphones, and ship the new Audio tab.".into(),
            original_text: Some(
                "Action items from today's product review: uh, finalize the the 32 offline languages, test the quiet microphones, and ship the new Audio tab.".into(),
            ),
            lang: "en".into(),
            model: "large-v3".into(),
            duration: 868.0,
            paste_failed: false,
            deleted_at: None,
            audio_path: Some("rec_meeting.wav".into()),
            source_file: Some("team_meeting.m4a".into()),
            voice_note: None,
        },
        TranscriptEntry {
            ts: 1_765_778_200.0,
            text: "Having speech recognition run locally on the laptop makes a huge difference when drafting confidential client notes.".into(),
            original_text: None,
            lang: "en".into(),
            model: "parakeet-tdt-v2".into(),
            duration: 372.0,
            paste_failed: false,
            deleted_at: None,
            audio_path: Some("rec_interview.wav".into()),
            source_file: Some("client_interview.mp3".into()),
            voice_note: None,
        },
        TranscriptEntry {
            ts: 1_765_775_900.0,
            text: "Please send the updated quarterly roadmap before 4 PM and include the offline benchmark summary.".into(),
            original_text: Some(
                "Please send the updated quarterly roadmap before 3 PM, no, 4 PM and um include the offline benchmark summary.".into(),
            ),
            lang: "en".into(),
            model: "large-v3-turbo-q5".into(),
            duration: 6.4,
            paste_failed: false,
            deleted_at: None,
            audio_path: None,
            source_file: None,
            voice_note: None,
        },
    ];
    win.set_transcribe_language_options(ModelRc::new(VecModel::from(vec![
        "Auto-detect".into(),
        "English".into(),
        "Spanish".into(),
    ])));
    win.set_transcribe_language_index(1);
    win.set_transcribe_model_options(ModelRc::new(VecModel::from(vec![
        "Light".into(),
        "High quality".into(),
    ])));
    win.set_transcribe_model_index(1);
    win.set_transcribe_language_hint("".into());
    win.set_transcribe_rows(ModelRc::new(VecModel::from(build_transcribe_rows(
        &store_entries,
        "",
        false,
    ))));
    // Open side-by-side Compare on the cleaned-up Audio transcript so we visually verify both texts + changes strip
    win.set_compare_ts_key("1765780400.000000".into());
    let mut store_settings = settings.clone();
    store_settings.export_targets = vec![
        ExportTarget {
            id: "fmt-md".into(),
            name: "Markdown".into(),
            format: "md".into(),
            app_path: String::new(),
        },
        ExportTarget {
            id: "fmt-txt".into(),
            name: "Text".into(),
            format: "txt".into(),
            app_path: String::new(),
        },
        ExportTarget {
            id: "fmt-email".into(),
            name: "Email".into(),
            format: "email".into(),
            app_path: String::new(),
        },
        ExportTarget {
            id: "fmt-chatgpt".into(),
            name: "ChatGPT".into(),
            format: "chatgpt".into(),
            app_path: String::new(),
        },
    ];
    sync_export_targets_with_icons(&win, &store_settings, None, |_| None);
    let shown: Vec<_> = win.get_export_targets().iter().map(|t| t.short_label).collect();
    assert_eq!(shown, [".md", ".txt", "Email", "ChatGPT"]);
    win.set_active_tab("transcribe".into());
    win.set_logo_image(wordmark_image(true));
    let audio_dark = render_dashboard_rgba(&window_adapter, &win, 940, 620, true);
    assert_non_uniform_and_valid_png(&audio_dark, 940, 620);
    maybe_save_png(dump_dir.as_ref(), "06_audio_dark_940x620", &audio_dark, 940, 620);

    win.set_logo_image(wordmark_image(false));
    let audio_light = render_dashboard_rgba(&window_adapter, &win, 940, 620, false);
    assert_non_uniform_and_valid_png(&audio_light, 940, 620);
    maybe_save_png(dump_dir.as_ref(), "06b_audio_light_940x620", &audio_light, 940, 620);

    // While a file is dragged over the window, and with more files in line.
    win.set_file_drag_active(true);
    let drag_light = render_dashboard_rgba(&window_adapter, &win, 940, 620, false);
    maybe_save_png(dump_dir.as_ref(), "06c_audio_drag_light_940x620", &drag_light, 940, 620);
    assert_ne!(audio_light, drag_light);
    win.set_file_drag_active(false);
    win.set_transcribing_file(true);
    win.set_files_waiting(2);
    win.set_transcribe_status("meeting.m4a · Transcribing audio…".into());
    let line_light = render_dashboard_rgba(&window_adapter, &win, 940, 620, false);
    maybe_save_png(dump_dir.as_ref(), "06d_audio_line_light_940x620", &line_light, 940, 620);
    assert_ne!(audio_light, line_light);
    // A long recording shows how far it is, and can be stopped.
    win.set_transcribe_progress(0.42);
    win.set_can_stop_file(true);
    win.set_transcribe_status(
        "meeting.m4a · Transcribing 29:20 / 1:10:00 · about 6 min left".into(),
    );
    let long_light = render_dashboard_rgba(&window_adapter, &win, 940, 620, false);
    maybe_save_png(dump_dir.as_ref(), "06e_audio_long_light_940x620", &long_light, 940, 620);
    assert_ne!(line_light, long_light);
    win.set_transcribe_progress(-1.0);
    win.set_can_stop_file(false);
    // The Microsoft Store version: the window about Eqho Unlimited.
    let store_build = win.get_store_build();
    win.set_store_build(true);
    win.set_buy_label("Unlock Unlimited ($9.99)".into());
    win.set_transcribing_file(false);
    win.set_files_waiting(0);
    win.set_transcribe_status("".into());
    let before = render_dashboard_rgba(&window_adapter, &win, 940, 620, false);
    let file = "\"lecture.m4a\" is longer than your 60 free minutes.";
    for dark in [false, true] {
        let mut seen = vec![before.clone()];
        for (name, dialog, body, since) in [
            ("offer", "offer", "", 0.0),
            ("file", "file", file, 0.0),
            ("waiting", "offer", "", 0.0),
            ("on_the_way", "unlocked", "", 0.6),
            ("unlocked", "unlocked", "", 1.15),
        ] {
            let look = DotLook { scale: 1.0, dark, moves: true, opens: true };
            let mut sign = UnlimitedSign::new(1200);
            let start = std::time::Instant::now();
            let mut frame = sign.frame(start, look, false);
            let mut at = 0;
            while dialog == "unlocked" && frame.since_s < since {
                at += 48;
                frame = sign.frame(start + std::time::Duration::from_millis(at), look, true);
            }
            win.set_unlimited_hero(slint::Image::from_rgba8_premultiplied(frame.picture));
            win.set_unlimited_since(frame.since_s);
            win.set_unlimited_body(body.into());
            win.set_unlimited_buying(name == "waiting");
            win.set_unlimited_dialog(dialog.into());
            let picture = render_dashboard_rgba(&window_adapter, &win, 940, 620, dark);
            let theme = if dark { "dark" } else { "light" };
            maybe_save_png(dump_dir.as_ref(), &format!("06g_unlimited_{name}_{theme}"), &picture, 940, 620);
            assert!(!seen.contains(&picture), "{name} looks like another one");
            seen.push(picture);
        }
    }
    win.set_unlimited_dialog("".into());
    win.set_unlimited_body("".into());
    assert!(before == render_dashboard_rgba(&window_adapter, &win, 940, 620, false), "it closes");
    win.set_store_build(store_build);
    win.set_transcribing_file(false);
    win.set_files_waiting(0);
    win.set_transcribe_status("".into());

    if dump_dir.is_some() {
        window_adapter.dispatch_event(slint::platform::WindowEvent::ScaleFactorChanged {
            scale_factor: 2.0,
        });
        win.set_logo_image(wordmark_image(true));
        win.set_tour_active(false);
        win.set_settings_open(false);
        win.set_recovery_text("".into());
        win.set_showing_trash(false);
        win.set_expanded_original_ts("".into());
        win.set_compare_ts_key("".into());
        win.global::<HoverTooltip>().set_visible(false);

        // 2x HiDPI Audio tab
        win.set_active_tab("transcribe".into());
        let audio_2x = render_dashboard_rgba(&window_adapter, &win, 1880, 1120, true);
        maybe_save_png(dump_dir.as_ref(), "store_audio_dark_2x", &audio_2x, 1880, 1120);

        // 2x HiDPI Clean Language tab (English, Light + High quality cards, clean grouped Downloaded list)
        let store_lang = resolve_speech_language_tab(&SpeechLanguageTabInput {
            language_code: "en",
            language_scripts: &no_scripts,
            stored_quality: "high",
            active_model_key: "parakeet-tdt-v2",
            cached_keys: &["parakeet-110m-en", "parakeet-tdt-v2"],
            downloading_key: None,
            loading_key: None,
            download_progress: 0.0,
            download_detail: "",
            error_key: None,
            ready_key: None,
            free_storage_bytes: Some(50 * 1024 * 1024 * 1024),
            specs: gpu_specs,
            engine_backend: "auto",
            owned_cards: &["en|light".to_owned(), "en|high".to_owned()],
            recent_languages: &[],
            dismissed_notice_key: None,
        });
        win.set_lang_own_name(store_lang.own_name.into());
        win.set_lang_english_name(store_lang.english_name.into());
        win.set_language_script_options(ModelRc::new(VecModel::from(store_lang.script_options)));
        win.set_general_quality_summary(store_lang.general_summary_quality.into());
        win.set_speech_quality_cards(ModelRc::new(VecModel::from(store_lang.cards)));
        win.set_speech_notice(store_lang.notice);
        win.set_downloaded_speech_items(ModelRc::new(VecModel::from(store_lang.downloaded)));
        win.set_model_category_index(0);
        win.set_active_tab("models".into());
        let models_2x = render_dashboard_rgba(&window_adapter, &win, 1880, 1120, true);
        maybe_save_png(dump_dir.as_ref(), "store_models_dark_2x", &models_2x, 1880, 1120);

        // 2x HiDPI Clean History tab (with Cleaned up | Original toggle & clean export cluster)
        win.set_history_rows(ModelRc::new(VecModel::from(build_history_rows(
            &store_entries,
        ))));
        win.set_active_tab("history".into());
        let history_2x = render_dashboard_rgba(&window_adapter, &win, 1880, 1120, true);
        maybe_save_png(dump_dir.as_ref(), "store_history_dark_2x", &history_2x, 1880, 1120);

        // 2x HiDPI Clean General tab
        win.set_active_tab("general".into());
        let general_2x = render_dashboard_rgba(&window_adapter, &win, 1880, 1120, true);
        maybe_save_png(dump_dir.as_ref(), "store_general_dark_2x", &general_2x, 1880, 1120);

        // The pictures of the website and the README, in both themes (tools/site_pictures.py).
        let entry = |ts: f64, text: &str, original: Option<&str>, lang: &str, model: &str, source: Option<&str>| {
            TranscriptEntry {
                ts,
                text: text.into(),
                original_text: original.map(Into::into),
                lang: lang.into(),
                model: model.into(),
                duration: 9.0,
                paste_failed: false,
                deleted_at: None,
                audio_path: None,
                source_file: source.map(Into::into),
                voice_note: None,
            }
        };
        let site_entries = [
            entry(
                1_797_930_600.0,
                "I'm running ten minutes late. Can you order me the soup and keep the table by the window?",
                None,
                "en",
                "parakeet-tdt-v2",
                Some("Ana Horvat \u{b7} WhatsApp \u{b7} Chrome"),
            ),
            entry(
                1_797_926_100.0,
                "Let's move the design review to Friday and ask the support team to join.",
                Some("Um, let's move the the design review to Thursday, no, Friday and ask the support team to join."),
                "en",
                "parakeet-tdt-v2",
                None,
            ),
            entry(
                1_797_919_800.0,
                "Danke f\u{fc}r das schnelle Feedback, ich schicke dir die \u{fc}berarbeitete Version heute Abend.",
                None,
                "de",
                "parakeet-tdt-v3",
                None,
            ),
            entry(
                1_797_843_000.0,
                "The biggest change for us was the first hour of the day. We talk through the plan once, and the notes are already there when we sit down.",
                None,
                "en",
                "parakeet-tdt-v2",
                Some("interview.m4a"),
            ),
        ];
        win.set_history_rows(ModelRc::new(VecModel::from(build_history_rows(&site_entries))));
        win.set_transcribe_rows(ModelRc::new(VecModel::from(build_transcribe_rows(&site_entries, "", false))));
        store_settings.export_targets.truncate(2);
        sync_export_targets_with_icons(&win, &store_settings, None, |_| None);
        let counts = |dictations, dictated_words, dictated_secs, files, file_words, file_secs| {
            eqho_core::activity::ActivityCounts { dictations, dictated_words, dictated_secs, files, file_words, file_secs }
        };
        eqho_ui::sync_activity_to_window(
            &win,
            &eqho_core::activity::ActivitySummary {
                days: [1_842, 1_376, 2_158, 947, 2_413, 614, 1_987]
                    .into_iter()
                    .zip(20..)
                    .map(|(words, day)| (jiff::civil::date(2026, 12, day), counts(30, words, 600.0, 0, 0, 0.0)))
                    .collect(),
                week: counts(187, 8_214, 3_620.0, 7, 3_123, 1_274.0),
                total: counts(2_463, 104_382, 46_870.0, 58, 36_417, 14_950.0),
            },
        );
        for dark in [true, false] {
            win.set_logo_image(wordmark_image(dark));
            for (tab, name) in [
                ("general", "dictation"),
                ("models", "language"),
                ("transcribe", "audio"),
                ("history", "history"),
            ] {
                win.set_active_tab(tab.into());
                let picture = render_dashboard_rgba(&window_adapter, &win, 1880, 1200, dark);
                let theme = if dark { "dark" } else { "light" };
                maybe_save_png(dump_dir.as_ref(), &format!("site_{name}_{theme}"), &picture, 1880, 1200);
            }
        }

        // The screens for the Microsoft Store pictures: 3x and a little narrower, so that the text stays
        // readable on a small preview.
        window_adapter.dispatch_event(slint::platform::WindowEvent::ScaleFactorChanged { scale_factor: 3.0 });
        let store_rows = [
            entry(
                1_797_930_600.0,
                "Yes, the numbers are in. We are ahead of plan, so let's book the bigger room for January.",
                None,
                "en",
                "parakeet-tdt-v2",
                Some("team-call.m4a"),
            ),
            site_entries[1].clone(),
            site_entries[2].clone(),
            site_entries[3].clone(),
        ];
        win.set_history_rows(ModelRc::new(VecModel::from(build_history_rows(&store_rows))));
        win.set_transcribe_rows(ModelRc::new(VecModel::from(build_transcribe_rows(&store_rows, "", false))));
        for dark in [true, false] {
            win.set_logo_image(wordmark_image(dark));
            for tab in ["general", "models", "transcribe", "history"] {
                win.set_active_tab(tab.into());
                let picture = render_dashboard_rgba(&window_adapter, &win, 2640, 1650, dark);
                let theme = if dark { "dark" } else { "light" };
                maybe_save_png(dump_dir.as_ref(), &format!("store3_{tab}_{theme}"), &picture, 2640, 1650);
            }
        }
        win.set_history_query("friday".into());
        let found = eqho_ui::filter_history_entries(&store_rows, "friday", 0, 1_797_940_000.0);
        assert_eq!(found.len(), 1);
        win.set_history_rows(ModelRc::new(VecModel::from(build_history_rows(&found))));
        let picture = render_dashboard_rgba(&window_adapter, &win, 2640, 1650, false);
        maybe_save_png(dump_dir.as_ref(), "store3_search_light", &picture, 2640, 1650);
        win.set_history_query("".into());

        window_adapter.dispatch_event(slint::platform::WindowEvent::ScaleFactorChanged {
            scale_factor: 1.0,
        });
    }
}

#[test]
fn onboarding_pages_render_in_both_themes_and_sizes() {
    let dump_dir = std::env::var_os("EQHO_DUMP_SCREENSHOTS").map(PathBuf::from);
    let window_adapter = MinimalSoftwareWindow::new(RepaintBufferType::NewBuffer);
    slint::platform::set_platform(Box::new(HeadlessSoftwarePlatform {
        window: window_adapter.clone(),
    }))
    .unwrap();
    let win = DashboardWindow::new().unwrap();
    let settings = Settings::default();
    apply_settings_to_window(&win, &settings, HardwareClass::Gpu, true);
    win.show().unwrap();
    win.set_onboarding_active(true);
    win.set_telemetry_available(true);
    win.set_logo_image(wordmark_image(true));

    let shot = |name: &str, width: u32, height: u32, dark: bool| {
        // First frame starts the 180 ms transitions, the second one shows where they end.
        let _ = render_dashboard_rgba(&window_adapter, &win, width, height, dark);
        std::thread::sleep(std::time::Duration::from_millis(200));
        slint::platform::update_timers_and_animations();
        let rgba = render_dashboard_rgba(&window_adapter, &win, width, height, dark);
        assert_non_uniform_and_valid_png(&rgba, width, height);
        maybe_save_png(dump_dir.as_ref(), name, &rgba, width, height);
    };

    win.set_onboarding_pill_frames(ModelRc::new(VecModel::from(
        onboarding_pill_frames(0.0)
            .into_iter()
            .map(slint::Image::from_rgba8_premultiplied)
            .collect::<Vec<_>>(),
    )));
    for (scene, still_ms, name) in [
        (0, 1_000.0, "ob0_dictate_1_press_dark"),
        (0, ONBOARDING_DEMO_STILL_MS, "ob0_dictate_2_speak_dark"),
        (0, 7_000.0, "ob0_dictate_3_done_dark"),
        (1, 2_000.0, "ob0_audio_1_running_dark"),
        (1, 6_000.0, "ob0_audio_2_done_dark"),
        (2, 1_800.0, "ob0_clean_1_said_dark"),
        (2, 6_000.0, "ob0_clean_2_fixed_dark"),
    ] {
        win.set_onboarding_demo_scene(scene);
        win.set_onboarding_demo_still_ms(still_ms);
        shot(name, 940, 600, true);
    }
    win.set_onboarding_demo_scene(0);
    win.set_onboarding_demo_still_ms(ONBOARDING_DEMO_STILL_MS);
    shot("ob0_how_light", 940, 600, false);
    shot("ob0_how_small_window_dark", 600, 420, true);

    win.set_onboarding_step(1);
    win.set_onboarding_mic_status("2 microphones found".into());
    // A second of speech: the line shows it and the page says that the microphone works. The page
    // must be on screen first, the line only records while it is visible.
    let _ = render_dashboard_rgba(&window_adapter, &win, 940, 600, true);
    for height in [0.0, 0.7, 0.9, 0.4, 0.8, 0.1, 0.0, 0.6, 1.0, 0.7, 0.3, 0.5, 0.9, 0.2, 0.0, 0.8] {
        win.set_onboarding_mic_wave(height);
        std::thread::sleep(std::time::Duration::from_millis(55));
        slint::platform::update_timers_and_animations();
    }
    shot("ob1_mic_dark", 940, 600, true);
    win.set_onboarding_mic_wave(0.0);
    win.set_onboarding_mic_error("Windows is blocking the microphone. Turn on microphone access for desktop apps.".into());
    shot("ob1_mic_blocked_light", 940, 600, false);
    win.set_onboarding_mic_error("".into());

    win.set_onboarding_step(2);
    win.set_language_sheet_rows(ModelRc::new(VecModel::from(build_language_sheet_rows(
        "en",
        &["en".to_owned(), "de".to_owned()],
        "",
    ))));
    shot("ob2_model_dark", 940, 600, true);
    win.set_bg_download_active(true);
    win.set_onboarding_model_downloading(true);
    win.set_bg_download_progress(0.42);
    win.set_bg_download_pct(42);
    shot("ob2_model_downloading_light", 940, 600, false);

    // Polish has a single model on computers without a graphics card.
    let options = |lang: &str| {
        ModelRc::new(VecModel::from(build_onboarding_model_options_for_specs(
            HardwareSpecs::from_class(HardwareClass::Cpu),
            lang,
            "",
            &[],
        )))
    };
    win.set_onboarding_model_options(options("pl"));
    shot("ob2_model_single_choice_dark", 940, 600, true);
    win.set_onboarding_model_options(options("en"));

    shot("ob2_model_small_window_dark", 600, 420, true);

    win.set_onboarding_step(3);
    shot("ob3_try_downloading_dark", 940, 600, true);
    win.set_bg_download_active(false);
    win.set_onboarding_model_downloading(false);
    win.set_onboarding_model_cached(true);
    shot("ob3_try_ready_dark", 940, 600, true);
    win.set_onboarding_try_text("Thanks, the report looks good. I'll send the final numbers by three.".into());
    shot("ob3_try_done_light", 940, 600, false);

    win.set_onboarding_step(4);
    shot("ob4_stats_dark", 940, 600, true);
    shot("ob4_stats_small_window_light", 600, 420, false);

    win.global::<Theme>().set_scale(ui_zoom_factor(1.5));
    win.set_onboarding_step(0);
    shot("ob0_how_zoom150_dark", 940, 600, true);
    win.set_onboarding_step(2);
    shot("ob2_model_zoom150_dark", 940, 600, true);
}

#[test]
fn interactive_guide_highlights_every_step() {
    let dump_dir = std::env::var_os("EQHO_DUMP_SCREENSHOTS").map(PathBuf::from);
    let window_adapter = MinimalSoftwareWindow::new(RepaintBufferType::NewBuffer);
    slint::platform::set_platform(Box::new(HeadlessSoftwarePlatform {
        window: window_adapter.clone(),
    }))
    .unwrap();
    let win = DashboardWindow::new().unwrap();
    apply_settings_to_window(&win, &Settings::default(), HardwareClass::Gpu, true);
    win.set_onboarding_active(false);
    win.set_logo_image(wordmark_image(true));
    win.show().unwrap();

    let steps: Vec<_> = win.global::<Tour>().get_steps().iter().collect();
    for (width, height) in [(940, 600), (640, 480)] {
        for (index, step) in steps.iter().enumerate() {
            let tag = format!("guide_{width}_{index}_{}", step.target);
            win.set_tour_active(false);
            win.set_tour_step(index as i32);
            if !step.tab.is_empty() {
                win.set_active_tab(step.tab.clone());
            }
            let _ = render_dashboard_rgba(&window_adapter, &win, width, height, true);
            let reported = win.global::<Tour>().get_reported();
            win.set_tour_active(true);
            // The ring reports its place shortly after the first layout, then the tab scrolls.
            for _ in 0..4 {
                let _ = render_dashboard_rgba(&window_adapter, &win, width, height, true);
                std::thread::sleep(std::time::Duration::from_millis(5));
                slint::platform::update_timers_and_animations();
            }
            let tour = win.global::<Tour>();
            assert!(tour.get_reported() > reported, "{tag}: no section shows the ring");
            assert!(tour.get_target_height() > 0.0, "{tag}: the section is empty");
            let rgba = render_dashboard_rgba(&window_adapter, &win, width, height, true);
            assert_non_uniform_and_valid_png(&rgba, width, height);
            maybe_save_png(dump_dir.as_ref(), &tag, &rgba, width, height);
        }
    }
}

/// The dashboard on the Dictation tab stays in place while the cards below it scroll. They must
/// not slide up against it.
#[test]
fn scrolled_cards_keep_their_distance_from_the_dashboard() {
    use eqho_core::activity::{ActivityCounts, ActivitySummary};
    use slint::platform::WindowEvent;

    let dump_dir = std::env::var_os("EQHO_DUMP_SCREENSHOTS").map(PathBuf::from);
    let window_adapter = MinimalSoftwareWindow::new(RepaintBufferType::NewBuffer);
    slint::platform::set_platform(Box::new(HeadlessSoftwarePlatform {
        window: window_adapter.clone(),
    }))
    .unwrap();
    let win = DashboardWindow::new().unwrap();
    apply_settings_to_window(&win, &Settings::default(), HardwareClass::Gpu, true);
    win.set_onboarding_active(false);
    win.set_logo_image(wordmark_image(true));
    win.set_active_tab("general".into());
    let counts = ActivityCounts {
        dictations: 212,
        dictated_words: 9_300,
        dictated_secs: 4_200.0,
        files: 9,
        file_words: 3_100,
        file_secs: 1_300.0,
    };
    let summary = ActivitySummary { days: Vec::new(), week: counts, total: counts };
    eqho_ui::sync_activity_to_window(&win, &summary);
    win.show().unwrap();

    for (width, height, dark) in [(940, 560, true), (1280, 720, false)] {
        let still = render_dashboard_rgba(&window_adapter, &win, width, height, dark);
        // The rows of one color between the dashboard and the cards, without the scrollbar.
        let row = |frame: &[u8], y: u32| {
            let start = (y * width * 4) as usize;
            frame[start..start + ((width - 14) * 4) as usize].to_vec()
        };
        let empty = |y: u32| {
            let r = row(&still, y);
            r.chunks_exact(4).all(|px| px == &r[..4])
        };
        let end = (100..320).rev().find(|&y| empty(y)).unwrap() + 1;
        let start = (100..end).rev().find(|&y| !empty(y)).unwrap() + 1;
        assert!(end - start >= 8, "{width}: gap of {} px", end - start);

        for x in [width / 6, width * 2 / 3] {
            window_adapter.dispatch_event(WindowEvent::PointerScrolled {
                position: slint::LogicalPosition::new(x as f32, height as f32 - 60.0),
                delta_x: 0.0,
                delta_y: -47.0,
            });
        }
        let scrolled = render_dashboard_rgba(&window_adapter, &win, width, height, dark);
        maybe_save_png(dump_dir.as_ref(), &format!("16_scrolled_{width}_still"), &still, width, height);
        maybe_save_png(dump_dir.as_ref(), &format!("16_scrolled_{width}"), &scrolled, width, height);
        assert_ne!(still, scrolled, "{width}: nothing scrolled");
        for y in start..end {
            assert!(row(&still, y) == row(&scrolled, y), "{width}: row {y} of {start}..{end} is covered");
        }
    }
}

/// The model cards of the Language page in every state that has a button at the bottom.
#[test]
fn model_cards_grow_together_for_a_download() {
    let dump_dir = std::env::var_os("EQHO_DUMP_SCREENSHOTS").map(PathBuf::from);
    let window_adapter = MinimalSoftwareWindow::new(RepaintBufferType::NewBuffer);
    slint::platform::set_platform(Box::new(HeadlessSoftwarePlatform {
        window: window_adapter.clone(),
    }))
    .unwrap();
    let win = DashboardWindow::new().unwrap();
    let settings = Settings {
        onboarding_done: true,
        ..Settings::default()
    };
    apply_settings_to_window(&win, &settings, HardwareClass::Gpu, true);
    win.set_active_tab("models".into());
    win.set_tour_active(false);
    win.show().unwrap();

    let small = "parakeet-110m-en";
    let big = quality_options_for_language_and_hardware("en", true)[1].model_key;
    // Name, chosen quality, models that are there, running download, failed download, free GB.
    type Case<'a> = (&'a str, &'a str, &'a [&'a str], Option<&'a str>, Option<&'a str>, u64);
    let cases: [Case; 8] = [
        ("closed", "light", &[small], None, None, 50),
        ("needed", "high", &[small], None, None, 50),
        ("neither", "light", &[], None, None, 50),
        ("running", "high", &[small], Some(big), None, 50),
        ("running_behind", "light", &[small], Some(big), None, 50),
        ("stopped", "high", &[small], None, Some(big), 50),
        ("no_space", "high", &[small], None, None, 0),
        // German on an old computer.
        ("too_slow", "high", &["small-q5"], None, None, 50),
    ];
    let mut closed = Vec::new();
    for (name, quality, cached, downloading, failed, free_gb) in cases {
        let weak = name == "too_slow";
        let state = resolve_speech_language_tab(&SpeechLanguageTabInput {
            language_code: if weak { "de" } else { "en" },
            language_scripts: &BTreeMap::new(),
            stored_quality: quality,
            active_model_key: if weak { "small-q5" } else { small },
            cached_keys: cached,
            downloading_key: downloading,
            loading_key: None,
            download_progress: if downloading.is_some() { 0.42 } else { 0.0 },
            download_detail: "Downloading 42% · 614 MB / 1.5 GB · 14.2 MB/s",
            error_key: failed,
            ready_key: None,
            free_storage_bytes: Some(free_gb << 30),
            specs: if weak {
                HardwareSpecs {
                    cpu_threads: 2,
                    cpu_fast_simd: false,
                    ..HardwareSpecs::from_class(HardwareClass::Cpu)
                }
            } else {
                HardwareSpecs::from_class(HardwareClass::Gpu)
            },
            engine_backend: "auto",
            owned_cards: &[],
            recent_languages: &[],
            dismissed_notice_key: None,
        });
        if weak {
            assert_eq!(state.cards[1].foot_text.as_str(), "Download anyway");
            assert!(state.notice.visible && state.notice.action_label.is_empty());
        }
        win.set_lang_own_name(state.own_name.into());
        win.set_speech_quality_cards(ModelRc::new(VecModel::from(state.cards)));
        win.set_speech_notice(state.notice);
        for (w, h) in [(1180, 480), (700, 480)] {
            for dark in [false, true] {
                let px = render_dashboard_rgba(&window_adapter, &win, w, h, dark);
                assert_non_uniform_and_valid_png(&px, w, h);
                let theme = if dark { "dark" } else { "light" };
                maybe_save_png(dump_dir.as_ref(), &format!("cards_{name}_{theme}_{w}"), &px, w, h);
                if name == "closed" {
                    closed.push(px);
                } else {
                    let i = usize::from(w == 700) * 2 + usize::from(dark);
                    assert_ne!(closed[i], px, "{name} must look different from closed cards");
                }
            }
        }
    }
}

/// While a download runs the cards stay the same elements, so nothing jumps under the pointer.
#[test]
fn a_running_download_changes_the_cards_in_place() {
    let window_adapter = MinimalSoftwareWindow::new(RepaintBufferType::NewBuffer);
    slint::platform::set_platform(Box::new(HeadlessSoftwarePlatform {
        window: window_adapter,
    }))
    .unwrap();
    let win = DashboardWindow::new().unwrap();
    let cards = |code: &str, active: &str, progress: f32| {
        resolve_speech_language_tab(&SpeechLanguageTabInput {
            language_code: code,
            language_scripts: &BTreeMap::new(),
            stored_quality: "high",
            active_model_key: active,
            cached_keys: &[active],
            downloading_key: Some(quality_options_for_language_and_hardware("en", true)[1].model_key),
            loading_key: None,
            download_progress: progress,
            download_detail: "",
            error_key: None,
            ready_key: None,
            free_storage_bytes: None,
            specs: HardwareSpecs::from_class(HardwareClass::Gpu),
            engine_backend: "auto",
            owned_cards: &[],
            recent_languages: &[],
            dismissed_notice_key: None,
        })
        .cards
    };
    show_speech_quality_cards(&win, cards("en", "parakeet-110m-en", 0.1));
    let first = win.get_speech_quality_cards();
    show_speech_quality_cards(&win, cards("en", "parakeet-110m-en", 0.6));
    assert!(first == win.get_speech_quality_cards(), "the same list is kept");
    assert_eq!(first.row_data(1).unwrap().foot_text.as_str(), "Downloading 60%");

    // Another language has other models, so it gets a new list.
    show_speech_quality_cards(&win, cards("de", "small-q5", 0.6));
    assert!(first != win.get_speech_quality_cards());
}

/// Moving the pointer over a tab draws only that tab again. Its neighbor has to stay whole.
#[test]
fn hovering_a_tab_leaves_the_others_untouched() {
    let window_adapter = MinimalSoftwareWindow::new(RepaintBufferType::ReusedBuffer);
    slint::platform::set_platform(Box::new(HeadlessSoftwarePlatform {
        window: window_adapter.clone(),
    }))
    .unwrap();
    let win = DashboardWindow::new().unwrap();
    apply_settings_to_window(&win, &Settings::default(), HardwareClass::Gpu, true);
    win.set_onboarding_active(false);
    win.global::<Theme>().set_dark(true);
    win.show().unwrap();

    let height = 90_u32;
    // Returns how wide the part is that was drawn again.
    let draw = |buffer: &mut Vec<PremultipliedRgbaColor>, width: u32, kind: RepaintBufferType| {
        let mut drawn = 0;
        window_adapter.request_redraw();
        window_adapter.draw_if_needed(|renderer| {
            // Changing the kind also forgets what is on the screen, so the next picture is whole.
            renderer.set_repaint_buffer_type(kind);
            drawn = renderer.render(buffer, width as usize).bounding_box_size().width;
        });
        drawn
    };
    let point_at = |x: f32, y: f32| {
        let position = slint::LogicalPosition::new(x, y);
        win.window().dispatch_event(slint::platform::WindowEvent::PointerMoved { position });
    };
    let colors = |b: &[PremultipliedRgbaColor]| -> Vec<_> {
        b.iter().map(|p| (p.red, p.green, p.blue)).collect()
    };
    let (mut hovered, mut problems) = (0, Vec::new());
    for scale_factor in [1.0, 1.25] {
        win.window()
            .dispatch_event(slint::platform::WindowEvent::ScaleFactorChanged { scale_factor });
        for width in [940_u32, 941, 1180] {
            window_adapter.set_size(PhysicalSize::new(width, height));
            let blank = vec![PremultipliedRgbaColor::default(); (width * height) as usize];
            let middle = width as f32 / scale_factor / 2.0;
            for zoom in [0.88, 1.0, 1.12, 1.24, 1.38] {
                win.global::<Theme>().set_scale(zoom);
                let places: Vec<f32> = (-3..=3).map(|i| middle + i as f32 * 42.0).collect();
                for tab in ["general", "models", "transcribe", "history"] {
                    win.set_active_tab(tab.into());
                    let mut right = Vec::new();
                    for &x in &places {
                        point_at(x, 26.0);
                        let mut fresh = blank.clone();
                        draw(&mut fresh, width, RepaintBufferType::NewBuffer);
                        right.push(colors(&fresh));
                    }
                    // Now as the app does it: one whole picture, then only what changes.
                    let mut buffer = blank.clone();
                    point_at(2.0, 70.0);
                    draw(&mut buffer, width, RepaintBufferType::ReusedBuffer);
                    for (&x, right) in places.iter().zip(&right) {
                        point_at(x, 26.0);
                        let drawn = draw(&mut buffer, width, RepaintBufferType::ReusedBuffer);
                        assert!(drawn < width / 2, "not a partial picture: {drawn} of {width}");
                        hovered += u32::from(drawn > 0);
                        let now = colors(&buffer);
                        if let Some(i) = (0..now.len()).find(|&i| now[i] != right[i]) {
                            problems.push(format!(
                                "{tab}, zoom {zoom}, {width} wide at {scale_factor}, pointer at {x}: \
                                 pixel {},{} is {:?}, not {:?}",
                                i as u32 % width,
                                i as u32 / width,
                                now[i],
                                right[i]
                            ));
                        }
                    }
                }
            }
        }
    }
    assert!(hovered > 100, "the pointer never reached the tabs");
    assert!(problems.is_empty(), "{} problems:\n{}", problems.len(), problems.join("\n"));
}

/// For buyers the "ready" dot is alive and melts into the infinity sign. It must not touch the
/// tabs beside it, and it must not draw anything while nobody can see it.
#[test]
fn the_dot_of_eqho_unlimited_is_alive_and_rests_when_nobody_looks() {
    let dump_dir = std::env::var_os("EQHO_DUMP_SCREENSHOTS").map(PathBuf::from);
    let window_adapter = MinimalSoftwareWindow::new(RepaintBufferType::NewBuffer);
    slint::platform::set_platform(Box::new(HeadlessSoftwarePlatform {
        window: window_adapter.clone(),
    }))
    .unwrap();
    let win = DashboardWindow::new().unwrap();
    let settings = Settings { onboarding_done: true, ..Settings::default() };
    apply_settings_to_window(&win, &settings, HardwareClass::Gpu, true);
    win.show().unwrap();

    let start = Instant::now();
    let (at_ms, calls) = (Rc::new(Cell::new(0_u64)), Rc::new(Cell::new(0_u32)));
    let dot = Rc::new(RefCell::new(UnlimitedDot::new(4_711)));
    {
        let (weak, at_ms, calls, dot) = (win.as_weak(), at_ms.clone(), calls.clone(), dot.clone());
        win.on_draw_unlimited_dot(move |with_sign| {
            let win = weak.unwrap();
            let theme = win.global::<Theme>();
            let look = DotLook {
                scale: theme.get_scale() * win.window().scale_factor(),
                dark: theme.get_dark(),
                moves: true,
                opens: win.get_unlimited_sign_fits(),
            };
            let now = start + Duration::from_millis(at_ms.get());
            let frame = dot.borrow_mut().frame(now, look, with_sign);
            calls.set(calls.get() + 1);
            if let Some(picture) = frame.dot {
                win.set_unlimited_picture(slint::Image::from_rgba8_premultiplied(picture));
            }
            if let Some(picture) = frame.sign {
                win.set_unlimited_sign(slint::Image::from_rgba8_premultiplied(picture));
            }
            win.set_unlimited_dot_at_rest(frame.at_rest);
            frame.pause.as_millis() as i64
        });
    }
    let picture = |width: u32, dark: bool| render_dashboard_rgba(&window_adapter, &win, width, 560, dark);
    let wait = |ms: u64| {
        std::thread::sleep(Duration::from_millis(ms));
        slint::platform::update_timers_and_animations();
    };

    // Everyone else keeps the plain dot, and nothing is drawn for them.
    for (store, license) in [(false, "unknown"), (true, "trial"), (true, "trial-expired")] {
        win.set_store_build(store);
        win.set_license_state(license.into());
        picture(940, true);
        wait(40);
        wait(40);
        assert_eq!(calls.get(), 0, "{license}");
    }

    win.set_store_build(true);
    win.set_license_state("full".into());
    let plain = picture(940, true);
    wait(40);
    wait(120);
    assert!(calls.get() > 0, "the window asks for the first picture by itself");
    assert_ne!(picture(940, true), plain, "the dot is alive");

    // Behind other windows, behind Settings, and while Eqho works, nothing is drawn.
    let rests = |why: &str| {
        picture(940, true);
        wait(40);
        let before = calls.get();
        wait(120);
        wait(120);
        assert_eq!(calls.get(), before, "{why}");
    };
    win.set_window_in_front(false);
    rests("another window is in front");
    win.set_window_in_front(true);
    win.set_settings_open(true);
    rests("Settings cover the dot");
    win.set_settings_open(false);
    let ready = win.get_header_status();
    let mut working = ready.clone();
    working.kind = "working".into();
    win.set_header_status(working);
    rests("Eqho is working");
    win.set_header_status(ready);
    win.set_window_in_front(false);

    // The open sign ends before the tabs, or there is no room and it stays a dot.
    for (width, zoom, scale_factor, dark, fits) in [
        (940, 1.0, 1.0, true, true),
        (940, 1.38, 1.0, false, true),
        (1180, 1.0, 1.25, false, true),
        (600, 1.0, 1.0, true, true),
        (600, 1.38, 1.0, true, false),
    ] {
        win.window()
            .dispatch_event(slint::platform::WindowEvent::ScaleFactorChanged { scale_factor });
        win.global::<Theme>().set_scale(zoom);
        picture(width, dark);
        slint::platform::update_timers_and_animations();
        *dot.borrow_mut() = UnlimitedDot::new(4_711);
        for ms in (0..=2_400_u64).step_by(100) {
            at_ms.set(ms);
            win.invoke_draw_unlimited_dot(false);
            if ![0, 1_600, 2_400].contains(&ms) {
                continue;
            }
            let name = format!("unlimited_{width}_{zoom}_{scale_factor}_{ms:04}");
            assert_eq!(win.get_unlimited_sign_fits(), fits, "{name}");
            let open = picture(width, dark);
            maybe_save_png(dump_dir.as_ref(), &name, &open, width, 560);
            win.set_license_state("trial".into());
            let without = picture(width, dark);
            win.set_license_state("full".into());
            let right = (0..open.len() / 4)
                .filter(|i| open[i * 4..i * 4 + 4] != without[i * 4..i * 4 + 4])
                .map(|i| i % width as usize)
                .max()
                .unwrap() as f32
                / (zoom * scale_factor);
            let end = match (fits, ms) {
                (true, 2_400) => 106.0..114.0,
                (true, 1_600) => 100.0..114.0,
                _ => 90.0..101.0,
            };
            assert!(end.contains(&right), "{name}: reaches {right}");
        }
    }
    win.window().dispatch_event(slint::platform::WindowEvent::ScaleFactorChanged { scale_factor: 1.5 });
    win.global::<Theme>().set_scale(1.0);
    for dark in [true, false] {
        win.global::<Theme>().set_dark(dark);
        win.set_status_popup_open(true);
        win.invoke_draw_unlimited_dot(true);
        let name = format!("unlimited_popup_{}", if dark { "dark" } else { "light" });
        maybe_save_png(dump_dir.as_ref(), &name, &picture(1410, dark), 1410, 560);
    }
}

/// Three hours of talking are about 27,000 words. On a screen at 200% they are taller than the
/// numbers of some renderers go.
#[test]
fn a_very_long_transcript_is_drawn_to_its_end() {
    use slint::platform::WindowEvent;

    let dump_dir = std::env::var_os("EQHO_DUMP_SCREENSHOTS").map(PathBuf::from);
    let window_adapter = MinimalSoftwareWindow::new(RepaintBufferType::NewBuffer);
    slint::platform::set_platform(Box::new(HeadlessSoftwarePlatform {
        window: window_adapter.clone(),
    }))
    .unwrap();
    let win = DashboardWindow::new().unwrap();
    apply_settings_to_window(&win, &Settings::default(), HardwareClass::Gpu, true);
    win.set_onboarding_active(false);
    win.set_active_tab("transcribe".into());
    let entry = TranscriptEntry {
        ts: 1_797_900_000.0,
        text: "We talk through the plan once and the notes are already there. ".repeat(27_000 / 12),
        duration: 10_800.0,
        model: "parakeet-tdt-v2".into(),
        lang: "en".into(),
        paste_failed: false,
        deleted_at: None,
        original_text: None,
        audio_path: None,
        source_file: Some("lecture.m4a".into()),
        voice_note: None,
    };
    win.set_transcribe_rows(ModelRc::new(VecModel::from(build_history_rows(&[entry]))));
    win.show().unwrap();
    window_adapter.dispatch_event(WindowEvent::ScaleFactorChanged { scale_factor: 2.0 });
    render_dashboard_rgba(&window_adapter, &win, 1880, 1240, false);
    window_adapter.dispatch_event(WindowEvent::PointerScrolled {
        position: slint::LogicalPosition::new(470.0, 480.0),
        delta_x: 0.0,
        delta_y: -1.0e6,
    });
    let end = render_dashboard_rgba(&window_adapter, &win, 1880, 1240, false);
    maybe_save_png(dump_dir.as_ref(), "06f_audio_long_text_end_1880x1240", &end, 1880, 1240);
    // The last lines of the text, just above the lower edge of the window.
    let dark = end[1880 * 4 * 900..].chunks_exact(4).filter(|px| px[0] < 90).count();
    assert!(dark > 5_000, "{dark} dark pixels");
}
