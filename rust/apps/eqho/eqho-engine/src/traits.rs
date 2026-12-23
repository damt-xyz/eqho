//! Platform bundle, UI event sink, and speech backend traits for `eqho-engine`.

use std::path::Path;

use eqho_host::{HostSegment, ModelHost, ModelHostError, ModelInfo, ProofreadHost};
use eqho_platform::{
    AudioBackend, ClipboardService, FocusTracker, GpuProbe, HotkeyService, InputInjector,
    MemoryProbe, MicPrivacyProbe, VolumeControl,
};

/// Unified OS-service bundle required by [`crate::DictationCoordinator`].
pub trait EqhoPlatform:
    GpuProbe
    + MemoryProbe
    + MicPrivacyProbe
    + VolumeControl
    + FocusTracker
    + ClipboardService
    + InputInjector
    + HotkeyService
    + AudioBackend
    + Send
    + Sync
    + 'static
{
}

impl<T> EqhoPlatform for T where
    T: GpuProbe
        + MemoryProbe
        + MicPrivacyProbe
        + VolumeControl
        + FocusTracker
        + ClipboardService
        + InputInjector
        + HotkeyService
        + AudioBackend
        + Send
        + Sync
        + 'static
{
}

/// Anonymous session metadata emitted once per completed dictation (never contains audio or text).
#[derive(Debug, Clone, PartialEq)]
pub struct DictationSessionStats {
    pub delivery_mode: String,
    pub used_gpu: bool,
    pub proofread: bool,
    pub language: String,
    pub model: String,
    pub paste_failed: bool,
    pub duration_secs: f64,
}

/// UI event callbacks emitted by [`crate::DictationCoordinator`] for the overlay,
/// system tray, notifications, recovery banner, and history list.
pub trait UiEventSink: Send + Sync + 'static {
    fn show_overlay(&self, text: &str);
    fn update_overlay_text(&self, text: &str);
    fn set_overlay_level(&self, level: f32);
    fn set_overlay_waveform(&self, loud: f32, tone: f32);
    fn set_overlay_warning(&self, _active: bool) {}
    fn hide_overlay(&self);
    fn set_tray_active(&self, active: bool);
    fn notify(&self, message: &str);
    fn on_model_progress(&self, model_key: &str, message: &str, fraction: Option<f32>);
    fn on_recovery_available(&self, text: Option<&str>);
    /// Recovery callback carrying an optional friendly label for the previous external app
    /// window (e.g. `"Terminal"`) when dictation wasn't pasted because focus was elsewhere.
    fn on_recovery_available_with_target(&self, text: Option<&str>, _previous_app: Option<&str>) {
        self.on_recovery_available(text);
    }
    fn on_dictation_committed(&self, _text: &str) {}
    /// Emitted once per completed dictation session with anonymous metadata (never audio or text).
    fn on_dictation_finished(&self, _stats: &DictationSessionStats) {}
    fn on_history_changed(&self);
    fn on_settings_changed(&self, _settings: &eqho_core::settings::Settings) {}
}

/// No-op [`UiEventSink`] for `--smoke` and headless tests.
#[derive(Debug, Default, Clone, Copy)]
pub struct NoopUiSink;

impl UiEventSink for NoopUiSink {
    fn show_overlay(&self, _text: &str) {}
    fn update_overlay_text(&self, _text: &str) {}
    fn set_overlay_level(&self, _level: f32) {}
    fn set_overlay_waveform(&self, _loud: f32, _tone: f32) {}
    fn hide_overlay(&self) {}
    fn set_tray_active(&self, _active: bool) {}
    fn notify(&self, _message: &str) {}
    fn on_model_progress(&self, _model_key: &str, _message: &str, _fraction: Option<f32>) {}
    fn on_recovery_available(&self, _text: Option<&str>) {}
    fn on_history_changed(&self) {}
}

/// Abstract speech-to-text backend so production uses [`eqho_host::ModelHost`]
/// while tests can inject deterministic fake or fault-injecting backends.
pub trait SpeechBackend: Send {
    fn is_ready(&mut self, model_key: &str, use_gpu: bool) -> bool;
    fn load_model(
        &mut self,
        model_key: &str,
        model_dir: &Path,
        use_gpu: bool,
        threads: u32,
        on_progress: &mut dyn FnMut(&str, Option<f32>),
    ) -> Result<ModelInfo, ModelHostError>;
    /// Transcribe one phrase. `detect_language` asks for acoustic language ID when `language` is
    /// fixed; it costs a second Whisper encoder pass, so request it only when the result is used.
    fn transcribe(
        &mut self,
        audio: &[f32],
        language: &str,
        beam_size: u32,
        initial_prompt: &str,
        detect_language: bool,
    ) -> Result<Vec<HostSegment>, ModelHostError>;
    /// Optional acoustic `(language_code, probability)` detected during the most recent
    /// [`Self::transcribe`] call (supported by multilingual Whisper models).
    fn last_detected_language(&self) -> Option<(String, f32)> {
        None
    }
    fn info(&self) -> Option<&ModelInfo>;
    fn shutdown(&mut self);
}

