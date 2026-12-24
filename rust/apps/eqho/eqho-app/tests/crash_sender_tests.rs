//! Integration tests for Eqho's opt-in crash-report sender against a local
//! `127.0.0.1` mock HTTP server (zero real network traffic).
#![allow(clippy::unwrap_used, clippy::expect_used)]

use std::io::{Read, Write};
use std::net::{TcpListener, TcpStream};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU16, Ordering};
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::{Duration, Instant};

use damt_platform::SystemClock;
use eqho_app::crash_reports::{CrashFrame, CrashKind, CrashReport, CrashStore, preview_text};
use eqho_app::crash_sender::CrashSender;
use eqho_app::posthog::SenderConfig;
use eqho_app::usage_stats::{AttemptOutcome, UsageStats};
use eqho_core::modelpick::HardwareTier;
use eqho_core::settings::{CrashReportsConsent, Settings};
use serde_json::Value;

#[derive(Debug, Clone)]
struct RecordedRequest {
    method: String,
    path: String,
    body: String,
}

impl RecordedRequest {
    fn json_body(&self) -> Value {
        serde_json::from_str(&self.body).unwrap_or(Value::Null)
    }
}

struct MockServer {
    endpoint: String,
    requests: Arc<Mutex<Vec<RecordedRequest>>>,
    status: Arc<AtomicU16>,
}

impl MockServer {
    fn spawn() -> Self {
        Self::spawn_with_status(200)
    }

    fn spawn_with_status(status: u16) -> Self {
        let listener = TcpListener::bind("127.0.0.1:0").expect("bind mock server");
        let addr = listener.local_addr().expect("mock server addr");
        let requests = Arc::new(Mutex::new(Vec::new()));
        let status = Arc::new(AtomicU16::new(status));
        {
            let requests = Arc::clone(&requests);
            let status = Arc::clone(&status);
            thread::Builder::new()
                .name("eqho-mock-crash".to_owned())
                .spawn(move || serve(listener, requests, status))
                .expect("spawn mock server thread");
        }
        Self {
            endpoint: format!("http://{addr}"),
            requests,
            status,
        }
    }

    fn set_status(&self, status: u16) {
        self.status.store(status, Ordering::Relaxed);
    }

    fn recorded(&self) -> Vec<RecordedRequest> {
        self.requests.lock().map(|r| r.clone()).unwrap_or_default()
    }

    fn count(&self) -> usize {
        self.requests.lock().map(|r| r.len()).unwrap_or(0)
    }
}

fn serve(
    listener: TcpListener,
    requests: Arc<Mutex<Vec<RecordedRequest>>>,
    status: Arc<AtomicU16>,
) {
    for stream in listener.incoming() {
        let Ok(mut stream) = stream else { continue };
        let Some(request) = read_request(&mut stream) else {
            continue;
        };
        if let Ok(mut requests) = requests.lock() {
            requests.push(request);
        }
        let code = status.load(Ordering::Relaxed);
        let reason = if (200..300).contains(&code) {
            "OK"
        } else {
            "Error"
        };
        let body = "{}";
        let response = format!(
            "HTTP/1.1 {code} {reason}\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}",
            body.len()
        );
        let _ = stream.write_all(response.as_bytes());
        let _ = stream.flush();
    }
}

fn read_request(stream: &mut TcpStream) -> Option<RecordedRequest> {
    let _ = stream.set_read_timeout(Some(Duration::from_secs(5)));
    let mut buf = Vec::new();
    let mut chunk = [0u8; 4096];
    let header_end = loop {
        if let Some(pos) = buf.windows(4).position(|w| w == b"\r\n\r\n") {
            break pos + 4;
        }
        let n = stream.read(&mut chunk).ok()?;
        if n == 0 {
            return None;
        }
        buf.extend_from_slice(&chunk[..n]);
    };
    let headers = String::from_utf8_lossy(&buf[..header_end]).into_owned();
    let mut method = String::new();
    let mut path = String::new();
    let mut content_length = 0usize;
    for line in headers.split("\r\n") {
        if let Some(rest) = line.strip_prefix("POST ")
            && let Some(target) = rest.split(' ').next()
        {
            path = target.to_owned();
            method = "POST".to_owned();
        }
        if let Some(value) = line
            .to_ascii_lowercase()
            .strip_prefix("content-length:")
            .map(str::trim)
        {
            content_length = value.parse().unwrap_or(0);
        }
    }
    let body_start = header_end;
    while buf.len() < body_start + content_length {
        let n = stream.read(&mut chunk).ok()?;
        if n == 0 {
            break;
        }
        buf.extend_from_slice(&chunk[..n]);
    }
    let body_end = (body_start + content_length).min(buf.len());
    Some(RecordedRequest {
        method,
        path,
        body: String::from_utf8_lossy(&buf[body_start..body_end]).into_owned(),
    })
}

