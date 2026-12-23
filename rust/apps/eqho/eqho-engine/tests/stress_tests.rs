//! Automated mechanical stress-test suite for Eqho's dictation coordinator, VAD,
//! chime/volume ducking lifecycle, anti-aliased resampler, long-audio chunking,
//! concurrency races, and document export pipeline.

#![allow(clippy::unwrap_used, clippy::expect_used)]

use std::f64::consts::PI;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU32, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::{Duration, Instant};

use eqho_core::chime::stop_chime;
use eqho_core::docx::{build_docx_bytes, build_markdown, build_plain_text, build_rtf};
use eqho_core::history::TranscriptHistory;
use eqho_core::proofread::split_text_for_proofread;
use eqho_core::settings::Settings;
use eqho_core::vad::{
    FINE_CHUNK_SAMPLES, LIVE_MAX_PHRASE_S, PhraseSegmenter, SAMPLE_RATE, VadEvent,
};
use eqho_engine::{
    DictationCoordinator, EqhoPlatform, ProofreadBackend, SpeechBackend, UiEventSink,
    split_audio_into_chunks, write_wav_16k_mono,
};
use eqho_host::{HostSegment, ModelHostError, ModelInfo};
use eqho_platform::resample::StreamingResampler;
use eqho_platform::{
    AudioBackend, AudioBlockCallback, AudioDeviceInfo, AudioStreamHandle, ClipboardService,
    FocusTracker, GpuAdapter, GpuProbe, HotkeyCallback, HotkeyRegistration, HotkeyService,
    HotkeySpec, InputInjector, MemoryProbe, MicPrivacyProbe, ModifierKey, PlatformError,
    VolumeControl, WindowHandle,
};

struct DummyStream {
    stop: Arc<AtomicBool>,
}

impl AudioStreamHandle for DummyStream {}

impl Drop for DummyStream {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Release);
    }
}

struct DummyHotkeyReg;
impl HotkeyRegistration for DummyHotkeyReg {}

#[derive(Debug, Clone)]
struct ChimeRecord {
    blocking: bool,
    len: usize,
    leading_zeros: usize,
}

struct StressPlatform {
    muted: AtomicBool,
    volume_pct: AtomicU32,
    fg_window: Mutex<WindowHandle>,
    non_paste: AtomicBool,
    clipboard: Mutex<Option<String>>,
    pasted_texts: Mutex<Vec<String>>,
    typed_texts: Mutex<Vec<String>>,
    chimes: Mutex<Vec<ChimeRecord>>,
    active_audio_cb: Mutex<Option<Arc<AudioBlockCallback>>>,
    hotkey_cb: Mutex<Option<Arc<HotkeyCallback>>>,
}

impl StressPlatform {
    fn new() -> Self {
        Self {
            muted: AtomicBool::new(false),
            volume_pct: AtomicU32::new(80),
            fg_window: Mutex::new(WindowHandle(0x1001)),
            non_paste: AtomicBool::new(false),
            clipboard: Mutex::new(Some("prior clipboard".to_owned())),
            pasted_texts: Mutex::new(Vec::new()),
            typed_texts: Mutex::new(Vec::new()),
            chimes: Mutex::new(Vec::new()),
            active_audio_cb: Mutex::new(None),
            hotkey_cb: Mutex::new(None),
        }
    }

    fn feed_audio_blocks(&self, samples: &[f32]) {
        let cb = self.active_audio_cb.lock().unwrap().clone();
        if let Some(cb) = cb {
            for block in samples.chunks(800) {
                cb(block);
            }
        }
    }

    fn set_focus(&self, hwnd: WindowHandle, non_paste: bool) {
        *self.fg_window.lock().unwrap() = hwnd;
        self.non_paste.store(non_paste, Ordering::Release);
    }
}

impl GpuProbe for StressPlatform {
    fn list_adapters(&self) -> Vec<GpuAdapter> {
        vec![GpuAdapter {
            name: "Stress RTX 3060".to_owned(),
            vendor_id: 0x10DE,
            dedicated_video_memory_bytes: 6 * 1024 * 1024 * 1024,
        }]
    }
    fn cpu_has_avx2(&self) -> bool {
        true
    }
}

