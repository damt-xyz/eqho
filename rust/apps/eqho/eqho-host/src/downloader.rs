//! GGML model downloader (native Windows WinHTTP + Unix streaming curl/wget with live progress).

use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};

use eqho_core::modelstore::{
    MODELS, is_earlier_model_cached, is_speech_model_cached, model_info, onnx_model_dir,
    whispercpp_model_path,
};

use crate::error::HostError;

/// Minimum file size (1 MiB) for an existing `.bin` model file to be considered cached.
pub const MIN_CACHED_MODEL_BYTES: u64 = 1_048_576;

/// Format a byte count into a human-readable MB / GB string (e.g. `"580 MB"`, `"1.5 GB"`).
#[must_use]
pub fn format_bytes(bytes: u64) -> String {
    const MIB: f64 = 1_048_576.0;
    const GIB: f64 = 1_073_741_824.0;
    let b = bytes as f64;
    if b >= GIB {
        format!("{:.2} GB", b / GIB)
    } else if b >= MIB {
        format!("{:.0} MB", b / MIB)
    } else {
        format!("{} KB", (bytes / 1024).max(1))
    }
}

/// Format an estimated remaining duration in seconds into a concise ETA string.
#[must_use]
pub fn format_eta(remaining_secs: f64) -> String {
    if !remaining_secs.is_finite() || remaining_secs < 0.0 {
        return String::new();
    }
    let total = remaining_secs.round() as u64;
    if total <= 3 {
        "< 5s left".to_owned()
    } else if total < 60 {
        format!("~{total}s left")
    } else if total < 3600 {
        let mins = total / 60;
        let secs = total % 60;
        if secs == 0 {
            format!("~{mins}m left")
        } else {
            format!("~{mins}m {secs:02}s left")
        }
    } else {
        let hrs = total / 3600;
        let mins = (total % 3600) / 60;
        format!("~{hrs}h {mins:02}m left")
    }
}

/// Build a human-friendly progress line including percent, transferred bytes, speed, and ETA.
#[must_use]
pub fn format_download_progress(
    downloaded: u64,
    total_bytes: Option<u64>,
    elapsed_secs: f64,
) -> String {
    let speed_bps = if elapsed_secs >= 0.4 && downloaded > 0 {
        Some(downloaded as f64 / elapsed_secs)
    } else {
        None
    };
    let speed_str = speed_bps.map(|bps| format!("{:.1} MB/s", bps / 1_048_576.0));

    if let Some(total) = total_bytes.filter(|&t| t > 0) {
        let pct = ((downloaded.saturating_mul(100)) / total).min(100);
        let mut parts = vec![
            format!("Downloading {pct}%"),
            format!("{} / {}", format_bytes(downloaded), format_bytes(total)),
        ];
        if let Some(spd) = speed_str {
            parts.push(spd);
        }
        if let Some(bps) = speed_bps
            && bps > 1.0
            && total > downloaded
        {
            let eta = format_eta((total - downloaded) as f64 / bps);
            if !eta.is_empty() {
                parts.push(eta);
            }
        }
        parts.join(" · ")
    } else {
        let mut parts = vec![format!("Downloading {}", format_bytes(downloaded))];
        if let Some(spd) = speed_str {
            parts.push(spd);
        }
        parts.join(" · ")
    }
}

/// Parse an `https://` URL into `(host, port, path_and_query)`.
pub fn parse_https_url(url: &str) -> Result<(String, u16, String), HostError> {
    let rest = url
        .strip_prefix("https://")
        .ok_or_else(|| HostError::InvalidUrl("URL must start with https://".into()))?;
    if rest.is_empty() || rest.chars().any(char::is_whitespace) {
        return Err(HostError::InvalidUrl("URL is empty or contains whitespace".into()));
    }

    let (authority, path) = match rest.find('/') {
        Some(idx) => (&rest[..idx], &rest[idx..]),
        None => (rest, "/"),
    };

    if authority.contains('@') || authority.is_empty() {
        return Err(HostError::InvalidUrl("invalid authority in URL".into()));
    }

    let (host, port) = if let Some(colon) = authority.rfind(':') {
        let host_part = &authority[..colon];
        let port_part = &authority[colon + 1..];
        if host_part.is_empty() || port_part.is_empty() {
            return Err(HostError::InvalidUrl("empty host or port".into()));
        }
        let port: u16 = port_part
            .parse()
            .map_err(|_| HostError::InvalidUrl(format!("invalid port: {port_part}")))?;
        if port == 0 {
            return Err(HostError::InvalidUrl("port must be 1..=65535".into()));
        }
        (host_part, port)
    } else {
        (authority, 443)
    };

    if host.is_empty() {
        return Err(HostError::InvalidUrl("empty host".into()));
    }

    Ok((host.to_owned(), port, path.to_owned()))
}

/// Ensure the GGML model for `model_key` exists under `model_dir`, downloading
/// it via WinHTTP on Windows if missing or smaller than 1 MiB.
pub fn download_ggml_model(
    model_key: &str,
    model_dir: &Path,
    on_progress: &mut dyn FnMut(&str, Option<f32>),
) -> Result<PathBuf, HostError> {
    let never_cancel = AtomicBool::new(false);
    download_ggml_model_cancellable(model_key, model_dir, &never_cancel, on_progress)
}

