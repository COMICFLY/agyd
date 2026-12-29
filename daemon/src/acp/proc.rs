use crate::acp::build_session_cancel_json;
use crate::acp::frame::{
    LineReadOutcome, MAX_ACP_LINE_BYTES, RpcFrame, WireDirection, WireLogger, read_line_capped,
};
use crate::config::{DEFAULT_SHELL_GID, DEFAULT_SHELL_UID, ServeConfig};
use anyhow::{Context, Result, bail};
use std::path::{Component, Path, PathBuf};
use std::process::Stdio;
use std::sync::Arc;
use std::time::{Duration, Instant};
use tokio::io::{AsyncWriteExt, BufReader};
use tokio::process::{Child, ChildStdin, Command};
use tokio::sync::{Mutex, mpsc, watch};

/// Exit within this window via SIGABRT/SIGSEGV triggers immediate fatal fast-crash diagnostics.
pub const FAST_CRASH_WINDOW: Duration = Duration::from_secs(5);

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct DropCredentials {
    pub uid: u32,
    pub gid: u32,
    pub source: &'static str,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct FastCrashDiagnostic {
    pub signal: i32,
    pub elapsed_ms: u64,
    pub fatal_no_retry: bool,
    pub message: String,
}

/// Events emitted by the supervised `agy acp --stdio` child process.
#[derive(Debug)]
pub enum AgyEvent {
    Frame {
        raw_line: Vec<u8>,
        frame: RpcFrame,
    },
    OversizedFrame {
        discarded_bytes: usize,
    },
    InvalidJsonFrame {
        error: String,
    },
    FastCrash(FastCrashDiagnostic),
    Exited {
        exit_code: Option<i32>,
        signal: Option<i32>,
    },
}

/// Strict path isolation check: `TMPDIR` MUST NOT equal or overlap with `work_dir`.
pub fn validate_path_isolation(tmp_dir: &Path, work_dir: &Path) -> Result<()> {
    let norm_tmp = normalize_path(tmp_dir);
    let norm_work = normalize_path(work_dir);

    if norm_tmp == norm_work {
        bail!(
            "refusing to start: TMPDIR ({}) must be strictly separated from work_dir ({})",
            norm_tmp.display(),
            norm_work.display()
        );
    }
    if norm_tmp.starts_with(&norm_work) || norm_work.starts_with(&norm_tmp) {
        bail!(
            "refusing to start: TMPDIR ({}) and work_dir ({}) must not overlap or nest",
            norm_tmp.display(),
            norm_work.display()
        );
    }

    Ok(())
}

fn normalize_path(path: &Path) -> PathBuf {
    if let Ok(canon) = std::fs::canonicalize(path) {
        return canon;
    }
    let mut out = PathBuf::new();
    for comp in path.components() {
        match comp {
            Component::CurDir => {}
            Component::ParentDir => {
                out.pop();
            }
            other => out.push(other.as_os_str()),
        }
    }
    out
}

/// Detect whether any path points into a Termux data directory.
pub fn is_termux_path(path: &Path) -> bool {
    let s = path.to_string_lossy();
    s.starts_with("/data/data/com.termux") || s.starts_with("/data/user/0/com.termux")
}

/// Dynamically probe `(uid, gid)` via `stat` for a given filesystem path (Unix).
#[cfg(unix)]
pub fn stat_owner_uid_gid(path: &Path) -> Result<(u32, u32)> {
    use std::os::unix::fs::MetadataExt;
    let meta = std::fs::metadata(path)
        .with_context(|| format!("failed to stat {} for owner UID/GID", path.display()))?;
    Ok((meta.uid(), meta.gid()))
}

#[cfg(not(unix))]
pub fn stat_owner_uid_gid(_path: &Path) -> Result<(u32, u32)> {
    Ok((DEFAULT_SHELL_UID, DEFAULT_SHELL_GID))
}