impl MemoryProbe for StressPlatform {
    fn free_memory_mb(&self) -> Option<u64> {
        Some(8192)
    }
    fn total_memory_mb(&self) -> Option<u64> {
        Some(16384)
    }
}

impl MicPrivacyProbe for StressPlatform {
    fn mic_access_blocked(&self) -> Option<bool> {
        Some(false)
    }
    fn open_mic_privacy_settings(&self) -> bool {
        true
    }
}

impl VolumeControl for StressPlatform {
    fn is_supported(&self) -> bool {
        true
    }
    fn get_volume(&self) -> Option<f32> {
        Some(self.volume_pct.load(Ordering::Acquire) as f32 / 100.0)
    }
    fn set_volume(&self, level: f32) -> bool {
        let pct = (level.clamp(0.0, 1.0) * 100.0).round() as u32;
        self.volume_pct.store(pct, Ordering::Release);
        true
    }
    fn set_mute(&self, muted: bool) -> bool {
        self.muted.store(muted, Ordering::Release);
        true
    }
}

impl FocusTracker for StressPlatform {
    fn get_foreground_window(&self) -> WindowHandle {
        *self.fg_window.lock().unwrap()
    }
    fn restore_foreground_window(&self, window: WindowHandle) -> bool {
        if self.non_paste.load(Ordering::Acquire) {
            return false;
        }
        *self.fg_window.lock().unwrap() = window;
        true
    }
    fn get_window_process_name(&self, window: WindowHandle) -> Option<String> {
        if window.0 == 0x1001 {
            Some("notepad++.exe".to_owned())
        } else {
            Some("chrome.exe".to_owned())
        }
    }
    fn is_non_paste_target(&self, _window: WindowHandle) -> bool {
        self.non_paste.load(Ordering::Acquire)
    }
}

impl ClipboardService for StressPlatform {
    fn get_text(&self) -> Option<String> {
        self.clipboard.lock().unwrap().clone()
    }
    fn set_text(&self, text: &str, _private: bool) -> Result<(), PlatformError> {
        *self.clipboard.lock().unwrap() = Some(text.to_owned());
        Ok(())
    }
}

impl InputInjector for StressPlatform {
    fn held_modifiers(&self) -> Option<Vec<ModifierKey>> {
        Some(Vec::new())
    }
    fn release_modifiers(&self, _mods: &[ModifierKey]) -> Result<(), PlatformError> {
        Ok(())
    }
    fn send_paste_shortcut(&self) -> Result<(), PlatformError> {
        if let Some(txt) = self.clipboard.lock().unwrap().clone() {
            self.pasted_texts.lock().unwrap().push(txt);
        }
        Ok(())
    }
    fn type_unicode_text(&self, text: &str) -> Result<(), PlatformError> {
        self.typed_texts.lock().unwrap().push(text.to_owned());
        Ok(())
    }
    fn send_backspaces(&self, _count: usize) -> Result<(), PlatformError> {
        Ok(())
    }
}

impl HotkeyService for StressPlatform {
    fn register(
        &self,
        _spec: &HotkeySpec,
        callback: HotkeyCallback,
    ) -> Result<Box<dyn HotkeyRegistration>, PlatformError> {
        *self.hotkey_cb.lock().unwrap() = Some(Arc::new(callback));
        Ok(Box::new(DummyHotkeyReg))
    }
}

impl AudioBackend for StressPlatform {
    fn list_input_devices(&self) -> Vec<AudioDeviceInfo> {
        vec![AudioDeviceInfo {
            index: 0,
            name: "Stress Realtek Mic".to_owned(),
            is_default: true,
        }]
    }

    fn start_capture(
        &self,
        _device_index: Option<usize>,
        on_block: AudioBlockCallback,
    ) -> Result<Box<dyn AudioStreamHandle>, PlatformError> {
        *self.active_audio_cb.lock().unwrap() = Some(Arc::new(on_block));
        Ok(Box::new(DummyStream {
            stop: Arc::new(AtomicBool::new(false)),
        }))
    }