/// Same as [`download_ggml_model`], aborting cleanly and removing partial temp files
/// whenever `cancel` is set to `true`.
pub fn download_ggml_model_cancellable(
    model_key: &str,
    model_dir: &Path,
    cancel: &AtomicBool,
    on_progress: &mut dyn FnMut(&str, Option<f32>),
) -> Result<PathBuf, HostError> {
    if cancel.load(Ordering::Acquire) {
        return Err(HostError::DownloadCancelled);
    }
    // Not offered any more, so there is nothing to download, but its owner still has the file.
    if is_earlier_model_cached(model_dir, model_key) {
        return Ok(whispercpp_model_path(model_dir, model_key));
    }
    let info = model_info(model_key)
        .ok_or_else(|| HostError::DownloadFailed(format!("unknown model key: {model_key}")))?;

    if !info.onnx_files.is_empty() {
        let target_dir = onnx_model_dir(model_dir, model_key);
        if is_speech_model_cached(model_dir, model_key) {
            return Ok(target_dir);
        }
        std::fs::create_dir_all(&target_dir)?;

        let total_weight: f32 = info
            .onnx_files
            .iter()
            .map(|f| f.size_mb.max(1) as f32)
            .sum();
        let mut completed_weight: f32 = 0.0;
        let file_count = info.onnx_files.len();

        for (idx, file) in info.onnx_files.iter().enumerate() {
            if cancel.load(Ordering::Acquire) {
                return Err(HostError::DownloadCancelled);
            }
            let file_weight = file.size_mb.max(1) as f32;
            let dest = target_dir.join(file.filename);
            let already_valid = dest
                .metadata()
                .map(|m| m.is_file() && m.len() >= file.min_bytes)
                .unwrap_or(false);
            if already_valid {
                completed_weight += file_weight;
                continue;
            }
            let step_num = idx + 1;
            let base_w = completed_weight;
            let mut file_progress = |msg: &str, frac: Option<f32>| {
                let combined_frac = frac.map(|f| {
                    ((base_w + f.clamp(0.0, 1.0) * file_weight) / total_weight.max(1.0))
                        .clamp(0.0, 1.0)
                });
                let label = if file_count > 1 && msg.starts_with("Downloading") {
                    format!("{msg} ({step_num}/{file_count})")
                } else {
                    msg.to_owned()
                };
                on_progress(&label, combined_frac);
            };
            download_https_with_fallback(
                (file.download_url, file.sha256),
                (file.fallback_url, file.sha256_at_fallback()),
                &dest,
                file.min_bytes,
                cancel,
                &mut file_progress,
            )?;
            completed_weight += file_weight;
        }
        return Ok(target_dir);
    }

    let target = whispercpp_model_path(model_dir, model_key);
    if let Ok(meta) = std::fs::metadata(&target)
        && meta.is_file()
        && meta.len() > MIN_CACHED_MODEL_BYTES
    {
        return Ok(target);
    }

    download_https_with_fallback(
        (info.download_url, info.sha256),
        (info.fallback_url, info.sha256),
        &target,
        MIN_CACHED_MODEL_BYTES,
        cancel,
        on_progress,
    )?;
    Ok(target)
}

/// A download that is still running writes all the time. After this long it was cut off.
const UNFINISHED_AFTER: std::time::Duration = std::time::Duration::from_secs(5 * 60);

/// Delete what is left of downloads that were cut off, for example when Eqho was forced to quit.
/// Such a file can be more than 1 GB and nothing else would ever remove it.
pub fn remove_unfinished_downloads(model_dir: &Path) -> usize {
    remove_downloads_older_than(model_dir, UNFINISHED_AFTER)
}

fn remove_downloads_older_than(model_dir: &Path, age: std::time::Duration) -> usize {
    let targets: std::collections::BTreeSet<PathBuf> = MODELS
        .iter()
        .flat_map(|m| {
            if m.onnx_files.is_empty() {
                vec![whispercpp_model_path(model_dir, m.key)]
            } else {
                let dir = onnx_model_dir(model_dir, m.key);
                m.onnx_files.iter().map(|f| dir.join(f.filename)).collect()
            }
        })
        .collect();
    let dirs: std::collections::BTreeSet<&Path> = targets.iter().filter_map(|t| t.parent()).collect();
    let mut removed = 0;
    for file in dirs.iter().filter_map(|d| std::fs::read_dir(d).ok()).flatten().flatten() {
        let path = file.path();
        let is_part = path.to_str().and_then(|p| p.rsplit_once(".tmp.")).is_some_and(|(model, pid)| {
            !pid.is_empty()
                && pid.bytes().all(|b| b.is_ascii_digit())
                && targets.contains(Path::new(model))
        });
        let is_old = file
            .metadata()
            .and_then(|m| m.modified())
            .is_ok_and(|t| t.elapsed().is_ok_and(|e| e >= age));
        if is_part && is_old && std::fs::remove_file(&path).is_ok() {
            removed += 1;
        }
    }
    removed
}