/// Resolve the unprivileged UID/GID that `agy acp --stdio` must drop to.
///
/// - Respects explicit overrides if provided.
/// - If any path lies under Termux, dynamically `stat`s the path (never hardcodes Termux UID).
/// - Otherwise defaults to Android `shell` (`2000:2000`).
pub fn resolve_drop_credentials(cfg: &ServeConfig) -> Result<DropCredentials> {
    if let (Some(uid), Some(gid)) = (cfg.drop_uid, cfg.drop_gid) {
        return Ok(DropCredentials {
            uid,
            gid,
            source: "explicit_config",
        });
    }

    for candidate in [&cfg.agy_bin, &cfg.home_dir, &cfg.work_dir] {
        if is_termux_path(candidate) {
            let probe_target = if candidate.exists() {
                candidate.as_path()
            } else if Path::new("/data/data/com.termux").exists() {
                Path::new("/data/data/com.termux")
            } else {
                Path::new("/data/user/0/com.termux")
            };
            let (uid, gid) = stat_owner_uid_gid(probe_target)?;
            return Ok(DropCredentials {
                uid,
                gid,
                source: "termux_stat",
            });
        }
    }

    Ok(DropCredentials {
        uid: cfg.drop_uid.unwrap_or(DEFAULT_SHELL_UID),
        gid: cfg.drop_gid.unwrap_or(DEFAULT_SHELL_GID),
        source: "default_shell",
    })
}

const BASH_SHIM_MARKER: &str = "# agyd-bash-shim";

const BASH_SHIM_SCRIPT: &str = r#"#!/system/bin/sh
# agyd-bash-shim: Android mksh compatibility wrapper for tools that exec "bash" from $PATH.
args_count=$#
skip_next=0
found_cmd=0
i=0
while [ "$i" -lt "$args_count" ]; do
  arg=$1
  shift
  i=$((i + 1))
  if [ "$found_cmd" -eq 1 ]; then
    set -- "$@" "$arg"
    continue
  fi
  if [ "$skip_next" -eq 1 ]; then
    skip_next=0
    continue
  fi
  case "$arg" in
    --noprofile|--norc|--login|--posix|--restricted|--verbose|--debugger)
      ;;
    --rcfile|--init-file)
      skip_next=1
      ;;
    --rcfile=*|--init-file=*)
      ;;
    -c|--|-*c)
      found_cmd=1
      set -- "$@" "$arg"
      ;;
    -*)
      set -- "$@" "$arg"
      ;;
    *)
      found_cmd=1
      set -- "$@" "$arg"
      ;;
  esac
done
exec /system/bin/sh "$@"
"#;

/// Ensure an Android-compatible `bash` shim exists alongside `agy` (when `/system/bin/sh` is
/// present and no user-installed `bash` binary already occupies that path).
pub fn ensure_bash_shim(cfg: &ServeConfig) -> Option<PathBuf> {
    let bin_dir = cfg.agy_bin.parent()?;
    if !Path::new("/system/bin/sh").exists() {
        return None;
    }
    let shim_path = bin_dir.join("bash");
    if shim_path.exists() {
        let is_ours = std::fs::read_to_string(&shim_path)
            .map(|s| s.contains(BASH_SHIM_MARKER))
            .unwrap_or(false);
        if !is_ours {
            // Preserve any user-provided real bash binary.
            return Some(shim_path);
        }
    }
    if let Err(err) = std::fs::create_dir_all(bin_dir) {
        tracing::warn!(error = %err, dir = %bin_dir.display(), "failed creating bin dir for bash shim");
        return None;
    }
    if let Err(err) = std::fs::write(&shim_path, BASH_SHIM_SCRIPT) {
        tracing::warn!(error = %err, path = %shim_path.display(), "failed writing bash shim");
        return None;
    }
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let _ = std::fs::set_permissions(&shim_path, std::fs::Permissions::from_mode(0o755));
    }
    Some(shim_path)
}

/// Construct the strictly whitelisted environment injected after `env_clear()`.
///
/// Explicitly forbids forwarding Termux `LD_LIBRARY_PATH` and forces `NO_PROXY=127.0.0.1,localhost`.
pub fn build_sanitized_env(cfg: &ServeConfig) -> Vec<(String, String)> {
    let mut path_parts: Vec<String> = Vec::new();
    let mut push_unique = |entry: &str| {
        let trimmed = entry.trim();
        if !trimmed.is_empty() && !path_parts.iter().any(|p| p == trimmed) {
            path_parts.push(trimmed.to_string());
        }
    };

    if let Some(extra) = cfg.extra_path.as_deref() {
        for seg in extra.split(':') {
            push_unique(seg);
        }
    }
    if let Some(bin_dir) = cfg.agy_bin.parent() {
        push_unique(&bin_dir.to_string_lossy());
    }
    push_unique("/system/bin");
    push_unique("/system/xbin");
    let path_val = path_parts.join(":");

    let shell_val = cfg
        .agy_bin
        .parent()
        .map(|d| d.join("bash"))
        .filter(|p| p.exists())
        .map(|p| p.to_string_lossy().into_owned())
        .unwrap_or_else(|| "/system/bin/sh".to_string());

    let mut env = vec![
        (
            "HOME".to_string(),
            cfg.home_dir.to_string_lossy().into_owned(),
        ),
        (
            "TMPDIR".to_string(),
            cfg.tmp_dir.to_string_lossy().into_owned(),
        ),
        ("LANG".to_string(), "C.UTF-8".to_string()),
        ("PATH".to_string(), path_val),
        ("SHELL".to_string(), shell_val),
        ("NO_PROXY".to_string(), "127.0.0.1,localhost".to_string()),
        (
            "SSL_CERT_DIR".to_string(),
            "/apex/com.android.conscrypt/cacerts:/system/etc/security/cacerts".to_string(),
        ),
    ];

    for (key, val) in [
        ("HTTP_PROXY", cfg.http_proxy.as_deref()),
        ("HTTPS_PROXY", cfg.https_proxy.as_deref()),
        ("ALL_PROXY", cfg.all_proxy.as_deref()),
        ("GEMINI_API_KEY", cfg.gemini_api_key.as_deref()),
    ] {
        if let Some(v) = val.map(str::trim).filter(|s| !s.is_empty()) {
            env.push((key.to_string(), v.to_string()));
        }
    }

    env
}