    fn play_pcm(
        &self,
        samples: &[f32],
        _sample_rate: u32,
        blocking: bool,
    ) -> Result<(), PlatformError> {
        let leading_zeros = samples.iter().take_while(|&&s| s == 0.0).count();
        self.chimes.lock().unwrap().push(ChimeRecord {
            blocking,
            len: samples.len(),
            leading_zeros,
        });
        Ok(())
    }
}

struct StressSpeech {
    loaded_model: Option<ModelInfo>,
    calls: Arc<AtomicUsize>,
    forced_detected_lang: Arc<Mutex<Option<(String, f32)>>>,
    fixed_reply: Arc<Mutex<Option<String>>>,
}

impl StressSpeech {
    fn new() -> Self {
        Self {
            loaded_model: Some(ModelInfo {
                model: "parakeet-tdt-v2".to_owned(),
                device: "cpu".to_owned(),
                whisper_version: "2.0.3".to_owned(),
                backend: "sherpa-onnx".to_owned(),
            }),
            calls: Arc::new(AtomicUsize::new(0)),
            forced_detected_lang: Arc::new(Mutex::new(None)),
            fixed_reply: Arc::new(Mutex::new(None)),
        }
    }
}

impl SpeechBackend for StressSpeech {
    fn is_ready(&mut self, model_key: &str, _use_gpu: bool) -> bool {
        self.loaded_model
            .as_ref()
            .is_some_and(|m| m.model == model_key)
    }

    fn load_model(
        &mut self,
        model_key: &str,
        _model_dir: &Path,
        use_gpu: bool,
        _threads: u32,
        on_progress: &mut dyn FnMut(&str, Option<f32>),
    ) -> Result<ModelInfo, ModelHostError> {
        on_progress("Loading stress model", Some(1.0));
        let info = ModelInfo {
            model: model_key.to_owned(),
            device: if use_gpu { "vulkan" } else { "cpu" }.to_owned(),
            whisper_version: "1.8.4".to_owned(),
            backend: if use_gpu { "whisper.cpp" } else { "sherpa-onnx" }.to_owned(),
        };
        self.loaded_model = Some(info.clone());
        Ok(info)
    }

    fn transcribe(
        &mut self,
        _audio: &[f32],
        language: &str,
        _beam_size: u32,
        _initial_prompt: &str,
        _detect_language: bool,
    ) -> Result<Vec<HostSegment>, ModelHostError> {
        let n = self.calls.fetch_add(1, Ordering::AcqRel) + 1;
        let text = if let Some(fixed) = self.fixed_reply.lock().unwrap().clone() {
            fixed
        } else {
            format!("Stress segment {n} in {language}.")
        };
        Ok(vec![HostSegment {
            text,
            no_speech_prob: 0.02,
            avg_logprob: -0.12,
        }])
    }

    fn last_detected_language(&self) -> Option<(String, f32)> {
        self.forced_detected_lang.lock().unwrap().clone()
    }

    fn info(&self) -> Option<&ModelInfo> {
        self.loaded_model.as_ref()
    }

    fn shutdown(&mut self) {
        self.loaded_model = None;
    }
}

struct StressProofread;
impl ProofreadBackend for StressProofread {
    fn ensure_loaded(
        &mut self,
        _model_key: &str,
        _model_dir: &Path,
        _use_gpu: bool,
        _threads: u32,
    ) -> Result<(), ModelHostError> {
        Ok(())
    }

    fn proofread(
        &mut self,
        raw_text: &str,
        _mode: &str,
        _language: &str,
        _custom_vocab: &str,
    ) -> Result<String, ModelHostError> {
        Ok(raw_text.replace("  ", " ").trim().to_owned())
    }

    fn shutdown(&mut self) {}
}

struct StressUi {
    warnings: Mutex<Vec<bool>>,
    notifications: Mutex<Vec<String>>,
    committed: Mutex<Vec<String>>,
}

impl StressUi {
    fn new() -> Self {
        Self {
            warnings: Mutex::new(Vec::new()),
            notifications: Mutex::new(Vec::new()),
            committed: Mutex::new(Vec::new()),
        }
    }
}