/// Download from `primary` first, falling back to `fallback` on network/HTTP/checksum failure (never
/// when cancelled). Both are a URL and the lowercase hex SHA-256 of the file there, which is checked
/// when it is not empty.
fn download_https_with_fallback(
    primary: (&str, &str),
    fallback: (&str, &str),
    target: &Path,
    min_bytes: u64,
    cancel: &AtomicBool,
    on_progress: &mut dyn FnMut(&str, Option<f32>),
) -> Result<(), HostError> {
    let mut sources = Vec::with_capacity(2);
    sources.push(primary);
    if !fallback.0.is_empty() && fallback.0 != primary.0 {
        sources.push(fallback);
    }

    let mut last_err: Option<HostError> = None;
    for (idx, &(url, expected_sha256)) in sources.iter().enumerate() {
        if cancel.load(Ordering::Acquire) {
            return Err(HostError::DownloadCancelled);
        }
        if idx > 0 {
            on_progress("Trying backup mirror…", Some(0.0));
        }
        match download_https_to_file(url, target, min_bytes, cancel, on_progress) {
            Ok(()) => {
                if !expected_sha256.is_empty() {
                    let actual = sha256_file_hex(target)?;
                    if !actual.eq_ignore_ascii_case(expected_sha256) {
                        let _ = std::fs::remove_file(target);
                        last_err = Some(HostError::DownloadFailed(format!(
                            "checksum mismatch for {}: expected {}, got {}",
                            target
                                .file_name()
                                .and_then(|n| n.to_str())
                                .unwrap_or("file"),
                            expected_sha256,
                            actual
                        )));
                        continue;
                    }
                }
                return Ok(());
            }
            Err(HostError::DownloadCancelled) => return Err(HostError::DownloadCancelled),
            Err(err) => {
                last_err = Some(err);
            }
        }
    }
    Err(last_err.unwrap_or_else(|| HostError::DownloadFailed("download failed".into())))
}

/// Pure-Rust FIPS 180-4 SHA-256 streaming hasher (zero extra dependencies) for verifying
/// downloaded model files against catalog pins.
struct Sha256 {
    state: [u32; 8],
    buf: [u8; 64],
    buf_len: usize,
    total_bits: u64,
}

impl Sha256 {
    const K: [u32; 64] = [
        0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4,
        0xab1c5ed5, 0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe,
        0x9bdc06a7, 0xc19bf174, 0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f,
        0x4a7484aa, 0x5cb0a9dc, 0x76f988da, 0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7,
        0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967, 0x27b70a85, 0x2e1b2138, 0x4d2c6dfc,
        0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85, 0xa2bfe8a1, 0xa81a664b,
        0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070, 0x19a4c116,
        0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7,
        0xc67178f2,
    ];

    fn new() -> Self {
        Self {
            state: [
                0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c,
                0x1f83d9ab, 0x5be0cd19,
            ],
            buf: [0u8; 64],
            buf_len: 0,
            total_bits: 0,
        }
    }

    fn compress(state: &mut [u32; 8], block: &[u8; 64]) {
        let mut w = [0u32; 64];
        for i in 0..16 {
            w[i] = u32::from_be_bytes([
                block[i * 4],
                block[i * 4 + 1],
                block[i * 4 + 2],
                block[i * 4 + 3],
            ]);
        }
        for i in 16..64 {
            let s0 = w[i - 15].rotate_right(7) ^ w[i - 15].rotate_right(18) ^ (w[i - 15] >> 3);
            let s1 = w[i - 2].rotate_right(17) ^ w[i - 2].rotate_right(19) ^ (w[i - 2] >> 10);
            w[i] = w[i - 16]
                .wrapping_add(s0)
                .wrapping_add(w[i - 7])
                .wrapping_add(s1);
        }

        let [mut a, mut b, mut c, mut d, mut e, mut f, mut g, mut h] = *state;
        for (&ki, &wi) in Self::K.iter().zip(w.iter()) {
            let s1 = e.rotate_right(6) ^ e.rotate_right(11) ^ e.rotate_right(25);
            let ch = (e & f) ^ ((!e) & g);
            let t1 = h
                .wrapping_add(s1)
                .wrapping_add(ch)
                .wrapping_add(ki)
                .wrapping_add(wi);
            let s0 = a.rotate_right(2) ^ a.rotate_right(13) ^ a.rotate_right(22);
            let maj = (a & b) ^ (a & c) ^ (b & c);
            let t2 = s0.wrapping_add(maj);

            h = g;
            g = f;
            f = e;
            e = d.wrapping_add(t1);
            d = c;
            c = b;
            b = a;
            a = t1.wrapping_add(t2);
        }

        state[0] = state[0].wrapping_add(a);
        state[1] = state[1].wrapping_add(b);
        state[2] = state[2].wrapping_add(c);
        state[3] = state[3].wrapping_add(d);
        state[4] = state[4].wrapping_add(e);
        state[5] = state[5].wrapping_add(f);
        state[6] = state[6].wrapping_add(g);
        state[7] = state[7].wrapping_add(h);
    }

    fn update(&mut self, mut data: &[u8]) {
        self.total_bits = self.total_bits.wrapping_add((data.len() as u64) * 8);
        if self.buf_len > 0 {
            let take = (64 - self.buf_len).min(data.len());
            self.buf[self.buf_len..self.buf_len + take].copy_from_slice(&data[..take]);
            self.buf_len += take;
            data = &data[take..];
            if self.buf_len == 64 {
                let block = self.buf;
                Self::compress(&mut self.state, &block);
                self.buf_len = 0;
            }
        }
        while data.len() >= 64 {
            let mut block = [0u8; 64];
            block.copy_from_slice(&data[..64]);
            Self::compress(&mut self.state, &block);
            data = &data[64..];
        }
        if !data.is_empty() {
            self.buf[..data.len()].copy_from_slice(data);
            self.buf_len = data.len();
        }
    }

