use crate::acp::frame::RpcFrame;
use crate::executor::{
    AppControlParams, ControlResponse, ExecutionOutput, Executor, ToolCallRequest,
    dispatch_tool_call,
};
use crate::ipc::app_ws::{ActiveTurnStatus, AppWsHub, TurnState};
use crate::policy::{ActionDescriptor, PolicyEngine};
use anyhow::{Context, Result, bail};
use base64::Engine;
use serde::{Deserialize, Serialize};
use serde_json::{Map, Value, json};
use std::fs::OpenOptions;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{SystemTime, UNIX_EPOCH};

pub const MCP_PROTOCOL_VERSION: &str = "2024-11-05";

/// Static MCP config candidate paths probed per `AGENTS.md`.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct McpConfigProbe {
    pub user_config_path: PathBuf,
    pub user_config_exists: bool,
    pub project_config_path: PathBuf,
    pub project_config_exists: bool,
    pub recommended_path: PathBuf,
    pub snippet: Value,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct McpConfigWriteResult {
    pub target_path: PathBuf,
    pub backup_path: Option<PathBuf>,
    pub preserved_other_servers: Vec<String>,
}

/// Detect standard static `mcp_config.json` locations (`~/.gemini/config/mcp_config.json`
/// and `<work_dir>/.agents/mcp_config.json`) without modifying any file.
pub fn detect_mcp_config_paths(
    home_dir: &Path,
    work_dir: &Path,
    agyd_bin: &Path,
    mcp_sock: &Path,
) -> McpConfigProbe {
    let user_config_path = home_dir
        .join(".gemini")
        .join("config")
        .join("mcp_config.json");
    let project_config_path = work_dir.join(".agents").join("mcp_config.json");
    let user_config_exists = user_config_path.exists();
    let project_config_exists = project_config_path.exists();
    let recommended_path = if project_config_exists && !user_config_exists {
        project_config_path.clone()
    } else {
        user_config_path.clone()
    };

    McpConfigProbe {
        user_config_path,
        user_config_exists,
        project_config_path,
        project_config_exists,
        recommended_path,
        snippet: build_agyd_mcp_snippet(agyd_bin, mcp_sock),
    }
}

/// Generate the minimal `mcpServers.agyd` JSON snippet for static registration.
pub fn build_agyd_mcp_snippet(agyd_bin: &Path, mcp_sock: &Path) -> Value {
    json!({
        "mcpServers": {
            "agyd": {
                "command": agyd_bin.to_string_lossy(),
                "args": ["mcp", "--sock", mcp_sock.to_string_lossy()]
            }
        }
    })
}

/// Safely merge ONLY `mcpServers.agyd` into `target_path`:
/// - Never overwrites unrelated top-level keys or other `mcpServers` entries.
/// - Backs up any pre-existing file to `<target>.bak.<unix_ms>` before writing.
/// - Atomically writes `.mcp_config.json.tmp` (`sync_all`) and renames into place.
pub fn merge_and_write_mcp_config(
    target_path: &Path,
    agyd_bin: &Path,
    mcp_sock: &Path,
) -> Result<McpConfigWriteResult> {
    merge_and_write_mcp_config_with_owner(target_path, agyd_bin, mcp_sock, None)
}

