//! Shared PostHog `/batch/` transport and RFC 4122 UUID helpers for Eqho.
//!
//! Both `usage_stats` (daily summaries) and `crash_sender` (opt-in crash reports) post
//! through this single module so endpoint resolution, API key handling, timeouts, TLS
//! verification, and status classification behave identically everywhere.
//!
//! Transport uses zero extra HTTP/TLS crates:
//! - Windows: native `WinHttp` (`WINHTTP_FLAG_SECURE` with HTTPS-to-HTTP redirect blocking).
//! - Linux / macOS: stdin-piped `curl` (so the API key never appears in process arguments).

use std::collections::hash_map::RandomState;
use std::fmt::Write as _;
use std::hash::{BuildHasher, Hasher};
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::thread::JoinHandle;
use std::time::Duration;

use serde::Serialize;

/// Build-time PostHog project API key (`phc_...`). `None` or empty disables all sending.
pub const BUILD_KEY: Option<&str> = option_env!("EQHO_POSTHOG_KEY");

/// Optional build-time override of the capture endpoint base URL. Defaults to [`DEFAULT_ENDPOINT`].
pub const BUILD_HOST: Option<&str> = option_env!("EQHO_POSTHOG_HOST");

/// Default capture endpoint (PostHog EU Cloud).
pub const DEFAULT_ENDPOINT: &str = "https://eu.i.posthog.com";

/// Delay from app start to the first background send attempt.
pub const INITIAL_DELAY: Duration = Duration::from_secs(60);

/// Delay between background send attempts while Eqho runs.
pub const RETRY_DELAY: Duration = Duration::from_secs(60 * 60);

/// Whole-request timeout for one batch POST.
pub const REQUEST_TIMEOUT: Duration = Duration::from_secs(15);

/// RFC 4122 DNS namespace UUID (`6ba7b810-9dad-11d1-80b4-00c04fd430c8`).
pub const NAMESPACE_DNS: [u8; 16] = [
    0x6b, 0xa7, 0xb8, 0x10, 0x9d, 0xad, 0x11, 0xd1, 0x80, 0xb4, 0x00, 0xc0, 0x4f, 0xd4, 0x30, 0xc8,
];

/// Debug/test-only endpoint override (`EQHO_STATS_ENDPOINT`). Release builds ignore it.
#[cfg(debug_assertions)]
const ENDPOINT_OVERRIDE_VAR: &str = "EQHO_STATS_ENDPOINT";

static UUID_FALLBACK_SEQ: AtomicU64 = AtomicU64::new(1);

/// Returns the build-time PostHog project API key, or `None` when the build has none.
#[must_use]
pub fn build_key() -> Option<&'static str> {
    BUILD_KEY.map(str::trim).filter(|key| !key.is_empty())
}

/// Returns `true` when this build was compiled with a PostHog project API key.
#[must_use]
pub fn is_available() -> bool {
    build_key().is_some()
}

/// Returns the capture endpoint base URL for this build: the debug-only override when set,
/// else the build host, else [`DEFAULT_ENDPOINT`].
#[must_use]
pub fn build_endpoint() -> String {
    #[cfg(debug_assertions)]
    if let Some(overridden) = std::env::var(ENDPOINT_OVERRIDE_VAR)
        .ok()
        .filter(|value| !value.trim().is_empty())
    {
        return overridden.trim().trim_end_matches('/').to_owned();
    }
    endpoint_from_host(build_key().is_some(), BUILD_HOST)
}

fn endpoint_from_host(has_key: bool, build_host: Option<&str>) -> String {
    let host = if has_key {
        build_host
            .map(str::trim)
            .filter(|host| !host.is_empty())
            .unwrap_or(DEFAULT_ENDPOINT)
    } else {
        DEFAULT_ENDPOINT
    };
    host.trim_end_matches('/').to_owned()
}

