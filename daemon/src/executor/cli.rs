use crate::executor::{
    AppControlOutput, AppControlParams, BoxFuture, Executor, ExecutorError, FocusInfo,
    HumanTouchGuard, InputActionOutput, InputActionParams, InputOverlayEvent, InputUnicodeOutput,
    InputUnicodeParams, MAX_SCREEN_LONG_EDGE, MIN_SCREEN_LONG_EDGE, NotificationEntry,
    ROOT_SHELL_INLINE_LIMIT, ReadNotificationsOutput, ReadNotificationsParams, RootShellOutput,
    RootShellParams, ScreenCaptureOutput, ScreenCaptureParams, ScreenCropRect, UiNode,
    UiTreeOutput, UiTreeParams, validate_crop_rect,
};
use image::codecs::jpeg::JpegEncoder;
use image::imageops::FilterType;
use quick_xml::Reader;
use quick_xml::events::Event;
use std::collections::HashSet;
use std::fs::OpenOptions;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::process::Stdio;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};
use tokio::io::{AsyncBufReadExt, BufReader};
use tokio::process::Command;

const DEFAULT_CMD_TIMEOUT: Duration = Duration::from_secs(15);

/// Phase 1 Android CLI-backed device executor.
///
/// Strictly forbids shell string concatenation: every command runs via
/// `Command::new(bin).args(...)` inside its own isolated process group (`process_group(0)`)
/// with explicit timeout and PGID cleanup on cancellation or expiration.
pub struct CliExecutor {
    spill_dir: PathBuf,
    active_pgids: Arc<Mutex<HashSet<i32>>>,
    cached_display_size: Arc<Mutex<Option<(u32, u32)>>>,
    spill_seq: AtomicU64,
}

#[derive(Debug)]
struct CmdOutput {
    exit_code: Option<i32>,
    timed_out: bool,
    stdout: Vec<u8>,
    stderr: Vec<u8>,
}

impl CliExecutor {
    pub fn new(spill_dir: PathBuf) -> Self {
        Self {
            spill_dir,
            active_pgids: Arc::new(Mutex::new(HashSet::new())),
            cached_display_size: Arc::new(Mutex::new(None)),
            spill_seq: AtomicU64::new(1),
        }
    }

    async fn run_cmd(
        &self,
        program: &str,
        args: &[String],
        cwd: Option<&Path>,
        timeout: Duration,
    ) -> Result<CmdOutput, ExecutorError> {
        let mut cmd = Command::new(program);
        cmd.args(args)
            .stdin(Stdio::null())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .kill_on_drop(true);

        if let Some(dir) = cwd {
            cmd.current_dir(dir);
        }

        #[cfg(unix)]
        {
            cmd.process_group(0);
        }

        let child = cmd
            .spawn()
            .map_err(|e| ExecutorError::Failed(format!("failed to spawn `{program}`: {e}")))?;

        let pid = child.id().map(|p| p as i32);
        if let Some(pgid) = pid
            && let Ok(mut guard) = self.active_pgids.lock()
        {
            guard.insert(pgid);
        }

        let res = tokio::time::timeout(timeout, child.wait_with_output()).await;

        if let Some(pgid) = pid
            && let Ok(mut guard) = self.active_pgids.lock()
        {
            guard.remove(&pgid);
        }

        match res {
            Ok(Ok(output)) => Ok(CmdOutput {
                exit_code: output.status.code(),
                timed_out: false,
                stdout: output.stdout,
                stderr: output.stderr,
            }),
            Ok(Err(err)) => Err(ExecutorError::Failed(format!(
                "command `{program}` I/O error: {err}"
            ))),
            Err(_) => {
                if let Some(pgid) = pid {
                    kill_process_group(pgid);
                }
                Ok(CmdOutput {
                    exit_code: None,
                    timed_out: true,
                    stdout: Vec::new(),
                    stderr: format!(
                        "command `{program}` timed out after {} ms",
                        timeout.as_millis()
                    )
                    .into_bytes(),
                })
            }
        }
    }

    async fn query_display_size(&self) -> Option<(u32, u32)> {
        if let Ok(guard) = self.cached_display_size.lock()
            && let Some(size) = *guard
        {
            return Some(size);
        }
        let args = vec!["size".to_string()];
        let out = self
            .run_cmd("wm", &args, None, Duration::from_secs(3))
            .await
            .ok()?;
        let parsed = parse_wm_size(&String::from_utf8_lossy(&out.stdout))?;
        if let Ok(mut guard) = self.cached_display_size.lock() {
            *guard = Some(parsed);
        }
        Some(parsed)
    }

    fn next_spill_path(&self, stream_name: &str) -> PathBuf {
        let ts = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_millis())
            .unwrap_or(0);
        let seq = self.spill_seq.fetch_add(1, Ordering::Relaxed);
        self.spill_dir
            .join(format!("root_shell_{ts}_{seq}_{stream_name}.log"))
    }
}

