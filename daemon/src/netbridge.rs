//! Strictly-loopback HTTP CONNECT bridge for the privilege-dropped `agy` child.
//!
//! Privilege-dropped `agy` runs without `AID_INET` supplementary groups and has no
//! `/etc/resolv.conf` on Android, while `agyd` itself is statically linked against musl
//! (whose built-in resolver also looks for `/etc/resolv.conf` rather than Android's `netd`).
//! When no user proxy is configured, `agyd serve` exposes this tunnel on `127.0.0.1:<random>`
//! and injects it as `HTTP(S)_PROXY`, resolving hostnames directly via Android's
//! `/dev/socket/dnsproxyd` (respecting active Wi-Fi/cellular/VPN/Private DNS/FakeIP rules)
//! with fallback to standard `lookup_host` on non-Android hosts.
//!
//! Hardening: binds 127.0.0.1 only, accepts `CONNECT` exclusively, only to port 443,
//! strictly validates hostnames, and bounds header/DNS/connect timeouts. Never a general
//! model API gateway.

use anyhow::{Context, Result, bail};
use std::net::{IpAddr, SocketAddr};
#[cfg(any(unix, test))]
use std::net::{Ipv4Addr, Ipv6Addr, SocketAddrV4, SocketAddrV6};
use std::time::Duration;
#[cfg(any(unix, test))]
use tokio::io::AsyncRead;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream};
use tokio::sync::watch;
use tokio::task::JoinSet;

const MAX_HEADER_BYTES: usize = 8 * 1024;
const ALLOWED_PORT: u16 = 443;
const HEADER_TIMEOUT: Duration = Duration::from_secs(10);
const DNS_TIMEOUT: Duration = Duration::from_secs(8);
const CONNECT_TIMEOUT: Duration = Duration::from_secs(15);
const HAPPY_EYEBALLS_DELAY: Duration = Duration::from_millis(250);
const MAX_CONNECT_CANDIDATES: usize = 8;

#[cfg(unix)]
const DNSPROXYD_PATH: &str = "/dev/socket/dnsproxyd";
#[cfg(unix)]
const AI_ADDRCONFIG: i32 = 0x0400;
#[cfg(unix)]
const AF_UNSPEC: i32 = 0;
#[cfg(unix)]
const SOCK_STREAM: i32 = 1;

#[cfg(any(unix, test))]
const AF_INET_WIRE: i32 = 2;
#[cfg(any(unix, test))]
const AF_INET6_WIRE: i32 = 10;
#[cfg(any(unix, test))]
const MAX_STATUS_LINE_LEN: usize = 256;
#[cfg(any(unix, test))]
const MAX_DNS_ADDRS: usize = 64;
#[cfg(any(unix, test))]
const MAX_SOCKADDR_LEN: usize = 256;
#[cfg(any(unix, test))]
const MAX_CANONNAME_LEN: usize = 1024;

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

/// Strictly validate a DNS hostname before formatting a `dnsproxyd` request.
fn is_valid_dns_host(host: &str) -> bool {
    !host.is_empty()
        && host.len() <= 255
        && host != "^"
        && host
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'.' | b'-' | b'_'))
}

#[cfg(any(unix, test))]
async fn read_be_u32<R: AsyncRead + Unpin>(reader: &mut R) -> Result<u32> {
    let mut buf = [0u8; 4];
    reader.read_exact(&mut buf).await?;
    Ok(u32::from_be_bytes(buf))
}

#[cfg(any(unix, test))]
async fn read_nul_terminated_line<R: AsyncRead + Unpin>(reader: &mut R) -> Result<String> {
    let mut buf = Vec::with_capacity(32);
    let mut byte = [0u8; 1];
    loop {
        let n = reader.read(&mut byte).await?;
        if n == 0 {
            bail!("unexpected EOF reading dnsproxyd status");
        }
        if byte[0] == 0 {
            break;
        }
        buf.push(byte[0]);
        if buf.len() > MAX_STATUS_LINE_LEN {
            bail!("dnsproxyd status line exceeded {MAX_STATUS_LINE_LEN} bytes");
        }
    }
    Ok(String::from_utf8_lossy(&buf).trim().to_string())
}