/// Same as [`merge_and_write_mcp_config`], additionally ensuring created config directories and
/// the resulting `mcp_config.json` are owned by `owner_uid_gid` (the dropped UID/GID running `agy`)
/// with traversable/readable permissions regardless of root's `umask`.
pub fn merge_and_write_mcp_config_with_owner(
    target_path: &Path,
    agyd_bin: &Path,
    mcp_sock: &Path,
    owner_uid_gid: Option<(u32, u32)>,
) -> Result<McpConfigWriteResult> {
    let parent = target_path
        .parent()
        .context("mcp_config.json path must have a parent directory")?;
    std::fs::create_dir_all(parent)
        .with_context(|| format!("failed to create directory {}", parent.display()))?;

    #[cfg(unix)]
    let resolved_owner: Option<(u32, u32)> = {
        use std::os::unix::fs::{MetadataExt, PermissionsExt, chown};
        let owner = owner_uid_gid.or_else(|| {
            std::fs::metadata(target_path)
                .or_else(|_| std::fs::metadata(parent))
                .ok()
                .map(|m| (m.uid(), m.gid()))
                .filter(|&(u, _)| u != 0)
        });
        if unsafe { libc::geteuid() } == 0 {
            // Ensure `.gemini`, `.gemini/config`, or `.agents` created by root are always
            // traversable/owned by the dropped UID so `agy` can discover `mcp_config.json`.
            for dir in [parent.parent(), Some(parent)].into_iter().flatten() {
                if let Some(name) = dir.file_name().and_then(|s| s.to_str())
                    && matches!(name, ".gemini" | "config" | ".agents")
                {
                    let _ = std::fs::set_permissions(dir, std::fs::Permissions::from_mode(0o755));
                    if let Some((uid, gid)) = owner {
                        let _ = chown(dir, Some(uid), Some(gid));
                    }
                }
            }
        }
        owner
    };
    #[cfg(not(unix))]
    let _ = owner_uid_gid;

    let mut root_obj: Map<String, Value> = if target_path.exists() {
        let raw = std::fs::read_to_string(target_path)
            .with_context(|| format!("failed to read existing {}", target_path.display()))?;
        if raw.trim().is_empty() {
            Map::new()
        } else {
            let parsed: Value = serde_json::from_str(&raw).with_context(|| {
                format!(
                    "refusing to modify malformed JSON in {}",
                    target_path.display()
                )
            })?;
            match parsed {
                Value::Object(map) => map,
                _ => bail!(
                    "refusing to modify {}: top-level JSON must be an object",
                    target_path.display()
                ),
            }
        }
    } else {
        Map::new()
    };

    let desired_entry = json!({
        "command": agyd_bin.to_string_lossy(),
        "args": ["mcp", "--sock", mcp_sock.to_string_lossy()]
    });

    if let Some(servers_map) = root_obj.get("mcpServers").and_then(Value::as_object)
        && servers_map.get("agyd") == Some(&desired_entry)
    {
        #[cfg(unix)]
        {
            use std::os::unix::fs::{PermissionsExt, chown};
            let _ = std::fs::set_permissions(target_path, std::fs::Permissions::from_mode(0o644));
            if unsafe { libc::geteuid() } == 0
                && let Some((uid, gid)) = resolved_owner
            {
                let _ = chown(target_path, Some(uid), Some(gid));
            }
        }
        let preserved_other_servers: Vec<String> = servers_map
            .keys()
            .filter(|k| k.as_str() != "agyd")
            .cloned()
            .collect();
        return Ok(McpConfigWriteResult {
            target_path: target_path.to_path_buf(),
            backup_path: None,
            preserved_other_servers,
        });
    }

    let backup_path = if target_path.exists() {
        let ts = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_millis())
            .unwrap_or(0);
        let bak = PathBuf::from(format!("{}.bak.{ts}", target_path.display()));
        std::fs::copy(target_path, &bak).with_context(|| {
            format!(
                "failed to back up {} to {}",
                target_path.display(),
                bak.display()
            )
        })?;
        Some(bak)
    } else {
        None
    };

    let servers_entry = root_obj
        .entry("mcpServers".to_string())
        .or_insert_with(|| Value::Object(Map::new()));
    let servers_map = servers_entry.as_object_mut().ok_or_else(|| {
        anyhow::anyhow!(
            "refusing to modify {}: `mcpServers` must be a JSON object",
            target_path.display()
        )
    })?;

    let preserved_other_servers: Vec<String> = servers_map
        .keys()
        .filter(|k| k.as_str() != "agyd")
        .cloned()
        .collect();

    servers_map.insert("agyd".to_string(), desired_entry);

    let tmp_path = parent.join(".mcp_config.json.tmp");
    let serialized = serde_json::to_vec_pretty(&Value::Object(root_obj))?;
    let mut file = OpenOptions::new()
        .create(true)
        .write(true)
        .truncate(true)
        .open(&tmp_path)
        .with_context(|| format!("failed to open temp file {}", tmp_path.display()))?;
    file.write_all(&serialized)?;
    file.write_all(b"\n")?;
    file.sync_all()?;
    drop(file);

    #[cfg(unix)]
    {
        use std::os::unix::fs::{PermissionsExt, chown};
        let _ = std::fs::set_permissions(&tmp_path, std::fs::Permissions::from_mode(0o644));
        if unsafe { libc::geteuid() } == 0
            && let Some((uid, gid)) = resolved_owner
        {
            let _ = chown(&tmp_path, Some(uid), Some(gid));
        }
    }

    std::fs::rename(&tmp_path, target_path).with_context(|| {
        format!(
            "failed atomic rename {} -> {}",
            tmp_path.display(),
            target_path.display()
        )
    })?;

    Ok(McpConfigWriteResult {
        target_path: target_path.to_path_buf(),
        backup_path,
        preserved_other_servers,
    })
}

