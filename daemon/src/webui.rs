//! Loopback-only (`127.0.0.1`) management WebUI and QR pairing generator for Windows desktop hosting.

use crate::config::ServeConfig;
use crate::ipc::app_ws::{AppWsHub, generate_bearer_token};
use anyhow::{Context, Result};
use qrcode::{QrCode, render::svg};
use serde::{Deserialize, Serialize};
use std::net::{SocketAddr, UdpSocket};
use std::path::{Path, PathBuf};
use std::sync::{Arc, RwLock};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream};
use tokio::sync::watch;

/// Shared mutable metadata exposed to both the local WebUI and the Windows system tray.
pub struct WebUiState {
    pub hub: Arc<AppWsHub>,
    pub ws_addr: SocketAddr,
    pub webui_port: u16,
    pub config_path: PathBuf,
    pub public_ws_url: RwLock<String>,
    pub work_dir: RwLock<String>,
}

impl WebUiState {
    pub fn new(
        cfg: &ServeConfig,
        hub: Arc<AppWsHub>,
        ws_addr: SocketAddr,
        webui_port: u16,
    ) -> Self {
        let config_path = cfg
            .config_path
            .clone()
            .unwrap_or_else(default_serve_config_path);
        let initial_public_url = cfg.public_ws_url.clone().unwrap_or_default();
        Self {
            hub,
            ws_addr,
            webui_port,
            config_path,
            public_ws_url: RwLock::new(initial_public_url),
            work_dir: RwLock::new(cfg.work_dir.display().to_string()),
        }
    }

    pub fn effective_ws_url(&self) -> String {
        let configured = self
            .public_ws_url
            .read()
            .map(|g| g.trim().to_string())
            .unwrap_or_default();
        if !configured.is_empty() {
            return configured;
        }
        let lan_ip = detect_lan_ipv4().unwrap_or_else(|| "127.0.0.1".to_string());
        format!("ws://{lan_ip}:{}", self.ws_addr.port())
    }

    pub fn pairing_uri(&self) -> String {
        let url = self.effective_ws_url();
        let token = self.hub.token_string();
        let cwd = self
            .work_dir
            .read()
            .map(|g| g.trim().to_string())
            .unwrap_or_default();
        build_pairing_uri(&url, &token, &cwd)
    }

    pub fn persist_config(&self) -> Result<()> {
        let mut root: serde_json::Map<String, serde_json::Value> =
            if let Ok(raw) = std::fs::read_to_string(&self.config_path) {
                serde_json::from_str(&raw).unwrap_or_default()
            } else {
                serde_json::Map::new()
            };
        let work_dir = self
            .work_dir
            .read()
            .map(|g| g.trim().to_string())
            .unwrap_or_default();
        let public_url = self
            .public_ws_url
            .read()
            .map(|g| g.trim().to_string())
            .unwrap_or_default();

        if !work_dir.is_empty() {
            root.insert("work_dir".into(), serde_json::Value::String(work_dir));
        }
        root.insert(
            "ws_bind".into(),
            serde_json::Value::String(self.ws_addr.ip().to_string()),
        );
        root.insert(
            "ws_port".into(),
            serde_json::Value::Number(serde_json::Number::from(self.ws_addr.port())),
        );
        root.insert(
            "ws_token".into(),
            serde_json::Value::String(self.hub.token_string()),
        );
        root.insert(
            "webui_port".into(),
            serde_json::Value::Number(serde_json::Number::from(self.webui_port)),
        );
        if public_url.is_empty() {
            root.remove("public_ws_url");
        } else {
            root.insert(
                "public_ws_url".into(),
                serde_json::Value::String(public_url),
            );
        }
        root.insert("allow_missing_origin".into(), serde_json::Value::Bool(true));

        if let Some(parent) = self.config_path.parent() {
            std::fs::create_dir_all(parent)?;
        }
        let serialized = serde_json::to_string_pretty(&serde_json::Value::Object(root))?;
        std::fs::write(&self.config_path, serialized)
            .with_context(|| format!("failed to write {}", self.config_path.display()))?;
        Ok(())
    }
}

