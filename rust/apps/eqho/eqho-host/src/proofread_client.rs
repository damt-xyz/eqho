//! Parent-process [`ProofreadHost`] supervisor for `Eqho.exe --proofread-host`.
//!
//! Mirrors [`crate::ModelHost`] with strict timeouts, kill-on-timeout/crash recovery,
//! automatic GPU->CPU fallback, and zero RAM/VRAM usage when AI Proofread is off.
//!
//! A model that fails to load is not retried on every phrase: the failure is remembered until the
//! model, its file, or the GPU setting changes, or [`ProofreadHost::reset_failures`] is called.

use std::collections::VecDeque;
use std::io::{BufRead, BufReader, BufWriter, Write};
use std::path::{Path, PathBuf};
use std::process::{Child, ChildStdin, Command, ExitStatus, Stdio};
use std::sync::mpsc::{self, Receiver, RecvTimeoutError};
use std::sync::{Arc, Mutex};
use std::thread::{self, JoinHandle};
use std::time::{Duration, Instant, SystemTime};

use eqho_core::modelstore::looks_like_memory_error;

use crate::error::ModelHostError;
use crate::proofread_protocol::{self, ProofreadRequest, ProofreadResponse};

const DEFAULT_LOAD_TIMEOUT: Duration = Duration::from_secs(60);
const DEFAULT_PROOFREAD_TIMEOUT: Duration = Duration::from_secs(25);
/// Grace period for a crashing child to publish its real exit code before it is killed.
const EXIT_CODE_GRACE: Duration = Duration::from_millis(500);
const MAX_STDERR_LINES: usize = 40;
const MAX_STDERR_LINE_CHARS: usize = 300;
/// Consecutive crashes or timeouts while proofreading before the model is paused.
const MAX_RUNTIME_FAILURES: u32 = 2;

/// Configuration for spawning the isolated `--proofread-host` child process.
#[derive(Debug, Clone)]
pub struct ProofreadHostConfig {
    pub child_exe: PathBuf,
    pub child_args: Vec<String>,
    pub llm_dll_dir: PathBuf,
    pub load_timeout: Duration,
    pub proofread_timeout: Duration,
}

impl ProofreadHostConfig {
    /// Create a default configuration launching `["--proofread-host"]`.
    pub fn new(child_exe: PathBuf, llm_dll_dir: PathBuf) -> Self {
        Self {
            child_exe,
            child_args: vec!["--proofread-host".into()],
            llm_dll_dir,
            load_timeout: DEFAULT_LOAD_TIMEOUT,
            proofread_timeout: DEFAULT_PROOFREAD_TIMEOUT,
        }
    }
}

/// Metadata reported by the child process once a proofreading GGUF finishes loading.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ProofreadHostInfo {
    pub model: String,
    pub device: String,
    pub llama_version: String,
    pub device_name: String,
}

/// Identity of one load attempt. A new or replaced model file changes the stamp, so finishing a
/// download clears an earlier failure automatically.
#[derive(Debug, Clone, PartialEq, Eq)]
struct LoadKey {
    model_key: String,
    model_file: PathBuf,
    file_stamp: Option<(u64, SystemTime)>,
}

impl LoadKey {
    fn new(model_key: &str, model_dir: &Path) -> Self {
        let model_file = eqho_core::proofread::proofread_model_path(model_dir, model_key);
        let file_stamp = std::fs::metadata(&model_file)
            .ok()
            .and_then(|m| Some((m.len(), m.modified().ok()?)));
        Self {
            model_key: model_key.to_owned(),
            model_file,
            file_stamp,
        }
    }
}

type StderrTail = Arc<Mutex<VecDeque<String>>>;

/// Describe how a child ended, e.g. `exit code 0xC0000409` or `signal 6`.
fn describe_exit(status: Option<ExitStatus>) -> String {
    let Some(status) = status else {
        return "exit code unknown".to_owned();
    };
    if let Some(code) = status.code() {
        // Windows crash codes (NTSTATUS) are negative as `i32` and only readable in hex.
        return if code < 0 {
            format!("exit code 0x{:08X}", code.cast_unsigned())
        } else {
            format!("exit code {code}")
        };
    }
    #[cfg(unix)]
    {
        use std::os::unix::process::ExitStatusExt;
        if let Some(signal) = status.signal() {
            return format!("signal {signal}");
        }
    }
    "exit code unknown".to_owned()
}