impl Executor for CliExecutor {
    fn backend_name(&self) -> &'static str {
        "cli"
    }

    fn screen_capture(
        &self,
        params: ScreenCaptureParams,
    ) -> BoxFuture<'_, Result<ScreenCaptureOutput, ExecutorError>> {
        Box::pin(async move {
            let mut args = vec!["-p".to_string()];
            if params.display_id > 0 {
                args.push("-d".to_string());
                args.push(params.display_id.to_string());
            }

            let out = self
                .run_cmd("screencap", &args, None, DEFAULT_CMD_TIMEOUT)
                .await?;
            if out.timed_out {
                return Err(ExecutorError::Timeout(
                    DEFAULT_CMD_TIMEOUT.as_millis() as u64
                ));
            }
            if out.exit_code != Some(0) || out.stdout.is_empty() {
                let err_txt = String::from_utf8_lossy(&out.stderr);
                return Err(ExecutorError::Failed(format!(
                    "screencap failed (exit={:?}): {}",
                    out.exit_code,
                    err_txt.trim()
                )));
            }

            let max_long_edge = params
                .max_long_edge
                .clamp(MIN_SCREEN_LONG_EDGE, MAX_SCREEN_LONG_EDGE);
            let quality = params.jpeg_quality.clamp(30, 95);
            let crop = params.crop;
            let png_bytes = out.stdout;

            // Offload PNG decode, optional crop, proportional resize, and JPEG encode to blocking threadpool.
            let encoded = tokio::task::spawn_blocking(move || {
                encode_screencap_png_to_jpeg_with_crop(&png_bytes, max_long_edge, quality, crop)
            })
            .await
            .map_err(|e| ExecutorError::Failed(format!("image worker join error: {e}")))??;

            if let Ok(mut guard) = self.cached_display_size.lock() {
                *guard = Some((encoded.orig_width, encoded.orig_height));
            }
            Ok(encoded)
        })
    }

    fn ui_tree(&self, params: UiTreeParams) -> BoxFuture<'_, Result<UiTreeOutput, ExecutorError>> {
        Box::pin(async move {
            use std::io::IsTerminal;
            let max_nodes = params.max_nodes.clamp(1, 1000);

            // When attached to a controlling TTY, `uiautomator dump /dev/tty` streams XML directly.
            if std::io::stdout().is_terminal() {
                let tty_args = vec!["dump".to_string(), "/dev/tty".to_string()];
                let out = self
                    .run_cmd("uiautomator", &tty_args, None, DEFAULT_CMD_TIMEOUT)
                    .await?;
                if out.timed_out {
                    return Err(ExecutorError::Timeout(
                        DEFAULT_CMD_TIMEOUT.as_millis() as u64
                    ));
                }
                let tty_stdout = String::from_utf8_lossy(&out.stdout);
                if tty_stdout.contains("<hierarchy") {
                    return parse_and_prune_ui_xml(
                        &tty_stdout,
                        max_nodes,
                        params.include_invisible,
                    )
                    .map_err(|e| ExecutorError::Failed(format!("ui_tree parse failed: {e}")));
                }
            }

            // Detached daemon path (no controlling TTY): single-shot dump to isolated temp file,
            // read into memory, and immediately unlink.
            std::fs::create_dir_all(&self.spill_dir).map_err(|e| {
                ExecutorError::Failed(format!(
                    "failed to create ui_tree temp dir {}: {e}",
                    self.spill_dir.display()
                ))
            })?;
            let dump_path = self.next_spill_path("ui_tree");
            let file_args = vec!["dump".to_string(), dump_path.to_string_lossy().into_owned()];
            let file_out = self
                .run_cmd("uiautomator", &file_args, None, DEFAULT_CMD_TIMEOUT)
                .await?;
            let xml_res = std::fs::read_to_string(&dump_path);
            let _ = std::fs::remove_file(&dump_path);

            if file_out.timed_out {
                return Err(ExecutorError::Timeout(
                    DEFAULT_CMD_TIMEOUT.as_millis() as u64
                ));
            }
            let xml_content = xml_res.map_err(|e| {
                let stderr = String::from_utf8_lossy(&file_out.stderr);
                let stdout = String::from_utf8_lossy(&file_out.stdout);
                ExecutorError::Failed(format!(
                    "ui_tree dump failed (exit={:?}, stdout={}, stderr={}): {e}",
                    file_out.exit_code,
                    stdout.trim(),
                    stderr.trim()
                ))
            })?;

            parse_and_prune_ui_xml(&xml_content, max_nodes, params.include_invisible)
                .map_err(|e| ExecutorError::Failed(format!("ui_tree parse failed: {e}")))
        })
    }

    fn input_action(
        &self,
        params: InputActionParams,
    ) -> BoxFuture<'_, Result<InputActionOutput, ExecutorError>> {
        Box::pin(async move {
            let display = self.query_display_size().await;
            let (action_name, args, overlay) = match params {
                InputActionParams::Tap { x, y } => {
                    if x < 0 || y < 0 {
                        return Err(ExecutorError::InvalidParams(
                            "tap coordinates must be non-negative".to_string(),
                        ));
                    }
                    (
                        "tap".to_string(),
                        vec!["tap".to_string(), x.to_string(), y.to_string()],
                        make_overlay("tap", Some((x, y)), None, None, display),
                    )
                }
                InputActionParams::LongPress { x, y, duration_ms } => {
                    if x < 0 || y < 0 {
                        return Err(ExecutorError::InvalidParams(
                            "long_press coordinates must be non-negative".to_string(),
                        ));
                    }
                    let dur = duration_ms.clamp(200, 5000);
                    (
                        "long_press".to_string(),
                        vec![
                            "swipe".to_string(),
                            x.to_string(),
                            y.to_string(),
                            x.to_string(),
                            y.to_string(),
                            dur.to_string(),
                        ],
                        make_overlay("long_press", Some((x, y)), None, None, display),
                    )
                }
                InputActionParams::Swipe {
                    start_x,
                    start_y,
                    end_x,
                    end_y,
                    duration_ms,
                } => {
                    if start_x < 0 || start_y < 0 || end_x < 0 || end_y < 0 {
                        return Err(ExecutorError::InvalidParams(
                            "swipe coordinates must be non-negative".to_string(),
                        ));
                    }
                    let dur = duration_ms.clamp(50, 5000);
                    (
                        "swipe".to_string(),
                        vec![
                            "swipe".to_string(),
                            start_x.to_string(),
                            start_y.to_string(),
                            end_x.to_string(),
                            end_y.to_string(),
                            dur.to_string(),
                        ],
                        make_overlay(
                            "swipe",
                            Some((start_x, start_y)),
                            Some((end_x, end_y)),
                            None,
                            display,
                        ),
                    )
                }
                InputActionParams::Keyevent {
                    keycode,
                    long_press,
                } => {
                    if !is_valid_keycode(&keycode) {
                        return Err(ExecutorError::InvalidParams(format!(
                            "invalid Android keycode `{keycode}`"
                        )));
                    }
                    let mut a = vec!["keyevent".to_string()];
                    if long_press {
                        a.push("--longpress".to_string());
                    }
                    a.push(keycode.clone());
                    (
                        "keyevent".to_string(),
                        a,
                        make_overlay("keyevent", None, None, Some(keycode), display),
                    )
                }
            };

            let out = self
                .run_cmd("input", &args, None, Duration::from_secs(10))
                .await?;
            if out.timed_out {
                return Err(ExecutorError::Timeout(10_000));
            }
            if out.exit_code != Some(0) {
                return Err(ExecutorError::Failed(format!(
                    "input {action_name} failed (exit={:?}): {}",
                    out.exit_code,
                    String::from_utf8_lossy(&out.stderr).trim()
                )));
            }

            Ok(InputActionOutput {
                ok: true,
                action: action_name,
                overlay: Some(overlay),
                capture: None,
                ui_tree: None,
            })
        })
    }

    fn input_unicode(
        &self,
        params: InputUnicodeParams,
    ) -> BoxFuture<'_, Result<InputUnicodeOutput, ExecutorError>> {
        Box::pin(async move {
            if params.text.is_empty() {
                return Err(ExecutorError::InvalidParams(
                    "input_unicode text must not be empty".to_string(),
                ));
            }
            let char_count = params.text.chars().count();

            // Primary path: `cmd clipboard set-text <text>` followed by `input keyevent 279` (KEYCODE_PASTE).
            let clip_args = vec![
                "clipboard".to_string(),
                "set-text".to_string(),
                params.text.clone(),
            ];
            let clip_out = self
                .run_cmd("cmd", &clip_args, None, Duration::from_secs(5))
                .await?;
            let clip_stdout = String::from_utf8_lossy(&clip_out.stdout);
            let clip_stderr = String::from_utf8_lossy(&clip_out.stderr);
            let clip_supported = !clip_out.timed_out
                && clip_out.exit_code == Some(0)
                && !clip_stdout.contains("No shell command implementation")
                && !clip_stderr.contains("No shell command implementation")
                && !clip_stdout.contains("Unknown command")
                && !clip_stderr.contains("Unknown command");

            if clip_supported {
                if params.paste_delay_ms > 0 {
                    tokio::time::sleep(Duration::from_millis(params.paste_delay_ms.min(1000)))
                        .await;
                }
                let paste_args = vec!["keyevent".to_string(), "279".to_string()];
                let paste_out = self
                    .run_cmd("input", &paste_args, None, Duration::from_secs(5))
                    .await?;
                if paste_out.timed_out || paste_out.exit_code != Some(0) {
                    return Err(ExecutorError::Failed(format!(
                        "clipboard set succeeded but paste keyevent 279 failed (exit={:?})",
                        paste_out.exit_code
                    )));
                }
                return Ok(InputUnicodeOutput {
                    ok: true,
                    method: "cmd_clipboard_paste".to_string(),
                    char_count,
                    ime_switched: false,
                });
            }

            // Fallback: use an explicit or auto-detected Unicode-capable IME
            // (e.g. `com.github.uiautomator2/.AdbKeyboard` or `com.android.adbkeyboard/.AdbIME`).
            let resolved_ime = if let Some(explicit) = params
                .fallback_ime
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty())
            {
                detect_unicode_fallback_ime("", Some(explicit))
            } else {
                let ime_list = self
                    .run_cmd(
                        "ime",
                        &["list".to_string(), "-a".to_string(), "-s".to_string()],
                        None,
                        Duration::from_secs(3),
                    )
                    .await
                    .ok()
                    .filter(|o| !o.timed_out && o.exit_code == Some(0))
                    .map(|o| String::from_utf8_lossy(&o.stdout).into_owned())
                    .unwrap_or_default();
                detect_unicode_fallback_ime(&ime_list, None)
            };

            if let Some((fallback_ime, protocol)) = resolved_ime {
                let prev_ime = self
                    .run_cmd(
                        "settings",
                        &[
                            "get".to_string(),
                            "secure".to_string(),
                            "default_input_method".to_string(),
                        ],
                        None,
                        Duration::from_secs(3),
                    )
                    .await
                    .ok()
                    .map(|o| String::from_utf8_lossy(&o.stdout).trim().to_string())
                    .filter(|s| !s.is_empty() && s != "null");

                let _ = self
                    .run_cmd(
                        "ime",
                        &["enable".to_string(), fallback_ime.clone()],
                        None,
                        Duration::from_secs(3),
                    )
                    .await;
                let set_out = self
                    .run_cmd(
                        "ime",
                        &["set".to_string(), fallback_ime.clone()],
                        None,
                        Duration::from_secs(3),
                    )
                    .await?;
                if set_out.timed_out || set_out.exit_code != Some(0) {
                    return Err(ExecutorError::Failed(format!(
                        "fallback IME `{fallback_ime}` activation failed: {}",
                        String::from_utf8_lossy(&set_out.stderr).trim()
                    )));
                }

                // Wait briefly for InputMethodManagerService to bind the fallback IME InputConnection.
                let mut ime_ready = false;
                for attempt in 0..6 {
                    if attempt > 0 {
                        tokio::time::sleep(Duration::from_millis(100)).await;
                    }
                    if let Ok(dump) = self
                        .run_cmd(
                            "dumpsys",
                            &["input_method".to_string()],
                            None,
                            Duration::from_secs(2),
                        )
                        .await
                        && !dump.timed_out
                        && dump.exit_code == Some(0)
                        && parse_ime_ready_from_dumpsys(
                            &String::from_utf8_lossy(&dump.stdout),
                            &fallback_ime,
                        )
                    {
                        ime_ready = true;
                        break;
                    }
                }
                if !ime_ready {
                    tracing::debug!(
                        ime = %fallback_ime,
                        "fallback IME readiness not confirmed via dumpsys within 600ms; proceeding with broadcast"
                    );
                    tokio::time::sleep(Duration::from_millis(120)).await;
                }

                // Dispatch UTF-8 text as Base64 via the matched IME broadcast protocol without shell quoting.
                use base64::Engine;
                let b64 = base64::engine::general_purpose::STANDARD.encode(params.text.as_bytes());
                let bc_args = protocol.broadcast_args(&b64);
                let bc_out = self
                    .run_cmd("am", &bc_args, None, Duration::from_secs(5))
                    .await;

                // Always attempt to restore previous IME.
                if let Some(prev) = prev_ime.filter(|p| p != &fallback_ime) {
                    let _ = self
                        .run_cmd(
                            "ime",
                            &["set".to_string(), prev],
                            None,
                            Duration::from_secs(3),
                        )
                        .await;
                }

                let bc_out = bc_out?;
                let bc_stdout = String::from_utf8_lossy(&bc_out.stdout);
                let bc_stderr = String::from_utf8_lossy(&bc_out.stderr);
                if bc_out.timed_out
                    || bc_out.exit_code != Some(0)
                    || !parse_broadcast_completed_ok(&bc_stdout)
                {
                    return Err(ExecutorError::Failed(format!(
                        "fallback IME `{fallback_ime}` broadcast failed (exit={:?}, stdout={}, stderr={})",
                        bc_out.exit_code,
                        bc_stdout.trim(),
                        bc_stderr.trim()
                    )));
                }

                return Ok(InputUnicodeOutput {
                    ok: true,
                    method: format!("fallback_ime:{fallback_ime}"),
                    char_count,
                    ime_switched: true,
                });
            }

            Err(ExecutorError::Failed(format!(
                "`cmd clipboard set-text` is unavailable on this ROM ({}) and no supported Unicode IME \
                 (`com.github.uiautomator2/.AdbKeyboard` or `com.android.adbkeyboard/.AdbIME`) was detected; \
                 install a supported Unicode IME or pass `fallback_ime`",
                clip_stdout.trim()
            )))
        })
    }

    fn app_control(
        &self,
        params: AppControlParams,
    ) -> BoxFuture<'_, Result<AppControlOutput, ExecutorError>> {
        Box::pin(async move {
            match params {
                AppControlParams::CurrentFocus => {
                    let mut out = self
                        .run_cmd(
                            "dumpsys",
                            &["window".to_string(), "displays".to_string()],
                            None,
                            Duration::from_secs(5),
                        )
                        .await?;
                    let mut focus = parse_current_focus(&String::from_utf8_lossy(&out.stdout));

                    if focus.package.is_none() {
                        out = self
                            .run_cmd(
                                "dumpsys",
                                &["window".to_string()],
                                None,
                                Duration::from_secs(5),
                            )
                            .await?;
                        focus = parse_current_focus(&String::from_utf8_lossy(&out.stdout));
                    }

                    Ok(AppControlOutput {
                        action: "current_focus".to_string(),
                        ok: true,
                        package_name: focus.package.clone(),
                        focus: Some(focus),
                        packages: None,
                        total_matched: None,
                    })
                }
                AppControlParams::Launch {
                    package_name,
                    activity,
                } => {
                    validate_package_name(&package_name)?;
                    let out =
                        if let Some(act) = activity.as_deref().filter(|s| !s.trim().is_empty()) {
                            let component = format!("{package_name}/{act}");
                            self.run_cmd(
                                "am",
                                &["start".to_string(), "-n".to_string(), component],
                                None,
                                Duration::from_secs(10),
                            )
                            .await?
                        } else {
                            // Resolve launcher component via `cmd package resolve-activity --brief` then `am start -n`.
                            let resolved = self
                                .run_cmd(
                                    "cmd",
                                    &[
                                        "package".to_string(),
                                        "resolve-activity".to_string(),
                                        "--brief".to_string(),
                                        package_name.clone(),
                                    ],
                                    None,
                                    Duration::from_secs(5),
                                )
                                .await?;
                            let comp = String::from_utf8_lossy(&resolved.stdout)
                                .lines()
                                .map(str::trim)
                                .find(|line| line.contains('/'))
                                .map(ToOwned::to_owned);

                            if let Some(component) = comp {
                                self.run_cmd(
                                    "am",
                                    &["start".to_string(), "-n".to_string(), component],
                                    None,
                                    Duration::from_secs(10),
                                )
                                .await?
                            } else {
                                self.run_cmd(
                                    "monkey",
                                    &[
                                        "-p".to_string(),
                                        package_name.clone(),
                                        "-c".to_string(),
                                        "android.intent.category.LAUNCHER".to_string(),
                                        "1".to_string(),
                                    ],
                                    None,
                                    Duration::from_secs(10),
                                )
                                .await?
                            }
                        };

                    if out.timed_out || out.exit_code != Some(0) {
                        return Err(ExecutorError::Failed(format!(
                            "failed to launch `{package_name}` (exit={:?}): {}",
                            out.exit_code,
                            String::from_utf8_lossy(&out.stderr).trim()
                        )));
                    }

                    Ok(AppControlOutput {
                        action: "launch".to_string(),
                        ok: true,
                        package_name: Some(package_name),
                        focus: None,
                        packages: None,
                        total_matched: None,
                    })
                }
                AppControlParams::ForceStop { package_name } => {
                    validate_package_name(&package_name)?;
                    let out = self
                        .run_cmd(
                            "am",
                            &["force-stop".to_string(), package_name.clone()],
                            None,
                            Duration::from_secs(8),
                        )
                        .await?;
                    if out.timed_out || out.exit_code != Some(0) {
                        return Err(ExecutorError::Failed(format!(
                            "am force-stop `{package_name}` failed (exit={:?})",
                            out.exit_code
                        )));
                    }
                    Ok(AppControlOutput {
                        action: "force_stop".to_string(),
                        ok: true,
                        package_name: Some(package_name),
                        focus: None,
                        packages: None,
                        total_matched: None,
                    })
                }
                AppControlParams::ListPackages {
                    filter,
                    query,
                    limit,
                } => {
                    let mut args = vec!["list".to_string(), "packages".to_string()];
                    match filter.as_str() {
                        "third_party" => args.push("-3".to_string()),
                        "system" => args.push("-s".to_string()),
                        _ => {}
                    }
                    let out = self
                        .run_cmd("pm", &args, None, Duration::from_secs(10))
                        .await?;
                    if out.timed_out || out.exit_code != Some(0) {
                        return Err(ExecutorError::Failed(format!(
                            "pm list packages failed (exit={:?})",
                            out.exit_code
                        )));
                    }

                    let q_lower = query
                        .as_deref()
                        .map(|q| q.trim().to_ascii_lowercase())
                        .filter(|q| !q.is_empty());

                    let mut matched: Vec<String> = String::from_utf8_lossy(&out.stdout)
                        .lines()
                        .filter_map(|line| line.trim().strip_prefix("package:"))
                        .map(str::trim)
                        .filter(|pkg| {
                            q_lower
                                .as_deref()
                                .map(|q| pkg.to_ascii_lowercase().contains(q))
                                .unwrap_or(true)
                        })
                        .map(ToOwned::to_owned)
                        .collect();
                    matched.sort();
                    let total_matched = matched.len();
                    matched.truncate(limit.clamp(1, 500));

                    Ok(AppControlOutput {
                        action: "list_packages".to_string(),
                        ok: true,
                        package_name: None,
                        focus: None,
                        packages: Some(matched),
                        total_matched: Some(total_matched),
                    })
                }
            }
        })
    }

    fn read_notifications(
        &self,
        params: ReadNotificationsParams,
    ) -> BoxFuture<'_, Result<ReadNotificationsOutput, ExecutorError>> {
        Box::pin(async move {
            let args = vec!["notification".to_string(), "--noredact".to_string()];
            let out = self
                .run_cmd("dumpsys", &args, None, Duration::from_secs(10))
                .await?;
            if out.timed_out {
                return Err(ExecutorError::Timeout(10_000));
            }
            if out.exit_code != Some(0) {
                return Err(ExecutorError::Failed(format!(
                    "dumpsys notification failed (exit={:?})",
                    out.exit_code
                )));
            }

            let raw = String::from_utf8_lossy(&out.stdout);
            Ok(parse_notifications_dump(
                &raw,
                params.max_entries.clamp(1, 100),
                params.package_filter.as_deref(),
                params.max_text_chars.clamp(32, 2000),
            ))
        })
    }

    fn root_shell(
        &self,
        params: RootShellParams,
    ) -> BoxFuture<'_, Result<RootShellOutput, ExecutorError>> {
        Box::pin(async move {
            if params.program.trim().is_empty() {
                return Err(ExecutorError::InvalidParams(
                    "root_shell program must not be empty".to_string(),
                ));
            }
            let timeout = Duration::from_millis(params.timeout_ms.clamp(500, 60_000));
            let cwd = params.cwd.as_deref().map(Path::new);
            let out = self
                .run_cmd(&params.program, &params.args, cwd, timeout)
                .await?;

            let (stdout, stdout_truncated, stdout_spill_path) =
                truncate_or_spill_output(&out.stdout, ROOT_SHELL_INLINE_LIMIT, || {
                    self.next_spill_path("stdout")
                })?;
            let (stderr, stderr_truncated, stderr_spill_path) =
                truncate_or_spill_output(&out.stderr, ROOT_SHELL_INLINE_LIMIT, || {
                    self.next_spill_path("stderr")
                })?;

            Ok(RootShellOutput {
                exit_code: out.exit_code,
                timed_out: out.timed_out,
                stdout,
                stderr,
                stdout_total_bytes: out.stdout.len(),
                stderr_total_bytes: out.stderr.len(),
                stdout_truncated,
                stderr_truncated,
                stdout_spill_path,
                stderr_spill_path,
            })
        })
    }

    fn cancel_active(&self) -> BoxFuture<'_, usize> {
        Box::pin(async move {
            let pgids: Vec<i32> = self
                .active_pgids
                .lock()
                .ok()
                .map(|mut guard| guard.drain().collect())
                .unwrap_or_default();
            let count = pgids.len();
            for pgid in pgids {
                kill_process_group(pgid);
            }
            count
        })
    }

    fn start_human_touch_monitor(&self) -> Option<Box<dyn HumanTouchGuard>> {
        GeteventTouchMonitor::try_start().map(|m| Box::new(m) as Box<dyn HumanTouchGuard>)
    }
}