/// HTTP-client configuration for a batch sender.
#[derive(Debug, Clone)]
pub struct SenderConfig {
    /// PostHog project write-only API key (`phc_...`). `None` disables the feature.
    pub api_key: Option<String>,
    /// Capture endpoint base URL, e.g. `https://eu.i.posthog.com`.
    pub endpoint: String,
    pub request_timeout: Duration,
    pub initial_delay: Duration,
    pub retry_delay: Duration,
}

impl SenderConfig {
    /// Test-friendly configuration targeting a local mock endpoint with fast cadence.
    #[must_use]
    pub fn for_tests(endpoint: String) -> Self {
        Self {
            api_key: Some("phc_test".to_owned()),
            endpoint,
            request_timeout: Duration::from_secs(2),
            initial_delay: Duration::from_millis(200),
            retry_delay: Duration::from_millis(200),
        }
    }
}

impl Default for SenderConfig {
    fn default() -> Self {
        Self {
            api_key: build_key().map(str::to_owned),
            endpoint: build_endpoint(),
            request_timeout: REQUEST_TIMEOUT,
            initial_delay: INITIAL_DELAY,
            retry_delay: RETRY_DELAY,
        }
    }
}

/// PostHog batch capture request body: `{"api_key": ..., "batch": [...]}`.
#[derive(Debug, Serialize)]
pub struct Batch<'a> {
    pub api_key: &'a str,
    pub batch: &'a [serde_json::Value],
}

/// Result of one `/batch/` POST.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SubmitOutcome {
    /// HTTP 2xx: the server accepted the batch.
    Accepted,
    /// HTTP 4xx: the server rejected the batch; stop sending for this run.
    RejectedClient,
    /// Network error, timeout, or HTTP 5xx: keep pending data and retry later.
    RetryLater,
}

/// Handle for a background sender thread. Dropping it signals the thread to stop.
#[derive(Debug)]
pub struct SenderHandle {
    stop: Arc<AtomicBool>,
    thread: Option<JoinHandle<()>>,
}

impl SenderHandle {
    pub(crate) fn new(stop: Arc<AtomicBool>, thread: Option<JoinHandle<()>>) -> Self {
        Self { stop, thread }
    }

    /// Wakes the sender thread early (for example right after consent or Send approval).
    pub fn wake(&self) {
        if let Some(thread) = &self.thread {
            thread.thread().unpark();
        }
    }

    /// Signals the thread to stop without blocking app exit.
    pub fn stop(&self) {
        self.stop.store(true, Ordering::Relaxed);
        self.wake();
    }
}

impl Drop for SenderHandle {
    fn drop(&mut self) {
        self.stop();
    }
}

// --- RFC 4122 UUID v4 & UUID v5 (SHA-1) without extra crate dependencies ---

/// Formats 16 UUID bytes into lowercase canonical `8-4-4-4-12` hex.
#[must_use]
pub fn format_uuid(bytes: &[u8; 16]) -> String {
    let mut out = String::with_capacity(36);
    for (idx, b) in bytes.iter().enumerate() {
        if matches!(idx, 4 | 6 | 8 | 10) {
            out.push('-');
        }
        let _ = write!(&mut out, "{b:02x}");
    }
    out
}

/// Returns `true` when `raw` matches canonical `8-4-4-4-12` hexadecimal UUID syntax.
#[must_use]
pub fn is_valid_uuid(raw: &str) -> bool {
    let bytes = raw.as_bytes();
    if bytes.len() != 36 {
        return false;
    }
    for (idx, &b) in bytes.iter().enumerate() {
        if matches!(idx, 8 | 13 | 18 | 23) {
            if b != b'-' {
                return false;
            }
        } else if !b.is_ascii_hexdigit() {
            return false;
        }
    }
    true
}

/// Generates a random RFC 4122 UUID v4 using OS randomness (with an entropy fallback).
#[must_use]
pub fn uuid_v4() -> String {
    let mut bytes = [0u8; 16];
    if !fill_os_random(&mut bytes) {
        fill_fallback_random(&mut bytes);
    }
    bytes[6] = (bytes[6] & 0x0F) | 0x40;
    bytes[8] = (bytes[8] & 0x3F) | 0x80;
    format_uuid(&bytes)
}