/// Construct a clean Windows environment for `agy.exe acp --stdio` on remote PC hosts,
/// preserving essential Windows system variables (keyring, TLS, shells, user profile)
/// while honoring configured `home_dir`, `tmp_dir`, `extra_path`, and proxy settings.
#[cfg(windows)]
fn build_windows_env(cfg: &ServeConfig) -> Vec<(String, String)> {
    let mut env: Vec<(String, String)> = Vec::new();
    for key in [
        "SYSTEMROOT",
        "WINDIR",
        "COMSPEC",
        "USERPROFILE",
        "HOMEDRIVE",
        "HOMEPATH",
        "APPDATA",
        "LOCALAPPDATA",
        "PROGRAMDATA",
        "PROGRAMFILES",
        "PROGRAMFILES(X86)",
        "PATHEXT",
        "USERNAME",
        "OS",
        "NUMBER_OF_PROCESSORS",
        "PROCESSOR_ARCHITECTURE",
    ] {
        if let Ok(val) = std::env::var(key)
            && !val.is_empty()
        {
            env.push((key.to_string(), val));
        }
    }

    let mut path_parts: Vec<String> = Vec::new();
    let mut push_unique = |entry: &str| {
        let trimmed = entry.trim();
        if !trimmed.is_empty() && !path_parts.iter().any(|p| p.eq_ignore_ascii_case(trimmed)) {
            path_parts.push(trimmed.to_string());
        }
    };
    if let Some(extra) = cfg.extra_path.as_deref() {
        for seg in extra.split(';') {
            push_unique(seg);
        }
    }
    if let Some(bin_dir) = cfg.agy_bin.parent() {
        push_unique(&bin_dir.to_string_lossy());
    }
    if let Ok(host_path) = std::env::var("PATH") {
        for seg in host_path.split(';') {
            push_unique(seg);
        }
    }

    env.push((
        "HOME".to_string(),
        cfg.home_dir.to_string_lossy().into_owned(),
    ));
    env.push((
        "TMPDIR".to_string(),
        cfg.tmp_dir.to_string_lossy().into_owned(),
    ));
    env.push((
        "TEMP".to_string(),
        cfg.tmp_dir.to_string_lossy().into_owned(),
    ));
    env.push((
        "TMP".to_string(),
        cfg.tmp_dir.to_string_lossy().into_owned(),
    ));
    env.push(("PATH".to_string(), path_parts.join(";")));
    env.push(("NO_PROXY".to_string(), "127.0.0.1,localhost".to_string()));

    for (key, val) in [
        ("HTTP_PROXY", cfg.http_proxy.as_deref()),
        ("HTTPS_PROXY", cfg.https_proxy.as_deref()),
        ("ALL_PROXY", cfg.all_proxy.as_deref()),
        ("GEMINI_API_KEY", cfg.gemini_api_key.as_deref()),
    ] {
        if let Some(v) = val.map(str::trim).filter(|s| !s.is_empty()) {
            env.push((key.to_string(), v.to_string()));
        }
    }
    env
}