#[derive(Debug)]
struct ProofreadChildSession {
    child: Child,
    stdin: BufWriter<ChildStdin>,
    rx: Receiver<Result<ProofreadResponse, String>>,
    reader_thread: Option<JoinHandle<()>>,
    stderr_thread: Option<JoinHandle<()>>,
    stderr_tail: StderrTail,
}

impl ProofreadChildSession {
    fn spawn(config: &ProofreadHostConfig) -> Result<Self, ModelHostError> {
        let mut cmd = Command::new(&config.child_exe);
        cmd.args(&config.child_args)
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            // `Stdio::inherit()` discards stderr in a Windows GUI process, hiding every crash.
            .stderr(Stdio::piped());
        #[cfg(windows)]
        {
            use std::os::windows::process::CommandExt;
            const CREATE_NO_WINDOW: u32 = 0x0800_0000;
            cmd.creation_flags(CREATE_NO_WINDOW);
        }

        let mut child = cmd
            .spawn()
            .map_err(|e| ModelHostError::SpawnFailed(e.to_string()))?;

        let stdin = child
            .stdin
            .take()
            .ok_or_else(|| ModelHostError::SpawnFailed("proofread child stdin unavailable".into()))?;
        let stdout = child
            .stdout
            .take()
            .ok_or_else(|| ModelHostError::SpawnFailed("proofread child stdout unavailable".into()))?;

        let stderr_tail = StderrTail::default();
        let stderr_thread = child.stderr.take().and_then(|stderr| {
            let tail = Arc::clone(&stderr_tail);
            thread::Builder::new()
                .name("eqho-proofread-stderr".into())
                .spawn(move || forward_stderr(BufReader::new(stderr), &tail))
                .ok()
        });

        let (tx, rx) = mpsc::channel();
        let reader_thread = thread::Builder::new()
            .name("eqho-proofread-reader".into())
            .spawn(move || {
                let mut reader = BufReader::new(stdout);
                loop {
                    match proofread_protocol::read_response(&mut reader) {
                        Ok(Some(resp)) => {
                            if tx.send(Ok(resp)).is_err() {
                                break;
                            }
                        }
                        Ok(None) => {
                            let _ = tx.send(Err("proofread host exited (EOF)".into()));
                            break;
                        }
                        Err(err) => {
                            let _ = tx.send(Err(err.to_string()));
                            break;
                        }
                    }
                }
            })
            .map_err(|e| ModelHostError::SpawnFailed(format!("reader thread spawn failed: {e}")))?;

        Ok(Self {
            child,
            stdin: BufWriter::new(stdin),
            rx,
            reader_thread: Some(reader_thread),
            stderr_thread,
            stderr_tail,
        })
    }

    fn is_alive(&mut self) -> bool {
        matches!(self.child.try_wait(), Ok(None))
    }

    fn kill_and_reap(self) {
        let _ = self.kill_and_reap_with_status();
    }

    fn kill_and_reap_with_status(mut self) -> (Option<ExitStatus>, StderrTail) {
        let _ = self.child.kill();
        let status = self.child.wait().ok();
        drop(self.stdin);
        for handle in [self.reader_thread.take(), self.stderr_thread.take()]
            .into_iter()
            .flatten()
        {
            let _ = handle.join();
        }
        (status, self.stderr_tail)
    }

    /// Reap a child whose stdout closed and explain why it died.
    fn reap_crashed(mut self, reason: &str) -> String {
        let deadline = Instant::now() + EXIT_CODE_GRACE;
        while self.is_alive() && Instant::now() < deadline {
            thread::sleep(Duration::from_millis(10));
        }
        let (status, tail) = self.kill_and_reap_with_status();
        let lines = tail.lock().unwrap_or_else(|e| e.into_inner());
        let mut message = format!("{reason}, {}", describe_exit(status));
        if let Some(last) = lines.back() {
            message.push_str(": ");
            message.push_str(last);
        }
        message
    }
}