/// MCP `tools/list` definitions (8 Android device tools).
pub fn mcp_tools_list() -> Value {
    json!([
        {
            "name": "screen_capture",
            "description": "Capture the Android display via screencap -p, optionally crop a pixel region, proportionally scale the long edge (720-1080 px, default 1080), and return an inline JPEG image content block plus original/scaled dimensions for coordinate mapping.",
            "inputSchema": {
                "type": "object",
                "additionalProperties": false,
                "properties": {
                    "max_long_edge": { "type": "integer", "minimum": 720, "maximum": 1080, "default": 1080 },
                    "jpeg_quality": { "type": "integer", "minimum": 30, "maximum": 95, "default": 70 },
                    "display_id": { "type": "integer", "minimum": 0, "default": 0 },
                    "crop": {
                        "type": "object",
                        "additionalProperties": false,
                        "required": ["x", "y", "width", "height"],
                        "properties": {
                            "x": { "type": "integer", "minimum": 0 },
                            "y": { "type": "integer", "minimum": 0 },
                            "width": { "type": "integer", "minimum": 1 },
                            "height": { "type": "integer", "minimum": 1 }
                        }
                    }
                }
            }
        },
        {
            "name": "ui_tree",
            "description": "Dump the Android UI hierarchy via uiautomator dump /dev/tty, stream-parse with quick-xml, prune invisible and empty non-clickable container nodes, and return compact JSON with bounds and center [x, y].",
            "inputSchema": {
                "type": "object",
                "additionalProperties": false,
                "properties": {
                    "max_nodes": { "type": "integer", "minimum": 1, "maximum": 1000, "default": 300 },
                    "include_invisible": { "type": "boolean", "default": false }
                }
            }
        },
        {
            "name": "input_action",
            "description": "Dispatch Android input gestures (tap, long_press, swipe, keyevent) and broadcast normalized coordinate overlay events. Optionally pass capture_after_ms to return a post-action screenshot and/or ui_tree in the same call.",
            "inputSchema": {
                "type": "object",
                "required": ["action"],
                "properties": {
                    "action": { "type": "string", "enum": ["tap", "long_press", "swipe", "keyevent"] },
                    "x": { "type": "integer", "minimum": 0 },
                    "y": { "type": "integer", "minimum": 0 },
                    "start_x": { "type": "integer", "minimum": 0 },
                    "start_y": { "type": "integer", "minimum": 0 },
                    "end_x": { "type": "integer", "minimum": 0 },
                    "end_y": { "type": "integer", "minimum": 0 },
                    "duration_ms": { "type": "integer", "minimum": 50, "maximum": 5000 },
                    "keycode": { "type": "string" },
                    "long_press": { "type": "boolean", "default": false },
                    "capture_after_ms": { "type": "integer", "minimum": 0, "maximum": 5000 },
                    "capture_mode": { "type": "string", "enum": ["screenshot", "ui_tree", "both"], "default": "screenshot" },
                    "capture_crop": {
                        "type": "object",
                        "additionalProperties": false,
                        "required": ["x", "y", "width", "height"],
                        "properties": {
                            "x": { "type": "integer", "minimum": 0 },
                            "y": { "type": "integer", "minimum": 0 },
                            "width": { "type": "integer", "minimum": 1 },
                            "height": { "type": "integer", "minimum": 1 }
                        }
                    },
                    "capture_max_long_edge": { "type": "integer", "minimum": 720, "maximum": 1080 },
                    "capture_jpeg_quality": { "type": "integer", "minimum": 30, "maximum": 95 },
                    "capture_display_id": { "type": "integer", "minimum": 0 },
                    "capture_max_nodes": { "type": "integer", "minimum": 1, "maximum": 1000 }
                }
            }
        },
        {
            "name": "input_unicode",
            "description": "Input Unicode/CJK text via cmd clipboard + KEYCODE_PASTE (279), automatically falling back to an installed Unicode IME (uiautomator2 AdbKeyboard or classic ADBKeyboard) or explicit fallback_ime on ROMs where cmd clipboard is unavailable.",
            "inputSchema": {
                "type": "object",
                "additionalProperties": false,
                "required": ["text"],
                "properties": {
                    "text": { "type": "string", "minLength": 1, "maxLength": 4096 },
                    "fallback_ime": { "type": "string" },
                    "paste_delay_ms": { "type": "integer", "minimum": 0, "maximum": 1000, "default": 80 }
                }
            }
        },
        {
            "name": "run_steps",
            "description": "Execute a serial batch of Android input, wait, capture, and ui_tree steps in a single round-trip (up to 32 steps). Set abort_on_human_touch=true to stop immediately if a human touchscreen press is detected.",
            "inputSchema": {
                "type": "object",
                "additionalProperties": false,
                "required": ["steps"],
                "properties": {
                    "abort_on_human_touch": { "type": "boolean", "default": false },
                    "steps": {
                        "type": "array",
                        "minItems": 1,
                        "maxItems": 32,
                        "items": {
                            "type": "object",
                            "required": ["action"],
                            "properties": {
                                "action": {
                                    "type": "string",
                                    "enum": ["tap", "long_press", "swipe", "keyevent", "wait_ms", "capture", "ui_tree"]
                                },
                                "x": { "type": "integer", "minimum": 0 },
                                "y": { "type": "integer", "minimum": 0 },
                                "start_x": { "type": "integer", "minimum": 0 },
                                "start_y": { "type": "integer", "minimum": 0 },
                                "end_x": { "type": "integer", "minimum": 0 },
                                "end_y": { "type": "integer", "minimum": 0 },
                                "duration_ms": { "type": "integer", "minimum": 50, "maximum": 5000 },
                                "keycode": { "type": "string" },
                                "long_press": { "type": "boolean", "default": false },
                                "ms": { "type": "integer", "minimum": 0, "maximum": 10000 },
                                "max_long_edge": { "type": "integer", "minimum": 720, "maximum": 1080 },
                                "jpeg_quality": { "type": "integer", "minimum": 30, "maximum": 95 },
                                "display_id": { "type": "integer", "minimum": 0 },
                                "crop": {
                                    "type": "object",
                                    "additionalProperties": false,
                                    "required": ["x", "y", "width", "height"],
                                    "properties": {
                                        "x": { "type": "integer", "minimum": 0 },
                                        "y": { "type": "integer", "minimum": 0 },
                                        "width": { "type": "integer", "minimum": 1 },
                                        "height": { "type": "integer", "minimum": 1 }
                                    }
                                },
                                "max_nodes": { "type": "integer", "minimum": 1, "maximum": 1000 },
                                "include_invisible": { "type": "boolean", "default": false }
                            }
                        }
                    }
                }
            }
        },
        {
            "name": "app_control",
            "description": "Launch an app/activity, force-stop a package, list installed packages, or inspect current_focus foreground package and activity.",
            "inputSchema": {
                "type": "object",
                "required": ["action"],
                "properties": {
                    "action": { "type": "string", "enum": ["launch", "force_stop", "list_packages", "current_focus"] },
                    "package_name": { "type": "string" },
                    "activity": { "type": "string" },
                    "filter": { "type": "string", "enum": ["all", "third_party", "system"], "default": "third_party" },
                    "query": { "type": "string" },
                    "limit": { "type": "integer", "minimum": 1, "maximum": 500, "default": 100 }
                }
            }
        },
        {
            "name": "read_notifications",
            "description": "Read active Android notifications via dumpsys notification --noredact with structured trimming and entry caps.",
            "inputSchema": {
                "type": "object",
                "additionalProperties": false,
                "properties": {
                    "max_entries": { "type": "integer", "minimum": 1, "maximum": 100, "default": 20 },
                    "package_filter": { "type": "string" },
                    "max_text_chars": { "type": "integer", "minimum": 32, "maximum": 2000, "default": 240 }
                }
            }
        },
        {
            "name": "root_shell",
            "description": "Execute a Root (UID 0) command on this rooted Android device via explicit program + args array (zero shell string concatenation). Note: the agent's built-in shell runs unprivileged as UID 2000; ALWAYS use this root_shell tool whenever root/su privileges are required (e.g. reading /data/adb, managing system props, dumpsys, pm, or privileged files). Output > 16 KiB spills to an isolated file.",
            "inputSchema": {
                "type": "object",
                "additionalProperties": false,
                "required": ["program"],
                "properties": {
                    "program": { "type": "string", "minLength": 1, "maxLength": 256 },
                    "args": { "type": "array", "items": { "type": "string" }, "default": [] },
                    "cwd": { "type": "string" },
                    "timeout_ms": { "type": "integer", "minimum": 500, "maximum": 60000, "default": 15000 }
                }
            }
        }
    ])
}

