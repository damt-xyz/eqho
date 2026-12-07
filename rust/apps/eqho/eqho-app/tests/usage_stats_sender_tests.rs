//! Integration tests for Eqho's anonymous daily summary sender against a local
//! `127.0.0.1` mock HTTP server (zero real network traffic).
#![allow(clippy::unwrap_used, clippy::expect_used)]

use std::collections::BTreeMap;
use std::io::{Read, Write};
use std::net::{TcpListener, TcpStream};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU16, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::{Duration, Instant};

use damt_platform::{Clock, SystemClock};
use eqho_app::usage_stats::{
    AttemptOutcome, DailyCounters, RECORD_FILE_NAME, SenderConfig, UsageStats, UsageStatsRecord,
    daily_event_uuid, enabled_event_uuid,
};
use eqho_core::modelpick::HardwareTier;
use eqho_core::settings::Settings;
use eqho_engine::DictationSessionStats;
use jiff::ToSpan;
use jiff::civil::Date;
use jiff::tz::TimeZone;
use serde_json::{Value, json};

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
    delay_ms: Arc<AtomicU64>,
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
        let delay_ms = Arc::new(AtomicU64::new(0));
        {
            let requests = Arc::clone(&requests);
            let status = Arc::clone(&status);
            let delay_ms = Arc::clone(&delay_ms);
            thread::Builder::new()
                .name("eqho-mock-usage".to_owned())
                .spawn(move || serve(listener, requests, status, delay_ms))
                .expect("spawn mock server thread");
        }
        Self {
            endpoint: format!("http://{addr}"),
            requests,
            status,
            delay_ms,
        }
    }

    fn set_status(&self, status: u16) {
        self.status.store(status, Ordering::Relaxed);
    }

    fn set_delay_ms(&self, delay_ms: u64) {
        self.delay_ms.store(delay_ms, Ordering::Relaxed);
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
    delay_ms: Arc<AtomicU64>,
) {
    for stream in listener.incoming() {
        let Ok(mut stream) = stream else { continue };
        let Some(request) = read_request(&mut stream) else {
            continue;
        };
        if let Ok(mut requests) = requests.lock() {
            requests.push(request);
        }
        let delay = delay_ms.load(Ordering::Relaxed);
        if delay > 0 {
            thread::sleep(Duration::from_millis(delay));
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

#[derive(Debug)]
struct StepClock {
    current: Mutex<jiff::ZonedDateTime>,
}

impl StepClock {
    fn at(date: Date) -> Self {
        let zdt = date
            .to_datetime(jiff::civil::time(12, 0, 0, 0))
            .to_zoned_datetime(TimeZone::system())
            .expect("valid local datetime");
        Self {
            current: Mutex::new(zdt),
        }
    }

    fn set_date(&self, date: Date) {
        let zdt = date
            .to_datetime(jiff::civil::time(12, 0, 0, 0))
            .to_zoned_datetime(TimeZone::system())
            .expect("valid local datetime");
        *self.current.lock().unwrap() = zdt;
    }
}

impl Clock for StepClock {
    fn now(&self) -> jiff::ZonedDateTime {
        self.current.lock().unwrap().clone()
    }
}

fn temp_dir(tag: &str) -> PathBuf {
    let dir = std::env::temp_dir().join(format!(
        "eqho-usage-stats-test-{}-{}",
        tag,
        std::process::id()
    ));
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::create_dir_all(&dir).expect("create temp dir");
    dir
}

fn manager_for(dir: &Path, server: &MockServer) -> UsageStats {
    let config = SenderConfig::for_tests(server.endpoint.clone());
    UsageStats::with_config(
        dir.to_path_buf(),
        Arc::new(SystemClock),
        HardwareTier::GpuHigh,
        config,
    )
}

fn today() -> Date {
    SystemClock
        .now()
        .timestamp()
        .to_zoned_datetime(TimeZone::system())
        .date()
}

fn record_path(dir: &Path) -> PathBuf {
    dir.join(RECORD_FILE_NAME)
}

fn load_record(dir: &Path) -> Option<UsageStatsRecord> {
    let raw = std::fs::read_to_string(record_path(dir)).ok()?;
    serde_json::from_str(&raw).ok()
}

fn write_record(dir: &Path, record: &UsageStatsRecord) {
    let json = serde_json::to_string_pretty(record).expect("serialize record");
    std::fs::write(record_path(dir), json.as_bytes()).expect("write record");
}

fn sample_counters(dictations: u32, active_seconds: u64) -> DailyCounters {
    let mut by_lang = BTreeMap::new();
    by_lang.insert("en".to_owned(), dictations);
    let mut by_model = BTreeMap::new();
    by_model.insert("large-v3-turbo-q5".to_owned(), dictations);
    DailyCounters {
        dictations,
        dictations_batch: dictations,
        dictations_live: 0,
        dictations_gpu: dictations,
        dictations_cpu: 0,
        dictations_proofread: dictations / 2,
        dictations_by_language: by_lang,
        dictations_by_model: by_model,
        paste_failed: 1,
        recovered: 1,
        models_downloaded: 1,
        active_seconds,
    }
}

#[test]
fn granted_consent_sends_enabled_plus_due_days_and_blocks_sentinels() {
    let dir = temp_dir("send-days");
    let server = MockServer::spawn();
    let manager = manager_for(&dir, &server);

    // Populate settings.json with personal sentinels that must NEVER reach the wire.
    let mut settings = Settings {
        analytics_enabled: true,
        hotkey: "ctrl+shift+f11".to_owned(),
        initial_prompt: "TopSecretVocabulary, PersonalClientName".to_owned(),
        model_dir: r"C:\Users\alice\PrivateSpeechModels".to_owned(),
        proofread_enabled: true,
        proofread_model: "qwen3-1.7b".to_owned(),
        ..Settings::default()
    };
    settings
        .replacements
        .insert("myiban".to_owned(), "DE89-SECRET-IBAN".to_owned());
    settings
        .paste_rules
        .insert("SecretBankingApp.exe".to_owned(), "typing".to_owned());
    settings
        .save_to_path(&dir.join("settings.json"))
        .expect("save settings");

    let today = today();
    let opted_in = today.checked_sub(3.days()).unwrap();
    let day_before_yesterday = today.checked_sub(2.days()).unwrap();
    let yesterday = today.checked_sub(1.days()).unwrap();
    let install_id = "11111111-1111-4111-8111-111111111111";

    manager.apply_consent(true);
    let mut days = BTreeMap::new();
    days.insert(opted_in, sample_counters(99, 9999));
    days.insert(day_before_yesterday, sample_counters(6, 300));
    days.insert(yesterday, sample_counters(10, 600));
    days.insert(today, sample_counters(88, 8888));
    write_record(
        &dir,
        &UsageStatsRecord {
            schema_version: 1,
            install_id: install_id.to_owned(),
            opted_in_date: opted_in,
            last_sent_date: None,
            enabled_event_sent: false,
            days,
        },
    );

    assert_eq!(manager.attempt(), AttemptOutcome::Sent);

    let recorded = server.recorded();
    assert_eq!(recorded.len(), 1, "exactly one batch POST");
    let req = &recorded[0];
    assert_eq!(req.method, "POST");
    assert_eq!(req.path, "/batch/");

    let body = req.json_body();
    assert_eq!(body["api_key"], json!("phc_test"));
    let batch = body["batch"].as_array().cloned().unwrap_or_default();
    assert_eq!(batch.len(), 3, "usage_stats_enabled + two full past days");

    assert_eq!(batch[0]["event"], json!("usage_stats_enabled"));
    assert_eq!(batch[0]["uuid"], json!(enabled_event_uuid(install_id)));
    assert_eq!(batch[0]["timestamp"], format!("{opted_in}T12:00:00Z"));
    assert_eq!(batch[0]["distinct_id"], json!(install_id));
    assert_eq!(batch[0]["properties"]["$lib"], json!("eqho"));
    assert_eq!(batch[0]["properties"]["$process_person_profile"], json!(false));
    assert_eq!(batch[0]["properties"]["$geoip_disable"], json!(true));

    assert_eq!(batch[1]["event"], json!("daily_summary"));
    assert_eq!(
        batch[1]["uuid"],
        json!(daily_event_uuid(install_id, day_before_yesterday))
    );
    assert_eq!(
        batch[1]["timestamp"],
        format!("{day_before_yesterday}T12:00:00Z")
    );
    assert_eq!(batch[1]["properties"]["dictations"], json!(6));
    assert_eq!(batch[1]["properties"]["dictations_proofread"], json!(3));
    assert_eq!(batch[1]["properties"]["active_minutes"], json!(5));
    assert_eq!(batch[1]["properties"]["hardware_tier"], json!("gpu_high"));
    assert_eq!(batch[1]["properties"]["proofread_enabled"], json!(true));
    assert_eq!(batch[1]["properties"]["proofread_model"], json!("qwen3-1.7b"));
    assert_eq!(batch[1]["properties"]["days_since_opt_in"], json!(1));

    assert_eq!(batch[2]["event"], json!("daily_summary"));
    assert_eq!(batch[2]["uuid"], json!(daily_event_uuid(install_id, yesterday)));
    assert_eq!(batch[2]["timestamp"], format!("{yesterday}T12:00:00Z"));
    assert_eq!(batch[2]["properties"]["dictations"], json!(10));
    assert_eq!(batch[2]["properties"]["active_minutes"], json!(10));
    assert_eq!(batch[2]["properties"]["days_since_opt_in"], json!(2));

    let raw_lower = req.body.to_ascii_lowercase();
    for forbidden in [
        "topsecretvocabulary",
        "personalclientname",
        "de89-secret-iban",
        "secretbankingapp",
        "privatespeechmodels",
        "ctrl+shift+f11",
    ] {
        assert!(
            !raw_lower.contains(forbidden),
            "sensitive sentinel {forbidden:?} leaked onto the wire"
        );
    }

    let updated = load_record(&dir).expect("record persisted");
    assert!(updated.enabled_event_sent);
    assert_eq!(updated.last_sent_date, Some(yesterday));
    assert!(!updated.days.contains_key(&day_before_yesterday));
    assert!(!updated.days.contains_key(&yesterday));
    assert!(updated.days.contains_key(&today));

    assert_eq!(manager.attempt(), AttemptOutcome::NothingDue);
    assert_eq!(server.count(), 1);
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn live_recording_api_accumulates_full_day_and_prunes_after_send() {
    let dir = temp_dir("live-recording");
    let server = MockServer::spawn();
    let day0 = jiff::civil::date(2026, 11, 10);
    let day1 = jiff::civil::date(2026, 11, 11);
    let day2 = jiff::civil::date(2026, 11, 12);
    let clock = Arc::new(StepClock::at(day0));
    let manager = UsageStats::with_config(
        dir.clone(),
        clock.clone(),
        HardwareTier::CpuFast,
        SenderConfig::for_tests(server.endpoint.clone()),
    );

    manager.apply_consent(true);
    // Activity on day 0 (opt-in day) is never recorded into sendable day buckets.
    manager.record_dictation(&DictationSessionStats {
        delivery_mode: "batch".to_owned(),
        used_gpu: false,
        proofread: false,
        language: "en".to_owned(),
        model: "small.en-q5".to_owned(),
        paste_failed: false,
        duration_secs: 45.0,
    });
    assert!(load_record(&dir).unwrap().days.is_empty());

    // Advance to day 1 (first full day after opt-in).
    clock.set_date(day1);
    manager.record_dictation(&DictationSessionStats {
        delivery_mode: "batch".to_owned(),
        used_gpu: false,
        proofread: true,
        language: "en".to_owned(),
        model: "small.en-q5".to_owned(),
        paste_failed: false,
        duration_secs: 30.0,
    });
    manager.record_dictation(&DictationSessionStats {
        delivery_mode: "live".to_owned(),
        used_gpu: true,
        proofread: false,
        language: "bg".to_owned(),
        model: "large-v3-turbo".to_owned(),
        paste_failed: true,
        duration_secs: 50.0,
    });
    manager.record_recovered();
    manager.record_model_downloaded();
    manager.record_active_seconds(100); // total 180s = 3 minutes

    // On day 1 itself, day 1 is still running so only usage_stats_enabled is due.
    assert_eq!(manager.attempt(), AttemptOutcome::Sent);
    let b0 = server.recorded()[0].json_body();
    assert_eq!(b0["batch"].as_array().unwrap().len(), 1);
    assert_eq!(b0["batch"][0]["event"], json!("usage_stats_enabled"));

    // Advance to day 2: now day 1 is a complete full day and gets sent cleanly.
    clock.set_date(day2);
    assert_eq!(manager.attempt(), AttemptOutcome::Sent);
    let b1 = server.recorded()[1].json_body();
    let events = b1["batch"].as_array().unwrap();
    assert_eq!(events.len(), 1);
    assert_eq!(events[0]["event"], json!("daily_summary"));
    let p = &events[0]["properties"];
    assert_eq!(p["dictations"], json!(2));
    assert_eq!(p["dictations_batch"], json!(1));
    assert_eq!(p["dictations_live"], json!(1));
    assert_eq!(p["dictations_gpu"], json!(1));
    assert_eq!(p["dictations_cpu"], json!(1));
    assert_eq!(p["dictations_proofread"], json!(1));
    assert_eq!(p["dictations_by_language"]["en"], json!(1));
    assert_eq!(p["dictations_by_language"]["bg"], json!(1));
    assert_eq!(p["dictations_by_model"]["small.en-q5"], json!(1));
    assert_eq!(p["dictations_by_model"]["large-v3-turbo"], json!(1));
    assert_eq!(p["paste_failed"], json!(1));
    assert_eq!(p["recovered"], json!(1));
    assert_eq!(p["models_downloaded"], json!(1));
    assert_eq!(p["active_minutes"], json!(3));
    assert_eq!(p["hardware_tier"], json!("cpu_fast"));

    // Day 1 bucket was pruned from disk after server accepted it.
    assert!(load_record(&dir).unwrap().days.is_empty());
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn server_error_500_retries_later_without_advancing() {
    let dir = temp_dir("retry-500");
    let server = MockServer::spawn_with_status(500);
    let manager = manager_for(&dir, &server);
    manager.apply_consent(true);

    assert_eq!(manager.attempt(), AttemptOutcome::RetryLater);
    assert_eq!(server.count(), 1);
    let record = load_record(&dir).expect("record exists");
    assert!(!record.enabled_event_sent);
    assert_eq!(record.last_sent_date, None);

    server.set_status(200);
    assert_eq!(manager.attempt(), AttemptOutcome::Sent);
    assert_eq!(server.count(), 2);
    assert!(load_record(&dir).unwrap().enabled_event_sent);
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn client_error_400_stops_sender_for_run_and_logs_once_without_secrets() {
    let dir = temp_dir("stop-400");
    let server = MockServer::spawn_with_status(400);
    let manager = manager_for(&dir, &server);
    manager.apply_consent(true);

    assert_eq!(manager.attempt(), AttemptOutcome::RejectedClient);
    assert_eq!(server.count(), 1);
    assert!(!load_record(&dir).unwrap().enabled_event_sent);

    let shared = Arc::new(manager);
    let log = damt_app::ErrorLog::new(dir.clone(), "eqho-test");
    let _handle = shared.start_sender(log.clone());
    let start = Instant::now();
    while server.count() < 2 && start.elapsed() < Duration::from_secs(5) {
        thread::sleep(Duration::from_millis(50));
    }
    let reached = server.count();
    thread::sleep(Duration::from_millis(500));
    assert_eq!(reached, 2);
    assert_eq!(server.count(), 2, "sender thread stopped after HTTP 4xx");

    let logged = std::fs::read_to_string(log.path()).expect("error log written");
    assert_eq!(logged.matches("HTTP 4xx").count(), 1);
    assert!(logged.contains("usage_stats"));
    assert!(!logged.contains("phc_"), "API key never logged");
    assert!(!logged.contains("distinct_id"), "event payload never logged");
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn request_times_out_as_retry_later() {
    let dir = temp_dir("timeout");
    let server = MockServer::spawn_with_status(200);
    server.set_delay_ms(3500);
    let mut config = SenderConfig::for_tests(server.endpoint.clone());
    config.request_timeout = Duration::from_secs(1);
    let manager = UsageStats::with_config(
        dir.clone(),
        Arc::new(SystemClock),
        HardwareTier::GpuMid,
        config,
    );
    manager.apply_consent(true);

    let started = Instant::now();
    assert_eq!(manager.attempt(), AttemptOutcome::RetryLater);
    assert!(started.elapsed() < Duration::from_secs(3));
    assert!(!load_record(&dir).unwrap().enabled_event_sent);
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn consent_on_creates_record_and_off_deletes_id_and_pending_days() {
    let dir = temp_dir("consent-file");
    let server = MockServer::spawn();
    let manager = manager_for(&dir, &server);

    assert!(!manager.is_enabled());
    assert_eq!(manager.attempt(), AttemptOutcome::NothingDue);
    assert_eq!(server.count(), 0);

    manager.apply_consent(true);
    let first = load_record(&dir).expect("record created on consent");
    assert!(eqho_app::posthog::is_valid_uuid(&first.install_id));
    assert_eq!(first.opted_in_date, today());

    manager.apply_consent(false);
    assert!(load_record(&dir).is_none(), "turning off deletes usage-stats.json");
    assert_eq!(manager.attempt(), AttemptOutcome::NothingDue);
    assert_eq!(server.count(), 0);

    manager.apply_consent(true);
    let second = load_record(&dir).expect("fresh record after re-enabling");
    assert_ne!(second.install_id, first.install_id);
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn fresh_opt_in_sends_only_enabled_event_on_day_zero() {
    let dir = temp_dir("day-zero");
    let server = MockServer::spawn();
    let manager = manager_for(&dir, &server);
    manager.apply_consent(true);

    assert_eq!(manager.attempt(), AttemptOutcome::Sent);
    let body = server.recorded()[0].json_body();
    let batch = body["batch"].as_array().cloned().unwrap_or_default();
    assert_eq!(batch.len(), 1);
    assert_eq!(batch[0]["event"], json!("usage_stats_enabled"));

    assert_eq!(manager.attempt(), AttemptOutcome::NothingDue);
    assert_eq!(server.count(), 1);
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn keyless_build_is_completely_inert() {
    let dir = temp_dir("no-key");
    let server = MockServer::spawn();
    let mut config = SenderConfig::for_tests(server.endpoint.clone());
    config.api_key = None;
    let manager = UsageStats::with_config(
        dir.clone(),
        Arc::new(SystemClock),
        HardwareTier::CpuFast,
        config,
    );

    assert!(!manager.is_available());
    manager.apply_consent(true);
    let log = damt_app::ErrorLog::new(dir.clone(), "eqho-test");
    let handle = Arc::new(manager.clone()).start_sender(log);
    handle.wake();
    assert_eq!(manager.attempt(), AttemptOutcome::NothingDue);
    thread::sleep(Duration::from_millis(250));
    assert_eq!(server.count(), 0);

    if eqho_app::usage_stats::build_key().is_none() {
        assert!(
            UsageStats::from_build(dir.clone(), Arc::new(SystemClock), HardwareTier::CpuFast)
                .is_none()
        );
    }
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn usage_stats_never_writes_settings_json() {
    let dir = temp_dir("no-settings-writes");
    let server = MockServer::spawn();
    let manager = manager_for(&dir, &server);

    manager.apply_consent(true);
    assert!(!dir.join("settings.json").exists());
    manager.apply_consent(false);
    assert!(!dir.join("settings.json").exists());
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn decline_during_inflight_post_does_not_advance_or_recreate_record() {
    let dir = temp_dir("inflight-decline");
    let server = MockServer::spawn();
    server.set_delay_ms(1200);
    let manager = manager_for(&dir, &server);
    manager.apply_consent(true);
    let snapshot_id = load_record(&dir).unwrap().install_id;

    let sender = Arc::new(manager.clone());
    let attempt_sender = Arc::clone(&sender);
    let handle = thread::spawn(move || attempt_sender.attempt());

    thread::sleep(Duration::from_millis(300));
    let t0 = Instant::now();
    sender.apply_consent(false);
    assert!(
        t0.elapsed() < Duration::from_millis(800),
        "apply_consent must not block on in-flight HTTP"
    );

    assert_eq!(handle.join().unwrap(), AttemptOutcome::Sent);
    assert!(!manager.is_enabled());
    assert!(load_record(&dir).is_none());

    manager.apply_consent(true);
    let fresh = load_record(&dir).unwrap();
    assert_ne!(fresh.install_id, snapshot_id);
    assert!(!fresh.enabled_event_sent);
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn https_connection_drop_returns_retry_later_without_panicking() {
    let listener = TcpListener::bind("127.0.0.1:0").expect("bind https mock");
    let addr = listener.local_addr().unwrap();
    thread::Builder::new()
        .name("eqho-https-drop".to_owned())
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
    let manager = UsageStats::with_config(
        dir.clone(),
        Arc::new(SystemClock),
        HardwareTier::GpuHigh,
        config,
    );
    manager.apply_consent(true);
    assert_eq!(manager.attempt(), AttemptOutcome::RetryLater);
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn sender_loop_retries_5xx_on_next_slot() {
    let dir = temp_dir("loop-500");
    let server = MockServer::spawn_with_status(500);
    let mut config = SenderConfig::for_tests(server.endpoint.clone());
    config.initial_delay = Duration::from_millis(150);
    config.retry_delay = Duration::from_millis(150);
    let manager = Arc::new(UsageStats::with_config(
        dir.clone(),
        Arc::new(SystemClock),
        HardwareTier::GpuHigh,
        config,
    ));
    manager.apply_consent(true);

    let log = damt_app::ErrorLog::new(dir.clone(), "eqho-test");
    let _handle = manager.start_sender(log.clone());
    let start = Instant::now();
    while server.count() < 3 && start.elapsed() < Duration::from_secs(5) {
        thread::sleep(Duration::from_millis(25));
    }
    assert!(server.count() >= 3);
    assert!(!load_record(&dir).unwrap().enabled_event_sent);
    let logged = std::fs::read_to_string(log.path()).unwrap_or_default();
    assert!(!logged.contains("HTTP 4xx"));
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn waking_sender_beats_initial_delay() {
    let dir = temp_dir("wake-early");
    let server = MockServer::spawn();
    let mut config = SenderConfig::for_tests(server.endpoint.clone());
    config.initial_delay = Duration::from_secs(30);
    config.retry_delay = Duration::from_secs(30);
    let manager = Arc::new(UsageStats::with_config(
        dir.clone(),
        Arc::new(SystemClock),
        HardwareTier::GpuHigh,
        config,
    ));
    manager.apply_consent(true);

    let log = damt_app::ErrorLog::new(dir.clone(), "eqho-test");
    let sender = manager.start_sender(log);
    eqho_app::usage_stats::install(Arc::clone(&manager), sender);
    let start = Instant::now();
    eqho_app::usage_stats::wake_sender();
    while server.count() < 1 && start.elapsed() < Duration::from_secs(3) {
        thread::sleep(Duration::from_millis(25));
    }
    assert!(server.count() >= 1);
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn corrupt_record_is_recovered_on_next_consent_apply() {
    let dir = temp_dir("corrupt-record");
    let server = MockServer::spawn();
    let manager = manager_for(&dir, &server);
    manager.apply_consent(true);
    std::fs::write(record_path(&dir), b"{ invalid json").unwrap();

    assert_eq!(manager.attempt(), AttemptOutcome::NothingDue);
    assert_eq!(server.count(), 0);

    manager.apply_consent(true);
    assert!(!load_record(&dir).unwrap().enabled_event_sent);
    assert_eq!(manager.attempt(), AttemptOutcome::Sent);
    assert_eq!(server.count(), 1);
    assert!(load_record(&dir).unwrap().enabled_event_sent);
    let _ = std::fs::remove_dir_all(&dir);
}
