//! Strictly-loopback HTTP CONNECT bridge for the privilege-dropped `agy` child.
//!
//! Official Linux-musl `agy` resolves DNS via `/etc/resolv.conf`, which does not exist on
//! Android. When no user proxy is configured, `agyd serve` exposes this tunnel on
//! `127.0.0.1:<random>` and injects it as `HTTP(S)_PROXY`, so hostname resolution happens
//! inside `agyd` via the platform resolver (netd / VPN TUN aware).
//!
//! Hardening: binds 127.0.0.1 only, accepts `CONNECT` exclusively, only to port 443,
//! bounded header size and header/connect timeouts. Never a general model API gateway.

use anyhow::{Context, Result, bail};
use std::time::Duration;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream};
use tokio::sync::watch;

const MAX_HEADER_BYTES: usize = 8 * 1024;
const ALLOWED_PORT: u16 = 443;
const HEADER_TIMEOUT: Duration = Duration::from_secs(10);
const CONNECT_TIMEOUT: Duration = Duration::from_secs(15);

/// Parse `CONNECT host:port HTTP/1.1` request line into `(host, port)`.
pub fn parse_connect_target(header: &str) -> Option<(String, u16)> {
    let line = header.lines().next()?;
    let mut parts = line.split_whitespace();
    let method = parts.next()?;
    if !method.eq_ignore_ascii_case("CONNECT") {
        return None;
    }
    let target = parts.next()?;
    let (host, port) = target.rsplit_once(':')?;
    let host = host.trim_start_matches('[').trim_end_matches(']');
    if host.is_empty() {
        return None;
    }
    let port: u16 = port.parse().ok()?;
    Some((host.to_string(), port))
}

/// Start the loopback bridge and return its bound port.
pub async fn start(shutdown: watch::Receiver<bool>) -> Result<u16> {
    let listener = TcpListener::bind("127.0.0.1:0")
        .await
        .context("failed to bind loopback CONNECT bridge")?;
    let port = listener.local_addr()?.port();
    tokio::spawn(accept_loop(listener, shutdown));
    Ok(port)
}

async fn accept_loop(listener: TcpListener, mut shutdown: watch::Receiver<bool>) {
    loop {
        tokio::select! {
            _ = shutdown.changed() => {
                if *shutdown.borrow() {
                    break;
                }
            }
            accepted = listener.accept() => {
                let Ok((stream, _)) = accepted else { continue };
                tokio::spawn(async move {
                    if let Err(err) = handle_client(stream).await {
                        tracing::debug!(error = %err, "CONNECT bridge session ended");
                    }
                });
            }
        }
    }
}

async fn read_header(client: &mut TcpStream, buf: &mut Vec<u8>) -> Result<()> {
    let mut byte = [0u8; 1];
    loop {
        let n = client.read(&mut byte).await?;
        if n == 0 {
            bail!("client closed before CONNECT header completed");
        }
        buf.push(byte[0]);
        if buf.ends_with(b"\r\n\r\n") {
            return Ok(());
        }
        if buf.len() > MAX_HEADER_BYTES {
            bail!("CONNECT header exceeded {MAX_HEADER_BYTES} bytes");
        }
    }
}

async fn handle_client(mut client: TcpStream) -> Result<()> {
    let mut buf = Vec::with_capacity(256);
    tokio::time::timeout(HEADER_TIMEOUT, read_header(&mut client, &mut buf))
        .await
        .context("timed out reading CONNECT header")??;

    let header = String::from_utf8_lossy(&buf);
    let Some((host, port)) = parse_connect_target(&header) else {
        client
            .write_all(b"HTTP/1.1 405 Method Not Allowed\r\n\r\n")
            .await?;
        return Ok(());
    };
    if port != ALLOWED_PORT {
        client.write_all(b"HTTP/1.1 403 Forbidden\r\n\r\n").await?;
        return Ok(());
    }

    let mut upstream = match tokio::time::timeout(
        CONNECT_TIMEOUT,
        TcpStream::connect((host.as_str(), port)),
    )
    .await
    {
        Ok(Ok(s)) => s,
        _ => {
            client
                .write_all(b"HTTP/1.1 502 Bad Gateway\r\n\r\n")
                .await?;
            return Ok(());
        }
    };

    client
        .write_all(b"HTTP/1.1 200 Connection Established\r\n\r\n")
        .await?;
    let _ = tokio::io::copy_bidirectional(&mut client, &mut upstream).await;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_connect_targets_including_ipv6() {
        assert_eq!(
            parse_connect_target("CONNECT oauth2.googleapis.com:443 HTTP/1.1\r\nHost: x\r\n\r\n"),
            Some(("oauth2.googleapis.com".to_string(), 443))
        );
        assert_eq!(
            parse_connect_target("CONNECT [2001:db8::1]:443 HTTP/1.1\r\n\r\n"),
            Some(("2001:db8::1".to_string(), 443))
        );
        assert_eq!(parse_connect_target("GET / HTTP/1.1\r\n\r\n"), None);
        assert_eq!(parse_connect_target("CONNECT :443 HTTP/1.1\r\n\r\n"), None);
        assert_eq!(
            parse_connect_target("CONNECT host:notaport HTTP/1.1\r\n\r\n"),
            None
        );
    }

    #[tokio::test]
    async fn rejects_non_connect_and_non_443_targets() {
        let (_tx, rx) = watch::channel(false);
        let port = start(rx).await.expect("start bridge");

        let mut s = TcpStream::connect(("127.0.0.1", port)).await.unwrap();
        s.write_all(b"CONNECT 127.0.0.1:80 HTTP/1.1\r\n\r\n")
            .await
            .unwrap();
        let mut resp = vec![0u8; 64];
        let n = s.read(&mut resp).await.unwrap();
        assert!(String::from_utf8_lossy(&resp[..n]).starts_with("HTTP/1.1 403"));

        let mut s2 = TcpStream::connect(("127.0.0.1", port)).await.unwrap();
        s2.write_all(b"GET http://example.com/ HTTP/1.1\r\n\r\n")
            .await
            .unwrap();
        let n2 = s2.read(&mut resp).await.unwrap();
        assert!(String::from_utf8_lossy(&resp[..n2]).starts_with("HTTP/1.1 405"));
    }
}