/// Server-side MCP JSON-RPC 2.0 router invoked by `mcp.sock` inside `agyd serve`.
pub struct McpRouter {
    policy: Arc<PolicyEngine>,
    hub: Arc<AppWsHub>,
    executor: Arc<dyn Executor>,
    call_seq: AtomicU64,
}

impl McpRouter {
    pub fn new(policy: Arc<PolicyEngine>, hub: Arc<AppWsHub>, executor: Arc<dyn Executor>) -> Self {
        Self {
            policy,
            hub,
            executor,
            call_seq: AtomicU64::new(1),
        }
    }

    /// Handle a single MCP JSON-RPC line received over `mcp.sock`.
    /// Returns `Ok(None)` for notifications that expect no JSON-RPC response.
    pub async fn handle_jsonrpc_line(&self, line: &[u8]) -> Option<Value> {
        let frame = match RpcFrame::parse_bytes(line) {
            Ok(f) => f,
            Err(err) => {
                return Some(jsonrpc_error(
                    Value::Null,
                    -32700,
                    &format!("parse error: {err}"),
                ));
            }
        };

        let id_opt: Option<Value> = frame
            .id
            .as_deref()
            .and_then(|raw| serde_json::from_str(raw.get()).ok());
        let Some(method) = frame.method else {
            return id_opt.map(|id| jsonrpc_error(id, -32600, "missing JSON-RPC method"));
        };

        // Notifications (no `id`) do not receive a response.
        let Some(id) = id_opt else {
            if method == "notifications/initialized" {
                tracing::debug!("MCP client sent notifications/initialized");
            }
            return None;
        };

        let params: Value = frame
            .params
            .as_deref()
            .and_then(|raw| serde_json::from_str(raw.get()).ok())
            .unwrap_or(Value::Null);

        match method.as_str() {
            "initialize" => {
                let client_ver = params
                    .get("protocolVersion")
                    .and_then(Value::as_str)
                    .unwrap_or(MCP_PROTOCOL_VERSION);
                Some(json!({
                    "jsonrpc": "2.0",
                    "id": id,
                    "result": {
                        "protocolVersion": client_ver,
                        "capabilities": {
                            "tools": {}
                        },
                        "serverInfo": {
                            "name": "agyd",
                            "version": env!("CARGO_PKG_VERSION")
                        }
                    }
                }))
            }
            "ping" => Some(json!({
                "jsonrpc": "2.0",
                "id": id,
                "result": {}
            })),
            "tools/list" => Some(json!({
                "jsonrpc": "2.0",
                "id": id,
                "result": {
                    "tools": mcp_tools_list()
                }
            })),
            "tools/call" => Some(self.handle_tools_call(id, params).await),
            other => Some(jsonrpc_error(
                id,
                -32601,
                &format!("method not found: {other}"),
            )),
        }
    }

