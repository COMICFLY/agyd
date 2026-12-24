use anyhow::{Context, Result};
use serde::{Deserialize, Serialize};
use serde_json::value::RawValue;
use std::fs::{File, OpenOptions};
use std::io::{self, Write};
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::time::{SystemTime, UNIX_EPOCH};
use thiserror::Error;
use tokio::io::{AsyncBufRead, AsyncBufReadExt};

/// Hard per-line frame limit mandated by `AGENTS.md` (16 MiB).
pub const MAX_ACP_LINE_BYTES: usize = 16 * 1024 * 1024;

/// Tolerant JSON-RPC 2.0 frame preserving optional raw payloads via `Option<Box<RawValue>>`.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct RpcFrame {
    #[serde(default)]
    pub jsonrpc: Option<String>,
    #[serde(default)]
    pub id: Option<Box<RawValue>>,
    #[serde(default)]
    pub method: Option<String>,
    #[serde(default)]
    pub params: Option<Box<RawValue>>,
    #[serde(default)]
    pub result: Option<Box<RawValue>>,
    #[serde(default)]
    pub error: Option<Box<RawValue>>,
}

/// Three-way JSON-RPC dispatch classification.
#[derive(Debug)]
pub enum RpcDispatch {
    Response {
        id: Box<RawValue>,
        result: Option<Box<RawValue>>,
        error: Option<Box<RawValue>>,
    },
    ServerRequest {
        id: Box<RawValue>,
        method: String,
        params: Option<Box<RawValue>>,
    },
    Notification {
        method: String,
        params: Option<Box<RawValue>>,
    },
}

#[derive(Debug, Error)]
pub enum RpcFrameError {
    #[error("invalid JSON-RPC frame: {0}")]
    InvalidJson(#[from] serde_json::Error),
    #[error("unclassified JSON-RPC frame: missing both `id` and `method`")]
    Unclassified,
}

impl RpcFrame {
    pub fn parse_bytes(line: &[u8]) -> Result<Self, RpcFrameError> {
        let frame: Self = serde_json::from_slice(line)?;
        Ok(frame)
    }