    fn finalize_hex(mut self) -> String {
        self.buf[self.buf_len] = 0x80;
        self.buf_len += 1;
        if self.buf_len > 56 {
            self.buf[self.buf_len..64].fill(0);
            let block = self.buf;
            Self::compress(&mut self.state, &block);
            self.buf_len = 0;
        }
        self.buf[self.buf_len..56].fill(0);
        self.buf[56..64].copy_from_slice(&self.total_bits.to_be_bytes());
        let block = self.buf;
        Self::compress(&mut self.state, &block);

        let mut out = String::with_capacity(64);
        for word in self.state {
            use std::fmt::Write;
            let _ = write!(&mut out, "{word:08x}");
        }
        out
    }
}

/// Compute lowercase hex SHA-256 digest of a file on disk using streaming reads.
pub fn sha256_file_hex(path: &Path) -> Result<String, HostError> {
    use std::io::Read;
    let mut file = std::fs::File::open(path)?;
    let mut hasher = Sha256::new();
    let mut chunk = [0u8; 65_536];
    loop {
        let n = file.read(&mut chunk)?;
        if n == 0 {
            break;
        }
        hasher.update(&chunk[..n]);
    }
    Ok(hasher.finalize_hex())
}

#[cfg(windows)]
fn download_https_to_file(
    url: &str,
    target: &Path,
    min_bytes: u64,
    cancel: &AtomicBool,
    on_progress: &mut dyn FnMut(&str, Option<f32>),
) -> Result<(), HostError> {
    use std::ffi::c_void;
    use std::fs::File;
    use std::io::{BufWriter, Write};
    use std::time::{Duration, Instant};

    use windows::Win32::Networking::WinHttp::{
        WINHTTP_ACCESS_TYPE_DEFAULT_PROXY, WINHTTP_FLAG_SECURE, WINHTTP_OPTION_REDIRECT_POLICY,
        WINHTTP_OPTION_REDIRECT_POLICY_DISALLOW_HTTPS_TO_HTTP, WINHTTP_QUERY_CONTENT_LENGTH,
        WINHTTP_QUERY_FLAG_NUMBER, WINHTTP_QUERY_STATUS_CODE, WinHttpCloseHandle, WinHttpConnect,
        WinHttpOpen, WinHttpOpenRequest, WinHttpQueryHeaders, WinHttpReadData,
        WinHttpReceiveResponse, WinHttpSendRequest, WinHttpSetOption, WinHttpSetTimeouts,
    };
    use windows::core::PCWSTR;

    struct HInternetGuard(*mut c_void);

    impl Drop for HInternetGuard {
        fn drop(&mut self) {
            if !self.0.is_null() {
                // SAFETY: `self.0` is a valid WinHTTP handle owned by this guard.
                unsafe {
                    let _ = WinHttpCloseHandle(self.0);
                }
            }
        }
    }

    struct TempFileGuard {
        path: PathBuf,
        armed: bool,
    }

    impl TempFileGuard {
        fn disarm(&mut self) {
            self.armed = false;
        }
    }

    impl Drop for TempFileGuard {
        fn drop(&mut self) {
            if self.armed {
                let _ = std::fs::remove_file(&self.path);
            }
        }
    }

    fn to_wide(s: &str) -> Vec<u16> {
        s.encode_utf16().chain(std::iter::once(0)).collect()
    }

    let (host, port, path) = parse_https_url(url)?;

    if let Some(parent) = target.parent() {
        std::fs::create_dir_all(parent)?;
    }

    let tmp_name = format!(
        "{}.tmp.{}",
        target
            .file_name()
            .and_then(|n| n.to_str())
            .unwrap_or("model.bin"),
        std::process::id()
    );
    let tmp_path = target.with_file_name(tmp_name);
    let mut tmp_guard = TempFileGuard {
        path: tmp_path.clone(),
        armed: true,
    };

    let agent_w = to_wide("Eqho/0.9");
    let host_w = to_wide(&host);
    let path_w = to_wide(&path);
    let verb_w = to_wide("GET");

    // SAFETY: Null-terminated UTF-16 user-agent string; proxy settings use system default.
    let session = HInternetGuard(unsafe {
        WinHttpOpen(
            PCWSTR(agent_w.as_ptr()),
            WINHTTP_ACCESS_TYPE_DEFAULT_PROXY,
            PCWSTR::null(),
            PCWSTR::null(),
            0,
        )
    });
    if session.0.is_null() {
        return Err(HostError::DownloadFailed(format!(
            "WinHttpOpen failed: {}",
            std::io::Error::last_os_error()
        )));
    }

    let redirect_policy: u32 = WINHTTP_OPTION_REDIRECT_POLICY_DISALLOW_HTTPS_TO_HTTP;
    // SAFETY: `session.0` is a valid WinHTTP session handle and `redirect_policy` is a `u32`.
    unsafe {
        WinHttpSetOption(
            Some(session.0),
            WINHTTP_OPTION_REDIRECT_POLICY,
            Some(&redirect_policy.to_ne_bytes()),
        )
        .map_err(|e| HostError::DownloadFailed(format!("WinHttpSetOption redirect failed: {e}")))?;
        let _ = WinHttpSetTimeouts(session.0, 30_000, 30_000, 30_000, 60_000);
    }

    // SAFETY: `session.0` is valid and `host_w` is null-terminated UTF-16.
    let connect = HInternetGuard(unsafe { WinHttpConnect(session.0, PCWSTR(host_w.as_ptr()), port, 0) });
    if connect.0.is_null() {
        return Err(HostError::DownloadFailed(format!(
            "WinHttpConnect failed: {}",
            std::io::Error::last_os_error()
        )));
    }

    // SAFETY: `connect.0` is valid and `verb_w`/`path_w` are null-terminated UTF-16.
    let request = HInternetGuard(unsafe {
        WinHttpOpenRequest(
            connect.0,
            PCWSTR(verb_w.as_ptr()),
            PCWSTR(path_w.as_ptr()),
            PCWSTR::null(),
            PCWSTR::null(),
            std::ptr::null(),
            WINHTTP_FLAG_SECURE,
        )
    });
    if request.0.is_null() {
        return Err(HostError::DownloadFailed(format!(
            "WinHttpOpenRequest failed: {}",
            std::io::Error::last_os_error()
        )));
    }

    // SAFETY: `request.0` is a valid request handle with no extra headers or body.
    unsafe {
        WinHttpSendRequest(request.0, None, None, 0, 0, 0)
            .map_err(|e| HostError::DownloadFailed(format!("WinHttpSendRequest failed: {e}")))?;
        WinHttpReceiveResponse(request.0, std::ptr::null_mut())
            .map_err(|e| HostError::DownloadFailed(format!("WinHttpReceiveResponse failed: {e}")))?;
    }

    let mut status_code: u32 = 0;
    let mut status_len: u32 = std::mem::size_of::<u32>() as u32;
    // SAFETY: `status_code` is a `u32` buffer of `status_len` bytes.
    unsafe {
        WinHttpQueryHeaders(
            request.0,
            WINHTTP_QUERY_STATUS_CODE | WINHTTP_QUERY_FLAG_NUMBER,
            PCWSTR::null(),
            Some((&mut status_code as *mut u32).cast()),
            &mut status_len,
            std::ptr::null_mut(),
        )
        .map_err(|e| HostError::DownloadFailed(format!("WinHttpQueryHeaders status failed: {e}")))?;
    }
    if !(200..=299).contains(&status_code) {
        return Err(HostError::DownloadFailed(format!(
            "HTTP {status_code} downloading {url}"
        )));
    }

    let total_bytes: Option<u64> = {
        let mut len_buf = [0u16; 64];
        let mut byte_len: u32 = (len_buf.len() * 2) as u32;
        // SAFETY: `len_buf` has `byte_len` bytes capacity.
        let ok = unsafe {
            WinHttpQueryHeaders(
                request.0,
                WINHTTP_QUERY_CONTENT_LENGTH,
                PCWSTR::null(),
                Some(len_buf.as_mut_ptr().cast()),
                &mut byte_len,
                std::ptr::null_mut(),
            )
            .is_ok()
        };
        if ok {
            let wide_len = (byte_len as usize) / 2;
            let text = String::from_utf16_lossy(&len_buf[..wide_len.min(len_buf.len())]);
            text.trim_matches('\0').trim().parse::<u64>().ok()
        } else {
            None
        }
    };

    on_progress("Downloading 0% · Connecting…", total_bytes.map(|_| 0.0));

    {
        let file = File::create(&tmp_path)?;
        let mut writer = BufWriter::with_capacity(64 * 1024, file);
        let mut chunk = vec![0u8; 64 * 1024];
        let mut downloaded: u64 = 0;
        let mut last_pct: i32 = -1;
        let download_start = Instant::now();
        let mut last_report = download_start;

        loop {
            if cancel.load(Ordering::Acquire) {
                return Err(HostError::DownloadCancelled);
            }
            let mut bytes_read: u32 = 0;
            // SAFETY: `request.0` is valid and `chunk` is a writable buffer of `chunk.len()` bytes.
            unsafe {
                WinHttpReadData(
                    request.0,
                    chunk.as_mut_ptr().cast(),
                    chunk.len() as u32,
                    &mut bytes_read,
                )
                .map_err(|e| HostError::DownloadFailed(format!("WinHttpReadData failed: {e}")))?;
            }
            if bytes_read == 0 {
                break;
            }
            writer.write_all(&chunk[..bytes_read as usize])?;
            downloaded += u64::from(bytes_read);

            let now = Instant::now();
            let pct_now = total_bytes
                .filter(|&t| t > 0)
                .map(|t| ((downloaded.saturating_mul(100)) / t).min(100) as i32);
            let pct_changed = pct_now.is_some_and(|p| p != last_pct);
            if pct_changed || now.duration_since(last_report) >= Duration::from_millis(350) {
                last_report = now;
                let elapsed_s = now.duration_since(download_start).as_secs_f64();
                let msg = format_download_progress(downloaded, total_bytes, elapsed_s);
                if let (Some(total), Some(pct)) = (total_bytes.filter(|&t| t > 0), pct_now) {
                    last_pct = pct;
                    let frac = (downloaded as f32 / total as f32).clamp(0.0, 1.0);
                    on_progress(&msg, Some(frac));
                } else {
                    on_progress(&msg, None);
                }
            }
        }

        writer.flush()?;
        writer.get_ref().sync_all()?;
    }

    let final_size = std::fs::metadata(&tmp_path).map(|m| m.len()).unwrap_or(0);
    if final_size < min_bytes {
        return Err(HostError::DownloadFailed(format!(
            "downloaded file is unexpectedly small ({final_size} bytes, expected at least {min_bytes})"
        )));
    }

    if target.exists() {
        let _ = std::fs::remove_file(target);
    }
    std::fs::rename(&tmp_path, target)?;
    tmp_guard.disarm();
    on_progress("Downloading 100% · Finishing…", Some(1.0));
    Ok(())
}