    async fn handle_tools_call(&self, id: Value, params: Value) -> Value {
        let Some(tool_name) = params.get("name").and_then(Value::as_str) else {
            return jsonrpc_error(id, -32602, "missing `params.name`");
        };
        let arguments = params
            .get("arguments")
            .cloned()
            .unwrap_or_else(|| json!({}));

        let call_num = self.call_seq.fetch_add(1, Ordering::Relaxed);
        let call_id = format!("mcp-{call_num}");
        let active_turn = self.hub.active_turn();

        let tool_req = ToolCallRequest {
            call_id: call_id.clone(),
            tool_name: tool_name.to_string(),
            arguments: arguments.clone(),
            session_id: active_turn.session_id.clone(),
            turn_id: active_turn.turn_id.clone(),
        };

        self.hub.publish_tool_progress(
            active_turn.session_id.clone(),
            active_turn.turn_id.clone(),
            call_id.clone(),
            tool_name.to_string(),
            "started".to_string(),
            None,
        );

        // Before interactive/visual actions, probe foreground package via `current_focus`
        // so PolicyEngine enforces the mandatory high-risk package blacklist.
        let foreground_package = if should_probe_foreground(tool_name, &arguments) {
            self.executor
                .app_control(AppControlParams::CurrentFocus)
                .await
                .ok()
                .and_then(|out| out.package_name)
        } else {
            None
        };

        let descriptor = describe_mcp_tool_call(&tool_req, foreground_package);
        let assessment = self.policy.assess(&descriptor);

        if assessment.requires_approval {
            let prev = self.hub.active_turn();
            self.hub.update_active_turn(ActiveTurnStatus {
                state: TurnState::AwaitingApproval,
                active_tool: Some(tool_name.to_string()),
                ..prev.clone()
            });

            let (payload, outcome) = self
                .policy
                .request_approval(&descriptor, &assessment, None, |approval| {
                    self.hub.publish_approval_request(approval.clone());
                })
                .await;

            self.hub
                .publish_approval_resolved(payload.approval_id, outcome.clone());
            self.hub.update_active_turn(prev);

            if !outcome.is_allowed() {
                self.hub.publish_tool_progress(
                    active_turn.session_id,
                    active_turn.turn_id,
                    call_id,
                    tool_name.to_string(),
                    "denied".to_string(),
                    None,
                );
                return mcp_tool_error(
                    id,
                    &format!("tool `{tool_name}` blocked by fail-closed policy ({outcome:?})"),
                );
            }
        }

        match dispatch_tool_call(self.executor.as_ref(), &tool_req).await {
            Ok(ExecutionOutput::Image(cap)) => {
                let meta = cap.metadata();
                let b64 = base64::engine::general_purpose::STANDARD.encode(&cap.image_bytes);
                let meta_text = serde_json::to_string(&meta).unwrap_or_else(|_| "{}".to_string());

                self.hub.publish_tool_progress(
                    active_turn.session_id,
                    active_turn.turn_id,
                    call_id,
                    tool_name.to_string(),
                    "completed".to_string(),
                    None,
                );

                json!({
                    "jsonrpc": "2.0",
                    "id": id,
                    "result": {
                        "content": [
                            {
                                "type": "image",
                                "mimeType": cap.mime_type,
                                "data": b64
                            },
                            {
                                "type": "text",
                                "text": meta_text
                            }
                        ],
                        "isError": false
                    }
                })
            }
            Ok(ExecutionOutput::Control(ctrl)) => {
                let overlay = match &ctrl {
                    ControlResponse::InputAction(inp) => inp.overlay.clone(),
                    ControlResponse::RunSteps(rs) => rs.last_overlay.clone(),
                    _ => None,
                };
                self.hub.publish_tool_progress(
                    active_turn.session_id,
                    active_turn.turn_id,
                    call_id,
                    tool_name.to_string(),
                    "completed".to_string(),
                    overlay,
                );
                let text = serde_json::to_string(&ctrl).unwrap_or_else(|_| "{}".to_string());
                json!({
                    "jsonrpc": "2.0",
                    "id": id,
                    "result": {
                        "content": [
                            {
                                "type": "text",
                                "text": text
                            }
                        ],
                        "isError": false
                    }
                })
            }
            Ok(ExecutionOutput::ControlWithImage(ctrl, cap)) => {
                let overlay = match &ctrl {
                    ControlResponse::InputAction(inp) => inp.overlay.clone(),
                    ControlResponse::RunSteps(rs) => rs.last_overlay.clone(),
                    _ => None,
                };
                let b64 = base64::engine::general_purpose::STANDARD.encode(&cap.image_bytes);
                let text = serde_json::to_string(&ctrl).unwrap_or_else(|_| "{}".to_string());
                self.hub.publish_tool_progress(
                    active_turn.session_id,
                    active_turn.turn_id,
                    call_id,
                    tool_name.to_string(),
                    "completed".to_string(),
                    overlay,
                );
                json!({
                    "jsonrpc": "2.0",
                    "id": id,
                    "result": {
                        "content": [
                            {
                                "type": "image",
                                "mimeType": cap.mime_type,
                                "data": b64
                            },
                            {
                                "type": "text",
                                "text": text
                            }
                        ],
                        "isError": false
                    }
                })
            }
            Err(err) => {
                self.hub.publish_tool_progress(
                    active_turn.session_id,
                    active_turn.turn_id,
                    call_id,
                    tool_name.to_string(),
                    "failed".to_string(),
                    None,
                );
                mcp_tool_error(id, &err.to_string())
            }
        }
    }
}