/// Copy child stderr to ours and keep the last lines for error messages.
fn forward_stderr(mut reader: impl BufRead, tail: &StderrTail) {
    let mut raw = Vec::new();
    loop {
        raw.clear();
        match reader.read_until(b'\n', &mut raw) {
            Ok(0) | Err(_) => return,
            Ok(_) => {}
        }
        let _ = std::io::stderr().write_all(&raw);
        let text = String::from_utf8_lossy(&raw);
        let line = text.trim();
        if line.is_empty() {
            continue;
        }
        let mut lines = tail.lock().unwrap_or_else(|e| e.into_inner());
        if lines.len() == MAX_STDERR_LINES {
            lines.pop_front();
        }
        lines.push_back(line.chars().take(MAX_STDERR_LINE_CHARS).collect());
    }
}

/// Parent-process handle to the isolated `llama.cpp` proofreading worker.
#[derive(Debug)]
pub struct ProofreadHost {
    config: ProofreadHostConfig,
    session: Option<ProofreadChildSession>,
    current_model: Option<String>,
    /// GPU preference the session was requested with. It may run on CPU after a GPU failure.
    requested_gpu: bool,
    info: Option<ProofreadHostInfo>,
    last_error: Option<String>,
    /// Model that must not be loaded on GPU again after a failed attempt.
    gpu_blocked: Option<LoadKey>,
    /// Model paused after failing, with the GPU preference and error to report.
    paused: Option<(LoadKey, bool, ModelHostError)>,
    current_key: Option<LoadKey>,
    runtime_failures: u32,
    /// The current child has returned a result, so its GPU shaders are compiled.
    warmed_up: bool,
}

impl Drop for ProofreadHost {
    fn drop(&mut self) {
        self.shutdown();
    }
}

impl ProofreadHost {
    #[must_use]
    pub fn new(config: ProofreadHostConfig) -> Self {
        Self {
            config,
            session: None,
            current_model: None,
            requested_gpu: false,
            info: None,
            last_error: None,
            gpu_blocked: None,
            paused: None,
            current_key: None,
            runtime_failures: 0,
            warmed_up: false,
        }
    }

    #[must_use]
    pub fn info(&self) -> Option<&ProofreadHostInfo> {
        self.info.as_ref()
    }

    #[must_use]
    pub fn last_error(&self) -> Option<&str> {
        self.last_error.as_deref()
    }

    #[must_use]
    pub fn is_loaded(&self, model_key: &str) -> bool {
        self.session.is_some() && self.current_model.as_deref() == Some(model_key)
    }

    /// Forget earlier failures so the next [`Self::ensure_loaded`] tries again.
    pub fn reset_failures(&mut self) {
        self.gpu_blocked = None;
        self.paused = None;
        self.runtime_failures = 0;
    }

    /// Ensure `model_key` is loaded in the child process. If the GPU load fails, retries once on
    /// CPU before returning an error.
    ///
    /// A failure is returned immediately on later calls, without spawning anything, until the
    /// model, its file, or `use_gpu` changes. Dictation calls this for every phrase, so retrying
    /// here would stall all of them.
    pub fn ensure_loaded(
        &mut self,
        model_key: &str,
        model_dir: &Path,
        use_gpu: bool,
        threads: u32,
    ) -> Result<ProofreadHostInfo, ModelHostError> {
        if let Some(sess) = self.session.as_mut()
            && sess.is_alive()
            && self.current_model.as_deref() == Some(model_key)
            && self.requested_gpu == use_gpu
            && let Some(info) = self.info.clone()
        {
            return Ok(info);
        }

        let key = LoadKey::new(model_key, model_dir);
        if let Some((paused_key, paused_gpu, err)) = &self.paused {
            if *paused_key == key && *paused_gpu == use_gpu {
                return Err(err.clone());
            }
            self.reset_failures();
        }

        let try_gpu = use_gpu && self.gpu_blocked.as_ref() != Some(&key);
        let mut result = self.load_once(model_key, model_dir, try_gpu, threads);
        if try_gpu && let Err(gpu_err) = &result {
            // Graceful fallback to CPU when GPU VRAM is busy with Whisper or the driver fails.
            eprintln!("eqho-proofread: GPU load failed ({gpu_err}), retrying on CPU");
            self.gpu_blocked = Some(key.clone());
            result = self.load_once(model_key, model_dir, false, threads);
        }
        match &result {
            Ok(_) => {
                self.requested_gpu = use_gpu;
                self.current_key = Some(key);
            }
            Err(err) => self.paused = Some((key, use_gpu, err.clone())),
        }
        result
    }

