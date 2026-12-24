use crate::acp::frame::{LineReadOutcome, MAX_ACP_LINE_BYTES, read_line_capped};
#[cfg(unix)]
use anyhow::Context;
use anyhow::Result;
use serde_json::Value;
use std::future::Future;
use std::path::{Path, PathBuf};
use std::pin::Pin;
use std::sync::Arc;

pub type McpLineHandlerFuture = Pin<Box<dyn Future<Output = Option<Value>> + Send>>;
pub type McpLineHandler = Arc<dyn Fn(Vec<u8>) -> McpLineHandlerFuture + Send + Sync>;

/// Kernel `SO_PEERCRED` UID allowlist check.
///
/// Only UID 0 (root daemon/admin) and the configured dropped target UID running `agy` are permitted.
pub fn is_peer_uid_allowed(peer_uid: u32, allowed_dropped_uid: u32) -> bool {
    peer_uid == 0 || peer_uid == allowed_dropped_uid
}

/// Unix domain socket server hosting `mcp.sock` (default `/data/local/tmp/agyd/run/mcp.sock`)
/// with kernel `SO_PEERCRED` enforcement.
///
/// Receives raw MCP JSON-RPC 2.0 lines forwarded by `agyd mcp --sock <path>` and writes
/// JSON-RPC responses back over the same stream.
pub struct McpSockServer {
    sock_path: PathBuf,
    allowed_dropped_uid: u32,
}

impl McpSockServer {
    pub fn new(sock_path: PathBuf, allowed_dropped_uid: u32) -> Self {
        Self {
            sock_path,
            allowed_dropped_uid,
        }
    }

    pub fn sock_path(&self) -> &Path {
        &self.sock_path
    }

    #[cfg(unix)]
    pub async fn run(
        self,
        handler: McpLineHandler,
        mut shutdown: tokio::sync::watch::Receiver<bool>,
    ) -> Result<()> {
        use std::os::unix::fs::PermissionsExt;
        use tokio::io::{AsyncWriteExt, BufReader};
        use tokio::net::UnixListener;

        if let Some(parent) = self.sock_path.parent() {
            std::fs::create_dir_all(parent).with_context(|| {
                format!("failed to create socket parent dir {}", parent.display())
            })?;
            if let Some(grandparent) = parent.parent()
                && grandparent == Path::new("/data/local/tmp/agyd")
            {
                let _ =
                    std::fs::set_permissions(grandparent, std::fs::Permissions::from_mode(0o711));
            }
            std::fs::set_permissions(parent, std::fs::Permissions::from_mode(0o711))
                .with_context(|| format!("failed to chmod 0711 on {}", parent.display()))?;
        }

        if self.sock_path.exists() {
            let _ = std::fs::remove_file(&self.sock_path);
        }

        let listener = UnixListener::bind(&self.sock_path)
            .with_context(|| format!("failed to bind MCP UDS {}", self.sock_path.display()))?;

        // Filesystem connectability is open while kernel SO_PEERCRED enforces the real UID allowlist.
        std::fs::set_permissions(&self.sock_path, std::fs::Permissions::from_mode(0o666))
            .with_context(|| format!("failed to chmod 0666 on {}", self.sock_path.display()))?;

        tracing::info!(
            sock = %self.sock_path.display(),
            allowed_dropped_uid = self.allowed_dropped_uid,
            "MCP Unix domain socket listening with SO_PEERCRED UID allowlist"
        );

        let allowed_uid = self.allowed_dropped_uid;
        loop {
            tokio::select! {
                _ = shutdown.changed() => {
                    if *shutdown.borrow() {
                        break;
                    }
                }
                accepted = listener.accept() => {
                    let (stream, _addr) = match accepted {
                        Ok(pair) => pair,
                        Err(err) => {
                            tracing::warn!(error = %err, "failed to accept MCP UDS connection");
                            continue;
                        }
                    };

                    let peer_cred = match stream.peer_cred() {
                        Ok(cred) => cred,
                        Err(err) => {
                            tracing::warn!(error = %err, "SO_PEERCRED lookup failed; rejecting MCP peer");
                            continue;
                        }
                    };

                    let peer_uid = peer_cred.uid();
                    if !is_peer_uid_allowed(peer_uid, allowed_uid) {
                        tracing::warn!(
                            peer_uid,
                            peer_pid = ?peer_cred.pid(),
                            allowed_uid,
                            "rejecting unauthorized MCP UDS peer UID"
                        );
                        continue;
                    }

                    let handler = Arc::clone(&handler);
                    tokio::spawn(async move {
                        let (read_half, mut write_half) = stream.into_split();
                        let mut reader = BufReader::new(read_half);
                        loop {
                            match read_line_capped(&mut reader, MAX_ACP_LINE_BYTES).await {
                                Ok(LineReadOutcome::Line(line)) => {
                                    if line.is_empty() {
                                        continue;
                                    }
                                    if let Some(response) = handler(line).await
                                        && let Ok(mut encoded) = serde_json::to_vec(&response)
                                    {
                                        encoded.push(b'\n');
                                        if write_half.write_all(&encoded).await.is_err() {
                                            break;
                                        }
                                        let _ = write_half.flush().await;
                                    }
                                }
                                Ok(LineReadOutcome::Oversized { discarded_bytes }) => {
                                    tracing::warn!(discarded_bytes, "dropped oversized MCP UDS line");
                                    let resp = serde_json::json!({
                                        "jsonrpc": "2.0",
                                        "id": null,
                                        "error": {
                                            "code": -32600,
                                            "message": "MCP JSON-RPC frame exceeded 16 MiB cap"
                                        }
                                    });
                                    if let Ok(mut encoded) = serde_json::to_vec(&resp) {
                                        encoded.push(b'\n');
                                        let _ = write_half.write_all(&encoded).await;
                                        let _ = write_half.flush().await;
                                    }
                                }
                                Ok(LineReadOutcome::Eof) | Err(_) => break,
                            }
                        }
                    });
                }
            }
        }

        let _ = std::fs::remove_file(&self.sock_path);
        Ok(())
    }

