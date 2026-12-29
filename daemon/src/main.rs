use agyd::config::{
    AttachArgs, Cli, Command, DAEMON_PROTOCOL_VERSION, DEFAULT_OOM_SCORE_ADJ, FileConfig,
    McpConfigArgs, ServeConfig, default_runtime_json_path,
};
use agyd::executor::FallbackExecutor;
use agyd::executor::cli::CliExecutor;
use agyd::ipc::app_ws::RuntimeJson;
use agyd::ipc::mcp_sock::run_mcp_stdio_bridge;
use agyd::mcp::{detect_mcp_config_paths, merge_and_write_mcp_config};
use agyd::runtime::run_serve;
use anyhow::{Context, Result};
use clap::Parser;
use futures_util::{SinkExt, StreamExt};
use std::fs::{File, OpenOptions};
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use tokio::sync::watch;
use tokio_tungstenite::tungstenite::Message;
use tokio_tungstenite::tungstenite::client::IntoClientRequest;
use tracing_subscriber::EnvFilter;

fn main() -> Result<()> {
    let cli = Cli::parse();
    let file_cfg = FileConfig::load_optional(cli.config.as_deref())?;

    // Detach BEFORE initializing Tokio runtime when `--daemonize` is requested (fork is unsafe post-threads).
    if let Command::Serve(ref args) = cli.command
        && (args.daemonize || file_cfg.daemonize.unwrap_or(false))
    {
        detach_from_terminal()?;
    }

    let filter = EnvFilter::try_from_default_env().unwrap_or_else(|_| EnvFilter::new("info"));
    tracing_subscriber::fmt()
        .with_env_filter(filter)
        .with_writer(std::io::stderr)
        .init();

    let rt = tokio::runtime::Builder::new_multi_thread()
        .enable_all()
        .build()
        .context("failed to build Tokio runtime")?;

    rt.block_on(async move {
        match cli.command {
            Command::Serve(args) => {
                let mut cfg = ServeConfig::resolve(file_cfg, *args);
                cfg.config_path = cli.config.clone();
                let _pid_lock = PidLock::acquire(&cfg.pid_file)?;
                escape_app_cgroup();
                apply_oom_score_adj(DEFAULT_OOM_SCORE_ADJ);

                let (shutdown_tx, shutdown_rx) = watch::channel(false);
                tokio::spawn(async move {
                    wait_for_shutdown_signal().await;
                    let _ = shutdown_tx.send(true);
                });

                let spill_dir = cfg.tmp_dir.join("shell_spill");
                let cli_exec = Arc::new(CliExecutor::new(spill_dir));
                let executor = Arc::new(FallbackExecutor::new(None, cli_exec));
                run_serve(cfg, executor, shutdown_rx).await
            }
            Command::Mcp(args) => run_mcp_stdio_bridge(&args.mcp_sock).await,
            Command::Attach(args) => run_attach(args).await,
            Command::McpConfig(args) => run_mcp_config(args),
        }
    })
}

fn run_mcp_config(args: McpConfigArgs) -> Result<()> {
    let probe = detect_mcp_config_paths(
        &args.home_dir,
        &args.work_dir,
        &args.agyd_bin,
        &args.mcp_sock,
    );
    if args.apply {
        let target = args.target.unwrap_or(probe.recommended_path);
        let res = merge_and_write_mcp_config(&target, &args.agyd_bin, &args.mcp_sock)?;
        println!("{}", serde_json::to_string_pretty(&res)?);
    } else {
        println!("{}", serde_json::to_string_pretty(&probe)?);
    }
    Ok(())
}

/// Move `agyd` out of the launching Android app's cgroup so Android/HyperOS app freezer
/// and cgroup-kill cannot freeze or terminate the root daemon when the app is backgrounded.
fn escape_app_cgroup() {
    #[cfg(any(target_os = "linux", target_os = "android"))]
    {
        let pid_str = format!("{}\n", std::process::id());
        let targets = [
            "/sys/fs/cgroup/cgroup.procs",
            "/dev/cpuset/top-app/cgroup.procs",
            "/dev/cpuctl/top-app/cgroup.procs",
            "/dev/memcg/apps/cgroup.procs",
            "/dev/blkio/cgroup.procs",
        ];
        for path in targets {
            if Path::new(path).exists()
                && let Err(err) = std::fs::write(path, &pid_str)
            {
                tracing::debug!(path, error = %err, "best-effort cgroup escape skipped");
            }
        }
    }
}

/// Best-effort write `oom_score_adj = -900` on Linux/Android; warn only on failure.
fn apply_oom_score_adj(score: i32) {
    #[cfg(any(target_os = "linux", target_os = "android"))]
    {
        let path = Path::new("/proc/self/oom_score_adj");
        match std::fs::write(path, format!("{score}\n")) {
            Ok(()) => tracing::info!(score, "updated /proc/self/oom_score_adj"),
            Err(err) => tracing::warn!(
                error = %err,
                score,
                "best-effort /proc/self/oom_score_adj update failed; continuing"
            ),
        }
    }
    #[cfg(not(any(target_os = "linux", target_os = "android")))]
    {
        tracing::debug!(score, "oom_score_adj skipped on non-Linux target");
    }
}