/// Parse Android `netd` / `DnsResolver` `/dev/socket/dnsproxyd` `getaddrinfo` binary response.
///
/// Wire layout (AOSP `DnsProxyListener::GetAddrInfoHandler` / Bionic `android_getaddrinfo_proxy`):
/// - NUL-terminated ASCII response code (`"222\0"` for `ResponseCode::DnsProxyQueryResult`)
/// - Repeated entries while big-endian `u32` `has_next != 0`:
///   - `ai_flags` (`i32` BE), `ai_family` (`i32` BE), `ai_socktype` (`i32` BE),
///     `ai_protocol` (`i32` BE), `ai_addrlen` (`u32` BE)
///   - `ai_addrlen` bytes of raw `sockaddr_in` / `sockaddr_in6`
///   - `canonname_len` (`u32` BE) followed by `canonname_len` bytes
#[cfg(any(unix, test))]
pub(crate) async fn parse_dnsproxyd_response<R: AsyncRead + Unpin>(
    reader: &mut R,
    port: u16,
) -> Result<Vec<SocketAddr>> {
    let status = read_nul_terminated_line(reader).await?;
    if status != "222" && !status.starts_with("222 ") {
        bail!("dnsproxyd query failed: {status}");
    }

    let mut addrs = Vec::new();
    for _ in 0..MAX_DNS_ADDRS {
        let has_next = read_be_u32(reader).await?;
        if has_next == 0 {
            break;
        }

        let mut hdr = [0u8; 20];
        reader.read_exact(&mut hdr).await?;
        let ai_family = i32::from_be_bytes([hdr[4], hdr[5], hdr[6], hdr[7]]);
        let ai_addrlen = u32::from_be_bytes([hdr[16], hdr[17], hdr[18], hdr[19]]) as usize;
        if ai_addrlen > MAX_SOCKADDR_LEN {
            bail!("dnsproxyd sockaddr length {ai_addrlen} exceeds limit");
        }

        let mut addr_buf = vec![0u8; ai_addrlen];
        if ai_addrlen > 0 {
            reader.read_exact(&mut addr_buf).await?;
        }

        let parsed = match ai_family {
            AF_INET_WIRE if addr_buf.len() >= 8 => {
                let ip = Ipv4Addr::new(addr_buf[4], addr_buf[5], addr_buf[6], addr_buf[7]);
                Some(SocketAddr::V4(SocketAddrV4::new(ip, port)))
            }
            AF_INET6_WIRE if addr_buf.len() >= 24 => {
                let mut octets = [0u8; 16];
                octets.copy_from_slice(&addr_buf[8..24]);
                let scope_id = if addr_buf.len() >= 28 {
                    u32::from_ne_bytes([addr_buf[24], addr_buf[25], addr_buf[26], addr_buf[27]])
                } else {
                    0
                };
                Some(SocketAddr::V6(SocketAddrV6::new(
                    Ipv6Addr::from(octets),
                    port,
                    0,
                    scope_id,
                )))
            }
            _ => None,
        };
        if let Some(sa) = parsed
            && !addrs.contains(&sa)
        {
            addrs.push(sa);
        }

        let canon_len = read_be_u32(reader).await? as usize;
        if canon_len > MAX_CANONNAME_LEN {
            bail!("dnsproxyd canonname length {canon_len} exceeds limit");
        }
        if canon_len > 0 {
            let mut discard = vec![0u8; canon_len];
            reader.read_exact(&mut discard).await?;
        }
    }

    Ok(addrs)
}

#[cfg(unix)]
async fn query_dnsproxyd_once(
    socket_path: &std::path::Path,
    host: &str,
    port: u16,
    ai_flags: i32,
) -> std::result::Result<Result<Vec<SocketAddr>>, std::io::Error> {
    let mut stream = tokio::net::UnixStream::connect(socket_path).await?;
    let cmd = format!("getaddrinfo {host} ^ {ai_flags} {AF_UNSPEC} {SOCK_STREAM} 0 0\0");
    if let Err(err) = stream.write_all(cmd.as_bytes()).await {
        return Ok(Err(err.into()));
    }
    if let Err(err) = stream.flush().await {
        return Ok(Err(err.into()));
    }
    Ok(parse_dnsproxyd_response(&mut stream, port).await)
}

