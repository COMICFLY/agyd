use anyhow::{Context, Result};
use clap::{Args, Parser, Subcommand};
use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};

/// Current WebSocket protocol version matching `protocol/daemon-ws.schema.json`.
pub const DAEMON_PROTOCOL_VERSION: u32 = 1;

/// Default unprivileged UID/GID (`shell` on Android).
pub const DEFAULT_SHELL_UID: u32 = 2000;
pub const DEFAULT_SHELL_GID: u32 = 2000;

/// Default paths on Rooted Android devices.
///
/// `/data/local/tmp/agyd/run/mcp.sock` avoids modifying `/data/adb` (`0700` root-hiding perms),
/// while kernel `SO_PEERCRED` enforces the UID allowlist on `mcp.sock`.
pub const DEFAULT_MCP_SOCK_PATH: &str = "/data/local/tmp/agyd/run/mcp.sock";
pub const DEFAULT_PID_FILE_PATH: &str = "/data/adb/agyd/run/agyd.pid";
pub const DEFAULT_APP_PACKAGE: &str = "io.github.comicfly.agyd";
pub const DEFAULT_RING_BUFFER_CAPACITY: usize = 1024;
pub const DEFAULT_APPROVAL_TIMEOUT_SECS: u64 = 60;
pub const DEFAULT_CANCEL_GRACE_MS: u64 = 5_000;
pub const DEFAULT_OOM_SCORE_ADJ: i32 = -900;

/// Root-only on-device daemon and MCP bridge for unmodified official `agy`.
#[derive(Debug, Parser)]
#[command(name = "agyd", version, about)]
pub struct Cli {
    /// Optional path to a JSON configuration file (overrides defaults; overridden by env & CLI flags).
    #[arg(long, env = "AGYD_CONFIG", global = true)]
    pub config: Option<PathBuf>,

    #[command(subcommand)]
    pub command: Command,
}

#[derive(Debug, Subcommand)]
pub enum Command {
    /// Run the resident UID 0 daemon hosting `agy acp --stdio`, UDS MCP server, and loopback WS.
    Serve(Box<ServeArgs>),
    /// Run the stdio MCP bridge forwarding requests to `mcp.sock` (default `/data/local/tmp/agyd/run/mcp.sock`).
    Mcp(McpArgs),
    /// Optionally attach an interactive stdio pipe / status query to the running daemon.
    Attach(AttachArgs),
    /// Detect static `mcp_config.json` paths, emit the `agyd` snippet, or safely back up and merge it.
    McpConfig(McpConfigArgs),
}

#[derive(Debug, Default, Args)]
pub struct ServeArgs {
    /// Path to the unmodified official `agy` binary (>= 1.5.25).
    #[arg(long, env = "AGYD_AGY_BIN")]
    pub agy_bin: Option<PathBuf>,

    /// Session working directory (MUST NOT overlap with `tmp_dir`).
    #[arg(long, env = "AGYD_WORK_DIR")]
    pub work_dir: Option<PathBuf>,

    /// Isolated temporary directory for `agy` and optional wire logs (MUST NOT overlap with `work_dir`).
    #[arg(long, env = "AGYD_TMP_DIR")]
    pub tmp_dir: Option<PathBuf>,

    /// Isolated `HOME` directory for `agy`.
    #[arg(long, env = "AGYD_HOME_DIR")]
    pub home_dir: Option<PathBuf>,

    /// Optional extra PATH prefix prepended before `/system/bin:/system/xbin`.
    #[arg(long, env = "AGYD_EXTRA_PATH")]
    pub extra_path: Option<String>,

    /// Optional HTTP_PROXY injected into `agy`.
    #[arg(long, env = "AGYD_HTTP_PROXY")]
    pub http_proxy: Option<String>,

    /// Optional HTTPS_PROXY injected into `agy`.
    #[arg(long, env = "AGYD_HTTPS_PROXY")]
    pub https_proxy: Option<String>,

    /// Optional ALL_PROXY injected into `agy`.
    #[arg(long, env = "AGYD_ALL_PROXY")]
    pub all_proxy: Option<String>,

    /// Android application package name (used to derive default `runtime.json` path).
    #[arg(long, env = "AGYD_APP_PACKAGE")]
    pub app_package: Option<String>,