    /// Check in a throwaway child that the llama.cpp runtime loads and can open model files.
    pub fn probe(&mut self) -> Result<ProofreadHostInfo, ModelHostError> {
        let req = ProofreadRequest::Probe {
            llm_dll_dir: self.config.llm_dll_dir.to_string_lossy().into_owned(),
        };
        let result = self.start_session(&req);
        self.stop_session();
        result
    }

    /// Count a crash or timeout while proofreading, and pause the model once it keeps failing.
    fn note_runtime_failure(&mut self, err: &ModelHostError) {
        self.runtime_failures += 1;
        if self.runtime_failures >= MAX_RUNTIME_FAILURES
            && let Some(key) = self.current_key.take()
        {
            self.paused = Some((key, self.requested_gpu, err.clone()));
        }
        self.last_error = Some(err.to_string());
    }

    fn load_once(
        &mut self,
        model_key: &str,
        model_dir: &Path,
        use_gpu: bool,
        threads: u32,
    ) -> Result<ProofreadHostInfo, ModelHostError> {
        let req = ProofreadRequest::Load {
            model_key: model_key.to_owned(),
            model_dir: model_dir.to_string_lossy().into_owned(),
            llm_dll_dir: self.config.llm_dll_dir.to_string_lossy().into_owned(),
            use_gpu,
            threads: threads.max(1),
        };
        let info = self.start_session(&req)?;
        // Remember the requested key: the child reports a normalized one, and comparing against
        // that would reload the model for every phrase.
        self.current_model = Some(model_key.to_owned());
        Ok(info)
    }

    /// Spawn a fresh child, send `req`, and wait for `Ready`.
    fn start_session(
        &mut self,
        req: &ProofreadRequest,
    ) -> Result<ProofreadHostInfo, ModelHostError> {
        self.stop_session();
        self.last_error = None;
        self.warmed_up = false;

        let mut sess = ProofreadChildSession::spawn(&self.config)?;
        if let Err(err) = proofread_protocol::write_request(&mut sess.stdin, req) {
            sess.kill_and_reap();
            let e = ModelHostError::Protocol(err.to_string());
            self.last_error = Some(e.to_string());
            return Err(e);
        }

        let deadline = Instant::now() + self.config.load_timeout;
        loop {
            let remaining = deadline.saturating_duration_since(Instant::now());
            if remaining.is_zero() {
                sess.kill_and_reap();
                let e = ModelHostError::Timeout(format!(
                    "proofread model load timed out after {}s",
                    self.config.load_timeout.as_secs()
                ));
                self.last_error = Some(e.to_string());
                return Err(e);
            }
            match sess.rx.recv_timeout(remaining) {
                Ok(Ok(ProofreadResponse::Progress { .. })) => continue,
                Ok(Ok(ProofreadResponse::Ready {
                    model,
                    device,
                    llama_version,
                    device_name,
                })) => {
                    let info = ProofreadHostInfo {
                        model,
                        device,
                        llama_version,
                        device_name,
                    };
                    self.session = Some(sess);
                    self.info = Some(info.clone());
                    self.last_error = None;
                    return Ok(info);
                }
                Ok(Ok(ProofreadResponse::Error { message, is_oom })) => {
                    sess.kill_and_reap();
                    let e = if is_oom || looks_like_memory_error(&message) {
                        ModelHostError::LowMemory(message)
                    } else {
                        ModelHostError::LoadFailed(message)
                    };
                    self.last_error = Some(e.to_string());
                    return Err(e);
                }
                Ok(Ok(ProofreadResponse::Result { .. })) => {
                    sess.kill_and_reap();
                    let e = ModelHostError::Protocol("unexpected Result during Load".into());
                    self.last_error = Some(e.to_string());
                    return Err(e);
                }
                Ok(Err(msg)) => {
                    let e = ModelHostError::LoadFailed(sess.reap_crashed(&msg));
                    self.last_error = Some(e.to_string());
                    return Err(e);
                }
                Err(RecvTimeoutError::Timeout) => {
                    sess.kill_and_reap();
                    let e = ModelHostError::Timeout(format!(
                        "proofread model load timed out after {}s",
                        self.config.load_timeout.as_secs()
                    ));
                    self.last_error = Some(e.to_string());
                    return Err(e);
                }
                Err(RecvTimeoutError::Disconnected) => {
                    sess.kill_and_reap();
                    let e = ModelHostError::LoadFailed("proofread reader disconnected".into());
                    self.last_error = Some(e.to_string());
                    return Err(e);
                }
            }
        }
    }