    /// Classify frame into Response / ServerRequest / Notification.
    pub fn classify(self) -> Result<RpcDispatch, RpcFrameError> {
        match (self.id, self.method) {
            (Some(id), Some(method)) => Ok(RpcDispatch::ServerRequest {
                id,
                method,
                params: self.params,
            }),
            (Some(id), None) => Ok(RpcDispatch::Response {
                id,
                result: self.result,
                error: self.error,
            }),
            (None, Some(method)) => Ok(RpcDispatch::Notification {
                method,
                params: self.params,
            }),
            (None, None) => Err(RpcFrameError::Unclassified),
        }
    }
}

/// Result of `read_line_capped`.
#[derive(Debug, PartialEq, Eq)]
pub enum LineReadOutcome {
    /// Complete line within `max_bytes` (trailing `\r\n` or `\n` stripped).
    Line(Vec<u8>),
    /// Line exceeded `max_bytes`; remaining bytes up to and including `\n` were drained
    /// without consuming any bytes belonging to the following frame.
    Oversized { discarded_bytes: usize },
    /// Clean EOF reached with no remaining bytes.
    Eof,
}

/// Asynchronously read a single `\n`-delimited line capped at `max_bytes`.
///
/// When a line exceeds `max_bytes`, this function switches into zero-allocation drain mode
/// and consumes strictly up to and including the terminating `\n`, guaranteeing the next
/// call starts cleanly at byte 0 of the next valid frame.
pub async fn read_line_capped<R: AsyncBufRead + Unpin>(
    reader: &mut R,
    max_bytes: usize,
) -> io::Result<LineReadOutcome> {
    let mut out = Vec::new();
    let mut oversized = false;
    let mut discarded_bytes: usize = 0;

    loop {
        let buf = reader.fill_buf().await?;
        if buf.is_empty() {
            if oversized {
                return Ok(LineReadOutcome::Oversized { discarded_bytes });
            }
            if !out.is_empty() {
                if out.last() == Some(&b'\r') {
                    out.pop();
                }
                return Ok(LineReadOutcome::Line(out));
            }
            return Ok(LineReadOutcome::Eof);
        }

        if let Some(nl_pos) = buf.iter().position(|&b| b == b'\n') {
            if oversized {
                discarded_bytes = discarded_bytes.saturating_add(nl_pos);
                reader.consume(nl_pos + 1);
                return Ok(LineReadOutcome::Oversized { discarded_bytes });
            }

            // Exclude optional trailing '\r' before '\n' from the payload length check.
            let line_chunk = &buf[..nl_pos];
            let effective_total = out.len().saturating_add(line_chunk.len());
            let trailing_cr = if !line_chunk.is_empty() {
                line_chunk.last() == Some(&b'\r')
            } else {
                out.last() == Some(&b'\r')
            };
            let normalized_len = if trailing_cr {
                effective_total.saturating_sub(1)
            } else {
                effective_total
            };

            if normalized_len > max_bytes {
                reader.consume(nl_pos + 1);
                return Ok(LineReadOutcome::Oversized {
                    discarded_bytes: effective_total,
                });
            }

            out.extend_from_slice(line_chunk);
            reader.consume(nl_pos + 1);
            if out.last() == Some(&b'\r') {
                out.pop();
            }
            return Ok(LineReadOutcome::Line(out));
        }

        // No '\n' found in the current buffer chunk.
        let chunk_len = buf.len();
        if oversized {
            discarded_bytes = discarded_bytes.saturating_add(chunk_len);
            reader.consume(chunk_len);
            continue;
        }

        // Allow 1 extra byte if the last byte is '\r' and could be followed by '\n' in next chunk.
        let next_len = out.len().saturating_add(chunk_len);
        let limit_with_cr = if buf.last() == Some(&b'\r') {
            max_bytes.saturating_add(1)
        } else {
            max_bytes
        };

        if next_len > limit_with_cr {
            oversized = true;
            discarded_bytes = next_len;
            out.clear();
            out.shrink_to_fit();
            reader.consume(chunk_len);
        } else {
            out.extend_from_slice(buf);
            reader.consume(chunk_len);
        }
    }
}

#[derive(Debug, Clone, Copy)]
pub enum WireDirection {
    ToAgy,
    FromAgy,
}

/// Optional developer-only raw ACP wire capture (`acp_wire.log`, mode `0o600` in `TMPDIR`).
///
/// Disabled by default per `AGENTS.md`.
pub struct WireLogger {
    path: PathBuf,
    file: Mutex<File>,
}

impl WireLogger {
    pub fn open_if_enabled(enabled: bool, tmp_dir: &Path) -> Result<Option<Self>> {
        if !enabled {
            return Ok(None);
        }

        std::fs::create_dir_all(tmp_dir)
            .with_context(|| format!("failed to create TMPDIR {}", tmp_dir.display()))?;

        let path = tmp_dir.join("acp_wire.log");
        let mut opts = OpenOptions::new();
        opts.create(true).append(true).write(true);

        #[cfg(unix)]
        {
            use std::os::unix::fs::OpenOptionsExt;
            opts.mode(0o600);
        }

        let file = opts
            .open(&path)
            .with_context(|| format!("failed to open wire log {}", path.display()))?;

        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            std::fs::set_permissions(&path, std::fs::Permissions::from_mode(0o600))
                .with_context(|| format!("failed to chmod 0600 on {}", path.display()))?;
        }

        Ok(Some(Self {
            path,
            file: Mutex::new(file),
        }))
    }

    pub fn path(&self) -> &Path {
        &self.path
    }