    /// Explicit path for atomic `runtime.json` output (defaults to `/data/user/0/<app_package>/files/runtime.json`).
    #[arg(long, env = "AGYD_RUNTIME_JSON")]
    pub runtime_json: Option<PathBuf>,

    /// Path to the Unix domain socket for `agyd mcp` <-> `agyd serve`.
    #[arg(long, env = "AGYD_MCP_SOCK")]
    pub mcp_sock: Option<PathBuf>,

    /// Singleton PID lock file path.
    #[arg(long, env = "AGYD_PID_FILE")]
    pub pid_file: Option<PathBuf>,

    /// Detach from controlling terminal on Unix.
    #[arg(long, env = "AGYD_DAEMONIZE")]
    pub daemonize: bool,

    /// Developer switch: write raw ACP JSON-RPC wire frames to `<tmp_dir>/acp_wire.log` (mode 0o600).
    #[arg(long, env = "AGYD_ENABLE_WIRE_LOG")]
    pub enable_wire_log: bool,

    /// Fixed capacity of the WebSocket event replay ring buffer.
    #[arg(long, env = "AGYD_RING_CAPACITY")]
    pub ring_capacity: Option<usize>,

    /// Approval timeout in seconds (Fail-Closed: timeout defaults to deny).
    #[arg(long, env = "AGYD_APPROVAL_TIMEOUT_SECS")]
    pub approval_timeout_secs: Option<u64>,

    /// Graceful cancellation wait window in milliseconds before PGID SIGTERM -> SIGKILL.
    #[arg(long, env = "AGYD_CANCEL_GRACE_MS")]
    pub cancel_grace_ms: Option<u64>,

    /// Optional explicit UID to drop privileges to for `agy` (defaults to dynamic Termux stat or shell 2000).
    #[arg(long, env = "AGYD_DROP_UID")]
    pub drop_uid: Option<u32>,

    /// Optional explicit GID to drop privileges to for `agy`.
    #[arg(long, env = "AGYD_DROP_GID")]
    pub drop_gid: Option<u32>,

    /// Optional explicit App UID used to `chown` `runtime.json`.
    #[arg(long, env = "AGYD_APP_UID")]
    pub app_uid: Option<u32>,

    /// Optional explicit App GID used to `chown` `runtime.json`.
    #[arg(long, env = "AGYD_APP_GID")]
    pub app_gid: Option<u32>,

    /// Allowed WebSocket `Origin` values (repeatable).
    #[arg(
        long = "allowed-origin",
        env = "AGYD_ALLOWED_ORIGINS",
        value_delimiter = ','
    )]
    pub allowed_origins: Option<Vec<String>>,

    /// WebSocket bind address (defaults to `127.0.0.1` for loopback / reverse-proxy hosting).
    #[arg(long, env = "AGYD_WS_BIND")]
    pub ws_bind: Option<String>,

    /// Fixed WebSocket port (defaults to `0` for OS-assigned ephemeral loopback port).
    #[arg(long, env = "AGYD_WS_PORT")]
    pub ws_port: Option<u16>,

    /// Optional explicit Bearer token for remote/reverse-proxy WebSocket hosting (random 256-bit if omitted).
    #[arg(long, env = "AGYD_WS_TOKEN")]
    pub ws_token: Option<String>,

    /// Optional local WebUI management port (Windows default 9180; 0 disables WebUI).
    #[arg(long, env = "AGYD_WEBUI_PORT")]
    pub webui_port: Option<u16>,

    /// Optional external/public WebSocket URL advertised in pairing QR codes.
    #[arg(long, env = "AGYD_PUBLIC_WS_URL")]
    pub public_ws_url: Option<String>,

    /// Disable Windows system tray icon even when WebUI is enabled.
    #[arg(long, env = "AGYD_NO_TRAY")]
    pub no_tray: bool,
}

#[derive(Debug, Args)]
pub struct McpArgs {
    /// Path to the daemon's MCP Unix domain socket.
    #[arg(long = "sock", alias = "mcp-sock", env = "AGYD_MCP_SOCK", default_value = DEFAULT_MCP_SOCK_PATH)]
    pub mcp_sock: PathBuf,
}