pub fn default_serve_config_path() -> PathBuf {
    if let Ok(local_app_data) = std::env::var("LOCALAPPDATA") {
        let trimmed = local_app_data.trim();
        if !trimmed.is_empty() {
            return PathBuf::from(trimmed).join("agyd").join("serve.json");
        }
    }
    std::env::temp_dir().join("agyd").join("serve.json")
}

pub fn startup_vbs_path() -> Option<PathBuf> {
    let appdata = std::env::var("APPDATA").ok()?;
    let trimmed = appdata.trim();
    if trimmed.is_empty() {
        return None;
    }
    Some(
        PathBuf::from(trimmed)
            .join("Microsoft")
            .join("Windows")
            .join("Start Menu")
            .join("Programs")
            .join("Startup")
            .join("agyd-remote-daemon.vbs"),
    )
}

pub fn is_autostart_enabled() -> bool {
    startup_vbs_path().is_some_and(|p| p.exists())
}

pub fn set_autostart_enabled(enabled: bool, config_path: &Path, work_dir: &str) -> Result<bool> {
    let vbs = startup_vbs_path().context("APPDATA not available")?;
    if !enabled {
        if vbs.exists() {
            std::fs::remove_file(&vbs)?;
        }
        return Ok(false);
    }
    let exe = std::env::current_exe().context("failed to resolve current exe path")?;
    let wd = if work_dir.trim().is_empty() {
        "C:\\"
    } else {
        work_dir.trim()
    };
    let script = format!(
        "Set WshShell = CreateObject(\"WScript.Shell\")\r\n\
         WshShell.CurrentDirectory = \"{}\"\r\n\
         WshShell.Run \"\"\"{}\"\" --config \"\"{}\"\" serve\", 0, False\r\n",
        wd.replace('"', "\"\""),
        exe.display().to_string().replace('"', "\"\""),
        config_path.display().to_string().replace('"', "\"\""),
    );
    if let Some(parent) = vbs.parent() {
        std::fs::create_dir_all(parent)?;
    }
    std::fs::write(&vbs, script)?;
    Ok(true)
}

pub fn detect_lan_ipv4() -> Option<String> {
    let sock = UdpSocket::bind("0.0.0.0:0").ok()?;
    sock.connect("8.8.8.8:80").ok()?;
    let local = sock.local_addr().ok()?;
    if local.ip().is_ipv4() && !local.ip().is_loopback() {
        Some(local.ip().to_string())
    } else {
        None
    }
}

pub fn url_encode_component(input: &str) -> String {
    let mut out = String::with_capacity(input.len() + 16);
    for &b in input.as_bytes() {
        if b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.' | b'~') {
            out.push(b as char);
        } else {
            out.push_str(&format!("%{b:02X}"));
        }
    }
    out
}

pub fn build_pairing_uri(ws_url: &str, token: &str, work_dir: &str) -> String {
    let mut uri = format!(
        "agyd://pair?url={}&token={}",
        url_encode_component(ws_url.trim()),
        url_encode_component(token.trim())
    );
    let cwd = work_dir.trim();
    if !cwd.is_empty() {
        uri.push_str("&cwd=");
        uri.push_str(&url_encode_component(cwd));
    }
    uri
}

pub fn render_qr_svg(content: &str) -> String {
    match QrCode::new(content.as_bytes()) {
        Ok(code) => code
            .render::<svg::Color>()
            .min_dimensions(220, 220)
            .quiet_zone(true)
            .dark_color(svg::Color("#0f172a"))
            .light_color(svg::Color("#ffffff"))
            .build(),
        Err(_) => String::new(),
    }
}

pub fn open_webui_in_browser(webui_port: u16) {
    let url = format!("http://127.0.0.1:{webui_port}/");
    let _ = std::process::Command::new("cmd")
        .args(["/C", "start", "", &url])
        .spawn();
}