    pub fn record(&self, dir: WireDirection, payload: &[u8]) {
        let ts = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_millis())
            .unwrap_or(0);
        let tag = match dir {
            WireDirection::ToAgy => "->",
            WireDirection::FromAgy => "<-",
        };
        if let Ok(mut file) = self.file.lock() {
            let _ = write!(file, "[{ts}] {tag} ");
            let _ = file.write_all(payload);
            let _ = writeln!(file);
            let _ = file.flush();
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use tokio::io::BufReader;

    #[tokio::test]
    async fn read_line_capped_drains_oversized_line_without_swallowing_next_frame() {
        let input = b"{\"ok\":1}\n0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ\n{\"ok\":2}\r\n";
        // Tiny internal buffer (4 bytes) to exercise multi-chunk draining.
        let mut reader = BufReader::with_capacity(4, &input[..]);

        let first = read_line_capped(&mut reader, 16).await.expect("first");
        assert_eq!(first, LineReadOutcome::Line(b"{\"ok\":1}".to_vec()));

        let second = read_line_capped(&mut reader, 16).await.expect("second");
        assert_eq!(
            second,
            LineReadOutcome::Oversized {
                discarded_bytes: 36
            }
        );

        let third = read_line_capped(&mut reader, 16).await.expect("third");
        assert_eq!(third, LineReadOutcome::Line(b"{\"ok\":2}".to_vec()));

        let eof = read_line_capped(&mut reader, 16).await.expect("eof");
        assert_eq!(eof, LineReadOutcome::Eof);
    }

    #[tokio::test]
    async fn read_line_capped_handles_exact_boundary_and_eof_oversized() {
        let input = b"12345678\r\nabcdefgh\n0123456789";
        let mut reader = BufReader::with_capacity(3, &input[..]);

        assert_eq!(
            read_line_capped(&mut reader, 8).await.unwrap(),
            LineReadOutcome::Line(b"12345678".to_vec())
        );
        assert_eq!(
            read_line_capped(&mut reader, 8).await.unwrap(),
            LineReadOutcome::Line(b"abcdefgh".to_vec())
        );
        assert_eq!(
            read_line_capped(&mut reader, 8).await.unwrap(),
            LineReadOutcome::Oversized {
                discarded_bytes: 10
            }
        );
        assert_eq!(
            read_line_capped(&mut reader, 8).await.unwrap(),
            LineReadOutcome::Eof
        );
    }

    #[test]
    fn rpc_frame_three_way_dispatch_and_tolerant_raw_values() {
        // 1. Response (has id, no method, unknown extra field ignored tolerantly)
        let resp = RpcFrame::parse_bytes(
            br#"{"jsonrpc":"2.0","id":42,"result":{"status":"ok"},"extra_unknown":123}"#,
        )
        .unwrap();
        match resp.classify().unwrap() {
            RpcDispatch::Response { id, result, error } => {
                assert_eq!(id.get(), "42");
                assert!(result.is_some());
                assert!(error.is_none());
            }
            other => panic!("expected Response, got {other:?}"),
        }

        // 2. ServerRequest (has BOTH id and method)
        let req = RpcFrame::parse_bytes(
            br#"{"jsonrpc":"2.0","id":"req-7","method":"session/request_permission","params":{"tool":"device_shell"}}"#,
        )
        .unwrap();
        match req.classify().unwrap() {
            RpcDispatch::ServerRequest { id, method, params } => {
                assert_eq!(id.get(), "\"req-7\"");
                assert_eq!(method, "session/request_permission");
                assert!(params.is_some());
            }
            other => panic!("expected ServerRequest, got {other:?}"),
        }

        // 3. Notification (has method, no id)
        let notif = RpcFrame::parse_bytes(
            br#"{"jsonrpc":"2.0","method":"session/update","params":{"delta":"hi"}}"#,
        )
        .unwrap();
        match notif.classify().unwrap() {
            RpcDispatch::Notification { method, params } => {
                assert_eq!(method, "session/update");
                assert!(params.is_some());
            }
            other => panic!("expected Notification, got {other:?}"),
        }

        // 4. Malformed frame (neither id nor method)
        let malformed = RpcFrame::parse_bytes(br#"{"jsonrpc":"2.0"}"#).unwrap();
        assert!(matches!(
            malformed.classify(),
            Err(RpcFrameError::Unclassified)
        ));
    }
}