#[derive(Debug, Args)]
pub struct McpConfigArgs {
    /// Home directory used to locate `~/.gemini/config/mcp_config.json`.
    #[arg(
        long,
        env = "AGYD_HOME_DIR",
        default_value = "/data/local/tmp/agyd/home"
    )]
    pub home_dir: PathBuf,

    /// Workspace directory used to locate `<work_dir>/.agents/mcp_config.json`.
    #[arg(
        long,
        env = "AGYD_WORK_DIR",
        default_value = "/data/local/tmp/agyd/workspace"
    )]
    pub work_dir: PathBuf,

    /// Path to the `agyd` executable invoked by `agy` as the MCP stdio server.
    #[arg(long, default_value = "/data/local/tmp/agyd/bin/agyd")]
    pub agyd_bin: PathBuf,

    /// Path to `mcp.sock` passed to `agyd mcp --sock <path>`.
    #[arg(long = "sock", alias = "mcp-sock", env = "AGYD_MCP_SOCK", default_value = DEFAULT_MCP_SOCK_PATH)]
    pub mcp_sock: PathBuf,

    /// Actually back up and atomically merge `mcpServers.agyd` into the target file (dry-run probe by default).
    #[arg(long)]
    pub apply: bool,

    /// Explicit target `mcp_config.json` path when `--apply` is used (defaults to probed recommended path).
    #[arg(long)]
    pub target: Option<PathBuf>,
}

#[derive(Debug, Args)]
pub struct AttachArgs {
    /// Path to `runtime.json` for connecting to the running daemon WebSocket.
    #[arg(long, env = "AGYD_RUNTIME_JSON")]
    pub runtime_json: Option<PathBuf>,

    /// Android application package name (used when `--runtime-json` is omitted).
    #[arg(long, env = "AGYD_APP_PACKAGE", default_value = DEFAULT_APP_PACKAGE)]
    pub app_package: String,

    /// Optional last seen event sequence number for replay upon attach.
    #[arg(long)]
    pub last_seq: Option<u64>,

    /// Query daemon status snapshot (`server_hello`) and exit immediately.
    #[arg(long)]
    pub status_only: bool,
}

/// Optional JSON file configuration schema (all fields optional so partial configs work).
#[derive(Debug, Default, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct FileConfig {
    pub agy_bin: Option<PathBuf>,
    pub work_dir: Option<PathBuf>,
    pub tmp_dir: Option<PathBuf>,
    pub home_dir: Option<PathBuf>,
    pub extra_path: Option<String>,
    pub http_proxy: Option<String>,
    pub https_proxy: Option<String>,
    pub all_proxy: Option<String>,
    pub app_package: Option<String>,
    pub runtime_json: Option<PathBuf>,
    pub mcp_sock: Option<PathBuf>,
    pub pid_file: Option<PathBuf>,
    pub daemonize: Option<bool>,
    pub enable_wire_log: Option<bool>,
    pub ring_capacity: Option<usize>,
    pub approval_timeout_secs: Option<u64>,
    pub cancel_grace_ms: Option<u64>,
    pub drop_uid: Option<u32>,
    pub drop_gid: Option<u32>,
    pub app_uid: Option<u32>,
    pub app_gid: Option<u32>,
    pub allowed_origins: Option<Vec<String>>,
    pub allow_missing_origin: Option<bool>,
    pub ws_bind: Option<String>,
    pub ws_port: Option<u16>,
    pub ws_token: Option<String>,
    pub webui_port: Option<u16>,
    pub public_ws_url: Option<String>,
    pub no_tray: Option<bool>,
}