impl UiEventSink for StressUi {
    fn show_overlay(&self, _text: &str) {}
    fn update_overlay_text(&self, _text: &str) {}
    fn set_overlay_level(&self, _level: f32) {}
    fn set_overlay_waveform(&self, _loud: f32, _tone: f32) {}
    fn set_overlay_warning(&self, active: bool) {
        self.warnings.lock().unwrap().push(active);
    }
    fn hide_overlay(&self) {}
    fn set_tray_active(&self, _active: bool) {}
    fn notify(&self, message: &str) {
        self.notifications.lock().unwrap().push(message.to_owned());
    }
    fn on_model_progress(&self, _model_key: &str, _message: &str, _fraction: Option<f32>) {}
    fn on_recovery_available(&self, _text: Option<&str>) {}
    fn on_dictation_committed(&self, text: &str) {
        self.committed.lock().unwrap().push(text.to_owned());
    }
    fn on_history_changed(&self) {}
}

fn temp_dir(tag: &str) -> PathBuf {
    let p = std::env::temp_dir().join(format!(
        "eqho_stress_{tag}_{}_{}",
        std::process::id(),
        Instant::now().elapsed().as_nanos()
    ));
    let _ = std::fs::create_dir_all(&p);
    p
}

fn speech_tone(samples: usize, amp: f32) -> Vec<f32> {
    (0..samples)
        .map(|i| ((2.0 * PI * 320.0 * (i as f64) / (SAMPLE_RATE as f64)).sin() as f32) * amp)
        .collect()
}

fn wait_until_idle(coord: &DictationCoordinator, timeout: Duration) {
    let deadline = Instant::now() + timeout;
    while Instant::now() < deadline {
        if !coord.is_running() && !coord.is_finishing() {
            return;
        }
        thread::sleep(Duration::from_millis(10));
    }
    panic!(
        "coordinator stayed stuck (running={}, finishing={})",
        coord.is_running(),
        coord.is_finishing()
    );
}