#[cfg(windows)]
fn fill_os_random(out: &mut [u8; 16]) -> bool {
    use windows::Win32::Security::Cryptography::{
        BCRYPT_USE_SYSTEM_PREFERRED_RNG, BCryptGenRandom,
    };

    // SAFETY: `out` is a valid writable 16-byte buffer; `BCRYPT_USE_SYSTEM_PREFERRED_RNG`
    // requests the OS CSPRNG without an explicit algorithm handle.
    unsafe { BCryptGenRandom(None, out, BCRYPT_USE_SYSTEM_PREFERRED_RNG).is_ok() }
}

#[cfg(unix)]
fn fill_os_random(out: &mut [u8; 16]) -> bool {
    use std::fs::File;
    use std::io::Read;

    let Ok(mut file) = File::open("/dev/urandom") else {
        return false;
    };
    file.read_exact(out).is_ok()
}

#[cfg(not(any(windows, unix)))]
fn fill_os_random(_out: &mut [u8; 16]) -> bool {
    false
}

fn fill_fallback_random(bytes: &mut [u8; 16]) {
    let nanos = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0);
    let pid = u64::from(std::process::id());
    let seq = UUID_FALLBACK_SEQ.fetch_add(1, Ordering::Relaxed);

    let mut h1 = RandomState::new().build_hasher();
    h1.write_u128(nanos);
    h1.write_u64(pid);
    h1.write_u64(seq);
    let hi = h1.finish();

    let mut h2 = RandomState::new().build_hasher();
    h2.write_u64(hi.rotate_left(17));
    h2.write_u64(seq.wrapping_mul(0x9E37_79B9_7F4A_7C15));
    let lo = h2.finish();

    bytes[..8].copy_from_slice(&hi.to_le_bytes());
    bytes[8..].copy_from_slice(&lo.to_le_bytes());
}

/// Computes an RFC 4122 deterministic UUID v5 (SHA-1) as raw 16 bytes.
#[must_use]
pub fn uuid_v5_bytes(namespace: &[u8; 16], name: &[u8]) -> [u8; 16] {
    let mut input = Vec::with_capacity(16 + name.len());
    input.extend_from_slice(namespace);
    input.extend_from_slice(name);
    let digest = sha1_digest(&input);
    let mut out = [0u8; 16];
    out.copy_from_slice(&digest[..16]);
    out[6] = (out[6] & 0x0F) | 0x50;
    out[8] = (out[8] & 0x3F) | 0x80;
    out
}

/// Computes an RFC 4122 deterministic UUID v5 (SHA-1) as canonical lowercase text.
#[must_use]
pub fn uuid_v5(namespace: &[u8; 16], name: &[u8]) -> String {
    format_uuid(&uuid_v5_bytes(namespace, name))
}