#[cfg(unix)]
pub(crate) async fn resolve_via_dnsproxyd_path(
    socket_path: &std::path::Path,
    host: &str,
    port: u16,
) -> std::result::Result<Result<Vec<SocketAddr>>, std::io::Error> {
    match query_dnsproxyd_once(socket_path, host, port, AI_ADDRCONFIG).await? {
        Ok(addrs) if !addrs.is_empty() => Ok(Ok(addrs)),
        first_res => {
            // Retry without AI_ADDRCONFIG in case a VPN-only route hides interface address flags.
            match query_dnsproxyd_once(socket_path, host, port, 0).await? {
                Ok(addrs) if !addrs.is_empty() => Ok(Ok(addrs)),
                retry_res => Ok(first_res.and(retry_res)),
            }
        }
    }
}

/// Interleave IPv4 and IPv6 candidates (IPv4-first) so Happy Eyeballs avoids common mobile 5G /
/// TPROXY IPv6 blackholes while still racing IPv6 within 250 ms if IPv4 is unavailable.
fn interleave_families(addrs: &[SocketAddr]) -> Vec<SocketAddr> {
    let mut v4 = Vec::new();
    let mut v6 = Vec::new();
    for &addr in addrs {
        if addr.is_ipv4() {
            v4.push(addr);
        } else {
            v6.push(addr);
        }
    }
    let mut out = Vec::with_capacity(addrs.len());
    let mut i4 = v4.into_iter();
    let mut i6 = v6.into_iter();
    loop {
        match (i4.next(), i6.next()) {
            (Some(a), Some(b)) => {
                out.push(a);
                out.push(b);
            }
            (Some(a), None) => out.push(a),
            (None, Some(b)) => out.push(b),
            (None, None) => break,
        }
    }
    out
}

/// Configure `TCP_NODELAY` and aggressive TCP keepalive (20 s idle / 10 s interval / 3 probes)
/// so long-thinking SSE streams are not silently dropped by mobile 5G NAT or proxy idle timers.
fn tune_tcp_stream(stream: &TcpStream, enable_keepalive: bool) {
    let _ = stream.set_nodelay(true);
    #[cfg(unix)]
    if enable_keepalive {
        use std::os::fd::AsRawFd;
        let fd = stream.as_raw_fd();
        unsafe {
            let one: libc::c_int = 1;
            let _ = libc::setsockopt(
                fd,
                libc::SOL_SOCKET,
                libc::SO_KEEPALIVE,
                (&one as *const libc::c_int).cast(),
                std::mem::size_of::<libc::c_int>() as libc::socklen_t,
            );
            #[cfg(any(target_os = "linux", target_os = "android"))]
            {
                let idle: libc::c_int = 20;
                let intvl: libc::c_int = 10;
                let cnt: libc::c_int = 3;
                let _ = libc::setsockopt(
                    fd,
                    libc::IPPROTO_TCP,
                    libc::TCP_KEEPIDLE,
                    (&idle as *const libc::c_int).cast(),
                    std::mem::size_of::<libc::c_int>() as libc::socklen_t,
                );
                let _ = libc::setsockopt(
                    fd,
                    libc::IPPROTO_TCP,
                    libc::TCP_KEEPINTVL,
                    (&intvl as *const libc::c_int).cast(),
                    std::mem::size_of::<libc::c_int>() as libc::socklen_t,
                );
                let _ = libc::setsockopt(
                    fd,
                    libc::IPPROTO_TCP,
                    libc::TCP_KEEPCNT,
                    (&cnt as *const libc::c_int).cast(),
                    std::mem::size_of::<libc::c_int>() as libc::socklen_t,
                );
            }
        }
    }
    #[cfg(not(unix))]
    let _ = enable_keepalive;
}