const SELF_INPUT_QUIET_WINDOW_MS: u64 = 250;

/// Live `getevent -lq` monitor that flags non-synthetic touchscreen presses during `run_steps`.
struct GeteventTouchMonitor {
    epoch: Instant,
    last_self_input_ms: Arc<AtomicU64>,
    human_touched: Arc<AtomicBool>,
    reader_task: tokio::task::JoinHandle<()>,
}

impl GeteventTouchMonitor {
    fn try_start() -> Option<Self> {
        let mut cmd = Command::new("getevent");
        cmd.args(["-lq"])
            .stdin(Stdio::null())
            .stdout(Stdio::piped())
            .stderr(Stdio::null())
            .kill_on_drop(true);
        let mut child = cmd.spawn().ok()?;
        let stdout = child.stdout.take()?;

        let epoch = Instant::now();
        let last_self_input_ms = Arc::new(AtomicU64::new(0));
        let human_touched = Arc::new(AtomicBool::new(false));
        let self_ms = Arc::clone(&last_self_input_ms);
        let touched = Arc::clone(&human_touched);

        let reader_task = tokio::spawn(async move {
            let mut lines = BufReader::new(stdout).lines();
            while let Ok(Some(line)) = lines.next_line().await {
                if !parse_getevent_touch_down(&line) {
                    continue;
                }
                let now_ms = epoch.elapsed().as_millis() as u64;
                let last_self = self_ms.load(Ordering::Relaxed);
                if last_self == 0 || now_ms.saturating_sub(last_self) > SELF_INPUT_QUIET_WINDOW_MS {
                    touched.store(true, Ordering::SeqCst);
                    break;
                }
            }
            let _ = child.start_kill();
            let _ = child.wait().await;
        });

        Some(Self {
            epoch,
            last_self_input_ms,
            human_touched,
            reader_task,
        })
    }
}