    #[cfg(not(unix))]
    pub async fn run(
        self,
        _handler: McpLineHandler,
        mut shutdown: tokio::sync::watch::Receiver<bool>,
    ) -> Result<()> {
        tracing::warn!(
            sock = %self.sock_path.display(),
            allowed_dropped_uid = self.allowed_dropped_uid,
            "Unix domain socket + SO_PEERCRED server requires Linux/Android target; waiting for shutdown on non-Unix host"
        );
        let _ = shutdown.wait_for(|v| *v).await;
        Ok(())
    }
}

/// Client bridge for `agyd mcp --sock <path>`: forwards capped stdio MCP JSON-RPC frames
/// bidirectionally over `mcp.sock` with proper half-close semantics.
#[cfg(unix)]
pub async fn run_mcp_stdio_bridge(sock_path: &Path) -> Result<()> {
    use tokio::io::AsyncWriteExt;
    use tokio::net::UnixStream;

    let stream = UnixStream::connect(sock_path)
        .await
        .with_context(|| format!("failed to connect to MCP socket {}", sock_path.display()))?;
    let (mut sock_read, mut sock_write) = stream.into_split();

    let to_sock = tokio::spawn(async move {
        let mut stdin = tokio::io::stdin();
        let res = tokio::io::copy(&mut stdin, &mut sock_write).await;
        let _ = sock_write.shutdown().await;
        res
    });

    let mut stdout = tokio::io::stdout();
    let from_sock_res = tokio::io::copy(&mut sock_read, &mut stdout).await;
    let _ = stdout.flush().await;
    to_sock.abort();

    from_sock_res.context("mcp.sock -> stdout copy failed")?;
    Ok(())
}

#[cfg(not(unix))]
pub async fn run_mcp_stdio_bridge(sock_path: &Path) -> Result<()> {
    let _ = (
        read_line_capped::<tokio::io::BufReader<&[u8]>>,
        MAX_ACP_LINE_BYTES,
        LineReadOutcome::Eof,
    );
    anyhow::bail!(
        "`agyd mcp` UDS bridge ({}) is supported on Unix/Android targets only",
        sock_path.display()
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn peer_uid_allowlist_permits_only_root_and_target_dropped_uid() {
        assert!(is_peer_uid_allowed(0, 2000));
        assert!(is_peer_uid_allowed(2000, 2000));
        assert!(!is_peer_uid_allowed(10234, 2000));
        assert!(!is_peer_uid_allowed(1000, 2000));

        assert!(is_peer_uid_allowed(0, 10475));
        assert!(is_peer_uid_allowed(10475, 10475));
        assert!(!is_peer_uid_allowed(2000, 10475));
    }
}
