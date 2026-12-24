use crate::config::{DAEMON_PROTOCOL_VERSION, ServeConfig};
use crate::ipc::app_ws::ActiveTurnStatus;
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use std::collections::VecDeque;
use std::sync::Mutex;

const DEFAULT_RECENT_LOG_CAPACITY: usize = 200;

/// Fixed-capacity in-memory recent log ring buffer included in `export_diagnostics`.
pub struct RecentLogBuffer {
    capacity: usize,
    lines: Mutex<VecDeque<String>>,
}

impl Default for RecentLogBuffer {
    fn default() -> Self {
        Self::new(DEFAULT_RECENT_LOG_CAPACITY)
    }
}

impl RecentLogBuffer {
    pub fn new(capacity: usize) -> Self {
        Self {
            capacity: capacity.max(16),
            lines: Mutex::new(VecDeque::with_capacity(capacity.max(16))),
        }
    }

    pub fn push(&self, line: impl Into<String>) {
        if let Ok(mut guard) = self.lines.lock() {
            if guard.len() == self.capacity {
                guard.pop_front();
            }
            guard.push_back(line.into());
        }
    }

    pub fn snapshot(&self) -> Vec<String> {
        self.lines
            .lock()
            .map(|g| g.iter().cloned().collect())
            .unwrap_or_default()
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DiagnosticsBundle {
    pub daemon_version: String,
    pub daemon_protocol_version: u32,
    pub agy_version: Option<String>,
    pub executor_backend: String,
    pub os: String,
    pub arch: String,
    pub active_turn: ActiveTurnStatus,
    pub config: Value,
    pub recent_logs: Vec<String>,
}

/// Build a redacted diagnostics bundle safe for bug reports.
pub fn build_diagnostics_bundle(
    cfg: &ServeConfig,
    agy_version: Option<String>,
    executor_backend: &str,
    active_turn: ActiveTurnStatus,
    raw_logs: &[String],
) -> DiagnosticsBundle {
    let mut cfg_val = json!({
        "agy_bin": cfg.agy_bin.to_string_lossy(),
        "work_dir": cfg.work_dir.to_string_lossy(),
        "tmp_dir": cfg.tmp_dir.to_string_lossy(),
        "home_dir": cfg.home_dir.to_string_lossy(),
        "mcp_sock": cfg.mcp_sock.to_string_lossy(),
        "app_package": cfg.app_package,
        "enable_wire_log": cfg.enable_wire_log,
        "ring_capacity": cfg.ring_capacity,
        "approval_timeout_secs": cfg.approval_timeout_secs,
        "cancel_grace_ms": cfg.cancel_grace_ms,
        "http_proxy": cfg.http_proxy,
        "https_proxy": cfg.https_proxy,
        "all_proxy": cfg.all_proxy,
        "gemini_api_key_mode": cfg.is_gemini_api_key_mode(),
    });
    redact_json_value(&mut cfg_val);

    let recent_logs = raw_logs
        .iter()
        .map(|line| redact_sensitive_text(line))
        .collect();

    DiagnosticsBundle {
        daemon_version: env!("CARGO_PKG_VERSION").to_string(),
        daemon_protocol_version: DAEMON_PROTOCOL_VERSION,
        agy_version,
        executor_backend: executor_backend.to_string(),
        os: std::env::consts::OS.to_string(),
        arch: std::env::consts::ARCH.to_string(),
        active_turn,
        config: cfg_val,
        recent_logs,
    }
}

/// Recursively redact sensitive JSON fields and string values in place.
pub fn redact_json_value(val: &mut Value) {
    match val {
        Value::String(s) => {
            *s = redact_sensitive_text(s);
        }
        Value::Array(items) => {
            for item in items {
                redact_json_value(item);
            }
        }
        Value::Object(map) => {
            let is_notification_obj = map.contains_key("package")
                && (map.contains_key("title")
                    || map.contains_key("text")
                    || map.contains_key("sub_text"));

            for (key, value) in map.iter_mut() {
                let lower = key.to_ascii_lowercase();
                if matches!(
                    lower.as_str(),
                    "token" | "bearer" | "authorization" | "password" | "secret"
                ) {
                    *value = Value::String("[REDACTED_TOKEN]".to_string());
                    continue;
                }
                if matches!(
                    lower.as_str(),
                    "api_key" | "apikey" | "gemini_api_key" | "x-goog-api-key"
                ) {
                    *value = Value::String("[REDACTED_API_KEY]".to_string());
                    continue;
                }
                if matches!(
                    lower.as_str(),
                    "access_token"
                        | "refresh_token"
                        | "id_token"
                        | "oauth_code"
                        | "auth_code"
                        | "authorization_code"
                ) {
                    *value = Value::String("[REDACTED_OAUTH]".to_string());
                    continue;
                }
                if matches!(
                    lower.as_str(),
                    "email" | "user_email" | "account_email" | "mail"
                ) {
                    *value = Value::String("[REDACTED_EMAIL]".to_string());
                    continue;
                }
                if matches!(
                    lower.as_str(),
                    "image_bytes" | "screenshot" | "base64" | "image_base64"
                ) {
                    *value = Value::String("[REDACTED_BASE64_IMAGE]".to_string());
                    continue;
                }
                if lower == "data"
                    && let Some(s) = value.as_str()
                    && looks_like_base64_blob(s, 64)
                {
                    *value = Value::String("[REDACTED_BASE64_IMAGE]".to_string());
                    continue;
                }
                if is_notification_obj && matches!(lower.as_str(), "title" | "text" | "sub_text") {
                    *value = Value::String("[REDACTED_NOTIFICATION]".to_string());
                    continue;
                }
                redact_json_value(value);
            }
        }
        _ => {}
    }
}

/// Deterministic, zero-ReDoS multi-pass redactor for arbitrary log and diagnostic strings.
///
/// Strips:
/// - Base64 image data URIs and long base64 payloads (>= 128 chars)
/// - Bearer tokens
/// - OAuth tokens (`ya29.*`, `1//*`) and `code=` / `access_token=` / `refresh_token=`
/// - API keys (`AIza*`, `sk-*`, `GEMINI_API_KEY=*`)
/// - Notification raw text fields (`android.title=`, `android.text=`, `android.subText=`)
/// - Proxy URL credentials (`scheme://user:pass@host`)
/// - Account email addresses (`user@example.com`)
pub fn redact_sensitive_text(input: &str) -> String {
    let mut s = input.to_string();
    s = redact_data_uri_base64(&s);
    s = redact_proxy_userinfo(&s);
    s = redact_bearer_tokens(&s);
    s = redact_prefixed_secret(&s, "ya29.", "[REDACTED_OAUTH]");
    s = redact_prefixed_secret(&s, "1//", "[REDACTED_OAUTH]");
    s = redact_prefixed_secret(&s, "AIza", "[REDACTED_API_KEY]");
    s = redact_prefixed_secret(&s, "sk-", "[REDACTED_API_KEY]");
    s = redact_kv_secret(&s, "GEMINI_API_KEY=", "[REDACTED_API_KEY]");
    s = redact_kv_secret(&s, "api_key=", "[REDACTED_API_KEY]");
    s = redact_kv_secret(&s, "access_token=", "[REDACTED_OAUTH]");
    s = redact_kv_secret(&s, "refresh_token=", "[REDACTED_OAUTH]");
    s = redact_kv_secret(&s, "code=", "[REDACTED_OAUTH]");
    s = redact_notification_line_fields(&s);
    s = redact_emails(&s);
    s = redact_long_base64_runs(&s, 128);
    s
}

fn redact_data_uri_base64(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    let mut rest = input;
    while let Some(idx) = rest.find("data:image/") {
        out.push_str(&rest[..idx]);
        let after = &rest[idx..];
        if let Some(b64_idx) = after.find(";base64,") {
            let payload_start = b64_idx + ";base64,".len();
            let payload_len = after[payload_start..]
                .bytes()
                .take_while(|b| is_base64_byte(*b))
                .count();
            out.push_str("[REDACTED_BASE64_IMAGE]");
            rest = &after[payload_start + payload_len..];
        } else {
            out.push_str("data:image/");
            rest = &after["data:image/".len()..];
        }
    }
    out.push_str(rest);
    out
}

fn redact_proxy_userinfo(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    let mut rest = input;
    while let Some(idx) = rest.find("://") {
        out.push_str(&rest[..idx + 3]);
        let after = &rest[idx + 3..];
        // Look up to the end of URL token for `@`
        let token_end = after
            .find(|c: char| c.is_whitespace() || matches!(c, '"' | '\'' | ',' | ')' | ']'))
            .unwrap_or(after.len());
        let token = &after[..token_end];
        if let Some(at_pos) = token.find('@') {
            out.push_str("[REDACTED]@");
            out.push_str(&token[at_pos + 1..]);
            rest = &after[token_end..];
        } else {
            rest = after;
        }
    }
    out.push_str(rest);
    out
}

fn redact_bearer_tokens(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    let bytes = input.as_bytes();
    let mut i = 0;
    while i < bytes.len() {
        if i + 7 <= bytes.len() && input[i..i + 7].eq_ignore_ascii_case("bearer ") {
            out.push_str("Bearer ");
            i += 7;
            let start = i;
            while i < bytes.len() && is_token_byte(bytes[i]) {
                i += 1;
            }
            if i > start {
                out.push_str("[REDACTED_TOKEN]");
            }
        } else {
            let ch = input[i..].chars().next().unwrap();
            out.push(ch);
            i += ch.len_utf8();
        }
    }
    out
}

fn redact_prefixed_secret(input: &str, prefix: &str, replacement: &str) -> String {
    let mut out = String::with_capacity(input.len());
    let mut rest = input;
    while let Some(idx) = rest.find(prefix) {
        out.push_str(&rest[..idx]);
        let after = &rest[idx + prefix.len()..];
        let tok_len = after.bytes().take_while(|b| is_token_byte(*b)).count();
        if tok_len >= 10 {
            out.push_str(replacement);
            rest = &after[tok_len..];
        } else {
            out.push_str(prefix);
            rest = after;
        }
    }
    out.push_str(rest);
    out
}

fn redact_kv_secret(input: &str, key_eq: &str, replacement: &str) -> String {
    let mut out = String::with_capacity(input.len());
    let mut rest = input;
    while let Some(idx) = rest.find(key_eq) {
        // Ensure boundary before key (not part of a longer identifier)
        let boundary_ok = idx == 0
            || !rest[..idx]
                .chars()
                .next_back()
                .is_some_and(|c| c.is_ascii_alphanumeric() || c == '_');
        if !boundary_ok {
            out.push_str(&rest[..idx + key_eq.len()]);
            rest = &rest[idx + key_eq.len()..];
            continue;
        }
        out.push_str(&rest[..idx + key_eq.len()]);
        let after = &rest[idx + key_eq.len()..];
        let val_len = after
            .bytes()
            .take_while(|b| {
                !b.is_ascii_whitespace()
                    && !matches!(*b, b'&' | b'"' | b'\'' | b',' | b'}' | b')' | b';')
            })
            .count();
        if val_len > 0 {
            out.push_str(replacement);
            rest = &after[val_len..];
        } else {
            rest = after;
        }
    }
    out.push_str(rest);
    out
}

fn redact_notification_line_fields(input: &str) -> String {
    let mut lines = Vec::new();
    for line in input.lines() {
        let mut replaced = None;
        for marker in ["android.title=", "android.text=", "android.subText="] {
            if let Some(pos) = line.find(marker) {
                let mut buf = String::from(&line[..pos + marker.len()]);
                buf.push_str("[REDACTED_NOTIFICATION]");
                replaced = Some(buf);
                break;
            }
        }
        lines.push(replaced.unwrap_or_else(|| line.to_string()));
    }
    if input.ends_with('\n') {
        let mut s = lines.join("\n");
        s.push('\n');
        s
    } else {
        lines.join("\n")
    }
}

fn redact_emails(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    let chars: Vec<(usize, char)> = input.char_indices().collect();
    let mut idx = 0;
    while idx < chars.len() {
        let (byte_pos, ch) = chars[idx];
        if is_email_local_char(ch) {
            let start_idx = idx;
            while idx < chars.len() && is_email_local_char(chars[idx].1) {
                idx += 1;
            }
            if idx < chars.len() && chars[idx].1 == '@' && idx > start_idx {
                let at_idx = idx;
                idx += 1;
                let domain_start = idx;
                let mut has_dot = false;
                while idx < chars.len() && is_email_domain_char(chars[idx].1) {
                    if chars[idx].1 == '.' {
                        has_dot = true;
                    }
                    idx += 1;
                }
                let domain_len = idx - domain_start;
                if has_dot && domain_len >= 4 {
                    out.push_str("[REDACTED_EMAIL]");
                    continue;
                }
                // Not an email; emit scanned slice verbatim
                let end_byte = if idx < chars.len() {
                    chars[idx].0
                } else {
                    input.len()
                };
                out.push_str(&input[chars[start_idx].0..end_byte]);
                let _ = at_idx;
                continue;
            }
            let end_byte = if idx < chars.len() {
                chars[idx].0
            } else {
                input.len()
            };
            out.push_str(&input[byte_pos..end_byte]);
        } else {
            out.push(ch);
            idx += 1;
        }
    }
    out
}

fn redact_long_base64_runs(input: &str, min_len: usize) -> String {
    let mut out = String::with_capacity(input.len());
    let bytes = input.as_bytes();
    let mut i = 0;
    while i < bytes.len() {
        if is_base64_byte(bytes[i]) {
            let start = i;
            while i < bytes.len() && is_base64_byte(bytes[i]) {
                i += 1;
            }
            let slice = &input[start..i];
            if slice.len() >= min_len && looks_like_base64_blob(slice, min_len) {
                out.push_str("[REDACTED_BASE64_IMAGE]");
            } else {
                out.push_str(slice);
            }
        } else {
            let ch = input[i..].chars().next().unwrap();
            out.push(ch);
            i += ch.len_utf8();
        }
    }
    out
}

fn looks_like_base64_blob(s: &str, min_len: usize) -> bool {
    if s.len() < min_len {
        return false;
    }
    if !s.bytes().all(is_base64_byte) {
        return false;
    }
    // Avoid false-positives on file paths (`/data/local/tmp/...` has many slashes, no mixed case+digits).
    let has_upper = s.bytes().any(|b| b.is_ascii_uppercase());
    let has_lower = s.bytes().any(|b| b.is_ascii_lowercase());
    let has_digit = s.bytes().any(|b| b.is_ascii_digit());
    has_upper && has_lower && has_digit
}

fn is_base64_byte(b: u8) -> bool {
    b.is_ascii_alphanumeric() || matches!(b, b'+' | b'/' | b'=' | b'-' | b'_')
}

fn is_token_byte(b: u8) -> bool {
    b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.' | b'/' | b'+' | b'=')
}

fn is_email_local_char(c: char) -> bool {
    c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '%' | '+' | '-')
}

fn is_email_domain_char(c: char) -> bool {
    c.is_ascii_alphanumeric() || matches!(c, '.' | '-')
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::config::{FileConfig, ServeArgs};

    #[test]
    fn export_diagnostics_redacts_tokens_oauth_apikeys_base64_notifications_and_emails() {
        let mut cfg = ServeConfig::resolve(FileConfig::default(), ServeArgs::default());
        cfg.http_proxy = Some("http://alice:supersecret@127.0.0.1:7890".to_string());

        let fake_b64 = "AbCdEf0123456789+/".repeat(12);
        let raw_logs = vec![
            "Authorization: Bearer secret_token_value_1234567890".to_string(),
            "callback?code=4/0AeaYSHAbCdEfGhIjKlMnOpQrStUvWxYz&state=1".to_string(),
            "oauth ya29.a0AfB_byC1234567890abcdef and GEMINI_API_KEY=AIzaSyD1234567890abcdefghijk"
                .to_string(),
            format!("img=data:image/jpeg;base64,{fake_b64}"),
            format!("raw_blob={fake_b64}"),
            "user logged in as dev.tester+1@example.com".to_string(),
            "    android.title=String (Bank OTP)\n    android.text=String (Your code is 884210)"
                .to_string(),
        ];

        let bundle = build_diagnostics_bundle(
            &cfg,
            Some("1.5.25".to_string()),
            "cli",
            ActiveTurnStatus::default(),
            &raw_logs,
        );

        let serialized = serde_json::to_string(&bundle).unwrap();
        assert!(!serialized.contains("supersecret"));
        assert!(!serialized.contains("secret_token_value_1234567890"));
        assert!(!serialized.contains("0AeaYSH"));
        assert!(!serialized.contains("ya29.a0AfB"));
        assert!(!serialized.contains("AIzaSyD1234567890"));
        assert!(!serialized.contains(&fake_b64));
        assert!(!serialized.contains("dev.tester+1@example.com"));
        assert!(!serialized.contains("884210"));
        assert!(!serialized.contains("Bank OTP"));

        assert!(serialized.contains("[REDACTED_TOKEN]"));
        assert!(serialized.contains("[REDACTED_OAUTH]"));
        assert!(serialized.contains("[REDACTED_API_KEY]"));
        assert!(serialized.contains("[REDACTED_BASE64_IMAGE]"));
        assert!(serialized.contains("[REDACTED_EMAIL]"));
        assert!(serialized.contains("[REDACTED_NOTIFICATION]"));

        // Also test JSON field-level redaction
        let mut obj = json!({
            "token": "abc",
            "api_key": "xyz",
            "email": "user@test.org",
            "notifications": [
                { "package": "com.bank", "title": "Secret", "text": "OTP 123456" }
            ],
            "data": fake_b64
        });
        redact_json_value(&mut obj);
        assert_eq!(obj["token"], "[REDACTED_TOKEN]");
        assert_eq!(obj["api_key"], "[REDACTED_API_KEY]");
        assert_eq!(obj["email"], "[REDACTED_EMAIL]");
        assert_eq!(obj["notifications"][0]["title"], "[REDACTED_NOTIFICATION]");
        assert_eq!(obj["notifications"][0]["text"], "[REDACTED_NOTIFICATION]");
        assert_eq!(obj["data"], "[REDACTED_BASE64_IMAGE]");
    }
}