static CONSENT_LOCK: Mutex<()> = Mutex::new(());

fn consent_lock() -> std::sync::MutexGuard<'static, ()> {
    CONSENT_LOCK
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
}

fn temp_dir(tag: &str) -> PathBuf {
    let dir = std::env::temp_dir().join(format!(
        "eqho-crash-sender-test-{}-{tag}",
        std::process::id()
    ));
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::create_dir_all(&dir).expect("create temp dir");
    dir
}

fn set_crash_consent(consent: CrashReportsConsent) {
    let settings = Settings {
        crash_reports: consent,
        ..Settings::default()
    };
    eqho_app::crash_reports::apply_crash_consent_from_settings(&settings);
}

fn usage_stats_with_consent(dir: &Path, enabled: bool) -> UsageStats {
    let server = MockServer::spawn();
    let manager = UsageStats::with_config(
        dir.to_path_buf(),
        Arc::new(SystemClock),
        HardwareTier::GpuHigh,
        SenderConfig::for_tests(server.endpoint),
    );
    manager.apply_consent(enabled);
    manager
}

fn fixed_report(id: &str, crashed_at: i64) -> CrashReport {
    CrashReport {
        schema_version: 1,
        report_id: id.to_owned(),
        crashed_at,
        kind: CrashKind::Panic,
        message: "index out of bounds: the len is 3 but the index is 7".to_owned(),
        location: "apps/eqho/eqho-app/src/app.rs:42:7".to_owned(),
        frames: vec![CrashFrame {
            function: "eqho_app::app::on_dictation_finished".to_owned(),
            filename: Some("apps/eqho/eqho-app/src/app.rs".to_owned()),
            lineno: Some(42),
            colno: Some(7),
            module: None,
            in_app: true,
        }],
        app_version: "0.9.6-test".to_owned(),
        platform: "linux".to_owned(),
        os_version: "6.8".to_owned(),
        channel: "linux".to_owned(),
        build_id: Some("12345678-90AB-CDEF-1122-334455667788-1".to_owned()),
    }
}

fn write_report(dir: &Path, report: &CrashReport) {
    let crashes = dir.join("crashes");
    std::fs::create_dir_all(&crashes).expect("create crashes dir");
    let json = serde_json::to_string(report).expect("serialize report");
    std::fs::write(
        crashes.join(format!("{}.json", report.report_id)),
        json.as_bytes(),
    )
    .expect("write report file");
}

fn report_file(dir: &Path, report_id: &str) -> PathBuf {
    dir.join("crashes").join(format!("{report_id}.json"))
}

fn sender_for(dir: &Path, server: &MockServer) -> CrashSender {
    CrashSender::with_config(
        dir.to_path_buf(),
        SenderConfig::for_tests(server.endpoint.clone()),
    )
}

const NOW: i64 = 1_800_000_000;

