//! Parent-process [`ProofreadHost`] supervisor for `Eqho.exe --proofread-host`.
//!
//! Mirrors [`crate::ModelHost`] with strict timeouts, kill-on-timeout/crash recovery,
//! automatic GPU->CPU OOM fallback, and zero RAM/VRAM usage when AI Proofread is off.

use std::io::{BufReader, BufWriter};
use std::path::{Path, PathBuf};
use std::process::{Child, ChildStdin, Command, Stdio};
use std::sync::mpsc::{self, Receiver, RecvTimeoutError};
use std::thread::{self, JoinHandle};
use std::time::{Duration, Instant};

use eqho_core::modelstore::looks_like_memory_error;

use crate::error::ModelHostError;
use crate::proofread_protocol::{self, ProofreadRequest, ProofreadResponse};

const DEFAULT_LOAD_TIMEOUT: Duration = Duration::from_secs(60);
const DEFAULT_PROOFREAD_TIMEOUT: Duration = Duration::from_secs(25);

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
}

#[derive(Debug)]
struct ProofreadChildSession {
    child: Child,
    stdin: BufWriter<ChildStdin>,
    rx: Receiver<Result<ProofreadResponse, String>>,
    reader_thread: Option<JoinHandle<()>>,
}

impl ProofreadChildSession {
    fn spawn(config: &ProofreadHostConfig) -> Result<Self, ModelHostError> {
        let mut cmd = Command::new(&config.child_exe);
        cmd.args(&config.child_args)
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::inherit());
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
        })
    }

    fn is_alive(&mut self) -> bool {
        matches!(self.child.try_wait(), Ok(None))
    }

    fn kill_and_reap(mut self) {
        let _ = self.child.kill();
        let _ = self.child.wait();
        drop(self.stdin);
        if let Some(handle) = self.reader_thread.take() {
            let _ = handle.join();
        }
    }
}

/// Parent-process handle to the isolated `llama.cpp` proofreading worker.
#[derive(Debug)]
pub struct ProofreadHost {
    config: ProofreadHostConfig,
    session: Option<ProofreadChildSession>,
    current_model: Option<String>,
    current_use_gpu: bool,
    info: Option<ProofreadHostInfo>,
    last_error: Option<String>,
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
            current_use_gpu: false,
            info: None,
            last_error: None,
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

    /// Ensure `model_key` is loaded in the child process. If GPU load fails with OOM,
    /// automatically retries once on CPU before returning an error.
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
            && self.current_use_gpu == use_gpu
            && let Some(info) = self.info.clone()
        {
            return Ok(info);
        }

        match self.load_once(model_key, model_dir, use_gpu, threads) {
            Ok(info) => Ok(info),
            Err(err) if use_gpu => {
                // Graceful fallback to CPU when GPU VRAM is busy with Whisper.
                let gpu_err = err.to_string();
                eprintln!("eqho-proofread: GPU load failed ({gpu_err}), retrying on CPU");
                self.load_once(model_key, model_dir, false, threads)
            }
            Err(err) => Err(err),
        }
    }

    fn load_once(
        &mut self,
        model_key: &str,
        model_dir: &Path,
        use_gpu: bool,
        threads: u32,
    ) -> Result<ProofreadHostInfo, ModelHostError> {
        self.shutdown();
        self.last_error = None;

        let mut sess = ProofreadChildSession::spawn(&self.config)?;
        let req = ProofreadRequest::Load {
            model_key: model_key.to_owned(),
            model_dir: model_dir.to_string_lossy().into_owned(),
            llm_dll_dir: self.config.llm_dll_dir.to_string_lossy().into_owned(),
            use_gpu,
            threads: threads.max(1),
        };
        if let Err(err) = proofread_protocol::write_request(&mut sess.stdin, &req) {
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
                })) => {
                    let info = ProofreadHostInfo {
                        model: model.clone(),
                        device,
                        llama_version,
                    };
                    self.session = Some(sess);
                    self.current_model = Some(model);
                    self.current_use_gpu = use_gpu;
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
                    sess.kill_and_reap();
                    let e = ModelHostError::LoadFailed(msg);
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
            self.shutdown();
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
            self.shutdown();
            return Err(ModelHostError::Protocol(err.to_string()));
        }

        match sess.rx.recv_timeout(self.config.proofread_timeout) {
            Ok(Ok(ProofreadResponse::Result { text })) => Ok(text),
            Ok(Ok(ProofreadResponse::Error { message, is_oom })) => {
                if is_oom || looks_like_memory_error(&message) {
                    self.shutdown();
                    Err(ModelHostError::LowMemory(message))
                } else {
                    Err(ModelHostError::TranscribeFailed(message))
                }
            }
            Ok(Ok(_)) => {
                self.shutdown();
                Err(ModelHostError::Protocol(
                    "unexpected response during Proofread".into(),
                ))
            }
            Ok(Err(msg)) => {
                self.shutdown();
                Err(ModelHostError::TranscribeFailed(msg))
            }
            Err(RecvTimeoutError::Timeout) => {
                self.shutdown();
                Err(ModelHostError::Timeout(format!(
                    "proofread timed out after {}s",
                    self.config.proofread_timeout.as_secs()
                )))
            }
            Err(RecvTimeoutError::Disconnected) => {
                self.shutdown();
                Err(ModelHostError::TranscribeFailed(
                    "proofread reader disconnected".into(),
                ))
            }
        }
    }

    /// Gracefully shut down (or kill) the child proofreading process and free all RAM/VRAM.
    pub fn shutdown(&mut self) {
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