impl HumanTouchGuard for GeteventTouchMonitor {
    fn mark_self_input(&self) {
        let now_ms = (self.epoch.elapsed().as_millis() as u64).max(1);
        self.last_self_input_ms.store(now_ms, Ordering::Relaxed);
    }

    fn human_touch_detected(&self) -> bool {
        self.human_touched.load(Ordering::SeqCst)
    }
}

impl Drop for GeteventTouchMonitor {
    fn drop(&mut self) {
        self.reader_task.abort();
    }
}

#[cfg(unix)]
fn kill_process_group(pgid: i32) {
    if pgid <= 0 {
        return;
    }
    // SAFETY: Terminate isolated subprocess group created with `process_group(0)`.
    unsafe {
        libc::kill(-pgid, libc::SIGTERM);
        libc::kill(-pgid, libc::SIGKILL);
    }
}

#[cfg(not(unix))]
fn kill_process_group(_pgid: i32) {}

// ---------------------------------------------------------------------------
// Pure, unit-testable parsers & processors
// ---------------------------------------------------------------------------

/// Decode PNG bytes from `screencap -p`, scale proportionally to `max_long_edge`,
/// and encode as JPEG with `quality`.
pub fn encode_screencap_png_to_jpeg(
    png_bytes: &[u8],
    max_long_edge: u32,
    quality: u8,
) -> Result<ScreenCaptureOutput, ExecutorError> {
    encode_screencap_png_to_jpeg_with_crop(png_bytes, max_long_edge, quality, None)
}