#[test]
fn always_plus_usage_disabled_sends_and_deletes_report_file() {
    let _guard = consent_lock();
    let dir = temp_dir("always-usage-off");
    let server = MockServer::spawn();
    let sender = sender_for(&dir, &server);

    // Usage analytics OFF: crash sender must still respect CrashReportsConsent::Always.
    let _usage = usage_stats_with_consent(&dir, false);
    set_crash_consent(CrashReportsConsent::Always);
    let report = fixed_report("11111111-1111-4111-8111-111111111111", NOW - 60);
    write_report(&dir, &report);

    assert_eq!(sender.attempt(NOW), AttemptOutcome::Sent);
    assert_eq!(server.count(), 1);
    assert!(!report_file(&dir, &report.report_id).exists());

    let recorded = server.recorded();
    assert_eq!(recorded[0].method, "POST");
    assert_eq!(recorded[0].path, "/batch/");
    let body = recorded[0].json_body();
    assert_eq!(body["api_key"], "phc_test");
    let batch = body["batch"].as_array().cloned().unwrap_or_default();
    assert_eq!(batch.len(), 1);
    assert_eq!(
        serde_json::to_string_pretty(&batch[0]).unwrap_or_default(),
        preview_text(&report),
        "posted event must be byte-identical to card preview text"
    );
    assert_eq!(
        batch[0]["properties"]["build_id"],
        "12345678-90AB-CDEF-1122-334455667788-1"
    );
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn never_and_ask_without_send_send_nothing_even_with_usage_enabled() {
    let _guard = consent_lock();
    let dir = temp_dir("never-usage-on");
    let server = MockServer::spawn();
    let sender = sender_for(&dir, &server);

    let _usage = usage_stats_with_consent(&dir, true);
    set_crash_consent(CrashReportsConsent::Never);
    let report = fixed_report("22222222-2222-4222-8222-222222222222", NOW - 60);
    write_report(&dir, &report);

    assert_eq!(sender.attempt(NOW), AttemptOutcome::NothingDue);
    assert_eq!(server.count(), 0);

    set_crash_consent(CrashReportsConsent::Ask);
    assert_eq!(sender.attempt(NOW), AttemptOutcome::NothingDue);
    assert_eq!(server.count(), 0);
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn ask_plus_send_now_sends_exactly_the_approved_report() {
    let _guard = consent_lock();
    let dir = temp_dir("ask-send-now");
    let server = MockServer::spawn();
    let sender = sender_for(&dir, &server);

    let _usage = usage_stats_with_consent(&dir, false);
    set_crash_consent(CrashReportsConsent::Ask);
    let approved = fixed_report("33333333-3333-4333-8333-333333333333", NOW - 60);
    let other = fixed_report("44444444-4444-4444-8444-444444444444", NOW - 30);
    write_report(&dir, &approved);
    write_report(&dir, &other);

    assert_eq!(sender.approve(&[&approved.report_id]), 1);
    assert_eq!(sender.approve(&["99999999-9999-4999-8999-999999999999"]), 0);

    assert_eq!(sender.attempt(NOW), AttemptOutcome::Sent);
    assert_eq!(server.count(), 1);
    let body = server.recorded()[0].json_body();
    let batch = body["batch"].as_array().cloned().unwrap_or_default();
    assert_eq!(batch.len(), 1);
    assert_eq!(batch[0]["distinct_id"], approved.report_id);
    assert!(!report_file(&dir, &approved.report_id).exists());
    assert!(report_file(&dir, &other.report_id).exists());
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn discard_deletes_files_without_sending() {
    let _guard = consent_lock();
    let dir = temp_dir("discard");
    let server = MockServer::spawn();
    let sender = sender_for(&dir, &server);

    set_crash_consent(CrashReportsConsent::Always);
    let first = fixed_report("55555555-5555-4555-8555-555555555555", NOW - 60);
    let second = fixed_report("66666666-6666-4666-8666-666666666666", NOW - 30);
    write_report(&dir, &first);
    write_report(&dir, &second);

    assert_eq!(sender.discard(&[&first.report_id]), 1);
    assert_eq!(sender.discard(&[&second.report_id]), 1);
    assert!(!report_file(&dir, &first.report_id).exists());
    assert!(!report_file(&dir, &second.report_id).exists());

    assert_eq!(sender.attempt(NOW), AttemptOutcome::NothingDue);
    assert_eq!(server.count(), 0);
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn server_error_5xx_keeps_report_and_retries_later() {
    let _guard = consent_lock();
    let dir = temp_dir("retry-500");
    let server = MockServer::spawn_with_status(500);
    let sender = sender_for(&dir, &server);

    set_crash_consent(CrashReportsConsent::Always);
    let report = fixed_report("77777777-7777-4777-8777-777777777777", NOW - 60);
    write_report(&dir, &report);

    assert_eq!(sender.attempt(NOW), AttemptOutcome::RetryLater);
    assert_eq!(server.count(), 1);
    assert!(report_file(&dir, &report.report_id).exists());

    server.set_status(200);
    assert_eq!(sender.attempt(NOW + 3600), AttemptOutcome::Sent);
    assert_eq!(server.count(), 2);
    assert!(!report_file(&dir, &report.report_id).exists());
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn client_error_4xx_stops_sender_for_run_and_logs_once_without_content() {
    let _guard = consent_lock();
    let dir = temp_dir("stop-400");
    let server = MockServer::spawn_with_status(400);
    let sender = sender_for(&dir, &server);

    set_crash_consent(CrashReportsConsent::Always);
    let report = fixed_report("88888888-8888-4888-8888-888888888888", NOW - 60);
    write_report(&dir, &report);

    assert_eq!(sender.attempt(NOW), AttemptOutcome::RejectedClient);
    assert_eq!(server.count(), 1);
    assert!(report_file(&dir, &report.report_id).exists());

    let shared = Arc::new(sender);
    let log = damt_app::ErrorLog::new(dir.clone(), "eqho-test");
    let _handle = shared.start_sender(log.clone());
    let start = Instant::now();
    while server.count() < 2 && start.elapsed() < Duration::from_secs(5) {
        thread::sleep(Duration::from_millis(50));
    }
    let reached = server.count();
    thread::sleep(Duration::from_millis(500));
    assert_eq!(reached, 2);
    assert_eq!(server.count(), 2);

    let logged = std::fs::read_to_string(log.path()).expect("error log written");
    assert_eq!(logged.matches("HTTP 4xx").count(), 1);
    assert!(logged.contains("crash_reports"));
    assert!(!logged.contains("phc_"));
    assert!(!logged.contains("index out of bounds"));
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn always_mode_caps_at_five_reports_per_utc_day() {
    let _guard = consent_lock();
    let dir = temp_dir("daily-cap");
    let server = MockServer::spawn();
    let sender = sender_for(&dir, &server);

    set_crash_consent(CrashReportsConsent::Always);
    let ids = [
        "a1111111-1111-4111-8111-111111111111",
        "a2222222-2222-4222-8222-222222222222",
        "a3333333-3333-4333-8333-333333333333",
        "a4444444-4444-4444-8444-444444444444",
        "a5555555-5555-4555-8555-555555555555",
        "a6666666-6666-4666-8666-666666666666",
    ];
    for (i, id) in ids.iter().enumerate() {
        write_report(&dir, &fixed_report(id, NOW - 600 + i as i64));
    }

    assert_eq!(sender.attempt(NOW), AttemptOutcome::Sent);
    let body = server.recorded()[0].json_body();
    assert_eq!(body["batch"].as_array().unwrap().len(), 5);

    // 6th report on the same UTC day waits until next day.
    let extra = fixed_report("a7777777-7777-4777-8777-777777777777", NOW - 10);
    write_report(&dir, &extra);
    assert_eq!(sender.attempt(NOW + 60), AttemptOutcome::NothingDue);
    assert_eq!(server.count(), 1);
    assert!(report_file(&dir, &extra.report_id).exists());

    // Next UTC day sends it cleanly.
    assert_eq!(sender.attempt(NOW + 24 * 60 * 60), AttemptOutcome::Sent);
    assert_eq!(server.count(), 2);
    assert!(!report_file(&dir, &extra.report_id).exists());
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn keyless_sender_is_inert_even_with_consent_and_approval() {
    let _guard = consent_lock();
    let dir = temp_dir("no-key");
    let server = MockServer::spawn();
    let mut config = SenderConfig::for_tests(server.endpoint.clone());
    config.api_key = None;
    let sender = CrashSender::with_config(dir.clone(), config);

    assert!(!sender.is_available());
    set_crash_consent(CrashReportsConsent::Always);
    let report = fixed_report("b1111111-1111-4111-8111-111111111111", NOW - 60);
    write_report(&dir, &report);
    assert_eq!(sender.approve(&[&report.report_id]), 1);
    assert_eq!(sender.attempt(NOW), AttemptOutcome::NothingDue);
    assert_eq!(server.count(), 0);
    assert!(report_file(&dir, &report.report_id).exists());

    if eqho_app::posthog::build_key().is_none() {
        assert!(CrashSender::from_build(dir.clone()).is_none());
    }
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn https_connection_drop_returns_retry_later_without_panicking() {
    let _guard = consent_lock();
    let listener = TcpListener::bind("127.0.0.1:0").expect("bind https mock");
    let addr = listener.local_addr().unwrap();
    thread::Builder::new()
        .name("eqho-crash-https-drop".to_owned())
        .spawn(move || {
            for stream in listener.incoming() {
                if let Ok(stream) = stream {
                    let _ = stream.shutdown(std::net::Shutdown::Both);
                } else {
                    break;
                }
            }
        })
        .unwrap();

    let mut config = SenderConfig::for_tests(format!("https://{addr}"));
    config.request_timeout = Duration::from_secs(2);
    let dir = temp_dir("https-drop");
    let sender = CrashSender::with_config(dir.clone(), config);
    set_crash_consent(CrashReportsConsent::Always);
    let report = fixed_report("b2222222-2222-4222-8222-222222222222", NOW - 60);
    write_report(&dir, &report);

    assert_eq!(sender.attempt(NOW), AttemptOutcome::RetryLater);
    assert!(report_file(&dir, &report.report_id).exists());
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn crash_sender_loop_retries_5xx_on_next_slot() {
    let _guard = consent_lock();
    let dir = temp_dir("loop-500");
    let server = MockServer::spawn_with_status(500);
    let mut config = SenderConfig::for_tests(server.endpoint.clone());
    config.initial_delay = Duration::from_millis(150);
    config.retry_delay = Duration::from_millis(150);
    let sender = Arc::new(CrashSender::with_config(dir.clone(), config));

    set_crash_consent(CrashReportsConsent::Always);
    let report = fixed_report("b3333333-3333-4333-8333-333333333333", NOW - 60);
    write_report(&dir, &report);

    let log = damt_app::ErrorLog::new(dir.clone(), "eqho-test");
    let _handle = sender.start_sender(log.clone());
    let start = Instant::now();
    while server.count() < 3 && start.elapsed() < Duration::from_secs(5) {
        thread::sleep(Duration::from_millis(25));
    }
    assert!(server.count() >= 3);
    assert!(report_file(&dir, &report.report_id).exists());
    let logged = std::fs::read_to_string(log.path()).unwrap_or_default();
    assert!(!logged.contains("HTTP 4xx"));
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn global_send_now_wakes_sender_thread() {
    let _guard = consent_lock();
    let dir = temp_dir("global-wake");
    let server = MockServer::spawn();
    let mut config = SenderConfig::for_tests(server.endpoint.clone());
    config.initial_delay = Duration::from_secs(30);
    config.retry_delay = Duration::from_secs(30);
    let sender = Arc::new(CrashSender::with_config(dir.clone(), config));

    set_crash_consent(CrashReportsConsent::Ask);
    let report = fixed_report("b4444444-4444-4444-8444-444444444444", NOW - 60);
    write_report(&dir, &report);

    let handle = sender.start_sender(damt_app::ErrorLog::new(dir.clone(), "eqho-test"));
    eqho_app::crash_sender::install(Arc::clone(&sender), handle);
    let start = Instant::now();
    assert_eq!(eqho_app::crash_sender::send_now(&[&report.report_id]), 1);
    while server.count() < 1 && start.elapsed() < Duration::from_secs(3) {
        thread::sleep(Duration::from_millis(25));
    }
    assert!(server.count() >= 1);
    // The report is deleted once the answer of the server is back, a moment after it was counted.
    while report_file(&dir, &report.report_id).exists() && start.elapsed() < Duration::from_secs(5) {
        thread::sleep(Duration::from_millis(10));
    }
    assert_eq!(eqho_app::crash_sender::discard(&[&report.report_id]), 0);

    let other = fixed_report("b5555555-5555-4555-8555-555555555555", NOW - 30);
    write_report(&dir, &other);
    assert_eq!(eqho_app::crash_sender::discard(&[&other.report_id]), 1);
    assert!(!report_file(&dir, &other.report_id).exists());
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn never_consent_blocks_writes_and_deletes_pending() {
    let _guard = consent_lock();
    let dir = temp_dir("never-blocks");
    let store = CrashStore::new(&dir);

    set_crash_consent(CrashReportsConsent::Ask);
    let r1 = fixed_report("c1111111-1111-4111-8111-111111111111", NOW - 60);
    assert!(store.save_report(&r1));
    assert_eq!(store.pending_reports_at(NOW).len(), 1);

    set_crash_consent(CrashReportsConsent::Never);
    let r2 = fixed_report("c2222222-2222-4222-8222-222222222222", NOW - 30);
    assert!(!store.save_report(&r2), "Never consent must block new writes");
    assert_eq!(store.delete_all(), 1);
    assert!(store.pending_reports_at(NOW).is_empty());
    let _ = std::fs::remove_dir_all(&dir);
}