pub fn copy_text_to_clipboard(text: &str) {
    use std::io::Write;
    if let Ok(mut child) = std::process::Command::new("clip")
        .stdin(std::process::Stdio::piped())
        .spawn()
    {
        if let Some(mut stdin) = child.stdin.take() {
            let _ = stdin.write_all(text.as_bytes());
        }
        let _ = child.wait();
    }
}

#[derive(Serialize)]
struct StatusResponse {
    daemon_version: &'static str,
    agy_version: Option<String>,
    pid: u32,
    ws_listen: String,
    lan_ws_url: String,
    public_ws_url: String,
    effective_ws_url: String,
    work_dir: String,
    token: String,
    pairing_uri: String,
    qr_svg: String,
    autostart: bool,
    config_path: String,
}

#[derive(Deserialize)]
struct UpdateConfigRequest {
    public_ws_url: Option<String>,
    work_dir: Option<String>,
}

#[derive(Deserialize)]
struct AutostartRequest {
    enabled: bool,
}

pub async fn serve_webui(
    state: Arc<WebUiState>,
    mut shutdown_rx: watch::Receiver<bool>,
) -> Result<()> {
    let bind_addr = format!("127.0.0.1:{}", state.webui_port);
    let listener = TcpListener::bind(&bind_addr)
        .await
        .with_context(|| format!("failed to bind WebUI on {bind_addr}"))?;
    tracing::info!(addr = %bind_addr, "local WebUI listening on loopback");

    loop {
        tokio::select! {
            _ = shutdown_rx.changed() => {
                if *shutdown_rx.borrow() {
                    break;
                }
            }
            accepted = listener.accept() => {
                let Ok((stream, _peer)) = accepted else { continue };
                let st = Arc::clone(&state);
                tokio::spawn(async move {
                    let _ = handle_http_conn(stream, st).await;
                });
            }
        }
    }
    Ok(())
}

async fn handle_http_conn(mut stream: TcpStream, state: Arc<WebUiState>) -> Result<()> {
    let mut buf = vec![0u8; 32 * 1024];
    let n = stream.read(&mut buf).await?;
    if n == 0 {
        return Ok(());
    }
    let raw = String::from_utf8_lossy(&buf[..n]);
    let mut parts = raw.splitn(2, "\r\n\r\n");
    let head = parts.next().unwrap_or("");
    let body = parts.next().unwrap_or("");
    let mut lines = head.lines();
    let request_line = lines.next().unwrap_or("");
    let mut req_parts = request_line.split_whitespace();
    let method = req_parts.next().unwrap_or("");
    let path = req_parts.next().unwrap_or("/");

    // Guard against DNS rebinding: only accept localhost / 127.0.0.1 Host headers.
    let mut host_ok = false;
    for line in lines {
        if let Some((k, v)) = line.split_once(':')
            && k.eq_ignore_ascii_case("host")
        {
            let h = v.trim().to_ascii_lowercase();
            if h.starts_with("127.0.0.1") || h.starts_with("localhost") || h.starts_with("[::1]") {
                host_ok = true;
            }
        }
    }
    if !host_ok {
        write_http(
            &mut stream,
            "403 Forbidden",
            "text/plain; charset=utf-8",
            "Forbidden Host",
        )
        .await?;
        return Ok(());
    }

    match (method, path) {
        ("GET", "/") | ("GET", "/index.html") => {
            write_http(
                &mut stream,
                "200 OK",
                "text/html; charset=utf-8",
                WEBUI_HTML,
            )
            .await?;
        }
        ("GET", "/api/status") => {
            let resp = build_status_response(&state);
            let json = serde_json::to_string(&resp)?;
            write_http(
                &mut stream,
                "200 OK",
                "application/json; charset=utf-8",
                &json,
            )
            .await?;
        }
        ("POST", "/api/config") => {
            let parsed: UpdateConfigRequest =
                serde_json::from_str(body).unwrap_or(UpdateConfigRequest {
                    public_ws_url: None,
                    work_dir: None,
                });
            if let Some(url) = parsed.public_ws_url
                && let Ok(mut g) = state.public_ws_url.write()
            {
                *g = url.trim().to_string();
            }
            if let Some(wd) = parsed.work_dir
                && let Ok(mut g) = state.work_dir.write()
            {
                *g = wd.trim().to_string();
            }
            let _ = state.persist_config();
            let resp = build_status_response(&state);
            let json = serde_json::to_string(&resp)?;
            write_http(
                &mut stream,
                "200 OK",
                "application/json; charset=utf-8",
                &json,
            )
            .await?;
        }
        ("POST", "/api/rotate-token") => {
            let new_token = generate_bearer_token()?;
            state.hub.set_token(new_token);
            let _ = state.persist_config();
            let resp = build_status_response(&state);
            let json = serde_json::to_string(&resp)?;
            write_http(
                &mut stream,
                "200 OK",
                "application/json; charset=utf-8",
                &json,
            )
            .await?;
        }
        ("POST", "/api/autostart") => {
            let parsed: AutostartRequest =
                serde_json::from_str(body).unwrap_or(AutostartRequest { enabled: true });
            let wd = state.work_dir.read().map(|g| g.clone()).unwrap_or_default();
            let _ = set_autostart_enabled(parsed.enabled, &state.config_path, &wd);
            let resp = build_status_response(&state);
            let json = serde_json::to_string(&resp)?;
            write_http(
                &mut stream,
                "200 OK",
                "application/json; charset=utf-8",
                &json,
            )
            .await?;
        }
        _ => {
            write_http(
                &mut stream,
                "404 Not Found",
                "text/plain; charset=utf-8",
                "Not Found",
            )
            .await?;
        }
    }
    Ok(())
}