/// Decode PNG bytes from `screencap -p`, apply an optional pixel crop rectangle in original
/// display coordinates, scale proportionally to `max_long_edge`, and encode as JPEG with `quality`.
pub fn encode_screencap_png_to_jpeg_with_crop(
    png_bytes: &[u8],
    max_long_edge: u32,
    quality: u8,
    crop: Option<ScreenCropRect>,
) -> Result<ScreenCaptureOutput, ExecutorError> {
    let img = image::load_from_memory_with_format(png_bytes, image::ImageFormat::Png)
        .map_err(|e| ExecutorError::Failed(format!("failed to decode screencap PNG: {e}")))?;

    let orig_width = img.width();
    let orig_height = img.height();

    let working = if let Some(rect) = crop {
        validate_crop_rect(rect, orig_width, orig_height)?;
        img.crop_imm(rect.x, rect.y, rect.width, rect.height)
    } else {
        img
    };

    let work_width = working.width();
    let work_height = working.height();
    let long_edge = work_width.max(work_height);

    let resized = if long_edge > max_long_edge && long_edge > 0 {
        let scale = f64::from(max_long_edge) / f64::from(long_edge);
        let new_w = ((f64::from(work_width) * scale).round() as u32).max(1);
        let new_h = ((f64::from(work_height) * scale).round() as u32).max(1);
        working.resize_exact(new_w, new_h, FilterType::Triangle)
    } else {
        working
    };

    let scaled_width = resized.width();
    let scaled_height = resized.height();
    let rgb = resized.to_rgb8();

    let mut jpeg_buf = Vec::with_capacity(64 * 1024);
    let mut encoder = JpegEncoder::new_with_quality(&mut jpeg_buf, quality);
    encoder
        .encode_image(&rgb)
        .map_err(|e| ExecutorError::Failed(format!("failed to encode JPEG: {e}")))?;

    Ok(ScreenCaptureOutput {
        image_bytes: jpeg_buf,
        mime_type: "image/jpeg".to_string(),
        orig_width,
        orig_height,
        scaled_width,
        scaled_height,
        crop,
    })
}

/// Supported Base64 broadcast protocols for fallback Unicode IMEs on ROMs without `cmd clipboard`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum UnicodeImeProtocol {
    /// `com.github.uiautomator2/.AdbKeyboard` (`ADB_KEYBOARD_INPUT_TEXT` `--es text <b64>`).
    Uiautomator2AdbKeyboard,
    /// `com.android.adbkeyboard/.AdbIME` (`ADB_INPUT_B64` `--es msg <b64>`).
    ClassicAdbKeyboard,
}

impl UnicodeImeProtocol {
    pub fn from_ime_id(ime_id: &str) -> Self {
        let lower = ime_id.to_ascii_lowercase();
        if lower.contains("uiautomator2") || lower.ends_with(".adbkeyboard") {
            Self::Uiautomator2AdbKeyboard
        } else {
            Self::ClassicAdbKeyboard
        }
    }

    pub fn broadcast_args(self, base64_text: &str) -> Vec<String> {
        match self {
            Self::Uiautomator2AdbKeyboard => vec![
                "broadcast".to_string(),
                "-a".to_string(),
                "ADB_KEYBOARD_INPUT_TEXT".to_string(),
                "--es".to_string(),
                "text".to_string(),
                base64_text.to_string(),
            ],
            Self::ClassicAdbKeyboard => vec![
                "broadcast".to_string(),
                "-a".to_string(),
                "ADB_INPUT_B64".to_string(),
                "--es".to_string(),
                "msg".to_string(),
                base64_text.to_string(),
            ],
        }
    }
}

/// Resolve the fallback Unicode IME from an explicit override or `ime list -a -s` output.
pub fn detect_unicode_fallback_ime(
    ime_list_stdout: &str,
    explicit_ime: Option<&str>,
) -> Option<(String, UnicodeImeProtocol)> {
    if let Some(explicit) = explicit_ime.map(str::trim).filter(|s| !s.is_empty()) {
        return Some((
            explicit.to_string(),
            UnicodeImeProtocol::from_ime_id(explicit),
        ));
    }

    let entries: Vec<&str> = ime_list_stdout
        .lines()
        .map(str::trim)
        .filter(|line| !line.is_empty())
        .collect();

    if let Some(ime) = entries.iter().copied().find(|id| {
        *id == "com.github.uiautomator2/.AdbKeyboard"
            || id.ends_with("/.AdbKeyboard")
            || id.ends_with(".AdbKeyboard")
    }) {
        return Some((ime.to_string(), UnicodeImeProtocol::Uiautomator2AdbKeyboard));
    }

    if let Some(ime) = entries.iter().copied().find(|id| {
        *id == "com.android.adbkeyboard/.AdbIME"
            || id.ends_with("/.AdbIME")
            || id.ends_with(".AdbIME")
    }) {
        return Some((ime.to_string(), UnicodeImeProtocol::ClassicAdbKeyboard));
    }

    None
}

/// Inspect `dumpsys input_method` output to check whether `expected_ime` is active and bound.
pub fn parse_ime_ready_from_dumpsys(dumpsys_stdout: &str, expected_ime: &str) -> bool {
    let expected_trimmed = expected_ime.trim();
    if expected_trimmed.is_empty() {
        return false;
    }
    let expected_pkg = expected_trimmed.split('/').next().unwrap_or("");
    let expected_suffix = expected_trimmed
        .rsplit('.')
        .next()
        .unwrap_or(expected_trimmed);

    let has_cur_method = dumpsys_stdout.lines().any(|line| {
        let Some((_, rest)) = line.split_once("mCurMethodId=") else {
            return false;
        };
        let cur = rest.split_whitespace().next().unwrap_or("").trim();
        cur == expected_trimmed
            || (!expected_pkg.is_empty()
                && cur.starts_with(expected_pkg)
                && cur.ends_with(expected_suffix))
    });
    if !has_cur_method {
        return false;
    }

    if dumpsys_stdout.contains("mBoundToMethod=true") {
        return true;
    }
    if dumpsys_stdout.contains("mBoundToMethod=false") {
        return false;
    }
    dumpsys_stdout.contains("mInputShown=true") || dumpsys_stdout.contains("mServedInputConnection")
}

/// Verify `am broadcast` stdout indicates successful dispatch without framework errors.
pub fn parse_broadcast_completed_ok(stdout: &str) -> bool {
    stdout.contains("Broadcast completed:")
        && !stdout.contains("Error:")
        && !stdout.contains("Exception")
}

/// Parse a single `getevent -lq` output line and return true on touchscreen touch-down events.
pub fn parse_getevent_touch_down(line: &str) -> bool {
    let tokens: Vec<&str> = line.split_whitespace().collect();
    if tokens.len() < 4 {
        return false;
    }
    let ev_type = tokens[tokens.len() - 3];
    let ev_code = tokens[tokens.len() - 2];
    let ev_val = tokens[tokens.len() - 1];

    if ev_type == "EV_KEY" && ev_code == "BTN_TOUCH" && ev_val == "DOWN" {
        return true;
    }
    if ev_type == "EV_ABS"
        && ev_code == "ABS_MT_TRACKING_ID"
        && !ev_val.eq_ignore_ascii_case("ffffffff")
        && ev_val != "-1"
    {
        return true;
    }
    false
}

/// Extract the `<hierarchy ...>...</hierarchy>` XML document from noisy `uiautomator dump /dev/tty` output.
pub fn extract_hierarchy_xml(raw: &str) -> Result<&str, String> {
    let start = raw
        .find("<?xml")
        .or_else(|| raw.find("<hierarchy"))
        .ok_or_else(|| {
            let preview: String = raw.trim().chars().take(120).collect();
            format!("no XML hierarchy found in uiautomator output: `{preview}`")
        })?;
    let end_marker = "</hierarchy>";
    let end_rel = raw[start..]
        .rfind(end_marker)
        .ok_or_else(|| "incomplete XML hierarchy (missing </hierarchy>)".to_string())?;
    Ok(&raw[start..start + end_rel + end_marker.len()])
}

