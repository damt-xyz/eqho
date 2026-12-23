//! Child-process stdin/stdout loop for `Eqho.exe --proofread-host`.
//!
//! Stdout is reserved strictly for framed JSONL [`ProofreadResponse`] lines; all diagnostics go
//! to stderr.

use std::io::{BufReader, BufWriter};
use std::path::Path;

use eqho_core::modelstore::looks_like_memory_error;
use eqho_core::proofread::{
    PROOFREAD_STOP_SEQUENCES, ProofreadOptions, build_proofread_prompt_with_options,
    fixed_prompt_prefix_len, normalize_proofread_model, proofread_model_path, sanitize_proofread_output,
};

use crate::llama_ffi::LlamaEngine;
use crate::proofread_protocol::{self, ProofreadRequest, ProofreadResponse};

/// Run the isolated proofreading child IPC loop on stdin/stdout. Returns process exit code.
pub fn run_proofread_child_stdio_loop() -> i32 {
    crate::lower_worker_priority();
    let stdin = std::io::stdin();
    let stdout = std::io::stdout();
    let mut reader = BufReader::new(stdin.lock());
    let mut writer = BufWriter::new(stdout.lock());

    let mut engine: Option<LlamaEngine> = None;
    let mut loaded_model_key = String::new();

    loop {
        let req = match proofread_protocol::read_request(&mut reader) {
            Ok(Some(req)) => req,
            Ok(None) => return 0,
            Err(err) => {
                let msg = err.to_string();
                eprintln!("eqho-proofread worker read error: {msg}");
                let _ = proofread_protocol::write_response(
                    &mut writer,
                    &ProofreadResponse::Error {
                        message: msg,
                        is_oom: false,
                    },
                );
                return 1;
            }
        };

        match req {
            ProofreadRequest::Shutdown => return 0,
            ProofreadRequest::Probe { llm_dll_dir } => {
                let scratch =
                    std::env::temp_dir().join(format!("eqho-probe-{}.gguf", std::process::id()));
                let resp = match LlamaEngine::probe(Path::new(&llm_dll_dir), &scratch) {
                    Ok((llama_version, device_name)) => ProofreadResponse::Ready {
                        model: String::new(),
                        device: if device_name == "CPU" { "cpu" } else { "gpu" }.into(),
                        llama_version,
                        device_name,
                    },
                    Err(err) => ProofreadResponse::Error {
                        message: err.to_string(),
                        is_oom: false,
                    },
                };
                if proofread_protocol::write_response(&mut writer, &resp).is_err() {
                    return 1;
                }
            }
            ProofreadRequest::Load {
                model_key,
                model_dir,
                llm_dll_dir,
                use_gpu,
                threads,
            } => {
                let norm_key = normalize_proofread_model(&model_key).to_owned();
                let model_path = proofread_model_path(Path::new(&model_dir), &norm_key);
                if !model_path.is_file() {
                    let _ = proofread_protocol::write_response(
                        &mut writer,
                        &ProofreadResponse::Error {
                            message: format!(
                                "proofread model not downloaded yet: {}",
                                model_path.display()
                            ),
                            is_oom: false,
                        },
                    );
                    continue;
                }

                if proofread_protocol::write_response(
                    &mut writer,
                    &ProofreadResponse::Progress {
                        message: format!(
                            "loading proofread model ({})",
                            if use_gpu { "gpu" } else { "cpu" }
                        ),
                        fraction: None,
                    },
                )
                .is_err()
                {
                    return 1;
                }

                // Free any previously loaded model before loading a new one so VRAM never spikes.
                engine = None;

                match LlamaEngine::load(
                    Path::new(&llm_dll_dir),
                    &model_path,
                    use_gpu,
                    threads.max(1),
                    2048,
                ) {
                    Ok(eng) => {
                        let resp = ProofreadResponse::Ready {
                            model: norm_key.clone(),
                            device: if eng.on_gpu() { "gpu" } else { "cpu" }.into(),
                            llama_version: eng.version().to_owned(),
                            device_name: eng.device_name().to_owned(),
                        };
                        loaded_model_key = norm_key;
                        engine = Some(eng);
                        if proofread_protocol::write_response(&mut writer, &resp).is_err() {
                            return 1;
                        }
                    }
                    Err(err) => {
                        let msg = err.to_string();
                        if proofread_protocol::write_response(
                            &mut writer,
                            &ProofreadResponse::Error {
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
            ProofreadRequest::Proofread {
                text,
                mode,
                language,
                custom_vocab,
                keep_tone,
                trim_fillers,
                fix_corrections,
                custom_instructions,
            } => {
                let Some(eng) = engine.as_mut() else {
                    if proofread_protocol::write_response(
                        &mut writer,
                        &ProofreadResponse::Error {
                            message: "no proofread model loaded".into(),
                            is_oom: false,
                        },
                    )
                    .is_err()
                    {
                        return 1;
                    }
                    continue;
                };

                let trimmed = text.trim();
                if trimmed.is_empty() {
                    if proofread_protocol::write_response(
                        &mut writer,
                        &ProofreadResponse::Result {
                            text: String::new(),
                        },
                    )
                    .is_err()
                    {
                        return 1;
                    }
                    continue;
                }

                let options = ProofreadOptions {
                    keep_tone,
                    trim_fillers,
                    fix_corrections,
                    custom_instructions,
                };
                let prompt = build_proofread_prompt_with_options(
                    trimmed,
                    &mode,
                    &language,
                    &custom_vocab,
                    &loaded_model_key,
                    &options,
                );
                // Token budget scales smoothly with input length so long dictations never clip
                // while short sentences cannot run away.
                let est_tokens = ((trimmed.len() / 2).max(48) + 64).min(768) as u32;
                let fixed_len = fixed_prompt_prefix_len(&prompt);
                match eng.complete(&prompt, fixed_len, est_tokens, PROOFREAD_STOP_SEQUENCES) {
                    Ok(raw_out) => {
                        let final_text = sanitize_proofread_output(trimmed, &raw_out)
                            .unwrap_or_else(|| trimmed.to_owned());
                        if proofread_protocol::write_response(
                            &mut writer,
                            &ProofreadResponse::Result { text: final_text },
                        )
                        .is_err()
                        {
                            return 1;
                        }
                    }
                    Err(err) => {
                        let msg = err.to_string();
                        if proofread_protocol::write_response(
                            &mut writer,
                            &ProofreadResponse::Error {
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
