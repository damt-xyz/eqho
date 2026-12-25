//! Eqho desktop application binary entry point.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]
#![deny(clippy::unwrap_used, clippy::expect_used)]

use std::process::ExitCode;

use eqho_app::app::run_desktop_app;
use eqho_app::cli::{CliCommand, help_text, parse_args};
use eqho_app::headless::{run_e2e_wav_cli, run_smoke_cli, run_soak_cli};

#[cfg(windows)]
fn attach_parent_console() {
    use windows::Win32::System::Console::{
        ATTACH_PARENT_PROCESS, AttachConsole, GetStdHandle, STD_OUTPUT_HANDLE,
    };
    // SAFETY: Queries the process stdout handle and only attaches to the parent console when
    // stdout is not already redirected (e.g., pipes/files from WSL or CI stay intact).
    unsafe {
        let has_stdout = GetStdHandle(STD_OUTPUT_HANDLE)
            .map(|h| !h.is_invalid() && !h.0.is_null())
            .unwrap_or(false);
        if !has_stdout {
            let _ = AttachConsole(ATTACH_PARENT_PROCESS);
        }
    }
}

#[cfg(not(windows))]
fn attach_parent_console() {}

fn main() -> ExitCode {
    let mut args = std::env::args_os().skip(1);
    if args.next().is_some_and(|a| a == eqho_engine::audio_reader::READ_AUDIO_ARG) {
        let file = std::path::PathBuf::from(args.next().unwrap_or_default());
        return ExitCode::from(eqho_engine::audio_reader::run_reader(&file));
    }
    if let Some(at) = std::env::args_os().position(|a| a == eqho_host::cohere::PROBE_ARG) {
        let dir = std::path::PathBuf::from(std::env::args_os().nth(at + 1).unwrap_or_default());
        return match eqho_host::cohere::probe(&dir) {
            Ok(found) => {
                println!("{found}");
                ExitCode::SUCCESS
            }
            Err(e) => {
                println!("{e}");
                ExitCode::FAILURE
            }
        };
    }
    if std::env::args_os().any(|a| a == "--model-host") {
        let code = eqho_host::run_child_stdio_loop();
        return ExitCode::from(u8::try_from(code).unwrap_or(1));
    }

    match parse_args(std::env::args_os().skip(1)) {
        Ok(CliCommand::ModelHost) => {
            let code = eqho_host::run_child_stdio_loop();
            ExitCode::from(u8::try_from(code).unwrap_or(1))
        }
        Ok(CliCommand::Help) => {
            attach_parent_console();
            print!("{}", help_text());
            ExitCode::SUCCESS
        }
        Ok(CliCommand::Version) => {
            attach_parent_console();
            println!("Eqho {}", env!("EQHO_DISPLAY_VERSION"));
            ExitCode::SUCCESS
        }
        Ok(CliCommand::Smoke { dll_dir }) => {
            attach_parent_console();
            run_smoke_cli(dll_dir)
        }
        Ok(CliCommand::E2eWav {
            wav_path,
            model,
            dll_dir,
            model_dir,
            gpu,
            lang,
        }) => {
            attach_parent_console();
            run_e2e_wav_cli(wav_path, model, dll_dir, model_dir, gpu, lang.as_deref())
        }
        Ok(CliCommand::Soak { cycles, dll_dir }) => {
            attach_parent_console();
            run_soak_cli(cycles, dll_dir)
        }
        Ok(CliCommand::Toggle) => {
            attach_parent_console();
            eqho_app::app::send_toggle_ipc()
        }
        #[cfg(feature = "crash-test")]
        Ok(CliCommand::CrashTest { kind }) => {
            attach_parent_console();
            let paths = eqho_app::paths::resolve_runtime_paths();
            let error_log = damt_app::ErrorLog::new(&paths.log_dir, "eqho");
            damt_app::install_panic_hook(error_log);
            let settings = eqho_core::settings::Settings::load_from_path(&paths.settings_path);
            eqho_app::crash_reports::install(paths.config_dir, &settings);
            eqho_app::crash_reports::run_crash_test(kind)
        }
        Ok(CliCommand::Desktop {
            open_dashboard,
            tab,
            dll_dir,
            demo_dashboard,
            demo_license,
            demo_crash_card,
            files,
        }) => {
            if demo_license.is_some()
                && !eqho_app::license::demo_license_is_honoured(demo_dashboard)
            {
                attach_parent_console();
            }
            run_desktop_app(
                open_dashboard,
                tab,
                dll_dir,
                demo_dashboard,
                demo_license,
                demo_crash_card,
                files,
            )
        }
        Err(err) => {
            attach_parent_console();
            eprintln!("error: {err}\n\n{}", help_text());
            ExitCode::from(2)
        }
    }
}