/// Inspect child termination for fast-crash (`SIGABRT` = 6 / `SIGSEGV` = 11) right after spawn.
pub fn diagnose_early_exit(
    elapsed: Duration,
    signal: Option<i32>,
    _exit_code: Option<i32>,
) -> Option<FastCrashDiagnostic> {
    if elapsed > FAST_CRASH_WINDOW {
        return None;
    }
    let sig = signal?;
    if sig == 6 || sig == 11 {
        let sig_name = if sig == 6 { "SIGABRT" } else { "SIGSEGV" };
        return Some(FastCrashDiagnostic {
            signal: sig,
            elapsed_ms: elapsed.as_millis() as u64,
            fatal_no_retry: true,
            message: format!(
                "`agy acp --stdio` crashed immediately ({sig_name}, signal {sig}) after {} ms; \
                 stopping automatic retries. Check for 39-bit ARM64 kernel VA-space incompatibility, \
                 Android SELinux/linker issues, or verify official `agy` binary SHA-256 integrity.",
                elapsed.as_millis()
            ),
        });
    }
    None
}

/// Handle to a running `agy acp --stdio` child process.
pub struct AgyProcess {
    pid: Option<u32>,
    stdin: Arc<Mutex<ChildStdin>>,
    wire_logger: Option<Arc<WireLogger>>,
    exit_rx: watch::Receiver<bool>,
}