/// Stream-parse `uiautomator` XML with `quick-xml`, pruning invisible nodes and empty non-clickable containers.
pub fn parse_and_prune_ui_xml(
    raw_output: &str,
    max_nodes: usize,
    include_invisible: bool,
) -> Result<UiTreeOutput, String> {
    let xml = extract_hierarchy_xml(raw_output)?;
    let mut reader = Reader::from_str(xml);
    reader.config_mut().trim_text(true);

    let mut nodes = Vec::new();
    let mut raw_node_count: usize = 0;
    let mut truncated = false;

    loop {
        match reader.read_event() {
            Ok(Event::Start(ref e)) | Ok(Event::Empty(ref e)) => {
                if e.name().as_ref() != "node" {
                    continue;
                }
                raw_node_count += 1;

                let mut text = None;
                let mut content_desc = None;
                let mut resource_id = None;
                let mut class = None;
                let mut package = None;
                let mut clickable = false;
                let mut long_clickable = false;
                let mut scrollable = false;
                let mut focused = false;
                let mut visible_to_user = true;
                let mut bounds_opt = None;

                for attr in e.attributes().flatten() {
                    let val = attr
                        .normalized_value(quick_xml::XmlVersion::default())
                        .unwrap_or_default();
                    match attr.key.as_ref() {
                        "text" => {
                            let t = val.trim();
                            if !t.is_empty() {
                                text = Some(t.to_string());
                            }
                        }
                        "content-desc" => {
                            let d = val.trim();
                            if !d.is_empty() {
                                content_desc = Some(d.to_string());
                            }
                        }
                        "resource-id" => {
                            let r = val.trim();
                            if !r.is_empty() {
                                resource_id = Some(r.to_string());
                            }
                        }
                        "class" => {
                            let c = val.trim();
                            if !c.is_empty() {
                                class = Some(c.to_string());
                            }
                        }
                        "package" => {
                            let p = val.trim();
                            if !p.is_empty() {
                                package = Some(p.to_string());
                            }
                        }
                        "clickable" => clickable = val.as_ref() == "true",
                        "long-clickable" => long_clickable = val.as_ref() == "true",
                        "scrollable" => scrollable = val.as_ref() == "true",
                        "focused" => focused = val.as_ref() == "true",
                        "visible-to-user" => visible_to_user = val.as_ref() != "false",
                        "bounds" => bounds_opt = parse_android_bounds(val.as_ref()),
                        _ => {}
                    }
                }

                // Prune invisible or zero-area nodes unless explicitly requested.
                if !include_invisible && !visible_to_user {
                    continue;
                }
                let Some(bounds) = bounds_opt else {
                    continue;
                };
                if !include_invisible && (bounds[2] <= bounds[0] || bounds[3] <= bounds[1]) {
                    continue;
                }

                // Prune pure container nodes with no text, no content-desc, no resource-id, and not clickable.
                let has_identity =
                    text.is_some() || content_desc.is_some() || resource_id.is_some();
                let is_clickable = clickable || long_clickable;
                if !has_identity && !is_clickable {
                    continue;
                }

                if nodes.len() >= max_nodes {
                    truncated = true;
                    continue;
                }

                let center = [(bounds[0] + bounds[2]) / 2, (bounds[1] + bounds[3]) / 2];
                nodes.push(UiNode {
                    text,
                    content_desc,
                    resource_id,
                    class,
                    package,
                    clickable,
                    long_clickable,
                    scrollable,
                    focused,
                    bounds,
                    center,
                });
            }
            Ok(Event::Eof) => break,
            Err(err) => return Err(format!("XML parse error: {err}")),
            _ => {}
        }
    }

    let pruned_node_count = nodes.len();
    Ok(UiTreeOutput {
        nodes,
        raw_node_count,
        pruned_node_count,
        truncated,
    })
}

/// Parse Android uiautomator bounds string `"[x1,y1][x2,y2]"`.
pub fn parse_android_bounds(raw: &str) -> Option<[i32; 4]> {
    let trimmed = raw.trim();
    let inner = trimmed.strip_prefix('[')?.strip_suffix(']')?;
    let (first, second) = inner.split_once("][")?;
    let (x1, y1) = first.split_once(',')?;
    let (x2, y2) = second.split_once(',')?;
    Some([
        x1.trim().parse().ok()?,
        y1.trim().parse().ok()?,
        x2.trim().parse().ok()?,
        y2.trim().parse().ok()?,
    ])
}

/// Parse `wm size` output, preferring `Override size` over `Physical size`.
pub fn parse_wm_size(raw: &str) -> Option<(u32, u32)> {
    let mut physical = None;
    let mut override_sz = None;
    for line in raw.lines() {
        let trimmed = line.trim();
        if let Some(rest) = trimmed.strip_prefix("Override size:") {
            override_sz = parse_wxh(rest);
        } else if let Some(rest) = trimmed.strip_prefix("Physical size:") {
            physical = parse_wxh(rest);
        }
    }
    override_sz.or(physical)
}

fn parse_wxh(s: &str) -> Option<(u32, u32)> {
    let (w, h) = s.trim().split_once('x')?;
    Some((w.trim().parse().ok()?, h.trim().parse().ok()?))
}

/// Parse foreground package and activity from `dumpsys window displays` / `dumpsys window`.
pub fn parse_current_focus(raw: &str) -> FocusInfo {
    for line in raw.lines() {
        let trimmed = line.trim();
        if trimmed.starts_with("mCurrentFocus=")
            && let Some((pkg, act)) = extract_component_from_window_line(trimmed)
        {
            return FocusInfo {
                package: Some(pkg),
                activity: Some(act),
                raw_line: Some(trimmed.to_string()),
            };
        }
    }
    for line in raw.lines() {
        let trimmed = line.trim();
        if trimmed.starts_with("mFocusedApp=")
            && let Some((pkg, act)) = extract_component_from_window_line(trimmed)
        {
            return FocusInfo {
                package: Some(pkg),
                activity: Some(act),
                raw_line: Some(trimmed.to_string()),
            };
        }
    }
    FocusInfo {
        package: None,
        activity: None,
        raw_line: None,
    }
}

fn extract_component_from_window_line(line: &str) -> Option<(String, String)> {
    let brace_start = line.find('{')?;
    let brace_end = line[brace_start..].find('}')? + brace_start;
    let inside = &line[brace_start + 1..brace_end];
    for token in inside.split_whitespace() {
        if let Some((pkg, act)) = token.split_once('/')
            && pkg.contains('.')
            && !act.is_empty()
        {
            return Some((pkg.to_string(), act.to_string()));
        }
    }
    None
}

/// Parse `dumpsys notification --noredact` into trimmed structured entries with an upper limit.
pub fn parse_notifications_dump(
    raw: &str,
    max_entries: usize,
    package_filter: Option<&str>,
    max_text_chars: usize,
) -> ReadNotificationsOutput {
    let mut entries = Vec::new();
    let mut current: Option<NotificationEntry> = None;
    let mut total_parsed: usize = 0;

    let filter_lower = package_filter
        .map(|s| s.trim().to_ascii_lowercase())
        .filter(|s| !s.is_empty());

    let flush = |curr: Option<NotificationEntry>,
                 entries: &mut Vec<NotificationEntry>,
                 total: &mut usize| {
        if let Some(entry) = curr {
            let matches_filter = filter_lower
                .as_deref()
                .map(|f| entry.package.to_ascii_lowercase().contains(f))
                .unwrap_or(true);
            if matches_filter {
                *total += 1;
                if entries.len() < max_entries {
                    entries.push(entry);
                }
            }
        }
    };

    for line in raw.lines() {
        let trimmed = line.trim();
        if trimmed.starts_with("NotificationRecord(") {
            flush(current.take(), &mut entries, &mut total_parsed);
            if let Some(pkg) = extract_kv_token(trimmed, "pkg=") {
                let id = extract_kv_token(trimmed, "id=");
                let tag = extract_kv_token(trimmed, "tag=").filter(|t| t != "null");
                current = Some(NotificationEntry {
                    package: pkg,
                    id,
                    tag,
                    title: None,
                    text: None,
                    sub_text: None,
                });
            }
            continue;
        }

        if let Some(ref mut entry) = current {
            if let Some(val) = trimmed.strip_prefix("android.title=") {
                entry.title = clean_dumpsys_extra_value(val, max_text_chars);
            } else if let Some(val) = trimmed.strip_prefix("android.text=") {
                entry.text = clean_dumpsys_extra_value(val, max_text_chars);
            } else if let Some(val) = trimmed.strip_prefix("android.subText=") {
                entry.sub_text = clean_dumpsys_extra_value(val, max_text_chars);
            }
        }
    }

    flush(current.take(), &mut entries, &mut total_parsed);
    let truncated = total_parsed > entries.len();
    ReadNotificationsOutput {
        notifications: entries,
        total_parsed,
        truncated,
    }
}