/// Minimal FIPS 180-4 SHA-1 implementation solely for RFC 4122 UUID v5 deduplication IDs.
fn sha1_digest(data: &[u8]) -> [u8; 20] {
    let mut h0: u32 = 0x6745_2301;
    let mut h1: u32 = 0xEFCD_AB89;
    let mut h2: u32 = 0x98BA_DCFE;
    let mut h3: u32 = 0x1032_5476;
    let mut h4: u32 = 0xC3D2_E1F0;

    let bit_len = (data.len() as u64).wrapping_mul(8);
    let mut msg = Vec::with_capacity(data.len() + 72);
    msg.extend_from_slice(data);
    msg.push(0x80);
    while (msg.len() % 64) != 56 {
        msg.push(0);
    }
    msg.extend_from_slice(&bit_len.to_be_bytes());

    for chunk in msg.chunks_exact(64) {
        let mut w = [0u32; 80];
        for (i, word) in chunk.chunks_exact(4).enumerate() {
            w[i] = u32::from_be_bytes([word[0], word[1], word[2], word[3]]);
        }
        for i in 16..80 {
            w[i] = (w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16]).rotate_left(1);
        }

        let mut a = h0;
        let mut b = h1;
        let mut c = h2;
        let mut d = h3;
        let mut e = h4;

        for (i, &wi) in w.iter().enumerate() {
            let (f, k) = match i {
                0..=19 => ((b & c) | ((!b) & d), 0x5A82_7999),
                20..=39 => (b ^ c ^ d, 0x6ED9_EBA1),
                40..=59 => ((b & c) | (b & d) | (c & d), 0x8F1B_BCDC),
                _ => (b ^ c ^ d, 0xCA62_C1D6),
            };
            let temp = a
                .rotate_left(5)
                .wrapping_add(f)
                .wrapping_add(e)
                .wrapping_add(k)
                .wrapping_add(wi);
            e = d;
            d = c;
            c = b.rotate_left(30);
            b = a;
            a = temp;
        }

        h0 = h0.wrapping_add(a);
        h1 = h1.wrapping_add(b);
        h2 = h2.wrapping_add(c);
        h3 = h3.wrapping_add(d);
        h4 = h4.wrapping_add(e);
    }

    let mut out = [0u8; 20];
    out[0..4].copy_from_slice(&h0.to_be_bytes());
    out[4..8].copy_from_slice(&h1.to_be_bytes());
    out[8..12].copy_from_slice(&h2.to_be_bytes());
    out[12..16].copy_from_slice(&h3.to_be_bytes());
    out[16..20].copy_from_slice(&h4.to_be_bytes());
    out
}

// --- Endpoint parsing and HTTP POST /batch/ ---

#[derive(Debug, Clone, PartialEq, Eq)]
struct ParsedBatchTarget {
    is_https: bool,
    host: String,
    port: u16,
    path: String,
    full_url: String,
}

fn parse_batch_target(endpoint: &str, allow_local_http: bool) -> Option<ParsedBatchTarget> {
    let trimmed = endpoint.trim().trim_end_matches('/');
    let (is_https, rest) = if let Some(r) = trimmed.strip_prefix("https://") {
        (true, r)
    } else if allow_local_http {
        (false, trimmed.strip_prefix("http://")?)
    } else {
        return None;
    };

    if rest.is_empty()
        || rest.contains('@')
        || rest.chars().any(|c| c.is_whitespace() || c.is_control())
    {
        return None;
    }

    let (authority, base_path) = match rest.find('/') {
        Some(idx) => (&rest[..idx], &rest[idx..]),
        None => (rest, ""),
    };
    if authority.is_empty() || authority.starts_with('[') {
        return None;
    }

    let default_port = if is_https { 443 } else { 80 };
    let (host_raw, port) = match authority.rsplit_once(':') {
        Some((h, p)) => (h, p.parse::<u16>().ok()?),
        None => (authority, default_port),
    };
    let host = host_raw.to_ascii_lowercase();
    if host.is_empty() {
        return None;
    }

    let is_loopback = host == "127.0.0.1" || host == "localhost";
    if is_https {
        if !allow_local_http && (!host.contains('.') || is_disallowed_public_host(&host)) {
            return None;
        }
    } else if !is_loopback {
        // Plain HTTP is strictly limited to local loopback mock servers in debug/test builds.
        return None;
    }

    let clean_base = base_path.trim_end_matches('/');
    let path = format!("{clean_base}/batch/");
    let scheme = if is_https { "https" } else { "http" };
    let full_url = if port == default_port {
        format!("{scheme}://{host}{path}")
    } else {
        format!("{scheme}://{host}:{port}{path}")
    };

    Some(ParsedBatchTarget {
        is_https,
        host,
        port,
        path,
        full_url,
    })
}

fn is_disallowed_public_host(host: &str) -> bool {
    if host == "localhost" || host.ends_with(".localhost") || host.ends_with(".local") {
        return true;
    }
    let parts: Vec<&str> = host.split('.').collect();
    if parts.len() == 4
        && let (Ok(a), Ok(b), Ok(_c), Ok(_d)) = (
            parts[0].parse::<u8>(),
            parts[1].parse::<u8>(),
            parts[2].parse::<u8>(),
            parts[3].parse::<u8>(),
        )
    {
        return a == 0
            || a == 10
            || a == 127
            || (a == 169 && b == 254)
            || (a == 172 && (16..=31).contains(&b))
            || (a == 192 && b == 168);
    }
    false
}