fn build_status_response(state: &WebUiState) -> StatusResponse {
    let lan_ip = detect_lan_ipv4().unwrap_or_else(|| "127.0.0.1".to_string());
    let lan_ws_url = format!("ws://{lan_ip}:{}", state.ws_addr.port());
    let public_ws_url = state
        .public_ws_url
        .read()
        .map(|g| g.clone())
        .unwrap_or_default();
    let effective_ws_url = state.effective_ws_url();
    let work_dir = state.work_dir.read().map(|g| g.clone()).unwrap_or_default();
    let token = state.hub.token_string();
    let pairing_uri = build_pairing_uri(&effective_ws_url, &token, &work_dir);
    let qr_svg = render_qr_svg(&pairing_uri);
    StatusResponse {
        daemon_version: env!("CARGO_PKG_VERSION"),
        agy_version: state.hub.agy_version_string(),
        pid: std::process::id(),
        ws_listen: state.ws_addr.to_string(),
        lan_ws_url,
        public_ws_url,
        effective_ws_url,
        work_dir,
        token,
        pairing_uri,
        qr_svg,
        autostart: is_autostart_enabled(),
        config_path: state.config_path.display().to_string(),
    }
}

async fn write_http(
    stream: &mut TcpStream,
    status: &str,
    content_type: &str,
    body: &str,
) -> Result<()> {
    let header = format!(
        "HTTP/1.1 {status}\r\n\
         Content-Type: {content_type}\r\n\
         Content-Length: {}\r\n\
         Cache-Control: no-store\r\n\
         Connection: close\r\n\r\n",
        body.len()
    );
    stream.write_all(header.as_bytes()).await?;
    stream.write_all(body.as_bytes()).await?;
    stream.flush().await?;
    Ok(())
}