/// Fully resolved configuration for `agyd serve`.
#[derive(Debug, Clone)]
pub struct ServeConfig {
    pub agy_bin: PathBuf,
    pub work_dir: PathBuf,
    pub tmp_dir: PathBuf,
    pub home_dir: PathBuf,
    pub extra_path: Option<String>,
    pub http_proxy: Option<String>,
    pub https_proxy: Option<String>,
    pub all_proxy: Option<String>,
    /// Optional `GEMINI_API_KEY` read strictly from daemon process environment (never CLI args).
    pub gemini_api_key: Option<String>,
    pub app_package: String,
    pub runtime_json: PathBuf,
    pub mcp_sock: PathBuf,
    pub pid_file: PathBuf,
    pub daemonize: bool,
    pub enable_wire_log: bool,
    pub ring_capacity: usize,
    pub approval_timeout_secs: u64,
    pub cancel_grace_ms: u64,
    pub drop_uid: Option<u32>,
    pub drop_gid: Option<u32>,
    pub app_uid: Option<u32>,
    pub app_gid: Option<u32>,
    pub allowed_origins: Vec<String>,
    pub allow_missing_origin: bool,
    pub ws_bind: String,
    pub ws_port: u16,
    pub ws_token: Option<String>,
    pub webui_port: u16,
    pub public_ws_url: Option<String>,
    pub no_tray: bool,
    pub config_path: Option<PathBuf>,
}

impl FileConfig {
    pub fn load_optional(path: Option<&Path>) -> Result<Self> {
        let Some(path) = path else {
            return Ok(Self::default());
        };
        let raw = std::fs::read_to_string(path)
            .with_context(|| format!("failed to read config file {}", path.display()))?;
        let parsed: Self = serde_json::from_str(&raw)
            .with_context(|| format!("failed to parse JSON config file {}", path.display()))?;
        Ok(parsed)
    }
}

impl ServeConfig {
    pub fn resolve(file: FileConfig, args: ServeArgs) -> Self {
        let app_package = args
            .app_package
            .or(file.app_package)
            .unwrap_or_else(|| DEFAULT_APP_PACKAGE.to_string());

        let runtime_json = args
            .runtime_json
            .or(file.runtime_json)
            .unwrap_or_else(|| default_runtime_json_path(&app_package));

        let allowed_origins = args
            .allowed_origins
            .or(file.allowed_origins)
            .unwrap_or_else(|| {
                vec![
                    "app://agyd".to_string(),
                    "http://127.0.0.1".to_string(),
                    "http://localhost".to_string(),
                ]
            });

        Self {
            agy_bin: args
                .agy_bin
                .or(file.agy_bin)
                .unwrap_or_else(default_agy_bin_path),
            work_dir: args
                .work_dir
                .or(file.work_dir)
                .unwrap_or_else(default_work_dir_path),
            tmp_dir: args
                .tmp_dir
                .or(file.tmp_dir)
                .unwrap_or_else(default_tmp_dir_path),
            home_dir: args
                .home_dir
                .or(file.home_dir)
                .unwrap_or_else(default_home_dir_path),
            extra_path: args.extra_path.or(file.extra_path),
            http_proxy: args.http_proxy.or(file.http_proxy),
            https_proxy: args.https_proxy.or(file.https_proxy),
            all_proxy: args.all_proxy.or(file.all_proxy),
            gemini_api_key: std::env::var("GEMINI_API_KEY")
                .ok()
                .map(|s| s.trim().to_string())
                .filter(|s| !s.is_empty()),
            app_package,
            runtime_json,
            mcp_sock: args
                .mcp_sock
                .or(file.mcp_sock)
                .unwrap_or_else(|| PathBuf::from(DEFAULT_MCP_SOCK_PATH)),
            pid_file: args
                .pid_file
                .or(file.pid_file)
                .unwrap_or_else(default_pid_file_path),
            daemonize: args.daemonize || file.daemonize.unwrap_or(false),
            enable_wire_log: args.enable_wire_log || file.enable_wire_log.unwrap_or(false),
            ring_capacity: args
                .ring_capacity
                .or(file.ring_capacity)
                .unwrap_or(DEFAULT_RING_BUFFER_CAPACITY)
                .max(16),
            approval_timeout_secs: args
                .approval_timeout_secs
                .or(file.approval_timeout_secs)
                .unwrap_or(DEFAULT_APPROVAL_TIMEOUT_SECS)
                .max(1),
            cancel_grace_ms: args
                .cancel_grace_ms
                .or(file.cancel_grace_ms)
                .unwrap_or(DEFAULT_CANCEL_GRACE_MS)
                .max(100),
            drop_uid: args.drop_uid.or(file.drop_uid),
            drop_gid: args.drop_gid.or(file.drop_gid),
            app_uid: args.app_uid.or(file.app_uid),
            app_gid: args.app_gid.or(file.app_gid),
            allowed_origins,
            allow_missing_origin: file.allow_missing_origin.unwrap_or(true),
            ws_bind: args
                .ws_bind
                .or(file.ws_bind)
                .map(|s| s.trim().to_string())
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| "127.0.0.1".to_string()),
            ws_port: args.ws_port.or(file.ws_port).unwrap_or(0),
            ws_token: args
                .ws_token
                .or(file.ws_token)
                .map(|s| s.trim().to_string())
                .filter(|s| !s.is_empty()),
            webui_port: args
                .webui_port
                .or(file.webui_port)
                .unwrap_or_else(default_webui_port),
            public_ws_url: args
                .public_ws_url
                .or(file.public_ws_url)
                .map(|s| s.trim().to_string())
                .filter(|s| !s.is_empty()),
            no_tray: args.no_tray || file.no_tray.unwrap_or(false),
            config_path: None,
        }
    }

    /// Returns `true` when running in `GEMINI_API_KEY` authentication mode (skips `agy usage --json`).
    pub fn is_gemini_api_key_mode(&self) -> bool {
        self.gemini_api_key
            .as_deref()
            .map(str::trim)
            .is_some_and(|s| !s.is_empty())
    }
}