fn should_probe_foreground(tool_name: &str, args: &Value) -> bool {
    match tool_name {
        "screen_capture" | "ui_tree" | "input_action" | "input_unicode" | "run_steps" => true,
        "app_control" => !matches!(
            args.get("action").and_then(Value::as_str),
            Some("current_focus" | "list_packages")
        ),
        _ => false,
    }
}

/// Convert an MCP tool call + live foreground package into a `PolicyEngine` `ActionDescriptor`.
pub fn describe_mcp_tool_call(
    req: &ToolCallRequest,
    foreground_package: Option<String>,
) -> ActionDescriptor {
    let args = &req.arguments;
    let target_package = args
        .get("package_name")
        .and_then(Value::as_str)
        .map(ToOwned::to_owned);

    let argv = if req.tool_name == "root_shell" {
        args.get("program").and_then(Value::as_str).map(|prog| {
            let mut v = vec![prog.to_string()];
            if let Some(arr) = args.get("args").and_then(Value::as_array) {
                for item in arr {
                    if let Some(s) = item.as_str() {
                        v.push(s.to_string());
                    }
                }
            }
            v
        })
    } else {
        None
    };

    let read_only_hint = match req.tool_name.as_str() {
        "screen_capture" | "ui_tree" | "read_notifications" => true,
        "app_control" => matches!(
            args.get("action").and_then(Value::as_str),
            Some("current_focus" | "list_packages")
        ),
        _ => false,
    };

    let summary = match req.tool_name.as_str() {
        "root_shell" => format!(
            "root_shell: {}",
            argv.as_deref().map(|a| a.join(" ")).unwrap_or_default()
        ),
        other => format!("MCP tool `{other}`"),
    };

    ActionDescriptor {
        session_id: req.session_id.clone(),
        turn_id: req.turn_id.clone(),
        tool_name: req.tool_name.clone(),
        summary,
        target_package,
        foreground_package,
        argv,
        read_only_hint,
    }
}