const WEBUI_HTML: &str = r##"<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<link rel="icon" type="image/svg+xml" href="data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 108 108'%3E%3Crect width='108' height='108' rx='24' fill='%231E293B'/%3E%3Cpath d='M36.7 41.5L53 54 36.7 66.5' fill='none' stroke='%234F8FF7' stroke-width='6.7' stroke-linecap='round' stroke-linejoin='round'/%3E%3Cpath d='M56 65.5h16.2' fill='none' stroke='%23F0F6FC' stroke-width='6.7' stroke-linecap='round'/%3E%3C/svg%3E">
<title>agyd 远程节点管理</title>
<style>
  :root { color-scheme: dark; --bg:#0b1020; --card:#131b2e; --border:#24314f; --text:#e2e8f0; --muted:#94a3b8; --accent:#10b981; --danger:#ef4444; }
  * { box-sizing: border-box; }
  body { margin:0; font-family: -apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif; background:radial-gradient(circle at top,#172554 0%,var(--bg) 55%); color:var(--text); min-height:100vh; padding:28px 18px; }
  .wrap { max-width:920px; margin:0 auto; display:grid; gap:18px; }
  .head { display:flex; align-items:center; justify-content:space-between; flex-wrap:wrap; gap:12px; }
  .title { font-size:22px; font-weight:700; letter-spacing:.2px; display:flex; align-items:center; gap:10px; }
  .dot { width:10px; height:10px; border-radius:999px; background:var(--accent); box-shadow:0 0 12px var(--accent); }
  .pill { font-size:12px; color:#a7f3d0; background:rgba(16,185,129,.12); border:1px solid rgba(16,185,129,.35); padding:4px 10px; border-radius:999px; }
  .grid { display:grid; grid-template-columns:300px 1fr; gap:18px; }
  @media (max-width:760px){ .grid{ grid-template-columns:1fr; } }
  .card { background:rgba(19,27,46,.86); backdrop-filter:blur(12px); border:1px solid var(--border); border-radius:16px; padding:18px; }
  .qr-box { background:#fff; border-radius:14px; padding:12px; display:flex; align-items:center; justify-content:center; min-height:244px; }
  .qr-box svg { width:220px; height:220px; display:block; }
  h2 { margin:0 0 10px; font-size:15px; color:#f8fafc; }
  p.hint { margin:8px 0 0; font-size:12.5px; color:var(--muted); line-height:1.55; }
  label { display:block; font-size:12.5px; color:var(--muted); margin:12px 0 6px; }
  input[type=text] { width:100%; background:#0c1324; color:var(--text); border:1px solid var(--border); border-radius:10px; padding:10px 12px; font-size:13.5px; outline:none; }
  input[type=text]:focus { border-color:var(--accent); }
  .row { display:flex; gap:10px; margin-top:14px; flex-wrap:wrap; }
  button { border:0; border-radius:10px; padding:9px 14px; font-size:13px; font-weight:600; cursor:pointer; transition:.15s; }
  .btn-primary { background:var(--accent); color:#042f2e; }
  .btn-primary:hover { filter:brightness(1.08); }
  .btn-ghost { background:#1e293b; color:var(--text); border:1px solid var(--border); }
  .btn-ghost:hover { background:#27354c; }
  .btn-danger { background:rgba(239,68,68,.14); color:#fca5a5; border:1px solid rgba(239,68,68,.35); }
  .btn-danger:hover { background:rgba(239,68,68,.24); }
  .mono { font-family:ui-monospace,SFMono-Regular,Menlo,Consolas,monospace; font-size:12px; word-break:break-all; background:#0c1324; border:1px solid var(--border); border-radius:10px; padding:9px 11px; color:#cbd5e1; margin-top:8px; }
  .switch-row { display:flex; align-items:center; justify-content:space-between; margin-top:14px; padding-top:14px; border-top:1px solid var(--border); }
  .toast { position:fixed; right:20px; bottom:20px; background:#0f172a; border:1px solid var(--accent); color:#d1fae5; padding:10px 14px; border-radius:10px; font-size:13px; opacity:0; transform:translateY(8px); transition:.2s; pointer-events:none; }
  .toast.show { opacity:1; transform:translateY(0); }
</style>
</head>
<body>
<div class="wrap">
  <div class="head">
    <div class="title"><span class="dot"></span>agyd PC 远程节点</div>
    <div class="pill" id="metaBadge">加载中...</div>
  </div>
  <div class="grid">
    <div class="card">
      <h2>扫码一键配对</h2>
      <div class="qr-box" id="qrBox">加载二维码...</div>
      <p class="hint">在手机 <b>agyd</b> → 设置 → 远程 PC 节点 中点击「扫码配对」，或用系统相机扫码直接拉起配对。</p>
      <div class="row">
        <button class="btn-primary" style="flex:1" onclick="copyPairing()">复制配对链接</button>
        <button class="btn-ghost" onclick="copyToken()">复制 Token</button>
      </div>
    </div>
    <div class="card">
      <h2>连接与安全配置</h2>
      <label>外部访问地址（反代 wss:// 或局域网 ws://，留空默认局域网 IP）</label>
      <input type="text" id="publicUrl" placeholder="填写你的反代域名与端口（留空默认局域网直连）">
      <p class="hint" id="lanHint">局域网直连地址：-</p>
      <label>电脑端默认工作目录</label>
      <input type="text" id="workDir" placeholder="输入项目根目录路径">
      <div class="row">
        <button class="btn-primary" onclick="saveConfig()">保存并刷新二维码</button>
        <button class="btn-danger" onclick="rotateToken()">重置 Bearer Token</button>
      </div>
      <label style="margin-top:16px">当前生效的配对地址</label>
      <div class="mono" id="effectiveUrl">-</div>
      <div class="switch-row">
        <div>
          <div style="font-size:13.5px;font-weight:600">开机自动静默启动</div>
          <div style="font-size:12px;color:var(--muted)" id="cfgPath">-</div>
        </div>
        <button class="btn-ghost" id="autoBtn" onclick="toggleAutostart()">检查中</button>
      </div>
    </div>
  </div>
</div>
<div class="toast" id="toast"></div>
<script>
let state = null;
function showToast(msg){
  const el = document.getElementById('toast');
  el.textContent = msg; el.classList.add('show');
  setTimeout(()=>el.classList.remove('show'), 2200);
}
function render(s){
  state = s;
  document.getElementById('metaBadge').textContent =
    `agyd v${s.daemon_version} · agy ${s.agy_version || '检测中'} · WS ${s.ws_listen} · PID ${s.pid}`;
  document.getElementById('qrBox').innerHTML = s.qr_svg || '生成失败';
  document.getElementById('publicUrl').value = s.public_ws_url || '';
  document.getElementById('workDir').value = s.work_dir || '';
  document.getElementById('lanHint').textContent = `局域网直连地址：${s.lan_ws_url}（留空时二维码自动使用此地址）`;
  document.getElementById('effectiveUrl').textContent = s.effective_ws_url;
  document.getElementById('cfgPath').textContent = `配置文件：${s.config_path}`;
  const btn = document.getElementById('autoBtn');
  btn.textContent = s.autostart ? '已开启（点击关闭）' : '未开启（点击开启）';
}
async function load(){
  const r = await fetch('/api/status'); render(await r.json());
}
async function saveConfig(){
  const r = await fetch('/api/config', {
    method:'POST', headers:{'Content-Type':'application/json'},
    body: JSON.stringify({
      public_ws_url: document.getElementById('publicUrl').value.trim(),
      work_dir: document.getElementById('workDir').value.trim()
    })
  });
  render(await r.json());
  showToast('已保存并刷新配对二维码');
}
async function rotateToken(){
  if(!confirm('重置 Token 后，已配对的手机需要重新扫码配对，确认重置？')) return;
  const r = await fetch('/api/rotate-token', { method:'POST' });
  render(await r.json());
  showToast('Token 已重置，二维码已更新');
}
async function toggleAutostart(){
  const r = await fetch('/api/autostart', {
    method:'POST', headers:{'Content-Type':'application/json'},
    body: JSON.stringify({ enabled: !(state && state.autostart) })
  });
  render(await r.json());
  showToast(state.autostart ? '已开启开机自启' : '已关闭开机自启');
}
async function copyPairing(){
  if(!state) return;
  await navigator.clipboard.writeText(state.pairing_uri);
  showToast('配对链接已复制');
}
async function copyToken(){
  if(!state) return;
  await navigator.clipboard.writeText(state.token);
  showToast('Bearer Token 已复制');
}
load();
</script>
</body>
</html>
"##;