pub fn default_runtime_json_path(app_package: &str) -> PathBuf {
    #[cfg(windows)]
    {
        let _ = app_package;
        default_windows_state_dir().join("runtime.json")
    }
    #[cfg(not(windows))]
    {
        PathBuf::from(format!("/data/user/0/{app_package}/files/runtime.json"))
    }
}

#[cfg(windows)]
fn default_windows_state_dir() -> PathBuf {
    if let Ok(local_app_data) = std::env::var("LOCALAPPDATA") {
        let trimmed = local_app_data.trim();
        if !trimmed.is_empty() {
            return PathBuf::from(trimmed).join("agyd");
        }
    }
    std::env::temp_dir().join("agyd")
}

fn default_agy_bin_path() -> PathBuf {
    #[cfg(windows)]
    {
        if let Ok(local_app_data) = std::env::var("LOCALAPPDATA") {
            let trimmed = local_app_data.trim();
            if !trimmed.is_empty() {
                let candidate = PathBuf::from(trimmed)
                    .join("agy")
                    .join("bin")
                    .join("agy.exe");
                if candidate.exists() {
                    return candidate;
                }
            }
        }
        PathBuf::from("agy.exe")
    }
    #[cfg(not(windows))]
    {
        PathBuf::from("/data/adb/agyd/bin/agy")
    }
}

fn default_work_dir_path() -> PathBuf {
    #[cfg(windows)]
    {
        std::env::current_dir().unwrap_or_else(|_| PathBuf::from("C:\\"))
    }
    #[cfg(not(windows))]
    {
        PathBuf::from("/data/local/tmp/agyd/workspace")
    }
}

fn default_tmp_dir_path() -> PathBuf {
    #[cfg(windows)]
    {
        default_windows_state_dir().join("tmp")
    }
    #[cfg(not(windows))]
    {
        PathBuf::from("/data/local/tmp/agyd/tmp")
    }
}

fn default_home_dir_path() -> PathBuf {
    #[cfg(windows)]
    {
        if let Ok(profile) = std::env::var("USERPROFILE") {
            let trimmed = profile.trim();
            if !trimmed.is_empty() {
                return PathBuf::from(trimmed);
            }
        }
        default_windows_state_dir().join("home")
    }
    #[cfg(not(windows))]
    {
        PathBuf::from("/data/local/tmp/agyd/home")
    }
}

fn default_pid_file_path() -> PathBuf {
    #[cfg(windows)]
    {
        default_windows_state_dir().join("agyd.pid")
    }
    #[cfg(not(windows))]
    {
        PathBuf::from(DEFAULT_PID_FILE_PATH)
    }
}

fn default_webui_port() -> u16 {
    #[cfg(all(windows, not(test)))]
    {
        9180
    }
    #[cfg(not(all(windows, not(test))))]
    {
        0
    }
}