    /// Run a single stateless dictation proofreading pass using default granular rules.
    pub fn proofread(
        &mut self,
        text: &str,
        mode: &str,
        language: &str,
        custom_vocab: &str,
    ) -> Result<String, ModelHostError> {
        self.proofread_with_options(
            text,
            mode,
            language,
            custom_vocab,
            &eqho_core::proofread::ProofreadOptions::default(),
        )
    }

    /// Run a single stateless dictation proofreading pass with explicit granular rules.
    pub fn proofread_with_options(
        &mut self,
        text: &str,
        mode: &str,
        language: &str,
        custom_vocab: &str,
        options: &eqho_core::proofread::ProofreadOptions,
    ) -> Result<String, ModelHostError> {
        let Some(sess) = self.session.as_mut() else {
            return Err(ModelHostError::NotReady);
        };
        if !sess.is_alive() {
            self.stop_session();
            return Err(ModelHostError::TranscribeFailed(
                "proofread host not alive".into(),
            ));
        }

        let req = ProofreadRequest::Proofread {
            text: text.to_owned(),
            mode: mode.to_owned(),
            language: language.to_owned(),
            custom_vocab: custom_vocab.to_owned(),
            keep_tone: options.keep_tone,
            trim_fillers: options.trim_fillers,
            fix_corrections: options.fix_corrections,
            custom_instructions: options.custom_instructions.clone(),
        };
        if let Err(err) = proofread_protocol::write_request(&mut sess.stdin, &req) {
            self.stop_session();
            return Err(ModelHostError::Protocol(err.to_string()));
        }

        // The first run on a new install or GPU driver compiles shaders: 13.5 s on an RTX 3060 laptop.
        let timeout = if self.warmed_up {
            self.config.proofread_timeout
        } else {
            self.config.proofread_timeout.max(self.config.load_timeout)
        };
        let err = match sess.rx.recv_timeout(timeout) {
            Ok(Ok(ProofreadResponse::Result { text })) => {
                self.runtime_failures = 0;
                self.warmed_up = true;
                return Ok(text);
            }
            Ok(Ok(ProofreadResponse::Error { message, is_oom })) => {
                if !is_oom && !looks_like_memory_error(&message) {
                    // The child handled this one phrase cleanly and stays usable.
                    return Err(ModelHostError::TranscribeFailed(message));
                }
                self.stop_session();
                ModelHostError::LowMemory(message)
            }
            Ok(Ok(_)) => {
                self.stop_session();
                ModelHostError::Protocol("unexpected response during Proofread".into())
            }
            Ok(Err(msg)) => {
                let detail = match self.session.take() {
                    Some(sess) => sess.reap_crashed(&msg),
                    None => msg,
                };
                self.stop_session();
                ModelHostError::TranscribeFailed(detail)
            }
            Err(RecvTimeoutError::Timeout) => {
                self.stop_session();
                ModelHostError::Timeout(format!(
                    "proofread timed out after {}s",
                    timeout.as_secs()
                ))
            }
            Err(RecvTimeoutError::Disconnected) => {
                self.stop_session();
                ModelHostError::TranscribeFailed("proofread reader disconnected".into())
            }
        };
        self.note_runtime_failure(&err);
        Err(err)
    }