#[cfg(not(windows))]
fn probe_remote_content_length(url: &str) -> Option<u64> {
    let out = std::process::Command::new("curl")
        .args([
            "-sSLI",
            "--connect-timeout",
            "10",
            "--max-time",
            "15",
            "--user-agent",
            "Eqho/0.9",
            url,
        ])
        .output()
        .ok()?;
    if !out.status.success() {
        return None;
    }
    let text = String::from_utf8_lossy(&out.stdout);
    // Take the final redirect's Content-Length header.
    let mut found = None;
    for line in text.lines() {
        if let Some((k, v)) = line.split_once(':')
            && k.trim().eq_ignore_ascii_case("content-length")
            && let Ok(n) = v.trim().parse::<u64>()
            && n > 0
        {
            found = Some(n);
        }
    }
    found
}

#[cfg(not(windows))]
struct UnixTempFileGuard {
    path: PathBuf,
    armed: bool,
}

#[cfg(not(windows))]
impl UnixTempFileGuard {
    fn new(path: PathBuf) -> Self {
        Self { path, armed: true }
    }

    fn disarm(&mut self) {
        self.armed = false;
    }
}

#[cfg(not(windows))]
impl Drop for UnixTempFileGuard {
    fn drop(&mut self) {
        if self.armed {
            let _ = std::fs::remove_file(&self.path);
        }
    }
}