impl AgyProcess {
    /// Spawn `agy acp --stdio` with strict path isolation, `env_clear()`, privilege drop,
    /// `kill_on_drop(false)`, `process_group(0)`, and capped 16 MiB stdout reader.
    pub fn spawn(cfg: &ServeConfig) -> Result<(Self, mpsc::Receiver<AgyEvent>)> {
        validate_path_isolation(&cfg.tmp_dir, &cfg.work_dir)?;
        let creds = resolve_drop_credentials(cfg)?;

        prepare_unprivileged_dir(&cfg.tmp_dir, creds, true)?;
        prepare_unprivileged_dir(&cfg.work_dir, creds, false)?;
        let home_existed = cfg.home_dir.exists();
        std::fs::create_dir_all(&cfg.home_dir)
            .with_context(|| format!("failed to ensure home_dir {}", cfg.home_dir.display()))?;
        if !home_existed {
            chown_dir_best_effort(&cfg.home_dir, creds);
        }

        // Ensure Android-compatible `bash` shim exists in `agy_bin`'s directory on Unix before
        // building the sanitized environment so `agy`'s built-in `run_command` can exec `bash`.
        #[cfg(unix)]
        if let Some(shim) = ensure_bash_shim(cfg) {
            tracing::info!(bash_shim = %shim.display(), "ensured bash shim in PATH");
        }

        // Open optional wire log AFTER preparing tmp_dir so acp_wire.log stays 0o600 owned by root.
        let wire_logger =
            WireLogger::open_if_enabled(cfg.enable_wire_log, &cfg.tmp_dir)?.map(Arc::new);

        #[cfg(windows)]
        let child_env = build_windows_env(cfg);
        #[cfg(not(windows))]
        let child_env = build_sanitized_env(cfg);

        let mut cmd = Command::new(&cfg.agy_bin);
        cmd.args(["acp", "--stdio"])
            .current_dir(&cfg.work_dir)
            .env_clear()
            .envs(child_env)
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .kill_on_drop(false);

        #[cfg(unix)]
        {
            cmd.process_group(0);
            let target_uid = creds.uid;
            let target_gid = creds.gid;
            // SAFETY: Only async-signal-safe POSIX syscalls (`geteuid`, `setgroups`, `setresgid`, `setresuid`)
            // are invoked inside this single `pre_exec` closure. Do NOT mix `CommandExt::uid`/`gid`.
            unsafe {
                cmd.pre_exec(move || {
                    if libc::geteuid() == 0 {
                        if libc::setgroups(0, std::ptr::null()) != 0 {
                            return Err(std::io::Error::last_os_error());
                        }
                        #[cfg(any(target_os = "linux", target_os = "android"))]
                        {
                            if libc::setresgid(target_gid, target_gid, target_gid) != 0 {
                                return Err(std::io::Error::last_os_error());
                            }
                            if libc::setresuid(target_uid, target_uid, target_uid) != 0 {
                                return Err(std::io::Error::last_os_error());
                            }
                        }
                        #[cfg(not(any(target_os = "linux", target_os = "android")))]
                        {
                            if libc::setgid(target_gid) != 0 {
                                return Err(std::io::Error::last_os_error());
                            }
                            if libc::setuid(target_uid) != 0 {
                                return Err(std::io::Error::last_os_error());
                            }
                        }
                    }
                    Ok(())
                });
            }
        }

        tracing::info!(
            agy_bin = %cfg.agy_bin.display(),
            drop_uid = creds.uid,
            drop_gid = creds.gid,
            drop_source = creds.source,
            wire_log = cfg.enable_wire_log,
            "spawning unprivileged agy acp --stdio child process"
        );

        let mut child = cmd
            .spawn()
            .with_context(|| format!("failed to spawn {}", cfg.agy_bin.display()))?;

        let pid = child.id();
        let stdin = child
            .stdin
            .take()
            .context("missing piped stdin on agy child")?;
        let stdout = child
            .stdout
            .take()
            .context("missing piped stdout on agy child")?;
        let stderr = child
            .stderr
            .take()
            .context("missing piped stderr on agy child")?;

        let (event_tx, event_rx) = mpsc::channel(256);
        let (exit_tx, exit_rx) = watch::channel(false);
        let spawned_at = Instant::now();

        // Spawn stdout reader with strict 16 MiB per-line cap.
        let stdout_tx = event_tx.clone();
        let stdout_wire = wire_logger.clone();
        tokio::spawn(async move {
            let mut reader = BufReader::new(stdout);
            loop {
                match read_line_capped(&mut reader, MAX_ACP_LINE_BYTES).await {
                    Ok(LineReadOutcome::Line(line)) => {
                        if line.is_empty() {
                            continue;
                        }
                        if let Some(logger) = &stdout_wire {
                            logger.record(WireDirection::FromAgy, &line);
                        }
                        match RpcFrame::parse_bytes(&line) {
                            Ok(frame) => {
                                if stdout_tx
                                    .send(AgyEvent::Frame {
                                        raw_line: line,
                                        frame,
                                    })
                                    .await
                                    .is_err()
                                {
                                    break;
                                }
                            }
                            Err(err) => {
                                tracing::warn!(error = %err, "ignoring malformed JSON-RPC frame from agy");
                                let _ = stdout_tx
                                    .send(AgyEvent::InvalidJsonFrame {
                                        error: err.to_string(),
                                    })
                                    .await;
                            }
                        }
                    }
                    Ok(LineReadOutcome::Oversized { discarded_bytes }) => {
                        tracing::warn!(
                            discarded_bytes,
                            cap_bytes = MAX_ACP_LINE_BYTES,
                            "dropped oversized ACP frame without consuming next frame"
                        );
                        let _ = stdout_tx
                            .send(AgyEvent::OversizedFrame { discarded_bytes })
                            .await;
                    }
                    Ok(LineReadOutcome::Eof) => break,
                    Err(err) => {
                        tracing::error!(error = %err, "error reading agy stdout");
                        break;
                    }
                }
            }
        });

        // Drain stderr into structured tracing logs so child never blocks on full pipe.
        tokio::spawn(async move {
            let mut reader = BufReader::new(stderr);
            loop {
                match read_line_capped(&mut reader, 64 * 1024).await {
                    Ok(LineReadOutcome::Line(line)) => {
                        let text = String::from_utf8_lossy(&line);
                        tracing::debug!(target: "agy_stderr", "{text}");
                    }
                    Ok(LineReadOutcome::Oversized { discarded_bytes }) => {
                        tracing::debug!(target: "agy_stderr", discarded_bytes, "truncated oversized stderr line");
                    }
                    Ok(LineReadOutcome::Eof) | Err(_) => break,
                }
            }
        });

        // Monitor child exit and detect fast SIGABRT/SIGSEGV crashes.
        tokio::spawn(async move {
            monitor_child_exit(child, spawned_at, event_tx, exit_tx).await;
        });

        Ok((
            Self {
                pid,
                stdin: Arc::new(Mutex::new(stdin)),
                wire_logger,
                exit_rx,
            },
            event_rx,
        ))
    }

    pub fn pid(&self) -> Option<u32> {
        self.pid
    }

    pub fn has_exited(&self) -> bool {
        *self.exit_rx.borrow()
    }

    /// Write a single JSON-RPC line to `agy` stdin (appending `\n`).
    pub async fn send_json_line(&self, json_line: &str) -> Result<()> {
        if let Some(logger) = &self.wire_logger {
            logger.record(WireDirection::ToAgy, json_line.as_bytes());
        }
        let mut stdin = self.stdin.lock().await;
        stdin.write_all(json_line.as_bytes()).await?;
        stdin.write_all(b"\n").await?;
        stdin.flush().await?;
        Ok(())
    }

    /// Send ACP `session/cancel` to request cooperative convergence.
    pub async fn send_session_cancel(&self, session_id: &str) -> Result<()> {
        let line = build_session_cancel_json(session_id);
        self.send_json_line(&line).await
    }