    /// Shut down the child, free all RAM/VRAM, and forget earlier failures. Turning AI Proofread
    /// off and on again therefore always starts fresh.
    pub fn shutdown(&mut self) {
        self.stop_session();
        self.reset_failures();
    }

    /// Gracefully shut down (or kill) the child process.
    fn stop_session(&mut self) {
        if let Some(mut sess) = self.session.take() {
            let _ = proofread_protocol::write_request(&mut sess.stdin, &ProofreadRequest::Shutdown);
            let deadline = Instant::now() + Duration::from_millis(600);
            while Instant::now() < deadline {
                if !sess.is_alive() {
                    break;
                }
                thread::sleep(Duration::from_millis(20));
            }
            sess.kill_and_reap();
        }
        self.current_model = None;
        self.info = None;
    }
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;
    use std::sync::OnceLock;

    /// Logs one line per spawn, then behaves according to the scenario argument.
    const MOCK_CHILD_RS: &str = r#"
use std::io::{self, BufRead, Write};

fn crash() -> ! {
    eprintln!("ggml: fatal mock failure");
    std::process::exit(101);
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let scenario = args[1].as_str();
    let mut log = std::fs::OpenOptions::new().create(true).append(true).open(&args[2]).unwrap();
    writeln!(log, "spawn").unwrap();
    for line in io::stdin().lock().lines() {
        let line = line.unwrap();
        if line.contains("\"shutdown\"") {
            return;
        }
        let gpu = line.contains("\"use_gpu\":true");
        if line.contains("\"type\":\"load\"") {
            if scenario == "crash_on_load" || (scenario == "crash_on_gpu" && gpu) {
                crash();
            }
            println!("{{\"type\":\"ready\",\"model\":\"normalized\",\"device\":\"cpu\",\"llama_version\":\"b1\"}}");
        } else if scenario == "crash_on_proofread" {
            crash();
        } else {
            if scenario == "slow_proofread" {
                std::thread::sleep(std::time::Duration::from_millis(400));
            }
            println!("{{\"type\":\"result\",\"text\":\"Fixed.\"}}");
        }
        io::stdout().flush().unwrap();
    }
}
"#;