fn extract_kv_token(line: &str, key: &str) -> Option<String> {
    let idx = line.find(key)?;
    let rest = &line[idx + key.len()..];
    let val: String = rest
        .chars()
        .take_while(|c| !c.is_whitespace() && *c != ')' && *c != ':')
        .collect();
    if val.is_empty() { None } else { Some(val) }
}

fn clean_dumpsys_extra_value(val: &str, max_chars: usize) -> Option<String> {
    let trimmed = val.trim();
    if trimmed.is_empty() || trimmed == "null" {
        return None;
    }
    // Format commonly seen on Android 12-17: `String (actual text)` or `SpannableString (actual text)`.
    let inner = if let (Some(open), Some(close)) = (trimmed.find('('), trimmed.rfind(')'))
        && close > open
    {
        trimmed[open + 1..close].trim()
    } else {
        trimmed
    };
    if inner.is_empty() || inner == "null" {
        return None;
    }
    let truncated: String = inner.chars().take(max_chars).collect();
    Some(truncated)
}

/// Truncate raw command output to `limit` bytes (UTF-8 safe) and spill full bytes to an isolated `0o600` file.
pub fn truncate_or_spill_output<F>(
    bytes: &[u8],
    limit: usize,
    make_path: F,
) -> Result<(String, bool, Option<String>), ExecutorError>
where
    F: FnOnce() -> PathBuf,
{
    if bytes.len() <= limit {
        return Ok((String::from_utf8_lossy(bytes).into_owned(), false, None));
    }

    let path = make_path();
    if let Some(parent) = path.parent() {
        std::fs::create_dir_all(parent).map_err(|e| {
            ExecutorError::Failed(format!(
                "failed to create spill directory {}: {e}",
                parent.display()
            ))
        })?;
    }

    let mut opts = OpenOptions::new();
    opts.create(true).write(true).truncate(true);
    #[cfg(unix)]
    {
        use std::os::unix::fs::OpenOptionsExt;
        opts.mode(0o600);
    }

    let mut f = opts.open(&path).map_err(|e| {
        ExecutorError::Failed(format!(
            "failed to create spill file {}: {e}",
            path.display()
        ))
    })?;
    f.write_all(bytes)
        .and_then(|()| f.sync_all())
        .map_err(|e| ExecutorError::Failed(format!("failed writing spill file: {e}")))?;

    let prefix = String::from_utf8_lossy(&bytes[..limit]).into_owned();
    Ok((prefix, true, Some(path.to_string_lossy().into_owned())))
}

fn make_overlay(
    action: &str,
    start: Option<(i32, i32)>,
    end: Option<(i32, i32)>,
    keycode: Option<String>,
    display: Option<(u32, u32)>,
) -> InputOverlayEvent {
    let (dw, dh) = match display {
        Some((w, h)) if w > 0 && h > 0 => (Some(w), Some(h)),
        _ => (None, None),
    };
    let norm = |coord: Option<(i32, i32)>| -> (Option<f32>, Option<f32>) {
        match (coord, dw, dh) {
            (Some((x, y)), Some(w), Some(h)) => (
                Some((x as f32 / w as f32).clamp(0.0, 1.0)),
                Some((y as f32 / h as f32).clamp(0.0, 1.0)),
            ),
            _ => (None, None),
        }
    };
    let (norm_x, norm_y) = norm(start);
    let (norm_end_x, norm_end_y) = norm(end);

    InputOverlayEvent {
        action: action.to_string(),
        x: start.map(|p| p.0),
        y: start.map(|p| p.1),
        end_x: end.map(|p| p.0),
        end_y: end.map(|p| p.1),
        norm_x,
        norm_y,
        norm_end_x,
        norm_end_y,
        display_width: dw,
        display_height: dh,
        keycode,
    }
}

fn validate_package_name(pkg: &str) -> Result<(), ExecutorError> {
    let valid = !pkg.is_empty()
        && pkg.contains('.')
        && pkg
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || c == '.' || c == '_');
    if !valid {
        return Err(ExecutorError::InvalidParams(format!(
            "invalid Android package name `{pkg}`"
        )));
    }
    Ok(())
}