const fn classify_http_status(status: u16) -> SubmitOutcome {
    if status >= 200 && status < 300 {
        SubmitOutcome::Accepted
    } else if status >= 400 && status < 500 {
        SubmitOutcome::RejectedClient
    } else {
        SubmitOutcome::RetryLater
    }
}

/// POSTs one batch to `{endpoint}/batch/` and classifies the outcome:
/// - HTTP 2xx => [`SubmitOutcome::Accepted`]
/// - HTTP 4xx => [`SubmitOutcome::RejectedClient`]
/// - Network error, timeout, or HTTP 5xx => [`SubmitOutcome::RetryLater`]
#[must_use]
pub fn post_batch(config: &SenderConfig, batch: &Batch<'_>) -> SubmitOutcome {
    let allow_local_http = cfg!(any(test, debug_assertions));
    let Some(target) = parse_batch_target(&config.endpoint, allow_local_http) else {
        return SubmitOutcome::RetryLater;
    };
    let Ok(body) = serde_json::to_string(batch) else {
        return SubmitOutcome::RejectedClient;
    };
    post_json_batch(&target, &body, config.request_timeout)
}

#[cfg(windows)]
fn post_json_batch(target: &ParsedBatchTarget, json_body: &str, timeout: Duration) -> SubmitOutcome {
    use std::ffi::c_void;
    use windows::Win32::Networking::WinHttp::{
        WINHTTP_ACCESS_TYPE_DEFAULT_PROXY, WINHTTP_FLAG_SECURE, WINHTTP_OPTION_REDIRECT_POLICY,
        WINHTTP_OPTION_REDIRECT_POLICY_DISALLOW_HTTPS_TO_HTTP, WINHTTP_QUERY_FLAG_NUMBER,
        WINHTTP_QUERY_STATUS_CODE, WinHttpCloseHandle, WinHttpConnect, WinHttpOpen,
        WinHttpOpenRequest, WinHttpQueryHeaders, WinHttpReceiveResponse, WinHttpSendRequest,
        WinHttpSetOption, WinHttpSetTimeouts,
    };
    use windows::core::PCWSTR;

    struct HInternetGuard(*mut c_void);
    impl Drop for HInternetGuard {
        fn drop(&mut self) {
            if !self.0.is_null() {
                // SAFETY: Valid WinHTTP handle owned exclusively by this guard.
                unsafe {
                    let _ = WinHttpCloseHandle(self.0);
                }
            }
        }
    }

    fn to_wide(s: &str) -> Vec<u16> {
        s.encode_utf16().chain(std::iter::once(0)).collect()
    }

    let timeout_ms = i32::try_from(timeout.as_millis().clamp(500, 60_000)).unwrap_or(15_000);
    let agent_w = to_wide(concat!("Eqho/", env!("EQHO_DISPLAY_VERSION")));
    let host_w = to_wide(&target.host);
    let path_w = to_wide(&target.path);
    let verb_w = to_wide("POST");
    let headers_w = to_wide("Content-Type: application/json\r\n");

    // SAFETY: Synchronous WinHTTP request using stack-owned wide buffers and RAII handle guards.
    unsafe {
        let session = HInternetGuard(WinHttpOpen(
            PCWSTR(agent_w.as_ptr()),
            WINHTTP_ACCESS_TYPE_DEFAULT_PROXY,
            PCWSTR::null(),
            PCWSTR::null(),
            0,
        ));
        if session.0.is_null() {
            return SubmitOutcome::RetryLater;
        }
        let redirect_policy: u32 = WINHTTP_OPTION_REDIRECT_POLICY_DISALLOW_HTTPS_TO_HTTP;
        let _ = WinHttpSetOption(
            Some(session.0),
            WINHTTP_OPTION_REDIRECT_POLICY,
            Some(&redirect_policy.to_ne_bytes()),
        );
        let _ = WinHttpSetTimeouts(session.0, timeout_ms, timeout_ms, timeout_ms, timeout_ms);

        let connect = HInternetGuard(WinHttpConnect(
            session.0,
            PCWSTR(host_w.as_ptr()),
            target.port,
            0,
        ));
        if connect.0.is_null() {
            return SubmitOutcome::RetryLater;
        }
        let flags = if target.is_https {
            WINHTTP_FLAG_SECURE
        } else {
            windows::Win32::Networking::WinHttp::WINHTTP_OPEN_REQUEST_FLAGS(0)
        };
        let request = HInternetGuard(WinHttpOpenRequest(
            connect.0,
            PCWSTR(verb_w.as_ptr()),
            PCWSTR(path_w.as_ptr()),
            PCWSTR::null(),
            PCWSTR::null(),
            std::ptr::null(),
            flags,
        ));
        if request.0.is_null() {
            return SubmitOutcome::RetryLater;
        }
        let body = json_body.as_bytes();
        let Ok(body_len) = u32::try_from(body.len()) else {
            return SubmitOutcome::RejectedClient;
        };
        let hdr_slice = &headers_w[..headers_w.len().saturating_sub(1)];
        if WinHttpSendRequest(
            request.0,
            Some(hdr_slice),
            Some(body.as_ptr().cast()),
            body_len,
            body_len,
            0,
        )
        .is_err()
        {
            return SubmitOutcome::RetryLater;
        }
        if WinHttpReceiveResponse(request.0, std::ptr::null_mut()).is_err() {
            return SubmitOutcome::RetryLater;
        }
        let mut status_code: u32 = 0;
        let mut status_len = u32::try_from(size_of::<u32>()).unwrap_or(4);
        if WinHttpQueryHeaders(
            request.0,
            WINHTTP_QUERY_STATUS_CODE | WINHTTP_QUERY_FLAG_NUMBER,
            PCWSTR::null(),
            Some((&mut status_code as *mut u32).cast()),
            &mut status_len,
            std::ptr::null_mut(),
        )
        .is_err()
        {
            return SubmitOutcome::RetryLater;
        }
        let Ok(status_u16) = u16::try_from(status_code) else {
            return SubmitOutcome::RetryLater;
        };
        classify_http_status(status_u16)
    }
}