/// Detach from controlling terminal on Unix before multi-threaded Tokio starts.
#[cfg(unix)]
fn detach_from_terminal() -> Result<()> {
    // SAFETY: Called single-threaded before Tokio runtime creation.
    unsafe {
        let pid = libc::fork();
        if pid < 0 {
            return Err(std::io::Error::last_os_error()).context("fork() failed during daemonize");
        }
        if pid > 0 {
            std::process::exit(0);
        }
        if libc::setsid() < 0 {
            return Err(std::io::Error::last_os_error())
                .context("setsid() failed during daemonize");
        }
        let devnull = libc::open(c"/dev/null".as_ptr(), libc::O_RDWR);
        if devnull >= 0 {
            let _ = libc::dup2(devnull, libc::STDIN_FILENO);
            let _ = libc::dup2(devnull, libc::STDOUT_FILENO);
            let _ = libc::dup2(devnull, libc::STDERR_FILENO);
            if devnull > 2 {
                libc::close(devnull);
            }
        }
    }
    Ok(())
}

#[cfg(not(unix))]
fn detach_from_terminal() -> Result<()> {
    Ok(())
}

/// Exclusive singleton PID lock file held for the lifetime of `agyd serve`.
struct PidLock {
    path: PathBuf,
    _file: File,
}

impl PidLock {
    fn acquire(path: &Path) -> Result<Self> {
        if let Some(parent) = path.parent() {
            std::fs::create_dir_all(parent)
                .with_context(|| format!("failed to create PID lock dir {}", parent.display()))?;
        }

        let mut file = OpenOptions::new()
            .create(true)
            .read(true)
            .write(true)
            .truncate(false)
            .open(path)
            .with_context(|| format!("failed to open PID lock file {}", path.display()))?;

        #[cfg(unix)]
        {
            use std::os::unix::io::AsRawFd;
            // SAFETY: Non-blocking exclusive flock on owned file descriptor.
            let rc = unsafe { libc::flock(file.as_raw_fd(), libc::LOCK_EX | libc::LOCK_NB) };
            if rc != 0 {
                let err = std::io::Error::last_os_error();
                anyhow::bail!(
                    "another `agyd serve` instance already holds PID lock {} ({})",
                    path.display(),
                    err
                );
            }
        }

        file.set_len(0)?;
        writeln!(file, "{}", std::process::id())?;
        file.sync_all()?;

        tracing::info!(pid = std::process::id(), lock = %path.display(), "acquired singleton PID lock");
        Ok(Self {
            path: path.to_path_buf(),
            _file: file,
        })
    }
}

impl Drop for PidLock {
    fn drop(&mut self) {
        let _ = std::fs::remove_file(&self.path);
    }
}

async fn wait_for_shutdown_signal() {
    #[cfg(unix)]
    {
        use tokio::signal::unix::{SignalKind, signal};
        let mut sigterm = signal(SignalKind::terminate()).ok();
        let ctrl_c = tokio::signal::ctrl_c();
        tokio::select! {
            _ = ctrl_c => {}
            _ = async {
                if let Some(ref mut s) = sigterm {
                    s.recv().await;
                } else {
                    std::future::pending::<()>().await;
                }
            } => {}
        }
    }
    #[cfg(not(unix))]
    {
        let _ = tokio::signal::ctrl_c().await;
    }
}

/// Optional `agyd attach` client connecting to loopback WS via `runtime.json`.
async fn run_attach(args: AttachArgs) -> Result<()> {
    let runtime_path = args
        .runtime_json
        .unwrap_or_else(|| default_runtime_json_path(&args.app_package));
    let raw = std::fs::read_to_string(&runtime_path)
        .with_context(|| format!("failed to read {}", runtime_path.display()))?;
    let rt: RuntimeJson = serde_json::from_str(&raw)
        .with_context(|| format!("failed to parse {}", runtime_path.display()))?;

    let url = format!("ws://127.0.0.1:{}/", rt.port);
    let mut req = url.into_client_request()?;
    req.headers_mut().insert(
        "Authorization",
        format!("Bearer {}", rt.token)
            .parse()
            .context("invalid bearer header")?,
    );
    req.headers_mut().insert(
        "Origin",
        "http://127.0.0.1".parse().context("invalid origin")?,
    );

    let (ws_stream, _) = tokio_tungstenite::connect_async(req)
        .await
        .context("failed to connect to agyd loopback WebSocket")?;
    let (mut sink, mut stream) = ws_stream.split();

    let hello = serde_json::json!({
        "type": "client_hello",
        "daemon_protocol_version": DAEMON_PROTOCOL_VERSION,
        "client_name": "agyd-attach",
        "client_version": env!("CARGO_PKG_VERSION"),
        "last_seen_seq": args.last_seq
    })
    .to_string();
    sink.send(Message::Text(hello.into())).await?;

    while let Some(msg) = stream.next().await {
        match msg? {
            Message::Text(text) => {
                println!("{text}");
                if args.status_only {
                    break;
                }
            }
            Message::Close(_) => break,
            _ => {}
        }
    }

    Ok(())
}