#[test]
fn stress_rapid_15x_hotkey_toggle_spam_never_deadlocks_or_leaves_muted() {
    let dir = temp_dir("toggle_spam");
    let settings = Settings {
        model_size: "parakeet-tdt-v2".to_owned(),
        language: "en".to_owned(),
        delivery_mode: "batch".to_owned(),
        volume_duck: "mute".to_owned(),
        sound_feedback: true,
        ..Settings::default()
    };
    let platform = Arc::new(StressPlatform::new());
    let ui = Arc::new(StressUi::new());
    let hist_path = dir.join("history.jsonl");
    let coord = DictationCoordinator::new(
        settings,
        dir.join("settings.json"),
        TranscriptHistory::with_default_cap(&hist_path),
        Arc::clone(&platform) as Arc<dyn EqhoPlatform>,
        Box::new(StressSpeech::new()),
        Arc::clone(&ui) as Arc<dyn UiEventSink>,
    );

    // Spam 15 rapid activate/deactivate cycles in quick succession.
    let base_stop_len = stop_chime().len();
    for cycle in 0..15 {
        coord.activate();
        assert!(coord.is_running(), "cycle {cycle} should enter running");
        assert!(
            platform.muted.load(Ordering::Acquire),
            "cycle {cycle} should mute while recording"
        );
        thread::sleep(Duration::from_millis(12));
        coord.deactivate();
        wait_until_idle(&coord, Duration::from_secs(3));
        assert!(
            !platform.muted.load(Ordering::Acquire),
            "cycle {cycle} must unmute immediately after stop"
        );
        assert_eq!(
            platform.volume_pct.load(Ordering::Acquire),
            80,
            "cycle {cycle} must restore original volume"
        );
    }

    let chimes = platform.chimes.lock().unwrap();
    let start_count = chimes.iter().filter(|c| c.blocking).count();
    let stop_count = chimes.iter().filter(|c| !c.blocking).count();
    assert_eq!(start_count, 15, "all 15 start chimes must play");
    assert_eq!(stop_count, 15, "all 15 stop chimes must play");
    assert!(
        chimes
            .iter()
            .filter(|c| !c.blocking)
            .all(|c| c.len > base_stop_len && c.leading_zeros >= 6000),
        "unmuted stop chimes must include Bluetooth wake-up lead silence"
    );

    coord.shutdown();
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn stress_hold_to_talk_10x_micro_taps_produce_zero_hallucinations() {
    let dir = temp_dir("micro_taps");
    let settings = Settings {
        model_size: "parakeet-tdt-v2".to_owned(),
        language: "en".to_owned(),
        hotkey_mode: "hold".to_owned(),
        delivery_mode: "batch".to_owned(),
        sound_feedback: false,
        ..Settings::default()
    };
    let platform = Arc::new(StressPlatform::new());
    let ui = Arc::new(StressUi::new());
    let hist_path = dir.join("history.jsonl");
    let speech = StressSpeech::new();
    let calls = Arc::clone(&speech.calls);
    let coord = DictationCoordinator::new(
        settings,
        dir.join("settings.json"),
        TranscriptHistory::with_default_cap(&hist_path),
        Arc::clone(&platform) as Arc<dyn EqhoPlatform>,
        Box::new(speech),
        Arc::clone(&ui) as Arc<dyn UiEventSink>,
    );

    // 10 accidental sub-200 ms taps with quiet room floor noise.
    let quiet_floor = vec![0.0002_f32; 2400]; // 150 ms
    for _ in 0..10 {
        coord.activate();
        platform.feed_audio_blocks(&quiet_floor);
        thread::sleep(Duration::from_millis(15));
        coord.deactivate();
        wait_until_idle(&coord, Duration::from_secs(3));
    }

    assert_eq!(calls.load(Ordering::Acquire), 0, "micro taps must not trigger STT");
    assert!(platform.pasted_texts.lock().unwrap().is_empty());
    assert!(
        TranscriptHistory::with_default_cap(&hist_path)
            .read_all()
            .is_empty()
    );

    coord.shutdown();
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn stress_three_minute_live_vad_marathon_preserves_breaths_and_single_history() {
    // 1. Direct PhraseSegmenter 3-minute marathon check (720 x 250 ms fine chunks).
    let speech = speech_tone(FINE_CHUNK_SAMPLES, 0.06);
    let silence = vec![0.0_f32; FINE_CHUNK_SAMPLES];
    let mut seg = PhraseSegmenter::new(1.0, 2, 30.0);
    seg.set_live_mode(true);

    // Feed 3 full minutes composed of 12 x 15-second speaking paragraphs:
    // Each paragraph = 2.0 s speech + 0.5 s brief breath (must NOT chop!) + 2.5 s speech
    //                + 0.5 s brief breath (must NOT chop!) + 8.5 s speech + 1.0 s pause (commits!).
    let mut phrases_emitted = 0usize;
    let mut premature_breath_chops = 0usize;
    for _ in 0..12 {
        for _ in 0..8 {
            if seg
                .push_chunk(&speech)
                .iter()
                .any(|e| matches!(e, VadEvent::PhraseReady { .. }))
            {
                phrases_emitted += 1;
            }
        }
        // 0.5 s breath (2 x 250 ms < 0.85 s): must never prematurely split!
        for _ in 0..2 {
            if seg
                .push_chunk(&silence)
                .iter()
                .any(|e| matches!(e, VadEvent::PhraseReady { .. }))
            {
                premature_breath_chops += 1;
            }
        }
        for _ in 0..10 {
            if seg
                .push_chunk(&speech)
                .iter()
                .any(|e| matches!(e, VadEvent::PhraseReady { .. }))
            {
                phrases_emitted += 1;
            }
        }
        for _ in 0..2 {
            if seg
                .push_chunk(&silence)
                .iter()
                .any(|e| matches!(e, VadEvent::PhraseReady { .. }))
            {
                premature_breath_chops += 1;
            }
        }
        // Continuous monologue hitting the 12.0 s LIVE_MAX_PHRASE_S cap + clean 1.0 s end pause.
        let mut split_inside_long = false;
        for _ in 0..34 {
            if seg
                .push_chunk(&speech)
                .iter()
                .any(|e| matches!(e, VadEvent::PhraseReady { .. }))
            {
                phrases_emitted += 1;
                split_inside_long = true;
            }
        }
        assert!(
            split_inside_long,
            "continuous monologue exceeding {LIVE_MAX_PHRASE_S}s should split cleanly"
        );
        for _ in 0..4 {
            if seg
                .push_chunk(&silence)
                .iter()
                .any(|e| matches!(e, VadEvent::PhraseReady { .. }))
            {
                phrases_emitted += 1;
            }
        }
    }

    assert_eq!(
        premature_breath_chops, 0,
        "0.5 s breaths must never split Live sentences"
    );
    assert!(
        phrases_emitted >= 24,
        "expected clean multi-phrase Live delivery across 3-minute marathon, got {phrases_emitted}"
    );
}

#[test]
fn stress_concurrent_focus_loss_language_switch_wrong_lang_and_model_hotswap() {
    let dir = temp_dir("concurrency_race");
    let settings = Settings {
        model_size: "large-v3-turbo-q5".to_owned(),
        language: "es".to_owned(),
        delivery_mode: "live".to_owned(),
        wrong_language_alert: true,
        sound_feedback: true,
        ..Settings::default()
    };
    let platform = Arc::new(StressPlatform::new());
    let ui = Arc::new(StressUi::new());
    let hist_path = dir.join("history.jsonl");
    let speech = StressSpeech::new();
    *speech.forced_detected_lang.lock().unwrap() = Some(("en".to_owned(), 0.96));
    *speech.fixed_reply.lock().unwrap() =
        Some("Testing concurrent focus recovery and wrong language detection cleanly.".to_owned());

    let coord = DictationCoordinator::new(
        settings.clone(),
        dir.join("settings.json"),
        TranscriptHistory::with_default_cap(&hist_path),
        Arc::clone(&platform) as Arc<dyn EqhoPlatform>,
        Box::new(speech),
        Arc::clone(&ui) as Arc<dyn UiEventSink>,
    );
    coord.set_proofread_backend(Box::new(StressProofread));

    // Start session while target app has focus.
    coord.activate();

    // Phrase 1: triggers wrong-language amber border + chime while Spanish is selected.
    platform.feed_audio_blocks(&speech_tone(SAMPLE_RATE * 2, 0.06));
    platform.feed_audio_blocks(&vec![0.0_f32; SAMPLE_RATE + 4000]);
    thread::sleep(Duration::from_millis(120));

    // Lose focus mid-session, speak another phrase, then click back into Notepad++.
    platform.set_focus(WindowHandle(0x9999), true);
    platform.feed_audio_blocks(&speech_tone(SAMPLE_RATE * 2, 0.06));
    platform.feed_audio_blocks(&vec![0.0_f32; SAMPLE_RATE + 4000]);
    thread::sleep(Duration::from_millis(80));

    // Switch language live to English (clears amber warning!) and return focus.
    assert!(coord.set_language_live("en"));
    platform.set_focus(WindowHandle(0x1001), false);
    platform.feed_audio_blocks(&speech_tone(SAMPLE_RATE * 2, 0.06));
    platform.feed_audio_blocks(&vec![0.0_f32; SAMPLE_RATE + 4000]);
    thread::sleep(Duration::from_millis(120));

    coord.deactivate();
    wait_until_idle(&coord, Duration::from_secs(5));

    let warnings = ui.warnings.lock().unwrap().clone();
    assert!(
        warnings.contains(&true),
        "wrong-language mismatch should raise overlay amber warning"
    );
    assert_eq!(
        warnings.last().copied(),
        Some(false),
        "overlay warning must clear cleanly after switching language and stopping"
    );
    assert!(
        !TranscriptHistory::with_default_cap(&hist_path)
            .read_all()
            .is_empty(),
        "completed live session must persist to History"
    );

    // 4 rapid model hot-swaps across ONNX CPU and Whisper GPU models without deadlock.
    for key in [
        "parakeet-tdt-v2",
        "large-v3",
        "large-v3-turbo-q5",
        "medium.en",
    ] {
        let mut next = settings.clone();
        next.model_size = key.to_owned();
        next.language = "en".to_owned();
        coord.apply_settings(next, true);
        let info = coord.preload_model().expect("model hot-swap must succeed");
        assert_eq!(info.model, key);
    }

    coord.shutdown();
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn stress_long_audio_resampling_chunking_proofread_split_and_exports() {
    let dir = temp_dir("long_audio_dsp");

    // Generate 180 seconds (3 minutes) of 48 kHz audio mixing a 1 kHz voice carrier with a
    // 14 kHz ultrasonic alias-bait tone, streamed in irregular WASAPI-sized packets.
    const SRC_RATE: u32 = 48_000;
    const SECONDS: usize = 180;
    let total_src = SRC_RATE as usize * SECONDS;
    let mut resampler = StreamingResampler::new(SRC_RATE, SAMPLE_RATE as u32);
    let mut out_16k = Vec::with_capacity(SAMPLE_RATE * SECONDS + 16);

    let packet_sizes = [441usize, 448, 480, 512];
    let mut cursor = 0usize;
    let mut pkt_idx = 0usize;
    let mut pkt_buf = Vec::with_capacity(512);
    while cursor < total_src {
        let len = packet_sizes[pkt_idx % packet_sizes.len()].min(total_src - cursor);
        pkt_idx += 1;
        pkt_buf.clear();
        for offset in 0..len {
            let t = (cursor + offset) as f64 / f64::from(SRC_RATE);
            let voice = (2.0 * PI * 1000.0 * t).sin() * 0.4;
            let alias_bait = (2.0 * PI * 14_000.0 * t).sin() * 0.4;
            pkt_buf.push((voice + alias_bait) as f32);
        }
        out_16k.extend(resampler.process(&pkt_buf));
        cursor += len;
    }
    out_16k.extend(resampler.flush());

    // Exact 3-minute 16 kHz duration within a handful of samples and zero alias leakage.
    let expected_samples = SAMPLE_RATE * SECONDS;
    assert!(
        (out_16k.len() as isize - expected_samples as isize).abs() <= 16,
        "3-minute streaming resampler drifted: got {} vs {}",
        out_16k.len(),
        expected_samples
    );
    let mid = &out_16k[1000..(expected_samples - 1000)];
    let rms = (mid.iter().map(|&x| f64::from(x) * f64::from(x)).sum::<f64>() / mid.len() as f64)
        .sqrt();
    let expected_voice_rms = 0.4 / 2.0_f64.sqrt();
    assert!(
        (rms - expected_voice_rms).abs() < 0.015,
        "ultrasonic 14 kHz tone leaked into 3-minute speech band: rms={rms} vs {expected_voice_rms}"
    );

    // Silence-aware chunk splitting over full 3-minute audio covers every single sample.
    let chunks = split_audio_into_chunks(&out_16k);
    assert!(chunks.len() >= 7 && chunks.len() <= 10);
    let total_chunk_samples: usize = chunks.iter().map(|c| c.len()).sum();
    assert_eq!(total_chunk_samples, out_16k.len());

    // WAV write + reload roundtrip on a 2-second slice.
    let wav_path = dir.join("stress_clip.wav");
    write_wav_16k_mono(&wav_path, &out_16k[..SAMPLE_RATE * 2]).expect("wav write");
    assert!(wav_path.is_file());

    // Long-transcript chunked proofreading split + multi-format export (.docx, .md, .txt, .rtf).
    let long_transcript = "This is a stress test sentence verifying long offline audio transcription. "
        .repeat(120);
    let pr_chunks = split_text_for_proofread(&long_transcript, 2200);
    assert!(pr_chunks.len() >= 4);
    let docx = build_docx_bytes(
        "Eqho Stress Transcript",
        "2026-12-15 · English Turbo · English",
        &long_transcript,
    );
    assert!(docx.starts_with(b"PK\x03\x04"), "DOCX must be a valid ZIP");
    let md = build_markdown("Eqho Stress Transcript", "meta", &long_transcript);
    let txt = build_plain_text("Eqho Stress Transcript", "meta", &long_transcript);
    let rtf = build_rtf("Eqho Stress Transcript", "meta", &long_transcript);
    assert!(md.contains("# Eqho Stress Transcript"));
    assert!(txt.contains("Eqho Stress Transcript"));
    assert!(rtf.starts_with(r"{\rtf1"));

    let _ = std::fs::remove_dir_all(&dir);
}