    fn mock_child_exe() -> &'static PathBuf {
        static BIN: OnceLock<PathBuf> = OnceLock::new();
        BIN.get_or_init(|| {
            let dir = std::env::temp_dir().join(format!("eqho_proofread_mock_{}", std::process::id()));
            std::fs::create_dir_all(&dir).unwrap();
            let src = dir.join("mock_child.rs");
            let exe = dir.join(format!("mock_child{}", std::env::consts::EXE_SUFFIX));
            std::fs::write(&src, MOCK_CHILD_RS).unwrap();
            let rustc = std::env::var("RUSTC").unwrap_or_else(|_| "rustc".into());
            let status = Command::new(rustc)
                .args(["--edition", "2024"])
                .arg(&src)
                .arg("-o")
                .arg(&exe)
                .status()
                .expect("failed to invoke rustc for mock child");
            assert!(status.success(), "rustc failed building mock child");
            exe
        })
    }

    /// Host running `scenario`, plus a model dir and spawn counter private to `test`.
    fn host_for(test: &str, scenario: &str) -> (ProofreadHost, PathBuf, impl Fn() -> usize + use<>) {
        let exe = mock_child_exe().clone();
        let dir = exe.parent().unwrap().join(test);
        std::fs::create_dir_all(&dir).unwrap();
        let log = dir.join("spawns.log");
        let _ = std::fs::remove_file(&log);
        let mut cfg = ProofreadHostConfig::new(exe, dir.clone());
        cfg.child_args = vec![scenario.to_owned(), log.to_string_lossy().into_owned()];
        let spawns = move || std::fs::read_to_string(&log).unwrap_or_default().lines().count();
        (ProofreadHost::new(cfg), dir, spawns)
    }

    #[test]
    fn failed_load_is_reported_once_and_never_retried_per_phrase() {
        let (mut host, dir, spawns) = host_for("failed_load", "crash_on_load");
        let err = host.ensure_loaded("qwen3-1.7b", &dir, true, 4).unwrap_err();
        let msg = err.to_string();
        assert!(msg.contains("exit code 101"), "{msg}");
        assert!(msg.contains("ggml: fatal mock failure"), "{msg}");
        assert_eq!(spawns(), 2, "one GPU attempt plus one CPU fallback");

        for _ in 0..20 {
            assert_eq!(host.ensure_loaded("qwen3-1.7b", &dir, true, 4), Err(err.clone()));
        }
        assert_eq!(spawns(), 2, "later phrases must not spawn anything");

        // Changing the GPU setting, or an explicit reset, allows another attempt.
        assert!(host.ensure_loaded("qwen3-1.7b", &dir, false, 4).is_err());
        assert_eq!(spawns(), 3);
        host.reset_failures();
        assert!(host.ensure_loaded("qwen3-1.7b", &dir, false, 4).is_err());
        assert_eq!(spawns(), 4);
    }

    #[test]
    fn finished_download_clears_an_earlier_failure() {
        let (mut host, dir, spawns) = host_for("download", "crash_on_load");
        let file = eqho_core::proofread::proofread_model_path(&dir, "qwen3-1.7b");
        assert!(host.ensure_loaded("qwen3-1.7b", &dir, false, 4).is_err());
        assert!(host.ensure_loaded("qwen3-1.7b", &dir, false, 4).is_err());
        assert_eq!(spawns(), 1);
        std::fs::create_dir_all(file.parent().unwrap()).unwrap();
        std::fs::write(&file, b"weights").unwrap();
        assert!(host.ensure_loaded("qwen3-1.7b", &dir, false, 4).is_err());
        assert_eq!(spawns(), 2);
    }

    #[test]
    fn cpu_fallback_stays_loaded_while_gpu_is_still_requested() {
        let (mut host, dir, spawns) = host_for("cpu_fallback", "crash_on_gpu");
        for _ in 0..5 {
            host.ensure_loaded("qwen3-1.7b", &dir, true, 4).unwrap();
            assert_eq!(host.proofread("fixed", "light", "en", "").unwrap(), "Fixed.");
        }
        assert_eq!(spawns(), 2, "GPU attempt, then one CPU child reused for every phrase");
        assert!(host.is_loaded("qwen3-1.7b"));
    }

    #[test]
    fn repeated_crashes_while_proofreading_pause_the_model() {
        let (mut host, dir, spawns) = host_for("runtime_crash", "crash_on_proofread");
        for _ in 0..MAX_RUNTIME_FAILURES {
            host.ensure_loaded("qwen3-1.7b", &dir, false, 4).unwrap();
            assert!(host.proofread("text", "light", "en", "").is_err());
        }
        for _ in 0..5 {
            assert!(host.ensure_loaded("qwen3-1.7b", &dir, false, 4).is_err());
        }
        assert_eq!(spawns(), MAX_RUNTIME_FAILURES as usize);
    }

    #[test]
    fn only_the_first_run_may_take_as_long_as_a_load() {
        let (mut host, dir, _) = host_for("slow_first", "slow_proofread");
        host.config.proofread_timeout = Duration::from_millis(50);
        host.ensure_loaded("qwen3-1.7b", &dir, false, 4).unwrap();
        assert_eq!(host.proofread("text", "light", "en", "").unwrap(), "Fixed.");
        assert!(matches!(
            host.proofread("text", "light", "en", ""),
            Err(ModelHostError::Timeout(_))
        ));
    }
}