impl SpeechBackend for ModelHost {
    fn is_ready(&mut self, model_key: &str, use_gpu: bool) -> bool {
        ModelHost::is_ready(self, model_key, use_gpu)
    }

    fn load_model(
        &mut self,
        model_key: &str,
        model_dir: &Path,
        use_gpu: bool,
        threads: u32,
        on_progress: &mut dyn FnMut(&str, Option<f32>),
    ) -> Result<ModelInfo, ModelHostError> {
        ModelHost::load_model(self, model_key, model_dir, use_gpu, threads, on_progress)
    }

    fn transcribe(
        &mut self,
        audio: &[f32],
        language: &str,
        beam_size: u32,
        initial_prompt: &str,
        detect_language: bool,
    ) -> Result<Vec<HostSegment>, ModelHostError> {
        ModelHost::transcribe(
            self,
            audio,
            language,
            beam_size,
            initial_prompt,
            detect_language,
        )
    }

    fn last_detected_language(&self) -> Option<(String, f32)> {
        ModelHost::last_detected_language(self)
    }

    fn info(&self) -> Option<&ModelInfo> {
        ModelHost::info(self)
    }

    fn shutdown(&mut self) {
        ModelHost::shutdown(self);
    }
}

/// Abstract local LLM proofreading backend so production uses [`eqho_host::ProofreadHost`]
/// while tests can inject deterministic fake or fault-injecting backends.
pub trait ProofreadBackend: Send {
    fn ensure_loaded(
        &mut self,
        model_key: &str,
        model_dir: &Path,
        use_gpu: bool,
        threads: u32,
    ) -> Result<(), ModelHostError>;

    fn proofread(
        &mut self,
        raw_text: &str,
        mode: &str,
        language: &str,
        custom_vocab: &str,
    ) -> Result<String, ModelHostError>;

    fn proofread_with_options(
        &mut self,
        raw_text: &str,
        mode: &str,
        language: &str,
        custom_vocab: &str,
        _options: &eqho_core::proofread::ProofreadOptions,
    ) -> Result<String, ModelHostError> {
        self.proofread(raw_text, mode, language, custom_vocab)
    }

    /// Forget earlier load failures so the next [`Self::ensure_loaded`] tries again. Called for
    /// explicit user actions; automatic per-phrase proofreading must never retry on its own.
    fn reset_failures(&mut self) {}

    fn shutdown(&mut self);
}

/// Default no-op proofreading backend (used when AI Proofread is disabled or unconfigured).
#[derive(Debug, Default, Clone, Copy)]
pub struct NoopProofreadBackend;

impl ProofreadBackend for NoopProofreadBackend {
    fn ensure_loaded(
        &mut self,
        _model_key: &str,
        _model_dir: &Path,
        _use_gpu: bool,
        _threads: u32,
    ) -> Result<(), ModelHostError> {
        Err(ModelHostError::NotReady)
    }

    fn proofread(
        &mut self,
        _raw_text: &str,
        _mode: &str,
        _language: &str,
        _custom_vocab: &str,
    ) -> Result<String, ModelHostError> {
        Err(ModelHostError::NotReady)
    }

    fn shutdown(&mut self) {}
}

impl ProofreadBackend for ProofreadHost {
    fn ensure_loaded(
        &mut self,
        model_key: &str,
        model_dir: &Path,
        use_gpu: bool,
        threads: u32,
    ) -> Result<(), ModelHostError> {
        ProofreadHost::ensure_loaded(self, model_key, model_dir, use_gpu, threads).map(|_| ())
    }

    fn proofread(
        &mut self,
        raw_text: &str,
        mode: &str,
        language: &str,
        custom_vocab: &str,
    ) -> Result<String, ModelHostError> {
        ProofreadHost::proofread(self, raw_text, mode, language, custom_vocab)
    }

    fn proofread_with_options(
        &mut self,
        raw_text: &str,
        mode: &str,
        language: &str,
        custom_vocab: &str,
        options: &eqho_core::proofread::ProofreadOptions,
    ) -> Result<String, ModelHostError> {
        ProofreadHost::proofread_with_options(self, raw_text, mode, language, custom_vocab, options)
    }

    fn reset_failures(&mut self) {
        ProofreadHost::reset_failures(self);
    }

    fn shutdown(&mut self) {
        ProofreadHost::shutdown(self);
    }
}