    /// Gracefully stop `agy`:
    /// 1. Send `session/cancel` if an active session is present and wait `grace`.
    /// 2. If still running, signal negative PGID with `SIGTERM`, wait short grace, then `SIGKILL`.
    pub async fn graceful_stop(
        &self,
        active_session_id: Option<&str>,
        grace: Duration,
    ) -> StopOutcome {
        if self.has_exited() {
            return StopOutcome::AlreadyExited;
        }

        if let Some(sid) = active_session_id {
            if let Err(err) = self.send_session_cancel(sid).await {
                tracing::warn!(error = %err, session_id = sid, "failed to send session/cancel before shutdown");
            } else if self.wait_exit(grace).await {
                return StopOutcome::GracefulCancel;
            }
        }

        self.terminate_process_group(Duration::from_millis(1500))
            .await
    }

    /// Escalate directly to negative-PGID `SIGTERM` -> `SIGKILL`.
    pub async fn terminate_process_group(&self, sigterm_grace: Duration) -> StopOutcome {
        if self.has_exited() {
            return StopOutcome::AlreadyExited;
        }

        let Some(pid) = self.pid else {
            return StopOutcome::AlreadyExited;
        };

        #[cfg(unix)]
        {
            let pgid = -(pid as libc::pid_t);
            // SAFETY: Signaling the isolated child process group created via `process_group(0)`.
            unsafe {
                libc::kill(pgid, libc::SIGTERM);
            }
            if self.wait_exit(sigterm_grace).await {
                return StopOutcome::TerminatedSigterm;
            }
            unsafe {
                libc::kill(pgid, libc::SIGKILL);
            }
            let _ = self.wait_exit(Duration::from_secs(2)).await;
            StopOutcome::KilledSigkill
        }

        #[cfg(not(unix))]
        {
            let _ = (pid, sigterm_grace);
            StopOutcome::KilledSigkill
        }
    }

    async fn wait_exit(&self, timeout: Duration) -> bool {
        let mut rx = self.exit_rx.clone();
        if *rx.borrow() {
            return true;
        }
        tokio::time::timeout(timeout, rx.wait_for(|exited| *exited))
            .await
            .is_ok()
    }
}

/// Result of executing unmodified official `agy usage --json`.
#[derive(Debug, Clone)]
pub enum AgyUsageExecOutcome {
    /// Parsed `command.data` (or top-level JSON object) returned by `agy usage --json`.
    Data(serde_json::Value),
    /// Official CLI exited with code 2 (e.g., `GEMINI_API_KEY` mode has no subscription quota pool).
    UnsupportedAuthMode { detail: String },
}