fn is_valid_keycode(kc: &str) -> bool {
    if kc.is_empty() || kc.len() > 64 {
        return false;
    }
    if kc.chars().all(|c| c.is_ascii_digit()) {
        return true;
    }
    kc.starts_with("KEYCODE_")
        && kc
            .chars()
            .all(|c| c.is_ascii_uppercase() || c.is_ascii_digit() || c == '_')
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ui_tree_prunes_noise_invisible_and_empty_containers_and_computes_centers() {
        let noisy_dump = r#"
[MIUI-DEBUG] preparing dump...
<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<hierarchy rotation="0">
  <node index="0" text="" resource-id="" class="android.widget.FrameLayout" package="com.demo" content-desc="" clickable="false" visible-to-user="true" bounds="[0,0][1080,2400]">
    <node index="1" text="" resource-id="" class="android.widget.LinearLayout" package="com.demo" content-desc="" clickable="false" visible-to-user="true" bounds="[0,0][1080,400]" />
    <node index="2" text="Hidden" resource-id="com.demo:id/hidden" class="android.widget.TextView" package="com.demo" content-desc="" clickable="true" visible-to-user="false" bounds="[10,10][110,110]" />
    <node index="3" text="Submit" resource-id="com.demo:id/btn_ok" class="android.widget.Button" package="com.demo" content-desc="" clickable="true" visible-to-user="true" bounds="[100,200][300,280]" />
    <node index="4" text="" resource-id="" class="android.widget.ImageButton" package="com.demo" content-desc="Back" clickable="true" visible-to-user="true" bounds="[0,50][100,150]" />
  </node>
</hierarchy>
UI hierchary dumped to: /dev/tty
"#;

        let out = parse_and_prune_ui_xml(noisy_dump, 100, false).expect("parse ui xml");
        assert_eq!(out.raw_node_count, 5);
        assert_eq!(out.pruned_node_count, 2);
        assert!(!out.truncated);

        assert_eq!(out.nodes[0].text.as_deref(), Some("Submit"));
        assert_eq!(out.nodes[0].bounds, [100, 200, 300, 280]);
        assert_eq!(out.nodes[0].center, [200, 240]);

        assert_eq!(out.nodes[1].content_desc.as_deref(), Some("Back"));
        assert_eq!(out.nodes[1].center, [50, 100]);
    }

    #[test]
    fn root_shell_output_truncates_at_16kib_and_spills_full_bytes_to_disk() {
        let dir = std::env::temp_dir().join(format!("agyd-spill-test-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        let payload = vec![b'A'; ROOT_SHELL_INLINE_LIMIT + 4096];

        let (inline, truncated, spill_path) =
            truncate_or_spill_output(&payload, ROOT_SHELL_INLINE_LIMIT, || dir.join("stdout.log"))
                .expect("spill output");

        assert!(truncated);
        assert_eq!(inline.len(), ROOT_SHELL_INLINE_LIMIT);
        let spill = spill_path.expect("spill path present");
        let persisted = std::fs::read(&spill).expect("read spill file");
        assert_eq!(persisted.len(), payload.len());
        assert_eq!(persisted, payload);

        // Under-limit payload does not spill
        let small = b"hello world";
        let (inline_small, trunc_small, spill_small) =
            truncate_or_spill_output(small, ROOT_SHELL_INLINE_LIMIT, || dir.join("unused.log"))
                .expect("small");
        assert!(!trunc_small);
        assert!(spill_small.is_none());
        assert_eq!(inline_small, "hello world");

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn current_focus_parses_window_displays_and_fallback_focused_app() {
        let android17_dump = r#"
  mCurrentFocus=Window{355e87a u0 com.eg.android.AlipayGphone/com.alipay.mobile.quinox.LauncherActivity}
  mFocusedApp=ActivityRecord{110783757 u0 com.eg.android.AlipayGphone/.LauncherActivity t341}
"#;
        let focus = parse_current_focus(android17_dump);
        assert_eq!(
            focus.package.as_deref(),
            Some("com.eg.android.AlipayGphone")
        );
        assert_eq!(
            focus.activity.as_deref(),
            Some("com.alipay.mobile.quinox.LauncherActivity")
        );

        let fallback_only = "  mCurrentFocus=null\n  mFocusedApp=ActivityRecord{abc u0 com.android.settings/.Settings t12}\n";
        let focus2 = parse_current_focus(fallback_only);
        assert_eq!(focus2.package.as_deref(), Some("com.android.settings"));
        assert_eq!(focus2.activity.as_deref(), Some(".Settings"));
    }

    #[test]
    fn screencap_png_to_jpeg_scales_proportionally_to_long_edge() {
        // Generate an in-memory 2000x1000 PNG to verify scaling to 1000x500 JPEG
        let img = image::RgbImage::from_fn(2000, 1000, |x, y| {
            image::Rgb([(x % 256) as u8, (y % 256) as u8, 128])
        });
        let mut png_bytes = Vec::new();
        image::DynamicImage::ImageRgb8(img)
            .write_to(
                &mut std::io::Cursor::new(&mut png_bytes),
                image::ImageFormat::Png,
            )
            .expect("encode test png");

        let out = encode_screencap_png_to_jpeg(&png_bytes, 1000, 70).expect("convert to jpeg");
        assert_eq!(out.orig_width, 2000);
        assert_eq!(out.orig_height, 1000);
        assert_eq!(out.scaled_width, 1000);
        assert_eq!(out.scaled_height, 500);
        assert_eq!(out.mime_type, "image/jpeg");
        assert!(out.crop.is_none());
        assert!(out.image_bytes.starts_with(&[0xFF, 0xD8]));
    }

    #[test]
    fn screencap_png_to_jpeg_applies_crop_before_scaling_and_validates_bounds() {
        let img = image::RgbImage::from_fn(1200, 2400, |x, y| {
            image::Rgb([(x % 256) as u8, (y % 256) as u8, 64])
        });
        let mut png_bytes = Vec::new();
        image::DynamicImage::ImageRgb8(img)
            .write_to(
                &mut std::io::Cursor::new(&mut png_bytes),
                image::ImageFormat::Png,
            )
            .expect("encode test png");

        let rect = ScreenCropRect {
            x: 100,
            y: 200,
            width: 800,
            height: 1600,
        };
        let out = encode_screencap_png_to_jpeg_with_crop(&png_bytes, 800, 70, Some(rect))
            .expect("cropped jpeg");
        assert_eq!(out.orig_width, 1200);
        assert_eq!(out.orig_height, 2400);
        assert_eq!(out.scaled_width, 400);
        assert_eq!(out.scaled_height, 800);
        assert_eq!(out.crop, Some(rect));
        assert!(out.image_bytes.starts_with(&[0xFF, 0xD8]));

        let bad_bounds = ScreenCropRect {
            x: 1000,
            y: 0,
            width: 300,
            height: 200,
        };
        assert!(matches!(
            encode_screencap_png_to_jpeg_with_crop(&png_bytes, 800, 70, Some(bad_bounds)),
            Err(ExecutorError::InvalidParams(_))
        ));

        let zero_size = ScreenCropRect {
            x: 0,
            y: 0,
            width: 0,
            height: 100,
        };
        assert!(matches!(
            encode_screencap_png_to_jpeg_with_crop(&png_bytes, 800, 70, Some(zero_size)),
            Err(ExecutorError::InvalidParams(_))
        ));
    }

    #[test]
    fn unicode_fallback_ime_detects_uiautomator2_and_classic_protocols() {
        let ime_list = "\
com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME
com.android.adbkeyboard/.AdbIME
com.github.uiautomator2/.AdbKeyboard
";
        let (ime, proto) = detect_unicode_fallback_ime(ime_list, None).expect("detected");
        assert_eq!(ime, "com.github.uiautomator2/.AdbKeyboard");
        assert_eq!(proto, UnicodeImeProtocol::Uiautomator2AdbKeyboard);
        assert_eq!(
            proto.broadcast_args("5L2g5aW9"),
            vec![
                "broadcast",
                "-a",
                "ADB_KEYBOARD_INPUT_TEXT",
                "--es",
                "text",
                "5L2g5aW9"
            ]
        );

        let classic_only = "com.android.adbkeyboard/.AdbIME\n";
        let (ime2, proto2) = detect_unicode_fallback_ime(classic_only, None).expect("classic");
        assert_eq!(ime2, "com.android.adbkeyboard/.AdbIME");
        assert_eq!(proto2, UnicodeImeProtocol::ClassicAdbKeyboard);
        assert_eq!(
            proto2.broadcast_args("5L2g5aW9"),
            vec![
                "broadcast",
                "-a",
                "ADB_INPUT_B64",
                "--es",
                "msg",
                "5L2g5aW9"
            ]
        );

        let (explicit, proto3) =
            detect_unicode_fallback_ime("", Some("com.github.uiautomator2/.AdbKeyboard"))
                .expect("explicit");
        assert_eq!(explicit, "com.github.uiautomator2/.AdbKeyboard");
        assert_eq!(proto3, UnicodeImeProtocol::Uiautomator2AdbKeyboard);

        assert!(
            detect_unicode_fallback_ime("com.google.android.inputmethod.latin/.LatinIME", None)
                .is_none()
        );
    }

    #[test]
    fn dumpsys_ime_ready_and_broadcast_status_parsers_work() {
        let ready_dump = "\
  mCurMethodId=com.github.uiautomator2/.AdbKeyboard
  mBoundToMethod=true
  mInputShown=false
";
        assert!(parse_ime_ready_from_dumpsys(
            ready_dump,
            "com.github.uiautomator2/.AdbKeyboard"
        ));

        let unbound_dump = "\
  mCurMethodId=com.github.uiautomator2/.AdbKeyboard
  mBoundToMethod=false
";
        assert!(!parse_ime_ready_from_dumpsys(
            unbound_dump,
            "com.github.uiautomator2/.AdbKeyboard"
        ));

        let other_ime_dump = "\
  mCurMethodId=com.google.android.inputmethod.latin/.LatinIME
  mBoundToMethod=true
";
        assert!(!parse_ime_ready_from_dumpsys(
            other_ime_dump,
            "com.github.uiautomator2/.AdbKeyboard"
        ));

        assert!(parse_broadcast_completed_ok(
            "Broadcasting: Intent { act=ADB_KEYBOARD_INPUT_TEXT }\nBroadcast completed: result=0\n"
        ));
        assert!(!parse_broadcast_completed_ok(
            "Error: SecurityException: Permission Denial"
        ));
        assert!(!parse_broadcast_completed_ok(""));
    }

    #[test]
    fn getevent_touch_down_parser_detects_finger_down_and_ignores_lift() {
        assert!(parse_getevent_touch_down(
            "/dev/input/event3: EV_KEY       BTN_TOUCH            DOWN"
        ));
        assert!(!parse_getevent_touch_down(
            "/dev/input/event3: EV_KEY       BTN_TOUCH            UP"
        ));
        assert!(parse_getevent_touch_down(
            "/dev/input/event3: EV_ABS       ABS_MT_TRACKING_ID   0000001a"
        ));
        assert!(!parse_getevent_touch_down(
            "/dev/input/event3: EV_ABS       ABS_MT_TRACKING_ID   ffffffff"
        ));
        assert!(!parse_getevent_touch_down(
            "/dev/input/event3: EV_SYN       SYN_REPORT           00000000"
        ));
    }
}