fn jsonrpc_error(id: Value, code: i64, message: &str) -> Value {
    json!({
        "jsonrpc": "2.0",
        "id": id,
        "error": {
            "code": code,
            "message": message
        }
    })
}

fn mcp_tool_error(id: Value, message: &str) -> Value {
    json!({
        "jsonrpc": "2.0",
        "id": id,
        "result": {
            "content": [
                {
                    "type": "text",
                    "text": message
                }
            ],
            "isError": true
        }
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::executor::StubExecutor;
    use crate::policy::SessionPolicyMode;
    use std::time::Duration;

    #[test]
    fn merge_mcp_config_preserves_unrelated_entries_and_creates_backup() {
        let dir = std::env::temp_dir().join(format!("agyd-mcpcfg-test-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let target = dir.join("mcp_config.json");

        std::fs::write(
            &target,
            serde_json::to_string_pretty(&json!({
                "theme": "dark",
                "mcpServers": {
                    "filesystem": { "command": "npx", "args": ["-y", "fs-server"] }
                }
            }))
            .unwrap(),
        )
        .unwrap();

        let res = merge_and_write_mcp_config(
            &target,
            Path::new("/data/local/tmp/agyd/bin/agyd"),
            Path::new("/data/local/tmp/agyd/run/mcp.sock"),
        )
        .expect("merge");

        assert!(res.backup_path.as_ref().is_some_and(|p| p.exists()));
        assert_eq!(res.preserved_other_servers, vec!["filesystem".to_string()]);

        let updated: Value =
            serde_json::from_str(&std::fs::read_to_string(&target).unwrap()).unwrap();
        assert_eq!(updated["theme"], "dark");
        assert_eq!(updated["mcpServers"]["filesystem"]["command"], "npx");
        assert_eq!(
            updated["mcpServers"]["agyd"]["args"],
            json!(["mcp", "--sock", "/data/local/tmp/agyd/run/mcp.sock"])
        );

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn mcp_router_handles_initialize_tools_list_and_foreground_blacklist() {
        let policy = Arc::new(PolicyEngine::new(Duration::from_millis(40)));
        policy.set_session_mode("s1", SessionPolicyMode::Auto);
        let p_snap = Arc::clone(&policy);
        let hub = Arc::new(AppWsHub::new(
            "a".repeat(43),
            vec!["app://agyd".into()],
            true,
            32,
            Arc::new(move || p_snap.pending_snapshots()),
        ));
        let exec =
            Arc::new(StubExecutor::new().with_foreground_package("com.eg.android.AlipayGphone"));
        let router = McpRouter::new(policy, hub, exec);

        // 1. initialize
        let init_resp = router
            .handle_jsonrpc_line(
                br#"{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2024-11-05"}}"#,
            )
            .await
            .unwrap();
        assert_eq!(init_resp["result"]["serverInfo"]["name"], "agyd");

        // 2. tools/list returns all 8 tools
        let list_resp = router
            .handle_jsonrpc_line(br#"{"jsonrpc":"2.0","id":2,"method":"tools/list"}"#)
            .await
            .unwrap();
        let tools = list_resp["result"]["tools"].as_array().unwrap();
        assert_eq!(tools.len(), 8);

        // 3. tools/call input_action while foreground is Alipay -> suspended and denied on 40ms timeout
        let call_resp = router
            .handle_jsonrpc_line(
                br#"{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"input_action","arguments":{"action":"tap","x":100,"y":200}}}"#,
            )
            .await
            .unwrap();
        assert_eq!(call_resp["result"]["isError"], true);
        let err_text = call_resp["result"]["content"][0]["text"].as_str().unwrap();
        assert!(err_text.contains("blocked by fail-closed policy"));

        // 4. tools/call run_steps while foreground is Alipay -> also blocked by fail-closed policy
        let steps_blocked = router
            .handle_jsonrpc_line(
                br#"{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"run_steps","arguments":{"steps":[{"action":"tap","x":100,"y":200}]}}}"#,
            )
            .await
            .unwrap();
        assert_eq!(steps_blocked["result"]["isError"], true);
    }

    #[tokio::test]
    async fn mcp_router_supports_screen_crop_input_capture_after_ms_and_run_steps() {
        let policy = Arc::new(PolicyEngine::new(Duration::from_millis(100)));
        policy.set_session_mode("s1", SessionPolicyMode::Auto);
        let p_snap = Arc::clone(&policy);
        let hub = Arc::new(AppWsHub::new(
            "a".repeat(43),
            vec!["app://agyd".into()],
            true,
            32,
            Arc::new(move || p_snap.pending_snapshots()),
        ));
        let exec = Arc::new(StubExecutor::new().with_foreground_package("com.example.demo"));
        let router = McpRouter::new(policy, hub, exec);

        // 1. screen_capture with crop returns inline image + crop metadata
        let cap_resp = router
            .handle_jsonrpc_line(
                br#"{"jsonrpc":"2.0","id":10,"method":"tools/call","params":{"name":"screen_capture","arguments":{"max_long_edge":800,"crop":{"x":100,"y":200,"width":600,"height":1200}}}}"#,
            )
            .await
            .unwrap();
        assert_eq!(cap_resp["result"]["isError"], false);
        let cap_content = cap_resp["result"]["content"].as_array().unwrap();
        assert_eq!(cap_content[0]["type"], "image");
        let cap_meta: Value =
            serde_json::from_str(cap_content[1]["text"].as_str().unwrap()).unwrap();
        assert_eq!(cap_meta["scaled_width"], 400);
        assert_eq!(cap_meta["scaled_height"], 800);
        assert_eq!(cap_meta["crop"]["width"], 600);

        // 2. input_action with capture_after_ms returns inline image + control JSON
        let input_resp = router
            .handle_jsonrpc_line(
                br#"{"jsonrpc":"2.0","id":11,"method":"tools/call","params":{"name":"input_action","arguments":{"action":"tap","x":200,"y":400,"capture_after_ms":0,"capture_mode":"both"}}}"#,
            )
            .await
            .unwrap();
        assert_eq!(input_resp["result"]["isError"], false);
        let input_content = input_resp["result"]["content"].as_array().unwrap();
        assert_eq!(input_content[0]["type"], "image");
        let input_json: Value =
            serde_json::from_str(input_content[1]["text"].as_str().unwrap()).unwrap();
        assert_eq!(input_json["kind"], "input_action");
        assert_eq!(input_json["ok"], true);
        assert!(input_json["capture"].is_object());
        assert!(input_json["ui_tree"].is_object());

        // 3. run_steps executes tap -> wait_ms -> capture -> ui_tree in one call
        let batch_resp = router
            .handle_jsonrpc_line(
                br#"{"jsonrpc":"2.0","id":12,"method":"tools/call","params":{"name":"run_steps","arguments":{"abort_on_human_touch":true,"steps":[{"action":"tap","x":120,"y":240},{"action":"wait_ms","ms":10},{"action":"capture","max_long_edge":720},{"action":"ui_tree","max_nodes":20}]}}}"#,
            )
            .await
            .unwrap();
        assert_eq!(batch_resp["result"]["isError"], false);
        let batch_content = batch_resp["result"]["content"].as_array().unwrap();
        assert_eq!(batch_content[0]["type"], "image");
        let batch_json: Value =
            serde_json::from_str(batch_content[1]["text"].as_str().unwrap()).unwrap();
        assert_eq!(batch_json["kind"], "run_steps");
        assert_eq!(batch_json["ok"], true);
        assert_eq!(batch_json["completed_steps"], 4);
        assert_eq!(batch_json["aborted_by_human_touch"], false);
        assert!(batch_json["capture"].is_object());
        assert!(batch_json["ui_tree"].is_object());
    }
}