async fn resolve_host(host: &str, port: u16) -> Result<Vec<SocketAddr>> {
    if let Ok(ip) = host.parse::<IpAddr>() {
        return Ok(vec![SocketAddr::new(ip, port)]);
    }
    if !is_valid_dns_host(host) {
        bail!("invalid hostname for CONNECT: {host}");
    }

    #[cfg(unix)]
    {
        let sock_path = std::path::Path::new(DNSPROXYD_PATH);
        if sock_path.exists() {
            match tokio::time::timeout(
                DNS_TIMEOUT,
                resolve_via_dnsproxyd_path(sock_path, host, port),
            )
            .await
            {
                Ok(Ok(Ok(addrs))) if !addrs.is_empty() => return Ok(addrs),
                Ok(Ok(Ok(_))) => {
                    if !std::path::Path::new("/etc/resolv.conf").exists() {
                        bail!("dnsproxyd returned no addresses for {host}");
                    }
                }
                Ok(Ok(Err(err))) => {
                    if !std::path::Path::new("/etc/resolv.conf").exists() {
                        return Err(err)
                            .with_context(|| format!("dnsproxyd lookup failed for {host}"));
                    }
                    tracing::debug!(host = %host, error = %err, "dnsproxyd query failed; falling back to lookup_host");
                }
                Ok(Err(io_err)) => {
                    tracing::debug!(host = %host, error = %io_err, "failed to connect to dnsproxyd; falling back to lookup_host");
                }
                Err(_) => {
                    if !std::path::Path::new("/etc/resolv.conf").exists() {
                        bail!("dnsproxyd lookup timed out for {host}");
                    }
                }
            }
        }
    }

    let resolved: Vec<SocketAddr> =
        tokio::time::timeout(DNS_TIMEOUT, tokio::net::lookup_host((host, port)))
            .await
            .with_context(|| format!("DNS lookup timed out for {host}"))??
            .collect();
    if resolved.is_empty() {
        bail!("DNS lookup returned no addresses for {host}");
    }
    Ok(resolved)
}

async fn connect_happy_eyeballs(addrs: &[SocketAddr]) -> Result<TcpStream> {
    let ordered = interleave_families(addrs);
    if ordered.is_empty() {
        bail!("no upstream addresses to connect");
    }
    let candidates: Vec<SocketAddr> = ordered.into_iter().take(MAX_CONNECT_CANDIDATES).collect();
    if candidates.len() == 1 {
        return TcpStream::connect(candidates[0])
            .await
            .with_context(|| format!("TCP connect failed to {}", candidates[0]));
    }

    let mut set: JoinSet<(SocketAddr, std::io::Result<TcpStream>)> = JoinSet::new();
    let mut next_idx = 0usize;
    let mut last_err: Option<String> = None;

    // Kick off the first candidate immediately.
    let first = candidates[next_idx];
    next_idx += 1;
    set.spawn(async move { (first, TcpStream::connect(first).await) });

    while !set.is_empty() || next_idx < candidates.len() {
        if next_idx < candidates.len() {
            tokio::select! {
                joined = set.join_next() => {
                    match joined {
                        Some(Ok((_, Ok(stream)))) => {
                            set.abort_all();
                            return Ok(stream);
                        }
                        Some(Ok((addr, Err(err)))) => {
                            last_err = Some(format!("{addr}: {err}"));
                            // Previous candidate failed fast; start the next one right away.
                            let addr = candidates[next_idx];
                            next_idx += 1;
                            set.spawn(async move { (addr, TcpStream::connect(addr).await) });
                        }
                        Some(Err(err)) => {
                            last_err = Some(err.to_string());
                        }
                        None => {}
                    }
                }
                _ = tokio::time::sleep(HAPPY_EYEBALLS_DELAY) => {
                    let addr = candidates[next_idx];
                    next_idx += 1;
                    set.spawn(async move { (addr, TcpStream::connect(addr).await) });
                }
            }
        } else {
            match set.join_next().await {
                Some(Ok((_, Ok(stream)))) => {
                    set.abort_all();
                    return Ok(stream);
                }
                Some(Ok((addr, Err(err)))) => {
                    last_err = Some(format!("{addr}: {err}"));
                }
                Some(Err(err)) => {
                    last_err = Some(err.to_string());
                }
                None => break,
            }
        }
    }

    bail!(
        "all upstream TCP connect attempts failed: {}",
        last_err.unwrap_or_else(|| "unknown error".to_string())
    )
}