#[cfg(not(windows))]
fn post_json_batch(target: &ParsedBatchTarget, json_body: &str, timeout: Duration) -> SubmitOutcome {
    use std::io::Write;
    use std::process::{Command, Stdio};

    let timeout_secs = timeout.as_secs().max(1).to_string();
    let proto_arg = if target.is_https { "=https" } else { "=http" };

    // Pipe payload over stdin so the PostHog key never appears in process command-line arguments.
    let Ok(mut child) = Command::new("curl")
        .args([
            "-sS",
            "--max-time",
            &timeout_secs,
            "--connect-timeout",
            &timeout_secs,
            "--proto",
            proto_arg,
            "-o",
            "/dev/null",
            "-w",
            "%{http_code}",
            "-H",
            "Content-Type: application/json",
            "--data-binary",
            "@-",
            &target.full_url,
        ])
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::null())
        .spawn()
    else {
        return SubmitOutcome::RetryLater;
    };

    if let Some(mut stdin) = child.stdin.take()
        && stdin.write_all(json_body.as_bytes()).is_err()
    {
        let _ = child.wait();
        return SubmitOutcome::RetryLater;
    }

    let Ok(output) = child.wait_with_output() else {
        return SubmitOutcome::RetryLater;
    };
    let status_text = String::from_utf8_lossy(&output.stdout);
    let Ok(status) = status_text.trim().parse::<u16>() else {
        return SubmitOutcome::RetryLater;
    };
    if status == 0 {
        return SubmitOutcome::RetryLater;
    }
    classify_http_status(status)
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    #[test]
    fn endpoint_core_treats_empty_host_as_unset() {
        assert_eq!(endpoint_from_host(true, None), DEFAULT_ENDPOINT);
        assert_eq!(endpoint_from_host(true, Some("")), DEFAULT_ENDPOINT);
        assert_eq!(endpoint_from_host(true, Some("   ")), DEFAULT_ENDPOINT);
        assert_eq!(
            endpoint_from_host(true, Some("https://eu.i.posthog.com")),
            "https://eu.i.posthog.com"
        );
        assert_eq!(
            endpoint_from_host(true, Some("  https://eu.i.posthog.com/  ")),
            "https://eu.i.posthog.com"
        );
        assert_eq!(
            endpoint_from_host(false, Some("https://example.com")),
            DEFAULT_ENDPOINT
        );
    }

    #[test]
    fn uuid_v4_is_valid_and_distinct() {
        let a = uuid_v4();
        let b = uuid_v4();
        assert_ne!(a, b);
        for id in [&a, &b] {
            assert!(is_valid_uuid(id), "invalid uuid {id}");
            let parts: Vec<&str> = id.split('-').collect();
            assert!(parts[2].starts_with('4'), "expected v4, got {id}");
            let variant = parts[3].chars().next().unwrap();
            assert!(
                matches!(variant, '8' | '9' | 'a' | 'b'),
                "expected RFC 4122 variant, got {id}"
            );
        }
    }

    #[test]
    fn uuid_v5_matches_python_rfc4122_golden_vectors() {
        let ns = uuid_v5_bytes(&NAMESPACE_DNS, b"eqho-usage-stats");
        assert_eq!(format_uuid(&ns), "6bce5f2b-d292-55b0-b31c-79ccaa65ccb8");

        let id = "11111111-1111-4111-8111-111111111111";
        assert_eq!(
            uuid_v5(&ns, format!("{id}:daily_summary:2026-11-20").as_bytes()),
            "192ddb35-988a-5909-9864-c52980fcf97f"
        );
        assert_eq!(
            uuid_v5(&ns, format!("{id}:usage_stats_enabled").as_bytes()),
            "447fbcea-ffd8-514a-8c23-5d48378991cf"
        );
    }

    #[test]
    fn target_parser_enforces_https_in_prod_and_allows_loopback_in_tests() {
        let prod = parse_batch_target(DEFAULT_ENDPOINT, false).unwrap();
        assert!(prod.is_https);
        assert_eq!(prod.host, "eu.i.posthog.com");
        assert_eq!(prod.port, 443);
        assert_eq!(prod.path, "/batch/");
        assert_eq!(prod.full_url, "https://eu.i.posthog.com/batch/");

        assert!(parse_batch_target("http://eu.i.posthog.com", false).is_none());
        assert!(parse_batch_target("http://127.0.0.1:8080", false).is_none());
        assert!(parse_batch_target("https://127.0.0.1:8080", false).is_none());
        assert!(parse_batch_target("https://10.0.0.1", false).is_none());
        assert!(parse_batch_target("http://example.com", true).is_none());

        let local = parse_batch_target("http://127.0.0.1:18080", true).unwrap();
        assert!(!local.is_https);
        assert_eq!(local.host, "127.0.0.1");
        assert_eq!(local.port, 18080);
        assert_eq!(local.path, "/batch/");
        assert_eq!(local.full_url, "http://127.0.0.1:18080/batch/");
    }

    #[test]
    fn classifies_http_status_codes() {
        assert_eq!(classify_http_status(200), SubmitOutcome::Accepted);
        assert_eq!(classify_http_status(204), SubmitOutcome::Accepted);
        assert_eq!(classify_http_status(400), SubmitOutcome::RejectedClient);
        assert_eq!(classify_http_status(401), SubmitOutcome::RejectedClient);
        assert_eq!(classify_http_status(429), SubmitOutcome::RejectedClient);
        assert_eq!(classify_http_status(500), SubmitOutcome::RetryLater);
        assert_eq!(classify_http_status(503), SubmitOutcome::RetryLater);
        assert_eq!(classify_http_status(0), SubmitOutcome::RetryLater);
    }
}