/// Run official `agy usage --json` as a short-lived unprivileged child process
/// (with the same sanitized environment, proxy, CA bundle, and UID/GID drop as `agy acp --stdio`)
/// and return the parsed `command.data` JSON object.
pub async fn run_agy_usage_json(cfg: &ServeConfig) -> Result<AgyUsageExecOutcome> {
    if cfg.is_gemini_api_key_mode() {
        return Ok(AgyUsageExecOutcome::UnsupportedAuthMode {
            detail: "GEMINI_API_KEY 模式无官方订阅额度池".to_string(),
        });
    }

    let creds = resolve_drop_credentials(cfg)?;
    #[cfg(not(unix))]
    let _ = creds;

    #[cfg(windows)]
    let child_env = build_windows_env(cfg);
    #[cfg(not(windows))]
    let child_env = build_sanitized_env(cfg);

    let mut cmd = Command::new(&cfg.agy_bin);
    cmd.args(["usage", "--json"])
        .current_dir(&cfg.work_dir)
        .env_clear()
        .envs(child_env)
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .kill_on_drop(true);

    #[cfg(windows)]
    {
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        cmd.creation_flags(CREATE_NO_WINDOW);
    }

    #[cfg(unix)]
    {
        let target_uid = creds.uid;
        let target_gid = creds.gid;
        unsafe {
            cmd.pre_exec(move || {
                if libc::geteuid() == 0 {
                    if libc::setgroups(0, std::ptr::null()) != 0 {
                        return Err(std::io::Error::last_os_error());
                    }
                    #[cfg(any(target_os = "linux", target_os = "android"))]
                    {
                        if libc::setresgid(target_gid, target_gid, target_gid) != 0 {
                            return Err(std::io::Error::last_os_error());
                        }
                        if libc::setresuid(target_uid, target_uid, target_uid) != 0 {
                            return Err(std::io::Error::last_os_error());
                        }
                    }
                    #[cfg(not(any(target_os = "linux", target_os = "android")))]
                    {
                        if libc::setgid(target_gid) != 0 {
                            return Err(std::io::Error::last_os_error());
                        }
                        if libc::setuid(target_uid) != 0 {
                            return Err(std::io::Error::last_os_error());
                        }
                    }
                }
                Ok(())
            });
        }
    }

    let output = tokio::time::timeout(Duration::from_secs(20), cmd.output())
        .await
        .context("agy usage --json timed out after 20s")?
        .context("failed to execute agy usage --json")?;

    let stdout_str = String::from_utf8_lossy(&output.stdout).trim().to_string();
    let stderr_str = String::from_utf8_lossy(&output.stderr).trim().to_string();
    if !output.status.success() {
        let detail = if !stderr_str.is_empty() {
            stderr_str
        } else if !stdout_str.is_empty() {
            stdout_str
        } else {
            format!("exit status {:?}", output.status.code())
        };
        if output.status.code() == Some(2) {
            return Ok(AgyUsageExecOutcome::UnsupportedAuthMode { detail });
        }
        bail!("agy usage failed: {detail}");
    }

    let parsed: serde_json::Value = serde_json::from_str(&stdout_str)
        .with_context(|| format!("failed to parse agy usage JSON output: {stdout_str}"))?;
    if let Some(data) = parsed.get("command").and_then(|c| c.get("data")) {
        return Ok(AgyUsageExecOutcome::Data(data.clone()));
    }
    Ok(AgyUsageExecOutcome::Data(parsed))
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum StopOutcome {
    AlreadyExited,
    GracefulCancel,
    TerminatedSigterm,
    KilledSigkill,
}

async fn monitor_child_exit(
    mut child: Child,
    spawned_at: Instant,
    event_tx: mpsc::Sender<AgyEvent>,
    exit_tx: watch::Sender<bool>,
) {
    match child.wait().await {
        Ok(status) => {
            let _ = exit_tx.send(true);
            let exit_code = status.code();
            let signal = extract_signal(&status);
            let elapsed = spawned_at.elapsed();

            if let Some(diag) = diagnose_early_exit(elapsed, signal, exit_code) {
                tracing::error!(
                    signal = diag.signal,
                    elapsed_ms = diag.elapsed_ms,
                    "{}",
                    diag.message
                );
                let _ = event_tx.send(AgyEvent::FastCrash(diag)).await;
            } else {
                tracing::info!(?exit_code, ?signal, "agy child process exited");
                let _ = event_tx.send(AgyEvent::Exited { exit_code, signal }).await;
            }
        }
        Err(err) => {
            let _ = exit_tx.send(true);
            tracing::error!(error = %err, "failed awaiting agy child exit");
            let _ = event_tx
                .send(AgyEvent::Exited {
                    exit_code: None,
                    signal: None,
                })
                .await;
        }
    }
}

#[cfg(unix)]
fn extract_signal(status: &std::process::ExitStatus) -> Option<i32> {
    use std::os::unix::process::ExitStatusExt;
    status.signal()
}

#[cfg(not(unix))]
fn extract_signal(_status: &std::process::ExitStatus) -> Option<i32> {
    None
}

/// Ensure a directory used by the privilege-dropped `agy` process exists, has traversable
/// parent permissions under `/data/local/tmp/agyd`, and is owned by `drop_uid:drop_gid`
/// (skipping `chown` on FUSE/sdcardfs paths where POSIX ownership changes are unsupported).
fn prepare_unprivileged_dir(dir: &Path, creds: DropCredentials, private_mode: bool) -> Result<()> {
    let existed = dir.exists();
    std::fs::create_dir_all(dir)
        .with_context(|| format!("failed to ensure directory {}", dir.display()))?;

    #[cfg(unix)]
    {
        use std::os::unix::fs::{MetadataExt, PermissionsExt};
        if let Some(parent) = dir.parent()
            && parent == Path::new("/data/local/tmp/agyd")
        {
            let _ = std::fs::set_permissions(parent, std::fs::Permissions::from_mode(0o711));
        }

        let is_shared_storage = is_shared_storage_path(dir);
        let owned_by_root = std::fs::metadata(dir)
            .map(|m| m.uid() == 0)
            .unwrap_or(false);
        if !is_shared_storage && (!existed || owned_by_root) {
            chown_dir_best_effort(dir, creds);
            let mode = if private_mode { 0o700 } else { 0o750 };
            let _ = std::fs::set_permissions(dir, std::fs::Permissions::from_mode(mode));
        }
    }

    #[cfg(not(unix))]
    {
        let _ = (existed, creds, private_mode);
    }

    Ok(())
}

pub fn is_shared_storage_path(path: &Path) -> bool {
    let s = path.to_string_lossy();
    s.starts_with("/sdcard") || s.starts_with("/storage/emulated") || s.starts_with("/mnt/user")
}

#[cfg(unix)]
fn chown_dir_best_effort(dir: &Path, creds: DropCredentials) {
    use std::os::unix::fs::chown;
    // SAFETY: `geteuid()` is a standard POSIX query; only attempt `chown` when running as UID 0.
    if unsafe { libc::geteuid() } == 0
        && let Err(err) = chown(dir, Some(creds.uid), Some(creds.gid))
    {
        tracing::warn!(
            error = %err,
            path = %dir.display(),
            uid = creds.uid,
            gid = creds.gid,
            "best-effort chown to dropped UID/GID failed"
        );
    }
}

#[cfg(not(unix))]
fn chown_dir_best_effort(_dir: &Path, _creds: DropCredentials) {}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::config::{FileConfig, ServeArgs};

    #[test]
    fn path_isolation_rejects_equal_and_nested_dirs() {
        assert!(
            validate_path_isolation(
                Path::new("/data/adb/agyd/tmp"),
                Path::new("/data/adb/agyd/work")
            )
            .is_ok()
        );
        assert!(
            validate_path_isolation(
                Path::new("/data/adb/agyd/work"),
                Path::new("/data/adb/agyd/work")
            )
            .is_err()
        );
        assert!(
            validate_path_isolation(
                Path::new("/data/adb/agyd/work/tmp"),
                Path::new("/data/adb/agyd/work")
            )
            .is_err()
        );
        assert!(
            validate_path_isolation(
                Path::new("/data/adb/agyd"),
                Path::new("/data/adb/agyd/work")
            )
            .is_err()
        );
    }

    #[test]
    fn sanitized_env_excludes_ld_library_path_and_forces_no_proxy() {
        let mut cfg = ServeConfig::resolve(FileConfig::default(), ServeArgs::default());
        cfg.agy_bin = PathBuf::from("/data/adb/agyd/bin/agy");
        cfg.extra_path = Some("/data/adb/agyd/bin".into());
        cfg.http_proxy = Some("http://127.0.0.1:7890".into());

        let env = build_sanitized_env(&cfg);
        assert!(env.iter().all(|(k, _)| k != "LD_LIBRARY_PATH"));
        assert!(
            env.iter()
                .any(|(k, v)| k == "NO_PROXY" && v == "127.0.0.1,localhost")
        );
        assert!(env.iter().any(|(k, v)| k == "LANG" && v == "C.UTF-8"));
        assert!(
            env.iter()
                .any(|(k, v)| k == "PATH" && v == "/data/adb/agyd/bin:/system/bin:/system/xbin")
        );
        assert!(
            env.iter()
                .any(|(k, v)| k == "HTTP_PROXY" && v == "http://127.0.0.1:7890")
        );
        assert!(env.iter().all(|(k, _)| k != "GEMINI_API_KEY"));

        cfg.gemini_api_key = Some("AIzaSyTestKey123456".into());
        let env_with_key = build_sanitized_env(&cfg);
        assert!(
            env_with_key
                .iter()
                .any(|(k, v)| k == "GEMINI_API_KEY" && v == "AIzaSyTestKey123456")
        );
    }

    #[test]
    fn fast_crash_probe_detects_sigabrt_and_sigsegv_within_window() {
        let sigabrt = diagnose_early_exit(Duration::from_millis(250), Some(6), None).unwrap();
        assert!(sigabrt.fatal_no_retry);
        assert!(sigabrt.message.contains("39-bit ARM64"));

        let sigsegv = diagnose_early_exit(Duration::from_millis(800), Some(11), None).unwrap();
        assert!(sigsegv.fatal_no_retry);
        assert_eq!(sigsegv.signal, 11);

        // Normal exit or late crash does not trigger fast-crash diagnostic
        assert!(diagnose_early_exit(Duration::from_millis(200), Some(15), None).is_none());
        assert!(diagnose_early_exit(Duration::from_secs(10), Some(11), None).is_none());
    }

    #[test]
    fn shared_storage_detection_skips_chown_on_fuse_paths() {
        assert!(is_shared_storage_path(Path::new("/sdcard/agyd-workspace")));
        assert!(is_shared_storage_path(Path::new(
            "/storage/emulated/0/Work"
        )));
        assert!(!is_shared_storage_path(Path::new(
            "/data/local/tmp/agyd/tmp"
        )));
    }
}
