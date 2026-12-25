//! Child-process stdin/stdout loop for `Eqho.exe --model-host`.
//!
//! Stdout is reserved strictly for framed IPC [`HostResponse`] lines; all
//! diagnostics go to stderr.

use std::io::{BufReader, BufWriter};
use std::path::Path;

use eqho_core::modelstore::{ModelEngine, looks_like_memory_error, model_engine};

use crate::cohere::{self, CohereEngine};
use crate::downloader;
use crate::protocol::{self, HostRequest, HostResponse};
use crate::sherpa_ffi::SherpaEngine;
use crate::tiny;
use crate::whisper_ffi::WhisperEngine;

enum LoadedSpeechEngine {
    Whisper(WhisperEngine),
    Sherpa(SherpaEngine),
    Tiny(Box<eqho_tiny::TinyEngine>),
    Cohere(Box<CohereEngine>),
}

/// Run the child model-host IPC loop on stdin/stdout. Returns process exit code.
pub fn run_child_stdio_loop() -> i32 {
    crate::lower_worker_priority();
    let stdin = std::io::stdin();
    let stdout = std::io::stdout();
    let mut reader = BufReader::new(stdin.lock());
    let mut writer = BufWriter::new(stdout.lock());

    let mut engine: Option<LoadedSpeechEngine> = None;
    let mut loaded_threads: u32 = 4;

    loop {
        let (req, audio) = match protocol::read_request(&mut reader) {
            Ok(Some(pair)) => pair,
            Ok(None) => return 0,
            Err(err) => {
                let msg = err.to_string();
                eprintln!("eqho-host worker read error: {msg}");
                let _ = protocol::write_response(
                    &mut writer,
                    &HostResponse::Error {
                        message: msg,
                        is_oom: false,
                    },
                );
                return 1;
            }
        };

        match req {
            HostRequest::Shutdown => return 0,
            HostRequest::Load {
                model_key,
                model_dir,
                dll_dir,
                onnx_dll_dir,
                use_gpu,
                threads,
            } => {
                loaded_threads = threads.max(1);
                let engine_kind = model_engine(&model_key);
                let mut progress_write_failed = false;
                let model_path = match downloader::download_ggml_model(
                    &model_key,
                    Path::new(&model_dir),
                    &mut |message, fraction| {
                        if protocol::write_response(
                            &mut writer,
                            &HostResponse::Progress {
                                message: message.to_owned(),
                                fraction,
                            },
                        )
                        .is_err()
                        {
                            progress_write_failed = true;
                        }
                    },
                ) {
                    Ok(path) => path,
                    Err(err) => {
                        let msg = err.to_string();
                        let _ = protocol::write_response(
                            &mut writer,
                            &HostResponse::Error {
                                is_oom: looks_like_memory_error(&msg),
                                message: msg,
                            },
                        );
                        if progress_write_failed {
                            return 1;
                        }
                        continue;
                    }
                };

                if progress_write_failed {
                    return 1;
                }

                let load_msg = match engine_kind {
                    ModelEngine::WhisperCpp => format!(
                        "loading whisper.cpp model ({})",
                        if use_gpu { "gpu" } else { "cpu" }
                    ),
                    ModelEngine::SherpaParakeetTdt => "loading Parakeet TDT model (cpu)".into(),
                    ModelEngine::SherpaMoonshine => "loading Moonshine model (cpu)".into(),
                    ModelEngine::SherpaCanary => "loading Canary-1B-v2 model (cpu)".into(),
                    ModelEngine::SherpaCohereTranscribe => {
                        "loading Cohere Transcribe 2.0 Nano model (cpu)".into()
                    }
                    ModelEngine::SherpaNemoCtc => "loading NeMo CTC model (cpu)".into(),
                    ModelEngine::SherpaZipformer => "loading Zipformer model (cpu)".into(),
                    ModelEngine::TinyAsr => "loading TinyASR language pack (cpu)".into(),
                    ModelEngine::TranscribeCpp => format!(
                        "loading Cohere Transcribe 2.0 model ({})",
                        if use_gpu { "gpu" } else { "cpu" }
                    ),
                };
                if protocol::write_response(
                    &mut writer,
                    &HostResponse::Progress {
                        message: load_msg,
                        fraction: None,
                    },
                )
                .is_err()
                {
                    return 1;
                }

                // Release any previous model before loading a replacement.
                engine = None;

                let loaded = match engine_kind {
                    ModelEngine::WhisperCpp => {
                        WhisperEngine::load(Path::new(&dll_dir), &model_path, use_gpu).map(|eng| {
                            let ver = eng.version().to_owned();
                            (
                                LoadedSpeechEngine::Whisper(eng),
                                "whisper.cpp".to_owned(),
                                if use_gpu { "gpu" } else { "cpu" }.to_owned(),
                                ver,
                            )
                        })
                    }
                    ModelEngine::SherpaParakeetTdt
                    | ModelEngine::SherpaMoonshine
                    | ModelEngine::SherpaCanary
                    | ModelEngine::SherpaCohereTranscribe
                    | ModelEngine::SherpaNemoCtc
                    | ModelEngine::SherpaZipformer => {
                        let resolved_onnx = if onnx_dll_dir.trim().is_empty() {
                            Path::new(&dll_dir).join("onnx")
                        } else {
                            Path::new(&onnx_dll_dir).to_path_buf()
                        };
                        SherpaEngine::load(
                            &resolved_onnx,
                            &model_path,
                            engine_kind,
                            loaded_threads,
                        )
                        .map(|eng| {
                            let ver = eng.version().to_owned();
                            (
                                LoadedSpeechEngine::Sherpa(eng),
                                "sherpa-onnx".to_owned(),
                                "cpu".to_owned(),
                                ver,
                            )
                        })
                    }
                    ModelEngine::TranscribeCpp => CohereEngine::load(
                        &cohere::library_dir(Path::new(&dll_dir), Path::new(&onnx_dll_dir)),
                        &model_path,
                        use_gpu,
                        loaded_threads,
                    )
                    .map(|mut eng| {
                        eng.warm_up(|| {
                            let _ = protocol::write_response(
                                &mut writer,
                                &HostResponse::Progress {
                                    message: "preparing the graphics card".into(),
                                    fraction: None,
                                },
                            );
                        });
                        let (device, version) = (eng.device().to_owned(), eng.version());
                        (
                            LoadedSpeechEngine::Cohere(Box::new(eng)),
                            cohere::BACKEND_NAME.to_owned(),
                            device,
                            version,
                        )
                    }),
                    ModelEngine::TinyAsr => tiny::load(&model_path, loaded_threads).map(|eng| {
                        (
                            LoadedSpeechEngine::Tiny(Box::new(eng)),
                            tiny::BACKEND_NAME.to_owned(),
                            "cpu".to_owned(),
                            tiny::VERSION.to_owned(),
                        )
                    }),
                };

                match loaded {
                    Ok((eng, backend, device, whisper_version)) => {
                        let resp = HostResponse::Ready {
                            backend,
                            model: model_key,
                            device,
                            whisper_version,
                        };
                        engine = Some(eng);
                        if protocol::write_response(&mut writer, &resp).is_err() {
                            return 1;
                        }
                    }
                    Err(err) => {
                        let msg = err.to_string();
                        if protocol::write_response(
                            &mut writer,
                            &HostResponse::Error {
                                is_oom: looks_like_memory_error(&msg),
                                message: msg,
                            },
                        )
                        .is_err()
                        {
                            return 1;
                        }
                    }
                }
            }
            HostRequest::Transcribe {
                sample_count: _,
                language,
                beam_size,
                initial_prompt,
                detect_language,
            } => {
                let Some(eng) = engine.as_mut() else {
                    if protocol::write_response(
                        &mut writer,
                        &HostResponse::Error {
                            message: "no model loaded".into(),
                            is_oom: false,
                        },
                    )
                    .is_err()
                    {
                        return 1;
                    }
                    continue;
                };

                let (res, detected) = match eng {
                    LoadedSpeechEngine::Whisper(w) => {
                        let r = w.transcribe(
                            &audio,
                            &language,
                            beam_size,
                            &initial_prompt,
                            loaded_threads,
                            detect_language,
                        );
                        let det = w.last_detected_language().map(|(c, p)| (c.to_owned(), p));
                        (r, det)
                    }
                    LoadedSpeechEngine::Sherpa(s) => (s.transcribe(&audio, &language), None),
                    LoadedSpeechEngine::Tiny(t) => {
                        (tiny::transcribe(t, &audio, &language, &initial_prompt), None)
                    }
                    LoadedSpeechEngine::Cohere(c) => (c.transcribe(&audio, &language), None),
                };
                match res {
                    Ok(segments) => {
                        let (detected_lang, detected_lang_prob) = match detected {
                            Some((c, p)) => (Some(c), Some(p)),
                            None => (None, None),
                        };
                        if protocol::write_response(
                            &mut writer,
                            &HostResponse::Segments {
                                segments,
                                detected_lang,
                                detected_lang_prob,
                            },
                        )
                        .is_err()
                        {
                            return 1;
                        }
                    }
                    Err(err) => {
                        let msg = err.to_string();
                        if protocol::write_response(
                            &mut writer,
                            &HostResponse::Error {
                                is_oom: looks_like_memory_error(&msg),
                                message: msg,
                            },
                        )
                        .is_err()
                        {
                            return 1;
                        }
                    }
                }
            }
        }
    }
}