async fn connect_upstream(host: &str, port: u16) -> Result<TcpStream> {
    let addrs = resolve_host(host, port).await?;
    tokio::time::timeout(CONNECT_TIMEOUT, connect_happy_eyeballs(&addrs))
        .await
        .with_context(|| format!("TCP connect timed out for {host}:{port}"))?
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

    let mut upstream = match connect_upstream(&host, port).await {
        Ok(s) => s,
        Err(err) => {
            tracing::warn!(host = %host, port, error = %err, "CONNECT bridge upstream failed");
            client
                .write_all(b"HTTP/1.1 502 Bad Gateway\r\n\r\n")
                .await?;
            return Ok(());
        }
    };

    tune_tcp_stream(&client, false);
    tune_tcp_stream(&upstream, true);

    client
        .write_all(b"HTTP/1.1 200 Connection Established\r\n\r\n")
        .await?;
    let _ =
        tokio::io::copy_bidirectional_with_sizes(&mut client, &mut upstream, 64 * 1024, 64 * 1024)
            .await;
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

    #[test]
    fn validates_dns_hostnames_strictly() {
        assert!(is_valid_dns_host("oauth2.googleapis.com"));
        assert!(is_valid_dns_host("daily-cloudcode-pa.googleapis.com"));
        assert!(!is_valid_dns_host(""));
        assert!(!is_valid_dns_host("^"));
        assert!(!is_valid_dns_host("bad host.com"));
        assert!(!is_valid_dns_host("bad\0host.com"));
        assert!(!is_valid_dns_host("bad\nhost.com"));
    }

    #[test]
    fn interleaves_ipv6_and_ipv4_for_happy_eyeballs() {
        let v6a: SocketAddr = "[2607:f8b0:4023:c0b::5f]:443".parse().unwrap();
        let v6b: SocketAddr = "[2607:f8b0:4023:c0b::60]:443".parse().unwrap();
        let v4a: SocketAddr = "142.251.2.95:443".parse().unwrap();
        let v4b: SocketAddr = "142.251.2.96:443".parse().unwrap();
        assert_eq!(
            interleave_families(&[v6a, v6b, v4a, v4b]),
            vec![v4a, v6a, v4b, v6b]
        );
    }

    #[tokio::test]
    async fn parses_real_android_dnsproxyd_dual_stack_response() {
        // Real captured Android 17 DnsResolver response for oauth2.googleapis.com (IPv6 + IPv4).
        let wire: Vec<u8> = vec![
            0x32, 0x32, 0x32, 0x00, // "222\0"
            // Entry 1: AF_INET6 2607:f8b0:4023:c0b::5f
            0x00, 0x00, 0x00, 0x01, // has_next = 1
            0x00, 0x00, 0x00, 0x00, // ai_flags
            0x00, 0x00, 0x00, 0x0a, // ai_family = AF_INET6 (10)
            0x00, 0x00, 0x00, 0x01, // ai_socktype = SOCK_STREAM (1)
            0x00, 0x00, 0x00, 0x06, // ai_protocol = IPPROTO_TCP (6)
            0x00, 0x00, 0x00, 0x1c, // ai_addrlen = 28
            0x0a, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x26, 0x07, 0xf8, 0xb0, 0x40, 0x23,
            0x0c, 0x0b, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x5f, 0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00, // canonname_len = 0
            // Entry 2: AF_INET 142.251.2.95
            0x00, 0x00, 0x00, 0x01, // has_next = 1
            0x00, 0x00, 0x00, 0x00, // ai_flags
            0x00, 0x00, 0x00, 0x02, // ai_family = AF_INET (2)
            0x00, 0x00, 0x00, 0x01, // ai_socktype = SOCK_STREAM (1)
            0x00, 0x00, 0x00, 0x06, // ai_protocol = IPPROTO_TCP (6)
            0x00, 0x00, 0x00, 0x10, // ai_addrlen = 16
            0x02, 0x00, 0x00, 0x00, 0x8e, 0xfb, 0x02, 0x5f, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, //
            0x00, 0x00, 0x00, 0x00, // canonname_len = 0
            0x00, 0x00, 0x00, 0x00, // has_next = 0
        ];
        let mut cursor = &wire[..];
        let addrs = parse_dnsproxyd_response(&mut cursor, 443)
            .await
            .expect("parse dual-stack response");
        assert_eq!(
            addrs,
            vec![
                "[2607:f8b0:4023:c0b::5f]:443"
                    .parse::<SocketAddr>()
                    .unwrap(),
                "142.251.2.95:443".parse::<SocketAddr>().unwrap(),
            ]
        );
    }

    #[tokio::test]
    async fn parses_dnsproxyd_response_with_canonname_and_rejects_401() {
        let mut with_canon: Vec<u8> = vec![
            0x32, 0x32, 0x32, 0x00, // "222\0"
            0x00, 0x00, 0x00, 0x01, // has_next = 1
            0x00, 0x00, 0x04, 0x02, // ai_flags
            0x00, 0x00, 0x00, 0x02, // AF_INET
            0x00, 0x00, 0x00, 0x01, // SOCK_STREAM
            0x00, 0x00, 0x00, 0x06, // IPPROTO_TCP
            0x00, 0x00, 0x00, 0x10, // ai_addrlen = 16
            0x02, 0x00, 0x00, 0x00, 0xac, 0xb6, 0xfc, 0x85, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, //
            0x00, 0x00, 0x00, 0x0b, // canonname_len = 11 ("github.com\0")
        ];
        with_canon.extend_from_slice(b"github.com\0");
        with_canon.extend_from_slice(&[0x00, 0x00, 0x00, 0x00]); // has_next = 0

        let mut cursor = &with_canon[..];
        let addrs = parse_dnsproxyd_response(&mut cursor, 443)
            .await
            .expect("parse canonname response");
        assert_eq!(addrs, vec!["172.182.252.133:443".parse().unwrap()]);

        let nxdomain: [u8; 12] = [
            0x34, 0x30, 0x31, 0x00, 0x00, 0x00, 0x00, 0x04, 0x07, 0x00, 0x00, 0x00,
        ];
        let mut cursor_err = &nxdomain[..];
        assert!(
            parse_dnsproxyd_response(&mut cursor_err, 443)
                .await
                .is_err()
        );
    }

    #[cfg(unix)]
    #[tokio::test]
    async fn queries_mock_unix_dnsproxyd_socket() {
        let dir = std::env::temp_dir().join(format!("agyd_dns_test_{}", std::process::id()));
        let _ = std::fs::create_dir_all(&dir);
        let sock_path = dir.join("dnsproxyd.sock");
        let _ = std::fs::remove_file(&sock_path);

        let listener = tokio::net::UnixListener::bind(&sock_path).expect("bind mock dnsproxyd");
        let server = tokio::spawn(async move {
            let (mut conn, _) = listener.accept().await.expect("accept");
            let mut req = Vec::new();
            let mut b = [0u8; 1];
            loop {
                let n = conn.read(&mut b).await.unwrap();
                if n == 0 || b[0] == 0 {
                    break;
                }
                req.push(b[0]);
            }
            let req_str = String::from_utf8(req).unwrap();
            assert_eq!(req_str, "getaddrinfo oauth2.googleapis.com ^ 1024 0 1 0 0");
            let resp: Vec<u8> = vec![
                0x32, 0x32, 0x32, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
                0x00, 0x02, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x06, 0x00, 0x00, 0x00, 0x10,
                0x02, 0x00, 0x00, 0x00, 0x8e, 0xfb, 0x02, 0x5f, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
                0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            ];
            conn.write_all(&resp).await.unwrap();
        });

        let addrs = resolve_via_dnsproxyd_path(&sock_path, "oauth2.googleapis.com", 443)
            .await
            .expect("connect mock")
            .expect("parse mock");
        assert_eq!(addrs, vec!["142.251.2.95:443".parse().unwrap()]);
        server.await.unwrap();
        let _ = std::fs::remove_dir_all(&dir);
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