/// Copy the download into `file`. Every 32 MB the data goes to the disk, so a big model never
/// builds up a pile of unwritten data that makes everything else wait.
#[cfg(not(windows))]
fn write_download(
    mut pipe: impl std::io::Read,
    mut file: std::fs::File,
    written: &std::sync::atomic::AtomicU64,
) -> std::io::Result<()> {
    use std::io::Write;
    const SYNC_EVERY: u64 = 32 * 1024 * 1024;
    let mut chunk = vec![0u8; 256 * 1024];
    let mut since_sync = 0u64;
    loop {
        let n = match pipe.read(&mut chunk) {
            Ok(0) => break,
            Ok(n) => n,
            Err(err) if err.kind() == std::io::ErrorKind::Interrupted => continue,
            Err(err) => return Err(err),
        };
        file.write_all(&chunk[..n])?;
        written.fetch_add(n as u64, Ordering::AcqRel);
        since_sync += n as u64;
        if since_sync >= SYNC_EVERY {
            file.sync_data()?;
            since_sync = 0;
        }
    }
    file.sync_all()
}

#[cfg(not(windows))]
fn download_https_to_file(
    url: &str,
    target: &Path,
    min_bytes: u64,
    cancel: &AtomicBool,
    on_progress: &mut dyn FnMut(&str, Option<f32>),
) -> Result<(), HostError> {
    use std::process::{Command, Stdio};
    use std::time::{Duration, Instant};

    if cancel.load(Ordering::Acquire) {
        return Err(HostError::DownloadCancelled);
    }
    let _ = parse_https_url(url)?;

    if let Some(parent) = target.parent() {
        std::fs::create_dir_all(parent)?;
    }

    let tmp_name = format!(
        "{}.tmp.{}",
        target
            .file_name()
            .and_then(|n| n.to_str())
            .unwrap_or("model.bin"),
        std::process::id()
    );
    let tmp_path = target.with_file_name(tmp_name);
    if tmp_path.exists() {
        let _ = std::fs::remove_file(&tmp_path);
    }
    let mut tmp_guard = UnixTempFileGuard::new(tmp_path.clone());

    on_progress("Downloading 0% · Connecting…", Some(0.0));
    let total_bytes = probe_remote_content_length(url);
    if cancel.load(Ordering::Acquire) {
        return Err(HostError::DownloadCancelled);
    }

    // The data comes through a pipe: when Eqho is gone, the download program stops as well.
    let mut child = Command::new("curl")
        .args([
            "--fail",
            "--location",
            "--silent",
            "--show-error",
            "--connect-timeout",
            "20",
            "--user-agent",
            "Eqho/0.9",
            "--output",
            "-",
        ])
        .arg(url)
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .or_else(|_| {
            Command::new("wget")
                .args(["-q", "--tries=2", "--timeout=20", "-O", "-"])
                .arg(url)
                .stdin(Stdio::null())
                .stdout(Stdio::piped())
                .stderr(Stdio::piped())
                .spawn()
        })
        .map_err(|e| {
            HostError::DownloadFailed(format!("Neither curl nor wget could be started: {e}"))
        })?;

    let file = std::fs::File::create(&tmp_path);
    let written = std::sync::Arc::new(std::sync::atomic::AtomicU64::new(0));
    let copier = match (file, child.stdout.take()) {
        (Ok(file), Some(pipe)) => {
            let written = std::sync::Arc::clone(&written);
            std::thread::Builder::new()
                .name("eqho-model-write".into())
                .spawn(move || write_download(pipe, file, &written))
        }
        (Err(err), _) => Err(err),
        (_, None) => Err(std::io::Error::other("the download has no output")),
    };
    let copier = match copier {
        Ok(copier) => copier,
        Err(err) => {
            let _ = child.kill();
            let _ = child.wait();
            return Err(err.into());
        }
    };

    let started = Instant::now();
    let mut last_bytes = 0u64;
    let mut last_report: Option<Instant> = None;
    let status = loop {
        if cancel.load(Ordering::Acquire) {
            let _ = child.kill();
            let _ = child.wait();
            let _ = copier.join();
            return Err(HostError::DownloadCancelled);
        }
        match child.try_wait() {
            Ok(Some(st)) => break st,
            Ok(None) => {
                let downloaded = written.load(Ordering::Acquire);
                if downloaded != last_bytes
                    && last_report.is_none_or(|t| t.elapsed() >= Duration::from_millis(250))
                {
                    last_bytes = downloaded;
                    last_report = Some(Instant::now());
                    let frac = total_bytes
                        .filter(|&t| t > 0)
                        .map(|t| (downloaded as f64 / t as f64).clamp(0.0, 1.0) as f32);
                    let msg = format_download_progress(
                        downloaded,
                        total_bytes,
                        started.elapsed().as_secs_f64(),
                    );
                    on_progress(&msg, frac);
                }
                std::thread::sleep(Duration::from_millis(100));
            }
            Err(err) => {
                let _ = child.kill();
                let _ = child.wait();
                let _ = copier.join();
                return Err(HostError::DownloadFailed(format!(
                    "download wait failed: {err}"
                )));
            }
        }
    };
    // A full disk ends the download program too, so this reason comes first.
    copier
        .join()
        .map_err(|_| HostError::DownloadFailed("the download could not be saved".into()))??;

    if cancel.load(Ordering::Acquire) {
        return Err(HostError::DownloadCancelled);
    }

    if !status.success() {
        let mut stderr_msg = String::new();
        if let Some(mut err_pipe) = child.stderr.take() {
            let _ = std::io::Read::read_to_string(&mut err_pipe, &mut stderr_msg);
        }
        let detail = stderr_msg.trim();
        return Err(HostError::DownloadFailed(if detail.is_empty() {
            format!("download exited with status {status}")
        } else {
            detail.to_owned()
        }));
    }

    let final_size = std::fs::metadata(&tmp_path).map(|m| m.len()).unwrap_or(0);
    if final_size < min_bytes {
        return Err(HostError::DownloadFailed(format!(
            "downloaded file is unexpectedly small ({final_size} bytes, expected at least {min_bytes})"
        )));
    }

    if target.exists() {
        let _ = std::fs::remove_file(target);
    }
    std::fs::rename(&tmp_path, target)?;
    tmp_guard.disarm();
    on_progress("Downloading 100% · Finishing…", Some(1.0));
    Ok(())
}

#[cfg(test)]
#[allow(clippy::unwrap_used, clippy::expect_used)]
mod tests {
    use super::*;

    #[test]
    fn an_earlier_model_is_opened_but_never_downloaded() {
        let dir = std::env::temp_dir().join(format!("eqho_dl_earlier_{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        for (key, name, _) in eqho_core::modelstore::EARLIER_MODELS {
            let err = download_ggml_model(key, &dir, &mut |_, _| {}).unwrap_err();
            assert!(err.to_string().contains("unknown model key"), "{key}: {err}");
            let file = dir.join(format!("whispercpp/ggml-{name}.bin"));
            std::fs::create_dir_all(file.parent().unwrap()).unwrap();
            std::fs::write(&file, vec![0; 1_100_000]).unwrap();
            assert_eq!(download_ggml_model(key, &dir, &mut |_, _| {}).unwrap(), file);
        }
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn only_cut_off_model_downloads_are_removed() {
        let dir = std::env::temp_dir().join(format!("eqho_dl_parts_{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        let model = whispercpp_model_path(&dir, "small-q5");
        let onnx = MODELS.iter().find(|m| !m.onnx_files.is_empty()).unwrap();
        let onnx_file = onnx_model_dir(&dir, onnx.key).join(onnx.onnx_files[0].filename);
        let part = |path: &Path, end: &str| PathBuf::from(format!("{}{end}", path.display()));
        let gone = [part(&model, ".tmp.123"), part(&onnx_file, ".tmp.9")];
        let kept = [
            model.clone(),
            part(&model, ".tmp.mine"),
            part(&model, ".tmp."),
            model.with_file_name("notes.txt.tmp.123"),
        ];
        for file in gone.iter().chain(&kept) {
            std::fs::create_dir_all(file.parent().unwrap()).unwrap();
            std::fs::write(file, b"x").unwrap();
        }
        assert_eq!(remove_unfinished_downloads(&dir), 0, "a running download is left alone");
        assert_eq!(remove_downloads_older_than(&dir, std::time::Duration::ZERO), 2);
        assert!(gone.iter().all(|f| !f.exists()));
        assert!(kept.iter().all(|f| f.exists()));
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[cfg(not(windows))]
    #[test]
    fn a_download_is_copied_whole_and_counted() {
        let path = std::env::temp_dir().join(format!("eqho_dl_copy_{}", std::process::id()));
        // More than one step to the disk (32 MB), and not a round number.
        let data: Vec<u8> = (0..33 * 1024 * 1024 + 77u32).map(|i| (i % 251) as u8).collect();
        let written = std::sync::atomic::AtomicU64::new(0);
        write_download(&data[..], std::fs::File::create(&path).unwrap(), &written).unwrap();
        assert_eq!(written.load(Ordering::Acquire), data.len() as u64);
        assert!(std::fs::read(&path).unwrap() == data);
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn parse_https_url_valid_cases() {
        let (h, p, path) = parse_https_url(
            "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny.bin",
        )
        .unwrap();
        assert_eq!(h, "huggingface.co");
        assert_eq!(p, 443);
        assert_eq!(path, "/ggerganov/whisper.cpp/resolve/main/ggml-tiny.bin");

        let (h2, p2, path2) = parse_https_url("https://example.com:8443").unwrap();
        assert_eq!(h2, "example.com");
        assert_eq!(p2, 8443);
        assert_eq!(path2, "/");

        let (h3, p3, path3) = parse_https_url("https://cdn.example.com/file.bin?token=abc").unwrap();
        assert_eq!(h3, "cdn.example.com");
        assert_eq!(p3, 443);
        assert_eq!(path3, "/file.bin?token=abc");
    }

    #[test]
    fn parse_https_url_rejects_invalid() {
        assert!(parse_https_url("http://huggingface.co/file.bin").is_err());
        assert!(parse_https_url("https://").is_err());
        assert!(parse_https_url("https:///path").is_err());
        assert!(parse_https_url("https://user@example.com/path").is_err());
        assert!(parse_https_url("https://example.com:0/path").is_err());
        assert!(parse_https_url("https://example.com:99999/path").is_err());
        assert!(parse_https_url("https://example.com/with space").is_err());
    }

    #[test]
    fn format_eta_and_download_progress() {
        assert_eq!(format_eta(2.0), "< 5s left");
        assert_eq!(format_eta(42.0), "~42s left");
        assert_eq!(format_eta(125.0), "~2m 05s left");
        assert_eq!(format_eta(3660.0), "~1h 01m left");
        assert_eq!(format_bytes(500 * 1_048_576), "500 MB");
        assert_eq!(format_bytes(1_624_555_275), "1.51 GB");

        let line = format_download_progress(500 * 1_048_576, Some(1_000 * 1_048_576), 50.0);
        assert!(line.contains("Downloading 50%"), "got: {line}");
        assert!(line.contains("10.0 MB/s"), "got: {line}");
        assert!(line.contains("~50s left"), "got: {line}");
    }

    #[test]
    fn sha256_matches_fips_test_vectors() {
        let mut h_empty = Sha256::new();
        h_empty.update(b"");
        assert_eq!(
            h_empty.finalize_hex(),
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        );

        let mut h_abc = Sha256::new();
        h_abc.update(b"abc");
        assert_eq!(
            h_abc.finalize_hex(),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );

        let tmp = std::env::temp_dir().join(format!("eqho_sha256_test_{}", std::process::id()));
        std::fs::write(
            &tmp,
            b"abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq",
        )
        .unwrap();
        assert_eq!(
            sha256_file_hex(&tmp).unwrap(),
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1"
        );
        let _ = std::fs::remove_file(&tmp);
    }

    #[test]
    fn cached_model_file_returns_without_network() {
        let tmp = std::env::temp_dir().join(format!("eqho_dl_test_{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&tmp);
        let model_path = whispercpp_model_path(&tmp, "small-q5");
        std::fs::create_dir_all(model_path.parent().unwrap()).unwrap();
        std::fs::write(&model_path, vec![0u8; (MIN_CACHED_MODEL_BYTES + 1) as usize]).unwrap();

        let mut progress_called = false;
        let res = download_ggml_model("small-q5", &tmp, &mut |_, _| {
            progress_called = true;
        });
        assert_eq!(res.unwrap(), model_path);
        assert!(!progress_called);

        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn cancellable_download_honours_cancel_flag() {
        let tmp = std::env::temp_dir().join(format!("eqho_dl_cancel_{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&tmp);
        let cancel = AtomicBool::new(true);
        let err = download_ggml_model_cancellable("small-q5", &tmp, &cancel, &mut |_, _| {}).unwrap_err();
        assert!(matches!(err, HostError::DownloadCancelled));
        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[cfg(not(windows))]
    #[test]
    fn non_windows_rejects_non_https_download_url() {
        let tmp = std::env::temp_dir().join(format!("eqho_dl_nonwin_{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&tmp);
        std::fs::create_dir_all(&tmp).unwrap();
        let target = tmp.join("ggml-tiny.bin");
        let cancel = AtomicBool::new(false);
        let err = download_https_to_file(
            "http://example.invalid/model.bin",
            &target,
            MIN_CACHED_MODEL_BYTES,
            &cancel,
            &mut |_, _| {},
        )
        .unwrap_err();
        assert!(matches!(err, HostError::InvalidUrl(_)), "unexpected error: {err:?}");
        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[cfg(not(windows))]
    #[test]
    fn non_windows_creates_missing_parent_directory_before_download() {
        let tmp = std::env::temp_dir().join(format!("eqho_dl_mkdir_{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&tmp);
        let nested_parent = tmp.join("whispercpp");
        let target = nested_parent.join("ggml-tiny.bin");
        let cancel = AtomicBool::new(false);
        // Cancel inside the very first progress callback so no network download runs, while still
        // verifying `create_dir_all(target.parent())` ran before probing/spawning curl.
        let err = download_https_to_file(
            "https://example.invalid/ggml-tiny.bin",
            &target,
            MIN_CACHED_MODEL_BYTES,
            &cancel,
            &mut |_, _| {
                cancel.store(true, Ordering::Release);
            },
        )
        .unwrap_err();
        assert!(
            matches!(err, HostError::DownloadCancelled),
            "expected DownloadCancelled, got: {err:?}"
        );
        assert!(
            nested_parent.is_dir(),
            "parent directory must be created before curl runs"
        );
        let _ = std::fs::remove_dir_all(&tmp);
    }
}
